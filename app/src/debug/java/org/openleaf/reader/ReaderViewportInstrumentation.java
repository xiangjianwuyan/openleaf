package org.openleaf.reader;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;

import org.openleaf.reader.core.EinkMode;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Real-device regression for fixed reader geometry, complete lines and the lazy more menu. */
public final class ReaderViewportInstrumentation extends Instrumentation {
    private ReaderActivity activity;
    private final StringBuilder report = new StringBuilder();
    private File captures;
    private int passed;
    private interface Query<T> { T run() throws Exception; }
    private interface Check { boolean run() throws Exception; }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        BookStore store = null;
        BookStore.Book fixture = null;
        File source = null;
        File tagged = null;
        SharedPreferences prefs = null;
        Map<String, ?> before = null;
        Throwable failure = null;
        try {
            ReaderDeviceTestSupport.foreground(this);
            Context context = getTargetContext();
            prefs = context.getSharedPreferences("reader", 0);
            before = prefs.getAll();
            store = new BookStore(context);
            source = new File(context.getCacheDir(), "viewport-regression.txt");
            StringBuilder sample = new StringBuilder("第1章 整行显示回归\n");
            for (int i = 0; i < 180; i++) sample.append("阅读回归段落").append(i)
                    .append("。山路上的雨刚停，车轮碾过湿泥，留下两道深深的车辙。每一行文字应完整显示，打开和关闭工具栏时保持原位置。\n\n");
            try (FileOutputStream output = new FileOutputStream(source)) {
                output.write(sample.toString().getBytes(StandardCharsets.UTF_8));
            }
            tagged = new File(context.getCacheDir(), "viewport-regression.olbook");
            try (FileOutputStream output = new FileOutputStream(tagged)) {
                TaggedBookPackage.write(output, source, "整行显示回归", "txt",
                        java.util.Collections.emptyList(), "");
            }
            fixture = store.importTagged(Uri.fromFile(tagged), null).book;
            captures = new File(context.getExternalFilesDir(null), "viewport-qa");
            if (!captures.isDirectory() && !captures.mkdirs()) throw new IllegalStateException("cannot create screenshot directory");
            for (boolean paged : new boolean[]{false, true}) {
                for (int size : new int[]{14, 20, 32, 40}) {
                    prefs.edit().putBoolean("readerHorizontalPages", paged).putInt("fontSize", size)
                            .putInt("theme", 0).putInt("readerPageMotion", 0).putBoolean(org.openleaf.reader.core.EinkMode.KEY, false)
                            .remove("readerSmallStatus").remove("chapter_" + fixture.id).remove("offset_" + fixture.id)
                            .remove("bottom_" + fixture.id).remove("anchor_" + fixture.id).apply();
                    final BookStore.Book book = fixture;
                    activity = (ReaderActivity) ReaderDeviceTestSupport.start(this, new Intent(context, ReaderActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("bookId", book.id)
                            .putExtra("title", book.title).putExtra("format", "txt"));
                    await("reader ready", () -> activity.hasWindowFocus() && body() != null && !flag("restoring")
                            && body().getLayout() != null && body().getText().toString().contains("阅读回归段落"));
                    ui(() -> {
                        if (paged) call("turnPage", new Class<?>[]{int.class}, 1);
                        else scroll().scrollTo(0, 237);
                        return null;
                    });
                    settle();
                    Snapshot original = ui(this::snapshot);
                    for (int toggle = 0; toggle < 4; toggle++) {
                        ui(() -> { call("toggleFullscreen", new Class<?>[0]); return null; });
                        settle();
                        Snapshot after = ui(this::snapshot);
                        require(original.same(after), "geometry moved: " + original + " -> " + after
                                + " paged=" + paged + " font=" + size);
                        require(ui(() -> !flag("restoring")), "fullscreen started text restoration");
                    }
                    ok("fixed viewport, text layout, scroll offset and page at " + size + "sp " + (paged ? "paged" : "scroll"));
                    if (size == 14 && !paged) {
                        Snapshot beforeTap = ui(this::snapshot);
                        Field online = ReaderActivity.class.getDeclaredField("onlineBook");
                        online.setAccessible(true);
                        online.setBoolean(activity, true);
                        ui(() -> { call("onReaderTap", new Class<?>[]{float.class, float.class}, .5f, .5f); return null; });
                        settle();
                        require(ui(() -> flag("fullscreen")), "scroll-mode center tap cannot uncover overlay for non-local text");
                        require(beforeTap.same(ui(this::snapshot)), "non-local center tap changed text geometry");
                        ui(() -> { call("toggleFullscreen", new Class<?>[0]); return null; });
                        settle();
                        online.setBoolean(activity, false);
                        ok("non-local text center tap reveals and restores chrome without reflow");
                    }
                    ui(() -> { call("toggleFullscreen", new Class<?>[0]); return null; });
                    settle();
                    require(ui(() -> flag("fullscreen")), "fullscreen did not enter after geometry loop");
                    require(ui(() -> ((TextView) field("miniStatus")).getVisibility() == View.VISIBLE
                                    && ((TextView) field("miniStatus")).getText().toString().matches(".*\\d+%.*\\d{1,2}:\\d{2}.*")
                                    && ((TextView) field("chapterLabel")).getText().length() > 0),
                            "fullscreen lacks progress, clock or chapter");
                    checkCompleteLines(paged);
                    if (size == 20) capture((paged ? "txt-paged" : "txt-scroll") + "-fullscreen.png");
                    ui(() -> { call("toggleFullscreen", new Class<?>[0]); return null; });
                    settle();
                    if (size == 20 && !paged) checkMoreMenu();
                    final SharedPreferences statusPrefs = prefs;
                    ui(() -> {
                        int height = scroll().getHeight();
                        statusPrefs.edit().putBoolean("readerSmallStatus", false).apply();
                        call("updateMiniStatus", new Class<?>[0]);
                        require(scroll().getHeight() == height, "status preference remeasured text");
                        return null;
                    });
                    closeReader();
                }
            }
        } catch (Throwable error) {
            failure = error;
            report.append("FAIL ").append(android.util.Log.getStackTraceString(error)).append('\n');
        } finally {
            try { closeReader(); } catch (Throwable error) { if (failure == null) failure = error; }
            if (store != null && fixture != null) try { store.remove(fixture); } catch (Exception ignored) { }
            if (source != null) source.delete();
            if (tagged != null) tagged.delete();
            if (prefs != null && before != null) restore(prefs, before);
        }
        result.putInt("passed", passed);
        result.putString("stream", "\n" + (failure == null ? "PASS" : "FAIL") + ": " + passed + " reader viewport checks\n" + report);
        finish(failure == null ? -1 : 0, result);
    }

    private void checkMoreMenu() throws Exception {
        require(ui(() -> countDescription(activity.getWindow().getDecorView(), "更多阅读操作")) == 1,
                "expected exactly one more entry");
        List<Long> timings = new ArrayList<>();
        for (int repeat = 0; repeat < 3; repeat++) {
            long duration = ui(() -> {
                long start = SystemClock.uptimeMillis();
                call("openMoreMenu", new Class<?>[0]);
                return SystemClock.uptimeMillis() - start;
            });
            timings.add(duration);
            settle();
            AlertDialog dialog = ui(() -> (AlertDialog) field("readerOptionsDialog"));
            require(dialog != null && dialog.isShowing(), "more menu did not open");
            ui(() -> {
                call("openMoreMenu", new Class<?>[0]);
                require(field("readerOptionsDialog") == dialog, "rapid tap opened duplicate dialogs");
                ListView list = findList(dialog.getWindow().getDecorView());
                require(list != null && list.getCount() > 12 && !list.getAdapter().isEnabled(0), "grouped lazy tools missing");
                return null;
            });
            if (repeat == 0) capture("txt-more-menu.png");
            ui(() -> { dialog.dismiss(); return null; });
            await("reader focused", () -> activity.hasWindowFocus());
            if (repeat == 0) {
                // 当前底栏使用 Readest 内联字号滑块；旧版“排版设置”弹窗和加减按钮已退出主路径。
                ui(() -> {
                    View entry = findByDescription(activity.getWindow().getDecorView(), "排版与字号");
                    require(entry != null && entry.performClick(), "typography tab missing");
                    return null;
                });
                await("inline typography panel opens", () -> {
                    ReadestReaderChrome chrome = (ReadestReaderChrome) field("readestChrome");
                    return chrome.isPanelOpen() && findInWindows("字号调节滑块") != null;
                });
                ui(() -> {
                    View entry = findByDescription(activity.getWindow().getDecorView(), "排版与字号");
                    require(entry != null && entry.performClick(), "typography tab did not close panel");
                    return null;
                });
                await("inline typography panel closes", () ->
                        !((ReadestReaderChrome) field("readestChrome")).isPanelOpen());
            }
        }
        java.util.Collections.sort(timings);
        report.append("MORE_OPEN_MS ").append(timings).append('\n');
        require(timings.get(1) < 400, "more menu blocks UI for " + timings.get(1) + "ms");
        ok("one more entry, repeated-open guard, grouped headings, live font adjustment, measured open cost");
    }

    private void checkCompleteLines(boolean paged) throws Exception {
        final int[] frame = ui(() -> {
            ReaderPagingScroll viewport = scroll();
            TextView body = body();
            Layout layout = body.getLayout();
            int[] location = new int[2];
            body.getLocationOnScreen(location);
            int[] viewportLocation = new int[2];
            viewport.getLocationOnScreen(viewportLocation);
            int origin = location[1] - viewportLocation[1] + body.getTotalPaddingTop();
            int bottom;
            if (paged) {
                Field field = ReaderPagingScroll.class.getDeclaredField("pageBottom");
                field.setAccessible(true);
                bottom = field.getInt(viewport);
            } else bottom = viewport.completeLineBottom();
            boolean lineBoundary = false;
            for (int line = 0; line < layout.getLineCount(); line++) {
                if (Math.abs(origin + layout.getLineBottom(line) - bottom) <= 1
                        || Math.abs(origin + layout.getLineTop(line) - bottom) <= 1) lineBoundary = true;
            }
            require(lineBoundary && bottom <= viewport.getHeight(), "bottom is not a full text line: " + bottom);
            return new int[]{viewportLocation[0], viewportLocation[1], viewport.getWidth(), viewport.getHeight(),
                    bottom, number("paperColor"), body.getPaddingLeft(), body.getPaddingRight()};
        });
        // Sample the real displayed frame; calling View.draw directly omits the renderer's scroll transform.
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        require(bitmap != null, "screen capture unavailable for whole-line check");
        int compared = 0;
        try {
            int left = frame[0] + Math.max(12, frame[6]);
            int right = frame[0] + frame[2] - Math.max(12, frame[7]);
            int limit = Math.min(bitmap.getHeight() - 2, frame[1] + frame[3] - 2);
            for (int y = frame[1] + frame[4] + 2; y < limit; y++) {
                for (int x = left; x < right; x += 2) {
                    int color = bitmap.getPixel(x, y);
                    // 真机纸色背景会带设备纹理与截图抖动；只把明显偏离纸色的像素视为正文墨迹。
                    if (paperColorDistance(color, frame[5]) > 64) {
                        try (FileOutputStream output = new FileOutputStream(new File(captures, "line-boundary-failure.png"))) {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
                        }
                        throw new AssertionError("partial glyph below complete line at " + x + "," + y
                                + " boundary=" + frame[4] + " color=" + Integer.toHexString(color));
                    }
                    compared++;
                }
            }
        } finally { bitmap.recycle(); }
        report.append("BOTTOM boundary=").append(frame[4]).append(" viewport=").append(frame[3])
                .append(" blankPixels=").append(compared).append('\n');
        ok("full-line boundary and no glyph pixels below it");
    }

    private static int paperColorDistance(int actual, int paper) {
        return Math.max(Math.abs(android.graphics.Color.red(actual) - android.graphics.Color.red(paper)),
                Math.max(Math.abs(android.graphics.Color.green(actual) - android.graphics.Color.green(paper)),
                        Math.abs(android.graphics.Color.blue(actual) - android.graphics.Color.blue(paper))));
    }

    private Snapshot snapshot() throws Exception {
        ReaderPagingScroll viewport = scroll();
        int[] screen = new int[2]; viewport.getLocationOnScreen(screen);
        return new Snapshot(screen[0], screen[1], viewport.getWidth(), viewport.getHeight(), viewport.getScrollY(),
                number("pageIndex"), body().getLayout());
    }
    private static final class Snapshot {
        final int x, y, width, height, scroll, page;
        final Layout layout;
        Snapshot(int x, int y, int width, int height, int scroll, int page, Layout layout) {
            this.x=x;this.y=y;this.width=width;this.height=height;this.scroll=scroll;this.page=page;this.layout=layout;
        }
        boolean same(Snapshot other) { return x==other.x && y==other.y && width==other.width && height==other.height
                && scroll==other.scroll && page==other.page && layout==other.layout; }
        @Override public String toString() { return x+","+y+" "+width+"x"+height+" scroll="+scroll+" page="+page+" layout="+System.identityHashCode(layout); }
    }
    private void capture(String name) throws Exception {
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "screenshot unavailable");
        try (FileOutputStream output = new FileOutputStream(new File(captures, name))) {
            require(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output), "screenshot encode failed");
        } finally { screenshot.recycle(); }
    }
    private static int countDescription(View view, String description) {
        int found = description.equals(String.valueOf(view.getContentDescription())) && view.isClickable() ? 1 : 0;
        if (view instanceof ViewGroup) for (int i=0;i<((ViewGroup)view).getChildCount();i++)
            found += countDescription(((ViewGroup)view).getChildAt(i), description);
        return found;
    }
    private static ListView findList(View view) {
        if (view instanceof ListView) return (ListView)view;
        if (view instanceof ViewGroup) for (int i=0;i<((ViewGroup)view).getChildCount();i++) {
            ListView found=findList(((ViewGroup)view).getChildAt(i)); if(found!=null)return found;
        }
        return null;
    }
    private static View findByDescription(View view, String description) {
        if (description.equals(String.valueOf(view.getContentDescription()))
                && view.isShown() && view.isEnabled() && view.isClickable()) return view;
        if (view instanceof ViewGroup) for (int i=0;i<((ViewGroup)view).getChildCount();i++) {
            View match=findByDescription(((ViewGroup)view).getChildAt(i), description); if(match!=null)return match;
        }
        return null;
    }
    /** 面板是独立窗口，只能从 WindowManagerGlobal 的全部根视图里找。 */
    private static List<View> windowRoots() throws Exception {
        List<View> roots = new ArrayList<>();
        Class<?> global = Class.forName("android.view.WindowManagerGlobal");
        Method getInstance = global.getDeclaredMethod("getInstance");
        getInstance.setAccessible(true);
        Field views = global.getDeclaredField("mViews");
        views.setAccessible(true);
        Object value = views.get(getInstance.invoke(null));
        if (value instanceof List) for (Object root : (List<?>) value) if (root instanceof View) roots.add((View) root);
        return roots;
    }
    private View findInWindows(String description) throws Exception {
        for (View root : windowRoots()) { View match = findByDescription(root, description); if (match != null) return match; }
        return null;
    }
    private void ok(String label) { passed++; report.append("PASS ").append(label).append('\n');
        Bundle update=new Bundle();update.putString("stream", "PASS "+label+"\n");sendStatus(0,update); }
    private Object field(String name) throws Exception { Field f=ReaderActivity.class.getDeclaredField(name);f.setAccessible(true);return f.get(activity); }
    private int number(String name) throws Exception { return (Integer)field(name); }
    private boolean flag(String name) throws Exception { return (Boolean)field(name); }
    private TextView body() throws Exception { return (TextView)field("text"); }
    private ReaderPagingScroll scroll() throws Exception { return (ReaderPagingScroll)field("scroll"); }
    private Object call(String name,Class<?>[] types,Object... args) throws Exception {
        Method m=ReaderActivity.class.getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(activity,args);
    }
    private <T> T ui(Query<T> query) throws Exception {
        AtomicReference<T> value=new AtomicReference<>();AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try{value.set(query.run());}catch(Throwable e){error.set(e);}});
        if(error.get()!=null)throw new Exception("UI query failed",error.get());return value.get();
    }
    private void await(String label,Check check) throws Exception {
        long end=SystemClock.uptimeMillis()+15000;do{if(ui(check::run))return;SystemClock.sleep(60);}while(SystemClock.uptimeMillis()<end);
        throw new AssertionError("timeout: "+label);
    }
    private void settle() { waitForIdleSync();SystemClock.sleep(350);waitForIdleSync(); }
    private void closeReader() throws Exception { if(activity!=null){ui(()->{activity.finish();return null;});settle();activity=null;} }
    private static void require(boolean condition,String message) { if(!condition)throw new AssertionError(message); }
    @SuppressWarnings("unchecked") private static void restore(SharedPreferences prefs,Map<String,?> values) {
        SharedPreferences.Editor edit=prefs.edit().clear();
        for(Map.Entry<String,?> entry:values.entrySet()) { String key=entry.getKey();Object value=entry.getValue();
            if(value instanceof String)edit.putString(key,(String)value);else if(value instanceof Integer)edit.putInt(key,(Integer)value);
            else if(value instanceof Boolean)edit.putBoolean(key,(Boolean)value);else if(value instanceof Long)edit.putLong(key,(Long)value);
            else if(value instanceof Float)edit.putFloat(key,(Float)value);else if(value instanceof java.util.Set)edit.putStringSet(key,(java.util.Set<String>)value);
        }edit.commit();
    }
}
