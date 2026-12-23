package org.openleaf.reader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.provider.Settings;
import android.view.View;
import android.widget.FrameLayout;
import org.openleaf.reader.core.PageMotionPolicy;

/**
 * 文件名：EpubPageMotionFrame.java
 * 所属模块：Android / EPUB 阅读器
 * 文件职责：在原 WebView 视口上绘制翻页过渡，等待目标帧期间保留旧页，不接管触摸与定位。
 */
final class EpubPageMotionFrame extends FrameLayout {
    private final ReaderPagePainter painter = new ReaderPagePainter();
    private Bitmap outgoing;
    private ValueAnimator animator;
    private int paper, direction, mode;
    private float progress;
    private boolean waiting;
    private final Runnable expire = this::stop;

    EpubPageMotionFrame(Context context) {
        super(context);
        setClipChildren(true);
    }

    /** 仅表达视觉忙碌状态，不能用作 CFI 或进度保存锁。 */
    boolean active() { return outgoing != null; }

    /** 目标页渲染前冻结当前视口；截图受 4 MiB 限额保护，失败直接走无动画翻页。 */
    void prepare(int selectedMode, int paperColor, int visualDirection) {
        stop();
        if (selectedMode <= 0 || disabled() || getChildCount() == 0
                || getWidth() <= 0 || getHeight() <= 0) return;
        Bitmap snapshot = null;
        try {
            double scale = Math.min(1d, Math.sqrt(1_048_576d / ((double) getWidth() * getHeight())));
            snapshot = Bitmap.createBitmap(Math.max(1, (int) (getWidth() * scale)),
                    Math.max(1, (int) (getHeight() * scale)), Bitmap.Config.ARGB_8888);
            snapshot.eraseColor(paperColor);
            Canvas canvas = new Canvas(snapshot);
            canvas.scale((float) snapshot.getWidth() / getWidth(),
                    (float) snapshot.getHeight() / getHeight());
            getChildAt(0).draw(canvas);
            outgoing = snapshot;
            paper = paperColor;
            direction = visualDirection;
            mode = selectedMode;
            progress = 0f;
            waiting = true;
            // 资源或 WebView 回调异常不能让旧页永久遮挡阅读；超时仅撤销视觉层。
            postDelayed(expire, 6_000L);
            invalidate();
        } catch (RuntimeException | OutOfMemoryError error) {
            if (snapshot != null) snapshot.recycle();
            stop();
        }
    }

    /** 只能在目标页视觉帧确认后调用，避免把上一页当成目标页参与双页平移。 */
    void enter() {
        if (outgoing == null || !waiting) return;
        if (disabled()) { stop(); return; }
        waiting = false;
        removeCallbacks(expire);
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        animator = next;
        next.setDuration(mode == 3 ? 360 : mode == 2 ? 180 : 250);
        next.addUpdateListener(value -> {
            progress = (Float) value.getAnimatedValue();
            if (mode == 1 && getChildCount() > 0) {
                getChildAt(0).setTranslationX(direction * (1f - progress) * getWidth());
            }
            invalidate();
        });
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (animator == ended) stop();
            }
        });
        if (mode == 1) getChildAt(0).setTranslationX(direction * (float) getWidth());
        next.start();
    }

    /** 暂停、重载、尺寸变化及销毁时同步还原视图属性，过期回调不会重启动画。 */
    void stop() {
        removeCallbacks(expire);
        ValueAnimator previous = animator;
        animator = null;
        if (previous != null) previous.cancel();
        // 硬件绘制命令可能仍引用位图，让 GC 在渲染线程释放引用后回收。
        outgoing = null;
        waiting = false;
        if (getChildCount() > 0) getChildAt(0).setTranslationX(0f);
        invalidate();
    }

    private boolean disabled() {
        return PageMotionPolicy.skipMotion(scale(Settings.Global.WINDOW_ANIMATION_SCALE),
                scale(Settings.Global.TRANSITION_ANIMATION_SCALE), ValueAnimator.areAnimatorsEnabled());
    }

    private Float scale(String key) {
        try { return Settings.Global.getFloat(getContext().getContentResolver(), key, 1f); }
        catch (RuntimeException ignored) { return null; }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int save = canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        super.dispatchDraw(canvas);
        painter.draw(canvas, outgoing, paper, direction, waiting ? 0 : mode,
                progress, getWidth(), getHeight());
        canvas.restoreToCount(save);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        stop();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }
}
