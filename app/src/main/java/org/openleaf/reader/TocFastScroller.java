package org.openleaf.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.openleaf.reader.core.UiTokens;

/** A separate touch lane: moving the directory never activates its rows. */
final class TocFastScroller extends LinearLayout {
    interface Titles { CharSequence title(int adapterPosition); }

    private final ListView list;
    private final int firstRow;
    private final Titles titles;
    private final TextView preview;
    private final Rail rail;
    private final FrameLayout.LayoutParams listParams;
    private boolean available;
    private int selected = -1;
    private int pointer = MotionEvent.INVALID_POINTER_ID;

    TocFastScroller(ListView list, int firstRow, Titles titles) {
        super(list.getContext());
        Context context = getContext();
        this.list = list;
        this.firstRow = Math.max(0, firstRow);
        this.titles = titles;
        setOrientation(VERTICAL);
        FrameLayout body = new FrameLayout(context);
        addView(body, new LayoutParams(-1, 0, 1));
        listParams = new FrameLayout.LayoutParams(-1, -1);
        body.addView(list, listParams);
        rail = new Rail(context);
        body.addView(rail, new FrameLayout.LayoutParams(Ui.dp(context, 40), -1, Gravity.RIGHT));
        preview = Ui.text(context, "", 15, Ui.color(context, UiTokens.Role.PRIMARY));
        preview.setMaxLines(3);
        preview.setEllipsize(TextUtils.TruncateAt.END);
        Ui.pad(preview, 12);
        preview.setBackground(Ui.shape(Ui.color(context, UiTokens.Role.ACCENT_SOFT), 10, context));
        preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams previewParams = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL);
        previewParams.rightMargin = Ui.dp(context, 48);
        previewParams.leftMargin = Ui.dp(context, 8);
        body.addView(preview, previewParams);
        setAvailable(false);
    }

    /** Call after replacing/filtering the adapter, and when entering a local outline. */
    void setAvailable(boolean enabled) {
        available = enabled && count() > 1;
        pointer = MotionEvent.INVALID_POINTER_ID;
        selected = -1;
        preview.setVisibility(GONE);
        rail.setContentDescription("目录快速滚动。按住上下拖动预览章节标题，仅滚动目录，点章节打开");
        rail.setVisibility(available ? VISIBLE : GONE);
        rail.setEnabled(available);
        rail.invalidate();
        listParams.rightMargin = available ? Ui.dp(getContext(), 40) : 0;
        list.setLayoutParams(listParams);
    }

    private int count() { return list.getAdapter() == null ? 0 : Math.max(0, list.getAdapter().getCount() - firstRow); }

    private void select(int row, boolean showPreview) {
        if (!available || count() < 1) return;
        selected = Math.max(0, Math.min(count() - 1, row));
        int adapterPosition = firstRow + selected;
        // Do not call performItemClick, adapter row listeners, or a reader navigation callback.
        list.setSelection(adapterPosition);
        CharSequence title = titles == null ? String.valueOf(list.getAdapter().getItem(adapterPosition))
                : titles.title(adapterPosition);
        String label = (selected + 1) + " / " + count() + "  " + (title == null ? "" : title);
        preview.setText(label);
        preview.setVisibility(showPreview ? VISIBLE : GONE);
        rail.invalidate();
        rail.setContentDescription("目录快速滚动，" + label + "。仅滚动目录，点章节打开");
    }

    private void drag(float y) {
        // Use the measured lane height, including after a dialog or keyboard resize.
        float fraction = Math.max(0f, Math.min(1f, y / Math.max(1, rail.getHeight() - 1)));
        select(Math.round(fraction * (count() - 1)), true);
    }

    private final class Rail extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int accent;
        private final int inset, gripLength, trackWidth, gripWidth, activeGripWidth;
        private final ViewTreeObserver.OnScrollChangedListener redraw = () -> {
            if (available) invalidate();
        };

        Rail(Context context) {
            super(context);
            accent = Ui.color(context, UiTokens.Role.ACCENT);
            inset = Ui.dp(context, 10);
            gripLength = Ui.dp(context, 28);
            trackWidth = Ui.dp(context, 2);
            gripWidth = Ui.dp(context, 4);
            activeGripWidth = Ui.dp(context, 6);
            setFocusable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setContentDescription("目录快速滚动。按住上下拖动预览章节标题，仅滚动目录，点章节打开");
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnScrollChangedListener(redraw);
        }

        @Override protected void onDetachedFromWindow() {
            ViewTreeObserver observer = getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnScrollChangedListener(redraw);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!available || getHeight() == 0) return;
            boolean dragging = pointer != MotionEvent.INVALID_POINTER_ID;
            float center = getWidth() / 2f;
            float top = Math.min(inset, getHeight() / 4f);
            float bottom = getHeight() - top;
            float length = Math.min(gripLength, bottom - top);
            float gripTop = top + (bottom - top - length) * progress(dragging);
            drawPill(canvas, center, top, bottom, trackWidth, dragging ? 64 : 36);
            drawPill(canvas, center, gripTop, gripTop + length,
                    dragging ? activeGripWidth : gripWidth, dragging ? 255 : 150);
        }

        private float progress(boolean dragging) {
            if (dragging && selected >= 0) return selected / (float) Math.max(1, count() - 1);
            if (!list.canScrollVertically(-1)) return 0f;
            if (!list.canScrollVertically(1)) return 1f;
            int first = list.getFirstVisiblePosition() - firstRow;
            int lastStart = Math.max(1, count() - list.getChildCount());
            return Math.max(0f, Math.min(1f, first / (float) lastStart));
        }

        private void drawPill(Canvas canvas, float x, float top, float bottom, int width, int alpha) {
            float radius = width / 2f;
            paint.setColor(accent);
            paint.setAlpha(alpha);
            canvas.drawRoundRect(x - radius, top, x + radius, bottom, radius, radius, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!available || count() < 2) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pointer = event.getPointerId(0);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    drag(event.getY());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int index = event.findPointerIndex(pointer);
                    if (index >= 0) drag(event.getY(index));
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (event.getPointerId(event.getActionIndex()) != pointer) return true;
                    // Finish if the controlling finger leaves; never transfer into the list.
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    pointer = MotionEvent.INVALID_POINTER_ID;
                    preview.setVisibility(GONE);
                    invalidate();
                    getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                default:
                    return true;
            }
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.SeekBar");
            info.setScrollable(available);
            if (!available) return;
            int current = selected >= 0 ? selected : Math.max(0, list.getFirstVisiblePosition() - firstRow);
            info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                    AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 1, count(), Math.min(count(), current + 1)));
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        }

        @Override public boolean performAccessibilityAction(int action, Bundle args) {
            if (!available) return false;
            int current = selected >= 0 ? selected : Math.max(0, list.getFirstVisiblePosition() - firstRow);
            int step = Math.max(1, (count() - 1) / 10);
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) select(current + step, false);
            else if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) select(current - step, false);
            else if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()) {
                if (args == null || !args.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)) return false;
                float value = args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE);
                if (Float.isNaN(value) || Float.isInfinite(value)) return false;
                select(Math.round(Math.max(1f, Math.min(count(), value))) - 1, false);
            } else return super.performAccessibilityAction(action, args);
            announceForAccessibility(getContentDescription());
            return true;
        }
    }
}
