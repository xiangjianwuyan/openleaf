package org.openleaf.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * Readest 风格轻量单色线框矢量图标（纯 Canvas 绘制，零第三方依赖，高 DPI 锐利清晰）。
 */
final class ReadestIcons {
    enum Kind {
        BOOKMARK,
        BOOKMARK_FILLED,
        TRANSLATE,
        HIGHLIGHTER,
        SEARCH,
        MENU,
        CLOSE,
        TOC,
        SUN,
        PROGRESS,
        FONT_A,
        HEADPHONES,
        CHEVRON_LEFT,
        INFO,
        EDIT_NOTE,
        MARGIN_BOX,
        LINE_SPACING,
        GEAR,
        UNDO,
        REDO,
        DOUBLE_LEFT,
        SINGLE_LEFT,
        SINGLE_RIGHT,
        DOUBLE_RIGHT,
        BOOK_OPEN,
        CLOCK,
        SPARKLES,
        PLAY,
        PAUSE,
        SHUFFLE,
        REPEAT,
        REPEAT_ONE,
        MORE,
        PLUS,
        STOP,
        LOCK,
        UNLOCK,
        ROTATE,
        PIP,
        FULLSCREEN,
        CAPTIONS
    }

    private ReadestIcons() { }

    static Drawable drawable(Context ctx, Kind kind, int sizeDp, int color) {
        return new IconDrawable(ctx, kind, Ui.dp(ctx, sizeDp), color);
    }

    static ImageView iconView(Context ctx, Kind kind, int iconDp, int color) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.CENTER);
        iv.setImageDrawable(drawable(ctx, kind, iconDp, color));
        return iv;
    }

    static FrameLayout iconButton(Context ctx, Kind kind, int iconDp, int color,
                                  boolean circularChip, int chipBg, Runnable onClick, String desc) {
        FrameLayout box = new FrameLayout(ctx);
        // 图标保持原绘制尺寸，外层按钮提供 48dp 的点按区域。
        int touch = Ui.dp(ctx, 48);
        box.setMinimumWidth(touch);
        box.setMinimumHeight(touch);
        if (circularChip) {
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            bg.setColor(chipBg);
            int chip = Ui.dp(ctx, 30);
            FrameLayout circle = new FrameLayout(ctx);
            circle.setBackground(bg);
            ImageView iv = iconView(ctx, kind, iconDp, color);
            circle.addView(iv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            box.addView(circle, new FrameLayout.LayoutParams(chip, chip, Gravity.CENTER));
        } else {
            ImageView iv = iconView(ctx, kind, iconDp, color);
            box.addView(iv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        }
        android.util.TypedValue out = new android.util.TypedValue();
        if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)) {
            box.setForeground(ctx.getDrawable(out.resourceId));
        }
        box.setClickable(true);
        box.setFocusable(true);
        box.setContentDescription(desc);
        if (onClick != null) box.setOnClickListener(v -> onClick.run());
        return box;
    }

    static void tintIconButton(View button, Kind kind, int iconDp, int color) {
        if (!(button instanceof FrameLayout)) return;
        FrameLayout fl = (FrameLayout) button;
        if (fl.getChildCount() == 0) return;
        View child = fl.getChildAt(0);
        if (child instanceof ImageView) {
            ((ImageView) child).setImageDrawable(drawable(button.getContext(), kind, iconDp, color));
        } else if (child instanceof FrameLayout && ((FrameLayout) child).getChildCount() > 0) {
            View inner = ((FrameLayout) child).getChildAt(0);
            if (inner instanceof ImageView) {
                ((ImageView) inner).setImageDrawable(drawable(button.getContext(), kind, iconDp, color));
            }
        }
    }

    private static final class IconDrawable extends Drawable {
        private final Kind kind;
        private final int sizePx;
        private final float strokePx;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        IconDrawable(Context ctx, Kind kind, int sizePx, int color) {
            this.kind = kind;
            this.sizePx = sizePx;
            this.strokePx = Math.max(1.5f, ctx.getResources().getDisplayMetrics().density * 1.65f);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(strokePx);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(color);

            fill.setStyle(Paint.Style.FILL);
            fill.setColor(color);

            text.setColor(color);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        }

        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            float s = Math.min(w, h);
            float ox = b.left + (w - s) * 0.5f;
            float oy = b.top + (h - s) * 0.5f;
            float u = s / 24f; // 24x24 逻辑坐标系

            c.save();
            c.translate(ox, oy);
            path.reset();

            switch (kind) {
                case BOOKMARK:
                case BOOKMARK_FILLED: {
                    path.moveTo(6.5f * u, 4f * u);
                    path.lineTo(17.5f * u, 4f * u);
                    path.lineTo(17.5f * u, 20.5f * u);
                    path.lineTo(12f * u, 16.5f * u);
                    path.lineTo(6.5f * u, 20.5f * u);
                    path.close();
                    c.drawPath(path, kind == Kind.BOOKMARK_FILLED ? fill : stroke);
                    break;
                }
                case TRANSLATE: {
                    text.setTextSize(12.5f * u);
                    c.drawText("文", 8.5f * u, 13.5f * u, text);
                    text.setTextSize(10.5f * u);
                    c.drawText("A", 16.5f * u, 19.5f * u, text);
                    break;
                }
                case HIGHLIGHTER: {
                    path.moveTo(15.5f * u, 4.5f * u);
                    path.lineTo(19.5f * u, 8.5f * u);
                    path.lineTo(10.5f * u, 17.5f * u);
                    path.lineTo(6.5f * u, 13.5f * u);
                    path.close();
                    c.drawPath(path, stroke);
                    c.drawLine(6.5f * u, 13.5f * u, 4.5f * u, 19.5f * u, stroke);
                    c.drawLine(4.5f * u, 19.5f * u, 10.5f * u, 17.5f * u, stroke);
                    c.drawLine(4.5f * u, 20.5f * u, 19.5f * u, 20.5f * u, stroke);
                    break;
                }
                case SEARCH: {
                    c.drawCircle(10.5f * u, 10.5f * u, 6f * u, stroke);
                    c.drawLine(15f * u, 15f * u, 19.8f * u, 19.8f * u, stroke);
                    break;
                }
                case MENU: {
                    c.drawLine(4.5f * u, 7f * u, 19.5f * u, 7f * u, stroke);
                    c.drawLine(4.5f * u, 12f * u, 19.5f * u, 12f * u, stroke);
                    c.drawLine(4.5f * u, 17f * u, 19.5f * u, 17f * u, stroke);
                    break;
                }
                case CLOSE: {
                    c.drawLine(7.5f * u, 7.5f * u, 16.5f * u, 16.5f * u, stroke);
                    c.drawLine(16.5f * u, 7.5f * u, 7.5f * u, 16.5f * u, stroke);
                    break;
                }
                case TOC: {
                    float[] ys = {6.5f, 12f, 17.5f};
                    for (float y : ys) {
                        c.drawCircle(5.2f * u, y * u, 1.15f * u, fill);
                        c.drawLine(9f * u, y * u, 19.5f * u, y * u, stroke);
                    }
                    break;
                }
                case SUN: {
                    c.drawCircle(12f * u, 12f * u, 4.2f * u, stroke);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * i / 4.0;
                        float r1 = 7.2f * u;
                        float r2 = 9.4f * u;
                        c.drawLine(12f * u + (float) Math.cos(a) * r1, 12f * u + (float) Math.sin(a) * r1,
                                12f * u + (float) Math.cos(a) * r2, 12f * u + (float) Math.sin(a) * r2, stroke);
                    }
                    break;
                }
                case PROGRESS: {
                    c.drawLine(3.5f * u, 12f * u, 8.8f * u, 12f * u, stroke);
                    c.drawCircle(12f * u, 12f * u, 3.1f * u, stroke);
                    c.drawLine(15.2f * u, 12f * u, 20.5f * u, 12f * u, stroke);
                    break;
                }
                case FONT_A: {
                    text.setTextSize(19f * u);
                    Paint.FontMetrics fm = text.getFontMetrics();
                    float cy = 12f * u - (fm.ascent + fm.descent) * 0.5f;
                    c.drawText("A", 12f * u, cy, text);
                    break;
                }
                case HEADPHONES: {
                    rect.set(5f * u, 5f * u, 19f * u, 19f * u);
                    c.drawArc(rect, 180f, 180f, false, stroke);
                    rect.set(4.5f * u, 12.5f * u, 8f * u, 18.8f * u);
                    c.drawRoundRect(rect, 1.6f * u, 1.6f * u, stroke);
                    rect.set(16f * u, 12.5f * u, 19.5f * u, 18.8f * u);
                    c.drawRoundRect(rect, 1.6f * u, 1.6f * u, stroke);
                    break;
                }
                case PLAY: {
                    path.moveTo(9f * u, 6f * u);
                    path.lineTo(18f * u, 12f * u);
                    path.lineTo(9f * u, 18f * u);
                    path.close();
                    c.drawPath(path, fill);
                    break;
                }
                case PAUSE: {
                    c.drawRoundRect(new RectF(7f * u, 5f * u, 10.5f * u, 19f * u),
                            1.2f * u, 1.2f * u, fill);
                    c.drawRoundRect(new RectF(13.5f * u, 5f * u, 17f * u, 19f * u),
                            1.2f * u, 1.2f * u, fill);
                    break;
                }
                case SHUFFLE: {
                    path.moveTo(4f * u, 7f * u);
                    path.cubicTo(9f * u, 7f * u, 12f * u, 17f * u, 17f * u, 17f * u);
                    path.moveTo(4f * u, 17f * u);
                    path.cubicTo(9f * u, 17f * u, 12f * u, 7f * u, 17f * u, 7f * u);
                    c.drawPath(path, stroke);
                    path.moveTo(15f * u, 4.5f * u);
                    path.lineTo(19.5f * u, 7f * u);
                    path.lineTo(15f * u, 9.5f * u);
                    path.moveTo(15f * u, 14.5f * u);
                    path.lineTo(19.5f * u, 17f * u);
                    path.lineTo(15f * u, 19.5f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case REPEAT:
                case REPEAT_ONE: {
                    path.moveTo(7f * u, 8f * u);
                    path.lineTo(17f * u, 8f * u);
                    path.lineTo(14.5f * u, 5.5f * u);
                    path.moveTo(17f * u, 8f * u);
                    path.lineTo(14.5f * u, 10.5f * u);
                    path.moveTo(17f * u, 16f * u);
                    path.lineTo(7f * u, 16f * u);
                    path.lineTo(9.5f * u, 13.5f * u);
                    path.moveTo(7f * u, 16f * u);
                    path.lineTo(9.5f * u, 18.5f * u);
                    c.drawPath(path, stroke);
                    if (kind == Kind.REPEAT_ONE) {
                        text.setTextSize(8f * u);
                        c.drawText("1", 12f * u, 14.2f * u, text);
                    }
                    break;
                }
                case MORE: {
                    c.drawCircle(6.5f * u, 12f * u, 1.4f * u, fill);
                    c.drawCircle(12f * u, 12f * u, 1.4f * u, fill);
                    c.drawCircle(17.5f * u, 12f * u, 1.4f * u, fill);
                    break;
                }
                case PLUS: {
                    c.drawLine(12f * u, 5f * u, 12f * u, 19f * u, stroke);
                    c.drawLine(5f * u, 12f * u, 19f * u, 12f * u, stroke);
                    break;
                }
                case STOP: {
                    c.drawRoundRect(new RectF(6f * u, 6f * u, 18f * u, 18f * u),
                            2f * u, 2f * u, fill);
                    break;
                }
                case LOCK:
                case UNLOCK: {
                    rect.set(5.5f * u, 10f * u, 18.5f * u, 19f * u);
                    c.drawRoundRect(rect, 2f * u, 2f * u, stroke);
                    rect.set(8f * u, 5f * u, 16f * u, 13f * u);
                    c.drawArc(rect, 180f, kind == Kind.LOCK ? 180f : 100f, false, stroke);
                    break;
                }
                case ROTATE: {
                    path.moveTo(8f * u, 6f * u);
                    path.lineTo(5f * u, 9f * u);
                    path.lineTo(8f * u, 12f * u);
                    path.moveTo(5.5f * u, 9f * u);
                    path.cubicTo(7f * u, 5f * u, 14f * u, 4.5f * u, 17f * u, 8f * u);
                    path.moveTo(16f * u, 18f * u);
                    path.lineTo(19f * u, 15f * u);
                    path.lineTo(16f * u, 12f * u);
                    path.moveTo(18.5f * u, 15f * u);
                    path.cubicTo(17f * u, 19f * u, 10f * u, 19.5f * u, 7f * u, 16f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                // 四角扩展表示进入全屏；保留环形箭头专用于窗口转向。
                case FULLSCREEN: {
                    for (int i = 0; i < 4; i++) {
                        c.drawLine(4*u, 4*u, 10*u, 4*u, stroke);
                        c.drawLine(4*u, 4*u, 4*u, 10*u, stroke);
                        c.rotate(90, 12*u, 12*u);
                    }
                    break;
                }
                case CAPTIONS: {
                    rect.set(2*u, 5*u, 22*u, 19*u);
                    c.drawRoundRect(rect, 2*u, 2*u, stroke);
                    c.drawLine(6*u, 11*u, 11*u, 11*u, stroke);
                    c.drawLine(14*u, 11*u, 18*u, 11*u, stroke);
                    c.drawLine(6*u, 15*u, 18*u, 15*u, stroke);
                    break;
                }
                case PIP: {
                    rect.set(4.5f * u, 5.5f * u, 19.5f * u, 18.5f * u);
                    c.drawRoundRect(rect, 2f * u, 2f * u, stroke);
                    c.drawRoundRect(new RectF(11f * u, 12f * u, 18f * u, 17f * u),
                            1f * u, 1f * u, fill);
                    break;
                }
                case CHEVRON_LEFT: {
                    path.moveTo(15f * u, 5.5f * u);
                    path.lineTo(8.5f * u, 12f * u);
                    path.lineTo(15f * u, 18.5f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case INFO: {
                    c.drawCircle(12f * u, 12f * u, 8.5f * u, stroke);
                    c.drawCircle(12f * u, 8.2f * u, 1.0f * u, fill);
                    c.drawLine(12f * u, 11.2f * u, 12f * u, 16.5f * u, stroke);
                    break;
                }
                case EDIT_NOTE: {
                    rect.set(4.5f * u, 5.5f * u, 17.5f * u, 19.5f * u);
                    c.drawRoundRect(rect, 2f * u, 2f * u, stroke);
                    c.drawLine(11.5f * u, 12.5f * u, 19.5f * u, 4.5f * u, stroke);
                    break;
                }
                case MARGIN_BOX: {
                    Paint dash = new Paint(stroke);
                    dash.setPathEffect(new DashPathEffect(new float[]{2f * u, 2f * u}, 0));
                    rect.set(4.5f * u, 4.5f * u, 19.5f * u, 19.5f * u);
                    c.drawRect(rect, dash);
                    rect.set(8.5f * u, 8.5f * u, 15.5f * u, 15.5f * u);
                    c.drawRect(rect, stroke);
                    break;
                }
                case LINE_SPACING: {
                    c.drawLine(6.5f * u, 6f * u, 6.5f * u, 18f * u, stroke);
                    c.drawLine(4.5f * u, 8.2f * u, 6.5f * u, 6f * u, stroke);
                    c.drawLine(8.5f * u, 8.2f * u, 6.5f * u, 6f * u, stroke);
                    c.drawLine(4.5f * u, 15.8f * u, 6.5f * u, 18f * u, stroke);
                    c.drawLine(8.5f * u, 15.8f * u, 6.5f * u, 18f * u, stroke);
                    c.drawLine(11.5f * u, 7.5f * u, 19.5f * u, 7.5f * u, stroke);
                    c.drawLine(11.5f * u, 12f * u, 19.5f * u, 12f * u, stroke);
                    c.drawLine(11.5f * u, 16.5f * u, 19.5f * u, 16.5f * u, stroke);
                    break;
                }
                case GEAR: {
                    c.drawCircle(12f * u, 12f * u, 3.2f * u, stroke);
                    c.drawCircle(12f * u, 12f * u, 6.8f * u, stroke);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * i / 4.0;
                        c.drawLine(12f * u + (float) Math.cos(a) * 6.8f * u,
                                12f * u + (float) Math.sin(a) * 6.8f * u,
                                12f * u + (float) Math.cos(a) * 9.2f * u,
                                12f * u + (float) Math.sin(a) * 9.2f * u, stroke);
                    }
                    break;
                }
                case UNDO: {
                    path.moveTo(8.5f * u, 9f * u);
                    path.lineTo(5f * u, 9f * u);
                    path.lineTo(8.5f * u, 5.5f * u);
                    c.drawPath(path, stroke);
                    path.reset();
                    path.moveTo(5.5f * u, 9f * u);
                    path.lineTo(14f * u, 9f * u);
                    rect.set(9.5f * u, 9f * u, 18.5f * u, 18f * u);
                    path.arcTo(rect, -90f, 180f, false);
                    path.lineTo(8.5f * u, 18f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case REDO: {
                    path.moveTo(15.5f * u, 9f * u);
                    path.lineTo(19f * u, 9f * u);
                    path.lineTo(15.5f * u, 5.5f * u);
                    c.drawPath(path, stroke);
                    path.reset();
                    path.moveTo(18.5f * u, 9f * u);
                    path.lineTo(10f * u, 9f * u);
                    rect.set(5.5f * u, 9f * u, 14.5f * u, 18f * u);
                    path.arcTo(rect, -90f, -180f, false);
                    path.lineTo(15.5f * u, 18f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case DOUBLE_LEFT: {
                    path.moveTo(11.5f * u, 6.5f * u);
                    path.lineTo(6.5f * u, 12f * u);
                    path.lineTo(11.5f * u, 17.5f * u);
                    path.moveTo(17.5f * u, 6.5f * u);
                    path.lineTo(12.5f * u, 12f * u);
                    path.lineTo(17.5f * u, 17.5f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case SINGLE_LEFT: {
                    path.moveTo(14.5f * u, 6.5f * u);
                    path.lineTo(9.5f * u, 12f * u);
                    path.lineTo(14.5f * u, 17.5f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case SINGLE_RIGHT: {
                    path.moveTo(9.5f * u, 6.5f * u);
                    path.lineTo(14.5f * u, 12f * u);
                    path.lineTo(9.5f * u, 17.5f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case DOUBLE_RIGHT: {
                    path.moveTo(6.5f * u, 6.5f * u);
                    path.lineTo(11.5f * u, 12f * u);
                    path.lineTo(6.5f * u, 17.5f * u);
                    path.moveTo(12.5f * u, 6.5f * u);
                    path.lineTo(17.5f * u, 12f * u);
                    path.lineTo(12.5f * u, 17.5f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case BOOK_OPEN: {
                    path.moveTo(12f * u, 7f * u);
                    path.lineTo(12f * u, 18.5f * u);
                    path.moveTo(12f * u, 7.5f * u);
                    path.quadTo(8.5f * u, 5.5f * u, 4.5f * u, 7f * u);
                    path.lineTo(4.5f * u, 17.5f * u);
                    path.quadTo(8.5f * u, 16f * u, 12f * u, 18f * u);
                    path.moveTo(12f * u, 7.5f * u);
                    path.quadTo(15.5f * u, 5.5f * u, 19.5f * u, 7f * u);
                    path.lineTo(19.5f * u, 17.5f * u);
                    path.quadTo(15.5f * u, 16f * u, 12f * u, 18f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case CLOCK: {
                    c.drawCircle(12f * u, 12f * u, 7.8f * u, stroke);
                    path.moveTo(12f * u, 7.5f * u);
                    path.lineTo(12f * u, 12.2f * u);
                    path.lineTo(15.2f * u, 14f * u);
                    c.drawPath(path, stroke);
                    break;
                }
                case SPARKLES: {
                    path.moveTo(12f * u, 4.2f * u);
                    path.quadTo(12.6f * u, 11.4f * u, 19.8f * u, 12f * u);
                    path.quadTo(12.6f * u, 12.6f * u, 12f * u, 19.8f * u);
                    path.quadTo(11.4f * u, 12.6f * u, 4.2f * u, 12f * u);
                    path.quadTo(11.4f * u, 11.4f * u, 12f * u, 4.2f * u);
                    path.close();
                    c.drawPath(path, stroke);
                    c.drawCircle(17.5f * u, 6.5f * u, 1.1f * u, fill);
                    break;
                }
            }
            c.restore();
        }

        @Override public void setAlpha(int alpha) {
            stroke.setAlpha(alpha);
            fill.setAlpha(alpha);
            text.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            stroke.setColorFilter(colorFilter);
            fill.setColorFilter(colorFilter);
            text.setColorFilter(colorFilter);
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
