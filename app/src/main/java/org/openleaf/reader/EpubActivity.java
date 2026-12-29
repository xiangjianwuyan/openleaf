package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import androidx.core.content.FileProvider;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ActionMode;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.openleaf.reader.core.BookParser;
import org.openleaf.reader.core.EpubCfi;
import org.openleaf.reader.core.EpubDialogueColorizer;
import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.EyeCareReminder;
import org.openleaf.reader.core.ThemeSchemeStore;
import org.openleaf.reader.core.TocFilter;
import org.openleaf.reader.core.ThemePalette;
import org.openleaf.reader.core.UiTokens;
import org.openleaf.reader.core.TypographyCss;
import org.openleaf.reader.core.TypographyIntent;
import org.openleaf.reader.core.ReaderJumpHistory;
import org.openleaf.reader.core.ReaderJumpHistory.Move;
import org.openleaf.reader.core.ReaderNavigationState;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Offline renderer for fragments rebuilt by the EPUB parser, not raw book HTML. */
public final class EpubActivity extends Activity {
    private static final String BASE = "https://epub.openleaf.invalid/";
    private static final String LOG_TAG = "OpenLeafEpub";
    private static final long FONT_WAIT_MILLIS = 4_000L;
    private static final long FONT_POLL_MILLIS = 40L;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Object archiveLock = new Object();
    private BookParser.IllustratedBook archive;
    private BookAccess bookAccess;
    private boolean closed;
    private SharedPreferences prefs;
    private WebView web;
    /** 仅包装原 WebView 的绘制视口，保持分页、触摸与 CFI 仍由原实现负责。 */
    private EpubPageMotionFrame pageMotionFrame;
    private boolean loadingTurnMotion;
    private TextView label, cssStatus, chapterStatus, miniStatus;
    private LinearLayout readingColumn;
    private final android.os.Handler statusHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            updateMiniStatus();
            statusHandler.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L);
        }
    };
    private ReadestReaderChrome chrome;
    private String id;
    private int chapter, scrollY, generation, theme, font;
    private int pageIndex, pageCount = 1, chapterChars;
    /** load 已用负值表示章末；滚动进度沿用同一约定，非负值仍是旧版的像素坐标。 */
    private static final int CHAPTER_END = -1;
    private boolean paged, turning, restoreAtEnd;
    private float touchX, touchY;
    private int touchScrollY;
    private boolean touchActive, touchMoved, touchTop, touchBottom;
    private int pageTurnSerial;
    private ActionMode selectionMode;
    private LinearLayout footer;
    private View topBar;
    private boolean chromeVisible = true;
    private boolean imagePage, imageControlsVisible, volumeTitlePage;
    private FrameLayout readerRoot, topSlot, bottomSlot;
    private boolean restoreConfirmed;
    // 方案 A：护眼提醒只在前台阅读页计时；配色方案为命名共享排版快照。
    private boolean eyeCareResumed;
    private long eyeCareLastTickMs;
    private AlertDialog eyeCareDialog;
    private final Runnable eyeCareTick = this::tickEyeCare;
    private boolean readerResumed;
    private org.openleaf.reader.core.ReadingTimeWindow readingWindow;
    // 0.30.0 #2：有效配色（自定义优先，0 = 未设置回退预设）。
    private int paperColor, inkColor;
    /** 墨水屏模式：叠加在主题之上的纯黑白显示；开启时图片一并灰度化。 */
    private boolean einkMode;
    private boolean bookCss; // 是否套用原书 CSS（安全白名单内联）
    private boolean cjkSerif, originalLayout, dialogueColor;
    private int dialoguePalette;
    private static final String[] DIALOGUE_PALETTE_NAMES = {"靛蓝", "橄榄绿", "梅子紫"};
    private static final String[][] DIALOGUE_PALETTES = {
            {"#41618c", "#77536f"}, {"#55704f", "#bd5138"}, {"#77536f", "#55704f"}
    };
    private String savedCfi; // CFI 主锚点；scrollY 作为回退
    private String[] titles;
    private AlertDialog contentsDialog, styleDialog, bookSearchDialog;
    private int autoTurnIndex;
    private TypographyIntent renderedTypography;
    private int fragmentTextConvert;
    private final android.os.Handler autoHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable autoTurnTask = () -> {
        if (autoTurnIndex <= 0 || bookSearchDialog != null || styleDialog != null || isDestroyed()) return;
        // 精确跳转和朗读弹窗打开时保留源页，关闭后按原周期继续。
        if (hasWindowFocus() && !this.jumping && selectionMode == null) autoTurnStep();
        scheduleAutoTurn();
    };
    /** 全书搜索命中列表与当前项：复用 BookSearch 四模式，UI 提供 n/N 与上一个/下一个。 */
    private java.util.List<EpubSearch.Hit> searchHits = new java.util.ArrayList<>();
    private int activeSearchHit = -1;
    private boolean searchTruncated = false;
    private static final int SEARCH_LIMIT = 10000;
    /** 持久标注（复用 TXT 侧同一张表），EPUB 锚点存 cfiPath 第 7 段。 */
    private AnnotationStore annotations;
    private boolean styleReloadPending, styleReloading;
    private String styleAnchor = "";
    private Page styleRestoredPage;
    private int styleRestoredX, styleRestoredY;
    private String fragment, pageError;
    private long progressCapture;
    private int lastIntent = -1;
    private volatile Page currentPage;
    private static final class Page {
        final String url;
        final byte[] html;
        boolean layoutStarted; // onPageFinished can be delivered more than once for the same document.
        Page(String url, String html) {
            this.url = url;
            this.html = html.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    private boolean pageReady, previewLoading;
    private android.app.Dialog preview;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getStringExtra("bookId");
        if (id == null) { finish(); return; }
        annotations = new AnnotationStore(this);
        prefs = getSharedPreferences("reader", 0);
        migrateLegacyBookmarks();
        chapter = prefs.getInt("epub_chapter_" + id, 0);
        scrollY = prefs.getInt("epub_scroll_" + id, 0);
        // 深色跟随：默认关，未开启时与既有 clamp 语义逐字节一致（T02 只做判定接入）
        theme = ThemeResolver.resolve(prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false),
                getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK,
                prefs.getInt("theme", 0));
        einkMode = prefs.getBoolean(EinkMode.KEY, false);
        ReaderBrightness.apply(this);
        if (prefs.getBoolean("keep_screen_on", false)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        refreshPalette();
        TypographyIntent initialTypography = TypographyIntent.load(new PrefsIntStore(prefs, prefs.edit()));
        font = initialTypography.fontSize();
        autoTurnIndex = initialTypography.autoTurnIndex();
        bookCss = prefs.getBoolean("epubBookCss_" + id, true); // 默认保留原书样式
        cjkSerif = prefs.getBoolean("epubCjkSerif_" + id, false);
        originalLayout = prefs.getBoolean("epubOriginalLayout_" + id, false);
        dialogueColor = prefs.getBoolean("epubDialogueColor_" + id, false);
        dialoguePalette = Math.max(0, Math.min(DIALOGUE_PALETTE_NAMES.length - 1,
                prefs.getInt("epubDialoguePalette_" + id, 0)));
        savedCfi = prefs.getString("epubCfi_" + id, "");
        // EPUB 竖排按屏宽翻页；禁用分页会把书写方向切到 WebView 的另一条滚动轴。
        paged = initialTypography.vertical() || prefs.getBoolean("epub_paged", true);
        pageIndex = Math.max(0, prefs.getInt("epub_page_" + id, 0));
        if (state != null) {
            chapter = state.getInt("chapter", chapter); scrollY = state.getInt("scroll", scrollY);
            savedCfi = state.getString("cfi", savedCfi);
            pageIndex = state.getInt("page", pageIndex);
        } else {
            int requested = getIntent().getIntExtra("epubTargetSpine", -1);
            if (requested >= 0 && requested != chapter) { chapter = requested; scrollY = 0; pageIndex = 0; savedCfi = ""; }
        }
        // Open the archive while the main thread initializes the WebView.
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("qaOpenTrace", false)) {
            qaOpenStarted = android.os.SystemClock.elapsedRealtime();
        }
        startOpening();
        try {
            build();
            traceOpen("web-built");
            readerBuilt = true;
        } catch (RuntimeException unavailable) {
            new AlertDialog.Builder(this).setMessage("系统 WebView 不可用。")
                    .setPositiveButton("纯文字", (d, w) -> plain()).setNegativeButton("返回", (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
        }
    }

    private boolean readerBuilt;
    private final StringBuilder qaOpenStages = new StringBuilder();
    private long qaOpenStarted;

    private synchronized void traceOpen(String stage) {
        if (qaOpenStarted != 0L) qaOpenStages.append(stage).append('=')
                .append(android.os.SystemClock.elapsedRealtime() - qaOpenStarted).append(' ');
    }

    private synchronized String qaOpenStages() { return qaOpenStages.toString(); }

    private void startOpening() {
        worker.execute(() -> {
            try {
                BookStore store = new BookStore(getApplicationContext());
                BookStore.Book book = store.find(id);
                if (!"epub".equals(book.format)) throw new IllegalArgumentException("不是 EPUB 书籍");
                BookAccess access = store.open(book);
                traceOpen("file-ready");
                BookParser.IllustratedBook opened;
                try { opened = BookParser.openIllustratedForReading(access.file, qaOpenStarted == 0L ? null : this::traceOpen); }
                catch (Exception error) { access.close(); throw error; }
                synchronized (archiveLock) {
                    if (closed) { opened.close(); access.close(); return; }
                    bookAccess = access;
                    archive = opened;
                }
                traceOpen("archive-ready");
                String[] names = new String[opened.size()];
                for (int i = 0; i < names.length; i++) names[i] = opened.titleHint(i);
                if (names.length == 0) throw new IllegalArgumentException("没有可阅读的章节");
                runOnUiThread(() -> {
                    if (!readerBuilt || isFinishing() || isDestroyed()) return;
                    titles = names;
                    load(Math.max(0, Math.min(chapter, names.length - 1)), scrollY);
                });
            } catch (Exception error) {
                runOnUiThread(() -> { if (readerBuilt && !isDestroyed() && !isFinishing()) label.setText("无法打开图文版，可切换纯文字。" + message(error)); });
            }
        });
    }

    private final ReaderJumpHistory<Jump> jumpHistory = new ReaderJumpHistory<>(48);
    /** 只供本次历史回放或失败回滚使用。普通书签、标注和冷启动仍按 CFI 定位。 */
    private Jump restoringJump;
    private final class Jump {
        final int spine = chapter, page = pageIndex, scroll = web.getScrollY();
        final boolean wasPaged = paged;
        final int width = web.getWidth(), height = web.getHeight(), contentHeight = web.getContentHeight();
        final float scale = web.getScale();
        final String anchor;
        Jump(String cfi) { anchor = cfi == null ? "" : cfi; }

        /** 换模式、改字号或窗口变化后旧像素不再代表原文位置，交回结构锚点定位。 */
        boolean canReplayScroll(WebView view) {
            return !wasPaged && !paged && spine == chapter && width == view.getWidth()
                    && height == view.getHeight() && scale == view.getScale()
                    && contentHeight > 0 && contentHeight == view.getContentHeight();
        }
    }

    private boolean jumping;
    private boolean canNavigate() { return titles != null && pageReady && !turning && !jumping && web != null; }

    private void jump(int target, double fraction) {
        jumpToTarget(target, 0, "", 0, fraction, Move.NEW, false);
    }

    /**
     * 精确页码和搜索命中使用有备用位置的跳转。书签、标注先由 jumpToRecord 核对坐标。
     *
     * <p>这些入口都必须先保存当前 WebView 落点，再等目标页完成恢复后提交历史。
     * 不能直接调用 {@link #load(int, int, String, int)}，否则后退按钮既没有源位置，
     * 目标加载失败时也无法回到原阅读位置。</p>
     */
    private void jumpToSavedLocation(int target, int scroll, String anchor, int page) {
        String safeAnchor = anchor == null ? "" : anchor;
        jumpToTarget(target, Math.max(0, scroll), safeAnchor, Math.max(0, page), -1, Move.NEW, false);
    }

    /** 书签与标注共用历史提交规则。页码和滚动像素只在保存时的阅读模式下有意义。 */
    private void jumpToRecord(AnnotationStore.Record record) {
        AnnotationStore.Anchor saved = record.anchor;
        boolean bookmark = AnnotationStore.isBookmark(record);
        boolean canFallback = bookmark && saved.hasViewport && saved.paged == paged;
        EpubCfi.Location location = EpubCfi.parse(saved.cfiPath);
        String anchor = location != null && location.spineIndex == saved.chapter ? saved.cfiPath : "";
        // 没有落点和“明确保存了章首”不同。前者不能加载章首，更不能截断前进分支。
        if (titles == null || saved.chapter < 0 || saved.chapter >= titles.length
                || (anchor.isEmpty() && !canFallback)) {
            android.widget.Toast.makeText(this, bookmark ? "这个书签的位置已失效" : "这个标注的位置已失效",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        jumpToTarget(saved.chapter, canFallback && !paged ? saved.scroll : 0, anchor,
                canFallback && paged ? saved.page : 0, -1, Move.NEW, !canFallback);
    }

    /** 现有历史目标和失败回滚都携带原视口；模式变化后不套用另一模式的页码或滚动量。 */
    private void loadJump(Jump entry) {
        load(entry.spine, entry.wasPaged ? 0 : entry.scroll, entry.anchor, entry.wasPaged ? entry.page : 0);
        restoringJump = entry;
    }

    /**
     * 统一执行章节、页码、百分比和已保存锚点跳转。
     *
     * <p>offset 只用于滚动模式；anchor 用于 EPUB CFI；分页模式使用 fallbackPage。
     * 标注和缺少同模式快照的书签必须命中原文，不能把备用章首当成成功。
     * 后退与前进只预读目标，等目标视觉帧确认后再提交历史。</p>
     */
    private void jumpToTarget(int target, int offset, String anchor, int fallbackPage,
                              double fraction, Move move, boolean requireCfi) {
        if (!canNavigate() || selectionMode != null || target < 0 || target >= titles.length) return;
        Jump entry = jumpHistory.target(move);
        if (move != Move.NEW && entry == null) return;
        if (entry == null && target == chapter) {
            // 比较实际落点，不能因显示百分比相同就忽略长章内的移动。
            boolean hasAnchor = anchor != null && !anchor.isEmpty();
            if (paged) {
                int wanted = fraction < 0 ? fallbackPage : Math.min(pageCount - 1, (int)(pageCount * fraction));
                if (!hasAnchor && wanted == pageIndex) return;
            } else {
                long wantedScroll = Math.round((double) scrollRange() * Math.max(0d, fraction));
                int wanted = fraction < 0 ? Math.max(0, offset)
                        : (int) Math.max(0L, Math.min(Integer.MAX_VALUE, wantedScroll));
                if (!hasAnchor && web.getScrollY() == wanted) return;
            }
        }
        final Page expected = currentPage;
        final int origin = pageIndex, y = web.getScrollY(), serial = ++pageTurnSerial;
        jumping = true;
        updateNavigation();
        EpubCfi.Location destination = entry == null && target == chapter && !paged
                ? EpubCfi.parse(anchor) : null;
        captureCfi(destination, (cfi, sameLine) -> {
            if (serial != pageTurnSerial || expected != currentPage || web == null) return;
            jumping = false;
            if (!canNavigate() || selectionMode != null || origin != pageIndex || (!paged && y != web.getScrollY())) {
                updateNavigation();
                return;
            }
            // 同一行的书签和标注可能指向不同字符，按 CFI 重载会把半行位置吸附到固定上边距。
            // 历史回放仍需还原精确视口；搜索即便无需移动，也要显示新选中的命中。
            if (entry == null && target == chapter && !cfi.isEmpty() && (sameLine || cfi.equals(anchor))) {
                updateNavigation();
                applySearchHighlight();
                return;
            }
            Jump source = pageError == null && restoreConfirmed ? new Jump(cfi) : null;
            if (entry != null) {
                loadJump(entry);
            } else {
                load(target, offset, anchor, Math.max(0, fallbackPage), fraction);
            }
            // 仅本次 load 的视觉帧确认后提交；读取坏章时，错误页不能进入历史或覆盖已读位置。
            finishJump = () -> {
                // restoreByCfi 在找不到段落时清空锚点并显示备用页；没有可用快照时，
                // 备用页不是有效落点。先禁止保存，避免回滚时把临时章首写进阅读进度。
                if (requireCfi && !anchor.equals(savedCfi)) restoreConfirmed = false;
                if (!restoreConfirmed || pageError != null) {
                    if (source != null) {
                        android.widget.Toast.makeText(this, "跳转失败，正在返回原位置", android.widget.Toast.LENGTH_SHORT).show();
                        loadJump(source);
                    }
                    return;
                }
                boolean changed = source != null && (source.spine != chapter
                        || (paged ? source.page != pageIndex : source.scroll != web.getScrollY()));
                jumpHistory.commit(move, source, changed);
            };
        });
    }

    private Runnable finishJump;

    private ReaderNavigationState progressNavigationState() {
        boolean ready = titles != null && web != null && pageReady;
        boolean busy = turning || jumping || selectionMode != null;
        boolean scrollPrev = web != null && web.canScrollVertically(-1);
        boolean scrollNext = web != null && web.canScrollVertically(1);
        return ReaderNavigationState.of(ready, busy, chapter,
                titles == null ? 0 : titles.length,
                paged ? pageIndex : -1, paged ? pageCount : 0,
                scrollPrev, scrollNext, jumpHistory.backCount() > 0, jumpHistory.forwardCount() > 0);
    }

    private int scrollRange() {
        return Math.max(0, Math.round(web.getContentHeight() * web.getScale()) - web.getHeight());
    }

    private void themeChrome() {
        if (chrome != null) chrome.applyTheme(android.graphics.Color.luminance(paperColor) < 0.215, einkMode);
    }

    private ReadestReaderChrome.Host chromeHost() {
        return new ReadestReaderChrome.Host() {
            public boolean isCurrentChapterBookmarked() {
                for (AnnotationStore.Record record : annotations.list(id, AnnotationStore.SORT_TIME, -1)) {
                    if (AnnotationStore.isBookmark(record)
                            && record.anchor != null && record.anchor.chapter == chapter) return true;
                }
                return false;
            }
            public void onToggleBookmark() { if (isCurrentChapterBookmarked()) showBookmarks(); else addBookmark(); }
            public void onOpenTranslateOrAi() { openTranslation(); }
            public void onOpenAnnotations() {
                if (selectionMode != null) annotateSelection(true, null, selectionMode);
                else showAnnotations();
            }
            public void onOpenSearch() { searchText(); }
            public void onOpenMoreMenu(View anchor) { openChromeMenu(anchor); }
            public void onCloseReader() { finish(); }
            public void onOpenBookDetail() { startActivity(new Intent(EpubActivity.this, BookDetailActivity.class).putExtra("bookId", id)); }
            public void onOpenTocSheet() { contents(); }
            public void onOpenSpeech() { openSpeechControls(); }
            public ReaderNavigationState navigationState() { return progressNavigationState(); }
            public boolean hasProgressIndex() { return titles != null && titles.length > 0 && pageError == null; }
            public String getProgressPillLabel() {
                if (pageError != null) return pageError;
                if (titles == null || !pageReady) return "正在载入…";
                String scope = titles.length == 1 ? getString(R.string.reader_progress_single)
                        : getString(R.string.reader_progress_chapter, chapter + 1, titles.length);
                if (paged) return getString(R.string.reader_progress_pages, scope, pageIndex + 1, pageCount);
                int range = scrollRange();
                return range <= 0 ? scope : scope + " · 本章 " + Math.min(100, Math.round(100f * web.getScrollY() / range)) + "%";
            }
            public int getProgressPercent() {
                if (!hasProgressIndex() || web == null) return 0;
                double local = paged ? pageIndex / (double)Math.max(1, pageCount) : web.getScrollY() / (double)Math.max(1, scrollRange());
                if (chapter == titles.length - 1 && (paged ? pageIndex + 1 >= pageCount : !web.canScrollVertically(1))) return 100;
                return Math.min(99, (int)Math.round(100 * (chapter + local) / titles.length));
            }
            public String getProgressChapterTitle(int index) { return titles[index] == null ? "" : titles[index]; }
            public String getProgressPreviewForPercent(int percent) {
                if (!hasProgressIndex()) return "正在载入…";
                int target = Math.min(titles.length - 1, (int)(percent * titles.length / 100.0));
                return getString(R.string.reader_jump_percent, percent, target + 1);
            }
            public String getProgressHistoryLabel() {
                return getString(R.string.reader_jump_history, jumpHistory.backCount(), jumpHistory.forwardCount());
            }
            public void onSeekProgressPercent(int percent, boolean finished) {
                if (!finished || !hasProgressIndex() || !navigationState().canSeek()) return;
                double position = Math.max(0, Math.min(100, percent)) * titles.length / 100.0;
                int target = Math.min(titles.length - 1, (int)position);
                jump(target, position - target);
            }
            public void onSeekChapterPage(int index, int page) {
                if (navigationState().canSeek() && (page < 0 || paged))
                    jumpToSavedLocation(index, 0, "", page);
            }
            public void onPrevChapter() { if (navigationState().canPreviousChapter()) jump(chapter - 1, 0); }
            public void onNextChapter() { if (navigationState().canNextChapter()) jump(chapter + 1, 0); }
            public void onPrevPage() { if (navigationState().canPreviousPage()) turnPage(-1); }
            public void onNextPage() { if (navigationState().canNextPage()) turnPage(1); }
            public void onJumpBack() {
                if (navigationState().canJumpBack()) jumpToTarget(chapter, 0, "", 0, -1, Move.BACK, false);
            }
            public void onJumpForward() {
                if (navigationState().canJumpForward()) jumpToTarget(chapter, 0, "", 0, -1, Move.FORWARD, false);
            }
            public int getFontSizeSp() { return font; }
            public void onSetFontSizeSp(int value) { changeFont(value - font, chrome::syncDynamicState); }
            // 直接按共享档位调节，保证最后一档也能显示、选择和恢复。
            public boolean canOverrideSpacing() { return !originalLayout; }
            public int maxMarginLevel() { return TypographyIntent.SIDE_MARGIN.length - 1; }
            public int maxLineLevel() { return TypographyIntent.LINE_SPACING.length - 1; }
            public int getMarginLevel() { return currentTypography().marginIndex(); }
            public int getLineLevel() { return currentTypography().lineIndex(); }
            public void onSetMarginLevel(int value) { setTier("margin", TypographyIntent.MARGIN, value); }
            public void onSetLineLevel(int value) { setTier("line", TypographyIntent.LINE, value); }
            private void setTier(String key, int field, int value) {
                if (originalLayout || value == currentTypography().get(field)) return;
                prefs.edit().remove(layoutKey(key)).apply();
                updateTypography(field, value, chrome::syncDynamicState);
            }
            public void onOpenMoreTypographySettings() { settings(true); }
            public int getThemeIndex() { return theme; }
            public boolean isEinkMode() { return einkMode; }
            public void onSelectTheme(int index) {
                theme = ThemePalette.clamp(index);
                einkMode = false;
                prefs.edit().putInt("theme", theme).putBoolean(ThemeResolver.KEY_FOLLOW, false).putBoolean(EinkMode.KEY, false).apply();
                refreshPalette(); requestStyleReload();
            }
            public void onToggleEinkMode() {
                einkMode = !einkMode;
                prefs.edit().putBoolean(EinkMode.KEY, einkMode).apply();
                refreshPalette(); requestStyleReload();
            }
            public void onOpenThemeSchemes() { openThemeSchemes(); }
            public void onBrightnessUpdated() { scheduleAutoTurn(); }
        };
    }

    @Override public void onBackPressed() {
        if (chrome != null && chrome.isPanelOpen()) {
            chrome.collapsePanel();
            return;
        }
        if (imagePage ? !imageControlsVisible : !chromeVisible) {
            showChromeForBack();
            return;
        }
        super.onBackPressed();
    }

    private void showChromeForBack() {
        if (imagePage) {
            imageControlsVisible = true;
            applyImageChrome();
            return;
        }
        chromeVisible = true;
        animateBar(topBar, true, -1);
        animateBar(footer, true, 1);
        updateMiniStatus();
        applySystemBarsForChrome();
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        readerRoot = root;
        Ui.mount(this, root, Ui.color(this, UiTokens.Role.BACKGROUND));
        Ui.stableReaderInsets(this, root, () -> imagePage && !imageControlsVisible);
        // Keep both chrome slots measured when hidden. Pagination stays stable and chrome
        // cannot cover the WebView, regardless of text scaling or toolbar height.
        readingColumn = Ui.column(this);
        readingColumn.setBackgroundColor(paperColor);
        root.addView(readingColumn, new FrameLayout.LayoutParams(-1, -1));
        chapterStatus = Ui.text(this, "正在打开 EPUB…", 11, inkColor);
        chapterStatus.setSingleLine(); chapterStatus.setEllipsize(TextUtils.TruncateAt.END);
        chapterStatus.setGravity(android.view.Gravity.CENTER_VERTICAL);
        chapterStatus.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        chapterStatus.setVisibility(View.INVISIBLE);
        chrome = new ReadestReaderChrome(this, chromeHost());
        topBar = chrome.buildTopBar();
        label = Ui.text(this, "正在打开 EPUB…", 11, Ui.color(this, UiTokens.Role.SECONDARY));
        label.setSingleLine(); label.setEllipsize(TextUtils.TruncateAt.END);
        cssStatus = Ui.text(this, ExternalCssStore.lastStatus() == null
                ? "未导入外部样式（当前使用原书样式 / 应用统一样式）" : ExternalCssStore.lastStatus(), 12, Ui.color(this, UiTokens.Role.SECONDARY));
        cssStatus.setMaxLines(2); Ui.pad(cssStatus, 8); cssStatus.setVisibility(View.GONE);
        web = new WebView(this);
        web.setSaveEnabled(false);
        web.setOverScrollMode(android.view.View.OVER_SCROLL_NEVER);
        web.setHorizontalScrollBarEnabled(false);
        web.setOnTouchListener(this::onReaderTouch);
        web.setBackgroundColor(paperColor);
        // 仅用于我们注入的 CFI 定位脚本；书内 script 已被 BookParser 剥离，
        // 且 CSP default-src 'none' 阻止任何外部/内联脚本，页面内容仍不可执行脚本。
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setAllowFileAccess(false);
        // The synthetic HTTPS image origin must reach shouldInterceptRequest.
        // Every resource outside its local image handler receives a blocked response.
        web.getSettings().setDomStorageEnabled(false);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        // Without a wide viewport the layout viewport (CSS px) disagrees with window.innerHeight,
        // so paged content overflows by one line and the footer clips the last line.
        web.getSettings().setUseWideViewPort(true);
        web.getSettings().setLoadWithOverviewMode(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                String prefix = BASE + "preview/";
                if (request.isForMainFrame() && request.hasGesture() && url.startsWith(prefix)) {
                    String token = url.substring(prefix.length());
                    if (token.matches("[0-9]{1,8}")) openPreview(token);
                }
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                Page page = currentPage;
                if (request.isForMainFrame() && page != null && page.url.equals(url))
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(page.html));
                if (!request.isForMainFrame() && url.startsWith(BASE + "image/")) {
                    String token = url.substring((BASE + "image/").length());
                    if (token.matches("[0-9]{1,8}")) {
                        try {
                            BookParser.EpubImage image;
                            synchronized (archiveLock) { image = closed || archive == null ? null : archive.image(token); }
                            if (image != null) {
                                BitmapFactory.Options bounds = new BitmapFactory.Options();
                                bounds.inJustDecodeBounds = true;
                                BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.length, bounds);
                                if (bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth <= 8192
                                        && bounds.outHeight <= 8192 && (long) bounds.outWidth * bounds.outHeight <= 20_000_000)
                                    return new WebResourceResponse(image.mime, null, new ByteArrayInputStream(image.bytes));
                            }
                        } catch (Exception ignored) { /* Broken images do not prevent text reading. */ }
                    }
                }
                if (!request.isForMainFrame() && "GET".equals(request.getMethod())
                        && url.startsWith(BASE + "font/")) {
                    String token = url.substring((BASE + "font/").length());
                    if (token.matches("[0-9]{1,8}")) {
                        try {
                            BookParser.EpubFont fontResource;
                            synchronized (archiveLock) {
                                fontResource = closed || archive == null ? null : archive.font(token);
                            }
                            // Core validates the archive entry, size and font signature. Keep the
                            // WebView boundary bounded too; never delegate a missing font to HTTPS.
                            if (fontResource != null && fontResource.bytes != null
                                    && fontResource.bytes.length > 0 && fontResource.bytes.length <= 8 * 1024 * 1024
                                    && ("font/ttf".equals(fontResource.mime) || "font/otf".equals(fontResource.mime)
                                    || "font/woff".equals(fontResource.mime) || "font/woff2".equals(fontResource.mime))) {
                                return new WebResourceResponse(fontResource.mime, null, 200, "OK",
                                        java.util.Collections.singletonMap("X-Content-Type-Options", "nosniff"),
                                        new ByteArrayInputStream(fontResource.bytes));
                            }
                            android.util.Log.w(LOG_TAG, "Rejected local EPUB font token=" + token);
                        } catch (Exception error) {
                            android.util.Log.w(LOG_TAG, "Local EPUB font failed token=" + token, error);
                        }
                    }
                }
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", null, new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView view, String url) {
                Page page = currentPage;
                if (page == null || !url.equals(page.url) || web != view || page.layoutStarted) return;
                page.layoutStarted = true;
                traceOpen("web-page-finished");
                final int target = scrollY;
                final int myGeneration = generation;
                awaitFonts(view, page, myGeneration, () -> view.postVisualStateCallback(myGeneration, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long token) {
                        if (web != view || token != myGeneration || currentPage != page) return;
                        view.evaluateJavascript(EpubPageLayout.bootstrap(paged, imagePage, myGeneration,
                                renderedTypography != null && renderedTypography.vertical()), ignored -> {
                            if (web != view || myGeneration != generation || currentPage != page) return;
                            int seekY = target;
                            if (seekFraction >= 0) {
                                if (paged && readPageMetrics(ignored)) {
                                    pageIndex = Math.min(pageCount - 1, (int)(pageCount * seekFraction));
                                } else if (!paged) {
                                    seekY = (int)Math.round(scrollRange() * seekFraction);
                                }
                                seekFraction = -1;
                            }
                            restoreByCfi(view, savedCfi, seekY, () -> {
                                if (web != view || myGeneration != generation || currentPage != page) return;
                                pageReady = true; turning = false;
                                Runnable completed = finishJump;
                                finishJump = null;
                                if (completed != null) completed.run();
                                if (currentPage != page) return;
                                if (pageMotionFrame != null) pageMotionFrame.enter();
                                 startReadingWindowIfReady();
                                traceOpen("ready");
                                qaOpenStarted = 0L;
                                if (styleReloading) {
                                    styleReloading = false;
                                    styleRestoredPage = page;
                                    styleRestoredX = view.getScrollX();
                                    styleRestoredY = view.getScrollY();
                                }
                                syncSharedTypography();
                                if (styleReloading) return;
                                if (styleReloadPending) { applyStyleWhenReady(); return; }
                                updateNavigation();
                                // Only persist once the intended page was reached, otherwise a failed
                                // first paint would overwrite the good anchor with page one.
                                if (restoreConfirmed) save(true);
                                repaintRestoredPage(view, page);
                                applySearchHighlight();
                                renderAnnotations();
                                dumpQaMetrics(view);
                            });
                        });
                    }
                }));
            }
        });
        pageMotionFrame = new EpubPageMotionFrame(this);
        pageMotionFrame.addView(web, new FrameLayout.LayoutParams(-1, -1));
        readingColumn.addView(pageMotionFrame, new LinearLayout.LayoutParams(-1, 0, 1));
        web.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (!paged && !chromeVisible) updateMiniStatus();
            if (!paged && pageReady) chrome.syncScrollProgress();
        });
        miniStatus = Ui.text(this, "", 11, inkColor);
        miniStatus.setSingleLine(); miniStatus.setEllipsize(TextUtils.TruncateAt.END);
        miniStatus.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.END);
        miniStatus.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        miniStatus.setVisibility(View.INVISIBLE);
        topSlot = new FrameLayout(this);
        topSlot.addView(topBar, new FrameLayout.LayoutParams(-1, -2));
        topSlot.addView(chapterStatus, new FrameLayout.LayoutParams(-1, Ui.dp(this, 26), android.view.Gravity.BOTTOM));
        readingColumn.addView(topSlot, 0, new LinearLayout.LayoutParams(-1, -2));
        // Reserve only the fixed action row. Inline panels overlay the page without resizing it.
        footer = Ui.column(this);
        footer.addView(chrome.buildBottomChrome());
        footer.addView(cssStatus);
        bottomSlot = new FrameLayout(this);
        bottomSlot.addView(miniStatus, new FrameLayout.LayoutParams(-1, Ui.dp(this, 24), android.view.Gravity.BOTTOM));
        readingColumn.addView(bottomSlot, new LinearLayout.LayoutParams(-1, Ui.dp(this, 59)));
        root.addView(footer, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
        label.setGravity(android.view.Gravity.CENTER);
        label.setBackgroundColor(paperColor);
        root.addView(label, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER));
        themeChrome();
        updateNavigation();
    }

    /** Await the actual FontFaceSet promise; the Java watchdog also covers a missing JS callback. */
    private void awaitFonts(WebView view, Page page, int expectedGeneration, Runnable onReady) {
        final class FontWait implements Runnable {
            boolean finished;
            final long deadline = android.os.SystemClock.uptimeMillis() + FONT_WAIT_MILLIS;
            final Runnable timeout = () -> complete("font readiness timed out after " + FONT_WAIT_MILLIS + "ms");

            boolean current() {
                return web == view && currentPage == page && generation == expectedGeneration
                        && !isFinishing() && !isDestroyed();
            }

            void complete(String warning) {
                if (finished) return;
                finished = true;
                view.removeCallbacks(this);
                view.removeCallbacks(timeout);
                if (!current()) return;
                if (warning != null) android.util.Log.w(LOG_TAG, warning + "; continuing chapter=" + chapter
                        + " generation=" + expectedGeneration);
                onReady.run();
            }

            @Override public void run() {
                if (finished) return;
                if (!current()) { complete(null); return; }
                if (android.os.SystemClock.uptimeMillis() >= deadline) { timeout.run(); return; }
                String script = "(function(){try{"
                        + "if(!document.fonts)return ['unsupported',0];"
                        + "document.body.offsetHeight;"
                        + "var s=window.__openleafFontWait;"
                        + "if(!s){s=window.__openleafFontWait={state:'loading'};"
                        + "document.fonts.ready.then(function(){s.state='ready';},function(){s.state='failed';});}"
                        + "var errors=0;document.fonts.forEach(function(f){if(f.status==='error')errors++;});"
                        + "return [s.state==='ready'&&document.fonts.status!=='loaded'?'loading':s.state,errors];"
                        + "}catch(e){return ['failed',0];}})()";
                try {
                    view.evaluateJavascript(script, value -> {
                        if (finished) return;
                        if (!current()) { complete(null); return; }
                        try {
                            org.json.JSONArray state = new org.json.JSONArray(value);
                            String status = state.getString(0);
                            int failures = state.optInt(1);
                            if ("ready".equals(status)) {
                                complete(failures == 0 ? null : "EPUB fonts failed=" + failures);
                            } else if ("loading".equals(status)) {
                                view.postDelayed(this, FONT_POLL_MILLIS);
                            } else {
                                complete("EPUB font readiness " + status);
                            }
                        } catch (Exception invalid) {
                            complete("Invalid EPUB font readiness response: " + value);
                        }
                    });
                } catch (RuntimeException error) {
                    complete("EPUB font readiness evaluation failed: " + error);
                }
            }
        }
        FontWait wait = new FontWait();
        view.postDelayed(wait.timeout, FONT_WAIT_MILLIS);
        wait.run();
    }

    private static final String EPUB_VOLUME_KEYS = "epubVolumeKeys";

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int key = event.getKeyCode();
        if ((key == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || key == android.view.KeyEvent.KEYCODE_VOLUME_UP)
                && prefs != null && prefs.getBoolean(EPUB_VOLUME_KEYS, false)
                && web != null && !isFinishing() && hasWindowFocus()
                && selectionMode == null && (getCurrentFocus() == null || getCurrentFocus() == web)) {
            // 跨章按下后页面随即进入加载态，抬键仍由阅读器消费；忙碌时由 turnPage 拦截重复请求。
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                turnPage(key == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onActionModeStarted(ActionMode mode) {
        super.onActionModeStarted(mode);
        if (mode.getType() != ActionMode.TYPE_FLOATING) return;
        selectionMode = mode;
        if (chrome != null) chrome.syncDynamicState();
        // WebView 的 selection ActionMode 无法用 TextView 的 custom callback，只能在
        // 系统菜单创建后注入条目。沿用 TXT 侧同样的三项，保留系统原有的复制/全选/翻译。
        android.view.Menu menu = mode.getMenu();
        if (menu == null) return;
        menu.add(0, 101, 0, "高亮").setOnMenuItemClickListener(item -> {
            annotateSelection(false, AnnotationStore.STYLE_HIGHLIGHT, mode); return true;
        });
        menu.add(0, 102, 1, "划线").setOnMenuItemClickListener(item -> {
            annotateSelection(false, AnnotationStore.STYLE_UNDERLINE, mode); return true;
        });
        menu.add(0, 103, 2, "写批注").setOnMenuItemClickListener(item -> {
            annotateSelection(true, null, mode); return true;
        });
    }

    @Override public void onActionModeFinished(ActionMode mode) {
        if (selectionMode == mode) selectionMode = null;
        if (chrome != null) chrome.syncDynamicState();
        super.onActionModeFinished(mode);
    }

    private boolean onReaderTouch(View view, MotionEvent event) {
        if (selectionMode != null) { touchActive = false; return false; }
        int action = event.getActionMasked();
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        if (action == MotionEvent.ACTION_DOWN) {
            touchX = event.getX(); touchY = event.getY();
            touchActive = true; touchMoved = false;
            touchScrollY = web.getScrollY();
            touchTop = !web.canScrollVertically(-1);
            touchBottom = !web.canScrollVertically(1);
            return false;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) touchActive = false;
        if (!touchActive) return false;
        float dx = event.getX() - touchX, dy = event.getY() - touchY;
        if (Math.abs(dx) >= slop || Math.abs(dy) >= slop) touchMoved = true;
        if (action != MotionEvent.ACTION_UP) return false;
        touchActive = false;

        long elapsed = event.getEventTime() - event.getDownTime();
        if (!touchMoved && elapsed >= ViewConfiguration.getLongPressTimeout()) return false;
        int swipe = Ui.dp(this, 48);
        int direction = 0;
        if (paged && touchMoved && Math.abs(dx) > swipe && Math.abs(dx) > Math.abs(dy) * 1.4f) {
            direction = dx < 0 ? 1 : -1;
        } else if (!paged && touchMoved && Math.abs(dy) > swipe && Math.abs(dy) > Math.abs(dx) * 1.4f) {
            // An ordinary drag may finish at the edge; only a push starting there crosses chapters.
            if (dy < 0 && touchBottom) direction = 1;
            if (dy > 0 && touchTop) direction = -1;
        }
        if (touchMoved && direction == 0) return false;

        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        web.onTouchEvent(cancel);
        cancel.recycle();
        if (direction != 0) {
            turnPage(direction);
        } else {
            // Cancel the WebView tap before routing it; a short tap never becomes text selection.
            float x = touchX / Math.max(1, view.getWidth());
            float y = touchY / Math.max(1, view.getHeight());
            if (pageReady && !turning) {
                if (imagePage) { dispatchReaderTap(paged ? x : y); return true; }
                Page expected = currentPage;
                web.evaluateJavascript("window.__openleafReader.illustrationAt(" + x + "," + y + ")", value -> {
                    if (expected != currentPage || web == null || turning || selectionMode != null) return;
                    if (value != null && value.length() >= 2 && value.charAt(0) == '"' && value.charAt(value.length() - 1) == '"') {
                        String hit = value.substring(1, value.length() - 1);
                        if (hit.startsWith("video:")) {
                            openVideo(org.openleaf.reader.core.EpubVideoLayout.videoTokenFromDataAttr(hit.substring(6)));
                        } else if (hit.startsWith("image:")) {
                            openPreview(hit.substring(6));
                        } else if (hit.matches("[0-9]{1,8}")) {
                            openPreview(hit); // Older scripts return a bare numeric token.
                        } else dispatchReaderTap(paged ? x : y);
                    } else dispatchReaderTap(paged ? x : y);
                });
            } else if (!pageReady && (paged ? x : y) >= .35f && (paged ? x : y) <= .65f) {
                toggleChrome();
            }
        }
        return true;
    }

    private void dispatchReaderTap(float fraction) {
        if (fraction >= .35f && fraction <= .65f) { toggleChrome(); return; }
        int direction = fraction < .35f ? -1 : 1;
        if (paged || (direction < 0 ? touchTop : touchBottom)) {
            turnPage(direction);
        } else {
            int step = Math.max(1, web.getHeight() - Ui.dp(this, 48));
            web.scrollTo(0, Math.max(0, touchScrollY + direction * step));
        }
    }

    private void openPreview(String token) {
        if (previewLoading || preview != null || isFinishing() || isDestroyed()) return;
        previewLoading = true;
        Page page = currentPage;
        worker.execute(() -> {
            android.graphics.Bitmap bitmap = null;
            try {
                BookParser.EpubImage image;
                synchronized (archiveLock) { image = closed || archive == null ? null : archive.image(token); }
                if (image != null) {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.length, options);
                    if (options.outWidth > 0 && options.outHeight > 0 && options.outWidth <= 8192
                            && options.outHeight <= 8192 && (long) options.outWidth * options.outHeight <= 20_000_000) {
                        options.inJustDecodeBounds = false;
                        options.inSampleSize = 1;
                        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 3072)
                            options.inSampleSize *= 2;
                        bitmap = BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.length, options);
                    }
                }
            } catch (Exception ignored) { /* Report unavailable images in the reader. */ }
            android.graphics.Bitmap result = bitmap;
            runOnUiThread(() -> {
                previewLoading = false;
                if (isFinishing() || isDestroyed() || currentPage != page) {
                    if (result != null) result.recycle();
                    return;
                }
                if (result == null) {
                    android.widget.Toast.makeText(this, "此插图无法预览", android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                preview = EpubImagePreview.show(this, result);
                preview.setOnDismissListener(dialog -> preview = null);
            });
        });
    }

    /** 海报点按 → 全屏播放器。视频字节从归档解出后写入应用私有缓存，
     * 通过 FileProvider 授予一次性读权限；不改写 WebView CSP，不使用 file:// URI。 */
    private void openVideo(String token) {
        if (token == null || !org.openleaf.reader.core.EpubVideoLayout.isValidVideoToken(token)
                || isFinishing() || isDestroyed()) return;
        Page page = currentPage;
        worker.execute(() -> {
            File file = null;
            try {
                BookParser.EpubVideo video;
                synchronized (archiveLock) {
                    video = closed || archive == null ? null : archive.video(token);
                }
                if (video == null || video.bytes == null || video.bytes.length == 0
                        || video.mime == null || !video.mime.toLowerCase(Locale.ROOT).startsWith("video/")) return;
                File dir = new File(getCacheDir(), "epub-video");
                if (!dir.isDirectory() && !dir.mkdirs()) return;
                String extension = mimeExtension(video.mime);
                File target = new File(dir, token + extension);
                File temp = File.createTempFile("video-", ".tmp", dir);
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(video.bytes);
                    out.flush();
                }
                if (!temp.renameTo(target)) {
                    if (!target.exists() || !temp.delete()) return;
                }
                file = target;
                android.net.Uri uri = FileProvider.getUriForFile(this,
                        getPackageName() + ".epubvideo.fileprovider", file);
                final File resolved = file;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || currentPage != page) return;
                    try {
                        Intent intent = VideoPlayerActivity.createIntent(this, uri, "视频",
                                "EPUB 内嵌视频", 0L);
                        startActivity(intent);
                    } catch (Exception ignored) {
                        android.widget.Toast.makeText(this, "此视频无法播放", android.widget.Toast.LENGTH_SHORT).show();
                        resolved.delete();
                    }
                });
            } catch (Exception ignored) {
                if (file != null && file.exists()) file.delete();
            }
        });
    }

    private static String mimeExtension(String mime) {
        if (mime == null) return ".mp4";
        String normalized = mime.toLowerCase(Locale.ROOT);
        if (normalized.contains("webm")) return ".webm";
        if (normalized.contains("ogg")) return ".ogg";
        if (normalized.contains("quicktime")) return ".mov";
        if (normalized.contains("x-matroska") || normalized.contains("mkv")) return ".mkv";
        return ".mp4";
    }

    /** v4-A：查找与设置收进顶栏溢出菜单。 */
    private void openPagingSettings() {
        LinearLayout body = Ui.column(this);
        Ui.pad(body, 16);
        Button mode = Ui.secondaryToken(this, pageModeLabel(), () -> {}, "切换图文 EPUB 阅读方式");
        TextView summary = Ui.micro(this, "");
        Runnable refresh = () -> {
            mode.setText(pageModeLabel());
            summary.setText(paged ? "横向分页：使用上一页、下一页，点中间呼出或隐藏工具栏。"
                    : "连续滚动：上下滑动阅读，点中间呼出或隐藏工具栏。");
        };
        mode.setOnClickListener(v -> {
            paged = !paged;
            prefs.edit().putBoolean("epub_paged", paged).apply();
            refresh.run();
            requestStyleReload();
        });
        body.addView(mode);
        body.addView(summary);
        refresh.run();
        new AlertDialog.Builder(this).setTitle("翻页与手势").setView(body).setPositiveButton("返回", null).show();
    }

    private void openBrightnessAndTheme() {
        ReaderBrightness.showDialog(this, null, this::recomputeTheme, this::openThemeSchemes);
    }

    private void openSpeechControls() {
        ReaderSettingsUi.showSpeech(this, pageReady && !turning && pageError == null
                ? this::listenFromCurrentChapter : null);
    }

    private void listenFromCurrentChapter() {
        if (!pageReady || turning || pageError != null) return;
        startActivity(new Intent(this, TtsActivity.class)
                .putExtra(TtsPlaybackService.EXTRA_BOOK_ID, id)
                .putExtra(TtsPlaybackService.EXTRA_CHAPTER, chapter));
    }

    private void openChromeMenu(android.view.View anchor) {
        android.widget.PopupMenu menu = new android.widget.PopupMenu(this, anchor);
        menu.getMenu().add("查找");
        if (!searchHits.isEmpty()) {
            menu.getMenu().add("上一个匹配");
            menu.getMenu().add("下一个匹配");
        }
        menu.getMenu().add("添加书签").setEnabled(pageReady && !turning && pageError == null);
        menu.getMenu().add("本书书签");
        menu.getMenu().add("本书标注");
        menu.getMenu().add("阅读设置");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getTitle().toString()) {
                case "查找": searchText(); break;
                case "上一个匹配": moveSearchHit(-1); break;
                case "下一个匹配": moveSearchHit(1); break;
                case "添加书签": addBookmark(); break;
                case "本书书签": showBookmarks(); break;
                case "本书标注": showAnnotations(); break;
                default: ReaderSettingsUi.showHome(this, null, this::recomputeTheme,
                        this::settings, this::openPagingSettings, this::openThemeSchemes);
            }
            return true;
        });
        menu.show();
    }

    static final String BOOKMARK_PREFIX = "epubBookmarks_";
    /** 迁移标志只表示旧 JSON 已投影到 annotations；旧值仍保留作兼容镜像。 */
    private static final String BOOKMARK_MIGRATED_PREFIX = "epubBookmarksMigrated_";
    private static final int MAX_BOOKMARKS = 100;

    private org.json.JSONArray readBookmarks() {
        try {
            Object stored = prefs.getAll().get(BOOKMARK_PREFIX + id);
            if (!(stored instanceof String) || ((String) stored).length() > 65536) return new org.json.JSONArray();
            return new org.json.JSONArray((String) stored);
        } catch (org.json.JSONException invalid) { return new org.json.JSONArray(); }
    }

    /**
     * 把旧版 EPUB 书签一次性投影到统一 annotations 表。
     *
     * <p>旧 JSON 不删除，后续新增/删除仍镜像写回，保证旧版本回退时不丢书签。
     * 新表保存 CFI 与当时的页/滚动快照，和标注、目录跳转共用同一个历史入口。</p>
     */
    private void migrateLegacyBookmarks() {
        org.json.JSONArray entries = readBookmarks();
        java.util.List<AnnotationStore.Record> existing =
                annotations.list(id, AnnotationStore.SORT_TIME, -1);
        boolean complete = true;
        for (int i = 0; i < Math.min(entries.length(), MAX_BOOKMARKS); i++) {
            org.json.JSONObject item = entries.optJSONObject(i);
            if (item == null) continue;
            int spine = item.optInt("chapter", -1);
            if (spine < 0) continue;
            String cfi = item.optString("anchor", "");
            EpubCfi.Location location = EpubCfi.parse(cfi);
            int start = location != null && location.spineIndex == spine ? location.offset : 0;
            AnnotationStore.Anchor anchor = new AnnotationStore.Anchor(
                    spine, start, start + 1, spine, -1, "书签", cfi,
                    true, item.optBoolean("paged"), Math.max(0, item.optInt("page")),
                    Math.max(0, item.optInt("scroll")));
            boolean duplicate = false;
            for (AnnotationStore.Record record : existing) {
                if (AnnotationStore.TYPE_BOOKMARK.equals(record.type)
                        && sameBookmark(record.anchor, anchor)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                String created = annotations.insert(id, anchor, AnnotationStore.TYPE_BOOKMARK,
                        0xFFFFB347, "", AnnotationStore.STYLE_HIGHLIGHT);
                if (created != null) {
                    existing = annotations.list(id, AnnotationStore.SORT_TIME, -1);
                } else {
                    complete = false;
                }
            }
        }
        // 重试失败的投影；老版本仍可能在 JSON 镜像中新增条目，不能用一次性标志
        // 把这些记录永久挡在统一 annotations 表之外。
        prefs.edit().putBoolean(BOOKMARK_MIGRATED_PREFIX + id, complete).apply();
    }

    private static boolean sameBookmark(AnnotationStore.Anchor left, AnnotationStore.Anchor right) {
        if (left == null || right == null || left.chapter != right.chapter) return false;
        if (!left.cfiPath.isEmpty() && !right.cfiPath.isEmpty())
            return left.cfiPath.equals(right.cfiPath);
        return left.hasViewport == right.hasViewport
                && (!left.hasViewport || (left.paged == right.paged
                && (left.paged ? left.page == right.page : left.scroll == right.scroll)));
    }

    /** 新表是唯一读取真源；旧 JSON 只作回退与跨版本兼容镜像。 */
    private void mirrorLegacyBookmark(AnnotationStore.Anchor anchor) {
        if (anchor == null) return;
        org.json.JSONArray entries = readBookmarks();
        for (int i = 0; i < entries.length(); i++) {
            org.json.JSONObject item = entries.optJSONObject(i);
            if (item == null) continue;
            EpubCfi.Location location = EpubCfi.parse(item.optString("anchor", ""));
            int itemStart = location == null ? 0 : location.offset;
            AnnotationStore.Anchor old = new AnnotationStore.Anchor(
                    item.optInt("chapter", -1), itemStart, itemStart + 1,
                    item.optInt("chapter", -1), -1, "书签", item.optString("anchor", ""),
                    true, item.optBoolean("paged"), Math.max(0, item.optInt("page")),
                    Math.max(0, item.optInt("scroll")));
            if (sameBookmark(old, anchor)) return;
        }
        if (entries.length() >= MAX_BOOKMARKS) return;
        try {
            entries.put(new org.json.JSONObject()
                    .put("chapter", anchor.chapter)
                    .put("page", anchor.hasViewport && anchor.paged ? anchor.page : 0)
                    .put("scroll", anchor.hasViewport && !anchor.paged ? anchor.scroll : 0)
                    .put("paged", anchor.hasViewport && anchor.paged)
                    .put("anchor", anchor.cfiPath));
            saveBookmarks(entries);
        } catch (org.json.JSONException ignored) { }
    }

    private void removeLegacyBookmark(AnnotationStore.Anchor anchor) {
        if (anchor == null) return;
        org.json.JSONArray entries = readBookmarks();
        for (int i = entries.length() - 1; i >= 0; i--) {
            org.json.JSONObject item = entries.optJSONObject(i);
            if (item == null) continue;
            EpubCfi.Location location = EpubCfi.parse(item.optString("anchor", ""));
            int itemStart = location == null ? 0 : location.offset;
            AnnotationStore.Anchor old = new AnnotationStore.Anchor(
                    item.optInt("chapter", -1), itemStart, itemStart + 1,
                    item.optInt("chapter", -1), -1, "书签", item.optString("anchor", ""),
                    true, item.optBoolean("paged"), Math.max(0, item.optInt("page")),
                    Math.max(0, item.optInt("scroll")));
            if (sameBookmark(old, anchor)) entries.remove(i);
        }
        saveBookmarks(entries);
    }

    private void addBookmark() {
        if (!pageReady || turning || pageError != null) return;
        final Page expected = currentPage;
        final int spine = chapter, page = pageIndex, scroll = web.getScrollY();
        final boolean wasPaged = paged;
        captureCfi(anchor -> {
            if (isFinishing() || isDestroyed() || !pageReady || turning || expected != currentPage
                    || spine != chapter || page != pageIndex || wasPaged != paged
                    || (!paged && scroll != web.getScrollY())) return;
            String cfi = anchor == null ? "" : anchor;
            AnnotationStore.Anchor saved = new AnnotationStore.Anchor(
                    spine, 0, 1, spine, -1, "书签", cfi, true, wasPaged, page, scroll);
            for (AnnotationStore.Record record : annotations.list(id, AnnotationStore.SORT_TIME, -1)) {
                if (AnnotationStore.TYPE_BOOKMARK.equals(record.type)
                        && sameBookmark(record.anchor, saved)) {
                    bookmarkMessage("当前位置已有书签");
                    return;
                }
            }
            if (annotations.list(id, AnnotationStore.SORT_TIME, -1).stream()
                    .filter(record -> AnnotationStore.TYPE_BOOKMARK.equals(record.type)).count() >= MAX_BOOKMARKS) {
                bookmarkMessage("本书书签已达 100 条");
                return;
            }
            String savedId = annotations.insert(id, saved, AnnotationStore.TYPE_BOOKMARK,
                    0xFFFFB347, "", AnnotationStore.STYLE_HIGHLIGHT);
            if (savedId == null) {
                bookmarkMessage("无法添加书签");
                return;
            }
            mirrorLegacyBookmark(saved);
            bookmarkMessage("已添加书签");
        });
    }

    private void saveBookmarks(org.json.JSONArray entries) {
        android.content.SharedPreferences.Editor edit = prefs.edit();
        if (entries.length() == 0) edit.remove(BOOKMARK_PREFIX + id);
        else edit.putString(BOOKMARK_PREFIX + id, entries.toString());
        edit.apply();
        if (chrome != null) chrome.refreshBookmarkIcon();
    }

    private void bookmarkMessage(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void showBookmarks() {
        if (titles == null) return;
        java.util.ArrayList<AnnotationStore.Record> records = new java.util.ArrayList<>();
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        for (AnnotationStore.Record record : annotations.list(id, AnnotationStore.SORT_TIME, -1)) {
            if (!AnnotationStore.isBookmark(record) || record.anchor == null) continue;
            int spine = record.anchor.chapter;
            if (spine < 0 || spine >= titles.length) continue;
            String position = record.anchor.hasViewport && record.anchor.paged
                    ? " · 保存时第 " + (record.anchor.page + 1) + " 页"
                    : record.anchor.hasViewport ? " · 滚动位置" : " · 保存位置";
            labels.add((spine + 1) + " · " + titles[spine] + position);
            records.add(record);
        }
        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this)
                .setTitle("本书书签").setNegativeButton("关闭", null);
        if (!labels.isEmpty()) {
            builder.setNeutralButton("导出 Markdown", (d, w) -> startBookmarkExport(labels));
        }
        if (labels.isEmpty()) builder.setMessage("暂无书签。在阅读菜单点「添加书签」保存当前位置。");
        else builder.setItems(labels.toArray(new String[0]), (dialog, which) -> {
            AnnotationStore.Record record = records.get(which);
            new android.app.AlertDialog.Builder(this).setTitle(labels.get(which))
                    .setPositiveButton("跳转", (d, w) -> jumpToRecord(record))
                    .setNeutralButton("删除书签", (d, w) -> {
                        annotations.delete(record.id);
                        removeLegacyBookmark(record.anchor);
                        showBookmarks();
                    }).setNegativeButton("取消", null).show();
        });
        builder.show();
    }

    private void updateNavigation() {
        boolean available = titles != null && pageReady && !turning;
        // v4-A：翻页项为图标 + 固定标签，只同步无障碍文案与可用态。
        chrome.setAvailable(titles != null, available && pageError == null);
        label.setVisibility(titles == null || pageError != null ? View.VISIBLE : View.GONE);
        chrome.syncDynamicState();
        if (pageError != null) label.setText(pageError);
        else if (titles != null) {
            String eta = "";
            if (chapterChars > 0 && org.openleaf.reader.core.ReaderBehavior.enabled(
                    org.openleaf.reader.core.ReaderBehavior.Option.REMAINING_TIME,
                    getSharedPreferences("reader", MODE_PRIVATE)::getBoolean)) {
                int remaining = paged && pageReady
                        ? org.openleaf.reader.core.ReadingPace.remainingByPage(chapterChars, pageIndex, pageCount)
                        : chapterChars;
                eta = " · " + org.openleaf.reader.core.ReadingPace.chapterFooterLabel(
                        remaining, org.openleaf.reader.core.ReadingPace.DEFAULT_CHARS_PER_MINUTE);
            }
            label.setText((chapter + 1) + " / " + titles.length
                    + (paged && pageReady ? " · " + (pageIndex + 1) + "/" + pageCount + " 页" : "")
                    + eta + " · " + titles[chapter]);
        }
        updateMiniStatus();
    }

    /** Only overlay visibility changes: the rendered page, scroll offset and CFI stay untouched. */
    private void toggleChrome() {
        if (turning) return;
        if (imagePage) {
            imageControlsVisible = !imageControlsVisible;
            applyImageChrome();
            return;
        }
        chrome.collapsePanel();
        chromeVisible = !chromeVisible;
        animateBar(topBar, chromeVisible, -1);
        animateBar(footer, chromeVisible, 1);
        updateMiniStatus();
        applySystemBarsForChrome();
    }

    private void applyImageChrome() {
        boolean visible = imagePage ? imageControlsVisible : chromeVisible;
        if (!visible) chrome.collapsePanel();
        topSlot.setVisibility(imagePage && !visible ? View.GONE : View.VISIBLE);
        bottomSlot.setVisibility(imagePage && !visible ? View.GONE : View.VISIBLE);
        for (View bar : new View[]{topBar, footer}) {
            bar.animate().cancel();
            bar.setAlpha(1f);
            bar.setTranslationY(0f);
            bar.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        }
        readerRoot.requestApplyInsets();
        updateMiniStatus();
        applySystemBarsForChrome();
    }

    private void updateMiniStatus() {
        if (miniStatus == null || chapterStatus == null) return;
        boolean enabled = !imagePage && !chromeVisible && prefs.getBoolean(
                org.openleaf.reader.core.ReaderBehavior.Option.SMALL_STATUS.key, true);
        chapterStatus.setVisibility(enabled ? View.VISIBLE : View.INVISIBLE);
        miniStatus.setVisibility(enabled ? View.VISIBLE : View.INVISIBLE);
        if (readingColumn != null) readingColumn.setBackgroundColor(paperColor);
        chapterStatus.setTextColor(inkColor); miniStatus.setTextColor(inkColor);
        chapterStatus.setText(pageError != null ? pageError : titles == null ? "正在打开 EPUB…"
                : (chapter + 1) + " / " + titles.length + " · " + titles[chapter]);
        String progress = "";
        if (pageReady && web != null) {
            if (paged) progress = "本章 " + (pageIndex + 1) + "/" + pageCount + " 页";
            else {
                int range = Math.max(0, Math.round(web.getContentHeight() * web.getScale()) - web.getHeight());
                int percent = range == 0 ? 100 : Math.max(0, Math.min(100,
                        Math.round(100f * web.getScrollY() / range)));
                progress = "本章 " + percent + "%";
            }
        }
        String time = android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date());
        miniStatus.setText(progress.isEmpty() ? time : progress + "  ·  " + time);
    }

    private void animateBar(View bar, boolean show, int direction) {
        if (bar == null) return;
        bar.animate().cancel();
        float offset = direction * Ui.dp(this, 18);
        if (show) {
            if (bar.getVisibility() != View.VISIBLE) {
                bar.setAlpha(0f);
                bar.setTranslationY(offset);
                bar.setVisibility(View.VISIBLE);
            }
            bar.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .withLayer()
                    .start();
        } else {
            if (bar.getVisibility() != View.VISIBLE) return;
            bar.animate()
                    .alpha(0f)
                    .translationY(offset)
                    .setDuration(150L)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator())
                    .withLayer()
                    .withEndAction(() -> {
                        bar.setVisibility(View.INVISIBLE);
                        bar.setAlpha(1f);
                        bar.setTranslationY(0f);
                    })
                    .start();
        }
    }

    private void applySystemBarsForChrome() {
        boolean showBars = imagePage ? imageControlsVisible : chromeVisible;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (showBars) {
                    controller.show(android.view.WindowInsets.Type.systemBars());
                } else {
                    controller.setSystemBarsBehavior(
                            android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    controller.hide(android.view.WindowInsets.Type.systemBars());
                }
            }
        } else {
            View decor = getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            int immersive = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            decor.setSystemUiVisibility(showBars ? flags & ~immersive : flags | immersive);
        }
    }

    private void turnPage(int direction) {
        if (!canNavigate()) return;
        if (!paged) {
            // 只在真实章界接续相邻章。动画中 pageUp/pageDown 可能没有启动新滚动，
            // 不能据此推断本章已经读完。回翻接末屏，正翻接首屏，均不记跳转历史。
            if (!web.canScrollVertically(direction)) {
                load(chapter + direction, direction < 0 ? CHAPTER_END : 0);
            } else if (direction < 0) {
                web.pageUp(false);
            } else {
                web.pageDown(false);
            }
            return;
        }
        pageTurnSerial++;
        final int motionSerial = pageTurnSerial;
        // 选区保留 WebView 原生行为；墨水屏继续强制无动画，竖排按右到左方向绘制。
        int motion = Math.max(0, Math.min(ReaderPagePainter.NAMES.length - 1,
                prefs.getInt(ReaderPagePainter.PREFERENCE, 1)));
        pageMotionFrame.prepare(selectionMode != null ? 0 : EinkMode.motionLevel(einkMode, motion),
                paperColor, currentTypography().vertical() ? -direction : direction);
        turning = true; updateNavigation();
        Page expected = currentPage;
        web.evaluateJavascript("window.__openleafReader.turn(" + direction + ")", value -> {
            if (expected != currentPage || web == null) return;
            turning = false;
            if ("false".equals(value)) {
                int target = chapter + direction;
                if (target < 0 || target >= titles.length) pageMotionFrame.stop();
                else {
                    // 跨章加载只保留这一轮旧页，其他跳转、排版重载均会撤销过渡。
                    loadingTurnMotion = true;
                    try { load(target, direction < 0 ? -1 : 0); }
                    finally { loadingTurnMotion = false; }
                }
                updateNavigation();
            } else {
                styleRestoredPage = null;
                if (readPageMetrics(value)) {
                    closeReadingWindow();
                    startReadingWindowIfReady();
                    restoreConfirmed = true;
                    save();
                }
                // JS 提交与合成帧完成不是同一时刻，确认目标帧后再显示动画。
                WebView destination = web;
                destination.postVisualStateCallback(motionSerial, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long token) {
                        if (web == destination && currentPage == expected
                                && pageTurnSerial == motionSerial && !isDestroyed()) {
                            pageMotionFrame.enter();
                        }
                    }
                });
                destination.invalidate();
                updateNavigation();
            }
            syncSharedTypography();
            if (styleReloadPending) applyStyleWhenReady();
        });
    }

    /** Debug-only layout probe used by device QA; never runs unless the caller opts in. */
    private void dumpQaMetrics(WebView view) {
        if (!BuildConfig.DEBUG || !getIntent().getBooleanExtra("qaMetrics", false)) return;
        String js = "({innerH:innerHeight,innerW:innerWidth,"
                + "contentH:document.getElementById('epub-content').clientHeight,"
                + "contentScrollW:document.getElementById('epub-content').scrollWidth,"
                + "bodyH:document.body.clientHeight,docH:document.documentElement.clientHeight,"
                + "lh:getComputedStyle(document.getElementById('epub-content')).lineHeight,"
                + "scrollX:window.scrollX,scrollY:window.scrollY,page:%d,"
                + "cap:(window.__openleafReader?window.__openleafReader.capture():null),"
                + "probeScroll:(function(){try{window.scrollTo(4000,0);var a=window.scrollX;"
                + "var b=document.scrollingElement?document.scrollingElement.scrollLeft:-1;"
                + "window.scrollTo(0,0);return [a,b];}catch(e){return 'ERR';}})()})";
        view.evaluateJavascript(String.format(Locale.ROOT, js, pageIndex), value -> {
            try {
                android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
                String javaSide = String.format(Locale.ROOT,
                        "\"webW\":%d,\"webH\":%d,\"density\":%s,\"scaledDensity\":%s,\"screenH\":%d,\"screenW\":%d",
                        web.getWidth(), web.getHeight(), metrics.density, metrics.scaledDensity,
                        metrics.heightPixels, metrics.widthPixels);
                String merged = value == null ? "{}" : value.replaceFirst("\\}$", "," + javaSide + "}");
                java.nio.file.Files.write(new java.io.File(getFilesDir(), "qa-metrics.json").toPath(),
                        merged.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
        });
    }

    /** Debug-only trace of what each save captured; used by device QA. */
    private void dumpQaSave(String cfi, int spine) {
        if (!BuildConfig.DEBUG || !getIntent().getBooleanExtra("qaMetrics", false)) return;
        String line = "page=" + pageIndex + " spine=" + spine + " cfi=" + cfi + "\n";
        try {
            java.nio.file.Files.write(new java.io.File(getFilesDir(), "qa-save.json").toPath(), line.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
    }

    private void dumpQaRestore(String line) {
        if (!BuildConfig.DEBUG || !getIntent().getBooleanExtra("qaMetrics", false)) return;
        try {
            java.nio.file.Files.write(new java.io.File(getFilesDir(), "qa-restore.txt").toPath(),
                    (line + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
    }

    private boolean readPageMetrics(String value) {
        try {
            org.json.JSONArray metrics = new org.json.JSONArray(value);
            int count = metrics.getInt(1), index = metrics.getInt(0);
            if (count < 1 || index < 0 || index >= count) return false;
            pageCount = count;
            pageIndex = index;
            return true;
        } catch (org.json.JSONException ignored) { return false; }
    }

    /** Reflow only after the visible text anchor has been captured. */
    private void reloadCurrent() {
        if (pageMotionFrame != null) pageMotionFrame.stop();
        turning = true; updateNavigation();
        Page expected = currentPage;
        captureCfi(cfi -> {
            if (expected != currentPage || web == null) return;
            savedCfi = cfi;
            scrollY = web.getScrollY();
            load(chapter, scrollY);
        });
    }

    private void load(int target, int offset) { load(target, offset, null); }

    private void load(int target, int offset, String anchor) { load(target, offset, anchor, 0); }

    private double seekFraction = -1;
    private void load(int target, int offset, String anchor, int fallbackPage) {
        load(target, offset, anchor, fallbackPage, -1);
    }

    private void load(int target, int offset, String anchor, int fallbackPage, double fraction) {
        if (titles == null || target < 0 || target >= titles.length) return;
        // 替换章节会使此前尚未返回的锚点和历史提交都失效。
        jumping = false;
        finishJump = null;
        restoringJump = null;
        if (!loadingTurnMotion && pageMotionFrame != null) pageMotionFrame.stop();
        save();
        if (target != chapter || anchor != null) { savedCfi = ""; pageIndex = fallbackPage; }
        if (anchor != null) savedCfi = anchor;
        seekFraction = fraction;
        restoreAtEnd = offset < 0;
        closeReadingWindow();
        chapter = target; scrollY = Math.max(0, offset); pageReady = false; turning = false; currentPage = null;
        restoreConfirmed = false;
        fragment = null; pageError = null; chapterChars = 0;
        int request = ++generation;
        label.setText((chapter + 1) + " / " + titles.length + " · " + titles[chapter]);
        updateNavigation();
        final boolean applyBookCss = bookCss, applyCjkSerif = cjkSerif;
        final boolean applyDialogueColor = dialogueColor;
        final boolean applyExternalCss = ExternalCssStore.enabled(this);
        final int textConvert = currentTypography().convert();
        worker.execute(() -> {
            try {
                final java.util.Map<String, String> extraRules = applyExternalCss
                        ? ExternalCssStore.rulesFor(getApplicationContext(), id)
                        : java.util.Collections.<String, String>emptyMap();
                String html, resolvedTitle;
                synchronized (archiveLock) {
                    if (closed || archive == null) return;
                    // 外部 CSS 走同一白名单重载；未导入或未启用时传空 map，行为与既有实现一致
                    html = archive.html(target, applyBookCss, extraRules, applyCjkSerif);
                    resolvedTitle = archive.titleHint(target);
                }
                if (textConvert != TypographyIntent.CONVERT_OFF) {
                    // char-to-char conversion keeps offsets stable, so data-cfi anchors still resolve.
                    org.jsoup.nodes.Document converted = org.jsoup.Jsoup.parseBodyFragment(html);
                    convertTextNodes(converted.body(), textConvert);
                    html = converted.body().html();
                }
                org.jsoup.nodes.Document parsed = org.jsoup.Jsoup.parseBodyFragment(html);
                if (applyDialogueColor) {
                    int colored = EpubDialogueColorizer.colorize(parsed.body());
                    if (colored > 0) html = parsed.body().html();
                }
                String text = parsed.body().text();
                int chars = text.length();
                boolean singleImage = parsed.select("img[data-epub-preview]").size() == 1
                        && parsed.select("img, svg, math, video, audio, table, hr").size() == 1
                        && text.isBlank();
                boolean volumeTitle = !singleImage && EpubPageLayout.isVolumeTitle(parsed);
                traceOpen("chapter-ready");
                final String readyHtml = html;
                runOnUiThread(() -> {
                    if (web == null || isDestroyed() || request != generation) return;
                    chapterChars = chars;
                    titles[target] = resolvedTitle;
                    label.setText((chapter + 1) + " / " + titles.length + " · " + titles[chapter]);
                    volumeTitlePage = volumeTitle && !einkMode;
                    setImagePage(singleImage || volumeTitlePage);
                    fragmentTextConvert = textConvert;
                    fragment = readyHtml; render();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (web == null || isDestroyed() || request != generation) return;
                    volumeTitlePage = false;
                    setImagePage(false);
                    pageError = "此章无法显示，可切换纯文字。" + message(error);
                    label.setText(pageError);
                    fragmentTextConvert = currentTypography().convert();
                    fragment = "<p>此章无法显示。</p>";
                    render();
                });
            }
        });
    }

    private void setImagePage(boolean value) {
        if (imagePage == value) return;
        imagePage = value;
        imageControlsVisible = false;
        applyImageChrome();
    }

    private void render() {
        if (fragment == null) return;
        TypographyIntent typography = currentTypography();
        // Text conversion happened in the worker before the render-time preference read.
        typography.set(TypographyIntent.CONVERT, fragmentTextConvert);
        renderedTypography = typography;
        pageReady = false;
        String url = BASE + "chapter-" + (++generation);
        // C1：边框色取主题字色，不再硬编码灰色；cssColor 用 #%06x 保证 6 位合法 hex。
        String border = cssColor(einkMode ? EinkMode.INK : ThemePalette.presetInk(theme));
        String css = "body{margin:1.2em;line-height:1.65;overflow-wrap:anywhere;font-family:serif;color:"
                + cssColor(inkColor) + ";background:" + cssColor(paperColor) + ";font-size:" + font + "px}"
                + (originalLayout ? "img{max-width:100%;vertical-align:middle}"
                    : "body{max-width:42em;margin:1.2em auto;padding:0 1.2em;box-sizing:border-box}"
                    + "img{max-width:100%;height:auto;vertical-align:middle}figure{margin:1em 0;text-align:center}")
                + "a.epub-illustration{display:contents}a.epub-illustration,img[data-epub-preview]{cursor:zoom-in}"
                + "a.epub-illustration:focus-visible{outline:2px solid currentColor}"
                + "figcaption{font-size:.85em;text-align:center}blockquote{margin-inline:1em;padding-inline-start:.7em;border-inline-start:2px solid " + border + "}"
                + "pre{white-space:pre-wrap}table{border-collapse:collapse;display:block;overflow:auto}td,th{padding:.35em;border:1px solid " + border + "}";
        if (einkMode) {
            css += "#epub-content *{color:#000!important;background-color:transparent!important;"
                    + "background-image:none!important;border-color:#000!important;outline-color:#000!important;text-shadow:none!important;box-shadow:none!important}"
                    + "#epub-content a[href]{text-decoration:underline!important}"
                    + "#epub-content img{filter:grayscale(1)!important}";
        }
        if (dialogueColor && !einkMode) {
            String[] palette = DIALOGUE_PALETTES[dialoguePalette];
            css += "#epub-content ." + EpubDialogueColorizer.DIALOGUE_CLASS + "{color:"
                    + dialogueCssColor(palette[0]) + "!important}"
                    + "#epub-content ." + EpubDialogueColorizer.INNER_CLASS + "{color:"
                    + dialogueCssColor(palette[1]) + "!important}";
        }
        if (volumeTitlePage) css += EpubPageLayout.volumeTitleCss();
        else if (imagePage) css += EpubPageLayout.imagePageCss(einkMode);
        else {
            // With the book's own layout, let its page geometry decide; the shared margin tier yields.
            css += EpubPageLayout.css(paged,
                    originalLayout ? 20 : typography.sideMarginDp(), originalLayout, typography.vertical());
            // Intent rules come after the layout rules so the shared tiers win over base CSS.
            css += TypographyCss.build(typography, originalLayout);
        }
        web.getSettings().setBuiltInZoomControls(!paged);
        web.setVerticalScrollBarEnabled(!paged);
        web.setBackgroundColor(paperColor);
        String viewport = "width=device-width,initial-scale=1,maximum-scale=1"
                + (paged ? ",user-scalable=no" : "");
        currentPage = new Page(url, "<!doctype html><html><head><meta charset=utf-8>"
                + "<meta name=viewport content='" + viewport + "'>"
                + "<meta http-equiv=Content-Security-Policy content=\"default-src 'none'; img-src https://epub.openleaf.invalid; font-src https://epub.openleaf.invalid; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'\">"
                + "<style>" + css + "</style></head><body><main id=epub-content>" + fragment + "</main></body></html>");
        web.loadUrl(url);
    }

    /** 从 reader prefs 重算有效配色；墨水屏开关叠加在主题之上，不改主题档位。 */
    private void refreshPalette() {
        int[] palette = ThemePalette.resolve(theme,
                prefs.getInt("custom_bg_color", 0), prefs.getInt("custom_ink_color", 0));
        palette = EinkMode.resolve(einkMode, palette[0], palette[1]);
        paperColor = palette[0];
        inkColor = palette[1];
        themeChrome();
    }

    private static String cssColor(int color) { return String.format(Locale.ROOT, "#%06x", color & 0xffffff); }
    private String dialogueCssColor(String hex) {
        int color = Integer.parseInt(hex.substring(1), 16);
        double backgroundLuminance = .2126 * ((paperColor >> 16) & 0xff)
                + .7152 * ((paperColor >> 8) & 0xff) + .0722 * (paperColor & 0xff);
        if (backgroundLuminance >= 112) return hex;
        int red = (color >> 16) & 0xff, green = (color >> 8) & 0xff, blue = color & 0xff;
        red += Math.round((255 - red) * .48f);
        green += Math.round((255 - green) * .48f);
        blue += Math.round((255 - blue) * .48f);
        return String.format(Locale.ROOT, "#%02x%02x%02x", red, green, blue);
    }
    private static String message(Exception e) { return e.getMessage() == null ? "" : " " + e.getMessage(); }
    private void contents() {
        if (titles == null || titles.length == 0 || contentsDialog != null) return;
        String[] chapterTitles = titles;
        java.util.List<String> names = java.util.Arrays.asList(chapterTitles);
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 12);
        panel.setFocusableInTouchMode(true);
        android.widget.EditText search = new android.widget.EditText(this);
        search.setSingleLine(true);
        search.setHint("输入章节标题关键词");
        search.setContentDescription("目录搜索框");
        search.setMinHeight(Ui.dp(this, 48));
        panel.addView(Ui.secondaryToken(this, "本章提纲", this::chapterOutline,
                "查看当前章的离线提纲"));
        panel.addView(search, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout statusRow = Ui.row(this);
        TextView status = Ui.text(this, "", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(status, Ui.weight());
        android.widget.ListView list = new android.widget.ListView(this);
        list.setContentDescription("章节列表");
        statusRow.addView(Ui.secondaryToken(this, "定位当前章", () -> {
            if (search.length() > 0) search.setText("");
            list.setSelection(chapter);
        }, "在目录列表中定位当前章"));
        panel.addView(statusRow);
        int listHeight = Math.min(380, getResources().getConfiguration().screenHeightDp / 2);
        final TocFastScroller fastScroll = new TocFastScroller(list, 0, position -> {
            Object item = list.getAdapter().getItem(position);
            return chapterTitles[(Integer) item];
        });
        panel.addView(fastScroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, listHeight), 1));

        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("目录")
                .setView(panel).setNegativeButton("关闭", null).create();
        android.widget.ArrayAdapter<Integer> rows = new android.widget.ArrayAdapter<Integer>(this,
                android.R.layout.simple_list_item_1) {
            @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView row = (TextView) super.getView(position, convertView, parent);
                int index = getItem(position);
                row.setText(chapterTitles[index] + (index == chapter ? "  ● 当前" : ""));
                row.setMinHeight(Ui.dp(EpubActivity.this, 48));
                row.setOnClickListener(view -> {
                    dialog.dismiss();
                    if (index != chapter) jump(index, 0);
                });
                return row;
            }
        };
        list.setAdapter(rows);
        Runnable refresh = () -> {
            String query = search.getText().toString().trim();
            int[] filtered = TocFilter.filter(names, query);
            rows.setNotifyOnChange(false);
            rows.clear();
            for (int index : filtered) rows.add(index);
            rows.notifyDataSetChanged();
            fastScroll.setAvailable(search.length() == 0);
            status.setText(query.isEmpty() ? "共 " + chapterTitles.length + " 章"
                    : filtered.length == 0 ? "未找到匹配章节"
                    : "匹配 " + filtered.length + " / " + chapterTitles.length + " 章");
            if (filtered.length > 0) list.setSelection(Math.max(0, TocFilter.positionOf(filtered, chapter)));
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refresh.run(); }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        refresh.run();
        panel.requestFocus();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        contentsDialog = dialog;
        dialog.setOnDismissListener(ignored -> contentsDialog = null);
        dialog.show();
        Runnable refreshTitles = () -> {
            int first = list.getFirstVisiblePosition();
            View firstRow = list.getChildAt(0);
            int top = firstRow == null ? 0 : firstRow.getTop();
            refresh.run();
            list.setSelectionFromTop(Math.max(0, first), top);
        };
        resolveContentsTitles(0, chapterTitles, refreshTitles, dialog);
    }

    /** Small queued batches keep navigation/closing ahead of optional uncatalogued title work. */
    private void resolveContentsTitles(int start, String[] names, Runnable refresh, AlertDialog dialog) {
        if (contentsDialog != dialog || start >= names.length || worker.isShutdown()) return;
        worker.execute(() -> {
            int end = Math.min(start + 16, names.length);
            String[] resolved = new String[end - start];
            for (int i = start; i < end; i++) {
                synchronized (archiveLock) {
                    if (closed || archive == null) return;
                    try { resolved[i - start] = archive.resolveTitle(i); }
                    catch (java.io.IOException unavailable) { /* Keep the safe placeholder for an unreadable chapter. */ }
                }
            }
            runOnUiThread(() -> {
                if (isDestroyed() || contentsDialog != dialog) return;
                boolean changed = false;
                for (int i = start; i < end; i++) if (resolved[i - start] != null && !resolved[i - start].equals(names[i])) {
                    names[i] = resolved[i - start]; changed = true;
                }
                if (changed) refresh.run();
                resolveContentsTitles(end, names, refresh, dialog);
            });
        });
    }
    private AlertDialog translationDialog;
    private AiClient.Request translationRequest;

    private void openTranslation() {
        if (!canNavigate() || translationDialog != null) return;
        final Page expected = currentPage;
        final int expectedPage = pageIndex, expectedY = web.getScrollY();
        web.evaluateJavascript("""
                (() => {
                  const root = document.getElementById('epub-content');
                  if (!root) return '';
                  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
                  const range = document.createRange();
                  let result = '', node, count = 0;
                  while (result.length < 1500 && count++ < 12000 && (node = walker.nextNode())) {
                    const parent = node.parentElement;
                    if (!parent || !node.data.trim() || parent.closest('style,script,template,[hidden],[aria-hidden=true]')
                        || getComputedStyle(parent).visibility !== 'visible') continue;
                    range.selectNodeContents(node);
                    const pieces = range.getClientRects();
                    for (const rect of pieces) {
                      if (rect.width > 0 && rect.height > 0 && rect.right > 0 && rect.bottom > 0
                          && rect.left < innerWidth && rect.top < innerHeight) {
                        result += (result ? '\\n' : '') + node.data.trim().slice(0, 1500 - result.length);
                        break;
                      }
                    }
                  }
                  return result.slice(0, 1500).replace(/[\\uD800-\\uDBFF]$/, '');
                })()
                """, value -> {
            if (isFinishing() || isDestroyed() || !canNavigate() || expected != currentPage
                    || expectedPage != pageIndex || expectedY != web.getScrollY() || translationDialog != null) return;
            String source = "";
            try {
                Object decoded = new org.json.JSONTokener(value == null ? "null" : value).nextValue();
                if (decoded instanceof String) source = ((String) decoded).trim();
            } catch (org.json.JSONException ignored) { }
            if (source.isEmpty()) {
                android.widget.Toast.makeText(this, "当前页没有可翻译的文字", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            previewTranslation(source);
        });
    }

    private void previewTranslation(String source) {
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("AI 对照翻译")
                .setMessage("以下选段取自当前页所显示的段落。选择译入语言后，可预览并确认发送。\n\n" + source)
                .setNegativeButton("取消", null)
                .setNeutralButton("译为英文", (d, w) -> translateExcerpt(source, "English"))
                .setPositiveButton("译为简体中文", (d, w) -> translateExcerpt(source, "简体中文"))
                .create();
        translationDialog = dialog;
        dialog.setOnDismissListener(d -> { if (translationDialog == dialog) translationDialog = null; });
        dialog.show();
    }

    private void translateExcerpt(String source, String language) {
        AiClient.Settings settings = AiClient.snapshot(this);
        if (!settings.ready()) {
            ExtensionScreen.showAiApiDialog(this);
            return;
        }
        final Page expected = currentPage;
        final int page = pageIndex;
        String excerpt = org.openleaf.reader.core.AiAssist.clipExcerpt(source,
                org.openleaf.reader.core.AiAssist.TRANSLATION_UNITS);
        AiSendConfirmation.show(this, settings, "本页选段翻译为" + language, excerpt, () -> {
            if (currentPage != expected || pageIndex != page) return;
            AiClient.Request request = new AiClient.Request(settings);
            translationRequest = request;
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("AI 对照翻译")
                    .setMessage("正在翻译…").setNegativeButton("关闭", null).create();
            translationDialog = dialog;
            dialog.setOnDismissListener(d -> {
                request.cancel();
                if (translationRequest == request) translationRequest = null;
                if (translationDialog == dialog) translationDialog = null;
            });
            dialog.show();
            new Thread(() -> {
                String result = AiClient.translate(request, source, language);
                runOnUiThread(() -> {
                    if (translationRequest != request || !dialog.isShowing() || isFinishing() || isDestroyed()) return;
                    dialog.setMessage(result == null || result.isBlank()
                            ? "翻译请求失败，请检查网络或 AI 接口设置。" : source + "\n\n译文\n" + result);
                });
            }, "epub-translate").start();
        });
    }

    private void chapterOutline() {
        final WebView view = web;
        final Page expected = currentPage;
        final AlertDialog directory = contentsDialog;
        final int spine = chapter;
        if (view == null || !pageReady || turning || expected == null || directory == null) {
            android.widget.Toast.makeText(this, "正文尚未就绪", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        // Read only the rendered chapter, not scripts, CSS, or the entire archive.
        view.evaluateJavascript("""
                (() => {
                  const root = document.getElementById('epub-content');
                  if (!root) return '';
                  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
                  let text = '', last = null, node, visited = 0;
                  while (text.length < 65536 && visited++ < 12000 && (node = walker.nextNode())) {
                    const parent = node.parentElement;
                    if (!parent || parent.closest('script,style,template,[hidden],[aria-hidden=true]')) continue;
                    const block = parent.closest('p,li,blockquote,div,section,h1,h2,h3,h4,h5,h6,td,pre');
                    if (block !== last && text.length) text += '\\n';
                    last = block;
                    text += node.data.slice(0, 65536 - text.length);
                  }
                  if (/[\\uD800-\\uDBFF]$/.test(text)) text = text.slice(0, -1);
                  return text;
                })()
                """, value -> {
            if (view != web || expected != currentPage || spine != chapter || !directory.isShowing()
                    || isFinishing() || isDestroyed()) return;
            final String text;
            try {
                Object decoded = new org.json.JSONTokener(value == null ? "null" : value).nextValue();
                if (!(decoded instanceof String)) throw new org.json.JSONException("No chapter text result");
                text = (String) decoded;
            } catch (org.json.JSONException failure) {
                android.widget.Toast.makeText(this, "无法读取本章正文", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            java.util.List<String> excerpts = org.openleaf.reader.core.LocalChapterExcerpt.extract(titles[spine], text);
            StringBuilder message = new StringBuilder(titles[spine]).append("\n\n");
            if (excerpts.isEmpty()) message.append("本章没有可摘取的正文。");
            else {
                message.append("原文摘取 · 无需联网\n\n");
                for (int i = 0; i < excerpts.size(); i++) {
                    if (i > 0) message.append("\n\n");
                    message.append(i + 1).append(". ").append(excerpts.get(i));
                }
            }
            directory.dismiss();
            new AlertDialog.Builder(this).setTitle("本章提纲").setMessage(message)
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("跳到本章开头", (dialog, which) -> jumpToChapterStart(view, expected))
                    .show();
        });
    }

    private void jumpToChapterStart(WebView view, Page expected) {
        // 提纲可能在重排后才关闭；只允许仍对应当前页面的显式章首跳转进入历史。
        if (view == web && expected == currentPage) jump(chapter, 0);
    }

    private void settings() { settings(false); }

    private void settings(boolean expanded) {
        if (styleDialog != null) return;
        autoHandler.removeCallbacks(autoTurnTask);
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 16);
        LinearLayout size = Ui.row(this);
        size.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView value = Ui.text(this, "", 16, Ui.color(this, UiTokens.Role.PRIMARY));
        value.setGravity(android.view.Gravity.CENTER);
        value.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button smaller = Ui.button(this, "−", () -> {}, "减小字号");
        Button larger = Ui.button(this, "+", () -> {}, "增大字号");
        Runnable refresh = () -> {
            value.setText("字号 " + font);
            smaller.setEnabled(font > 14);
            larger.setEnabled(font < TypographyIntent.FONT_MAX);
        };
        smaller.setOnClickListener(v -> changeFont(-2, refresh));
        larger.setOnClickListener(v -> changeFont(2, refresh));
        refresh.run();
        size.addView(smaller);
        size.addView(value, Ui.weight());
        size.addView(larger);
        panel.addView(size);

        Button pickTheme = Ui.button(this, getString(R.string.reader_cycle_label, "主题", themeName()), () -> {}, "切换主题");
        panel.addView(pickTheme);
        Button eyeCare = Ui.button(this,
                getString(R.string.reader_cycle_label, "护眼提醒", EyeCareReminder.label(prefs.getInt("eyeCareMinutes", 0))), () -> {}, "护眼提醒");
        eyeCare.setOnClickListener(v -> {
            cycleEyeCare();
            eyeCare.setText(getString(R.string.reader_cycle_label, "护眼提醒", EyeCareReminder.label(prefs.getInt("eyeCareMinutes", 0))));
        });
        panel.addView(eyeCare);
        Button schemeEntry = Ui.button(this, "配色方案…", () -> {}, "配色方案");
        schemeEntry.setOnClickListener(v -> openThemeSchemes());
        panel.addView(schemeEntry);
        LinearLayout advanced = Ui.column(this);
        advanced.setVisibility(expanded ? View.VISIBLE : View.GONE);
        Button expand = Ui.button(this, expanded ? "高级排版 ▴" : "高级排版 ▾", () -> {}, "高级排版");
        expand.setOnClickListener(v -> {
            boolean open = advanced.getVisibility() == View.VISIBLE;
            advanced.setVisibility(open ? View.GONE : View.VISIBLE);
            expand.setText(open ? "高级排版 ▾" : "高级排版 ▴");
        });
        panel.addView(expand);
        panel.addView(advanced);
        android.widget.Switch css = styleSwitch(getString(R.string.reader_original_style), bookCss);
        css.setOnCheckedChangeListener((button, checked) -> {
            if (checked == bookCss) return;
            bookCss = checked;
            prefs.edit().putBoolean("epubBookCss_" + id, checked).apply();
            requestStyleReload();
        });
        advanced.addView(css);
        advanced.addView(Ui.micro(this, "保留书内背景、图文布局和字体；墨水屏模式仍优先使用纯黑白。"));
        android.widget.Switch dialogue = styleSwitch("引号内对话着色", dialogueColor);
        dialogue.setOnCheckedChangeListener((button, checked) -> {
            if (checked == dialogueColor) return;
            dialogueColor = checked;
            prefs.edit().putBoolean("epubDialogueColor_" + id, checked).apply();
            requestStyleReload();
        });
        advanced.addView(dialogue);
        advanced.addView(Ui.micro(this,
                "识别“”、「」、‘’、『』等成对引号；不识别说话人，只影响本书图文阅读，不修改原书。墨水屏模式保持黑白。"));
        Button dialoguePaletteButton = Ui.button(this,
                "对话颜色：" + DIALOGUE_PALETTE_NAMES[dialoguePalette], () -> {}, "选择对话颜色");
        dialoguePaletteButton.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("对话颜色")
                .setSingleChoiceItems(DIALOGUE_PALETTE_NAMES, dialoguePalette, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == dialoguePalette) return;
                    dialoguePalette = which;
                    prefs.edit().putInt("epubDialoguePalette_" + id, which).apply();
                    dialoguePaletteButton.setText("对话颜色：" + DIALOGUE_PALETTE_NAMES[which]);
                    requestStyleReload();
                }).setNegativeButton("取消", null).show());
        advanced.addView(dialoguePaletteButton);
        android.widget.Switch serif = styleSwitch(getString(R.string.reader_serif_fallback), cjkSerif);
        serif.setOnCheckedChangeListener((button, checked) -> {
            if (checked == cjkSerif) return;
            cjkSerif = checked;
            prefs.edit().putBoolean("epubCjkSerif_" + id, checked).apply();
            requestStyleReload();
        });
        advanced.addView(serif);
        advanced.addView(Ui.micro(this, "当前书籍：仿宋、宋体缺失时优先使用系统衬线字体，黑体标题保持原样。"));
        android.widget.Switch original = styleSwitch(getString(R.string.reader_original_layout), originalLayout);
        advanced.addView(original);
        advanced.addView(Ui.micro(this, getString(R.string.reader_original_layout_note)));
        android.widget.Switch volumeKeys = styleSwitch("音量键翻页", prefs.getBoolean(EPUB_VOLUME_KEYS, false));
        volumeKeys.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(EPUB_VOLUME_KEYS, checked).apply());
        advanced.addView(volumeKeys);
        Button motionButton = Ui.button(this, pageMotionLabel(), () -> {}, "翻页动画");
        motionButton.setOnClickListener(v -> {
            int selected = Math.max(0, Math.min(ReaderPagePainter.NAMES.length - 1,
                    prefs.getInt(ReaderPagePainter.PREFERENCE, 1)));
            new AlertDialog.Builder(this).setTitle("翻页动画")
                    .setSingleChoiceItems(ReaderPagePainter.NAMES, selected, (dialog, choice) -> {
                        prefs.edit().putInt(ReaderPagePainter.PREFERENCE, choice).apply();
                        pageMotionFrame.stop();
                        motionButton.setText(pageMotionLabel());
                        dialog.dismiss();
                    }).setNegativeButton("取消", null).show();
        });
        advanced.addView(motionButton);
        android.widget.Switch keepAwake = styleSwitch("阅读时屏幕常亮", prefs.getBoolean("keep_screen_on", false));
        keepAwake.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean("keep_screen_on", checked).apply();
            if (checked) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        advanced.addView(keepAwake);
        android.widget.Switch follow = styleSwitch("跟随系统主题", prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false));
        follow.setOnCheckedChangeListener((button, checked) -> {
            if (checked == prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false)) return;
            prefs.edit().putBoolean(ThemeResolver.KEY_FOLLOW, checked).apply();
            theme = ThemeResolver.resolve(checked,
                    getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK,
                    prefs.getInt("theme", 0));
            refreshPalette();
            pickTheme.setText(getString(R.string.reader_cycle_label, "主题", themeName()));
            requestStyleReload();
        });
        advanced.addView(follow);
        android.widget.Switch mono = styleSwitch("墨水屏模式（纯黑白、关动画）", einkMode);
        mono.setOnCheckedChangeListener((button, checked) -> {
            if (checked == einkMode) return;
            einkMode = checked;
            prefs.edit().putBoolean(EinkMode.KEY, checked).apply();
            refreshPalette();
            requestStyleReload();
        });
        advanced.addView(mono);
        pickTheme.setOnClickListener(v -> {
            theme = (theme + 1) % ThemePalette.PRESET_COUNT;
            prefs.edit().putInt("theme", theme).putBoolean(ThemeResolver.KEY_FOLLOW, false).apply();
            follow.setChecked(false);
            refreshPalette();
            pickTheme.setText(getString(R.string.reader_cycle_label, "主题", themeName()));
            requestStyleReload();
        });
        Button mode = Ui.button(this, pageModeLabel(), () -> {});
        mode.setOnClickListener(v -> {
            // 竖排页依赖从右向左分页，只有切回横排后才开放连续滚动模式。
            if (currentTypography().vertical()) return;
            paged = !paged;
            prefs.edit().putBoolean("epub_paged", paged).apply();
            mode.setText(pageModeLabel());
            requestStyleReload();
        });
        mode.setEnabled(!currentTypography().vertical());
        advanced.addView(mode);
        String[] spacingLabels = {"紧凑", "原样", "宽松"};
        Button lineControl = layoutControl("行距", "line", spacingLabels);
        Button paraControl = layoutControl("段距", "paragraph", spacingLabels);
        Button marginControl = layoutControl("左右页边距", "margin", new String[]{"窄", "标准", "宽"});
        advanced.addView(lineControl);
        advanced.addView(paraControl);
        advanced.addView(marginControl);
        advanced.addView(intentControl("字距", TypographyIntent.LETTER,
                new String[]{"无", "极窄", "窄", "中", "宽"}));
        Button alignControl = intentControl("对齐", TypographyIntent.ALIGN,
                new String[]{"左", "两端", "居中", "右"});
        Button indentControl = intentControl("首行缩进", TypographyIntent.INDENT_FIELD,
                new String[]{"无", "1 字符", "2 字符"});
        advanced.addView(alignControl);
        advanced.addView(indentControl);
        advanced.addView(intentControl("简繁", TypographyIntent.CONVERT,
                new String[]{"原文", "简转繁", "繁转简"}));
        Button vertical = Ui.button(this,
                "排版方向：" + (currentTypography().vertical() ? "竖排" : "横排"), () -> {});
        vertical.setOnClickListener(v -> {
            int next = currentTypography().vertical() ? 0 : 1;
            updateTypography(TypographyIntent.VERTICAL, next, () -> {
                vertical.setText("排版方向：" + (next == 0 ? "横排" : "竖排"));
                mode.setEnabled(next == 0);
                mode.setText(pageModeLabel());
            });
        });
        advanced.addView(vertical);
        advanced.addView(intentControl("排版预设", TypographyIntent.PRESET,
                new String[]{"自定义", "紧凑", "标准", "宽松", "小说", "漫画"}));
        advanced.addView(intentControl("自动翻页", TypographyIntent.AUTOTURN,
                new String[]{"关闭", "4 秒", "8 秒", "15 秒", "30 秒", "60 秒"}));
        // 保留同一个对话框和控件实例，联动开关时不打断滚动、焦点或正在恢复的正文锚点。
        Runnable syncLayoutControls = () -> {
            for (Button control : new Button[]{lineControl, paraControl, marginControl, alignControl, indentControl}) {
                control.setEnabled(!originalLayout);
            }
            lineControl.setText(getString(R.string.reader_layout_value, "行距", spacingLabels[layoutChoice("line")]));
            paraControl.setText(getString(R.string.reader_layout_value, "段距", spacingLabels[layoutChoice("paragraph")]));
        };
        syncLayoutControls.run();
        original.setOnCheckedChangeListener((button, checked) -> {
            if (checked == originalLayout) return;
            originalLayout = checked;
            SharedPreferences.Editor edit = prefs.edit().putBoolean("epubOriginalLayout_" + id, checked);
            if (checked) {
                // 先更新模型，再同步开关；各自的监听器识别同值后退出，整组只重排一次。
                bookCss = true;
                cjkSerif = true;
                edit.putBoolean("epubBookCss_" + id, true).putBoolean("epubCjkSerif_" + id, true)
                        .putInt(layoutKey("line"), 1).putInt(layoutKey("paragraph"), 1);
            }
            edit.apply();
            css.setChecked(bookCss);
            serif.setChecked(cjkSerif);
            syncLayoutControls.run();
            requestStyleReload();
        });
        advanced.addView(Ui.button(this, "☀ 阅读亮度…", () -> { styleDialog.dismiss(); ReaderBrightness.showDialog(this); }));
        advanced.addView(Ui.button(this, "全局正文字体…", () -> {
            styleDialog.dismiss();
            ReaderSettingsUi.showTypography(this, this::syncSharedTypography);
        }));
        advanced.addView(Ui.button(this, "外部样式…", () -> { styleDialog.dismiss(); externalCssMenu(); }));
        advanced.addView(Ui.button(this, "纯文字模式", () -> { styleDialog.dismiss(); plain(); }));

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("排版").setView(scroll)
                .setPositiveButton("完成", null).create();
        styleDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (styleDialog == dialog) styleDialog = null;
            scheduleAutoTurn();
        });
        dialog.show();
        dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);
        dialog.getWindow().setDimAmount(.12f);
    }

    private android.widget.Switch styleSwitch(String title, boolean checked) {
        android.widget.Switch control = new android.widget.Switch(this);
        control.setText(title);
        control.setTextSize(16);
        control.setMinHeight(Ui.dp(this, 48));
        control.setChecked(checked);
        return control;
    }

    private String pageModeLabel() {
        if (currentTypography().vertical()) return "翻页：竖排右到左";
        return paged ? "翻页：左右分页" : "翻页：上下滚动";
    }

    private void changeFont(int delta, Runnable refresh) {
        int next = Math.max(TypographyIntent.FONT_MIN, Math.min(TypographyIntent.FONT_MAX, font + delta));
        if (next == font) return;
        updateTypography(TypographyIntent.FONT, next, refresh);
    }

    private boolean atStyleAnchor() {
        return pageReady && web != null && currentPage != null && currentPage == styleRestoredPage
                && web.getScrollX() == styleRestoredX && web.getScrollY() == styleRestoredY && !styleAnchor.isEmpty();
    }

    private String layoutKey(String key) { return "epub_layout_" + key + "_" + id; }
    private int layoutChoice(String key) {
        // Existing global choices remain the default until this book is customized.
        return Math.max(0, Math.min(2, prefs.getInt(layoutKey(key), prefs.getInt("epub_layout_" + key, 1))));
    }

    /** The persisted shared intent, without this book's layout exception. Use for writes. */
    private TypographyIntent plainTypography() {
        return TypographyIntent.load(new PrefsIntStore(prefs, prefs.edit()));
    }

    /** Render view: shared intent plus this book's legacy tier exception. Never persisted. */
    private TypographyIntent currentTypography() {
        TypographyIntent intent = plainTypography();
        font = intent.fontSize();
        if (prefs.contains(layoutKey("line"))) {
            intent.set(TypographyIntent.LINE, epubTierToShared(layoutChoice("line")));
        }
        if (prefs.contains(layoutKey("paragraph"))) {
            intent.set(TypographyIntent.PARA, epubTierToShared(layoutChoice("paragraph")));
        }
        if (prefs.contains(layoutKey("margin"))) {
            intent.set(TypographyIntent.MARGIN, epubTierToShared(layoutChoice("margin")));
        }
        return intent;
    }

    private static int epubTierToShared(int tier) { return tier <= 0 ? 0 : tier == 1 ? 2 : 4; }

    /** Writes one shared tier and refreshes through the existing CFI-preserving reload path. */
    private void updateTypography(int field, int value, Runnable afterWrite) {
        TypographyIntent intent = plainTypography();
        if (field == TypographyIntent.PRESET) intent.applyPreset(value);
        else intent.set(field, value);
        intent.writeTo(new PrefsIntStore(prefs, prefs.edit()));
        if (field == TypographyIntent.VERTICAL && intent.vertical() && !paged) {
            paged = true;
            prefs.edit().putBoolean("epub_paged", true).apply();
        }
        font = intent.fontSize();
        if (field == TypographyIntent.AUTOTURN) {
            autoTurnIndex = intent.autoTurnIndex();
            scheduleAutoTurn();
        }
        if (afterWrite != null) afterWrite.run();
        requestStyleReload();
    }

    /** Apply global changes once; this book's layout exceptions are already merged by currentTypography(). */
    private void syncSharedTypography() {
        TypographyIntent next = currentTypography();
        if (next.vertical() && !paged) {
            paged = true;
            prefs.edit().putBoolean("epub_paged", true).apply();
        }
        if (autoTurnIndex != next.autoTurnIndex()) {
            autoTurnIndex = next.autoTurnIndex();
            if (readerResumed) scheduleAutoTurn();
        }
        if (renderedTypography == null || !pageReady || turning || styleReloading) return;
        for (int field = TypographyIntent.FONT; field <= TypographyIntent.VERTICAL; field++) {
            if (renderedTypography.get(field) != next.get(field)) {
                requestStyleReload();
                return;
            }
        }
    }

    private void scheduleAutoTurn() {
        autoHandler.removeCallbacks(autoTurnTask);
        if (autoTurnIndex > 0 && readerResumed && !isDestroyed()) {
            autoHandler.postDelayed(autoTurnTask, TypographyIntent.AUTO_TURN_MS[autoTurnIndex]);
        }
    }

    private void autoTurnStep() {
        if (!pageReady || pageError != null || web == null) return;
        if (paged) { turnPage(1); return; }
        if (!web.canScrollVertically(1)) turnPage(1);
        else web.scrollBy(0, Math.max(1, web.getHeight() - 40));
    }

    /** Converts text nodes only: style/script bodies and every data-cfi attribute stay untouched. */
    private static void convertTextNodes(org.jsoup.nodes.Node node, int mode) {
        for (org.jsoup.nodes.Node child : node.childNodes()) {
            if (child instanceof org.jsoup.nodes.Element) {
                String tag = ((org.jsoup.nodes.Element) child).normalName();
                if (tag.equals("style") || tag.equals("script")) continue;
            }
            if (child instanceof org.jsoup.nodes.TextNode) {
                org.jsoup.nodes.TextNode text = (org.jsoup.nodes.TextNode) child;
                text.text(ChineseConverter.convert(text.getWholeText(), mode));
            } else {
                convertTextNodes(child, mode);
            }
        }
    }

    /** Search runs against the original book text, so map the typed query back to that script. */
    private String searchNeedle(String typed) {
        int convert = currentTypography().convert();
        if (convert == TypographyIntent.CONVERT_S2T) {
            return ChineseConverter.convert(typed, ReaderStyle.CONVERT_T2S);
        }
        if (convert == TypographyIntent.CONVERT_T2S) {
            return ChineseConverter.convert(typed, ReaderStyle.CONVERT_S2T);
        }
        return typed;
    }

    private Button layoutControl(String title, String key, String[] labels) {
        Button control = Ui.button(this, title + "：" + labels[layoutChoice(key)], () -> {}, title);
        control.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, layoutChoice(key), (dialog, which) -> {
                    dialog.dismiss();
                    if (which == layoutChoice(key)) return;
                    prefs.edit().putInt(layoutKey(key), which).apply();
                    control.setText(title + "：" + labels[which]);
                    requestStyleReload();
                }).setNegativeButton("取消", null).show());
        return control;
    }

    private Button intentControl(String title, final int field, String[] labels) {
        final Button control = Ui.button(this,
                title + "：" + labels[currentTypography().get(field)], () -> {}, title);
        control.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, currentTypography().get(field), (dialog, which) -> {
                    dialog.dismiss();
                    if (which == currentTypography().get(field)) return;
                    updateTypography(field, which, () -> control.setText(title + "：" + labels[which]));
                }).setNegativeButton("取消", null).show());
        return control;
    }

    private void requestStyleReload() {
        styleReloadPending = true;
        applyStyleWhenReady();
    }

    private void applyStyleWhenReady() {
        if (!pageReady || turning || styleReloading || web == null) return;
        styleReloadPending = false;
        styleReloading = true;
        turning = true;
        updateNavigation();
        Page expected = currentPage;
        java.util.function.Consumer<String> reflow = anchor -> {
            if (expected != currentPage || web == null) return;
            styleAnchor = anchor == null ? "" : anchor;
            savedCfi = styleAnchor;
            load(chapter, web.getScrollY());
        };
        if (atStyleAnchor()) reflow.accept(styleAnchor); else captureCfi(reflow);
    }

    // ---------- 方案 A：护眼提醒（前台计时）与命名配色方案 ----------
    private String eyeCareToday() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date());
    }

    private void startEyeCare() {
        int threshold = EyeCareReminder.clampThreshold(prefs.getInt("eyeCareMinutes", 0));
        if (threshold == 0) return;
        String today = eyeCareToday();
        String storedDay = prefs.getString("eyeCareDate", "");
        // eyeCareDate 记统计日（跨日归零），eyeCareRemindedDate 记「今天已提醒」；
        // 两个语义必须分开，否则首日永远不弹或每 tick 都误清零。
        if (!today.equals(storedDay)) {
            prefs.edit().putLong("eyeCareActiveMs", 0L).putString("eyeCareDate", today).apply();
        }
        eyeCareLastTickMs = System.currentTimeMillis();
        statusHandler.removeCallbacks(eyeCareTick);
        statusHandler.postDelayed(eyeCareTick, EyeCareReminder.TICK_MS);
    }

    private void stopEyeCare() {
        statusHandler.removeCallbacks(eyeCareTick);
        if (eyeCareLastTickMs > 0) {
            long active = EyeCareReminder.accumulate(prefs.getLong("eyeCareActiveMs", 0L),
                    System.currentTimeMillis() - eyeCareLastTickMs);
            prefs.edit().putLong("eyeCareActiveMs", active).apply();
            eyeCareLastTickMs = 0L;
        }
        if (eyeCareDialog != null) {
            try { eyeCareDialog.dismiss(); } catch (Exception ignored) { }
            eyeCareDialog = null;
        }
    }

    private void tickEyeCare() {
        if (!eyeCareResumed || isFinishing() || isDestroyed()) return;
        int threshold = EyeCareReminder.clampThreshold(prefs.getInt("eyeCareMinutes", 0));
        if (threshold == 0) return;
        long now = System.currentTimeMillis();
        String today = eyeCareToday();
        String storedDay = prefs.getString("eyeCareDate", "");
        if (!today.equals(storedDay)) {
            eyeCareLastTickMs = now;
            prefs.edit().putLong("eyeCareActiveMs", 0L).putString("eyeCareDate", today).apply();
            statusHandler.postDelayed(eyeCareTick, EyeCareReminder.TICK_MS);
            return;
        }
        long delta = now - eyeCareLastTickMs;
        eyeCareLastTickMs = now;
        long active = EyeCareReminder.accumulate(prefs.getLong("eyeCareActiveMs", 0L), delta);
        prefs.edit().putLong("eyeCareActiveMs", active).apply();
        String reminded = prefs.getString("eyeCareRemindedDate", "");
        if (EyeCareReminder.shouldRemind(active, threshold, reminded, today)) {
            if (eyeCareDialog != null && eyeCareDialog.isShowing()) return;
            eyeCareDialog = new AlertDialog.Builder(this)
                    .setTitle("休息一下")
                    .setMessage("已连续阅读 " + EyeCareReminder.minutesLabel(active) + "，建议远眺或起身活动片刻。")
                    .setPositiveButton("继续阅读", (dialog, which) -> {
                        prefs.edit().putString("eyeCareRemindedDate", today).apply();
                        eyeCareDialog = null;
                    })
                    .setOnCancelListener(dialog -> eyeCareDialog = null)
                    .create();
            eyeCareDialog.show();
        }
        statusHandler.postDelayed(eyeCareTick, EyeCareReminder.TICK_MS);
    }

    private void cycleEyeCare() {
        int current = EyeCareReminder.clampThreshold(prefs.getInt("eyeCareMinutes", 0));
        int next = 0;
        int[] options = EyeCareReminder.THRESHOLDS;
        for (int i = 0; i < options.length; i++) {
            if (options[i] == current) { next = options[(i + 1) % options.length]; break; }
        }
        stopEyeCare();
        // 改阈值即重新计时，避免旧累计在重新开启时立刻弹窗。
        prefs.edit().putLong("eyeCareActiveMs", 0L).putInt("eyeCareMinutes", next).apply();
        if (next > 0 && eyeCareResumed) startEyeCare();
        android.widget.Toast.makeText(this, "护眼提醒：" + EyeCareReminder.label(next), android.widget.Toast.LENGTH_SHORT).show();
    }

    private int[] schemeValues() {
        TypographyIntent intent = plainTypography();
        int[] values = new int[ThemeSchemeStore.VALUE_COUNT];
        for (int i = 0; i < values.length; i++) values[i] = intent.get(i);
        return values;
    }

    private void openThemeSchemes() {
        String raw = prefs.getString(ThemeSchemeStore.KEY, "");
        java.util.List<ThemeSchemeStore.Scheme> schemes = ThemeSchemeStore.decode(raw);
        int size = schemes.size();
        String[] options = new String[size + 2];
        for (int i = 0; i < size; i++) options[i] = schemes.get(i).name;
        options[size] = "保存当前配色为方案…";
        options[size + 1] = "删除方案…";
        new AlertDialog.Builder(this).setTitle("配色方案（最多 " + ThemeSchemeStore.MAX_SCHEMES + " 条）")
                .setItems(options, (dialog, which) -> {
                    if (which < size) applyThemeScheme(schemes.get(which));
                    else if (which == size) promptSaveScheme(raw);
                    else promptDeleteScheme(schemes);
                }).setNegativeButton("取消", null).show();
    }

    private void promptSaveScheme(String raw) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setHint("例如：夜间宽松");
        new AlertDialog.Builder(this).setTitle("保存配色方案").setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    ThemeSchemeStore.Scheme scheme = ThemeSchemeStore.create(input.getText().toString(),
                            schemeValues(), theme, prefs.getInt("custom_bg_color", 0), prefs.getInt("custom_ink_color", 0));
                    if (scheme == null) {
                        android.widget.Toast.makeText(this, "方案名称不能为空", android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    boolean existed = ThemeSchemeStore.find(raw, scheme.name) != null;
                    if (!existed && ThemeSchemeStore.decode(raw).size() >= ThemeSchemeStore.MAX_SCHEMES) {
                        android.widget.Toast.makeText(this, "最多保存 " + ThemeSchemeStore.MAX_SCHEMES + " 条方案",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    java.util.List<ThemeSchemeStore.Scheme> updated = ThemeSchemeStore.upsert(raw, scheme);
                    prefs.edit().putString(ThemeSchemeStore.KEY, ThemeSchemeStore.encode(updated)).apply();
                    android.widget.Toast.makeText(this, "已保存：" + scheme.name, android.widget.Toast.LENGTH_SHORT).show();
                    openThemeSchemes();
                }).setNegativeButton("取消", null).show();
    }

    private void promptDeleteScheme(java.util.List<ThemeSchemeStore.Scheme> schemes) {
        if (schemes.isEmpty()) {
            android.widget.Toast.makeText(this, "还没有保存过方案", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[schemes.size()];
        for (int i = 0; i < names.length; i++) names[i] = schemes.get(i).name;
        new AlertDialog.Builder(this).setTitle("删除配色方案").setItems(names, (dialog, which) -> {
            String raw = prefs.getString(ThemeSchemeStore.KEY, "");
            java.util.List<ThemeSchemeStore.Scheme> left = ThemeSchemeStore.remove(raw, names[which]);
            prefs.edit().putString(ThemeSchemeStore.KEY, ThemeSchemeStore.encode(left)).apply();
            android.widget.Toast.makeText(this, "已删除：" + names[which], android.widget.Toast.LENGTH_SHORT).show();
            openThemeSchemes();
        }).setNegativeButton("取消", null).show();
    }

    /** 应用方案：写入共享意图（含 EPUB 三档镜像）→ 复用 CFI 保持的重排通道。按书例外仍在 currentTypography 中优先。 */
    private void applyThemeScheme(ThemeSchemeStore.Scheme scheme) {
        save();
        PrefsIntStore store = new PrefsIntStore(prefs, prefs.edit());
        TypographyIntent intent = TypographyIntent.load(store);
        for (int i = 0; i < ThemeSchemeStore.VALUE_COUNT; i++) intent.set(i, scheme.values[i]);
        intent.writeTo(store);
        SharedPreferences.Editor editor = prefs.edit();
        if (scheme.bg == 0) editor.remove("custom_bg_color"); else editor.putInt("custom_bg_color", scheme.bg);
        if (scheme.ink == 0) editor.remove("custom_ink_color"); else editor.putInt("custom_ink_color", scheme.ink);
        theme = ThemePalette.clamp(scheme.theme);
        editor.putInt("theme", theme).putBoolean(ThemeResolver.KEY_FOLLOW, false).apply();
        font = intent.fontSize();
        autoTurnIndex = intent.autoTurnIndex();
        refreshPalette();
        requestStyleReload();
        scheduleAutoTurn();
        android.widget.Toast.makeText(this, "已应用：" + scheme.name, android.widget.Toast.LENGTH_SHORT).show();
    }

    private String themeName() { return ThemePalette.presetName(theme); }

    /** 主题跟随重算：仅档位变化才重渲染，避免 onResume 无谓闪屏。 */
    private void recomputeTheme() {
        int next = ThemeResolver.resolve(prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false),
                getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK,
                prefs.getInt("theme", 0));
        int[] palette = ThemePalette.resolve(next,
                prefs.getInt("custom_bg_color", 0), prefs.getInt("custom_ink_color", 0));
        if (ThemePalette.samePalette(next, palette[0], palette[1], theme, paperColor, inkColor)) return;
        theme = next;
        refreshPalette();
        if (web != null) web.setBackgroundColor(paperColor);
        if (fragment != null) reloadCurrent();
    }

    private String cssImportedStatus() {
        return "已导入：" + ExternalCssStore.name(this) + " · "
                + ExternalCssStore.rulesFor(this, id).size() + " 条安全规则 · 作用范围："
                + (ExternalCssStore.SCOPE_BOOK.equals(ExternalCssStore.scope(this)) ? "本书" : "全局");
    }

    /** 外部样式子菜单：导入 / 启用·关闭 / 作用范围 / 清除，全部调用 T02 存储接口。 */
    private void externalCssMenu() {
        final String scope = ExternalCssStore.scope(this);
        String[] items = {
                "导入 .css",
                ExternalCssStore.enabled(this) ? "外部样式：开（点击关闭）" : "外部样式：关（点击开启）",
                "作用范围：" + (ExternalCssStore.SCOPE_BOOK.equals(scope) ? "本书" : "全局") + "（点击切换）",
                "清除外部样式"
        };
        new AlertDialog.Builder(this).setTitle("外部样式").setItems(items, (d, which) -> {
            if (which == 0) { ExternalCssStore.launchImport(this); return; }
            if (which == 1) {
                boolean enabled = !ExternalCssStore.enabled(this);
                ExternalCssStore.setEnabled(this, enabled);
                cssStatus.setText(enabled
                        ? (ExternalCssStore.rulesFor(this, id).isEmpty()
                                ? "未导入外部样式（当前使用原书样式 / 应用统一样式）" : cssImportedStatus())
                        : "外部样式已关闭（规则仍在，可随时开启）");
                reloadCurrent();
                return;
            }
            if (which == 2) {
                String next = ExternalCssStore.SCOPE_BOOK.equals(scope)
                        ? ExternalCssStore.SCOPE_GLOBAL : ExternalCssStore.SCOPE_BOOK;
                ExternalCssStore.setScope(this, next);
                cssStatus.setText(cssImportedStatus());
                reloadCurrent();
                return;
            }
            ExternalCssStore.clear(this);
            cssStatus.setText(ExternalCssStore.lastStatus());
            reloadCurrent();
        }).setNegativeButton("关闭", null).show();
    }

    private static final int REQ_EXPORT_BOOKMARKS = 4107;
    private String pendingBookmarkMarkdown;

    private void startBookmarkExport(java.util.List<String> labels) {
        String bookTitle = getIntent().getStringExtra("title");
        pendingBookmarkMarkdown = org.openleaf.reader.core.BookmarkMarkdownExport.format(bookTitle, "EPUB", labels);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/markdown")
                .putExtra(Intent.EXTRA_TITLE, org.openleaf.reader.core.BookmarkMarkdownExport.suggestedFileName(bookTitle));
        startActivityForResult(intent, REQ_EXPORT_BOOKMARKS);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQ_EXPORT_BOOKMARKS) {
            String markdown = pendingBookmarkMarkdown;
            pendingBookmarkMarkdown = null;
            if (result != RESULT_OK || data == null || data.getData() == null || markdown == null) return;
            android.net.Uri target = data.getData();
            worker.execute(() -> {
                try (java.io.OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
                    if (out == null) throw new java.io.IOException("无法打开保存目标");
                    out.write(markdown.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    runOnUiThread(() -> bookmarkMessage("书签已导出为 Markdown"));
                } catch (Exception failure) {
                    runOnUiThread(() -> bookmarkMessage("导出失败：" + failure.getMessage()));
                }
            });
            return;
        }
        if (ExternalCssStore.handleResult(this, request, result, data)) {
            if (cssStatus != null) cssStatus.setText(ExternalCssStore.lastStatus());
            reloadCurrent(); // 导入后立即重渲染（§12 后续动作）
        }
    }
    private void searchText() {
        if (titles == null || !pageReady || bookSearchDialog != null) return;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        panel.setPadding(pad, 0, pad, 0);

        android.widget.EditText query = new android.widget.EditText(this);
        query.setTag("epub-search-query");
        query.setSingleLine(true);
        query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});
        query.setHint("输入正文关键词");
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        panel.addView(query, new LinearLayout.LayoutParams(-1, -2));

        // 与纯文字版一致的四模式 + 大小写 + 范围，共用 BookSearch 常量。
        String[] modes = {"字面", "正则", "全词", "附近词"};
        android.widget.Spinner mode = new android.widget.Spinner(this);
        mode.setTag("epub-search-mode");
        mode.setAdapter(new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, modes));
        android.widget.CheckBox caseBox = new android.widget.CheckBox(this);
        caseBox.setTag("epub-search-case");
        caseBox.setText("区分大小写");
        android.widget.CheckBox chapterBox = new android.widget.CheckBox(this);
        chapterBox.setTag("epub-search-scope");
        chapterBox.setText("只查当前章");
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.addView(mode, new LinearLayout.LayoutParams(0, -2, 1f));
        controls.addView(caseBox, new LinearLayout.LayoutParams(-2, -2));
        controls.addView(chapterBox, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        TextView status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText("只查找此书的文字，不联网");
        panel.addView(status, new LinearLayout.LayoutParams(-1, -2));
        android.widget.ListView list = new android.widget.ListView(this);
        list.setTag("epub-search-results");
        panel.addView(list, new LinearLayout.LayoutParams(-1,
                Ui.dp(this, Math.min(300, Math.max(100, getResources().getConfiguration().screenHeightDp / 3))), 1));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("全书搜索").setView(panel)
                .setPositiveButton("搜索", null).setNegativeButton("关闭", null).create();
        bookSearchDialog = dialog;
        Thread[] running = {null};
        dialog.setOnDismissListener(d -> {
            if (running[0] != null) running[0].interrupt();
            if (bookSearchDialog == dialog) {
                bookSearchDialog = null;
                scheduleAutoTurn();
            }
        });
        dialog.show();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        android.widget.Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        submit.setOnClickListener(v -> {
            final String needle = searchNeedle(query.getText().toString());
            if (needle.isEmpty()) { query.setError("请输入正文关键词"); return; }
            final int searchMode = mode.getSelectedItemPosition();
            final boolean matchCase = caseBox.isChecked();
            final int scope = chapterBox.isChecked() ? chapter : -1;
            final int nearWindow = org.openleaf.reader.core.BookSearch.DEFAULT_NEAR_WINDOW;
            list.setAdapter(null);
            list.setOnItemClickListener(null);
            submit.setEnabled(false);
            query.setEnabled(false);
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(query.getWindowToken(), 0);
            status.setText(currentTypography().convert() == TypographyIntent.CONVERT_OFF
                    ? "正在查找…" : "正文已做简繁转换，关键词已按原文处理");
            String[] chapterTitles = titles;
            running[0] = new Thread(() -> {
                java.util.ArrayList<EpubSearch.Hit> hits = new java.util.ArrayList<>();
                boolean[] truncated = new boolean[1];
                int skipped = 0, index = 0;
                int first = scope < 0 ? 0 : scope;
                int last = scope < 0 ? chapterTitles.length : Math.min(scope + 1, chapterTitles.length);
                for (index = first; index < last && hits.size() < SEARCH_LIMIT; index++) {
                    if (Thread.currentThread().isInterrupted()) return;
                    try {
                        String html;
                        synchronized (archiveLock) {
                            if (closed || archive == null || Thread.currentThread().isInterrupted()) return;
                            html = archive.html(index, false);
                        }
                        // 8 MiB 是单章防护，不再累计截断全书；超大单章跳过并计数。
                        if (html.length() > EpubSearch.MAX_HTML_CHARS) { skipped++; continue; }
                        truncated[0] |= EpubSearch.collect(html, index, needle, matchCase, searchMode, nearWindow,
                                SEARCH_LIMIT - hits.size(), () -> Thread.currentThread().isInterrupted(), hits);
                    } catch (Exception cannotReadChapter) { skipped++; }
                }
                int unread = skipped;
                runOnUiThread(() -> {
                    if (bookSearchDialog != dialog || !dialog.isShowing() || isDestroyed()) return;
                    query.setEnabled(true);
                    submit.setEnabled(true);
                    searchHits = hits;
                    activeSearchHit = -1;
                    searchTruncated = truncated[0];
                    String countLabel = org.openleaf.reader.core.BookSearch.formatHitCount(hits.size(), searchTruncated);
                    status.setText((hits.isEmpty() ? "未找到匹配文字" : "找到 " + countLabel + " 处匹配")
                            + (unread > 0 ? " · " + unread + " 章未能读取" : ""));
                    java.util.ArrayList<String> rows = new java.util.ArrayList<>();
                    for (int i = 0; i < hits.size(); i++) {
                        EpubSearch.Hit hit = hits.get(i);
                        rows.add("第 " + (i + 1) + " / " + countLabel + " 处 · "
                                + chapterTitles[hit.chapter()] + "\n" + hit.snippet());
                    }
                    list.setAdapter(new android.widget.ArrayAdapter<>(this,
                            android.R.layout.simple_list_item_1, rows));
                    list.setOnItemClickListener((parent, row, position, id) -> {
                        activeSearchHit = position;
                        dialog.dismiss();
                        jumpToSearchHit(position);
                    });
                });
            }, "epub-local-search");
            running[0].start();
        });
        query.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            if (submit.isEnabled()) submit.performClick();
            return true;
        });
    }

    /** 跳到指定命中：关闭对话框后加载对应章节与 CFI，高亮在页面恢复完成后注入。 */
    private void jumpToSearchHit(int position) {
        if (position < 0 || position >= searchHits.size()) return;
        EpubSearch.Hit hit = searchHits.get(position);
        String anchor = org.openleaf.reader.core.EpubCfi.create(
                hit.chapter(), parsePath(hit.path()), hit.offset());
        jumpToSavedLocation(hit.chapter(), 0, anchor, 0);
    }

    /** 在结果间循环移动，复用与列表点击相同的跳转路径。 */
    private void moveSearchHit(int delta) {
        if (searchHits.isEmpty()) return;
        int next = activeSearchHit < 0 ? 0 : (activeSearchHit + delta + searchHits.size()) % searchHits.size();
        activeSearchHit = next;
        jumpToSearchHit(next);
        android.widget.Toast.makeText(this,
                "第 " + (next + 1) + " / " + org.openleaf.reader.core.BookSearch.formatHitCount(
                        searchHits.size(), searchTruncated) + " 处", android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 页面 CFI 恢复完成后注入命中高亮；不改动 DOM 锚点时优先 CSS Highlight。 */
    private void applySearchHighlight() {
        if (web == null || activeSearchHit < 0 || activeSearchHit >= searchHits.size()) return;
        EpubSearch.Hit hit = searchHits.get(activeSearchHit);
        int length = Math.max(1, hit.end() - hit.start());
        String path = hit.path() == null ? "" : hit.path();
        final String js = "window.__openleafReader ? window.__openleafReader.highlight("
                + org.json.JSONObject.quote(path) + "," + hit.offset() + "," + length + ") : 0";
        web.evaluateJavascript(js, ignored -> { });
    }

    /** 选区快照：结构路径、文本内偏移、长度、原文。JS 侧返回，JSON 解析失败即视为无选区。 */
    private static final class SelectionSnapshot {
        final String path;
        final int offset, length;
        final String quote;
        SelectionSnapshot(String path, int offset, int length, String quote) {
            this.path = path; this.offset = offset; this.length = length;
            this.quote = quote == null ? "" : quote;
        }
    }

    private void annotateSelection(boolean withNote, String forcedStyle, ActionMode mode) {
        if (web == null || !pageReady || isFinishing() || isDestroyed()) {
            if (mode != null) mode.finish();
            return;
        }
        final Page expected = currentPage;
        final int spine = chapter;
        web.evaluateJavascript("window.__openleafReader ? window.__openleafReader.selectionInfo() : null", value -> {
            if (mode != null) mode.finish();
            if (expected != currentPage || spine != chapter || web == null || isFinishing() || isDestroyed()) return;
            SelectionSnapshot snap = parseSelectionSnapshot(value);
            if (snap == null || snap.length <= 0) {
                android.widget.Toast.makeText(this, "请先按住文字拖选要标注的内容", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            int[] path = parsePath(snap.path);
            if (path.length == 0) {
                android.widget.Toast.makeText(this, "所选内容没有可用的定位锚点", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            String cfi = org.openleaf.reader.core.EpubCfi.create(spine, path, snap.offset);
            final AnnotationStore.Anchor anchor = new AnnotationStore.Anchor(
                    spine, snap.offset, snap.offset + snap.length, spine, -1, snap.quote, cfi);
            int defaultColor = prefs.getInt("annotColor", AnnotationStore.COLORS[0]);
            String defaultStyle = forcedStyle != null ? forcedStyle
                    : prefs.getString("annotStyle", AnnotationStore.STYLE_HIGHLIGHT);
            if (!withNote) {
                prefs.edit().putString("annotStyle", defaultStyle).apply();
                boolean saved = annotations.insert(id, anchor, AnnotationStore.TYPE_HIGHLIGHT,
                        defaultColor, "", defaultStyle) != null;
                android.widget.Toast.makeText(this, saved
                        ? (AnnotationStore.STYLE_UNDERLINE.equals(defaultStyle) ? "已添加划线" : "已添加高亮")
                        : "标注保存失败", android.widget.Toast.LENGTH_SHORT).show();
                if (saved) renderAnnotations();
                return;
            }
            showAnnotationEditor(anchor, defaultColor, defaultStyle);
        });
    }

    private static SelectionSnapshot parseSelectionSnapshot(String value) {
        if (value == null || value.equals("null") || value.isEmpty()) return null;
        try {
            org.json.JSONObject obj = new org.json.JSONObject(value);
            String path = obj.optString("path", "");
            if (path.isEmpty()) return null;
            int offset = Math.max(0, obj.optInt("offset", -1));
            int length = Math.max(0, obj.optInt("length", -1));
            if (offset < 0 || length <= 0) return null;
            return new SelectionSnapshot(path, offset, length, obj.optString("quote", ""));
        } catch (org.json.JSONException invalid) { return null; }
    }

    /** 与 TXT 侧同款「划线与批注」弹窗：摘录 + 样式 + 5 色 + 笔记。 */
    private void showAnnotationEditor(AnnotationStore.Anchor anchor, int defaultColor, String defaultStyle) {
        final int[] pickedColor = { defaultColor };
        final String[] pickedStyle = { defaultStyle };
        LinearLayout panel = Ui.column(this);
        int pad = Ui.dp(this, 18);
        panel.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 8));
        LinearLayout quoteCard = Ui.row(this);
        quoteCard.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        quoteCard.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 10, this));
        View accentBar = new View(this);
        accentBar.setBackgroundColor(pickedColor[0]);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(Ui.dp(this, 3), -1);
        barLp.rightMargin = Ui.dp(this, 10);
        quoteCard.addView(accentBar, barLp);
        TextView quoteView = Ui.text(this, anchor.quote, 13, Ui.color(this, UiTokens.Role.SECONDARY));
        quoteView.setMaxLines(4); quoteView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        quoteCard.addView(quoteView, Ui.weight());
        panel.addView(quoteCard);
        Ui.gap(panel, 12);
        LinearLayout styleRow = Ui.row(this);
        styleRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button hlBtn = Ui.button(this, "高亮", () -> { });
        Button ulBtn = Ui.button(this, "划线", () -> { });
        Runnable syncStyle = () -> {
            boolean isUl = AnnotationStore.STYLE_UNDERLINE.equals(pickedStyle[0]);
            hlBtn.setAlpha(isUl ? 0.55f : 1.0f);
            ulBtn.setAlpha(isUl ? 1.0f : 0.55f);
        };
        hlBtn.setOnClickListener(v -> { pickedStyle[0] = AnnotationStore.STYLE_HIGHLIGHT; syncStyle.run(); });
        ulBtn.setOnClickListener(v -> { pickedStyle[0] = AnnotationStore.STYLE_UNDERLINE; syncStyle.run(); });
        syncStyle.run();
        LinearLayout.LayoutParams hlLp = new LinearLayout.LayoutParams(0, -2, 1);
        hlLp.rightMargin = Ui.dp(this, 8);
        styleRow.addView(hlBtn, hlLp);
        styleRow.addView(ulBtn, new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(styleRow);
        Ui.gap(panel, 12);
        LinearLayout colorRow = Ui.row(this);
        colorRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        colorRow.addView(Ui.micro(this, "颜色"), new LinearLayout.LayoutParams(-2, -2));
        View[] dots = new View[AnnotationStore.COLORS.length];
        Runnable syncColors = () -> {
            accentBar.setBackgroundColor(pickedColor[0]);
            for (int i = 0; i < AnnotationStore.COLORS.length; i++) {
                android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                gd.setColor(AnnotationStore.COLORS[i]);
                if (AnnotationStore.COLORS[i] == pickedColor[0])
                    gd.setStroke(Ui.dp(this, 2), Ui.color(this, UiTokens.Role.PRIMARY));
                dots[i].setBackground(gd);
            }
        };
        for (int i = 0; i < AnnotationStore.COLORS.length; i++) {
            final int c = AnnotationStore.COLORS[i];
            View dot = new View(this);
            int sz = Ui.dp(this, 26);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(sz, sz);
            dlp.leftMargin = Ui.dp(this, 10);
            dot.setOnClickListener(v -> { pickedColor[0] = c; syncColors.run(); });
            dots[i] = dot; colorRow.addView(dot, dlp);
        }
        syncColors.run();
        panel.addView(colorRow);
        Ui.gap(panel, 12);
        android.widget.EditText note = new android.widget.EditText(this);
        note.setHint("写下你的想法或批注（可留空）");
        note.setMinLines(2); note.setMaxLines(5);
        note.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        panel.addView(note);
        new AlertDialog.Builder(this).setTitle("划线与批注").setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    prefs.edit().putInt("annotColor", pickedColor[0])
                            .putString("annotStyle", pickedStyle[0]).apply();
                    boolean saved = annotations.insert(id, anchor, AnnotationStore.TYPE_HIGHLIGHT,
                            pickedColor[0], note.getText().toString().trim(), pickedStyle[0]) != null;
                    android.widget.Toast.makeText(this, saved ? "已保存划线与批注" : "标注保存失败",
                            android.widget.Toast.LENGTH_SHORT).show();
                    if (saved) renderAnnotations();
                }).show();
    }

    /** 把本章 EPUB 持久标注渲染到页面；与搜索命中高亮互不干扰（CSS Highlight 命名独立）。 */
    private void renderAnnotations() {
        if (web == null || !pageReady) return;
        java.util.List<AnnotationStore.Record> records = annotations.list(id, AnnotationStore.SORT_CHAPTER, -1);
        org.json.JSONArray items = new org.json.JSONArray();
        for (AnnotationStore.Record r : records) {
            // EPUB 书签与正文标注共用 CFI 存储，但书签不能渲染成一个字符的高亮。
            if (!AnnotationStore.isContentAnnotation(r)) continue;
            AnnotationStore.Anchor a = r.anchor;
            if (!a.hasEpubCfi() || a.chapter != chapter) continue;
            org.openleaf.reader.core.EpubCfi.Location loc =
                    org.openleaf.reader.core.EpubCfi.parse(a.cfiPath);
            if (loc == null || loc.spineIndex != chapter || loc.path.length == 0) continue;
            String path = loc.pathString();
            int length = Math.max(1, a.end - a.start);
            int color = r.color & 0xFFFFFF;
            String css = String.format(java.util.Locale.ROOT, "#%06X", color);
            try {
                items.put(new org.json.JSONObject().put("path", path).put("offset", loc.offset)
                        .put("length", length).put("style", r.style).put("color", css));
            } catch (org.json.JSONException ignored) { }
        }
        final WebView expectedView = web;
        final Page expectedPage = currentPage;
        final int expectedSpine = chapter, expectedGeneration = generation;
        web.evaluateJavascript("window.__openleafReader ? window.__openleafReader.applyAnnotations("
                + items.toString() + "," + expectedGeneration + ") : 0", ignored -> {
            // 保存后立刻翻页/改排版：丢弃过期页的注入，避免把旧章标注画到新页。
            if (web != expectedView || currentPage != expectedPage || chapter != expectedSpine
                    || generation != expectedGeneration) return;
        });
    }

    /** 本书标注列表：复用同一张 annotations 表，点击按 CFI 跳回，条目可改色/改样式/改笔记/删除。 */
    private void showAnnotations() {
        java.util.List<AnnotationStore.Record> all = annotations.list(id, AnnotationStore.SORT_CHAPTER, -1);
        final java.util.List<AnnotationStore.Record> records = new java.util.ArrayList<>();
        for (AnnotationStore.Record r : all) {
            if (AnnotationStore.isContentAnnotation(r) && r.anchor.hasEpubCfi()) records.add(r);
        }
        if (records.isEmpty()) {
            android.widget.Toast.makeText(this, "还没有标注。长按选文字，选「高亮 / 划线 / 写批注」即可添加。",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        for (AnnotationStore.Record r : records) {
            String kind = AnnotationStore.STYLE_UNDERLINE.equals(r.style) ? "划线"
                    : AnnotationStore.STYLE_STRIKE.equals(r.style) ? "删除线" : "高亮";
            String quote = r.anchor.quote.length() > 20 ? r.anchor.quote.substring(0, 20) + "…" : r.anchor.quote;
            labels.add("第 " + (r.anchor.chapter + 1) + " 章 · " + kind + " · " + quote
                    + (r.note.isEmpty() ? "" : "  [" + r.note + "]"));
        }
        new AlertDialog.Builder(this).setTitle("本书标注（" + records.size() + "）")
                .setAdapter(new android.widget.ArrayAdapter<>(this,
                        android.R.layout.simple_list_item_1, labels), (dialog, which) -> {
                    AnnotationStore.Record r = records.get(which);
                    editEpubAnnotation(r);
                }).setNegativeButton("关闭", null).show();
    }

    private void editEpubAnnotation(AnnotationStore.Record record) {
        String[] actions = {"跳到此处", "改颜色", "改样式", "编辑笔记", "删除"};
        new AlertDialog.Builder(this).setTitle("标注详情")
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) {
                        jumpToRecord(record);
                    } else if (which == 1) {
                        int cur = 0;
                        for (int i = 0; i < AnnotationStore.COLORS.length; i++)
                            if (AnnotationStore.COLORS[i] == record.color) cur = i;
                        int next = (cur + 1) % AnnotationStore.COLORS.length;
                        boolean changed = annotations.update(record.id, null, AnnotationStore.COLORS[next], null);
                        if (changed) renderAnnotations();
                        else android.widget.Toast.makeText(this, "修改失败，标注可能已不存在", android.widget.Toast.LENGTH_SHORT).show();
                    } else if (which == 2) {
                        int idx = 0;
                        for (int i = 0; i < AnnotationStore.STYLES.length; i++)
                            if (AnnotationStore.STYLES[i].equals(record.style)) idx = i;
                        boolean changed = annotations.update(record.id, null, null,
                                AnnotationStore.STYLES[(idx + 1) % AnnotationStore.STYLES.length]);
                        if (changed) renderAnnotations();
                        else android.widget.Toast.makeText(this, "修改失败，标注可能已不存在", android.widget.Toast.LENGTH_SHORT).show();
                    } else if (which == 3) {
                        android.widget.EditText note = new android.widget.EditText(this);
                        note.setText(record.note);
                        note.setHint("笔记内容");
                        new AlertDialog.Builder(this).setTitle("编辑笔记").setView(note)
                                .setNegativeButton("取消", null)
                                .setPositiveButton("保存", (d, w) -> {
                                    boolean changed = annotations.update(record.id,
                                            note.getText().toString().trim(), null, null);
                                    if (changed) { renderAnnotations(); showAnnotations(); }
                                    else android.widget.Toast.makeText(this, "保存失败，标注可能已不存在",
                                            android.widget.Toast.LENGTH_SHORT).show();
                                }).show();
                        return;
                    } else {
                        boolean removed = annotations.delete(record.id);
                        android.widget.Toast.makeText(this, removed ? "已删除标注" : "删除失败",
                                android.widget.Toast.LENGTH_SHORT).show();
                        renderAnnotations();
                        showAnnotations();
                        return;
                    }
                }).setNegativeButton("返回", null).show();
    }

    private void plain() {
        save();
        startActivity(new Intent(this, ReaderActivity.class).putExtras(getIntent()).putExtra("epubTargetSpine", chapter));
        finish();
    }
    private void save() { save(false); }

    private void save(boolean keepRestoredAnchor) {
        if (!pageReady || !restoreConfirmed || turning || web == null || prefs == null || pageError != null) return;
        final WebView view = web;
        scrollY = view.getScrollY();
        final Page expected = currentPage;
        final int spine = chapter, page = pageIndex, scroll = scrollY, turn = pageTurnSerial;
        final boolean pageMode = paged;
        // 章末的首个可见字符不能代表贴底位置，按 CFI 重新对齐会留下少量未读像素。
        // 短章首尾同时可见时保留章首；距底部哪怕只有一像素，也仍按普通原文位置保存。
        int savedScroll = !pageMode && scroll > 0 && !view.canScrollVertically(1) ? CHAPTER_END : scroll;
        final long capture = ++progressCapture;
        final String anchorKey = "epubCfi_" + id;
        // Publish the fallback and its matching anchor together before asking WebView for text.
        boolean samePosition = prefs.getInt("epub_chapter_" + id, -1) == spine
                && prefs.getInt("epub_page_" + id, -1) == page
                && (pageMode || prefs.getInt("epub_scroll_" + id, 0) == savedScroll);
        if (atStyleAnchor()) savedCfi = styleAnchor;
        else if (!keepRestoredAnchor) savedCfi = samePosition ? prefs.getString(anchorKey, "") : "";
        prefs.edit().putInt("epub_chapter_" + id, spine).putInt("epub_scroll_" + id, savedScroll)
                .putInt("epub_page_" + id, page).putString(anchorKey, savedCfi).apply();
        if (!savedCfi.isEmpty()) return;
        captureCfi(cfi -> {
            if (capture != progressCapture || expected != currentPage || view != web
                    || spine != chapter || page != pageIndex || pageMode != paged || turning
                    || turn != pageTurnSerial || (!pageMode && scroll != view.getScrollY())) return;
            if (cfi.isEmpty()) { dumpQaSave("empty", spine); return; }
            savedCfi = cfi;
            prefs.edit().putString(anchorKey, cfi).apply();
            dumpQaSave(cfi, spine);
        });
    }

    /** 采集可见文字在段内的位置，兼容跨页长段落。 */
    private void captureCfi(java.util.function.Consumer<String> callback) {
        captureCfi(null, (cfi, sameLine) -> callback.accept(cfi));
    }

    /** 在同一次 WebView 回调中取得源锚点并核对目标行，避免两次测量间发生滚动。 */
    private void captureCfi(EpubCfi.Location destination, java.util.function.BiConsumer<String, Boolean> callback) {
        if (web == null || !pageReady) { callback.accept("", false); return; }
        final Page expected = currentPage;
        final int spine = chapter;
        String args = destination != null && destination.spineIndex == spine
                ? org.json.JSONObject.quote(destination.pathString()) + "," + destination.offset : "";
        try {
            web.evaluateJavascript("window.__openleafReader ? window.__openleafReader.capture(" + args + ") : null", value -> {
                if (expected != currentPage || spine != chapter) { callback.accept("", false); return; }
                String cfi;
                boolean sameLine = false;
                try {
                    org.json.JSONObject anchor = new org.json.JSONObject(value);
                    int[] path = parsePath(anchor.getString("path"));
                    cfi = path.length == 0 ? "" : EpubCfi.create(
                            spine, path, anchor.optInt("offset", 0));
                    sameLine = anchor.optBoolean("sameLine");
                } catch (org.json.JSONException invalid) { cfi = ""; }
                callback.accept(cfi, sameLine);
            });
        } catch (Exception ignored) { callback.accept("", false); }
    }

    /** 解析 "1/2/3" 路径为 int[]，非法段返回空数组。 */
    private static int[] parsePath(String path) {
        if (path == null || path.isEmpty()) return new int[0];
        String[] parts = path.split("/");
        int[] result = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { result[i] = Math.max(0, Integer.parseInt(parts[i])); }
            catch (NumberFormatException e) { return new int[0]; }
        }
        return result;
    }

    private void restoreByCfi(WebView view, String cfi, int fallbackScroll, Runnable onDone) {
        Jump entry = restoringJump;
        restoringJump = null;
        if (entry != null && pageError == null && entry.canReplayScroll(view)) {
            // CFI 默认把字符放到离屏顶 16 CSS 像素处，无法表达原来的半行裁剪。
            // 同一版面直接还原原生像素；首帧若被 WebView 钳位，再按文字锚点恢复。
            view.scrollTo(0, entry.scroll);
            completeRestoreFrame(view, currentPage, () -> {
                if (view.getScrollY() == entry.scroll && entry.canReplayScroll(view)) {
                    restoreConfirmed = true;
                    onDone.run();
                } else {
                    restoreByCfi(view, cfi, fallbackScroll, onDone);
                }
            });
            return;
        }
        org.openleaf.reader.core.EpubCfi.Location loc = org.openleaf.reader.core.EpubCfi.parse(cfi);
        boolean valid = loc != null && loc.spineIndex == chapter && loc.path.length > 0;
        String path = valid ? loc.pathString() : "";
        int offset = valid ? loc.offset : 0;
        final Page expected = currentPage;
        final int intended = paged ? pageIndex : 0;
        lastIntent = intended;
        dumpQaRestore("restore path=" + path + " offset=" + offset + " intended=" + intended
                + " fallback=" + fallbackScroll + " end=" + restoreAtEnd + " cfi=" + cfi);
        // 只有待提交的跳转需要区分“命中字符”和“临近段尾”。普通开书、重排仍允许按段落恢复。
        boolean explicitJump = finishJump != null;
        String js = "window.__openleafReader.restore(\"" + path + "\"," + offset + ","
                + (paged ? pageIndex : Math.round(fallbackScroll / getResources().getDisplayMetrics().density))
                + "," + restoreAtEnd + "," + explicitJump + ")";
        try {
            view.evaluateJavascript(js, value -> {
                if (expected != currentPage || web != view) return;
                restoreAtEnd = false;
                if (!readPageMetrics(value)) {
                    restoreConfirmed = false;
                    completeRestoreFrame(view, expected, onDone);
                    return;
                }
                // The layout returns its target separately from the initially observed scroll page.
                // Retrying the saved fallback would undo a successful text-anchor jump after reflow.
                org.json.JSONArray restored;
                try { restored = new org.json.JSONArray(value); }
                catch (org.json.JSONException invalid) { restored = new org.json.JSONArray(); }
                if (cfi != null && cfi.equals(savedCfi) && (!valid || !restored.optBoolean(3))) {
                    savedCfi = "";
                    if (cfi.equals(styleAnchor)) styleAnchor = "";
                }
                int target = paged ? restored.optInt(2, intended) : intended;
                retryRestore(view, expected, target, 1, onDone);
            });
        } catch (Exception ignored) {
            if (!paged) view.scrollTo(0, fallbackScroll);
            restoreAtEnd = false; onDone.run();
        }
    }

    /**
     * The first paint can clamp scrollTo before the horizontal range exists, so verify and retry
     * a few times with a growing delay instead of silently reopening at page one.
     */
    /**
     * The load-time scroll updates scrollX but the first composited frame can still show page one.
     * Re-applying the same offset after a frame (the same path the pager buttons use) repaints it.
     */
    private void repaintRestoredPage(WebView view, Page expected) {
        if (!paged || pageIndex <= 0) return;
        final int page = pageIndex;
        final int serial = pageTurnSerial;
        view.postDelayed(() -> {
            if (web != view || expected != currentPage || turning || serial != pageTurnSerial) return;
            view.evaluateJavascript("window.__openleafReader.go(" + page + ")", value -> {
                if (web != view || expected != currentPage || turning || serial != pageTurnSerial) return;
                readPageMetrics(value);
            });
        }, 240L);
    }

    private void retryRestore(WebView view, Page expected, int intended, int attempt, Runnable onDone) {
        dumpQaRestore("verify attempt=" + attempt + " intended=" + intended + " actual=" + pageIndex
                + " scrollX=" + (paged ? pageIndex : -1));
        restoreConfirmed = !paged || pageIndex == intended;
        if (restoreConfirmed) {
            // A programmatic scroll during the load can update scrollX without repainting the
            // column; one 1px round trip forces the compositor to redraw at the restored offset.
            if (paged && intended > 0 && pageIndex == intended) {
                completeRestoreFrame(view, expected, () -> {
                    view.evaluateJavascript("window.scrollBy(1,0);window.scrollBy(-1,0);null", ignored ->
                            completeRestoreFrame(view, expected, onDone));
                });
            } else {
                completeRestoreFrame(view, expected, onDone);
            }
            return;
        }
        if (attempt > 3) { completeRestoreFrame(view, expected, onDone); return; }
        view.postDelayed(() -> {
            if (expected != currentPage || web != view) return;
            view.evaluateJavascript("window.__openleafReader.go(" + intended + ")", value -> {
                if (expected != currentPage || web != view) return;
                if (!readPageMetrics(value)) {
                    restoreConfirmed = false;
                    completeRestoreFrame(view, expected, onDone);
                    return;
                }
                retryRestore(view, expected, intended, attempt + 1, onDone);
            });
        }, 180L * attempt);
    }
    /** Publish ready state only after the renderer has presented the restored scroll position. */
    private void completeRestoreFrame(WebView view, Page expected, Runnable onDone) {
        final int expectedGeneration = generation;
        view.postVisualStateCallback(expectedGeneration, new WebView.VisualStateCallback() {
            @Override public void onComplete(long requestId) {
                if (web != view || currentPage != expected || generation != expectedGeneration
                        || isFinishing() || isDestroyed()) return;
                view.postOnAnimation(() -> {
                    if (web != view || currentPage != expected || generation != expectedGeneration
                            || isFinishing() || isDestroyed()) return;
                    onDone.run();
                });
            }
        });
        view.invalidate();
    }

    private void startReadingWindowIfReady() {
        if (readingWindow != null || !readerResumed || !pageReady || pageError != null
                || id == null || isFinishing() || isDestroyed()) return;
        readingWindow = new org.openleaf.reader.core.ReadingTimeWindow(android.os.SystemClock.elapsedRealtime(),
                System.currentTimeMillis(), java.time.ZoneId.systemDefault());
    }

    private void closeReadingWindow() {
        var previous = readingWindow;
        readingWindow = null;
        if (previous == null) return;
        var days = previous.secondsByDay(android.os.SystemClock.elapsedRealtime(),
                Math.toIntExact(ReadingStatsStore.MIN_SECONDS), Math.toIntExact(ReadingStatsStore.MAX_SECONDS));
        if (days.isEmpty()) return;
        try {
            new ReadingStatsStore(this).recordWindow(java.util.UUID.randomUUID(), id,
                    org.openleaf.reader.core.ReadingLedger.Kind.TEXT, days, null, null);
        } catch (RuntimeException failure) {
            android.util.Log.w("OpenLeafStats", "Cannot commit EPUB reading interval", failure);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // Merge theme and typography changes into the existing reload, then start one timer.
        recomputeTheme();
        syncSharedTypography();
        readerResumed = true;
        statusHandler.removeCallbacks(statusTick);
        startReadingWindowIfReady();
        statusTick.run();
        applySystemBarsForChrome();
        scheduleAutoTurn();
        eyeCareResumed = true;
        startEyeCare();
    }
    /** 动画偏好与文字阅读器共用；连续滚动仍保持原来的滚动行为。 */
    private String pageMotionLabel() {
        int selected = Math.max(0, Math.min(ReaderPagePainter.NAMES.length - 1,
                prefs.getInt(ReaderPagePainter.PREFERENCE, 1)));
        return "翻页动画：" + ReaderPagePainter.NAMES[selected] + "（分页模式）";
    }

    @Override protected void onPause() {
        if (pageMotionFrame != null) pageMotionFrame.stop();
        stopEyeCare();
        eyeCareResumed = false;
        readerResumed = false;
        closeReadingWindow();
        statusHandler.removeCallbacks(statusTick);
        autoHandler.removeCallbacks(autoTurnTask);
        save(); super.onPause();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        save();
        if (prefs != null) {
            state.putInt("chapter", prefs.getInt("epub_chapter_" + id, chapter));
            state.putInt("scroll", prefs.getInt("epub_scroll_" + id, scrollY));
            state.putString("cfi", prefs.getString("epubCfi_" + id, savedCfi));
            state.putInt("page", prefs.getInt("epub_page_" + id, pageIndex));
        }
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        if (pageMotionFrame != null) pageMotionFrame.stop();
        stopEyeCare();
        statusHandler.removeCallbacks(statusTick);
        autoHandler.removeCallbacks(autoTurnTask);
        if (bookSearchDialog != null) bookSearchDialog.dismiss();
        if (styleDialog != null) styleDialog.dismiss();
        if (preview != null) preview.dismiss();
        if (translationRequest != null) translationRequest.cancel();
        if (translationDialog != null) translationDialog.dismiss();
        currentPage = null;
        if (web != null) { web.stopLoading(); web.destroy(); web = null; }
        worker.execute(() -> {
            synchronized (archiveLock) {
                closed = true;
                if (archive != null) { try { archive.close(); } catch (Exception ignored) {} archive = null; }
                if (bookAccess != null) { try { bookAccess.close(); } catch (Exception ignored) {} bookAccess = null; }
            }
        });
        worker.shutdown();
        super.onDestroy();
    }
}

