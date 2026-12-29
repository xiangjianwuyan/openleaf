package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.webkit.WebView;

import org.openleaf.reader.core.EpubCfi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Real WebView regression for the paged EPUB reader.  The fixture is imported through BookStore,
 * EpubActivity is launched normally, and every pagination/layout assertion observes the private
 * activity state plus JavaScript running in the actual WebView.  The book id and all files are
 * test-owned; cleanup never clears the user's library or preferences.
 */
public final class EpubReaderInstrumentation extends Instrumentation {
    private final StringBuilder report = new StringBuilder();
    private int passed;
    private String testBookId;
    private File fixtureDir;
    private File fixture;
    private File packageFile;
    private EpubActivity activity;
    private SharedPreferences prefs;
    private boolean hadPagedPreference;
    private boolean oldPagedPreference;
    private int firstChapter;
    private int firstPageCount;
    private String anchorBeforeReflow;

    private interface Check { void run() throws Exception; }

    private boolean bookmarkProbe;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        bookmarkProbe = args != null && "true".equals(args.getString("bookmarkProbe"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Throwable failure = null;
        try {
            status("START foreground");
            ReaderDeviceTestSupport.foreground(this);
            status("DONE foreground");
            status("START prepare");
            prepare();
            status("DONE prepare");
            check("real EPUB opens in a ready WebView", this::opensReader);
            if (bookmarkProbe) {
                android.app.UiAutomation automation = getUiAutomation();
                android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
                info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                automation.setServiceInfo(info);
                check("full-book search opens the matching original EPUB page", this::searchBook);
                check("saved bookmark follows its text anchor after font reflow", this::bookmarkAfterReflow);
            } else {
                check("turnPage advances a horizontal CSS page", this::turnsPage);
            check("real next-button tap and left swipe advance pages", this::physicalInteractions);
            check("contents filtering, current chapter and close preserve position", this::searchContents);
            check("font reflow keeps a nearby CFI anchor", this::fontReflowKeepsCfi);
            check("page boundary crosses chapter and returns to prior last page", this::crossesChapter);
            check("fixed WebView stage and final text fit the fullscreen viewport", this::layoutAndLastLine);
            check("fullscreen overlays preserve viewport, page, scroll and CFI", this::fullscreen);
            check("short tap does not select; a genuine long press selects text", this::selection);
            check("scroll mode moves within and crosses chapters at both edges", this::scrollMode);
            check("EPUB volume key setting controls paged and scrolling reading", this::volumeKeys);
            check("typesetting controls stay open and preserve position on reopen", this::typesettingPanel);
            check("full-book search opens the matching original EPUB page", this::searchBook);
            check("bookmarks survive reopen, jump to the saved page and can be deleted", this::bookmarks);
            }
        } catch (Throwable error) {
            failure = error;
            status("FAIL test run: " + error);
        } finally {
            status("START cleanup");
            try {
                cleanup();
                status("DONE cleanup");
            } catch (Throwable error) {
                report.append("FAIL cleanup -> ").append(error).append('\n');
                status("FAIL cleanup: " + error);
                if (failure == null) failure = error;
                else failure.addSuppressed(error);
            }
        }
        result.putInt("passed", passed);
        if (failure == null) {
            result.putString("stream", "\nPASS: " + passed + " EPUB WebView checks\n" + report);
        } else {
            result.putString("stream", "\nFAIL after " + passed + " EPUB WebView checks\n" + report
                    + android.util.Log.getStackTraceString(failure));
            result.putString("failure", failure.toString());
        }
        finish(failure == null ? -1 : 1, result);
    }

    private void prepare() throws Exception {
        Context context = getTargetContext();
        fixtureDir = new File(context.getCacheDir(), "epub-webview-check");
        if (!fixtureDir.isDirectory() && !fixtureDir.mkdirs() && !fixtureDir.isDirectory())
            throw new Exception("cannot create EPUB fixture directory");
        fixture = new File(fixtureDir, "long-two-chapter.epub");
        try (FileOutputStream out = new FileOutputStream(fixture)) { out.write(epubBytes()); }
        packageFile = new File(fixtureDir, "long-two-chapter.olbook");
        try (FileOutputStream out = new FileOutputStream(packageFile)) {
            TaggedBookPackage.write(out, fixture, "分页 WebView 回归样书", "epub", Collections.emptyList());
        }
        BookStore store = new BookStore(context);
        BookStore.ImportResult imported = store.importTagged(Uri.fromFile(packageFile), null);
        require(imported != null && imported.book != null, "EPUB fixture import failed");
        testBookId = imported.book.id;

        // New test book has no per-book reader state.  Force the requested default while running,
        // then restore the exact prior global value in cleanup (including the absent-key case).
        prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        hadPagedPreference = prefs.contains("epub_paged");
        oldPagedPreference = prefs.getBoolean("epub_paged", true);
        oldStyles = prefs.getAll();
        prefs.edit().putBoolean("epub_paged", true).apply();
        record("book=" + testBookId + " fixture=" + fixture.length() + " bytes");
    }

    private void opensReader() throws Exception {
        Intent intent = new Intent(getTargetContext(), EpubActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("bookId", testBookId).putExtra("title", "分页 WebView 回归样书");
        Activity opened = ReaderDeviceTestSupport.start(this, intent);
        require(opened instanceof EpubActivity, "EpubActivity did not start");
        activity = (EpubActivity) opened;
        require(awaitReady(20_000L), "EpubActivity pageReady timeout");
        require(boolField("paged"), "reader must start in paged mode");
        firstChapter = intField("chapter");
        firstPageCount = intField("pageCount");
        require(firstPageCount > 1, "synthetic chapter must have pageCount > 1, got " + firstPageCount);
        require(web() != null && web().getWidth() > 0, "WebView has no measured width");
        require("true".equals(evaluate("document.body.innerText.indexOf('OPENLEAF_EPUB_FIXTURE')>=0")),
                "fixture text was not rendered in WebView");
        record("chapter=" + firstChapter + " page=" + intField("pageIndex") + "/" + firstPageCount
                + " viewport=" + web().getWidth() + "x" + web().getHeight());
    }

    private void turnsPage() throws Exception {
        require(firstChapter == intField("chapter"), "initial chapter changed unexpectedly");
        int before = intField("pageIndex");
        long xBefore = number(evaluate("window.scrollX"));
        require(before < intField("pageCount") - 1, "initial page must have a next page");
        invoke("turnPage", Integer.valueOf(1));
        require(awaitStateChange(firstChapter, before, 5_000L), "turnPage(1) did not settle");
        require(firstChapter == intField("chapter"), "first turn crossed chapter too early");
        int after = intField("pageIndex");
        long xAfter = number(evaluate("window.scrollX"));
        require(after != before, "pageIndex did not change: " + before + " -> " + after);
        require(xAfter != xBefore, "window.scrollX did not change: " + xBefore + " -> " + xAfter);
        record("page=" + before + "->" + after + " scrollX=" + xBefore + "->" + xAfter);
    }

    private void physicalInteractions() throws Exception {
        View next = (View) field("next");
        require(next != null && next.isEnabled(), "next-page button is not enabled");
        int beforeButton = intField("pageIndex");
        tap(next);
        require(awaitStateChange(firstChapter, beforeButton, 5_000L), "real next-page button tap did not advance");
        require(intField("chapter") == firstChapter, "next-page button crossed chapter unexpectedly");

        WebView view = web();
        int beforeSwipe = intField("pageIndex");
        require(beforeSwipe < intField("pageCount") - 1, "fixture needs another page for swipe");
        swipeLeft(view);
        require(awaitStateChange(firstChapter, beforeSwipe, 5_000L), "real left swipe did not advance");
        require(intField("chapter") == firstChapter, "left swipe crossed chapter unexpectedly");
        record("input tap page=" + beforeButton + "->" + intField("pageIndex")
                + "; swipe from=" + beforeSwipe + "->" + intField("pageIndex"));
    }

    private void searchBook() throws Exception {
        invoke("load", 0, 0);
        require(awaitReady(8000), "search start page");
        invoke("searchText");
        android.app.AlertDialog dialog = (android.app.AlertDialog) field("bookSearchDialog");
        require(dialog != null && dialog.isShowing(), "search must stay in original EPUB");
        runOnMainSync(() -> {
            android.widget.EditText query = (android.widget.EditText) dialog.getWindow().getDecorView().findViewWithTag("epub-search-query");
            query.setText("ANCHOR CHAPTER 2.");
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
        });
        AtomicReference<Boolean> ready = new AtomicReference<>(false);
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (!ready.get() && SystemClock.uptimeMillis() < deadline) {
            runOnMainSync(() -> {
                android.widget.ListView list = (android.widget.ListView) dialog.getWindow().getDecorView().findViewWithTag("epub-search-results");
                ready.set(list.getCount() == 1 && list.getChildCount() == 1);
            });
            if (!ready.get()) SystemClock.sleep(50);
        }
        require(ready.get(), "one case-insensitive hit");
        // 跨章跳转先异步采集原页 CFI；旧页仍可处于 ready，必须等新一代页面完成加载。
        int searchGeneration = intField("generation");
        runOnMainSync(() -> {
            android.widget.ListView list = (android.widget.ListView) dialog.getWindow().getDecorView().findViewWithTag("epub-search-results");
            list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0));
        });
        require(awaitReload(searchGeneration, 8000) && intField("chapter") == 1, "original chapter 2 opens");
        require(intField("pageIndex") > 0, "hit must not land on the first page");
        require("true".equals(evaluate("(() => {const e=Array.from(document.querySelectorAll('p')).find(x=>x.textContent.includes('anchor chapter 2.'));return Array.from(e.getClientRects()).some(r=>r.right>0&&r.left<innerWidth&&r.bottom>0&&r.top<innerHeight)})()")), "matching paragraph visible");
    }

    private void bookmarkAfterReflow() throws Exception {
        String key = EpubActivity.BOOKMARK_PREFIX + testBookId;
        int page = intField("pageIndex");
        int oldFont = intField("font");
        invoke("addBookmark");
        long deadline = SystemClock.uptimeMillis() + 3500;
        while (!prefs.contains(key) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(30);
        org.json.JSONArray entries = new org.json.JSONArray(prefs.getString(key, "[]"));
        require(entries.length() == 1, "bookmark persisted");
        EpubCfi.Location loc = parseCfi(entries.getJSONObject(0).getString("anchor"));
        require(loc != null && loc.spineIndex == 1, "chapter 2 anchor persisted");
        String label = "2 · " + ((String[]) field("titles"))[1] + " · 保存时第 "
                + (entries.getJSONObject(0).getInt("page") + 1) + " 页";
        invoke("load", 0, 0);
        require(awaitReady(8000) && intField("chapter") == 0, "moved away from bookmark");
        int newFont = oldFont <= 22 ? 32 : 14;
        // 共享排版设置是重排时的字号来源；仅反射改字段会被旧偏好覆盖。
        int generation = intField("generation");
        invoke("changeFont", newFont - oldFont, null);
        require(awaitReload(generation, 15000), "font reflow ready");
        assertRenderedFont(newFont);
        invoke("showBookmarks");
        clickContentsNode(label);
        int bookmarkGeneration = intField("generation");
        clickContentsNode("跳转");
        require(awaitReload(bookmarkGeneration, 8000) && intField("chapter") == 1, "bookmark chapter reopened");
        int newPage = intField("pageIndex");
        require(newPage != page, "fixture must distinguish new layout from the saved page number");
        require("true".equals(evaluate("(() => {const e=document.querySelector('[data-cfi=\"" + loc.pathString()                + "\"]'); if(!e)return false; const w=document.createTreeWalker(e,NodeFilter.SHOW_TEXT);"
                + "let n, i=" + loc.offset + ";while(n=w.nextNode()){if(i<n.length){const r=document.createRange();"
                + "r.setStart(n,i);r.setEnd(n,i+1);const b=r.getBoundingClientRect();"
                + "return b.right>0&&b.left<innerWidth&&b.bottom>0&&b.top<innerHeight;}i-=n.length;}return false;})()")),
                "saved text offset must be visible without another jump");
        record("bookmark page=" + page + " -> " + newPage);
    }

    private void bookmarks() throws Exception {
        String key = EpubActivity.BOOKMARK_PREFIX + testBookId;
        android.content.SharedPreferences prefs = getTargetContext().getSharedPreferences("reader", android.content.Context.MODE_PRIVATE);
        int page = intField("pageIndex");
        require(page > 0 && intField("chapter") == 1, "bookmark fixture position");
        invoke("addBookmark");
        long deadline = SystemClock.uptimeMillis() + 3500;
        while (!prefs.contains(key) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(30);
        org.json.JSONArray entries = new org.json.JSONArray(prefs.getString(key, "[]"));
        require(entries.length() == 1 && !entries.getJSONObject(0).getString("anchor").isEmpty(), "text anchor written");
        invoke("addBookmark");
        invoke("showBookmarks");
        String label = "2 · " + ((String[]) field("titles"))[1] + " · 保存时第 " + (page + 1) + " 页";
        clickContentsNode("关闭");
        require(new org.json.JSONArray(prefs.getString(key, "[]")).length() == 1, "same anchor not duplicated");
        runOnMainSync(() -> activity.finish());
        waitForIdleSync();
        opensReader();
        invoke("load", 0, 0);
        require(awaitReady(8000) && intField("chapter") == 0, "moved away from bookmark");
        invoke("showBookmarks");
        clickContentsNode(label);
        clickContentsNode("跳转");
        require(awaitReady(8000) && intField("chapter") == 1 && intField("pageIndex") == page, "jump to saved page");
        invoke("showBookmarks");
        clickContentsNode(label);
        clickContentsNode("删除书签");
        contentsNode("暂无书签。在阅读菜单点「添加书签」保存当前位置。");
        require(!prefs.contains(key), "last bookmark deleted from storage");
        clickContentsNode("关闭");
    }

    private void searchContents() throws Exception {
        android.app.UiAutomation automation = getUiAutomation();
        android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(info);
        int beforeChapter = intField("chapter");
        int beforePage = intField("pageIndex");
        int beforeGeneration = intField("generation");
        long beforeX = number(evaluate("window.scrollX"));
        String[] titles = (String[]) field("titles");
        require(beforePage > 0 && titles.length == 2 && !titles[0].equals(titles[1]), "directory fixture sanity");
        View toc = (View) field("toc");
        tap(toc);
        setContentsQuery("OPENLEAF-no-match");
        contentsNode("未找到匹配章节");
        clickContentsNode("定位当前章");
        contentsNode("共 2 章");
        clickBoundChapter(titles[beforeChapter] + "  ● 当前", beforeChapter);
        returnToReaderAfterContents();
        require(intField("generation") == beforeGeneration && intField("pageIndex") == beforePage
                && number(evaluate("window.scrollX")) == beforeX, "selecting current chapter moved the reader");
        clickContentsNode("章节目录");
        setContentsQuery("  " + titles[1] + "  ");
        contentsNode("匹配 1 / 2 章");
        clickContentsNode("关闭");
        returnToReaderAfterContents();
        require(intField("generation") == beforeGeneration && intField("pageIndex") == beforePage
                && number(evaluate("window.scrollX")) == beforeX, "closing filtered contents moved the reader");
        clickContentsNode("章节目录");
        setContentsQuery(titles[1]);
        contentsNode("匹配 1 / 2 章");
        clickBoundChapter(titles[1], 1);
        boolean changed = awaitStateChange(beforeChapter, beforePage, 8_000L);
        int targetChapter = intField("chapter"), targetPage = intField("pageIndex");
        require(changed && targetChapter == 1 && targetPage == 0,
                "filtered row opened chapter=" + targetChapter + " page=" + targetPage + " ready=" + boolField("pageReady"));
        require(awaitReady(8_000L), "chapter 2 did not finish opening");
        returnToReaderAfterContents();
        clickContentsNode("章节目录");
        clickBoundChapter(titles[0], 0);
        require(awaitStateChange(1, 0, 8_000L) && intField("chapter") == beforeChapter,
                "unfiltered row failed to return to first chapter");
        require(awaitReady(8_000L), "chapter 1 did not finish opening");
        for (int page = 0; page < beforePage; page++) {
            invoke("turnPage", 1);
            require(awaitStateChange(beforeChapter, page, 8_000L), "could not move away from chapter start");
        }
        long outlineX = number(evaluate("window.scrollX"));
        require(outlineX > 0, "outline test must start away from chapter start");
        clickContentsNode("章节目录");
        clickContentsNode("本章提纲");
        contentsNode(titles[beforeChapter] + "\n\n原文摘取 · 无需联网\n\n1. ", true);
        clickContentsNode("关闭");
        returnToReaderAfterContents();
        require(intField("pageIndex") == beforePage && number(evaluate("window.scrollX")) == outlineX,
                "reading outline changed page");
        clickContentsNode("章节目录");
        clickContentsNode("本章提纲");
        clickContentsNode("跳到本章开头");
        require(awaitStateChange(beforeChapter, beforePage, 8_000L) && intField("chapter") == beforeChapter
                && intField("pageIndex") == 0 && number(evaluate("window.scrollX")) == 0,
                "outline start action did not return to the first page");
        for (int page = 0; page < beforePage; page++) {
            invoke("turnPage", 1);
            require(awaitStateChange(beforeChapter, page, 8_000L) && intField("pageIndex") == page + 1,
                    "could not restore fixture page for reflow check");
        }
        record("contents query 0/2 then 1/2, same-page close and current-row selection, selected chapter 1 page 0; outline close preserves page and jump returns to start");
    }

    private void returnToReaderAfterContents() {
        long deadline = SystemClock.uptimeMillis() + 3500;
        do {
            if (activity.hasWindowFocus()) return;
            SystemClock.sleep(70);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("directory did not return focus to reader");
    }

    private AccessibilityNodeInfo contentsNode(String label) {
        return contentsNode(label, false);
    }

    private AccessibilityNodeInfo contentsNode(String label, boolean prefix) {
        long deadline = SystemClock.uptimeMillis() + 3500;
        do {
            AccessibilityNodeInfo node = findContentsNode(getUiAutomation().getRootInActiveWindow(), label, prefix);
            if (node != null) return node;
            for (android.view.accessibility.AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
                node = findContentsNode(window.getRoot(), label, prefix);
                if (node != null) return node;
            }
            SystemClock.sleep(70);
        } while (SystemClock.uptimeMillis() < deadline);
        StringBuilder windows = new StringBuilder();
        for (android.view.accessibility.AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            windows.append(window.getTitle()).append('/').append(window.getType()).append(' ');
        }
        throw new AssertionError("missing contents control: " + label + "; windows=" + windows);
    }

    private static AccessibilityNodeInfo findContentsNode(AccessibilityNodeInfo node, String label) {
        return findContentsNode(node, label, false);
    }

    private static AccessibilityNodeInfo findContentsNode(AccessibilityNodeInfo node, String label, boolean prefix) {
        if (node == null) return null;
        CharSequence text = node.getText() == null ? "" : node.getText();
        if ((prefix ? text.toString().startsWith(label) : label.contentEquals(text))
                || (!prefix && label.contentEquals(node.getContentDescription() == null ? "" : node.getContentDescription()))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = findContentsNode(node.getChild(i), label, prefix);
            if (child != null) return child;
        }
        return null;
    }

    private void setContentsQuery(String query) {
        Bundle value = new Bundle();
        value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query);
        require(contentsNode("目录搜索框").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value), "set directory query");
    }

    private void clickBoundChapter(String label, int target) {
        runOnMainSync(() -> {
            android.app.AlertDialog dialog = readContentsDialog();
            require(dialog != null && dialog.isShowing(), "directory is not visible");
            android.widget.ListView list = (android.widget.ListView) findViewByDescription(dialog.getWindow().getDecorView(), "章节列表");
            require(list != null, "directory list missing");
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (!(row instanceof android.widget.TextView) || !label.contentEquals(((android.widget.TextView) row).getText())) continue;
                require(Integer.valueOf(target).equals(list.getItemAtPosition(list.getFirstVisiblePosition() + i)), "wrong bound chapter");
                require(row.performClick(), "chapter click listener missing");
                return;
            }
            throw new AssertionError("no bound row for " + label);
        });
    }

    private android.app.AlertDialog readContentsDialog() {
        try {
            Field field = EpubActivity.class.getDeclaredField("contentsDialog");
            field.setAccessible(true);
            return (android.app.AlertDialog) field.get(activity);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private View findViewByDescription(View view, String description) {
        if (description.equals(view.getContentDescription())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findViewByDescription(group.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** 共享底栏的更多设置直接展开高级排版，无需再次点击折叠开关。 */
    private void openAdvancedLayout() {
        clickContentsNode("排版与字号");
        clickContentsNode("更多排版与字体设置");
    }

    private void clickContentsNode(String label) {
        AccessibilityNodeInfo node = contentsNode(label);
        while (node != null && !node.isClickable()) node = node.getParent();
        require(node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK), "click directory control: " + label);
        waitForIdleSync();
    }

    private void tap(View target) { tap(target, .5f, .5f, 0); }

    private void tap(View target, float fx, float fy, long holdMillis) {
        int[] p = new int[2]; target.getLocationOnScreen(p);
        float x = p[0] + target.getWidth() * fx, y = p[1] + target.getHeight() * fy;
        long down = SystemClock.uptimeMillis();
        pointer(down, android.view.MotionEvent.ACTION_DOWN, x, y);
        if (holdMillis > 0) SystemClock.sleep(holdMillis);
        pointer(down, android.view.MotionEvent.ACTION_UP, x, y);
    }

    private void swipeLeft(View target) { swipe(target, .78f, .5f, .22f, .5f); }

    private void swipe(View target, float x1, float y1, float x2, float y2) {
        int[] p = new int[2]; target.getLocationOnScreen(p);
        float x = p[0] + target.getWidth() * x1, y = p[1] + target.getHeight() * y1;
        float dx = target.getWidth() * (x2 - x1), dy = target.getHeight() * (y2 - y1);
        long down = SystemClock.uptimeMillis();
        pointer(down, android.view.MotionEvent.ACTION_DOWN, x, y);
        for (int i = 1; i <= 5; i++) {
            SystemClock.sleep(25L);
            pointer(down, android.view.MotionEvent.ACTION_MOVE, x + dx * i / 5, y + dy * i / 5);
        }
        pointer(down, android.view.MotionEvent.ACTION_UP, x + dx, y + dy);
    }

    private void pointer(long down, int action, float x, float y) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }

    private java.util.Map<String, ?> oldStyles;

    private void assertRenderedFont(int font) throws Exception {
        WebView view = web();
        int[] scale = new int[1];
        runOnMainSync(() -> scale[0] = view.getSettings().getTextZoom());
        String css = unquote(evaluate("getComputedStyle(document.body).fontSize"));
        require(intField("font") == font && css.endsWith("px")
                        && Math.abs(Double.parseDouble(css.substring(0, css.length() - 2)) - font * scale[0] / 100.0) < .15,
                "unexpected rendered font: app=" + font + ", WebView zoom=" + scale[0] + ", computed=" + css);
    }

    private void volumeKeys() throws Exception {
        String key = "epubVolumeKeys";
        boolean hadValue = prefs.contains(key), oldValue = prefs.getBoolean(key, false);
        int down = android.view.KeyEvent.KEYCODE_VOLUME_DOWN, up = android.view.KeyEvent.KEYCODE_VOLUME_UP;
        try {
            prefs.edit().remove(key).apply();
            setBooleanField("paged", true);
            int generation = intField("generation");
            invoke("reloadCurrent");
            require(awaitReload(generation, 15_000), "volume fixture reload");
            if (intField("chapter") == 0) {
                generation = intField("generation");
                invoke("load", 1, 0);
                require(awaitReload(generation, 15_000), "volume fixture alternate chapter");
            }
            generation = intField("generation");
            invoke("load", 0, 0);
            require(awaitReload(generation, 15_000), "volume fixture chapter start");
            long deadline = SystemClock.uptimeMillis() + 5000;
            while (intField("pageIndex") != 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            require(intField("pageIndex") == 0 && intField("pageCount") > 1, "volume fixture needs two pages");
            openAdvancedLayout();
            require(!prefs.getBoolean(key, false), "EPUB volume keys default on");
            clickContentsNode("音量键翻页");
            require(prefs.getBoolean(key, false), "volume switch did not persist");
            sendKeyDownUpSync(down);
            require(intField("pageIndex") == 0, "volume key moved page in dialog");
            clickContentsNode("完成");
            returnToReaderAfterContents();
            int chapter = intField("chapter");
            sendKeyDownUpSync(down);
            require(awaitStateChange(chapter, 0, 5000) && intField("pageIndex") == 1, "volume down did not advance one page");
            sendKeyDownUpSync(up);
            require(awaitStateChange(chapter, 1, 5000) && intField("pageIndex") == 0, "volume up did not return one page");
            setBooleanField("paged", false);
            generation = intField("generation");
            invoke("reloadCurrent");
            require(awaitReload(generation, 15_000), "volume scroll fixture reload");
            WebView volumeView = web();
            runOnMainSync(() -> volumeView.scrollTo(0, 0));
            sendKeyDownUpSync(down);
            deadline = SystemClock.uptimeMillis() + 5000;
            while (web().getScrollY() == 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            require(web().getScrollY() > 0 && intField("chapter") == chapter, "volume down did not scroll within chapter");
            sendKeyDownUpSync(up);
            deadline = SystemClock.uptimeMillis() + 5000;
            while (web().getScrollY() != 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            require(web().getScrollY() == 0, "volume up did not scroll back");
            openAdvancedLayout();
            clickContentsNode("音量键翻页");
            require(!prefs.getBoolean(key, true), "volume switch did not turn off");
            clickContentsNode("完成");
            returnToReaderAfterContents();
            sendKeyDownUpSync(down);
            SystemClock.sleep(350);
            require(web().getScrollY() == 0 && intField("chapter") == chapter, "disabled volume key moved the reader");
        } finally {
            android.content.SharedPreferences.Editor edit = prefs.edit();
            if (hadValue) edit.putBoolean(key, oldValue); else edit.remove(key);
            edit.apply();
        }
    }

    private void typesettingPanel() throws Exception {
        setBooleanField("paged", true);
        int before = intField("generation");
        invoke("reloadCurrent");
        require(awaitReload(before, 15_000L), "paged fixture reload failed");
        int initialPage = intField("pageIndex"), initialChapter = intField("chapter");
        invoke("turnPage", initialPage > 1 ? -1 : 1);
        require(awaitStateChange(initialChapter, initialPage, 5_000L), "could not establish anchor for panel test");
        int chapter = intField("chapter"), oldFont = intField("font");
        int larger = oldFont <= 28 ? 1 : -1;
        String step = larger > 0 ? "增大字号" : "减小字号";
        int oldTheme = intField("theme");
        boolean oldCss = boolField("bookCss");
        // 墨水屏：先把共享开关归零到「关」再打开面板，让面板里的 Switch 与内存态一致。
        prefs.edit().putBoolean("readerEinkMode", false).apply();
        setBooleanField("einkMode", false);
        invoke("refreshPalette");
        openAdvancedLayout();
        int generation = intField("generation");
        clickContentsNode(step);
        require(awaitReload(generation, 15_000), "first font adjustment did not reflow");
        assertRenderedFont(oldFont + 2 * larger);
        generation = intField("generation");
        clickContentsNode(step);
        require(awaitReload(generation, 15_000), "second adjustment required reopening panel");
        assertRenderedFont(oldFont + 4 * larger);
        generation = intField("generation");
        clickContentsNode("切换主题");
        require(awaitReload(generation, 15_000) && oldTheme != intField("theme"), "theme did not change");
        generation = intField("generation");
        clickContentsNode(activity.getString(R.string.reader_original_style));
        require(awaitReload(generation, 15_000) && oldCss != boolField("bookCss"), "publisher CSS did not toggle");
        // 墨水屏：同一面板内切换后必须重渲染成纯黑白并写回共享开关；关闭后回到原主题颜色。
        String themedColor = unquote(evaluate("getComputedStyle(document.body).color"));
        String themedBackground = unquote(evaluate("getComputedStyle(document.body).backgroundColor"));
        generation = intField("generation");
        clickContentsNode("墨水屏模式（纯黑白、关动画）");
        require(awaitReload(generation, 15_000), "e-ink toggle did not reflow");
        require(prefs.getBoolean("readerEinkMode", false), "e-ink switch not persisted");
        require("rgb(0, 0, 0)".equals(unquote(evaluate("getComputedStyle(document.body).color")))
                        && "rgb(255, 255, 255)".equals(unquote(evaluate("getComputedStyle(document.body).backgroundColor"))),
                "e-ink page is not pure black on white: "
                        + evaluate("getComputedStyle(document.body).color") + " / "
                        + evaluate("getComputedStyle(document.body).backgroundColor"));
        generation = intField("generation");
        clickContentsNode("墨水屏模式（纯黑白、关动画）");
        require(awaitReload(generation, 15_000), "e-ink restore did not reflow");
        require(!prefs.getBoolean("readerEinkMode", true), "e-ink switch not cleared");
        require(themedColor.equals(unquote(evaluate("getComputedStyle(document.body).color")))
                        && themedBackground.equals(unquote(evaluate("getComputedStyle(document.body).backgroundColor"))),
                "closing e-ink must restore the theme palette exactly");
        generation = intField("generation");
        prefs.edit().putInt("epub_layout_line", 2).putInt("epub_layout_paragraph", 2)
                .putInt("epub_layout_margin", 0).apply();
        invoke("requestStyleReload");
        require(awaitReload(generation, 15_000), "layout settings did not reflow");
        String rules = unquote(evaluate("document.querySelector('style').textContent"));
        require(rules.contains("line-height:1.95!important") && rules.contains("margin-block-end:1.45em!important")
                        && rules.contains("column-width:calc(100vw - 16px);column-gap:16px"), "layout rules missing");
        require("8px".equals(unquote(evaluate("getComputedStyle(document.body).paddingLeft")))
                        && "16px".equals(unquote(evaluate("getComputedStyle(document.querySelector('main')).columnGap"))),
                "paged margins did not reach WebView computed layout");
        clickContentsNode("完成");
        returnToReaderAfterContents();
        require(chapter == intField("chapter") && intField("pageIndex") > 0, "typesetting lost position");
        require(prefs.getInt("fontSize", 0) == oldFont + 4 * larger && prefs.getBoolean("epubBookCss_" + testBookId, oldCss) != oldCss,
                "style preferences not persisted");
        invoke("save");
        waitForAnchor(5_000L);
        int savedPage = intField("pageIndex"), savedTheme = intField("theme");
        require(parseCfi(stringField("savedCfi")) != null, "no anchor saved after typesetting");
        runOnMainSync(activity::finish);
        waitForIdleSync();
        opensReader();
        require(chapter == intField("chapter") && intField("pageIndex") == savedPage,
                "reopen lost position: " + savedPage + " -> " + intField("pageIndex"));
        require(intField("font") == oldFont + 4 * larger && intField("theme") == savedTheme && boolField("bookCss") != oldCss,
                "reopen lost style preferences");
    }

    private void fontReflowKeepsCfi() throws Exception {
        invoke("save");
        waitForAnchor(5_000L);
        anchorBeforeReflow = stringField("savedCfi");
        require(parseCfi(anchorBeforeReflow) != null, "save did not produce a valid CFI: " + anchorBeforeReflow);
        long capturedOffset = number(evaluate("(window.__openleafReader.capture()||{}).offset||0"));
        require(capturedOffset > 0, "capture must retain a non-zero offset inside a long paragraph: " + capturedOffset);
        int oldFont = intField("font");
        setIntField("font", Math.min(32, oldFont + 6));
        int oldGeneration = intField("generation");
        invoke("reloadCurrent");
        require(awaitReload(oldGeneration, 15_000L), "font reflow did not become ready");
        waitForAnchor(3_000L);
        String after = stringField("savedCfi");
        EpubCfi.Location beforeLoc = parseCfi(anchorBeforeReflow);
        EpubCfi.Location afterLoc = parseCfi(after);
        require(afterLoc != null, "font reflow lost CFI: " + after);
        require(afterLoc.spineIndex == beforeLoc.spineIndex, "font reflow moved CFI to another chapter");
        require(sameOrNearPath(beforeLoc.path, afterLoc.path),
                "font reflow moved CFI too far: " + anchorBeforeReflow + " -> " + after);
        record("cfi=" + shortCfi(anchorBeforeReflow) + " -> " + shortCfi(after));
    }

    private void crossesChapter() throws Exception {
        int chapterBefore = intField("chapter");
        int count = Math.toIntExact(number(evaluate("window.__openleafReader.count()")));
        require(count > 1, "fixture chapter must have at least two pages");
        // Branch coverage must not depend on the number of pages at this font/viewport.
        int penultimate = count - 2;
        evaluate("window.__openleafReader.go(" + penultimate + ")");
        require(number(evaluate("window.__openleafReader.index()")) == penultimate, "could not position at penultimate page");
        setIntField("pageIndex", penultimate);
        setIntField("pageCount", count);
        tap(web(), .82f, .5f, 0);
        require(awaitStateChange(chapterBefore, penultimate, 5_000L), "tap did not reach last page");
        require(intField("chapter") == chapterBefore && intField("pageIndex") == count - 1,
                "tap from the penultimate page must reach the last page without crossing");
        swipeLeft(web());
        require(awaitStateChange(chapterBefore, count - 1, 8_000L) && intField("chapter") == chapterBefore + 1,
                "swipe did not cross into next chapter: " + intField("chapter"));
        require(intField("pageIndex") == 0 && number(evaluate("window.scrollX")) == 0,
                "next chapter must start at the first page");
        int nextChapter = intField("chapter");
        tap(web(), .18f, .5f, 0);
        require(awaitStateChange(nextChapter, 0, 8_000L) && intField("chapter") == chapterBefore,
                "tap from the first page did not return to prior chapter: " + intField("chapter"));
        int returnedCount = intField("pageCount");
        require(intField("pageIndex") == returnedCount - 1,
                "return must land on previous chapter last page, got " + intField("pageIndex")
                        + "/" + returnedCount);
        record("chapter " + nextChapter + " -> " + chapterBefore + " last=" + (returnedCount - 1)
                + " tested chapter count=" + count);
    }

    private void layoutAndLastLine() throws Exception {
        WebView view = web();
        int[] bounds = viewAndFooterBounds();
        require(bounds[1] >= 0, "footer was not found in activity layout");
        require(bounds[0] > bounds[1], "footer must overlay the fixed WebView stage");
        tap(view);
        awaitChrome(false);
        String[] parts = evaluate("(function(){var all=document.querySelectorAll('#epub-content *'),b=null;"
                + "for(var i=0;i<all.length;i++){var e=all[i],t=(e.innerText||e.textContent||'').trim();"
                + "if(!t)continue;var rs=document.createRange();rs.selectNodeContents(e);var q=rs.getClientRects();"
                + "if(q.length)b=q[q.length-1];}if(!b)return '0|0|0|0|'+innerWidth+'|'+innerHeight;"
                + "return b.left+'|'+b.right+'|'+b.top+'|'+b.bottom+'|'+innerWidth+'|'+innerHeight;})()").split("\\|");
        require(parts.length == 6, "invalid final text rect");
        float left = Float.parseFloat(parts[0]), right = Float.parseFloat(parts[1]);
        float top = Float.parseFloat(parts[2]), bottom = Float.parseFloat(parts[3]);
        float width = Float.parseFloat(parts[4]), height = Float.parseFloat(parts[5]);
        require(bottom > 0 && top < height && bottom <= height + 2,
                "last line is outside visible vertical area: " + join(parts));
        require(left >= -2 && right <= width + 2,
                "last line has horizontal blank/overflow: " + join(parts));
        record("webBottom=" + bounds[0] + " overlayFooterTop=" + bounds[1]
                + " lastRect=" + join(parts) + " measured=" + view.getWidth() + "x" + view.getHeight());
        tap(view);
        awaitChrome(true);
    }

    private void fullscreen() throws Exception {
        int chapter = intField("chapter"), page = intField("pageIndex"), count = intField("pageCount");
        int height = web().getHeight(), width = web().getWidth();
        String snapshot = evaluate("[innerWidth,innerHeight,scrollX,scrollY,JSON.stringify(window.__openleafReader.capture())].join('|')");
        require(boolField("chromeVisible"), "chrome should start visible");
        for (int i = 0; i < 6; i++) {
            tap(web());
            awaitChrome(i % 2 != 0);
            require(web().getHeight() == height && web().getWidth() == width,
                    "overlay toggle resized the reading viewport at iteration " + i);
            require(intField("chapter") == chapter && intField("pageIndex") == page
                    && intField("pageCount") == count, "overlay toggle changed chapter/page state");
            require(snapshot.equals(evaluate("[innerWidth,innerHeight,scrollX,scrollY,JSON.stringify(window.__openleafReader.capture())].join('|')")),
                    "overlay toggle changed CSS geometry, scroll or CFI");
        }
        record("fixed viewport=" + width + "x" + height + " page=" + page + "/" + count
                + " preserved through six chrome toggles; " + snapshot);
    }

    private void awaitChrome(boolean visible) throws Exception {
        long end = SystemClock.uptimeMillis() + 5_000L;
        while (SystemClock.uptimeMillis() < end) {
            if (boolField("chromeVisible") == visible && !boolField("turning")
                    && ((View) field("footer")).getVisibility() == (visible ? View.VISIBLE : View.INVISIBLE)) {
                SystemClock.sleep(300L);
                return;
            }
            SystemClock.sleep(50L);
        }
        throw new AssertionError("chrome did not settle to " + visible);
    }

    private void selection() throws Exception {
        // Use a real glyph on the first page, accounting for the device CSS viewport scale.
        evaluate("window.__openleafReader.go(0)");
        String[] point = evaluate("(function(){var p=document.querySelector('#epub-content p');"
                + "var r=document.createRange();r.setStart(p.firstChild,2);r.setEnd(p.firstChild,3);"
                + "var b=r.getBoundingClientRect();return ((b.left+b.width/2)/innerWidth)+'|'"
                + "+((b.top+b.height/2)/innerHeight);})()").split("\\|");
        float x = Float.parseFloat(point[0]), y = Float.parseFloat(point[1]);
        require(x > 0 && x < 1 && y > 0 && y < 1, "glyph not in viewport");
        tap(web(), x, y, 0);
        require(number(evaluate("window.getSelection().toString().length")) == 0, "short tap selected text");
        tap(web(), x, y, android.view.ViewConfiguration.getLongPressTimeout() + 250L);
        require(number(evaluate("window.getSelection().toString().length")) > 0, "long press did not select text");
        evaluate("window.getSelection().removeAllRanges();true");
        android.view.ActionMode mode = (android.view.ActionMode) field("selectionMode");
        if (mode != null) runOnMainSync(mode::finish);
    }

    private void scrollMode() throws Exception {
        setBooleanField("paged", false);
        int oldGeneration = intField("generation");
        invoke("reloadCurrent");
        require(awaitReload(oldGeneration, 15_000L), "scroll-mode reload did not become ready");
        require("true".equals(evaluate("document.body.innerText.indexOf('OPENLEAF_EPUB_FIXTURE')>=0")),
                "scroll-mode reload lost fixture text");
        int chapter = intField("chapter");
        evaluate("window.scrollTo(0,0);true");
        swipe(web(), .5f, .78f, .5f, .22f);
        long y = waitForScrollY(4_000L);
        require(y > 0 && intField("chapter") == chapter, "ordinary swipe must scroll inside its chapter: " + y);
        // Stop the prior fling before measuring native and CSS positions at the next DOWN.
        SystemClock.sleep(700L);
        evaluate("window.scrollTo(0,document.scrollingElement.scrollHeight/2);true");
        long middle = number(evaluate("window.scrollY"));
        tap(web(), .5f, .78f, 0);
        long afterDown = awaitScrollFrom(middle, 1);
        require(afterDown > middle && intField("chapter") == chapter, "bottom tap must scroll within chapter");
        afterDown = awaitStableScrollY(afterDown);
        tap(web(), .5f, .22f, 0);
        long afterUp = awaitScrollFrom(afterDown, -1);
        require(afterUp < afterDown && intField("chapter") == chapter, "top tap must scroll within chapter: " + afterDown + " -> " + afterUp);
        evaluate("window.scrollTo(0,document.scrollingElement.scrollHeight);true");
        WebView view = web();
        SystemClock.sleep(120L);
        String css = evaluate("[window.scrollY,document.scrollingElement.clientHeight,document.scrollingElement.scrollHeight].join('|')");
        String[] nativeEdge = new String[1];
        runOnMainSync(() -> nativeEdge[0] = view.getScrollY() + "|" + view.canScrollVertically(1));
        swipe(view, .5f, .78f, .5f, .22f);
        require(awaitStateChange(chapter, 0, 8_000L) && intField("chapter") == chapter + 1,
                "upward swipe from chapter end must advance (CSS y|viewport|range=" + css
                        + ", native y|can scroll down=" + nativeEdge[0] + ")");
        require(number(evaluate("window.scrollY")) == 0, "next chapter must start at the top");
        swipe(web(), .5f, .22f, .5f, .78f);
        require(awaitStateChange(chapter + 1, 0, 8_000L) && intField("chapter") == chapter,
                "downward swipe from chapter start must return");
        require("true".equals(evaluate("window.scrollY + document.scrollingElement.clientHeight"
                + " >= document.scrollingElement.scrollHeight - 2")), "previous chapter must open at the bottom");
        record("scrollY=" + y + " and both scroll chapter edges crossed");
    }

    private boolean awaitReady(long timeout) {
        long end = SystemClock.uptimeMillis() + timeout;
        while (SystemClock.uptimeMillis() < end) {
            try {
                if (boolField("pageReady") && web() != null && web().getWidth() > 0) return true;
            } catch (Exception ignored) { }
            SystemClock.sleep(50L);
        }
        return false;
    }

    private boolean awaitReload(int oldGeneration, long timeout) {
        long end = SystemClock.uptimeMillis() + timeout;
        while (SystemClock.uptimeMillis() < end) {
            try {
                if (intField("generation") > oldGeneration && boolField("pageReady")
                        && web() != null && web().getWidth() > 0) return true;
            } catch (Exception ignored) { }
            SystemClock.sleep(50L);
        }
        return false;
    }

    private boolean awaitStateChange(int oldChapter, int oldPage, long timeout) {
        long end = SystemClock.uptimeMillis() + timeout;
        while (SystemClock.uptimeMillis() < end) {
            try {
                if (boolField("pageReady") && (intField("chapter") != oldChapter || intField("pageIndex") != oldPage)) return true;
            } catch (Exception ignored) { }
            SystemClock.sleep(35L);
        }
        return false;
    }

    private void waitForAnchor(long timeout) {
        long end = SystemClock.uptimeMillis() + timeout;
        while (SystemClock.uptimeMillis() < end) {
            try { if (parseCfi(stringField("savedCfi")) != null) return; } catch (Exception ignored) { }
            SystemClock.sleep(60L);
        }
    }

    private long awaitScrollFrom(long previous, int direction) throws Exception {
        long end = SystemClock.uptimeMillis() + 4_000L;
        do {
            long y = number(evaluate("window.scrollY"));
            if (Long.compare(y, previous) == direction) return y;
            SystemClock.sleep(50L);
        } while (SystemClock.uptimeMillis() < end);
        return previous;
    }

    private long awaitStableScrollY(long previous) throws Exception {
        long end = SystemClock.uptimeMillis() + 4_000L;
        int stable = 0;
        do {
            SystemClock.sleep(60L);
            long y = number(evaluate("window.scrollY"));
            stable = y == previous ? stable + 1 : 0;
            if (stable >= 4) return y;
            previous = y;
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("scroll did not settle");
    }

    private long waitForScrollY(long timeout) throws Exception {
        long end = SystemClock.uptimeMillis() + timeout;
        long value = 0;
        while (SystemClock.uptimeMillis() < end) {
            value = number(evaluate("window.scrollY"));
            if (value > 0) return value;
            SystemClock.sleep(80L);
        }
        return value;
    }

    private WebView web() throws Exception { return (WebView) field("web"); }

    private Object field(String name) throws Exception {
        final AtomicReference<Object> result = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                Field f = EpubActivity.class.getDeclaredField(name);
                f.setAccessible(true); result.set(f.get(activity));
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new Exception("read field " + name, error.get());
        return result.get();
    }

    private void setIntField(String name, int value) throws Exception { setField(name, Integer.valueOf(value)); }
    private void setBooleanField(String name, boolean value) throws Exception { setField(name, Boolean.valueOf(value)); }
    private void setField(String name, Object value) throws Exception {
        final AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                Field f = EpubActivity.class.getDeclaredField(name);
                f.setAccessible(true); f.set(activity, value);
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new Exception("write field " + name, error.get());
    }

    private int intField(String name) throws Exception { return ((Number) field(name)).intValue(); }
    private boolean boolField(String name) throws Exception { return ((Boolean) field(name)).booleanValue(); }
    private String stringField(String name) throws Exception { Object value = field(name); return value == null ? "" : String.valueOf(value); }

    private void invoke(String name, Object... args) throws Exception {
        final AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                Method selected = null;
                for (Method method : EpubActivity.class.getDeclaredMethods()) {
                    if (!method.getName().equals(name) || method.getParameterTypes().length != args.length) continue;
                    selected = method; break;
                }
                if (selected == null) throw new NoSuchMethodException(name);
                selected.setAccessible(true); selected.invoke(activity, args);
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new Exception("invoke " + name, error.get());
    }

    private String evaluate(String script) throws Exception {
        WebView view = web();
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<String> value = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                view.evaluateJavascript("(function(){try{return " + script + ";}catch(e){return 'ERR:'+e;}})()",
                        result -> { value.set(unquote(result)); done.countDown(); });
            } catch (Throwable t) { error.set(t); done.countDown(); }
        });
        if (!done.await(5L, TimeUnit.SECONDS)) throw new Exception("evaluateJavascript timeout");
        if (error.get() != null) throw new Exception("evaluateJavascript failed", error.get());
        return value.get() == null ? "" : value.get();
    }

    private String unquote(String value) {
        if (value == null || value.length() < 2 || value.charAt(0) != '"' || value.charAt(value.length() - 1) != '"') return value;
        String body = value.substring(1, value.length() - 1);
        return body.replace("\\\\", "\\").replace("\\\"", "\"").replace("\\n", "\n").replace("\\r", "\r");
    }

    private int[] viewAndFooterBounds() throws Exception {
        WebView view = web();
        Object footerObject = field("footer");
        final AtomicReference<int[]> result = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                int[] where = new int[2]; view.getLocationOnScreen(where);
                int webBottom = where[1] + view.getHeight();
                int footerTop = -1;
                if (footerObject instanceof View) {
                    int[] footerWhere = new int[2];
                    View footer = (View) footerObject; footer.getLocationOnScreen(footerWhere);
                    footerTop = footerWhere[1];
                }
                result.set(new int[]{webBottom, footerTop});
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new Exception("read WebView/footer bounds", error.get());
        return result.get();
    }

    private static EpubCfi.Location parseCfi(String value) { return EpubCfi.parse(value); }
    private static boolean sameOrNearPath(int[] a, int[] b) {
        if (a == null || b == null || a.length == 0 || b.length == 0) return false;
        int common = 0;
        while (common < a.length && common < b.length && a[common] == b[common]) common++;
        return common >= Math.max(1, Math.min(a.length, b.length) - 1);
    }
    private static String shortCfi(String value) { return value == null ? "" : value.length() <= 42 ? value : value.substring(0, 42); }
    private static long number(String text) { try { return Math.round(Double.parseDouble(text.trim())); } catch (Exception e) { return -1; } }
    private static String join(String[] values) { return String.join("|", values); }

    private void check(String name, Check body) throws Exception {
        status("START check: " + name);
        try {
            body.run();
            passed++;
            String line = "PASS " + passed + "  " + name;
            report.append(line).append('\n');
            status(line);
        } catch (Throwable error) {
            report.append("FAIL  ").append(name).append(" -> ").append(error).append('\n');
            status("FAIL check: " + name + " -> " + error);
            throw error;
        }
    }

    private void status(String message) {
        Bundle update = new Bundle();
        update.putString("stream", message + "\n");
        sendStatus(0, update);
    }

    private void record(String detail) {
        report.append("      ").append(detail).append('\n');
        status("      " + detail);
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    private void cleanup() throws Exception {
        Throwable failure = cleanupStep(null, () -> {
            if (activity != null) runOnMainSync(activity::finish);
        });
        SystemClock.sleep(250L);
        failure = cleanupStep(failure, () -> {
            if (testBookId != null) {
                BookStore store = new BookStore(getTargetContext());
                BookStore.Book book = store.find(testBookId);
                if (book != null) store.remove(book);
                boolean committed = getTargetContext().getSharedPreferences("reader", 0).edit()
                        .remove("epub_chapter_" + testBookId).remove("epub_scroll_" + testBookId)
                        .remove("epub_page_" + testBookId).remove("epubCfi_" + testBookId)
                        .remove("epubBookCss_" + testBookId).commit();
                if (!committed) throw new java.io.IOException("Could not remove EPUB fixture preferences");
            }
        });
        failure = cleanupStep(failure, () -> {
            if (prefs != null) {
                SharedPreferences.Editor editor = prefs.edit();
                if (hadPagedPreference) editor.putBoolean("epub_paged", oldPagedPreference);
                else editor.remove("epub_paged");
                for (String key : new String[]{"fontSize", "theme", ThemeResolver.KEY_FOLLOW, "readerEinkMode",
                         "epub_layout_line", "epub_layout_paragraph", "epub_layout_margin"}) {
                    Object prior = oldStyles == null ? null : oldStyles.get(key);
                    if (prior instanceof Integer) editor.putInt(key, (Integer) prior);
                    else if (prior instanceof Boolean) editor.putBoolean(key, (Boolean) prior);
                    else editor.remove(key);
                }
                if (!editor.commit()) throw new java.io.IOException("Could not restore reader preferences");
            }
        });
        for (File file : new File[]{packageFile, fixture, fixtureDir}) {
            failure = cleanupStep(failure, () -> {
                if (file != null && file.exists() && !file.delete()) {
                    throw new java.io.IOException("Could not delete EPUB test fixture: " + file);
                }
            });
        }
        if (failure != null) throw new Exception("EPUB test cleanup failed", failure);
    }

    private static Throwable cleanupStep(Throwable failure, Check step) {
        try {
            step.run();
        } catch (Throwable error) {
            if (failure == null) return error;
            failure.addSuppressed(error);
        }
        return failure;
    }

    private static byte[] epubBytes() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            byte[] mime = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry mimetype = new ZipEntry("mimetype");
            mimetype.setMethod(ZipEntry.STORED); mimetype.setSize(mime.length);
            CRC32 crc = new CRC32(); crc.update(mime); mimetype.setCrc(crc.getValue());
            zip.putNextEntry(mimetype); zip.write(mime); zip.closeEntry();
            put(zip, "META-INF/container.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                    + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                    + "</rootfiles></container>");
            put(zip, "OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"bookid\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"bookid\">openleaf-webview-check</dc:identifier>"
                    + "<dc:title>OpenLeaf WebView fixture</dc:title><dc:language>zh</dc:language></metadata>"
                    + "<manifest><item id=\"one\" href=\"chapter1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    + "<item id=\"two\" href=\"chapter2.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    + "<item id=\"pixel\" href=\"images/中文 空格.png\" media-type=\"image/png\"/></manifest>"
                    + "<spine><itemref idref=\"one\"/><itemref idref=\"two\"/></spine></package>");
            put(zip, "OEBPS/chapter1.xhtml", chapter(1));
            put(zip, "OEBPS/chapter2.xhtml", chapter(2));
            zip.putNextEntry(new ZipEntry("OEBPS/images/中文 空格.png")); zip.write(pixelPng()); zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String value) throws Exception {
        put(zip, name, value.getBytes(StandardCharsets.UTF_8));
    }
    private static void put(ZipOutputStream zip, String name, byte[] value) throws Exception {
        zip.putNextEntry(new ZipEntry(name)); zip.write(value); zip.closeEntry();
    }
    private static String chapter(int number) {
        StringBuilder body = new StringBuilder();
        body.append("<p>&#160;&#160;");
        for (int i = 0; i < 500; i++) body.append("OPENLEAF_EPUB_FIXTURE 长段落锚点 ").append(number).append('-').append(i).append("。这段文字用于验证跨页 offset。 ");
        body.append("</p>");
        body.append("<h1>OPENLEAF_EPUB_FIXTURE 第").append(number).append("章</h1>");
        body.append("<p><b>甲</p>乙</b>");
        body.append("<p>OPENLEAF_EPUB_FIXTURE anchor chapter ").append(number).append(".</p>");
        body.append("<figure><img src=\"images/中文 空格.png\" alt=\"fixture image\"/><figcaption>合成图像</figcaption></figure>");
        for (int i = 0; i < 150; i++) {
            body.append("<p>这是用于 Android WebView 分页回归的长段落 ").append(number).append('-').append(i)
                    .append("。它故意包含足够多的连续文字，用来产生多个 CSS columns，并验证跨页、跨章、底栏遮挡、最后一行可读以及字号变化后的结构锚点。OPENLEAF_EPUB_FIXTURE ")
                    .append("本段还保留一段很长的句子：分页不应裁掉文字，也不应产生横向多出的空白。 </p>");
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>第"
                + number + "章</title></head><body>" + body + "</body></html>";
    }
    private static byte[] pixelPng() {
        return new byte[]{(byte)137,80,78,71,13,10,26,10,0,0,0,13,73,72,68,82,0,0,0,1,0,0,0,1,8,6,0,0,0,31,21,(byte)196,(byte)137,
                0,0,0,13,73,68,65,84,120,(byte)156,99,96,96,96,0,0,0,4,0,1,(byte)232,38,5,(byte)155,0,0,0,0,73,69,78,68,(byte)174,66,96,(byte)130};
    }
}
