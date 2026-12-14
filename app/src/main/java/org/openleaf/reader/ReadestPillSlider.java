package org.openleaf.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;

/**
 * Readest 风格胶囊滑块：圆角浅灰轨道 + 左右端文字标签 + 悬浮白色圆形滑块（内嵌实时数值或矢量图标）。
 * 支持平滑拖拽与点击定位，适配明暗/墨水屏主题。
 */
final class ReadestPillSlider extends View {
    interface Listener {
        void onChanged(int value, boolean finished);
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
    private boolean showPercentInThumb = false;
    private boolean showValueInThumb = false;
    private Listener listener;

    private int trackColor = 0xFFEAECEF;
    private int thumbColor = Color.WHITE;
    private int thumbBorderColor = 0x18000000;
    private int labelColor = 0xFF374151;
    private int thumbTextColor = 0xFF111827;

    ReadestPillSlider(Context context) {
        super(context);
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
    }

    void configureRange(int min, int max, int value) {
        this.minValue = min;
        this.maxValue = Math.max(min + 1, max);
        this.currentValue = clamp(value);
        invalidate();
    }

    void setValue(int value) {
        int clamped = clamp(value);
        if (clamped != currentValue) {
            currentValue = clamped;
            invalidate();
        }
    }

    int getValue() {
        return currentValue;
    }

    void setEndLabels(String left, float leftSp, String right, float rightSp) {
        this.leftLabel = left == null ? "" : left;
        this.rightLabel = right == null ? "" : right;
        this.leftLabelSp = leftSp;
        this.rightLabelSp = rightSp;
        invalidate();
    }

    void setThumbNumeric(boolean percent) {
        this.showValueInThumb = !percent;
        this.showPercentInThumb = percent;
        this.thumbIconKind = null;
        this.thumbIconDrawable = null;
        this.thumbText = null;
        invalidate();
    }

    void setThumbText(String text) {
        this.thumbText = text;
        this.showValueInThumb = false;
        this.showPercentInThumb = false;
        this.thumbIconKind = null;
        this.thumbIconDrawable = null;
        invalidate();
    }

    void setThumbIcon(ReadestIcons.Kind kind) {
        this.thumbIconKind = kind;
        this.thumbIconDrawable = kind == null ? null : ReadestIcons.drawable(getContext(), kind, 18, thumbTextColor);
        this.showValueInThumb = false;
        this.showPercentInThumb = false;
        this.thumbText = null;
        invalidate();
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    void applyColors(boolean dark, boolean eink) {
        if (eink) {
            trackColor = 0xFFEDEDED;
            thumbColor = Color.WHITE;
            thumbBorderColor = 0xFF111111;
            labelColor = 0xFF111111;
            thumbTextColor = 0xFF111111;
        } else if (dark) {
            trackColor = 0xFF2B2E36;
            thumbColor = 0xFF424754;
            thumbBorderColor = 0x33FFFFFF;
            labelColor = 0xFFD1D5DB;
            thumbTextColor = 0xFFF9FAFB;
        } else {
            trackColor = 0xFFE9EBEE;
            thumbColor = Color.WHITE;
            thumbBorderColor = 0x16000000;
            labelColor = 0xFF374151;
            thumbTextColor = 0xFF111827;
        }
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
                if (showPercentInThumb) display = currentValue + "%";
                else if (showValueInThumb) display = String.valueOf(currentValue);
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

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            float w = getWidth();
            float d = getResources().getDisplayMetrics().density;
            float thumbR = (Math.max(1f, getHeight() - 8f * d)) * 0.5f;
            float minCx = thumbR + 2f * d;
            float maxCx = Math.max(minCx + 1f, w - thumbR - 2f * d);
            float fraction = Math.max(0f, Math.min(1f, (event.getX() - minCx) / (maxCx - minCx)));
            int next = clamp(minValue + Math.round(fraction * (maxValue - minValue)));
            boolean finished = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
            if (next != currentValue || finished) {
                currentValue = next;
                invalidate();
                if (listener != null) listener.onChanged(currentValue, finished);
            }
            return true;
        }
        return super.onTouchEvent(event);
    }
}
