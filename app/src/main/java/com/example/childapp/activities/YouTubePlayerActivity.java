package com.example.childapp.activities;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource
        ;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.bumptech.glide.Glide;
import com.example.childapp.R;
import com.example.childapp.services.AppBlockService;
import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.workers.ReportUploadWorker;
import com.example.childapp.workers.TimeLimitWorker;
import com.example.childapp.youtube.BgPlaybackService;
import com.example.childapp.youtube.YouTubeBackend;
import com.example.childapp.youtube.YouTubeVideoAdapter;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class YouTubePlayerActivity extends AppCompatActivity {

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;
    private AudioManager audioManager;

    // Main UI Views
    private LinearLayout layoutBrand;
    private EditText etSearchQuery;
    private ImageButton btnTopSearch, btnTopRefresh, btnTopParentDashboard;
    private ChipGroup chipGroupCategories;
    private SwipeRefreshLayout swipeRefreshVideos;
    private RecyclerView rvVideoFeed;
    private ProgressBar progressLoadingFeed;
    private TextView tvEmptyFeedMessage;

    // MiniPlayer Bar
    private MaterialCardView cardMiniPlayer;
    private ImageView ivMiniThumb;
    private TextView tvMiniTitle, tvMiniChannel;
    private ImageButton btnMiniPlayPause, btnMiniNext, btnMiniClose;
    private ProgressBar progressMiniLive;

    // Fullscreen Player Overlay
    private LinearLayout layoutFullPlayerOverlay;
    private FrameLayout framePlayerContainer;
    private PlayerView fullPlayerView;
    private ProgressBar progressPlayerBuffering;
    private TextView tvGesturePill;
    private TextView tvActiveVideoTitle, tvActiveChannelName, tvActiveViewsText;
    private ImageView ivActiveChannelAvatar;
    private Button btnMinimizePlayer, btnActionQuality, btnActionSpeed, btnActionAudioOnly, btnActionDownload, btnActionPip;
    private RecyclerView rvRelatedVideos;

    // Adapters & Data
    private YouTubeVideoAdapter feedAdapter;
    private YouTubeVideoAdapter relatedAdapter;
    private final List<YouTubeBackend.VideoItemUi> homeVideos = new ArrayList<>();
    private final List<YouTubeBackend.VideoItemUi> relatedVideos = new ArrayList<>();
    private List<YouTubeBackend.VideoItemUi> historyVideos = new ArrayList<>();

    private SearchQueryHandler homeHandler;
    private Page homeNextPage;
    private boolean isLoadingMore = false;
    private int refreshCount = 0;
    private String selectedCategory = "For You";

    // Playback State
    private String activeVideoId = null;
    private String activeVideoUrl = null;
    private String activeTitle = "WevloTube";
    private String activeChannel = "";
    private String activeThumbUrl = null;
    private long activeDurationSec = 0L;
    private boolean isPlayerVisible = false;
    private boolean hasActiveMedia = false;
    private boolean isAudioOnlyMode = false;
    private boolean isFullscreen = false;
    private float currentSpeed = 1.0f;
    private String currentQualityLabel = "Auto";

    private List<YouTubeBackend.VideoQualityOption> availableQualities = new ArrayList<>();
    private String activeAudioOnlyUrl = null;
    private YouTubeBackend.VideoQualityOption lastVideoOption = null;
    private final Set<String> failedQualityLabels = new HashSet<>();

    private String bestHdVideoUrl = null;
    private String bestHdLabel = "1080p";
    private String bestMuxedUrl = null;
    private String bestAudioM4aUrl = null;

    private List<YouTubeBackend.SponsorSegment> sponsorSegments = new ArrayList<>();
    private long lastSkippedEndMs = -1L;
    private long lastBlockScreenTime = 0L;
    private float brightnessRatio = 0.5f;
    private float volumeRatio = 0.5f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);

        if (!prefsHelper.isDeviceLinked()) {
            startActivity(new Intent(this, ChildAuthActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_youtube_player);

        windowConfig();
        initCoreServices();
        bindViews();
        setupRecyclerViews();
        setupCategories();
        setupSearchAndTopActions();
        setupMiniPlayer();
        setupPlayerActions();
        handleBackNavigation();

        YouTubeBackend.init();
        ExoPlayer p = BgPlaybackService.ensurePlayer(getApplicationContext());
        setupServiceCallbacks(p);

        historyVideos = YouTubeBackend.WatchHistoryStore.load(this);
        loadHomeFeed(selectedCategory, false);
        handleIncomingIntent(getIntent());

        startPeriodicCheckLoop(p);
    }

    private void windowConfig() {
        if (getWindow() != null) {
            getWindow().setStatusBarColor(0xFF0B0B0F);
            getWindow().setNavigationBarColor(0xFF0B0B0F);
        }
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            int maxVol = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            volumeRatio = (float) audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVol;
        }
    }

    private void initCoreServices() {
        FirebaseCommandService.startService(this);
        TimeLimitWorker.schedule(this);
        ReportUploadWorker.schedule(this);
        firebaseHelper.ensureSignedIn(ok -> {
            if (ok && !isFinishing() && !isDestroyed()) {
                firebaseHelper.updateLastSeen(prefsHelper.getDeviceId());
            }
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }
    }

    private void bindViews() {
        layoutBrand = findViewById(R.id.layoutBrand);
        etSearchQuery = findViewById(R.id.etSearchQuery);
        btnTopSearch = findViewById(R.id.btnTopSearch);
        btnTopRefresh = findViewById(R.id.btnTopRefresh);
        btnTopParentDashboard = findViewById(R.id.btnTopParentDashboard);
        chipGroupCategories = findViewById(R.id.chipGroupCategories);
        swipeRefreshVideos = findViewById(R.id.swipeRefreshVideos);
        rvVideoFeed = findViewById(R.id.rvVideoFeed);
        progressLoadingFeed = findViewById(R.id.progressLoadingFeed);
        tvEmptyFeedMessage = findViewById(R.id.tvEmptyFeedMessage);

        cardMiniPlayer = findViewById(R.id.cardMiniPlayer);
        ivMiniThumb = findViewById(R.id.ivMiniThumb);
        tvMiniTitle = findViewById(R.id.tvMiniTitle);
        tvMiniChannel = findViewById(R.id.tvMiniChannel);
        btnMiniPlayPause = findViewById(R.id.btnMiniPlayPause);
        btnMiniNext = findViewById(R.id.btnMiniNext);
        btnMiniClose = findViewById(R.id.btnMiniClose);
        progressMiniLive = findViewById(R.id.progressMiniLive);

        layoutFullPlayerOverlay = findViewById(R.id.layoutFullPlayerOverlay);
        framePlayerContainer = findViewById(R.id.framePlayerContainer);
        fullPlayerView = findViewById(R.id.fullPlayerView);
        progressPlayerBuffering = findViewById(R.id.progressPlayerBuffering);
        tvGesturePill = findViewById(R.id.tvGesturePill);
        tvActiveVideoTitle = findViewById(R.id.tvActiveVideoTitle);
        tvActiveChannelName = findViewById(R.id.tvActiveChannelName);
        tvActiveViewsText = findViewById(R.id.tvActiveViewsText);
        ivActiveChannelAvatar = findViewById(R.id.ivActiveChannelAvatar);
        btnMinimizePlayer = findViewById(R.id.btnMinimizePlayer);
        btnActionQuality = findViewById(R.id.btnActionQuality);
        btnActionSpeed = findViewById(R.id.btnActionSpeed);
        btnActionAudioOnly = findViewById(R.id.btnActionAudioOnly);
        btnActionDownload = findViewById(R.id.btnActionDownload);
        btnActionPip = findViewById(R.id.btnActionPip);
        rvRelatedVideos = findViewById(R.id.rvRelatedVideos);
    }

    private void setupRecyclerViews() {
        feedAdapter = new YouTubeVideoAdapter(this::playVideoItem);
        rvVideoFeed.setLayoutManager(new LinearLayoutManager(this));
        rvVideoFeed.setAdapter(feedAdapter);

        relatedAdapter = new YouTubeVideoAdapter(this::playVideoItem);
        rvRelatedVideos.setLayoutManager(new LinearLayoutManager(this));
        rvRelatedVideos.setAdapter(relatedAdapter);

        swipeRefreshVideos.setColorSchemeColors(0xFFFF2E4C);
        swipeRefreshVideos.setProgressBackgroundColorSchemeColor(0xFF1C1C26);
        swipeRefreshVideos.setOnRefreshListener(() -> {
            refreshCount++;
            loadHomeFeed(selectedCategory, true);
        });

        rvVideoFeed.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                LinearLayoutManager lm = (LinearLayoutManager) recyclerView.getLayoutManager();
                if (lm != null && homeNextPage != null && !isLoadingMore) {
                    int total = lm.getItemCount();
                    int last = lm.findLastVisibleItemPosition();
                    if (total > 0 && last >= total - 3) {
                        loadMoreHomeFeed();
                    }
                }
            }
        });
    }

    private void setupCategories() {
        chipGroupCategories.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chipCatMusic) selectedCategory = "Music";
            else if (id == R.id.chipCatBangla) selectedCategory = "Bangla";
            else if (id == R.id.chipCatGaming) selectedCategory = "Gaming";
            else if (id == R.id.chipCatTech) selectedCategory = "Tech";
            else if (id == R.id.chipCatNews) selectedCategory = "News";
            else if (id == R.id.chipCatSports) selectedCategory = "Sports";
            else selectedCategory = "For You";

            refreshCount++;
            loadHomeFeed(selectedCategory, false);
        });
    }

    private void setupSearchAndTopActions() {
        btnTopSearch.setOnClickListener(v -> {
            if (etSearchQuery.getVisibility() == View.VISIBLE) {
                String q = etSearchQuery.getText().toString().trim();
                if (!TextUtils.isEmpty(q)) performSearch(q);
                else hideSearchInput();
            } else {
                showSearchInput();
            }
        });

        etSearchQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = etSearchQuery.getText().toString().trim();
                if (!TextUtils.isEmpty(q)) performSearch(q);
                return true;
            }
            return false;
        });

        btnTopRefresh.setOnClickListener(v -> {
            refreshCount++;
            loadHomeFeed(selectedCategory, true);
        });

        btnTopParentDashboard.setOnClickListener(v -> showParentPinPrompt());
    }

    private void showSearchInput() {
        layoutBrand.setVisibility(View.GONE);
        etSearchQuery.setVisibility(View.VISIBLE);
        etSearchQuery.requestFocus();
    }

    private void hideSearchInput() {
        etSearchQuery.setText("");
        etSearchQuery.setVisibility(View.GONE);
        layoutBrand.setVisibility(View.VISIBLE);
    }

    private void setupMiniPlayer() {
        cardMiniPlayer.setOnClickListener(v -> expandPlayerOverlay());
        btnMiniPlayPause.setOnClickListener(v -> {
            ExoPlayer p = BgPlaybackService.player;
            if (p != null) {
                if (p.isPlaying()) p.pause();
                else p.play();
                updateMiniPlayerPlayButton(p.isPlaying());
            }
        });
        btnMiniNext.setOnClickListener(v -> playNextVideo());
        btnMiniClose.setOnClickListener(v -> closePlayer());
    }

    private void setupPlayerActions() {
        btnMinimizePlayer.setOnClickListener(v -> minimizePlayerOverlay());
        btnActionQuality.setOnClickListener(v -> showQualityDialog());
        btnActionSpeed.setOnClickListener(v -> showSpeedDialog());
        btnActionAudioOnly.setOnClickListener(v -> toggleAudioOnlyMode());
        btnActionDownload.setOnClickListener(v -> showDownloadDialog());
        btnActionPip.setOnClickListener(v -> enterPipMode());
    }

    private void handleBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isFullscreen) {
                    toggleFullscreen(false);
                } else if (isPlayerVisible) {
                    minimizePlayerOverlay();
                } else if (etSearchQuery.getVisibility() == View.VISIBLE) {
                    hideSearchInput();
                    loadHomeFeed(selectedCategory, false);
                } else {
                    finish();
                }
            }
        });
    }

    private void showParentPinPrompt() {
        EditText etPin = new EditText(this);
        etPin.setHint("4-digit PIN");
        etPin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Parent Controls PIN")
                .setMessage("Enter Parent PIN to open Dashboard:")
                .setView(etPin)
                .setPositiveButton("Unlock", (d, w) -> {
                    String entered = etPin.getText().toString().trim();
                    if (entered.equals(prefsHelper.getParentPin())) {
                        Intent intent = new Intent(this, DashboardActivity.class);
                        intent.putExtra("from_parent_pin", true);
                        startActivity(intent);
                    } else {
                        Toast.makeText(this, "Incorrect PIN", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void loadHomeFeed(String category, boolean isPull) {
        if (!isPull) progressLoadingFeed.setVisibility(View.VISIBLE);
        tvEmptyFeedMessage.setVisibility(View.GONE);

        int currentRef = refreshCount;
        List<YouTubeBackend.VideoItemUi> histSnapshot = new ArrayList<>(historyVideos);

        executor.execute(() -> {
            try {
                YouTubeBackend.FeedPageResult res = YouTubeBackend.fetchHomeFeed(category, histSnapshot, currentRef);
                mainHandler.post(() -> {
                    progressLoadingFeed.setVisibility(View.GONE);
                    swipeRefreshVideos.setRefreshing(false);
                    homeVideos.clear();
                    homeVideos.addAll(res.items);
                    homeHandler = res.queryHandler;
                    homeNextPage = res.nextPage;
                    feedAdapter.setVideos(homeVideos);
                    tvEmptyFeedMessage.setVisibility(homeVideos.isEmpty() ? View.VISIBLE : View.GONE);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    progressLoadingFeed.setVisibility(View.GONE);
                    swipeRefreshVideos.setRefreshing(false);
                    Toast.makeText(this, "Feed error: " + e.getLocalizedMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void loadMoreHomeFeed() {
        if (homeHandler == null || homeNextPage == null || isLoadingMore) return;
        isLoadingMore = true;

        executor.execute(() -> {
            try {
                YouTubeBackend.FeedPageResult res = YouTubeBackend.searchVideosPage(selectedCategory);
                mainHandler.post(() -> {
                    feedAdapter.addVideos(res.items);
                    homeNextPage = res.nextPage;
                    isLoadingMore = false;
                });
            } catch (Exception ignored) {
                mainHandler.post(() -> isLoadingMore = false);
            }
        });
    }

    private void performSearch(String query) {
        progressLoadingFeed.setVisibility(View.VISIBLE);
        logYoutubeToAdmin("Searched: " + query, query, "SEARCHED");

        executor.execute(() -> {
            try {
                YouTubeBackend.FeedPageResult res = YouTubeBackend.searchVideosPage(query);
                mainHandler.post(() -> {
                    progressLoadingFeed.setVisibility(View.GONE);
                    homeVideos.clear();
                    homeVideos.addAll(res.items);
                    feedAdapter.setVideos(homeVideos);
                    tvEmptyFeedMessage.setVisibility(homeVideos.isEmpty() ? View.VISIBLE : View.GONE);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    progressLoadingFeed.setVisibility(View.GONE);
                    Toast.makeText(this, "Search error: " + e.getLocalizedMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private boolean checkParentalRestrictions(ExoPlayer player) {
        if (!prefsHelper.isDeviceLinked() || prefsHelper.isPinBypassActive(getPackageName())) {
            return false;
        }

        String reason = null;
        if (prefsHelper.isInstantBlockEnabled()) {
            reason = AppBlockService.REASON_INSTANT_BLOCK;
        } else if (isWithinAnySchedule()) {
            reason = AppBlockService.REASON_SLEEP_SCHEDULE;
        } else if (isDailyLimitExceeded()) {
            reason = AppBlockService.REASON_DAILY_LIMIT;
        }

        if (reason != null) {
            if (player != null && player.isPlaying()) player.pause();
            launchBlockScreen(reason);
            return true;
        }
        return false;
    }

    private void launchBlockScreen(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastBlockScreenTime < 1800L) return;
        lastBlockScreenTime = now;

        Intent intent = new Intent(this, BlockScreenActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra(AppBlockService.EXTRA_BLOCKED_PACKAGE, getPackageName());
        intent.putExtra(AppBlockService.EXTRA_BLOCK_REASON, reason);
        startActivity(intent);
    }

    private boolean isWithinAnySchedule() {
        if (isNowWithinTimeRange(prefsHelper.getSleepStart(), prefsHelper.getSleepEnd())) return true;
        String todayShort = new SimpleDateFormat("EEE", Locale.US).format(new Date()).toUpperCase(Locale.US);
        for (String slot : prefsHelper.getMultiSchedules()) {
            String[] parts = slot.split("\\|");
            if (parts.length >= 2) {
                String days = parts.length >= 3 ? parts[2].toUpperCase(Locale.US) : "ALL";
                if (days.contains("ALL") || days.contains(todayShort)) {
                    if (isNowWithinTimeRange(parts[0], parts[1])) return true;
                }
            }
        }
        return false;
    }

    private boolean isNowWithinTimeRange(String startStr, String endStr) {
        if (TextUtils.isEmpty(startStr) || TextUtils.isEmpty(endStr)) return false;
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.US);
            Date s = sdf.parse(startStr);
            Date e = sdf.parse(endStr);
            Calendar c = Calendar.getInstance();
            Date now = sdf.parse(String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)));
            if (s == null || e == null || now == null) return false;
            long sTime = s.getTime(), eTime = e.getTime(), nTime = now.getTime();
            if (sTime < eTime) return nTime >= sTime && nTime < eTime;
            if (sTime > eTime) return nTime >= sTime || nTime < eTime;
        } catch (Exception ignored) {}
        return false;
    }

    private boolean isDailyLimitExceeded() {
        int baseLimit = prefsHelper.getDailyLimitMin();
        if (baseLimit <= 0) return false;
        String today = AppInfoHelper.getTodayDateKey();
        long totalMin = AppInfoHelper.getTodayTotalUsageMinutes(this);
        return totalMin >= (baseLimit + prefsHelper.getTodayBonusMin(today));
    }

    private void logYoutubeToAdmin(String title, String channelOrQuery, String eventType) {
        String deviceId = prefsHelper.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;
        String today = AppInfoHelper.getTodayDateKey();
        firebaseHelper.ensureSignedIn(ok -> {
            if (ok) {
                firebaseHelper.uploadYoutubeLog(deviceId, today, title, channelOrQuery, eventType);
                checkAndReportThreat(deviceId, today, channelOrQuery, title, eventType);
            }
        });
    }

    private void checkAndReportThreat(String deviceId, String today, String partner, String text, String source) {
        String lower = text.toLowerCase(Locale.ROOT);
        String[] defaults = {"suicide", "kill", "porn", "xxx", "nude", "drug", "weed", "মরে যাব", "আত্মহত্যা", "মাদক"};
        Set<String> keywords = prefsHelper.getAlertKeywords();
        String matched = null;
        for (String kw : keywords) {
            if (!TextUtils.isEmpty(kw) && lower.contains(kw.toLowerCase(Locale.ROOT))) {
                matched = kw;
                break;
            }
        }
        if (matched == null) {
            for (String kw : defaults) {
                if (lower.contains(kw)) {
                    matched = kw;
                    break;
                }
            }
        }
        if (matched != null) {
            firebaseHelper.uploadSocialAlert(deviceId, today, "YouTube", partner, text, matched, "YOUTUBE_" + source, System.currentTimeMillis());
        }
    }
  @OptIn(markerClass = UnstableApi.class)
    private void setupServiceCallbacks(ExoPlayer p) {
        fullPlayerView.setPlayer(p);
        attachGestureDetector(fullPlayerView);

        p.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (!isAudioOnlyMode && hasActiveMedia) {
                    tryFallbackStream(p.getCurrentPosition());
                }
            }

            @Override
            public void onTracksChanged(@NonNull Tracks tracks) {
                if (!isAudioOnlyMode && hasActiveMedia && p.getPlaybackState() == Player.STATE_READY) {
                    boolean hasVideo = false;
                    boolean selectedVideo = false;
                    for (Tracks.Group g : tracks.getGroups()) {
                        if (g.getType() == C.TRACK_TYPE_VIDEO) {
                            hasVideo = true;
                            if (g.isSelected()) selectedVideo = true;
                        }
                    }
                    if (hasVideo && !selectedVideo) {
                        tryFallbackStream(p.getCurrentPosition());
                    }
                }
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                progressPlayerBuffering.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (state == Player.STATE_ENDED) {
                    markActiveVideoFinished();
                    playNextVideo();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updateMiniPlayerPlayButton(isPlaying);
                if (!isPlaying) persistCurrentPlaybackPosition();
            }
        });

        BgPlaybackService.onIsPlayingChanged = isPlaying -> mainHandler.post(() -> updateMiniPlayerPlayButton(isPlaying));
        BgPlaybackService.onCloseFromNotification = () -> mainHandler.post(this::closePlayer);
        BgPlaybackService.onNextFromNotification = () -> mainHandler.post(this::playNextVideo);
        BgPlaybackService.onPlaybackEnded = () -> mainHandler.post(() -> {
            markActiveVideoFinished();
            playNextVideo();
        });
    }

    private void startPeriodicCheckLoop(ExoPlayer p) {
        mainHandler.post(new Runnable() {
            private int tick = 0;
            @Override
            public void run() {
                if (isDestroyed() || isFinishing()) return;

                if (hasActiveMedia && p != null) {
                    long pos = Math.max(0L, p.getCurrentPosition());
                    long dur = p.getDuration() > 0 && p.getDuration() != C.TIME_UNSET
                            ? p.getDuration() : (activeDurationSec * 1000L);

                    if (dur > 0) {
                        int progressInt = (int) (((float) pos / (float) dur) * 1000f);
                        progressMiniLive.setProgress(progressInt);
                    }

                    if (p.isPlaying()) {
                        for (YouTubeBackend.SponsorSegment seg : sponsorSegments) {
                            if (pos >= seg.startMs && pos < (seg.endMs - 400) && lastSkippedEndMs != seg.endMs) {
                                lastSkippedEndMs = seg.endMs;
                                p.seekTo(seg.endMs);
                                showGesturePill("Skipped " + seg.category);
                                break;
                            }
                        }

                        if (tick % 2 == 0) {
                            checkParentalRestrictions(p);
                            if (YouTubeBackend.isShortVideo(activeVideoUrl, activeDurationSec)
                                    && !prefsHelper.isPinBypassActive(getPackageName())) {
                                String today = AppInfoHelper.getTodayDateKey();
                                prefsHelper.addTodayReelsSeconds(today, 1L);
                                long quota = prefsHelper.getReelsQuotaMin();
                                if (quota <= 0 || prefsHelper.getTodayReelsSeconds(today) >= (quota * 60L)) {
                                    p.pause();
                                    launchBlockScreen(AppBlockService.REASON_REELS_QUOTA_EXCEEDED);
                                }
                            }
                        }

                        if (tick % 10 == 0) {
                            persistCurrentPlaybackPosition();
                        }
                    }
                } else if (tick % 8 == 0) {
                    checkParentalRestrictions(p);
                }

                tick++;
                mainHandler.postDelayed(this, 500L);
            }
        });
    }

    private void playVideoItem(YouTubeBackend.VideoItemUi item) {
        ExoPlayer p = BgPlaybackService.player;
        if (checkParentalRestrictions(p)) return;

        if (YouTubeBackend.isShortVideo(item.url, item.durationSec)
                && !prefsHelper.isPinBypassActive(getPackageName())) {
            long quota = prefsHelper.getReelsQuotaMin();
            long used = prefsHelper.getTodayReelsSeconds(AppInfoHelper.getTodayDateKey());
            if (quota <= 0 || used >= (quota * 60L)) {
                launchBlockScreen(AppBlockService.REASON_REELS_QUOTA_EXCEEDED);
                return;
            }
        }
        playYouTubeById(item.id, item.title, item.channelName, item.avatarUrl, item.thumbnailUrl, item.url);
    }

    private void playYouTubeById(String videoId, String previewTitle, String previewChannel,
                                 String previewAvatar, String previewThumb, String rawUrl) {
        ExoPlayer p = BgPlaybackService.player;
        if (checkParentalRestrictions(p)) return;
        persistCurrentPlaybackPosition();

        activeVideoId = videoId;
        activeVideoUrl = rawUrl;
        activeTitle = previewTitle;
        activeChannel = previewChannel;
        activeThumbUrl = previewThumb;
        hasActiveMedia = true;
        isAudioOnlyMode = false;
        failedQualityLabels.clear();

        expandPlayerOverlay();
        tvActiveVideoTitle.setText(previewTitle);
        tvActiveChannelName.setText(previewChannel);
        tvActiveViewsText.setText("");
        progressPlayerBuffering.setVisibility(View.VISIBLE);

        if (!TextUtils.isEmpty(previewAvatar)) {
            Glide.with(this).load(previewAvatar).circleCrop().into(ivActiveChannelAvatar);
        }

        updateMiniPlayerUi(previewTitle, previewChannel, previewThumb);

        long savedPos = YouTubeBackend.WatchHistoryStore.getSavedPosition(this, videoId);

        executor.execute(() -> {
            try {
                YouTubeBackend.LoadedStreamBundle bundle = YouTubeBackend.loadStreamBundle(videoId);
                mainHandler.post(() -> {
                    if (!videoId.equals(activeVideoId)) return;

                    if (YouTubeBackend.isShortVideo(rawUrl, bundle.durationSec)
                            && !prefsHelper.isPinBypassActive(getPackageName())) {
                        long quota = prefsHelper.getReelsQuotaMin();
                        long used = prefsHelper.getTodayReelsSeconds(AppInfoHelper.getTodayDateKey());
                        if (quota <= 0 || used >= (quota * 60L)) {
                            closePlayer();
                            launchBlockScreen(AppBlockService.REASON_REELS_QUOTA_EXCEEDED);
                            return;
                        }
                    }

                    availableQualities = bundle.qualities;
                    activeAudioOnlyUrl = bundle.audioOnlyUrl;
                    relatedVideos.clear();
                    relatedVideos.addAll(bundle.relatedVideos);
                    relatedAdapter.setVideos(relatedVideos);

                    bestHdVideoUrl = bundle.bestHdVideoUrl;
                    bestHdLabel = bundle.bestHdLabel;
                    bestMuxedUrl = bundle.bestMuxedUrl;
                    bestAudioM4aUrl = bundle.bestAudioM4aUrl;

                    activeTitle = bundle.title;
                    activeChannel = bundle.channelName;
                    activeDurationSec = bundle.durationSec;
                    tvActiveVideoTitle.setText(bundle.title);
                    tvActiveChannelName.setText(bundle.channelName);
                    tvActiveViewsText.setText(bundle.viewsText);

                    if (!TextUtils.isEmpty(bundle.avatarUrl)) {
                        Glide.with(this).load(bundle.avatarUrl).circleCrop().into(ivActiveChannelAvatar);
                    }

                    updateMiniPlayerUi(bundle.title, bundle.channelName, bundle.historyItem.thumbnailUrl);
                    addOrUpdateHistory(bundle.historyItem);
                    logYoutubeToAdmin(bundle.title, bundle.channelName, "WATCHED");

                    YouTubeBackend.VideoQualityOption defaultOpt = null;
                    for (YouTubeBackend.VideoQualityOption opt : bundle.qualities) {
                        if (opt.height == 720 && opt.audioUrl != null) { defaultOpt = opt; break; }
                    }
                    if (defaultOpt == null) {
                        for (YouTubeBackend.VideoQualityOption opt : bundle.qualities) {
                            if (opt.height == 480 && opt.audioUrl != null) { defaultOpt = opt; break; }
                        }
                    }
                    if (defaultOpt == null && !bundle.qualities.isEmpty()) {
                        defaultOpt = bundle.qualities.get(0);
                    }

                    if (defaultOpt != null) {
                        startOptionInPlayer(defaultOpt, savedPos);
                        if (savedPos > 5000L) {
                            Toast.makeText(this, "Resumed from " + YouTubeBackend.formatDuration(savedPos / 1000), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (videoId.equals(activeVideoId)) {
                        progressPlayerBuffering.setVisibility(View.GONE);
                        Toast.makeText(this, "Stream error: " + e.getLocalizedMessage(), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });

        executor.execute(() -> {
            List<YouTubeBackend.SponsorSegment> segs = YouTubeBackend.fetchSponsorSegments(videoId);
            mainHandler.post(() -> {
                if (videoId.equals(activeVideoId)) {
                    sponsorSegments = segs;
                }
            });
        });
    }

    private void tryFallbackStream(long resumePos) {
        failedQualityLabels.add(currentQualityLabel);
        YouTubeBackend.VideoQualityOption fallback = null;
        for (YouTubeBackend.VideoQualityOption opt : availableQualities) {
            if (!failedQualityLabels.contains(opt.label) && (opt.audioUrl == null || opt.isHls)) {
                fallback = opt;
                break;
            }
        }
        if (fallback == null) {
            for (YouTubeBackend.VideoQualityOption opt : availableQualities) {
                if (!failedQualityLabels.contains(opt.label)) {
                    fallback = opt;
                    break;
                }
            }
        }
        if (fallback != null) {
            startOptionInPlayer(fallback, resumePos);
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private void startOptionInPlayer(YouTubeBackend.VideoQualityOption option, long resumePos) {
        lastVideoOption = option;
        isAudioOnlyMode = false;
        currentQualityLabel = option.label;
        btnActionQuality.setText("Quality (" + option.label + ")");
        btnActionAudioOnly.setText("Audio Mode");

        DefaultHttpDataSource.Factory dataSourceFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(YouTubeBackend.USER_AGENT);

        MediaSource mediaSource;
        if (option.isHls) {
            mediaSource = new HlsMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.videoUrl));
        } else if (option.audioUrl != null) {
            MediaSource vSrc = new ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.videoUrl));
            MediaSource aSrc = new ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.audioUrl));
            mediaSource = new MergingMediaSource(vSrc, aSrc);
        } else {
            mediaSource = new ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(option.videoUrl));
        }

        ExoPlayer p = BgPlaybackService.ensurePlayer(getApplicationContext());
        fullPlayerView.setPlayer(p);
        p.setTrackSelectionParameters(p.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build());
        p.setMediaSource(mediaSource);
        p.prepare();
        if (resumePos > 0) p.seekTo(resumePos);
        p.setPlaybackSpeed(currentSpeed);
        p.setPlayWhenReady(true);

        startBgService();
    }

    @OptIn(markerClass = UnstableApi.class)
    private void toggleAudioOnlyMode() {
        if (isAudioOnlyMode) {
            if (lastVideoOption != null) {
                startOptionInPlayer(lastVideoOption, BgPlaybackService.player != null ? BgPlaybackService.player.getCurrentPosition() : 0L);
            }
        } else {
            if (TextUtils.isEmpty(activeAudioOnlyUrl)) {
                Toast.makeText(this, "Audio only stream not available", Toast.LENGTH_SHORT).show();
                return;
            }
            long pos = BgPlaybackService.player != null ? BgPlaybackService.player.getCurrentPosition() : 0L;
            isAudioOnlyMode = true;
            btnActionAudioOnly.setText("Video Mode");

            DefaultHttpDataSource.Factory dataSourceFactory = new DefaultHttpDataSource.Factory()
                    .setUserAgent(YouTubeBackend.USER_AGENT);
            MediaSource aSrc = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(activeAudioOnlyUrl));

            ExoPlayer p = BgPlaybackService.ensurePlayer(getApplicationContext());
            p.setMediaSource(aSrc);
            p.prepare();
            if (pos > 0) p.seekTo(pos);
            p.setPlaybackSpeed(currentSpeed);
            p.setPlayWhenReady(true);
            startBgService();
        }
    }

    private void expandPlayerOverlay() {
        isPlayerVisible = true;
        layoutFullPlayerOverlay.setVisibility(View.VISIBLE);
        cardMiniPlayer.setVisibility(View.GONE);
    }

    private void minimizePlayerOverlay() {
        isPlayerVisible = false;
        layoutFullPlayerOverlay.setVisibility(View.GONE);
        if (hasActiveMedia) {
            cardMiniPlayer.setVisibility(View.VISIBLE);
        }
    }

    private void updateMiniPlayerUi(String title, String channel, String thumb) {
        tvMiniTitle.setText(title);
        tvMiniChannel.setText(channel);
        if (!TextUtils.isEmpty(thumb)) {
            Glide.with(this).load(thumb).centerCrop().into(ivMiniThumb);
        }
    }

    private void updateMiniPlayerPlayButton(boolean isPlaying) {
        btnMiniPlayPause.setImageResource(isPlaying
                ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
    }

    private void playNextVideo() {
        if (!relatedVideos.isEmpty()) {
            YouTubeBackend.VideoItemUi next = relatedVideos.get(0);
            Toast.makeText(this, "Up Next: " + next.title, Toast.LENGTH_SHORT).show();
            playVideoItem(next);
        }
    }

    private void closePlayer() {
        persistCurrentPlaybackPosition();
        if (isFullscreen) toggleFullscreen(false);
        ExoPlayer p = BgPlaybackService.player;
        if (p != null) {
            p.stop();
            p.clearMediaItems();
        }
        stopService(new Intent(this, BgPlaybackService.class));
        hasActiveMedia = false;
        isPlayerVisible = false;
        layoutFullPlayerOverlay.setVisibility(View.GONE);
        cardMiniPlayer.setVisibility(View.GONE);
    }

    private void persistCurrentPlaybackPosition() {
        if (TextUtils.isEmpty(activeVideoId)) return;
        ExoPlayer p = BgPlaybackService.player;
        if (p == null) return;
        long pos = p.getCurrentPosition();
        long dur = p.getDuration() > 0 && p.getDuration() != C.TIME_UNSET
                ? p.getDuration() : (activeDurationSec * 1000L);
        if (dur <= 0L) return;

        long savedPos = (pos > (dur * 0.92f)) ? 0L : ((pos > 4000L) ? pos : 0L);
        for (YouTubeBackend.VideoItemUi v : historyVideos) {
            if (v.id.equals(activeVideoId)) {
                v.lastPositionMs = savedPos;
                break;
            }
        }
        YouTubeBackend.WatchHistoryStore.saveList(this, historyVideos);
    }

    private void markActiveVideoFinished() {
        if (TextUtils.isEmpty(activeVideoId)) return;
        for (YouTubeBackend.VideoItemUi v : historyVideos) {
            if (v.id.equals(activeVideoId)) {
                v.lastPositionMs = 0L;
                break;
            }
        }
        YouTubeBackend.WatchHistoryStore.saveList(this, historyVideos);
    }

    private void addOrUpdateHistory(YouTubeBackend.VideoItemUi item) {
        historyVideos.removeIf(v -> v.id.equals(item.id));
        historyVideos.add(0, item);
        YouTubeBackend.WatchHistoryStore.saveList(this, historyVideos);
    }

    private void startBgService() {
        Intent intent = new Intent(this, BgPlaybackService.class);
        intent.setAction(BgPlaybackService.ACTION_START_OR_UPDATE);
        intent.putExtra(BgPlaybackService.EXTRA_TITLE, activeTitle);
        intent.putExtra(BgPlaybackService.EXTRA_CHANNEL, activeChannel);
        intent.putExtra(BgPlaybackService.EXTRA_THUMB_URL, activeThumbUrl != null ? activeThumbUrl : "");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attachGestureDetector(PlayerView pv) {
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                ExoPlayer p = BgPlaybackService.player;
                if (p == null) return false;
                if (e.getX() < pv.getWidth() / 2f) {
                    p.seekBack();
                    showGesturePill("-10s");
                } else {
                    p.seekForward();
                    showGesturePill("+10s");
                }
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, @NonNull MotionEvent e2, float distanceX, float distanceY) {
                if (e1 == null || Math.abs(distanceY) < Math.abs(distanceX)) return false;
                float h = Math.max(1f, pv.getHeight());
                float delta = distanceY / h;

                if (e1.getX() < pv.getWidth() / 2f) {
                    brightnessRatio = Math.max(0.05f, Math.min(1.0f, brightnessRatio + delta));
                    if (getWindow() != null) {
                        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                        lp.screenBrightness = brightnessRatio;
                        getWindow().setAttributes(lp);
                    }
                    showGesturePill("Brightness " + (int) (brightnessRatio * 100) + "%");
                } else {
                    if (audioManager != null) {
                        int maxVol = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                        volumeRatio = Math.max(0f, Math.min(1.0f, volumeRatio + delta));
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (int) (volumeRatio * maxVol), 0);
                        showGesturePill("Volume " + (int) (volumeRatio * 100) + "%");
                    }
                }
                return true;
            }
        });

        pv.setOnTouchListener((v, event) -> {
            gd.onTouchEvent(event);
            return false;
        });
    }

    private void showGesturePill(String msg) {
        tvGesturePill.setText(msg);
        tvGesturePill.setVisibility(View.VISIBLE);
        mainHandler.removeCallbacksAndMessages(tvGesturePill);
        mainHandler.postDelayed(() -> tvGesturePill.setVisibility(View.GONE), 1000L);
    }

    private void showQualityDialog() {
        if (availableQualities.isEmpty()) return;
        String[] labels = new String[availableQualities.size()];
        for (int i = 0; i < availableQualities.size(); i++) {
            labels[i] = availableQualities.get(i).label;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Stream Quality")
                .setItems(labels, (d, which) -> {
                    YouTubeBackend.VideoQualityOption opt = availableQualities.get(which);
                    long pos = BgPlaybackService.player != null ? BgPlaybackService.player.getCurrentPosition() : 0L;
                    startOptionInPlayer(opt, pos);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSpeedDialog() {
        String[] speeds = {"0.5x", "0.75x", "1.0x (Normal)", "1.25x", "1.5x", "2.0x"};
        float[] speedVals = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};

        new MaterialAlertDialogBuilder(this)
                .setTitle("Playback Speed")
                .setItems(speeds, (d, which) -> {
                    currentSpeed = speedVals[which];
                    btnActionSpeed.setText(speedVals[which] + "x Speed");
                    if (BgPlaybackService.player != null) {
                        BgPlaybackService.player.setPlaybackSpeed(currentSpeed);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showDownloadDialog() {
        List<String> opts = new ArrayList<>();
        if (bestHdVideoUrl != null && bestAudioM4aUrl != null) opts.add("HD Video (" + bestHdLabel + " MP4)");
        if (bestMuxedUrl != null) opts.add("Standard Video (360p MP4)");
        if (bestAudioM4aUrl != null) opts.add("Audio Only (M4A)");

        if (opts.isEmpty()) {
            Toast.makeText(this, "No downloadable stream available", Toast.LENGTH_SHORT).show();
            return;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Download Offline")
                .setItems(opts.toArray(new String[0]), (d, which) -> {
                    String selected = opts.get(which);
                    if (selected.startsWith("HD Video")) {
                        Toast.makeText(this, "Downloading HD...", Toast.LENGTH_SHORT).show();
                        executor.execute(() -> YouTubeBackend.downloadAndMuxHdMp4(
                                getApplicationContext(), bestHdVideoUrl, bestAudioM4aUrl, activeTitle,
                                null,
                                fileName -> mainHandler.post(() -> Toast.makeText(this, "Saved: Downloads/" + fileName, Toast.LENGTH_LONG).show()),
                                err -> mainHandler.post(() -> Toast.makeText(this, "HD Error: " + err, Toast.LENGTH_LONG).show())
                        ));
                    } else if (selected.startsWith("Standard Video")) {
                        String name = YouTubeBackend.startSystemDownload(this, bestMuxedUrl, activeTitle, "mp4");
                        Toast.makeText(this, "Downloading Downloads/" + name, Toast.LENGTH_LONG).show();
                    } else {
                        String name = YouTubeBackend.startSystemDownload(this, bestAudioM4aUrl, activeTitle, "m4a");
                        Toast.makeText(this, "Downloading Downloads/" + name, Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build());
        } else {
            Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleFullscreen(boolean enter) {
        isFullscreen = enter;
        if (enter) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            setSystemUiHidden(true);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            setSystemUiHidden(false);
        }
    }

    @SuppressWarnings("deprecation")
    private void setSystemUiHidden(boolean hide) {
        if (getWindow() == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (hide) {
                    controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(hide
                    ? (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
                    : View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String text = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) text = intent.getStringExtra(Intent.EXTRA_TEXT);
        else if (Intent.ACTION_VIEW.equals(intent.getAction())) text = intent.getDataString();

        if (!TextUtils.isEmpty(text)) {
            String videoId = YouTubeBackend.extractYouTubeVideoId(text);
            if (videoId != null) {
                playYouTubeById(videoId, "Shared Video", "", null, null, text);
            }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        ExoPlayer p = BgPlaybackService.player;
        if (p != null) {
            fullPlayerView.setPlayer(p);
        }
    }

    @Override
    protected void onStop() {
        super.onStop()
;
        persistCurrentPlaybackPosition();
        boolean isPip = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) && isInPictureInPictureMode();
        if (isPip) return;

        ExoPlayer p = BgPlaybackService.player;
        if (p != null && p.isPlaying()) {
            fullPlayerView.setPlayer(null);
        } else {
            if (p != null) p.pause();
            stopService(new Intent(this, BgPlaybackService.class));
        }
    }

    @Override
    protected void onDestroy() {
        fullPlayerView.setPlayer(null);
        BgPlaybackService.onCloseFromNotification = null;
        BgPlaybackService.onNextFromNotification = null;
        BgPlaybackService.onPlaybackEnded = null;
        BgPlaybackService.onIsPlayingChanged = null;

        ExoPlayer p = BgPlaybackService.player;
        if (p == null || !p.isPlaying()) {
            stopService(new Intent(this, BgPlaybackService.class));
        }
        executor.shutdownNow();
        super.onDestroy();
    }
}
