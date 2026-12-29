package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Current-commit native checks for reader chrome interactions. */
public final class ReaderChromeInteractionInstrumentation extends Instrumentation {
    private ReaderActivity activity;
    private final StringBuilder report = new StringBuilder();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "\nPASS reader chrome interactions\n" + report);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL reader chrome interactions\n" + report
                    + android.util.Log.getStackTraceString(error));
            finish(1, result);
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        require(BuildConfig.DEBUG && context.getPackageName().endsWith(".localreaderqa"),
                "requires isolated QA application");
        ReaderDeviceTestSupport.foreground(this);
        SharedPreferences prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        boolean hadPages = prefs.contains("readerHorizontalPages");
        boolean oldPages = prefs.getBoolean("readerHorizontalPages", false);
        boolean hadImmersive = prefs.contains("immersive");
        boolean oldImmersive = prefs.getBoolean("immersive", false);
        File txt = File.createTempFile("chrome-interaction", ".txt", context.getCacheDir());
        File tagged = File.createTempFile("chrome-interaction", ".olbook", context.getCacheDir());
        BookStore.Book fixture = null;
        try {
            String marker = "ChromeQA-" + UUID.randomUUID();
            String line = "用于阅读器原生交互验收的正文，确保滚动视口有足够内容。\n\n";
            StringBuilder body = new StringBuilder("第一章 开始\n").append(marker).append('\n');
            for (int i = 0; i < 180; i++) body.append(line);
            body.append("\n第二章 结束\n");
            for (int i = 0; i < 180; i++) body.append(line);
            try (FileOutputStream out = new FileOutputStream(txt)) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            try (FileOutputStream out = new FileOutputStream(tagged)) {
                TaggedBookPackage.write(out, txt, "Chrome QA", "txt", Collections.emptyList(), "");
            }
            BookStore store = new BookStore(context);
            fixture = store.importTagged(Uri.fromFile(tagged), null).book;
            prefs.edit().putBoolean("readerHorizontalPages", false).putBoolean("immersive", true)
                    .remove("chapter_" + fixture.id).remove("offset_" + fixture.id)
                    .remove("bottom_" + fixture.id).remove("lineFraction_" + fixture.id)
                    .remove("anchor_" + fixture.id).commit();

            activity = (ReaderActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(context, ReaderActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putExtra("bookId", fixture.id).putExtra("title", fixture.title)
                            .putExtra("format", "txt"));
            await("reader ready", () -> activity.hasWindowFocus()
                    && scroll() != null && scroll().getHeight() > 0
                    && !flag("restoring") && bodyText().contains(marker));
            SystemClock.sleep(500);

            // Open the real inline progress panel, then tap the body center ten times.
            ui(() -> {
                ReadestReaderChrome chrome = (ReadestReaderChrome) field("readestChrome");
                chrome.toggleInlineTab(ReadestReaderChrome.TAB_PROGRESS);
                return null;
            });
            await("progress panel open",
                    () -> ((ReadestReaderChrome) field("readestChrome")).isPanelOpen());
            report.append("panel bounds ").append(ui(this::panelBounds)).append('\n');
            for (int i = 0; i < 10; i++) {
                invokeReaderTap(.50f, .50f);
                await("panel collapses on center tap " + (i + 1),
                        () -> !((ReadestReaderChrome) field("readestChrome")).isPanelOpen());
                require(!ui(() -> flag("fullscreen")), "panel center tap entered fullscreen at run " + (i + 1));
                ui(() -> {
                    ((ReadestReaderChrome) field("readestChrome"))
                            .toggleInlineTab(ReadestReaderChrome.TAB_PROGRESS);
                    return null;
                });
                await("progress panel reopens " + (i + 1),
                        () -> ((ReadestReaderChrome) field("readestChrome")).isPanelOpen());
            }
            report.append("PASS panel-open center tap collapses inline panel without fullscreen (10/10)\n");

            // A downward scroll hides chrome in immersive mode; waiting 1.6s must not restore it.
            ui(() -> {
                if (((ReadestReaderChrome) field("readestChrome")).isPanelOpen()) {
                    ((ReadestReaderChrome) field("readestChrome")).collapsePanel();
                }
                if (!flag("chromeVisible")) invokeSetChromeVisible(true);
                return null;
            });
            swipe(.50f, .82f, .50f, .22f, 420);
            await("immersive scroll hides chrome", () -> !flag("chromeVisible"));
            SystemClock.sleep(1600);
            require(!ui(() -> flag("chromeVisible")),
                    "immersive chrome reappeared after 1.6s without restore gesture");
            tapScroll(.50f, .50f);
            await("center tap restores hidden chrome", () -> flag("chromeVisible"));
            report.append("PASS immersive hide remains stable for 1.6s and center tap restores chrome\n");
        } finally {
            closeReader();
            SharedPreferences.Editor edit = prefs.edit();
            if (hadPages) edit.putBoolean("readerHorizontalPages", oldPages);
            else edit.remove("readerHorizontalPages");
            if (hadImmersive) edit.putBoolean("immersive", oldImmersive);
            else edit.remove("immersive");
            edit.commit();
            if (fixture != null) {
                IdeaStore ideas = new IdeaStore(context);
                for (IdeaStore.Idea idea : ideas.forBook(fixture.id)) ideas.delete(idea.id);
                new BookStore(context).remove(fixture);
            }
            txt.delete();
            tagged.delete();
        }
    }

    private String bodyText() throws Exception {
        Object value = field("text");
        return value instanceof android.widget.TextView
                ? String.valueOf(((android.widget.TextView) value).getText()) : "";
    }

    private String panelBounds() throws Exception {
        ReadestReaderChrome chrome = (ReadestReaderChrome) field("readestChrome");
        Field panelField = ReadestReaderChrome.class.getDeclaredField("panelSlot");
        panelField.setAccessible(true);
        View panel = (View) panelField.get(chrome);
        int[] xy = new int[2];
        panel.getLocationOnScreen(xy);
        return xy[0] + "," + xy[1] + " " + panel.getWidth() + "x" + panel.getHeight()
                + " scroll=" + scroll().getWidth() + "x" + scroll().getHeight();
    }

    private ScrollView scroll() throws Exception { return (ScrollView) field("scroll"); }

    private void tapScroll(float x, float y) throws Exception {
        int[] box = scrollBox();
        long start = SystemClock.uptimeMillis();
        send(box, start, MotionEvent.ACTION_DOWN, x, y);
        SystemClock.sleep(45);
        send(box, start, MotionEvent.ACTION_UP, x, y);
    }

    private void swipe(float x1, float y1, float x2, float y2, int duration) throws Exception {
        int[] box = scrollBox();
        long start = SystemClock.uptimeMillis();
        send(box, start, MotionEvent.ACTION_DOWN, x1, y1);
        for (int step = 1; step <= 8; step++) {
            long at = start + duration * step / 8L;
            long wait = at - SystemClock.uptimeMillis();
            if (wait > 0) SystemClock.sleep(wait);
            send(box, start, MotionEvent.ACTION_MOVE,
                    x1 + (x2 - x1) * step / 8f, y1 + (y2 - y1) * step / 8f);
        }
        send(box, start, MotionEvent.ACTION_UP, x2, y2);
    }

    private int[] scrollBox() throws Exception {
        return ui(() -> {
            ScrollView view = scroll();
            int[] xy = new int[2];
            view.getLocationOnScreen(xy);
            return new int[]{xy[0], xy[1], view.getWidth(), view.getHeight()};
        });
    }

    private void send(int[] box, long start, int action, float x, float y) {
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

    private void invokeSetChromeVisible(boolean visible) throws Exception {
        java.lang.reflect.Method method = ReaderActivity.class
                .getDeclaredMethod("setChromeVisible", boolean.class);
        method.setAccessible(true);
        method.invoke(activity, visible);
    }

    private void invokeReaderTap(float x, float y) throws Exception {
        java.lang.reflect.Method method = ReaderActivity.class
                .getDeclaredMethod("onReaderTap", float.class, float.class);
        method.setAccessible(true);
        ui(() -> {
            method.invoke(activity, x, y);
            return null;
        });
    }

    private Object field(String name) throws Exception {
        Field field = ReaderActivity.class.getDeclaredField(name);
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
        long until = SystemClock.uptimeMillis() + 8000;
        do {
            if (ui(condition)) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(label);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
