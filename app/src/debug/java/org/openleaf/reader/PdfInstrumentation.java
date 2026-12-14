package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import org.openleaf.reader.core.PageCrop;
import org.openleaf.reader.core.PdfViewOptions;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PDF 渲染侧设备回归：合成一份真的单页 PDF（现有 .pdf 夹具只是占位文本，PdfRenderer 打不开），
 * 在设备上真渲染一页，验证白边检测与 PdfActivity 能正常打开，而不是只测纯逻辑。
 */
public final class PdfInstrumentation extends Instrumentation {
    private final StringBuilder report = new StringBuilder();
    private int passed;
    private String testBookId;
    private File fixture;
    private Boolean einkBefore, nightBefore, fitBefore;
    private boolean readerPrefsPrepared;

    private interface Check { void run() throws Exception; }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ReaderDeviceTestSupport.foreground(this);
            check("synthetic one-page PDF renders on device", this::rendersPage);
            check("crop finds the drawn rectangle on a real rendered page", this::cropsRealPage);
            check("zoom levels and invert matrix stay bounded", this::viewOptions);
            check("PDF bookmarks persist, jump and delete", this::bookmarks);
            check("PDF text search jumps to matching page or explains OS requirement", this::search);
            if (android.os.Build.VERSION.SDK_INT >= 35
                    && "org.openleaf.reader.localreaderqa".equals(getTargetContext().getPackageName())) {
                check("W15 system text, coordinates and raster boundary", () -> record(PdfCapabilityProbe.run(getTargetContext())));
            } else {
                record("W15 capability probe not run (requires API 35+ and isolated QA)");
            }
            result.putString("stream", "\nPASS: " + passed + " pdf rendering checks\n" + report);
            result.putInt("passed", passed);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL after " + passed + " checks\n" + report
                    + android.util.Log.getStackTraceString(error));
            result.putString("failure", error.toString());
            finish(1, result);
        } finally {
            cleanup();
        }
    }

    private File pdfFixture() throws Exception {
        if (fixture != null) return fixture;
        File dir = new File(getTargetContext().getCacheDir(), "pdf-render-check");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("cannot create PDF fixture dir");
        fixture = new File(dir, "crop-check.pdf");
        java.nio.file.Files.write(fixture.toPath(), minimalPdf());
        return fixture;
    }

    /** 一页 300×400 的白底 PDF，中间画一个黑色矩形，方便验证白边检测。 */
    static byte[] minimalPdf() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        append(out, "%PDF-1.4\n");
        offsets.add(out.size());
        append(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        offsets.add(out.size());
        append(out, "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
        offsets.add(out.size());
        append(out, "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] "
                + "/Resources << >> /Contents 4 0 R >>\nendobj\n");
        String content = "q 1 0 0 rg 60 60 180 280 re f Q\n";
        offsets.add(out.size());
        append(out, "4 0 obj\n<< /Length " + content.length() + " >>\nstream\n"
                + content + "endstream\nendobj\n");
        int xref = out.size();
        append(out, "xref\n0 5\n0000000000 65535 f \n");
        for (int offset : offsets) {
            append(out, String.format(Locale.ROOT, "%010d 00000 n \n", offset));
        }
        append(out, "trailer\n<< /Size 5 /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static void append(ByteArrayOutputStream out, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        out.write(bytes, 0, bytes.length);
    }

    private void rendersPage() throws Exception {
        File file = pdfFixture();
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(fd)) {
            eq(1, renderer.getPageCount(), "合成 PDF 应只有一页");
            try (PdfRenderer.Page page = renderer.openPage(0)) {
                Bitmap bitmap = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(0xFFFFFFFF);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                require(!bitmap.isRecycled() && bitmap.getWidth() > 0, "页面位图无效");
                record(bitmap.getWidth() + "x" + bitmap.getHeight());
                bitmap.recycle();
            }
        }
    }

    private void cropsRealPage() throws Exception {
        File file = pdfFixture();
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(fd);
             PdfRenderer.Page page = renderer.openPage(0)) {
            Bitmap bitmap = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0xFFFFFFFF);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            final int w = bitmap.getWidth(), h = bitmap.getHeight();
            PageCrop.Bounds raw = PageCrop.contentBounds(w, h, (x, y) -> bitmap.getPixel(x, y));
            PageCrop.Bounds box = raw.expanded(4, w, h);
            require(PageCrop.worthCropping(box, w, h, 0.08f), "合成页四周有大块白边，应判定值得裁");
            require(box.width() < w && box.height() < h, "裁剪框必须比整页小");
            bitmap.recycle();
            record("crop=" + box.width() + "x" + box.height() + " from " + w + "x" + h);
        }
    }

    private void viewOptions() {
        require(PdfViewOptions.ZOOM_LEVELS[0] == 1f, "最小档应为 1×");
        eq(3, PdfViewOptions.clampIndex(99), "档位应被夹住");
        eq(3, PdfViewOptions.zoomByGesture(0, 3.1f), "大比例手势应到最大档");
        float[] matrix = PdfViewOptions.invertedColorMatrix();
        eq(20, matrix.length, "反色矩阵长度");
        record("levels=" + PdfViewOptions.ZOOM_LEVELS.length);
    }

    private PdfActivity activeReader;

    private void opensActivity() throws Exception {
        Context ctx = getTargetContext();
        File pack = new File(ctx.getCacheDir(), "pdf-render-check/book.olbook");
        File multi = new File(pack.getParentFile(), "three-pages.pdf");
        PdfDocument document = new PdfDocument();
        try (FileOutputStream out = new FileOutputStream(multi)) {
            android.graphics.Paint ink = new android.graphics.Paint();
            ink.setTextSize(32);
            String fixtureToken = java.util.UUID.randomUUID().toString();
            for (int i = 1; i <= 3; i++) {
                PdfDocument.Page page = document.startPage(new PdfDocument.PageInfo.Builder(300, 400, i).create());
                page.getCanvas().drawText("Page " + i, 40, 80, ink);
                page.getCanvas().drawText(fixtureToken, 40, 140, ink);
                document.finishPage(page);
            }
            document.writeTo(out);
        } finally {
            document.close();
        }
        try (FileOutputStream out = new FileOutputStream(pack)) {
            TaggedBookPackage.write(out, multi, "PDF渲染测试", "pdf", java.util.Collections.emptyList());
        } finally {
            multi.delete();
        }
        BookStore store = new BookStore(ctx);
        BookStore.ImportResult imported = store.importTagged(Uri.fromFile(pack), null);
        require(imported != null && imported.book != null, "PDF 书包导入失败");
        testBookId = imported.book.id;
        android.content.SharedPreferences prefs = ctx.getSharedPreferences("reader", 0);
        einkBefore = prefs.contains("readerEinkMode") ? prefs.getBoolean("readerEinkMode", false) : null;
        nightBefore = prefs.contains("pdf_night") ? prefs.getBoolean("pdf_night", false) : null;
        readerPrefsPrepared = true;
        fitBefore = prefs.contains("pdf_fit_page") ? prefs.getBoolean("pdf_fit_page", false) : null;
        require(prefs.edit().putBoolean("readerEinkMode", false).putBoolean("pdf_night", false)
                        .putBoolean("pdf_fit_page", false).commit(),
                "无法初始化 PDF 测试偏好");
        Activity opened = ReaderDeviceTestSupport.start(this, new Intent(ctx, PdfActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("bookId", testBookId)
                .putExtra("title", "PDF渲染测试"));
        long deadline = System.currentTimeMillis() + 15_000L;
        int count = 0;
        while (System.currentTimeMillis() < deadline && count <= 0) {
            count = ctx.getSharedPreferences("reader", 0).getInt("pdf_count_" + testBookId, 0);
            if (count > 0) break;
            try { Thread.sleep(200L); } catch (InterruptedException interrupted) { break; }
        }
        require(count > 0, "PdfActivity 没有成功渲染并记录页数");
        record("pageCount=" + count);
        activeReader = (PdfActivity) opened;
        final PdfActivity reader = activeReader;
        java.lang.reflect.Field einkField = PdfActivity.class.getDeclaredField("einkMode");
        einkField.setAccessible(true);
        waitForIdleSync();
        java.lang.reflect.Field imageField = PdfActivity.class.getDeclaredField("imageView");
        imageField.setAccessible(true);
        android.widget.ImageView image = (android.widget.ImageView) imageField.get(reader);
        require(image != null && image.getColorFilter() == null, "墨水屏关闭时不应有颜色滤镜");
        long deadline2 = System.currentTimeMillis() + 8_000L;
        while (System.currentTimeMillis() < deadline2 && !(boolean) einkField.get(reader)) {
            // 用真实 View 层级点击比无障碍节点可靠：调试包内按钮有时没有被 UIA 暴露为可点击。
            final boolean[] clicked = new boolean[1];
            runOnMainSync(() -> {
                android.view.View target = findViewByText(reader.getWindow().getDecorView(), "墨水屏：关");
                if (target != null && target.performClick()) clicked[0] = true;
            });
            if (clicked[0]) break;
            try { Thread.sleep(200L); } catch (InterruptedException interrupted) { break; }
        }
        require((boolean) einkField.get(reader), "墨水屏按钮没有切换 PdfActivity 状态");
        waitForIdleSync();
        SystemClock.sleep(300L);
        android.widget.ImageView filtered = (android.widget.ImageView) imageField.get(reader);
        require(filtered.getColorFilter() != null, "墨水屏开启后应给页面加灰度滤镜");
        require(ctx.getSharedPreferences("reader", 0).getBoolean("readerEinkMode", false), "墨水屏开关未持久化");
        record("eink=true filter=" + filtered.getColorFilter());
        long layoutDeadline = SystemClock.uptimeMillis() + 8_000L;
        while (filtered.getDrawable() == null && SystemClock.uptimeMillis() < layoutDeadline) SystemClock.sleep(100);
        require(filtered.getDrawable() != null, "整页适配测试缺少页面位图");
        runOnMainSync(() -> {
            android.view.View layout = findViewByText(reader.getWindow().getDecorView(), "宽度／缩放");
            require(layout != null, "缺少整页适配按钮");
            int width = filtered.getLayoutParams().width, height = filtered.getLayoutParams().height;
            android.widget.ScrollView viewport = (android.widget.ScrollView) filtered.getParent().getParent();
            require(layout.performClick(), "整页适配按钮不可操作");
            require(prefs.getBoolean("pdf_fit_page", false) && filtered.getLayoutParams().width <= viewport.getWidth()
                    && filtered.getLayoutParams().height <= viewport.getHeight(), "整页未适配双轴视口");
            require(layout.performClick(), "无法切回原缩放档");
            require(!prefs.getBoolean("pdf_fit_page", true) && filtered.getLayoutParams().width == width
                    && filtered.getLayoutParams().height == height, "未恢复旧缩放尺寸");
        });
        record("fit page bounded by viewport and original zoom restored");
    }

    private void bookmarks() throws Exception {
        opensActivity();
        waitForPage(0);
        clickReader("下一页");
        waitForPage(1);
        openBookmarks(2);
        clickDialog("bookmarksDialog", android.app.AlertDialog.BUTTON_POSITIVE, "添加当前页");
        android.content.SharedPreferences prefs = getTargetContext().getSharedPreferences("reader", 0);
        String key = PdfActivity.BOOKMARK_PREFIX + testBookId;
        require("[1]".equals(prefs.getString(key, "")), "第 2 页书签未保存");
        clickDialog("bookmarksDialog", android.app.AlertDialog.BUTTON_NEGATIVE, "关闭");
        clickReader("下一页");
        waitForPage(2);
        runOnMainSync(activeReader::finish);
        waitForIdleSync();
        activeReader = (PdfActivity) ReaderDeviceTestSupport.start(this,
                new Intent(getTargetContext(), PdfActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("bookId", testBookId).putExtra("title", "PDF渲染测试"));
        waitForPage(2);
        openBookmarks(3);
        clickBookmarkRow();
        clickDialog("bookmarksDialog", android.app.AlertDialog.BUTTON_POSITIVE, "跳转");
        waitForPage(1);
        openBookmarks(2);
        runOnMainSync(() -> require(dialog("bookmarksDialog").getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .getVisibility() != android.view.View.VISIBLE, "同一页不可重复添加书签"));
        clickBookmarkRow();
        clickDialog("bookmarksDialog", android.app.AlertDialog.BUTTON_NEUTRAL, "删除书签");
        require(!prefs.contains(key), "最后一条书签未删除");
        clickDialog("bookmarksDialog", android.app.AlertDialog.BUTTON_NEGATIVE, "关闭");
        waitForPage(1);
        runOnMainSync(activeReader::finish);
        waitForIdleSync();
        record("rendered page 2 bookmarked, reopened on page 3, jumped to page 2, removed");
    }

    private void search() throws Exception {
        activeReader = (PdfActivity) ReaderDeviceTestSupport.start(this,
                new Intent(getTargetContext(), PdfActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("bookId", testBookId).putExtra("title", "PDF渲染测试"));
        waitForPage(1);
        openSearch(2);
        if (android.os.Build.VERSION.SDK_INT < 35) {
            awaitSearchMessage("PDF 文字查找需要 Android 15 或更新版本。当前版本仍可按页码或书签跳转。");
            clickDialog("searchDialog", android.app.AlertDialog.BUTTON_POSITIVE, "关闭");
            waitForPage(1);
            return;
        }
        submitSearch("unmatched-qax-zxy");
        awaitSearchMessage("未找到关键词。扫描件可能没有可搜索的文字层。");
        clickDialog("searchDialog", android.app.AlertDialog.BUTTON_NEGATIVE, "关闭");
        waitForPage(1);
        openSearch(2);
        submitSearch("Page 3");
        awaitSearchState(null);
        runOnMainSync(() -> {
            android.widget.ListView list = dialog("searchDialog").getListView();
            require(list.getCount() == 1 && "第 3 页".equals(list.getAdapter().getItem(0)), "命中页不正确");
            require(list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0)), "无法点击命中页");
        });
        waitForPage(2);
    }

    private void openSearch(int current) {
        clickReader("查找文字");
    }

    private void submitSearch(String text) {
        runOnMainSync(() -> {
            android.view.View field = findViewByText(dialog("searchDialog").getWindow().getDecorView(), "PDF 搜索关键词");
            require(field instanceof android.widget.EditText, "找不到搜索框");
            ((android.widget.EditText) field).setText(text);
        });
        clickDialog("searchDialog", android.app.AlertDialog.BUTTON_POSITIVE, "搜索");
    }

    private void awaitSearchMessage(String message) {
        awaitSearchState(message);
    }

    private void awaitSearchState(String message) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        boolean[] done = {false};
        String[] state = {"unobserved"};
        while (!done[0] && SystemClock.uptimeMillis() < deadline) {
            runOnMainSync(() -> {
                android.app.AlertDialog shown = lookupDialog("searchDialog");
                if (shown == null || !shown.isShowing()) {
                    state[0] = shown == null ? "null" : "closed";
                    return;
                }
                android.widget.TextView msg = shown.findViewById(android.R.id.message);
                state[0] = msg == null ? "no message" : msg.getText().toString();
                done[0] = message == null ? shown.getListView() != null && shown.getListView().getChildCount() > 0
                        : message.equals(state[0]);
            });
            if (!done[0]) SystemClock.sleep(100);
        }
        require(done[0], "搜索未展示预期结果，observed=" + state[0]);
    }

    private void waitForPage(int page) throws Exception {
        java.lang.reflect.Field field = PdfActivity.class.getDeclaredField("displayedPage");
        field.setAccessible(true);
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < deadline) {
            int[] actual = {-1};
            runOnMainSync(() -> {
                try { actual[0] = field.getInt(activeReader); }
                catch (IllegalAccessException e) { throw new AssertionError(e); }
            });
            if (actual[0] == page) return;
            SystemClock.sleep(50);
        }
        throw new AssertionError("PDF did not render page " + (page + 1));
    }

    private void clickReader(String label) {
        runOnMainSync(() -> {
            android.view.View button = findViewByText(activeReader.getWindow().getDecorView(), label);
            require(button != null && button.isEnabled() && button.performClick(), "缺少操作：" + label);
        });
        waitForIdleSync();
    }

    private void openBookmarks(int current) {
        clickReader("第 " + current + " / 3 页 · 跳转");
        clickDialog("jumpDialog", android.app.AlertDialog.BUTTON_NEUTRAL, "书签");
    }

    private android.app.AlertDialog dialog(String fieldName) {
        android.app.AlertDialog result = lookupDialog(fieldName);
        require(result != null && result.isShowing(), "PDF dialog not showing: " + fieldName);
        return result;
    }

    private android.app.AlertDialog lookupDialog(String fieldName) {
        try {
            java.lang.reflect.Field field = PdfActivity.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            return (android.app.AlertDialog) field.get(activeReader);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private void clickDialog(String fieldName, int which, String label) {
        runOnMainSync(() -> {
            android.widget.Button button = dialog(fieldName).getButton(which);
            require(button != null && button.isShown() && label.contentEquals(button.getText())
                    && button.performClick(), "缺少对话框操作：" + label);
        });
        waitForIdleSync();
    }

    private void clickBookmarkRow() {
        runOnMainSync(() -> {
            android.widget.ListView list = dialog("bookmarksDialog").getListView();
            require(list != null && list.getCount() == 1 && "第 2 页".equals(list.getItemAtPosition(0)),
                    "书签列表不是唯一的第 2 页");
            require(list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0)), "无法打开书签");
        });
        waitForIdleSync();
    }

    private static android.view.View findViewByText(android.view.View root, String label) {
        if (label.contentEquals(String.valueOf(root.getContentDescription()))) return root;
        if (root instanceof android.widget.TextView) {
            android.widget.TextView text = (android.widget.TextView) root;
            if (label.contentEquals(String.valueOf(text.getText())) && text.isShown() && text.isClickable()) return text;
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View match = findViewByText(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static boolean clickNodeText(android.view.accessibility.AccessibilityNodeInfo node, String label) {
        if (label.contentEquals(String.valueOf(node.getText()))
                || label.contentEquals(String.valueOf(node.getContentDescription()))) {
            if (node.isVisibleToUser() && node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { if (clickNodeText(child, label)) return true; } finally { child.recycle(); }
        }
        return false;
    }

    private void cleanup() {
        if (testBookId != null) {
            try {
                BookStore store = new BookStore(getTargetContext());
                BookStore.Book book = store.find(testBookId);
                if (book != null) store.remove(book);
            } catch (Exception ignored) { }
            try {
                getTargetContext().getSharedPreferences("reader", 0).edit()
                        .remove("pdf_page_" + testBookId).remove("pdf_count_" + testBookId)
                        .remove(PdfActivity.BOOKMARK_PREFIX + testBookId).apply();
            } catch (RuntimeException ignored) { }
        }
        if (fixture != null) {
            File pack = new File(fixture.getParentFile(), "book.olbook");
            pack.delete();
            fixture.delete();
        }
        if (readerPrefsPrepared) {
            android.content.SharedPreferences.Editor edit = getTargetContext().getSharedPreferences("reader", 0).edit();
            if (einkBefore == null) edit.remove("readerEinkMode");
            else edit.putBoolean("readerEinkMode", einkBefore);
            if (nightBefore == null) edit.remove("pdf_night");
            else edit.putBoolean("pdf_night", nightBefore);
            if (fitBefore == null) edit.remove("pdf_fit_page");
            else edit.putBoolean("pdf_fit_page", fitBefore);
            edit.commit();
        }
    }

    private void check(String name, Check body) throws Exception {
        try {
            body.run();
            passed++;
            report.append("PASS ").append(passed).append("  ").append(name).append('\n');
        } catch (Throwable error) {
            report.append("FAIL  ").append(name).append(" -> ").append(error).append('\n');
            throw error;
        }
    }

    private void record(String detail) { report.append("      ").append(detail).append('\n'); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void eq(long expected, long actual, String message) {
        if (expected != actual) throw new AssertionError(message + "：期望 " + expected + "，实际 " + actual);
    }
}
