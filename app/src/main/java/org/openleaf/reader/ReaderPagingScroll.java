package org.openleaf.reader;

import android.content.Context;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;

import org.openleaf.reader.core.PageMotionPolicy;

/** The same selectable text and layout as scroll mode, but with a fixed page viewport. */
final class ReaderPagingScroll extends ScrollView {
    interface Turns { boolean turn(int direction); }

    interface Taps {
        void tap(float xFraction, float yFraction);
        void edge(int direction);
        default boolean adjusts(boolean left) { return false; }
        default void adjust(boolean left, float change, boolean finish) { }
    }

    private final float slop;
    private final float swipeDistance;
    private final Turns turns;
    private final Taps taps;
    private boolean paged, selection, selectingGesture, swiping, multi, moved, previous, next;
    private float downX, downY, topEdgeY, bottomEdgeY;
    private long downTime;
    private int pageTop;
    private android.widget.TextView body;

    void setBody(android.widget.TextView body) { this.body = body; }

    /** Bottom of the last complete text line, in viewport coordinates. */
    int completeLineBottom() {
        if (body == null || body.getLayout() == null) return getHeight();
        android.text.Layout layout = body.getLayout();
        View content = getChildAt(0);
        int origin = (content == null ? 0 : content.getTop()) + body.getTop()
                + body.getTotalPaddingTop() - getScrollY();
        int available = getHeight() - getPaddingBottom() - origin;
        if (available >= layout.getHeight()) return getHeight();
        if (available <= 0) return Math.max(0, origin);
        int line = layout.getLineForVertical(available);
        int bottom = layout.getLineBottom(line) <= available
                ? layout.getLineBottom(line) : layout.getLineTop(line);
        return Math.max(0, Math.min(getHeight(), origin + bottom));
    }
    private int pageBottom = -1;
    private boolean adjusting;
    private boolean adjustLeft;
    static final int PAPER_TURN = 3;
    private float appliedAdjust;
    private Bitmap pendingPage, turningPage;
    private int pendingPaper, turningPaper, paperDirection;
    private float paperProgress;
    private ValueAnimator paperAnimator;
    private final Paint paperPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path paperEdge = new Path();
    private final RectF paperBounds = new RectF();
    private final LinearGradient foldShade = new LinearGradient(0f, 0f, 1f, 0f,
            new int[] {0x64000000, 0x08FFFFFF, 0x35000000}, null, Shader.TileMode.CLAMP);
    private final LinearGradient castShade = new LinearGradient(0f, 0f, 1f, 0f,
            0x66000000, 0x00000000, Shader.TileMode.CLAMP);

    ReaderPagingScroll(Context context, Turns turns, Taps taps) {
        super(context);
        this.turns = turns;
        this.taps = taps;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        swipeDistance = 48f * context.getResources().getDisplayMetrics().density;
    }

    void setPaged(boolean paged) {
        this.paged = paged;
        swiping = false;
        pageBottom = -1;
        if (!paged) stopMotion();
        invalidate();
    }

    void setSelectionActive(boolean active) {
        selection = active;
        if (active) selectingGesture = true;
    }

    void frame(int top, int bottom, boolean canPrevious, boolean canNext) {
        pageTop = top;
        pageBottom = bottom;
        previous = canPrevious;
        next = canNext;
        invalidate();
    }

    void stopMotion() {
        pendingPage = null;
        turningPage = null;
        ValueAnimator animator = paperAnimator;
        paperAnimator = null;
        if (animator != null) animator.cancel();
        invalidate();
        animate().cancel();
        setAlpha(1f);
        View content = getChildAt(0);
        if (content != null) {
            content.animate().cancel();
            content.setTranslationX(0f);
        }
    }

    /**
     * 系统动画关闭语义：ValueAnimator（API≥26）、窗口动画缩放、过渡动画缩放任一为 0，
     * 就跳过翻页动画直接到最终态。API&lt;26 没有 ValueAnimator 开关，按 true 处理。
     */
    private boolean systemMotionDisabled() {
        boolean animatorsEnabled = android.os.Build.VERSION.SDK_INT < 26
                || android.animation.ValueAnimator.areAnimatorsEnabled();
        return PageMotionPolicy.skipMotion(
                readAnimationScale(Settings.Global.WINDOW_ANIMATION_SCALE),
                readAnimationScale(Settings.Global.TRANSITION_ANIMATION_SCALE),
                animatorsEnabled);
    }

    /** 读取系统动画缩放；失败返回 null，由策略按「动画开启」保守处理。 */
    private Float readAnimationScale(String key) {
        try {
            return Settings.Global.getFloat(getContext().getContentResolver(), key, 1f);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Capture only the outgoing viewport, before pagination changes its scroll offset or body. */
    void preparePaperTurn(int motion, int paper) {
        if (motion != PAPER_TURN) return;
        stopMotion();
        View content = getChildAt(0);
        int width = getWidth(), height = getHeight();
        if (!paged || selection || pageBottom <= pageTop || width <= 0 || height <= 0
                || content == null || systemMotionDisabled()) return;
        // At most ~4 MiB, even for very large screens. A failed capture never blocks a page turn.
        double scale = Math.min(1d, Math.sqrt(1_048_576d / ((double) width * height)));
        try {
            Bitmap snapshot = Bitmap.createBitmap(Math.max(1, (int) (width * scale)),
                    Math.max(1, (int) (height * scale)), Bitmap.Config.ARGB_8888);
            snapshot.eraseColor(paper);
            Canvas page = new Canvas(snapshot);
            page.scale((float) snapshot.getWidth() / width, (float) snapshot.getHeight() / height);
            page.clipRect(0, pageTop, width, Math.min(height, pageBottom));
            page.translate(content.getLeft() - getScrollX(), content.getTop() - getScrollY());
            content.draw(page);
            pendingPaper = paper;
            pendingPage = snapshot;
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // Software capture can reject a hardware-only drawable. Keep the live destination page.
        }
    }

    void enter(int direction, int motion) {
        Bitmap outgoing = pendingPage;
        int paper = pendingPaper;
        stopMotion();
        if (motion == 0 || systemMotionDisabled()) return;
        if (motion == PAPER_TURN) {
            if (outgoing == null || !paged || selection) return;
            turningPage = outgoing;
            turningPaper = paper;
            paperDirection = direction;
            paperProgress = 0f;
            ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
            paperAnimator = animator;
            animator.setDuration(360);
            animator.addUpdateListener(value -> {
                paperProgress = (Float) value.getAnimatedValue();
                invalidate();
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator ended) {
                    if (paperAnimator != ended) return;
                    paperAnimator = null;
                    turningPage = null;
                    invalidate();
                }
            });
            animator.start();
        } else if (motion == 1) {
            // Keep the viewport stationary so rapid taps still hit either page zone.
            View content = getChildAt(0);
            if (content == null) return;
            content.setTranslationX(direction * (float) getWidth());
            content.animate().translationX(0f).setDuration(230).start();
        } else {
            setAlpha(0f);
            animate().alpha(1f).setDuration(180).start();
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (!paged || pageBottom < 0) {
            int checkpoint = canvas.save();
            canvas.clipRect(getScrollX(), getScrollY(), getScrollX() + getWidth(),
                    getScrollY() + completeLineBottom());
            super.dispatchDraw(canvas);
            canvas.restoreToCount(checkpoint);
            return;
        }
        int checkpoint = canvas.save();
        canvas.clipRect(getScrollX(), getScrollY() + pageTop, getScrollX() + getWidth(),
                getScrollY() + Math.min(getHeight(), pageBottom));
        super.dispatchDraw(canvas);
        canvas.restoreToCount(checkpoint);
        if (turningPage != null) drawPaperTurn(canvas);
    }

    private void drawPaperTurn(Canvas canvas) {
        int checkpoint = canvas.save();
        float width = getWidth(), height = getHeight();
        canvas.translate(getScrollX(), getScrollY());
        canvas.clipRect(0, 0, width, height);
        float bend = (float) Math.sin(Math.PI * paperProgress) * width * .15f;
        float edge = width * (1f - paperProgress) - bend;
        if (paperDirection < 0) {
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
        }
        int reveal = canvas.save();
        paperEdge.reset();
        paperEdge.moveTo(0, 0);
        paperEdge.lineTo(edge, 0);
        paperEdge.quadTo(edge + bend * .5f, height * .55f, edge - bend * .25f, height);
        paperEdge.lineTo(0, height);
        paperEdge.close();
        canvas.clipPath(paperEdge);
        if (paperDirection < 0) { // Mirror the geometry, not the text on the front of the sheet.
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
        }
        paperBounds.set(0, 0, width, height);
        canvas.drawBitmap(turningPage, null, paperBounds, paperPaint);
        canvas.restoreToCount(reveal);
        if (bend > .5f) {
            drawShade(canvas, edge, bend * 1.55f, height, castShade);
            paperEdge.reset();
            paperEdge.moveTo(edge, 0);
            paperEdge.quadTo(edge + bend * .5f, height * .55f, edge - bend * .25f, height);
            paperEdge.quadTo(edge + bend * 1.35f, height * .72f, edge + bend, 0);
            paperEdge.close();
            paperPaint.setColor(turningPaper);
            canvas.drawPath(paperEdge, paperPaint);
            canvas.clipPath(paperEdge);
            drawShade(canvas, edge - bend * .25f, bend * 1.6f, height, foldShade);
        }
        canvas.restoreToCount(checkpoint);
    }

    private void drawShade(Canvas canvas, float x, float width, float height, Shader shade) {
        int checkpoint = canvas.save();
        canvas.translate(x, 0);
        canvas.scale(width, 1f);
        paperPaint.setColor(0xFFFFFFFF);
        paperPaint.setShader(shade);
        canvas.drawRect(0, 0, 1, height, paperPaint);
        paperPaint.setShader(null);
        canvas.restoreToCount(checkpoint);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        stopMotion();
    }

    @Override protected void onDetachedFromWindow() {
        stopMotion();
        super.onDetachedFromWindow();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (taps == null) return super.dispatchTouchEvent(event);
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = x;
            downY = y;
            downTime = event.getDownTime();
            selectingGesture = selection;
            swiping = multi = moved = adjusting = false;
            appliedAdjust = 0;
            topEdgeY = bottomEdgeY = Float.NaN;
            if (!paged) updateEdges(y);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            multi = true;
        }

        float dx = x - downX;
        float dy = y - downY;
        boolean canNavigate = !multi && !selectingGesture;
        if (action == MotionEvent.ACTION_MOVE && canNavigate && !adjusting && !swiping) {
            float edgeWidth = 28f * getResources().getDisplayMetrics().density;
            adjustLeft = downX <= edgeWidth;
            if ((adjustLeft || downX >= getWidth() - edgeWidth) && taps.adjusts(adjustLeft)
                    && Math.abs(dy) > slop * 2 && Math.abs(dy) > Math.abs(dx) * 1.5f) {
                cancelFrameworkTouch(event);
                adjusting = true;
            }
        }
        if (adjusting) {
            boolean finish = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN;
            if ((action == MotionEvent.ACTION_MOVE || finish) && canNavigate) {
                float total = -dy / Math.max(1, getHeight());
                taps.adjust(adjustLeft, (total - appliedAdjust), finish);
                appliedAdjust = total;
            } else if (finish) taps.adjust(adjustLeft, 0, true);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) adjusting = false;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE && canNavigate) {
            for (int i = 0; i < event.getHistorySize() && !moved; i++) {
                moved = outsideSlop(event.getHistoricalX(i) - downX, event.getHistoricalY(i) - downY);
            }
            moved |= outsideSlop(dx, dy);
            if (paged && !swiping && Math.abs(dx) > slop * 2 && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                cancelFrameworkTouch(event);
                swiping = true;
            }
        }
        if (swiping) {
            if (action == MotionEvent.ACTION_UP && canNavigate && Math.abs(dx) >= swipeDistance
                    && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                turns.turn(dx < 0 ? 1 : -1);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) swiping = false;
            return true;
        }

        if (action == MotionEvent.ACTION_UP && canNavigate) {
            if (!moved && !outsideSlop(dx, dy)
                    && event.getEventTime() - downTime < ViewConfiguration.getLongPressTimeout()) {
                // Let Android see the hold for selection, but never give a navigation tap a TextView UP.
                cancelFrameworkTouch(event);
                taps.tap(downX / Math.max(1f, getWidth()), downY / Math.max(1f, getHeight()));
                return true;
            }
            if (!paged && Math.abs(dy) > Math.abs(dx) * 1.5f) {
                int direction = dy < 0 ? 1 : -1;
                float edgeY = direction > 0 ? bottomEdgeY : topEdgeY;
                if ((edgeY - y) * direction >= slop * 3 && !canScrollVertically(direction)) {
                    // End the platform drag without flinging the chapter we are about to replace.
                    cancelFrameworkTouch(event);
                    taps.edge(direction);
                    return true;
                }
            }
        }
        boolean handled = super.dispatchTouchEvent(event);
        if (!paged && action == MotionEvent.ACTION_MOVE && canNavigate) updateEdges(y);
        return handled || action == MotionEvent.ACTION_DOWN;
    }

    private boolean outsideSlop(float dx, float dy) {
        return Math.abs(dx) >= slop || Math.abs(dy) >= slop;
    }

    private void updateEdges(float y) {
        if (canScrollVertically(-1)) topEdgeY = Float.NaN;
        else if (Float.isNaN(topEdgeY)) topEdgeY = y;
        if (canScrollVertically(1)) bottomEdgeY = Float.NaN;
        else if (Float.isNaN(bottomEdgeY)) bottomEdgeY = y;
    }

    private void cancelFrameworkTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtainNoHistory(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        return !paged && super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return paged || super.onTouchEvent(event);
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect rectangle) {
        return paged ? 0 : super.computeScrollDeltaToGetChildRectOnScreen(rectangle);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        return !paged && super.onGenericMotionEvent(event);
    }

    @Override public boolean executeKeyEvent(android.view.KeyEvent event) {
        if (!paged) return super.executeKeyEvent(event);
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN || selection) return false;
        if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_PAGE_UP) return turns.turn(-1);
        if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_PAGE_DOWN) return turns.turn(1);
        return false;
    }

    @Override public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect rectangle, boolean immediate) {
        return !paged && super.requestChildRectangleOnScreen(child, rectangle, immediate);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (!paged) return;
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN);
        info.setScrollable(previous || next);
        if (previous) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (next) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (!paged) return super.performAccessibilityAction(action, arguments);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return next && turns.turn(1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return previous && turns.turn(-1);
        return super.performAccessibilityAction(action, arguments);
    }
}
