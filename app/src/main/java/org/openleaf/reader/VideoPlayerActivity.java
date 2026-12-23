package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.openleaf.reader.core.Direction;
import org.openleaf.reader.core.UiTokens;
import org.openleaf.reader.core.VideoGesturePolicy;
import org.openleaf.reader.core.VideoGesturePolicy.GestureKind;
import org.openleaf.reader.core.VideoResumePolicy;
import org.openleaf.reader.core.VideoResumePolicy.Entry;

/**
 * 独立全屏沉浸视频播放器（v0.72.0，Next Player 风格）。
 *
 * <p>纯本地离线、零新增重依赖，复用 {@link OpenLeafPlayer} 与 Media3 {@link PlayerView}：
 * 左滑亮度、右滑音量、横滑快进快退、双击快退/暂停/快进、长按临时 2.0× 倍速、
 * 锁屏防误触、画面比例切换（完整/裁切/拉伸）、横竖屏切换、画中画（PiP）、
 * 音轨/外挂字幕与 SHA-256 断点续播。</p>
 */
@UnstableApi
public final class VideoPlayerActivity extends Activity {
    public static final String EXTRA_TITLE = Intent.EXTRA_TITLE;
    public static final String EXTRA_SOURCE_LABEL = "org.openleaf.reader.extra.VIDEO_SOURCE_LABEL";
    public static final String EXTRA_START_POSITION_MS = "org.openleaf.reader.extra.VIDEO_START_POSITION_MS";

    private static final int REQUEST_SUBTITLE = 8401;
    private static final long AUTO_HIDE_DELAY_MS = 4_000L;
    private static final long LONG_PRESS_DELAY_MS = 450L;
    private static final long SEEK_STEP_MS = 10_000L;
    private static final long PROGRESS_TICK_MS = 400L;

    public static Intent createIntent(Context context, Uri uri, String title, String sourceLabel, long startPositionMs) {
        Intent intent = new Intent(context, VideoPlayerActivity.class);
        intent.setData(uri);
        if (title != null && !title.trim().isEmpty()) {
            intent.putExtra(EXTRA_TITLE, title.trim());
        }
        if (sourceLabel != null && !sourceLabel.trim().isEmpty()) {
            intent.putExtra(EXTRA_SOURCE_LABEL, sourceLabel.trim());
        }
        if (startPositionMs > 0L) {
            intent.putExtra(EXTRA_START_POSITION_MS, startPositionMs);
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager audioManager;
    private float touchSlopPx;

    private FrameLayout root;
    private PlayerView playerView;
    private View touchLayer;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private TextView titleView;
    private TextView subtitleBadge;
    private TextView timeView;
    private TextView osdPill;
    private SeekBar seekBar;
    private Button playPauseBtn;
    private Button speedBtn;
    private Button resizeBtn;
    private Button tracksBtn;
    private Button pipBtn;
    private Button rotateBtn;
    private Button lockBtn;
    private Button unlockFloatingBtn;

    private OpenLeafPlayer player;
    private Uri currentUri;
    private String currentTitle = "视频播放";
    private String currentSourceLabel = "本地视频";
    private String currentSubtitleName;
    private long explicitStartMs = C.TIME_UNSET;

    private boolean prepared;
    private boolean foreground;
    private boolean controlsVisible = true;
    private boolean locked;
    private boolean inPipMode;
    private boolean seekingByBar;
    private boolean longPressBoosting;
    private boolean resumeApplied;

    private float currentSpeed = 1.0f;
    private int currentResizeMode = VideoGesturePolicy.RESIZE_FIT;
    private int videoWidth = 16;
    private int videoHeight = 9;
    private int generation;
    private AlertDialog activeDialog;

    // 手势状态
    private GestureKind activeGesture = GestureKind.NONE;
    private float downX;
    private float downY;
    private long gestureStartPosMs;
    private long pendingSeekTargetMs = -1L;
    private float gestureStartBrightness = 0.5f;
    private int gestureStartVolume;
    private int maxStreamVolume = 15;
    private long lastTapTimeMs = -1L;
    private float lastTapX;
    private boolean pointerMoved;

    private final Runnable hideControlsRunnable = () -> setControlsVisible(false);
    private final Runnable confirmSingleTap = this::finishSingleTap;
    private final Runnable hideOsdRunnable = () -> {
        if (osdPill != null) osdPill.setVisibility(View.GONE);
    };
    private final Runnable hideUnlockRunnable = () -> {
        if (unlockFloatingBtn != null && locked) {
            unlockFloatingBtn.setAlpha(0.28f);
        }
    };
    private final Runnable longPressRunnable = () -> {
        if (locked || inPipMode || pointerMoved || player == null || !prepared || !player.isPlaying()) {
            return;
        }
        longPressBoosting = true;
        try {
            player.setPlaybackSpeed(VideoGesturePolicy.LONG_PRESS_SPEED);
        } catch (Exception ignored) {
        }
        showOsd(String.format(Locale.ROOT, "倍速 %.1f×（松手恢复）", VideoGesturePolicy.LONG_PRESS_SPEED), false);
    };
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            if (foreground && player != null) {
                handler.postDelayed(this, PROGRESS_TICK_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager != null) {
            maxStreamVolume = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        }
        touchSlopPx = ViewConfiguration.get(this).getScaledTouchSlop();

        buildUi();
        enterImmersiveMode();
        loadFromIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        cancelPendingTap();
        setIntent(intent);
        persistResumeState(false);
        loadFromIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        foreground = true;
        handler.removeCallbacks(progressTicker);
        handler.post(progressTicker);
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        enterImmersiveMode();
        updateKeepScreenOn();
    }

    @Override
    protected void onPause() {
        super.onPause();
        cancelPendingTap();
        persistResumeState(false);
        if (!isInPictureInPictureMode()) {
            foreground = false;
            if (player != null && player.isPlaying()) {
                player.pause();
            }
            updateKeepScreenOn();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        foreground = false;
        handler.removeCallbacks(progressTicker);
        persistResumeState(false);
        if (player != null && player.isPlaying()) {
            player.pause();
        }
        updateKeepScreenOn();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        dismissDialog();
        releasePlayer();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (player != null && prepared && player.isPlaying() && !locked && supportsPip()) {
            enterPipMode();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPipMode = isInPictureInPictureMode;
        if (inPipMode) {
            cancelPendingTap();
            handler.removeCallbacks(hideControlsRunnable);
            topBar.setVisibility(View.GONE);
            bottomBar.setVisibility(View.GONE);
            unlockFloatingBtn.setVisibility(View.GONE);
            osdPill.setVisibility(View.GONE);
        } else {
            enterImmersiveMode();
            setControlsVisible(!locked);
            if (locked) {
                unlockFloatingBtn.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !inPipMode) {
            enterImmersiveMode();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_SUBTITLE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri subtitleUri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(subtitleUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            attachSubtitle(subtitleUri);
        }
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        playerView = new PlayerView(this);
        playerView.setUseController(false);
        playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        playerView.setBackgroundColor(Color.BLACK);
        root.addView(playerView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        touchLayer = new View(this);
        touchLayer.setContentDescription("视频手势控制区域");
        touchLayer.setClickable(true);
        touchLayer.setOnTouchListener((v, event) -> {
            boolean handled = handleGestureTouch(event);
            if (handled && event.getActionMasked() == MotionEvent.ACTION_UP && !pointerMoved) {
                v.performClick();
            }
            return handled;
        });
        root.addView(touchLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // 居中 OSD 提示胶囊（亮度/音量/进度/倍速）
        osdPill = new TextView(this);
        osdPill.setTextColor(overlayColor(UiTokens.Role.PRIMARY));
        osdPill.setTextSize(15f);
        osdPill.setGravity(Gravity.CENTER);
        osdPill.setPadding(dp(18), dp(10), dp(18), dp(10));
        osdPill.setBackground(pillDrawable(overlayColor(UiTokens.Role.SURFACE), dp(22)));
        osdPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams osdLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        root.addView(osdPill, osdLp);

        // 顶部栏
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(14), dp(12), dp(12));
        topBar.setBackgroundColor(0xA6000000);

        Button backBtn = overlayButton("返回", this::finish, "返回上一页");
        topBar.addView(backBtn);
        addHSpacer(topBar, 10);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(this);
        titleView.setTextColor(overlayColor(UiTokens.Role.PRIMARY));
        titleView.setTextSize(16f);
        titleView.setSingleLine(true);
        titleCol.addView(titleView);

        subtitleBadge = new TextView(this);
        subtitleBadge.setTextColor(overlayColor(UiTokens.Role.SECONDARY));
        subtitleBadge.setTextSize(12f);
        subtitleBadge.setSingleLine(true);
        titleCol.addView(subtitleBadge);

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(titleCol, titleLp);
        addHSpacer(topBar, 8);

        pipBtn = overlayButton("画中画", this::enterPipMode, "进入画中画模式");
        pipBtn.setVisibility(supportsPip() ? View.VISIBLE : View.GONE);
        topBar.addView(pipBtn);
        addHSpacer(topBar, 6);

        rotateBtn = overlayButton("横竖屏", this::toggleOrientation, "切换横竖屏");
        topBar.addView(rotateBtn);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP);
        root.addView(topBar, topLp);

        // 底部控制栏
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(14), dp(10), dp(14), dp(16));
        bottomBar.setBackgroundColor(0xB8000000);

        LinearLayout progressRow = new LinearLayout(this);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);

        timeView = new TextView(this);
        timeView.setTextColor(overlayColor(UiTokens.Role.PRIMARY));
        timeView.setTextSize(12f);
        timeView.setText("00:00 / 00:00");
        progressRow.addView(timeView);
        addHSpacer(progressRow, 10);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setEnabled(false);
        seekBar.setContentDescription("播放进度条");
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seekingByBar = true;
                handler.removeCallbacks(hideControlsRunnable);
            }

            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && player != null && prepared) {
                    long dur = Math.max(0L, player.duration());
                    long target = (dur * progress) / 1000L;
                    timeView.setText(VideoGesturePolicy.formatTimeMs(target) + " / " + VideoGesturePolicy.formatTimeMs(dur));
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seekingByBar = false;
                if (player != null && prepared) {
                    long dur = Math.max(0L, player.duration());
                    long target = (dur * bar.getProgress()) / 1000L;
                    player.seekTo(target);
                }
                scheduleAutoHide();
            }
        });
        progressRow.addView(seekBar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bottomBar.addView(progressRow);
        addVSpacer(bottomBar, 8);

        // 主播放控制行
        LinearLayout transportRow = new LinearLayout(this);
        transportRow.setOrientation(LinearLayout.HORIZONTAL);
        transportRow.setGravity(Gravity.CENTER_VERTICAL);

        Button back10Btn = overlayButton("-10s", () -> nudgeSeek(-SEEK_STEP_MS), "快退 10 秒");
        playPauseBtn = overlayButton("暂停", this::togglePlayPause, "播放或暂停");
        Button fwd10Btn = overlayButton("+10s", () -> nudgeSeek(SEEK_STEP_MS), "快进 10 秒");
        lockBtn = overlayButton("锁屏", () -> setLocked(true), "锁定屏幕手势");

        transportRow.addView(back10Btn, weightLp());
        addHSpacer(transportRow, 6);
        transportRow.addView(playPauseBtn, weightLp());
        addHSpacer(transportRow, 6);
        transportRow.addView(fwd10Btn, weightLp());
        addHSpacer(transportRow, 6);
        transportRow.addView(lockBtn, weightLp());
        bottomBar.addView(transportRow);
        addVSpacer(bottomBar, 8);

        // 扩展功能行（倍速 / 画面比例 / 音轨与字幕）
        LinearLayout extraRow = new LinearLayout(this);
        extraRow.setOrientation(LinearLayout.HORIZONTAL);
        extraRow.setGravity(Gravity.CENTER_VERTICAL);

        speedBtn = overlayButton("倍速 1.0×", this::cycleSpeed, "切换播放倍速");
        resizeBtn = overlayButton(VideoGesturePolicy.resizeModeLabel(currentResizeMode), this::cycleResizeMode, "切换画面比例");
        tracksBtn = overlayButton("音轨/字幕", this::showTracksDialog, "选择音轨或加载外挂字幕");
        tracksBtn.setEnabled(false);

        extraRow.addView(speedBtn, weightLp());
        addHSpacer(extraRow, 6);
        extraRow.addView(resizeBtn, weightLp());
        addHSpacer(extraRow, 6);
        extraRow.addView(tracksBtn, weightLp());
        bottomBar.addView(extraRow);

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        root.addView(bottomBar, bottomLp);

        // 锁屏悬浮解锁按钮
        unlockFloatingBtn = overlayButton("解锁", () -> setLocked(false), "解除锁屏");
        unlockFloatingBtn.setVisibility(View.GONE);
        FrameLayout.LayoutParams unlockLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL);
        unlockLp.leftMargin = dp(16);
        root.addView(unlockFloatingBtn, unlockLp);

        setContentView(root);
    }

    private void loadFromIntent(Intent intent) {
        releasePlayer();
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null) {
            showOsd("未提供可播放的视频地址", true);
            finish();
            return;
        }
        currentUri = uri;
        String extraTitle = intent.getStringExtra(EXTRA_TITLE);
        currentTitle = (extraTitle != null && !extraTitle.trim().isEmpty())
                ? extraTitle.trim()
                : fallbackTitle(uri);
        String sourceLabel = intent.getStringExtra(EXTRA_SOURCE_LABEL);
        currentSourceLabel = (sourceLabel != null && !sourceLabel.trim().isEmpty())
                ? sourceLabel.trim()
                : "本地视频";
        long startPos = intent.getLongExtra(EXTRA_START_POSITION_MS, C.TIME_UNSET);
        explicitStartMs = startPos > 0L ? startPos : C.TIME_UNSET;
        currentSubtitleName = null;
        prepared = false;
        resumeApplied = false;

        // 先加载上次偏好（倍速、画面比例）
        Entry saved = loadSavedEntry(uri);
        currentSpeed = saved != null ? saved.speed : 1.0f;
        currentResizeMode = saved != null ? saved.resizeMode : VideoGesturePolicy.RESIZE_FIT;
        applyResizeModeUi();
        applySpeedUi();

        titleView.setText(currentTitle);
        subtitleBadge.setText(currentSourceLabel + " · 正在准备…");
        tracksBtn.setEnabled(false);
        seekBar.setEnabled(false);

        final int token = ++generation;
        OpenLeafPlayer candidate = new OpenLeafPlayer(this);
        player = candidate;
        playerView.setPlayer(candidate.underlying());

        candidate.setListener(new OpenLeafPlayer.Listener() {
            @Override
            public void onPrepared() {
                if (token != generation || player != candidate || isDestroyed()) return;
                prepared = true;
                seekBar.setEnabled(true);
                tracksBtn.setEnabled(true);
                try {
                    candidate.setPlaybackSpeed(currentSpeed);
                } catch (Exception ignored) {
                }

                if (!resumeApplied) {
                    resumeApplied = true;
                    long dur = candidate.duration();
                    if (explicitStartMs != C.TIME_UNSET && explicitStartMs > 0L) {
                        long target = dur > 0L ? Math.min(explicitStartMs, dur) : explicitStartMs;
                        candidate.seekTo(target);
                    } else if (saved != null) {
                        long resumeMs = VideoResumePolicy.resolveResumePosition(saved.positionMs, dur);
                        if (resumeMs > 0L) {
                            candidate.seekTo(resumeMs);
                            showOsd("已续播至 " + VideoGesturePolicy.formatTimeMs(resumeMs), true);
                        }
                    }
                }
                updateSubtitleBadge();
                if (foreground) {
                    candidate.play();
                }
                updatePlayPauseUi();
                updateKeepScreenOn();
                scheduleAutoHide();
            }

            @Override
            public void onCompletion() {
                if (token != generation || player != candidate) return;
                persistResumeState(true);
                updatePlayPauseUi();
                updateKeepScreenOn();
                setControlsVisible(true);
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (token != generation || player != candidate) return;
                updatePlayPauseUi();
                updateKeepScreenOn();
                if (isPlaying && controlsVisible) {
                    scheduleAutoHide();
                }
            }

            @Override
            public void onError(String reason) {
                if (token != generation || player != candidate) return;
                prepared = false;
                subtitleBadge.setText("播放失败：" + reason);
                showOsd("播放失败：" + reason, true);
                setControlsVisible(true);
                updateKeepScreenOn();
            }

            @Override
            public void onTracksChanged() {
                if (token != generation || player != candidate) return;
                updateSubtitleBadge();
            }
        });

        candidate.underlying().addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(VideoSize size) {
                if (token != generation || player != candidate) return;
                if (size.width > 0 && size.height > 0) {
                    videoWidth = size.width;
                    videoHeight = size.height;
                }
            }
        });

        try {
            candidate.setMediaItem(uri, null);
        } catch (RuntimeException error) {
            subtitleBadge.setText("无法打开视频：" + error.getClass().getSimpleName());
            showOsd("无法打开视频", true);
        }
    }

    private boolean handleGestureTouch(MotionEvent event) {
        if (inPipMode) {
            return false;
        }
        int action = event.getActionMasked();
        if (locked) {
            if (action == MotionEvent.ACTION_UP) {
                unlockFloatingBtn.setAlpha(1.0f);
                handler.removeCallbacks(hideUnlockRunnable);
                handler.postDelayed(hideUnlockRunnable, 2_500L);
            }
            return true;
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                activeGesture = GestureKind.NONE;
                pendingSeekTargetMs = -1L;
                pointerMoved = false;
                longPressBoosting = false;
                handler.removeCallbacks(longPressRunnable);
                handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS);
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (Math.abs(dx) > touchSlopPx || Math.abs(dy) > touchSlopPx) {
                    pointerMoved = true;
                    handler.removeCallbacks(longPressRunnable);
                }
                if (longPressBoosting) {
                    return true;
                }
                if (activeGesture == GestureKind.NONE) {
                    GestureKind kind = VideoGesturePolicy.classify(
                            downX, downY, dx, dy,
                            touchLayer.getWidth(), touchLayer.getHeight(),
                            touchSlopPx, locked);
                    if (kind != GestureKind.NONE) {
                        activeGesture = kind;
                        beginGesture(kind);
                    }
                }
                if (activeGesture != GestureKind.NONE) {
                    applyGestureMove(activeGesture, dx, dy);
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPressRunnable);
                if (longPressBoosting) {
                    longPressBoosting = false;
                    if (player != null && prepared) {
                        try {
                            player.setPlaybackSpeed(currentSpeed);
                        } catch (Exception ignored) {
                        }
                    }
                    hideOsdSoon();
                    return true;
                }
                if (activeGesture == GestureKind.SEEK && pendingSeekTargetMs >= 0L && player != null && prepared) {
                    player.seekTo(pendingSeekTargetMs);
                    pendingSeekTargetMs = -1L;
                    hideOsdSoon();
                } else if (activeGesture == GestureKind.BRIGHTNESS || activeGesture == GestureKind.VOLUME) {
                    hideOsdSoon();
                } else if (action == MotionEvent.ACTION_UP && !pointerMoved) {
                    handleTap(event.getX());
                }
                activeGesture = GestureKind.NONE;
                return true;

            default:
                return false;
        }
    }

    private void beginGesture(GestureKind kind) {
        if (kind == GestureKind.SEEK) {
            gestureStartPosMs = (player != null && prepared) ? Math.max(0L, player.position()) : 0L;
        } else if (kind == GestureKind.BRIGHTNESS) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            gestureStartBrightness = lp.screenBrightness >= 0f ? lp.screenBrightness : 0.5f;
        } else if (kind == GestureKind.VOLUME && audioManager != null) {
            maxStreamVolume = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            gestureStartVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        }
    }

    private void applyGestureMove(GestureKind kind, float dx, float dy) {
        if (kind == GestureKind.SEEK) {
            if (player == null || !prepared) return;
            long dur = Math.max(0L, player.duration());
            if (dur <= 0L) return;
            long target = VideoGesturePolicy.computeSeekTargetMs(gestureStartPosMs, dur, dx, touchLayer.getWidth());
            pendingSeekTargetMs = target;
            long diffSec = (target - gestureStartPosMs) / 1000L;
            String sign = diffSec >= 0L ? "+" : "";
            showOsd(VideoGesturePolicy.formatTimeMs(target) + " / " + VideoGesturePolicy.formatTimeMs(dur)
                    + " (" + sign + diffSec + "s)", false);
        } else if (kind == GestureKind.BRIGHTNESS) {
            float brightness = VideoGesturePolicy.computeBrightness(gestureStartBrightness, dy, touchLayer.getHeight());
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = brightness;
            getWindow().setAttributes(lp);
            int pct = Math.round(brightness * 100f);
            showOsd("亮度 " + pct + "%", false);
        } else if (kind == GestureKind.VOLUME && audioManager != null) {
            int targetVol = VideoGesturePolicy.computeVolumeIndex(
                    gestureStartVolume, maxStreamVolume, dy, touchLayer.getHeight());
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);
            } catch (SecurityException ignored) {
            }
            int pct = Math.round((targetVol * 100f) / maxStreamVolume);
            showOsd("音量 " + pct + "%", false);
        }
    }

    private void handleTap(float tapX) {
        long now = android.os.SystemClock.uptimeMillis();
        if (lastTapTimeMs >= 0 && VideoGesturePolicy.isDoubleTap(now - lastTapTimeMs, tapX - lastTapX, dp(96))) {
            cancelPendingTap();
            int width = Math.max(1, touchLayer.getWidth());
            if (tapX < width * 0.33f) {
                nudgeSeek(-SEEK_STEP_MS);
            } else if (tapX > width * 0.67f) {
                nudgeSeek(SEEK_STEP_MS);
            } else {
                togglePlayPause();
            }
            return;
        }
        // 距离过远的第二击不是双击；先结算上一击，再为本次点按留出判定窗口。
        if (lastTapTimeMs >= 0) finishSingleTap();
        lastTapTimeMs = now;
        lastTapX = tapX;
        handler.postAtTime(confirmSingleTap, now + VideoGesturePolicy.DOUBLE_TAP_WINDOW_MS + 1);
    }

    private void cancelPendingTap() {
        handler.removeCallbacks(confirmSingleTap);
        lastTapTimeMs = -1L;
    }

    private void finishSingleTap() {
        cancelPendingTap();
        if (foreground && !locked && !inPipMode) setControlsVisible(!controlsVisible);
    }

    private void nudgeSeek(long deltaMs) {
        if (player == null || !prepared) return;
        long dur = Math.max(0L, player.duration());
        long next = Math.max(0L, player.position() + deltaMs);
        if (dur > 0L) {
            next = Math.min(next, dur);
        }
        player.seekTo(next);
        showOsd((deltaMs >= 0L ? "快进 " : "快退 ") + Math.abs(deltaMs / 1000L) + "s · "
                + VideoGesturePolicy.formatTimeMs(next), true);
        updateProgressUi();
    }

    private void togglePlayPause() {
        if (player == null || !prepared) return;
        if (player.isPlaying()) {
            player.pause();
            showOsd("已暂停", true);
        } else {
            player.play();
            showOsd("继续播放", true);
        }
        updatePlayPauseUi();
        updateKeepScreenOn();
        scheduleAutoHide();
    }

    private void cycleSpeed() {
        currentSpeed = VideoGesturePolicy.nextSpeed(currentSpeed);
        if (player != null && prepared) {
            try {
                player.setPlaybackSpeed(currentSpeed);
            } catch (Exception ignored) {
            }
        }
        applySpeedUi();
        showOsd("倍速 " + formatSpeed(currentSpeed), true);
        scheduleAutoHide();
    }

    private void cycleResizeMode() {
        currentResizeMode = VideoGesturePolicy.nextResizeMode(currentResizeMode);
        applyResizeModeUi();
        showOsd(VideoGesturePolicy.resizeModeLabel(currentResizeMode), true);
        scheduleAutoHide();
    }

    private void applyResizeModeUi() {
        int mode;
        if (currentResizeMode == VideoGesturePolicy.RESIZE_ZOOM) {
            mode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
        } else if (currentResizeMode == VideoGesturePolicy.RESIZE_FILL) {
            mode = AspectRatioFrameLayout.RESIZE_MODE_FILL;
        } else {
            mode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
        }
        if (playerView != null) {
            playerView.setResizeMode(mode);
        }
        if (resizeBtn != null) {
            resizeBtn.setText(VideoGesturePolicy.resizeModeLabel(currentResizeMode));
        }
    }

    private void applySpeedUi() {
        if (speedBtn != null) {
            speedBtn.setText("倍速 " + formatSpeed(currentSpeed));
        }
    }

    private void setLocked(boolean lock) {
        cancelPendingTap();
        locked = lock;
        if (locked) {
            setControlsVisible(false);
            unlockFloatingBtn.setVisibility(View.VISIBLE);
            unlockFloatingBtn.setAlpha(1.0f);
            handler.removeCallbacks(hideUnlockRunnable);
            handler.postDelayed(hideUnlockRunnable, 2_500L);
            showOsd("已锁屏（轻点解锁）", true);
        } else {
            handler.removeCallbacks(hideUnlockRunnable);
            unlockFloatingBtn.setVisibility(View.GONE);
            setControlsVisible(true);
            showOsd("已解锁", true);
        }
    }

    private void toggleOrientation() {
        int current = getResources().getConfiguration().orientation;
        if (current == Configuration.ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
        scheduleAutoHide();
    }

    private boolean supportsPip() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void enterPipMode() {
        if (!supportsPip()) {
            showOsd("当前设备不支持画中画", true);
            return;
        }
        try {
            int w = Math.max(1, videoWidth);
            int h = Math.max(1, videoHeight);
            // Android PiP 要求宽高比落在 [1/2.39, 2.39] 区间内
            double ratio = (double) w / (double) h;
            Rational aspect;
            if (ratio > 2.35d) {
                aspect = new Rational(235, 100);
            } else if (ratio < 0.43d) {
                aspect = new Rational(43, 100);
            } else {
                aspect = new Rational(w, h);
            }
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(aspect)
                    .build();
            enterPictureInPictureMode(params);
        } catch (IllegalStateException | UnsupportedOperationException error) {
            showOsd("无法进入画中画", true);
        }
    }

    private void showTracksDialog() {
        OpenLeafPlayer active = player;
        if (active == null || !prepared) return;
        dismissDialog();
        final int token = generation;
        List<OpenLeafPlayer.AudioTrack> tracks = active.audioTracks();

        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 16);
        panel.addView(Ui.title(this, "音轨", 15));
        Ui.gap(panel, 8);
        if (tracks.isEmpty()) {
            panel.addView(Ui.text(this, "未检测到可选音轨", 13, Ui.MUTED));
        } else {
            for (OpenLeafPlayer.AudioTrack track : tracks) {
                String label = (track.selected ? "✓ " : "") + track.label + (track.supported ? "" : "（不支持）");
                Button option = Ui.button(this, label, () -> {
                    dismissDialog();
                    if (token != generation || player != active) return;
                    if (!active.selectAudioTrack(track)) {
                        showOsd("音轨不可用", true);
                    } else {
                        showOsd("已切换音轨：" + track.label, true);
                        updateSubtitleBadge();
                    }
                }, "选择音轨 " + track.label);
                option.setEnabled(track.supported);
                panel.addView(option);
                Ui.gap(panel, 6);
            }
        }
        Ui.gap(panel, 10);
        panel.addView(Ui.title(this, "外挂字幕", 15));
        Ui.gap(panel, 4);
        panel.addView(Ui.text(this,
                currentSubtitleName == null ? "未加载外挂字幕（支持 .srt / .vtt）" : "当前字幕：" + currentSubtitleName,
                13, Ui.MUTED));
        Ui.gap(panel, 8);
        panel.addView(Ui.button(this, "选择字幕文件（.srt / .vtt）", () -> {
            dismissDialog();
            openSubtitlePicker();
        }));
        activeDialog = new AlertDialog.Builder(this)
                .setTitle("音轨与字幕")
                .setView(panel)
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openSubtitlePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_SUBTITLE);
        } catch (ActivityNotFoundException absent) {
            showOsd("系统文件选择器不可用", true);
        }
    }

    private void attachSubtitle(Uri subtitleUri) {
        if (player == null || currentUri == null || subtitleUri == null) return;
        String name = subtitleUri.getLastPathSegment();
        if (name == null || name.trim().isEmpty()) {
            name = "外挂字幕";
        }
        try {
            long pos = Math.max(0L, player.position());
            player.setSubtitle(subtitleUri, getContentResolver().getType(subtitleUri));
            currentSubtitleName = name;
            resumeApplied = true;
            player.setMediaItem(currentUri, null, pos);
            showOsd("已加载字幕：" + name, true);
            updateSubtitleBadge();
        } catch (RuntimeException error) {
            showOsd("字幕加载失败", true);
        }
    }

    private void setControlsVisible(boolean visible) {
        if (inPipMode) return;
        controlsVisible = visible;
        int vis = visible ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        handler.removeCallbacks(hideControlsRunnable);
        if (visible) {
            scheduleAutoHide();
        }
    }

    private void scheduleAutoHide() {
        handler.removeCallbacks(hideControlsRunnable);
        if (controlsVisible && !seekingByBar && !locked && player != null && player.isPlaying()) {
            handler.postDelayed(hideControlsRunnable, AUTO_HIDE_DELAY_MS);
        }
    }

    private void updateProgressUi() {
        if (player == null || !prepared || seekingByBar) return;
        long pos = Math.max(0L, player.position());
        long dur = Math.max(0L, player.duration());
        timeView.setText(VideoGesturePolicy.formatTimeMs(pos) + " / " + VideoGesturePolicy.formatTimeMs(dur));
        if (dur > 0L) {
            int progress = (int) Math.min(1000L, (pos * 1000L) / dur);
            seekBar.setProgress(progress);
        }
    }

    private void updatePlayPauseUi() {
        if (playPauseBtn == null) return;
        boolean playing = player != null && player.isPlaying();
        playPauseBtn.setText(playing ? "暂停" : "播放");
    }

    private void updateSubtitleBadge() {
        if (subtitleBadge == null) return;
        int trackCount = (player != null && prepared) ? player.audioTracks().size() : 0;
        StringBuilder sb = new StringBuilder(currentSourceLabel);
        if (trackCount > 0) {
            sb.append(" · ").append(trackCount).append(" 条音轨");
        }
        if (currentSubtitleName != null) {
            sb.append(" · 字幕：").append(currentSubtitleName);
        }
        subtitleBadge.setText(sb.toString());
    }

    private void updateKeepScreenOn() {
        boolean keepOn = foreground && player != null && player.isPlaying();
        if (keepOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void showOsd(String text, boolean autoHide) {
        if (osdPill == null || inPipMode) return;
        osdPill.setText(text);
        osdPill.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOsdRunnable);
        if (autoHide) {
            handler.postDelayed(hideOsdRunnable, 1_400L);
        }
    }

    private void hideOsdSoon() {
        handler.removeCallbacks(hideOsdRunnable);
        handler.postDelayed(hideOsdRunnable, 700L);
    }

    private Entry loadSavedEntry(Uri uri) {
        if (uri == null) return null;
        String key = VideoResumePolicy.mediaKey(uri.toString());
        if (key.isEmpty()) return null;
        SharedPreferences prefs = getSharedPreferences(VideoResumePolicy.PREFS_NAME, MODE_PRIVATE);
        return VideoResumePolicy.decode(prefs.getString(key, null));
    }

    private void persistResumeState(boolean completed) {
        if (currentUri == null || player == null || !prepared) return;
        String key = VideoResumePolicy.mediaKey(currentUri.toString());
        if (key.isEmpty()) return;

        long dur = Math.max(0L, player.duration());
        long pos = completed ? 0L : VideoResumePolicy.positionToPersist(player.position(), dur);
        Entry entry = new Entry(pos, System.currentTimeMillis(), currentSpeed, currentResizeMode);

        SharedPreferences prefs = getSharedPreferences(VideoResumePolicy.PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putString(key, VideoResumePolicy.encode(entry));

        Map<String, ?> all = prefs.getAll();
        if (all.size() >= VideoResumePolicy.MAX_ENTRIES) {
            Map<String, Long> timestamps = new HashMap<>();
            for (Map.Entry<String, ?> item : all.entrySet()) {
                Object val = item.getValue();
                if (val instanceof String) {
                    Entry parsed = VideoResumePolicy.decode((String) val);
                    timestamps.put(item.getKey(), parsed == null ? 0L : parsed.updatedAtMs);
                }
            }
            timestamps.put(key, entry.updatedAtMs);
            for (String stale : VideoResumePolicy.keysToEvict(timestamps, VideoResumePolicy.MAX_ENTRIES)) {
                editor.remove(stale);
            }
        }
        editor.apply();
    }

    private void releasePlayer() {
        prepared = false;
        if (playerView != null) {
            playerView.setPlayer(null);
        }
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void dismissDialog() {
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = null;
    }

    private void enterImmersiveMode() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN);
    }

    private Button overlayButton(String text, Runnable action, String description) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextColor(overlayColor(UiTokens.Role.PRIMARY));
        button.setTextSize(13f);
        button.setContentDescription(description);
        button.setMinimumHeight(dp(48));
        button.setMinHeight(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinWidth(dp(48));
        button.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable background = pillDrawable(overlayColor(UiTokens.Role.SOFT), dp(10));
        background.setStroke(dp(1), overlayColor(UiTokens.Role.DIVIDER));
        button.setBackground(background);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    /** 视频画布和遮罩保留黑底，叠在其上的实色控件采用深色主题令牌。 */
    private static int overlayColor(UiTokens.Role role) {
        return UiTokens.color(Direction.GALLERY.value(), role);
    }

    private GradientDrawable pillDrawable(int color, int radiusPx) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radiusPx);
        return bg;
    }

    private LinearLayout.LayoutParams weightLp() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void addHSpacer(LinearLayout parent, int widthDp) {
        View spacer = new View(this);
        parent.addView(spacer, new LinearLayout.LayoutParams(dp(widthDp), 1));
    }

    private void addVSpacer(LinearLayout parent, int heightDp) {
        View spacer = new View(this);
        parent.addView(spacer, new LinearLayout.LayoutParams(1, dp(heightDp)));
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    private static String formatSpeed(float speed) {
        if (Math.abs(speed - Math.round(speed)) < 0.01f) {
            return String.format(Locale.ROOT, "%.1f×", speed);
        }
        return String.format(Locale.ROOT, "%.2f×", speed).replaceAll("0×$", "×");
    }

    private static String fallbackTitle(Uri uri) {
        String seg = uri.getLastPathSegment();
        if (seg == null || seg.trim().isEmpty()) {
            return "视频播放";
        }
        int slash = seg.lastIndexOf('/');
        return slash >= 0 && slash + 1 < seg.length() ? seg.substring(slash + 1) : seg;
    }
}
