package org.openleaf.reader;

import android.content.Context;
import android.graphics.Paint;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LineHeightSpan;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.openleaf.reader.ReaderStyle.Visual;
import org.openleaf.reader.core.UiTokens;

/** Shared native typography controls and rendering for the style draft and reading surface. */
final class ReaderTypographyUi {
    private final StyleDraft draft;
    private final Runnable changed;
    private final Control[] controls = new Control[Visual.values().length];

    ReaderTypographyUi(Context context, LinearLayout panel, StyleDraft draft, Runnable changed) {
        this.draft = draft;
        this.changed = changed;
        addGroup(context, panel, false, "文字间距与伸缩", "重置文字间距与伸缩");
        addGroup(context, panel, true, "页面空白", "重置页面空白");
        refresh();
    }

    private void addGroup(Context context, LinearLayout panel, boolean margins,
                          String title, String resetLabel) {
        Ui.gap(panel, 8);
        panel.addView(Ui.text(context, title, 14, Ui.color(context, UiTokens.Role.PRIMARY)));
        for (Visual option : Visual.values()) {
            if (option.isMargin() == margins) controls[option.ordinal()] = addControl(context, panel, option);
        }
        panel.addView(Ui.secondaryToken(context, resetLabel, () -> {
            draft.resetVisualGroup(margins);
            refresh();
            changed.run();
        }, resetLabel));
    }

    private Control addControl(Context context, LinearLayout panel, Visual option) {
        TextView label = Ui.text(context, "", 13, Ui.color(context, UiTokens.Role.PRIMARY));
        panel.addView(label);
        LinearLayout row = Ui.row(context);
        Button minus = Ui.secondaryToken(context, "−", () -> set(option, draft.value(option) - 1), option.label + "减小");
        Button plus = Ui.secondaryToken(context, "+", () -> set(option, draft.value(option) + 1), option.label + "增大");
        SeekBar slider = new SeekBar(context);
        slider.setMax(option.max - option.min);
        slider.setMinimumHeight(Ui.dp(context, 48));
        slider.setKeyProgressIncrement(1);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) set(option, progress + option.min);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        row.addView(minus);
        row.addView(slider, Ui.weight());
        row.addView(plus);
        panel.addView(row);
        return new Control(label, slider, minus, plus);
    }

    private void set(Visual option, int value) {
        if (draft.value(option) == option.clamp(value)) return;
        draft.setVisual(option, value);
        refresh();
        changed.run();
    }

    /** Synchronizes slider labels and positions after a preset, reset, or size change. */
    void refresh() {
        for (Visual option : Visual.values()) {
            Control control = controls[option.ordinal()];
            int value = draft.value(option);
            String valueLabel = value + option.suffix;
            control.label.setText(option.label + "  " + valueLabel);
            control.slider.setProgress(value - option.min);
            control.minus.setEnabled(value > option.min);
            control.plus.setEnabled(value < option.max);
            if (Build.VERSION.SDK_INT >= 30) {
                control.slider.setContentDescription(option.label);
                control.slider.setStateDescription(valueLabel);
            } else {
                control.slider.setContentDescription(option.label + " " + valueLabel);
            }
        }
    }

    private static final class Control {
        final TextView label;
        final SeekBar slider;
        final Button minus, plus;

        Control(TextView label, SeekBar slider, Button minus, Button plus) {
            this.label = label;
            this.slider = slider;
            this.minus = minus;
            this.plus = plus;
        }
    }

    static void apply(TextView target, ReaderStyle style, int fontSize) {
        apply(target, style, fontSize, 0);
    }

    /** System/window safe insets are additional to the user's page margins. */
    static void apply(TextView target, ReaderStyle style, int fontSize, int safeSidePx) {
        int width = target.getResources().getConfiguration().screenWidthDp;
        target.setTextSize(fontSize);
        target.setLineSpacing(0, style.lineSpacingMultiplier());
        target.setLetterSpacing(style.letterSpacingEm());
        target.setTextScaleX(style.fontScale());
        setPadding(target, style.marginDp(Visual.LEFT, width), style.marginDp(Visual.TOP, width),
                style.marginDp(Visual.RIGHT, width), style.marginDp(Visual.BOTTOM, width), safeSidePx);
    }

    static void applyPreview(TextView target, StyleDraft draft) {
        target.setTextSize(draft.fontSize());
        target.setLineSpacing(0, 1f + draft.value(Visual.LINE) / 20f);
        target.setLetterSpacing(draft.value(Visual.LETTER) / 100f);
        target.setTextScaleX(1f + draft.value(Visual.SCALE) / 100f);
        setPadding(target, draft.value(Visual.LEFT), draft.value(Visual.TOP),
                draft.value(Visual.RIGHT), draft.value(Visual.BOTTOM), 0);
    }

    private static void setPadding(TextView target, int left, int top, int right, int bottom, int safeSide) {
        Context context = target.getContext();
        target.setPadding(Ui.dp(context, left) + safeSide, Ui.dp(context, top),
                Ui.dp(context, right) + safeSide, Ui.dp(context, bottom));
    }

    /** Adds space after line-ending paragraph breaks without changing any text offsets. */
    static void addParagraphSpacing(TextView target, SpannableString marked, float spacingSp) {
        int spacingPx = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                spacingSp, target.getResources().getDisplayMetrics()));
        if (spacingPx <= 0) return;
        for (int i = 1; i < marked.length() - 1; i++) {
            if (marked.charAt(i) == '\n' && marked.charAt(i - 1) != '\n') {
                marked.setSpan(new ParagraphGap(i, spacingPx), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private static final class ParagraphGap implements LineHeightSpan {
        private final int breakAt, pixels;

        ParagraphGap(int breakAt, int pixels) {
            this.breakAt = breakAt;
            this.pixels = pixels;
        }

        @Override public void chooseHeight(CharSequence text, int start, int end, int spanstartv,
                                           int v, Paint.FontMetricsInt metrics) {
            if (start <= breakAt && breakAt < end) {
                metrics.descent += pixels;
                metrics.bottom += pixels;
            }
        }
    }
}
