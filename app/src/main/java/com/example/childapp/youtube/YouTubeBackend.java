package com.example.childapp.youtube;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class YouTubeBackend {

    public static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";

    private static volatile boolean isInitialized = false;

    private static final OkHttpClient downloadClient = new OkHttpClient.Builder()
            .retryOnConnectionFailure(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    // ==================== DATA MODELS ====================

    public static class VideoItemUi {
        public final String id;
        public final String url;
        public final String title;
        public final String channelName;
        public final String thumbnailUrl;
        public final String avatarUrl;
        public final long durationSec;
        public final long viewCount;
        public final String uploadDate;
        public long lastPositionMs;

        public VideoItemUi(String id, String url, String title, String channelName,
                           String thumbnailUrl, String avatarUrl, long durationSec,
                           long viewCount, String uploadDate, long lastPositionMs) {
            this.id = id;
            this.url = url;
            this.title = title;
            this.channelName = channelName;
            this.thumbnailUrl = thumbnailUrl;
            this.avatarUrl = avatarUrl;
            this.durationSec = durationSec;
            this.viewCount = viewCount;
            this.uploadDate = uploadDate;
            this.lastPositionMs = lastPositionMs;
        }

        public float getWatchedProgress() {
            if (durationSec > 0 && lastPositionMs > 0) {
                float p = (float) lastPositionMs / (durationSec * 1000f);
                return Math.max(0f, Math.min(1f, p));
            }
            return 0f;
        }
    }

    public static class FeedPageResult {
        public final List<VideoItemUi> items;
        public final SearchQueryHandler queryHandler;
        public final Page nextPage;

        public FeedPageResult(List<VideoItemUi> items, SearchQueryHandler queryHandler, Page nextPage) {
            this.items = items;
            this.queryHandler = queryHandler;
            this.nextPage = nextPage;
        }
    }

    public static class VideoQualityOption {
        public final String label;
        public final int height;
        public final String videoUrl;
        public final String audioUrl;
        public final boolean isHls;

        public VideoQualityOption(String label, int height, String videoUrl, String audioUrl, boolean isHls) {
            this.label = label;
            this.height = height;
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.isHls = isHls;
        }
    }

    public static class SubtitleOption {
        public final String label;
        public final String url;

        public SubtitleOption(String label, String url) {
            this.label = label;
            this.url = url;
        }
    }

    public static class SubtitleCue {
        public final long startMs;
        public final long endMs;
        public final String text;

        public SubtitleCue(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }

    public static class SponsorSegment {
        public final long startMs;
        public final long endMs;
        public final String category;

        public SponsorSegment(long startMs, long endMs, String category) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.category = category;
        }
    }

    public static class LoadedStreamBundle {
        public final String title;
        public final String channelName;
        public final String avatarUrl;
        public final String viewsText;
        public final String description;
        public final long durationSec;
        public final List<VideoQualityOption> qualities;
        public final String audioOnlyUrl;
        public final List<SubtitleOption> subtitles;
        public final List<VideoItemUi> relatedVideos;
        public final String bestHdVideoUrl;
        public final String bestHdLabel;
        public final String bestMuxedUrl;
        public final String bestAudioM4aUrl;
        public final VideoItemUi historyItem;

        public LoadedStreamBundle(String title, String channelName, String avatarUrl,
                                  String viewsText, String description, long durationSec,
                                  List<VideoQualityOption> qualities, String audioOnlyUrl,
                                  List<SubtitleOption> subtitles, List<VideoItemUi> relatedVideos,
                                  String bestHdVideoUrl, String bestHdLabel, String bestMuxedUrl,
                                  String bestAudioM4aUrl, VideoItemUi historyItem) {
            this.title = title;
            this.channelName = channelName;
            this.avatarUrl = avatarUrl;
            this.viewsText = viewsText;
            this.description = description;
            this.durationSec = durationSec;
            this.qualities = qualities;
            this.audioOnlyUrl = audioOnlyUrl;
            this.subtitles = subtitles;
            this.relatedVideos = relatedVideos;
            this.bestHdVideoUrl = bestHdVideoUrl;
            this.bestHdLabel = bestHdLabel;
            this.bestMuxedUrl = bestMuxedUrl;
            this.bestAudioM4aUrl = bestAudioM4aUrl;
            this.historyItem = historyItem;
        }
    }

    // ==================== EXTRACTOR LOGIC ====================

    public static synchronized void init() {
        if (!isInitialized) {
            NewPipe.init(OkHttpDownloader.getInstance());
            isInitialized = true;
        }
    }

    public static String extractYouTubeVideoId(String url) {
        if (TextUtils.isEmpty(url)) return null;
        Uri uri = Uri.parse(url.trim());
        String host = uri.getHost();
        if (host == null) return null;
        host = host.toLowerCase(Locale.ROOT);
        if (!host.contains("youtube.com") && !host.contains("youtu.be")) return null;

        if (host.contains("youtu.be")) {
            List<String> segs = uri.getPathSegments();
            return (segs != null && !segs.isEmpty() && !TextUtils.isEmpty(segs.get(0))) ? segs.get(0) : null;
        }

        String vParam = uri.getQueryParameter("v");
        if (!TextUtils.isEmpty(vParam)) return vParam;

        List<String> segs = uri.getPathSegments();
        if (segs != null && segs.size() >= 2) {
            String first = segs.get(0);
            if ("shorts".equalsIgnoreCase(first) || "embed".equalsIgnoreCase(first) || "live".equalsIgnoreCase(first)) {
                return segs.get(1);
            }
        }
        return null;
    }

    public static boolean isShortVideo(String url, long durationSec) {
        if (!TextUtils.isEmpty(url) && url.toLowerCase(Locale.ROOT).contains("/shorts/")) return true;
        return durationSec >= 1L && durationSec <= 62L;
    }

    public static List<String> fetchSearchSuggestions(String query) {
        try {
            init();
            List<String> list = ServiceList.YouTube.getSuggestionExtractor().suggestionList(query);
            return list != null && list.size() > 8 ? list.subList(0, 8) : (list != null ? list : Collections.emptyList());
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public static FeedPageResult fetchHomeFeed(String category, List<VideoItemUi> history, int refreshCount) throws Exception {
        init();
        String query;
        if ("Music".equalsIgnoreCase(category)) {
            String[] pool = {"new hindi bollywood hits 2026", "bangla new music video 2026", "top english pop hits 2026", "lofi chill beats mix"};
            query = pool[refreshCount % pool.length];
        } else if ("Bangla".equalsIgnoreCase(category)) {
            String[] pool = {"bangla new natok 2026", "bangla song official video 2026", "bangla tech podcast 2026"};
            query = pool[refreshCount % pool.length];
        } else if ("Gaming".equalsIgnoreCase(category)) {
            String[] pool = {"pubg mobile bgmi gameplay 2026", "free fire tournament highlights", "gta 5 gaming 4k"};
            query = pool[refreshCount % pool.length];
        } else if ("Tech".equalsIgnoreCase(category)) {
            String[] pool = {"smartphone review 2026", "android tips tricks 2026", "ai tech news review"};
            query = pool[refreshCount % pool.length];
        } else if ("News".equalsIgnoreCase(category)) {
            String[] pool = {"bangladesh news today live", "world breaking news today"};
            query = pool[refreshCount % pool.length];
        } else if ("Sports".equalsIgnoreCase(category)) {
            String[] pool = {"football match highlights 2026", "cricket match highlights today"};
            query = pool[refreshCount % pool.length];
        } else {
            String[] basePool = {"latest music video hits 2026", "bangla new natok song 2026", "kids cartoon moral stories", "trending tech review 2026"};
            if (history != null && !history.isEmpty() && refreshCount > 0) {
                VideoItemUi randomItem = history.get(new java.util.Random().nextInt(history.size()));
                String ch = randomItem.channelName;
                query = (!TextUtils.isEmpty(ch) && !"YouTube".equalsIgnoreCase(ch)) ? ch + " latest" : basePool[refreshCount % basePool.length];
            } else {
                query = basePool[refreshCount % basePool.length];
            }
        }

        SearchQueryHandler handler = ServiceList.YouTube.getSearchQHFactory().fromQuery(query, Collections.singletonList("videos"), "");
        SearchInfo info = SearchInfo.getInfo(ServiceList.YouTube, handler);

        List<VideoItemUi> items = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (Object item : info.getRelatedItems()) {
            if (item instanceof StreamInfoItem) {
                VideoItemUi ui = toUiItem((StreamInfoItem) item);
                if (seenIds.add(ui.id)) items.add(ui);
            }
        }
        return new FeedPageResult(items, handler, info.getNextPage());
    }

    public static FeedPageResult searchVideosPage(String query) throws Exception {
        init();
        SearchQueryHandler handler = ServiceList.YouTube.getSearchQHFactory().fromQuery(query, Collections.singletonList("videos"), "");
        SearchInfo info = SearchInfo.getInfo(ServiceList.YouTube, handler);

        List<VideoItemUi> items = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (Object item : info.getRelatedItems()) {
            if (item instanceof StreamInfoItem) {
                VideoItemUi ui = toUiItem((StreamInfoItem) item);
                if (seenIds.add(ui.id)) items.add(ui);
            }
        }
        return new FeedPageResult(items, handler, info.getNextPage());
    }

    public static LoadedStreamBundle loadStreamBundle(String videoId) throws Exception {
        init();
        String watchUrl = "https://www.youtube.com/watch?v=" + videoId;
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl);

        AudioStream bestAudio = null;
        for (AudioStream as : info.getAudioStreams()) {
            if (as.isUrl() && (bestAudio == null || as.getAverageBitrate() > bestAudio.getAverageBitrate())) {
                bestAudio = as;
            }
        }

        AudioStream strictM4a = null;
        for (AudioStream as : info.getAudioStreams()) {
            if (as.isUrl() && as.getFormat() == MediaFormat.M4A) {
                if (strictM4a == null || as.getAverageBitrate() > strictM4a.getAverageBitrate()) {
                    strictM4a = as;
                }
            }
        }

        List<VideoQualityOption> options = new ArrayList<>();
        Set<Integer> seenHeights = new HashSet<>();

        if (bestAudio != null) {
            List<VideoStream> videoStreams = new ArrayList<>(info.getVideoOnlyStreams());
            videoStreams.sort((a, b) -> Integer.compare(parseHeight(b.getResolution()), parseHeight(a.getResolution())));

            for (VideoStream vs : videoStreams) {
                if (vs.isUrl()) {
                    int h = parseHeight(vs.getResolution());
                    if (h > 0 && seenHeights.add(h)) {
                        options.add(new VideoQualityOption(h + "p", h, vs.getContent(), bestAudio.getContent(), false));
                    }
                }
            }
        }

        for (VideoStream ms : info.getVideoStreams()) {
            if (ms.isUrl()) {
                int h = parseHeight(ms.getResolution());
                String label = h > 0 ? h + "p (Muxed)" : ms.getResolution();
                options.add(new VideoQualityOption(label, h, ms.getContent(), null, false));
            }
        }

        if (!TextUtils.isEmpty(info.getHlsUrl())) {
            options.add(new VideoQualityOption("Auto (HLS)", 0, info.getHlsUrl(), null, true));
        }

        List<SubtitleOption> subs = new ArrayList<>();
        Set<String> seenLangs = new HashSet<>();
        for (org.schabi.newpipe.extractor.stream.SubtitlesStream ss : info.getSubtitles()) {
            if (ss.getFormat() == MediaFormat.VTT && seenLangs.add(ss.getDisplayLanguageName())) {
                subs.add(new SubtitleOption(ss.getDisplayLanguageName(), ss.getContent()));
            }
        }

        List<VideoItemUi> related = new ArrayList<>();
        Set<String> relIds = new HashSet<>();
        for (Object r : info.getRelatedItems()) {
            if (r instanceof StreamInfoItem) {
                VideoItemUi ui = toUiItem((StreamInfoItem) r);
                if (relIds.add(ui.id)) related.add(ui);
            }
        }

        String thumb = "";
        if (info.getThumbnails() != null && !info.getThumbnails().isEmpty()) {
            thumb = info.getThumbnails().get(info.getThumbnails().size() - 1).getUrl();
        }
        String avatar = (info.getUploaderAvatars() != null && !info.getUploaderAvatars().isEmpty())
                ? info.getUploaderAvatars().get(0).getUrl() : null;

        String channelName = !TextUtils.isEmpty(info.getUploaderName()) ? info.getUploaderName() : "YouTube";
        String cleanDate = formatUploadDate(info.getTextualUploadDate());

        StringBuilder viewsBuilder = new StringBuilder();
        if (info.getViewCount() > 0) viewsBuilder.append(formatCount(info.getViewCount())).append(" views");
        if (!TextUtils.isEmpty(cleanDate)) {
            if (viewsBuilder.length() > 0) viewsBuilder.append("  •  ");
            viewsBuilder.append(cleanDate);
        }

        VideoItemUi histItem = new VideoItemUi(videoId, watchUrl, info.getName(), channelName,
                thumb, avatar, info.getDuration(), info.getViewCount(), cleanDate, 0L);

        VideoStream hdMp4 = null;
        for (VideoStream vs : info.getVideoOnlyStreams()) {
            if (vs.isUrl() && vs.getFormat() == MediaFormat.MPEG_4 && parseHeight(vs.getResolution()) <= 1080) {
                if (hdMp4 == null || parseHeight(vs.getResolution()) > parseHeight(hdMp4.getResolution())) {
                    hdMp4 = vs;
                }
            }
        }

        VideoStream bestMuxed = null;
        for (VideoStream ms : info.getVideoStreams()) {
            if (ms.isUrl() && (bestMuxed == null || parseHeight(ms.getResolution()) > parseHeight(bestMuxed.getResolution()))) {
                bestMuxed = ms;
            }
        }

        return new LoadedStreamBundle(
                info.getName(), channelName, avatar, viewsBuilder.toString(),
                info.getDescription() != null ? info.getDescription().getContent() : "",
                info.getDuration(), options,
                bestAudio != null ? bestAudio.getContent() : null,
                subs, related,
                (strictM4a != null && hdMp4 != null) ? hdMp4.getContent() : null,
                hdMp4 != null ? hdMp4.getResolution() : "HD",
                bestMuxed != null ? bestMuxed.getContent() : null,
                strictM4a != null ? strictM4a.getContent() : (bestAudio != null ? bestAudio.getContent() : null),
                histItem
        );
    }

    private static VideoItemUi toUiItem(StreamInfoItem item) {
        String id = extractYouTubeVideoId(item.getUrl());
        if (TextUtils.isEmpty(id)) id = item.getUrl();

        String thumb = "";
        if (item.getThumbnails() != null && !item.getThumbnails().isEmpty()) {
            thumb = item.getThumbnails().get(item.getThumbnails().size() - 1).getUrl();
        }
        String avatar = (item.getUploaderAvatars() != null && !item.getUploaderAvatars().isEmpty())
                ? item.getUploaderAvatars().get(0).getUrl() : null;

        return new VideoItemUi(
                id, item.getUrl(), item.getName(),
                !TextUtils.isEmpty(item.getUploaderName()) ? item.getUploaderName() : "YouTube",
                thumb, avatar, item.getDuration(), item.getViewCount(),
                formatUploadDate(item.getTextualUploadDate()), 0L
        );
    }

    public static String formatUploadDate(String raw) {
        if (TextUtils.isEmpty(raw)) return null;
        String trimmed = raw.trim();
        try {
            LocalDate date;
            if (trimmed.contains("T")) {
                date = OffsetDateTime.parse(trimmed).toLocalDate();
            } else if (trimmed.matches("\\d{4}-\\d{2}-\\d{2}")) {
                date = LocalDate.parse(trimmed);
            } else {
                return trimmed;
            }
            long days = Math.max(0, ChronoUnit.DAYS.between(date, LocalDate.now()));
            if (days == 0) return "Today";
            if (days == 1) return "1 day ago";
            if (days < 7) return days + " days ago";
            if (days < 30) {
                long w = days / 7;
                return w == 1 ? "1 week ago" : w + " weeks ago";
            }
            if (days < 365) {
                long m = days / 30;
                return m == 1 ? "1 month ago" : m + " months ago";
            }
            long y = days / 365;
            return y == 1 ? "1 year ago" : y + " years ago";
        } catch (Exception e) {
            return trimmed;
        }
    }

    public static int parseHeight(String resolution) {
        if (TextUtils.isEmpty(resolution)) return 0;
        Matcher m = Pattern.compile("(\\d+)").matcher(resolution);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        return 0;
    }

    public static String formatCount(long n) {
        if (n >= 1_000_000) return String.format(Locale.US, "%.1fM", n / 1_000_000.0);
        if (n >= 1_000) return String.format(Locale.US, "%.1fK", n / 1_000.0);
        return String.valueOf(n);
    }

    public static String formatDuration(long sec) {
        if (sec <= 0) return "LIVE";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    // ==================== CALLBACK INTERFACES ====================

    public interface DownloadProgressCallback {
        void onProgress(String message, float percent);
    }

    public interface DownloadDoneCallback {
        void onDone(String fileName);
    }

    public interface DownloadErrorCallback {
        void onError(String error);
    }

    // ==================== SPONSORBLOCK & DISLIKES ====================

    public static List<SponsorSegment> fetchSponsorSegments(String videoId) {
        List<SponsorSegment> list = new ArrayList<>();
        try {
            String apiUrl = "https://sponsor.ajay.app/api/skipSegments?videoID=" + videoId +
                    "&categories=%5B%22sponsor%22,%22selfpromo%22,%22interaction%22,%22intro%22,%22outro%22%5D";
            HttpURLConnection conn = (HttpURLConnection) new URL(apiUrl).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            if (conn.getResponseCode() == 200) {
                String jsonText = readStreamToString(conn.getInputStream());
                JSONArray arr = new JSONArray(jsonText);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    JSONArray seg = obj.getJSONArray("segment");
                    long startMs = (long) (seg.getDouble(0) * 1000.0);
                    long endMs = (long) (seg.getDouble(1) * 1000.0);
                    String cat = obj.optString("category", "sponsor");
                    if (endMs > startMs + 500) {
                        list.add(new SponsorSegment(startMs, endMs, cat));
                    }
                }
            }
            conn.disconnect();
        } catch (Exception ignored) {}
        return list;
    }

    public static String[] fetchDislikeStats(String videoId) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL("https://returnyoutubedislikeapi.com/votes?videoId=" + videoId).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            if (conn.getResponseCode() == 200) {
                String jsonText = readStreamToString(conn.getInputStream());
                JSONObject obj = new JSONObject(jsonText);
                String likes = formatCount(obj.optLong("likes", 0));
                String dislikes = formatCount(obj.optLong("dislikes", 0));
                conn.disconnect();
                return new String[]{likes, dislikes};
            }
            conn.disconnect();
        } catch (Exception ignored) {}
        return null;
    }

    public static List<SubtitleCue> fetchAndParseVtt(String url) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            List<SubtitleCue> result = Collections.emptyList();
            if (conn.getResponseCode() == 200) {
                String text = readStreamToString(conn.getInputStream());
                result = parseVtt(text);
            }
            conn.disconnect();
            return result;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static String readStreamToString(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int len;
        while ((len = in.read(buffer)) != -1) {
            baos.write(buffer, 0, len);
        }
        return baos.toString("UTF-8");
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[8192];
        int len;
        while ((len = in.read(buffer)) != -1) {
            out.write(buffer, 0, len);
        }
    }

    private static List<SubtitleCue> parseVtt(String vttText) {
        List<SubtitleCue> cues = new ArrayList<>();
        String[] blocks = vttText.replace("\r\n", "\n").split("\n\n");
        for (String block : blocks) {
            String[] lines = block.split("\n");
            int timeIdx = -1;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].contains("-->")) {
                    timeIdx = i;
                    break;
                }
            }
            if (timeIdx == -1) continue;
            String[] parts = lines[timeIdx].split("-->");
            if (parts.length < 2) continue;

            long startMs = parseVttTime(parts[0].trim());
            long endMs = parseVttTime(parts[1].trim().split(" ")[0]);

            StringBuilder textBuilder = new StringBuilder();
            for (int i = timeIdx + 1; i < lines.length; i++) {
                if (!lines[i].trim().isEmpty()) {
                    if (textBuilder.length() > 0) textBuilder.append("\n");
                    textBuilder.append(lines[i].replaceAll("<[^>]*>", "").trim());
                }
            }
            String cueText = textBuilder.toString();
            if (endMs > startMs && !cueText.isEmpty()) {
                cues.add(new SubtitleCue(startMs, endMs, cueText));
            }
        }
        return cues;
    }

    private static long parseVttTime(String t) {
        String clean = t.replace(",", ".").trim();
        String[] parts = clean.split(":");
        try {
            if (parts.length == 3) {
                long h = Long.parseLong(parts[0]);
                long m = Long.parseLong(parts[1]);
                long s = (long) (Double.parseDouble(parts[2]) * 1000.0);
                return (h * 3600 + m * 60) * 1000 + s;
            } else if (parts.length == 2) {
                long m = Long.parseLong(parts[0]);
                long s = (long) (Double.parseDouble(parts[1]) * 1000.0);
                return (m * 60) * 1000 + s;
            }
        } catch (Exception ignored) {}
        return 0L;
    }

    // ==================== ANTI-DROP CHUNKED HD DOWNLOADER ====================

    @SuppressLint("WakelockTimeout")
    public static void downloadAndMuxHdMp4(
            android.content.Context context,
            String videoUrl,
            String audioUrl,
            String title,
            DownloadProgressCallback onProgress,
            DownloadDoneCallback onDone,
            DownloadErrorCallback onError
    ) {
        android.os.PowerManager pm = (android.os.PowerManager) context.getSystemService(android.content.Context.POWER_SERVICE);
        android.os.PowerManager.WakeLock wakeLock = null;
        if (pm != null) {
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ChildApp:HdDownload");
            wakeLock.acquire(15 * 60 * 1000L);
        }

        File tempV = new File(context.getCacheDir(), "dl_v_" + System.currentTimeMillis() + ".mp4");
        File tempA = new File(context.getCacheDir(), "dl_a_" + System.currentTimeMillis() + ".m4a");
        File tempOut = new File(context.getCacheDir(), "dl_out_" + System.currentTimeMillis() + ".mp4");
        try {
            if (onProgress != null) onProgress.onProgress("Downloading HD Video...", 0.03f);
            downloadChunkedWithRetry(videoUrl, tempV, "Downloading Video", (msg, p) -> {
                if (onProgress != null) onProgress.onProgress(msg, p * 0.60f);
            });

            if (onProgress != null) onProgress.onProgress("Downloading Audio...", 0.62f);
            downloadChunkedWithRetry(audioUrl, tempA, "Downloading Audio", (msg, p) -> {
                if (onProgress != null) onProgress.onProgress(msg, 0.60f + p * 0.25f);
            });

            if (onProgress != null) onProgress.onProgress("Merging HD MP4...", 0.90f);
            muxVideoAndAudio(tempV.getAbsolutePath(), tempA.getAbsolutePath(), tempOut.getAbsolutePath());

            String safeName = title.replaceAll("[^a-zA-Z0-9._ -]", "_");
            if (safeName.length() > 50) safeName = safeName.substring(0, 50);
            String finalName = safeName + "_HD_" + System.currentTimeMillis() + ".mp4";
            saveFileToDownloads(context, tempOut, finalName, "video/mp4");

            if (onProgress != null) onProgress.onProgress(null, 1.0f);
            if (onDone != null) onDone.onDone(finalName);
        } catch (Exception e) {
            if (onProgress != null) onProgress.onProgress(null, 0f);
            if (onError != null) onError.onError(e.getMessage() != null ? e.getMessage() : "Download failed");
        } finally {
            tempV.delete();
            tempA.delete();
            tempOut.delete();
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }
    }

    private static long probeTotalLength(String urlStr) {
        Request probeReq = new Request.Builder()
                .url(urlStr)
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-0")
                .build();
        try (Response res = downloadClient.newCall(probeReq).execute()) {
            String contentRange = res.header("Content-Range");
            if (contentRange != null && contentRange.contains("/")) {
                String totalStr = contentRange.substring(contentRange.indexOf("/") + 1).trim();
                try {
                    long total = Long.parseLong(totalStr);
                    if (total > 0) return total;
                } catch (Exception ignored) {}
            }
            if (res.body() != null) {
                long len = res.body().contentLength();
                if (len > 0) return len;
            }
        } catch (Exception ignored) {}
        return -1L;
    }

    private static void downloadChunkedWithRetry(String urlStr, File dest, String label, DownloadProgressCallback onProgress) throws IOException {
        long totalBytes = probeTotalLength(urlStr);
        long chunkSize = 2L * 1024L * 1024L;

        if (totalBytes <= 0L) {
            int attempt = 0;
            while (true) {
                try {
                    Request req = new Request.Builder().url(urlStr).header("User-Agent", USER_AGENT).build();
                    try (Response res = downloadClient.newCall(req).execute()) {
                        if (!res.isSuccessful()) throw new IOException("HTTP " + res.code());
                        if (res.body() == null) throw new IOException("Empty stream");
                        try (FileOutputStream out = new FileOutputStream(dest, false)) {
                            copyStream(res.body().byteStream(), out);
                        }
                    }
                    return;
                } catch (IOException e) {
                    attempt++;
                    if (attempt >= 5) throw e;
                    try { Thread.sleep(600L * attempt); } catch (InterruptedException ignored) {}
                }
            }
        }

        try (FileOutputStream out = new FileOutputStream(dest, false)) {
            long offset = 0L;
            byte[] buf = new byte[16384];
            int lastPct = -1;

            while (offset < totalBytes) {
                long end = Math.min(offset + chunkSize - 1, totalBytes - 1);
                int attempt = 0;
                boolean chunkDone = false;

                while (!chunkDone) {
                    try {
                        Request req = new Request.Builder()
                                .url(urlStr)
                                .header("User-Agent", USER_AGENT)
                                .header("Range", "bytes=" + offset + "-" + end)
                                .header("Connection", "close")
                                .build();

                        try (Response res = downloadClient.newCall(req).execute()) {
                            if (!res.isSuccessful() && res.code() != 206) {
                                throw new IOException("HTTP " + res.code());
                            }
                            if (res.body() == null) throw new IOException("Empty body");

                            InputStream stream = res.body().byteStream();
                            int r;
                            while ((r = stream.read(buf)) != -1) {
                                out.write(buf, 0, r);
                                offset += r;
                                int pct = (int) ((offset * 100) / totalBytes);
                                if (pct != lastPct && pct % 3 == 0) {
                                    lastPct = pct;
                                    if (onProgress != null) onProgress.onProgress(label + ": " + pct + "%", (float) offset / (float) totalBytes);
                                }
                            }
                            chunkDone = true;
                        }
                    } catch (IOException e) {
                        attempt++;
                        if (attempt >= 6) throw e;
                        try { Thread.sleep(650L * attempt); } catch (InterruptedException ignored) {}
                    }
                }
            }
        }
    }

    private static void muxVideoAndAudio(String videoPath, String audioPath, String outPath) throws Exception {
        android.media.MediaMuxer muxer = new android.media.MediaMuxer(outPath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        android.media.MediaExtractor vExt = new android.media.MediaExtractor();
        vExt.setDataSource(videoPath);
        android.media.MediaExtractor aExt = new android.media.MediaExtractor();
        aExt.setDataSource(audioPath);

        int vOutTrack = -1;
        for (int i = 0; i < vExt.getTrackCount(); i++) {
            android.media.MediaFormat fmt = vExt.getTrackFormat(i);
            String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("video/")) {
                vExt.selectTrack(i);
                vOutTrack = muxer.addTrack(fmt);
                break;
            }
        }

        int aOutTrack = -1;
        for (int i = 0; i < aExt.getTrackCount(); i++) {
            android.media.MediaFormat fmt = aExt.getTrackFormat(i);
            String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                aExt.selectTrack(i);
                aOutTrack = muxer.addTrack(fmt);
                break;
            }
        }

        muxer.start();
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(1024 * 1024);
        android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();

        if (vOutTrack != -1) {
            while (true) {
                int size = vExt.readSampleData(buffer, 0);
                if (size < 0) break;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = vExt.getSampleTime();
                info.flags = vExt.getSampleFlags();
                muxer.writeSampleData(vOutTrack, buffer, info);
                vExt.advance();
            }
        }

        if (aOutTrack != -1) {
            while (true) {
                int size = aExt.readSampleData(buffer, 0);
                if (size < 0) break;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = aExt.getSampleTime();
                info.flags = aExt.getSampleFlags();
                muxer.writeSampleData(aOutTrack, buffer, info);
                aExt.advance();
            }
        }

        muxer.stop();
        muxer.release();
        vExt.release();
        aExt.release();
    }

    private static void saveFileToDownloads(android.content.Context context, File source, String fileName, String mimeType) throws Exception {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName);
            values.put(android.provider.MediaStore.Downloads.MIME_TYPE, mimeType);
            values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS);
            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);

            android.content.ContentResolver resolver = context.getContentResolver();
            Uri uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                try (OutputStream out = resolver.openOutputStream(uri);
                     FileInputStream in = new FileInputStream(source)) {
                    if (out != null) copyStream(in, out);
                }
                values.clear();
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
                resolver.update(uri, values, null, null);
            }
        } else {
            File dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
            dir.mkdirs();
            File dest = new File(dir, fileName);
            try (FileOutputStream out = new FileOutputStream(dest);
                 FileInputStream in = new FileInputStream(source)) {
                copyStream(in, out);
            }
        }
    }

    public static String startSystemDownload(android.content.Context context, String url, String title, String ext) {
        String safeName = title.replaceAll("[^a-zA-Z0-9._ -]", "_");
        if (safeName.length() > 50) safeName = safeName.substring(0, 50);
        String fileName = safeName + "_" + System.currentTimeMillis() + "." + ext;

        android.app.DownloadManager.Request req = new android.app.DownloadManager.Request(Uri.parse(url))
                .addRequestHeader("User-Agent", USER_AGENT)
                .setTitle(title)
                .setDescription("Downloading " + ext + "...")
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName);

        android.app.DownloadManager dm = (android.app.DownloadManager) context.getSystemService(android.content.Context.DOWNLOAD_SERVICE);
        if (dm != null) dm.enqueue(req);
        return fileName;
    }

    // ==================== WATCH HISTORY STORE ====================

    public static class WatchHistoryStore {
        private static final String PREF_NAME = "yt_history_v3";
        private static final String KEY_ITEMS = "items";

        public static List<VideoItemUi> load(android.content.Context context) {
            android.content.SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, android.content.Context.MODE_PRIVATE);
            JSONArray arr;
            try {
                arr = new JSONArray(prefs.getString(KEY_ITEMS, "[]"));
            } catch (Exception e) {
                arr = new JSONArray();
            }

            List<VideoItemUi> list = new ArrayList<>();
            Set<String> seenIds = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (id.isEmpty() || !seenIds.add(id)) continue;

                list.add(new VideoItemUi(
                        id,
                        o.optString("url", ""),
                        o.optString("title", ""),
                        o.optString("channel", "YouTube"),
                        o.optString("thumb", ""),
                        o.optString("avatar", "").isEmpty() ? null : o.optString("avatar"),
                        o.optLong("dur", 0L),
                        o.optLong("views", 0L),
                        o.optString("date", "").isEmpty() ? null : o.optString("date"),
                        o.optLong("pos", 0L)
                ));
            }
            return list;
        }

        public static void saveList(android.content.Context context, List<VideoItemUi> items) {
            JSONArray arr = new JSONArray();
            Set<String> seenIds = new HashSet<>();
            int count = 0;
            for (VideoItemUi v : items) {
                if (count >= 50) break;
                if (!seenIds.add(v.id)) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("id", v.id);
                    o.put("url", v.url);
                    o.put("title", v.title);
                    o.put("channel", v.channelName);
                    o.put("thumb", v.thumbnailUrl);
                    o.put("avatar", v.avatarUrl != null ? v.avatarUrl : "");
                    o.put("dur", v.durationSec);
                    o.put("views", v.viewCount);
                    o.put("date", v.uploadDate != null ? v.uploadDate : "");
                    o.put("pos", v.lastPositionMs);
                    arr.put(o);
                    count++;
                } catch (Exception ignored) {}
            }
            context.getSharedPreferences(PREF_NAME, android.content.Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ITEMS, arr.toString())
                    .apply();
        }

        public static long getSavedPosition(android.content.Context context, String videoId) {
            for (VideoItemUi item : load(context)) {
                if (item.id.equals(videoId)) return item.lastPositionMs;
            }
            return 0L;
        }

        public static void clear(android.content.Context context) {
            context.getSharedPreferences(PREF_NAME, android.content.Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_ITEMS)
                    .apply();
        }
    }
}
