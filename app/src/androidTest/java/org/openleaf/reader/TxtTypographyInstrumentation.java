package org.openleaf.reader;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.text.Layout;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.TextView;

import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.ReaderPresets;
import org.openleaf.reader.core.ThemePalette;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Real TXT settings and glyph-position checks in the isolated QA application. */
@TargetApi(29)
public final class TxtTypographyInstrumentation extends Instrumentation {
    private static final String QA = "org.openleaf.reader.localreaderqa";
    private static final String PLAIN = "这里是未缩进段落";
    private static final String INDENTED = "原文已有缩进";
    private ReaderActivity reader;
    private SharedPreferences prefs;
    private Map<String, ?> before;
    private BookStore store;
    private BookStore.Book book;
    private File fixture;
    private int passed;
    private final StringBuilder report = new StringBuilder("\n");

    private boolean capturePanels;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        capturePanels = args != null && "true".equals(args.getString("capturePanels"));
        start();
    }

    @Override public void onStart() {
        Throwable failure = null;
        try {
            Context target = getTargetContext();
            check(BuildConfig.DEBUG && QA.equals(target.getPackageName()), "isolated QA package required");
            check(Build.VERSION.SDK_INT >= 29, "API 29+ required for dialog discovery");
            ReaderDeviceTestSupport.foreground(this);
            provision(target);
            if (capturePanels) verifyPanels();
            verifyMenuSeparation();
            quickLayout();
            advancedIndent();
            verifyThemeCycle(target);
            verifyMidnightPause(target);
        } catch (Throwable error) { failure = error; }
        finally {
            try { cleanup(); }
            catch (Throwable error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
        }
        if (failure != null) report.append("FAIL ").append(Log.getStackTraceString(failure)).append('\n');
        Bundle result = new Bundle();
        result.putInt("passed", passed);
        result.putInt("failed", failure == null ? 0 : 1);
        result.putString("stream", report.toString());
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void provision(Context target) throws Exception {
        prefs = target.getSharedPreferences("reader", Context.MODE_PRIVATE);
        before = prefs.getAll();
        SharedPreferences.Editor edit = prefs.edit().putInt("style_line", 2).putInt("style_para", 1)
                .putInt("style_margin", 2).putInt("style_indent", 0).putInt("style_align", 0)
                .putInt("style_convert", 0).putInt("style_letter", 0).putInt("style_preset", 0)
                .putInt("fontSize", 18).putBoolean("readerHorizontalPages", false)
                .putBoolean("paragraph_reflow", false).putBoolean("readerSmartIndent", false);
        for (ReaderStyle.Visual visual : ReaderStyle.Visual.values()) edit.remove(visual.key());
        edit.putInt("theme", 0).putBoolean(ThemeResolver.KEY_FOLLOW, false)
                .putBoolean(EinkMode.KEY, false).remove("custom_bg_color").remove("custom_ink_color");
        check(edit.commit(), "initialize QA preferences");
        String document = "txt-typography-" + UUID.randomUUID() + "/fixture.txt";
        File file = BulkFixtureProvider.fixtureFile(target, document);
        check(file.getParentFile().isDirectory() || file.getParentFile().mkdirs(), "fixture provider directory");
        StringBuilder sample = new StringBuilder(PLAIN).append('，');
        for (int i = 0; i < 18; i++) sample.append("需要足够多的正文用于检验自动换行，");
        sample.append("结束。\n\n　　").append(INDENTED).append("，不会重复增加。\n\n").append(document);
        Files.write(file.toPath(), sample.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        fixture = file;
        store = new BookStore(target);
        Uri uri = DocumentsContract.buildDocumentUri(QA + ".debugfixtures", document);
        book = store.importUri(uri);
        check(book != null, "import unique TXT fixture");
        openFixture(target);
    }

    private void openFixture(Context target) throws Exception {
        reader = (ReaderActivity) ReaderDeviceTestSupport.start(this,
                new Intent(target, ReaderActivity.class).putExtra("bookId", book.id).putExtra("title", book.title));
        await("real TXT rendered", () -> main(() -> text() != null && text().getLayout() != null
                && text().getText().toString().contains(INDENTED)));
    }

    private void verifyThemeCycle(Context target) throws Exception {
        assertTheme(0);
        for (int preset = 1; preset < 4; preset++) {
            cycleThemeFromMenu();
            assertTheme(preset);
            if (capturePanels && preset == 2) {
                openTypographyFromMore();
                capture("font-dark", "打开正文字体管理");
                click("高级");
                click("预设-小说");
                capture("style-dark", "取消排版");
                click("取消排版");
                await("dark reader focus", () -> main(reader::hasWindowFocus));
            }
        }
        // Close the real Activity, then re-open the same book through its normal launch intent.
        main(() -> { reader.finish(); return null; });
        await("the first themed reader was destroyed", () -> main(reader::isDestroyed));
        check(((ExecutorService) field("worker")).awaitTermination(8, TimeUnit.SECONDS), "first reader worker closed");
        openFixture(target);
        assertTheme(3);
        cycleThemeFromMenu();
        assertTheme(0);
        pass("TXT four theme presets update native paper and ink; black survives Activity reopen");
    }

    private void cycleThemeFromMenu() throws Exception {
        click("更多阅读操作");
        await("visible theme list row", () -> main(() -> {
            android.app.AlertDialog dialog = (android.app.AlertDialog) field("readerOptionsDialog");
            if (dialog == null || !dialog.isShowing()) return false;
            return clickThemeRow(dialog.getWindow().getDecorView());
        }));
    }

    private static boolean clickThemeRow(View view) {
        return clickMenuRow(view, "主题：");
    }

    private static boolean clickMenuRow(View view, String label) {
        if (view instanceof android.widget.ListView list) {
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (matches(row.getContentDescription(), label, true)
                        && row.getGlobalVisibleRect(new android.graphics.Rect())) {
                    int position = list.getFirstVisiblePosition() + i;
                    return list.performItemClick(row, position, list.getItemIdAtPosition(position));
                }
            }
            for (int position = 0; position < list.getCount(); position++) {
                if (matches(String.valueOf(list.getItemAtPosition(position)), label, true)) {
                    list.setSelectionFromTop(position, 0);
                    break;
                }
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++)
                if (clickMenuRow(group.getChildAt(i), label)) return true;
        }
        return false;
    }

    private void assertTheme(int preset) throws Exception {
        final int[] expected = ThemePalette.resolve(preset, 0, 0);
        await("native TXT paper/ink and saved preset " + preset, () -> main(() -> {
            View root = (View) field("root");
            return prefs.getInt("theme", -1) == preset && !prefs.getBoolean(ThemeResolver.KEY_FOLLOW, true)
                    && root.getBackground() instanceof android.graphics.drawable.ColorDrawable
                    && ((android.graphics.drawable.ColorDrawable) root.getBackground()).getColor() == expected[0]
                    && text().getCurrentTextColor() == expected[1];
        }));
        report.append(String.format(java.util.Locale.ROOT, "theme=%d paper=#%08X ink=#%08X%n",
                preset, expected[0], expected[1]));
    }

    private void verifyMidnightPause(Context target) throws Exception {
        var window = ReaderActivity.class.getDeclaredField("readingWindow");
        window.setAccessible(true);
        main(() -> {
            check(window.get(reader) != null, "rendered foreground TXT must have an active interval");
            long beforeMidnight = java.time.Instant.parse("2000-01-01T23:59:59Z").toEpochMilli();
            window.set(reader, new org.openleaf.reader.core.ReadingTimeWindow(
                    android.os.SystemClock.elapsedRealtime() - 4_000L, beforeMidnight, java.time.ZoneOffset.UTC));
            callActivityOnPause(reader);
            check(window.get(reader) == null, "pause must clear the activity interval");
            return null;
        });
        var db = LibraryDatabase.get(target).getReadableDatabase();
        try (var rows = db.rawQuery("SELECT day,seconds FROM reading_sessions WHERE book_id=? "
                + "AND day IN ('2000-01-01','2000-01-02') ORDER BY day", new String[]{book.id})) {
            check(rows.getCount() == 2 && rows.moveToFirst(), "pause must write two date segments");
            check("2000-01-01".equals(rows.getString(0)) && rows.getLong(1) == 1, "first day must retain one second");
            check(rows.moveToNext() && "2000-01-02".equals(rows.getString(0)) && rows.getLong(1) >= 3,
                    "second day must receive the elapsed remainder");
        } finally {
            db.delete("reading_sessions", "book_id=?", new String[]{book.id});
            db.delete("reading_time", "book_id=?", new String[]{book.id});
        }
        pass("TXT pause writes both date slices and clears the foreground interval");
    }

    private void verifyMenuSeparation() throws Exception {
        click("更多阅读操作");
        var reading = menuLabels();
        check(reading.stream().anyMatch(label -> label.startsWith("完整排版设置")), "More owns complete typography");
        check(reading.stream().noneMatch(label -> label.contains("AI") || label.contains("插件")), "More excludes AI and plugins");
        clickCurrentMenuRow("阅读扩展");
        var extensions = menuLabels();
        check(extensions.contains("AI 翻译设置") && extensions.stream().anyMatch(label -> label.startsWith("扩展包工具")),
                "Extensions owns translation and plugins");
        check(extensions.stream().noneMatch(label -> label.contains("排版") || label.contains("字号") || label.contains("主题")),
                "Extensions excludes typography");
        var monitor = addMonitor(ExtensionPackActivity.class.getName(), null, false);
        try {
            clickCurrentMenuRow("扩展包工具");
            var plugin = waitForMonitorWithTimeout(monitor, 5000);
            check(plugin instanceof ExtensionPackActivity, "extension row starts actual plugin activity");
            main(() -> { plugin.finish(); return null; });
            await("reader returned from plugins", () -> main(() -> reader.hasWindowFocus()));
        } finally { removeMonitor(monitor); }
        pass("More and Extensions are disjoint; plugin entry launches its real activity");
    }

    private java.util.List<String> menuLabels() throws Exception {
        return main(() -> {
            android.app.AlertDialog dialog = (android.app.AlertDialog) field("readerOptionsDialog");
            var list = menuList(dialog.getWindow().getDecorView());
            check(list != null, "native menu list missing");
            var labels = new java.util.ArrayList<String>();
            for (int i = 0; i < list.getCount(); i++) labels.add(String.valueOf(list.getItemAtPosition(i)));
            return labels;
        });
    }

    private static android.widget.ListView menuList(View view) {
        if (view instanceof android.widget.ListView list) return list;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var list = menuList(group.getChildAt(i));
                if (list != null) return list;
            }
        }
        return null;
    }

    private void clickCurrentMenuRow(String label) throws Exception {
        await("visible menu row " + label, () -> main(() -> {
            android.app.AlertDialog dialog = (android.app.AlertDialog) field("readerOptionsDialog");
            return dialog != null && dialog.isShowing() && clickMenuRow(dialog.getWindow().getDecorView(), label);
        }));
    }

    private void openTypographyFromMore() throws Exception {
        click("更多阅读操作");
        clickCurrentMenuRow("完整排版设置");
    }

    /** 可选的同条件面板取证：只导出隔离应用弹窗，不截取桌面、通知或其他窗口。 */
    private void capture(String name, String selector) throws Exception {
        waitForIdleSync();
        await(name, () -> main(() -> panelRoot(selector) != null));
        android.graphics.Bitmap image = main(() -> {
            View root = panelRoot(selector);
            // 导出静态终态，避免滑块的过渡帧与已更新的状态文字不一致。
            root.jumpDrawablesToCurrentState();
            var bitmap = android.graphics.Bitmap.createBitmap(root.getWidth(), root.getHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            root.draw(new android.graphics.Canvas(bitmap));
            return bitmap;
        });
        File file = new File(getTargetContext().getCacheDir(), "qa-panel-" + name + ".png");
        try (var stream = new java.io.FileOutputStream(file)) {
            check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream), name);
        } finally { image.recycle(); }
    }

    private View panelRoot(String selector) {
        for (View root : WindowInspector.getGlobalWindowViews()) {
            if (root.hasWindowFocus() && root.isLaidOut() && !root.isLayoutRequested()
                    && find(root, false, new String[]{selector}) != null) return root;
        }
        return null;
    }

    /** 先调字号和重排再取消，确认草稿没有写回，也没有滚动正文。 */
    private void verifyPanels() throws Exception {
        int y = main(() -> ((View) field("scroll")).getScrollY());
        int size = prefs.getInt("fontSize", -1);
        openTypographyFromMore();
        capture("font", "打开正文字体管理");
        click("高级");
        click("预设-小说");
        click("字号增大");
        click("段落重排开关");
        capture("style", "取消排版");
        check(main(() -> ((StyleDraft) field("styleDraft")).paragraphReflow()), "draft switch");
        click("取消排版");
        await("reader focus", () -> main(reader::hasWindowFocus));
        check(prefs.getInt("fontSize", -1) == size && !prefs.getBoolean("paragraph_reflow", false)
                && main(() -> ((View) field("scroll")).getScrollY()) == y, "cancel keeps settings and position");
        pass("font and style panels; cancel preserves font size, reflow and scroll position");
    }

    private void quickLayout() throws Exception {
        openTypographyFromMore();
        click("布局", "⊞");
        click("排版预设-小说");
        await("novel preset persisted", () -> prefs.getInt("style_preset", -1) == ReaderPresets.NOVEL
                && prefs.getInt("style_indent", -1) == 1);
        click("排版预设-标准");
        await("standard preset persisted", () -> prefs.getInt("style_preset", -1) == ReaderPresets.STANDARD
                && prefs.getInt("style_indent", -1) == 0);
        click("行间距增大");
        await("line spacing changed", () -> prefs.getInt(ReaderStyle.Visual.LINE.key(), -1) == 6);
        ReaderStyle.Visual paragraph = ReaderStyle.Visual.PARAGRAPH;
        int paragraphBefore = main(() -> ((ReaderStyle) field("style")).value(paragraph, (int) field("fontSize")));
        click("段间距增大");
        await("paragraph spacing changed", () -> prefs.getInt(paragraph.key(), -1)
                == Math.min(paragraph.max, paragraphBefore + 10));
        click("页边距增大");
        await("side margins changed", () -> prefs.getInt(ReaderStyle.Visual.LEFT.key(), -1) == 32
                && prefs.getInt(ReaderStyle.Visual.RIGHT.key(), -1) == 32);
        click("切换段落智能重排");
        await("reflow turned on", () -> prefs.getBoolean("paragraph_reflow", false));
        click("切换段落智能重排");
        await("reflow turned off", () -> !prefs.getBoolean("paragraph_reflow", true));
        click("高级");
        await("advanced draft opened", () -> main(() -> field("stylePanelViews") != null));
        pass("quick presets, three steppers and reflow toggle");
    }

    private void advancedIndent() throws Exception {
        clickPrefix("取消排版");
        await("draft dismissed", () -> main(() -> field("stylePanelViews") == null));
        Metrics baseline = awaitMetrics(0);
        for (int requested : new int[]{1, 2, 0}) {
            openTypographyFromMore();
            click("高级");
            clickPrefix("排版项-5");
            check(prefs.getInt("style_indent", 0) == (requested + 2) % 3, "draft does not save before apply");
            clickPrefix("应用排版");
            await("indent " + requested + " persisted", () -> prefs.getInt("style_indent", -1) == requested);
            Metrics current = awaitMetrics(requested);
            check(baseline.content.equals(current.content), "indent must not modify displayed characters or offsets");
            check(Math.abs(baseline.original - current.original) <= 1.5f, "original indent must not be doubled");
            report.append("indent=").append(requested).append(" firstPx=").append(current.first)
                    .append(" wrappedPx=").append(current.wrapped).append(" originalPx=").append(current.original).append('\n');
        }
        pass("advanced indent cycles 0/1/2/0; wrapped lines and original whitespace stay unchanged");
    }

    private Metrics awaitMetrics(int indent) throws Exception {
        Metrics[] last = new Metrics[1];
        try {
            await("TXT indent geometry " + indent, () -> main(() -> {
                last[0] = metrics();
                return last[0] != null && Math.abs(last[0].first - Math.round(last[0].em * indent)) <= 1.5f
                        && Math.abs(last[0].wrapped) <= 1.5f;
            }));
        } catch (AssertionError failure) {
            if (last[0] != null) report.append("observed: first=").append(last[0].first).append(", wrapped=")
                    .append(last[0].wrapped).append(", em=").append(last[0].em).append('\n');
            throw failure;
        }
        return last[0];
    }

    private Metrics metrics() throws Exception {
        TextView text = text();
        if (text == null || text.getLayout() == null) return null;
        Layout layout = text.getLayout();
        String value = layout.getText().toString();
        int plain = value.indexOf(PLAIN), existing = value.indexOf(INDENTED);
        if (plain < 0 || existing < 2 || !value.substring(existing - 2, existing).equals("　　")) return null;
        int line = layout.getLineForOffset(plain);
        if (line + 1 >= layout.getLineCount() || layout.getLineStart(line) != plain) return null;
        int wrap = layout.getLineStart(line + 1);
        if (wrap <= plain || wrap >= existing - 2 || value.charAt(wrap - 1) == '\n') return null;
        return new Metrics(value, layout.getPrimaryHorizontal(plain), layout.getPrimaryHorizontal(wrap),
                layout.getPrimaryHorizontal(existing), text.getTextSize() * text.getTextScaleX());
    }
    private static final class Metrics {
        final String content;
        final float first, wrapped, original, em;
        Metrics(String content, float first, float wrapped, float original, float em) {
            this.content = content; this.first = first; this.wrapped = wrapped; this.original = original; this.em = em;
        }
    }

    private void click(String... labels) throws Exception { clickMatching(false, labels); }
    private void clickPrefix(String label) throws Exception { clickMatching(true, label); }
    private void clickMatching(boolean prefix, String... labels) throws Exception {
        await("click " + labels[0], () -> main(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (!root.hasWindowFocus()) continue;
                View view = find(root, prefix, labels);
                // 原生 Switch 没有额外的点击监听时，performClick 可返回 false，但已切换状态。
                // 校验实际变化，避免等待循环反复切换同一开关。
                if (view instanceof android.widget.CompoundButton toggle) {
                    boolean beforeClick = toggle.isChecked();
                    toggle.performClick();
                    check(toggle.isChecked() != beforeClick, "toggle " + labels[0]);
                    return true;
                }
                if (view != null) return view.performClick();
            }
            return false;
        }));
    }
    private static View find(View view, boolean prefix, String[] labels) {
        if (!view.isShown()) return null;
        if (view.isClickable() && view.isEnabled()) {
            CharSequence text = view instanceof TextView ? ((TextView) view).getText() : null;
            for (String label : labels)
                if (matches(view.getContentDescription(), label, prefix) || matches(text, label, prefix)) return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), prefix, labels);
                if (result != null) return result;
            }
        }
        return null;
    }
    private static boolean matches(CharSequence value, String label, boolean prefix) {
        return value != null && (prefix ? value.toString().startsWith(label) : label.contentEquals(value));
    }
    private TextView text() throws Exception { return (TextView) field("text"); }
    private Object field(String name) throws Exception {
        Field field = ReaderActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(reader);
    }
    private <T> T main(Callable<T> body) throws Exception {
        FutureTask<T> task = new FutureTask<>(body);
        runOnMainSync(task);
        return task.get();
    }
    private void await(String label, Callable<Boolean> predicate) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            if (predicate.call()) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(label);
    }
    private void pass(String label) { passed++; report.append("PASS ").append(label).append('\n'); }
    private static void check(boolean ok, String name) { if (!ok) throw new AssertionError(name); }

    @SuppressWarnings("unchecked")
    private void cleanup() throws Exception {
        try {
            if (reader != null) {
                main(() -> { reader.finish(); return null; });
                await("reader destroyed before cleanup", () -> main(reader::isDestroyed));
                check(((ExecutorService) field("worker")).awaitTermination(8, TimeUnit.SECONDS), "reader worker closed");
            }
        } finally {
            try { if (book != null) store.remove(book); }
            finally {
                try { if (fixture != null) Files.deleteIfExists(fixture.toPath()); }
                finally {
                    if (before != null) {
                        SharedPreferences.Editor edit = prefs.edit().clear();
                        for (Map.Entry<String, ?> entry : before.entrySet()) {
                            String key = entry.getKey(); Object v = entry.getValue();
                            if (v instanceof String) edit.putString(key, (String) v);
                            else if (v instanceof Boolean) edit.putBoolean(key, (Boolean) v);
                            else if (v instanceof Integer) edit.putInt(key, (Integer) v);
                            else if (v instanceof Long) edit.putLong(key, (Long) v);
                            else if (v instanceof Float) edit.putFloat(key, (Float) v);
                            else if (v instanceof Set<?>) edit.putStringSet(key, (Set<String>) v);
                        }
                        check(edit.commit(), "restore reader preferences");
                    }
                }
            }
        }
    }
}
