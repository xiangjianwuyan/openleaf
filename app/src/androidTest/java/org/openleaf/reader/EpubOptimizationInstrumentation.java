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
import org.openleaf.reader.core.ChapterRule;
import org.openleaf.reader.core.DisplayReplacements;
import org.openleaf.reader.core.EpubCfi;
import org.openleaf.reader.core.LazyChapterBook;
import org.openleaf.reader.core.ReadingAnchor;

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
            } else if ("history".equals(onlyCheck)) {
                check("TXT directory, bookmark and note history", this::textHistory);
                check("TXT records after chapter boundary change", () -> revisedDirectoryHistory(false));
                check("TXT legacy quick bookmark after chapter split", () -> revisedDirectoryHistory(true));
                check("TXT legacy quick bookmark after chapter merge", this::mergedBookmarkHistory);
                check("TXT stale bookmark preserves forward history", () -> staleTextRecordHistory(true));
                check("TXT stale annotation preserves forward history", () -> staleTextRecordHistory(false));
                check("TXT scroll edge history", this::textEdgeHistory);
                check("TXT expanded text scroll history", () -> expandedTextHistory(false));
                check("TXT expanded text page history", () -> expandedTextHistory(true));
                check("TXT current bookmark and annotation preserve forward history", () -> currentBookmarkHistory(false));
                check("EPUB scroll directory history", () -> epubDirectoryHistory(false));
                check("EPUB chapter outline history", () -> epubDirectoryHistory(true));
                check("EPUB bookmark and annotation history", this::epubRecordHistory);
                check("EPUB stale paged bookmark keeps scroll history", () -> bookmarkFallbackHistory(BookmarkCase.PAGED));
                check("EPUB bookmark without a location keeps history", () -> bookmarkFallbackHistory(BookmarkCase.EMPTY));
                check("EPUB compatible bookmark fallback can return", () -> bookmarkFallbackHistory(BookmarkCase.MISSING));
                check("EPUB shortened paragraph uses bookmark viewport", () -> bookmarkFallbackHistory(BookmarkCase.SHORTENED));
                check("EPUB missing annotation keeps forward history", () -> missingAnnotationHistory(false));
                check("EPUB out-of-range annotation keeps forward history", () -> missingAnnotationHistory(true));
                check("EPUB current bookmark and annotation preserve forward history", () -> currentBookmarkHistory(true));
                check("EPUB history after font reflow", this::epubHistoryReflow);
            } else if ("progress".equals(onlyCheck)) {
                check("EPUB progress fallback and reopen", this::epubProgress);
                check("EPUB scroll endpoints and history", this::epubScrollProgress);
                check("EPUB continuous scrolling across chapters", this::epubScrollChapters);
                check("TXT long book navigation and reopen", this::longTextAnchor);
                check("TXT old chapter end after merge and reopen", this::mergedChapterEnd);
                check("TXT scroll progress and cancellation", this::scrollProgress);
                check("TXT scroll boundaries and chapter handoff", this::scrollBoundaries);
                check("Progress slider keyboard and accessibility", this::progressSteps);
                check("Long book thumb preserves the exact page", this::progressThumb);
                check("TXT horizontal exact pages", () -> pagedProgress(false));
                check("TXT vertical exact pages", () -> pagedProgress(true));
            } else if ("readerSettings".equals(onlyCheck)) {
                check("EPUB original layout, CFI and book isolation", this::epubActivity);
                check("TXT typography drag and cancellation", this::textTypography);
                check("EPUB quick spacing tiers", this::epubSpacing);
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
            String[] descriptions = {"章节目录", "亮度与主题", "阅读进度与跳转", "排版与字号", target.getString(R.string.reader_speech)};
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
        int initialGeneration = main(() -> integer(activity, "generation"));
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
        int beforeGeneration = main(() -> integer(activity, "generation"));
        main(() -> {
            Switch original = findSwitch(dialog.getWindow().getDecorView(), target.getString(R.string.reader_original_layout));
            require(original != null, "real original-layout switch");
            original.setChecked(true);
            return null;
        });
        awaitNewPage(activity, beforeOriginal);
        main(() -> {
            View root = dialog.getWindow().getDecorView();
            require(dialog.isShowing() && field(activity, "styleDialog") == dialog, "原书排版切换应保留弹窗");
            // 以本次四次单独调字号为基准，避免将加载、渲染各自的代号误当作两次重排。
            require((integer(activity, "generation") - beforeGeneration) * 4 == beforeGeneration - initialGeneration,
                    "联动开关只重排一次");
            require(findSwitch(root, target.getString(R.string.reader_original_style)).isChecked()
                    && findSwitch(root, target.getString(R.string.reader_serif_fallback)).isChecked(), "关联开关同步");
            for (String name : new String[]{"行距", "段距", "左右页边距", "对齐", "首行缩进"}) {
                require(!findDescription(root, name).isEnabled(), "原书排版应接管：" + name);
            }
            return null;
        });
        JSONObject originalStyle = style(activity);
        require(Math.abs(originalStyle.getDouble("height") - 120d) < 1d, "original mode retains author image height120");
        require(originalStyle.getString("font").endsWith("serif") && !originalStyle.getString("font").endsWith("sans-serif"),
                "original mode enables Chinese serif fallback");
        require(prefs.getBoolean("epubOriginalLayout_" + a.id, false) && prefs.getBoolean("epubCjkSerif_" + a.id, false),
                "A settings persisted for A");
        require(!prefs.getBoolean("epubOriginalLayout_" + b.id, false) && !prefs.getBoolean("epubCjkSerif_" + b.id, false),
                "A settings leave B disabled");
        Object originalPage = main(() -> field(activity, "currentPage"));
        main(() -> {
            View root = dialog.getWindow().getDecorView();
            findSwitch(root, target.getString(R.string.reader_original_layout)).setChecked(false);
            require(findDescription(root, "行距").isEnabled() && findDescription(root, "段距").isEnabled(),
                    "关闭后可继续手调间距");
            require(prefs.getInt("epub_layout_line_" + a.id, -1) == 1
                    && prefs.getInt("epub_layout_paragraph_" + a.id, -1) == 1, "已重置的间距不回滚");
            dialog.dismiss();
            return null;
        });
        awaitNewPage(activity, originalPage);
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

    /** 从系统分发返回事件，逐步检查面板、工具栏和退出，避免在同一个主线程回调内连按并断言退出。 */
    private void epubBackBehavior() throws Exception {
        BookStore.Book book = importBook(epub("back"));
        EpubActivity activity = launch(EpubActivity.class, book);
        awaitPage(activity);
        ReadestReaderChrome chrome = main(() -> (ReadestReaderChrome) field(activity, "chrome"));
        waitFor("EPUB inline panel initially closed", () -> main(() ->
                activity.hasWindowFocus() && !chrome.isPanelOpen()));
        main(() -> {
            View progress = findDescription((View) field(activity, "footer"), "阅读进度与跳转");
            require(progress != null && progress.performClick(), "opened EPUB inline panel");
            require(chrome.isPanelOpen(), "EPUB inline panel is open before Back");
            return null;
        });
        pressBackOnTarget("EPUB 收起进度面板");
        waitFor("first Back closes only the EPUB panel", () -> main(() ->
                !chrome.isPanelOpen() && bool(activity, "chromeVisible") && !activity.isFinishing()));
        main(() -> {
            invoke(activity, "toggleChrome", new Class<?>[]{});
            require(!bool(activity, "chromeVisible"), "EPUB toolbar is hidden before Back");
            return null;
        });
        verifyToolbarBack(activity, "EPUB");
    }

    private void readerBackBehavior() throws Exception {
        File source = new File(fixtures, "back-" + UUID.randomUUID() + ".txt");
        java.nio.file.Files.write(source.toPath(), "第一章 测试\n正文用于验证阅读工具栏返回逻辑。\n"
                .getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(source);
        ReaderActivity activity = launch(ReaderActivity.class, book);
        waitFor("TXT real text layout for Back test", () -> main(() -> {
            TextView text = (TextView) field(activity, "text");
            return activity.hasWindowFocus() && text != null && text.getLayout() != null && !bool(activity, "restoring");
        }));
        main(() -> {
            invoke(activity, "setChromeVisible", new Class<?>[]{boolean.class}, false);
            require(!bool(activity, "chromeVisible") && !bool(activity, "fullscreen"),
                    "TXT toolbar is hidden outside fullscreen before Back");
            return null;
        });
        verifyToolbarBack(activity, "TXT");
    }

    /** 退出由系统异步完成。必须在测试清理调用 finish 之前确认阅读页已销毁。 */
    private void verifyToolbarBack(Activity activity, String format) throws Exception {
        pressBackOnTarget(format + " 恢复工具栏");
        waitFor(format + " Back restores toolbar", () -> main(() ->
                activity.hasWindowFocus() && bool(activity, "chromeVisible") && !activity.isFinishing()
                        && ((View) field(activity, "footer")).isShown()));
        pressBackOnTarget(format + " 退出阅读");
        waitFor(format + " Back exits reader", () -> main(activity::isDestroyed));
        close(activity);
    }

    private double assertAnchorVisible(EpubActivity activity, String cfi, String label) throws Exception {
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
        return bounds.getDouble("top");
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
        return epub(label, false);
    }

    /** 复用同一份长章和章首插图；按需增加第二个阅读条目，区分回翻末屏与跳到章首。 */
    private File epub(String label, boolean twoChapters) throws Exception {
        String nonce = label + "-" + UUID.randomUUID();
        File file = new File(fixtures, nonce + ".epub");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            entry(zip, "mimetype", "application/epub+zip");
            entry(zip, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OPS/package.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
            String extra = twoChapters ? "<item id=\"d\" href=\"d.xhtml\" media-type=\"application/xhtml+xml\"/>" : "";
            String next = twoChapters ? "<itemref idref=\"d\"/>" : "";
            entry(zip, "OPS/package.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><package version=\"2.0\" unique-identifier=\"id\" xmlns=\"http://www.idpf.org/2007/opf\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">" + nonce + "</dc:identifier><dc:title>测试 " + nonce + "</dc:title><dc:language>zh-CN</dc:language></metadata><manifest><item id=\"c\" href=\"c.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"css\" href=\"style.css\" media-type=\"text/css\"/><item id=\"image\" href=\"pixel.png\" media-type=\"image/png\"/>" + extra + "</manifest><spine><itemref idref=\"c\"/>" + next + "</spine></package>");
            entry(zip, "OPS/style.css", "body{background-image:url(pixel.png);background-repeat:repeat;} .font-probe{font-family:FangSong,sans-serif;} p{margin:0 0 1em;} ");
            StringBuilder html = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>" + nonce + "</title><link rel=\"stylesheet\" href=\"style.css\"/></head><body><img src=\"pixel.png\" width=\"80\" height=\"120\" alt=\"probe\"/><p class=\"font-probe\">中文<em>字体</em>测试</p>");
            for (int i = 0; i < 240; i++) html.append("<p id=\"p").append(i).append("\">段落").append(i).append(" 中文OpenLeaf42，。！？This is EPUB text for real pagination and stable character anchors. 中文内容不断重复以便验证真实翻页与字号调整。</p>");
            html.append("</body></html>");
            entry(zip, "OPS/c.xhtml", html.toString());
            if (twoChapters) entry(zip, "OPS/d.xhtml", html.toString().replace("段落", "第二章段落"));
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

    private boolean clickSelectionNode(android.view.accessibility.AccessibilityNodeInfo node, String label)
            throws java.util.concurrent.TimeoutException {
        if (label.equals(String.valueOf(node.getText())) || label.equals(String.valueOf(node.getContentDescription()))) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            node.getBoundsInScreen(bounds);
            if (bounds.isEmpty()) return false;
            // 浮动菜单出现和展开时会重新定位。等窗口静止，再从同一节点读取最终触摸坐标。
            android.graphics.Rect initial = new android.graphics.Rect(bounds);
            getUiAutomation().waitForIdle(300, 3000);
            if (!node.refresh() || !node.isVisibleToUser()) return false;
            node.getBoundsInScreen(bounds);
            if (bounds.isEmpty()) return false;
            log("Selection menu bounds: " + initial.flattenToString() + " -> " + bounds.flattenToString());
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

    /** 单章和长短双章都使用独立的真实索引，避免误把估算页当作实际页。 */
    private BookStore.Book progressText(boolean paged, boolean vertical) throws Exception {
        return progressText(paged, vertical, paged);
    }

    private BookStore.Book progressText(boolean paged, boolean vertical, boolean twoChapters) throws Exception {
        prefs.edit().putBoolean("readerHorizontalPages", paged).putBoolean("immersive", false)
                .putInt("typo_vertical", vertical ? 1 : 0).putInt("style_vertical", vertical ? 1 : 0).commit();
        File file = new File(fixtures, "progress-" + UUID.randomUUID() + ".txt");
        StringBuilder body = new StringBuilder("第一章 开始\n").append(file.getName()).append('\n');
        for (int i = 0; i < 300; i++) body.append("阅读位置检查，行号为 ").append(i).append("。\n\n");
        if (twoChapters) {
            body.append("\n第二章 结尾\n");
            for (int i = 0; i < 510; i++) body.append("第二章的正文，长度不同。\n");
        }
        java.nio.file.Files.write(file.toPath(), body.toString().getBytes(StandardCharsets.UTF_8));
        return importBook(file);
    }

    private View openTextProgress(ReaderActivity reader) throws Exception {
        waitFor("TXT 正文完成排版", () -> main(() -> field(reader, "projection") != null
                && !bool(reader, "restoring") && reader.hasWindowFocus()));
        View footer = main(() -> {
            View root = (View) field(reader, "footer");
            require(findDescription(root, "阅读进度与跳转").performClick(), "打开进度面板");
            return root;
        });
        waitFor("可见进度滑块", () -> main(() -> footer.findViewById(R.id.readerProgressSlider).getWidth() > 0));
        return footer;
    }

    /** 对话框和目录抽屉各有独立窗口。点实际控件或列表项，避免反射跳过入口监听器。 */
    private void historyClick(String label) throws Exception {
        if (Build.VERSION.SDK_INT < 29) throw new AssertionError("窗口检查需要 API 29 及以上");
        waitFor("点击 " + label, () -> main(() -> {
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (!root.hasWindowFocus()) continue;
                ArrayList<View> matches = new ArrayList<>();
                root.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                for (View v : matches) {
                    if (!v.isShown() || !v.isEnabled() || !(label.contentEquals(String.valueOf(v.getContentDescription()))
                            || v instanceof TextView && label.contentEquals(((TextView) v).getText()))) continue;
                    if (v.isClickable() && v.performClick()) return true;
                    for (View row = v; row.getParent() instanceof ViewGroup; row = (ViewGroup) row.getParent()) {
                        if (row.getParent() instanceof android.widget.ListView list) {
                            int index = list.getPositionForView(row);
                            return index >= 0 && list.performItemClick(row, index, list.getItemIdAtPosition(index));
                        }
                    }
                }
            }
            return false;
        }));
        waitForIdleSync();
    }

    /** 等锚点采集和正文排版全部结束，再读取真实视口，不能仅凭章节字段提前判定跳转成功。 */
    private int historyPosition(Activity reader, int chapter) throws Exception {
        waitFor("历史落点：" + chapter, () -> main(() -> reader.hasWindowFocus()
                && integer(reader, "chapter") == chapter && (reader instanceof EpubActivity
                ? bool(reader, "pageReady") && !bool(reader, "jumping") && !bool(reader, "turning")
                : field(reader, "projection") != null && !bool(reader, "restoring"))));
        int position = main(() -> {
            boolean epub = reader instanceof EpubActivity;
            return bool(reader, epub ? "paged" : "horizontalPages") ? integer(reader, "pageIndex")
                    : ((View) field(reader, epub ? "web" : "scroll")).getScrollY();
        });
        log("HISTORY " + reader.getClass().getSimpleName() + " chapter=" + chapter + " position=" + position);
        return position;
    }

    private void historyMove(Activity reader, boolean back, int chapter, int position) throws Exception {
        int action = back ? R.id.readerJumpBack : R.id.readerJumpForward;
        require(main(() -> {
            View button = reader.findViewById(action);
            return button != null && button.isShown() && button.isEnabled() && button.performClick();
        }), back ? "后退可用" : "前进可用");
        int actual = historyPosition(reader, chapter);
        require(actual == position, (back ? "后退" : "前进") + "应回到 " + position + "，实际 " + actual);
    }

    /** 连续走三个抽屉入口，在不同章内逐级回退，再验证原地选择与新分支的前进状态。 */
    private void textHistory() throws Exception {
        BookStore.Book book = progressText(false, false, true);
        AnnotationStore records = new AnnotationStore(target);
        records.insert(book.id, new AnnotationStore.Anchor(1, 1700, 1701, -1, -1, "历史书签"),
                AnnotationStore.TYPE_BOOKMARK, Color.YELLOW, "");
        records.insert(book.id, new AnnotationStore.Anchor(0, 2400, 2404, -1, 2400, "历史标注"),
                AnnotationStore.TYPE_HIGHLIGHT, Color.YELLOW, "");
        ReaderActivity reader = launch(ReaderActivity.class, book);
        historyPosition(reader, 0);
        View scroll = main(() -> (View) field(reader, "scroll"));
        main(() -> { scroll.scrollTo(0, 1173); return null; });
        int start = historyPosition(reader, 0);
        require(start > 0, "从非章首位置开始");
        historyClick("章节目录");
        historyClick("第二章 结尾");
        require(historyPosition(reader, 1) == 0, "目录到第二章首");
        historyClick("章节目录");
        historyClick("书签");
        historyClick("历史书签");
        int mark = historyPosition(reader, 1);
        require(mark > 0, "同章书签位于章内");
        historyClick("章节目录");
        historyClick("笔记与标注");
        historyClick("历史标注");
        int note = historyPosition(reader, 0);
        require(note > start, "跨章标注位于起点之后");
        View footer = openTextProgress(reader);
        historyMove(reader, true, 1, mark);
        historyMove(reader, true, 1, 0);
        historyMove(reader, true, 0, start);
        require(main(() -> !footer.findViewById(R.id.readerJumpBack).isEnabled()), "一次选择只入栈一次");
        historyMove(reader, false, 1, 0);
        historyClick("章节目录");
        historyClick("第二章 结尾");
        openTextProgress(reader);
        historyMove(reader, false, 1, mark);
        historyClick("章节目录");
        historyClick("第一章 开始");
        require(historyPosition(reader, 0) == 0, "改跳第一章首");
        openTextProgress(reader);
        require(main(() -> !footer.findViewById(R.id.readerJumpForward).isEnabled()), "新跳转清除旧前进分支");
        historyMove(reader, true, 1, mark);
        close(reader);
    }

    /** 一处替换跨多行、多个页面，它们的原文位置相同，但回放必须区分用户实际读到的位置。 */
    private void expandedTextHistory(boolean paged) throws Exception {
        BookStore.Book book = progressText(paged, false, true);
        SharedPreferences rules = target.getSharedPreferences("readerDisplayReplacements", Context.MODE_PRIVATE);
        String key = "book:" + book.id;
        JSONObject rule = new JSONObject().put("find", "阅读位置检查，行号为 0。")
                .put("replace", "沿河而行。\n".repeat(80)).put("regex", false);
        String document = new JSONObject().put("version", 1)
                .put("rules", new org.json.JSONArray().put(rule)).toString();
        require(!rules.contains(key) && rules.edit().putString(key, document).commit(), "只设置样书规则");
        try {
            ReaderActivity reader = launch(ReaderActivity.class, book);
            historyPosition(reader, 0);
            if (paged) {
                View footer = openTextProgress(reader);
                require(main(() -> footer.findViewById(R.id.readerNextPage).performClick()), "翻到替换段第二页");
                historyClick("阅读进度与跳转");
            } else {
                main(() -> {
                    TextView text = (TextView) field(reader, "text");
                    int first = text.getText().toString().indexOf("沿河而行");
                    require(first >= 0, "样书已替换");
                    int line = text.getLayout().getLineForOffset(first) + 3;
                    int y = text.getPaddingTop() + text.getLayout().getLineTop(line) + 3;
                    ((View) field(reader, "scroll")).scrollTo(0, y);
                    return null;
                });
            }
            int start = historyPosition(reader, 0);
            require(start > 0, "起点不在章首");
            historyClick("添加或查看书签");
            AnnotationStore records = new AnnotationStore(target);
            AnnotationStore.Anchor mark = records.list(book.id).stream()
                    .filter(r -> AnnotationStore.TYPE_BOOKMARK.equals(r.type)).findFirst().get().anchor;
            require(mark.quote.startsWith("阅读位置检查，行号为 0。"), "起点确实位于同一替换段内");
            historyClick("章节目录");
            historyClick("第二章 结尾");
            require(historyPosition(reader, 1) == 0, "目录到下一章");
            openTextProgress(reader);
            historyMove(reader, true, 0, start);
            historyClick("章节目录");
            historyClick("书签");
            historyClick(mark.quote);
            require(historyPosition(reader, 0) == start, "重选同一书签不能退回替换段开头");
            openTextProgress(reader);
            historyMove(reader, false, 1, 0);
            historyMove(reader, true, 0, start);
            close(reader);
        } finally {
            rules.edit().remove(key).commit();
        }
    }

    /** 存档可把接近末屏视为读完，但会话内后退应精确还原距边界附近的位置。 */
    private void textEdgeHistory() throws Exception {
        ReaderActivity reader = launch(ReaderActivity.class, progressText(false, false, true));
        historyPosition(reader, 0);
        View scroll = main(() -> (View) field(reader, "scroll"));
        int end = main(() -> ((View) field(reader, "text")).getHeight() - scroll.getHeight());
        // end-3 is inside the persistence tolerance on dense displays; history
        // must still restore that exact visible scroll instead of snapping to
        // the real chapter end.
        for (int y : new int[]{end - 3, end - 1, 1}) {
            main(() -> { scroll.scrollTo(0, y); return null; });
            require(historyPosition(reader, 0) == y, "设置距边界附近的起点");
            historyClick("章节目录");
            historyClick("第二章 结尾");
            require(historyPosition(reader, 1) == 0, "目录跳至下一章");
            openTextProgress(reader);
            historyMove(reader, true, 0, y);
        }
        close(reader);
    }

    /** 同一正文把章界从「河畔重逢」移到「夜渡归舟」，旧书签与标注分别落入新第二章和第一章。 */
    private void revisedDirectoryHistory(boolean legacy) throws Exception {
        File file = new File(fixtures, "history-" + UUID.randomUUID() + ".txt");
        String first = "第一章 开端\n" + file.getName() + "\n" + "前段🌱。\n".repeat(90);
        String middle = "河畔重逢\n" + "沿岸前行。\n".repeat(55) + "桥边标注\n" + "路过。\n".repeat(50);
        String last = "夜渡归舟\n" + "行舟。\n".repeat(60) + "船头书签\n" + "后段未读。\n".repeat(200);
        String body = first + middle + last;
        java.nio.file.Files.write(file.toPath(), body.getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(file);
        prefs.edit().putBoolean("readerHorizontalPages", false).putBoolean("immersive", false)
                .putInt("typo_vertical", 0).putInt("style_vertical", 0)
                .putBoolean("chapter_rule_override_" + book.id, true)
                .putInt("chapter_rule_mode_" + book.id, ChapterRule.Mode.CUSTOM.ordinal())
                .putString("chapter_rule_custom_" + book.id, "^夜渡归舟$").commit();
        AnnotationStore records = new AnnotationStore(target);
        // 老版快捷书签只在 sourceStart 保存章首。此处模拟原书未拆章时的首章记录。
        int mark = body.indexOf("船头书签"), note = body.indexOf("桥边标注");
        int stored = legacy ? mark : mark - first.length();
        records.insert(book.id, new AnnotationStore.Anchor(legacy ? 0 : 1, stored, stored + 1, -1,
                legacy ? 0 : mark, "船头书签"), AnnotationStore.TYPE_BOOKMARK, Color.YELLOW, "");
        int from = note - first.length();
        records.insert(book.id, new AnnotationStore.Anchor(1, from, from + 4, -1, note, "桥边标注"),
                AnnotationStore.TYPE_HIGHLIGHT, Color.CYAN, "");
        ReaderActivity reader = launch(ReaderActivity.class, book);
        historyPosition(reader, 0);
        main(() -> {
            LazyChapterBook index = (LazyChapterBook) field(reader, "book");
            require(index.size() == 2 && index.meta(0).charCount == first.length() + middle.length(), "新章界");
            ((View) field(reader, "scroll")).scrollTo(0, 1173);
            return null;
        });
        int start = historyPosition(reader, 0);
        historyClick("章节目录");
        historyClick("书签");
        historyClick("船头书签");
        waitFor("书签落点排版结束", () -> main(() -> reader.hasWindowFocus() && !bool(reader, "restoring")));
        int actual = main(() -> integer(reader, "pendingOffset"));
        int section = main(() -> integer(reader, "chapter"));
        require(section == 1 && actual == last.indexOf("船头书签"),
                "书签应在新第二章 " + last.indexOf("船头书签") + "，实际 " + section + "/" + actual);
        int bookmarkY = historyPosition(reader, 1);
        historyClick("本书标注与笔记");
        // 管理面板默认只显示本章；标注已划到第一章，需像读者一样先切换到全书。
        historyClick("排序：按时间  ·  范围：本章  ·  颜色：全部");
        historyClick("范围：本章（点击改全书）");
        historyClick("高亮 · 桥边标注");
        historyClick("跳到此处");
        int annotationY = historyPosition(reader, 0);
        require(main(() -> {
            Spanned text = (Spanned) ((TextView) field(reader, "text")).getText();
            for (BackgroundColorSpan span : text.getSpans(note, note + 4, BackgroundColorSpan.class)) {
                if (span.getBackgroundColor() == Color.CYAN && text.getSpanStart(span) == note
                        && text.getSpanEnd(span) == note + 4) return integer(reader, "pendingOffset") == note;
            }
            return false;
        }), "标注落点与原文高亮一致");
        historyClick("阅读进度与跳转");
        historyMove(reader, true, 1, bookmarkY);
        historyMove(reader, true, 0, start);
        historyMove(reader, false, 1, bookmarkY);
        historyMove(reader, false, 0, annotationY);
        close(reader);
    }

    /** 旧第二章并入首章后，管理面板与目录抽屉应到达同一个字符，失效记录不能切断前进分支。 */
    private void mergedBookmarkHistory() throws Exception {
        File file = new File(fixtures, "merged-history-" + UUID.randomUUID() + ".txt");
        String first = "第一章 开端\n" + file.getName() + "\n" + "山中🌱。\n".repeat(90);
        String second = "河畔重逢\n" + "沿岸前行。\n".repeat(55) + "渡口旧书签\n" + "后段未读。\n".repeat(100);
        java.nio.file.Files.write(file.toPath(), (first + second).getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(file);
        prefs.edit().putBoolean("readerHorizontalPages", false).putBoolean("immersive", false)
                .putInt("typo_vertical", 0).putInt("style_vertical", 0).commit();
        AnnotationStore records = new AnnotationStore(target);
        int offset = second.indexOf("渡口旧书签"), expected = first.length() + offset;
        records.insert(book.id, new AnnotationStore.Anchor(1, offset, offset + 1, -1, first.length(), "渡口旧书签"),
                AnnotationStore.TYPE_BOOKMARK, Color.YELLOW, "");
        records.insert(book.id, new AnnotationStore.Anchor(99, 10, 12, -1, -1, "失效标注"),
                AnnotationStore.TYPE_HIGHLIGHT, Color.CYAN, "");
        ReaderActivity reader = launch(ReaderActivity.class, book);
        historyPosition(reader, 0);
        main(() -> {
            require(((LazyChapterBook) field(reader, "book")).size() == 1, "合章样书只剩一章");
            ((View) field(reader, "scroll")).scrollTo(0, 1173);
            return null;
        });
        int start = historyPosition(reader, 0);
        historyClick("本书标注与笔记");
        historyClick("书签 · 渡口旧书签");
        historyClick("跳到此处");
        int mark = historyPosition(reader, 0);
        int actual = main(() -> integer(reader, "pendingOffset"));
        require(actual == expected && mark > start, "合章后应到达 " + expected + "，实际 " + actual);
        openTextProgress(reader);
        historyMove(reader, true, 0, start);
        historyClick("章节目录");
        historyClick("笔记与标注");
        historyClick("失效标注");
        require(historyPosition(reader, 0) == start, "失效标注不移动正文");
        View footer = openTextProgress(reader);
        require(main(() -> !footer.findViewById(R.id.readerJumpBack).isEnabled()), "失效标注不产生历史");
        historyMove(reader, false, 0, mark);
        historyMove(reader, true, 0, start);
        historyClick("章节目录");
        historyClick("书签");
        historyClick("渡口旧书签");
        require(historyPosition(reader, 0) == mark, "目录和管理面板使用同一书签落点");
        close(reader);
    }

    /** 章号仍在，但旧字符已超出正文。分别从抽屉、管理面板点击，确认进度和前进目标都还在。 */
    private void staleTextRecordHistory(boolean bookmark) throws Exception {
        BookStore.Book book = progressText(false, false, true);
        String label = bookmark ? "越界书签" : "越界标注";
        AnnotationStore.Anchor stale = new AnnotationStore.Anchor(0, 90000, 90001, -1,
                bookmark ? -1 : 90000, label);
        require(new AnnotationStore(target).insert(book.id, stale, bookmark ? AnnotationStore.TYPE_BOOKMARK
                : AnnotationStore.TYPE_HIGHLIGHT, Color.YELLOW, "") != null, "写入" + label);
        ReaderActivity reader = launch(ReaderActivity.class, book);
        historyPosition(reader, 0);
        main(() -> { ((View) field(reader, "scroll")).scrollTo(0, 1173); return null; });
        int start = historyPosition(reader, 0);
        require(start > 0, "从章中开始");
        historyClick("章节目录");
        historyClick("第二章 结尾");
        require(historyPosition(reader, 1) == 0, "目录跳至第二章");
        openTextProgress(reader);
        historyMove(reader, true, 0, start);
        historyClick("阅读进度与跳转");
        String key = "anchor_" + book.id;
        String before = prefs.getString(key, "");
        if (bookmark) {
            historyClick("章节目录");
            historyClick("书签");
            historyClick(label);
        } else {
            historyClick("本书标注与笔记");
            historyClick("高亮 · " + label);
            historyClick("跳到此处");
        }
        int actual = historyPosition(reader, 0);
        require(actual == start, label + "应留在 " + start + "，实际 " + actual);
        require(!before.isEmpty() && before.equals(prefs.getString(key, "")), "失效记录不能覆盖原进度");
        View footer = openTextProgress(reader);
        require(main(() -> !footer.findViewById(R.id.readerJumpBack).isEnabled()), "失效记录不能入栈");
        historyMove(reader, false, 1, 0);
        close(reader);
    }

    /** 从行内添加书签，跨章再后退。重选书签或同行的另一个字符都不能冲掉前进记录。 */
    private void currentBookmarkHistory(boolean illustrated) throws Exception {
        BookStore.Book book = illustrated ? importBook(epub("CurrentBookmark", true))
                : progressText(false, false, true);
        Activity reader;
        if (illustrated) {
            prefs.edit().putBoolean("epub_paged", false).putInt("typo_vertical", 0)
                    .putInt("epub_scroll_" + book.id, 1273).commit();
            reader = launch(EpubActivity.class, book);
        } else {
            reader = launch(ReaderActivity.class, book);
            historyPosition(reader, 0);
            // 样书在段落间有空行，按实际字号选定一行正文，再裁去行顶 3 像素。
            main(() -> {
                TextView text = (TextView) field(reader, "text");
                int at = text.getText().toString().indexOf("阅读位置检查，行号为 5。");
                require(at >= 0, "找到目标正文");
                int line = text.getLayout().getLineForOffset(at);
                int top = text.getPaddingTop() + text.getLayout().getLineTop(line);
                ((View) field(reader, "scroll")).scrollTo(0, top + 3);
                return null;
            });
        }
        int start = historyPosition(reader, 0);
        require(start > 0, "书签不在章首");
        AnnotationStore records = new AnnotationStore(target);
        historyClick("添加或查看书签");
        waitFor("写入当前位置书签", () -> illustrated
                ? prefs.contains(EpubActivity.BOOKMARK_PREFIX + book.id)
                : records.list(book.id).stream().anyMatch(r -> AnnotationStore.TYPE_BOOKMARK.equals(r.type)));
        String bookmarkQuote = null;
        AnnotationStore.Anchor note;
        if (illustrated) {
            String startCfi = capture((EpubActivity) reader);
            EpubCfi.Location here = EpubCfi.parse(startCfi);
            require(here != null, "起点有文字锚点");
            String adjacent = EpubCfi.create(0, here.path, here.offset + 1);
            double top = assertAnchorVisible((EpubActivity) reader, startCfi, "书签字符可见");
            double adjacentTop = assertAnchorVisible((EpubActivity) reader, adjacent, "同行标注字符可见");
            require(Math.abs(top - adjacentTop) < 1, "相邻字符确实在同一排版行");
            note = new AnnotationStore.Anchor(0, 0, 1, 0, -1, "当前位置标注", adjacent);
        } else {
            AnnotationStore.Anchor mark = records.list(book.id).stream()
                    .filter(r -> AnnotationStore.TYPE_BOOKMARK.equals(r.type)).findFirst().get().anchor;
            bookmarkQuote = mark.quote;
            // 必须用显示行对应的原文字符建标注，不能把 scrollY 像素当成文本偏移。
            int offset = main(() -> {
                TextView text = (TextView) field(reader, "text");
                DisplayReplacements.Result projection = (DisplayReplacements.Result) field(reader, "projection");
                int line = text.getLayout().getLineForVertical(start - text.getPaddingTop());
                int first = text.getLayout().getLineStart(line);
                require(mark.start == projection.sourceOffset(first)
                        && first + 3 < text.getLayout().getLineVisibleEnd(line), "书签和标注在同一正文行");
                return projection.sourceOffset(first + 3);
            });
            note = new AnnotationStore.Anchor(0, offset, offset + 1, -1, offset, "当前位置标注");
        }
        require(records.insert(book.id, note, AnnotationStore.TYPE_HIGHLIGHT, Color.YELLOW, "") != null,
                "写入同行标注");
        historyClick("阅读进度与跳转");
        historyClick("下一章");
        require(historyPosition(reader, 1) == 0, "跳到下一章开头");
        historyMove(reader, true, 0, start);
        historyClick("阅读进度与跳转");
        if (illustrated) {
            historyClick("添加或查看书签");
            historyClick("1 · " + main(() -> ((String[]) field(reader, "titles"))[0]) + " · 滚动位置");
            historyClick("跳转");
        } else {
            historyClick("章节目录");
            historyClick("书签");
            historyClick(bookmarkQuote);
        }
        int actual = historyPosition(reader, 0);
        require(actual == start, "重选原书签应保持 " + start + "，实际 " + actual);
        if (illustrated) {
            historyClick("本书标注与笔记");
            historyClick("第 1 章 · 高亮 · 当前位置标注");
            historyClick("跳到此处");
        } else {
            historyClick("章节目录");
            historyClick("笔记与标注");
            historyClick("当前位置标注");
        }
        int annotationActual = historyPosition(reader, 0);
        require(annotationActual == start,
                "当前行内标注不应吸附到行首，期望 " + start + "，实际 " + annotationActual);
        historyClick("阅读进度与跳转");
        require(main(() -> !reader.findViewById(R.id.readerJumpBack).isEnabled()), "原地选择不增加后退记录");
        historyMove(reader, false, 1, 0);
        close(reader);
    }

    /** 滚动时从半行处跨章；分页时明确请求章首，区别于仅关闭当前章节目录。 */
    private void epubDirectoryHistory(boolean outline) throws Exception {
        BookStore.Book book = importBook(epub("Directory", true));
        prefs.edit().putBoolean("epub_paged", outline).putInt("typo_vertical", 0)
                .putInt("epub_page_" + book.id, 3).putInt("epub_scroll_" + book.id, 1273).commit();
        EpubActivity reader = launch(EpubActivity.class, book);
        int start = historyPosition(reader, 0);
        require(start > 0, "从章中开始");
        historyClick("章节目录");
        if (outline) {
            historyClick("本章提纲");
            historyClick("跳到本章开头");
        } else {
            // 两章可能同名，按真实目录列表的第二行点选。
            waitFor("第二章目录行", () -> main(() -> {
                AlertDialog dialog = (AlertDialog) field(reader, "contentsDialog");
                android.widget.ListView list = (android.widget.ListView) findDescription(
                        dialog.getWindow().getDecorView(), "章节列表");
                View second = list.getChildAt(1 - list.getFirstVisiblePosition());
                return second != null && second.performClick();
            }));
        }
        int destination = outline ? 0 : 1;
        require(historyPosition(reader, destination) == 0, "到达指定章首");
        historyClick("阅读进度与跳转");
        historyMove(reader, true, 0, start);
        historyMove(reader, false, destination, 0);
        close(reader);
    }

    /** 分别在第三、四页保存书签和真实 CFI，从第五页依次点选两条记录。 */
    private void epubRecordHistory() throws Exception {
        BookStore.Book book = importBook(epub("Records"));
        prefs.edit().putBoolean("epub_paged", true).putInt("typo_vertical", 0)
                .putInt("epub_page_" + book.id, 2).commit();
        EpubActivity reader = launch(EpubActivity.class, book);
        require(historyPosition(reader, 0) == 2, "书签所在页");
        historyClick("添加或查看书签");
        waitFor("保存书签", () -> prefs.contains(EpubActivity.BOOKMARK_PREFIX + book.id));
        main(() -> invoke(reader, "turnPage", new Class<?>[]{int.class}, 1));
        require(historyPosition(reader, 0) == 3, "标注所在页");
        String cfi = capture(reader);
        require(!cfi.isEmpty(), "标注有文字锚点");
        new AnnotationStore(target).insert(book.id, new AnnotationStore.Anchor(0, 0, 4, 0, -1, "历史标注", cfi),
                AnnotationStore.TYPE_HIGHLIGHT, Color.YELLOW, "");
        main(() -> invoke(reader, "turnPage", new Class<?>[]{int.class}, 1));
        require(historyPosition(reader, 0) == 4, "从第五页开始");
        historyClick("添加或查看书签");
        historyClick("1 · " + main(() -> ((String[]) field(reader, "titles"))[0]) + " · 保存时第 3 页");
        historyClick("跳转");
        require(historyPosition(reader, 0) == 2, "书签恢复第三页");
        historyClick("本书标注与笔记");
        historyClick("第 1 章 · 高亮 · 历史标注");
        historyClick("跳到此处");
        require(historyPosition(reader, 0) == 3, "标注恢复第四页");
        historyClick("阅读进度与跳转");
        historyMove(reader, true, 0, 2);
        historyMove(reader, true, 0, 4);
        historyMove(reader, false, 0, 2);
        historyMove(reader, false, 0, 3);
        close(reader);
    }

    /** 滚动阅读时，只有后两种失效锚点仍有可用的滚动快照。 */
    private enum BookmarkCase { PAGED, EMPTY, MISSING, SHORTENED }

    /** 先保留可前进的第二章，再通过真实书签列表区分可用快照、跨模式快照和无坐标记录。 */
    private void bookmarkFallbackHistory(BookmarkCase scenario) throws Exception {
        BookStore.Book book = importBook(epub("BookmarkFallback", true));
        prefs.edit().putBoolean("epub_paged", false).putInt("typo_vertical", 0)
                .putInt("epub_scroll_" + book.id, 1273).commit();
        EpubActivity reader = launch(EpubActivity.class, book);
        int start = historyPosition(reader, 0);
        require(start > 0, "从第一章中段开始");
        // 当前章有书签时，工具栏的书签按钮才会打开全书列表。
        historyClick("添加或查看书签");
        waitFor("保存第一章书签", () -> prefs.contains(EpubActivity.BOOKMARK_PREFIX + book.id));
        historyClick("阅读进度与跳转");
        historyClick("下一章");
        require(historyPosition(reader, 1) == 0, "先到第二章章首");
        boolean hasViewport = scenario != BookmarkCase.EMPTY;
        boolean wasPaged = scenario == BookmarkCase.PAGED;
        String missing = scenario == BookmarkCase.SHORTENED ? expiredParagraphCfi(reader)
                : hasViewport ? EpubCfi.create(1, new int[]{999999}, 0) : "";
        AnnotationStore.Anchor mark = new AnnotationStore.Anchor(1, 0, 1, 1, -1, "书签", missing,
                hasViewport, wasPaged, wasPaged ? 2 : 0, wasPaged ? 0 : 1500);
        require(new AnnotationStore(target).insert(book.id, mark, AnnotationStore.TYPE_BOOKMARK,
                Color.YELLOW, "") != null, "写入第二章书签");
        historyMove(reader, true, 0, start);
        historyClick("阅读进度与跳转");
        historyClick("添加或查看书签");
        String label = !hasViewport ? "保存位置" : wasPaged ? "保存时第 3 页" : "滚动位置";
        historyClick("2 · " + main(() -> ((String[]) field(reader, "titles"))[1]) + " · " + label);
        historyClick("跳转");
        waitFor("书签定位结束", () -> main(() -> reader.hasWindowFocus() && bool(reader, "pageReady")
                && !bool(reader, "jumping") && !bool(reader, "turning")));
        int actual = main(() -> integer(reader, "chapter"));
        if (hasViewport && !wasPaged) {
            require(actual == 1, "同模式快照可跨章");
            int restored = historyPosition(reader, 1);
            require(Math.abs(restored - 1500) <= 2, "同模式应退回保存的 1500，实际 " + restored);
            historyClick("阅读进度与跳转");
            historyMove(reader, true, 0, start);
        } else {
            require(actual == 0, "无可用落点应留在第一章，实际第 " + (actual + 1) + " 章");
            require(historyPosition(reader, 0) == start && prefs.getInt("epub_chapter_" + book.id, -1) == 0
                    && prefs.getInt("epub_scroll_" + book.id, -1) == start, "失效书签不能覆盖原位和进度");
            historyClick("阅读进度与跳转");
            require(main(() -> !reader.findViewById(R.id.readerJumpBack).isEnabled()), "失效书签不入栈");
            historyMove(reader, false, 1, 0);
        }
        close(reader);
    }

    /** 章首为图片；从真实段落取路径，仅让已保存的字符偏移越界。 */
    private String expiredParagraphCfi(EpubActivity reader) throws Exception {
        JSONObject paragraph = new JSONObject(js(reader, """
                (function(){
                    var p=Array.from(document.querySelectorAll('[data-cfi]'))
                        .find(e => e.textContent.startsWith('第二章段落0 '));
                    return p && {path:p.getAttribute('data-cfi'),length:p.textContent.length};
                })()
                """));
        int[] path = java.util.Arrays.stream(paragraph.getString("path").split("/"))
                .mapToInt(Integer::parseInt).toArray();
        String stale = EpubCfi.create(1, path, paragraph.getInt("length") + 1);
        require(!stale.isEmpty(), "第二章存在有效段落：" + paragraph);
        log("INFO 段内越界 " + paragraph + " anchor=" + stale);
        return stale;
    }

    /** 段落丢失和段内字符越界都不能退化成普通章首或段尾跳转。 */
    private void missingAnnotationHistory(boolean invalidOffset) throws Exception {
        BookStore.Book book = importBook(epub("MissingAnnotation", true));
        prefs.edit().putBoolean("epub_paged", false).putInt("typo_vertical", 0)
                .putInt("epub_scroll_" + book.id, 1273).commit();
        EpubActivity reader = launch(EpubActivity.class, book);
        int start = historyPosition(reader, 0);
        require(start > 0, "从第一章中段开始");
        historyClick("阅读进度与跳转");
        historyClick("下一章");
        historyPosition(reader, 1);
        String label = invalidOffset ? "越界字符" : "缺失段落";
        String missing = invalidOffset ? expiredParagraphCfi(reader) : EpubCfi.create(1, new int[]{999999}, 0);
        require(new AnnotationStore(target).insert(book.id,
                new AnnotationStore.Anchor(1, 0, 4, 1, -1, label, missing),
                AnnotationStore.TYPE_HIGHLIGHT, Color.YELLOW, "") != null, "写入失效标注");
        historyMove(reader, true, 0, start);
        historyClick("阅读进度与跳转");
        historyClick("本书标注与笔记");
        historyClick("第 2 章 · 高亮 · " + label);
        historyClick("跳到此处");
        waitFor("标注跳转结束", () -> main(() -> reader.hasWindowFocus() && bool(reader, "pageReady")
                && !bool(reader, "jumping") && !bool(reader, "turning")));
        int actual = main(() -> integer(reader, "chapter"));
        require(actual == 0, "失效标注应留在第一章，实际第 " + (actual + 1) + " 章");
        require(historyPosition(reader, 0) == start, "回滚应精确恢复滚动位置");
        require(prefs.getInt("epub_chapter_" + book.id, -1) == 0
                && prefs.getInt("epub_scroll_" + book.id, -1) == start, "失效标注不能覆盖阅读进度");
        historyClick("阅读进度与跳转");
        require(main(() -> !reader.findViewById(R.id.readerJumpBack).isEnabled()), "失败不入栈");
        historyMove(reader, false, 1, 0);
        close(reader);
    }

    /** 字号变化后，同一纵坐标已经是别的段落；必须验证原字符仍在视口内。 */
    private void epubHistoryReflow() throws Exception {
        BookStore.Book book = importBook(epub("ReflowHistory", true));
        prefs.edit().putBoolean("epub_paged", false).putInt("typo_vertical", 0)
                .putInt("epub_scroll_" + book.id, 12573).commit();
        EpubActivity reader = launch(EpubActivity.class, book);
        int original = historyPosition(reader, 0);
        String cfi = capture(reader);
        historyClick("阅读进度与跳转");
        historyClick("下一章");
        historyPosition(reader, 1);
        Object previous = main(() -> field(reader, "currentPage"));
        View footer = openTypography(reader);
        dragSlider(main(() -> findDescription(footer, "字号调节滑块")), .8f, false);
        awaitNewPage(reader, previous);
        historyClick("阅读进度与跳转");
        historyClick("返回上次位置");
        require(historyPosition(reader, 0) != original, "字号变化后不能沿用旧像素");
        assertAnchorVisible(reader, cfi, "重排后回到同一段文字");
        close(reader);
    }

    /** 模拟真实拖动序列，区分系统取消和抬手；只作用于打开的面板。 */
    private void dragProgress(View footer, float fraction, boolean cancel) throws Exception {
        dragSlider(main(() -> footer.findViewById(R.id.readerProgressSlider)), fraction, cancel);
    }

    private void dragSlider(View slider, float fraction, boolean cancel) throws Exception {
        main(() -> {
            long down = SystemClock.uptimeMillis();
            int end = cancel ? android.view.MotionEvent.ACTION_CANCEL : android.view.MotionEvent.ACTION_UP;
            for (int action : new int[]{0, 2, end}) {
                var event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        slider.getWidth() * (action == 0 ? .2f : fraction), slider.getHeight() / 2f, 0);
                try { require(slider.dispatchTouchEvent(event), "滑块响应手势 " + action); }
                finally { event.recycle(); }
            }
            return null;
        });
    }

    /** 从底栏实际入口进入，确保选中的滑块已经挂载并具有真实可拖动宽度。 */
    private View openTypography(Activity reader) throws Exception {
        View footer = main(() -> {
            View root = (View) field(reader, "footer");
            require(findDescription(root, "排版与字号").performClick(), "打开排版面板");
            return root;
        });
        waitFor("字号滑块已布局", () -> main(() -> findDescription(footer, "字号调节滑块").getWidth() > 0));
        return footer;
    }

    /** 取消与抬手从相同起点拖到最大值；前者不触发重排，后者只触发一次。 */
    private void textTypography() throws Exception {
        ReaderActivity reader = launch(ReaderActivity.class, progressText(false, false));
        waitFor("TXT 已就绪", () -> main(() -> field(reader, "projection") != null && !bool(reader, "restoring")));
        View footer = openTypography(reader);
        View font = main(() -> findDescription(footer, "字号调节滑块"));
        int generation = main(() -> integer(reader, "layoutGeneration"));
        int size = main(() -> integer(reader, "fontSize"));
        dragSlider(font, 1f, true);
        require(main(() -> font.isAttachedToWindow() && integer(reader, "layoutGeneration") == generation
                && integer(reader, "fontSize") == size && prefs.getInt("fontSize", -1) == size), "取消保留排版");
        dragSlider(font, 1f, false);
        waitFor("字号最大档生效", () -> main(() -> !bool(reader, "restoring")
                && integer(reader, "fontSize") == org.openleaf.reader.core.TypographyIntent.FONT_MAX));
        require(main(() -> integer(reader, "layoutGeneration") == generation + 1), "抬手只重排一次");
        close(reader);
    }

    /** 排版意图有六档，旧映射只能选到第 5 档；校验重新打开面板仍指向真实末档。 */
    private void epubSpacing() throws Exception {
        prefs.edit().putInt("typo_margin", 2).putInt("typo_line", 2).commit();
        BookStore.Book book = importBook(epub("Spacing"));
        EpubActivity reader = launch(EpubActivity.class, book);
        awaitPage(reader);
        View footer = openTypography(reader);
        for (String name : new String[]{"页边距滑块", "行距滑块"}) {
            Object previous = main(() -> field(reader, "currentPage"));
            View slider = main(() -> findDescription(footer, name));
            dragSlider(slider, 1f, false);
            awaitNewPage(reader, previous);
        }
        require(prefs.getInt("typo_margin", -1) == org.openleaf.reader.core.TypographyIntent.SIDE_MARGIN.length - 1
                && prefs.getInt("typo_line", -1) == org.openleaf.reader.core.TypographyIntent.LINE_SPACING.length - 1,
                "两种间距均能选择最大档");
        main(() -> findDescription(footer, "排版与字号").performClick());
        openTypography(reader);
        main(() -> {
            for (String name : new String[]{"页边距滑块", "行距滑块"}) {
                var range = findDescription(footer, name).createAccessibilityNodeInfo().getRangeInfo();
                require(range.getCurrent() == range.getMax(), "重开面板时读屏值应处于末档：" + name);
            }
            return null;
        });
        close(reader);
    }

    /** 页头和面板来自同一帧；取消不跳，半程落在正文中，末屏重开仍然在末屏。 */
    private void scrollProgress() throws Exception {
        BookStore.Book book = progressText(false, false);
        ReaderActivity reader = launch(ReaderActivity.class, book);
        View footer = openTextProgress(reader);
        main(() -> {
            String header = ((TextView) field(reader, "chapterLabel")).getText().toString();
            String pill = ((TextView) footer.findViewById(R.id.readerProgressPill)).getText().toString();
            require(header.contains("全书约") && pill.endsWith(header.substring(header.indexOf("全书约"))), "页码同步");
            require(!footer.findViewById(R.id.readerNextChapter).isEnabled(), "单章不可跨章");
            View next = findDescription(footer, "下一屏");
            require(next != null && next.isEnabled() && next.performClick(), "下一屏可用");
            return null;
        });
        waitFor("翻屏实际移动", () -> main(() -> integer(reader, "pendingOffset") > 0));
        SystemClock.sleep(300);
        int before = main(() -> integer(reader, "pendingOffset"));
        dragProgress(footer, .5f, true);
        require(main(() -> !bool(reader, "restoring") && integer(reader, "pendingOffset") == before
                && !footer.findViewById(R.id.readerJumpBack).isEnabled()), "取消不移动也不记历史");
        dragProgress(footer, .5f, false);
        waitFor("半程", () -> main(() -> !bool(reader, "restoring")
                && Math.abs(integer(reader, "statusPercent") - 50) <= 2));
        dragProgress(footer, 1f, false);
        waitFor("滚动末屏", () -> main(() -> !bool(reader, "restoring") && bool(reader, "pendingBottom")
                && integer(reader, "statusPercent") == 100 && !findDescription(footer, "下一屏").isEnabled()));
        close(reader);
        ReaderActivity reopened = launch(ReaderActivity.class, book);
        openTextProgress(reopened);
        require(main(() -> bool(reopened, "pendingBottom") && integer(reopened, "statusPercent") == 100),
                "重开仍在末屏");
        close(reopened);
    }

    /** 章首的正文偏移和上边距内的偏移都为零，必须检查实际视口和按钮状态。 */
    private void scrollBoundaries() throws Exception {
        prefs.edit().putInt(ReaderStyle.Visual.TOP.key(), 20).commit();
        ReaderActivity reader = launch(ReaderActivity.class, progressText(false, false, true));
        View footer = openTextProgress(reader);
        View viewport = main(() -> (View) field(reader, "scroll"));
        for (int chapter = 0; chapter < 2; chapter++) {
            if (chapter == 1) {
                main(() -> footer.findViewById(R.id.readerNextChapter).performClick());
                waitFor("第二章首屏", () -> main(() -> !bool(reader, "restoring")
                        && integer(reader, "chapter") == 1 && viewport.getScrollY() == 0));
            }
            turnScreen(reader, footer, "下一屏");
            require(main(() -> viewport.getScrollY() > 0), "翻屏应离开章首");
            turnScreen(reader, footer, "上一屏");
            int y = main(viewport::getScrollY);
            boolean previous = main(() -> findDescription(footer, "上一屏").isEnabled());
            log("TXT 第 " + (chapter + 1) + " 章回翻：scrollY=" + y + " 上一屏=" + previous);
            require(y == 0 && previous == (chapter > 0), "回翻应到视口顶部，只有存在上一章才能继续");
            require(main(() -> footer.findViewById(R.id.readerJumpBack).isEnabled()) == (chapter > 0),
                    "普通翻屏不能创建跳转历史");
        }
        turnScreen(reader, footer, "上一屏");
        require(main(() -> integer(reader, "chapter") == 0 && !viewport.canScrollVertically(1)
                && bool(reader, "pendingBottom")), "回翻跨章应接到上一章末屏");
        turnScreen(reader, footer, "下一屏");
        require(main(() -> integer(reader, "chapter") == 1 && viewport.getScrollY() == 0),
                "正向跨章应接到下一章首屏");
        close(reader);
    }

    /** 等待实际动画或跨章排版完成，兼容系统关闭动画的设备。 */
    private void turnScreen(ReaderActivity reader, View footer, String name) throws Exception {
        require(main(() -> {
            View button = findDescription(footer, name);
            return button.isEnabled() && button.performClick();
        }), name + "可用");
        waitFor(name + "落位", () -> main(() -> {
            android.animation.ValueAnimator motion = (android.animation.ValueAnimator) field(reader, "scrollPageAnimator");
            return !bool(reader, "restoring") && (motion == null || !motion.isStarted());
        }));
    }

    /** 短书的 1% 仍落在第一页，方向键和读屏步进必须能离开原页；指定数值仍按全书百分比跳转。 */
    private void progressSteps() throws Exception {
        prefs.edit().putBoolean("readerHorizontalPages", true).putBoolean("immersive", false)
                .putInt("typo_vertical", 0).putInt("style_vertical", 0).commit();
        File sample = new File(fixtures, "steps-" + UUID.randomUUID() + ".txt");
        StringBuilder body = new StringBuilder(sample.getName()).append('\n');
        for (int i = 1; i <= 100; i++) body.append("第 ").append(i).append(" 行，检查翻页。\n");
        java.nio.file.Files.write(sample.toPath(), body.toString().getBytes(StandardCharsets.UTF_8));
        ReaderActivity reader = launch(ReaderActivity.class, importBook(sample));
        View footer = openTextProgress(reader);
        View slider = main(() -> footer.findViewById(R.id.readerProgressSlider));
        int count = main(() -> ((ReaderPaging) field(reader, "readerPages")).count());
        require(count > 2 && count < 100, "样书要能区分页与百分比：" + count);
        require(main(() -> slider.dispatchKeyEvent(new android.view.KeyEvent(
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))), "方向键已响应");
        waitFor("按键定位完成", () -> main(() -> !bool(reader, "restoring")));
        int page = main(() -> integer(reader, "pageIndex"));
        require(page == 1, "向右应到第 2 页，实际为 " + (page + 1) + "/" + count);
        require(main(() -> slider.performAccessibilityAction(
                android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null)), "读屏可以回翻");
        waitFor("读屏回翻完成", () -> main(() -> !bool(reader, "restoring")));
        require(main(() -> integer(reader, "pageIndex") == 0 && !footer.findViewById(R.id.readerJumpBack).isEnabled()
                && !slider.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null)),
                "步进不产生历史，首页不能继续回翻");
        Bundle args = new Bundle();
        args.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 100);
        require(main(() -> slider.performAccessibilityAction(
                android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), args)),
                "读屏可以指定全书进度");
        waitFor("读屏指定末页", () -> main(() -> !bool(reader, "restoring")
                && integer(reader, "pageIndex") == count - 1 && footer.findViewById(R.id.readerJumpBack).isEnabled()));
        close(reader);
    }

    /** 长书第二页仍显示 0%。触摸原位不能把近似读数当成新目标，但明确指定 0% 必须能回书首。 */
    private void progressThumb() throws Exception {
        prefs.edit().putBoolean("readerHorizontalPages", true).putBoolean("immersive", false)
                .putInt("typo_vertical", 0).putInt("style_vertical", 0).commit();
        File sample = new File(fixtures, "thumb-" + UUID.randomUUID() + ".txt");
        StringBuilder body = new StringBuilder(sample.getName()).append('\n');
        for (int i = 0; i < 6000; i++) body.append("长书正文第 ").append(i).append(" 行。\n");
        java.nio.file.Files.write(sample.toPath(), body.toString().getBytes(StandardCharsets.UTF_8));
        ReaderActivity reader = launch(ReaderActivity.class, importBook(sample));
        View footer = openTextProgress(reader);
        View slider = main(() -> footer.findViewById(R.id.readerProgressSlider));
        main(() -> {
            require(footer.findViewById(R.id.readerNextPage).performClick(), "翻过书首");
            require(integer(reader, "pageIndex") == 1 && integer(reader, "statusPercent") == 0,
                    "样书第二页应与首页共享 0% 读数");
            // 取滑块实际绘制的起点；不依赖设备密度、字号和左右留白。
            float x = (float) invoke(slider, "trackInset", new Class<?>[]{});
            for (float[] path : new float[][]{{x, x}, {x, slider.getWidth() / 2f, x}}) {
                long down = SystemClock.uptimeMillis();
                for (int i = 0; i < path.length; i++) {
                    int action = i == 0 ? android.view.MotionEvent.ACTION_DOWN
                            : i == path.length - 1 ? android.view.MotionEvent.ACTION_UP : android.view.MotionEvent.ACTION_MOVE;
                    var event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                            path[i], slider.getHeight() / 2f, 0);
                    try { require(slider.dispatchTouchEvent(event), "滑块接收手势"); }
                    finally { event.recycle(); }
                }
                require(!bool(reader, "restoring"), "轻点或拖回起点均不应重新排版");
            }
            return null;
        });
        waitFor("轻点结束", () -> main(() -> !bool(reader, "restoring")));
        main(() -> {
            log("轻点 0% 滑块：第 2 页 → 第 " + (integer(reader, "pageIndex") + 1) + " 页");
            require(integer(reader, "pageIndex") == 1 && !footer.findViewById(R.id.readerJumpBack).isEnabled(),
                    "原位轻点应保持第二页且不产生历史");
            require(slider.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null),
                    "无坐标激活可以打开精确跳转");
            return null;
        });
        waitFor("精确跳转弹窗", () -> {
            var root = getUiAutomation().getRootInActiveWindow();
            return root != null && !root.findAccessibilityNodeInfosByText(target.getString(R.string.reader_jump_title)).isEmpty();
        });
        pressBackOnTarget("取消精确跳转");
        waitFor("取消精确跳转", () -> main(reader::hasWindowFocus));
        main(() -> {
            require(integer(reader, "pageIndex") == 1 && !footer.findViewById(R.id.readerJumpBack).isEnabled(),
                    "取消精确跳转保持原位");
            Bundle args = new Bundle();
            args.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 0);
            require(slider.performAccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), args),
                    "显式指定 0% 应生效");
            return null;
        });
        waitFor("显式回书首", () -> main(() -> !bool(reader, "restoring")
                && integer(reader, "pageIndex") == 0 && footer.findViewById(R.id.readerJumpBack).isEnabled()));
        close(reader);
    }

    /** 跨章页码需等目标章排版完成；同页重复提交不应增加历史，后退后的新跳转要清空前进栈。 */
    private void pagedProgress(boolean vertical) throws Exception {
        BookStore.Book book = progressText(true, vertical);
        ReaderActivity reader = launch(ReaderActivity.class, book);
        View footer = openTextProgress(reader);
        ReadestReaderChrome.Host host = main(() -> (ReadestReaderChrome.Host)
                invoke(reader, "createReadestChromeHost", new Class<?>[]{}));
        main(() -> {
            require((Boolean) invoke(reader, "verticalReadingEnabled", new Class<?>[]{}) == vertical, "分页方向正确");
            require(host.navigationState().chapterCount() == 2 && host.navigationState().localPageCount() > 3,
                    "双章样书分页完成");
            host.onSeekChapterPage(1, 2);
            require(!footer.findViewById(R.id.readerProgressSlider).isEnabled(), "恢复中禁止二次定位");
            host.onSeekProgressPercent(100, true);
            return null;
        });
        waitFor("第二章第 3 页", () -> main(() -> !bool(reader, "restoring")
                && integer(reader, "chapter") == 1 && integer(reader, "pageIndex") == 2));
        main(() -> {
            host.onSeekChapterPage(1, 2);
            require(!bool(reader, "restoring"), "相同页不重新加载");
            require(footer.findViewById(R.id.readerJumpBack).performClick(), "后退可用");
            return null;
        });
        waitFor("回到第一章首页", () -> main(() -> !bool(reader, "restoring")
                && integer(reader, "chapter") == 0 && integer(reader, "pageIndex") == 0
                && host.navigationState().canJumpForward() && !host.navigationState().canJumpBack()));
        dragProgress(footer, 1f, false);
        waitFor("实际末页", () -> main(() -> !bool(reader, "restoring")
                && integer(reader, "chapter") == 1 && integer(reader, "statusPercent") == 100
                && !host.navigationState().canNextPage() && !host.navigationState().canJumpForward()));
        int last = main(() -> integer(reader, "pageIndex"));
        close(reader);
        ReaderActivity reopened = launch(ReaderActivity.class, book);
        openTextProgress(reopened);
        require(main(() -> integer(reopened, "chapter") == 1 && integer(reopened, "pageIndex") == last
                && integer(reopened, "statusPercent") == 100), "重开恢复实际末页");
        close(reopened);
    }

    /** 章首有插图，首个文本锚点并不代表滚动位置为零；前进、后退应还原原来的整屏。 */
    private void epubScrollProgress() throws Exception {
        prefs.edit().putBoolean("epub_paged", false).putInt("typo_vertical", 0).commit();
        BookStore.Book book = importBook(epub("Scroll"));
        EpubActivity reader = launch(EpubActivity.class, book);
        awaitPage(reader);
        WebView web = main(() -> (WebView) field(reader, "web"));
        View footer = main(() -> {
            View root = (View) field(reader, "footer");
            require(!bool(reader, "paged") && web.getScrollY() == 0 && web.canScrollVertically(1),
                    "滚动样书从插图开始且有下文");
            require(findDescription(root, "阅读进度与跳转").performClick(), "打开图文进度");
            return root;
        });
        waitFor("图文进度可用", () -> main(() -> footer.findViewById(R.id.readerProgressSlider).getWidth() > 0));
        dragProgress(footer, 1f, false);
        waitFor("图文跳转完成", () -> main(() -> bool(reader, "pageReady")
                && footer.findViewById(R.id.readerJumpBack).isEnabled()));
        boolean bottom = main(() -> !web.canScrollVertically(1) && web.getScrollY() > 0);
        main(() -> footer.findViewById(R.id.readerJumpBack).performClick());
        waitFor("图文回退完成", () -> main(() -> bool(reader, "pageReady")
                && footer.findViewById(R.id.readerJumpForward).isEnabled()));
        int top = main(web::getScrollY);
        main(() -> footer.findViewById(R.id.readerJumpForward).performClick());
        waitFor("图文前进完成", () -> main(() -> bool(reader, "pageReady")
                && footer.findViewById(R.id.readerJumpBack).isEnabled()));
        boolean forwardEnd = main(() -> !web.canScrollVertically(1) && web.getScrollY() > 0);
        int endY = main(web::getScrollY);
        close(reader);
        log("EPUB 书末：Y=" + endY + "，保存=" + prefs.getInt("epub_scroll_" + book.id, 0)
                + "，CFI=" + prefs.getString("epubCfi_" + book.id, ""));
        EpubActivity reopened = launch(EpubActivity.class, book);
        awaitPage(reopened);
        historyPosition(reopened, 0);
        boolean reopenedEnd = main(() -> {
            WebView view = (WebView) field(reopened, "web");
            return view.getScrollY() > 0 && !view.canScrollVertically(1);
        });
        log("EPUB 滚动：到末屏=" + bottom + "，后退 Y=" + top + "，前进到底=" + forwardEnd
                + "，重开到底=" + reopenedEnd);
        close(reopened);
        require(bottom && top == 0 && forwardEnd && reopenedEnd, "章首和书末不能被邻近段落的锚点替代");
    }

    /** 从第二章首屏开始，逐次验证真实 WebView 的边界；普通翻屏不应生成跳转历史。 */
    private void epubScrollChapters() throws Exception {
        BookStore.Book book = importBook(epub("Continuous", true));
        prefs.edit().putBoolean("epub_paged", false).putInt("typo_vertical", 0)
                .putInt("epub_chapter_" + book.id, 1).putBoolean("epubVolumeKeys", true).commit();
        EpubActivity reader = launch(EpubActivity.class, book);
        awaitPage(reader);
        WebView web = main(() -> (WebView) field(reader, "web"));
        View footer = main(() -> (View) field(reader, "footer"));
        require(main(() -> integer(reader, "chapter") == 1 && web.getScrollY() == 0
                && web.canScrollVertically(1) && findDescription(footer, "阅读进度与跳转").performClick()),
                "从第二章首屏打开进度面板");
        waitFor("上一屏可见", () -> main(() -> footer.findViewById(R.id.readerPrevPage).getWidth() > 0));
        require(main(() -> web.getScrollY() == 0 && findDescription(footer, "上一屏").performClick()),
                "展开面板保持位置，点一次上一屏");
        awaitPage(reader);
        log("EPUB 上一屏：章=" + main(() -> integer(reader, "chapter") + 1) + "，Y=" + main(web::getScrollY)
                + "，还有下文=" + main(() -> web.canScrollVertically(1)));
        require(main(() -> integer(reader, "chapter") == 0 && web.getScrollY() > 0
                && !web.canScrollVertically(1) && !footer.findViewById(R.id.readerJumpBack).isEnabled()),
                "回翻应落在第一章末屏且不入栈");
        close(reader);
        log("EPUB 章末：保存=" + prefs.getInt("epub_scroll_" + book.id, 0)
                + "，CFI=" + prefs.getString("epubCfi_" + book.id, ""));
        EpubActivity reopened = launch(EpubActivity.class, book);
        awaitPage(reopened);
        historyPosition(reopened, 0);
        WebView view = main(() -> (WebView) field(reopened, "web"));
        View panel = main(() -> (View) field(reopened, "footer"));
        require(main(() -> integer(reopened, "chapter") == 0 && view.getScrollY() > 0
                && !view.canScrollVertically(1)), "重开仍在上章末屏");
        main(() -> findDescription(panel, "阅读进度与跳转").performClick());
        waitFor("下一屏可见", () -> main(() -> panel.findViewById(R.id.readerNextPage).getWidth() > 0));
        require(main(() -> findDescription(panel, "下一屏").performClick()), "点一次下一屏");
        awaitPage(reopened);
        require(main(() -> integer(reopened, "chapter") == 1 && view.getScrollY() == 0
                && !panel.findViewById(R.id.readerJumpBack).isEnabled()), "正向接到第二章首屏且不入栈");
        // 仅向当前阅读页派发按键，不改变设备实际音量。
        for (int direction : new int[]{-1, 1}) {
            int key = direction < 0 ? android.view.KeyEvent.KEYCODE_VOLUME_UP : android.view.KeyEvent.KEYCODE_VOLUME_DOWN;
            require(main(() -> view.requestFocus()
                    && reopened.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
                    && reopened.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))),
                    "阅读器接收音量翻屏键");
            awaitPage(reopened);
            require(main(() -> direction < 0 ? integer(reopened, "chapter") == 0 && view.getScrollY() > 0
                    && !view.canScrollVertically(1) : integer(reopened, "chapter") == 1 && view.getScrollY() == 0),
                    "音量键与面板翻屏落点相同");
        }
        require(main(() -> !panel.findViewById(R.id.readerJumpBack).isEnabled()
                && panel.findViewById(R.id.readerPrevChapter).performClick()), "普通翻屏后可独立跳上一章");
        waitFor("章键到第一章开头并记历史", () -> main(() -> bool(reopened, "pageReady")
                && integer(reopened, "chapter") == 0 && view.getScrollY() == 0
                && panel.findViewById(R.id.readerJumpBack).isEnabled()));
        close(reopened);
    }

    /** 以实际解码正文为准，检查长书后段的跨章定位、滚屏保存和重开，不从章号猜字符位置。 */
    private void longTextAnchor() throws Exception {
        prefs.edit().putBoolean("readerHorizontalPages", false).putBoolean("immersive", false)
                .putInt("typo_vertical", 0).putInt("style_vertical", 0).commit();
        File file = new File(fixtures, "many-" + UUID.randomUUID() + ".txt");
        StringBuilder text = new StringBuilder();
        for (int n = 1; n <= 512; n++) {
            text.append("第").append(n).append("章 ").append("篇名").append(n).append('\n');
            if (n == 1) text.append(file.getName()).append('\n');
            for (int i = 0; i < (n == 512 ? 120 : n % 7 + 1); i++) text.append("示例段落🌱。\n");
            text.append('\n');
        }
        java.nio.file.Files.write(file.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(file);
        ReaderActivity reader = launch(ReaderActivity.class, book);
        View footer = openTextProgress(reader);
        main(() -> {
            ReadestReaderChrome.Host host = (ReadestReaderChrome.Host)
                    invoke(reader, "createReadestChromeHost", new Class<?>[]{});
            require(host.navigationState().chapterCount() == 512, "多章样书索引完整");
            host.onSeekChapterPage(511, -1);
            return null;
        });
        waitFor("末章章首", () -> main(() -> !bool(reader, "restoring") && integer(reader, "chapter") == 511));
        turnScreen(reader, footer, "下一屏");
        int visible = main(() -> integer(reader, "pendingOffset"));
        close(reader);
        org.openleaf.reader.core.ReadingAnchor anchor = org.openleaf.reader.core.ReadingAnchor.parse(
                prefs.getString("anchor_" + book.id, null));
        require(anchor != null && anchor.chapterOrdinal == 511 && visible > 0 && anchor.chapterCharOffset == visible
                && anchor.sourceCharOffset == text.indexOf("第512章") + anchor.chapterCharOffset, "源偏移与正文一致");
        ReaderActivity reopened = launch(ReaderActivity.class, book);
        openTextProgress(reopened);
        require(main(() -> integer(reopened, "chapter") == 511
                && integer(reopened, "pendingOffset") == anchor.chapterCharOffset), "重开保留末章首行");
        close(reopened);
    }

    /** 真实重建把两章合并后，旧章尾只代表正文中的一个位置，不能再把新章滚到底。 */
    private void mergedChapterEnd() throws Exception {
        File file = new File(fixtures, "merge-" + UUID.randomUUID() + ".txt");
        StringBuilder text = new StringBuilder("第一章 开端\n").append(file.getName()).append('\n');
        for (int i = 0; i < 80; i++) text.append("前段🌱。\n");
        int boundary = text.length();
        text.append("河畔重逢\n");
        for (int i = 0; i < 140; i++) text.append("后段未读。\n");
        java.nio.file.Files.write(file.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        BookStore.Book book = importBook(file);
        String mode = "chapter_rule_mode_" + book.id;
        prefs.edit().putBoolean("readerHorizontalPages", false).putBoolean("immersive", false)
                .putInt("typo_vertical", 0).putInt("style_vertical", 0)
                .putBoolean("chapter_rule_override_" + book.id, true)
                .putInt(mode, ChapterRule.Mode.CUSTOM.ordinal())
                .putString("chapter_rule_custom_" + book.id, "^河畔重逢$").commit();
        ReaderActivity reader = launch(ReaderActivity.class, book);
        openTextProgress(reader);
        main(() -> {
            LazyChapterBook indexed = (LazyChapterBook) field(reader, "book");
            require(indexed.size() == 2 && indexed.meta(0).charCount == boundary, "自定义规则命中的原章界");
            View scroll = (View) field(reader, "scroll");
            scroll.scrollTo(0, ((View) field(reader, "text")).getHeight());
            invoke(reader, "save", new Class<?>[]{});
            return null;
        });
        String key = "anchor_" + book.id;
        ReadingAnchor original = ReadingAnchor.parse(prefs.getString(key, null));
        require(original != null && original.atEnd && original.sourceCharOffset == boundary, "保存第一章末屏");
        main(() -> invoke(reader, "rebuildIndexAndOutline", new Class<?>[]{ChapterRule.class, Runnable.class},
                ChapterRule.conservative(), (Runnable) () -> prefs.edit()
                        .putInt(mode, ChapterRule.Mode.CONSERVATIVE.ordinal()).apply()));
        waitFor("两章合并完成", () -> main(() -> ((LazyChapterBook) field(reader, "book")).size() == 1
                && !bool(reader, "restoring") && reader.hasWindowFocus()));
        int merged = main(() -> integer(reader, "pendingOffset"));
        close(reader);
        // 再模拟在书外更换规则：冷开时仍持有合并前的存档，不能只验证已被重写过的新锚点。
        prefs.edit().putString(key, original.serialize()).commit();
        ReaderActivity reopened = launch(ReaderActivity.class, book);
        openTextProgress(reopened);
        int restored = main(() -> integer(reopened, "pendingOffset"));
        boolean canContinue = main(() -> ((View) field(reopened, "scroll")).canScrollVertically(1));
        close(reopened);
        log("旧章尾=" + boundary + "，合并后=" + merged + "，旧存档重开=" + restored + "，可继续=" + canContinue);
        require(merged == boundary && restored == boundary && canContinue, "章界消失后保留原文位置");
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
            for (int id : new int[]{R.id.readerPrevChapter, R.id.readerNextChapter, R.id.readerPrevPage}) {
                View disabled = footer.findViewById(id);
                require(!disabled.isEnabled() && !disabled.isClickable(), "单章首页边界禁用");
            }
            require(footer.findViewById(R.id.readerNextPage).performClick(), "turn using the reader footer");
            return null;
        });
        waitFor("next page anchor", () -> main(() -> integer(activity, "pageIndex") == 1
                && !bool(activity, "turning") && !prefs.getString(key, "").isEmpty()));
        require(!initial.equals(prefs.getString(key, "")), "next page persists its own text anchor");
        main(() -> {
            View footer = (View) field(activity, "footer");
            require(!footer.findViewById(R.id.readerPrevChapter).isEnabled()
                    && !footer.findViewById(R.id.readerNextChapter).isEnabled()
                    && !footer.findViewById(R.id.readerJumpBack).isEnabled(), "单章中段不能跨章，普通翻页无历史");
            return null;
        });
        dragProgress((View) field(activity, "footer"), 1f, false);
        waitFor("seek to another position", () -> main(() -> bool(activity, "pageReady")
                && !bool(activity, "turning") && integer(activity, "pageIndex") + 1 == integer(activity, "pageCount")));
        main(() -> {
            View footer = (View) field(activity, "footer");
            require(!footer.findViewById(R.id.readerNextPage).isEnabled()
                    && !footer.findViewById(R.id.readerPrevChapter).isEnabled()
                    && footer.findViewById(R.id.readerPrevPage).isEnabled(), "单章末页仅能向前翻页");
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
