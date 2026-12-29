package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;

import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.ThemePalette;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Captures the current native reader chrome across the required theme states. */
public final class ThemeScreenshotInstrumentation extends Instrumentation {
    private ReaderActivity activity;
    private File captures;
    private final StringBuilder report = new StringBuilder();

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "\nPASS theme screenshots\n" + report);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL theme screenshots\n" + report
                    + android.util.Log.getStackTraceString(error));
            finish(1, result);
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        require(BuildConfig.DEBUG && context.getPackageName().endsWith(".localreaderqa"),
                "requires isolated QA application");
        ReaderDeviceTestSupport.foreground(this);
        SharedPreferences prefs = context.getSharedPreferences("reader", 0);
        boolean hadTheme = prefs.contains("theme");
        int oldTheme = prefs.getInt("theme", 0);
        boolean hadEink = prefs.contains(EinkMode.KEY);
        boolean oldEink = prefs.getBoolean(EinkMode.KEY, false);
        File source = File.createTempFile("theme-matrix", ".txt", context.getCacheDir());
        File tagged = File.createTempFile("theme-matrix", ".olbook", context.getCacheDir());
        BookStore.Book fixture = null;
        captures = new File(context.getExternalFilesDir(null), "a2b-theme-matrix");
        require(captures.mkdirs() || captures.isDirectory(), "cannot create screenshot directory");
        try {
            StringBuilder text = new StringBuilder("第一章 主题截图\n");
            for (int i = 0; i < 220; i++) text.append("主题截图夹具正文，工具栏与滑块应在不同背景上保持清晰可见。\n\n");
            try (FileOutputStream out = new FileOutputStream(source)) {
                out.write(text.toString().getBytes(StandardCharsets.UTF_8));
            }
            try (FileOutputStream out = new FileOutputStream(tagged)) {
                TaggedBookPackage.write(out, source, "主题矩阵", "txt", Collections.emptyList(), "");
            }
            BookStore store = new BookStore(context);
            fixture = store.importTagged(Uri.fromFile(tagged), null).book;
            for (int theme = 0; theme < ThemePalette.PRESET_COUNT; theme++) {
                prefs.edit().putInt("theme", theme).putBoolean(EinkMode.KEY, false)
                        .remove("chapter_" + fixture.id).remove("offset_" + fixture.id)
                        .remove("bottom_" + fixture.id).remove("lineFraction_" + fixture.id)
                        .remove("anchor_" + fixture.id).commit();
                launch(context, fixture);
                capture(ThemePalette.presetName(theme) + "-reader.png");
                ui(() -> {
                    ((ReadestReaderChrome) field("readestChrome"))
                            .toggleInlineTab(ReadestReaderChrome.TAB_PROGRESS);
                    return null;
                });
                SystemClock.sleep(250L);
                capture(ThemePalette.presetName(theme) + "-progress.png");
                if (theme == 0) {
                    java.lang.reflect.Method contents = ReaderActivity.class.getDeclaredMethod("contents");
                    contents.setAccessible(true);
                    ui(() -> { contents.invoke(activity); return null; });
                    SystemClock.sleep(350L);
                    capture("纸白-directory.png");
                }
                closeReader();
            }
            prefs.edit().putInt("theme", 0).putBoolean(EinkMode.KEY, true)
                    .remove("chapter_" + fixture.id).remove("offset_" + fixture.id).commit();
            launch(context, fixture);
            capture("墨水屏-reader.png");
            report.append("PASS captured 4 preset reader/progress states plus eink reader state at ")
                    .append(captures.getAbsolutePath()).append('\n');
            for (int theme = 0; theme < ThemePalette.PRESET_COUNT; theme++) {
                int[] palette = ThemePalette.resolve(theme, 0, 0);
                report.append(ThemePalette.presetName(theme)).append(" ink/paper ratio=")
                        .append(String.format(java.util.Locale.ROOT, "%.2f", ThemePalette.ratio(palette[1], palette[0])))
                        .append(" chrome-accent/paper=")
                        .append(String.format(java.util.Locale.ROOT, "%.2f",
                                ThemePalette.ratio(ThemePalette.accent(theme), palette[0]))).append('\n');
            }
        } finally {
            closeReader();
            SharedPreferences.Editor edit = prefs.edit();
            if (hadTheme) edit.putInt("theme", oldTheme); else edit.remove("theme");
            if (hadEink) edit.putBoolean(EinkMode.KEY, oldEink); else edit.remove(EinkMode.KEY);
            edit.commit();
            if (fixture != null) new BookStore(context).remove(fixture);
            source.delete();
            tagged.delete();
        }
    }

    private void launch(Context context, BookStore.Book fixture) throws Exception {
        activity = (ReaderActivity) ReaderDeviceTestSupport.start(this,
                new Intent(context, ReaderActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("bookId", fixture.id).putExtra("title", fixture.title)
                        .putExtra("format", "txt"));
        await("reader ready", () -> activity.hasWindowFocus() && !flag("restoring")
                && field("text") != null);
        SystemClock.sleep(350L);
    }

    private void capture(String name) throws Exception {
        Bitmap shot = getUiAutomation().takeScreenshot();
        require(shot != null && shot.getWidth() > 0, "screenshot unavailable");
        try (FileOutputStream out = new FileOutputStream(new File(captures, name))) {
            require(shot.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot encode failed");
        } finally {
            shot.recycle();
        }
    }

    private Object field(String name) throws Exception {
        java.lang.reflect.Field field = ReaderActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }
    private boolean flag(String name) throws Exception { return (Boolean) field(name); }
    private void closeReader() {
        if (activity == null) return;
        runOnMainSync(activity::finish);
        waitForIdleSync();
        activity = null;
    }
    private <T> T ui(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        runOnMainSync(task);
        return task.get();
    }
    private void await(String label, Callable<Boolean> condition) throws Exception {
        long until = SystemClock.uptimeMillis() + 10_000L;
        do {
            if (ui(condition)) return;
            SystemClock.sleep(50L);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(label);
    }
    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
