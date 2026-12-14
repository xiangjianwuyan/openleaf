package org.openleaf.reader;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.text.LineBreakConfig;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.text.style.ScaleXSpan;
import android.widget.TextView;

import org.openleaf.reader.core.PunctuationCompactor;

/** Opt-in native typography. Never inserts characters or changes the reflow projection. */
final class CjkTypography {
    static final String PUNCT_COMPACT = "epubPunctCompact";
    static final String CJK_LATIN_SPACE = "epubCjkLatinSpace";
    static final String STRICT_LINE_BREAK = "epubStrictLineBreak";

    private CjkTypography() { }

    static void apply(SpannableString text, boolean compact, boolean spacing) {
        if (compact) {
            for (int[] range : PunctuationCompactor.runs(text)) {
                text.setSpan(new ScaleXSpan(0.5f), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (spacing) {
            for (PunctuationCompactor.Spacing range : PunctuationCompactor.cjkLatinSpacing(text)) {
                text.setSpan(new BoundaryGapSpan(range.leading, range.trailing), range.start, range.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    static void strict(TextView text, boolean enabled) {
        if (Build.VERSION.SDK_INT >= 33) {
            text.setLineBreakStyle(enabled ? LineBreakConfig.LINE_BREAK_STYLE_STRICT
                    : LineBreakConfig.LINE_BREAK_STYLE_NONE);
        }
    }

    /** Adds a quarter em at the boundary while drawing the original glyph at its natural width. */
    private static final class BoundaryGapSpan extends ReplacementSpan {
        private final boolean leading;
        private final boolean trailing;

        BoundaryGapSpan(boolean leading, boolean trailing) {
            this.leading = leading;
            this.trailing = trailing;
        }

        private float gap(Paint paint) {
            return paint.getTextSize() * paint.getTextScaleX() * 0.25f;
        }

        @Override public int getSize(Paint paint, CharSequence text, int start, int end,
                                     Paint.FontMetricsInt metrics) {
            if (metrics != null) paint.getFontMetricsInt(metrics);
            return (int) Math.ceil(paint.measureText(text, start, end)
                    + gap(paint) * ((leading ? 1 : 0) + (trailing ? 1 : 0)));
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end,
                                   float x, int top, int y, int bottom, Paint paint) {
            canvas.drawText(text, start, end, x + (leading ? gap(paint) : 0), y, paint);
        }
    }
}
