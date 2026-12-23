package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.text.LineBreakConfig;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ReplacementSpan;
import android.text.style.ScaleXSpan;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

import com.facebook.react.bridge.Promise;

import org.json.JSONObject;
import org.openleaf.reader.core.DisplayReplacements;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * SDK-only device checks. Configure defaultConfig.testInstrumentationRunner to this class,
 * then build/install the -PlocalReaderQa debug target and its androidTest APK.
 * This runner intentionally refuses the production application ID.
 * Results are emitted as instrumentation stream/status records; no JUnit/AndroidX needed.
 * Reflective activity hooks exercise the real listeners/renderers without touch-coordinate tests.
 * Not covered: OEM visual judgement, long-press handle dragging, TalkBack and cold-open benchmarks.
 */
public final class EpubOptimizationInstrumentation extends Instrumentation {
    private static final long TIMEOUT_MS = 30000;
    private final StringBuilder report = new StringBuilder();
    private final List<Activity> activities = new ArrayList<>();
    private final List<BookStore.Book> createdBooks = new ArrayList<>();
    private final Set<String> preexistingBooks = new HashSet<>();
    private final List<File> providerFixtures = new ArrayList<>();
    private Context target;
    private BookStore store;
    private SharedPreferences prefs;
    private Map<String, ?> originalPreferences;
    private File fixtures;
    private int passed;
    private int failed;
    private boolean backOnly;
    private String onlyCheck;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        Object backOnlyArgument = arguments == null ? null : arguments.get("backOnly");
        backOnly = backOnlyArgument instanceof Boolean
                ? (Boolean) backOnlyArgument : Boolean.parseBoolean(String.valueOf(backOnlyArgument));
        onlyCheck = arguments == null ? null : arguments.getString("only");
        start();
    }

    @Override public void onStart() {
        try {
            target = getTargetContext();
            require(target.getPackageName().equals("org.openleaf.reader.localreaderqa"),
                    "runner requires the isolated .localreaderqa target");
            ReaderDeviceTestSupport.foreground(this);
            waitForIdleSync();
            prefs = target.getSharedPreferences("reader", Context.MODE_PRIVATE);
            originalPreferences = new HashMap<>(prefs.getAll());
            store = new BookStore(target);
            for (BookStore.Book book : store.all()) preexistingBooks.add(book.id);
            fixtures = new File(target.getCacheDir(), "epub-optimization-" + UUID.randomUUID());
            require(fixtures.mkdir(), "create private fixture directory");
            prefs.edit().putInt("fontSize", 22).putInt("typo_font", 22).putInt("theme", 0)
                    .putBoolean("themeFollowSystem", false).putBoolean("readerEinkMode", false)
                    .putBoolean("epub_paged", true).putInt("epubPageMotion", 0)
                    .putBoolean(CjkTypography.PUNCT_COMPACT, false)
                    .putBoolean(CjkTypography.CJK_LATIN_SPACE, false)
                    .putBoolean(CjkTypography.STRICT_LINE_BREAK, false).commit();
            if ("txtUnderline".equals(onlyCheck)) {
                check("TXT underline through selection menu", this::txtUnderline);
            } else if (onlyCheck != null && !onlyCheck.isBlank()) {
                throw new AssertionError("unsupported focused check: " + onlyCheck);
            } else if (backOnly) {
                check("EPUB Back closes inline panels and restores hidden toolbar", this::epubBackBehavior);
                check("TXT Back restores hidden toolbar before leaving reader", this::readerBackBehavior);
            } else {
                check("native background errors settle their React Native promise", this::nativePromiseSettlement);
                check("a saturated shelf executor rejects immediately", this::nativeLibraryExecutorSaturation);
                check("native spans, measurement, selection and reflow", this::nativeSpans);
                check("real EPUB WebView, settings, CFI and per-book isolation", this::epubActivity);
                check("EPUB underline persisted and painted after reopen", this::epubUnderline);
                check("EPUB cross-element underline without CSS Highlights", this::epubUnderlineFallback);
                check("EPUB progress fallback and reopen", this::epubProgress);
                check("TXT underline through selection menu", this::txtUnderline);
                check("real TXT ReaderActivity draft/apply/render", this::readerActivity);
            }
        } catch (Throwable error) {
            failure("runner setup", error);
        } finally {
            try { cleanup(); } catch (Throwable error) { failure("cleanup", error); }
            log("RESULT passed=" + passed + " failed=" + failed + " API=" + Build.VERSION.SDK_INT);
            log("MANUAL: visual font quality, selection handle gestures, OEM/WebView matrix and cold-open timing.");
            Bundle result = new Bundle();
            result.putString("stream", report.toString());
            result.putInt("passed", passed);
            result.putInt("failed", failed);
            finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private void nativePromiseSettlement() throws Exception {
        CountDownLatch settled = new CountDownLatch(1);
        AtomicReference<String> rejected = new AtomicReference<>();
        Promise promise = (Promise) Proxy.newProxyInstance(Promise.class.getClassLoader(),
                new Class<?>[]{Promise.class}, (proxy, method, args) -> {
                    if ("reject".equals(method.getName())) {
                        rejected.set(args != null && args.length > 0 ? String.valueOf(args[0]) : "reject");
                        settled.countDown();
                    } else if ("resolve".equals(method.getName())) {
                        settled.countDown();
                    }
                    return null;
                });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            NativeTaskRunner.execute("OpenLeafNativeModule-QA", promise, executor,
                    (Callable<Object>) () -> { throw new AssertionError("qa injected error"); });
            require(settled.await(5, TimeUnit.SECONDS), "Error settles instead of leaving Promise pending");
            require("OPERATION_FAILED".equals(rejected.get()), "Error rejects with operation failure code");
        } finally {
            executor.shutdownNow();
        }
    }

    private void nativeLibraryExecutorSaturation() throws Exception {
        Field field = OpenLeafNativeModule.class.getDeclaredField("LIBRARY_READS");
        field.setAccessible(true);
        ThreadPoolExecutor executor = (ThreadPoolExecutor) field.get(null);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch workersStarted = new CountDownLatch(executor.getCorePoolSize());
        Runnable holdWorker = () -> {
            workersStarted.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        };
        Runnable queued = () -> {};
        try {
            for (int i = 0; i < executor.getCorePoolSize(); i++) executor.execute(holdWorker);
            require(workersStarted.await(5, TimeUnit.SECONDS), "shelf workers are busy");
            int capacity = executor.getQueue().remainingCapacity();
            for (int i = 0; i < capacity; i++) executor.execute(queued);

            AtomicReference<String> settledAs = new AtomicReference<>();
            Promise promise = (Promise) Proxy.newProxyInstance(Promise.class.getClassLoader(),
                    new Class<?>[]{Promise.class}, (proxy, method, args) -> {
                        if ("reject".equals(method.getName())) settledAs.set(String.valueOf(args[0]));
                        if ("resolve".equals(method.getName())) settledAs.set("resolved");
                        return null;
                    });
            NativeTaskRunner.execute("OpenLeafNativeModule-QA", promise, executor, () -> null);
            require("OPERATION_BUSY".equals(settledAs.get()), "full queue rejects immediately with busy code");
        } finally {
            while (executor.remove(queued)) { /* remove only the queued test tasks */ }
            release.countDown();
        }
    }

    private void nativeSpans() throws Exception {
        main(() -> {
            String source = "A中B，。！？𠀀C😀；：";
            SpannableString unchanged = new SpannableString(source);
            BackgroundColorSpan highlight = new BackgroundColorSpan(Color.YELLOW);
            unchanged.setSpan(highlight, 1, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            Selection.setSelection(unchanged, 1, 3);
            CjkTypography.apply(unchanged, false, false);
            require(source.contentEquals(unchanged), "disabled spans retain UTF-16 text");
            require(unchanged.getSpans(0, unchanged.length(), ScaleXSpan.class).length == 0,
                    "punctuation default disabled");
            require(unchanged.getSpans(0, unchanged.length(), ReplacementSpan.class).length == 0,
                    "spacing default disabled");
            CjkTypography.apply(unchanged, true, true);
            require(source.contentEquals(unchanged), "enabled spans retain every UTF-16 character");
            require(unchanged.getSpanStart(highlight) == 1 && unchanged.getSpanEnd(highlight) == 3,
                    "existing highlight object and interval retained");
            require(Selection.getSelectionStart(unchanged) == 1 && Selection.getSelectionEnd(unchanged) == 3,
                    "selection retained");
            ScaleXSpan[] compressed = unchanged.getSpans(0, unchanged.length(), ScaleXSpan.class);
            require(compressed.length == 2, "two continuous punctuation runs");
            for (ScaleXSpan span : compressed) require(span.getScaleX() == 0.5f, "ScaleXSpan is .5");
            for (ReplacementSpan span : unchanged.getSpans(0, unchanged.length(), ReplacementSpan.class)) {
                int start = unchanged.getSpanStart(span), end = unchanged.getSpanEnd(span);
                require(start == 0 || !Character.isLowSurrogate(source.charAt(start)), "no split surrogate start");
                require(end == source.length() || !Character.isLowSurrogate(source.charAt(end)), "no split surrogate end");
            }
            TextView plain = measuredText("，。！？；：", false, false);
            TextView compact = measuredText("，。！？；：", true, false);
            float before = plain.getLayout().getLineWidth(0), after = compact.getLayout().getLineWidth(0);
            require(after < before * .75f && after > before * .25f,
                    "real TextView punctuation measurement narrows: " + before + " -> " + after);
            TextView unspaced = measuredText("A中B", false, false);
            TextView spaced = measuredText("A中B", false, true);
            float delta = spaced.getLayout().getLineWidth(0) - unspaced.getLayout().getLineWidth(0);
            float expected = spaced.getTextSize() * .5f;
            require(Math.abs(delta - expected) < 2.1f, "two quarter-em boundaries: " + delta + " ~= " + expected);
            CjkTypography.strict(spaced, true);
            if (Build.VERSION.SDK_INT >= 33) {
                require(spaced.getLineBreakStyle() == LineBreakConfig.LINE_BREAK_STYLE_STRICT, "strict TextView API");
                CjkTypography.strict(spaced, false);
                require(spaced.getLineBreakStyle() == LineBreakConfig.LINE_BREAK_STYLE_NONE, "strict disabled resets API");
            } else log("INFO API<33: guarded strict call completes; strict API assertions skipped");
            String original = "第一行中\n文OpenLeaf42，。\n\n末尾𠀀A";
            DisplayReplacements.Result projection = ReflowUi.project(original, true, true, false, Collections.emptyList());
            int start = original.indexOf("OpenLeaf"), end = start + 8;
            int[] mapped = projection.displaySpan(start, end);
            SpannableString display = ReflowUi.renderWithReflow(projection, 0, 0,
                    Collections.emptyList(), Collections.emptyList(), 0, -1);
            BackgroundColorSpan mappedHighlight = new BackgroundColorSpan(Color.CYAN);
            display.setSpan(mappedHighlight, mapped[0], mapped[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            Selection.setSelection(display, mapped[0], mapped[1]);
            CjkTypography.apply(display, true, true);
            int[] roundTrip = projection.sourceSpan(Selection.getSelectionStart(display), Selection.getSelectionEnd(display));
            require(roundTrip[0] == start && roundTrip[1] == end, "reflow selection maps back to original range");
            require(display.getSpanStart(mappedHighlight) == mapped[0] && display.getSpanEnd(mappedHighlight) == mapped[1],
                    "reflow highlight interval retained");
            require("OpenLeaf".contentEquals(display.subSequence(mapped[0], mapped[1])), "selected text is unchanged");
            return null;
        });
    }

    private TextView measuredText(String value, boolean compact, boolean spacing) {
        TextView text = new TextView(target);
        text.setTextSize(32);
        text.setIncludeFontPadding(false);
        text.setPadding(0, 0, 0, 0);
        SpannableString marked = new SpannableString(value);
        CjkTypography.apply(marked, compact, spacing);
        text.setText(marked);
        text.measure(View.MeasureSpec.makeMeasureSpec(12000, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(12000, View.MeasureSpec.AT_MOST));
        text.layout(0, 0, text.getMeasuredWidth(), text.getMeasuredHeight());
        return text;
    }

    private void epubActivity() throws Exception {
        BookStore.Book a = importBook(epub("A"));
        BookStore.Book b = importBook(epub("B"));
        EpubActivity activity = launch(EpubActivity.class, a);
        awaitPage(activity);
        require("fixed".equals(style(activity).getString("background")), "paged font22 background attachment fixed");
        require(style(activity).getString("font").endsWith("sans-serif"), "serif fallback initially disabled");
        require(style(activity).getDouble("height") != 120d, "ordinary mode applies automatic image height");
        int pageCount = awaitStablePageCount(activity);
        require(pageCount > 1, "fixture has multiple real WebView pages: " + pageCount);
        main(() -> {
            ViewGroup footer = (ViewGroup) field(activity, "footer");
            View web = (View) field(activity, "web");
            View top = (View) field(activity, "topBar");
            int[] body = new int[2], header = new int[2], bottom = new int[2];
            web.getLocationOnScreen(body);
            top.getLocationOnScreen(header);
            footer.getLocationOnScreen(bottom);
            require(body[1] >= header[1] + top.getHeight(), "top bar does not obscure EPUB");
            require(body[1] + web.getHeight() <= bottom[1], "footer does not obscure EPUB");
            ViewGroup bottomChrome = (ViewGroup) footer.getChildAt(0);
            ViewGroup actions = (ViewGroup) bottomChrome.getChildAt(2);
            String[] descriptions = {"章节目录", "亮度与主题", "阅读进度与跳转", "排版与字号", "听书控制"};
            require(actions.getChildCount() == descriptions.length, "five TXT-style actions");
            for (int i = 0; i < descriptions.length; i++) {
                require(descriptions[i].contentEquals(actions.getChildAt(i).getContentDescription()), "footer action order: " + descriptions[i]);
            }
            require(findDescription(footer, "阅读进度与跳转").performClick(), "opened shared progress panel");
            int[] after = new int[2];
            web.getLocationOnScreen(after);
            require(body[1] == after[1], "inline panel keeps the page origin fixed");
            require(footer.findViewById(R.id.readerNextPage).performClick(), "shared next page listener");
            return null;
        });
        waitFor("real next page", () -> main(() -> integer(activity, "pageIndex") > 0 && !bool(activity, "turning")));
        String cfi22 = capture(activity);
        require(!cfi22.isEmpty(), "CFI captured after turn");
        main(() -> { invoke(activity, "settings", new Class<?>[]{}); return null; });
        AlertDialog dialog = main(() -> (AlertDialog) field(activity, "styleDialog"));
        for (int i = 0; i < 4; i++) {
            Object oldPage = main(() -> field(activity, "currentPage"));
            main(() -> {
                View minus = findDescription(dialog.getWindow().getDecorView(), "减小字号");
                require(minus != null && minus.performClick(), "real font-minus listener");
                return null;
            });
            awaitNewPage(activity, oldPage);
        }
        require(main(() -> integer(activity, "font")) == 14, "font22 -> font14 via actual controls");
        require("fixed".equals(style(activity).getString("background")), "paged font14 background attachment fixed");
        String cfi14 = capture(activity);
        require(!cfi14.isEmpty(), "CFI remains valid after font reflow");
        assertAnchorVisible(activity, cfi22, "font14 still displays the original font22 character anchor");
        // Paging aligns the whole column. Its first visible character may precede the original anchor;
        // verify that character's actual DOM range instead of comparing capture() strings.
        CountDownLatch restored = new CountDownLatch(1);
        main(() -> { invoke(activity, "restoreByCfi", new Class<?>[]{WebView.class, String.class, int.class, Runnable.class},
                field(activity, "web"), cfi22, 0, (Runnable) restored::countDown); return null; });
        require(restored.await(8, TimeUnit.SECONDS), "production CFI restore completion callback");
        assertAnchorVisible(activity, cfi22, "explicit CFI restore displays the original character anchor");
        Object beforeOriginal = main(() -> field(activity, "currentPage"));
        main(() -> {
            Switch original = findSwitch(dialog.getWindow().getDecorView(), "原书排版优先");
            require(original != null, "real original-layout switch");
            original.setChecked(true);
            return null;
        });
        awaitNewPage(activity, beforeOriginal);
        JSONObject originalStyle = style(activity);
        require(Math.abs(originalStyle.getDouble("height") - 120d) < 1d, "original mode retains author image height120");
        require(originalStyle.getString("font").endsWith("serif") && !originalStyle.getString("font").endsWith("sans-serif"),
                "original mode enables Chinese serif fallback");
        require(prefs.getBoolean("epubOriginalLayout_" + a.id, false) && prefs.getBoolean("epubCjkSerif_" + a.id, false),
                "A settings persisted for A");
        require(!prefs.getBoolean("epubOriginalLayout_" + b.id, false) && !prefs.getBoolean("epubCjkSerif_" + b.id, false),
                "A settings leave B disabled");
        main(() -> { dialog.dismiss(); return null; });
        waitFor("EPUB settings dialog dismissed", () -> !dialog.isShowing());
        close(activity);
        EpubActivity other = launch(EpubActivity.class, b);
        awaitPage(other);
        JSONObject otherStyle = style(other);
        require(otherStyle.getString("font").endsWith("sans-serif"), "B WebView retains sans-serif");
        require(otherStyle.getDouble("height") != 120d, "B WebView retains ordinary image sizing");
        require(!main(() -> bool(other, "originalLayout")) && !main(() -> bool(other, "cjkSerif")), "B activity settings isolated");
        close(other);
        log("INFO CFI captured before/after font change: " + cfi22 + " / " + cfi14);
    }

    private void epubBackBehavior() throws Exception {
        BookStore.Book book = importBook(epub("back"));
        EpubActivity activity = launch(EpubActivity.class, book);
        awaitPage(activity);
        waitFor("EPUB inline panel initially closed", () -> main(() ->
                !(Boolean) invoke(field(activity, "chrome"), "isPanelOpen", new Class<?>[]{})));
        main(() -> {
            View progress = findDescription((View) field(activity, "footer"), "阅读进度与跳转");
            require(progress != null && progress.performClick(), "opened EPUB inline panel");
            Object chrome = field(activity, "chrome");
            require((Boolean) invoke(chrome, "isPanelOpen", new Class<?>[]{}), "EPUB inline panel is open before Back");
            invoke(activity, "onBackPressed", new Class<?>[]{});
            require(!(Boolean) invoke(chrome, "isPanelOpen", new Class<?>[]{}), "first Back closes EPUB inline panel");
            require(bool(activity, "chromeVisible") && !activity.isFinishing(),
                    "closing EPUB inline panel keeps reader open");
            invoke(activity, "toggleChrome", new Class<?>[]{});
            require(!bool(activity, "chromeVisible"), "EPUB toolbar is hidden before Back");
            invoke(activity, "onBackPressed", new Class<?>[]{});
            require(bool(activity, "chromeVisible") && !activity.isFinishing(),
                    "Back restores EPUB toolbar before leaving");
            invoke(activity, "onBackPressed", new Class<?>[]{});
            require(activity.isFinishing(), "Back exits EPUB after controls are visible");
            return null;
        });
        close(activity);
    }

    private void readerBackBehavior() throws Exception {
        File source = new File(fixtures, "back-" + UUID.randomUUID() + ".txt");
        java.nio.file.Files.write(source.toPath(), "第一章 测试\n正文用于验证阅读工具栏返回逻辑。\n"
                .getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(source);
        ReaderActivity activity = launch(ReaderActivity.class, book);
        waitFor("TXT real text layout for Back test", () -> main(() -> {
            TextView text = (TextView) field(activity, "text");
            return text != null && text.getLayout() != null;
        }));
        main(() -> {
            invoke(activity, "setChromeVisible", new Class<?>[]{boolean.class}, false);
            require(!bool(activity, "chromeVisible") && !bool(activity, "fullscreen"),
                    "TXT toolbar is hidden outside fullscreen before Back");
            invoke(activity, "onBackPressed", new Class<?>[]{});
            require(bool(activity, "chromeVisible") && !activity.isFinishing(),
                    "Back restores TXT toolbar before leaving");
            invoke(activity, "onBackPressed", new Class<?>[]{});
            require(activity.isFinishing(), "Back exits TXT reader after controls are visible");
            return null;
        });
        close(activity);
    }

    private void assertAnchorVisible(EpubActivity activity, String cfi, String label) throws Exception {
        org.openleaf.reader.core.EpubCfi.Location location = org.openleaf.reader.core.EpubCfi.parse(cfi);
        require(location != null, "valid character anchor for viewport assertion");
        String script = "(function(){var e=document.querySelector('[data-cfi=\"" + location.pathString()
                + "\"]');if(!e)return {visible:false,reason:'missing anchor element'};"
                + "var walker=document.createTreeWalker(e,NodeFilter.SHOW_TEXT),node,remaining=" + location.offset + ";"
                + "while(node=walker.nextNode()){if(remaining<node.length){var r=document.createRange();"
                + "r.setStart(node,remaining);r.setEnd(node,Math.min(node.length,remaining+1));"
                + "var rects=r.getClientRects(),w=document.documentElement.clientWidth,h=document.documentElement.clientHeight;"
                + "for(var i=0;i<rects.length;i++){var b=rects[i];"
                + "if(b.width>0&&b.height>0&&b.right>0&&b.left<w&&b.bottom>0&&b.top<h)"
                + "return {visible:true,left:b.left,top:b.top,width:w,height:h,scrollX:window.scrollX};}"
                + "var b=r.getBoundingClientRect();return {visible:false,left:b.left,top:b.top,width:w,height:h,scrollX:window.scrollX};}"
                + "remaining-=node.length;}return {visible:false,reason:'anchor offset outside text'};})()";
        JSONObject bounds = new JSONObject(js(activity, script));
        require(bounds.optBoolean("visible"), label + ": " + bounds);
        log("INFO anchor visibility " + label + ": " + bounds);
    }

    private JSONObject style(EpubActivity activity) throws Exception {
        return new JSONObject(js(activity, "(function(){var b=document.querySelector('#epub-content .epub-body');"
                + "var i=document.querySelector('#epub-content img');var p=document.querySelector('#epub-content .font-probe');"
                + "return {background:getComputedStyle(b).backgroundAttachment,height:parseFloat(getComputedStyle(i).height),"
                + "font:getComputedStyle(p).fontFamily};})()"));
    }

    private void readerActivity() throws Exception {
        String nonce = UUID.randomUUID().toString();
        File source = new File(fixtures, "native-" + nonce + ".txt");
        String sample = "中文OpenLeaf42，。！？𠀀A😀；：\n";
        try (FileOutputStream output = new FileOutputStream(source)) {
            output.write(("测试 " + nonce + "\n").getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 80; i++) output.write(sample.getBytes(StandardCharsets.UTF_8));
        }
        BookStore.Book book = importBook(source);
        ReaderActivity reader = launch(ReaderActivity.class, book);
        waitFor("TXT real text layout", () -> main(() -> {
            TextView text = (TextView) field(reader, "text");
            return text != null && text.getLayout() != null && text.getText().toString().contains("OpenLeaf42");
        }));
        String baseline = main(() -> ((TextView) field(reader, "text")).getText().toString());
        main(() -> {
            TextView text = (TextView) field(reader, "text");
            require(((Spanned) text.getText()).getSpans(0, text.length(), ScaleXSpan.class).length == 0, "reader starts without compact spans");
            invoke(reader, "openStyleSettings", new Class<?>[]{});
            return null;
        });
        Object draft = main(() -> field(reader, "stylePanelViews"));
        String previewBefore = main(() -> ((TextView) field(draft, "preview")).getText().toString());
        main(() -> {
            Button[] buttons = (Button[]) field(draft, "cjkButtons");
            buttons[0].performClick(); buttons[1].performClick();
            if (Build.VERSION.SDK_INT >= 33) buttons[2].performClick();
            else require(!buttons[2].isEnabled(), "strict control disabled below API33");
            require(!prefs.getBoolean(CjkTypography.PUNCT_COMPACT, false), "draft change does not write preferences");
            TextView preview = (TextView) field(draft, "preview");
            require(previewBefore.contentEquals(preview.getText()), "preview preserves every character");
            View cancel = findDescription(preview.getRootView(), "取消排版");
            require(cancel != null && cancel.performClick(), "cancel actual style draft");
            return null;
        });
        require(!prefs.getBoolean(CjkTypography.PUNCT_COMPACT, false) && !prefs.getBoolean(CjkTypography.CJK_LATIN_SPACE, false),
                "cancel keeps both settings off");
        waitFor("style draft cleared after cancel", () -> main(() -> field(reader, "stylePanelViews") == null));
        main(() -> { invoke(reader, "openStyleSettings", new Class<?>[]{}); return null; });
        Object appliedDraft = main(() -> field(reader, "stylePanelViews"));
        main(() -> {
            Button[] buttons = (Button[]) field(appliedDraft, "cjkButtons");
            buttons[0].performClick(); buttons[1].performClick();
            if (Build.VERSION.SDK_INT >= 33) buttons[2].performClick();
            TextView preview = (TextView) field(appliedDraft, "preview");
            View apply = findDescription(preview.getRootView(), "应用排版");
            require(apply != null && apply.performClick(), "apply actual style draft");
            return null;
        });
        waitFor("reader options applied", () -> main(() -> {
            TextView text = (TextView) field(reader, "text");
            return prefs.getBoolean(CjkTypography.PUNCT_COMPACT, false)
                    && ((Spanned) text.getText()).getSpans(0, text.length(), ScaleXSpan.class).length > 0;
        }));
        main(() -> {
            TextView text = (TextView) field(reader, "text");
            require(baseline.contentEquals(text.getText()), "actual reader text unchanged after applying typography");
            Spanned spans = (Spanned) text.getText();
            require(spans.getSpans(0, text.length(), ReplacementSpan.class).length > 0, "actual reader has spacing spans");
            if (Build.VERSION.SDK_INT >= 33)
                require(text.getLineBreakStyle() == LineBreakConfig.LINE_BREAK_STYLE_STRICT, "actual reader strict style applied");
            int from = baseline.indexOf("OpenLeaf42"), to = from + 10;
            require(text.getText() instanceof Spannable, "reader text remains selectable Spannable");
            Selection.setSelection((Spannable) text.getText(), from, to);
            DisplayReplacements.Result projection = (DisplayReplacements.Result) field(reader, "projection");
            int[] sourceSpan = projection.sourceSpan(from, to);
            int[] displaySpan = projection.displaySpan(sourceSpan[0], sourceSpan[1]);
            require(displaySpan[0] == from && displaySpan[1] == to, "actual reader selection map round trip");
            require("OpenLeaf42".contentEquals(text.getText().subSequence(Selection.getSelectionStart(text.getText()),
                    Selection.getSelectionEnd(text.getText()))), "actual reader selected content unchanged");
            return null;
        });
        close(reader);
    }

    private BookStore.Book importBook(File file) throws Exception {
        String documentId = "optimization-" + UUID.randomUUID() + "/" + file.getName();
        File backing = BulkFixtureProvider.fixtureFile(target, documentId);
        require(backing.getParentFile().isDirectory() || backing.getParentFile().mkdirs(), "create debug provider directory");
        require(!backing.exists(), "provider fixture is new");
        java.nio.file.Files.copy(file.toPath(), backing.toPath());
        providerFixtures.add(backing);
        Uri uri = android.provider.DocumentsContract.buildDocumentUri(
                target.getPackageName() + ".debugfixtures", documentId);
        BookStore.Book book = store.importUri(uri);
        require(book != null && !preexistingBooks.contains(book.id), "fixture import must create its own book");
        createdBooks.add(book);
        return book;
    }

    private File epub(String label) throws Exception {
        String nonce = label + "-" + UUID.randomUUID();
        File file = new File(fixtures, nonce + ".epub");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            entry(zip, "mimetype", "application/epub+zip");
            entry(zip, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OPS/package.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
            entry(zip, "OPS/package.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><package version=\"2.0\" unique-identifier=\"id\" xmlns=\"http://www.idpf.org/2007/opf\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">" + nonce + "</dc:identifier><dc:title>测试 " + nonce + "</dc:title><dc:language>zh-CN</dc:language></metadata><manifest><item id=\"c\" href=\"c.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"css\" href=\"style.css\" media-type=\"text/css\"/><item id=\"image\" href=\"pixel.png\" media-type=\"image/png\"/></manifest><spine><itemref idref=\"c\"/></spine></package>");
            entry(zip, "OPS/style.css", "body{background-image:url(pixel.png);background-repeat:repeat;} .font-probe{font-family:FangSong,sans-serif;} p{margin:0 0 1em;} ");
            StringBuilder html = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>" + nonce + "</title><link rel=\"stylesheet\" href=\"style.css\"/></head><body><img src=\"pixel.png\" width=\"80\" height=\"120\" alt=\"probe\"/><p class=\"font-probe\">中文<em>字体</em>测试</p>");
            for (int i = 0; i < 240; i++) html.append("<p id=\"p").append(i).append("\">段落").append(i).append(" 中文OpenLeaf42，。！？This is EPUB text for real pagination and stable character anchors. 中文内容不断重复以便验证真实翻页与字号调整。</p>");
            html.append("</body></html>");
            entry(zip, "OPS/c.xhtml", html.toString());
            zip.putNextEntry(new ZipEntry("OPS/pixel.png"));
            zip.write(android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=", android.util.Base64.DEFAULT));
            zip.closeEntry();
        }
        return file;
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private <T extends Activity> T launch(Class<T> type, BookStore.Book book) throws Exception {
        Intent intent = new Intent(target, type).putExtra("bookId", book.id).putExtra("title", book.title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        T activity = type.cast(ReaderDeviceTestSupport.start(this, intent));
        activities.add(activity);
        return activity;
    }

    private void longPressAt(int[] point) {
        long start = SystemClock.uptimeMillis();
        pointer(start, android.view.MotionEvent.ACTION_DOWN, point);
        SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 300);
        pointer(start, android.view.MotionEvent.ACTION_UP, point);
    }

    private void pointer(long start, int action, int[] point) {
        var event = android.view.MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, point[0], point[1], 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { require(getUiAutomation().injectInputEvent(event, true), "touch injected"); }
        finally { event.recycle(); }
    }

    private void clickSelectionUnderline() throws Exception {
        var automation = getUiAutomation();
        var service = automation.getServiceInfo();
        service.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(service);
        final boolean[] overflowOpened = {false};
        waitFor("real selection menu action 划线", () -> {
            for (var window : automation.getWindows()) {
                var root = window.getRoot();
                if (root == null) continue;
                if (clickSelectionNode(root, "划线")) {
                    log("TXT selection action click accepted; window=" + window.getType()
                            + " package=" + root.getPackageName());
                    return true;
                }
                if (!overflowOpened[0]) overflowOpened[0] = clickSelectionNode(root, "更多选项")
                        || clickSelectionNode(root, "更多") || clickSelectionNode(root, "More options")
                        || clickSelectionNode(root, "Open overflow");
            }
            return false;
        });
    }

    private boolean clickSelectionNode(android.view.accessibility.AccessibilityNodeInfo node, String label) {
        if (label.equals(String.valueOf(node.getText())) || label.equals(String.valueOf(node.getContentDescription()))) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            node.getBoundsInScreen(bounds);
            if (bounds.isEmpty()) return false;
            int[] point = {bounds.centerX(), bounds.centerY()};
            long downTime = SystemClock.uptimeMillis();
            pointer(downTime, android.view.MotionEvent.ACTION_DOWN, point);
            SystemClock.sleep(60);
            pointer(downTime, android.view.MotionEvent.ACTION_UP, point);
            log("TXT selection node tapped: label=" + label + " class=" + node.getClassName()
                    + " bounds=" + bounds.flattenToString());
            return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            var child = node.getChild(i);
            if (child != null && clickSelectionNode(child, label)) return true;
        }
        return false;
    }

    private void txtUnderline() throws Exception {
        File file = new File(fixtures, "underline-" + UUID.randomUUID() + ".txt");
        java.nio.file.Files.write(file.toPath(), ("第一章 测试\n\nOpenLeafSample 用于划线测试。\n" + UUID.randomUUID() + "\n").getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(file);
        ReaderActivity activity = launch(ReaderActivity.class, book);
        waitFor("TXT selectable text", () -> main(() -> {
            TextView text = (TextView) field(activity, "text");
            return text != null && text.getLayout() != null && text.getText().toString().contains("OpenLeafSample");
        }));
        int[] point = main(() -> {
            TextView text = (TextView) field(activity, "text");
            int start = text.getText().toString().indexOf("OpenLeafSample") + 2;
            var layout = text.getLayout(); int line = layout.getLineForOffset(start);
            int[] p = new int[2]; text.getLocationOnScreen(p);
            p[0] += text.getTotalPaddingLeft() + Math.round(layout.getPrimaryHorizontal(start));
            p[1] += text.getTotalPaddingTop() + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2;
            return p;
        });
        longPressAt(point);
        waitFor("long-press selects OpenLeafSample", () -> main(() -> {
            TextView text = (TextView) field(activity, "text");
            int start = text.getSelectionStart(), end = text.getSelectionEnd();
            return start >= 0 && end > start
                    && "OpenLeafSample".contentEquals(text.getText().subSequence(start, end));
        }));
        String selectionBeforeMenu = main(() -> {
            TextView text = (TextView) field(activity, "text");
            int start = text.getSelectionStart(), end = text.getSelectionEnd();
            String selected = start >= 0 && end > start
                    ? text.getText().subSequence(start, end).toString() : "";
            return "start=" + start + " end=" + end + " quote=[" + selected + "]";
        });
        log("TXT selection before underline menu: " + selectionBeforeMenu);
        clickSelectionUnderline();
        String selectionAfterMenu = main(() -> {
            TextView text = (TextView) field(activity, "text");
            int start = text.getSelectionStart(), end = text.getSelectionEnd();
            String selected = start >= 0 && end > start
                    ? text.getText().subSequence(start, end).toString() : "";
            return "start=" + start + " end=" + end + " quote=[" + selected + "]";
        });
        log("TXT selection after underline menu: " + selectionAfterMenu);
        AnnotationStore records = new AnnotationStore(target);
        try {
            waitFor("saved TXT underline", () -> records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).size() == 1);
        } catch (AssertionError timeout) {
            log("TXT underline save diagnostic: bookId=" + book.id
                    + " annotationRows=" + records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).size()
                    + " allBooks=" + store.all().size()
                    + " focusedPackage=" + String.valueOf(getUiAutomation().getRootInActiveWindow() == null
                            ? null : getUiAutomation().getRootInActiveWindow().getPackageName()));
            throw timeout;
        }
        var record = records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).get(0);
        require(AnnotationStore.STYLE_UNDERLINE.equals(record.style)
                && "OpenLeafSample".equals(record.anchor.quote), "actual TXT selection persisted");
        close(activity);
        ReaderActivity reopened = launch(ReaderActivity.class, book);
        waitFor("TXT underline appears after reopen", () -> main(() -> {
            TextView text = (TextView) field(reopened, "text");
            if (text == null || !(text.getText() instanceof Spanned spans)) return false;
            int from = spans.toString().indexOf("OpenLeafSample");
            if (from < 0) return false;
            return spans.getSpans(from, from + 14, android.text.style.UnderlineSpan.class).length != 0;
        }));
        close(reopened);
    }

    private void epubUnderline() throws Exception {
        BookStore.Book book = importBook(epub("Underline"));
        EpubActivity activity = launch(EpubActivity.class, book);
        awaitPage(activity);
        JSONObject hit = new JSONObject(js(activity, """
                (() => {
                  const range = document.createRange();
                  range.selectNodeContents(document.querySelector('#epub-content .font-probe'));
                  const box = range.getBoundingClientRect();
                  return {x:(box.left + box.width / 4) / innerWidth, y:(box.top + box.height / 2) / innerHeight};
                })()
                """));
        int[] point = main(() -> {
            View web = (View) field(activity, "web");
            int[] p = new int[2]; web.getLocationOnScreen(p);
            p[0] += Math.round(web.getWidth() * (float) hit.getDouble("x"));
            p[1] += Math.round(web.getHeight() * (float) hit.getDouble("y"));
            return p;
        });
        longPressAt(point);
        waitFor("WebView long press selected text", () -> !"null".equals(js(activity,
                "window.__openleafReader.selectionInfo()")));
        String quote = new JSONObject(js(activity, "window.__openleafReader.selectionInfo()")).getString("quote");
        clickSelectionUnderline();
        AnnotationStore records = new AnnotationStore(target);
        waitFor("underline row", () -> records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).size() == 1);
        var saved = records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).get(0);
        require(AnnotationStore.STYLE_UNDERLINE.equals(saved.style) && saved.anchor.hasEpubCfi()
                && !quote.isBlank() && quote.equals(saved.anchor.quote), "saved correct EPUB underline and anchor");
        close(activity);
        EpubActivity reopened = launch(EpubActivity.class, book);
        awaitPage(reopened);
        waitFor("reopened underline", () -> "true".equals(js(reopened,
                "!!((window.CSS && CSS.highlights && CSS.highlights.get('ol-annot-0')) || document.querySelector('.ol-annot'))")));
        close(reopened);
    }

    private void epubUnderlineFallback() throws Exception {
        BookStore.Book book = importBook(epub("UnderlineFallback"));
        EpubActivity activity = launch(EpubActivity.class, book);
        awaitPage(activity);
        var result = new JSONObject(js(activity, """
                (() => {
                  const paragraph = document.querySelector('#epub-content .font-probe');
                  const original = paragraph.textContent;
                  const range = document.createRange();
                  range.setStart(paragraph.firstChild, 1);
                  range.setEnd(paragraph.querySelector('em').firstChild, 1);
                  const selection = window.getSelection();
                  selection.removeAllRanges(); selection.addRange(range);
                  const record = window.__openleafReader.selectionInfo();
                  selection.removeAllRanges();
                  record.color = '#184f88'; record.style = 'underline';
                  // Use the same path as WebView versions without CSS Custom Highlights.
                  Object.defineProperty(window.CSS, 'highlights', {value: undefined});
                  const applied = window.__openleafReader.applyAnnotations([record]);
                  const marks = Array.from(paragraph.querySelectorAll('.ol-annot'));
                  const decorated = marks.every(node => getComputedStyle(node).textDecorationLine.includes('underline'));
                  const painted = marks.map(node => node.textContent).join('');
                  window.__openleafReader.clearAnnotations();
                  return {applied, decorated, painted, selected: record.quote,
                          restored: paragraph.textContent === original && !paragraph.querySelector('.ol-annot') && !!paragraph.querySelector('em')};
                })()
                """));
        require(result.getInt("applied") == 1 && result.getBoolean("decorated") && result.getBoolean("restored")
                && !result.getString("selected").isEmpty() && result.getString("painted").equals(result.getString("selected")),
                "cross-element selection must paint exactly the selected text: " + result);

        String selected = result.getString("selected");
        js(activity, """
                (() => {
                  const p = document.querySelector('#epub-content .font-probe');
                  const range = document.createRange();
                  range.setStart(p.firstChild, 1);
                  range.setEnd(p.querySelector('em').firstChild, 1);
                  const selection = window.getSelection();
                  selection.removeAllRanges(); selection.addRange(range);
                })()
                """);
        main(() -> {
            invoke(activity, "annotateSelection", new Class<?>[]{boolean.class, String.class, android.view.ActionMode.class},
                    false, AnnotationStore.STYLE_UNDERLINE, null);
            return null;
        });
        AnnotationStore records = new AnnotationStore(target);
        waitFor("cross-element anchor saved", () -> records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).size() == 1);
        var saved = records.list(book.id, AnnotationStore.SORT_CHAPTER, -1).get(0);
        require(AnnotationStore.STYLE_UNDERLINE.equals(saved.style) && saved.anchor.hasEpubCfi()
                && selected.equals(saved.anchor.quote), "cross-element underline persisted with CFI");
        assertFallbackUnderline(activity, selected);
        close(activity);

        EpubActivity reopened = launch(EpubActivity.class, book);
        awaitPage(reopened);
        js(reopened, "window.__openleafReader.clearAnnotations(); Object.defineProperty(window.CSS, 'highlights', {value: undefined});");
        main(() -> { invoke(reopened, "renderAnnotations", new Class<?>[]{}); return null; });
        assertFallbackUnderline(reopened, selected);
        close(reopened);
    }

    private void assertFallbackUnderline(EpubActivity activity, String selected) throws Exception {
        waitFor("saved cross-element underline painted in compatibility mode", () -> {
            var painted = new JSONObject(js(activity, """
                    (() => {
                      const p = document.querySelector('#epub-content .font-probe');
                      const marks = Array.from(p.querySelectorAll('.ol-annot'));
                      return {text: marks.map(m => m.textContent).join(''),
                              correct: marks.length === 2 && marks.some(m => m.closest('em'))
                                  && marks.every(m => getComputedStyle(m).textDecorationLine.includes('underline'))};
                    })()
                    """));
            return selected.equals(painted.getString("text")) && painted.getBoolean("correct");
        });
    }

    private void epubProgress() throws Exception {
        BookStore.Book book = importBook(epub("Progress"));
        EpubActivity activity = launch(EpubActivity.class, book);
        awaitPage(activity);
        String key = "epubCfi_" + book.id;
        String pageKey = "epub_page_" + book.id;
        waitFor("initial anchor", () -> !prefs.getString(key, "").isEmpty());
        String initial = prefs.getString(key, "");
        main(() -> {
            prefs.edit().putInt(pageKey, -1).apply();
            invoke(activity, "save", new Class<?>[]{});
            require(prefs.getString(key, "").isEmpty(), "fallback clears an anchor from a different page immediately");
            View footer = (View) field(activity, "footer");
            require(findDescription(footer, "阅读进度与跳转").performClick(), "opened shared progress panel");
            require(footer.findViewById(R.id.readerNextPage).performClick(), "turn using the reader footer");
            return null;
        });
        waitFor("next page anchor", () -> main(() -> integer(activity, "pageIndex") == 1
                && !bool(activity, "turning") && !prefs.getString(key, "").isEmpty()));
        require(!initial.equals(prefs.getString(key, "")), "next page persists its own text anchor");
        main(() -> {
            ((ReadestReaderChrome.Host) invoke(activity, "chromeHost", new Class<?>[]{})).onSeekProgressPercent(75, true);
            return null;
        });
        waitFor("seek to another position", () -> main(() -> bool(activity, "pageReady")
                && !bool(activity, "turning") && integer(activity, "pageIndex") > 1));
        main(() -> {
            View undo = findDescription((View) field(activity, "footer"), "返回上次位置");
            require(undo != null && undo.isEnabled() && undo.performClick(), "shared undo listener");
            return null;
        });
        waitFor("jump back to prior page", () -> main(() -> bool(activity, "pageReady")
                && !bool(activity, "turning") && integer(activity, "pageIndex") == 1));
        close(activity);
        EpubActivity reopened = launch(EpubActivity.class, book);
        awaitPage(reopened);
        require(main(() -> integer(reopened, "pageIndex")) == 1, "reopening restores the newly saved page");
        var window = EpubActivity.class.getDeclaredField("readingWindow");
        window.setAccessible(true);
        main(() -> {
            require(window.get(reopened) != null, "foreground EPUB must start a window after rendering");
            window.set(reopened, new org.openleaf.reader.core.ReadingTimeWindow(
                    android.os.SystemClock.elapsedRealtime() - 4_000L,
                    java.time.Instant.parse("2000-01-01T23:59:59Z").toEpochMilli(), java.time.ZoneOffset.UTC));
            reopened.finish();
            return null;
        });
        close(reopened);
        require(window.get(reopened) == null, "pause must close reading window");
        var db = LibraryDatabase.get(target).getReadableDatabase();
        try (var rows = db.rawQuery("SELECT day,seconds FROM reading_sessions WHERE book_id=? "
                + "AND day IN ('2000-01-01','2000-01-02') ORDER BY day", new String[]{book.id})) {
            require(rows.getCount() == 2 && rows.moveToFirst() && "2000-01-01".equals(rows.getString(0))
                    && rows.getLong(1) == 1, "EPUB pause must retain the first day's one second");
            require(rows.moveToNext() && "2000-01-02".equals(rows.getString(0)) && rows.getLong(1) >= 3,
                    "EPUB pause must write the remainder on the next date");
        }
        log("EPUB calendar: actual Activity exit wrote both dates and cleared foreground timer");
    }

    private void awaitPage(EpubActivity activity) throws Exception {
        waitFor("EPUB page ready", () -> main(() -> bool(activity, "pageReady") && !bool(activity, "turning")));
    }

    /**
     * pageReady follows the first restored visual frame, but WebView can still publish a later
     * layout after resource sizing. Require the DOM count and Java's published count to agree
     * across consecutive samples before asserting the fixture's pagination.
     */
    private int awaitStablePageCount(EpubActivity activity) throws Exception {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
        int previousJsCount = -1, previousJavaCount = -1, stableSamples = 0;
        int lastJsCount = -1, lastJavaCount = -1, lastScrollWidth = -1, lastViewportWidth = -1;
        while (SystemClock.uptimeMillis() < deadline) {
            org.json.JSONArray metrics = new org.json.JSONArray(js(activity,
                    "window.__openleafReader ? [window.__openleafReader.count(),"
                            + "document.scrollingElement.scrollWidth,document.documentElement.clientWidth] : [-1,0,0]"));
            lastJsCount = metrics.getInt(0);
            lastScrollWidth = metrics.getInt(1);
            lastViewportWidth = metrics.getInt(2);
            lastJavaCount = main(() -> integer(activity, "pageCount"));
            boolean ready = main(() -> bool(activity, "pageReady") && !bool(activity, "turning"));
            if (ready && lastJsCount > 0 && lastJsCount == lastJavaCount
                    && lastScrollWidth > 0 && lastViewportWidth > 0) {
                if (lastJsCount == previousJsCount && lastJavaCount == previousJavaCount) {
                    stableSamples++;
                } else {
                    stableSamples = 1;
                }
                if (stableSamples >= 3) return lastJavaCount;
            } else {
                stableSamples = 0;
            }
            previousJsCount = lastJsCount;
            previousJavaCount = lastJavaCount;
            SystemClock.sleep(100L);
        }
        throw new AssertionError("EPUB pagination did not stabilize: jsCount=" + lastJsCount
                + " pageCount=" + lastJavaCount + " scrollWidth=" + lastScrollWidth
                + " viewportWidth=" + lastViewportWidth + " stableSamples=" + stableSamples);
    }

    private void awaitNewPage(EpubActivity activity, Object previous) throws Exception {
        waitFor("EPUB style reload", () -> main(() -> field(activity, "currentPage") != previous
                && bool(activity, "pageReady") && !bool(activity, "turning") && !bool(activity, "styleReloadPending")));
    }

    private String capture(EpubActivity activity) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>("");
        main(() -> {
            invoke(activity, "captureCfi", new Class<?>[]{Consumer.class}, (Consumer<String>) value -> {
                result.set(value); done.countDown();
            });
            return null;
        });
        require(done.await(5, TimeUnit.SECONDS), "CFI callback timeout");
        return result.get();
    }

    private String js(EpubActivity activity, String script) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        main(() -> {
            ((WebView) field(activity, "web")).evaluateJavascript(script, value -> { result.set(value); done.countDown(); });
            return null;
        });
        require(done.await(5, TimeUnit.SECONDS), "WebView evaluation timeout");
        return result.get();
    }

    private void close(Activity activity) throws Exception {
        main(() -> {
            if (activity instanceof EpubActivity) {
                AlertDialog dialog = (AlertDialog) field(activity, "styleDialog");
                if (dialog != null) dialog.dismiss();
            }
            activity.finish();
            return null;
        });
        waitFor("activity destroyed", () -> main(activity::isDestroyed));
        Object worker = field(activity, "worker");
        if (worker instanceof ExecutorService)
            require(((ExecutorService) worker).awaitTermination(10, TimeUnit.SECONDS), "activity worker closes before cleanup");
        activities.remove(activity);
    }

    private void cleanup() throws Exception {
        Exception first = null;
        for (Activity activity : new ArrayList<>(activities)) {
            try { close(activity); } catch (Exception error) { if (first == null) first = error; }
        }
        if (store != null) for (BookStore.Book book : createdBooks) {
            try {
                require(!preexistingBooks.contains(book.id), "cleanup owns book");
                var db = LibraryDatabase.get(target).getWritableDatabase();
                db.delete("reading_sessions", "book_id=?", new String[]{book.id});
                db.delete("reading_time", "book_id=?", new String[]{book.id});
                store.remove(book);
            } catch (Exception error) { if (first == null) first = error; }
        }
        if (prefs != null && originalPreferences != null) {
            SharedPreferences.Editor edit = prefs.edit().clear();
            for (Map.Entry<String, ?> entry : originalPreferences.entrySet()) {
                Object value = entry.getValue(); String key = entry.getKey();
                if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                else if (value instanceof Long) edit.putLong(key, (Long) value);
                else if (value instanceof Float) edit.putFloat(key, (Float) value);
                else if (value instanceof String) edit.putString(key, (String) value);
                else if (value instanceof Set<?>) {
                    Set<String> strings = new HashSet<>();
                    for (Object item : (Set<?>) value) strings.add((String) item);
                    edit.putStringSet(key, strings);
                }
            }
            require(edit.commit(), "restore original reader preferences");
        }
        if (fixtures != null) deleteFixture(fixtures);
        for (File fixture : providerFixtures)
            require(!fixture.exists() || fixture.delete(), "delete only owned provider fixture");
        if (first != null) throw first;
    }

    private void deleteFixture(File file) throws Exception {
        require(file.getCanonicalPath().startsWith(fixtures.getCanonicalPath()), "cleanup fixture subtree only");
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteFixture(child);
        }
        require(!file.exists() || file.delete(), "delete fixture " + file.getName());
    }

    private static View findDescription(View view, String description) {
        if (description.equals(String.valueOf(view.getContentDescription()))) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findDescription(group.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Switch findSwitch(View view, String title) {
        if (view instanceof Switch && title.contentEquals(((Switch) view).getText())) return (Switch) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Switch found = findSwitch(group.getChildAt(i), title);
                if (found != null) return found;
            }
        }
        return null;
    }

    private <T> T main(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> { try { result.set(action.call()); } catch (Throwable failed) { error.set(failed); } });
        if (error.get() instanceof Exception) throw (Exception) error.get();
        if (error.get() != null) throw new AssertionError("main-thread check", error.get());
        return result.get();
    }

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static boolean bool(Object owner, String name) throws Exception { return (Boolean) field(owner, name); }
    private static int integer(Object owner, String name) throws Exception { return (Integer) field(owner, name); }

    private static Object invoke(Object owner, String name, Class<?>[] types, Object... values) throws Exception {
        Method method = owner.getClass().getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(owner, values);
    }

    private void waitFor(String label, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition.call()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("timeout: " + label);
    }

    private void pressBackOnTarget(String label) throws Exception {
        waitFor(label + " is foreground", () -> {
            android.view.accessibility.AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            return root != null && target.getPackageName().contentEquals(String.valueOf(root.getPackageName()));
        });
        require(getUiAutomation().performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                label + " global Back action accepted");
    }

    private void check(String label, Throwing action) {
        try { action.run(); passed++; log("PASS " + label); }
        catch (Throwable error) { failure(label, error); }
    }

    private void failure(String label, Throwable error) {
        failed++;
        log("FAIL " + label + "\n" + android.util.Log.getStackTraceString(error));
    }

    private void log(String message) {
        report.append(message).append('\n');
        Bundle status = new Bundle(); status.putString("stream", message + "\n"); sendStatus(0, status);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private interface Throwing { void run() throws Exception; }
}
