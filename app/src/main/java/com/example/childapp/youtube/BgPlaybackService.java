package com.example.childapp.youtube;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

import com.example.childapp.R;
import com.example.childapp.activities.YouTubePlayerActivity;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class BgPlaybackService extends Service {

    public static final String ACTION_START_OR_UPDATE = "BG_START";
    public static final String ACTION_TOGGLE = "BG_TOGGLE";
    public static final String ACTION_NEXT = "BG_NEXT";
    public static final String ACTION_STOP = "BG_STOP";
    public static final String EXTRA_TITLE = "extra_title";
    public static final String EXTRA_CHANNEL = "extra_channel";
    public static final String EXTRA_THUMB_URL = "extra_thumb";

    private static final String CHANNEL_ID = "bg_playback_channel";
    private static final int NOTIF_ID = 202;

    public static String currentTitle = "WevloTube";
    public static String currentChannel = "Video Player";
    public static String currentThumbnailUrl = null;
    public static ExoPlayer player = null;

    public interface PlaybackCallback { void onEvent(); }
    public interface IsPlayingCallback { void onIsPlaying(boolean isPlaying); }

    public static PlaybackCallback onCloseFromNotification = null;
    public static PlaybackCallback onNextFromNotification = null;
    public static PlaybackCallback onPlaybackEnded = null;
    public static IsPlayingCallback onIsPlayingChanged = null;

    private MediaSession mediaSession;
    private Player.Listener servicePlayerListener;
    private final ExecutorService artworkExecutor = Executors.newSingleThreadExecutor();
    private String cachedArtUrl = null;
    private Bitmap cachedArtBitmap = null;

    @OptIn(markerClass = UnstableApi.class)
    public static synchronized ExoPlayer ensurePlayer(Context context) {
        if (player != null) return player;

        AudioAttributes audioAttrs = new AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setUsage(C.USAGE_MEDIA)
                .build();

        player = new ExoPlayer.Builder(context.getApplicationContext())
                .setSeekBackIncrementMs(10000L)
                .setSeekForwardIncrementMs(10000L)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setHandleAudioBecomingNoisy(true)
                .setAudioAttributes(audioAttrs, true)
                .build();

        return player;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ExoPlayer p = ensurePlayer(getApplicationContext());

        mediaSession = new MediaSession(this, "WevloTubeMediaSession");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (player != null) player.play();
                refreshNotification();
            }

            @Override
            public void onPause() {
                if (player != null) player.pause();
                refreshNotification();
            }

            @Override
            public void onSkipToNext() {
                if (onNextFromNotification != null) onNextFromNotification.onEvent();
            }

            @Override
            public void onSeekTo(long pos) {
                if (player != null) player.seekTo(pos);
                refreshNotification();
            }

            @Override
            public void onStop() {
                stopPlaybackAndService();
            }
        });
        mediaSession.setActive(true);

        servicePlayerListener = new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (onIsPlayingChanged != null) onIsPlayingChanged.onIsPlaying(isPlaying);
                refreshNotification();
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_READY) {
                    refreshNotification();
                } else if (playbackState == Player.STATE_ENDED) {
                    if (onPlaybackEnded != null) onPlaybackEnded.onEvent();
                }
            }
        };
        p.addListener(servicePlayerListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_TOGGLE:
                    if (player != null) {
                        if (player.isPlaying()) player.pause();
                        else player.play();
                    }
                    refreshNotification();
                    return START_STICKY;

                case ACTION_NEXT:
                    if (onNextFromNotification != null) onNextFromNotification.onEvent();
                    return START_STICKY;

                case ACTION_STOP:
                    stopPlaybackAndService();
                    return START_NOT_STICKY;
            }
        }

        if (intent != null) {
            String title = intent.getStringExtra(EXTRA_TITLE);
            if (title != null && !title.trim().isEmpty()) currentTitle = title;

            String channel = intent.getStringExtra(EXTRA_CHANNEL);
            if (channel != null && !channel.trim().isEmpty()) currentChannel = channel;

            String thumb = intent.getStringExtra(EXTRA_THUMB_URL);
            if (thumb != null && !thumb.trim().isEmpty()) {
                currentThumbnailUrl = thumb;
                loadArtworkIfNeeded(thumb);
            }
        }

        refreshNotification();
        return START_STICKY;
    }

    private void loadArtworkIfNeeded(String url) {
        if (url.equals(cachedArtUrl) && cachedArtBitmap != null) return;

        artworkExecutor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                InputStream in = conn.getInputStream();
                Bitmap bmp = BitmapFactory.decodeStream(in);
                conn.disconnect();
                if (bmp != null) {
                    cachedArtUrl = url;
                    cachedArtBitmap = bmp;
                    refreshNotification();
                }
            } catch (Exception ignored) {}
        });
    }

    private void stopPlaybackAndService() {
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        if (onCloseFromNotification != null) onCloseFromNotification.onEvent();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private void refreshNotification() {
        boolean isPlaying = player != null && player.isPlaying();
        long pos = (player != null) ? Math.max(0L, player.getCurrentPosition()) : 0L;
        long dur = (player != null && player.getDuration() > 0 && player.getDuration() != C.TIME_UNSET)
                ? player.getDuration() : 0L;

        MediaMetadata.Builder metaBuilder = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, currentChannel)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, dur);

        Bitmap art = (currentThumbnailUrl != null && currentThumbnailUrl.equals(cachedArtUrl)) ? cachedArtBitmap : null;
        if (art != null) {
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
        }
        mediaSession.setMetadata(metaBuilder.build());

        PlaybackState state = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP)
                .setState(isPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        pos, player != null ? player.getPlaybackParameters().speed : 1.0f)
                .build();
        mediaSession.setPlaybackState(state);

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent openAppIntent = PendingIntent.getActivity(
                this, 0, new Intent(this, YouTubePlayerActivity.class), piFlags);

        Intent toggleIn = new Intent(this, BgPlaybackService.class);
        toggleIn.setAction(ACTION_TOGGLE);
        PendingIntent toggleIntent = PendingIntent.getService(this, 1, toggleIn, piFlags);

        Intent nextIn = new Intent(this, BgPlaybackService.class);
        nextIn.setAction(ACTION_NEXT);
        PendingIntent nextIntent = PendingIntent.getService(this, 3, nextIn, piFlags);

        Intent stopIn = new Intent(this, BgPlaybackService.class);
        stopIn.setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 2, stopIn, piFlags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Background Audio", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        Notification.MediaStyle style = new Notification.MediaStyle()
                .setMediaSession(mediaSession.getSessionToken())
                .setShowActionsInCompactView(0, 1);

        builder.setContentTitle(currentTitle)
                .setContentText(currentChannel)
                .setSmallIcon(R.drawable.ic_wevlo_notif)
                .setContentIntent(openAppIntent)
                .setStyle(style)
                .addAction(isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        isPlaying ? "Pause" : "Play", toggleIntent)
                .addAction(android.R.drawable.ic_media_next, "Next", nextIntent)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
                .setOngoing(isPlaying);

        if (art != null) {
            builder.setLargeIcon(art);
        }

        Notification notification = builder.build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, notification);
        }
    }

    @Override
    public void onDestroy() {
        if (servicePlayerListener != null && player != null) {
            player.removeListener(servicePlayerListener);
        }
        artworkExecutor.shutdownNow();
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
