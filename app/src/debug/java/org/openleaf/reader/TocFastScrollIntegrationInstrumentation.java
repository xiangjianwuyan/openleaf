package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import org.json.JSONObject;
import org.openleaf.reader.core.EinkMode;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Real TXT/String and EPUB/Integer directory adapters; API 29+ isolated QA package only. */
@android.annotation.TargetApi(29) // onStart() rejects older devices before accessing WindowInspector.
public final class TocFastScrollIntegrationInstrumentation extends Instrumentation {
    private interface Probe<T> { T run() throws Exception; }
    private final List<Activity> activities = new ArrayList<>();
    private final List<BookStore.Book> books = new ArrayList<>();
    private final List<File> files = new ArrayList<>();
    private final String token = UUID.randomUUID().toString();
    private final StringBuilder report = new StringBuilder();
    private final String[] settings = {"readerHorizontalPages", "epub_paged", "theme", "fontSize", "readerPageMotion", EinkMode.KEY};
    private SharedPreferences prefs;
    private Map<String, ?> saved;
    private BookStore store;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Throwable failure = null;
        try {
            require(Build.VERSION.SDK_INT >= 29, "WindowInspector requires API 29+");
            ReaderDeviceTestSupport.foreground(this);
            prefs = getTargetContext().getSharedPreferences("reader", 0); saved = prefs.getAll();
            require(prefs.edit().putBoolean(settings[0], false).putBoolean(settings[1], true)
                    .putInt(settings[2], 0).putInt(settings[3], 20).putInt(settings[4], 0)
                    .putBoolean(settings[5], false).commit(), "save deterministic reader settings");
            store = new BookStore(getTargetContext());
            exercise(false, 220); exercise(true, 24);
            report.append("NOT COVERED: ReaderActivity.publicationContents (MOBI/publication fixture).\n");
        } catch (Throwable error) { failure = error; }
        finally {
            try { cleanup(); } catch (Throwable error) {
                if (failure == null) failure = error; else failure.addSuppressed(error);
            }
        }
        Bundle result = new Bundle();
        result.putString("stream", report + (failure == null ? "PASS TXT + EPUB real directory checks\n"
                : "FAIL\n" + android.util.Log.getStackTraceString(failure)));
        if (failure != null) result.putString("failure", failure.toString());
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void exercise(boolean epub, int count) throws Exception {
        String format = epub ? "epub" : "txt";
        BookStore.Book book = fixture(format, count); books.add(book);
        require(prefs.edit().putBoolean("chapter_rule_override_" + book.id, true)
                .putInt("chapter_rule_mode_" + book.id, 0).commit(), "fixture chapter rule");
        Activity activity = ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(),
                epub ? EpubActivity.class : ReaderActivity.class).putExtra("bookId", book.id)
                .putExtra("title", "TOC integration " + token).putExtra("format", format));
        activities.add(activity);
        await(() -> ui(() -> ready(activity, epub)), "reader ready " + format);
        require(epub ? webState(activity).contains(title(1)) : ui(() ->
                ((TextView) field(activity, "text")).getText().toString().contains(title(1))), "first fixture chapter visible");
        ui(() -> { Method method = activity.getClass().getDeclaredMethod("contents");
            method.setAccessible(true); method.invoke(activity); return null; });
        AtomicReference<View> rootRef = new AtomicReference<>();
        await(() -> ui(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (root.isShown() && root.hasWindowFocus() && find(root, v -> v instanceof TocFastScroller) != null) {
                    rootRef.set(root); return true;
                }
            }
            return false;
        }), "real directory dialog");
        View root = rootRef.get();
        View rail = ui(() -> find(root, v -> v.getContentDescription() != null
                && v.getContentDescription().toString().startsWith("目录快速滚动")));
        ListView list = (ListView) ui(() -> find(root, v -> "章节列表".equals(v.getContentDescription())));
        EditText search = (EditText) ui(() -> find(root, v -> "目录搜索框".equals(v.getContentDescription())));
        require(rail != null && list != null && search != null, "real directory controls");
        require(ui(() -> list.getCount() == count && rail.isShown()), "fixture chapter count and rail");
        require(ui(() -> epub ? list.getAdapter().getItem(0) instanceof Integer
                : list.getAdapter().getItem(0) instanceof String), "actual adapter type " + format);
        String before = state(activity, epub);
        Rect bounds = ui(() -> visible(rail)); long down = SystemClock.uptimeMillis();
        AtomicReference<TextView> bubble = new AtomicReference<>();
        try {
            pointer(MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.top + 1, down);
            await(() -> ui(() -> preview(root, title(1)) != null), "DOWN previews actual first title");
            require(before.equals(state(activity, epub)), "DOWN preserves reader position");
            pointer(MotionEvent.ACTION_MOVE, bounds.centerX(), bounds.bottom - 1, down);
            await(() -> ui(() -> preview(root, title(count)) != null
                    && list.getLastVisiblePosition() == list.getCount() - 1), "MOVE reaches final chapter/title");
            bubble.set(ui(() -> preview(root, title(count))));
            require(before.equals(state(activity, epub)), "MOVE preserves chapter/body/offset or WebView/page/CFI");
            require(ui(() -> root.isAttachedToWindow() && root.isShown() && root.hasWindowFocus()), "drag keeps dialog open");
            screenshot(format + "-preview");
        } finally { pointer(MotionEvent.ACTION_UP, bounds.centerX(), bounds.bottom - 1, down); }
        await(() -> ui(() -> bubble.get().getVisibility() == View.GONE), "UP hides preview");
        require(before.equals(state(activity, epub)), "UP preserves reader position");
        ui(() -> { search.setText("真实目录"); return null; });
        require(ui(() -> rail.getVisibility() == View.GONE && list.getCount() == count), "search hides rail");
        ui(() -> { search.setText("NO_MATCH_" + token); return null; });
        require(ui(() -> list.getCount() == 0 && rail.getVisibility() == View.GONE
                && find(root, v -> v instanceof TextView && v.isShown()
                && ((TextView) v).getText().toString().contains("未找到匹配章节")) != null), "zero results stays usable");
        ui(() -> { search.setText(""); return null; });
        await(() -> ui(() -> rail.isShown() && list.getCount() == count), "clear restores rail");
        if (!epub) {
            tap(ui(() -> find(root, v -> v instanceof TextView && "本章提纲".contentEquals(((TextView) v).getText()))));
            require(ui(() -> rail.getVisibility() == View.GONE), "chapter outline hides rail");
            tap(ui(() -> find(root, v -> v instanceof TextView && "全书目录".contentEquals(((TextView) v).getText()))));
            await(() -> ui(() -> rail.isShown() && list.getCount() == count), "book contents restores rail");
        }
        require(before.equals(state(activity, epub)), "filter/outline never navigates");
        // Reposition with the real rail after filtering reset; only the subsequent physical row tap navigates.
        bounds = ui(() -> visible(rail)); down = SystemClock.uptimeMillis();
        try { pointer(MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.bottom - 1, down); }
        finally { pointer(MotionEvent.ACTION_UP, bounds.centerX(), bounds.bottom - 1, down); }
        await(() -> ui(() -> list.getLastVisiblePosition() == count - 1), "last row visible for tap");
        View row = ui(() -> list.getChildAt(count - 1 - list.getFirstVisiblePosition()));
        require(ui(() -> find(row, v -> v instanceof TextView && ((TextView) v).getText().toString().contains(title(count))) != null), "tap actual titled row");
        tap(row);
        await(() -> ui(() -> !root.isAttachedToWindow() && ready(activity, epub)
                && ((Integer) field(activity, "chapter")) == count - 1), "row tap closes dialog and changes chapter");
        require(epub ? webState(activity).contains(title(count)) : ui(() ->
                ((TextView) field(activity, "text")).getText().toString().contains(title(count))), "row tap loads actual final body");
        require(!before.equals(state(activity, epub)), "navigation changes real reader state");
        ui(() -> { activity.finish(); return null; }); waitForIdleSync();
        report.append("PASS ").append(format).append(": ").append(count)
                .append(" chapters, DOWN/MOVE/UP, real title, unchanged position, search/empty/restore")
                .append(epub ? ", WebView CFI, row navigation\n" : ", outline/restore, row navigation\n");
    }

    private boolean ready(Activity activity, boolean epub) throws Exception {
        if (epub) return (Boolean) field(activity, "pageReady") && !(Boolean) field(activity, "turning");
        TextView text = (TextView) field(activity, "text");
        return text != null && text.getLayout() != null && text.isShown() && !(Boolean) field(activity, "restoring");
    }
    private String state(Activity activity, boolean epub) throws Exception {
        String nativeState = ui(() -> {
            if (epub) { WebView web = (WebView) field(activity, "web");
                return field(activity, "chapter") + ":" + field(activity, "pageIndex") + ":" + web.getScrollX() + ":" + web.getScrollY(); }
            TextView text = (TextView) field(activity, "text"); View scroll = (View) field(activity, "scroll");
            int line = text.getLayout().getLineForVertical(Math.max(0, scroll.getScrollY() - text.getPaddingTop()));
            return field(activity, "chapter") + ":" + field(activity, "pendingOffset") + ":" + scroll.getScrollY()
                    + ":" + text.getLayout().getLineStart(line) + ":" + text.getText();
        });
        return nativeState + (epub ? ":" + webState(activity) : "");
    }
    private String webState(Activity activity) throws Exception {
        CountDownLatch done = new CountDownLatch(1); AtomicReference<String> value = new AtomicReference<>();
        ui(() -> { ((WebView) field(activity, "web")).evaluateJavascript("(function(){return {url:location.href,"
                + "body:document.body.innerText,x:scrollX,y:scrollY,cfi:window.__openleafReader.capture()};})()",
                result -> { value.set(result); done.countDown(); }); return null; });
        require(done.await(5, TimeUnit.SECONDS), "WebView state callback");
        JSONObject observed = new JSONObject(value.get()); JSONObject cfi = observed.getJSONObject("cfi");
        require(cfi.has("path") && cfi.has("offset") && !cfi.isNull("path"), "actual WebView CFI anchor");
        return observed.toString();
    }
    private TextView preview(View root, String title) {
        return (TextView) find(root, v -> v instanceof TextView && v.isShown()
                && ((TextView) v).getText().toString().matches("\\d+ / \\d+  .*" + title + ".*"));
    }
    private interface Match { boolean test(View view); }
    private View find(View root, Match match) {
        if (root == null) return null;
        if (match.test(root)) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View result = find(((ViewGroup) root).getChildAt(i), match); if (result != null) return result;
        }
        return null;
    }
    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }
    private <T> T ui(Probe<T> action) throws Exception {
        AtomicReference<T> value = new AtomicReference<>(); AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> { try { value.set(action.run()); } catch (Throwable caught) { error.set(caught); } });
        if (error.get() != null) throw new Exception("UI probe", error.get()); return value.get();
    }
    private void await(Probe<Boolean> probe, String message) throws Exception {
        long end = SystemClock.uptimeMillis() + 20000;
        do { if (probe.run()) return; SystemClock.sleep(50); } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("Timeout: " + message);
    }
    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private Rect visible(View view) {
        Rect rect = new Rect(); require(view != null && view.getGlobalVisibleRect(rect) && !rect.isEmpty(), "visible touch target");
        int[] origin = new int[2]; view.getRootView().getLocationOnScreen(origin);
        rect.offset(origin[0], origin[1]); // global-visible rect is in the dialog root, injection uses screen coordinates.
        return rect;
    }
    private void pointer(int action, float x, float y, long down) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }
    private void tap(View view) throws Exception {
        Rect rect = ui(() -> visible(view)); long down = SystemClock.uptimeMillis();
        pointer(MotionEvent.ACTION_DOWN, rect.centerX(), rect.centerY(), down);
        pointer(MotionEvent.ACTION_UP, rect.centerX(), rect.centerY(), down); waitForIdleSync();
    }
    private void screenshot(String name) throws Exception {
        File external = getTargetContext().getExternalFilesDir(null); require(external != null, "external files available");
        File directory = new File(external, "toc-qa");
        require(directory.isDirectory() || directory.mkdirs(), "screenshot directory");
        Bitmap image = getUiAutomation().takeScreenshot(); require(image != null, "real screenshot");
        File target = new File(directory, name + "-" + token + ".png");
        try (FileOutputStream output = new FileOutputStream(target)) {
            require(image.compress(Bitmap.CompressFormat.PNG, 100, output), "save screenshot");
        } finally { image.recycle(); }
        report.append("SCREENSHOT ").append(target.getAbsolutePath()).append('\n');
    }
    private static String title(int number) { return "第" + number + "章 真实目录山河旅途"; }
    private BookStore.Book fixture(String format, int count) throws Exception {
        File source = new File(getTargetContext().getCacheDir(), "toc-" + token + "." + format); files.add(source);
        if ("txt".equals(format)) {
            StringBuilder text = new StringBuilder();
            for (int i = 1; i <= count; i++) { text.append(title(i)).append('\n');
                for (int p = 0; p < 20; p++) text.append("正文旅途记录 ").append(token).append(" 风吹过山河，读者从这里继续前行。").append(i).append('-').append(p).append('\n'); }
            try (FileOutputStream out = new FileOutputStream(source)) { out.write(text.toString().getBytes(StandardCharsets.UTF_8)); }
        } else try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(source))) {
            byte[] mime = "application/epub+zip".getBytes(StandardCharsets.US_ASCII); CRC32 crc = new CRC32(); crc.update(mime);
            ZipEntry entry = new ZipEntry("mimetype"); entry.setMethod(ZipEntry.STORED); entry.setSize(mime.length); entry.setCrc(crc.getValue());
            zip.putNextEntry(entry); zip.write(mime); zip.closeEntry();
            put(zip, "META-INF/container.xml", "<container version='1.0' xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='OEBPS/content.opf' media-type='application/oebps-package+xml'/></rootfiles></container>");
            StringBuilder manifest = new StringBuilder(), spine = new StringBuilder();
            for (int i = 1; i <= count; i++) {
                manifest.append("<item id='c").append(i).append("' href='c").append(i).append(".xhtml' media-type='application/xhtml+xml'/>");
                spine.append("<itemref idref='c").append(i).append("'/>"); StringBuilder body = new StringBuilder();
                for (int p = 0; p < 30; p++) body.append("<p>正文旅途记录 ").append(token).append(" 山河与道路，前行与阅读。 ").append(i).append('-').append(p).append("</p>");
                put(zip, "OEBPS/c" + i + ".xhtml", "<html xmlns='http://www.w3.org/1999/xhtml'><head><title>" + title(i) + "</title></head><body><h1>" + title(i) + "</h1>" + body + "</body></html>");
            }
            put(zip, "OEBPS/content.opf", "<package xmlns='http://www.idpf.org/2007/opf' version='2.0' unique-identifier='id'><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:identifier id='id'>" + token + "</dc:identifier><dc:title>真实目录旅途</dc:title><dc:language>zh</dc:language></metadata><manifest>" + manifest + "</manifest><spine>" + spine + "</spine></package>");
        }
        File packaged = new File(getTargetContext().getCacheDir(), "toc-" + token + "-" + format + ".olbook"); files.add(packaged);
        try (FileOutputStream out = new FileOutputStream(packaged)) { TaggedBookPackage.write(out, source, "TOC " + token, format, Collections.emptyList()); }
        return store.importTagged(Uri.fromFile(packaged), null).book;
    }
    private static void put(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(name)); zip.write(text.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
    }
    private void cleanup() throws Exception {
        Exception errors = new Exception("cleanup");
        for (Activity activity : activities) try { ui(() -> { activity.finish(); return null; }); } catch (Throwable e) { errors.addSuppressed(e); }
        waitForIdleSync();
        for (BookStore.Book book : books) try { store.remove(book); } catch (Throwable e) { errors.addSuppressed(e); }
        if (prefs != null && saved != null) {
            SharedPreferences.Editor editor = prefs.edit();
            for (String key : prefs.getAll().keySet()) for (BookStore.Book book : books) if (key.endsWith("_" + book.id)) editor.remove(key);
            for (String key : settings) { Object value = saved.get(key); editor.remove(key);
                if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) editor.putInt(key, (Integer) value); }
            if (!editor.commit()) errors.addSuppressed(new AssertionError("restore prefs"));
        }
        for (File file : files) if (file.exists() && !file.delete()) errors.addSuppressed(new AssertionError("delete own fixture " + file));
        if (errors.getSuppressed().length != 0) throw errors;
    }
}
