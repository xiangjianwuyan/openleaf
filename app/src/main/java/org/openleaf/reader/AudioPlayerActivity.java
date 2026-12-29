package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.OptIn;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;

import org.openleaf.reader.core.AudioCapability;
import org.openleaf.reader.core.GaplessQueuePolicy;
import org.openleaf.reader.core.Lyrics;
import org.openleaf.reader.core.MediaSessionIdentity;
import org.openleaf.reader.core.PlaybackQueue;
import org.openleaf.reader.core.ReplayGainPolicy;
import org.openleaf.reader.core.SpeechText;
import org.openleaf.reader.core.PlayerPalette;
import org.openleaf.reader.core.UiTokens;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 本地音频播放器：借鉴 LocalPlayer的队列状态机、音频焦点四态、耳机拔出暂停设计，
 * 由 OpenLeaf 自行用原生 Java 实现；0.14.0 T02 起播放内核改为 Media3 {@link OpenLeafPlayer}。队列以稳定标识（文件路径）持久化，
 * 支持 shuffle/repeat 三态、LRC 歌词、MediaSession 媒体键，进度按 ReadingHabit 的
 * 「跳变不计时 + 余数结转」口径折算为页数计入阅读统计。
 */
@OptIn(markerClass = UnstableApi.class)
public final class AudioPlayerActivity extends Activity {
    /** debug-only 播放状态日志 tag；所有日志由 debugLog 守卫。 */
    private static final String TAG = "OL-PlaybackState";
    /** debuggable 包才输出日志；onCreate 开头由 ApplicationInfo.FLAG_DEBUGGABLE 计算一次。 */
    private boolean debugLog;
    /** 队列顺序枚举。 */
    private enum Repeat { NONE, ONE, ALL }

    private final List<String> queue = new ArrayList<>();
    private int currentIndex = -1;
    private Repeat repeat = Repeat.NONE;
    private boolean shuffled;
    private List<String> originalOrder;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean pageVisible;
    private boolean activityReleased;
    private boolean explicitStopRequested;
    private boolean tickerScheduled;
    private boolean lyricWordTickerScheduled;
    private long uiTickCount;
    private static final long LYRIC_WORD_TICK_MS = 50L;
    private OpenLeafMediaService service() { return OpenLeafMediaService.getInstance(); }
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            tickerScheduled = false;
            OpenLeafMediaService svc = service();
            if (!pageVisible || activityReleased || svc == null || !svc.isPlaying()) return;
            uiTickCount++;
            long now = svc.position();
            lastPosition = now;
            if (lyrics != null) updateLyrics(now);
            updateProgress(now);
            if (spectrumOn && spectrumVisible && spectrumView != null) {
                AudioProcessorChain chain = svc.audioChain();
                if (chain != null) { chain.refreshSpectrum(); spectrumView.setLevels(chain.drainSpectrum()); }
            }
            scheduleUiTick();
        }
    };
    /** 仅在逐字歌词播放时刷新高亮，避免把进度条和频谱也提升到高频刷新。 */
    private final Runnable lyricWordTicker = new Runnable() {
        @Override public void run() {
            lyricWordTickerScheduled = false;
            OpenLeafMediaService svc = service();
            if (!pageVisible || activityReleased || !lyricsHaveWordTimings
                    || svc == null || !svc.isPlaying()) return;
            long position = svc.position();
            lastPosition = position;
            updateLyrics(position);
            scheduleLyricWordTick();
        }
    };

    /** 0.45.0 睡眠定时：复用 TTS 的纯状态机，音频侧持有独立实例，不持久化。 */
    private final SpeechText.SleepTimer sleepTimer = new SpeechText.SleepTimer();
    private TextView sleepView;
    /** 到点后置位：阻止焦点续播与自动切歌；用户主动操作时清零。 */
    private boolean sleepFired;
    /** 独立 ticker：不塞进上方 isPlaying 守卫，暂停期间也能继续倒计时。 */
    private final Runnable sleepTicker = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            if (sleepTimer.kind() != SpeechText.SleepTimer.Kind.MINUTES) return;
            if (sleepTimer.expired(now)) {
                pausePlayback();
                sleepTimer.off();
                sleepFired = true;
                if (pageVisible && sleepView != null) sleepView.setText("睡眠：关");
                main.removeCallbacks(this); // 关掉后不再自转
                return;
            }
            refreshSleepText();
            main.postDelayed(this, 1000);
        }
    };

    private long lastPosition;
    /** 按真实 isPlaying 状态累计；页面隐藏不改变计时，暂停与缓冲立即封段。 */
    private long audioStatsMark = -1L;
    private org.openleaf.reader.core.ReadingTimeWindow audioStatsWindow;
    private org.openleaf.reader.core.PlaybackDayBuffer audioStatsBuffer = new org.openleaf.reader.core.PlaybackDayBuffer();
    private String audioStatsPath = "";
    private final Runnable audioStatsTicker = new Runnable() {
        @Override public void run() {
            if (activityReleased || audioStatsMark < 0) return;
            accumulateAudioStats();
            flushAudioStats(false);
            checkpointLocalAudio();
            if (!activityReleased && audioStatsMark >= 0) main.postDelayed(this, 60_000L);
        }
    };

    private void accumulateAudioStats() {
        if (audioStatsMark < 0) return;
        long now = SystemClock.elapsedRealtime();
        if (audioStatsWindow != null) audioStatsBuffer.add(audioStatsWindow, now);
        audioStatsMark = now;
        audioStatsWindow = new org.openleaf.reader.core.ReadingTimeWindow(now, System.currentTimeMillis(), java.time.ZoneId.systemDefault());
    }

    private void flushAudioStats(boolean force) {
        long threshold = force ? ReadingStatsStore.MIN_SECONDS : 60L;
        if (audioStatsPath.isEmpty() || audioStatsBuffer.pendingMillis() < threshold * 1000L) return;
        String name = Uri.parse(audioStatsPath).getLastPathSegment();
        var kind = org.openleaf.reader.core.ReadingLedger.Kind.AUDIO;
        String key = org.openleaf.reader.core.MediaAttribution.fileKey(audioStatsPath);
        String subject = org.openleaf.reader.core.MediaAttribution.id(kind, key);
        try {
            ReadingStatsStore store = new ReadingStatsStore(this);
            org.openleaf.reader.core.PlaybackDayBuffer.Batch batch;
            while ((batch = audioStatsBuffer.next(threshold, ReadingStatsStore.MAX_SECONDS)) != null) {
                store.recordWindow(batch.id, subject, kind, batch.seconds, key, name);
                audioStatsBuffer.complete(batch);
            }
        } catch (RuntimeException error) {
            android.util.Log.w(TAG, "Audio statistics write failed", error);
        }
    }

    private void syncAudioStats(boolean playing) {
        main.removeCallbacks(audioStatsTicker);
        accumulateAudioStats();
        audioStatsMark = -1L;
        audioStatsWindow = null;
        if (!playing) {
            flushAudioStats(true);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        audioStatsWindow = new org.openleaf.reader.core.ReadingTimeWindow(now, System.currentTimeMillis(), java.time.ZoneId.systemDefault());
        audioStatsMark = now;
        main.postDelayed(audioStatsTicker, 60_000L);
    }

    private void scheduleUiTick() {
        OpenLeafMediaService svc = service();
        if (!pageVisible || activityReleased || svc == null || !svc.isPlaying() || tickerScheduled) return;
        tickerScheduled = true;
        main.postDelayed(ticker, spectrumOn && spectrumVisible ? 100L : 1000L);
    }

    private void scheduleLyricWordTick() {
        OpenLeafMediaService svc = service();
        if (!pageVisible || activityReleased || !lyricsHaveWordTimings
                || svc == null || !svc.isPlaying() || lyricWordTickerScheduled) return;
        lyricWordTickerScheduled = true;
        main.postDelayed(lyricWordTicker, LYRIC_WORD_TICK_MS);
    }

    private void syncSpectrumActivity() {
        OpenLeafMediaService svc = service();
        boolean active = pageVisible && !activityReleased && svc != null && svc.isPlaying()
                && spectrumOn && spectrumVisible;
        AudioProcessorChain chain = svc == null ? null : svc.audioChain();
        if (chain != null) chain.setSpectrumActive(active);
        if (!active && spectrumView != null) spectrumView.setLevels(null);
    }

    private void syncPlaybackActivity(boolean refresh) {
        main.removeCallbacks(ticker);
        tickerScheduled = false;
        main.removeCallbacks(lyricWordTicker);
        lyricWordTickerScheduled = false;
        syncSpectrumActivity();
        if (pageVisible && !activityReleased) {
            if (refresh) {
                OpenLeafMediaService svc = service();
                if (svc != null && svc.mediaItemCount() > 0) {
                    long position = svc.position();
                    lastPosition = position;
                    updateProgress(position);
                    updateLyrics(position);
                    if (!preparing && !playbackError) showTrackMetadata();
                }
                updatePlaybackStatus();
                refreshSleepText();
            }
            scheduleUiTick();
            scheduleLyricWordTick();
        }
    }

    private void refreshSleepText() {
        if (!pageVisible || sleepView == null) return;
        if (sleepTimer.kind() == SpeechText.SleepTimer.Kind.MINUTES) {
            long left = sleepTimer.remainingSeconds(SystemClock.elapsedRealtime());
            sleepView.setText("睡眠：" + (left / 60) + ":" + String.format(Locale.ROOT, "%02d", left % 60));
        } else sleepView.setText("睡眠：关");
    }
    /** 切歌淡入迁到 {@link OpenLeafPlayer#startFadeIn()}（内部仍用 AudioDsp.GainRamp）。 */

    // 强调色只属于当前曲目；常规文字、工具和无封面回退色仍由界面主题提供。
    private int playbackAccent;
    private TextView titleView, subtitleView, lyricView, elapsedView, durationView, stateView, mediaKeyHint;
    private Button playButton, previousButton, nextButton, shuffleView, repeatView;
    private TextView queueLabel;
    private RecordArtwork artwork;
    private FrameLayout stageContainer;
    private LinearLayout discStage;
    private ScrollView fullLyricsScroll;
    private LinearLayout fullLyricsList;
    private final List<TextView> fullLyricsTextViews = new ArrayList<>();
    private boolean immersiveLyricsMode;
    private long lyricOffsetMs = 0L;
    private int lyricFontSp = 17;
    private int lastFullLyricIndex = -2;
    private int lastFullWordLineIndex = -2;
    private int lastFullWordIndex = -2;
    private int lastCompactLyricIndex = -2;
    private int lastCompactWordIndex = -2;
    private androidx.media3.common.MediaMetadata displayedMetadata;
    private boolean preparing, playbackError;
    private final java.util.Map<String, String> displayNames = new java.util.HashMap<>();
    private SeekBar seekBar;
    private boolean seeking;

    /** 歌词行由 core {@link Lyrics.Line} 承接（LRC / 增强 LRC / SRT / TXT）。 */
    private List<Lyrics.Line> lyrics = Collections.emptyList();
    private boolean lyricsHaveWordTimings;

    private static final String PREF = "audio_player";
    static final String EXTRA_PLAY_URIS = "play_uris";
    static final String EXTRA_PLAY_INDEX = "play_index";
    static final String EXTRA_PLAY_TITLES = "play_titles";
    private static final String KEY_QUEUE = "playback_queue";
    private static final String KEY_INDEX = "current_index";
    private static final String KEY_RESUME_URI = "resume_uri";
    private static final String KEY_RESUME_MS = "resume_position_ms";
    private String resumeUri = "";
    private long resumeMs;
    private static final String KEY_REPEAT = "repeat_mode";
    private static final String KEY_SHUFFLE = "shuffle";
    // 阶段 2-A 音效链配置
    private static final String KEY_EQ_ON = "eq_enabled";
    private static final String KEY_CLIP_ON = "clip_enabled";
    private static final String KEY_EQ_GAINS = "eq_gains";
    private static final String KEY_SPECTRUM_ON = "spectrum_enabled";
    private static final String KEY_PREAMP_DB = "preamp_db";
    private static final String KEY_STEREO_WIDTH = "stereo_width";
    private static final String KEY_LOUDNESS_ON = "loudness_enabled";
    private static final String KEY_REVERB_WET = "reverb_wet";
    // v0.73.0 ReplayGain 响度均衡配置
    private static final String KEY_RG_MODE = "replay_gain_mode";
    private static final String KEY_RG_PREAMP_DB = "replay_gain_preamp_db";
    private static final String KEY_RG_PREVENT_CLIP = "replay_gain_prevent_clip";
    // 0.43.0 播放倍速与「下一首播放」
    private static final String KEY_SPEED = "playback_speed";
    private static final int REQ_PLAY_NEXT = 1003;
    private final LocalPlaylistImport playlistImport = new LocalPlaylistImport(this, this::appendPlaylist);
    private float speed = 1f;
    private boolean eqOn, clipOn, spectrumOn, loudnessOn;
    private float preampDb = 0f;
    private float stereoWidth = 1f;
    private float reverbWet = 0f;
    private int replayGainMode = ReplayGainPolicy.MODE_OFF;
    private float replayGainPreampDb = 0f;
    private boolean replayGainPreventClipping = true;
    private final float[] eqGains = new float[org.openleaf.reader.core.AudioEq.BANDS.length];
    private SpectrumView spectrumView;
    private boolean spectrumVisible;

    private final OpenLeafMediaService.StateListener serviceListener = new OpenLeafMediaService.StateListener() {
        @Override public void onMediaItemTransition(int index, String uri) {
            if (activityReleased || isDestroyed()) return;
            if (index >= 0 && index < queue.size()) {
                currentIndex = index;
                saveState();
            }
            customLyricsUri = null;
            audioStatsPath = currentPath();
            loadLyrics(audioStatsPath);
            displayedMetadata = null;
            playbackError = false;
            preparing = false;
            if (pageVisible) {
                showTrackMetadata();
                updateQueueButtonLabel();
                syncPlaybackActivity(true);
            }
        }

        @Override public void onIsPlayingChanged(boolean playing) {
            if (activityReleased || isDestroyed()) return;
            if (playing) {
                preparing = false;
                playbackError = false;
            }
            syncAudioStats(playing);
            syncPlaybackActivity(true);
        }

        @Override public void onPlaybackStateChanged(int state) {
            if (activityReleased || isDestroyed()) return;
            if (state == Player.STATE_BUFFERING) {
                preparing = true;
            } else if (state == Player.STATE_READY) {
                preparing = false;
                playbackError = false;
                if (lyrics.isEmpty() && !currentPath().isEmpty()) loadLyrics(currentPath());
            } else if (state == Player.STATE_ENDED) {
                preparing = false;
                storeLocalAudioPosition("", 0L);
            }
            syncPlaybackActivity(true);
        }

        @Override public void onPlayerError(String reason) {
            if (activityReleased || isDestroyed()) return;
            showPlaybackError();
            Toast.makeText(AudioPlayerActivity.this, "无法播放该音频", Toast.LENGTH_SHORT).show();
        }

        @Override public void onTracksChanged() {
            if (!activityReleased && pageVisible) showTrackMetadata();
        }

        @Override public void onMetadataChanged() {
            if (!activityReleased && pageVisible) showTrackMetadata();
        }

        @Override public void onPositionDiscontinuity() {
            if (activityReleased || isDestroyed()) return;
            if (spectrumView != null) spectrumView.setLevels(null);
            syncPlaybackActivity(true);
        }

        @Override public void onReplayGainUpdated(ReplayGainPolicy.Tag tag, float effectiveDb) {
            if (!activityReleased && pageVisible) showTrackMetadata();
        }

        @Override public void onServiceReleased() {
            if (activityReleased || isDestroyed()) return;
            syncAudioStats(false);
            syncPlaybackActivity(true);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        debugLog = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        restoreState();
        buildUi();
        OpenLeafMediaService.addListener(serviceListener);
        OpenLeafMediaService.ensureStarted(this);
        showMediaKeyHintOnce();
        if (!handleIncomingMusicLibraryIntent(getIntent())) {
            syncFromRunningService();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!handleIncomingMusicLibraryIntent(intent)) {
            syncFromRunningService();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        pageVisible = true;
        syncFromRunningService();
        syncPlaybackActivity(true);
    }

    @Override protected void onStop() {
        pageVisible = false;
        OpenLeafMediaService svc = service();
        if (svc != null) lastPosition = svc.position();
        checkpointLocalAudio();
        syncPlaybackActivity(false);
        saveState();
        super.onStop();
    }

    private boolean handleIncomingMusicLibraryIntent(Intent intent) {
        if (intent == null) return false;
        ArrayList<String> incoming = intent.getStringArrayListExtra(EXTRA_PLAY_URIS);
        if (incoming == null || incoming.isEmpty()) return false;
        ArrayList<String> incomingTitles = intent.getStringArrayListExtra(EXTRA_PLAY_TITLES);
        if (incomingTitles != null) {
            int n = Math.min(incoming.size(), incomingTitles.size());
            for (int i = 0; i < n; i++) {
                String u = incoming.get(i);
                String t = incomingTitles.get(i);
                if (u != null && !u.isEmpty() && t != null && !t.trim().isEmpty()) {
                    displayNames.put(u, t.trim());
                }
            }
        }
        queue.clear();
        queue.addAll(incoming);
        int idx = Math.max(0, Math.min(intent.getIntExtra(EXTRA_PLAY_INDEX, 0), queue.size() - 1));
        currentIndex = idx;
        saveState();
        updateQueueButtonLabel();
        playCurrent();
        return true;
    }

    private void syncFromRunningService() {
        OpenLeafMediaService svc = service();
        if (svc == null || svc.mediaItemCount() <= 0) return;
        List<String> runningQueue = svc.queueSnapshot();
        if (!runningQueue.isEmpty() && GaplessQueuePolicy.shouldRebuildPlaylist(queue, runningQueue)) {
            queue.clear();
            queue.addAll(runningQueue);
        }
        int idx = svc.currentIndex();
        if (idx >= 0 && idx < queue.size()) currentIndex = idx;
        audioStatsPath = currentPath();
        if (lyrics.isEmpty() && !audioStatsPath.isEmpty()) loadLyrics(audioStatsPath);
        pushServiceConfig(svc);
        syncAudioStats(svc.isPlaying());
        updateQueueButtonLabel();
    }

    @Override protected void onDestroy() {
        activityReleased = true;
        pageVisible = false;
        OpenLeafMediaService.removeListener(serviceListener);
        main.removeCallbacks(ticker);
        tickerScheduled = false;
        main.removeCallbacks(lyricWordTicker);
        lyricWordTickerScheduled = false;
        main.removeCallbacks(sleepTicker);
        main.removeCallbacks(audioStatsTicker);
        syncAudioStats(false);
        if (explicitStopRequested) {
            OpenLeafMediaService svc = service();
            if (svc != null) svc.stopAndClose();
        }
        super.onDestroy();
    }

    @Override protected void onPause() {
        super.onPause();
        saveState();
    }

    // ---------- UI ----------

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        // v4 I2b：页面 chrome 走方向令牌；解码链/播控行为不变。
        Ui.mount(this, root, Ui.color(this, UiTokens.Role.BACKGROUND));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout page = Ui.column(this);
        int side = Ui.dp(this, 20);
        page.setPadding(side, Ui.dp(this, 4), side, Ui.dp(this, 16));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));

        LinearLayout toolbar = Ui.row(this);
        toolbar.addView(iconButton(ReadestIcons.Kind.CHEVRON_LEFT, "返回", this::finish));
        TextView nowPlaying = Ui.text(this, "正在播放", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        nowPlaying.setGravity(Gravity.CENTER);
        nowPlaying.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toolbar.addView(nowPlaying, Ui.weight());
        toolbar.addView(iconButton(ReadestIcons.Kind.MORE, "更多播放操作", this::openMoreMenu));
        page.addView(toolbar);
        Ui.gap(page, 8);

        // 主舞台：黑胶唱臂视图 与 沉浸式全屏歌词视图 点击一键切换
        stageContainer = new FrameLayout(this);
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF171716, 0xFF282522, 0xFF3B302A});
        backdrop.setCornerRadius(Ui.dp(this, 26));
        stageContainer.setBackground(backdrop);
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        int screenHeightDp = getResources().getConfiguration().screenHeightDp;
        int coverSize = landscape
                ? Ui.dp(this, Math.max(120, Math.min(168, Math.min(screenWidthDp - 64, screenHeightDp / 3))))
                : Ui.dp(this, Math.max(208, Math.min(280, screenWidthDp - 48)));
        int stageHeight = coverSize + Ui.dp(this, landscape ? 64 : 88);

        discStage = Ui.column(this);
        discStage.setGravity(Gravity.CENTER);
        int stagePadding = landscape ? 8 : 12;
        discStage.setPadding(Ui.dp(this, 12), Ui.dp(this, stagePadding), Ui.dp(this, 12), Ui.dp(this, stagePadding));
        artwork = new RecordArtwork(this);
        artwork.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        discStage.addView(artwork, new LinearLayout.LayoutParams(-1, coverSize));
        Ui.gap(discStage, 8);
        lyricView = Ui.text(this, "轻点封面切换沉浸式歌词", 14, 0xFFF3ECE4);
        lyricView.setGravity(Gravity.CENTER);
        lyricView.setMaxLines(4);
        lyricView.setLineSpacing(Ui.dp(this, 3), 1f);
        lyricView.setEllipsize(TextUtils.TruncateAt.END);
        discStage.addView(lyricView, new LinearLayout.LayoutParams(-1, -2));
        discStage.setOnClickListener(v -> toggleImmersiveLyrics());
        stageContainer.addView(discStage, new FrameLayout.LayoutParams(-1, -1));

        fullLyricsScroll = new ScrollView(this);
        fullLyricsScroll.setVisibility(View.GONE);
        fullLyricsList = Ui.column(this);
        fullLyricsList.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 24));
        fullLyricsList.setOnClickListener(v -> toggleImmersiveLyrics());
        fullLyricsScroll.addView(fullLyricsList, new ScrollView.LayoutParams(-1, -2));
        stageContainer.addView(fullLyricsScroll, new FrameLayout.LayoutParams(-1, -1));

        page.addView(stageContainer, new LinearLayout.LayoutParams(-1, stageHeight));
        Ui.gap(page, 10);
        LinearLayout metadata = Ui.column(this);
        metadata.setGravity(Gravity.CENTER_HORIZONTAL);
        titleView = Ui.title(this, "未选择音频", 19);
        titleView.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        metadata.addView(titleView);
        subtitleView = Ui.text(this, "点此选择音频文件", 13, Ui.color(this, UiTokens.Role.ACCENT));
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setPadding(0, Ui.dp(this, 3), 0, 0);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        metadata.addView(subtitleView);
        page.addView(metadata);
        Ui.gap(page, 8);
        // In portrait, use the full viewport to balance the art area and playback cluster.
        // A ScrollView still permits scrolling on short screens because these weighted gaps collapse first.
        if (!landscape) page.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout track = Ui.row(this);
        stateView = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.ACCENT));
        stateView.setGravity(Gravity.START);
        track.addView(stateView, Ui.weight());
        TextView stageSwitchHint = Ui.text(this, "点击唱片切换歌词", 11, Ui.color(this, UiTokens.Role.SECONDARY));
        stageSwitchHint.setOnClickListener(v -> toggleImmersiveLyrics());
        track.addView(stageSwitchHint);
        page.addView(track);

        seekBar = new SeekBar(this);
        seekBar.setContentDescription("播放进度");
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                seekFromControl(s.getProgress());
            }
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                elapsedView.setText(time(p));
                if (!seeking) seekFromControl(p); // 键盘或无障碍调节没有触摸结束回调
            }
        });
        page.addView(seekBar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 42)));
        LinearLayout timeRow = Ui.row(this);
        elapsedView = Ui.text(this, "00:00", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        durationView = Ui.text(this, "—", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        durationView.setGravity(Gravity.END);
        timeRow.addView(elapsedView, Ui.weight());
        // 使用已有计时标签，在进度行中间显示剩余时间，不增加短屏布局的高度。
        sleepView = Ui.text(this, "睡眠：关", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        timeRow.addView(sleepView);
        timeRow.addView(durationView, Ui.weight());
        page.addView(timeRow);
        Ui.gap(page, 8);
        if (!landscape) page.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));

        int touchSize = Ui.dp(this, 48);
        LinearLayout modes = Ui.row(this);
        modes.setGravity(Gravity.CENTER);
        shuffleView = controlIcon(ReadestIcons.Kind.SHUFFLE, "随机播放", this::toggleShuffle);
        repeatView = controlIcon(ReadestIcons.Kind.REPEAT, "循环播放", this::toggleRepeat);
        modes.addView(shuffleView, new LinearLayout.LayoutParams(touchSize, touchSize));
        modes.addView(repeatView, new LinearLayout.LayoutParams(touchSize, touchSize));
        page.addView(modes);

        LinearLayout controls = Ui.row(this);
        controls.setGravity(Gravity.CENTER);
        previousButton = controlIcon(ReadestIcons.Kind.DOUBLE_LEFT, "上一首", this::previous);
        // 首帧也由 updatePlaybackStatus 同步图标和读屏动作，避免预填“播放”跳过主键样式。
        playButton = Ui.primaryToken(this, "", this::togglePlay, null);
        playButton.setPadding(0, 0, 0, 0);
        nextButton = controlIcon(ReadestIcons.Kind.DOUBLE_RIGHT, "下一首", this::next);
        controls.addView(previousButton, new LinearLayout.LayoutParams(touchSize, touchSize));
        LinearLayout.LayoutParams playSize = new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72));
        playSize.setMarginStart(Ui.dp(this, 20));
        playSize.setMarginEnd(Ui.dp(this, 20));
        controls.addView(playButton, playSize);
        controls.addView(nextButton, new LinearLayout.LayoutParams(touchSize, touchSize));
        page.addView(controls);
        Ui.gap(page, 12);

        LinearLayout quickRow = Ui.row(this);
        addTool(quickRow, ReadestIcons.Kind.HEADPHONES, "歌词", this::openLyricsPanel);
        queueLabel = addTool(quickRow, ReadestIcons.Kind.MENU, "队列", this::openQueuePanel);
        addTool(quickRow, ReadestIcons.Kind.GEAR, "音效", this::openSoundPanel);
        page.addView(quickRow);

        mediaKeyHint = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        mediaKeyHint.setVisibility(View.GONE);
        page.addView(mediaKeyHint);

        spectrumView = new SpectrumView(this);
        spectrumView.setContentDescription("实时频谱");
        spectrumView.setVisibility(spectrumOn ? View.VISIBLE : View.GONE);
        spectrumVisible = spectrumOn;
        page.addView(spectrumView, new LinearLayout.LayoutParams(-1, Ui.dp(this, 96)));
        resetTrackUi();
        updateQueueButtonLabel();
    }

    private GradientDrawable audioShape(int color, int radius) {
        return Ui.shape(color, radius, this);
    }

    private RippleDrawable audioRipple(int color, int radius) {
        int ink = Ui.color(this, UiTokens.Role.PRIMARY);
        return new RippleDrawable(ColorStateList.valueOf(ink & 0x24FFFFFF), audioShape(color, radius), null);
    }

    private Button iconButton(ReadestIcons.Kind icon, String description, Runnable action) {
        Button button = Ui.secondaryToken(this, "", action, description);
        setCenteredIcon(button, icon, 22, Ui.color(this, UiTokens.Role.PRIMARY));
        button.setPadding(0, 0, 0, 0);
        button.setBackground(audioRipple(Ui.color(this, UiTokens.Role.SURFACE), 28));
        button.setMinimumWidth(Ui.dp(this, 48));
        button.setMinimumHeight(Ui.dp(this, 48));
        return button;
    }

    /** 前景按控件中心绘制，不受空文本的基线、字号或复合图标所在边的影响。 */
    private void setCenteredIcon(View target, ReadestIcons.Kind icon, int sizeDp, int color) {
        target.setForegroundGravity(Gravity.CENTER);
        target.setForeground(ReadestIcons.drawable(this, icon, sizeDp, color));
    }

    private Button controlIcon(ReadestIcons.Kind icon, String description, Runnable action) {
        Button button = iconButton(icon, description, action);
        int ink = Ui.color(this, UiTokens.Role.PRIMARY);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ink & 0x24FFFFFF),
                null, audioShape(ink, 24)));
        return button;
    }

    private static final class ShuffleIcon extends android.graphics.drawable.Drawable {
        private final int size;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path lines = new android.graphics.Path();

        ShuffleIcon(int size, int color) {
            this.size = size;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            lines.moveTo(3, 6);
            lines.cubicTo(10, 6, 13, 18, 21, 18);
            lines.moveTo(3, 18);
            lines.cubicTo(10, 18, 13, 6, 21, 6);
            lines.moveTo(17, 2);
            lines.lineTo(21, 6);
            lines.lineTo(17, 10);
            lines.moveTo(17, 14);
            lines.lineTo(21, 18);
            lines.lineTo(17, 22);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
            canvas.drawPath(lines, paint);
            canvas.restore();
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private TextView addTool(LinearLayout row, ReadestIcons.Kind icon, String label, Runnable action) {
        LinearLayout button = Ui.iconAction(this, "", label, false, action, label);
        // iconAction 的第一行与下方标题同宽；小字号下仍为图标留出完整高度。
        View iconView = button.getChildAt(0);
        iconView.setMinimumHeight(Ui.dp(this, 20));
        setCenteredIcon(iconView, icon, 20, Ui.color(this, UiTokens.Role.SECONDARY));
        row.addView(button, Ui.weight());
        return (TextView) button.getChildAt(1);
    }

    /**
     * 播放器主视觉：用专辑封面做中心卡片，并从同一张图生成低对比度氛围背景。
     * 这样没有额外图片资源也能得到参考图里的「封面 + 柔化背景」层次。
     */
    private static final class RecordArtwork extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect coverBounds = new Rect();
        private final RectF coverRect = new RectF();
        private final Path coverClip = new Path();
        private Bitmap coverImage, wash;
        private int atmosphere = 0xFF312A25;

        RecordArtwork(Context context) { super(context); }

        void showCover(byte[] bytes) {
            coverImage = null;
            if (bytes != null && bytes.length > 0) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (options.outWidth > 0 && options.outHeight > 0) {
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 512) {
                        options.inSampleSize *= 2;
                    }
                    options.inJustDecodeBounds = false;
                    coverImage = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                }
            }
            // 取色和背景共用缩略图。原图恰好为 24×24 时可能返回同一个对象，不能手动回收。
            wash = coverImage == null ? null : Bitmap.createScaledBitmap(coverImage, 24, 24, true);
            atmosphere = coverImage == null ? 0xFF312A25
                    : coverImage.getPixel(coverImage.getWidth() / 2, coverImage.getHeight() / 2) | 0xff000000;
            invalidate();
        }

        int atmosphereColor() {
            return atmosphere;
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth();
            float h = getHeight();
            float radius = Ui.dp(getContext(), 18);
            int red = Math.min(255, Math.round(Color.red(atmosphere) * .72f + 22));
            int green = Math.min(255, Math.round(Color.green(atmosphere) * .72f + 18));
            int blue = Math.min(255, Math.round(Color.blue(atmosphere) * .72f + 18));

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, w, h,
                    Color.rgb(red, green, blue), 0xFF111111, Shader.TileMode.CLAMP));
            c.drawRoundRect(0, 0, w, h, radius, radius, paint);
            paint.setShader(null);

            if (coverImage != null) {
                // 放大后的低分辨率封面作为氛围层，避免依赖 API 31 的 RenderEffect。
                paint.setAlpha(74);
                c.drawBitmap(wash, null, new Rect(0, 0, Math.round(w), Math.round(h)), paint);
                paint.setAlpha(255);
                paint.setShader(new LinearGradient(0, 0, 0, h,
                        0x18000000, 0xB8000000, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }

            float inset = Ui.dp(getContext(), 10);
            float artSize = Math.min(w - inset * 2, h - Ui.dp(getContext(), 8));
            float left = (w - artSize) / 2f;
            float top = Math.max(Ui.dp(getContext(), 2), (h - artSize) / 2f - Ui.dp(getContext(), 2));
            coverRect.set(left, top, left + artSize, top + artSize);

            paint.setColor(0x42000000);
            c.drawRoundRect(coverRect.left, coverRect.top + Ui.dp(getContext(), 7),
                    coverRect.right, coverRect.bottom + Ui.dp(getContext(), 7), radius, radius, paint);
            paint.setColor(0xFF24211F);
            c.drawRoundRect(coverRect, radius, radius, paint);

            if (coverImage != null) {
                int sourceWidth = coverImage.getWidth();
                int sourceHeight = coverImage.getHeight();
                float sourceScale = Math.max(artSize / sourceWidth, artSize / sourceHeight);
                int drawWidth = Math.round(sourceWidth * sourceScale);
                int drawHeight = Math.round(sourceHeight * sourceScale);
                coverBounds.set(Math.round((w - drawWidth) / 2f), Math.round((h - drawHeight) / 2f),
                        Math.round((w + drawWidth) / 2f), Math.round((h + drawHeight) / 2f));
                int save = c.save();
                coverClip.rewind();
                coverClip.addRoundRect(coverRect, radius, radius, Path.Direction.CW);
                c.clipPath(coverClip);
                paint.setAlpha(255);
                c.drawBitmap(coverImage, null, coverBounds, paint);
                c.restoreToCount(save);
            } else {
                paint.setColor(0xFFEEE7DF);
                paint.setTypeface(Typeface.create("serif", Typeface.NORMAL));
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(artSize * .25f);
                c.drawText("♪", w / 2f, h / 2f - (paint.ascent() + paint.descent()) / 2f, paint);
            }
            paint.setAlpha(255);
        }
    }

    private void pickAudio() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, 1001);
    }

    /** 0.43.0：SAF 选音频并插到当前曲目之后；request code 与尾部追加的 1001 区分。 */
    private void pickPlayNext() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, REQ_PLAY_NEXT);
    }

    /** 0.43.0：点击倍速按钮按固定档位循环，更新文案、持久化并立即作用于当前服务。 */
    private void cycleSpeed() {
        speed = PlaybackQueue.SPEEDS[PlaybackQueue.nextSpeedIndex(currentSpeedIndex())];
        saveState();
        OpenLeafMediaService svc = service();
        if (svc != null) svc.setPlaybackSpeed(speed);
    }

    /** 从 speed 反查最近档位下标；非档位值（如历史持久化的 1.1）先吸附再推进。 */
    private int currentSpeedIndex() {
        int best = 0;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < PlaybackQueue.SPEEDS.length; i++) {
            float dist = Math.abs(PlaybackQueue.SPEEDS[i] - speed);
            if (dist < bestDist) { bestDist = dist; best = i; }
        }
        return best;
    }

    /** 按钮文案；Float.toString 让 1f/2f 显示 1.0/2.0，0.75f 显示 0.75。 */
    private String speedLabel() { return "速度：" + Float.toString(speed) + "×"; }

    private void pickLyrics() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, 1002);
    }

    /**
     * 音效面板常驻说明用的能力等级：开关代表用户请求；实际生效按「EQ 有非零增益 / 限幅开 /
     * 频谱开」判定，EQ 开而五段全 0 dB 时位透明不算已处理；格式旁路只认 chain 的事实，
     * 无链时按 PCM 处理（那是用户主动全关，不是格式问题）。
     */
    private boolean hasActiveDsp() {
        return eqOn || clipOn || spectrumOn || loudnessOn
                || replayGainMode != ReplayGainPolicy.MODE_OFF
                || Math.abs(preampDb) > 1e-3f
                || Math.abs(stereoWidth - 1f) > 1e-3f
                || reverbWet > 1e-4f;
    }

    private AudioCapability.Level currentAudioCapabilityLevel() {
        boolean audibleRequested = hasActiveDsp();
        boolean audibleActually = clipOn || spectrumOn || loudnessOn
                || replayGainMode != ReplayGainPolicy.MODE_OFF
                || Math.abs(preampDb) > 1e-3f
                || Math.abs(stereoWidth - 1f) > 1e-3f
                || reverbWet > 1e-4f;
        if (eqOn) {
            for (float gain : eqGains) {
                if (Math.abs(gain) > 1e-6f) { audibleActually = true; break; }
            }
        }
        OpenLeafMediaService svc = service();
        AudioProcessorChain chain = svc == null ? null : svc.audioChain();
        boolean formatPcm = chain == null || chain.lastFormatPcm();
        return AudioCapability.classify(formatPcm, audibleRequested, audibleActually);
    }

    /** 阶段 2-A + 0.68.0 XY-Music DSP 升级：EQ 预设 + 5 段均衡 + 响度前级增益 + 声场宽度 + 峰值限幅 + 实时频谱。 */
    @androidx.media3.common.util.UnstableApi
    private void openSoundPanel() {
        if (debugLog) android.util.Log.d(TAG, "panel=effect action=open");
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 16);
        TextView capabilityNote = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        String capabilityMessage = AudioCapability.message(currentAudioCapabilityLevel());
        if (capabilityMessage.isEmpty()) capabilityNote.setVisibility(View.GONE);
        else capabilityNote.setText(capabilityMessage);
        panel.addView(capabilityNote);
        panel.addView(Ui.text(this, "均衡器与预设", 11, Ui.color(this, UiTokens.Role.SECONDARY))); // v2.2 分组小标题：不改任何控件行为
        addToggleRow(this, panel, "均衡器（5 段）", eqOn, v -> {
            eqOn = v; applyAudioChain(); saveState();
        });
        String[] names = {"60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz"};
        final SeekBar[] bars = new SeekBar[names.length];
        final TextView[] labels = new TextView[names.length];
        android.widget.HorizontalScrollView presetScroll = new android.widget.HorizontalScrollView(this);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = Ui.row(this);
        for (int p = 0; p < org.openleaf.reader.core.AudioEq.PRESET_NAMES.length; p++) {
            final int presetIdx = p;
            Button pBtn = Ui.secondaryToken(this, org.openleaf.reader.core.AudioEq.PRESET_NAMES[p], () -> {
                float[] preset = org.openleaf.reader.core.AudioEq.presetGains(presetIdx);
                System.arraycopy(preset, 0, eqGains, 0, eqGains.length);
                if (presetIdx > 0) eqOn = true;
                for (int i = 0; i < bars.length; i++) {
                    if (bars[i] != null) bars[i].setProgress(Math.round((eqGains[i] + 12f) * 10f));
                    if (labels[i] != null) labels[i].setText(names[i] + " " + String.format(Locale.ROOT, "%+.1f dB", eqGains[i]));
                }
                applyAudioChain();
                saveState();
            }, "音效预设-" + org.openleaf.reader.core.AudioEq.PRESET_NAMES[p]);
            pBtn.setSingleLine(true);
            pBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
            if (p > 0) Ui.hgap(presetRow, 6);
            presetRow.addView(pBtn, new LinearLayout.LayoutParams(-2, -2));
        }
        presetScroll.addView(presetRow);
        panel.addView(presetScroll, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 6);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            LinearLayout row = Ui.row(this);
            labels[i] = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
            labels[i].setMinWidth(Ui.dp(this, 92));
            row.addView(labels[i]);
            SeekBar bar = new SeekBar(this);
            bar.setMax(240); // -12..+12 dB，步进 0.1
            bar.setProgress(Math.round((eqGains[idx] + 12f) * 10f));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar s) { }
                public void onStopTrackingTouch(SeekBar s) { }
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    if (!fromUser) return;
                    eqGains[idx] = p / 10f - 12f;
                    labels[idx].setText(names[idx] + " " + String.format(Locale.ROOT, "%+.1f dB", eqGains[idx]));
                }
            });
            labels[i].setText(names[idx] + " " + String.format(Locale.ROOT, "%+.1f dB", eqGains[idx]));
            row.addView(bar, Ui.weight());
            panel.addView(row);
            bars[idx] = bar;
        }
        Ui.gap(panel, 6);
        panel.addView(Ui.text(this, "响度与声场（DSP 管线）", 11, Ui.color(this, UiTokens.Role.SECONDARY)));
        addToggleRow(this, panel, "自动响度归一化", loudnessOn, v -> {
            loudnessOn = v; applyAudioChain(); saveState();
        });
        LinearLayout preampRow = Ui.row(this);
        TextView preampLabel = Ui.text(this, String.format(Locale.ROOT, "前级 %+.1f dB", preampDb), 12, Ui.color(this, UiTokens.Role.SECONDARY));
        preampLabel.setMinWidth(Ui.dp(this, 92));
        SeekBar preampBar = new SeekBar(this);
        preampBar.setMax(240);
        preampBar.setProgress(Math.round((preampDb + 12f) * 10f));
        preampBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                preampDb = p / 10f - 12f;
                preampLabel.setText(String.format(Locale.ROOT, "前级 %+.1f dB", preampDb));
            }
        });
        preampRow.addView(preampLabel);
        preampRow.addView(preampBar, Ui.weight());
        panel.addView(preampRow);

        LinearLayout widthRow = Ui.row(this);
        TextView widthLabel = Ui.text(this, "声场 " + Math.round(stereoWidth * 100f) + "%", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        widthLabel.setMinWidth(Ui.dp(this, 92));
        SeekBar widthBar = new SeekBar(this);
        widthBar.setMax(150);
        widthBar.setProgress(Math.round(stereoWidth * 100f));
        widthBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                stereoWidth = p / 100f;
                widthLabel.setText("声场 " + p + "%");
            }
        });
        widthRow.addView(widthLabel);
        widthRow.addView(widthBar, Ui.weight());
        panel.addView(widthRow);

        LinearLayout reverbRow = Ui.row(this);
        TextView reverbLabel = Ui.text(this, "混响 " + Math.round(reverbWet * 100f) + "%", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        reverbLabel.setMinWidth(Ui.dp(this, 92));
        SeekBar reverbBar = new SeekBar(this);
        reverbBar.setMax(45);
        reverbBar.setProgress(Math.round(reverbWet * 100f));
        reverbBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                reverbWet = p / 100f;
                reverbLabel.setText("混响 " + p + "%");
            }
        });
        reverbRow.addView(reverbLabel);
        reverbRow.addView(reverbBar, Ui.weight());
        panel.addView(reverbRow);

        panel.addView(Ui.text(this, "ReplayGain 自动响度平衡（v0.73.0）", 11, Ui.color(this, UiTokens.Role.SECONDARY)));
        final TextView rgStatusView = Ui.text(this, replayGainStatusLine(), 12, Ui.color(this, UiTokens.Role.SECONDARY));
        final Button[] rgModeBtn = new Button[1];
        rgModeBtn[0] = Ui.secondaryToken(this, "ReplayGain 模式：" + ReplayGainPolicy.modeLabel(replayGainMode), () -> {
            replayGainMode = (replayGainMode + 1) % 3;
            rgModeBtn[0].setText("ReplayGain 模式：" + ReplayGainPolicy.modeLabel(replayGainMode));
            applyAudioChain();
            saveState();
            rgStatusView.setText(replayGainStatusLine());
        }, "切换 ReplayGain 模式");
        panel.addView(rgModeBtn[0]);
        addToggleRow(this, panel, "ReplayGain 防削波保护", replayGainPreventClipping, v -> {
            replayGainPreventClipping = v;
            applyAudioChain();
            saveState();
            rgStatusView.setText(replayGainStatusLine());
        });
        LinearLayout rgPreampRow = Ui.row(this);
        TextView rgPreampLabel = Ui.text(this, String.format(Locale.ROOT, "RG 前级 %+.1f dB", replayGainPreampDb), 12, Ui.color(this, UiTokens.Role.SECONDARY));
        rgPreampLabel.setMinWidth(Ui.dp(this, 92));
        SeekBar rgPreampBar = new SeekBar(this);
        rgPreampBar.setMax(240);
        rgPreampBar.setProgress(Math.round((replayGainPreampDb + 12f) * 10f));
        rgPreampBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                replayGainPreampDb = p / 10f - 12f;
                rgPreampLabel.setText(String.format(Locale.ROOT, "RG 前级 %+.1f dB", replayGainPreampDb));
            }
        });
        rgPreampRow.addView(rgPreampLabel);
        rgPreampRow.addView(rgPreampBar, Ui.weight());
        panel.addView(rgPreampRow);
        panel.addView(rgStatusView);
        Ui.gap(panel, 6);

        panel.addView(Ui.text(this, "动态与可视化", 11, Ui.color(this, UiTokens.Role.SECONDARY))); // v2.2 分组小标题
        addToggleRow(this, panel, "峰值限幅（softClip）", clipOn, v -> {
            clipOn = v; applyAudioChain(); saveState();
        });
        addToggleRow(this, panel, "实时频谱", spectrumOn, v -> {
            spectrumOn = v;
            spectrumVisible = v;
            if (spectrumView != null) spectrumView.setVisibility(v ? View.VISIBLE : View.GONE);
            applyAudioChain();
            saveState();
        });
        OpenLeafMediaService svc = service();
        AudioProcessorChain activeChain = svc == null ? null : svc.audioChain();
        String specLine = svc == null ? "" : svc.audioFormatSummary();
        String footerText = specLine.isEmpty()
                ? "DSP 管线：ReplayGain → 响度归一化 → 前级 → 5 段 EQ → 声场 → 混响 → 限幅"
                : "当前解码：" + specLine + (activeChain != null && activeChain.isDspActive() ? " · DSP 已启用" : "");
        panel.addView(Ui.text(this, footerText, 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        new AlertDialog.Builder(this).setTitle("音效与 DSP").setView(scroll)
                .setNegativeButton("取消", null)
                .setNeutralButton("重置", (d, w) -> {
                    java.util.Arrays.fill(eqGains, 0f);
                    preampDb = 0f;
                    stereoWidth = 1f;
                    loudnessOn = false;
                    reverbWet = 0f;
                    replayGainMode = ReplayGainPolicy.MODE_OFF;
                    replayGainPreampDb = 0f;
                    replayGainPreventClipping = true;
                    applyAudioChain();
                    saveState();
                })
                .setPositiveButton("应用", (d, w) -> {
                    for (int i = 0; i < bars.length; i++) eqGains[i] = bars[i].getProgress() / 10f - 12f;
                    preampDb = preampBar.getProgress() / 10f - 12f;
                    stereoWidth = widthBar.getProgress() / 100f;
                    reverbWet = reverbBar.getProgress() / 100f;
                    replayGainPreampDb = rgPreampBar.getProgress() / 10f - 12f;
                    applyAudioChain();
                    saveState();
                })
                .setOnDismissListener(d -> {
                    if (debugLog) android.util.Log.d(TAG, "panel=effect action=close");
                }).show();
    }

    private String replayGainStatusLine() {
        OpenLeafMediaService svc = service();
        if (svc == null) return "当前状态：" + ReplayGainPolicy.modeLabel(replayGainMode);
        return "当前状态：" + svc.currentReplayGainSummary();
    }

    // ---------- v2.2：一次点按面板与分层菜单 ----------

    private void toggleImmersiveLyrics() {
        immersiveLyricsMode = !immersiveLyricsMode;
        if (discStage != null) discStage.setVisibility(immersiveLyricsMode ? View.GONE : View.VISIBLE);
        if (fullLyricsScroll != null) fullLyricsScroll.setVisibility(immersiveLyricsMode ? View.VISIBLE : View.GONE);
        if (immersiveLyricsMode) {
            lastFullLyricIndex = -2;
            OpenLeafMediaService svc = service();
            renderFullLyricsStage(svc == null ? lastPosition : svc.position());
        }
    }

    private void renderFullLyricsStage(long position) {
        if (fullLyricsList == null) return;
        fullLyricsList.removeAllViews();
        fullLyricsTextViews.clear();
        if (lyrics.isEmpty()) {
            TextView empty = Ui.text(this, "暂无歌词\n轻点此处返回唱片视图，或点击「⋯」导入歌词", 15, 0xCCEDE5DC);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(Ui.dp(this, 6), 1f);
            empty.setPadding(0, Ui.dp(this, 72), 0, Ui.dp(this, 72));
            fullLyricsList.addView(empty);
            lastFullWordLineIndex = -2;
            lastFullWordIndex = -2;
            return;
        }
        boolean timed = lyrics.get(0).timeMs >= 0;
        int active = timed ? lyricIndex(position + lyricOffsetMs) : -1;
        lastFullLyricIndex = active;
        View activeRowView = null;
        for (int i = 0; i < lyrics.size(); i++) {
            Lyrics.Line line = lyrics.get(i);
            boolean isActive = i == active;
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 4), Ui.dp(this, 7), Ui.dp(this, 4), Ui.dp(this, 7));
            View bar = new View(this);
            bar.setBackgroundColor(isActive ? 0xFFE05246 : 0x00000000);
            row.addView(bar, new LinearLayout.LayoutParams(Ui.dp(this, 3), Ui.dp(this, isActive ? 26 : 16)));
            Ui.hgap(row, 10);
            TextView tv = Ui.text(this, line.text, isActive ? lyricFontSp + 2 : lyricFontSp,
                    isActive ? 0xFFFFFFFF : 0xAAEDE5DC);
            tv.setText(highlightedLyricText(line, position, isActive));
            if (isActive) tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setLineSpacing(Ui.dp(this, 4), 1f);
            row.addView(tv, Ui.weight());
            fullLyricsTextViews.add(tv);
            if (timed) {
                row.setOnClickListener(v -> seekToLyric(line));
            } else {
                row.setOnClickListener(v -> toggleImmersiveLyrics());
            }
            fullLyricsList.addView(row);
            if (isActive) activeRowView = row;
        }
        if (activeRowView != null && fullLyricsScroll != null) {
            final View focus = activeRowView;
            fullLyricsScroll.post(() -> fullLyricsScroll.smoothScrollTo(0, Math.max(0, focus.getTop() - Ui.dp(this, 88))));
        }
        lastFullWordLineIndex = active;
        lastFullWordIndex = active >= 0
                ? lyrics.get(active).activeWordIndex(position + lyricOffsetMs) : -1;
    }

    /** 圆形快捷按钮 + 功能列表式底部操作面板（参考现代音乐播放器交互）。 */
    private void openMoreMenu() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout sheet = Ui.column(this);
        Ui.pad(sheet, 16);

        // 顶部歌曲摘要卡片
        LinearLayout headerCard = Ui.groupCard(this);
        Ui.pad(headerCard, 12);
        TextView tName = Ui.title(this, titleView == null ? "当前音频" : titleView.getText().toString(), 15);
        tName.setSingleLine(true);
        tName.setEllipsize(TextUtils.TruncateAt.END);
        TextView tSub = Ui.text(this, subtitleView == null ? "" : subtitleView.getText().toString(), 12,
                Ui.color(this, UiTokens.Role.SECONDARY));
        tSub.setSingleLine(true);
        tSub.setEllipsize(TextUtils.TruncateAt.END);
        headerCard.addView(tName);
        Ui.gap(headerCard, 2);
        headerCard.addView(tSub);
        sheet.addView(headerCard);
        Ui.gap(sheet, 12);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).setNegativeButton("关闭", null).create();

        // 快捷圆角胶囊行（歌词偏移 / 倍速 / 睡眠 / 关联歌词）
        LinearLayout quickGrid = Ui.row(this);
        quickGrid.addView(Ui.secondaryToken(this, "歌词偏移", () -> {
            dialog.dismiss();
            lyricOffsetMs = lyricOffsetMs >= 2000L ? -2000L : lyricOffsetMs + 500L;
            Toast.makeText(this, "歌词偏移：" + (lyricOffsetMs >= 0 ? "+" : "") + (lyricOffsetMs / 1000f) + " 秒", Toast.LENGTH_SHORT).show();
            OpenLeafMediaService svc = service();
            updateLyrics(svc == null ? lastPosition : svc.position());
        }, "调节歌词时间偏移"), Ui.weight());
        Ui.hgap(quickGrid, 6);
        quickGrid.addView(Ui.secondaryToken(this, speedLabel().replace("速度：", ""), () -> {
            cycleSpeed();
            Toast.makeText(this, speedLabel(), Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        }, "切换播放倍速"), Ui.weight());
        Ui.hgap(quickGrid, 6);
        quickGrid.addView(Ui.secondaryToken(this, "关联歌词", () -> {
            dialog.dismiss();
            pickLyrics();
        }, "选择歌词文件"), Ui.weight());
        sheet.addView(quickGrid);
        Ui.gap(sheet, 12);

        // 功能列表卡片
        LinearLayout menuCard = Ui.groupCard(this);
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.BOOK_OPEN, "沉浸式歌词", immersiveLyricsMode ? "已开启 · 点击切回黑胶唱片" : "已关闭 · 点击全屏浏览歌词", () -> {
            dialog.dismiss();
            toggleImmersiveLyrics();
        }, "切换沉浸式歌词"));
        menuCard.addView(Ui.rule(this));
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.FONT_A, "歌词字号", lyricFontSp + " 号 · 点击循环切换（15 / 17 / 20 / 22）", () -> {
            lyricFontSp = lyricFontSp == 15 ? 17 : lyricFontSp == 17 ? 20 : lyricFontSp == 20 ? 22 : 15;
            Toast.makeText(this, "歌词字号已调整为 " + lyricFontSp + " 号", Toast.LENGTH_SHORT).show();
            OpenLeafMediaService svc = service();
            if (immersiveLyricsMode) renderFullLyricsStage(svc == null ? lastPosition : svc.position());
            dialog.dismiss();
        }, "调整歌词字号"));
        menuCard.addView(Ui.rule(this));
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.GEAR, "音效与 DSP", (eqOn || loudnessOn || reverbWet > 0.01f || replayGainMode != ReplayGainPolicy.MODE_OFF) ? "已开启 · 均衡器/响度/ReplayGain" : "未开启 · 点击配置", () -> {
            dialog.dismiss();
            openSoundPanel();
        }, "打开音效与 DSP 面板"));
        menuCard.addView(Ui.rule(this));
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.CLOCK, sleepLabel(), "点击切换（关 / 15 分 / 30 分）", () -> {
            cycleSleepFromMore();
            dialog.dismiss();
        }, "切换睡眠定时"));
        menuCard.addView(Ui.rule(this));
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.PLUS, "添加音频 / 下一首播放", "从本机选择新音频加入当前队列", () -> {
            dialog.dismiss();
            pickAudio();
        }, "添加音频文件"));
        menuCard.addView(Ui.rule(this));
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.SPARKLES, "音频与歌词扩展包槽", "管理歌词匹配、封面与自定义 DSP 扩展", () -> {
            dialog.dismiss();
            startActivity(new Intent(this, ExtensionPackActivity.class));
        }, "打开音频与歌词扩展包管理"));
        menuCard.addView(Ui.rule(this));
        menuCard.addView(Ui.groupRow(this, ReadestIcons.Kind.STOP, MediaSessionIdentity.AUDIO.stopLabel() + "并退出", "结束本次音频播放并返回", () -> {
            dialog.dismiss();
            explicitStopRequested = true;
            finish();
        }, "停止并退出"));
        sheet.addView(menuCard);

        scroll.addView(sheet);
        dialog.show();
    }

    /** 睡眠 label 直接读常驻 sleepView 文案；无定时器/关闭态显示「关」，否则显示剩余时间。 */
    private String sleepLabel() {
        String text = sleepView == null ? "" : sleepView.getText().toString();
        String state = text.startsWith("睡眠：") ? text.substring("睡眠：".length()) : text;
        // v4 I2：定时器点名对象，避免与听书（TTS）会话混淆。
        if (state.isEmpty() || state.contains("关")) {
            return "睡眠定时（" + MediaSessionIdentity.AUDIO.objectLabel() + "·关）";
        }
        return "睡眠定时（" + MediaSessionIdentity.AUDIO.objectLabel() + "·" + state + "剩余）";
    }

    /** 更多菜单里的睡眠项：关→15→30→关，仅复用已有 setSleep/cancelSleep，不碰播放器。 */
    private void cycleSleepFromMore() {
        // 倒计时过半后，30 分钟档的下一次点击仍应关闭，而非重新开始 30 分钟。
        switch (sleepTimer.configuredMinutes()) {
            case 0 -> setSleep(15);
            case 15 -> setSleep(30);
            default -> cancelSleep();
        }
    }

    /** 队列按钮 label 随队列长度更新；只读 UI，不改队列顺序、不重建播放器。 */
    private void updateQueueButtonLabel() {
        if (queueLabel != null) queueLabel.setText("队列 · " + queue.size());
        updatePlaybackStatus();
    }

    /** 选中时在原 48dp 热区内增加实心圆，让开关状态不只靠色相区分。 */
    private void modeIcon(Button button, ReadestIcons.Kind kind, boolean active) {
        int ink = Ui.color(this, active ? UiTokens.Role.ON_ACCENT : UiTokens.Role.SECONDARY);
        button.setSelected(active);
        setCenteredIcon(button, kind, 22, ink);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ink & 0x24FFFFFF),
                active ? new android.graphics.drawable.InsetDrawable(audioShape(playbackAccent, 18), Ui.dp(this, 6)) : null,
                audioShape(ink, 24)));
    }

    private void updateModeLabels() {
        boolean repeating = repeat != Repeat.NONE;
        modeIcon(shuffleView, ReadestIcons.Kind.SHUFFLE, shuffled);
        shuffleView.setContentDescription("随机播放：" + (shuffled ? "开" : "关"));
        modeIcon(repeatView, repeat == Repeat.ONE ? ReadestIcons.Kind.REPEAT_ONE : ReadestIcons.Kind.REPEAT, repeating);
        repeatView.setContentDescription("循环播放：" + (repeat == Repeat.ONE ? "单曲" : repeating ? "全部" : "关"));
    }

    private void resetTrackUi() {
        boolean selected = !currentPath().isEmpty();
        titleView.setText(selected ? displayName(currentPath()) : "未选择音频");
        subtitleView.setText(selected ? "本地音频文件" : "点此选择音频文件");
        subtitleView.setOnClickListener(selected ? null : v -> pickAudio());
        subtitleView.setClickable(!selected);
        subtitleView.setFocusable(!selected);
        subtitleView.setContentDescription(selected ? "本地音频文件" : "选择本地音频文件");
        subtitleView.setTextColor(Ui.color(this, selected ? UiTokens.Role.SECONDARY : UiTokens.Role.ACCENT));
        displayedMetadata = null;
        showArtwork(null);
        updateLyrics(0L);
        seekBar.setMax(1);
        seekBar.setProgress(0);
        seekBar.setEnabled(false);
        elapsedView.setText("00:00");
        durationView.setText("—");
        updatePlaybackStatus();
    }

    private String playbackStatus() {
        OpenLeafMediaService svc = service();
        if (playbackError) return "无法播放";
        if (preparing) return "正在打开";
        if (svc != null && svc.isPlaying()) return "正在播放";
        if (svc != null && svc.mediaItemCount() > 0) return "已暂停";
        if (!currentPath().isEmpty()) return "待播放";
        return "未播放";
    }

    /** 只刷新现有会话的 UI；同时覆盖焦点、线控与睡眠导致的播放状态变化。 */
    private void updatePlaybackStatus() {
        OpenLeafMediaService svc = service();
        boolean playing = svc != null && svc.isPlaying();
        String action = playing ? "暂停" : playbackError ? "重试播放" : "播放";
        if (!TextUtils.equals(playButton.getContentDescription(), action)) {
            setCenteredIcon(playButton, playing ? ReadestIcons.Kind.PAUSE : ReadestIcons.Kind.PLAY,
                    26, Ui.color(this, UiTokens.Role.ON_ACCENT));
            playButton.setContentDescription(action);
        }
        playButton.setEnabled(!queue.isEmpty() && !preparing);
        playButton.setAlpha(playButton.isEnabled() ? 1f : .52f);
        previousButton.setEnabled(!queue.isEmpty());
        nextButton.setEnabled(!queue.isEmpty());
        previousButton.setAlpha(previousButton.isEnabled() ? 1f : .52f);
        nextButton.setAlpha(nextButton.isEnabled() ? 1f : .52f);
        String state = playbackStatus();
        if (!TextUtils.equals(stateView.getText(), state)) stateView.setText(state);
    }

    @androidx.media3.common.util.UnstableApi
    private void showTrackMetadata() {
        OpenLeafMediaService svc = service();
        if (svc == null) return;
        androidx.media3.common.MediaMetadata metadata = svc.currentMetadata();
        String spec = svc.audioFormatSummary();
        boolean coverChanged = displayedMetadata == null
                || !Arrays.equals(metadata.artworkData, displayedMetadata.artworkData);
        displayedMetadata = metadata;
        String curPath = currentPath();
        boolean isCue = org.openleaf.reader.core.CueSheetParser.parseClipUri(curPath) != null;
        CharSequence resolvedTitle = (isCue && displayNames.containsKey(curPath))
                ? displayName(curPath)
                : (TextUtils.isEmpty(metadata.title) ? displayName(curPath) : metadata.title);
        titleView.setText(resolvedTitle);
        CharSequence artist = TextUtils.isEmpty(metadata.artist) ? metadata.albumArtist : metadata.artist;
        String baseSub = TextUtils.isEmpty(artist) ? "本地音频文件" : artist.toString();
        StringBuilder sub = new StringBuilder(baseSub);
        if (isCue) sub.append(" · CUE 分轨");
        if (!spec.isEmpty()) sub.append(" · ").append(spec);
        if (replayGainMode != ReplayGainPolicy.MODE_OFF && Math.abs(svc.currentReplayGainDb()) > 0.05f) {
            sub.append(" · RG ").append(String.format(Locale.ROOT, "%+.1fdB", svc.currentReplayGainDb()));
        }
        subtitleView.setText(sub.toString());
        if (coverChanged) showArtwork(metadata.artworkData);
    }

    /** 换曲清空和封面到达共用入口，即使播放动作没变也要更新所有带色控件。 */
    private void showArtwork(byte[] data) {
        artwork.showCover(data);
        int[] pixels = null;
        if (artwork.wash != null) {
            pixels = new int[24 * 24];
            artwork.wash.getPixels(pixels, 0, 24, 0, 0, 24, 24);
        }
        int onAccent = Ui.color(this, UiTokens.Role.ON_ACCENT);
        playbackAccent = PlayerPalette.accent(pixels, Ui.color(this, UiTokens.Role.BACKGROUND),
                onAccent, Ui.color(this, UiTokens.Role.PRIMARY));
        playButton.setBackground(new RippleDrawable(ColorStateList.valueOf(onAccent & 0x24FFFFFF),
                audioShape(playbackAccent, 36), null));
        setCenteredIcon(previousButton, ReadestIcons.Kind.DOUBLE_LEFT, 22, playbackAccent);
        setCenteredIcon(nextButton, ReadestIcons.Kind.DOUBLE_RIGHT, 22, playbackAccent);
        ColorStateList tint = ColorStateList.valueOf(playbackAccent);
        seekBar.setProgressTintList(tint);
        seekBar.setThumbTintList(tint);
        updateModeLabels();

        int base = artwork.atmosphereColor();
        int top = blendColor(base, 0xFF161616, .52f);
        int middle = blendColor(base, 0xFF24201E, .30f);
        int bottom = blendColor(base, 0xFF0F1010, .66f);
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{top, middle, bottom});
        backdrop.setCornerRadius(Ui.dp(this, 26));
        stageContainer.setBackground(backdrop);
    }

    private static int blendColor(int from, int to, float amount) {
        float t = Math.max(0f, Math.min(1f, amount));
        return Color.rgb(
                Math.round(Color.red(from) * (1f - t) + Color.red(to) * t),
                Math.round(Color.green(from) * (1f - t) + Color.green(to) * t),
                Math.round(Color.blue(from) * (1f - t) + Color.blue(to) * t));
    }

    /** 歌词面板支持带时间轴逐行点击跳转，以及纯文本阅读。 */
    private void openLyricsPanel() {
        if (debugLog) android.util.Log.d(TAG, "panel=lyrics action=open");
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = Ui.column(this);
        Ui.pad(list, 14);
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle("歌词")
                .setPositiveButton(lyrics.isEmpty() ? "导入歌词" : "更换歌词", (d, w) -> pickLyrics())
                .setNegativeButton("关闭", null)
                .setOnDismissListener(d -> {
                    if (debugLog) android.util.Log.d(TAG, "panel=lyrics action=close");
                });
        if (lyrics.isEmpty()) {
            TextView empty = Ui.text(this, "暂无歌词。可从设备选择 .lrc、.srt 或 .txt 文件，或通过本地音乐库为歌曲写入内嵌歌词。", 14, Ui.color(this, UiTokens.Role.SECONDARY));
            empty.setLineSpacing(Ui.dp(this, 4), 1f);
            list.addView(empty);
            scroll.addView(list);
            builder.setView(scroll).show();
            return;
        }
        boolean timed = lyrics.get(0).timeMs >= 0;
        OpenLeafMediaService svcForLyrics = service();
        long position = svcForLyrics == null ? lastPosition : svcForLyrics.position();
        int activeLine = timed ? lyricIndex(position + lyricOffsetMs) : -1;
        TextView hint = Ui.text(this, timed ? "点击任意带时间轴歌词可跳转到该句播放" : "纯文本歌词 · 无时间轴", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        list.addView(hint);
        Ui.gap(list, 8);
        AlertDialog dialog = builder.setView(scroll).create();
        int primary = Ui.color(this, UiTokens.Role.PRIMARY);
        int secondary = Ui.color(this, UiTokens.Role.SECONDARY);
        int accent = Ui.color(this, UiTokens.Role.ACCENT);
        int soft = Ui.color(this, UiTokens.Role.SOFT);
        TextView activeView = null;
        for (int i = 0; i < lyrics.size(); i++) {
            Lyrics.Line line = lyrics.get(i);
            boolean isActive = i == activeLine;
            TextView row = Ui.text(this,
                    timed ? (isActive ? "▶ " : "") + time(line.timeMs) + "  " + line.text : line.text,
                    isActive ? 16 : 14,
                    isActive ? accent : (timed ? primary : secondary));
            row.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
            row.setLineSpacing(Ui.dp(this, 3), 1f);
            if (isActive) {
                row.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(soft);
                bg.setCornerRadius(Ui.dp(this, 10));
                row.setBackground(bg);
                activeView = row;
            }
            if (timed) {
                row.setOnClickListener(v -> {
                    seekToLyric(line);
                    dialog.dismiss();
                });
            }
            list.addView(row);
        }
        scroll.addView(list);
        dialog.show();
        if (activeView != null) {
            final TextView focus = activeView;
            scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, focus.getTop() - Ui.dp(this, 96))));
        }
    }

    /** 会话面板展示实际播放顺序，不将文件队列伪装成独立媒体库。 */
    private void openQueuePanel() {
        if (debugLog) android.util.Log.d(TAG, "panel=queue action=open");
        LinearLayout content = Ui.column(this);
        Ui.pad(content, 16);
        content.addView(Ui.text(this, "本地播放顺序 · " + queue.size() + " 首", 13,
                Ui.color(this, UiTokens.Role.SECONDARY)));
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = Ui.column(this);
        scroll.addView(panel);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle("播放队列").setView(content)
                .setPositiveButton("添加音频", (d, w) -> pickAudio())
                .setNegativeButton("关闭", null)
                .setOnDismissListener(d -> {
                    if (debugLog) android.util.Log.d(TAG, "panel=queue action=close");
                });
        if (!currentPath().isEmpty()) dialog.setNeutralButton("下一首播放", (d, w) -> pickPlayNext());
        AlertDialog queueDialog = dialog.create();
        LinearLayout m3uActions = Ui.row(this);
        m3uActions.addView(Ui.linkButton(this, "导入 M3U", () -> {
            queueDialog.dismiss();
            playlistImport.pick();
        }, "导入 M3U 播放列表"), Ui.weight());
        if (!queue.isEmpty()) {
            m3uActions.addView(Ui.linkButton(this, "导出 M3U", () -> {
                queueDialog.dismiss();
                exportPlaylistM3u();
            }, "导出当前队列为 M3U 播放列表"), Ui.weight());
        }
        content.addView(m3uActions);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        View currentRow = null;
        if (queue.isEmpty()) {
            panel.addView(Ui.text(this, "队列为空。添加本机音频或导入 M3U 播放列表。", 14,
                    Ui.color(this, UiTokens.Role.SECONDARY)));
        }
        for (int i = 0; i < queue.size(); i++) {
            final int index = i;
            String name = displayName(queue.get(i));
            if (i == currentIndex) {
                TextView entry = Ui.title(this, (i + 1) + ". " + name + "\n当前曲目", 15);
                Ui.pad(entry, 10);
                entry.setBackground(audioShape(Ui.color(this, UiTokens.Role.ACCENT_SOFT), 12));
                panel.addView(entry);
                currentRow = entry;
            } else {
                panel.addView(Ui.groupRow(this, ReadestIcons.Kind.PLAY, (i + 1) + ". " + name, null, () -> {
                    if (index >= queue.size() || index == currentIndex) return;
                    queueDialog.dismiss();
                    switchTrack(index);
                }, "播放第 " + (i + 1) + " 首：" + name));
            }
        }
        queueDialog.show();
        View target = currentRow;
        if (target != null) scroll.post(() -> scroll.scrollTo(0, Math.max(0,
                target.getTop() - scroll.getHeight() / 3)));
    }

    private void appendPlaylist(List<String> tracks) {
        queue.addAll(tracks);
        if (shuffled && originalOrder != null) originalOrder.addAll(tracks);
        if (currentIndex < 0) currentIndex = 0;
        OpenLeafMediaService svc = service();
        if (svc != null && svc.mediaItemCount() > 0) {
            svc.appendTracks(tracks, titlesFor(tracks));
        }
        saveState();
        updateQueueButtonLabel();
        openQueuePanel();
    }

    /** 音效面板开关行：点击在开/关间切换并回调。 */
    private interface ToggleListener { void onChanged(boolean on); }

    private void addToggleRow(Context ctx, LinearLayout parent, String label, boolean initial, ToggleListener cb) {
        final boolean[] value = {initial};
        final Button[] holder = new Button[1];
        holder[0] = Ui.secondaryToken(this, label + "：" + (initial ? "开" : "关"), () -> {
            value[0] = !value[0];
            holder[0].setText(label + "：" + (value[0] ? "开" : "关"));
            cb.onChanged(value[0]);
        }, label);
        parent.addView(holder[0]);
    }

    /** 把当前音效与 ReplayGain 状态推给后台服务的处理器链；零重建实时生效。 */
    @androidx.media3.common.util.UnstableApi
    private void applyAudioChain() {
        OpenLeafMediaService svc = service();
        if (svc != null) {
            svc.setDspState(eqOn, clipOn, spectrumOn, eqGains, preampDb, stereoWidth, loudnessOn, reverbWet);
            svc.setReplayGainConfig(replayGainMode, replayGainPreampDb, replayGainPreventClipping);
        }
        syncPlaybackActivity(false);
    }

    private void pushServiceConfig(OpenLeafMediaService svc) {
        if (svc == null) return;
        svc.setDspState(eqOn, clipOn, spectrumOn, eqGains, preampDb, stereoWidth, loudnessOn, reverbWet);
        svc.setReplayGainConfig(replayGainMode, replayGainPreampDb, replayGainPreventClipping);
        svc.setPlaybackSpeed(speed);
        svc.setRepeatMode(toPolicyRepeat(repeat));
    }

    private static GaplessQueuePolicy.RepeatMode toPolicyRepeat(Repeat r) {
        if (r == Repeat.ONE) return GaplessQueuePolicy.RepeatMode.ONE;
        if (r == Repeat.ALL) return GaplessQueuePolicy.RepeatMode.ALL;
        return GaplessQueuePolicy.RepeatMode.NONE;
    }

    private List<String> titlesFor(List<String> uris) {
        List<String> titles = new ArrayList<>(uris.size());
        for (String u : uris) titles.add(displayName(u));
        return titles;
    }

    private static final int REQUEST_EXPORT_M3U = 1043;

    private void exportPlaylistM3u() {
        if (queue.isEmpty()) {
            Toast.makeText(this, "播放队列为空，无需导出", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/x-mpegurl")
                .putExtra(Intent.EXTRA_TITLE, "openleaf-playlist-" + java.time.LocalDate.now() + ".m3u");
        try { startActivityForResult(intent, REQUEST_EXPORT_M3U); }
        catch (android.content.ActivityNotFoundException none) {
            Toast.makeText(this, "系统未提供文件保存器", Toast.LENGTH_SHORT).show();
        }
    }

    private void writePlaylistM3u(Uri target) {
        List<String> names = new ArrayList<>(queue.size());
        for (String item : queue) names.add(displayName(item));
        String payload = org.openleaf.reader.core.LocalM3u.format(names);
        new Thread(() -> {
            try (java.io.OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
                if (out == null) throw new java.io.IOException("无法打开目标文件");
                out.write(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                runOnUiThread(() -> Toast.makeText(this, "已导出 M3U（" + names.size() + " 首）", Toast.LENGTH_SHORT).show());
            } catch (Exception failure) {
                runOnUiThread(() -> Toast.makeText(this, "导出失败：" + failure.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "openleaf-m3u-export").start();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == LocalPlaylistImport.REQUEST) { playlistImport.choose(uri); return; }
        if (request == REQUEST_EXPORT_M3U) { writePlaylistM3u(uri); return; }
        if (request == 1002) {
            String name = documentDisplayName(uri);
            if (!supportedLyrics(name)) {
                // 不支持格式：提示并保留当前已加载歌词，不覆盖 customLyricsUri。
                Toast.makeText(this, "不识别该歌词格式（支持 .lrc / .srt / .txt）", Toast.LENGTH_LONG).show();
                return;
            }
            try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { }
            Lyrics.Doc doc = readLyrics(uri);
            if (doc == null || doc.isEmpty()) {
                Toast.makeText(this, "歌词为空或无法识别，已保留当前歌词", Toast.LENGTH_LONG).show();
                return;
            }
            customLyricsUri = uri;
            setLyrics(doc.lines);
            OpenLeafMediaService svc = service();
            updateLyrics(svc != null ? svc.position() : 0L);
            Toast.makeText(this, "已载入 " + lyrics.size() + " 行歌词（" + doc.format + "）",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (request == REQ_PLAY_NEXT) {
            try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { }
            String value = uri.toString();
            int pos = PlaybackQueue.insertNextIndex(currentIndex, queue.size());
            queue.add(pos, value);
            // 防回归：shuffle 打开时 originalOrder 也必须收录，否则用户关闭 shuffle 时
            // queue.clear()+addAll(originalOrder) 会把刚插队的这一首直接丢弃。
            if (shuffled && originalOrder != null) originalOrder.add(value);
            OpenLeafMediaService svc = service();
            if (svc != null && svc.mediaItemCount() > 0) {
                svc.insertNext(value, displayName(value));
            }
            updateQueueButtonLabel();
            saveState();
            return; // 当前曲目继续播放，不切歌
        }
        if (request != 1001) return;
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) { }
        String addedUri = uri.toString();
        queue.add(addedUri);
        if (currentIndex < 0) currentIndex = queue.size() - 1;
        updateQueueButtonLabel();
        saveState();
        OpenLeafMediaService svc = service();
        if (svc != null && svc.mediaItemCount() > 0 && svc.isPlaying()) {
            svc.appendTracks(Collections.singletonList(addedUri), Collections.singletonList(displayName(addedUri)));
            Toast.makeText(this, "已加入播放队列", Toast.LENGTH_SHORT).show();
        } else {
            playCurrent();
        }
    }

    // ---------- 播放控制（v0.73.0：统一委托 OpenLeafMediaService，后台不中断 + Gapless 切歌） ----------

    /** 暂停归一化：手动暂停与睡眠到点共用。 */
    private void pausePlayback() {
        OpenLeafMediaService svc = service();
        if (svc != null) svc.pause();
        checkpointLocalAudio();
        updatePlaybackStatus();
    }

    private void setSleep(int minutes) {
        sleepTimer.setMinutes(SystemClock.elapsedRealtime(), minutes);
        sleepFired = false;
        if (sleepView != null) sleepView.setText("睡眠：" + minutes + " 分钟");
        main.removeCallbacks(sleepTicker);
        main.post(sleepTicker);
    }

    private void cancelSleep() {
        sleepTimer.off();
        sleepFired = false;
        if (sleepView != null) sleepView.setText("睡眠：关");
        main.removeCallbacks(sleepTicker);
    }

    private void togglePlay() {
        OpenLeafMediaService svc = service();
        if (svc == null || svc.mediaItemCount() == 0 || playbackError) {
            if (currentIndex < 0 && !queue.isEmpty()) { currentIndex = 0; saveState(); }
            playCurrent(true);
        } else if (svc.isPlaying() || svc.playWhenReady()) {
            pausePlayback();
        } else {
            resumePlayback();
        }
        updatePlaybackStatus();
    }

    private void resumePlayback() {
        if (activityReleased) return;
        sleepFired = false;
        OpenLeafMediaService svc = service();
        if (svc == null || svc.mediaItemCount() == 0) {
            playCurrent(true);
            return;
        }
        svc.play();
    }

    private void playCurrent() { playCurrent(false); }

    private void playCurrent(boolean restorePosition) {
        if (sleepFired) { pausePlayback(); return; } // 到点后即使曲目结束也不再播下一首
        audioStatsPath = currentPath();
        audioStatsMark = -1L;
        audioStatsWindow = null;
        audioStatsBuffer = new org.openleaf.reader.core.PlaybackDayBuffer();
        final String path = audioStatsPath;
        final long startMs = restorePosition && path.equals(resumeUri) && isLocalAudio(path) ? resumeMs : 0L;
        if (!restorePosition || !path.equals(resumeUri)) storeLocalAudioPosition("", 0L);
        preparing = !path.isEmpty();
        playbackError = false;
        setLyrics(Collections.<Lyrics.Line>emptyList());
        resetTrackUi();
        if (path.isEmpty()) return;
        final List<String> snapshotUris = new ArrayList<>(queue);
        final List<String> snapshotTitles = titlesFor(snapshotUris);
        final int targetIdx = GaplessQueuePolicy.clampIndex(currentIndex, snapshotUris.size());
        OpenLeafMediaService.runWhenReady(this, () -> {
            if (activityReleased || isDestroyed()) return;
            OpenLeafMediaService svc = service();
            if (svc == null) {
                showPlaybackError();
                return;
            }
            try {
                pushServiceConfig(svc);
                svc.setQueue(snapshotUris, snapshotTitles, targetIdx, startMs, true, true);
                lastPosition = startMs;
                loadLyrics(path);
                syncPlaybackActivity(true);
            } catch (Exception error) {
                showPlaybackError();
                Toast.makeText(AudioPlayerActivity.this, "打开失败：" + error.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showPlaybackError() {
        preparing = false;
        playbackError = true;
        seekBar.setEnabled(false);
        updatePlaybackStatus();
    }

    private boolean next() {
        sleepFired = false; // 用户主动切歌：解除到点守卫
        if (queue.isEmpty()) return false;
        OpenLeafMediaService svc = service();
        if (svc != null && svc.mediaItemCount() == queue.size() && svc.next()) {
            currentIndex = svc.currentIndex();
            saveState();
            return true;
        }
        switchTrack((currentIndex + 1) % queue.size());
        return true;
    }

    private void previous() {
        sleepFired = false; // 用户主动切歌：解除到点守卫
        if (queue.isEmpty()) return;
        OpenLeafMediaService svc = service();
        if (svc != null && svc.mediaItemCount() == queue.size() && svc.previous()) {
            currentIndex = svc.currentIndex();
            saveState();
            return;
        }
        switchTrack((currentIndex - 1 + queue.size()) % queue.size());
    }

    private void switchTrack(int index) {
        sleepFired = false;
        currentIndex = GaplessQueuePolicy.clampIndex(index, queue.size());
        saveState();
        OpenLeafMediaService svc = service();
        if (svc != null && svc.mediaItemCount() == queue.size()
                && !GaplessQueuePolicy.shouldRebuildPlaylist(svc.queueSnapshot(), queue)) {
            svc.switchToIndex(currentIndex, true);
        } else {
            playCurrent();
        }
    }

    private void toggleShuffle() {
        shuffled = !shuffled;
        if (shuffled) {
            originalOrder = new ArrayList<>(queue);
            String current = currentIndex >= 0 && currentIndex < queue.size() ? queue.get(currentIndex) : null;
            List<String> rest = new ArrayList<>(queue);
            if (current != null) rest.remove(current);
            Collections.shuffle(rest);
            queue.clear();
            if (current != null) queue.add(current);
            queue.addAll(rest);
            currentIndex = current != null ? 0 : -1;
        } else if (originalOrder != null) {
            String current = currentIndex >= 0 && currentIndex < queue.size() ? queue.get(currentIndex) : null;
            queue.clear(); queue.addAll(originalOrder);
            currentIndex = current != null ? queue.indexOf(current) : -1;
        }
        OpenLeafMediaService svc = service();
        if (svc != null && svc.mediaItemCount() > 0 && currentIndex >= 0) {
            svc.reorderQueuePreservingCurrent(queue, titlesFor(queue), currentIndex);
        }
        updateModeLabels();
        updatePlaybackStatus();
        saveState();
    }

    private void toggleRepeat() {
        repeat = repeat == Repeat.NONE ? Repeat.ONE : repeat == Repeat.ONE ? Repeat.ALL : Repeat.NONE;
        OpenLeafMediaService svc = service();
        if (svc != null) svc.setRepeatMode(toPolicyRepeat(repeat));
        updateModeLabels();
        saveState();
    }

    // ---------- 歌词（LRC / 增强 LRC / SRT / TXT，由 core Lyrics 承接） ----------

    private Uri customLyricsUri; // 用户显式选择的歌词（SAF content:// 也可用）

    private void setLyrics(List<Lyrics.Line> lines) {
        lyrics = lines == null ? Collections.<Lyrics.Line>emptyList() : lines;
        lyricsHaveWordTimings = false;
        for (Lyrics.Line line : lyrics) {
            if (!line.wordTimings.isEmpty()) {
                lyricsHaveWordTimings = true;
                break;
            }
        }
        lastFullLyricIndex = -2;
        lastFullWordLineIndex = -2;
        lastFullWordIndex = -2;
        lastCompactLyricIndex = -2;
        lastCompactWordIndex = -2;
        fullLyricsTextViews.clear();
        if (!lyricsHaveWordTimings) {
            main.removeCallbacks(lyricWordTicker);
            lyricWordTickerScheduled = false;
        } else {
            scheduleLyricWordTick();
        }
    }

    private void loadLyrics(String audioPath) {
        setLyrics(Collections.<Lyrics.Line>emptyList());
        if (customLyricsUri != null) {
            // 显式选择的歌词读取失败/为空时保持空，不回退自动推导（选择时已提示）。
            Lyrics.Doc doc = readLyrics(customLyricsUri);
            if (doc != null && !doc.isEmpty()) setLyrics(doc.lines);
            return;
        }
        // 自动推导：仅 file:// 有效（同目录同名 .lrc → .srt → .txt）；CUE 虚拟分轨剥离 #cue= 片段。
        try {
            String baseAudioPath = org.openleaf.reader.core.CueSheetParser.stripClipFragment(audioPath);
            Uri audio = Uri.parse(baseAudioPath);
            if ("file".equalsIgnoreCase(audio.getScheme())) {
                String path = audio.getPath();
                if (path != null) {
                    String base = path.substring(0, Math.max(0, path.lastIndexOf('.')));
                    for (String extension : new String[]{".lrc", ".srt", ".txt"}) {
                        File file = new File(base + extension);
                        if (!file.isFile()) continue;
                        try (InputStream in = new java.io.FileInputStream(file)) {
                            Lyrics.Doc doc = Lyrics.parse(readAll(in));
                            if (doc != null && !doc.isEmpty()) { setLyrics(doc.lines); break; }
                        }
                    }
                }
            }
            if (lyrics.isEmpty()) {
                Lyrics.Doc embedded = readEmbeddedLyrics(audio);
                if (embedded != null && !embedded.isEmpty()) setLyrics(embedded.lines);
            }
        } catch (Exception ignored) { }
    }

    /** 读取音频文件内嵌元数据歌词（MP3 ID3v2 USLT / FLAC Vorbis LYRICS / MP4 ©lyr），上限 64 MiB。 */
    private Lyrics.Doc readEmbeddedLyrics(Uri uri) {
        if (uri == null) return null;
        try {
            byte[] bytes = null;
            String name = uri.getLastPathSegment();
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                String p = uri.getPath();
                if (p != null) {
                    File f = new File(p);
                    if (f.isFile() && f.length() > 0 && f.length() <= 64L * 1024 * 1024) {
                        try (InputStream in = new java.io.FileInputStream(f)) {
                            bytes = readBounded(in, 64 * 1024 * 1024);
                        }
                    }
                }
            } else {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in != null) bytes = readBounded(in, 64 * 1024 * 1024);
                }
            }
            if (bytes == null || bytes.length < 4) return null;
            String rawLyrics = org.openleaf.reader.core.AudioTagEditor.extractLyrics(bytes, name);
            if (rawLyrics == null || rawLyrics.trim().isEmpty()) return null;
            return Lyrics.parse(rawLyrics.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > maxBytes) return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** 读取 SAF/Uri 歌词；超过 1 MiB 或读取失败返回 null（调用方提示并保留旧歌词）。 */
    private Lyrics.Doc readLyrics(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            byte[] data = readAll(in);
            return data == null ? null : Lyrics.parse(data);
        } catch (Exception failure) {
            return null;
        }
    }

    /** 上限内全量读取；超过 core 的 1 MiB 上限返回 null。 */
    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (out.size() + read > Lyrics.MAX_BYTES) return null;
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /** 优先读 SAF DISPLAY_NAME，读不到回退 Uri 末段；用于扩展名白名单判断。 */
    private String documentDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Exception ignored) {
            // 部分提供器不支持 DISPLAY_NAME，回退末段即可。
        } finally {
            if (cursor != null) cursor.close();
        }
        String last = uri.getLastPathSegment();
        return last == null ? "" : last;
    }

    private static boolean supportedLyrics(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".lrc") || lower.endsWith(".srt") || lower.endsWith(".txt");
    }

    private int lyricIndex(long position) {
        int index = -1;
        for (int i = 0; i < lyrics.size() && lyrics.get(i).timeMs <= position; i++) index = i;
        return index;
    }

    private void updateLyrics(long position) {
        CharSequence text;
        int activeLineIndex = -2;
        int activeWordIndex = -2;
        if (lyrics.isEmpty()) {
            text = "轻点唱片或此处切换沉浸式歌词";
        } else if (lyrics.get(0).timeMs < 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(4, lyrics.size()); i++) {
                if (i > 0) sb.append('\n');
                sb.append(lyrics.get(i).text);
            }
            text = sb.toString();
            activeLineIndex = -1;
            activeWordIndex = -1;
        } else {
            int index = lyricIndex(position + lyricOffsetMs);
            activeLineIndex = index;
            if (index < 0) {
                text = lyrics.get(0).text;
            } else {
                text = compactTimedLyrics(index, position);
                activeWordIndex = lyrics.get(index).activeWordIndex(position + lyricOffsetMs);
            }
            if (immersiveLyricsMode && index != lastFullLyricIndex) {
                renderFullLyricsStage(position);
            } else if (immersiveLyricsMode) {
                updateFullLyricWordHighlight(index, position);
            }
        }
        if (!TextUtils.equals(lyricView.getText(), text)
                || activeLineIndex != lastCompactLyricIndex
                || activeWordIndex != lastCompactWordIndex) {
            lyricView.setText(text);
        }
        lastCompactLyricIndex = activeLineIndex;
        lastCompactWordIndex = activeWordIndex;
    }

    private CharSequence compactTimedLyrics(int activeIndex, long position) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (int i = activeIndex; i < Math.min(lyrics.size(), activeIndex + 3); i++) {
            if (i > activeIndex) text.append('\n');
            Lyrics.Line line = lyrics.get(i);
            text.append(i == activeIndex
                    ? highlightedLyricText(line, position, true) : line.text);
        }
        return text;
    }

    private CharSequence highlightedLyricText(
            Lyrics.Line line, long position, boolean activeLine) {
        if (!activeLine || line.wordTimings.isEmpty()) return line.text;
        int wordIndex = line.activeWordIndex(position + lyricOffsetMs);
        if (wordIndex < 0 || wordIndex >= line.wordTimings.size()) return line.text;
        Lyrics.WordTiming timing = line.wordTimings.get(wordIndex);
        if (timing.startCharIndex < 0 || timing.endCharIndex > line.text.length()
                || timing.endCharIndex <= timing.startCharIndex) return line.text;
        SpannableString text = new SpannableString(line.text);
        text.setSpan(new ForegroundColorSpan(Ui.color(this, UiTokens.Role.ACCENT)),
                timing.startCharIndex, timing.endCharIndex, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD),
                timing.startCharIndex, timing.endCharIndex, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** 只改当前沉浸歌词行的字符样式，不在每个词段边界重建整份歌词列表。 */
    private void updateFullLyricWordHighlight(int activeIndex, long position) {
        if (activeIndex < 0 || activeIndex >= lyrics.size()) return;
        Lyrics.Line line = lyrics.get(activeIndex);
        int wordIndex = line.activeWordIndex(position + lyricOffsetMs);
        if (activeIndex == lastFullWordLineIndex && wordIndex == lastFullWordIndex) return;
        if (activeIndex < fullLyricsTextViews.size()) {
            fullLyricsTextViews.get(activeIndex).setText(
                    highlightedLyricText(line, position, true));
        }
        lastFullWordLineIndex = activeIndex;
        lastFullWordIndex = wordIndex;
    }

    /** 舞台与弹窗共享同一时间轴；偏移可能在歌词行创建之后改变，点击时才反算播放位置。 */
    private void seekToLyric(Lyrics.Line line) {
        seekFromControl(Math.max(0L, line.timeMs - lyricOffsetMs));
    }

    private void seekFromControl(long position) {
        OpenLeafMediaService svc = service();
        if (svc == null || !seekBar.isEnabled()) return;
        svc.seekTo(position);
        checkpointLocalAudio();
        lastPosition = position;
        // 暂停期间没有播放进度轮询，点歌词后也要同步滑块和时间。
        updateProgress(position);
        updateLyrics(position);
    }

    private void updateProgress(long position) {
        OpenLeafMediaService svc = service();
        if (seeking || svc == null || playbackError) return;
        long duration = svc.duration();
        seekBar.setEnabled(duration > 0);
        seekBar.setMax((int) Math.max(1, Math.min(Integer.MAX_VALUE, duration)));
        seekBar.setProgress((int) Math.max(0, Math.min(Integer.MAX_VALUE, position)));
        elapsedView.setText(time(position));
        durationView.setText(duration > 0 ? time(duration) : "—");
    }

    private static String time(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    /** §6.2 状态 13：媒体键与后台通知栏播控可用时一次性提示（由 OpenLeafMediaService Media3 会话接管）。 */
    private void showMediaKeyHintOnce() {
        final String key = "media_key_hint_shown";
        android.content.SharedPreferences prefs = getSharedPreferences(PREF, 0);
        if (prefs.getBoolean(key, false)) return;
        prefs.edit().putBoolean(key, true).apply();
        if (mediaKeyHint != null) {
            mediaKeyHint.setText("已启用后台播放与媒体键控制（通知栏/锁屏/耳机可切歌）。");
            mediaKeyHint.setVisibility(View.VISIBLE);
        }
    }

    // ---------- 状态持久化（只存稳定标识，不序列化播放器对象） ----------

    private void restoreState() {
        android.content.SharedPreferences prefs = getSharedPreferences(PREF, 0);
        String saved = prefs.getString(KEY_QUEUE, "");
        if (!saved.isEmpty()) queue.addAll(Arrays.asList(saved.split("\n")));
        resumeUri = prefs.getString(KEY_RESUME_URI, "");
        resumeMs = Math.max(0L, prefs.getLong(KEY_RESUME_MS, 0L));
        currentIndex = prefs.getInt(KEY_INDEX, -1);
        if (currentIndex >= queue.size()) currentIndex = queue.isEmpty() ? -1 : 0;
        try { repeat = Repeat.valueOf(prefs.getString(KEY_REPEAT, Repeat.NONE.name())); }
        catch (IllegalArgumentException ignored) { repeat = Repeat.NONE; }
        shuffled = prefs.getBoolean(KEY_SHUFFLE, false);
        speed = PlaybackQueue.clampSpeed(prefs.getFloat(KEY_SPEED, 1f));
        // 阶段 2-A：默认全部关闭，零回归
        eqOn = prefs.getBoolean(KEY_EQ_ON, false);
        clipOn = prefs.getBoolean(KEY_CLIP_ON, false);
        spectrumOn = prefs.getBoolean(KEY_SPECTRUM_ON, false);
        loudnessOn = prefs.getBoolean(KEY_LOUDNESS_ON, false);
        preampDb = org.openleaf.reader.core.AudioEq.clampPreampDb(prefs.getFloat(KEY_PREAMP_DB, 0f));
        stereoWidth = org.openleaf.reader.core.AudioEq.clampStereoWidth(prefs.getFloat(KEY_STEREO_WIDTH, 1f));
        reverbWet = org.openleaf.reader.core.AudioDsp.SimpleReverb.clampWet(prefs.getFloat(KEY_REVERB_WET, 0f));
        replayGainMode = ReplayGainPolicy.clampMode(prefs.getInt(KEY_RG_MODE, ReplayGainPolicy.MODE_OFF));
        replayGainPreampDb = ReplayGainPolicy.clampPreampDb(prefs.getFloat(KEY_RG_PREAMP_DB, 0f));
        replayGainPreventClipping = prefs.getBoolean(KEY_RG_PREVENT_CLIP, true);
        String gains = prefs.getString(KEY_EQ_GAINS, "");
        float[] parsed = org.openleaf.reader.core.AudioEq.clampGains(
                gains.isEmpty() ? null : parseGains(gains));
        System.arraycopy(parsed, 0, eqGains, 0, eqGains.length);
    }

    private static float[] parseGains(String raw) {
        String[] parts = raw.split(",");
        float[] out = new float[org.openleaf.reader.core.AudioEq.BANDS.length];
        for (int i = 0; i < out.length && i < parts.length; i++) {
            try { out[i] = Float.parseFloat(parts[i]); } catch (NumberFormatException ignored) { out[i] = 0f; }
        }
        return out;
    }

    private static String formatGains(float[] gains) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < gains.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(Float.toString(gains[i]));
        }
        return sb.toString();
    }

    private static boolean isLocalAudio(String path) {
        String scheme = Uri.parse(path).getScheme();
        return "content".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme);
    }

    private void checkpointLocalAudio() {
        String path = currentPath();
        OpenLeafMediaService svc = service();
        if (svc == null || preparing || playbackError || !path.equals(audioStatsPath) || !isLocalAudio(path)) return;
        long duration = svc.duration();
        if (duration <= 0) return;
        long position = svc.position();
        if (position >= duration) storeLocalAudioPosition("", 0L);
        else if (position >= 0) storeLocalAudioPosition(path, position);
    }

    private void storeLocalAudioPosition(String path, long position) {
        if (path.equals(resumeUri) && position == resumeMs) return;
        resumeUri = path;
        resumeMs = position;
        getSharedPreferences(PREF, 0).edit().putString(KEY_RESUME_URI, path)
                .putLong(KEY_RESUME_MS, position).apply();
    }

    private void saveState() {
        getSharedPreferences(PREF, 0).edit()
                .putString(KEY_QUEUE, String.join("\n", queue))
                .putInt(KEY_INDEX, currentIndex)
                .putString(KEY_REPEAT, repeat.name())
                .putBoolean(KEY_SHUFFLE, shuffled)
                .putFloat(KEY_SPEED, speed)
                .putBoolean(KEY_EQ_ON, eqOn)
                .putBoolean(KEY_CLIP_ON, clipOn)
                .putBoolean(KEY_SPECTRUM_ON, spectrumOn)
                .putBoolean(KEY_LOUDNESS_ON, loudnessOn)
                .putFloat(KEY_PREAMP_DB, preampDb)
                .putFloat(KEY_STEREO_WIDTH, stereoWidth)
                .putFloat(KEY_REVERB_WET, reverbWet)
                .putInt(KEY_RG_MODE, replayGainMode)
                .putFloat(KEY_RG_PREAMP_DB, replayGainPreampDb)
                .putBoolean(KEY_RG_PREVENT_CLIP, replayGainPreventClipping)
                .putString(KEY_EQ_GAINS, formatGains(eqGains))
                .apply();
    }

    private String currentPath() {
        return currentIndex >= 0 && currentIndex < queue.size() ? queue.get(currentIndex) : "";
    }

    private String displayName(String path) {
        String cached = displayNames.get(path);
        if (cached != null) return cached;
        org.openleaf.reader.core.CueSheetParser.ClipSpec clip = org.openleaf.reader.core.CueSheetParser.parseClipUri(path);
        String basePath = clip != null ? clip.baseUri : path;
        Uri uri = Uri.parse(basePath);
        String name = "content".equalsIgnoreCase(uri.getScheme())
                ? documentDisplayName(uri) : uri.getLastPathSegment();
        if (!TextUtils.isEmpty(name)) {
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
        }
        if (TextUtils.isEmpty(name)) name = "本地音频文件";
        if (clip != null) {
            name = name + " #" + String.format(Locale.US, "%02d", clip.trackNumber);
        }
        displayNames.put(path, name);
        return name;
    }
}
