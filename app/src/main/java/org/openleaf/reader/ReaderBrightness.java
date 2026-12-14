package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.openleaf.reader.core.UiTokens;

/**
 * 阅读器共享亮度设置（TXT/MD、EPUB、PDF、漫画共用）。
 * 参照 Readest / Anx Reader / 静读天下：支持「跟随系统亮度」开关、0–100% 实时滑块与低/中/高快捷档位。
 */
final class ReaderBrightness {
    static final String PREFS = "reader";
    static final String KEY_FOLLOW_SYSTEM = "readerBrightnessFollowSystem";
    static final String KEY_LEVEL = "readerBrightnessLevel";

    private ReaderBrightness() { }

    static boolean isFollowSystem(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(KEY_FOLLOW_SYSTEM, true);
    }

    static int level(Context c) {
        return clamp(c.getSharedPreferences(PREFS, 0).getInt(KEY_LEVEL, 50));
    }

    static String summary(Context c) {
        return isFollowSystem(c) ? "跟随系统" : ("手动 " + level(c) + "%");
    }

    static void apply(Activity a) {
        if (a == null) return;
        applyWindow(a, isFollowSystem(a), level(a));
    }

    static void save(Context c, boolean followSystem, int level) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putBoolean(KEY_FOLLOW_SYSTEM, followSystem)
                .putInt(KEY_LEVEL, clamp(level))
                .apply();
    }

    static void showDialog(Activity a) {
        showDialog(a, null);
    }

    static void showDialog(Activity a, Runnable onChanged) {
        showDialog(a, onChanged, null, null);
    }

    /** Only formats rendering the shared palette supply a theme callback. */
    static void showDialog(Activity a, Runnable onChanged, Runnable onThemeChanged, Runnable savedSchemes) {
        boolean[] follow = { isFollowSystem(a) };
        int[] current = { level(a) };

        LinearLayout box = Ui.column(a);
        int pad = Ui.dp(a, 18);
        box.setPadding(pad, Ui.dp(a, 12), pad, Ui.dp(a, 8));

        CheckBox followBox = new CheckBox(a);
        followBox.setText("跟随系统亮度");
        followBox.setChecked(follow[0]);
        box.addView(followBox);
        Ui.gap(box, 10);

        LinearLayout header = Ui.row(a);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(Ui.text(a, "屏幕亮度", 14, Ui.color(a, UiTokens.Role.PRIMARY)), Ui.weight());
        TextView valueText = Ui.micro(a, "");
        header.addView(valueText);
        box.addView(header);
        Ui.gap(box, 6);

        SeekBar bar = new SeekBar(a);
        bar.setMax(100);
        bar.setProgress(current[0]);
        box.addView(bar);
        Ui.gap(box, 10);

        Runnable syncUi = () -> {
            valueText.setText(follow[0] ? "跟随系统" : (current[0] + "%"));
            bar.setAlpha(follow[0] ? 0.55f : 1.0f);
            applyWindow(a, follow[0], current[0]);
            save(a, follow[0], current[0]);
            if (onChanged != null) onChanged.run();
        };

        LinearLayout presets = Ui.row(a);
        presets.setGravity(Gravity.CENTER_VERTICAL);
        int[] presetValues = { 20, 50, 85 };
        String[] presetLabels = { "夜间 20%", "适中 50%", "明亮 85%" };
        for (int i = 0; i < presetValues.length; i++) {
            final int v = presetValues[i];
            Button btn = Ui.button(a, presetLabels[i], () -> {
                follow[0] = false;
                current[0] = v;
                followBox.setChecked(false);
                bar.setProgress(v);
                syncUi.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) lp.leftMargin = Ui.dp(a, 6);
            presets.addView(btn, lp);
        }
        box.addView(presets);

        followBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            follow[0] = isChecked;
            syncUi.run();
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                follow[0] = false;
                current[0] = clamp(progress);
                if (followBox.isChecked()) followBox.setChecked(false);
                syncUi.run();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        valueText.setText(follow[0] ? "跟随系统" : (current[0] + "%"));
        bar.setAlpha(follow[0] ? 0.55f : 1.0f);

        if (onThemeChanged != null) {
            Ui.gap(box, 12);
            box.addView(Ui.sectionTitle(a, "正文配色"));
            LinearLayout cards = Ui.column(a);
            box.addView(cards);
            Runnable refresh = () -> ReaderSettingsUi.refreshThemeCards(a, cards, onThemeChanged, null);
            refresh.run();
            box.addView(Ui.secondaryToken(a, "完整主题设置 ›",
                    () -> ReaderSettingsUi.showTheme(a, onThemeChanged, savedSchemes, refresh), "完整主题设置"));
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.addView(box);
        new AlertDialog.Builder(a)
                .setTitle("阅读亮度设置")
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
    }

    private static void applyWindow(Activity a, boolean followSystem, int level) {
        Window w = a.getWindow();
        if (w == null) return;
        WindowManager.LayoutParams attrs = w.getAttributes();
        attrs.screenBrightness = followSystem
                ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : (0.02f + 0.98f * (clamp(level) / 100f));
        w.setAttributes(attrs);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(100, v));
    }
}
