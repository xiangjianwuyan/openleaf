package org.openleaf.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.openleaf.reader.core.UiTokens;

/**
 * Readest 风格胶囊滑块：圆角浅灰轨道 + 左右端文字标签 + 悬浮白色圆形滑块（内嵌实时数值或矢量图标）。
 * 支持平滑拖拽与点击定位，适配明暗/墨水屏主题。
 */
final class ReadestPillSlider extends View {
    interface Listener {
        void onChanged(int value, boolean finished);

        /**
         * 系统中断手势时只恢复按下前的值，不把取消误当成一次提交。
         * 旧监听器不需要实现该回调。
         */
        default void onCancelled(int value) { }
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private int minValue = 0;
    private int maxValue = 100;
    private int currentValue = 0;
    private String leftLabel = "";
    private String rightLabel = "";
    private float leftLabelSp = 13f;
    private float rightLabelSp = 13f;
    private String thumbText = null;
    private ReadestIcons.Kind thumbIconKind = null;
    private Drawable thumbIconDrawable = null;
    private boolean bookProgress = false;
    private boolean showValueInThumb = false;
    private Listener listener;
    private int touchStartValue;
    // 只有从全书进度圆点按下的手势需要区分轻点与拖动。点击轨道仍按绝对位置定位。
    private float thumbDownX = Float.NaN;
    private final int touchSlop;
    private boolean tracking;
    private boolean liveValue;
    private int accentColor;
    private View previousStep, nextStep;

    private int trackColor;
    private int thumbColor;
    private int thumbBorderColor;
    private int labelColor;
    private int thumbTextColor;

    ReadestPillSlider(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClickable(true);
        setFocusable(true);
        trackPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setStyle(Paint.Style.FILL);
        thumbBorderPaint.setStyle(Paint.Style.STROKE);
        thumbBorderPaint.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        thumbTextPaint.setTextAlign(Paint.Align.CENTER);
        thumbTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        applyColors(false, false);
    }

    void configureRange(int min, int max, int value) {
        this.minValue = min;
        this.maxValue = Math.max(min + 1, max);
        this.currentValue = clamp(value);
        invalidate();
    }

    void setValue(int value) {
        if (tracking) return;
        int clamped = clamp(value);
        if (clamped != currentValue) {
            currentValue = clamped;
            invalidate();
        }
    }

    int getValue() {
        return currentValue;
    }

    boolean isTracking() { return tracking; }

    /** 亮度在移动时即写入系统窗口，中断时保留已经生效的值。 */
    void setLiveValue(boolean live) { liveValue = live; }

    void setEndLabels(String left, float leftSp, String right, float rightSp) {
        this.leftLabel = left == null ? "" : left;
        this.rightLabel = right == null ? "" : right;
        this.leftLabelSp = leftSp;
        this.rightLabelSp = rightSp;
        invalidate();
    }

    void setThumbNumeric(boolean percent) {
        this.showValueInThumb = !percent;
        this.bookProgress = percent;
        this.thumbIconKind = null;
        this.thumbIconDrawable = null;
        this.thumbText = null;
        invalidate();
    }

    void setThumbText(String text) {
        this.thumbText = text;
        this.showValueInThumb = false;
        this.bookProgress = false;
        this.thumbIconKind = null;
        this.thumbIconDrawable = null;
        invalidate();
    }

    void setThumbIcon(ReadestIcons.Kind kind) {
        this.thumbIconKind = kind;
        this.thumbIconDrawable = kind == null ? null : ReadestIcons.drawable(getContext(), kind, 18, thumbTextColor);
        this.showValueInThumb = false;
        this.bookProgress = false;
        this.thumbText = null;
        invalidate();
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    /** 全书进度的相对步进复用同面板的页/屏按钮；拖动和指定百分比仍走数值定位。 */
    void setStepButtons(View previous, View next) {
        previousStep = previous;
        nextStep = next;
    }

    void applyColors(boolean dark, boolean eink) {
        // 跟随所在阅读面板的主题，保证轨道标签和拇指内文字各自可读。
        trackColor = ReadestReaderChrome.chromeColor(dark, eink, UiTokens.Role.SOFT);
        thumbColor = ReadestReaderChrome.chromeColor(dark, eink, UiTokens.Role.SURFACE);
        thumbBorderColor = ReadestReaderChrome.chromeColor(dark, eink, UiTokens.Role.DIVIDER);
        labelColor = ReadestReaderChrome.chromeColor(dark, eink, UiTokens.Role.SECONDARY);
        thumbTextColor = ReadestReaderChrome.chromeColor(dark, eink, UiTokens.Role.PRIMARY);
        accentColor = ReadestReaderChrome.chromeColor(dark, eink, UiTokens.Role.ACCENT);
        if (thumbIconKind != null) {
            thumbIconDrawable = ReadestIcons.drawable(getContext(), thumbIconKind, 18, thumbTextColor);
        }
        invalidate();
    }

    private int clamp(int v) {
        return Math.max(minValue, Math.min(maxValue, v));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredH = Ui.dp(getContext(), 44);
        int h = resolveSize(desiredH, heightMeasureSpec);
        int w = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        if (bookProgress) {
            drawBookProgress(canvas, w, h, d);
            return;
        }
        float padV = 2f * d;
        trackRect.set(0f, padV, w, h - padV);
        float radius = trackRect.height() * 0.5f;

        trackPaint.setColor(trackColor);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        // 左右端提示标签
        labelPaint.setColor(labelColor);
        float endInset = Math.max(radius, 22f * d);
        if (!leftLabel.isEmpty()) {
            labelPaint.setTextSize(leftLabelSp * getResources().getDisplayMetrics().scaledDensity);
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float cy = h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(leftLabel, endInset, cy, labelPaint);
        }
        if (!rightLabel.isEmpty()) {
            labelPaint.setTextSize(rightLabelSp * getResources().getDisplayMetrics().scaledDensity);
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float cy = h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(rightLabel, w - endInset, cy, labelPaint);
        }

        // 悬浮圆形滑块
        float thumbR = (trackRect.height() - 4f * d) * 0.5f;
        float minCx = thumbR + 2f * d;
        float maxCx = w - thumbR - 2f * d;
        float fraction = (float) (currentValue - minValue) / (float) Math.max(1, maxValue - minValue);
        float cx = minCx + fraction * Math.max(0f, maxCx - minCx);
        float cy = h * 0.5f;

        thumbPaint.setColor(thumbColor);
        thumbPaint.setShadowLayer(4f * d, 0f, 1.5f * d, 0x22000000);
        canvas.drawCircle(cx, cy, thumbR, thumbPaint);
        thumbPaint.clearShadowLayer();

        thumbBorderPaint.setColor(thumbBorderColor);
        canvas.drawCircle(cx, cy, thumbR, thumbBorderPaint);

        if (thumbIconDrawable != null) {
            int iconSize = Math.round(thumbR * 1.15f);
            int half = iconSize / 2;
            thumbIconDrawable.setBounds(Math.round(cx) - half, Math.round(cy) - half,
                    Math.round(cx) + half, Math.round(cy) + half);
            thumbIconDrawable.draw(canvas);
        } else {
            String display = thumbText;
            if (display == null) {
                if (showValueInThumb) display = String.valueOf(currentValue);
            }
            if (display != null && !display.isEmpty()) {
                thumbTextPaint.setColor(thumbTextColor);
                float sp = display.length() >= 4 ? 11f : 12.5f;
                thumbTextPaint.setTextSize(sp * getResources().getDisplayMetrics().scaledDensity);
                Paint.FontMetrics fm = thumbTextPaint.getFontMetrics();
                float textY = cy - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(display, cx, textY, thumbTextPaint);
            }
        }
    }

    /** 绘制和命中共用对称留白，百分比始终在轨道外侧，拖到中点即为 50%。 */
    private float trackInset() {
        float d = getResources().getDisplayMetrics().density;
        if (!bookProgress) return Math.max(1f, getHeight() - 8f * d) * .5f + 2f * d;
        labelPaint.setTextSize(Math.min(13f * getResources().getDisplayMetrics().scaledDensity, getWidth() / 13f));
        return Math.min(getWidth() * .36f, labelPaint.measureText("100%") + 16f * d);
    }

    /** 绘制与命中使用相同的圆心，不能用整个控件宽度推算包含两端文字的轨道。 */
    private float bookThumbX(float inset) {
        return inset + (getWidth() - 2 * inset) * (currentValue - minValue) / (maxValue - minValue);
    }

    private void drawBookProgress(Canvas canvas, float w, float h, float d) {
        float inset = trackInset(), cy = h / 2;
        float cx = bookThumbX(inset);
        float baseline = cy - (labelPaint.ascent() + labelPaint.descent()) / 2;
        labelPaint.setColor(thumbTextColor);
        canvas.drawText("全书", inset / 2 - 4 * d, baseline, labelPaint);
        canvas.drawText(currentValue + "%", w - inset / 2 + 4 * d, baseline, labelPaint);
        trackPaint.setColor(labelColor);
        canvas.drawRoundRect(inset, cy - d, w - inset, cy + d, d, d, trackPaint);
        trackPaint.setColor(accentColor);
        canvas.drawRoundRect(inset, cy - 2 * d, cx, cy + 2 * d, 2 * d, 2 * d, trackPaint);
        canvas.drawCircle(cx, cy, (tracking || isFocused() ? 11 : 9) * d, trackPaint);
        thumbPaint.setColor(thumbColor);
        canvas.drawCircle(cx, cy, 5 * d, thumbPaint);
    }

    private void endTracking(boolean cancel) {
        if (!tracking) return;
        tracking = false;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        if (cancel && !liveValue) currentValue = touchStartValue;
        invalidate();
        if (cancel && listener != null) listener.onCancelled(currentValue);
    }

    @Override protected void onDetachedFromWindow() {
        endTracking(true);
        super.onDetachedFromWindow();
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (!enabled) endTracking(true);
    }

    /** 提交绝对数值，供读屏指定进度及普通设置滑块使用。 */
    private boolean adjust(int value) {
        if (!isEnabled() || tracking || value < minValue || value > maxValue) return false;
        setValue(value);
        if (listener != null) listener.onChanged(value, true);
        return true;
    }

    /** 百分比取整后，相邻两页可能同值，短书的 1% 也可能仍在原页。以实际翻页能力为准。 */
    private boolean canStep(int direction) {
        if (!isEnabled() || tracking) return false;
        View button = direction < 0 ? previousStep : nextStep;
        if (button != null) return button.isEnabled();
        return direction < 0 ? currentValue > minValue : currentValue < maxValue;
    }

    private boolean step(int direction) {
        if (!canStep(direction)) return false;
        View button = direction < 0 ? previousStep : nextStep;
        return button != null ? button.performClick() : adjust(currentValue + direction);
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (key == KeyEvent.KEYCODE_DPAD_LEFT) return step(-1);
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT) return step(1);
        return super.onKeyDown(key, event);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.SeekBar.class.getName());
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, minValue, maxValue, currentValue));
        if (!isEnabled()) return;
        info.setScrollable(true);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        if (canStep(1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        if (canStep(-1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()) {
            float value = args == null ? Float.NaN
                    : args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN);
            return Float.isFinite(value) && adjust(Math.round(value));
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
        return super.performAccessibilityAction(action, args);
    }

    /** 无坐标的激活交给进度面板打开精确跳转，不能把取整后的读数重新提交为阅读位置。 */
    @Override public boolean performClick() {
        if (!isEnabled() || tracking) return false;
        if (bookProgress) return super.performClick();
        super.performClick();
        if (listener != null) listener.onChanged(currentValue, true);
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = true;
            touchStartValue = currentValue;
            thumbDownX = bookProgress && Math.abs(event.getX() - bookThumbX(trackInset())) <= Ui.dp(getContext(), 11)
                    ? event.getX() : Float.NaN;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (!tracking) return false;
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            endTracking(true);
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE
                && action != MotionEvent.ACTION_UP) return true;
        boolean finished = action == MotionEvent.ACTION_UP;
        // 多页可能同为 0% 或 99%。只在圆点上轻触或拖回起点时撤销预览，
        // 不在宿主按百分比去重，否则明确输入同一百分比也无法到达目标。
        boolean atThumb = Math.abs(event.getX() - thumbDownX) <= touchSlop;
        if (finished && atThumb) {
            endTracking(true);
            return true;
        }
        float inset = trackInset();
        float fraction = (event.getX() - inset) / Math.max(1f, getWidth() - 2 * inset);
        int next = atThumb ? touchStartValue : clamp(minValue + Math.round(fraction * (maxValue - minValue)));
        // 回调可能同步重建面板，须先结束手势，避免新控件收到旧控件的取消。
        if (finished) endTracking(false);
        if (finished && bookProgress) {
            if (adjust(next)) sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
            return true;
        }
        if (next != currentValue || finished) {
            currentValue = next;
            invalidate();
            if (finished) performClick();
            else if (listener != null) listener.onChanged(currentValue, false);
        }
        return true;
    }
}
