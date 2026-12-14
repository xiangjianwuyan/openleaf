package org.openleaf.reader;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import org.openleaf.reader.core.EinkMode;

public final class NativeReaderInputInstrumentation extends Instrumentation {
    private ReaderActivity activity;
    private final StringBuilder report = new StringBuilder();

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "\nPASS: native reading gestures\n" + report);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL native reading gestures\n" + report + Log.getStackTraceString(error));
            finish(1, result);
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        require(context.getPackageName().endsWith(".localreaderqa"), "requires isolated QA application");
        ReaderDeviceTestSupport.foreground(this);
        SharedPreferences prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        boolean had = prefs.contains("readerHorizontalPages");
        boolean original = prefs.getBoolean("readerHorizontalPages", false);
        boolean hadMotion = prefs.contains("readerPageMotion");
        int originalMotion = prefs.getInt("readerPageMotion", 1);
        boolean hadEink = prefs.contains(EinkMode.KEY);
        boolean originalEink = prefs.getBoolean(EinkMode.KEY, false);
        File txt = File.createTempFile("native-input", ".txt", context.getCacheDir());
        File tagged = File.createTempFile("native-input", ".olbook", context.getCacheDir());
        BookStore store = new BookStore(context);
        BookStore.Book fixture = null;
        try {
            String marker = "QAOriginal" + UUID.randomUUID().toString().replace("-", "");
            String line = "测试文字长按用于选中当前文字，短按只翻页，不应打开标注工具。";
            StringBuilder paragraphs = new StringBuilder();
            for (int i = 0; i < 100; i++) paragraphs.append(line).append(line).append(line).append("\n\n");
            try (FileOutputStream out = new FileOutputStream(txt)) {
                out.write(("第一章 开端\n" + marker + "\n" + paragraphs
                        + "第二章 结局\n" + paragraphs).getBytes(StandardCharsets.UTF_8));
            }
            String localReview = reviewFixture("本地书评样本");
            String importedReview = reviewFixture("导入书评样本");
            try (FileOutputStream out = new FileOutputStream(tagged)) {
                TaggedBookPackage.write(out, txt, "手势样书", "txt", Collections.emptyList(), localReview);
            }
            fixture = store.importTagged(Uri.fromFile(tagged), null).book;
            try (FileOutputStream out = new FileOutputStream(tagged)) {
                TaggedBookPackage.write(out, txt, "手势样书", "txt", Collections.emptyList(), importedReview, "QA 分享者");
            }
            store.importTagged(Uri.fromFile(tagged), null);
            exerciseSettings(context, prefs, fixture, marker);
            prefs.edit().putInt("readerPageMotion", 1).putBoolean(EinkMode.KEY, false).commit();
            StringBuilder gestureFailures = new StringBuilder();
            for (boolean paged : new boolean[]{true, false}) {
                String mode = paged ? "paged" : "scroll";
                try {
                String id = fixture.id;
                prefs.edit().putBoolean("readerHorizontalPages", paged)
                        .remove("chapter_" + id).remove("offset_" + id).remove("bottom_" + id)
                        .remove("lineFraction_" + id).remove("anchor_" + id).apply();
                activity = (ReaderActivity) ReaderDeviceTestSupport.start(this, new Intent(context, ReaderActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("bookId", fixture.id)
                        .putExtra("title", fixture.title).putExtra("format", "txt"));
                await("reader ready", () -> scroll() != null && scroll().getHeight() > 0
                        && activity.hasWindowFocus() && !flag("restoring"));
                require(ui(() -> flag("horizontalPages")) == paged, "wrong page mode");
                // Focus arrives before the activity's entry animation finishes on the emulator.
                SystemClock.sleep(450);
                gesture(.52f, .50f, .52f, .50f, 45);
                await("hide chrome and system bars on center tap", () -> !flag("chromeVisible") && !systemBarsVisible());
                gesture(.52f, .50f, .52f, .50f, 45);
                await("restore chrome and system bars on center tap",
                        () -> flag("chromeVisible") && !flag("restoring") && systemBarsVisible());
                if (paged) {
                    exercisePaperTurn(prefs);
                    int start = ui(() -> number("pageIndex"));
                    gesture(.73f, .50f, .73f, .50f, 45);
                    await("next page on tap", () -> number("pageIndex") > start);
                    gesture(.27f, .50f, .27f, .50f, 45);
                    await("previous page on tap", () -> number("pageIndex") == start);
                } else {
                    int start = ui(() -> scroll().getScrollY());
                    gesture(.52f, .80f, .52f, .80f, 45);
                    await("scroll one screen on tap", () -> scroll().getScrollY() > start + 10);
                    int chapter = ui(() -> number("chapter"));
                    SystemClock.sleep(450); // Let the preceding tap's smooth scroll settle.
                    ui(() -> { ScrollView s = scroll(); s.scrollTo(0, s.getChildAt(0).getBottom()); return null; });
                    await("fixture reaches chapter bottom", () -> !scroll().canScrollVertically(1));
                    gesture(.55f, .78f, .55f, .27f, 300);
                    await("scroll swipe crosses into next chapter", () -> number("chapter") == chapter + 1 && !flag("restoring"));
                    gesture(.55f, .25f, .55f, .78f, 300);
                    await("reverse swipe opens prior chapter end", () -> number("chapter") == chapter && !flag("restoring") && !scroll().canScrollVertically(1));
                }
                require(ui(() -> !flag("readerSelectionActive")), "short tap or swipe started selection");
                // ScrollView can intercept a fresh DOWN while the previous drag is still springing back.
                SystemClock.sleep(600);
                float[] word = ui(this::visibleTextPoint);
                report.append("PASS ").append(mode).append(" navigation and fullscreen\n");
                assertLongPress(word, mode);
                    report.append("PASS ").append(mode).append(" long press\n");
                } catch (Exception | AssertionError error) {
                    gestureFailures.append(mode).append(": ").append(error).append('\n');
                    if (paged && activity != null && error.getMessage() != null
                            && error.getMessage().startsWith("completed long press")) {
                        try {
                            report.append(platformSelectionProbe(false)).append('\n');
                            report.append(platformSelectionProbe(true)).append('\n');
                        } catch (Exception | AssertionError probeError) {
                            report.append("Platform selection probe inconclusive: ").append(probeError).append('\n');
                        }
                    }
                } finally {
                    closeReader();
                }
            }
            require(gestureFailures.length() == 0, gestureFailures.toString());
        } finally {
            closeReader();
            SharedPreferences.Editor edit = prefs.edit();
            if (had) edit.putBoolean("readerHorizontalPages", original); else edit.remove("readerHorizontalPages");
            if (hadMotion) edit.putInt("readerPageMotion", originalMotion); else edit.remove("readerPageMotion");
            if (hadEink) edit.putBoolean(EinkMode.KEY, originalEink); else edit.remove(EinkMode.KEY);
            edit.apply();
            if (fixture != null) {
                IdeaStore ideas = new IdeaStore(context);
                for (IdeaStore.Idea idea : ideas.forBook(fixture.id)) ideas.delete(idea.id);
                store.remove(fixture);
            }
            txt.delete();
            tagged.delete();
        }
    }

    private static String reviewFixture(String prefix) {
        StringBuilder text = new StringBuilder(prefix);
        while (text.length() < 200) text.append('读');
        return text.toString();
    }

    private void exercisePaperTurn(SharedPreferences prefs) throws Exception {
        openMore();
        clickAnyWindowText("控制选项");
        clickAnyWindowText("翻页动画：平移");
        clickAnyWindowText("仿真翻页");
        clickAnyWindowText("关闭控制选项面板");
        await("paper effect selected and reader focused", () -> activity.hasWindowFocus()
                && prefs.getInt("readerPageMotion", 0) == ReaderPagingScroll.PAPER_TURN);
        int start = ui(() -> number("pageIndex"));
        gesture(.73f, .50f, .73f, .50f, 45);
        require(ui(() -> number("pageIndex") == start + 1 && paperDirection() == 1),
                "forward tap must animate the outgoing page");
        gesture(.27f, .50f, .27f, .50f, 45);
        require(ui(() -> number("pageIndex") == start && paperDirection() == -1),
                "backward tap must replace the running effect");
        await("paper snapshot released", () -> paperDirection() == 0);
        report.append("PASS paper option persists, both taps animate, rapid reversal preserves the page, and snapshot clears\n");
    }

    private int paperDirection() throws Exception {
        ScrollView view = scroll();
        Field page = ReaderPagingScroll.class.getDeclaredField("turningPage");
        page.setAccessible(true);
        if (page.get(view) == null) return 0;
        Field direction = ReaderPagingScroll.class.getDeclaredField("paperDirection");
        direction.setAccessible(true);
        return direction.getInt(view);
    }

    private void exerciseSettings(Context context, SharedPreferences prefs, BookStore.Book fixture,
                                  String marker) throws Exception {
        Map<String, ?> before = prefs.getAll();
        SharedPreferences rules = context.getSharedPreferences("readerDisplayReplacements", Context.MODE_PRIVATE);
        String bookKey = "book:" + fixture.id;
        prefs.edit().putBoolean("readerHorizontalPages", false).putInt("style_visual_scale", 0)
                .putBoolean("readerKeepAwake", false).putBoolean(EinkMode.KEY, false).remove("chapter_" + fixture.id)
                .remove("offset_" + fixture.id).remove("bottom_" + fixture.id)
                .remove("lineFraction_" + fixture.id).remove("anchor_" + fixture.id).apply();
        try {
            activity = (ReaderActivity) ReaderDeviceTestSupport.start(this, new Intent(context, ReaderActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("bookId", fixture.id)
                    .putExtra("title", fixture.title).putExtra("format", "txt"));
            await("settings fixture visible", () -> activity.hasWindowFocus() && !flag("restoring")
                    && body() != null && body().getText().toString().contains(marker));
            openMore();
            clickAnyWindowText("本书阅读记录");
            await("annotation tools reachable in reading records", () -> windowLabels().contains("导入标注（JSON）")
                    && windowLabels().contains("在当前位置添加书签"));
            clickAnyWindowText("书评");
            await("local and imported reviews remain separately labeled in the same panel", () ->
                    hasWindowText("本地书评") && hasWindowText("导入书评 · 1 篇")
                    && hasWindowText(reviewFixture("本地书评样本"))
                    && hasWindowText(reviewFixture("导入书评样本")) && hasWindowText("QA 分享者"));
            clickAnyWindowText("书签、标注与笔记");
            await("return to annotations without dismissing reading records", () ->
                    windowLabels().contains("导入标注（JSON）") && !hasWindowText("QA 分享者"));
            clickAnyWindowText("关闭");
            await("return from reading records", () -> activity.hasWindowFocus());
            report.append("PASS per-book reading records, local review and separate conflicting import\n");
            gesture(.50f, .72f, .50f, .35f, 320);
            await("scroll before jumping to chapter start", () -> scroll().getScrollY() > 0);
            int tocChapter = number("chapter");
            ui(() -> { clickView(activity.getWindow().getDecorView(), "章节目录"); return null; });
            clickAnyWindowText("本章提纲");
            await("chapter outline view", () -> windowLabels().contains(marker)
                    && windowLabels().contains("跳到本章开头"));
            clickAnyWindowText("全书目录");
            await("return to searchable chapter list", () -> windowLabels().contains("共 2 章"));
            clickAnyWindowText("本章提纲");
            clickAnyWindowText("跳到本章开头");
            try {
                await("jump to beginning of current chapter", () -> activity.hasWindowFocus() && !flag("restoring")
                        && number("chapter") == tocChapter && scroll().getScrollY() == 0);
            } catch (AssertionError error) {
                throw new AssertionError(ui(() -> "chapter start: focus=" + activity.hasWindowFocus()
                        + " restoring=" + flag("restoring") + " chapter=" + number("chapter")
                        + " expected=" + tocChapter + " scroll=" + scroll().getScrollY()
                        + " offset=" + number("pendingOffset") + " " + windowLabels()), error);
            }
            report.append("PASS directory switches between chapters and local outline, and jumps to chapter start\n");
            int originalSize = number("fontSize");
            openMore();
            String menu = ui(() -> {
                android.app.AlertDialog dialog = (android.app.AlertDialog) field("readerOptionsDialog");
                StringBuilder labels = new StringBuilder();
                collectLabels(dialog.getWindow().getDecorView(), labels);
                return labels.toString();
            });
            require(menu.indexOf("排版与外观") >= 0 && menu.indexOf("查找与标注") > menu.indexOf("排版与外观")
                    && menu.indexOf("显示与控制") > menu.indexOf("查找与标注")
                    && !menu.contains("快捷排版") && !menu.contains("减小字号") && !menu.contains("增大字号")
                    && !menu.contains("[文本工具]"),
                    "reading groups missing, out of order, still exposing font entries, or mixed with extensions");
            clickAnyWindowText("关闭更多阅读操作面板");
            await("return from grouped reader tools", () -> activity.hasWindowFocus() && !flag("restoring"));

            // 字号快捷入口已收敛到底栏 Aa「快捷排版」；stepper 的 description 是「字号增大 / 字号减小」。
            ui(() -> { clickView(activity.getWindow().getDecorView(), "排版设置"); return null; });
            await("quick typography panel opens", () -> windowLabels().contains("字号 " + originalSize));
            int delta = originalSize < 40 ? 2 : -2;
            int adjustedSize = Math.max(14, Math.min(40, originalSize + delta));
            clickAnyWindowText(delta > 0 ? "字号增大" : "字号减小");
            try {
                await("quick size updates while panel stays open", () -> !flag("restoring")
                        && number("fontSize") == adjustedSize && windowLabels().contains("字号 " + adjustedSize));
            } catch (AssertionError error) {
                throw new AssertionError(ui(() -> "quick size: from=" + originalSize + " expected=" + adjustedSize
                        + " actual=" + number("fontSize") + " restoring=" + flag("restoring")
                        + " windows=" + windowLabels()), error);
            }
            clickAnyWindowText(delta > 0 ? "字号减小" : "字号增大");
            await("second adjustment in the same panel", () -> !flag("restoring")
                    && number("fontSize") == Math.max(14, Math.min(40, adjustedSize - delta)));
            clickAnyWindowText("关闭快捷排版面板");
            await("return from quick adjustment", () -> activity.hasWindowFocus() && !flag("restoring"));
            report.append("PASS grouped reader tools, single font entry, and two adjustments without reopening\n");
            SharedPreferences ai = context.getSharedPreferences("ai_settings", Context.MODE_PRIVATE);
            Map<String, ?> aiBefore = ai.getAll();
            int outlineChapter = number("chapter"), outlineScroll = ui(() -> scroll().getScrollY());
            openMore();
            clickAnyWindowText("阅读扩展");
            clickAnyWindowText("章节工具（含 AI 摘要）");
            await("local outline displays fixture excerpt", () -> windowLabels().contains("本地提纲")
                    && windowLabels().contains("1. ") && windowLabels().contains(marker));
            clickAnyWindowText("关闭");
            await("return from outline", () -> activity.hasWindowFocus());
            require(aiBefore.equals(ai.getAll()) && outlineChapter == number("chapter")
                    && outlineScroll == ui(() -> scroll().getScrollY()), "outline modified AI settings or reading position");
            report.append("PASS local chapter outline displays original excerpt and preserves reader and AI settings\n");
            float scaleBefore = ui(() -> body().getTextScaleX());
            for (boolean commit : new boolean[]{false, true}) {
                openMore();
                clickAnyWindowText("完整排版设置（字体、布局、配色）");
                clickAnyWindowText("高级");
                await("advanced typography panel opens", () -> field("stylePanelViews") != null);
                ui(() -> {
                    Object views = field("stylePanelViews");
                    require(views != null, "typography panel did not open");
                    Field previewField = views.getClass().getDeclaredField("preview");
                    previewField.setAccessible(true);
                    TextView preview = (TextView) previewField.get(views);
                    float previewBefore = preview.getTextScaleX();
                    clickView(preview.getRootView(), "字体伸缩增大");
                    require(preview.getTextScaleX() > previewBefore, "font stretch did not update preview");
                    require(body().getTextScaleX() == scaleBefore && prefs.getInt("style_visual_scale", -1) == 0,
                            "font stretch draft changed live text or prefs before apply");
                    clickView(preview.getRootView(), commit ? "应用排版" : "取消排版");
                    return null;
                });
                await("typography panel closes", () -> activity.hasWindowFocus() && !flag("restoring"));
                require(prefs.getInt("style_visual_scale", -1) == (commit ? 1 : 0), "wrong saved font stretch");
                require(ui(() -> Math.abs(body().getTextScaleX() - (commit ? 1.01f : scaleBefore)) < .0001f),
                        "wrong rendered font stretch after closing the draft");
            }
            report.append("PASS typesetting preview, cancel and persisted font stretch\n");

            openMore();
            clickAnyWindowText("其它选项");
            clickAnyWindowText("屏幕常亮");
            await("keep-awake changes native window and preference", () -> prefs.getBoolean("readerKeepAwake", false)
                    && (activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0);
            clickAnyWindowText("完成");
            await("reader focused after behavior options", () -> activity.hasWindowFocus() && !flag("restoring"));
            report.append("PASS reading options persist and update keep-awake window flag\n");

            // 墨水屏：从同一个「可视选项」面板进入，开→纯黑白 21:1，关→逐字还原原主题色。
            int themedPaper = ui(() -> number("paperColor"));
            int themedInk = ui(() -> number("inkColor"));
            openMore();
            clickAnyWindowText("可视选项");
            clickAnyWindowText("墨水屏模式：关");
            await("e-ink toggle applies pure black on white", () -> flag("einkMode")
                    && prefs.getBoolean(EinkMode.KEY, false)
                    && number("paperColor") == 0xFFFFFFFF && number("inkColor") == 0xFF000000);
            require(ui(() -> body().getCurrentTextColor()) == 0xFF000000, "e-ink body text is not pure black");
            report.append("PASS e-ink toggle forces 21:1 monochrome and persists the switch\n");
            clickAnyWindowText("墨水屏模式：开（纯黑白、关动画）");
            await("e-ink toggle restores the theme palette", () -> !flag("einkMode")
                    && !prefs.getBoolean(EinkMode.KEY, true)
                    && number("paperColor") == themedPaper && number("inkColor") == themedInk);
            clickAnyWindowText("关闭可视选项面板");
            await("reader focused after e-ink toggle", () -> activity.hasWindowFocus() && !flag("restoring"));
            report.append("PASS closing e-ink restores the previous palette exactly\n");

            closeReader();
            prefs.edit().putBoolean(EinkMode.KEY, true).apply();
            activity = (ReaderActivity) ReaderDeviceTestSupport.start(this, new Intent(context, ReaderActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("bookId", fixture.id)
                    .putExtra("title", fixture.title).putExtra("format", "txt"));
            await("replacement fixture visible", () -> activity.hasWindowFocus() && !flag("restoring")
                    && body() != null && body().getText().toString().contains(marker));
            require(ui(() -> number("paperColor")) == 0xFFFFFFFF && ui(() -> number("inkColor")) == 0xFF000000,
                    "e-ink mode was not restored on a cold open");
            prefs.edit().putBoolean(EinkMode.KEY, false).apply();
            AlertDialog parent = ui(() -> {
                Field replacementField = ReaderActivity.class.getDeclaredField("replacementRules");
                replacementField.setAccessible(true);
                ReaderReplacementRules controller = (ReaderReplacementRules) replacementField.get(activity);
                controller.show();
                Field dialogField = ReaderReplacementRules.class.getDeclaredField("dialog");
                dialogField.setAccessible(true);
                AlertDialog visible = (AlertDialog) dialogField.get(controller);
                require(visible != null && visible.isShowing(), "replacement dialog did not open");
                require(findText(visible.getWindow().getDecorView(), "新增规则") != null, "replacement dialog has no add button");
                return visible;
            });
            String replacement = "QAReplacement" + marker.substring("QAOriginal".length());
            ui(() -> {
                Field field = ReaderActivity.class.getDeclaredField("replacementRules");
                field.setAccessible(true);
                java.lang.reflect.Method edit = ReaderReplacementRules.class.getDeclaredMethod("editRule", int.class);
                edit.setAccessible(true);
                AlertDialog editor = (AlertDialog) edit.invoke(field.get(activity), -1);
                require(editor != null && editor.isShowing(), "replacement editor did not open");
                View root = editor.getWindow().getDecorView();
                ((EditText) findText(root, "查找内容")).setText(marker);
                ((EditText) findText(root, "替换为（留空则删除）")).setText(replacement);
                require(editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick(), "editor confirm unavailable");
                require(!editor.isShowing(), "rule editor did not confirm");
                return null;
            });
            require(!rules.contains(bookKey) && ui(() -> body().getText().toString().contains(marker)),
                    "confirming the editor committed a rule before saving the parent dialog");
            ui(() -> {
                require(parent.getButton(AlertDialog.BUTTON_POSITIVE).performClick(), "rules confirm unavailable");
                return null;
            });
            await("replacement persisted and reflected in reader text", () -> {
                String rendered = body().getText().toString();
                return rules.getString(bookKey, "").contains(replacement)
                        && rendered.contains(replacement) && !rendered.contains(marker);
            });
            report.append("PASS book-scoped replacement dialog persists and refreshes reader text\n");
        } finally {
            closeReader();
            SharedPreferences.Editor restore = prefs.edit();
            if (before.get("fontSize") instanceof Integer) restore.putInt("fontSize", (Integer) before.get("fontSize"));
            else restore.remove("fontSize");
            if (before.get("theme") instanceof Integer) restore.putInt("theme", (Integer) before.get("theme"));
            else restore.remove("theme");
            for (String key : prefs.getAll().keySet()) {
                if (key.startsWith("style_")) restore.remove(key);
            }
            for (Map.Entry<String, ?> entry : before.entrySet()) {
                if (entry.getKey().startsWith("style_") && entry.getValue() instanceof Integer) {
                    restore.putInt(entry.getKey(), (Integer) entry.getValue());
                }
            }
            if (before.containsKey("readerKeepAwake")) {
                restore.putBoolean("readerKeepAwake", (Boolean) before.get("readerKeepAwake"));
            } else {
                restore.remove("readerKeepAwake");
            }
            if (before.containsKey(EinkMode.KEY)) {
                restore.putBoolean(EinkMode.KEY, (Boolean) before.get(EinkMode.KEY));
            } else {
                restore.remove(EinkMode.KEY);
            }
            restore.apply();
            rules.edit().remove(bookKey).apply();
        }
    }

    private TextView body() throws Exception { return (TextView) field("text"); }

    private void openMore() throws Exception {
        ui(() -> { clickView(activity.getWindow().getDecorView(), "更多阅读操作"); return null; });
        await("reading menu window is ready", () -> {
            android.app.AlertDialog dialog = (android.app.AlertDialog) field("readerOptionsDialog");
            return dialog != null && dialog.isShowing() && dialog.getWindow().getDecorView().hasWindowFocus();
        });
    }

    private static void clickView(View root, String description) {
        View view = findClickableView(root, description);
        require(view != null && view.performClick(), "could not click " + description);
    }

    private static View findClickableView(View view, String description) {
        if (description.equals(String.valueOf(view.getContentDescription())) && view.isEnabled() && view.isClickable()) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findClickableView(group.getChildAt(i), description);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void clickNode(String label, boolean scrollable) {
        require(dialogAction(null, label, AccessibilityNodeInfo.ACTION_CLICK, null, scrollable), "could not click " + label);
    }

    /**
     * 直接点真实 View：对话框是独立窗口，无障碍树在调试包上不稳定（同一 run 里时好时坏），
     * 而 app 进程内可以拿到 WindowManagerGlobal 的全部根视图，按文案点最确定。
     */
    private void clickAnyWindowText(String label) throws Exception {
        boolean[] clicked = new boolean[1];
        clickVisibleWindowText(label, clicked);
        if (!clicked[0] && ui(() -> revealListItem(label))) {
            waitForIdleSync();
            clickVisibleWindowText(label, clicked);
        }
        require(clicked[0], "could not click " + label + " (windows=" + windowLabels() + ")");
        SystemClock.sleep(120L);
    }

    private void clickVisibleWindowText(String label, boolean[] clicked) throws Exception {
        ui(() -> {
            for (View root : windowRoots()) {
                View target = findClickableText(root, label);
                if (target == null) continue;
                for (View row = target; row.getParent() instanceof ViewGroup; row = (ViewGroup) row.getParent()) {
                    if (row.getParent() instanceof android.widget.ListView) {
                        android.widget.ListView list = (android.widget.ListView) row.getParent();
                        int position = list.getPositionForView(row);
                        clicked[0] = position != android.widget.AdapterView.INVALID_POSITION
                                && list.performItemClick(row, position, list.getItemIdAtPosition(position));
                        if (clicked[0]) return null;
                    }
                }
                if (target.isClickable() && target.performClick()) { clicked[0] = true; return null; }
            }
            return null;
        });
    }

    private static boolean revealListItem(String label) throws Exception {
        for (View root : windowRoots()) if (revealListItem(root, label)) return true;
        return false;
    }

    private static boolean revealListItem(View view, String label) {
        if (!view.isShown()) return false;
        if (view instanceof android.widget.ListView) {
            android.widget.ListView list = (android.widget.ListView) view;
            for (int i = 0; i < list.getCount(); i++) {
                if (!label.equals(list.getItemAtPosition(i))) continue;
                list.setSelectionFromTop(i, 0);
                return true;
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (revealListItem(group.getChildAt(i), label)) return true;
            }
        }
        return false;
    }

    private static java.util.List<View> windowRoots() throws Exception {
        java.util.List<View> roots = new java.util.ArrayList<>();
        Class<?> global = Class.forName("android.view.WindowManagerGlobal");
        java.lang.reflect.Method getInstance = global.getDeclaredMethod("getInstance");
        getInstance.setAccessible(true);
        Object instance = getInstance.invoke(null);
        Field viewsField = global.getDeclaredField("mViews");
        viewsField.setAccessible(true);
        Object views = viewsField.get(instance);
        if (views instanceof java.util.List) {
            for (Object root : (java.util.List<?>) views) if (root instanceof View) roots.add((View) root);
        }
        return roots;
    }

    private static View findClickableText(View root, String label) {
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            if ((label.equals(String.valueOf(text.getText()))
                    || label.equals(String.valueOf(text.getContentDescription())))
                    && text.isShown() && text.isEnabled()) return text;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findClickableText(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private boolean hasWindowText(String expected) throws Exception {
        for (View root : windowRoots()) if (findClickableText(root, expected) != null) return true;
        return false;
    }

    private String windowLabels() {
        StringBuilder out = new StringBuilder();
        try {
            for (View root : windowRoots()) collectLabels(root, out);
        } catch (Exception error) {
            out.append("unavailable:").append(error);
        }
        return out.toString();
    }

    private static void collectLabels(View view, StringBuilder out) {
        if (view instanceof android.widget.ListView) {
            android.widget.ListView list = (android.widget.ListView) view;
            if (list.isShown()) for (int i = 0; i < list.getCount(); i++) {
                Object label = list.getItemAtPosition(i);
                if (label instanceof String && ((String) label).length() <= 80)
                    out.append('[').append(label).append(']');
            }
        }
        if (view instanceof TextView && view.isShown()) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0 && text.length() <= 80) out.append('[').append(text).append(']');
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectLabels(group.getChildAt(i), out);
        }
    }

    private static View findText(View root, String label) {
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            if (label.equals(String.valueOf(text.getText())) || label.equals(String.valueOf(text.getHint()))) return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findText(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private boolean dialogAction(String title, String label, int action, Bundle args, boolean scrollable) {
        long until = SystemClock.uptimeMillis() + 8000;
        do {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                try {
                    if (title == null || actOnNode(root, title, 0, null)) {
                        if (actOnNode(root, label, action, args)) return true;
                        if (scrollable) actOnNode(root, null, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null);
                    }
                } finally {
                    root.recycle();
                }
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < until);
        return false;
    }

    private boolean actOnNode(AccessibilityNodeInfo node, String label, int action, Bundle args) {
        boolean matches = label == null ? node.isScrollable()
                : label.contentEquals(String.valueOf(node.getText()))
                    || label.contentEquals(String.valueOf(node.getContentDescription()))
                    || label.contentEquals(String.valueOf(node.getHintText()));
        if (matches && node.isVisibleToUser()) {
            if (action == 0 || node.performAction(action, args)) return true;
            if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                android.graphics.Rect bounds = new android.graphics.Rect();
                node.getBoundsInScreen(bounds);
                if (!bounds.isEmpty()) {
                    long now = SystemClock.uptimeMillis();
                    MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY(), 0);
                    MotionEvent up = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY(), 0);
                    try { sendPointerSync(down); sendPointerSync(up); return true; }
                    finally { down.recycle(); up.recycle(); }
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                if (actOnNode(child, label, action, args)) return true;
            } finally {
                child.recycle();
            }
        }
        return false;
    }

    private void closeReader() {
        if (activity == null) return;
        runOnMainSync(activity::finish);
        waitForIdleSync();
        activity = null;
    }

    private int[] gestureBox() throws Exception {
        return ui(() -> {
            ScrollView s = scroll();
            int[] xy = new int[2];
            s.getLocationOnScreen(xy);
            return new int[]{xy[0], xy[1], s.getWidth(), s.getHeight()};
        });
    }

    private void gesture(float x1, float y1, float x2, float y2, int duration) throws Exception {
        int[] box = gestureBox();
        long start = SystemClock.uptimeMillis();
        touch(start, MotionEvent.ACTION_DOWN, box, x1, y1);
        if (x1 != x2 || y1 != y2) {
            for (int step = 1; step < 8; step++) {
                SystemClock.sleep(Math.max(1, start + duration * step / 8 - SystemClock.uptimeMillis()));
                touch(start, MotionEvent.ACTION_MOVE, box, x1 + (x2 - x1) * step / 8, y1 + (y2 - y1) * step / 8);
            }
        }
        SystemClock.sleep(Math.max(1, start + duration - SystemClock.uptimeMillis()));
        touch(start, MotionEvent.ACTION_UP, box, x2, y2);
    }

    private void touch(long start, int action, int[] box, float x, float y) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = box[0] + x * box[2];
        coords.y = box[1] + y * box[3];
        coords.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        coords.size = 1f;
        MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }

    private void assertLongPress(float[] point, String mode) throws Exception {
        StringBuilder events = new StringBuilder();
        int[] box = gestureBox();
        ui(() -> {
            body().setOnTouchListener((view, event) -> {
                events.append(MotionEvent.actionToString(event.getActionMasked())).append(' ');
                return false;
            });
            return null;
        });
        try {
            String before = ui(this::selectionState);
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN, box, point[0], point[1]);
            String held;
            try {
                SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 350);
                held = ui(this::selectionState);
            } finally {
                touch(down, MotionEvent.ACTION_UP, box, point[0], point[1]);
            }
            try {
                await("completed long press starts text selection", () -> flag("readerSelectionActive")
                        && body().getSelectionEnd() > body().getSelectionStart());
            } catch (AssertionError failure) {
                report.append(ui(() -> mode + " selection: before " + before + "; held " + held
                        + "; after " + selectionState() + "; body events " + events)).append('\n');
                throw failure;
            }
        } finally {
            ui(() -> { body().setOnTouchListener(null); return null; });
        }
    }

    private String selectionState() throws Exception {
        android.widget.TextView view = body();
        return "focus=" + view.hasFocus() + ", window=" + view.hasWindowFocus()
                + ", selected=" + view.getSelectionStart() + ".." + view.getSelectionEnd()
                + ", actionMode=" + flag("readerSelectionActive");
    }

    private String platformSelectionProbe(boolean sameWindow) throws Exception {
        final android.widget.TextView[] control = new android.widget.TextView[1];
        final boolean[] started = new boolean[1];
        android.app.AlertDialog dialog = ui(() -> {
            android.widget.TextView nativeText = new android.widget.TextView(activity);
            nativeText.setText("测试文字长按用于选中当前文字");
            nativeText.setTextSize(24);
            nativeText.setGravity(android.view.Gravity.CENTER);
            nativeText.setMinHeight(160);
            nativeText.setTextIsSelectable(true);
            nativeText.setCustomSelectionActionModeCallback(new android.view.ActionMode.Callback() {
                public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                    started[0] = true;
                    menu.add("Control action");
                    return true;
                }
                public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) { return false; }
                public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) { return false; }
                public void onDestroyActionMode(android.view.ActionMode mode) { }
            });
            control[0] = nativeText;
            if (sameWindow) {
                android.widget.FrameLayout content = activity.findViewById(android.R.id.content);
                nativeText.setBackgroundColor(android.graphics.Color.WHITE);
                nativeText.setTextColor(android.graphics.Color.BLACK);
                nativeText.setClickable(true);
                content.addView(nativeText, new android.widget.FrameLayout.LayoutParams(-1, -1));
                return null;
            }
            return new android.app.AlertDialog.Builder(activity).setView(nativeText).show();
        });
        try {
            await("platform selection control ready", () -> control[0].hasWindowFocus() && control[0].getLayout() != null);
            int[] box = ui(() -> {
                int[] xy = new int[2];
                control[0].getLocationOnScreen(xy);
                return new int[]{xy[0], xy[1], control[0].getWidth(), control[0].getHeight()};
            });
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN, box, .5f, .5f);
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 350);
            touch(down, MotionEvent.ACTION_UP, box, .5f, .5f);
            SystemClock.sleep(500);
            return ui(() -> {
                String result = "Platform selection probe (" + (sameWindow ? "reader window" : "dialog")
                        + "): actionModeCreated=" + started[0]
                        + ", selection=" + control[0].getSelectionStart() + ".." + control[0].getSelectionEnd();
                if (!sameWindow || started[0]) return result;
                android.view.ActionMode direct = control[0].startActionMode(
                        control[0].getCustomSelectionActionModeCallback(), android.view.ActionMode.TYPE_FLOATING);
                boolean directCreated = started[0];
                if (direct != null) direct.finish();
                return result + ", directFloatingMode=" + (direct != null && directCreated);
            });
        } finally {
            ui(() -> {
                if (dialog != null) dialog.dismiss();
                else ((ViewGroup) control[0].getParent()).removeView(control[0]);
                return null;
            });
        }
    }

    private void await(String label, Callable<Boolean> condition) throws Exception {
        long until = SystemClock.uptimeMillis() + 8000;
        do {
            if (ui(condition)) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(label);
    }

    private <T> T ui(Callable<T> action) throws Exception {
        FutureTask<T> result = new FutureTask<>(action);
        runOnMainSync(result);
        return result.get();
    }

    private float[] visibleTextPoint() throws Exception {
        ScrollView s = scroll();
        android.widget.TextView text = (android.widget.TextView) field("text");
        android.text.Layout layout = text.getLayout();
        int[] origin = new int[2], viewport = new int[2];
        text.getLocationOnScreen(origin);
        s.getLocationOnScreen(viewport);
        int dx = origin[0] - viewport[0] + text.getTotalPaddingLeft();
        int dy = origin[1] - viewport[1] + text.getTotalPaddingTop();
        int centerLine = layout.getLineForVertical(s.getHeight() / 2 - dy);
        for (int line = centerLine; line < layout.getLineCount(); line++) {
            float y = dy + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
            if (y >= s.getHeight() * .8f) break;
            if (layout.getLineWidth(line) < 32) continue;
            int start = layout.getLineStart(line), end = layout.getLineVisibleEnd(line);
            CharSequence content = text.getText();
            for (int offset = (start + end) / 2; offset + 1 < end; offset++) {
                if (!Character.isLetterOrDigit(content.charAt(offset))) continue;
                float left = layout.getPrimaryHorizontal(offset), right = layout.getPrimaryHorizontal(offset + 1);
                float x = dx + (left + right) / 2f;
                if (Math.abs(left - right) > 2f && x > s.getWidth() * .12f && x < s.getWidth() * .88f)
                    return new float[]{x / s.getWidth(), y / s.getHeight()};
            }
        }
        throw new AssertionError("no visible text line to long press");
    }

    private boolean systemBarsVisible() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
            if (insets == null) throw new AssertionError("window insets unavailable");
            return insets.isVisible(android.view.WindowInsets.Type.statusBars())
                    || insets.isVisible(android.view.WindowInsets.Type.navigationBars());
        }
        return (activity.getWindow().getDecorView().getSystemUiVisibility()
                & (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)) == 0;
    }

    private Object field(String name) throws Exception {
        Field field = ReaderActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }
    private ScrollView scroll() throws Exception { return (ScrollView) field("scroll"); }
    private boolean flag(String name) throws Exception { return (Boolean) field(name); }
    private int number(String name) throws Exception { return (Integer) field(name); }
    private static void require(boolean ok, String label) { if (!ok) throw new AssertionError(label); }
}
