package com.example.childapp.services;

import android.app.Notification;
import android.app.Person;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PrefsHelper;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ThreatMonitorService extends NotificationListenerService {

    private static final List<String> DEFAULT_THREAT_KEYWORDS = Arrays.asList(
            "kill", "suicide", "want to die", "self harm", "cut myself",
            "drugs", "weed", "cocaine", "porn", "xxx", "nude", "send nudes",
            "sex", "মরে যাব", "আত্মহত্যা", "বাঁচতে চাই না", "নেশা", "মাদক"
    );

    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;

    private final Map<String, Long> recentMessagesCache = new LinkedHashMap<String, Long>(60, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 55;
        }
    };

    private final Map<String, Long> recentNotifCache = new LinkedHashMap<String, Long>(60, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 55;
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        if (prefsHelper == null) prefsHelper = new PrefsHelper(this);
        if (firebaseHelper == null) firebaseHelper = new FirebaseHelper(this);
        if (!prefsHelper.isDeviceLinked()) return;

        Notification notification = sbn.getNotification();
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }

        String packageName = sbn.getPackageName();
        if (TextUtils.isEmpty(packageName) || isIgnoredSystemPackage(packageName)) {
            return;
        }

        Bundle extras = notification.extras;
        if (extras == null) return;

        CharSequence titleChars = extras.getCharSequence(Notification.EXTRA_TITLE);
        String rawTitle = (titleChars != null) ? titleChars.toString().trim() : "";

        CharSequence textChars = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (TextUtils.isEmpty(textChars)) {
            textChars = extras.getCharSequence(Notification.EXTRA_TEXT);
        }
        String fallbackMessage = textChars != null ? textChars.toString().trim() : "";

        String deviceId = prefsHelper.getDeviceId();
        String today = AppInfoHelper.getTodayDateKey();
        long timestamp = sbn.getPostTime();

        // 1. All-App Notification Monitoring (non-ongoing notifications)
        boolean isOngoing = (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        if (!isOngoing && prefsHelper.isMonitorAllNotificationsEnabled()
                && (!TextUtils.isEmpty(rawTitle) || !TextUtils.isEmpty(fallbackMessage))) {
            String appLabel = AppInfoHelper.getAppName(this, packageName);
            String notifKey = packageName + "|" + rawTitle + "|" + fallbackMessage;
            Long prevNotif = recentNotifCache.get(notifKey);
            if (prevNotif == null || (timestamp - prevNotif) > 30_000L) {
                recentNotifCache.put(notifKey, timestamp);
                firebaseHelper.ensureSignedIn(ok -> {
                    if (ok) {
                        firebaseHelper.uploadNotificationLog(deviceId, today, packageName,
                                appLabel, rawTitle, fallbackMessage, timestamp);
                    }
                });
            }
        }

        // 2. Detailed Messaging & Social Threat Monitoring
        if (!isTargetMessagingApp(packageName)) {
            checkAndReportThreat(deviceId, today, AppInfoHelper.getAppName(this, packageName),
                    rawTitle, fallbackMessage, "NOTIFICATION", timestamp);
            return;
        }

        // Try MessagingStyle EXTRA_MESSAGES first (fixes "2 new messages" missing texts)
        Parcelable[] msgBundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgBundles != null && msgBundles.length > 0) {
            CharSequence convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
            String defaultPartner = !TextUtils.isEmpty(convTitle) ? convTitle.toString().trim() : rawTitle;

            for (Parcelable p : msgBundles) {
                if (!(p instanceof Bundle)) continue;
                Bundle mb = (Bundle) p;
                CharSequence mText = mb.getCharSequence("text");
                if (TextUtils.isEmpty(mText)) continue;

                String senderName = extractSenderName(mb, rawTitle);
                String partner = !TextUtils.isEmpty(defaultPartner) ? defaultPartner : senderName;
                long msgTime = mb.getLong("time", timestamp);
                processChatMessage(deviceId, today, packageName, partner, senderName, mText.toString().trim(), msgTime);
            }
            return;
        }

        if (TextUtils.isEmpty(rawTitle) || TextUtils.isEmpty(fallbackMessage)) {
            return;
        }

        String lowerMsg = fallbackMessage.toLowerCase(Locale.ROOT);
        if (isWhatsAppNoise(lowerMsg, rawTitle)) {
            return;
        }

        String chatPartner = rawTitle;
        String sender = rawTitle;
        CharSequence convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        if (!TextUtils.isEmpty(convTitle)) {
            chatPartner = convTitle.toString().trim();
        } else if (rawTitle.contains(": ")) {
            String[] parts = rawTitle.split(": ", 2);
            chatPartner = parts[0].trim();
            sender = parts[1].trim();
        }

        processChatMessage(deviceId, today, packageName, chatPartner, sender, fallbackMessage, timestamp);
    }

    private String extractSenderName(Bundle mb, String fallbackTitle) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Object personObj = mb.getParcelable("sender_person");
            if (personObj instanceof Person) {
                CharSequence name = ((Person) personObj).getName();
                if (!TextUtils.isEmpty(name)) return name.toString().trim();
            }
        }
        CharSequence sender = mb.getCharSequence("sender");
        if (!TextUtils.isEmpty(sender)) return sender.toString().trim();
        return !TextUtils.isEmpty(fallbackTitle) ? fallbackTitle : "Unknown";
    }

    private void processChatMessage(String deviceId, String today, String packageName,
                                    String chatPartner, String sender, String fullMessage, long timestamp) {
        String lowerMsg = fullMessage.toLowerCase(Locale.ROOT);
        if (isWhatsAppNoise(lowerMsg, sender)) return;

        String appName = getCleanAppName(packageName);
        String cacheKey = appName + "|" + chatPartner + "|" + sender + "|" + fullMessage;
        Long prevTime = recentMessagesCache.get(cacheKey);
        if (prevTime != null && (timestamp - prevTime) < 60_000L) {
            return;
        }
        recentMessagesCache.put(cacheKey, timestamp);

        firebaseHelper.ensureSignedIn(ok -> {
            if (!ok) return;

            if (lowerMsg.contains("this message was deleted")
                    || lowerMsg.contains("you deleted this message")
                    || lowerMsg.contains("মেসেজটি মুছে ফেলা হয়েছে")) {
                firebaseHelper.markMessageAsDeleted(deviceId, today, sender);
                return;
            }

            if (lowerMsg.equals("📷 photo") || lowerMsg.equals("photo")) {
                return;
            }

            firebaseHelper.uploadChatMessage(deviceId, today, appName, packageName,
                    chatPartner, sender, fullMessage, "INCOMING", "TEXT", null, timestamp);

            checkAndReportThreat(deviceId, today, appName, sender, fullMessage, "INCOMING_CHAT", timestamp);
        });
    }

    private void checkAndReportThreat(String deviceId, String today, String appName,
                                      String partner, String message, String source, long timestamp) {
        if (TextUtils.isEmpty(message)) return;
        String matched = findMatchedKeyword(message);
        if (matched != null) {
            firebaseHelper.ensureSignedIn(ok -> {
                if (ok) {
                    firebaseHelper.uploadSocialAlert(deviceId, today, appName,
                            TextUtils.isEmpty(partner) ? appName : partner,
                            message, matched, source, timestamp);
                }
            });
        }
    }

    private String findMatchedKeyword(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> custom = prefsHelper.getAlertKeywords();
        for (String kw : custom) {
            if (!TextUtils.isEmpty(kw) && containsKeyword(lower, kw.toLowerCase(Locale.ROOT))) {
                return kw;
            }
        }
        for (String kw : DEFAULT_THREAT_KEYWORDS) {
            if (containsKeyword(lower, kw)) {
                return kw;
            }
        }
        return null;
    }

    private boolean containsKeyword(String haystack, String needle) {
        if (needle.contains(" ")) return haystack.contains(needle);
        int idx = haystack.indexOf(needle);
        while (idx >= 0) {
            boolean leftOk = (idx == 0) || !Character.isLetterOrDigit(haystack.charAt(idx - 1));
            int end = idx + needle.length();
            boolean rightOk = (end >= haystack.length()) || !Character.isLetterOrDigit(haystack.charAt(end));
            if (leftOk && rightOk) return true;
            idx = haystack.indexOf(needle, idx + 1);
        }
        return false;
    }

    private boolean isWhatsAppNoise(String lowerMsg, String rawTitle) {
        return lowerMsg.contains("checking for new messages")
                || lowerMsg.contains("new messages")
                || lowerMsg.contains("whatsapp web")
                || lowerMsg.contains("backup in progress")
                || lowerMsg.contains("messages from ")
                || lowerMsg.contains("missed voice call")
                || lowerMsg.contains("incoming voice call")
                || rawTitle.equalsIgnoreCase("WhatsApp")
                || rawTitle.equalsIgnoreCase("Messenger");
    }

    private boolean isIgnoredSystemPackage(String pkg) {
        return pkg.equals(getPackageName())
                || pkg.equals("android")
                || pkg.equals("com.android.systemui")
                || pkg.equals("com.android.providers.downloads");
    }

    private boolean isTargetMessagingApp(String pkg) {
        return pkg.equals("com.whatsapp")
                || pkg.equals("com.whatsapp.w4b")
                || pkg.equals("com.facebook.orca")
                || pkg.equals("org.telegram.messenger")
                || pkg.equals("com.instagram.android")
                || pkg.equals("com.google.android.apps.messaging")
                || pkg.equals("com.samsung.android.messaging")
                || pkg.equals("com.snapchat.android");
    }

    private String getCleanAppName(String pkg) {
        if (pkg.contains("whatsapp")) return "WhatsApp";
        if (pkg.contains("orca")) return "Messenger";
        if (pkg.contains("telegram")) return "Telegram";
        if (pkg.contains("instagram")) return "Instagram";
        if (pkg.contains("messaging")) return "SMS";
        if (pkg.contains("snapchat")) return "Snapchat";
        return pkg;
    }
}
