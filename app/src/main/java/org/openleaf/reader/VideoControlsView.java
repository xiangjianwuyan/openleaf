/**
 * 文件名：VideoControlsView.java
 * 所属模块：Android / 视频控制层
 * 文件职责：让内嵌和全屏共用时间轴、主控与面板；画面尺寸不受控件显隐影响。
 */
package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.C;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.DefaultTimeBar;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TimeBar;
import java.util.Locale;
import org.openleaf.reader.ReadestIcons.Kind;
import org.openleaf.reader.core.Direction;
import org.openleaf.reader.core.PlayerPalette;
import org.openleaf.reader.core.UiTokens;
import org.openleaf.reader.core.VideoGesturePolicy;
import org.openleaf.reader.core.VideoViewportPolicy;
import org.openleaf.reader.core.VideoViewportPolicy.ClockLayout;
import static org.openleaf.reader.core.VideoGesturePolicy.formatTimeMs;

/** 表层始终与播放器分开，只有画面区域接收空白点击和全屏手势。 */
@UnstableApi
final class VideoControlsView extends FrameLayout implements TimeBar.OnScrubListener {
    private static final int WHITE = UiTokens.color(Direction.GALLERY.value(), UiTokens.Role.PRIMARY);
    private int accent = WHITE;
    private Kind playIcon = Kind.PLAY;
    private long nextSample;
    private boolean sampling, readyForColor;
    private final Runnable sampleFrame = this::sampleFrame;
    private final Activity host;
    private final boolean full;
    private final Runnable pickCaption;
    private final FrameLayout canvas;
    private final LinearLayout top, bottom, row, main, tools, actions;
    private final HorizontalScrollView strip;
    // 同一个时间标签在三种布局间移动，复用参数，避免测量过程中反复分配对象。
    private final LinearLayout.LayoutParams clockLine = new LinearLayout.LayoutParams(-1, -2);
    private final LinearLayout.LayoutParams clockCompact = new LinearLayout.LayoutParams(-2, -2);
    private final LinearLayout.LayoutParams clockRow = Ui.weight();
    private final TextView title, time, speed, mode, notice, hint, rewind, forward;
    private final Runnable playAction;
    final FrameLayout play, tracks, rotate, pip, lock, unlock;
    final View touch;
    final PlayerView video;
    final DefaultTimeBar bar;
    private VideoPlayback playback;
    private AlertDialog dialog;
    private boolean foreground, showing = true, locked, pipMode, touching, merged, singleRow, failed;
    // 只在实际播放开始或中断时变更。字幕、缓冲量等通知不能延长用户的操作时限。
    private boolean advancing;
    private int safeLeft, safeTop, safeRight, safeBottom, viewportHeight;
    private double aspect = 16d / 9;
    private boolean knownSize;
    private long lastPlayTap = -1, previewStart, preview = -1;
    private boolean playTapCanceled;
    private boolean scrubbing;
    private String action;
    // 窗口重新变宽时仍按原始时间码测量，不能拿缩短后的文本反推布局。
    private String clock = "", positionText = "";
    private boolean positionOnly;
    private final Runnable hide = () -> { if (mayHide()) show(false); };
    private final Runnable hideMessage = this::clearMessage;
    private final Runnable hideHint = this::dismissHint;
    // 暂停确认与用户操作异步到达，手动显隐和失焦都应撤销之前的展开请求。
    private int visibilityRevision;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (playback == null || !foreground || (full && !visible())) return;
            progress();
            if (advancing && visible() && SystemClock.uptimeMillis() >= nextSample) sampleFrame();
            // 暂停且缓冲完成后，定位、换片等变化由播放器事件驱动，无需继续定时唤醒。
            if (advancing || playback.player.underlying().isLoading()) postDelayed(this, 350);
        }
    };

    VideoControlsView(Activity host, boolean full, Runnable turnOrExpand, Runnable pickCaption) {
        super(host);
        this.host = host;
        this.full = full;
        this.pickCaption = pickCaption;
        playAction = () -> playback.toggle();
        canvas = new FrameLayout(host);
        addView(canvas, box(-1, -1, Gravity.TOP));
        video = new PlayerView(host);
        video.setUseController(false);
        video.setBackgroundColor(Color.BLACK);
        canvas.addView(video, box(-1, -1, Gravity.CENTER));
        touch = new View(host);
        touch.setContentDescription("显隐视频控件");
        touch.setOnClickListener(v -> show(!showing));
        canvas.addView(touch, box(-1, -1, Gravity.CENTER));
        main = line();
        main.setGravity(Gravity.CENTER);
        rewind = step(-10);
        forward = step(10);
        play = playButton();
        play.setBackground(pill(0xea171917));
        main.addView(rewind, dp(48), dp(48));
        LinearLayout.LayoutParams primary = new LinearLayout.LayoutParams(dp(60), dp(60));
        primary.leftMargin = primary.rightMargin = dp(16);
        main.addView(play, primary);
        main.addView(forward, dp(48), dp(48));
        canvas.addView(main, box(-2, dp(60), Gravity.CENTER));
        notice = text(14);
        notice.setPadding(dp(12), dp(6), dp(12), dp(6));
        notice.setBackground(pill(0xea171917));
        notice.setVisibility(GONE);
        notice.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        if (!full) canvas.addView(notice, box(-2,-2,Gravity.CENTER));
        hint = label("横屏看更大", turnOrExpand);
        hint.setBackground(pill(0xed292f2c));
        hint.setPadding(dp(18), 0, dp(18), 0);
        hint.setVisibility(GONE);
        canvas.addView(hint, box(-2,dp(48),Gravity.CENTER));
        top = line();
        top.setBackground(gradient(false));
        top.addView(icon(Kind.CHEVRON_LEFT, "返回上一页", host::finish));
        title = text(16);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, Ui.weight());
        pip = icon(Kind.PIP, "进入画中画模式", () -> ((VideoPlayerActivity)host).enterPipMode());
        if (!full || !((VideoPlayerActivity) host).supportsPip()) pip.setVisibility(GONE);
        top.addView(pip);
        lock = icon(Kind.LOCK, "锁定屏幕手势", () -> lock(true));
        top.addView(lock);
        top.addView(icon(Kind.MORE, "更多", this::morePanel));
        if (full) addView(top, box(-1,-2,Gravity.TOP));
        unlock = icon(Kind.UNLOCK, "解除锁屏", () -> lock(false));
        unlock.setBackground(pill(0xe0202421));
        unlock.setVisibility(GONE);
        if (full) addView(unlock, box(dp(48),dp(48),Gravity.START | Gravity.CENTER_VERTICAL));
        bottom = Ui.column(host);
        if (full) bottom.setBackground(gradient(true)); else bottom.setBackgroundColor(0xff171a19);
        bar = (DefaultTimeBar) LayoutInflater.from(host).inflate(R.layout.video_time_bar, bottom, false);
        bar.setPlayedColor(accent);
        bar.setBufferedColor(0xffbbc5c0);
        bar.addListener(this);
        bar.setKeyTimeIncrement(1000);
        bottom.addView(bar);
        time = text(13);
        time.setTypeface(Typeface.MONOSPACE);
        time.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        row = line();
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(time, clockRow);
        tools = line();
        speed = label("1.0×", () -> playback.speed(VideoGesturePolicy.nextSpeed(playback.state.speed)));
        mode = label("完整", () -> resize(VideoGesturePolicy.nextResizeMode(playback.state.resize)));
        tracks = icon(Kind.CAPTIONS, "音轨与字幕", this::tracksPanel);
        rotate = icon(full ? Kind.ROTATE : Kind.FULLSCREEN, full ? "切换横竖屏" : "进入独立全屏视频播放器", turnOrExpand);
        tools.addView(speed); tools.addView(mode); tools.addView(tracks); tools.addView(rotate);
        actions = line();
        actions.addView(tools);
        strip = new HorizontalScrollView(host);
        strip.addView(actions);
        strip.setHorizontalScrollBarEnabled(false);
        row.addView(strip, -2, -2);
        bottom.addView(row);
        addView(bottom, box(-1, -2, Gravity.BOTTOM));
        if (full) addView(notice, box(-2, -2, Gravity.CENTER));
        if (full) ViewCompat.setOnApplyWindowInsetsListener(this, (v, insets) -> {
            int types = WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.systemGestures();
            var safe = insets.getInsetsIgnoringVisibility(types);
            safeLeft = safe.left; safeRight = safe.right; safeTop = safe.top; safeBottom = safe.bottom;
            requestLayout();
            return insets;
        });
    }

    private int dp(int n) { return Ui.dp(host, n); }
    private static LayoutParams box(int w, int h, int gravity) { return new LayoutParams(w,h,gravity); }
    private LinearLayout line() {
        LinearLayout l = Ui.row(host);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private GradientDrawable pill(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(36));
        return bg;
    }
    private GradientDrawable gradient(boolean fromBottom) {
        return new GradientDrawable(fromBottom ? GradientDrawable.Orientation.BOTTOM_TOP : GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xf5000000, 0xe9000000, 0xd9000000, 0x00000000});
    }
    private FrameLayout icon(Kind kind, String name, Runnable run) {
        FrameLayout v = ReadestIcons.iconButton(host, kind, 23, WHITE, false, 0, () -> act(run), name);
        v.setTooltipText(name);
        return v;
    }
    private TextView text(int sp) {
        TextView v = new TextView(host);
        v.setSingleLine(true); v.setTextSize(sp); v.setTextColor(WHITE); v.setGravity(Gravity.CENTER);
        return v;
    }
    private TextView label(String name, Runnable run) {
        TextView v = new android.widget.Button(host, null, android.R.attr.borderlessButtonStyle);
        v.setTextSize(14); v.setSingleLine(true); v.setTextColor(WHITE); v.setText(name);
        v.setPadding(dp(3), 0, dp(3), 0);
        v.setMinWidth(dp(48)); v.setMinimumWidth(dp(48)); v.setMinHeight(dp(48)); v.setMinimumHeight(dp(48));
        v.setOnClickListener(x -> act(run));
        return v;
    }
    private TextView step(int seconds) {
        TextView v = label(seconds < 0 ? "−10" : "+10", () -> nudge(seconds * 1000L));
        v.setContentDescription(seconds < 0 ? "快退 10 秒" : "快进 10 秒");
        v.setBackground(pill(0xdf171917));
        v.setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        return v;
    }
    // 监听器只撤销重复抬手，不替代原生点击。读屏 ACTION_CLICK 与键盘仍经 performClick
    // 进入同一个播放动作；设备用例 playTaps 单独检查无障碍点击不被触摸窗口吞掉。
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private FrameLayout playButton() {
        FrameLayout button = icon(Kind.PLAY, "播放", playAction);
        button.setOnTouchListener(this::filterPlayTap);
        return button;
    }

    /**
     * 只合并播放键上的触摸抬手。原生点击可能因解码或绘制积压后才执行，不能用回调
     * 到达时间判断双击。
     */
    private boolean filterPlayTap(View button, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> playTapCanceled = false;
            case MotionEvent.ACTION_MOVE -> {
                // 滚动容器内的快速点按可能还没有进入 pressed 状态，不能只看 isPressed()。
                int slop = ViewConfiguration.get(host).getScaledTouchSlop();
                float x = event.getX(), y = event.getY();
                if (x < -slop || y < -slop || x >= button.getWidth() + slop || y >= button.getHeight() + slop)
                    playTapCanceled = true;
            }
            case MotionEvent.ACTION_UP -> {
                if (playTapCanceled || touching || scrubbing || pipMode || playback == null) return false;
                long up = event.getEventTime();
                if (lastPlayTap < 0 || up < lastPlayTap || up - lastPlayTap > VideoGesturePolicy.DOUBLE_TAP_WINDOW_MS) {
                    lastPlayTap = up;
                    return false;
                }
                // 让原生按钮清理按压态和长按任务；不修改向父容器分发的原事件。
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                try { button.onTouchEvent(cancel); } finally { cancel.recycle(); }
                return true;
            }
        }
        return false;
    }

    private void act(Runnable run) {
        if (playback == null || pipMode || scrubbing || touching) return;
        if (run != playAction) lastPlayTap = -1;
        if (full) ((VideoPlayerActivity)host).cancelPendingTap();
        dismissHint();
        run.run();
        schedule();
    }
    void cancelPlayTap() { lastPlayTap = -1; }
    void bind(VideoPlayback session) {
        playback = session;
        title.setText(session.state.title);
        video.setPlayer(session.player.underlying());
        show(true);
    }
    void unbind() {
        interrupt();
        lastPlayTap = -1;
        playback = null;
        readyForColor = false;
        removeCallbacks(sampleFrame);
        applyAccent(WHITE);
        advancing = foreground = false;
        removeCallbacks(tick);
        removeCallbacks(hide);
        dismissHint();
        if (dialog != null) dialog.dismiss();
        video.setPlayer(null);
        video.setKeepScreenOn(false);
    }

    /** 由内嵌滚动窗口提供可用高度，不依据设备型号或全屏分辨率猜测。 */
    void viewport(int pixels) {
        if (pixels == viewportHeight) return;
        viewportHeight = pixels;
        requestLayout();
    }
    double aspect() { return aspect; }
    private void resize(int value) {
        playback.state.resize = value;
        applyMode();
        message(VideoGesturePolicy.resizeModeLabel(value));
    }
    private void applyMode() {
        int value = playback.state.resize;
        video.setResizeMode(value == VideoGesturePolicy.RESIZE_ZOOM ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : value == VideoGesturePolicy.RESIZE_FILL ? AspectRatioFrameLayout.RESIZE_MODE_FILL : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        mode.setText(value == 0 ? "完整" : value == 1 ? "裁切" : "拉伸");
        mode.setTextColor(value == 0 ? WHITE : accent);
        mode.setContentDescription(VideoGesturePolicy.resizeModeLabel(value) + (value == 0 ? "，切换裁切" : "，恢复完整"));
        requestLayout();
    }
    /** 极矮窗口把主控和工具放进同一横滑区，左右固定返回和更多。复用原控件及监听，
     * 只在跨越高度阈值时调整父容器，时间轴始终只有一个提交者。 */
    private void mergeActions(boolean value, boolean oneLine) {
        if (merged == value && singleRow == oneLine) return;
        if (singleRow) {
            actions.removeView(rewind);
            actions.removeView(forward);
            main.addView(rewind, 0);
            main.addView(forward);
        }
        merged = value;
        singleRow = oneLine;
        // 合并后两行可能紧邻，渐变尾部不能盖暗另一行的按钮。
        top.setBackground(merged ? new android.graphics.drawable.ColorDrawable(0xd9000000) : gradient(false));
        bottom.setBackground(merged ? new android.graphics.drawable.ColorDrawable(0xd9000000) : gradient(true));
        ((ViewGroup) strip.getParent()).removeView(strip);
        ((ViewGroup) main.getParent()).removeView(main);
        ((ViewGroup) pip.getParent()).removeView(pip);
        ((ViewGroup) lock.getParent()).removeView(lock);
        ((ViewGroup) bar.getParent()).removeView(bar);
        ((ViewGroup) time.getParent()).removeView(time);
        title.setVisibility(merged ? GONE : VISIBLE);
        if (merged) {
            top.addView(strip, 1, Ui.weight());
            actions.addView(main, 0, new LinearLayout.LayoutParams(-2, -2));
            actions.addView(pip);
            actions.addView(lock);
            if (singleRow) {
                // 首屏先露出播放和时间轴，左右固定返回和更多。拖动预览会隐藏 main，
                // 因此时间轴必须是它的兄弟节点，避免手指尚未抬起就失去触摸目标。
                main.removeView(rewind);
                main.removeView(forward);
                actions.addView(bar, 1, new LinearLayout.LayoutParams(0, dp(48)));
                actions.addView(rewind, 2);
                actions.addView(forward, 3);
                actions.addView(time, 4, clockCompact);
            } else {
                row.addView(time, clockCompact);
                row.addView(bar, new LinearLayout.LayoutParams(0, dp(48), 1));
            }
        } else {
            top.addView(pip, 2);
            top.addView(lock, 3);
            canvas.addView(main, 2, box(-2, dp(60), Gravity.CENTER));
            row.addView(time, clockRow);
            row.addView(strip, -2, -2);
            bottom.addView(bar, 0, new LinearLayout.LayoutParams(-1, dp(48)));
        }
        LinearLayout.LayoutParams primary = (LinearLayout.LayoutParams) play.getLayoutParams();
        primary.leftMargin = primary.rightMargin = singleRow ? 0 : dp(merged ? 6 : 16);
        bottom.setVisibility(singleRow ? GONE : visible() ? VISIBLE : INVISIBLE);
        strip.scrollTo(0, 0);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        int edge = dp(full ? (width > height ? 24 : 16) : 8);
        int left = Math.max(edge, safeLeft), right = Math.max(edge, safeRight);
        tools.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        time.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        int textWidth = (int) Math.ceil(time.getPaint().measureText(clock));
        boolean separate = width - left - right < textWidth + tools.getMeasuredWidth() + dp(6);
        // 用普通布局的固有高度判断，避免合并后因行数变少而在两种排版间反复切换。
        int rowHeight = separate ? tools.getMeasuredHeight() + time.getMeasuredHeight()
                : Math.max(tools.getMeasuredHeight(), time.getMeasuredHeight());
        int mainTop = VideoViewportPolicy.transportTop(height, safeTop + dp(48),
                height - safeBottom - dp(48) - rowHeight, dp(60));
        int safeHeight = height - safeTop - safeBottom;
        int available = width - left - right;
        int barWidth = full ? VideoViewportPolicy.singleRowBarWidth(safeHeight, available, dp(48)) : 0;
        mergeActions(full && mainTop < 0, barWidth > 0);
        if (singleRow && bar.getLayoutParams().width != barWidth) {
            var params = bar.getLayoutParams();
            params.width = barWidth;
            bar.setLayoutParams(params);
        }
        // 挖孔和系统手势可能使两行连 60dp + 48dp 都放不下。合并行随主键测量，
        // 仅收回不足的高度，转回常规窗口时恢复原尺寸；时间轴始终保留 48dp。
        int playSize = merged ? VideoViewportPolicy.compactPlaySize(safeHeight, dp(48), dp(60)) : dp(60);
        var primary = play.getLayoutParams();
        if (primary.height != playSize) {
            primary.width = primary.height = playSize;
            play.setLayoutParams(primary);
        }
        // 安全区只作用于按钮，不给视频加边距。窄窗亦给时间轴留出拖动距离。
        bottom.setPadding(left, full && !merged ? dp(36) : 0, right, safeBottom);
        top.setPadding(left, safeTop, right, merged ? 0 : dp(32));
        unlock.setTranslationX(left);
        ClockLayout layout = VideoViewportPolicy.compactClock(available,
                safeHeight - playSize - dp(48), textWidth, time.getMeasuredHeight(), dp(96));
        boolean aboveBar = merged ? layout == ClockLayout.ABOVE_BAR : separate;
        // 高度也不够时优先展示当前时间。完整时长仍可从进度条和时间的无障碍描述读取。
        positionOnly = !singleRow && (merged ? layout == ClockLayout.POSITION_ONLY : textWidth > available);
        displayClock();
        int maxTime = merged && !singleRow && !aboveBar ? Math.max(0, available - dp(96)) : Integer.MAX_VALUE;
        if (time.getMaxWidth() != maxTime) time.setMaxWidth(maxTime);
        if (!singleRow && aboveBar != (time.getParent() == bottom)) {
            ((ViewGroup)time.getParent()).removeView(time);
            if (aboveBar) bottom.addView(time, 0, clockLine);
            else row.addView(time, 0, merged ? clockCompact : clockRow);
        }
        bottom.measure(widthSpec, MeasureSpec.UNSPECIFIED);
        int footer = singleRow ? 0 : bottom.getMeasuredHeight();
        int area = full ? height : Math.max(dp(64), (viewportHeight > 0 ? viewportHeight : getResources().getDisplayMetrics().heightPixels) - footer);
        boolean fit = playback == null || playback.state.resize == VideoGesturePolicy.RESIZE_FIT;
        var bounds = VideoViewportPolicy.fit(width, area, aspect);
        boolean compact = !full && (bounds.height < dp(118) || bounds.width < dp(200));
        if (compact) bounds = VideoViewportPolicy.fit(width, Math.max(dp(48), area - dp(60)), aspect);
        int frame = full ? height : bounds.height;
        LayoutParams picture = (LayoutParams)video.getLayoutParams();
        picture.width = full || !fit ? width : bounds.width;
        picture.height = frame;
        picture.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        if (!merged) {
            LayoutParams center = (LayoutParams)main.getLayoutParams();
            center.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            center.topMargin = full ? mainTop : compact ? frame : Math.max(0, (frame - dp(60))/2);
        }
        int canvasHeight = frame + (compact ? dp(60) : 0);
        canvas.getLayoutParams().height = canvasHeight;
        hint.setTranslationY(dp(74));
        if (!full) heightSpec = MeasureSpec.makeMeasureSpec(canvasHeight + footer, MeasureSpec.EXACTLY);
        super.onMeasure(widthSpec, heightSpec);
        if (video.getSubtitleView() != null) {
            int avoid = full && visible() ? Math.max(0, footer - (merged ? 0 : dp(32))) : 0;
            video.getSubtitleView().setPadding(0, 0, 0, Math.min(avoid, frame / 2));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (!full || playback == null) return;
        boolean offer = knownSize && visible() && VideoViewportPolicy.offerLandscape(r-l, b-t, aspect)
                && getHeight()/2 + dp(105) < bottom.getTop();
        if (!offer) dismissHint();
        else if (!playback.state.hinted && !host.isInMultiWindowMode()) {
            playback.state.hinted = true;
            hint.setVisibility(VISIBLE);
            postDelayed(hideHint, 3500);
        }
    }

    private void dismissHint() {
        removeCallbacks(hideHint);
        hint.setVisibility(GONE);
    }
    /** 首帧、暂停和重新展开时补采一次；连续播放复用进度时钟，不单独轮询。 */
    void requestFrameColor() {
        removeCallbacks(sampleFrame);
        if (visible() && foreground && readyForColor) {
            nextSample = SystemClock.uptimeMillis() + 100;
            postDelayed(sampleFrame, 100);
        }
    }

    private void sampleFrame() {
        if (sampling || !readyForColor || !foreground || !visible() || !isShown()
                || !(video.getVideoSurfaceView() instanceof SurfaceView surface)
                || !surface.getHolder().getSurface().isValid()) return;
        nextSample = SystemClock.uptimeMillis() + 2500;
        VideoPlayback session = playback;
        Bitmap sample = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        sampling = true;
        try {
            PixelCopy.request(surface, sample, result -> {
                sampling = false;
                try {
                    // 只读视频表面，不含控制层、字幕或系统窗口；不得跨片回填。
                    if (session != playback || !foreground || !visible() || !readyForColor) return;
                    if (result != PixelCopy.SUCCESS) {
                        applyAccent(WHITE);
                        return;
                    }
                    int[] pixels = new int[24 * 24];
                    sample.getPixels(pixels, 0, 24, 0, 0, 24, 24);
                    // 最浅按钮底来自快进/快退的半透明深底叠在纯白视频上。
                    int color = PlayerPalette.accent(pixels, 0xff353635, 0xff171917, WHITE);
                    if (color == WHITE || accent == WHITE || Math.abs(Color.red(color) - Color.red(accent))
                            + Math.abs(Color.green(color) - Color.green(accent))
                            + Math.abs(Color.blue(color) - Color.blue(accent)) >= 48) applyAccent(color);
                } finally {
                    sample.recycle();
                }
            }, getHandler());
        } catch (IllegalArgumentException unavailable) {
            // 切换全屏或旋转时 Surface 可能刚被销毁。
            sampling = false;
            sample.recycle();
            applyAccent(WHITE);
        }
    }

    private void applyAccent(int color) {
        if (accent == color) return;
        accent = color;
        ReadestIcons.tintIconButton(play, playIcon, 30, color);
        rewind.setTextColor(color);
        forward.setTextColor(color);
        bar.setPlayedColor(color);
        mode.setTextColor(playback != null && playback.state.resize != 0 ? color : WHITE);
    }

    void refresh(boolean ready, boolean failed, boolean started) {
        if (playback == null) return;
        this.failed = failed;
        foreground = started;
        var state = playback.state;
        VideoSize size = playback.player.underlying().getVideoSize();
        if (size.width > 0 && size.height > 0) {
            double current = VideoViewportPolicy.aspect(size.width, size.height, size.pixelWidthHeightRatio);
            if (!knownSize || aspect != current) {
                knownSize = true;
                aspect = current;
                requestLayout();
            }
        }
        String next = failed ? "重试" : state.ended ? "重播" : playback.playingIntent() ? "暂停" : "播放";
        if (!next.equals(action)) {
            action = next;
            play.setContentDescription(next);
            play.setTooltipText(next);
            playIcon = failed || state.ended ? Kind.REDO : next.equals("暂停") ? Kind.PAUSE : Kind.PLAY;
            ReadestIcons.tintIconButton(play, playIcon, 30, accent);
        }
        tracks.setEnabled(ready && !failed);
        tracks.setAlpha(tracks.isEnabled() ? 1 : 0.55f);
        speed.setText(speedLabel(state.speed));
        speed.setContentDescription("播放倍速 " + speed.getText());
        if (mode.getContentDescription() == null || !mode.getContentDescription().toString().startsWith(VideoGesturePolicy.resizeModeLabel(state.resize))) applyMode();
        boolean playing = started && playback.player.isPlaying();
        boolean canSample = ready && !failed && started;
        if (readyForColor != canSample || (advancing && !playing)) {
            readyForColor = canSample;
            requestFrameColor();
        }
        if (failed) applyAccent(WHITE);
        if (advancing != playing) {
            advancing = playing;
            video.setKeepScreenOn(playing);
            // 用户点按、拖动结束和面板关闭仍从操作时重新计时。普通状态刷新只更新显示。
            schedule();
        }
        syncProgress();
    }

    /** 全屏控件收起后停掉进度轮询，重新展开时立即取当前位置；内嵌页的时间轴始终可见。 */
    private void syncProgress() {
        removeCallbacks(tick);
        tick.run();
    }

    private static String speedLabel(float speed) {
        return String.format(Locale.ROOT, "%.2f", speed).replaceFirst("0$", "") + "×";
    }

    private void progress() {
        var p = playback.player;
        boolean seekable = playback.canSeek();
        if (bar.isEnabled() != seekable || rewind.getTag() == null) {
            rewind.setTag(Boolean.TRUE);
            if (!seekable) preview = -1;
            bar.setEnabled(seekable);
            bar.setUnplayedColor(seekable ? 0xff89938d : 0xff676d69);
            rewind.setEnabled(seekable); forward.setEnabled(seekable);
            rewind.setAlpha(seekable ? 1 : 0.5f); forward.setAlpha(rewind.getAlpha());
        }
        if (scrubbing || preview >= 0) return;
        long total = p.duration();
        long pos = Math.max(0, p.position());
        positionText = formatTimeMs(pos);
        String nextClock = positionText + " / " + (total > 0 ? formatTimeMs(total) : "--:--");
        if (!nextClock.equals(clock)) {
            // 即便只显示当前位置，准备完成后总时长的位数变化也可能改变所需行数。
            if (clock.length() != nextClock.length()) requestLayout();
            clock = nextClock;
            time.setContentDescription(clock);
            displayClock();
        }
        bar.setDuration(total > 0 ? total : C.TIME_UNSET);
        bar.setPosition(pos);
        bar.setContentDescription("播放进度 " + clock + (seekable ? "" : "，不可跳转"));
        String scheme = playback.state.uri.getScheme();
        boolean network = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        bar.setBufferedPosition(network && seekable ? p.underlying().getBufferedPosition() : 0);
    }

    private void displayClock() {
        String label = positionOnly ? positionText : clock;
        if (!label.contentEquals(time.getText())) time.setText(label);
    }

    void nudge(long ms) {
        if (playback == null || !playback.canSeek()) return;
        playback.seek(playback.player.position() + ms);
        schedule();
    }

    @Override public void onScrubStart(TimeBar source, long pos) {
        if (touching || playback == null || !playback.canSeek()) return;
        // 时间轴已接管手势，上一击还在等待双击判定时不能再触发控件显隐。
        if (full) ((VideoPlayerActivity) host).cancelPendingTap();
        scrubbing = true;
        previewStart = playback.player.position();
        removeCallbacks(hide);
        dismissHint();
        preview(pos, previewStart);
    }
    @Override public void onScrubMove(TimeBar source, long pos) {
        if (scrubbing) preview(pos, previewStart);
    }
    @Override public void onScrubStop(TimeBar source, long pos, boolean canceled) {
        if (!scrubbing) return;
        scrubbing = false;
        endPreview(canceled ? -1 : pos);
    }
    long target() { return preview; }
    /** 从按下到松手统一保护时间轴和画面手势，包含尚未达到长按阈值的等待时间。 */
    boolean interacting() { return touching || scrubbing; }
    void preview(long pos, long from) {
        preview = pos;
        bar.setPosition(pos);
        // 拖动会临时替换时间轴的位置，读屏也应读出预览值，提交或取消后由 progress 恢复。
        String target = formatTimeMs(pos);
        bar.setContentDescription("预览进度 " + target);
        String delta = String.format(Locale.ROOT, "%+.1f 秒", (pos - from) / 1000d);
        message(target + "   " + delta, false);
    }
    void endPreview(long pos) {
        preview = -1;
        clearMessage();
        if (playback != null) {
            if (pos >= 0) playback.seek(pos);
            // 抬手只提交一次；取消则保留真实位置。字幕重绑必须在两种结果确定后再取快照。
            if (!touching) playback.interactionFinished();
            progress();
        }
        schedule();
    }
    boolean beginTouch() {
        if (scrubbing || pipMode) return false;
        touching = true;
        removeCallbacks(hide);
        return true;
    }
    void endTouch() {
        touching = false;
        // 画面横滑已提交定位，长按也已恢复常规倍速，此时才能按最新状态重绑字幕。
        if (playback != null) playback.interactionFinished();
        schedule();
    }

    /** 打断时先撤销本页提交权，再让 Media3 结束拖动，迟到的 ACTION_UP 不得写入新片。 */
    void interrupt() {
        visibilityRevision++;
        boolean hadPreview = preview >= 0;
        touching = scrubbing = false;
        preview = -1;
        if (bar.isPressed()) {
            bar.setEnabled(false);
            if (playback != null) bar.setEnabled(playback.canSeek());
        }
        // 暂停时没有下一次定时刷新。撤销拖动后立即还原滑块和读屏时间，不提交定位。
        if (hadPreview && playback != null) progress();
        clearMessage();
        removeCallbacks(hide);
        // 失焦、旋转等中断可能没有配对的抬手，不能让已经读完的字幕一直等待。
        if (playback != null) playback.interactionFinished();
    }
    boolean visible() { return showing && !locked && !pipMode; }
    boolean locked() { return locked; }
    void lock(boolean value) {
        locked = value;
        show(!value);
        unlock.setVisibility(value ? VISIBLE : GONE);
        if (value) wakeUnlock();
    }
    private final Runnable dimUnlock = this::dim;
    private void dim() { unlock.setAlpha(0.35f); }
    void wakeUnlock() {
        unlock.setAlpha(1);
        removeCallbacks(dimUnlock);
        postDelayed(dimUnlock, 2500);
    }
    void pip(boolean value) {
        pipMode = value;
        if (value) { interrupt(); closePanel(); }
        unlock.setVisibility(!value && locked ? VISIBLE : GONE);
        show(!value);
    }
    void show(boolean value) {
        visibilityRevision++;
        showing = value;
        requestFrameColor();
        boolean display = visible();
        if (!display) dismissHint();
        top.setVisibility(display ? VISIBLE : INVISIBLE);
        bottom.setVisibility(singleRow ? GONE : display || !full ? VISIBLE : INVISIBLE);
        main.setVisibility(display && notice.getVisibility() != VISIBLE ? VISIBLE : INVISIBLE);
        if (full) syncProgress();
        requestLayout();
        schedule();
    }
    /** 播放意图先变，播放线程随后才停止渲染并更新位置。将消息排在暂停指令之后，
     * 再回应用线程取最终位置；只补采一次，不让旧消息操作新绑定的播放器。 */
    void revealPaused() {
        VideoPlayback session = playback;
        int revision = visibilityRevision;
        var engine = session.player.underlying();
        engine.createMessage((type, payload) -> {
            if (playback != session || !foreground || engine.getPlayWhenReady()) return;
            // 内嵌时间轴始终可见；全屏展开时 show 会同步时间轴。
            if (!full || visible()) progress();
            if (revision == visibilityRevision && !showing && !locked && !pipMode) show(true);
        }).setLooper(engine.getApplicationLooper()).send();
    }
    private boolean mayHide() {
        AccessibilityManager manager = host.getSystemService(AccessibilityManager.class);
        return foreground && visible() && !failed && !touching && !scrubbing && dialog == null
                && playback != null && playback.player.isPlaying() && !playback.state.ended
                && (manager == null || !manager.isTouchExplorationEnabled());
    }
    void schedule() {
        removeCallbacks(hide);
        if (mayHide()) postDelayed(hide, 4000);
    }
    void message(String content) { message(content, true); }
    void message(String content, boolean temporary) {
        if (pipMode || locked) return;
        dismissHint();
        removeCallbacks(hideMessage);
        notice.setText(content);
        notice.setVisibility(VISIBLE);
        main.setVisibility(INVISIBLE);
        if (temporary) postDelayed(hideMessage, 1400);
    }
    void clearMessage() {
        removeCallbacks(hideMessage);
        notice.setVisibility(GONE);
        main.setVisibility(visible() ? VISIBLE : INVISIBLE);
    }
    boolean closePanel() {
        if (dialog == null) return false;
        dialog.dismiss();
        return true;
    }
    private void panel(String name, LinearLayout content) {
        removeCallbacks(hide);
        ScrollView scroll = new ScrollView(host);
        Ui.pad(content, 16);
        scroll.addView(content);
        AlertDialog modal = new AlertDialog.Builder(host).setTitle(name).setView(scroll).setNegativeButton("关闭", null).create();
        dialog = modal;
        modal.setOnDismissListener(d -> {
            if (dialog == modal) { dialog = null; schedule(); }
        });
        modal.show();
        boolean side = getWidth() > getHeight() && getWidth() >= dp(560);
        modal.getWindow().setGravity(side ? Gravity.END : Gravity.BOTTOM);
        modal.getWindow().setLayout(side ? dp(360) : -1, -2);
    }
    private void option(LinearLayout content, String label, Runnable action) {
        var button = Ui.button(host, label, () -> {
            closePanel();
            if (playback != null) action.run();
        });
        button.setMinHeight(dp(48));
        content.addView(button);
    }
    private void tracksPanel() {
        LinearLayout panel = Ui.column(host);
        panel.addView(Ui.title(host, "音轨", 16));
        var choices = playback.player.audioTracks();
        if (choices.isEmpty()) panel.addView(Ui.text(host, "未检测到可选音轨", 14, Ui.MUTED));
        for (var track : choices) {
            option(panel, (track.selected ? "✓ " : "") + track.label + (track.supported ? "" : "（不支持）"), () -> playback.select(track));
            panel.getChildAt(panel.getChildCount()-1).setEnabled(track.supported);
        }
        Ui.gap(panel, 12);
        var caption = playback.state.subtitle;
        panel.addView(Ui.text(host, caption == null ? "未加载外挂字幕" : "当前字幕：" + caption.getLastPathSegment(), 14, Ui.MUTED));
        // 可以单独取消尚未到达的云端文档，保留当前画面和已经生效的字幕。
        if (playback.state.pendingSubtitle != null) {
            option(panel, "取消加载字幕", playback::cancelPendingSubtitle);
        }
        option(panel, "选择字幕文件（.srt / .vtt）", pickCaption);
        if (caption != null) option(panel, "移除外挂字幕", () -> playback.attach(null, false));
        panel("音轨与字幕", panel);
    }
    /** 内嵌页的快捷按钮在控制层之外，和全屏图标一样先过滤解绑后迟到的点击。 */
    void more() { act(this::morePanel); }

    private void morePanel() {
        LinearLayout panel = Ui.column(host);
        panel.addView(Ui.text(host, playback.state.title + "\n" + playback.state.source, 15, Ui.INK));
        if (full) option(panel, "跟随系统", () -> host.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
        option(panel, "拉伸（会变形）", () -> resize(VideoGesturePolicy.RESIZE_FILL));
        panel.addView(Ui.title(host, "播放倍速", 16));
        for (float value : VideoGesturePolicy.PLAYBACK_SPEEDS) {
            option(panel, (value == playback.state.speed ? "✓ " : "") + speedLabel(value), () -> playback.speed(value));
        }
        panel("更多", panel);
    }
}
