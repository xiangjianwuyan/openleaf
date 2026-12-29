/**
 * 文件名：VideoPlayerActivity.java
 * 所属模块：Android / 独立视频页
 * 文件职责：承接直开与内嵌会话，处理全屏手势、方向、画中画以及返回结果。
 */
package org.openleaf.reader;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import org.openleaf.reader.core.VideoGesturePolicy;
import org.openleaf.reader.core.VideoGesturePolicy.GestureKind;

/** 单独持有全屏窗口及解码器；只把可序列化快照交还给原媒体页。 */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class VideoPlayerActivity extends Activity {
    public static final String EXTRA_TITLE = Intent.EXTRA_TITLE;
    public static final String EXTRA_SOURCE_LABEL = "org.openleaf.reader.extra.VIDEO_SOURCE_LABEL";
    public static final String EXTRA_START_POSITION_MS = "org.openleaf.reader.extra.VIDEO_START_POSITION_MS";
    private static final String EXTRA_VIDEO_URI = "org.openleaf.reader.extra.VIDEO_URI";
    private static final int REQUEST_SUBTITLE = 8401;
    private static final long SEEK_STEP_MS = 10_000L;
    private static final long LONG_PRESS_DELAY_MS = 450L;

    // 只在主线程登记当前小窗。用弱引用让原页可以在换片时通知它停止，
    // 不延长窗口或解码器寿命；进程重启仍走保存状态的兜底路径。
    private static final Map<String, WeakReference<VideoPlayerActivity>> pipSessions = new HashMap<>();
    private final WeakReference<VideoPlayerActivity> pipOwner = new WeakReference<>(this);

    private static VideoPlayerActivity matchingPip(VideoPlaybackSnapshot waiting) {
        var ref = pipSessions.get(waiting.session);
        var page = ref == null ? null : ref.get();
        return page != null && page.inPipMode && page.playback != null && waiting.matches(page.playback.state)
                ? page : null;
    }

    static VideoPlaybackSnapshot pipSession(VideoPlaybackSnapshot waiting) {
        var page = matchingPip(waiting);
        return page == null ? null : page.playback.state;
    }

    /** finish 异步关闭系统窗口。先保存进度并停播，避免新片就绪时旧片仍在出声。 */
    static void finishReplacedPip(VideoPlaybackSnapshot waiting) {
        var page = matchingPip(waiting);
        if (page == null) return;
        page.playback.foreground(false, false);
        page.finish();
    }

    /**
     * 直开时通过 data/ClipData 传递 FileProvider 和 SAF 的读取权。
     * 此入口的 0 表示未指定位置，允许读取历史断点；内嵌交接另走 handoff。
     */
    public static Intent createIntent(Context context, Uri uri, String title, String source, long startMs) {
        Intent intent = new Intent(context, VideoPlayerActivity.class)
                .putExtra(EXTRA_VIDEO_URI, uri.toString())
                .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_SOURCE_LABEL, source);
        attachReadUri(intent, uri);
        if (startMs > 0) intent.putExtra(EXTRA_START_POSITION_MS, startMs);
        return intent;
    }

    /**
     * 同包交接只传递 URI 字符串和快照，不重复申请 SAF 的 URI grant。
     *
     * <p>媒体页与全屏页属于同一 UID。父页已经拥有系统文件选择器授予的临时或持久
     * 读取权，再把同一个 {@code content://} URI 放进 {@code ClipData} 并附带
     * {@link Intent#FLAG_GRANT_READ_URI_PERMISSION} 会让部分 ROM 重新走
     * {@code UriGrantsManager} 的转授校验，反而在启动目标 Activity 前抛出
     * {@link SecurityException}。快照中的 URI 已足够让同 UID 的目标页读取；直开、
     * EPUB FileProvider 等跨入口场景仍使用 {@link #createIntent} 的标准授权路径。</p>
     *
     * <p>会话中的 0 是用户选定的片头，不能按直开约定读取历史。</p>
     */
    static Intent handoff(Context context, VideoPlaybackSnapshot s) {
        Intent intent = new Intent(context, VideoPlayerActivity.class)
                .putExtra(EXTRA_VIDEO_URI, s.uri.toString())
                .putExtra(EXTRA_TITLE, s.title)
                .putExtra(EXTRA_SOURCE_LABEL, s.source)
                .putExtra(VideoPlaybackSnapshot.EXTRA, s.bundle());
        return intent;
    }

    /**
     * content URI 的临时读取权不会因为两个 Activity 属于同一应用就自动复制。
     * data 与 ClipData 同时设置，兼容 DocumentsUI、FileProvider 和不同 ROM 的
     * URI grant 检查；file/http URI 不需要额外授予权限。
     */
    private static void attachReadUri(Intent intent, Uri uri) {
        if (uri == null) return;
        intent.setData(uri);
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            intent.setClipData(ClipData.newRawUri("OpenLeaf video", uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager audioManager;
    private float touchSlopPx;
    VideoControlsView controls;
    VideoPlayback playback;
    private View touchLayer;
    private boolean foreground, inPipMode, pipRequested, longPressBoosting, pointerMoved, tracking;
    // 系统关闭小窗时，停止窗口和退出画中画的通知可能先后互换；正常放大只会退出小窗。
    private boolean stopped, pipExitPending;
    private String pickingSession;
    private GestureKind activeGesture = GestureKind.NONE;
    private float downX, downY, lastTapX, lastTapY, gestureStartBrightness;
    private int gestureStartVolume, maxStreamVolume;
    private long gestureStartPosMs, lastTapTimeMs = -1;
    private final Runnable confirmSingleTap = this::finishSingleTap;
    private final Runnable longPressRunnable = () -> {
        if (!tracking || pointerMoved || playback == null || !playback.player.isPlaying()) return;
        longPressBoosting = true;
        playback.player.setPlaybackSpeed(VideoGesturePolicy.LONG_PRESS_SPEED);
        controls.message("临时 2× · 松手恢复", false);
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        audioManager = getSystemService(AudioManager.class);
        touchSlopPx = ViewConfiguration.get(this).getScaledTouchSlop();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        load(getIntent(), saved);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        pipExitPending = false;
        interrupt();
        unregisterPip();
        playback.release(true);
        playback = null;
        setIntent(intent);
        setResult(RESULT_CANCELED);
        load(intent, null);
    }
    private void load(Intent intent, Bundle saved) {
        var state = VideoPlaybackSnapshot.read(saved == null ? intent.getBundleExtra(VideoPlaybackSnapshot.EXTRA)
                : saved.getBundle(VideoPlaybackSnapshot.EXTRA));
        if (state == null) {
            // 系统可能仍持有升级前的直开任务，兼容其 data 字段。
            String encoded = intent.getStringExtra(EXTRA_VIDEO_URI);
            Uri uri = encoded == null ? intent.getData() : Uri.parse(encoded);
            if (uri == null) { finish(); return; }
            String title = intent.getStringExtra(EXTRA_TITLE);
            String source = intent.getStringExtra(EXTRA_SOURCE_LABEL);
            if (title == null || title.trim().isEmpty()) title = uri.getLastPathSegment();
            state = new VideoPlaybackSnapshot(this, uri, title == null ? "视频播放" : title,
                    source == null ? "本地视频" : source, intent.getLongExtra(EXTRA_START_POSITION_MS, C.TIME_UNSET));
        }
        pickingSession = saved == null ? null : saved.getString("pickingSession");
        controls = new VideoControlsView(this, true, this::toggleOrientation, this::openSubtitlePicker);
        controls.setBackgroundColor(android.graphics.Color.BLACK);
        touchLayer = controls.touch;
        touchLayer.setOnTouchListener((v, event) -> handleGestureTouch(event));
        setContentView(controls);
        playback = new VideoPlayback(this, controls, state, () -> {});
        playback.start(foreground);
        if (saved != null && saved.getBoolean("locked")) controls.lock(true);
        if (isInPictureInPictureMode()) setPip(true);
        immersive();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (playback == null) return;
        out.putBundle(VideoPlaybackSnapshot.EXTRA, playback.snapshot().bundle());
        out.putString("pickingSession", pickingSession);
        out.putBoolean("locked", controls.locked());
    }

    @Override public void finish() {
        if (playback != null && !isFinishing() && getIntent().hasExtra(VideoPlaybackSnapshot.EXTRA)) {
            setResult(RESULT_OK, new Intent().putExtra(VideoPlaybackSnapshot.EXTRA, playback.snapshot().bundle()));
        }
        super.finish();
    }

    @Override public void onBackPressed() {
        if (controls == null) { finish(); return; }
        if (controls.closePanel()) return;
        if (controls.locked()) {
            controls.wakeUnlock();
            android.widget.Toast.makeText(this, "请先解除手势锁", android.widget.Toast.LENGTH_SHORT).show();
        } else finish();
    }

    @Override protected void onStart() {
        super.onStart();
        stopped = false;
        if (inPipMode && playback != null) playback.foreground(true, false);
    }
    @Override protected void onResume() {
        super.onResume();
        pipExitPending = false;
        foreground = true;
        immersive();
        if (playback != null) playback.foreground(true, false);
    }
    @Override protected void onPause() {
        interrupt();
        foreground = false;
        if (playback != null && !isInPictureInPictureMode() && !inPipMode && !pipRequested) {
            playback.foreground(false, pickingSession != null || isChangingConfigurations());
        }
        super.onPause();
    }
    @Override protected void onStop() {
        // 进入可见的小窗只需跨过 onPause。窗口已经停止时，即使系统还没撤销
        // 画中画标志，也要先保存实际位置并停止输出，避免不可见的任务继续播放。
        stopped = true;
        if (playback != null) {
            playback.foreground(false, pickingSession != null || isChangingConfigurations());
        }
        super.onStop();
        finishDismissedPip();
    }

    /** 系统可能只将关闭的小窗任务移到后台。主动结束后沿用正常返回协议，交还暂停快照。 */
    private void finishDismissedPip() {
        if (stopped && pipExitPending && !isFinishing() && !isChangingConfigurations()) {
            pipExitPending = false;
            finish();
        }
    }
    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterPip();
        if (playback != null) playback.release(false);
        super.onDestroy();
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        interrupt();
        if (controls != null) { controls.requestApplyInsets(); controls.requestLayout(); controls.schedule(); }
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) interrupt();
        else if (!inPipMode) { immersive(); if (controls != null) controls.schedule(); }
    }
    private void immersive() {
        if (inPipMode) return;
        var system = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        system.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        system.hide(WindowInsetsCompat.Type.systemBars());
    }
    private void toggleOrientation() {
        interrupt();
        setRequestedOrientation(controls.getWidth() > controls.getHeight()
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }
    boolean supportsPip() { return getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE); }
    private void unregisterPip() {
        if (playback != null) {
            // 重建时新窗口可能已接手相同会话，旧窗口只能撤销自己的登记。
            pipSessions.remove(playback.state.session, pipOwner);
        }
    }

    private void setPip(boolean value) {
        pipRequested = false;
        inPipMode = value;
        if (playback == null) return;
        if (value && getIntent().hasExtra(VideoPlaybackSnapshot.EXTRA)) {
            var state = playback.snapshot();
            pipSessions.put(state.session, pipOwner);
        } else unregisterPip();
        controls.pip(value);
    }

    void enterPipMode() {
        if (inPipMode || !supportsPip() || pickingSession != null || controls.locked()) return;
        interrupt();
        int ratio = (int) Math.round(1000 * Math.max(.43, Math.min(2.35, controls.aspect())));
        try {
            pipRequested = true;
            if (enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(ratio, 1000)).build())) {
                setPip(true);
                return;
            }
        } catch (IllegalStateException | UnsupportedOperationException ignored) { }
        pipRequested = false;
        controls.message("无法进入画中画");
    }
    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!isFinishing() && playback != null && playback.player.isPlaying()) enterPipMode();
    }
    @Override public void onPictureInPictureModeChanged(boolean value, Configuration config) {
        super.onPictureInPictureModeChanged(value, config);
        interrupt();
        pipExitPending = !value && inPipMode && !foreground;
        setPip(value);
        finishDismissedPip();
        if (!value && !stopped) immersive();
    }

    private void openSubtitlePicker() {
        pickingSession = playback.state.session;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQUEST_SUBTITLE);
        } catch (ActivityNotFoundException e) {
            pickingSession = null;
            controls.message("系统文件选择器不可用");
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_SUBTITLE || playback == null || !playback.state.session.equals(pickingSession)) return;
        pickingSession = null;
        if (result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { /* 临时授权仍可在当前会话读取。 */ }
            playback.attach(uri, false);
        }
    }

    /** 失焦、转向和画中画都可能没有配对的抬手事件。 */
    private void interrupt() {
        cancelPendingTap();
        handler.removeCallbacks(longPressRunnable);
        if (longPressBoosting && playback != null) playback.player.setPlaybackSpeed(playback.state.speed);
        tracking = longPressBoosting = false;
        activeGesture = GestureKind.NONE;
        if (controls != null) controls.interrupt();
    }

    private boolean handleGestureTouch(MotionEvent event) {
        if (inPipMode || playback == null) return false;
        int action = event.getActionMasked();
        if (controls.locked()) {
            if (action == MotionEvent.ACTION_UP) controls.wakeUnlock();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            controls.cancelPlayTap();
            tracking = controls.beginTouch();
            if (!tracking) return false;
            downX = event.getX(); downY = event.getY();
            pointerMoved = false;
            handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS);
            return true;
        }
        if (!tracking) return true;
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
            interrupt();
            controls.endPreview(-1);
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - downX, dy = event.getY() - downY;
            if (Math.abs(dx) > touchSlopPx || Math.abs(dy) > touchSlopPx) {
                if (!pointerMoved) controls.cancelPlayTap();
                pointerMoved = true;
                handler.removeCallbacks(longPressRunnable);
            }
            if (longPressBoosting) return true;
            if (activeGesture == GestureKind.NONE) {
                activeGesture = VideoGesturePolicy.classify(downX, downY, dx, dy,
                        touchLayer.getWidth(), touchLayer.getHeight(), touchSlopPx, false);
                if (activeGesture != GestureKind.NONE) {
                    pointerMoved = true;
                    cancelPendingTap();
                    beginGesture(activeGesture);
                }
            }
            applyGestureMove(activeGesture, dx, dy);
        } else if (action == MotionEvent.ACTION_UP) {
            tracking = false;
            handler.removeCallbacks(longPressRunnable);
            if (longPressBoosting) {
                playback.player.setPlaybackSpeed(playback.state.speed);
                longPressBoosting = false;
                controls.clearMessage();
            } else if (activeGesture == GestureKind.SEEK) controls.endPreview(controls.target());
            else if (pointerMoved) controls.clearMessage();
            else handleTap(event.getX(), event.getY(), event.getEventTime());
            activeGesture = GestureKind.NONE;
            controls.endTouch();
        }
        return true;
    }

    private void beginGesture(GestureKind kind) {
        if (kind == GestureKind.SEEK) {
            gestureStartPosMs = Math.max(0L, playback.player.position());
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
            if (!playback.canSeek()) return;
            long pos = VideoGesturePolicy.computeSeekTargetMs(gestureStartPosMs, playback.player.duration(), dx, touchLayer.getWidth());
            controls.preview(pos, gestureStartPosMs);
        } else if (kind == GestureKind.BRIGHTNESS) {
            float brightness = VideoGesturePolicy.computeBrightness(gestureStartBrightness, dy, touchLayer.getHeight());
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = brightness;
            getWindow().setAttributes(lp);
            int pct = Math.round(brightness * 100f);
            controls.message("亮度 " + pct + "%", false);
        } else if (kind == GestureKind.VOLUME && audioManager != null) {
            int targetVol = VideoGesturePolicy.computeVolumeIndex(
                    gestureStartVolume, maxStreamVolume, dy, touchLayer.getHeight());
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);
            } catch (SecurityException ignored) {
            }
            int pct = Math.round((targetVol * 100f) / maxStreamVolume);
            controls.message("音量 " + pct + "%", false);
        }
    }

    private void handleTap(float tapX, float tapY, long now) {
        if (lastTapTimeMs >= 0 && VideoGesturePolicy.isDoubleTap(
                now - lastTapTimeMs, tapX - lastTapX, tapY - lastTapY, Ui.dp(this, 96))) {
            cancelPendingTap();
            int width = Math.max(1, touchLayer.getWidth());
            if (tapX < width * 0.33f) {
                controls.nudge(-SEEK_STEP_MS);
            } else if (tapX > width * 0.67f) {
                controls.nudge(SEEK_STEP_MS);
            } else {
                playback.toggle();
            }
            return;
        }
        // 距离过远的第二击不是双击；先结算上一击，再为本次点按留出判定窗口。
        if (lastTapTimeMs >= 0) finishSingleTap();
        lastTapTimeMs = now;
        lastTapX = tapX;
        lastTapY = tapY;
        handler.postAtTime(confirmSingleTap, now + VideoGesturePolicy.DOUBLE_TAP_WINDOW_MS + 1);
    }

    void cancelPendingTap() {
        handler.removeCallbacks(confirmSingleTap);
        lastTapTimeMs = -1L;
    }

    private void finishSingleTap() {
        cancelPendingTap();
        if (foreground && !controls.locked() && !inPipMode) touchLayer.performClick();
    }

}
