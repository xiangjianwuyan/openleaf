package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;

import org.openleaf.reader.core.ReaderBehavior;
import org.openleaf.reader.core.ReaderBehavior.Option;

/** Persistent toggles shared by the native reader and the launch path. */
final class ReaderBehaviorOptions {
    private ReaderBehaviorOptions() { }

    private static final Option[] OPTIONS = Option.values();

    static void show(Activity activity, SharedPreferences preferences, Runnable onChanged) {
        String[] labels = new String[OPTIONS.length];
        boolean[] checked = new boolean[OPTIONS.length];
        for (int i = 0; i < OPTIONS.length; i++) {
            labels[i] = label(OPTIONS[i]);
            checked[i] = preferences.getBoolean(OPTIONS[i].key, OPTIONS[i] == Option.SMALL_STATUS);
        }
        new AlertDialog.Builder(activity).setTitle("其它选项")
                .setMultiChoiceItems(labels, checked, (dialog, which, enabled) -> {
                    preferences.edit().putBoolean(OPTIONS[which].key, enabled).apply();
                    onChanged.run();
                })
                .setPositiveButton("完成", null)
                .show();
    }

    private static String label(Option option) {
        switch (option) {
            case KEEP_AWAKE: return "屏幕常亮";
            case EDGE_BRIGHTNESS: return "左边缘滑动调节亮度";
            case EDGE_FONT_SIZE: return "右边缘滑动调节字号";
            case RETAIN_LINE: return "翻页保留一行";
            case SMALL_STATUS: return "全屏显示阅读进度与时间";
            case REMAINING_TIME: return "显示剩余阅读时间";
            case REOPEN_LAST: return "启动时自动打开上次阅读";
            case SMART_INDENT: return "智能排版：段首缩进";
            case COLLAPSE_BLANKS: return "智能排版：折叠多余空行";
            case REMOVE_TOP_BLANKS: return "智能排版：去除首部空行";
            default: throw new AssertionError(option);
        }
    }
}
