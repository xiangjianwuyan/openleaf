package org.openleaf.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.UnderlineSpan;
import android.util.AttributeSet;
import android.view.ActionMode;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.appcompat.widget.AppCompatTextView;

import org.openleaf.reader.core.VerticalTextGrid;

/**
 * 文件名：VerticalTextView.java
 * 所属模块：Android / 本地阅读器视图
 * 文件职责：复用 TextView 的文本、跨度和选区接口，自绘基础中文竖排网格。
 */
class VerticalTextView extends AppCompatTextView {
    private boolean vertical;
    private float lineMultiplier = 1.25f;
    private float extraColumnEm;
    private int alignment = ReaderStyle.ALIGN_LEFT;
    private int indentChars;
    private int paragraphGapColumns;
    private int viewportHeight;
    private int page;
    private int rows = 1, columns = 1;
    private float rowStep = 24f, columnStep = 24f;
    private VerticalTextGrid grid = VerticalTextGrid.layout("", 1, 1, 0, 0);
    private int downOffset = -1;
    private int selectionAnchor = -1;
    private long downTime;
    private boolean moved;
    private float downX, downY;
    private final RectF cellRect = new RectF();

    VerticalTextView(Context context) { super(context); }
    VerticalTextView(Context context, AttributeSet attrs) { super(context, attrs); }

    /** 同步已确认的排版意图；首行缩进和段距单位均为字符格。 */
    void setVerticalStyle(boolean enabled, float lineSpacing, float letterSpacingEm,
                          int align, int indent, int paragraphGap) {
        boolean changed = vertical != enabled || lineMultiplier != lineSpacing
                || extraColumnEm != letterSpacingEm || alignment != align
                || indentChars != indent || paragraphGapColumns != paragraphGap;
        vertical = enabled;
        lineMultiplier = Math.max(1f, lineSpacing);
        extraColumnEm = Math.max(0f, letterSpacingEm);
        alignment = align;
        indentChars = Math.max(0, indent);
        paragraphGapColumns = Math.max(0, paragraphGap);
        if (changed) {
            // 视图尺寸或样式变化后由 ReaderActivity 按保存的文本偏移恢复页码。
            page = 0;
            requestLayout();
            invalidate();
        }
    }

    /** 切换当前网格页，不触碰原文或持久化偏移。 */
    void setVerticalPage(int next) {
        int safe = Math.max(0, Math.min(pageCount() - 1, next));
        if (page == safe) return;
        page = safe;
        invalidate();
    }

    int verticalPage() { return page; }
    /** 当前排版宽高下的页数，用于阅读器分页控件和进度恢复。 */
    int verticalPageCount() { return grid.pageCount(); }
    int verticalPageForOffset(int offset) { return grid.pageForOffset(offset); }

    int verticalOffsetForPage(int pageIndex) {
        return grid.offsetAt(Math.max(0, Math.min(pageCount() - 1, pageIndex)), 0, 0);
    }

    /** ActionMode 结束后丢弃拖选锚点，避免后续翻页手势继续改动旧选区。 */
    void clearVerticalSelectionAnchor() { selectionAnchor = -1; }

    void setVerticalViewportHeight(int height) {
        int next = Math.max(0, height);
        if (viewportHeight == next) return;
        viewportHeight = next;
        requestLayout();
    }

    private int pageCount() { return grid.pageCount(); }

    @Override protected void onTextChanged(CharSequence text, int start, int lengthBefore, int lengthAfter) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter);
        rebuildGrid(getMeasuredWidth(), getMeasuredHeight());
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (!vertical) return;
        int width = getMeasuredWidth();
        int height = viewportHeight > 0 ? viewportHeight : getMeasuredHeight();
        if (heightMeasureSpec != 0 && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
                && viewportHeight <= 0) height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, Math.max(1, height));
        rebuildGrid(width, height);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildGrid(w, h);
    }

    private void rebuildGrid(int width, int height) {
        if (!vertical) return;
        float size = Math.max(1f, getTextSize());
        rowStep = Math.max(size, size * lineMultiplier);
        columnStep = Math.max(size * .7f, size * Math.max(.7f, getTextScaleX()) + size * extraColumnEm);
        float availableHeight = Math.max(1f, height - getPaddingTop() - getPaddingBottom());
        float availableWidth = Math.max(1f, width - getPaddingLeft() - getPaddingRight());
        rows = Math.max(1, (int) (availableHeight / rowStep));
        columns = Math.max(1, (int) (availableWidth / columnStep));
        CharSequence value = getText();
        grid = VerticalTextGrid.layout(value == null ? "" : value.toString(), rows, columns,
                indentChars, paragraphGapColumns);
        page = Math.max(0, Math.min(pageCount() - 1, page));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (!vertical) {
            super.onDraw(canvas);
            return;
        }
        drawVerticalPage(canvas);
    }

    private void drawVerticalPage(Canvas canvas) {
        CharSequence value = getText();
        if (value == null || value.length() == 0 || grid == null) return;
        TextPaint paint = new TextPaint(getPaint());
        paint.setTextSize(getTextSize());
        paint.setTextScaleX(getTextScaleX());
        paint.setStyle(Paint.Style.FILL);
        float baseAscent = paint.ascent(), baseDescent = paint.descent();
        int length = value.length();
        int[] usedRows = new int[columns];
        for (int offset = 0; offset < length;) {
            int codePoint = Character.codePointAt(value, offset);
            int end = offset + Character.charCount(codePoint);
            VerticalTextGrid.Cell cell = grid.cellAt(offset);
            if (cell != null && cell.page() == page && cell.column() < usedRows.length) {
                usedRows[cell.column()] = Math.max(usedRows[cell.column()], cell.row() + 1);
            }
            offset = end;
        }

        Spanned spanned = value instanceof Spanned ? (Spanned) value : null;
        int selectionStart = getSelectionStart(), selectionEnd = getSelectionEnd();
        for (int offset = 0; offset < length;) {
            int codePoint = Character.codePointAt(value, offset);
            int end = offset + Character.charCount(codePoint);
            if (codePoint == '\n' || codePoint == '\r') { offset = end; continue; }
            VerticalTextGrid.Cell cell = grid.cellAt(offset);
            if (cell == null || cell.page() != page) { offset = end; continue; }

            float effectiveRowStep = rowStep;
            float shift = 0f;
            int used = Math.max(1, usedRows[cell.column()]);
            if (alignment == ReaderStyle.ALIGN_JUSTIFY && used > 1) {
                effectiveRowStep = Math.max(getTextSize() * .7f,
                        (getHeight() - getPaddingTop() - getPaddingBottom()) / (float) used);
            } else if (alignment == ReaderStyle.ALIGN_CENTER) {
                shift = Math.max(0f, (rows - used) * rowStep / 2f);
            } else if (alignment == ReaderStyle.ALIGN_RIGHT) {
                shift = Math.max(0f, (rows - used) * rowStep);
            }
            float x = getWidth() - getPaddingRight() - (cell.column() + .5f) * columnStep;
            float y = getPaddingTop() + shift + (cell.row() + .5f) * effectiveRowStep;
            float baseline = y - (baseAscent + baseDescent) / 2f;

            Integer background = null;
            Integer foreground = null;
            boolean underline = false, strike = false;
            if (spanned != null) {
                BackgroundColorSpan[] backgrounds = spanned.getSpans(offset, end, BackgroundColorSpan.class);
                if (backgrounds.length > 0) background = backgrounds[backgrounds.length - 1].getBackgroundColor();
                ForegroundColorSpan[] foregrounds = spanned.getSpans(offset, end, ForegroundColorSpan.class);
                if (foregrounds.length > 0) foreground = foregrounds[foregrounds.length - 1].getForegroundColor();
                underline = spanned.getSpans(offset, end, UnderlineSpan.class).length > 0;
                strike = spanned.getSpans(offset, end, StrikethroughSpan.class).length > 0;
            }
            boolean selected = selectionStart >= 0 && selectionEnd > selectionStart
                    && end > selectionStart && offset < selectionEnd;
            if (selected) background = getHighlightColor();
            cellRect.set(x - columnStep * .48f, y - effectiveRowStep * .48f,
                    x + columnStep * .48f, y + effectiveRowStep * .48f);
            if (background != null) {
                paint.setColor(background);
                canvas.drawRect(cellRect, paint);
            }
            paint.setColor(foreground == null ? getCurrentTextColor() : foreground);
            String glyph = value.subSequence(offset, end).toString();
            canvas.drawText(glyph, x - paint.measureText(glyph) / 2f, baseline, paint);
            if (underline || strike) {
                float lineX = x + columnStep * .32f;
                paint.setStrokeWidth(Math.max(1f, getTextSize() / 18f));
                if (underline) canvas.drawLine(lineX, y - getTextSize() * .36f,
                        lineX, y + getTextSize() * .36f, paint);
                if (strike) canvas.drawLine(x - columnStep * .3f, y,
                        x + columnStep * .3f, y, paint);
            }
            offset = end;
        }
    }

    private int verticalOffsetAt(float x, float y) {
        int column = (int) ((getWidth() - getPaddingRight() - x) / Math.max(1f, columnStep));
        int row = (int) ((y - getPaddingTop()) / Math.max(1f, rowStep));
        return grid.offsetAt(page, column, row);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!vertical) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downOffset = verticalOffsetAt(event.getX(), event.getY());
            downX = event.getX();
            downY = event.getY();
            downTime = event.getEventTime();
            moved = false;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (Math.hypot(event.getX() - downX, event.getY() - downY)
                    > ViewConfiguration.get(getContext()).getScaledTouchSlop()) moved = true;
            if (selectionAnchor >= 0 && hasSelection()) {
                int end = verticalOffsetAt(event.getX(), event.getY());
                setVerticalSelection(Math.min(selectionAnchor, end), nextCodePoint(end));
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            long held = event.getEventTime() - downTime;
            if (downOffset >= 0 && held >= ViewConfiguration.getLongPressTimeout()) {
                selectionAnchor = downOffset;
                setVerticalSelection(downOffset, nextCodePoint(downOffset));
                ActionMode.Callback callback = getCustomSelectionActionModeCallback();
                if (callback != null) startActionMode(callback, ActionMode.TYPE_FLOATING);
                invalidate();
            } else if (held < ViewConfiguration.getLongPressTimeout()) {
                performClick();
            }
            downOffset = -1;
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            downOffset = -1;
            moved = false;
            return true;
        }
        return true;
    }

    /** TextView 的选区保存在 Spannable 文本上，直接通过 Selection 更新 UTF-16 范围。 */
    private void setVerticalSelection(int start, int end) {
        CharSequence text = getText();
        if (text instanceof android.text.Spannable) {
            android.text.Selection.setSelection((android.text.Spannable) text, start, end);
        }
    }

    private int nextCodePoint(int offset) {
        CharSequence value = getText();
        if (value == null || offset >= value.length()) return Math.max(0, offset);
        int codePoint = Character.codePointAt(value, offset);
        return Math.min(value.length(), offset + Character.charCount(codePoint));
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
