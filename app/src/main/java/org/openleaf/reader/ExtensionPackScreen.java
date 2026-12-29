package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Local visual tokens and adaptive components for the extension pack experience. */
final class ExtensionPackScreen {
    // 素笺：本地别名统一指向 Ui 静态令牌（= UiTokens A 方向）。
    static final int PAPER = Ui.BG;
    static final int SURFACE = Ui.SURFACE;
    static final int INK = Ui.INK;
    static final int MUTED = Ui.MUTED;
    static final int SAGE = Ui.GREEN;
    static final int SOFT = Ui.ACCENT_SOFT;
    static final int EDGE = Ui.LINE;
    static final int REMOVE = Ui.DANGER;

    // P1-A 文案真源在 ExtensionPackBoundary；这里是别名，调用方零改动（不得在本文件复制边界文案）。
    static final String ACCESS_SCOPE       = ExtensionPackBoundary.ACCESS_SCOPE;
    static final String DEFAULT_DISABLED   = ExtensionPackBoundary.DEFAULT_DISABLED;
    static final String CAPACITY_BOUNDARY  = ExtensionPackBoundary.CAPACITY_BOUNDARY;

    private ExtensionPackScreen() { }

    /** 真实来源对应的开发者口径：内置目录随应用提供；本地 JSON 清单没有开发者字段，不编造。 */
    static String developer(ExtensionPackStore.Source source) {
        return source == ExtensionPackStore.Source.BUILTIN
                ? "内置目录（随应用提供）" : "本地 JSON（清单未声明开发者）";
    }

    /** 复用视图：真实访问范围卡（安装确认与扩展详情共用，避免两份文案漂移）。 */
    static LinearLayout accessCard(Context c) {
        LinearLayout access = card(c, SOFT);
        access.addView(heading(c, "访问范围", 16));
        access.addView(text(c, ACCESS_SCOPE, 14, INK));
        Ui.gap(access, 6);
        access.addView(text(c, DEFAULT_DISABLED, 13, MUTED));
        return access;
    }

    /** 复用视图：兼容与容量边界卡（当前本地 JSON 引擎的真实上限）。 */
    static LinearLayout boundaryCard(Context c) {
        LinearLayout boundary = card(c, SURFACE);
        boundary.addView(heading(c, "兼容与容量边界", 16));
        boundary.addView(text(c, CAPACITY_BOUNDARY, 14, INK));
        Ui.gap(boundary, 6);
        boundary.addView(text(c, "以上为当前本地 JSON 引擎的真实上限；无在线市场与自动更新。", 13, MUTED));
        return boundary;
    }

    /** 能力专属说明 View，供安装确认与结果页共用；文案来自 ExtensionPackBoundary 单真源。 */
    static TextView capabilityNoteView(Context c, String capability) {
        return text(c, ExtensionPackBoundary.capabilityNote(capability), 13, MUTED);
    }

    static void mount(Activity activity, LinearLayout root) {
        Ui.mount(activity, root);
        root.setBackgroundColor(PAPER);
        SystemBars.apply(activity, PAPER);
    }

    static void center(LinearLayout host, View column, int maxDp) {
        // A cap applies to wide windows; MATCH_PARENT still honors system insets on narrow windows.
        int width = host.getResources().getConfiguration().screenWidthDp > maxDp + 40
                ? Ui.dp(host.getContext(), maxDp) : -1;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        host.addView(column, params);
    }

    static TextView text(Context c, String content, int sp, int color) {
        TextView view = Ui.text(c, content, sp, color);
        view.setLineSpacing(Ui.dp(c, 2), 1f);
        return view;
    }

    static TextView heading(Context c, String content, int sp) {
        TextView view = text(c, content, sp, INK);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (android.os.Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        return view;
    }

    static LinearLayout card(Context context, int fill) {
        LinearLayout card = Ui.column(context);
        Ui.pad(card, 14);
        card.setBackground(outline(context, fill, 16));
        return card;
    }

    static TextView state(Context c, String label, boolean on) {
        TextView view = text(c, label, 13, on ? SAGE : MUTED);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setBackground(Ui.shape(on ? SOFT : Ui.PANEL, 12, c));
        view.setPadding(Ui.dp(c, 10), Ui.dp(c, 3), Ui.dp(c, 10), Ui.dp(c, 3));
        view.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        return view;
    }

    static Button button(Context c, String label, String description, int fill, int ink, Runnable action) {
        Button button = Ui.button(c, label, action, description);
        button.setTextSize(14);
        int min = Ui.dp(c, 48);
        button.setMinHeight(min);
        button.setMinimumHeight(min);
        button.setMinWidth(min);
        button.setMinimumWidth(min);
        button.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        button.setTextColor(new ColorStateList(new int[][]{
                {-android.R.attr.state_enabled}, new int[0]
        }, new int[]{MUTED, ink}));
        GradientDrawable background = fill == SURFACE ? outline(c, fill, 12) : Ui.shape(fill, 12, c);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, Ui.shape(EDGE, 12, c));
        states.addState(new int[0], new RippleDrawable(
                ColorStateList.valueOf(ink == Color.WHITE ? 0x33FFFFFF : 0x20315C48), background, null));
        button.setBackground(states);
        return button;
    }

    static ScrollView dialogBody(Context c, LinearLayout body) {
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 4));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    static AlertDialog show(AlertDialog.Builder builder) {
        return show(builder.create());
    }

    static AlertDialog show(AlertDialog dialog) {
        dialog.show();
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button button = dialog.getButton(which);
            if (button != null) button.setTextColor(SAGE);
        }
        return dialog;
    }

    private static GradientDrawable outline(Context context, int fill, int radius) {
        GradientDrawable drawable = Ui.shape(fill, radius, context);
        drawable.setStroke(Ui.dp(context, 1), EDGE);
        return drawable;
    }
}
