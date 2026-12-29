package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.openleaf.reader.core.EpubCfi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * API29+ device-only visual/CFI regression for the isolated localreaderqa application.
 * Uses a unique, genuinely imported EPUB, original Canvas art and optional Android system font.
 * Register/run through the QA harness; this class deliberately does not alter any manifest.
 */
public final class EpubOriginalStyleInstrumentation extends Instrumentation {
    private static final String QA_PACKAGE = "org.openleaf.reader.localreaderqa";
    private static final String[] GLOBAL_KEYS = {
            "epub_paged", "fontSize", "theme", ThemeResolver.KEY_FOLLOW, "readerEinkMode",
            "epub_layout_line", "epub_layout_paragraph", "epub_layout_margin", ExternalCssStore.KEY_ENABLED
    };
    private final String runId = "epub-original-" + UUID.randomUUID();
    private final StringBuilder evidence = new StringBuilder();
    private final Map<String, Object> oldPreferences = new LinkedHashMap<>();
    private SharedPreferences prefs;
    private EpubActivity activity;
    private String bookId;
    private BookStore.Book ownedBook;
    private File fixture;
    private File tagged;
    private File screenshots;
    private byte[] systemFont;
    private boolean fontOtf;
    private int shotNumber;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        super.onStart();
        Throwable failure = null;
        try {
            require(Build.VERSION.SDK_INT >= 29, "This instrumentation requires API29+");
            require(BuildConfig.DEBUG && QA_PACKAGE.equals(getTargetContext().getPackageName()),
                    "Refusing to touch a non-isolated target: " + getTargetContext().getPackageName());
            ReaderDeviceTestSupport.foreground(this);
            prepare();
            open();
            visualOriginal("scroll-original");
            resourceBoundary();
            originalSwitchAndRestore();
            previewAndSelection();
            themeAndExternalCss();
            einkOverride();
            pagedStability();
            record("PASS all focused EPUB original-style assertions");
        } catch (Throwable error) {
            failure = error;
            record("FAIL " + android.util.Log.getStackTraceString(error));
            if (activity != null && screenshots != null) {
                try { screenshot("failure"); } catch (Throwable captureError) { failure.addSuppressed(captureError); }
            }
        } finally {
            try { cleanup(); } catch (Throwable error) {
                if (failure == null) failure = error; else failure.addSuppressed(error);
                record("CLEANUP FAIL " + android.util.Log.getStackTraceString(error));
            }
        }
        Bundle result = new Bundle();
        result.putString("stream", evidence.toString());
        result.putString("screenshots", screenshots == null ? "" : screenshots.getAbsolutePath());
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void prepare() throws Exception {
        Context context = getTargetContext();
        prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        Map<String, ?> before = prefs.getAll();
        for (String key : GLOBAL_KEYS) oldPreferences.put(key, before.get(key));
        require(prefs.edit().putBoolean("epub_paged", false).putInt("fontSize", 18).putInt("theme", 0)
                .putBoolean(ThemeResolver.KEY_FOLLOW, false).putBoolean("readerEinkMode", false)
                .putInt("epub_layout_line", 1).putInt("epub_layout_paragraph", 1)
                .putInt("epub_layout_margin", 1).putBoolean(ExternalCssStore.KEY_ENABLED, false).commit(),
                "Could not set isolated test preferences");
        File external = context.getExternalFilesDir(null);
        require(external != null, "externalFiles unavailable for real screenshots");
        screenshots = new File(external, "epub-style-qa/" + runId);
        require(screenshots.mkdirs() || screenshots.isDirectory(), "Cannot create screenshot directory");
        systemFont = findSystemFont();
        fixture = new File(context.getCacheDir(), runId + ".epub");
        writeEpub(fixture);
        tagged = new File(context.getCacheDir(), runId + ".olbook");
        try (FileOutputStream stream = new FileOutputStream(tagged)) {
            TaggedBookPackage.write(stream, fixture, "暖纸与图文 · " + runId, "epub", Collections.emptyList());
        }
        BookStore.ImportResult imported = new BookStore(context).importTagged(Uri.fromFile(tagged), null);
        require(imported != null && imported.book != null, "Real TaggedBook import failed");
        ownedBook = imported.book;
        bookId = imported.book.id;
        for (String prefix : new String[]{"epub_chapter_", "epub_scroll_", "epub_page_", "epubCfi_", "epubBookCss_"})
            require(!prefs.contains(prefix + bookId), "Unique fixture unexpectedly has old reader state: " + prefix);
        record("fixture=" + fixture.length() + " bytes book=" + bookId + " screenshots=" + screenshots);
    }

    private void open() throws Exception {
        Activity opened = ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), EpubActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("bookId", bookId).putExtra("title", "暖纸与图文 QA"));
        require(opened instanceof EpubActivity, "Imported EPUB did not open EpubActivity");
        activity = (EpubActivity) opened;
        awaitReady(-1);
        require((Boolean) field("bookCss"), "Original-book style must default to true");
    }

    private void visualOriginal(String label) throws Exception {
        top();
        JSONObject state = visualState();
        require("rgb(244, 232, 207)".equals(state.getString("background")), "Warm paper background missing: " + state);
        require("rgb(138, 73, 60)".equals(state.getString("borderColor")), "Brown-red border missing: " + state);
        double borderWidth = state.getDouble("borderWidth");
        double devicePixelRatio = state.getDouble("devicePixelRatio");
        // Android WebView can report the rasterized CSSOM width after overview scaling.
        // A 2 CSS px stroke at DPR 1.75 lands on 3.5 device pixels and may read back as
        // 3 / 1.75 = 1.71429 CSS px. Accept only the nearest-device-pixel quantization.
        double rasterTolerance = .5 / Math.max(1d, devicePixelRatio) + .02;
        require(Math.abs(borderWidth - 2) <= rasterTolerance,
                "Thin border width changed beyond device-pixel raster tolerance: " + state);
        require("relative".equals(state.getString("framePosition")) && "absolute".equals(state.getString("ornamentPosition")),
                "Relative frame / absolute ornament lost: " + state);
        require("qa-frame".equals(state.getString("ornamentParent")) && state.getString("previewToken").matches("[0-9]{1,8}"),
                "Decorative image structure / preview token changed: " + state);
        JSONArray frame = state.getJSONArray("frame"), ornament = state.getJSONArray("ornament");
        require(ornament.getDouble(0) < frame.getDouble(0) - 5, "Ornament does not cross left border: " + state);
        require(ornament.getDouble(3) > frame.getDouble(3) + 10
                        && ornament.getDouble(1) < frame.getDouble(3) - 20,
                "Ornament does not overlap bottom border: " + state);
        require(Math.abs(state.getDouble("letterSpacing") - .3) < .05,
                "html body root selector no longer maps to the single EPUB body: " + state);
        require(state.getInt("images") == 2 && state.getInt("loadedImages") == 2, "Image tokens not loaded: " + state);
        require(state.getString("title").contains("纸上春风"), "Title lost: " + state);
        require(state.getString("backgroundImage").contains("/image/"), "Local CSS background-image missing: " + state);
        assertFontReady();
        record(label + " " + state);
        screenshot(label);
    }

    private JSONObject visualState() throws Exception {
        awaitJs("Array.from(document.images).every(i=>i.complete&&i.naturalWidth>0)", "images did not load");
        return new JSONObject(js("(function(){"
                + "var b=document.querySelector('.epub-body'),f=document.getElementById('qa-frame'),"
                + "i=document.getElementById('qa-ornament'),h=document.getElementById('qa-title');"
                + "function r(e){var x=e.getBoundingClientRect();return [x.left,x.top,x.right,x.bottom];}"
                + "var fs=getComputedStyle(f),bs=getComputedStyle(b),is=getComputedStyle(i);"
                + "return JSON.stringify({background:bs.backgroundColor,backgroundImage:fs.backgroundImage,"
                + "borderColor:fs.borderTopColor,borderWidth:parseFloat(fs.borderTopWidth),devicePixelRatio:devicePixelRatio,"
                + "framePosition:fs.position,ornamentPosition:is.position,ornamentParent:i.parentElement.id,previewToken:i.getAttribute('data-epub-preview')||'',"
                + "frame:r(f),ornament:r(i),letterSpacing:parseFloat(bs.letterSpacing)||0,title:h.textContent,"
                + "images:document.images.length,loadedImages:Array.from(document.images).filter(x=>x.complete&&x.naturalWidth>0).length});})()"));
    }

    private void assertFontReady() throws Exception {
        JSONObject fonts = new JSONObject(js("(function(){var list=[];if(document.fonts)document.fonts.forEach(f=>list.push({family:f.family,status:f.status}));"
                + "return JSON.stringify({status:document.fonts?document.fonts.status:'unsupported',faces:list,"
                + "family:getComputedStyle(document.getElementById('qa-title')).fontFamily});})()"));
        require("loaded".equals(fonts.getString("status")), "pageReady preceded document.fonts readiness: " + fonts);
        if (systemFont != null) {
            boolean found = false;
            JSONArray faces = fonts.getJSONArray("faces");
            for (int i = 0; i < faces.length(); i++) {
                JSONObject face = faces.getJSONObject(i);
                if (face.getString("family").contains("OpenLeafQa") && "loaded".equals(face.getString("status"))) found = true;
            }
            require(found && fonts.getString("family").contains("OpenLeafQa"), "Real bundled system font did not load: " + fonts);
        }
        record("fonts " + fonts);
    }

    private void originalSwitchAndRestore() throws Exception {
        jumpToAnchor();
        String anchor = captureCfi();
        saveCfi(anchor);
        toggle(activity.getString(R.string.reader_original_style), false);
        require(!(Boolean) field("bookCss") && !prefs.getBoolean("epubBookCss_" + bookId, true), "Original style switch did not persist false");
        assertCfiNear(anchor, "style-off");
        top();
        JSONObject ordinary = visualState();
        require(ordinary.getDouble("borderWidth") == 0 && !"absolute".equals(ordinary.getString("ornamentPosition")),
                "Author layout remains when original style disabled: " + ordinary);
        require(!"rgb(244, 232, 207)".equals(ordinary.getString("background")), "Author body color remains with original style off");
        record("scroll-ordinary " + ordinary);
        screenshot("scroll-ordinary");
        jumpToAnchor();
        String plainAnchor = captureCfi();
        toggle(activity.getString(R.string.reader_original_style), true);
        assertCfiNear(plainAnchor, "style-on");
        require(prefs.getBoolean("epubBookCss_" + bookId, false), "Original style true not persisted");
        saveCfi(captureCfi());
        String reopenAnchor = prefs.getString("epubCfi_" + bookId, "");
        closeReader();
        open();
        assertCfiNear(reopenAnchor, "scroll-reopen");
        visualOriginal("scroll-original-restored");
    }

    private void previewAndSelection() throws Exception {
        top();
        String selected = js("(function(){var r=document.createRange(),e=document.getElementById('qa-title');r.selectNodeContents(e);"
                + "var s=window.getSelection();s.removeAllRanges();s.addRange(r);return s.toString();})()");
        require(selected.contains("纸上春风"), "Text selection no longer available for copying");
        js("window.getSelection().removeAllRanges();document.getElementById('qa-inline').scrollIntoView({block:'center'});null");
        awaitJs("(function(){var r=document.getElementById('qa-inline').getBoundingClientRect();return r.top>=0&&r.bottom<=innerHeight;})()",
                "Inline preview image is not visible");
        JSONArray beforePreviewPosition = new JSONArray(js("(function(){var r=document.getElementById('qa-inline').getBoundingClientRect();"
                + "return JSON.stringify([scrollY,r.top,r.bottom]);})()"));
        JSONArray center = new JSONArray(js("(function(){var r=document.getElementById('qa-inline').getBoundingClientRect();return JSON.stringify([r.left+r.width/2,r.top+r.height/2,innerWidth]);})()"));
        WebView view = web();
        int[] location = new int[2];
        float[] scale = new float[1];
        runOnMainSync(() -> { view.getLocationOnScreen(location); scale[0] = view.getWidth() / (float) center.optDouble(2, 1); });
        float x = location[0] + (float) center.getDouble(0) * scale[0];
        float y = location[1] + (float) center.getDouble(1) * scale[0];
        long down = SystemClock.uptimeMillis();
        pointer(down, MotionEvent.ACTION_DOWN, x, y);
        pointer(down, MotionEvent.ACTION_UP, x, y);
        await(() -> field("preview") != null, 8000, "Real image tap did not open preview");
        screenshot("inline-image-preview");
        runOnMainSync(() -> ((android.app.Dialog) uncheckedField("preview")).dismiss());
        await(() -> field("preview") == null, 3000, "Preview did not dismiss");
        frame();
        JSONArray afterPreviewPosition = new JSONArray(js("(function(){var r=document.getElementById('qa-inline').getBoundingClientRect();"
                + "return JSON.stringify([scrollY,r.top,r.bottom]);})()"));
        require(Math.abs(afterPreviewPosition.getDouble(0) - beforePreviewPosition.getDouble(0)) <= 2
                        && Math.abs(afterPreviewPosition.getDouble(1) - beforePreviewPosition.getDouble(1)) <= 2
                        && Math.abs(afterPreviewPosition.getDouble(2) - beforePreviewPosition.getDouble(2)) <= 2,
                "Closing image preview changed the underlying DOM viewport: "
                        + beforePreviewPosition + " -> " + afterPreviewPosition);
        record("real pointer preview + selectable title preserved DOM viewport=" + beforePreviewPosition);
    }

    private void themeAndExternalCss() throws Exception {
        jumpToAnchor();
        String anchor = captureCfi();
        clickSetting("主题 · ");
        assertCfiNear(anchor, "theme-change");
        top();
        require("rgb(244, 232, 207)".equals(visualState().getString("background")), "Theme erased author paper color");
        String key = ExternalCssStore.KEY_BOOK_PREFIX + bookId;
        require(prefs.edit().putString(key, "h1 { color: #234567; }").putBoolean(ExternalCssStore.KEY_ENABLED, true).commit(),
                "Could not enable isolated per-book external CSS");
        reload();
        require("rgb(35, 69, 103)".equals(js("getComputedStyle(document.getElementById('qa-title')).color")),
                "External CSS compatibility broken");
        screenshot("theme-external-css");
        require(prefs.edit().remove(key).putBoolean(ExternalCssStore.KEY_ENABLED, false).commit(), "Could not clear owned external CSS");
        reload();
        record("theme and per-book external CSS retain original layout");
    }

    private void einkOverride() throws Exception {
        top();
        toggle("墨水屏模式（纯黑白、关动画）", true);
        JSONObject state = new JSONObject(js("(function(){var b=getComputedStyle(document.querySelector('.epub-body')),"
                + "f=getComputedStyle(document.getElementById('qa-frame')),h=getComputedStyle(document.getElementById('qa-title'));"
                + "return JSON.stringify({paper:b.backgroundColor,text:h.color,border:f.borderTopColor,bg:f.backgroundImage,"
                + "filter:getComputedStyle(document.getElementById('qa-ornament')).filter,body:getComputedStyle(document.body).backgroundColor});})()"));
        require("rgb(0, 0, 0)".equals(state.getString("text")) && "rgb(0, 0, 0)".equals(state.getString("border")),
                "Eink important text/border lost to author style: " + state);
        require("rgba(0, 0, 0, 0)".equals(state.getString("paper")) && "none".equals(state.getString("bg")),
                "Eink author background override failed: " + state);
        require("rgb(255, 255, 255)".equals(state.getString("body")) && state.getString("filter").contains("grayscale(1)"),
                "Eink background/image grayscale failed: " + state);
        record("eink " + state);
        screenshot("scroll-eink");
        toggle("墨水屏模式（纯黑白、关动画）", false);
        visualOriginal("scroll-color-return");
    }

    private void pagedStability() throws Exception {
        jumpToAnchor();
        String anchor = captureCfi();
        clickSetting("翻页：");
        require((Boolean) field("paged"), "Paged setting did not enable");
        require(((Integer) field("pageCount")) > 2, "Long fixture did not paginate");
        require(js("document.getElementById('qa-title').textContent").contains("纸上春风"), "Paged content missing");
        assertFontReady();
        String visiblePagedAnchor = captureCfi();
        String pagedAnchor = (String) field("savedCfi");
        require(EpubCfi.parse(pagedAnchor) != null && EpubCfi.parse(anchor) != null, "Paged/scroll CFI invalid");
        int page = (Integer) field("pageIndex"), count = (Integer) field("pageCount");
        require(page > 0, "Mode switch lost middle-of-book position");
        screenshot("paged-original-middle");
        closeReader();
        open();
        require((Boolean) field("paged") && (Integer) field("pageCount") == count, "Paged count unstable across reopen");
        require((Integer) field("pageIndex") == page, "Paged position changed across reopen");
        assertCfiNear(visiblePagedAnchor, "paged-reopen");
        record("paged capture before=" + js("(function(){var a=window.__openleafReader.capture(),e=a&&document.querySelector('[data-cfi=\"'+a.path+'\"]'),w=e&&document.createTreeWalker(e,NodeFilter.SHOW_TEXT),n,k=a?a.offset:0,r=null;while(w&&(n=w.nextNode())){if(k<n.length){var z=document.createRange();z.setStart(n,k);z.setEnd(n,Math.min(n.length,k+1));var q=z.getBoundingClientRect();r={left:q.left,right:q.right,top:q.top,bottom:q.bottom,column:Math.floor((q.left+scrollX)/innerWidth)};break;}k-=n.length;}return JSON.stringify({anchor:a,index:window.__openleafReader.index(),x:scrollX,rect:r});})()"));
        toggle(activity.getString(R.string.reader_original_style), false);
        require((Integer) field("pageCount") > 2 && (Integer) field("pageIndex") > 0, "Ordinary paged layout lost content/position");
        screenshot("paged-ordinary-middle");
        toggle(activity.getString(R.string.reader_original_style), true);
        require((Integer) field("pageCount") == count && (Integer) field("pageIndex") == page,
                "Original pagination not stable after style round trip: before=" + page + "/" + count
                        + " after=" + field("pageIndex") + "/" + field("pageCount")
                        + " saved=" + field("savedCfi") + " anchor=" + field("styleAnchor")
                        + " visible=" + captureCfi() + " metrics="
                        + js("JSON.stringify({x:scrollX,y:scrollY,w:innerWidth,h:innerHeight,sw:document.scrollingElement.scrollWidth,fonts:document.fonts.status})"));
        screenshot("paged-original-return");
        record("paged stable count=" + count + " page=" + page + " cfi=" + pagedAnchor);
        invoke("turnPage", new Class<?>[]{int.class}, 1);
        await(() -> (Integer) field("pageIndex") == page + 1 && !(Boolean) field("turning"),
                6000, "Real page turn did not reach the next page");
        frame();
        require(field("styleRestoredPage") == null, "Real page turn retained the old style marker");
        String turnedAnchor = captureCfi();
        saveCfi(turnedAnchor);
        toggle(activity.getString(R.string.reader_original_style), false);
        toggle(activity.getString(R.string.reader_original_style), true);
        require((Integer) field("pageCount") == count && (Integer) field("pageIndex") == page + 1,
                "Style round trip lost the page reached by a real turn: " + styleState());
        screenshot("paged-after-real-turn");
        record("real page turn and style round trip preserved page=" + (page + 1));
        while ((Integer) field("pageIndex") < (Integer) field("pageCount") - 1) {
            int previous = (Integer) field("pageIndex");
            invoke("turnPage", new Class<?>[]{int.class}, 1);
            await(() -> (Integer) field("pageIndex") > previous && !(Boolean) field("turning"),
                    6000, "Could not turn to the book end");
        }
        frame();
        reload();
        Object restoredPage = field("styleRestoredPage");
        String endAnchor = (String) field("styleAnchor");
        int endPage = (Integer) field("pageIndex"), endCount = (Integer) field("pageCount");
        require(restoredPage != null && restoredPage == field("currentPage"), "Book end was not restored");
        invoke("turnPage", new Class<?>[]{int.class}, 1);
        await(() -> !(Boolean) field("turning"), 6000, "Book-end turn did not settle");
        frame();
        require(field("styleRestoredPage") == restoredPage && endAnchor.equals(field("styleAnchor"))
                        && (Integer) field("pageIndex") == endPage && (Integer) field("pageCount") == endCount,
                "Failed book-end turn discarded the unchanged position: " + styleState());
        toggle(activity.getString(R.string.reader_original_style), false);
        toggle(activity.getString(R.string.reader_original_style), true);
        require((Integer) field("pageIndex") == endPage && (Integer) field("pageCount") == endCount,
                "Book-end style round trip changed the unchanged page: " + styleState());
        record("failed book-end turn preserved anchor and page=" + endPage);
    }

    private void resourceBoundary() throws Exception {
        for (String url : new String[]{"https://example.invalid/font/0", "https://epub.openleaf.invalid/font/../0",
                "https://epub.openleaf.invalid/font/0?x=1", "https://epub.openleaf.invalid/font/123456789",
                "https://epub.openleaf.invalid/font/%30", "file:///system/fonts/Roboto-Regular.ttf"}) {
            AtomicReference<WebResourceResponse> response = new AtomicReference<>();
            runOnMainSync(() -> {
                WebView view = (WebView) uncheckedField("web");
                response.set(view.getWebViewClient().shouldInterceptRequest(view, new WebResourceRequest() {
                    @Override public Uri getUrl() { return Uri.parse(url); }
                    @Override public boolean isForMainFrame() { return false; }
                    @Override public boolean isRedirect() { return false; }
                    @Override public boolean hasGesture() { return false; }
                    @Override public String getMethod() { return "GET"; }
                    @Override public Map<String, String> getRequestHeaders() { return Collections.emptyMap(); }
                }));
            });
            WebResourceResponse blocked = response.get();
            require(blocked != null && blocked.getStatusCode() == 403, "Forbidden resource escaped boundary: " + url);
            if (blocked.getData() != null) blocked.getData().close();
        }
        record("resource boundary rejects external/file/malformed font URLs");
    }

    private String styleState() throws Exception {
        AtomicReference<String> state = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                Method pinned = EpubActivity.class.getDeclaredMethod("atStyleAnchor");
                pinned.setAccessible(true);
                WebView view = (WebView) uncheckedField("web");
                state.set("page=" + uncheckedField("pageIndex") + " saved=" + uncheckedField("savedCfi")
                        + " anchor=" + uncheckedField("styleAnchor") + " pinned=" + pinned.invoke(activity)
                        + " xy=" + view.getScrollX() + "," + view.getScrollY()
                        + " restoredPageMatches=" + (uncheckedField("styleRestoredPage") == uncheckedField("currentPage"))
                        + " restoredXY=" + uncheckedField("styleRestoredX") + "," + uncheckedField("styleRestoredY")
                        + " ready=" + uncheckedField("pageReady") + " reloading=" + uncheckedField("styleReloading"));
            } catch (Exception error) { throw new IllegalStateException(error); }
        });
        return state.get();
    }

    private void toggle(String title, boolean checked) throws Exception {
        record("toggle dialog before " + title + "=" + checked + " " + styleState());
        invoke("settings");
        clickDialog("高级排版", true);
        AlertDialog dialog = (AlertDialog) field("styleDialog");
        AtomicReference<Switch> control = new AtomicReference<>();
        runOnMainSync(() -> {
            View found = findText(dialog.getWindow().getDecorView(), title, false);
            require(found instanceof Switch, "Missing existing advanced switch: " + title);
            control.set((Switch) found);
        });
        int generation = (Integer) field("generation");
        record("toggle click before " + title + "=" + checked + " " + styleState());
        runOnMainSync(() -> {
            require(control.get().isChecked() != checked, "Switch already at expected target: " + title);
            control.get().performClick();
            dialog.dismiss();
        });
        awaitReady(generation);
        record("toggle ready " + title + "=" + checked + " " + styleState());
    }

    private void clickSetting(String prefix) throws Exception {
        invoke("settings");
        clickDialog("高级排版", true);
        int generation = (Integer) field("generation");
        clickDialog(prefix, true);
        AlertDialog dialog = (AlertDialog) field("styleDialog");
        runOnMainSync(dialog::dismiss);
        awaitReady(generation);
    }

    private void clickDialog(String text, boolean prefix) throws Exception {
        AlertDialog dialog = (AlertDialog) field("styleDialog");
        runOnMainSync(() -> {
            View view = findText(dialog.getWindow().getDecorView(), text, prefix);
            require(view != null, "Missing existing setting: " + text);
            require(view.performClick(), "Setting click not handled: " + text);
        });
    }

    private static View findText(View view, String text, boolean prefix) {
        if (view instanceof TextView) {
            String value = ((TextView) view).getText().toString();
            if (prefix ? value.startsWith(text) : value.equals(text)) return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), text, prefix);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void reload() throws Exception {
        int generation = (Integer) field("generation");
        invoke("requestStyleReload");
        awaitReady(generation);
    }

    private void jumpToAnchor() throws Exception {
        js("document.getElementById('qa-p35').scrollIntoView({block:'start'});null");
        awaitJs("Math.abs(document.getElementById('qa-p35').getBoundingClientRect().top)<80", "Could not reach CFI anchor paragraph");
        frame();
    }

    private void top() throws Exception {
        js("scrollTo(0,0);null");
        awaitJs("scrollY<2", "Could not return to top");
        frame();
    }

    private String captureCfi() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        AtomicReference<String> state = new AtomicReference<>();
        runOnMainSync(() -> {
            state.set("pageReady=" + uncheckedField("pageReady") + " turning=" + uncheckedField("turning")
                    + " generation=" + uncheckedField("generation") + " styleReloading=" + uncheckedField("styleReloading")
                    + " styleReloadPending=" + uncheckedField("styleReloadPending") + " page=" + uncheckedField("currentPage"));
            try {
                Method capture = EpubActivity.class.getDeclaredMethod("captureCfi", Consumer.class);
                capture.setAccessible(true);
                capture.invoke(activity, (Consumer<String>) value -> { result.set(value); done.countDown(); });
            } catch (Exception error) { throw new IllegalStateException(error); }
        });
        require(done.await(6, TimeUnit.SECONDS), "CFI callback timed out");
        if (EpubCfi.parse(result.get()) == null) {
            record("CFI capture state=" + state.get());
            record("CFI raw DOM=" + js("JSON.stringify({ready:document.readyState,x:scrollX,y:scrollY,w:innerWidth,h:innerHeight,height:document.documentElement.scrollHeight,anchors:document.querySelectorAll('[data-cfi]').length,capture:window.__openleafReader?window.__openleafReader.capture():null})"));
        }
        require(EpubCfi.parse(result.get()) != null, "Invalid captured CFI: " + result.get());
        return result.get();
    }

    private void saveCfi(String expected) throws Exception {
        AtomicReference<Boolean> pinned = new AtomicReference<>(false);
        runOnMainSync(() -> {
            try {
                Method method = EpubActivity.class.getDeclaredMethod("atStyleAnchor");
                method.setAccessible(true);
                pinned.set((Boolean) method.invoke(activity));
            } catch (Exception error) { throw new IllegalStateException(error); }
        });
        if (pinned.get()) {
            String anchor = (String) field("styleAnchor");
            require(EpubCfi.parse(anchor) != null && anchor.equals(prefs.getString("epubCfi_" + bookId, "")),
                    "Pinned reflow CFI was not preserved exactly");
            record("preserved exact pinned CFI=" + anchor);
            return;
        }
        invoke("save");
        await(() -> expected.equals(prefs.getString("epubCfi_" + bookId, "")), 6000, "Full CFI not persisted");
    }

    private void assertCfiNear(String expected, String label) throws Exception {
        EpubCfi.Location wanted = EpubCfi.parse(expected);
        String value = captureCfi();
        EpubCfi.Location actual = EpubCfi.parse(value);
        require(wanted != null && actual != null && wanted.spineIndex == actual.spineIndex
                        && Arrays.equals(wanted.path, actual.path) && Math.abs(wanted.offset - actual.offset) <= 160,
                label + " changed visible CFI: " + expected + " -> " + value);
        record(label + " " + expected + " -> " + value);
    }

    private void awaitReady(int oldGeneration) throws Exception {
        await(() -> {
            AtomicReference<Boolean> ready = new AtomicReference<>(false);
            runOnMainSync(() -> ready.set((Boolean) uncheckedField("pageReady")
                    && !(Boolean) uncheckedField("turning")
                    && !(Boolean) uncheckedField("styleReloading")
                    && !(Boolean) uncheckedField("styleReloadPending")
                    && uncheckedField("currentPage") != null
                    && (oldGeneration < 0 || (Integer) uncheckedField("generation") > oldGeneration)));
            return ready.get();
        }, 20000, "EPUB page did not become ready");
        require(field("pageError") == null, "EPUB page error: " + field("pageError"));
        frame();
    }

    private void frame() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        WebView view = web();
        runOnMainSync(() -> view.postVisualStateCallback(SystemClock.uptimeMillis(), new WebView.VisualStateCallback() {
            @Override public void onComplete(long id) { done.countDown(); }
        }));
        require(done.await(6, TimeUnit.SECONDS), "WebView visual-state callback timed out");
    }

    private interface Condition { boolean ready() throws Exception; }
    private void await(Condition condition, long timeout, String message) throws Exception {
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            if (condition.ready()) return;
            SystemClock.sleep(40); // Instrumentation thread only; no fixed UI/readiness delay.
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message);
    }
    private void awaitJs(String expression, String message) throws Exception { await(() -> "true".equals(js(expression)), 6000, message); }

    private String js(String script) throws Exception {
        AtomicReference<String> value = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        WebView view = web();
        runOnMainSync(() -> view.evaluateJavascript(script, result -> { value.set(result); done.countDown(); }));
        require(done.await(6, TimeUnit.SECONDS), "Javascript callback timed out");
        String result = value.get();
        if (result != null && result.startsWith("\"")) return String.valueOf(new JSONTokener(result).nextValue());
        return result == null ? "null" : result;
    }

    private Object field(String name) throws Exception {
        AtomicReference<Object> result = new AtomicReference<>();
        runOnMainSync(() -> result.set(uncheckedField(name)));
        return result.get();
    }
    private Object uncheckedField(String name) {
        try { Field field = EpubActivity.class.getDeclaredField(name); field.setAccessible(true); return field.get(activity); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }
    private WebView web() throws Exception { return (WebView) field("web"); }
    private void invoke(String name, Class<?>[] types, Object... arguments) {
        runOnMainSync(() -> {
            try { Method method = EpubActivity.class.getDeclaredMethod(name, types); method.setAccessible(true); method.invoke(activity, arguments); }
            catch (Exception error) { throw new IllegalStateException(error); }
        });
    }

    private void invoke(String name) {
        runOnMainSync(() -> {
            try { Method method = EpubActivity.class.getDeclaredMethod(name); method.setAccessible(true); method.invoke(activity); }
            catch (Exception error) { throw new IllegalStateException(error); }
        });
    }
    private void pointer(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }

    private void screenshot(String label) throws Exception {
        if (activity != null) frame();
        Bitmap shot = getUiAutomation().takeScreenshot();
        require(shot != null && shot.getWidth() > 0 && shot.getHeight() > 0, "UiAutomation returned no real screenshot");
        File output = new File(screenshots, String.format(java.util.Locale.ROOT, "%02d-%s.png", ++shotNumber, label));
        try (FileOutputStream stream = new FileOutputStream(output)) {
            require(shot.compress(Bitmap.CompressFormat.PNG, 100, stream), "Screenshot PNG encoding failed");
        } finally { shot.recycle(); }
        record("screenshot=" + output.getAbsolutePath() + " bytes=" + output.length());
    }

    private byte[] findSystemFont() throws Exception {
        for (String directory : new String[]{"/system/fonts", "/product/fonts"}) {
            File[] files = new File(directory).listFiles();
            if (files == null) continue;
            Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
            int inspected = 0;
            for (File file : files) {
                if (++inspected > 512) break;
                if (!file.getName().matches("(?i).+\\.(ttf|otf)") || !file.canRead() || file.length() < 12 || file.length() > 8 * 1024 * 1024) continue;
                try (FileInputStream input = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[16384];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (out.size() + count > 8 * 1024 * 1024) throw new IOException("System font grew beyond bound");
                        out.write(buffer, 0, count);
                    }
                    byte[] bytes = out.toByteArray();
                    boolean ttf = bytes.length >= 12 && bytes[0] == 0 && bytes[1] == 1 && bytes[2] == 0 && bytes[3] == 0;
                    boolean otf = bytes.length >= 12 && bytes[0] == 'O' && bytes[1] == 'T' && bytes[2] == 'T' && bytes[3] == 'O';
                    if (!ttf && !otf) continue;
                    fontOtf = otf;
                    record("font source=Android system " + file + " bytes=" + bytes.length);
                    return bytes;
                } catch (IOException unreadable) { record("system-font candidate skipped " + file + ": " + unreadable); }
            }
        }
        record("SKIP embedded-font assertion: no readable real TTF/OTF in Android system directories; document.fonts readiness still asserted");
        return null;
    }

    private void writeEpub(File output) throws Exception {
        byte[] art = originalArt();
        String fontName = fontOtf ? "qa.otf" : "qa.ttf";
        String css = "body { background:#f4e8cf; color:#613d32; } html body { letter-spacing:0.3px; }\n"
                + ".qa-frame { position:relative; border:2px solid #8a493c; height:260px; margin:34px 16px 70px; padding:24px;"
                + "background-image:url(art.png);background-repeat:no-repeat;background-position:right top;background-size:28px 24px; }\n"
                + ".qa-frame h1 { color:#8a493c; text-align:center; font-size:26px; }\n"
                + ".qa-frame .qa-ornament { position:absolute; bottom:-24px; left:-18px; width:112px; height:96px; max-width:none; margin:0; }\n"
                + ".qa-inline { display:block; width:120px; height:103px; margin:18px auto; }\n"
                + (systemFont == null ? "" : "@font-face { font-family:OpenLeafQa; src:url(" + fontName + "); }\n.qa-frame h1 { font-family:OpenLeafQa,serif; }\n");
        StringBuilder text = new StringBuilder("<?xml version='1.0' encoding='utf-8'?><html xmlns='http://www.w3.org/1999/xhtml'><head>"
                + "<title>暖纸与图文</title><link rel='stylesheet' type='text/css' href='style.css'/></head><body>"
                + "<section id='qa-frame' class='qa-frame'><h1 id='qa-title'>纸上春风 · Warm Paper</h1>"
                + "<p>一页暖纸，细线围出安静的天地。图案跨过边框，文字仍保持自然的阅读次序。</p>"
                + "<img id='qa-ornament' class='qa-ornament' src='art.png' width='112' height='96' alt='原创叶片与花朵装饰'/></section>"
                + "<p>下面的正文插图可以点击预览，关闭后应留在相同的正文位置。</p>"
                + "<img id='qa-inline' class='qa-inline' src='art.png' width='120' height='103' alt='正文预览插图'/>");
        for (int i = 0; i < 90; i++) text.append("<p id='qa-p").append(i).append("'>第").append(i)
                .append("段 · 春风把树影轻轻移到纸上。保留书内排版时，边框和图像互相照应；切换统一排版时，正文仍可选取并保存完整位置。The quiet page keeps a stable text anchor across font and style changes.</p>");
        text.append("<p>").append(runId).append("</p></body></html>");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
            byte[] mimetype = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED); first.setSize(mimetype.length); first.setCompressedSize(mimetype.length);
            CRC32 crc = new CRC32(); crc.update(mimetype); first.setCrc(crc.getValue());
            zip.putNextEntry(first); zip.write(mimetype); zip.closeEntry();
            entry(zip, "META-INF/container.xml", "<?xml version='1.0'?><container version='1.0' xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='EPUB/package.opf' media-type='application/oebps-package+xml'/></rootfiles></container>");
            entry(zip, "EPUB/package.opf", "<?xml version='1.0'?><package xmlns='http://www.idpf.org/2007/opf' version='3.0' unique-identifier='id'><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:identifier id='id'>"
                    + runId + "</dc:identifier><dc:title>暖纸与图文</dc:title><dc:language>zh</dc:language></metadata><manifest>"
                    + "<item id='chapter' href='chapter.xhtml' media-type='application/xhtml+xml'/><item id='css' href='style.css' media-type='text/css'/>"
                    + "<item id='art' href='art.png' media-type='image/png'/>"
                    + (systemFont == null ? "" : "<item id='font' href='" + fontName + "' media-type='" + (fontOtf ? "font/otf" : "font/ttf") + "'/>")
                    + "</manifest><spine><itemref idref='chapter'/></spine></package>");
            entry(zip, "EPUB/chapter.xhtml", text.toString());
            entry(zip, "EPUB/style.css", css);
            bytesEntry(zip, "EPUB/art.png", art);
            if (systemFont != null) bytesEntry(zip, "EPUB/" + fontName, systemFont);
        }
    }

    private static byte[] originalArt() throws IOException {
        Bitmap bitmap = Bitmap.createBitmap(224, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(83, 106, 70)); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(5);
        Path stem = new Path(); stem.moveTo(28, 180); stem.cubicTo(70, 145, 95, 92, 176, 38); canvas.drawPath(stem, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 5; i++) {
            canvas.save(); canvas.translate(55 + i * 22, 151 - i * 23); canvas.rotate(i % 2 == 0 ? -30 : 35);
            paint.setColor(Color.rgb(112 + i * 8, 131 + i * 5, 85)); canvas.drawOval(-25, -12, 27, 11, paint); canvas.restore();
        }
        for (int i = 0; i < 7; i++) {
            double angle = i * Math.PI * 2 / 7;
            paint.setColor(Color.rgb(166, 83 + i * 3, 70));
            canvas.drawCircle(169 + (float) Math.cos(angle) * 21, 43 + (float) Math.sin(angle) * 21, 14, paint);
        }
        paint.setColor(Color.rgb(220, 174, 87)); canvas.drawCircle(169, 43, 13, paint);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out), "Original art encoding failed");
            return out.toByteArray();
        } finally { bitmap.recycle(); }
    }
    private static void entry(ZipOutputStream zip, String name, String content) throws IOException { bytesEntry(zip, name, content.getBytes(StandardCharsets.UTF_8)); }
    private static void bytesEntry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry();
    }

    private void closeReader() throws Exception {
        if (activity == null) return;
        EpubActivity old = activity;
        runOnMainSync(old::finish);
        await(old::isDestroyed, 6000, "Reader activity did not finish");
        activity = null;
    }

    private void cleanup() throws Exception {
        Throwable failure = null;
        try { closeReader(); } catch (Throwable error) { failure = error; }
        try { if (ownedBook != null) new BookStore(getTargetContext()).remove(ownedBook); }
        catch (Throwable error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
        try {
            if (prefs != null) {
                SharedPreferences.Editor editor = prefs.edit();
                if (bookId != null) {
                    for (String prefix : new String[]{"epub_chapter_", "epub_scroll_", "epub_page_", "epubCfi_", "epubBookCss_", ExternalCssStore.KEY_BOOK_PREFIX}) editor.remove(prefix + bookId);
                }
                for (Map.Entry<String, Object> old : oldPreferences.entrySet()) {
                    Object value = old.getValue();
                    if (value instanceof Boolean) editor.putBoolean(old.getKey(), (Boolean) value);
                    else if (value instanceof Integer) editor.putInt(old.getKey(), (Integer) value);
                    else if (value instanceof String) editor.putString(old.getKey(), (String) value);
                    else if (value instanceof Long) editor.putLong(old.getKey(), (Long) value);
                    else if (value instanceof Float) editor.putFloat(old.getKey(), (Float) value);
                    else editor.remove(old.getKey());
                }
                require(editor.commit(), "Could not restore exact touched preferences");
            }
            if (fixture != null && fixture.exists()) require(fixture.delete(), "Could not delete owned EPUB fixture");
            if (tagged != null && tagged.exists()) require(tagged.delete(), "Could not delete owned import wrapper");
        } catch (Throwable error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
        if (failure != null) throw new Exception("Focused EPUB cleanup failed", failure);
        record("cleanup completed for owned fixture; screenshot evidence retained");
    }

    private void record(String value) { evidence.append(value).append('\n'); android.util.Log.i("EpubOriginalStyleQA", value); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
