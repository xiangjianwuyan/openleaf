package org.openleaf.reader;

import org.openleaf.reader.application.ServiceRegistry;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.UnderlineSpan;
import android.text.style.StrikethroughSpan;
import android.os.Handler;
import android.os.Looper;
import org.openleaf.reader.core.BookSearch;
import org.openleaf.reader.core.BookPageEstimator;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.EyeCareReminder;
import org.openleaf.reader.core.ThemeSchemeStore;
import org.openleaf.reader.core.LazyChapterBook;
import org.openleaf.reader.core.ProgressModel;
import org.openleaf.reader.core.ReaderJumpHistory;
import org.openleaf.reader.core.ReaderJumpHistory.Move;
import org.openleaf.reader.core.ReaderNavigationState;
import org.openleaf.reader.core.ReaderRecordTarget;
import org.openleaf.reader.core.AnchorResolver;
import org.openleaf.reader.core.AnnotationLabels;
import org.openleaf.reader.core.ReadingAnchor;
import org.openleaf.reader.core.ReadingPace;
import org.openleaf.reader.core.SourceOffset;
import org.openleaf.reader.core.TextIndexSpec;
import org.openleaf.reader.core.UiTokens;
import org.openleaf.reader.core.TypographyIntent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.CancellationException;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.text.Editable;
import android.text.TextWatcher;
import org.openleaf.reader.core.BookParser;
import org.openleaf.reader.core.ChapterOutline;
import org.openleaf.reader.core.ChapterRule;
import org.openleaf.reader.core.ChapterRuleSet;
import org.openleaf.reader.core.FontLibrary;
import org.openleaf.reader.core.FontLibrary.AddResult;
import org.openleaf.reader.core.FontLibrary.Entry;
import org.openleaf.reader.core.FontResolver;
import org.openleaf.reader.core.FontResolver.Kind;
import org.openleaf.reader.core.FontResolver.Result;
import org.openleaf.reader.core.ParagraphReflow;
import org.openleaf.reader.core.DisplayReplacements;
import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.ReaderBehavior;
import org.openleaf.reader.core.ReaderPresets;
import org.openleaf.reader.core.ThemePalette;
import org.openleaf.reader.core.TocFilter;
import org.openleaf.reader.core.TextEncoding;
import org.openleaf.reader.core.TextChapterIndexer;
import java.nio.charset.Charset;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReaderActivity extends Activity {
    // 0.30.0 #2：自定义背景 / 字色（ARGB，0 = 未设置，回退内置预设）。
    private static final String KEY_CUSTOM_BG = "custom_bg_color";
    private static final String KEY_CUSTOM_INK = "custom_ink_color";
    private static final int[] BG_COLORS = {
            0xFFFDFBF7, 0xFFF5EBD8, 0xFFE8F0E3, 0xFFF0F0F0,
            0xFFE8EFF5, 0xFF18221F, 0xFF2B2B2B, 0xFF000000};
    private static final int[] INK_COLORS = {
            0xFF24302A, 0xFF473D2C, 0xFF1F2A44, 0xFF1F3A2A,
            0xFF555555, 0xFFD3DBD4, 0xFFF5F1E8, 0xFFFFFFFF};
    private static final String[] BG_NAMES = {
            "暖白", "米黄", "护眼绿", "浅灰", "淡蓝", "夜间", "深灰", "纯黑"};
    private static final String[] INK_NAMES = {
            "墨黑", "深棕", "深蓝", "深绿", "灰", "浅灰", "米白", "纯白"};
    // 0.57.0 P1-2：排版草稿面板的静态文案与小样文本（中英混排 + 标点 + 3 行）。
    private static final String[] PRESET_NAMES = {"紧凑", "标准", "宽松", "小说", "漫画"};
    private static final String[] ALIGN_LABELS = {"左对齐", "两端对齐", "居中", "右对齐"};
    private static final String[] CONVERT_LABELS = {"原文", "简→繁", "繁→简"};
    private static final String STYLE_SAMPLE_TEXT =
            "墨香伴长夜，开卷见青山。读书OpenLeaf写字2026，字字入心……！？\n"
            + "标点齐备：逗号，句号。叹号！问号？冒号：引号「你好」；English words 42。\n"
            + "小样只反映草稿，点「应用」才会写入配置并重排正文。Lorem ipsum 2026。";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService aiWorker = Executors.newSingleThreadExecutor();
    // Owned by the UI thread. Only the newest request may deliver a result.
    private AiClient.Request activeAiRequest;
    private java.util.concurrent.Future<?> aiFuture;
    private Runnable onAiRequestCancelled;
    private SharedPreferences prefs;
    private LazyChapterBook book;
    private ProgressModel progressModel;
    private AnnotationStore annotations;
    private ReaderStyle style;
    private ReaderFonts fonts;
    // 0.29.0 P2-3：字体管理对话框与预览缓存（按 id，最多 20，对话框关闭即清）。
    private FontManagerUi fontUi = new FontManagerUi();
    private final Map<String, Typeface> previewCache = new LinkedHashMap<>();
    private AlertDialog fontDialog;
    private LinearLayout fontCardsContainer;
    private List<Entry> fontDialogEntries = new ArrayList<>();
    private int fontPreviewGeneration;
    // 0.57.0 P1-2：排版草稿与面板视图引用，生命周期与排版 dialog 完全绑定。
    private StyleDraft styleDraft;
    private StylePanelViews stylePanelViews;
    // A11Y 焦点回退：记录最近一次打开设置面板的触发控件；面板 dismiss 时按此 View 还焦点。
    private View lastOptionsTrigger;
    private AlertDialog readerOptionsDialog;
    private LinearLayout topChrome, bottomChrome;
    private boolean readerResumed;
    private boolean readerSettingsSyncPending;
    private String appliedFontSettingsKey = "";
    // 方案 A：护眼提醒只在前台阅读页计时；配色方案为命名共享排版快照。
    private long eyeCareLastTickMs;
    private AlertDialog eyeCareDialog;
    private final Runnable eyeCareTick = this::tickEyeCare;
    private int statusPercent;
    private String statusEstimate = "";
    // 全局页码：由字符进度按当前排版密度派生，布局改变时重算，不进锚点。
    private int statusPage = 1;
    private int statusPageTotal = 1;
    private final Runnable statusClock = new Runnable() {
        @Override public void run() {
            if (!readerResumed) return;
            updateMiniStatus();
            chromeHandler.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L);
        }
    };

    private static final class StylePanelViews {
        TextView preview;
        TextView presetTitle;
        Button[] presets;
        TextView sizeValue;
        android.widget.Switch reflow;
        final boolean[] cjkOptions = new boolean[3];
        final Button[] cjkButtons = new Button[3];
        Button[] options;
        ReaderTypographyUi typography;
    }
    private ReadingStatsStore statsStore;
    private BookStore.Book currentRecord;
    private android.net.Uri displayedSource;
    private String displayedSourceSha;
    // 在线书逐章缓存：从骨架 txt 打开，正文按需下载到 chapter_cache
    private OnlineChapterStore onlineChapters;
    private OnlineChapterFetcher onlineFetcher;
    private OnlineBookStore.OnlineBook onlineBinding;
    private java.util.List<org.openleaf.reader.core.OnlineChapter.Entry> onlineEntries = java.util.Collections.emptyList();
    private boolean onlineBook;
    private SourceUpdateChecker.CheckResult sourceCheck; // 在线书书源规则检查结果
    private String id;
    /** 上一次看到的外部（听书）位置修订号；只用它区分外部写入与自己的保存。 */
    private String lastExternalRevision;
    private int chapter, pendingOffset, fontSize = 20, theme;
    // 当前生效配色（用于系统主题/自定义色变化时的幂等比较）。
    private int paperColor, inkColor;
    /** 墨水屏模式：叠加在主题之上的纯黑白显示，不改主题档位。 */
    private boolean einkMode;
    private static final float[] DIM_LEVELS = {1.0f, 0.78f, 0.55f}; // 夜间调光档位（系统窗口亮度）
    private int dimIndex;
    private boolean prefetchWifiOnly = true; // 仅 Wi-Fi 预取（默认开，避免移动流量）
    // 阅读计时：本次会话起始、上次结算锚点与自动翻页
    private org.openleaf.reader.core.ReadingTimeWindow readingWindow;
    private static final long[] AUTO_TURN_INTERVALS = {0, 4000, 8000, 15000, 30000, 60000};
    private int autoTurnIndex = 0;
    private final Handler autoHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoTurnTask = new Runnable() {
        @Override public void run() {
            if (autoTurnIndex <= 0 || book == null || isFinishing() || isDestroyed()) return;
            if (!restoring && !readerSelectionActive && !readerDialogHasFocus()) {
                commitReadingSegment();
                if (horizontalPages) {
                    // Crossing into the last chapter still carries the previous chapter's page map.
                    if (chapter == book.size() - 1 && readerPages != null
                            && pageIndex == readerPages.count() - 1) return;
                    turnPage(1);
                } else {
                    if (chapter == book.size() - 1 && !scroll.canScrollVertically(1)) return;
                    scrollPage(1);
                }
            }
            autoHandler.removeCallbacks(this);
            autoHandler.postDelayed(this, AUTO_TURN_INTERVALS[autoTurnIndex]);
        }
    };
    private boolean volumeKeysEnabled;
    private boolean readerSelectionActive;

    private void openSelectionFallback(TextView owner) {
        if (owner != text || readerSelectionActive || restoring || !owner.hasWindowFocus() || !owner.hasFocus()) return;
        android.view.ActionMode.Callback actions = owner.getCustomSelectionActionModeCallback();
        owner.startActionMode(new android.view.ActionMode.Callback2() {
            @Override public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                if (!actions.onCreateActionMode(mode, menu)) return false;
                menu.add(0, android.R.id.copy, 3, android.R.string.copy);
                return true;
            }
            @Override public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return actions.onPrepareActionMode(mode, menu);
            }
            @Override public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) {
                if (item.getItemId() != android.R.id.copy) return actions.onActionItemClicked(mode, item);
                if (!owner.onTextContextMenuItem(android.R.id.copy)) return false;
                mode.finish();
                return true;
            }
            @Override public void onDestroyActionMode(android.view.ActionMode mode) {
                actions.onDestroyActionMode(mode);
                // 系统选词菜单可能稍后接管同一选区，先销毁备用菜单再创建系统菜单。
                // 等本次菜单切换完成后，只清理无人接管且正文和范围都未改变的旧选区。
                if (!(owner.getText() instanceof android.text.Spannable selected)) return;
                int start = owner.getSelectionStart(), end = owner.getSelectionEnd();
                owner.post(() -> {
                    if (owner == text && !readerSelectionActive && owner.getText() == selected
                            && owner.getSelectionStart() == start && owner.getSelectionEnd() == end) {
                        android.text.Selection.removeSelection(selected);
                    }
                });
            }
            @Override public void onGetContentRect(android.view.ActionMode mode, View view, android.graphics.Rect out) {
                android.text.Layout layout = owner.getLayout();
                int offset = owner.getSelectionStart();
                if (layout == null || offset < 0) { super.onGetContentRect(mode, view, out); return; }
                int line = layout.getLineForOffset(offset);
                int x = owner.getTotalPaddingLeft() + Math.round(layout.getPrimaryHorizontal(offset)) - owner.getScrollX();
                int y = owner.getTotalPaddingTop() - owner.getScrollY();
                out.set(x, y + layout.getLineTop(line), x + 1, y + layout.getLineBottom(line));
            }
        }, android.view.ActionMode.TYPE_FLOATING);
    }

    private boolean readerDialogHasFocus() {
        return !hasWindowFocus();
    }
    private String pendingExportFormat = "json";
    private float pendingLineFraction;
    private boolean restoring, pendingBottom;
    private int layoutGeneration;
    private LinearLayout root, toolbar, footer;
    private ReaderPagingScroll scroll;
    private android.widget.FrameLayout scrollContent;
    private Button previousRead, nextRead;
    private TextView readerTitle, readerSubtitle;
    private ReadestReaderChrome readestChrome;
    /** 历史保留原文锚点而非排版页码；滚屏还需还原首行的裁剪比例和章末位置。 */
    private final class TextJump {
        final int section = chapter, offset = pendingOffset;
        // 仅保存在本次会话中；一处原文替换成多行时，用它区分同一锚点下的各行或各页。
        final int displayOffset;
        final float fraction = pendingLineFraction;
        // 持久进度允许 4dp 的读完容差，但会话历史必须保留真实像素位置；
        // 否则从目录/书签/标注返回时，章尾附近的视口会被吸附到真正末屏。
        final boolean bottom = horizontalPages ? pendingBottom : scroll.getScrollY() > 0
                && scroll.getScrollY() + scroll.getHeight() >= text.getHeight();
        // 尚未滚过上边距时，字符与行内比例都为零，需要额外保留边距内的位移。
        final int scrolledPadding = !horizontalPages && scroll.getScrollY() <= text.getPaddingTop()
                ? scroll.getScrollY() : 0;

        TextJump(int displayOffset) {
            this.displayOffset = displayOffset;
        }

        void restorePadding() {
            if (!horizontalPages && scrolledPadding > 0 && !bottom)
                scroll.scrollTo(0, Math.min(scrolledPadding, text.getPaddingTop()));
        }
    }
    private final ReaderJumpHistory<TextJump> jumpHistory = new ReaderJumpHistory<>(32);
    private ReaderPaging readerPages;
    private boolean horizontalPages;
    private int pageMotion, pageIndex, pageAnchor, enterPageDirection;
    // 保留既有 0–3 偏好值语义；4/5 追加 TaleTin 的覆盖与焚书坑儒效果。
    private static final String[] PAGE_MOTIONS = ReaderPagePainter.NAMES;
    /** 阶段 4 精修： immersive 阅读（向下滚动隐藏工具栏/底栏，停止或上滑恢复），借鉴 baca. 形态。 */
    private boolean immersiveEnabled=false;
    private boolean chromeVisible = true;
    private boolean fullscreen;
    private final Handler chromeHandler = new Handler(Looper.getMainLooper());
    private android.animation.ValueAnimator scrollPageAnimator;
    private TextView text, chapterLabel, progress, searchStatus, cssStatus, themeStatus;
    private VerticalTextView verticalText;
    private LinearLayout searchControls;
    private Button previousMatch,nextMatch;
    private String searchQuery="";
    private boolean searchCaseSensitive,searchFinding,searchTruncated;
    private int searchScope=-1,searchGeneration,searchMode=BookSearch.LITERAL,searchWindow=BookSearch.DEFAULT_NEAR_WINDOW;
    private List<BookSearch.Hit> searchHits=new ArrayList<>();
    private int activeMatch=-1,requestedChapter=-1,requestedStart=-1;
    /** 产生当前 searchHits 的索引身份；索引重建/外部变更后据此清残留命中。 */
    private TextIndexSpec searchSpec;
    private Future<?> searchFuture;
    private static final int REQUEST_SEARCH=430, REQUEST_EDIT=431, REQUEST_EXPORT_NOTES=432, REQUEST_IMPORT_NOTES=433;
    private static final int REQUEST_PICK_FONT=434;
    private static final int SEARCH_LIMIT=10000;
    private static final int RULE_PREVIEW_SAMPLE_CHARS=4000;
    private static final int RULE_PREVIEW_MAX_LINES=400;
    private int rulePreviewGeneration;
    private int indexGeneration; // 编码与规则共用一个结果所有者
    private Future<?> indexFuture;
    private AlertDialog indexDialog;
    private final ExecutorService rulePreviewWorker = Executors.newSingleThreadExecutor();
    private Future<?> rulePreviewFuture;
    private final Handler rulePreviewHandler = new Handler(Looper.getMainLooper());
    private Runnable rulePreviewTask;
    private static final long RULE_PREVIEW_DEBOUNCE_MS = 250L;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("reader", 0);
        id = getIntent().getStringExtra("bookId");
        if (id == null) { finish(); return; }
        replacementRules = new ReaderReplacementRules(this, id, this::refreshProjectedChapter);
        replacementRules.restoreState(state);
        applyBehavior();
        lastExternalRevision = prefs.getString(org.openleaf.reader.core.PositionSync.revisionKey(id), null);
        annotations = new AnnotationStore(this);
        style = ReaderStyle.get(this);
        fonts = new ReaderFonts(this);
        statsStore = new ReadingStatsStore(this);
        onlineChapters = new OnlineChapterStore(this);
        onlineFetcher = new OnlineChapterFetcher(this);
        volumeKeysEnabled = prefs.getBoolean("volumeKeys", false);
        pageMotion = Math.max(0, Math.min(PAGE_MOTIONS.length - 1, prefs.getInt("readerPageMotion", 1)));
        int storedFont = prefs.getInt(TypographyIntent.KEY_FONT_SIZE, -1);
        boolean freshInstall = storedFont < 0 && prefs.getInt(TypographyIntent.KEY_SCHEMA, 0) == 0;
        TypographyIntent loadedTypography = TypographyIntent.load(new PrefsIntStore(prefs, prefs.edit()));
        autoTurnIndex = loadedTypography.autoTurnIndex();
        ReadingAnchor anchor = ReadingAnchor.parse(prefs.getString("anchor_" + id, null));
        chapter = prefs.getInt("chapter_" + id, 0);
        pendingOffset = prefs.getInt("offset_" + id, 0);
        pendingBottom = prefs.getBoolean("bottom_" + id, false);
        pendingLineFraction = prefs.getFloat("lineFraction_" + id, 0);
        // 无障碍：无显式字号设置时按系统字体缩放定初始值（系统大字体用户得到更大字号）
        float systemScale = getResources().getConfiguration().fontScale;
        int defaultFont = Math.max(14, Math.min(32, Math.round(20 * systemScale)));
        fontSize = freshInstall ? defaultFont : loadedTypography.fontSize();
        if (freshInstall) {
            loadedTypography.set(TypographyIntent.FONT, defaultFont);
            loadedTypography.writeTo(new PrefsIntStore(prefs, prefs.edit()));
        }
        style.lineSpacing = loadedTypography.lineIndex();
        style.paraSpacing = loadedTypography.paraIndex();
        style.letterSpacing = loadedTypography.letterIndex();
        style.sideMargin = loadedTypography.marginIndex();
        style.align = loadedTypography.align();
        style.indent = loadedTypography.get(TypographyIntent.INDENT_FIELD);
        style.convert = loadedTypography.convert();
        style.vertical = loadedTypography.vertical();
        style.stylePreset = loadedTypography.preset();
        // 深色跟随：默认关，未开启时与既有 clamp 语义逐字节一致（T02 只做判定接入）
        theme = ThemeResolver.resolve(prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false),
                getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK,
                prefs.getInt("theme", 0));
        // 关键初始化：字段默认 0 不是任何合法色值。若不在 build() 前写入当前调色板，
        // onResume→recomputeTheme 会把「未变化」误判为「已变化」，在 text 尚未创建时调 colors()。
        einkMode = prefs.getBoolean(EinkMode.KEY, false);
        ReaderBrightness.apply(this);
        int[] themePalette = ThemePalette.resolve(theme,
                prefs.getInt(KEY_CUSTOM_BG, 0), prefs.getInt(KEY_CUSTOM_INK, 0));
        int[] initialPalette = EinkMode.resolve(einkMode, themePalette[0], themePalette[1]);
        paperColor = initialPalette[0];
        inkColor = initialPalette[1];
        dimIndex = Math.max(0, Math.min(DIM_LEVELS.length - 1, prefs.getInt("dimLevel", 0)));
        prefetchWifiOnly = prefs.getBoolean("prefetchWifiOnly", true);
        immersiveEnabled = prefs.getBoolean("immersive", false);
        if (state != null) {
            chapter = state.getInt("chapter", chapter);
            pendingOffset = state.getInt("offset", pendingOffset);
            pendingBottom = state.getBoolean("bottom", pendingBottom);
            pendingLineFraction = state.getFloat("lineFraction", pendingLineFraction);
            searchQuery=state.getString("searchQuery","");searchCaseSensitive=state.getBoolean("searchCaseSensitive",false);
            searchScope=state.getInt("searchScope",-1);searchMode=state.getInt("searchMode",BookSearch.LITERAL);
            searchWindow=state.getInt("searchWindow",BookSearch.DEFAULT_NEAR_WINDOW);
            requestedChapter=state.getInt("matchChapter",chapter);requestedStart=state.getInt("matchStart",pendingOffset);
            ReadingAnchor fromState=ReadingAnchor.parse(state.getString("anchor",null));
            if(fromState!=null)anchor=fromState;
        }
        final ReadingAnchor savedAnchor=anchor;
        root = Ui.column(this);
        // v4 I2b：页面 chrome 底色走方向令牌；正文纸色由 ThemePalette 独立决定，二者正交。
        Ui.mount(this, root, Ui.color(this, UiTokens.Role.BACKGROUND));
        Ui.stableReaderInsets(this, root);
        TextView loading = Ui.text(this, "正在整理书页…", 18, Ui.color(this, UiTokens.Role.PRIMARY));
        Ui.pad(loading, 28);
        root.addView(loading);
        worker.execute(() -> {
            try {
                BookStore store = new BookStore(this);
                BookStore.Book record = store.find(id);
                currentRecord=record;
                // 在线书：检测绑定并加载章节清单（正文从 chapter_cache 按需读取）
                final OnlineBookStore.OnlineBook binding = new OnlineBookStore(this).findByBookId(id);
                if (binding != null) {
                    onlineBook = true;
                    onlineBinding = binding;
                    onlineEntries = onlineChapters.chapters(binding.remoteMeta);
                }
                final android.net.Uri sourceAtOpen = store.sourceUri(record);
                final String sourceShaAtOpen = sourceAtOpen == null ? null : store.storedHash(id);
                try (BookAccess access = store.open(record)) {
                java.io.File file = access.file;
                // P1-3：按书读取编码覆盖（默认 AUTO→null，走 0.27.0 原自动检测）
                ChapterRule appliedRule = currentRule();
                String stableIdentity = sourceShaAtOpen != null
                        ? (id + ":" + sourceShaAtOpen)
                        : (id + ":" + file.length() + ":" + file.lastModified());
                LazyChapterBook parsed = LazyChapterBook.openCached(
                        file, record.format, getCacheDir(), appliedRule, currentEncodingOverride(file),
                        TextChapterIndexer.DEFAULT_RULE_MATCH_BUDGET_MS, stableIdentity);
                int migrationAnchor = -1;
                if (savedAnchor == null && state == null && parsed.size() > 0
                        && parsed.meta(0).sourceStart >= 0
                        && prefs.contains("chapter_" + id) && prefs.getInt("text_layout_version_" + id, 0) == 0) {
                    // Only upgrades need the old partition, and only once per book.
                    try {
                        List<BookParser.Chapter> old = BookParser.parseLegacyText(file).chapters;
                        BookParser.Chapter previous = old.get(Math.max(0, Math.min(chapter, old.size() - 1)));
                        migrationAnchor = previous.sourceStart + Math.max(0, Math.min(pendingOffset, previous.text.length()));
                    } catch (java.io.IOException ignored) { /* Leave existing positions intact if the old partition cannot be reconstructed. */ }
                    // 无论迁移成功与否都立即落标记，避免每次打开大书都整本重解析（加载卡在“正在整理书页…”）。
                    prefs.edit().putInt("text_layout_version_" + id, 1).apply();
                }
                final int legacyAnchor = migrationAnchor;
                runOnUiThread(() -> {
                    if (isDestroyed()) { parsed.close(); return; }
                    book = parsed;
                    displayedSource = sourceAtOpen;
                    displayedSourceSha = sourceShaAtOpen;
                    resetProgressModel();
                    chapter = Math.max(0, Math.min(chapter, book.size() - 1));
                    if (savedAnchor != null) {
                        applyReadingAnchor(savedAnchor);
                    } else if (legacyAnchor >= 0) {
                        int found = 0;
                        for (int i = 1; i < book.size() && book.meta(i).sourceStart <= legacyAnchor; i++) found = i;
                        LazyChapterBook.Section newPart = book.meta(found);
                        int mapped = Math.max(0, Math.min(legacyAnchor - newPart.sourceStart, newPart.charCount));
                        if (found != chapter || mapped != pendingOffset) { pendingBottom = false; pendingLineFraction = 0; }
                        chapter = found; pendingOffset = mapped;
                    }
                    int targetSpine = state == null ? getIntent().getIntExtra("epubTargetSpine", -1) : -1;
                    if (targetSpine >= 0 && book.meta(chapter).spineIndex != targetSpine) {
                        int matchingChapter = -1;
                        for (int i = 0; i < book.size(); i++) {
                            if (book.meta(i).spineIndex == targetSpine) { matchingChapter = i; break; }
                        }
                        if (matchingChapter < 0) {
                            Toast.makeText(this, "此 EPUB 章节没有可定位的纯文字内容", Toast.LENGTH_LONG).show();
                            finish();
                            return;
                        }
                        chapter = matchingChapter; pendingOffset = 0; pendingLineFraction = 0; pendingBottom = false;
                    }
                    int startChapter = state == null ? getIntent().getIntExtra("startChapter", -1) : -1;
                    if (startChapter >= 0) {
                        chapter = Math.max(0, Math.min(startChapter, book.size() - 1));
                        pendingOffset = 0; pendingBottom = false; pendingLineFraction = 0;
                    }
                    build();
                    showChapter(pendingOffset, pendingBottom, pendingLineFraction);
                    if (readerResumed) startReadingWindow(android.os.SystemClock.elapsedRealtime());
                    startAutoTurn();
                    if (onlineBook && onlineBinding != null) {
                        final OnlineBookStore.OnlineBook checkBinding = onlineBinding;
                        worker.execute(() -> {
                            final SourceUpdateChecker.CheckResult res = new SourceUpdateChecker(this).check(checkBinding);
                            runOnUiThread(() -> {
                                if (!isDestroyed()) {
                                    sourceCheck = res;
                                    promptSourceUpdateIfNeeded();
                                }
                            });
                        });
                    }
                    if (isTextFormat()) warnUnavailableRule(appliedRule);
                    if (getIntent().getBooleanExtra("startBookSearch", false)) {
                        getIntent().removeExtra("startBookSearch");
                        launchSearch();
                    } else if (!searchQuery.isEmpty()) computeSearch(false);
                });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) new AlertDialog.Builder(this)
                            .setTitle("无法阅读这本书").setMessage(e.getMessage())
                            .setNeutralButton("书籍详情", (d, w) -> { startActivity(new Intent(this, BookDetailActivity.class).putExtra("bookId", id)); finish(); })
                            .setPositiveButton("返回书架", (d, w) -> finish())
                            .setOnCancelListener(d -> finish()).show();
                });
            }
        });
    }

    /** 在线书：书源规则失配时提示用户到书源页重新解析（不阻塞阅读）。 */
    private void promptSourceUpdateIfNeeded() {
        if (!onlineBook || sourceCheck == null || !sourceCheck.needsUpdate() || isDestroyed()) return;
        String detail = SourceUpdateChecker.describe(sourceCheck);
        String message = "《" + (currentRecord == null ? "" : currentRecord.title) + "》" + detail
                + "。已缓存的章节仍可离线阅读；如需按新规则抓取后续章节，请到书源页更新后重新加入书架。";
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("书源规则已变化")
                .setMessage(message)
                .setNeutralButton("稍后", null);
        if (sourceCheck.status == SourceUpdateChecker.Status.RULE_CHANGED) {
            // 一键重新解析：用当前书源重抓目录，保留 bookId/进度/缓存
            builder.setPositiveButton("重新解析", (d, w) -> {
                final String bookId = id;
                final OnlineBookReparser reparser = new OnlineBookReparser(this);
                worker.execute(() -> {
                    final OnlineBookReparser.Result result = reparser.reparse(bookId);
                    runOnUiThread(() -> {
                        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show();
                        if (result.success) recreate(); // 重新加载骨架与章节清单
                    });
                });
            });
            builder.setNegativeButton("书源页", (d, w) ->
                    startActivity(new Intent(this, LegadoActivity.class)));
        }
        builder.show();
    }

    /** 顶栏功能图标：48dp 触摸区、SECONDARY 色，返回键与功能图标视觉等重、不构成第二焦点。 */
    private Button chromeIconButton(String glyph, float glyphSp, Runnable onClick, String desc) {
        Button button = Ui.iconButton(this, glyph, onClick, desc);
        button.setTextSize(glyphSp);
        button.setTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        return button;
    }

    /** 底栏操作项：图标在上、小字标签在下；主操作（目录 / 排版）用 ACCENT 强调，其余 SECONDARY。 */
    private LinearLayout footerAction(String glyph, String label, boolean emphasized, Runnable onClick, String desc) {
        LinearLayout action = Ui.iconAction(this, glyph, label, false, onClick, desc);
        if (emphasized) {
            int accent = Ui.color(this, UiTokens.Role.ACCENT);
            TextView icon = (TextView) action.getChildAt(0);
            TextView caption = (TextView) action.getChildAt(1);
            icon.setTextColor(accent);
            caption.setTextColor(accent);
            caption.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return action;
    }

    private void build() {
        root.removeAllViews();
        // The text viewport is measured once. Chrome overlays it instead of repaginating it.
        android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout readingColumn = Ui.column(this);
        stage.addView(readingColumn, new android.widget.FrameLayout.LayoutParams(-1, -1));
        topChrome = Ui.column(this);
        bottomChrome = Ui.column(this);
        readestChrome = new ReadestReaderChrome(this, createReadestChromeHost());
        toolbar = Ui.row(this);
        toolbar.addView(readestChrome.buildTopBar(), new LinearLayout.LayoutParams(-1, -2));
        // 保留隐藏的 title/subtitle 引用以兼容旧颜色/状态同步代码
        readerTitle = Ui.text(this, getIntent().getStringExtra("title"), 17, Ui.color(this, UiTokens.Role.PRIMARY));
        readerSubtitle = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        topChrome.addView(toolbar);
        chapterLabel = Ui.text(this, "", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        chapterLabel.setSingleLine(true);
        chapterLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chapterLabel.setTextSize(11);
        chapterLabel.setGravity(android.view.Gravity.CENTER_VERTICAL);
        chapterLabel.setPadding(Ui.dp(this, 24), 0, Ui.dp(this, 24), 0);
        if (android.os.Build.VERSION.SDK_INT >= 28) chapterLabel.setAccessibilityHeading(true);
        readingColumn.addView(chapterLabel, new LinearLayout.LayoutParams(-1, Ui.dp(this, 28)));
        searchControls=Ui.column(this);Ui.pad(searchControls,4);
        searchStatus=Ui.text(this,"",12,Ui.color(this, UiTokens.Role.SECONDARY));searchStatus.setMaxLines(2);searchControls.addView(searchStatus);
        LinearLayout matchActions=Ui.row(this);
        previousMatch=Ui.secondaryToken(this,"上一个",()->moveMatch(-1),"上一个搜索结果");matchActions.addView(previousMatch,Ui.weight());
        nextMatch=Ui.secondaryToken(this,"下一个",()->moveMatch(1),"下一个搜索结果");matchActions.addView(nextMatch,Ui.weight());
        matchActions.addView(Ui.secondaryToken(this,"结果列表",this::openSearch,"查看搜索结果列表"),Ui.weight());
        matchActions.addView(Ui.secondaryToken(this,"清除",this::clearSearch,"清除搜索结果"),Ui.weight());searchControls.addView(matchActions);
        searchControls.setVisibility(View.GONE);topChrome.addView(searchControls);
        horizontalPages = usesPagedLayout();
        pageIndex = pageAnchor = enterPageDirection = 0;
        readerPages = null;
        readerSelectionActive = false;
        scroll = new ReaderPagingScroll(this, this::turnPage, new ReaderPagingScroll.Taps() {
            @Override public void tap(float xFraction, float yFraction) { onReaderTap(xFraction, yFraction); }
            @Override public void edge(int direction) { scrollPage(direction); }
            @Override public boolean adjusts(boolean left) {
                return behavior(left ? ReaderBehavior.Option.EDGE_BRIGHTNESS : ReaderBehavior.Option.EDGE_FONT_SIZE);
            }
            @Override public void adjust(boolean left, float amount, boolean finish) {
                adjustReaderEdge(left, amount, finish);
            }
        });
        scroll.setFillViewport(true);
        scroll.setPaged(horizontalPages);
        scroll.setVerticalScrollBarEnabled(!horizontalPages);
        // The book anchor is restored explicitly; do not mix it with view hierarchy state.
        scroll.setSaveEnabled(false);
        text = new VerticalTextView(this) {
            private long pressStarted = -1;
            private float pressX, pressY;
            private int pressStart, pressEnd;

            @Override public boolean onTouchEvent(android.view.MotionEvent event) {
                int action = event.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    pressStarted = event.getEventTime();
                    pressX = event.getX();
                    pressY = event.getY();
                    pressStart = getSelectionStart();
                    pressEnd = getSelectionEnd();
                } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                    int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (Math.hypot(event.getX() - pressX, event.getY() - pressY) > slop) pressStarted = -1;
                } else if (action == android.view.MotionEvent.ACTION_POINTER_DOWN) {
                    pressStarted = -1;
                }
                boolean handled = super.onTouchEvent(event);
                if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                    long started = pressStarted;
                    pressStarted = -1;
                    int start = getSelectionStart(), end = getSelectionEnd();
                    if (started >= 0 && event.getEventTime() - started >= android.view.ViewConfiguration.getLongPressTimeout()
                            && start >= 0 && end > start && (start != pressStart || end != pressEnd)
                            && !readerSelectionActive) {
                        CharSequence selectedText = getText();
                        post(() -> {
                            if (pressStarted < 0 && getText() == selectedText && getSelectionStart() == start
                                    && getSelectionEnd() == end) openSelectionFallback(this);
                        });
                    }
                }
                return handled;
            }
        };
        verticalText = (VerticalTextView) text;
        text.setFontFeatureSettings("kern");
        text.setTextSize(fontSize);
        text.setTextColor(ThemePalette.presetInk(theme)); // colors() 会再套自定义字色
        text.setSaveEnabled(false);
        text.setTextIsSelectable(true);
        text.setCustomSelectionActionModeCallback(new android.view.ActionMode.Callback() {
            public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                readerSelectionActive = true;
                if (readestChrome != null) readestChrome.syncDynamicState();
                scroll.setSelectionActive(true);
                menu.add(0, 1, 0, "高亮");
                menu.add(0, 4, 1, "划线");
                menu.add(0, 2, 2, "写批注");
                menu.add(0, 5, 3, "翻译");
                menu.add(0, 3, 4, "朗读选中"); // 候选 A：选中文本直达系统 TTS
                return true;
            }
            public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) { return false; }
            public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) {
                if (item.getItemId() == 1) { addHighlightFromSelection(false, AnnotationStore.STYLE_HIGHLIGHT); mode.finish(); return true; }
                if (item.getItemId() == 4) { addHighlightFromSelection(false, AnnotationStore.STYLE_UNDERLINE); mode.finish(); return true; }
                if (item.getItemId() == 2) { addHighlightFromSelection(true, null); mode.finish(); return true; }
                if (item.getItemId() == 5) {
                    int start = text.getSelectionStart(), end = text.getSelectionEnd();
                    if (end > start) {
                        String selected = text.getText().subSequence(start, end).toString();
                        translateSelection(selected);
                    }
                    mode.finish();
                    return true;
                }
                if (item.getItemId() == 3) {
                    int start = text.getSelectionStart(), end = text.getSelectionEnd();
                    if (end > start) {
                        String selected = text.getText().subSequence(start, end).toString();
                        startActivity(new Intent(ReaderActivity.this, TtsActivity.class)
                                .putExtra(TtsActivity.EXTRA_SPEAK_TEXT, selected));
                    }
                    mode.finish();
                    return true;
                }
                return false;
            }
            public void onDestroyActionMode(android.view.ActionMode mode) {
                readerSelectionActive = false;
                if (readestChrome != null) readestChrome.syncDynamicState();
                scroll.setSelectionActive(false);
                if (verticalText != null) verticalText.clearVerticalSelectionAnchor();
            }
        });
        applyTextStyle();
        scrollContent = new android.widget.FrameLayout(this);
        scrollContent.addView(text, new android.widget.FrameLayout.LayoutParams(-1, -2));
        scroll.setBody(text);
        scroll.addView(scrollContent, new ScrollView.LayoutParams(-1, -2));
        scroll.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (verticalText != null) verticalText.setVerticalViewportHeight(scroll.getHeight());
            if (view != scroll || !horizontalPages || (r - l == or - ol && b - t == ob - ot)) return;
            syncPageScrollRange();
            if (!restoring && readerPages != null) {
                restoring = true;
                restore(pendingOffset, pendingBottom, pendingLineFraction);
            }
        });
        readingColumn.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        miniStatus = Ui.text(this, "", 10, Ui.color(this, UiTokens.Role.SECONDARY));
        miniStatus.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.CENTER_HORIZONTAL);
        miniStatus.setIncludeFontPadding(true);
        miniStatus.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
        miniStatus.setTextSize(11);
        miniStatus.setSingleLine(true);
        miniStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        miniStatus.setVisibility(View.INVISIBLE);
        readingColumn.addView(miniStatus, new LinearLayout.LayoutParams(-1, Ui.dp(this, 32)));
        // Readest 风格底栏：五枚极简单色图标（目录 / 亮度主题 / 进度 / 排版 / 听书）+ 锚定内联浮层面板。
        footer = Ui.column(this);
        footer.addView(readestChrome.buildBottomChrome(), new LinearLayout.LayoutParams(-1, -2));
        // 保留既有翻页自动化 ID 与隐藏进度字段，避免影响旧逻辑与测试
        previousRead = chromeIconButton("‹", 18f, () -> turnFromFooter(-1), "上一章");
        previousRead.setId(R.id.readerPrevPage);
        previousRead.setVisibility(View.GONE);
        nextRead = chromeIconButton("›", 18f, () -> turnFromFooter(1), "下一章");
        nextRead.setId(R.id.readerNextPage);
        nextRead.setVisibility(View.GONE);
        progress = Ui.text(this, "", 11, Ui.color(this, UiTokens.Role.SECONDARY));
        progress.setVisibility(View.GONE);
        footer.addView(previousRead);
        footer.addView(nextRead);
        footer.addView(progress);
        refreshPageControls();
        bottomChrome.addView(footer);
        cssStatus = Ui.text(this, "", 11, Ui.color(this, UiTokens.Role.SECONDARY));
        cssStatus.setGravity(android.view.Gravity.CENTER);
        cssStatus.setVisibility(View.GONE); // v2.1 页脚降噪：默认隐藏，仅非默认/异常态显示
        bottomChrome.addView(cssStatus);
        themeStatus = Ui.text(this, "", 11, Ui.color(this, UiTokens.Role.SECONDARY));
        themeStatus.setGravity(android.view.Gravity.CENTER);
        themeStatus.setVisibility(View.GONE);
        bottomChrome.addView(themeStatus);
        stage.addView(topChrome, new android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.TOP));
        stage.addView(bottomChrome, new android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (restoring || horizontalPages) return;
            if (immersiveEnabled && !fullscreen && !readestChrome.isPanelOpen()) {
                if (y > oy + 6 && y > Ui.dp(this, 160)) setChromeVisible(false);
                else if (y < oy - 6) setChromeVisible(true);
            }
            savePosition(true);
            noteInteraction();
        });
        scroll.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) noteInteraction();
            return false;
        });
        colors();
    }

    private void colors() {
        // onResume 可能早于 worker 的 build()：UI 未就绪时直接返回，
        // build() 末尾会再调一次 colors()，不会丢失配色。
        if (root == null || text == null || chapterLabel == null || progress == null
                || toolbar == null || footer == null) return;
        // 0.30.0 #2：自定义色优先，未设置时逐字回退 0.29.0 三套预设。
        int[] palette = ThemePalette.resolve(theme,
                prefs.getInt(KEY_CUSTOM_BG, 0), prefs.getInt(KEY_CUSTOM_INK, 0));
        palette = EinkMode.resolve(einkMode, palette[0], palette[1]);
        int paper = palette[0];
        int ink = palette[1];
        paperColor = paper;
        inkColor = ink;
        root.setBackgroundColor(paper);
        text.setTextColor(ink);
        // 系统栏、外层背景与阅读控件使用同一套明暗令牌，正文仍保留独立纸色。
        boolean darkPaper = (Color.red(paper) * 299 + Color.green(paper) * 587 + Color.blue(paper) * 114) / 1000 < 128;
        int chromeBarBg = ReadestReaderChrome.chromeColor(darkPaper, einkMode, UiTokens.Role.SURFACE);
        int chromeInk = ReadestReaderChrome.chromeColor(darkPaper, einkMode, UiTokens.Role.PRIMARY);
        int chromeMuted = ReadestReaderChrome.chromeColor(darkPaper, einkMode, UiTokens.Role.SECONDARY);
        toolbar.setBackgroundColor(chromeBarBg);
        footer.setBackgroundColor(Color.TRANSPARENT);
        if (readestChrome != null) readestChrome.applyTheme(darkPaper, einkMode);
        chapterLabel.setBackgroundColor(paper);
        miniStatus.setBackgroundColor(paper);
        miniStatus.setTextColor(Color.argb(160, Color.red(ink), Color.green(ink), Color.blue(ink)));
        chapterLabel.setTextColor(Color.argb(160, Color.red(ink), Color.green(ink), Color.blue(ink)));
        if (readerTitle != null) readerTitle.setTextColor(chromeInk);
        if (readerSubtitle != null) readerSubtitle.setTextColor(chromeMuted);
        progress.setTextColor(chromeMuted);
        progress.setBackgroundColor(Color.TRANSPARENT);
        if (searchStatus != null) searchStatus.setTextColor(ink);
        SystemBars.apply(this, chromeBarBg); // 阶段 3-B 收尾：API30+ 用 WindowInsetsController 控制图标
        if (fullscreen) applyImmersiveSystemBars(true);
        updateStatusVisibility(); // v2.1 页脚降噪：随配色刷新同步两行调试状态的可见性
    }



    /** 先保存屏幕上真正可见的来源；目标完成排版后才移动历史栈。 */
    private void jumpToPosition(int target, int offset, boolean bottom, int page, Move move) {
        if (book == null || restoring || readerSelectionActive) return;
        TextJump entry = jumpHistory.target(move);
        if (move != Move.NEW && entry == null) return;
        float fraction = 0;
        if (entry != null) {
            target = entry.section;
            offset = entry.offset;
            bottom = entry.bottom;
            fraction = entry.fraction;
        }
        if (target < 0 || target >= book.size()) return;
        stopScrollPage();
        int displayOffset = savePosition(false);
        TextJump source = new TextJump(displayOffset);
        int origin = horizontalPages ? pageIndex : scroll.getScrollY();
        // 重新跳到相同的实际页面时不触发排版，也不破坏前进记录。
        if (entry == null && target == chapter && projection != null && text.getLayout() != null) {
            if (horizontalPages && readerPages != null) {
                int pos = projection.displayOffset(offset);
                int destination = page >= 0 ? page : bottom ? readerPages.count() - 1
                        : verticalReadingEnabled() ? verticalText.verticalPageForOffset(pos)
                        : readerPages.pageForLine(text.getLayout().getLineForOffset(pos));
                if (destination == pageIndex) return;
            } else if (bottom ? !scroll.canScrollVertically(1) : offset == 0 && origin == 0) return;
        }
        noteInteraction();
        chapter = target;
        showChapter(Math.max(0, offset), bottom, fraction, page, entry, () -> {
            int current = horizontalPages ? pageIndex : scroll.getScrollY();
            jumpHistory.commit(move, source, source.section != chapter || origin != current);
        });
        if (projection == null) {
            // 读章失败已提示，立即用源锚点恢复；新一轮排版令失败目标的回调失效。
            chapter = source.section;
            showChapter(source.offset, source.bottom, source.fraction, -1, source, null);
        }
    }

    // 记录 ID 对应的原文锚点不可编辑。只缓存本次目录中需要辨别旧格式的书签，避免反复读取摘录。
    private final Map<String, ReaderRecordTarget> bookmarkTargets = new java.util.HashMap<>();

    /** 只投影本地 TXT/MD；在线章节的占位长度和图文 CFI 都不是连续的文本坐标。 */
    private AnnotationStore.Record recordInDirectory(AnnotationStore.Record record) {
        AnnotationStore.Anchor a = record.anchor;
        if (book == null || !supportsPaging() || a.hasEpubCfi()) return record;
        ReaderRecordTarget target;
        if (AnnotationStore.TYPE_BOOKMARK.equals(record.type) && a.start > 0 && a.sourceStart >= 0
                && a.sourceStart != SourceOffset.of(book, a.chapter, a.start)) {
            target = bookmarkTargets.computeIfAbsent(record.id, ignored ->
                    ReaderRecordTarget.bookmark(book, a.chapter, a.start, a.sourceStart, a.quote));
        } else {
            target = ReaderRecordTarget.resolve(book, a.chapter, a.start, a.sourceStart);
        }
        if (!target.isValid() || (target.chapter == a.chapter && target.offset == a.start)) return record;
        // 视图中的章号、章内位置和作品偏移须指向同一字符。旧快捷书签的章首偏移
        // 只在读取原记录时解释一次；数据库和导出仍保留原始锚点。
        long length = Math.max(0L, (long) a.end - a.start);
        int end = (int) Math.min(book.meta(target.chapter).charCount, target.offset + length);
        AnnotationStore.Anchor mapped = new AnnotationStore.Anchor(target.chapter, target.offset, end,
                a.spineIndex, annotationSourceOffset(target.chapter, target.offset), a.quote);
        return new AnnotationStore.Record(record.id, record.type, record.color, record.note, record.style,
                record.createdAt, record.updatedAt, mapped);
    }

    /** 目录抽屉、记录管理和正文高亮使用同一套当前章坐标，先换算再排序、筛选。 */
    private List<AnnotationStore.Record> readingRecords(int sort, int color) {
        List<AnnotationStore.Record> records = annotations.list(id, sort, color);
        if (supportsPaging()) {
            records.replaceAll(this::recordInDirectory);
            if (sort == AnnotationStore.SORT_CHAPTER) {
                records.sort(java.util.Comparator.comparingInt((AnnotationStore.Record r) -> r.anchor.chapter)
                        .thenComparingInt(r -> r.anchor.start));
            }
        }
        return records;
    }

    /** 使用列表已换算的落点。若打开列表后重建了目录，旧章号不能再用于当前正文。 */
    private void jumpToRecord(AnnotationStore.Record record, LazyChapterBook directory) {
        if (record == null || record.anchor == null || book == null) return;
        int targetChapter = record.anchor.chapter;
        int targetOffset = record.anchor.start;
        // 无法投影的旧记录仍留在列表中供查看、编辑或删除，点击时不能把它交给排版层截到章末。
        // 在线章节索引可能只有占位长度，只有本地文字书能在加载前核对原文上界。
        if (directory != book || targetChapter < 0 || targetChapter >= book.size() || targetOffset < 0
                || (supportsPaging() && !ReaderRecordTarget.containsOffset(book, targetChapter, targetOffset))) {
            Toast.makeText(this, "这条书签或标注的位置已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        // 多行替换可能让同一原文锚点跨页。重选当前锚点不能退回首行、切断前进分支。
        if (targetChapter == chapter && projection != null && targetOffset == pendingOffset) return;
        // 同一显示行内的其他字符也不应改变裁剪量。分页的同页判断交给 jumpToPosition。
        if (!horizontalPages && targetChapter == chapter && projection != null && text.getLayout() != null) {
            Layout layout = text.getLayout();
            int top = Math.max(0, scroll.getScrollY() - text.getPaddingTop());
            if (layout.getLineForVertical(top) == layout.getLineForOffset(projection.displayOffset(targetOffset)))
                return;
        }
        jumpToPosition(targetChapter, targetOffset, false, -1, Move.NEW);
    }

    /** 标注和书签统一保存作品级 UTF-16 偏移，目录重建后仍能解析到原文。 */
    private int annotationSourceOffset(int chapter, int offset) {
        if (!supportsPaging()) return -1;
        long source = SourceOffset.of(book, chapter, offset);
        return source < 0 || source > Integer.MAX_VALUE ? -1 : (int) source;
    }

    private ReaderNavigationState progressNavigationState() {
        boolean ready = book != null && text != null && scroll != null && (!horizontalPages || readerPages != null);
        boolean busy = restoring || readerSelectionActive;
        return ReaderNavigationState.of(ready, busy, chapter, book == null ? 0 : book.size(),
                horizontalPages && readerPages != null ? pageIndex : -1,
                horizontalPages && readerPages != null ? readerPages.count() : 0,
                scroll != null && scroll.canScrollVertically(-1), scroll != null && scroll.canScrollVertically(1),
                jumpHistory.backCount() > 0, jumpHistory.forwardCount() > 0);
    }

    private void toggleQuickBookmark() {
        if (book == null || annotations == null) return;
        int at = Math.max(0, pendingOffset);
        String quote = chapterName(chapter);
        if (projectedSource != null && !projectedSource.isEmpty()) {
            int s = Math.max(0, Math.min(at, projectedSource.length()));
            int e = Math.min(projectedSource.length(), s + 60);
            String snippet = projectedSource.substring(s, e).replace('\n', ' ').trim();
            if (!snippet.isEmpty()) quote = snippet;
        }
        LazyChapterBook.Section sec = book.meta(chapter);
        AnnotationStore.Anchor anchor = new AnnotationStore.Anchor(
                chapter, at, at + 1, sec.spineIndex, annotationSourceOffset(chapter, at), quote);
        boolean saved = annotations.insert(id, anchor, AnnotationStore.TYPE_BOOKMARK,
                0xFFFFB347, "", AnnotationStore.STYLE_HIGHLIGHT) != null;
        Toast.makeText(this, saved ? "已添加书签" : "当前位置已有书签", Toast.LENGTH_SHORT).show();
        if (readestChrome != null) readestChrome.refreshBookmarkIcon();
    }

    private ReadestReaderChrome.Host createReadestChromeHost() {
        return new ReadestReaderChrome.Host() {
            @Override public void onToggleBookmark() { toggleQuickBookmark(); }
            @Override public boolean isCurrentChapterBookmarked() {
                if (annotations == null || id == null) return false;
                for (AnnotationStore.Record r : annotations.list(id, AnnotationStore.SORT_TIME, -1)) {
                    if (AnnotationStore.isBookmark(r) && recordInDirectory(r).anchor.chapter == chapter) {
                        return true;
                    }
                }
                return false;
            }
            @Override public void onOpenTranslateOrAi() {
                if (supportsPaging()) openChapterTools();
                else openAiPanel();
            }
            @Override public void onOpenAnnotations() {
                if (text != null && text.hasSelection()) addHighlightFromSelection(true);
                else showReadingRecords();
            }
            @Override public void onOpenSearch() { openSearch(); }
            @Override public void onOpenMoreMenu(View anchor) { lastOptionsTrigger = anchor; openMoreMenu(); }
            @Override public void onCloseReader() { finish(); }
            @Override public void onOpenBookDetail() {
                startActivity(new Intent(ReaderActivity.this, BookDetailActivity.class).putExtra("bookId", id));
            }
            @Override public void onOpenTocSheet() { contents(); }
            @Override public void onOpenSpeech() { openSpeechControls(); }

            @Override public ReaderNavigationState navigationState() { return progressNavigationState(); }
            @Override public boolean hasProgressIndex() {
                // 在线骨架只有占位文本，权重不能当作实际字节数。
                return !onlineBook && progressModel != null && progressModel.canSeek();
            }
            @Override public String getProgressPillLabel() {
                if (book == null || restoring) return "正在定位…";
                String scope = book.size() == 1 ? getString(R.string.reader_progress_single)
                        : getString(R.string.reader_progress_chapter, chapter + 1, book.size());
                if (onlineBook) return scope + " · 按章节跳转";
                if (horizontalPages && readerPages != null) {
                    return getString(R.string.reader_progress_pages, scope, pageIndex + 1, readerPages.count());
                }
                return scope + " · " + globalPageLabel();
            }
            @Override public int getProgressPercent() { return statusPercent; }
            @Override public String getProgressChapterTitle(int index) { return chapterName(index); }
            @Override public String getProgressPreviewForPercent(int percent) {
                if (!hasProgressIndex()) return "按章节跳转";
                int target = progressModel.fromPercent(percent)[0];
                return getString(R.string.reader_jump_percent, percent, target + 1);
            }
            @Override public String getProgressHistoryLabel() {
                return getString(R.string.reader_jump_history, jumpHistory.backCount(), jumpHistory.forwardCount());
            }
            @Override public void onSeekProgressPercent(int percent, boolean finished) {
                if (!finished || !hasProgressIndex() || !navigationState().canSeek()) return;
                int[] target = progressModel.fromPercent(percent);
                jumpToPosition(target[0], target[1], percent >= 100, -1, Move.NEW);
            }
            @Override public void onSeekChapterPage(int index, int page) {
                if (navigationState().canSeek() && (page < 0 || horizontalPages))
                    jumpToPosition(index, 0, false, page, Move.NEW);
            }
            @Override public void onPrevChapter() {
                if (navigationState().canPreviousChapter()) onSeekChapterPage(chapter - 1, -1);
            }
            @Override public void onPrevPage() {
                if (!navigationState().canPreviousPage()) return;
                if (horizontalPages) turnPage(-1);
                else scrollPage(-1);
            }
            @Override public void onNextPage() {
                if (!navigationState().canNextPage()) return;
                if (horizontalPages) turnPage(1);
                else scrollPage(1);
            }
            @Override public void onNextChapter() {
                if (navigationState().canNextChapter()) onSeekChapterPage(chapter + 1, -1);
            }
            @Override public void onJumpBack() {
                if (navigationState().canJumpBack()) jumpToPosition(chapter, 0, false, -1, Move.BACK);
            }
            @Override public void onJumpForward() {
                if (navigationState().canJumpForward()) jumpToPosition(chapter, 0, false, -1, Move.FORWARD);
            }

            @Override public int getFontSizeSp() { return fontSize; }
            @Override public void onSetFontSizeSp(int sp) {
                int clamped = Math.max(TypographyIntent.FONT_MIN, Math.min(TypographyIntent.FONT_MAX, sp));
                if (clamped == fontSize) return;
                adjustMoreFont(clamped - fontSize, readestChrome::syncDynamicState);
            }
            @Override public boolean canOverrideSpacing() { return true; }
            @Override public int maxMarginLevel() { return ReaderStyle.Visual.LEFT.max; }
            @Override public int getMarginLevel() {
                // 与正文的对称留白规则一致，宽屏额外居中部分不写回偏好。
                return Math.max(style.value(ReaderStyle.Visual.LEFT, fontSize),
                        style.value(ReaderStyle.Visual.RIGHT, fontSize));
            }
            @Override public void onSetMarginLevel(int dp) {
                int clamped = ReaderStyle.Visual.LEFT.clamp(dp);
                if (clamped == getMarginLevel()) return;
                changeQuickLayout(() -> {
                    style.visual[ReaderStyle.Visual.LEFT.ordinal()] = clamped;
                    style.visual[ReaderStyle.Visual.RIGHT.ordinal()] = clamped;
                }, () -> {});
            }
            @Override public int maxLineLevel() { return ReaderStyle.Visual.LINE.max; }
            @Override public int getLineLevel() {
                return style.value(ReaderStyle.Visual.LINE, fontSize);
            }
            @Override public void onSetLineLevel(int level) {
                int clamped = ReaderStyle.Visual.LINE.clamp(level);
                if (clamped == getLineLevel()) return;
                changeQuickLayout(() -> style.visual[ReaderStyle.Visual.LINE.ordinal()] = clamped, () -> {});
            }
            @Override public void onOpenMoreTypographySettings() { openUnifiedSettings(0); }

            @Override public int getThemeIndex() { return theme; }
            @Override public boolean isEinkMode() { return einkMode; }
            @Override public void onSelectTheme(int themeIndex) {
                changeTextOrTheme(() -> {
                    einkMode = false;
                    prefs.edit().putBoolean("einkMode", false).apply();
                    theme = Math.max(0, Math.min(ThemePalette.PRESET_COUNT - 1, themeIndex));
                }, true);
            }
            @Override public void onToggleEinkMode() { toggleEinkMode(); }
            @Override public void onOpenThemeSchemes() { openThemeSchemes(); }
            @Override public void onBrightnessUpdated() { noteInteraction(); }
        };
    }

    private void openBrightnessAndTheme() {
        if (readestChrome != null) {
            setChromeVisible(true);
            readestChrome.toggleInlineTab(ReadestReaderChrome.TAB_BRIGHTNESS);
            return;
        }
        ReaderBrightness.showDialog(this, null, this::recomputeTheme, this::openThemeSchemes);
    }

    private void openQuickTypography() {
        LinearLayout body = Ui.column(this);
        Ui.pad(body, 12);
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            body.removeAllViews();
            body.addView(stepperRow("字号", fontSize + " sp",
                    fontSize > 14 ? () -> { adjustMoreFont(-2, () -> {}); refresh[0].run(); } : null,
                    fontSize < 40 ? () -> { adjustMoreFont(2, () -> {}); refresh[0].run(); } : null));
            body.addView(Ui.rule(this));
            ReaderStyle.Visual line = ReaderStyle.Visual.LINE;
            int value = style.value(line, fontSize);
            body.addView(stepperRow("行距", fmt2(style.lineSpacingMultiplier()),
                    value > line.min ? () -> stepQuickLayout(-1, refresh[0], line) : null,
                    value < line.max ? () -> stepQuickLayout(1, refresh[0], line) : null));
            Ui.gap(body, 8);
            body.addView(quickLinkRow("完整排版设置", "字体、布局、配色", this::openStyleSettings, "完整排版设置"));
            body.addView(Ui.rule(this));
            body.addView(quickLinkRow("全局正文字体", "应用统一的正文与字体", () -> ReaderSettingsUi.showTypography(this, () -> {
                syncReaderSettings();
                refresh[0].run();
            }), "全局正文字体"));
            body.addView(Ui.rule(this));
            body.addView(quickLinkRow("正文字体／本书字体", "本书字体与收藏", this::openFontSettings, "字体设置"));
        };
        refresh[0].run();
        ReaderSettingsUi.refreshOnWindowReturn(body, refresh[0]);
        showReaderOptions("快捷排版", body);
    }

    /** 「快捷排版」跳转行：无描边列表行 + 轻分割线，右侧 › 表示真的进入下一级。 */
    private LinearLayout quickLinkRow(String title, String sub, Runnable onClick, String desc) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 52));
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
        row.setBackground(rippleRow());
        LinearLayout texts = Ui.column(this);
        TextView name = Ui.text(this, title, 15,
                einkMode ? EinkMode.INK : Ui.color(this, UiTokens.Role.PRIMARY));
        texts.addView(name);
        if (sub != null && !sub.isEmpty()) texts.addView(subtitleForMenu(sub));
        row.addView(texts, Ui.weight());
        TextView chevron = Ui.text(this, "›", 20,
                einkMode ? EinkMode.INK : Ui.color(this, UiTokens.Role.SECONDARY));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        row.setFocusable(true);
        row.setOnClickListener(v -> onClick.run());
        row.setContentDescription(desc);
        return row;
    }

    private void openSpeechControls() {
        ReaderSettingsUi.showSpeech(this, this::listenFromCurrentChapter);
    }

    private void listenFromCurrentChapter() {
        Intent intent = new Intent(this, TtsActivity.class)
                .putExtra(TtsPlaybackService.EXTRA_BOOK_ID, id)
                .putExtra(TtsPlaybackService.EXTRA_CHAPTER, chapter);
        TextIndexRegistry.putInto(intent, TextIndexRegistry.current(this, id));
        startActivity(intent);
    }

    private void openMoreMenu() {
        openReaderMenu(false);
    }

    private void openReaderMenu(boolean extensions) {
        if (book == null || text == null || (readerOptionsDialog != null && readerOptionsDialog.isShowing())) return;
        final long started = android.os.SystemClock.uptimeMillis();
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        java.util.function.BiConsumer<String, Runnable> add = (label, action) -> {
            labels.add(label);
            actions.add(action);
        };
        if (extensions) addExtensionMenuItems(add);
        else addReadingMenuItems(add);
        final View returnTo = lastOptionsTrigger;
        showReaderMenu(extensions, labels, actions, returnTo, started);
    }

    private void addExtensionMenuItems(java.util.function.BiConsumer<String, Runnable> add) {
        add.accept("AI 与语言服务", null);
        if (supportsPaging()) {
            add.accept("章节工具（含 AI 摘要）", this::openChapterTools);
            add.accept("章节思维导图（离线 / AI）", this::showChapterMindMap);
        } else if ("txt".equals(currentRecord != null ? currentRecord.format : "")) {
            add.accept("AI 单章摘要", this::openAiPanel);
        }
        add.accept("AI 翻译设置", () -> ExtensionScreen.showAiApiDialog(this));
        add.accept("扩展包工具（词典 / 翻译 / 朗读扩展）", () -> startActivity(new Intent(this, ExtensionPackActivity.class)));
        if (supportsPaging()) {
            add.accept("文本工具", null);
            add.accept("编辑正文", this::openEditor);
            if (replacementRules.showInMenu()) add.accept("文字替换", replacementRules::show);
        }
    }

    private void addReadingMenuItems(java.util.function.BiConsumer<String, Runnable> add) {
        // 字号调整只保留两个入口：底栏 Aa「快捷排版」stepper 与「完整排版设置」。这里不再重复暴露字号项。
        add.accept("排版与外观", null);
        add.accept(moreThemeLabel(), () -> changeTextOrTheme(() -> theme = (theme + 1) % ThemePalette.PRESET_COUNT, true));
        add.accept("完整排版设置（字体、布局、配色）", () -> openUnifiedSettings(0));
        add.accept("亮度设置", this::openBrightnessAndTheme);
        add.accept("阅读设置", () -> ReaderSettingsUi.showHome(this, this::settings, this::recomputeTheme,
                this::openQuickTypography, this::controlSettings, this::openThemeSchemes));
        add.accept("查找与标注", null);
        add.accept("书内查找", this::openSearch);
        add.accept("本书阅读记录", this::showReadingRecords);
        add.accept("显示与控制", null);
        add.accept("可视选项", this::visualSettings);
        add.accept("控制选项", this::controlSettings);
        add.accept("其它选项", () -> ReaderBehaviorOptions.show(this, prefs, this::applyBehavior));
        add.accept("扩展与工具", null);
        add.accept("阅读扩展", () -> openReaderMenu(true));
        String path = getIntent().getStringExtra("path");
        if ("epub".equals(getIntent().getStringExtra("format"))
                || (path != null && path.toLowerCase(Locale.ROOT).endsWith(".epub"))) {
            add.accept("切换图文阅读", this::switchIllustrated);
        }
        if (supportsPaging() && debugParagraphTools() && prefs.getBoolean("paragraphPreview", true)) {
            add.accept("段落体检（试用）", this::openParagraphPreview);
        }
    }

    private void showReaderMenu(boolean extensions, List<String> labels, List<Runnable> actions,
                                View returnTo, long started) {
        // Readest / 主流阅读器风格底部抽屉：数据模型（labels/actions）与测试契约（ListView + contentDescription
        // + performItemClick）保持不变，升级为拖拽条 + 顶部标题栏 + 分组卡片 + 矢量图标徽章。
        final java.util.function.IntConsumer[] clickAction = new java.util.function.IntConsumer[1];
        final boolean darkPaper = (Color.red(paperColor) * 299 + Color.green(paperColor) * 587 + Color.blue(paperColor) * 114) / 1000 < 128;
        final int sheetBg = einkMode ? EinkMode.PAPER
                : (darkPaper ? 0xFF1C1E21 : Ui.color(this, UiTokens.Role.BACKGROUND));
        final int cardBg = einkMode ? EinkMode.PAPER
                : (darkPaper ? 0xFF26292E : Ui.color(this, UiTokens.Role.SURFACE));
        final int ink = einkMode ? EinkMode.INK
                : (darkPaper ? 0xFFEDEFF2 : Ui.color(this, UiTokens.Role.PRIMARY));
        final int muted = einkMode ? EinkMode.INK
                : (darkPaper ? 0xFF9BA1A9 : Ui.color(this, UiTokens.Role.SECONDARY));
        final int dividerColor = einkMode ? EinkMode.INK
                : (darkPaper ? 0xFF34383F : Ui.color(this, UiTokens.Role.DIVIDER));
        final int accent = einkMode ? EinkMode.INK : Ui.color(this, UiTokens.Role.ACCENT);
        final int iconBadgeBg = einkMode ? 0x00000000
                : (darkPaper ? 0xFF31353C : ((accent & 0x00FFFFFF) | 0x16000000));

        ArrayAdapter<String> menuAdapter = new ArrayAdapter<String>(this, 0, labels) {
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) { return actions.get(position) != null; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                String label = labels.get(position);
                boolean heading = !isEnabled(position);
                boolean firstInGroup = !heading && (position == 0 || actions.get(position - 1) == null);
                boolean lastInGroup = !heading && (position == actions.size() - 1 || actions.get(position + 1) == null);
                LinearLayout row = buildReadestMenuRow(label, heading, firstInGroup, lastInGroup,
                        cardBg, ink, muted, dividerColor, accent, iconBadgeBg);
                row.setContentDescription(label);
                if (android.os.Build.VERSION.SDK_INT >= 28) row.setAccessibilityHeading(heading);
                if (!heading) {
                    row.setOnClickListener(v -> clickAction[0].accept(position));
                }
                return row;
            }
        };

        ListView menuList = new ListView(this);
        menuList.setAdapter(menuAdapter);
        menuList.setDivider(null);
        menuList.setDividerHeight(0);
        menuList.setVerticalScrollBarEnabled(false);
        menuList.setClipToPadding(false);
        menuList.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 20));
        menuList.setSelector(new android.graphics.drawable.ColorDrawable(0x00000000));

        LinearLayout menuBody = Ui.column(this);
        android.graphics.drawable.GradientDrawable sheetShape = new android.graphics.drawable.GradientDrawable();
        float topRadius = Ui.dp(this, 22);
        sheetShape.setCornerRadii(new float[]{topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f});
        sheetShape.setColor(sheetBg);
        if (einkMode) sheetShape.setStroke(Ui.dp(this, 1), EinkMode.INK);
        menuBody.setBackground(sheetShape);

        // 顶部拖拽提示胶囊
        View handle = new View(this);
        handle.setBackground(Ui.shape(einkMode ? EinkMode.INK : (darkPaper ? 0xFF4B5058 : 0xFFD4D0C8), 3, this));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 4));
        handleLp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        handleLp.topMargin = Ui.dp(this, 10);
        handleLp.bottomMargin = Ui.dp(this, 6);
        menuBody.addView(handle, handleLp);

        // 顶部标题栏：标题 + 副标题 + 圆形关闭按钮
        LinearLayout header = Ui.row(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout titleCol = Ui.column(this);
        TextView titleView = Ui.text(this, extensions ? "阅读扩展" : "更多阅读操作", 17, ink);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleCol.addView(titleView);
        String headerSub = extensions ? "AI 辅助与文本扩展工具" : ("当前配色：" + ThemePalette.presetName(theme));
        TextView subView = Ui.text(this, headerSub, 12, muted);
        subView.setPadding(0, Ui.dp(this, 2), 0, 0);
        titleCol.addView(subView);
        header.addView(titleCol, Ui.weight());

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        View closeBtn = ReadestIcons.iconButton(this, ReadestIcons.Kind.CLOSE, 16, ink,
                !einkMode, darkPaper ? 0xFF31353C : 0xFFEDEAE2,
                () -> { if (dialogHolder[0] != null) dialogHolder[0].dismiss(); },
                extensions ? "关闭阅读扩展面板" : "关闭更多阅读操作面板");
        header.addView(closeBtn);
        menuBody.addView(header, new LinearLayout.LayoutParams(-1, -2));

        View headerLine = new View(this);
        headerLine.setBackgroundColor(dividerColor);
        menuBody.addView(headerLine, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(this, 1) / 2)));

        int menuHeight = Math.min(Ui.dp(this, labels.size() * 58 + 24),
                Math.round(getResources().getDisplayMetrics().heightPixels * .68f));
        menuBody.addView(menuList, new LinearLayout.LayoutParams(-1, menuHeight));

        AlertDialog dialog = new AlertDialog.Builder(this).setView(menuBody).create();
        dialogHolder[0] = dialog;
        clickAction[0] = which -> {
            if (which < 0 || which >= actions.size() || actions.get(which) == null) return;
            dialog.dismiss();
            root.post(actions.get(which));
        };
        menuList.setOnItemClickListener((parent, view, which, rowId) -> clickAction[0].accept(which));
        readerOptionsDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (readerOptionsDialog == dialog) readerOptionsDialog = null;
            ReaderReturnFocus.restore(returnTo);
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (BuildConfig.DEBUG) android.util.Log.d("OpenLeafReader", "more menu shown in "
                + (android.os.SystemClock.uptimeMillis() - started) + "ms");
    }

    private void adjustMoreFont(int delta, Runnable refresh) {
        if (restoring) return;
        changeTextOrTheme(() -> fontSize = Math.max(14, Math.min(40, fontSize + delta)), false);
        refresh.run();
    }

    private String moreThemeLabel() {
        return "主题：" + ThemePalette.presetName(theme) + "（切换）";
    }

    /**
     * Readest / 主流阅读器风格的“更多阅读操作”分组卡片行。数据仍由 labels/actions 驱动，
     * contentDescription 由调用方设为原 label，不破坏 instrumentation 用例（它们按 label 查找并 performItemClick）。
     */
    private LinearLayout buildReadestMenuRow(String label, boolean heading,
                                             boolean firstInGroup, boolean lastInGroup,
                                             int cardBg, int ink, int muted, int dividerColor,
                                             int accent, int iconBadgeBg) {
        LinearLayout row = Ui.column(this);
        if (heading) {
            row.setPadding(Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 6));
            TextView title = Ui.text(this, label, 12, muted);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setLetterSpacing(0.04f);
            if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
            row.addView(title);
            return row;
        }

        android.graphics.drawable.GradientDrawable cardShape = new android.graphics.drawable.GradientDrawable();
        float r = Ui.dp(this, 14);
        float topR = firstInGroup ? r : 0f;
        float botR = lastInGroup ? r : 0f;
        cardShape.setCornerRadii(new float[]{topR, topR, topR, topR, botR, botR, botR, botR});
        cardShape.setColor(cardBg);
        if (einkMode) cardShape.setStroke(Ui.dp(this, 1), EinkMode.INK);

        android.graphics.drawable.RippleDrawable ripple = new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf((ink & 0x00FFFFFF) | 0x16000000),
                cardShape, cardShape);

        LinearLayout container = Ui.column(this);
        container.setBackground(ripple);

        LinearLayout line = Ui.row(this);
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(Ui.dp(this, 54));
        line.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));

        // 左侧柔和圆角图标徽章（矢量线框，替代杂乱 Unicode 字符）
        android.widget.FrameLayout badge = new android.widget.FrameLayout(this);
        android.graphics.drawable.GradientDrawable badgeBg = Ui.shape(iconBadgeBg, 10, this);
        if (einkMode) badgeBg.setStroke(Ui.dp(this, 1), EinkMode.INK);
        badge.setBackground(badgeBg);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.ImageView iv = ReadestIcons.iconView(this, menuIconKind(label), 17, accent);
        badge.addView(iv, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        line.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));

        LinearLayout texts = Ui.column(this);
        texts.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        TextView name = Ui.text(this, label, 15, ink);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        texts.addView(name);
        String sub = menuSubtitle(label);
        if (sub != null && !sub.isEmpty()) texts.addView(subtitleForMenu(sub, muted));
        line.addView(texts, Ui.weight());

        if (menuNavigates(label)) {
            android.widget.ImageView chevron = ReadestIcons.iconView(this, ReadestIcons.Kind.SINGLE_RIGHT, 15, muted);
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.addView(chevron, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
        } else {
            TextView pill = Ui.text(this, "切换", 11, accent);
            pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            pill.setPadding(Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3));
            android.graphics.drawable.GradientDrawable pillBg = Ui.shape(iconBadgeBg, 99, this);
            if (einkMode) pillBg.setStroke(Ui.dp(this, 1), EinkMode.INK);
            pill.setBackground(pillBg);
            pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.addView(pill);
        }
        container.addView(line, new LinearLayout.LayoutParams(-1, -2));

        if (!lastInGroup && !einkMode) {
            View sep = new View(this);
            sep.setBackgroundColor(dividerColor);
            LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(this, 1) / 2));
            sepLp.setMargins(Ui.dp(this, 58), 0, Ui.dp(this, 12), 0);
            container.addView(sep, sepLp);
        }

        row.addView(container, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** 带 › 的行必须真的进入下一级；原地切换（主题）显示切换胶囊。 */
    private boolean menuNavigates(String label) {
        return ReaderCoordinator.menuNavigates(label);
    }

    /** 菜单行副标题：只写用户价值，不写实现细节（原地改值 / 面板是否保持打开）。 */
    private String menuSubtitle(String label) {
        return ReaderCoordinator.menuSubtitle(label);
    }

    private TextView subtitleForMenu(String sub) {
        return subtitleForMenu(sub, einkMode ? EinkMode.INK : Ui.color(this, UiTokens.Role.SECONDARY));
    }

    private TextView subtitleForMenu(String sub, int color) {
        TextView t = Ui.text(this, sub, 12, color);
        t.setPadding(0, Ui.dp(this, 2), 0, 0);
        return t;
    }

    /** 无描边列表行的水波纹底：遮罩只界定波纹范围，颜色全部来自 UiTokens。 */
    private android.graphics.drawable.Drawable rippleRow() {
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(
                        (einkMode ? EinkMode.INK : Ui.color(this, UiTokens.Role.PRIMARY)) & 0x14FFFFFF),
                null, Ui.shape(einkMode ? EinkMode.PAPER : Ui.color(this, UiTokens.Role.SURFACE),
                        UiTokens.radiusDp(UiTokens.Radius.SEGMENT_ITEM), this));
    }

    /** 语义矢量图标映射：与 Readest 面板图标语言一致，不参与测试查找。 */
    private ReadestIcons.Kind menuIconKind(String label) {
        return ReadestIcons.Kind.valueOf(ReaderCoordinator.menuIconKind(label));
    }

    /** v2.1 页脚降噪：外部样式 / 跟随系统状态仅在非默认或异常态显示，默认 GONE。 */
    private void updateStatusVisibility() {
        if (cssStatus != null) {
            String s = cssStatus.getText().toString();
            // 仅展示有信息量的提示（忽略告警 / 已关闭 / 导入失败）；默认空文案与「未导入 / 已取消」一律隐藏。
            boolean meaningful = !s.isEmpty() && !s.startsWith("未导入外部样式") && !"已取消".equals(s);
            cssStatus.setVisibility(!fullscreen && meaningful ? View.VISIBLE : View.GONE);
        }
        if (themeStatus != null) {
            String s = themeStatus.getText().toString();
            // 跟随系统开启即非默认态；关闭（含"关（当前：…）"）隐藏。
            themeStatus.setVisibility(!fullscreen && s.startsWith("跟随系统：开") ? View.VISIBLE : View.GONE);
        }
    }

    /** 两个排版面板使用相同的细边框，不影响正文背景。 */
    private android.graphics.drawable.GradientDrawable chromeCard(android.content.Context c) {
        return Ui.borderedCard(c, Ui.color(c, UiTokens.Role.SURFACE), Ui.color(c, UiTokens.Role.DIVIDER), 16);
    }

    /** 设置面板分组小标题：无框清爽分组标签，避免与操作按钮混淆。 */
    private TextView sectionTitle(String label) {
        return sectionTitle(this, label);
    }

    private TextView sectionTitle(android.content.Context c, String label) {
        TextView t = Ui.text(c, label, 14, Ui.color(c, UiTokens.Role.SECONDARY));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(android.view.Gravity.CENTER_VERTICAL);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 2));
        t.setLayoutParams(lp);
        return t;
    }

    private Button settingsItemButton(String label, Runnable onClick, String desc) {
        Button b = Ui.secondaryToken(this, label, onClick, desc);
        b.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.LEFT);
        styleSettingsItem(b);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    /** 设置行沿用原按钮和点击区域，仅统一为截图中的浅灰底、细描边与更清晰文字。 */
    private void styleSettingsItem(Button b) {
        b.setTextSize(16);
        b.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        android.graphics.drawable.GradientDrawable normal =
                Ui.shape(0xFFF4F4F1, 12, this);
        normal.setStroke(Ui.dp(this, 1), 0xFFC9CBC7);
        android.graphics.drawable.GradientDrawable pressed =
                Ui.shape(0xFFE9EBE8, 12, this);
        pressed.setStroke(Ui.dp(this, 1), 0xFFB8BCB8);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, normal);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x223F5F8F),
                states, null));
        b.setMinHeight(Ui.dp(this, 52));
        b.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
        b.setLayoutParams(lp);
    }

    /**
     * 设置面板分组项（动态 label）：点击后先跑原处理逻辑，再用 labelSupplier 重新读取实时状态刷新按钮文案。
     * 用 holder 数组而非直接引用 b，规避「变量 b 尚未初始化就被自身初始化器中的 lambda 捕获」的编译错误。
     */
    private Button settingsItemButton(java.util.function.Supplier<String> labelSupplier, Runnable onClick, String desc) {
        final Button[] holder = new Button[1];
        holder[0] = Ui.secondaryToken(this, labelSupplier.get(), () -> {
            onClick.run();
            holder[0].setText(labelSupplier.get());
            // A11Y-1: desc 与文案同步，避免 TalkBack 在档位切换后仍读到旧状态。
            holder[0].setContentDescription(labelSupplier.get());
        }, desc);
        holder[0].setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.LEFT);
        styleSettingsItem(holder[0]);
        return holder[0];
    }

    /** 字号 / 主题变更：保存锚点 → 改值 → 落 SP → 重排 → 还原（原 which 0/1/2 的共同流程）。 */
    private void changeTextOrTheme(Runnable change, boolean manualTheme) {
        save();
        int anchor = pendingOffset;
        boolean bottom = pendingBottom;
        float fraction = pendingLineFraction;
        int previousSize = fontSize;
        change.run();
        SharedPreferences.Editor editor = prefs.edit().putInt("fontSize", fontSize).putInt("theme", theme);
        if (manualTheme) editor.putBoolean(ThemeResolver.KEY_FOLLOW, false); // 手动切换自动关跟随
        editor.apply();
        syncTypography();
        restoring = true;
        text.setTextSize(fontSize);
        applyTextStyle();
        if (fontSize != previousSize) applySearchHighlights();
        colors();
        restore(anchor, bottom, fraction);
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
        chromeHandler.removeCallbacks(eyeCareTick);
        chromeHandler.postDelayed(eyeCareTick, EyeCareReminder.TICK_MS);
    }

    private void stopEyeCare() {
        chromeHandler.removeCallbacks(eyeCareTick);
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
        if (!readerResumed || isFinishing() || isDestroyed()) return;
        int threshold = EyeCareReminder.clampThreshold(prefs.getInt("eyeCareMinutes", 0));
        if (threshold == 0) return;
        long now = System.currentTimeMillis();
        String today = eyeCareToday();
        String storedDay = prefs.getString("eyeCareDate", "");
        if (!today.equals(storedDay)) {
            eyeCareLastTickMs = now;
            prefs.edit().putLong("eyeCareActiveMs", 0L).putString("eyeCareDate", today).apply();
            chromeHandler.postDelayed(eyeCareTick, EyeCareReminder.TICK_MS);
            return;
        }
        long delta = now - eyeCareLastTickMs;
        eyeCareLastTickMs = now;
        long active = EyeCareReminder.accumulate(prefs.getLong("eyeCareActiveMs", 0L), delta);
        prefs.edit().putLong("eyeCareActiveMs", active).apply();
        String reminded = prefs.getString("eyeCareRemindedDate", "");
        if (EyeCareReminder.shouldRemind(active, threshold, reminded, today)) {
            showEyeCareDialog(active, today);
        }
        chromeHandler.postDelayed(eyeCareTick, EyeCareReminder.TICK_MS);
    }

    private void showEyeCareDialog(long activeMs, String today) {
        if (eyeCareDialog != null && eyeCareDialog.isShowing()) return;
        eyeCareDialog = new AlertDialog.Builder(this)
                .setTitle("休息一下")
                .setMessage("已连续阅读 " + EyeCareReminder.minutesLabel(activeMs) + "，建议远眺或起身活动片刻。")
                .setPositiveButton("继续阅读", (dialog, which) -> {
                    prefs.edit().putString("eyeCareRemindedDate", today).apply();
                    eyeCareDialog = null;
                })
                .setOnCancelListener(dialog -> eyeCareDialog = null)
                .create();
        eyeCareDialog.show();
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
        if (next > 0) startEyeCare();
        Toast.makeText(this, "护眼提醒：" + EyeCareReminder.label(next), Toast.LENGTH_SHORT).show();
    }

    /** 当前共享排版档位 + 主题 + 自定义色，作为一条命名方案的快照。 */
    private int[] schemeValues() {
        TypographyIntent intent = TypographyIntent.load(new PrefsIntStore(prefs, prefs.edit()));
        intent.set(TypographyIntent.FONT, fontSize);
        intent.set(TypographyIntent.AUTOTURN, autoTurnIndex);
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
                    else promptDeleteScheme(schemes, options);
                }).setNegativeButton("取消", null).show();
    }

    private void promptSaveScheme(String raw) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("例如：夜间宽松");
        new AlertDialog.Builder(this).setTitle("保存配色方案").setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    ThemeSchemeStore.Scheme scheme = ThemeSchemeStore.create(input.getText().toString(),
                            schemeValues(), theme, prefs.getInt(KEY_CUSTOM_BG, 0), prefs.getInt(KEY_CUSTOM_INK, 0));
                    if (scheme == null) { Toast.makeText(this, "方案名称不能为空", Toast.LENGTH_SHORT).show(); return; }
                    boolean existed = ThemeSchemeStore.find(raw, scheme.name) != null;
                    if (!existed && ThemeSchemeStore.decode(raw).size() >= ThemeSchemeStore.MAX_SCHEMES) {
                        Toast.makeText(this, "最多保存 " + ThemeSchemeStore.MAX_SCHEMES + " 条方案", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    java.util.List<ThemeSchemeStore.Scheme> updated = ThemeSchemeStore.upsert(raw, scheme);
                    prefs.edit().putString(ThemeSchemeStore.KEY, ThemeSchemeStore.encode(updated)).apply();
                    Toast.makeText(this, "已保存：" + scheme.name, Toast.LENGTH_SHORT).show();
                    openThemeSchemes();
                }).setNegativeButton("取消", null).show();
    }

    private void promptDeleteScheme(java.util.List<ThemeSchemeStore.Scheme> schemes, String[] options) {
        if (schemes.isEmpty()) { Toast.makeText(this, "还没有保存过方案", Toast.LENGTH_SHORT).show(); return; }
        String[] names = new String[schemes.size()];
        for (int i = 0; i < names.length; i++) names[i] = schemes.get(i).name;
        new AlertDialog.Builder(this).setTitle("删除配色方案").setItems(names, (dialog, which) -> {
            String raw = prefs.getString(ThemeSchemeStore.KEY, "");
            java.util.List<ThemeSchemeStore.Scheme> left = ThemeSchemeStore.remove(raw, names[which]);
            prefs.edit().putString(ThemeSchemeStore.KEY, ThemeSchemeStore.encode(left)).apply();
            Toast.makeText(this, "已删除：" + names[which], Toast.LENGTH_SHORT).show();
            openThemeSchemes();
        }).setNegativeButton("取消", null).show();
    }

    /** 应用方案：写入共享意图（含旧键镜像）→ 重读 ReaderStyle → 复用锚点重排流程。 */
    private void applyThemeScheme(ThemeSchemeStore.Scheme scheme) {
        save();
        PrefsIntStore store = new PrefsIntStore(prefs, prefs.edit());
        TypographyIntent intent = TypographyIntent.load(store);
        for (int i = 0; i < ThemeSchemeStore.VALUE_COUNT; i++) intent.set(i, scheme.values[i]);
        intent.writeTo(store);
        SharedPreferences.Editor editor = prefs.edit();
        if (scheme.bg == 0) editor.remove(KEY_CUSTOM_BG); else editor.putInt(KEY_CUSTOM_BG, scheme.bg);
        if (scheme.ink == 0) editor.remove(KEY_CUSTOM_INK); else editor.putInt(KEY_CUSTOM_INK, scheme.ink);
        editor.putInt("theme", ThemePalette.clamp(scheme.theme))
                .putBoolean(ThemeResolver.KEY_FOLLOW, false).apply();
        theme = ThemePalette.clamp(scheme.theme);
        fontSize = intent.fontSize();
        autoTurnIndex = intent.autoTurnIndex();
        style = ReaderStyle.get(this);
        changeTextOrTheme(() -> { }, true);
        startAutoTurn();
        Toast.makeText(this, "已应用：" + scheme.name, Toast.LENGTH_SHORT).show();
    }

    /** 墨水屏开关：立即重绘并落 SP；沿用字号/主题变更的锚点还原流程，避免开关时跳页。 */
    private void toggleEinkMode() {
        scroll.stopMotion();
        save();
        int anchor = pendingOffset;
        boolean bottom = pendingBottom;
        float fraction = pendingLineFraction;
        einkMode = !einkMode;
        prefs.edit().putBoolean(EinkMode.KEY, einkMode).apply();
        restoring = true;
        colors();
        restore(anchor, bottom, fraction);
    }

    /** 颜色入口的当前值文案：预设或十六进制自定义值。 */
    private String colorLabel(boolean background) {
        int custom = prefs.getInt(background ? KEY_CUSTOM_BG : KEY_CUSTOM_INK, 0);
        return custom == 0 ? "预设" : String.format(Locale.ROOT, "#%06X", custom & 0xFFFFFF);
    }

    /** 8 色色板 + 恢复预设；应用后立即重绘，并在对比度 < 4.5 时明确提示。 */
    private void openColorPicker(final boolean background) {
        final int[] colors = background ? BG_COLORS : INK_COLORS;
        final String[] names = background ? BG_NAMES : INK_NAMES;
        String[] options = new String[names.length + 1];
        for (int i = 0; i < names.length; i++) {
            options[i] = String.format(Locale.ROOT, "%s  #%06X", names[i], colors[i] & 0xFFFFFF);
        }
        options[names.length] = "恢复预设";
        new AlertDialog.Builder(this)
                .setTitle(background ? "背景色" : "字色")
                .setItems(options, (dialog, which) -> {
                    SharedPreferences.Editor editor = prefs.edit();
                    if (which == names.length) {
                        editor.remove(background ? KEY_CUSTOM_BG : KEY_CUSTOM_INK);
                    } else {
                        editor.putInt(background ? KEY_CUSTOM_BG : KEY_CUSTOM_INK, colors[which]);
                    }
                    editor.apply();
                    int[] palette = ThemePalette.resolve(theme,
                            prefs.getInt(KEY_CUSTOM_BG, 0), prefs.getInt(KEY_CUSTOM_INK, 0));
                    if (ThemePalette.lowContrast(palette[1], palette[0])) {
                        Toast.makeText(this, String.format(Locale.ROOT,
                                "对比度偏低（%.1f:1），可能影响阅读", ThemePalette.ratio(palette[1], palette[0])),
                                Toast.LENGTH_LONG).show();
                    }
                    save();
                    int anchor = pendingOffset;
                    boolean bottom = pendingBottom;
                    float fraction = pendingLineFraction;
                    afterStyleChange(anchor, bottom, fraction);
                    colors();
                    openStyleSettings();
                }).setNegativeButton("取消", null).show();
    }

    private String chapterName(int index) {
        String name = book.meta(index).title;
        String title = getIntent().getStringExtra("title");
        if (name == null || name.trim().isEmpty() || name.startsWith("openleaf-source-")) {
            return title != null && !title.trim().isEmpty() ? title : "正文";
        }
        return title != null && name.startsWith(id) ? title + name.substring(id.length()) : name;
    }

    private void showChapter(int offset, boolean bottom, float fraction) {
        showChapter(offset, bottom, fraction, -1, null, null);
    }

    /** 页号只用于本次跳转；回放或失败回滚时，另用会话快照还原原文锚点无法区分的位置。 */
    private void showChapter(int offset, boolean bottom, float fraction, int page,
                             TextJump replay, Runnable onPositioned) {
        cancelAiRequest(activeAiRequest);
        restoring = true;
        // 重新排版前不要读取旧页码，否则定位中的同一帧会同时出现旧页头和新进度。
        chapterLabel.setText(chapterName(chapter) + "  ·  第 " + (chapter + 1) + " / "
                + book.size() + " 章  ·  正在定位…");
        applySearchHighlights();
        restore(offset, bottom, fraction, page, replay, onPositioned);
    }

    private void switchIllustrated() {
        if (book == null || restoring) return;
        save();
        Intent intent = new Intent(this, EpubActivity.class).putExtras(getIntent());
        intent.removeExtra("epubTargetSpine");
        int spine = book.meta(chapter).spineIndex;
        if (spine >= 0) intent.putExtra("epubTargetSpine", spine);
        startActivity(intent);
        finish();
    }

    private void openEditor() {
        if (book == null || currentRecord == null || restoring || !supportsPaging()) return;
        save();
        worker.execute(() -> {
            try {
                final List<BookStore.Source> sources = new BookStore(this).sources(id);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || restoring) return;
                    if (sources.isEmpty()) {
                        if (displayedSource != null) launchEditor(new BookStore.Source(displayedSource.toString(), currentRecord.title));
                        else Toast.makeText(this, "这本书没有登记可编辑的原文件", Toast.LENGTH_SHORT).show();
                    } else if (sources.size() == 1) launchEditor(sources.get(0));
                    else {
                        String[] names = new String[sources.size()];
                        for (int i = 0; i < sources.size(); i++) names[i] = sources.get(i).name;
                        new AlertDialog.Builder(this).setTitle("选择要编辑的原文件").setItems(names,
                                (d, which) -> launchEditor(sources.get(which))).setNegativeButton("取消", null).show();
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing())
                        Toast.makeText(this, "无法打开编辑：" + failure.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void launchEditor(BookStore.Source source) {
        if (book == null || currentRecord == null || restoring) return;
        save();
        android.net.Uri uri = android.net.Uri.parse(source.uri);
        String lower = source.name == null ? "" : source.name.toLowerCase(java.util.Locale.ROOT);
        String name = lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".markdown")
                ? source.name : currentRecord.title + "." + currentRecord.format;
        Intent intent = new Intent(this, LocalTextEditorActivity.class).setData(uri)
                .putExtra("title", name).putExtra("fromReader", true);
        if (uri.equals(displayedSource) && displayedSourceSha != null) {
            // Use the first visible offset even if this viewport reaches the end of the chapter.
            intent.putExtra("bookId", id)
                    .putExtra(LocalTextEditorActivity.EXTRA_READING_SOURCE, true)
                    .putExtra(LocalTextEditorActivity.EXTRA_EXPECTED_SHA256, displayedSourceSha)
                    .putExtra(LocalTextEditorActivity.EXTRA_SOURCE_OFFSET, SourceOffset.of(book, chapter, pendingOffset))
                    .putExtra(LocalTextEditorActivity.EXTRA_ENCODING, TextEncoding.fromIndex(currentEncodingIndex()).name());
        }
        startActivityForResult(intent, REQUEST_EDIT);
    }

    private void writeNotes(android.net.Uri target) {
        final String format = pendingExportFormat;
        worker.execute(() -> {
            try {
                String title = currentRecord == null ? getIntent().getStringExtra("title") : currentRecord.title;
                byte[] bytes;
                if ("json".equals(format)) {
                    bytes = NotePackage.exportJson(this, id, title).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else if ("csv".equals(format)) {
                    bytes = NotePackage.exportCsvBytes(this, id, title);
                } else {
                    bytes = NotePackage.exportText(this, id, title, format).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                try (java.io.OutputStream out = getContentResolver().openOutputStream(target, "rwt")) {
                    if (out == null) throw new java.io.IOException("无法打开保存目标");
                    out.write(bytes);
                    out.flush();
                }
                runOnUiThread(() -> Toast.makeText(this, "笔记已导出", Toast.LENGTH_SHORT).show());
            } catch (Exception failure) {
                android.util.Log.e("OpenLeafNotes", "export failed", failure);
                runOnUiThread(() -> Toast.makeText(this, "导出失败：" + failure.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void readNotes(android.net.Uri sourceUri) {
        worker.execute(() -> {
            try {
                byte[] bytes;
                try (java.io.InputStream in = getContentResolver().openInputStream(sourceUri)) {
                    if (in == null) throw new java.io.IOException("无法打开笔记文件");
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[16384];
                    int n, total = 0;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > 2 * 1024 * 1024) throw new java.io.IOException("笔记文件超过 2 MB 上限");
                        out.write(buffer, 0, n);
                    }
                    bytes = out.toByteArray();
                }
                final NotePackage.ImportResult result = NotePackage.importAnnotationsResult(this, id,
                        new String(bytes, java.nio.charset.StandardCharsets.UTF_8),
                        book == null ? 0 : book.size());
                runOnUiThread(() -> {
                    applySearchHighlights();
                    String text = "已导入 " + result.imported + " 条标注"
                            + (result.failed > 0 ? "，" + result.failed + " 条写入失败" : "")
                            + (result.truncated > 0 ? "，超出上限 " + result.truncated + " 条未导入" : "");
                    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> Toast.makeText(this, "导入失败：" + failure.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    /** 处理类型化编辑回传：覆盖原件时登记新版本并同步 books.sha256，避免重载被哈希校验拒绝。 */
    private void handleEditOutcome(int result, Intent data) {
        if (result != RESULT_OK || data == null || id == null) return;
        String kind = data.getStringExtra(LocalTextEditorActivity.EXTRA_EDIT_KIND);
        String detail = data.getStringExtra(LocalTextEditorActivity.EXTRA_EDIT_MESSAGE);
        if (kind == null) {
            Toast.makeText(this, "编辑未保存：未收到保存结果，已重新载入原件；请检查草稿。"
                    + (detail == null || detail.isEmpty() ? "" : "\n" + detail), Toast.LENGTH_LONG).show();
            reloadBook();
            return;
        }
        if (ContentContracts.EditKind.SAVED_COPY.name().equals(kind)) {
            // 另存副本未改变当前书，不重载、不改哈希
            Toast.makeText(this, "已另存副本，当前书籍未改变", Toast.LENGTH_SHORT).show();
            return;
        }
        if (ContentContracts.EditKind.CONFLICT.name().equals(kind)) {
            Toast.makeText(this, "编辑未保存：原文件已被外部修改，未覆盖；草稿已保留，可另存副本。"
                    + (detail == null || detail.isEmpty() ? "" : "\n" + detail), Toast.LENGTH_LONG).show();
            return;
        }
        if (ContentContracts.EditKind.FAILED.name().equals(kind)) {
            Toast.makeText(this, "编辑未保存：未能确认写入，草稿已保留；请先检查原件。"
                    + (detail == null || detail.isEmpty() ? "" : "\n" + detail), Toast.LENGTH_LONG).show();
            return;
        }
        if (ContentContracts.EditKind.COVERED.name().equals(kind)) {
            String uri = data.getStringExtra(LocalTextEditorActivity.EXTRA_EDIT_URI);
            if (uri == null) {
                Toast.makeText(this, "原文件已修改，但没有可登记的版本信息", Toast.LENGTH_LONG).show();
                return;
            }
            reloadBook(null, uri,
                    data.getStringExtra(LocalTextEditorActivity.EXTRA_EDIT_PENDING_ID),
                    data.getLongExtra(LocalTextEditorActivity.EXTRA_RESUME_SOURCE_OFFSET, -1));
        }
    }

    private void reloadBook() { reloadBook(null, null, null, -1); }

    private void reloadBook(ContentContracts.Revision revision, String uri, String pendingId, long resumeSourceOffset) {
        cancelIndexChange();
        cancelRulePreview();
        final int generation = indexGeneration;
        worker.execute(() -> {
            try {
                BookStore store = new BookStore(this);
                BookStore.Book record = store.find(id);
                final android.net.Uri sourceAtOpen = store.sourceUri(record);
                if (revision != null) {
                    if (!android.net.Uri.parse(uri).equals(sourceAtOpen))
                        throw new java.io.IOException("已保存到其他文件，当前阅读来源没有改变");
                    if (revision != null && uri != null) {
                        ServiceRegistry.of(this).revisions().register(id, uri, revision, uri);
                    }
                    record = store.find(id);
                }
                final BookStore.Book updatedRecord = record;
                final String shaAtOpen = sourceAtOpen == null ? null : store.storedHash(id);
                ChapterRule appliedRule = currentRule();
                try (BookAccess access = store.open(updatedRecord)) {
                    final String reloadIdentity = shaAtOpen != null
                            ? (id + ":" + shaAtOpen)
                            : (id + ":" + access.file.length() + ":" + access.file.lastModified());
                    final LazyChapterBook fresh = LazyChapterBook.openCached(
                            access.file, updatedRecord.format, getCacheDir(), appliedRule,
                            currentEncodingOverride(access.file),
                            TextChapterIndexer.DEFAULT_RULE_MATCH_BUDGET_MS, reloadIdentity);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing() || generation != indexGeneration) { fresh.close(); return; }
                        currentRecord = updatedRecord;
                        displayedSource = sourceAtOpen;
                        displayedSourceSha = shaAtOpen;
                        if (book != null) book.close();
                        book = fresh;
                        resetProgressModel();
                        chapter = Math.max(0, Math.min(chapter, book.size() - 1));
                        pendingOffset = Math.max(0, Math.min(pendingOffset, book.meta(chapter).charCount));
                        if (resumeSourceOffset >= 0 && book.size() > 0) {
                            // 编辑后正文可能缩短，仍允许光标停在全书最后一个字符之后。
                            int[] resume = SourceOffset.resolveClamped(book, resumeSourceOffset);
                            chapter = resume[0];
                            pendingOffset = resume[1];
                            pendingBottom = false;
                            pendingLineFraction = 0;
                        }
                        build();
                        showChapter(pendingOffset, pendingBottom, pendingLineFraction);
                        Toast.makeText(this, "文件已更新，正文已重新载入", Toast.LENGTH_SHORT).show();
                        if (isTextFormat()) warnUnavailableRule(appliedRule);
                    });
                }
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || generation != indexGeneration) return;
                    Toast.makeText(this, "文件已保存，但重新载入失败：" + failure.getMessage(),
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openSearch(){
        if(book==null||restoring)return;
        save();
        launchSearch();
    }

    private void launchSearch(){
        Intent intent=new Intent(this,BookSearchActivity.class)
                .putExtra("bookId",id).putExtra("currentChapter",chapter).putExtra("query",searchQuery)
                .putExtra("caseSensitive",searchCaseSensitive).putExtra("scope",searchScope)
                .putExtra("searchMode",searchMode).putExtra("nearWindow",searchWindow);
        TextIndexRegistry.putInto(intent,TextIndexRegistry.current(this,id));
        startActivityForResult(intent,REQUEST_SEARCH);
    }

    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if (replacementRules != null && replacementRules.onActivityResult(request, result, data)) return;
        if (ExternalCssStore.handleResult(this, request, result, data)) {
            // 导入成功/失败三态随 lastStatus 常驻展示；成功即按套用结果重绘
            if (cssStatus != null) cssStatus.setText(ExternalCssStore.lastStatus());
            updateStatusVisibility(); // 失败/取消也要即时显隐，避免残留空条
            if (ExternalCssStore.enabled(this)) applyTextStyle();
            return;
        }
        if(request==REQUEST_EDIT){ handleEditOutcome(result, data); return; }
        if(request==REQUEST_EXPORT_NOTES){if(result==RESULT_OK&&data!=null&&data.getData()!=null)writeNotes(data.getData());return;}
        if(request==REQUEST_IMPORT_NOTES){if(result==RESULT_OK&&data!=null&&data.getData()!=null)readNotes(data.getData());return;}
        if (request == REQUEST_PICK_FONT) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                final android.net.Uri fontUri = data.getData();
                final String displayName = readDisplayName(fontUri);
                worker.execute(() -> {
                    final AddResult added = fonts.installFont(fontUri, displayName);
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        if (added.added) {
                            Toast.makeText(this, "已收藏字体，正文已更新", Toast.LENGTH_SHORT).show();
                            afterFontChange();
                            if (fontDialog != null && fontDialog.isShowing()) reopenFontSettings();
                        } else {
                            // 失败原子性：ReaderFonts 未改任何配置，这里只提示具体原因。
                            Toast.makeText(this, ReaderFonts.describeAddFailure(added),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                });
            }
            return;
        }
        if(request!=REQUEST_SEARCH||result!=RESULT_OK||data==null||book==null)return;
        String query=data.getStringExtra("query");int destination=data.getIntExtra("chapter",-1);
        int start=data.getIntExtra("start",-1),end=data.getIntExtra("end",-1);
        if(query==null||query.isEmpty()||query.length()>256||destination<0||destination>=book.size()
                ||start<0||end<=start||end>book.meta(destination).charCount)return;
        // 新结果带 spec：先判过期，再按作品级偏移定位；旧结果无 spec 时整段 no-op，保留 0.63 路径。
        TextIndexSpec claimed=TextIndexRegistry.claimedFrom(data);
        if(claimed!=null&&!TextIndexRegistry.stillValid(this,claimed)){
            Toast.makeText(this,TextIndexRegistry.staleMessage(),Toast.LENGTH_SHORT).show();return;
        }
        int[] located=null;
        if(claimed!=null){
            long sourceStart=data.getLongExtra(TextIndexRegistry.EXTRA_SOURCE_START,-1L);
            if(sourceStart<0){Toast.makeText(this,TextIndexRegistry.staleMessage(),Toast.LENGTH_SHORT).show();return;}
            located=SourceOffset.resolve(book,sourceStart);
            if(located[0]<0){Toast.makeText(this,TextIndexRegistry.staleMessage(),Toast.LENGTH_SHORT).show();return;}
        }
        searchQuery=query;searchCaseSensitive=data.getBooleanExtra("caseSensitive",false);
        searchScope=data.getIntExtra("scope",-1);
        searchMode=data.getIntExtra("searchMode",BookSearch.LITERAL);
        searchWindow=data.getIntExtra("nearWindow",BookSearch.DEFAULT_NEAR_WINDOW);
        if(searchScope<-1||searchScope>=book.size())searchScope=-1;
        requestedChapter=destination;requestedStart=start;
        if(located!=null){requestedChapter=located[0];requestedStart=located[1];}
        searchSpec=claimed; // 旧结果 claimed==null 时显式清空，保持 0.63 路径
        computeSearch(true);
    }

    private void computeSearch(boolean jump){
        if(searchFuture!=null)searchFuture.cancel(true);
        final int generation=++searchGeneration;
        final String needle=searchQuery;final boolean matchCase=searchCaseSensitive;final int scope=searchScope;
        searchFinding=true;searchControls.setVisibility(fullscreen ? View.GONE : View.VISIBLE);searchStatus.setText("正在定位匹配…");
        previousMatch.setEnabled(false);nextMatch.setEnabled(false);
        searchFuture=worker.submit(()->{
            try{
                BookSearch.Result result=BookSearch.find(book,needle,matchCase,scope,SEARCH_LIMIT,
                        ()->Thread.currentThread().isInterrupted(),searchMode,searchWindow);
                runOnUiThread(()->{
                    if(isDestroyed()||generation!=searchGeneration)return;
                    searchFinding=false;searchHits=result.hits;activeMatch=-1;searchTruncated=result.truncated;
                    for(int i=0;i<searchHits.size();i++){
                        BookSearch.Hit hit=searchHits.get(i);
                        if(hit.chapter==requestedChapter&&hit.start==requestedStart){activeMatch=i;break;}
                    }
                    if(activeMatch<0&&!searchHits.isEmpty())activeMatch=0;
                    if(jump&&activeMatch>=0)jumpToMatch(activeMatch);else{
                        save();int anchor=pendingOffset;boolean bottom=pendingBottom;float fraction=pendingLineFraction;
                        restoring=true;applySearchHighlights();updateSearchStatus();restore(anchor,bottom,fraction);
                    }
                });
            }catch(CancellationException ignored){}
            catch(Exception failure){runOnUiThread(()->{if(!isDestroyed()&&generation==searchGeneration){searchFinding=false;searchStatus.setText("查找失败，请重新打开结果列表重试");}});}
        });
    }

    private void updateSearchStatus(){
        if(searchControls==null)return;
        searchControls.setVisibility(fullscreen || searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        if(searchQuery.isEmpty())return;
        String range=searchScope<0?"全书":"限定章节";
        searchStatus.setText(range+" · “"+searchQuery+"” · "+(searchHits.isEmpty()?"无匹配":(activeMatch+1)+" / "+BookSearch.formatHitCount(searchHits.size(),searchTruncated)));
        previousMatch.setEnabled(!searchFinding&&!searchHits.isEmpty());nextMatch.setEnabled(!searchFinding&&!searchHits.isEmpty());
    }

    /**
     * 章节正文来源：本地书直接读 LazyChapterBook；在线书从 chapter_cache 读，
     * 未缓存则返回骨架占位并触发后台下载，下载完成后回调刷新当前章。
     */
    private String loadChapterText(int index) throws java.io.IOException {
        if (!onlineBook || onlineBinding == null || index < 0 || index >= onlineEntries.size())
            return book.load(index);
        org.openleaf.reader.core.OnlineChapter.Entry entry = onlineEntries.get(index);
        String cacheKey = entry.cacheKey(onlineBinding.sourceId);
        String cached = onlineChapters.cachedText(id, cacheKey);
        if (cached != null) return cached;
        // 未缓存：触发下载（去重：同一章不重复发起）
        triggerChapterDownload(index, cacheKey);
        return book.load(index); // 骨架占位
    }

    private final java.util.Set<Integer> downloadingChapters = new java.util.HashSet<>();
    private void triggerChapterDownload(int index, String cacheKey) {
        synchronized (downloadingChapters) {
            if (!downloadingChapters.add(index)) return;
        }
        if (chapterLabel != null) chapterLabel.setText("正在下载本章…");
        onlineFetcher.fetch(id, index, (order, success, message) -> {
            synchronized (downloadingChapters) { downloadingChapters.remove(order); }
            if (isDestroyed()) return;
            if (success && order == chapter) {
                // 下载后重新排版，保留此前的原文偏移，不按占位正文长度推断末屏。
                showChapter(pendingOffset, false, pendingLineFraction);
                android.widget.Toast.makeText(this, "章节已下载，可离线阅读", android.widget.Toast.LENGTH_SHORT).show();
            } else if (!success) {
                if (order == chapter && chapterLabel != null) chapterLabel.setText("本章下载失败");
                android.widget.Toast.makeText(this, "下载失败：" + message, android.widget.Toast.LENGTH_SHORT).show();
            }
            // 预取后 2 章（有界），让连续阅读更顺畅
            if (success) onlineFetcher.prefetch(id, order, 2);
        });
    }

    private String paragraphChapterSource;
    private String projectedSource;
    private TextView miniStatus;
    private DisplayReplacements.Result projection;
    private ReaderReplacementRules replacementRules;

    private boolean behavior(ReaderBehavior.Option option) {
        return ReaderBehavior.enabled(option, prefs::getBoolean);
    }

    private void applyBehavior() {
        if (behavior(ReaderBehavior.Option.KEEP_AWAKE))
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refreshProjectedChapter();
    }

    private void refreshProjectedChapter() {
        if (book == null || text == null || isFinishing() || isDestroyed()) return;
        save();
        showChapter(pendingOffset, pendingBottom, pendingLineFraction);
    }

    private boolean debugParagraphTools() {
        return (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    private void openParagraphPreview() {
        if (!supportsPaging() || restoring || book == null) return;
        if (paragraphChapterSource == null) {
            Toast.makeText(this, "当前章节无法读取或超过检查上限", Toast.LENGTH_SHORT).show();
            return;
        }
        ParagraphPreview.show(this, paragraphChapterSource);
    }

    private void applySearchHighlights(){
        paragraphChapterSource = null;
        if(book==null||text==null)return;
        try {
            String original=loadChapterText(chapter);
            if (supportsPaging() && debugParagraphTools() && original.length() <= ParagraphInspection.MAX_INPUT_UNITS) paragraphChapterSource = original; else paragraphChapterSource = null;
            // 唯一注入点：本地可重排文本且用户主动开启时修复硬换行；
            // 关闭态由 ReflowUi 走 0.27.0 恒等路径（原文→简繁→缩进→标注→搜索→setText）。
            boolean reflowOn = paragraphReflowEnabled() && supportsTextViewParagraphReflow();
            boolean smartIndent = supportsPaging() && behavior(ReaderBehavior.Option.SMART_INDENT);
            projection = ReflowUi.project(original, reflowOn,
                    reflowOn || (supportsPaging() && behavior(ReaderBehavior.Option.COLLAPSE_BLANKS)),
                    supportsPaging() && behavior(ReaderBehavior.Option.REMOVE_TOP_BLANKS),
                    supportsPaging() ? replacementRules.rules() : java.util.Collections.emptyList());
            projectedSource = original;
            int indentChars = style.indentChars() > 0 ? style.indentChars() : smartIndent ? 2 : 0;
            int indentPx = indentPixels(text, indentChars);
            SpannableString marked = ReflowUi.renderWithReflow(projection,
                    style.convert, indentPx, readingRecords(AnnotationStore.SORT_TIME, -1), searchHits, chapter, activeMatch);
            ReaderTypographyUi.addParagraphSpacing(text, marked, style.paraSpacingSp(fontSize));
            CjkTypography.apply(marked, prefs.getBoolean(CjkTypography.PUNCT_COMPACT, false),
                    prefs.getBoolean(CjkTypography.CJK_LATIN_SPACE, false));
            text.setText(marked);
        } catch (Exception failure) {
            projection = null;
            projectedSource = null;
            text.setText("");
            Toast.makeText(this,"章节读取失败："+failure.getMessage(),Toast.LENGTH_LONG).show();
        }
    }

    private void moveMatch(int direction){
        // 双保险：任何未走 reopenTextIndex 的 spec 变化（如外部改 prefs）也不让旧命中猜跳。
        if(searchSpec!=null&&!TextIndexRegistry.stillValid(this,searchSpec)){
            searchHits=new ArrayList<>();activeMatch=-1;searchTruncated=false;searchSpec=null;updateSearchStatus();return;
        }
        if(restoring||searchFinding||searchHits.isEmpty())return;
        int index=activeMatch<0?0:(activeMatch+direction+searchHits.size())%searchHits.size();jumpToMatch(index);
    }

    private void jumpToMatch(int index){
        if(index<0||index>=searchHits.size())return;save();activeMatch=index;
        BookSearch.Hit hit=searchHits.get(index);requestedChapter=hit.chapter;requestedStart=hit.start;
        jumpToPosition(hit.chapter, hit.start, false, -1, Move.NEW);updateSearchStatus();
    }

    private void clearSearch(){
        if(searchFuture!=null)searchFuture.cancel(true);searchGeneration++;searchFinding=false;
        save();int offset=pendingOffset;boolean bottom=pendingBottom;float fraction=pendingLineFraction;
        searchQuery="";searchHits=new ArrayList<>();activeMatch=-1;searchTruncated=false;searchSpec=null;restoring=true;
        applySearchHighlights();updateSearchStatus();restore(offset,bottom,fraction);
    }

    private void restore(int offset, boolean bottom, float fraction) {
        restore(offset, bottom, fraction, -1, null, null);
    }

    private void restore(int offset, boolean bottom, float fraction, int targetPage,
                         TextJump replay, Runnable onPositioned) {
        pendingOffset = offset;
        pendingBottom = bottom;
        pendingLineFraction = fraction;
        final int generation = ++layoutGeneration;
        if (readestChrome != null) readestChrome.syncDynamicState();
        final TextView restoringText = text;
        restoringText.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (isDestroyed() || text != restoringText || generation != layoutGeneration) {
                    if (restoringText.getViewTreeObserver().isAlive())
                        restoringText.getViewTreeObserver().removeOnPreDrawListener(this);
                    return true;
                }
                Layout layout = text.getLayout();
                if (layout == null || text.isLayoutRequested() || scroll.getHeight() <= 0
                        || (horizontalPages && scrollContent.isLayoutRequested())) return true;
                restoringText.getViewTreeObserver().removeOnPreDrawListener(this);
                int pos = projection == null ? Math.max(0, Math.min(offset, text.length()))
                        : projection.displayOffset(offset, replay == null ? -1 : replay.displayOffset);
                int line = layout.getLineForOffset(pos);
                int lineHeight = Math.max(1, layout.getLineBottom(line) - layout.getLineTop(line));
                int y = pos == 0 && fraction == 0 ? 0 : text.getPaddingTop()
                        + layout.getLineTop(line) + Math.round(Math.max(0, Math.min(1, fraction)) * lineHeight);
                // A character anchor cannot encode the exact end-of-chapter viewport.
                // Keep this separately so progress does not jump back after reopening.
                if (bottom) y = Math.max(0, text.getHeight() - scroll.getHeight());
                if (horizontalPages) {
                    if (verticalReadingEnabled() && verticalText != null) {
                        int count = verticalText.verticalPageCount();
                        int pageHeight = Math.max(1, scroll.getHeight());
                        int[] bottoms = new int[count];
                        for (int i = 0; i < count; i++) bottoms[i] = (i + 1) * pageHeight;
                        readerPages = ReaderPaging.fromLineBottoms(bottoms, pageHeight, false);
                        pageIndex = targetPage >= 0 ? Math.min(targetPage, count - 1)
                                : bottom ? count - 1 : verticalText.verticalPageForOffset(pos);
                        pageAnchor = verticalText.verticalOffsetForPage(pageIndex);
                        verticalText.setVerticalPage(pageIndex);
                    } else {
                        int[] bottoms = new int[layout.getLineCount()];
                        for (int i = 0; i < bottoms.length; i++) bottoms[i] = layout.getLineBottom(i);
                        readerPages = ReaderPaging.fromLineBottoms(bottoms,
                                scroll.getHeight() - scrollContent.getPaddingTop()
                                        - text.getPaddingTop() - text.getPaddingBottom(),
                                behavior(ReaderBehavior.Option.RETAIN_LINE));
                        // 目标章可能与当前章长度、行高完全不同，按实际行边界取页首。
                        pageIndex = targetPage >= 0 ? Math.min(targetPage, readerPages.count() - 1)
                                : bottom ? readerPages.count() - 1 : readerPages.pageForLine(line);
                        int first = readerPages.firstLine(pageIndex);
                        pageAnchor = bottom || targetPage >= 0 ? layout.getLineStart(first) : pos;
                    }
                    showPageFrame(layout);
                    int enterDirection = enterPageDirection;
                    enterPageDirection = 0;
                    if (enterDirection != 0) {
                        int motionDirection = verticalReadingEnabled() ? -enterDirection : enterDirection;
                        scroll.enter(motionDirection, EinkMode.motionLevel(einkMode, pageMotion));
                    }
                } else {
                    enterPageDirection = 0;
                    scroll.scrollTo(0, y);
                }
                scroll.post(() -> {
                    if (isDestroyed() || text != restoringText || generation != layoutGeneration) return;
                    restoring = false;
                    // 分页模式下按比例恢复可能落在行中间（例如系统字体缩放变化后重开），
                    // 恢复结束后对齐到当前页的行首，避免首行被切掉半截。
                    if (horizontalPages && readerPages != null && text.getLayout() != null) {
                        showPageFrame(text.getLayout());
                    }
                    if (projection != null) {
                        if (replay != null) replay.restorePadding();
                        if (onPositioned != null) onPositioned.run();
                    }
                    save();
                    if ((projection == null || projection.text.isEmpty()) && readestChrome != null)
                        readestChrome.syncDynamicState();
                    if (readerSettingsSyncPending) syncReaderSettings();
                });
                return true;
            }
        });
        text.requestLayout();
    }

    /** 开书、重建目录和朗读交接共用同一落点；旧章末消失时从分界行开始显示。 */
    private void applyReadingAnchor(ReadingAnchor anchor) {
        AnchorResolver.Result resolved = ReaderCoordinator.resolveAnchor(anchor, book);
        chapter = resolved.chapterIndex;
        pendingOffset = resolved.chapterCharOffset;
        pendingBottom = resolved.atEnd;
        // 原来的比例属于旧末屏的首行，不能拿它裁掉合并后的第一行未读内容。
        pendingLineFraction = anchor.atEnd && !resolved.atEnd ? 0 : anchor.lineFraction;
    }

    /** 换书或重建索引后只更新百分比权重；原文字符起点由书籍索引统一持有。 */
    private void resetProgressModel() {
        progressModel = new ProgressModel(book);
        // 索引被替换后章号不再稳定，旧会话的章内偏移不可直接沿用。
        jumpHistory.clear();
        bookmarkTargets.clear();
    }

    /**
     * 按当前排版估算每屏字数：优先取真实正文布局（可见行数 × 平均每行字数），
     * 布局尚未生成时回退到默认值。字号 / 行距 / 页边距变化后会自动跟着变。
     */
    private int charsPerPage() {
        try {
            if (text != null && text.getLayout() != null && scroll != null && scroll.getHeight() > 0) {
                Layout layoutNow = text.getLayout();
                int lines = layoutNow.getLineCount();
                if (lines >= 2) {
                    int lineHeight = layoutNow.getLineBottom(1) - layoutNow.getLineTop(1);
                    if (lineHeight > 0) {
                        int visibleLines = Math.max(1, scroll.getHeight() / lineHeight);
                        int sample = Math.min(lines, 80);
                        long chars = 0;
                        for (int i = 0; i < sample; i++) {
                            chars += layoutNow.getLineEnd(i) - layoutNow.getLineStart(i);
                        }
                        int avg = (int) (chars / sample);
                        if (avg > 0) return Math.max(1, avg * visibleLines);
                    }
                }
            }
        } catch (Exception ignored) { /* 布局瞬时状态：回退到默认估算 */ }
        return BookPageEstimator.DEFAULT_CHARS_PER_PAGE;
    }

    /** 依据当前字符进度更新全局页码（不进锚点，布局变化后可重算）。 */
    private void updatePageNumbers(int offset, boolean atEnd) {
        if (book == null || book.size() == 0) {
            statusPage = 1;
            statusPageTotal = 1;
            return;
        }
        int per = charsPerPage();
        statusPageTotal = BookPageEstimator.totalPages(book.totalChars(), per);
        long prefix = SourceOffset.cumulative(book, chapter);
        int chapterChars = book.meta(chapter).charCount;
        statusPage = BookPageEstimator.pageAt(prefix, chapterChars, offset, atEnd, per);
        if (statusPage > statusPageTotal) statusPage = statusPageTotal;
    }

    /** 滚动中页头、进度面板和迷你状态共用同一份估算文案，页码未变时不重复格式化。 */
    private int displayedPage = -1, displayedPageTotal = -1;
    private String displayedPageLabel;
    private String globalPageLabel() {
        if (displayedPage != statusPage || displayedPageTotal != statusPageTotal) {
            displayedPage = statusPage;
            displayedPageTotal = statusPageTotal;
            displayedPageLabel = getString(R.string.reader_progress_estimate, statusPage, statusPageTotal);
        }
        return displayedPageLabel;
    }

    private void save() {
        savePosition(false);
    }

    /**
     * 持久进度仍保存原文位置，同时返回本次采样的显示字符偏移供会话快照使用（不可用为 -1）。
     * 滚动期间跳过与本次位移无关的书签查询和排版刷新。
     */
    private int savePosition(boolean scrollOnly) {
        if (book == null || text == null || restoring || text.getLayout() == null) return -1;
        Layout layout = text.getLayout();
        int y = Math.max(0, scroll.getScrollY() - text.getPaddingTop());
        int line = layout.getLineForVertical(y);
        int current = layout.getLineStart(line);
        if (horizontalPages && readerPages == null) return -1;
        if (verticalReadingEnabled() && verticalText != null) {
            pageIndex = Math.max(0, Math.min(verticalText.verticalPageCount() - 1, pageIndex));
            current = verticalText.verticalOffsetForPage(pageIndex);
            pendingLineFraction = 0;
            pendingBottom = pageIndex + 1 >= verticalText.verticalPageCount();
        } else if (horizontalPages) {
            // Preserve the raw character within this page across layout changes until a real page turn.
            current = pageAnchor;
            pendingLineFraction = 0;
            pendingBottom = false;
        } else {
            pendingLineFraction = Math.max(0, Math.min(1, (y - layout.getLineTop(line))
                    / (float) Math.max(1, layout.getLineBottom(line) - layout.getLineTop(line))));
            pendingBottom = text.getHeight() > 0 && scroll.getHeight() > 0
                    && scroll.getScrollY() + scroll.getHeight() >= text.getHeight() - Ui.dp(this, 4);
        }
        if (projection == null || projection.text.isEmpty()) return -1;
        int displayOffset = current;
        current = projection.sourceOffset(current);
        pendingOffset = current;
        LazyChapterBook.Section section=book.meta(chapter);
        int effective=pendingBottom?section.charCount:current;
        // 滚动时直接查本次索引的字符起点；没有原文坐标的格式仍由章节标识恢复。
        long source = section.sourceStart >= 0 ? SourceOffset.of(book, chapter, effective) : -1;
        ReadingAnchor anchor=ReadingAnchor.text(section.chapterKey,chapter,section.spineIndex,
                source,effective,pendingBottom,pendingLineFraction);
        // 横排持久化仍使用页内字符锚点；进度显示只在实际末页/末屏才到 100%。
        boolean end = chapter == book.size() - 1 && (horizontalPages
                ? pageIndex + 1 == readerPages.count() : !scroll.canScrollVertically(1));
        int percent = end ? 100 : Math.min(99, progressModel.percent(chapter, current, pendingBottom));
        SharedPreferences.Editor position = prefs.edit().putInt("chapter_" + id, chapter).putInt("offset_" + id, current)
                .putBoolean("bottom_" + id, pendingBottom).putFloat("lineFraction_" + id, pendingLineFraction)
                .putInt("progress_" + id, percent).putString("anchor_" + id,anchor.serialize());
        if (section.sourceStart >= 0) position.putInt("text_layout_version_" + id, 1);
        position.apply();
        String estimate = behavior(ReaderBehavior.Option.REMAINING_TIME)
                ? ReadingPace.chapterFooterLabel(section.charCount - effective, 400) : "";
        statusPercent = percent;
        statusEstimate = estimate;
        updatePageNumbers(effective, pendingBottom || end);
        if (chapterLabel != null && !downloadingChapters.contains(chapter)) {
            String header = chapterName(chapter) + "  ·  第 " + (chapter + 1) + " / "
                    + book.size() + " 章" + (onlineBook ? "" : "  ·  " + globalPageLabel());
            if (!android.text.TextUtils.equals(header, chapterLabel.getText())) chapterLabel.setText(header);
        }
        progress.setText(globalPageLabel() + "  ·  " + percent + "%"
                + (horizontalPages && readerPages != null
                   ? "  ·  本章 " + (pageIndex + 1) + "/" + readerPages.count() : "")
                + (estimate.isEmpty() ? "" : "  ·  " + estimate));
        updateMiniStatus();
        if (readestChrome != null) {
            if (scrollOnly) readestChrome.syncScrollProgress();
            else readestChrome.syncDynamicState();
        }
        return displayOffset;
    }

    private boolean supportsPaging() { return isTextFormat() && !onlineBook; }

    /** MOBI-family reflowable text also uses the native vertical grid; fixed-layout and online views do not. */
    private boolean supportsVerticalReading() {
        String format = currentRecord == null ? "" : currentRecord.format;
        return !onlineBook && org.openleaf.reader.core.ReaderFormatCapabilities
                .supportsNativeVerticalText(format);
    }

    private boolean verticalReadingEnabled() {
        return style != null && style.vertical && supportsVerticalReading();
    }

    /** Keep the old horizontal-page preference scoped to TXT/MD while allowing vertical MOBI paging. */
    private boolean usesPagedLayout() {
        return (supportsPaging() && prefs.getBoolean("readerHorizontalPages", false))
                || verticalReadingEnabled();
    }

    private void syncPageScrollRange() {
        // Allow the final short page to start at its own line rather than clamping to the previous page.
        int reserve = horizontalPages && !verticalReadingEnabled() ? scroll.getHeight() : 0;
        // Fullscreen and chrome visibility never change text coordinates.
        int top = 0;
        if (scrollContent.getPaddingBottom() != reserve || scrollContent.getPaddingTop() != top) {
            scrollContent.setPadding(0, top, 0, reserve);
        }
    }

    private void refreshPageControls() {
        if (previousRead == null || nextRead == null) return;
        boolean hasPrevious = chapter > 0 || (readerPages != null && pageIndex > 0);
        boolean hasNext = book != null && (chapter + 1 < book.size()
                || (readerPages != null && pageIndex + 1 < readerPages.count()));
        // v4-A：翻章按钮为图标「‹ / ›」，只更新无障碍文案与可用态，不覆写字形。
        previousRead.setContentDescription(horizontalPages ? "上一页" : "上一章");
        nextRead.setContentDescription(horizontalPages ? "下一页" : "下一章");
        previousRead.setEnabled(!horizontalPages || hasPrevious);
        nextRead.setEnabled(!horizontalPages || hasNext);
    }

    private void showPageFrame(Layout layout) {
        if (verticalReadingEnabled() && verticalText != null) {
            verticalText.setVerticalPage(pageIndex);
            pageAnchor = verticalText.verticalOffsetForPage(pageIndex);
            scroll.scrollTo(0, 0);
            scroll.frame(0, Math.max(1, scroll.getHeight()), pageIndex > 0 || chapter > 0,
                    pageIndex + 1 < verticalText.verticalPageCount() || chapter + 1 < book.size());
            refreshPageControls();
            return;
        }
        int first = readerPages.firstLine(pageIndex);
        int end = readerPages.endLine(pageIndex);
        int offsetTop = scrollContent.getPaddingTop() + text.getPaddingTop();
        int pageTop = Math.min(offsetTop, Math.max(0, scroll.getHeight() - 1));
        scroll.scrollTo(0, offsetTop + layout.getLineTop(first) - pageTop);
        // Clip both sides of the page so neighboring lines cannot draw into the margins.
        int bottom = pageTop + layout.getLineBottom(end - 1) - layout.getLineTop(first);
        scroll.frame(pageTop, bottom, pageIndex > 0 || chapter > 0,
                pageIndex + 1 < readerPages.count() || chapter + 1 < book.size());
        refreshPageControls();
    }

    private void turnFromFooter(int direction) {
        if (horizontalPages) turnPage(direction);
        else move(direction);
    }

    private boolean turnPage(int direction) {
        if (!horizontalPages || restoring || readerSelectionActive || readerPages == null || book == null)
            return false;
        int pageCount = verticalReadingEnabled() && verticalText != null
                ? verticalText.verticalPageCount() : readerPages.count();
        int next = pageIndex + direction;
        int motion = EinkMode.motionLevel(einkMode, pageMotion);
        if (next < 0 || next >= pageCount) {
            int target = chapter + direction;
            if (target < 0 || target >= book.size()) return false;
            scroll.preparePaperTurn(motion, paperColor);
            save();
            noteInteraction();
            chapter = target;
            enterPageDirection = direction;
            showChapter(0, direction < 0, 0);
        } else {
            // 布局未稳定时不提交页码，避免返回失败但内部页码已前进。
            Layout layout = verticalReadingEnabled() ? null : text.getLayout();
            if (!verticalReadingEnabled() && (layout == null || text.isLayoutRequested())) return false;
            scroll.preparePaperTurn(motion, paperColor);
            pageIndex = next;
            if (verticalReadingEnabled() && verticalText != null) {
                pageAnchor = verticalText.verticalOffsetForPage(next);
                verticalText.setVerticalPage(next);
                showPageFrame(text.getLayout());
            } else {
                pageAnchor = layout.getLineStart(readerPages.firstLine(next));
                showPageFrame(layout);
            }
            scroll.enter(verticalReadingEnabled() ? -direction : direction, motion);
            save();
            noteInteraction();
        }
        return true;
    }

    private void setHorizontalPages(boolean next) {
        if (book == null || !supportsPaging() || restoring) return;
        boolean effective = (supportsPaging() && next) || verticalReadingEnabled();
        prefs.edit().putBoolean("readerHorizontalPages", next).apply();
        if (horizontalPages == effective) return;
        save();
        int anchor = pendingOffset;
        float fraction = pendingLineFraction;
        boolean bottom = pendingBottom;
        restoring = true;
        horizontalPages = effective;
        readerPages = null;
        scroll.setPaged(effective);
        scroll.setVerticalScrollBarEnabled(!effective);
        syncPageScrollRange();
        setChromeVisible(true);
        refreshPageControls();
        restore(anchor, bottom, fraction);
    }

    private void move(int direction) { move(direction, false); }

    private void move(int direction, boolean atBottom) {
        if (book == null || restoring) return;
        int next = chapter + direction;
        if (next < 0 || next >= book.size()) {
            Toast.makeText(this, direction < 0 ? "已经是第一章" : "已经是最后一章", Toast.LENGTH_SHORT).show();
            return;
        }
        save();
        chapter = next;
        showChapter(0, atBottom, 0);
    }

    /** 仅过滤目录标题；定位当前章不改变正文的阅读位置。 */
    private void contents() {
        if (book == null) return;
        List<org.openleaf.reader.core.MobiChapters.TocEntry> bookToc = book.toc();
        if (!bookToc.isEmpty()) {
            publicationContents(bookToc);
            return;
        }
        boolean darkPaper = (Color.red(paperColor) * 299 + Color.green(paperColor) * 587 + Color.blue(paperColor) * 114) / 1000 < 128;
        final String bookTitle = currentRecord != null && currentRecord.title != null && !currentRecord.title.isEmpty()
                ? currentRecord.title
                : (getIntent().getStringExtra("title") != null ? getIntent().getStringExtra("title") : "目录");
        String fmt = currentRecord != null && currentRecord.format != null ? currentRecord.format.toUpperCase(Locale.ROOT) : "TXT";
        final String bookSubtitle = fmt + " · 共 " + book.size() + " 章";
        LazyChapterBook directory = book;
        ReadestReaderChrome.showTocSheet(this, darkPaper, einkMode, new ReadestReaderChrome.TocHost() {
            @Override public String getBookTitle() { return bookTitle; }
            @Override public String getBookSubtitle() { return bookSubtitle; }
            @Override public int getCurrentChapterIndex() { return chapter; }
            @Override public String getCurrentPositionBadge() {
                if (horizontalPages && readerPages != null && readerPages.count() > 0) {
                    return (chapter + 1) + " · " + (pageIndex + 1) + "/" + readerPages.count();
                }
                return String.valueOf(chapter + 1);
            }
            @Override public int getChapterCount() { return book == null ? 0 : book.size(); }
            @Override public String getChapterTitle(int index) { return chapterName(index); }
            @Override public String getChapterBadge(int index) { return String.valueOf(index + 1); }
            @Override public boolean isTextFormat() { return ReaderActivity.this.isTextFormat(); }
            @Override public void onSelectChapter(int index) {
                if (book != directory || index < 0 || index >= book.size()) return;
                jumpToPosition(index, 0, false, -1, Move.NEW);
            }
            @Override public void onOpenBookDetail() {
                startActivity(new Intent(ReaderActivity.this, BookDetailActivity.class).putExtra("bookId", id));
            }
            @Override public void onOpenChapterRules() { openChapterRuleSettings(); }
            @Override public List<AnnotationStore.Record> listAnnotations(boolean bookmarksOnly) {
                List<AnnotationStore.Record> all = readingRecords(AnnotationStore.SORT_TIME, -1);
                List<AnnotationStore.Record> out = new ArrayList<>();
                for (AnnotationStore.Record r : all) {
                    boolean isBm = AnnotationStore.isBookmark(r);
                    if (bookmarksOnly == isBm) out.add(r);
                }
                return out;
            }
            @Override public void onSelectRecord(AnnotationStore.Record record) {
                jumpToRecord(record, directory);
            }
            @Override public void onAddQuickBookmark() { toggleQuickBookmark(); }
        });
    }

    /** 旧版对话框目录保留为内部备选（未使用）。 */
    @SuppressWarnings("unused")
    private void legacyContentsDialog() {
        final boolean textFormat = isTextFormat();
        final int total = book.size();
        final String[] titles = new String[total];
        for (int i = 0; i < total; i++) titles[i] = chapterName(i);
        final List<ChapterOutline.Node> nodes = ChapterOutline.build(java.util.Arrays.asList(titles));
        final int[] visible = ChapterOutline.visible(nodes, null);

        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 12);
        final boolean[] chapterOutline = {false};
        Button outlineMode = null;
        if (textFormat) {
            outlineMode = Ui.linkButton(this, "本章提纲", () -> {}, "切换本地提纲与全书目录");
            panel.addView(outlineMode, new LinearLayout.LayoutParams(-2, -2));
        }
        final EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("输入章节标题关键词");
        search.setContentDescription("目录搜索框");
        panel.addView(search, new LinearLayout.LayoutParams(-1, -2));
        final TextView matchStatus = Ui.text(this, "", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        final ListView list = new ListView(this);
        list.setContentDescription("章节列表");
        final List<Integer> rowMapping = new ArrayList<>();
        if (textFormat) {
            LinearLayout statusRow = Ui.row(this);
            matchStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            statusRow.addView(matchStatus, Ui.weight());
            statusRow.addView(Ui.secondaryToken(this, "定位当前章", () -> {
                if (search.length() > 0) search.setText("");
                int row = rowMapping.indexOf(chapter);
                if (row >= 0) list.setSelection(row);
            }, "在目录列表中定位当前章"));
            panel.addView(statusRow);
        }
        final TocFastScroller fastScroll = new TocFastScroller(list, textFormat ? 0 : 1, null);
        int listHeight = Math.min(380, getResources().getConfiguration().screenHeightDp / 2);
        panel.addView(fastScroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, listHeight)));

        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle("目录")
                .setView(panel).setNegativeButton("关闭", null);
        if (textFormat) builder.setNeutralButton("章节识别规则…", (d, which) -> {
            d.dismiss();
            openChapterRuleSettings();
        });
        final AlertDialog dialog = builder.create();
        final Runnable refresh = () -> {
            final int current = chapter;
            if (chapterOutline[0]) {
                rowMapping.clear();
                List<String> labels = new ArrayList<>();
                labels.add("跳到本章开头");
                labels.addAll(org.openleaf.reader.core.LocalChapterExcerpt.extract(titles[current], projectedSource));
                if (labels.size() == 1) labels.add("本章暂无可提取的正文。");
                list.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
                    @Override public boolean areAllItemsEnabled() { return false; }
                    @Override public boolean isEnabled(int position) { return position == 0; }
                });
                fastScroll.setAvailable(false);
                return;
            }
            String query = search.getText().toString();
            int[] filtered = TocFilter.filterVisible(nodes, visible, query);
            int currentRow = TocFilter.positionOf(filtered, chapter);
            List<String> labels = new ArrayList<>();
            rowMapping.clear();
            if (!textFormat) {
                labels.add("章节识别规则…");
                rowMapping.add(-1);
            }
            for (int index : filtered) {
                if (index < 0 || index >= nodes.size()) continue;
                ChapterOutline.Node node = nodes.get(index);
                String indent = node.depth > 0 ? "　　" : "";
                labels.add(indent + node.title + (index == chapter ? "  ● 当前" : ""));
                rowMapping.add(index);
            }
            if (textFormat) matchStatus.setText(query.trim().isEmpty() ? "共 " + visible.length + " 章"
                    : filtered.length == 0 ? "未找到匹配章节"
                    : "匹配 " + filtered.length + " / " + visible.length + " 章");
            list.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels));
            fastScroll.setAvailable(search.length() == 0);
            if (currentRow >= 0) list.setSelection(currentRow + (textFormat ? 0 : 1));
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { refresh.run(); }
        });
        if (outlineMode != null) {
            final Button toggle = outlineMode;
            toggle.setOnClickListener(v -> {
                chapterOutline[0] = !chapterOutline[0];
                toggle.setText(chapterOutline[0] ? "全书目录" : "本章提纲");
                search.setVisibility(chapterOutline[0] ? View.GONE : View.VISIBLE);
                ((View) matchStatus.getParent()).setVisibility(chapterOutline[0] ? View.GONE : View.VISIBLE);
                if (chapterOutline[0]) {
                    android.view.inputmethod.InputMethodManager keyboard =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (keyboard != null) keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
                    search.clearFocus();
                }
                refresh.run();
            });
        }
        list.setOnItemClickListener((parent, view, position, row) -> {
            if (chapterOutline[0]) {
                if (position == 0) {
                    dialog.dismiss();
                    jumpToPosition(chapter, 0, false, -1, Move.NEW);
                }
                return;
            }
            if (position < 0 || position >= rowMapping.size()) return;
            int index = rowMapping.get(position);
            if (index < 0) { dialog.dismiss(); openChapterRuleSettings(); return; }
            if (!textFormat || index != chapter) {
                jumpToPosition(index, 0, false, -1, Move.NEW);
            }
            dialog.dismiss();
        });
        refresh.run();
        dialog.show();
    }

    /** 原书目录（如 MOBI NCX）：保留层级与原书顺序，按 (chapterIndex, charOffset) 精准跳转，不改动正文与既有进度。 */
    private void publicationContents(final List<org.openleaf.reader.core.MobiChapters.TocEntry> toc) {
        int currentOffset = pendingOffset;
        if (horizontalPages) {
            currentOffset = pageAnchor;
        } else if (text != null && text.getLayout() != null) {
            Layout layout = text.getLayout();
            int y = Math.max(0, scroll.getScrollY() - text.getPaddingTop());
            currentOffset = layout.getLineStart(layout.getLineForVertical(y));
        }
        int active = 0;
        for (int i = 0; i < toc.size(); i++) {
            org.openleaf.reader.core.MobiChapters.TocEntry entry = toc.get(i);
            if (entry.chapterIndex < chapter
                    || (entry.chapterIndex == chapter && entry.charOffset <= currentOffset)) {
                active = i;
            }
        }
        final int activeIndex = active;

        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 12);
        final EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("输入章节标题关键词");
        search.setContentDescription("目录搜索框");
        panel.addView(search, new LinearLayout.LayoutParams(-1, -2));
        final TextView matchStatus = Ui.text(this, "", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        final ListView list = new ListView(this);
        list.setContentDescription("章节列表");
        final List<Integer> rowMapping = new ArrayList<>();
        LinearLayout statusRow = Ui.row(this);
        matchStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(matchStatus, Ui.weight());
        statusRow.addView(Ui.secondaryToken(this, "定位当前章", () -> {
            if (search.length() > 0) search.setText("");
            int row = rowMapping.indexOf(activeIndex);
            if (row >= 0) list.setSelection(row);
        }, "在目录列表中定位当前章"));
        panel.addView(statusRow);
        final TocFastScroller fastScroll = new TocFastScroller(list, 0, null);
        int listHeight = Math.min(380, getResources().getConfiguration().screenHeightDp / 2);
        panel.addView(fastScroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, listHeight)));

        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("目录")
                .setView(panel).setNegativeButton("关闭", null).create();
        final Runnable refresh = () -> {
            String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            List<String> labels = new ArrayList<>();
            rowMapping.clear();
            for (int i = 0; i < toc.size(); i++) {
                org.openleaf.reader.core.MobiChapters.TocEntry entry = toc.get(i);
                if (!query.isEmpty() && !entry.title.toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
                StringBuilder label = new StringBuilder();
                int indentLevels = Math.min(entry.depth, 4);
                for (int d = 0; d < indentLevels; d++) label.append("　　");
                label.append(entry.title);
                if (i == activeIndex) label.append("  ● 当前");
                labels.add(label.toString());
                rowMapping.add(i);
            }
            matchStatus.setText(query.isEmpty() ? "共 " + toc.size() + " 项"
                    : rowMapping.isEmpty() ? "未找到匹配目录"
                    : "匹配 " + rowMapping.size() + " / " + toc.size() + " 项");
            list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
            fastScroll.setAvailable(search.length() == 0);
            int currentRow = rowMapping.indexOf(activeIndex);
            if (currentRow >= 0) list.setSelection(currentRow);
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { refresh.run(); }
        });
        list.setOnItemClickListener((parent, view, position, row) -> {
            if (position < 0 || position >= rowMapping.size()) return;
            org.openleaf.reader.core.MobiChapters.TocEntry target = toc.get(rowMapping.get(position));
            if (target.chapterIndex < 0 || target.chapterIndex >= book.size()) return;
            dialog.dismiss();
            jumpToPosition(target.chapterIndex, target.charOffset, false, -1, Move.NEW);
        });
        refresh.run();
        dialog.show();
    }

    /** 原始 TXT/MD 文本的编码覆盖与章节规则入口。 */
    private boolean isTextFormat() {
        String format = currentRecord == null ? "" : currentRecord.format;
        return org.openleaf.reader.core.ReaderFormatCapabilities
                .supportsTextEncodingAndChapterRules(format);
    }

    /** ReaderActivity 中普通文本呈现可安全修复硬换行；EPUB 与固定版式走各自渲染路径。 */
    private boolean supportsTextViewParagraphReflow() {
        String format = currentRecord == null ? "" : currentRecord.format;
        return !onlineBook && org.openleaf.reader.core.ReaderFormatCapabilities
                .supportsTextViewParagraphReflow(format);
    }

    /** P1-4 全局开关，默认关（0.27.0 渲染零回归）。 */
    private static final String PARAGRAPH_REFLOW_KEY = "paragraph_reflow";

    private boolean paragraphReflowEnabled() {
        return prefs.getBoolean(PARAGRAPH_REFLOW_KEY, false);
    }

    private int currentEncodingIndex() {
        int index = prefs.getInt("text_encoding_" + id, 0);
        return index < 0 || index > 4 ? 0 : index;
    }

    private Charset currentEncodingOverride(java.io.File source) {
        return encodingOverride(source, TextEncoding.fromIndex(currentEncodingIndex()));
    }

    /** 后台调用：UTF-16 按源文件实际 BOM 定 LE/BE；无 BOM 先按 LE（启发式）。 */
    private static Charset encodingOverride(java.io.File source, TextEncoding.Mode mode) {
        if (mode == TextEncoding.Mode.UTF_16) {
            byte[] prefix = new byte[2];
            int read = 0;
            try (java.io.InputStream in = new java.io.FileInputStream(source)) {
                while (read < prefix.length) {
                    int n = in.read(prefix, read, prefix.length - read);
                    if (n <= 0) break;
                    read += n;
                }
            } catch (Exception ignored) { /* 读不到前缀就按无 BOM 的 LE 处理 */ }
            return TextEncoding.resolveUtf16(prefix);
        }
        return TextEncoding.charsetOf(mode);
    }

    private String encodingModeLabel() {
        switch (TextEncoding.fromIndex(currentEncodingIndex())) {
            case UTF_8: return "UTF-8";
            case GB18030: return "GB18030";
            case UTF_16: return "UTF-16";
            case BIG5: return "Big5";
            case AUTO:
            default: return "自动检测";
        }
    }

    /** P1-3 设置入口：按书持久化覆盖值，重开书并恢复原位；仅 TXT/MD 生效。 */
    private void openEncodingSettings() {
        if (!isTextFormat()) {
            Toast.makeText(this, "文本编码仅对 TXT / MD 正文生效", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] options = {"自动检测（默认）", "UTF-8", "GB18030", "UTF-16", "Big5"};
        // material 主题下 setMessage() 会独占 contentPanel，把 setSingleChoiceItems 的列表挤出可视区；
        // 提示语并入 title（titlePanel 与 contentPanel 分离），保证 5 个选项真实可见可点。
        new AlertDialog.Builder(this)
                .setTitle("编码检测 / 乱码修复\n自动识别不准时选择编码重解码；源文件不变，阅读位置保留")
                .setSingleChoiceItems(options, currentEncodingIndex(), (d, which) -> {
                    d.dismiss();
                    reopenWithEncoding(which);
                })
                .setNegativeButton("取消", null).show();
    }

    private void reopenWithEncoding(int which) {
        reopenTextIndex(currentRule(), TextEncoding.fromIndex(which), false,
                () -> prefs.edit().putInt("text_encoding_" + id, which).apply());
    }

    /** P1-3：按书覆盖存在性标记；显式保守档（mode=0）与「无覆盖跟随全局」靠它区分。旧书不迁移。 */
    private boolean hasBookRuleOverride() {
        return id != null && prefs.contains("chapter_rule_override_" + id);
    }

    /**
     * 从一组 prefs 键还原章节规则。mode 0-3 走旧档位（不读 presets 键），mode 4 读组合键。
     * 三个 key 前缀相同、仅后缀不同，全局与按书传不同前缀即可，避免两套重复逻辑。
     */
    private ChapterRule ruleFromKeys(String suffix) {
        int mode = clampRuleMode(prefs.getInt("chapter_rule_mode" + suffix, 0));
        int presets = prefs.getInt("chapter_rule_presets" + suffix, 0);
        String custom = prefs.getString("chapter_rule_custom" + suffix, "");
        return ChapterRuleSet.fromStored(mode, presets, custom).rule();
    }

    /** 全局规则键只读，作为未覆盖书籍的默认值来源；按书应用绝不写全局键。 */
    private ChapterRule globalRule() {
        return ruleFromKeys("");
    }

    /** 从 reader prefs 构造当前章节规则；有按书覆盖读按书键，否则回落全局键。 */
    private ChapterRule currentRule() {
        if (!hasBookRuleOverride()) return globalRule();
        return ruleFromKeys("_" + id);
    }

    private void warnUnavailableRule(ChapterRule rule) {
        if (rule.hasUnavailableCustomPattern()) {
            Toast.makeText(this, "已保存的自定义正则在此版本不可用，当前目录按保守规则与已启用预设识别；可在章节识别规则中修改",
                    Toast.LENGTH_LONG).show();
        }
    }

    private static int clampRuleMode(int mode) {
        return mode < 0 || mode > 4 ? 0 : mode;
    }

    private int currentRuleMode() {
        String key = hasBookRuleOverride() ? "chapter_rule_mode_" + id : "chapter_rule_mode";
        return clampRuleMode(prefs.getInt(key, 0));
    }

    private int currentRulePresets() {
        String key = hasBookRuleOverride() ? "chapter_rule_presets_" + id : "chapter_rule_presets";
        return prefs.getInt(key, 0) & ChapterRule.PRESETS_ALL;
    }

    private String currentRuleCustom() {
        String key = hasBookRuleOverride() ? "chapter_rule_custom_" + id : "chapter_rule_custom";
        String custom = prefs.getString(key, "");
        return custom == null ? "" : custom;
    }

    /** 重建成功后才落按书覆盖：标记最后写，避免半事务状态。 */
    private void persistBookRule(ChapterRuleSet set) {
        prefs.edit()
                .putInt("chapter_rule_mode_" + id, ChapterRule.Mode.COMBO.ordinal())
                .putInt("chapter_rule_presets_" + id, set.mask())
                .putString("chapter_rule_custom_" + id, set.customRegex())
                .putBoolean("chapter_rule_override_" + id, true)
                .apply();
    }

    /** 恢复跟随全局：同样先重建成功，再删按书键；绝不写全局键。 */
    private void clearBookRule() {
        prefs.edit()
                .remove("chapter_rule_mode_" + id)
                .remove("chapter_rule_presets_" + id)
                .remove("chapter_rule_custom_" + id)
                .remove("chapter_rule_override_" + id)
                .apply();
    }

    /** 预设按钮文案：勾选态用实心圆点区分；示例附在名称后，便于用户预判命中面。 */
    private static String presetButtonLabel(ChapterRuleSet.Preset preset, boolean enabled) {
        return (enabled ? "● " : "○ ") + preset.name + "　" + preset.example;
    }

    private static void refreshPresetButtons(Button[] buttons, int mask) {
        for (int i = 0; i < buttons.length; i++) {
            ChapterRuleSet.Preset preset = ChapterRuleSet.PRESETS[i];
            buttons[i].setText(presetButtonLabel(preset, (mask & preset.bit) != 0));
        }
    }

    /** 章节规则设置：四档单选 + 自定义正则 + 实时命中预览 + 应用并重建目录。 */
    private void openChapterRuleSettings() {
        if (book == null) return;
        String format = currentRecord == null ? "" : currentRecord.format;
        if (!("txt".equals(format) || "md".equals(format))) {
            Toast.makeText(this, "章节识别规则仅对 TXT / MD 正文生效", Toast.LENGTH_SHORT).show();
            return;
        }
        // 初始勾选态：旧档位映射为固定预设组合；组合档直接读掩码。
        final int initialMode = currentRuleMode();
        final int initialMask;
        if (initialMode == ChapterRule.Mode.COMBO.ordinal()) {
            initialMask = currentRulePresets();
        } else {
            initialMask = ChapterRuleSet.fromStored(initialMode, 0, "").mask();
        }
        final int[] mask = {initialMask};
        final int[] sampleChapter = {0};
        final EditText regexInput = new EditText(this);
        regexInput.setSingleLine(true);
        regexInput.setHint("可选：自定义正则，例如 ^第\\d+章");
        // 旧 0/1/2 档不消费 custom 文本；仅自定义档(3)与组合档(4)预填，避免残留文本被意外激活。
        boolean customActive = initialMode == ChapterRule.Mode.CUSTOM.ordinal()
                || initialMode == ChapterRule.Mode.COMBO.ordinal();
        regexInput.setText(customActive ? currentRuleCustom() : "");
        regexInput.setContentDescription("自定义章节正则");
        final TextView validation = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        final AlertDialog[] dialogHolder = new AlertDialog[1];
        final ChapterRuleSet[] readySet = {null};

        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 18);
        panel.addView(Ui.text(this, "范围：仅本书　默认来自：全局规则", 13, Ui.color(this, UiTokens.Role.SECONDARY)));
        panel.addView(Ui.text(this, "保守规则始终启用；勾选下列预设放宽识别面。Android 仅支持简单正则。",
                12, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(panel, 8);
        final TextView preview = Ui.text(this, "命中预览：计算中…", 14, Ui.color(this, UiTokens.Role.SECONDARY));
        final TextView sampleLabel = Ui.text(this, "样本：第 1 章（源文件解码）", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        LinearLayout sampleRow = Ui.row(this);
        sampleRow.addView(sampleLabel, Ui.weight());
        sampleRow.addView(Ui.secondaryToken(this, "取其他章节作为样本", () -> {
            if (book == null || book.size() <= 1) return;
            sampleChapter[0] = (sampleChapter[0] + 1) % book.size();
            sampleLabel.setText(sampleChapter[0] == 0
                    ? "样本：第 1 章（源文件解码）"
                    : "样本：第 " + (sampleChapter[0] + 1) + " 章（当前索引缓存）");
            scheduleRulePreview(dialogHolder[0], preview, validation, readySet, mask[0],
                    regexInput.getText().toString(), sampleChapter[0]);
        }, "取其他章节作为章节规则样本"));
        panel.addView(sampleRow);
        Ui.gap(panel, 6);
        panel.addView(preview);
        Ui.gap(panel, 8);
        // 六个命名预设，逐条勾选；按钮文案带状态圆点，点击即切换并重算预览。
        final Button[] presetButtons = new Button[ChapterRuleSet.PRESETS.length];
        for (int i = 0; i < presetButtons.length; i++) {
            final ChapterRuleSet.Preset preset = ChapterRuleSet.PRESETS[i];
            presetButtons[i] = Ui.secondaryToken(this, presetButtonLabel(preset, (mask[0] & preset.bit) != 0), () -> {
                mask[0] ^= preset.bit;
                refreshPresetButtons(presetButtons, mask[0]);
                scheduleRulePreview(dialogHolder[0], preview, validation, readySet, mask[0],
                        regexInput.getText().toString(), sampleChapter[0]);
            }, "章节规则预设：" + preset.name);
            panel.addView(presetButtons[i], new LinearLayout.LayoutParams(-1, -2));
        }
        Ui.gap(panel, 8);
        panel.addView(regexInput, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(validation);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("章节识别规则（保守规则始终启用）")
                .setView(panel)
                .setPositiveButton("应用并重建目录", null)
                .setNeutralButton("恢复跟随全局", null)
                .setNegativeButton("取消", null)
                .create();
        dialogHolder[0] = dialog;
        dialog.setOnDismissListener(d -> cancelRulePreview());
        dialog.setOnShowListener(d -> {
            regexInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable s) {
                    scheduleRulePreview(dialog, preview, validation, readySet, mask[0],
                            s.toString(), sampleChapter[0]);
                }
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                ChapterRuleSet set = readySet[0];
                if (set == null) return;
                ChapterRule rule = set.rule();
                dialog.dismiss();
                rebuildIndexAndOutline(rule, () -> persistBookRule(set));
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (!hasBookRuleOverride()) {
                    dialog.dismiss();
                    Toast.makeText(this, "当前已跟随全局规则", Toast.LENGTH_SHORT).show();
                    return;
                }
                ChapterRule fallback = globalRule();
                dialog.dismiss();
                // 同样先重建成功，再删按书键；删除失败时本书继续使用原覆盖。
                rebuildIndexAndOutline(fallback, this::clearBookRule);
            });
            scheduleRulePreview(dialog, preview, validation, readySet, mask[0],
                    regexInput.getText().toString(), sampleChapter[0]);
        });
        dialog.show();
    }

    private void cancelRulePreview() {
        rulePreviewGeneration++;
        if (rulePreviewTask != null) rulePreviewHandler.removeCallbacks(rulePreviewTask);
        rulePreviewTask = null;
        if (rulePreviewFuture != null) rulePreviewFuture.cancel(true);
        rulePreviewFuture = null;
    }

    /** 先废弃旧结果，再防抖；编译和取样均不上 UI 线程，也不阻塞目录重建。 */
    private void scheduleRulePreview(AlertDialog dialog, TextView label, TextView validation,
                                     ChapterRuleSet[] readySet, int mask, String regex, int sampleChapterIndex) {
        cancelRulePreview();
        if (book == null || isFinishing() || isDestroyed() || !dialog.isShowing()) return;
        final int generation = rulePreviewGeneration;
        final LazyChapterBook sampleBook = book;
        final String bookId = id;
        final int sampleIndex = Math.max(0, Math.min(sampleChapterIndex, sampleBook.size() - 1));
        final TextEncoding.Mode encoding = TextEncoding.fromIndex(currentEncodingIndex());
        readySet[0] = null;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        validation.setText("");
        label.setText("命中预览：计算中…");
        rulePreviewTask = () -> {
            rulePreviewTask = null;
            rulePreviewFuture = rulePreviewWorker.submit(() -> {
                ChapterRuleSet probe = ChapterRuleSet.of(mask, regex);
                String error = probe.validateCustom(regex);
                ChapterRuleSet set = error == null ? probe : null;
                runOnUiThread(() -> {
                    if (!isRulePreviewCurrent(dialog, generation)) return;
                    readySet[0] = set;
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(set != null);
                    if (error != null) {
                        validation.setText(error);
                        label.setText("修正规则后查看预览");
                    }
                });
                if (set == null || Thread.currentThread().isInterrupted()) return;
                String sample;
                ChapterRule.Preview result;
                try {
                    if (sampleIndex == 0) {
                        BookStore store = new BookStore(this);
                        try (BookAccess access = store.open(store.find(bookId))) {
                            sample = TextChapterIndexer.readSample(access.file,
                                    encodingOverride(access.file, encoding), RULE_PREVIEW_SAMPLE_CHARS);
                        }
                    } else {
                        sample = sampleBook.head(sampleIndex, RULE_PREVIEW_SAMPLE_CHARS);
                    }
                    if (Thread.currentThread().isInterrupted()) return;
                    result = set.preview(sample, RULE_PREVIEW_MAX_LINES, 4);
                } catch (CancellationException cancelled) {
                    return;
                } catch (Exception failure) {
                    runOnUiThread(() -> {
                        if (isRulePreviewCurrent(dialog, generation)) label.setText("无法读取样本，建议换样本");
                    });
                    return;
                }
                runOnUiThread(() -> {
                    if (isRulePreviewCurrent(dialog, generation)) {
                        label.setText(formatRulePreview(result, set.hasCustom()));
                    }
                });
            });
        };
        rulePreviewHandler.postDelayed(rulePreviewTask, RULE_PREVIEW_DEBOUNCE_MS);
    }

    private boolean isRulePreviewCurrent(AlertDialog dialog, int generation) {
        return generation == rulePreviewGeneration && !isDestroyed() && !isFinishing() && dialog.isShowing();
    }

    /** 区分保守基线与预设/自定义新增；零命中只建议换样本，不宣称「全书无目录」。 */
    private static String formatRulePreview(ChapterRule.Preview result, boolean custom) {
        if (result.totalMatches == 0) return "当前样本未命中，建议换样本或继续用自动档";
        String addedLabel = custom ? "预设/自定义新增" : "预设新增";
        StringBuilder text = new StringBuilder();
        text.append("命中预览：保守规则命中 ").append(result.conservativeMatches)
                .append(" 行 / ").append(addedLabel).append(' ').append(result.addedMatches).append(" 行");
        text.append("\n示例（最多 4 条）：");
        for (String example : result.examples) text.append("\n· ").append(example);
        return text.toString();
    }

    private void rebuildIndexAndOutline(ChapterRule rule, Runnable onSuccess) {
        reopenTextIndex(rule, TextEncoding.fromIndex(currentEncodingIndex()), true, onSuccess);
    }

    /** 编码与规则只能由同一代请求提交；保留原来的源锚点和已提交设置直到打开成功。 */
    private void reopenTextIndex(ChapterRule rule, TextEncoding.Mode encoding, boolean rebuild,
                                 Runnable onSuccess) {
        if (book == null || currentRecord == null || id == null || isFinishing() || isDestroyed()) return;
        cancelIndexChange();
        cancelRulePreview();
        save();
        final int generation = indexGeneration;
        final String bookId = id;
        final long oldSourceStart = SourceOffset.cumulative(book, chapter);
        final ReadingAnchor savedAnchor = ReadingAnchor.parse(prefs.getString("anchor_" + id, null));
        indexDialog = new AlertDialog.Builder(this)
                .setTitle(rebuild ? "正在重建目录…" : "正在切换文本编码…")
                .setMessage("取消将保留当前目录和阅读位置。")
                .setNegativeButton("取消", null)
                .setOnCancelListener(d -> { if (generation == indexGeneration) cancelIndexChange(); })
                .create();
        indexDialog.setCanceledOnTouchOutside(false);
        indexDialog.show();
        indexDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> cancelIndexChange());
        indexFuture = worker.submit(() -> {
            LazyChapterBook opened = null;
            try {
                BookStore store = new BookStore(this);
                BookStore.Book record = store.find(bookId);
                try (BookAccess access = store.open(record)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    Charset override = encodingOverride(access.file, encoding);
                    String indexSha = store.sourceUri(record) == null ? null : store.storedHash(bookId);
                    String indexIdentity = indexSha != null
                            ? (bookId + ":" + indexSha)
                            : (bookId + ":" + access.file.length() + ":" + access.file.lastModified());
                    opened = LazyChapterBook.openCached(access.file, record.format, getCacheDir(), rule, override,
                            TextChapterIndexer.DEFAULT_RULE_MATCH_BUDGET_MS, indexIdentity);
                }
            } catch (Exception failure) {
                if (opened != null) opened.close();
                runOnUiThread(() -> {
                    if (generation != indexGeneration || isDestroyed() || isFinishing()) return;
                    finishIndexChange();
                    Toast.makeText(this, (rebuild ? "重建目录失败：" : "切换编码失败：") + failure.getMessage(),
                            Toast.LENGTH_LONG).show();
                });
                return;
            }
            final LazyChapterBook fresh = opened;
            if (Thread.currentThread().isInterrupted()) { fresh.close(); return; }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || generation != indexGeneration) {
                    fresh.close();
                    return;
                }
                finishIndexChange();
                book.close();
                book = fresh;
                onSuccess.run();
                // 索引身份变了就清掉旧搜索命中，保留 searchQuery 让用户知道上次搜了什么。
                if (searchSpec != null) {
                    TextIndexSpec current = TextIndexRegistry.current(this, id);
                    if (current == null || searchSpec.stale(current)) {
                        if (searchFuture != null) searchFuture.cancel(true);
                        searchGeneration++;
                        searchFinding = false;
                        searchHits = new ArrayList<>();
                        activeMatch = -1;
                        searchTruncated = false;
                        searchSpec = null;
                    } else {
                        searchSpec = current;
                    }
                }
                resetProgressModel();
                if (savedAnchor != null) {
                    applyReadingAnchor(savedAnchor);
                } else {
                    // 无存档锚点时只能还原原章起点，不能把旧视口的贴底状态带入新目录。
                    int[] fallback = SourceOffset.resolveClamped(book, oldSourceStart);
                    chapter = Math.max(0, fallback[0]);
                    pendingOffset = Math.max(0, fallback[1]);
                    pendingBottom = false;
                    pendingLineFraction = 0;
                }
                build();
                showChapter(pendingOffset, pendingBottom, pendingLineFraction);
                if (rebuild) save();
                Toast.makeText(this, rebuild ? "章节目录已按新规则重建，共 " + book.size() + " 章"
                                : "已按 " + encodingModeLabel() + " 重新打开，仍在原位置",
                        Toast.LENGTH_SHORT).show();
                warnUnavailableRule(rule);
            });
        });
    }

    private void finishIndexChange() {
        indexFuture = null;
        if (indexDialog != null) indexDialog.dismiss();
        indexDialog = null;
    }

    private void cancelIndexChange() {
        indexGeneration++;
        if (indexFuture != null) indexFuture.cancel(true);
        finishIndexChange();
    }

    private void addHighlightFromSelection(boolean withNote) {
        addHighlightFromSelection(withNote, null);
    }

    private void addHighlightFromSelection(boolean withNote, String forcedStyle) {
        if (book == null || text == null) return;
        int first = text.getSelectionStart(), second = text.getSelectionEnd();
        int start = Math.min(first, second), end = Math.max(first, second);
        if (start < 0 || end <= start) { Toast.makeText(this, "请先长按选择文字", Toast.LENGTH_SHORT).show(); return; }
        if (projection == null || projectedSource == null) return;
        int[] span = projection.sourceSpan(start, end);
        start = span[0]; end = span[1];
        if (end <= start || end > projectedSource.length()) return;
        String quote = projectedSource.substring(start, end);
        LazyChapterBook.Section section = book.meta(chapter);
        final AnnotationStore.Anchor anchor = new AnnotationStore.Anchor(chapter, start, end,
                section.spineIndex, annotationSourceOffset(chapter, start), quote);
        int defaultColor = prefs.getInt("annotColor", AnnotationStore.COLORS[0]);
        String defaultStyle = forcedStyle != null ? forcedStyle
                : prefs.getString("annotStyle", AnnotationStore.STYLE_HIGHLIGHT);
        if (!withNote) {
            prefs.edit().putString("annotStyle", defaultStyle).apply();
            boolean saved = annotations.insert(id, anchor, AnnotationStore.TYPE_HIGHLIGHT,
                    defaultColor, "", defaultStyle) != null;
            Toast.makeText(this, saved
                    ? (AnnotationStore.STYLE_UNDERLINE.equals(defaultStyle) ? "已添加下划线" : "已添加高亮")
                    : "标注保存失败", Toast.LENGTH_SHORT).show();
            if (saved) applySearchHighlights();
            return;
        }
        // 多看风格「划线与批注」弹窗：摘录预览 + 样式切换（高亮/下划线）+ 色板圆点 + 多行批注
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
        TextView quoteView = Ui.text(this, quote, 13, Ui.color(this, UiTokens.Role.SECONDARY));
        quoteView.setMaxLines(4);
        quoteView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        quoteCard.addView(quoteView, Ui.weight());
        panel.addView(quoteCard);
        Ui.gap(panel, 12);

        LinearLayout styleRow = Ui.row(this);
        styleRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button hlBtn = Ui.button(this, "高亮", () -> {});
        Button ulBtn = Ui.button(this, "下划线", () -> {});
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
                if (AnnotationStore.COLORS[i] == pickedColor[0]) {
                    gd.setStroke(Ui.dp(this, 2), Ui.color(this, UiTokens.Role.PRIMARY));
                }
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
            dots[i] = dot;
            colorRow.addView(dot, dlp);
        }
        syncColors.run();
        panel.addView(colorRow);
        Ui.gap(panel, 12);

        android.widget.EditText note = new android.widget.EditText(this);
        note.setHint("写下你的想法或批注（可留空）");
        note.setMinLines(2);
        note.setMaxLines(5);
        note.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        panel.addView(note);

        new AlertDialog.Builder(this).setTitle("划线与批注").setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    prefs.edit()
                            .putInt("annotColor", pickedColor[0])
                            .putString("annotStyle", pickedStyle[0])
                            .apply();
                    boolean saved = annotations.insert(id, anchor, AnnotationStore.TYPE_HIGHLIGHT, pickedColor[0],
                            note.getText().toString().trim(), pickedStyle[0]) != null;
                    Toast.makeText(this, saved ? "已保存划线与批注" : "标注保存失败", Toast.LENGTH_SHORT).show();
                    if (saved) applySearchHighlights();
                }).show();
    }

    private AiClient.Request beginAiRequest(AiClient.Settings settings, Runnable onCancelled) {
        cancelAiRequest(activeAiRequest);
        AiClient.Request request = new AiClient.Request(settings);
        activeAiRequest = request;
        onAiRequestCancelled = onCancelled;
        return request;
    }

    private void cancelAiRequest(AiClient.Request request) {
        if (request == null || request != activeAiRequest) return;
        Runnable onCancelled = onAiRequestCancelled;
        activeAiRequest = null;
        onAiRequestCancelled = null;
        request.cancel();
        if (aiFuture != null) aiFuture.cancel(true);
        aiFuture = null;
        onCancelled.run();
    }

    private boolean finishAiRequest(AiClient.Request request) {
        if (request != activeAiRequest) return false;
        if (isFinishing() || isDestroyed() || request.isCancelled()) {
            cancelAiRequest(request);
            return false;
        }
        activeAiRequest = null;
        onAiRequestCancelled = null;
        aiFuture = null;
        return true;
    }

    /** 0.67.0 选段对照翻译：逐次确认发送选段后翻译并支持中/英切换与复制，未配置时一键引导配置。 */
    private void translateSelection(String selected) {
        final String source = selected == null ? "" : selected.trim();
        if (source.isEmpty()) return;
        LinearLayout panel = Ui.column(this);
        int pad = Ui.dp(this, 18);
        panel.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 8));

        panel.addView(Ui.micro(this, "原文"));
        Ui.gap(panel, 4);
        TextView origView = Ui.text(this, source, 14, Ui.color(this, UiTokens.Role.SECONDARY));
        origView.setMaxLines(5);
        origView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        origView.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        origView.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 10, this));
        panel.addView(origView);
        Ui.gap(panel, 12);

        final String[] targetLang = { "简体中文" };
        final String[] lastResult = { "" };
        LinearLayout langRow = Ui.row(this);
        langRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        langRow.addView(Ui.micro(this, "译文"), Ui.weight());
        Button zhBtn = Ui.button(this, "译为中文", () -> {});
        Button enBtn = Ui.button(this, "译为英文", () -> {});
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, -2);
        btnLp.rightMargin = Ui.dp(this, 6);
        langRow.addView(zhBtn, btnLp);
        langRow.addView(enBtn);
        panel.addView(langRow);
        Ui.gap(panel, 6);

        TextView resultView = Ui.text(this, "", 15, Ui.color(this, UiTokens.Role.PRIMARY));
        resultView.setTextIsSelectable(true);
        resultView.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        resultView.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 10, this));
        panel.addView(resultView);

        final AiClient.Request[] dialogRequest = new AiClient.Request[1];
        final int sourceChapter = chapter;
        final LazyChapterBook sourceBook = book;
        Runnable runTranslate = () -> {
            cancelAiRequest(dialogRequest[0]);
            if (chapter != sourceChapter || book != sourceBook) {
                lastResult[0] = "";
                resultView.setText("当前章节已变更，请重新选择原文。");
                return;
            }
            zhBtn.setAlpha("简体中文".equals(targetLang[0]) ? 1.0f : 0.55f);
            enBtn.setAlpha("English".equals(targetLang[0]) ? 1.0f : 0.55f);
            AiClient.Settings settings = AiClient.snapshot(this);
            if (!settings.ready()) {
                lastResult[0] = "";
                resultView.setText("未配置 AI API（离线阅读与本地提纲不受影响）。\n点击下方「配置 AI API」或在「扩展 → AI 与离线模型」填入 OpenAI 兼容接口即可使用对照翻译。");
                return;
            }
            final String lang = targetLang[0];
            String excerpt = org.openleaf.reader.core.AiAssist.clipExcerpt(source,
                    org.openleaf.reader.core.AiAssist.TRANSLATION_UNITS);
            AiSendConfirmation.show(this, settings, "选段翻译为" + lang, excerpt, () -> {
                if (chapter != sourceChapter || book != sourceBook || !resultView.isAttachedToWindow()) return;
                AiClient.Request request = beginAiRequest(settings, () -> resultView.setText("已取消翻译。"));
                dialogRequest[0] = request;
                lastResult[0] = "";
                resultView.setText("正在翻译为" + targetLang[0] + "…");
                aiFuture = aiWorker.submit(() -> {
                    String translated = AiClient.translate(request, source, lang);
                    runOnUiThread(() -> {
                        if (!finishAiRequest(request)) return;
                        if (translated == null || translated.trim().isEmpty()) {
                            resultView.setText("翻译请求失败（请检查网络、接口地址或 API Key）。");
                        } else {
                            lastResult[0] = translated.trim();
                            resultView.setText(lastResult[0]);
                        }
                    });
                });
            });
        };
        zhBtn.setOnClickListener(v -> { targetLang[0] = "简体中文"; runTranslate.run(); });
        enBtn.setOnClickListener(v -> { targetLang[0] = "English"; runTranslate.run(); });
        // 打开对话框只显示原文，选定译入语言并核对接收方后才允许入队。
        resultView.setText(AiClient.ready(this) ? "请选择译入语言，确认发送后开始翻译。" : "未配置 AI API，请先配置。");

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("AI 对照翻译")
                .setView(panel)
                .setPositiveButton("关闭", null)
                .setNeutralButton("配置 AI API", (d, w) -> {
                    cancelAiRequest(dialogRequest[0]);
                    ExtensionScreen.showAiApiDialog(this);
                });
        builder.setNegativeButton("复制译文", (d, w) -> {
            if (lastResult[0].isEmpty()) {
                Toast.makeText(this, "暂无可复制的译文", Toast.LENGTH_SHORT).show();
                return;
            }
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("OpenLeaf 译文", lastResult[0]));
                Toast.makeText(this, "已复制译文", Toast.LENGTH_SHORT).show();
            }
        });
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(d -> cancelAiRequest(dialogRequest[0]));
        dialog.show();
    }

    /** 0.67.0 章节思维导图：零网络离线即刻生成 Markdown 树形导图，已配 AI API 时可一键深度提炼，支持复制 Markdown。 */
    private void showChapterMindMap() {
        String chapterTitle = chapterName(chapter);
        String source = projectedSource == null ? "" : projectedSource;
        String currentBook = book != null ? book.title() : "";
        final String[] currentMarkdown = { org.openleaf.reader.core.ChapterMindMap.buildLocalMarkdown(currentBook, chapterTitle, source) };

        LinearLayout panel = Ui.column(this);
        int pad = Ui.dp(this, 18);
        panel.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 8));

        TextView modeHint = Ui.micro(this, "当前：本地离线结构化导图（兼容 XMind / Markmap / Obsidian）");
        panel.addView(modeHint);
        Ui.gap(panel, 8);

        TextView treeView = Ui.text(this, org.openleaf.reader.core.ChapterMindMap.toTreePreview(currentMarkdown[0]),
                14, Ui.color(this, UiTokens.Role.PRIMARY));
        treeView.setTextIsSelectable(true);
        treeView.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        treeView.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 10, this));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(treeView);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, 260)));

        Ui.gap(panel, 10);
        Button aiBtn = Ui.secondaryToken(this,
                AiClient.ready(this) ? "AI 深度提炼导图" : "配置 AI API 以深度提炼",
                () -> {}, "使用 AI 提炼章节导图");
        final AiClient.Request[] dialogRequest = new AiClient.Request[1];
        final int sourceChapter = chapter;
        final LazyChapterBook sourceBook = book;
        aiBtn.setOnClickListener(v -> {
            if (chapter != sourceChapter || book != sourceBook) {
                modeHint.setText("当前章节已变更，请重新打开章节思维导图。");
                return;
            }
            AiClient.Settings settings = AiClient.snapshot(this);
            if (!settings.ready()) {
                ExtensionScreen.showAiApiDialog(this);
                return;
            }
            String input = org.openleaf.reader.core.AiAssist.mindMapInput(chapterTitle, source);
            AiSendConfirmation.show(this, settings, "章节标题与正文导图", input, () -> {
                if (chapter != sourceChapter || book != sourceBook || !aiBtn.isAttachedToWindow()) return;
                AiClient.Request request = beginAiRequest(settings, () -> {
                    aiBtn.setEnabled(true);
                    modeHint.setText("已取消 AI 请求，保留现有导图。");
                });
                dialogRequest[0] = request;
                aiBtn.setEnabled(false);
                modeHint.setText("正在通过 AI API 提炼章节思维导图…");
                aiFuture = aiWorker.submit(() -> {
                    String aiMd = AiClient.mindMap(request, chapterTitle, source);
                    runOnUiThread(() -> {
                        if (!finishAiRequest(request)) return;
                        aiBtn.setEnabled(true);
                        if (aiMd == null || aiMd.trim().isEmpty()) {
                            modeHint.setText("AI 请求失败，已保留本地离线导图。");
                        } else {
                            currentMarkdown[0] = aiMd.trim();
                            modeHint.setText("当前：AI 深度提炼导图（Markdown）");
                            treeView.setText(org.openleaf.reader.core.ChapterMindMap.toTreePreview(currentMarkdown[0]));
                        }
                    });
                });
            });
        });
        panel.addView(aiBtn);

        new AlertDialog.Builder(this)
                .setTitle("章节思维导图")
                .setOnDismissListener(d -> cancelAiRequest(dialogRequest[0]))
                .setView(panel)
                .setPositiveButton("关闭", null)
                .setNeutralButton("复制 Markdown", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("OpenLeaf 章节导图", currentMarkdown[0]));
                        Toast.makeText(this, "已复制 Markdown 导图", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private int annotSort = AnnotationStore.SORT_TIME;
    private int annotColorFilter = -1;
    private boolean annotCurrentChapterOnly = true;

    /** 阶段 3-A（T1=A'）：AI 单章摘要（用户自带 key、默认关、显式触发、失败降级规则式）。 */
    private void openChapterTools() {
        if (book == null || !supportsPaging()) return;
        String title = chapterName(chapter);
        java.util.List<String> excerpts = org.openleaf.reader.core.LocalChapterExcerpt.extract(title, projectedSource);
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < excerpts.size(); i++) {
            if (i > 0) body.append("\n\n");
            body.append(i + 1).append(". ").append(excerpts.get(i));
        }
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 18);
        panel.addView(Ui.text(this, title, 13, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(panel, 12);
        String content = excerpts.isEmpty() ? "本章暂无可提取的正文。" : body.toString();
        TextView outline = Ui.text(this, content, 16, Ui.color(this, UiTokens.Role.PRIMARY));
        outline.setTextIsSelectable(!excerpts.isEmpty());
        panel.addView(outline);
        ScrollView scrollable = new ScrollView(this);
        scrollable.addView(panel);
        new AlertDialog.Builder(this).setTitle("本地提纲").setView(scrollable)
                .setNeutralButton("联网摘要", (dialog, button) -> openAiPanel())
                .setPositiveButton("关闭", null).show();
    }

    private void openAiPanel() {
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 18);
        panel.addView(Ui.text(this, org.openleaf.reader.core.AiAssist.PRIVACY_NOTICE, 13, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(panel, 12);
        AiClient.Settings settings = AiClient.snapshot(this);
        final boolean[] on = {settings.enabled()};
        final Button[] toggle = new Button[1];
        toggle[0] = Ui.secondaryToken(this, "AI 摘要：" + (on[0] ? "开" : "关"), () -> {
            on[0] = !on[0];
            toggle[0].setText("AI 摘要：" + (on[0] ? "开" : "关"));
        }, "切换 AI 摘要");
        panel.addView(toggle[0]);
        final EditText keyField = new EditText(this);
        keyField.setHint("API key（换地址须重填，留空保留同地址密钥）");
        keyField.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(keyField);
        final EditText endpointField = new EditText(this);
        endpointField.setHint("接口地址（可自建兼容端点）");
        endpointField.setSingleLine(true);
        endpointField.setText(settings.endpoint());
        panel.addView(endpointField);
        panel.addView(Ui.secondaryToken(this, "清除已保存的 key", () -> {
            AiClient.clearKey(this); keyField.setText("");
            Toast.makeText(this, "已清除 API key", Toast.LENGTH_SHORT).show();
        }, "清除 API key"));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("AI 单章摘要（实验性）")
                .setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并预览摘要请求", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!AiClient.save(this, on[0], keyField.getText().toString(), endpointField.getText().toString())) {
                endpointField.setError("请输入有效的 HTTPS 接口地址");
                return;
            }
            dialog.dismiss();
            summarizeCurrentChapter();
        });
    }

    /** 请求当前章摘要；后台线程网络，UI 线程展示；失败/未开启降级到规则式首句。 */
    private void summarizeCurrentChapter() {
        final String head = text == null ? "" : text.getText().toString();
        final String ruleLead = org.openleaf.reader.core.DigestBuilder.lead(
                chapterName(chapter), head, org.openleaf.reader.core.DigestBuilder.DEFAULT_LEAD_CHARS);
        AiClient.Settings settings = AiClient.snapshot(this);
        if (!settings.ready()) {
            showAiResult("未开启或未提供 API key", "已在设置中保存；开启并填入 key 后可用。");
            return;
        }
        final int sourceChapter = chapter;
        final LazyChapterBook sourceBook = book;
        AiSendConfirmation.show(this, settings, "本章开头摘要",
                org.openleaf.reader.core.AiAssist.clipInput(head), () -> {
            if (chapter != sourceChapter || book != sourceBook) return;
            AlertDialog progress = new AlertDialog.Builder(this)
                    .setTitle("AI 摘要（本章）")
                    .setMessage("正在请求 AI 摘要…")
                    .setNegativeButton("取消请求", null).create();
            AiClient.Request request = beginAiRequest(settings, progress::dismiss);
            progress.setOnDismissListener(d -> cancelAiRequest(request));
            progress.show();
            progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> cancelAiRequest(request));
            aiFuture = aiWorker.submit(() -> {
                String result = AiClient.summarize(request, head);
                final String finalResult = result;
                final String fallback = org.openleaf.reader.core.AiAssist.fallback(ruleLead);
                runOnUiThread(() -> {
                    if (!progress.isShowing()) {
                        cancelAiRequest(request);
                        return;
                    }
                    if (!finishAiRequest(request)) return;
                    progress.dismiss();
                    if (finalResult != null && !finalResult.isEmpty())
                        showAiResult("AI 摘要（本章）", finalResult);
                    else
                        showAiResult("AI 不可用，已用规则式提要", fallback.isEmpty() ? "本章暂无可摘要内容。" : fallback);
                });
            });
        });
    }

    private void showAiResult(String title, String body) {
        TextView content = Ui.text(this, body, 14, Ui.color(this, UiTokens.Role.PRIMARY));
        content.setTextIsSelectable(true);
        Ui.pad(content, 18);
        new android.app.AlertDialog.Builder(this).setTitle(title).setView(content)
                .setPositiveButton("关闭", null).show();
    }

    private void showReadingRecords() {
        if (book == null) return;
        LinearLayout root = Ui.column(this);
        Ui.pad(root, 12);
        LinearLayout tabs = Ui.row(this);
        tabs.setBackground(recordPill(Ui.color(this, UiTokens.Role.SOFT), 0, Ui.dp(this, 10)));
        int tabPad = Ui.dp(this, 3);
        tabs.setPadding(tabPad, tabPad, tabPad, tabPad);
        root.addView(tabs);
        Ui.gap(root, 6);
        android.widget.FrameLayout content = new android.widget.FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, Ui.dp(this, 300), 1));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("本书阅读记录")
                .setView(root).setNegativeButton("关闭", null).create();
        Button marks = Ui.linkButton(this, "书签、标注与笔记", () -> {}, "书签、标注与笔记");
        Button reviews = Ui.linkButton(this, "书评", () -> {}, "书评");
        tabs.addView(marks, new LinearLayout.LayoutParams(0, -2, 2));
        tabs.addView(reviews, new LinearLayout.LayoutParams(0, -2, 1));
        Runnable styleTabs = () -> {
            styleRecordTab(marks, marks.isSelected());
            styleRecordTab(reviews, reviews.isSelected());
        };
        marks.setOnClickListener(v -> {
            marks.setSelected(true);
            reviews.setSelected(false);
            styleTabs.run();
            showAnnotations(dialog, content);
        });
        reviews.setOnClickListener(v -> {
            marks.setSelected(false);
            reviews.setSelected(true);
            styleTabs.run();
            showBookReviews(dialog, content);
        });
        dialog.show();
        marks.performClick();
    }

    private void styleRecordTab(Button tab, boolean active) {
        tab.setAllCaps(false);
        tab.setBackground(active
                ? recordPill(Ui.color(this, UiTokens.Role.SURFACE), Ui.color(this, UiTokens.Role.DIVIDER), Ui.dp(this, 8))
                : null);
        tab.setTextColor(Ui.color(this, active ? UiTokens.Role.ACCENT : UiTokens.Role.SECONDARY));
        tab.setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    private android.graphics.drawable.GradientDrawable recordPill(int fill, int stroke, int radiusPx) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(radiusPx);
        if (stroke != 0) bg.setStroke(Ui.dp(this, 1), stroke);
        return bg;
    }

    private void showBookReviews(AlertDialog dialog, android.widget.FrameLayout content) {
        LinearLayout panel = Ui.column(this);
        TextView loading = Ui.subtitle(this, "正在读取…");
        panel.addView(loading);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(panel);
        content.removeAllViews();
        content.addView(scroll, new android.widget.FrameLayout.LayoutParams(-1, -1));
        worker.execute(() -> {
            try {
                String review = new BookMetadataStore(this).get(id).review;
                List<IdeaStore.Idea> ideas = new IdeaStore(this).forBook(id);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !dialog.isShowing() || scroll.getParent() != content) return;
                    panel.removeAllViews();
                    panel.addView(Ui.title(this, "本地书评", 16));
                    addReviewText(panel, review.isEmpty() ? "还没有本地书评" : review, !review.isEmpty());
                    panel.addView(Ui.linkButton(this, "编辑书评", () -> {
                        dialog.dismiss();
                        startActivity(new Intent(this, BookDetailActivity.class).putExtra("bookId", id));
                    }, "编辑书评"));
                    Ui.gap(panel, 16);
                    panel.addView(Ui.title(this, "导入书评 · " + ideas.size() + " 篇", 16));
                    if (ideas.isEmpty()) addReviewText(panel, "本书没有单独保存的导入书评", false);
                    for (IdeaStore.Idea idea : ideas) {
                        Ui.gap(panel, 12);
                        panel.addView(Ui.title(this, idea.sharer.isEmpty() ? "未署名分享者" : idea.sharer, 15));
                        addReviewText(panel, idea.review, true);
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (dialog.isShowing() && !isDestroyed() && scroll.getParent() == content)
                        loading.setText("无法读取本书书评");
                });
            }
        });
    }

    private void addReviewText(LinearLayout panel, String value, boolean selectable) {
        TextView text = Ui.text(this, value, 15, Ui.color(this, UiTokens.Role.PRIMARY));
        text.setTextIsSelectable(selectable);
        panel.addView(text);
    }

    private void showAnnotations(AlertDialog dialog, android.widget.FrameLayout content) {
        if (book == null) return;
        LazyChapterBook directory = book;
        List<AnnotationStore.Record> allRecords = readingRecords(annotSort, annotColorFilter);
        final ArrayList<AnnotationStore.Record> records = new ArrayList<>();
        for (AnnotationStore.Record r : allRecords)
            if (!annotCurrentChapterOnly || r.anchor.chapter == chapter) records.add(r);
        ArrayList<String> labels = new ArrayList<>();
        labels.add("导出笔记（书评 / 标注 / 想法）");
        labels.add("导入标注（JSON）");
        labels.add(AnnotationLabels.filterSummary(annotSort, annotCurrentChapterOnly,
                annotColorFilter < 0 ? null : AnnotationStore.COLOR_NAMES[colorIndex(annotColorFilter)], "全部"));
        for (AnnotationStore.Record record : records) {
            labels.add(ReaderCoordinator.annotationRow(record.type, AnnotationStore.TYPE_BOOKMARK,
                    AnnotationStore.STYLE_UNDERLINE, AnnotationStore.STYLE_STRIKE, record.style,
                    record.anchor.quote, record.note, 18));
        }
        labels.add("+ 在当前位置添加书签");
        String[] types = new String[records.size()];
        String[] notes = new String[records.size()];
        for (int i = 0; i < records.size(); i++) {
            types[i] = records.get(i).type;
            notes[i] = records.get(i).note;
        }
        int[] counts = ReaderCoordinator.annotationCounts(types, notes, AnnotationStore.TYPE_BOOKMARK);
        dialog.setTitle("本书阅读记录（" + records.size() + " · 签" + counts[0]
                + "/标" + counts[1] + "/记" + counts[2] + "）");
        ListView list = new ListView(this);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
        content.removeAllViews();
        content.addView(list, new android.widget.FrameLayout.LayoutParams(-1, -1));
        list.setOnItemClickListener((parent, view, which, rowId) -> {
                    if (which == 2) { showAnnotFilters(() -> showAnnotations(dialog, content)); return; }
                    if (which == 0) { dialog.dismiss(); chooseExportNotes(); return; }
                    if (which == 1) { dialog.dismiss(); chooseImportNotes(); return; }
                    int index = which - 3;
                    if (index < records.size()) { dialog.dismiss(); editAnnotation(records.get(index), directory); return; }
                    LazyChapterBook.Section section = book.meta(chapter);
                    int at = Math.max(0, Math.min(pendingOffset, section.charCount));
                    AnnotationStore.Anchor anchor = new AnnotationStore.Anchor(chapter, at, at + 1,
                            section.spineIndex, annotationSourceOffset(chapter, at), "书签");
                    boolean saved = annotations.insert(id, anchor, AnnotationStore.TYPE_BOOKMARK,
                            0xFFFFB347, "", AnnotationStore.STYLE_HIGHLIGHT) != null;
                    Toast.makeText(this, saved ? "已添加书签" : "书签保存失败", Toast.LENGTH_SHORT).show();
                    if (saved) {
                        applySearchHighlights();
                        showAnnotations(dialog, content);
                    }
                });
    }

    private static int colorIndex(int color) {
        for (int i = 0; i < AnnotationStore.COLORS.length; i++) if (AnnotationStore.COLORS[i] == color) return i;
        return 0;
    }

    private void showAnnotFilters(Runnable refresh) {
        String[] options = {
                "排序：" + (annotSort == AnnotationStore.SORT_CHAPTER ? "按章节（点击改按时间）" : "按时间（点击改按章节）"),
                "范围：" + (annotCurrentChapterOnly ? "本章（点击改全书）" : "全书（点击改本章）"),
                "颜色筛选：" + (annotColorFilter < 0 ? "全部" : AnnotationStore.COLOR_NAMES[colorIndex(annotColorFilter)]) + "（点击切换）"
        };
        new AlertDialog.Builder(this).setTitle("标注筛选").setItems(options, (d, which) -> {
            if (which == 0) annotSort = ReaderCoordinator.annotationToggleSort(annotSort);
            else if (which == 1) annotCurrentChapterOnly = !annotCurrentChapterOnly;
            else annotColorFilter = ReaderCoordinator.annotationCycleColor(annotColorFilter, AnnotationStore.COLORS);
            refresh.run();
        }).setNegativeButton("返回", null).show();
    }

    private void editAnnotation(AnnotationStore.Record record, LazyChapterBook directory) {
        String[] actions = {"跳到此处", "改颜色：" + AnnotationStore.COLOR_NAMES[colorIndex(record.color)],
                "改样式：" + styleName(record.style), "编辑笔记", "删除"};
        new AlertDialog.Builder(this).setTitle(record.anchor.quote.isEmpty() ? "书签" : "标注详情")
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        jumpToRecord(record, directory);
                    } else if (which == 1) {
                        int next = (colorIndex(record.color) + 1) % AnnotationStore.COLORS.length;
                        annotations.update(record.id, null, AnnotationStore.COLORS[next], null);
                    } else if (which == 2) {
                        int idx = 0;
                        for (int i = 0; i < AnnotationStore.STYLES.length; i++)
                            if (AnnotationStore.STYLES[i].equals(record.style)) idx = i;
                        annotations.update(record.id, null, null, AnnotationStore.STYLES[(idx + 1) % AnnotationStore.STYLES.length]);
                    } else if (which == 3) {
                        android.widget.EditText note = new android.widget.EditText(this);
                        note.setText(record.note);
                        note.setHint("笔记内容");
                        new AlertDialog.Builder(this).setTitle("编辑笔记").setView(note)
                                .setNegativeButton("取消", null)
                                .setPositiveButton("保存", (dd, ww) -> annotations.update(record.id,
                                        note.getText().toString().trim(), null, null)).show();
                        return;
                    } else {
                        boolean removed = annotations.delete(record.id);
                        Toast.makeText(this, removed ? "已删除标注" : "删除失败，标注可能已不存在",
                                Toast.LENGTH_SHORT).show();
                    }
                    applySearchHighlights();
                }).setNegativeButton("取消", null).show();
    }

    private static String styleName(String style) {
        if (AnnotationStore.STYLE_UNDERLINE.equals(style)) return "下划线";
        if (AnnotationStore.STYLE_STRIKE.equals(style)) return "删除线";
        return "高亮";
    }

    private void chooseExportNotes() {
        String[] formats = {"JSON（可再导入）", "Markdown (.md)", "纯文本 (.txt)", "CSV（Excel，GBK）"};
        new AlertDialog.Builder(this).setTitle("导出笔记格式").setItems(formats, (d, which) -> {
            String format, ext, mime;
            switch (which) {
                case 1: format = "md"; ext = "md"; mime = "text/markdown"; break;
                case 2: format = "txt"; ext = "txt"; mime = "text/plain"; break;
                case 3: format = "csv"; ext = "csv"; mime = "text/csv"; break;
                default: format = "json"; ext = "json"; mime = "application/json"; break;
            }
            pendingExportFormat = format;
            String name = currentRecord == null ? "书籍" : currentRecord.title;
            name = name.replaceAll("[\\p{Cntrl}/\\\\:*?\"<>|]", "_").trim();
            if (name.length() > 60) name = name.substring(0, 60);
            if (name.isEmpty()) name = "书籍";
            try {
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        .putExtra(Intent.EXTRA_TITLE, name + "-notes." + ext), REQUEST_EXPORT_NOTES);
            } catch (android.content.ActivityNotFoundException unavailable) {
                Toast.makeText(this, "系统没有可用的文件选择器", Toast.LENGTH_SHORT).show();
            }
        }).setNegativeButton("取消", null).show();
    }

    private void chooseImportNotes() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), REQUEST_IMPORT_NOTES);
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "系统没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 应用排版参数到 TextView：行距、字距、对齐。段距与首行缩进在文本渲染时处理。 */
    private void applyTextStyle() {
        if (text == null) return;
        ReaderTypographyUi.apply(text, style, fontSize, sideSafeInsetPx());
        CjkTypography.strict(text, prefs.getBoolean(CjkTypography.STRICT_LINE_BREAK, false));
        switch (style.align) {
            case ReaderStyle.ALIGN_CENTER: text.setGravity(android.view.Gravity.CENTER_HORIZONTAL); break;
            case ReaderStyle.ALIGN_RIGHT: text.setGravity(android.view.Gravity.RIGHT); break;
            case ReaderStyle.ALIGN_JUSTIFY: text.setGravity(android.view.Gravity.FILL_HORIZONTAL); break;
            default: text.setGravity(android.view.Gravity.LEFT); break;
        }
        // 外部 CSS 的 TXT 子集在排版档位之后套用；启用才覆盖，关闭时保留档位设置
        if (ExternalCssStore.enabled(this)) {
            ExternalCssStore.applyToReader(this, text, fontSize);
            int ignored = ExternalCssStore.lastIgnored();
            if (cssStatus != null) cssStatus.setText(ignored > 0
                    ? "已忽略 " + ignored + " 条不支持的样式声明" : "");
        } else if (cssStatus != null) {
            cssStatus.setText(ExternalCssStore.rulesFor(this, id).isEmpty()
                    ? "" : "外部样式已关闭（规则仍在，可随时开启）");
        }
        updateStatusVisibility(); // v2.1：套用样式后按结果同步页脚状态行
        // 0.27.0：正文用户字体统一在此接入；跟随系统态不触碰 setTypeface。
        applyBodyFont();
        appliedFontSettingsKey = fontSettingsKey();
        if (verticalText != null) {
            verticalText.setVerticalStyle(verticalReadingEnabled(), style.lineSpacingMultiplier(),
                    style.letterSpacingEm(), style.align, style.indentChars(),
                    style.paraSpacingSp(fontSize) >= fontSize ? 1 : 0);
            if (scroll != null) verticalText.setVerticalViewportHeight(scroll.getHeight());
        }
    }

    /** 字体显示层唯一接入点：G0 老路径逐字保留，新世界才走解析器。 */
    private void applyBodyFont() {
        if (!fonts.libraryInitialized()) { fonts.applyTo(text); return; }
        applyBodyFontManaged();
    }

    /** 新世界渲染链：SYSTEM 绝对短路；其余分支只有这里对正文调用 setTypeface。 */
    private void applyBodyFontManaged() {
        if (text == null) return;
        List<Entry> entries = fonts.library();
        Result resolved = FontResolver.resolveEffective(fonts.mode(), fonts.globalFontId(),
                fonts.bookFontId(id), entries, fonts.legacyAvailable());
        if (resolved.clearBookKey) {
            prefs.edit().remove(FontResolver.bookKeyName(id)).apply();
        }
        // D4 契约（0.29.0 收尾明确）：SYSTEM = 清除显式自定义字体、回到 TextView 默认继承，
        // 而不是「保留上一个自定义 Typeface」。只作用于新世界路径；G0 老路径 fonts.applyTo(text)
        // 与 ReaderFonts.resolveBodyTypeface()/applyTo() 原方法体逐字不动，老用户零回归不受影响。
        if (resolved.kind == Kind.SYSTEM) {
            text.setTypeface(null);
            return;
        }
        if (resolved.kind == Kind.BUILTIN) {
            text.setTypeface(Typeface.DEFAULT);
            return;
        }
        String fontId = resolved.fontId;
        Typeface face = fonts.createTypeface(fontId);
        if (face == null) {
            fonts.markLibraryEntryInvalid(fontId);
            text.setTypeface(Typeface.DEFAULT);
            fonts.notifyFontDegradation("字体文件不可用，已恢复默认字体，请重新选择");
            return;
        }
        text.setTypeface(face);
    }

    private String fontModeLabel() {
        String label = ReaderFonts.describeMode(fonts.mode());
        if (fonts.mode() == ReaderFonts.MODE_USER && !fonts.userFileValid()) label += "（文件不可用）";
        return label;
    }

    /** 字体切换后立即重排正文，无需重开书（字体不依赖章节索引）。 */
    private void afterFontChange() {
        if (book == null || text == null) return;
        save();
        int anchor = pendingOffset;
        boolean bottom = pendingBottom;
        float fraction = pendingLineFraction;
        restoring = true;
        applyTextStyle();
        applySearchHighlights();
        restore(anchor, bottom, fraction);
    }

    /**
     * 字体管理对话框：顶部三态 + 收藏卡片（预览/重命名/设默认/删除/本书使用）
     * + 添加 + 按书单选 + 边界说明。首次进入时惰性迁移 legacy。
     */
    private void openFontSettings() {
        fonts.adoptLegacyIfNeeded(); // 用户主动入口，绝不放在 onCreate / 渲染路径。
        final int generation = ++fontPreviewGeneration;
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 14);

        LinearLayout sizeCard = Ui.groupCard(this);
        Ui.pad(sizeCard, 12);
        sizeCard.addView(Ui.text(this, "字号", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(sizeCard, 6);
        LinearLayout fontSizeRow = Ui.row(this);
        TextView fontSizeVal = Ui.text(this, fontSize + " sp", 16, Ui.color(this, UiTokens.Role.PRIMARY));
        fontSizeVal.setGravity(android.view.Gravity.CENTER);
        fontSizeRow.addView(Ui.secondaryToken(this, "−", () -> {
            changeTextOrTheme(() -> fontSize = Math.max(14, fontSize - 2), false);
            fontSizeVal.setText(fontSize + " sp");
        }, "字号减小"), Ui.weight());
        Ui.hgap(fontSizeRow, 8);
        fontSizeRow.addView(fontSizeVal, Ui.weight());
        Ui.hgap(fontSizeRow, 8);
        fontSizeRow.addView(Ui.secondaryToken(this, "＋", () -> {
            changeTextOrTheme(() -> fontSize = Math.min(40, fontSize + 2), false);
            fontSizeVal.setText(fontSize + " sp");
        }, "字号增大"), Ui.weight());
        sizeCard.addView(fontSizeRow, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(sizeCard, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 10);

        LinearLayout modeCard = Ui.groupCard(this);
        Ui.pad(modeCard, 12);
        modeCard.addView(Ui.text(this, "首选字体", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(modeCard, 6);
        LinearLayout modes = Ui.row(this);
        int mode = fonts.mode();
        Button sysBtn = Ui.secondaryToken(this, (mode == ReaderFonts.MODE_SYSTEM ? "● " : "○ ") + "系统",
                () -> { fonts.saveMode(ReaderFonts.MODE_SYSTEM); afterFontChange(); reopenFontSettings(); },
                "全局-跟随系统");
        Button builtBtn = Ui.secondaryToken(this, (mode == ReaderFonts.MODE_BUILTIN ? "● " : "○ ") + "默认",
                () -> { fonts.saveMode(ReaderFonts.MODE_BUILTIN); afterFontChange(); reopenFontSettings(); },
                "全局-内置默认");
        Button userBtn = Ui.secondaryToken(this, (mode == ReaderFonts.MODE_USER ? "● " : "○ ") + "收藏",
                () -> { fonts.saveMode(ReaderFonts.MODE_USER); afterFontChange(); reopenFontSettings(); },
                "全局-使用收藏字体");
        sysBtn.setSingleLine(true);
        builtBtn.setSingleLine(true);
        userBtn.setSingleLine(true);
        modes.addView(sysBtn, Ui.weight());
        Ui.hgap(modes, 6);
        modes.addView(builtBtn, Ui.weight());
        Ui.hgap(modes, 6);
        modes.addView(userBtn, Ui.weight());
        modeCard.addView(modes, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(modeCard, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 10);

        LinearLayout libCard = Ui.groupCard(this);
        Ui.pad(libCard, 12);
        libCard.addView(Ui.text(this, "收藏字体（点击卡片＝仅对本书使用）", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(libCard, 6);
        fontCardsContainer = Ui.column(this);
        libCard.addView(fontCardsContainer, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(libCard, 8);
        libCard.addView(Ui.secondaryToken(this, "＋ 添加字体（TTF / OTF）", this::launchFontPicker, "添加字体"),
                new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(libCard, 6);
        libCard.addView(Ui.secondaryToken(this, "仅对本书使用…", this::openBookFontDialog, "仅对本书使用"),
                new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(libCard, 6);
        libCard.addView(Ui.secondaryToken(this, "清除本书字体（回落全局）",
                () -> { fonts.clearBookFont(id); afterFontChange(); reopenFontSettings(); },
                "清除本书字体"), new LinearLayout.LayoutParams(-1, -2));
        panel.addView(libCard, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 8);
        panel.addView(Ui.text(this,
                "仅对 TXT/MD 正文生效；字体为你自带，OpenLeaf 不内置、不下载字体。跟随系统时按书字体不生效。",
                12, Ui.color(this, UiTokens.Role.SECONDARY)));

        ScrollView panelScroll = new ScrollView(this);
        panelScroll.addView(panel);
        fontDialog = new AlertDialog.Builder(this).setTitle("字体管理")
                .setView(panelScroll).setNegativeButton("关闭", null).create();
        fontDialog.setOnDismissListener(dialog -> {
            if (generation != fontPreviewGeneration) return;
            previewCache.clear();
            fontDialog = null;
            fontCardsContainer = null;
            fontPreviewGeneration++;
        });
        fontDialog.show();
        fontDialogEntries = fonts.library();
        refreshFontCards();
        preloadPreviews(fontDialogEntries);
    }

    /** 对话框内操作完成后重开，保证三态标记/卡片标记与 prefs 同步。 */
    private void reopenFontSettings() {
        if (fontDialog != null) fontDialog.dismiss();
        openFontSettings();
    }

    /** 用当前缓存重建卡片列表；缓存为空时先显示默认字形，worker 回来后再刷新一次。 */
    private void refreshFontCards() {
        if (fontCardsContainer == null || isDestroyed()) return;
        fontCardsContainer.removeAllViews();
        if (fontDialogEntries.isEmpty()) {
            fontCardsContainer.addView(Ui.text(this, "还没有收藏字体，点下方「添加字体」开始。", 13, Ui.color(this, UiTokens.Role.SECONDARY)));
            return;
        }
        String globalId = fonts.globalFontId();
        String bookFontId = fonts.bookFontId(id);
        for (final Entry entry : fontDialogEntries) {
            View card = fontUi.buildCard(this, entry, previewCache.get(entry.id),
                    globalId, bookFontId,
                    () -> {
                        fonts.setBookFont(id, entry.id);
                        afterFontChange();
                        reopenFontSettings();
                        Toast.makeText(this, "仅本书生效，其他书不变", Toast.LENGTH_SHORT).show();
                    },
                    () -> {
                        fonts.setGlobalDefault(entry.id);
                        afterFontChange();
                        reopenFontSettings();
                    },
                    () -> renameFontEntry(entry),
                    () -> confirmDeleteFont(entry));
            fontCardsContainer.addView(card, new LinearLayout.LayoutParams(-1, -2));
            Ui.gap(fontCardsContainer, 8);
        }
    }

    /** worker 按 id 预加载 Typeface（上限 20），只在 UI 线程写缓存并刷新卡片。 */
    private void preloadPreviews(final List<Entry> entries) {
        // 不在此处递增：与对话框共用同一个 generation，关闭时统一失效并清缓存。
        final int generation = fontPreviewGeneration;
        worker.execute(() -> {
            final Map<String, Typeface> loaded = new LinkedHashMap<>();
            final List<String> broken = new ArrayList<>();
            for (Entry entry : entries) {
                if (!FontLibrary.selectable(entry)) continue;
                Typeface face = fonts.createTypeface(entry.id); // D3：头校验失败返回 null
                if (face != null) loaded.put(entry.id, face);
                else broken.add(entry.id);
            }
            runOnUiThread(() -> {
                if (isDestroyed() || generation != fontPreviewGeneration) return;
                if (!broken.isEmpty()) {
                    // D3：已入库文件被损坏 → 持久置 valid=false，卡片立即灰化/禁用；
                    // 再走正文唯一渲染链，让降级 DEFAULT + 一次性提示立即生效。
                    for (String brokenId : broken) fonts.markLibraryEntryInvalid(brokenId);
                    fontDialogEntries = fonts.library();
                    applyBodyFont();
                }
                previewCache.clear();
                previewCache.putAll(loaded);
                refreshFontCards();
            });
        });
    }

    /** 按书单选项：跟随全局 + 仅 valid 的收藏字体；MODE_SYSTEM 下不生效的说明明示。 */
    private void openBookFontDialog() {
        fonts.adoptLegacyIfNeeded(); // 用户主动入口。
        final List<Entry> entries = new ArrayList<>();
        for (Entry entry : fonts.library()) {
            if (FontLibrary.selectable(entry)) entries.add(entry);
        }
        String[] names = new String[entries.size() + 1];
        names[0] = "跟随全局（清除本书覆盖）";
        for (int i = 0; i < entries.size(); i++) names[i + 1] = entries.get(i).name;
        // D2：material 主题下 setMessage 会独占 contentPanel 把 setItems 列表挤出，
        // 因此提示语并入 title，绝不与 setItems 同时使用 setMessage。
        new AlertDialog.Builder(this).setTitle("本书字体\n仅影响当前这本书，其他书仍用全局设置；重启后保持。跟随系统态下不应用自定义字体。")
                .setItems(names, (dialog, which) -> {
                    if (which == 0) fonts.clearBookFont(id);
                    else if (which <= entries.size()) fonts.setBookFont(id, entries.get(which - 1).id);
                    else return;
                    afterFontChange();
                    reopenFontSettings();
                    Toast.makeText(this, "仅本书生效，其他书不变", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("取消", null).show();
    }

    private void renameFontEntry(final Entry entry) {
        EditText input = new EditText(this);
        input.setText(entry.name);
        input.setSelection(input.getText().length());
        input.setContentDescription("重命名输入框-" + entry.name);
        new AlertDialog.Builder(this).setTitle("重命名字体")
                .setMessage("只改展示名，不改字体文件与内容。").setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    fonts.renameFont(entry.id, input.getText().toString());
                    reopenFontSettings();
                }).setNegativeButton("取消", null).show();
    }

    private void confirmDeleteFont(final Entry entry) {
        new AlertDialog.Builder(this).setTitle("删除字体")
                .setMessage("删除「" + entry.name + "」？引用它的书籍将回落全局字体。")
                .setPositiveButton("删除", (dialog, which) -> {
                    fonts.removeFont(entry.id);
                    previewCache.remove(entry.id);
                    afterFontChange();
                    reopenFontSettings();
                    Toast.makeText(this, "已删除，相关书籍已回落全局字体", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("取消", null).show();
    }

    private void launchFontPicker() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), REQUEST_PICK_FONT);
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "系统没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 从 SAF Uri 读取展示用文件名；读不到时回退到 Uri 末段。 */
    private String readDisplayName(android.net.Uri uri) {
        String fallback = uri.getLastPathSegment();
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Exception ignored) {
            // 部分提供器不支持 DISPLAY_NAME 列，回退到 Uri 末段即可。
        } finally {
            if (cursor != null) cursor.close();
        }
        return fallback;
    }

    /**
     * 0.57.0 P1-2 排版设置面板：所有改动先进 StyleDraft，只刷静态小样；
     * 仅点「应用」才一次性写 prefs 并重排一次，取消/返回/点外侧零写入。
     */
    private void openStyleSettings() {
        if (book == null || text == null) return;
        styleDraft = StyleDraft.from(style, paragraphReflowEnabled(), fontSize);
        if (styleDraft.indent() == 0 && supportsPaging() && behavior(ReaderBehavior.Option.SMART_INDENT)) {
            styleDraft.setIndent(ReaderStyle.INDENT.length - 1);
        }
        final AlertDialog[] dialogHolder = new AlertDialog[1];

        StylePanelViews views = new StylePanelViews();
        views.cjkOptions[0] = prefs.getBoolean(CjkTypography.PUNCT_COMPACT, false);
        views.cjkOptions[1] = prefs.getBoolean(CjkTypography.CJK_LATIN_SPACE, false);
        views.cjkOptions[2] = prefs.getBoolean(CjkTypography.STRICT_LINE_BREAK, false);
        stylePanelViews = views;
        TypographyPanel c = new TypographyPanel(this, paperColor, einkMode);
        LinearLayout panel = Ui.column(c);
        Ui.pad(panel, 14);

        views.presetTitle = Ui.text(c, "", 13, c.color(UiTokens.Role.SECONDARY));
        views.presetTitle.setContentDescription("当前预设");
        panel.addView(views.presetTitle);
        Ui.gap(panel, 8);
        LinearLayout density = Ui.groupCard(c);
        Ui.pad(density, 10);
        density.addView(c.label("排版密度"));
        Ui.gap(density, 6);
        android.widget.HorizontalScrollView presetScroll = new android.widget.HorizontalScrollView(this);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = Ui.row(c);
        views.presets = new Button[PRESET_NAMES.length];
        for (int i = 0; i < PRESET_NAMES.length; i++) {
            final int presetId = ReaderPresets.COMPACT + i; // 与 PRESET_NAMES 顺序一致
            views.presets[i] = Ui.secondaryToken(c, PRESET_NAMES[i], () -> {
                if (styleDraft == null) return;
                styleDraft.applyPreset(presetId);
                refreshStylePreview();
            }, "预设-" + PRESET_NAMES[i]);
            c.choice(views.presets[i], false);
            views.presets[i].setTextSize(13);
            views.presets[i].setSingleLine(true);
            // 常规手机宽度下尽量完整显示五项，大字体仍可横滑。
            views.presets[i].setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
            if (i > 0) Ui.hgap(presetRow, 4);
            presetRow.addView(views.presets[i], new LinearLayout.LayoutParams(-2, -2));
        }
        presetScroll.addView(presetRow);
        density.addView(presetScroll, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(density);
        Ui.gap(panel, 8);

        // 字号纳入草稿：−/＋ 各 ±2，clamp 与 settings() 的既有入口一致（14–40）。
        LinearLayout sizeRow = Ui.row(c);
        sizeRow.addView(Ui.secondaryToken(c, "−", () -> {
            if (styleDraft == null) return;
            styleDraft.setFontSize(Math.max(StyleDraft.MIN_FONT_SIZE, styleDraft.fontSize() - 2));
            refreshStylePreview();
        }, "字号减小"));
        sizeRow.setBackground(chromeCard(c));
        Ui.pad(sizeRow, 8);
        views.sizeValue = Ui.text(c, "", 19, c.color(UiTokens.Role.PRIMARY));
        views.sizeValue.setTypeface(Typeface.DEFAULT_BOLD);
        views.sizeValue.setGravity(android.view.Gravity.CENTER);
        views.sizeValue.setContentDescription("当前字号");
        sizeRow.addView(views.sizeValue, Ui.weight());
        sizeRow.addView(Ui.secondaryToken(c, "＋", () -> {
            if (styleDraft == null) return;
            styleDraft.setFontSize(Math.min(StyleDraft.MAX_FONT_SIZE, styleDraft.fontSize() + 2));
            refreshStylePreview();
        }, "字号增大"));
        LinearLayout sizeBox = Ui.column(c);
        sizeBox.addView(c.label("正文字号"));
        Ui.gap(sizeBox, 4);
        sizeBox.addView(sizeRow);
        panel.addView(sizeBox);
        Ui.gap(panel, 8);

        // 静态小样：紧凑 4 行预览，避免大段重排卡顿并把微调项挤出首屏。
        VerticalTextView preview = new VerticalTextView(this);
        preview.setText(STYLE_SAMPLE_TEXT);
        preview.setTextSize(styleDraft.fontSize());
        preview.setTextColor(c.color(UiTokens.Role.PRIMARY));
        views.preview = preview;
        views.preview.setMaxLines(4);
        views.preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        views.preview.setContentDescription("排版小样预览");
        LinearLayout previewBox = Ui.column(c);
        Ui.pad(previewBox, 10);
        previewBox.setBackground(chromeCard(c));
        previewBox.addView(c.label("效果预览"));
        Ui.gap(previewBox, 6);
        preview.setBackground(Ui.borderedCard(c, c.color(UiTokens.Role.SOFT), c.color(UiTokens.Role.DIVIDER), 12));
        previewBox.addView(views.preview, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(previewBox, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 8);

        // 点击与拖动都按最终状态更新；刷新小样回填相同值时不再触发重算。
        views.reflow = new android.widget.Switch(c);
        views.reflow.setContentDescription("段落重排开关");
        views.reflow.setBackground(chromeCard(c));
        views.reflow.setMinHeight(Ui.dp(c, 52));
        Ui.pad(views.reflow, 12);
        views.reflow.setTextSize(14);
        views.reflow.setTextColor(c.color(UiTokens.Role.PRIMARY));
        views.reflow.setTrackTintList(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{c.color(UiTokens.Role.ACCENT), c.color(UiTokens.Role.SECONDARY)}));
        views.reflow.setThumbTintList(android.content.res.ColorStateList.valueOf(c.color(UiTokens.Role.ON_ACCENT)));
        views.reflow.setOnCheckedChangeListener((v, checked) -> {
            if (styleDraft == null || stylePanelViews != views || styleDraft.paragraphReflow() == checked) return;
            styleDraft.setParagraphReflow(checked);
            refreshStylePreview();
        });
        panel.addView(views.reflow, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 8);

        // 字体/颜色是独立即时入口，不进草稿；面板内只静态展示当前生效字体与范围。
        // v4 I2：把即时生效与草稿语义写进界面，避免用户误以为「取消」会撤销字体/资源操作。
        panel.addView(Ui.text(c, "字体与颜色为即时生效设置，不进草稿；取消排版不会撤销导入字体或下载资源。", 12, c.color(UiTokens.Role.SECONDARY)));
        panel.addView(Ui.text(c, "当前生效字体：" + effectiveFontDescription(), 13, c.color(UiTokens.Role.SECONDARY)));
        panel.addView(Ui.text(c, "设置范围：" + ReaderFonts.describeMode(fonts.mode()), 13, c.color(UiTokens.Role.SECONDARY)));
        if (fonts.mode() == ReaderFonts.MODE_SYSTEM) {
            panel.addView(Ui.text(c, "跟随系统时本书字体覆盖不生效", 12, c.color(UiTokens.Role.SECONDARY)));
        }
        Ui.gap(panel, 4);
        // 保留旧自动化钩子「排版项-8」；语义仍是跳独立字体对话框。
        panel.addView(c.link("正文字体", () -> {
            dialogHolder[0].dismiss();
            openFontSettings();
        }, "排版项-8"), new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 4);
        panel.addView(c.link("背景色：" + colorLabel(true), () -> {
            dialogHolder[0].dismiss();
            openColorPicker(true);
        }, "背景色"), new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 4);
        panel.addView(c.link("字色：" + colorLabel(false), () -> {
            dialogHolder[0].dismiss();
            openColorPicker(false);
        }, "字色"), new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 8);

        panel.addView(sectionTitle(c, "逐项微调"));
        views.typography = new ReaderTypographyUi(c, panel, styleDraft, this::refreshStylePreview);
        views.options = new Button[9];
        for (int i = 4; i < views.options.length; i++) {
            final int which = i;
            views.options[i] = Ui.secondaryToken(c, "", () -> {
                if (styleDraft == null) return;
                switch (which) {
                    case 4: styleDraft.setAlign((styleDraft.align() + 1) % 4); break;
                    case 5: styleDraft.setIndent((styleDraft.indent() + 1) % ReaderStyle.INDENT.length); break;
                    case 6: styleDraft.setConvert((styleDraft.convert() + 1) % 3); break;
                    case 7: styleDraft.applyPreset(ReaderPresets.STANDARD); break; // 重置为默认
                    case 8: styleDraft.setVertical(!styleDraft.vertical()); break;
                    default: return;
                }
                if (which != 7 && which != 8) styleDraft.markCustom();
                refreshStylePreview();
            }, "排版项-" + i);
            panel.addView(views.options[i], new LinearLayout.LayoutParams(-1, -2));
            Ui.gap(panel, 2);
        }

        panel.addView(sectionTitle(c, "高级"));
        String[] cjkLabels = {"标点挤压", "中西文间距", "严格禁则"};
        for (int i = 0; i < cjkLabels.length; i++) {
            final int option = i;
            views.cjkButtons[i] = Ui.secondaryToken(c, "", () -> {
                if (styleDraft == null || stylePanelViews != views) return;
                views.cjkOptions[option] = !views.cjkOptions[option];
                refreshStylePreview();
            }, cjkLabels[i] + "开关");
            if (i == 2 && Build.VERSION.SDK_INT < 33) views.cjkButtons[i].setEnabled(false);
            panel.addView(views.cjkButtons[i], new LinearLayout.LayoutParams(-1, -2));
        }
        panel.addView(Ui.text(c, "仅调整显示，复制、搜索与标注仍按原文定位。严格禁则需 Android 13 及以上；旧系统沿用系统断行。", 12,
                c.color(UiTokens.Role.SECONDARY)));

        ScrollView panelScroll = new ScrollView(this);
        panelScroll.addView(panel);
        LinearLayout dialogRoot = Ui.column(c);
        TextView heading = Ui.text(c, "排版设置", 21, c.color(UiTokens.Role.PRIMARY));
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        int edge = Ui.dp(c, 16);
        heading.setPadding(edge, edge, edge, 0);
        dialogRoot.addView(heading);
        dialogRoot.addView(panelScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        dialogRoot.addView(Ui.rule(c));
        LinearLayout actions = Ui.row(c);
        actions.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 12));
        actions.addView(Ui.secondaryToken(c, "取消", () -> dialogHolder[0].dismiss(), "取消排版"), Ui.weight());
        Ui.hgap(actions, 8);
        actions.addView(Ui.primaryToken(c, "应用", () -> applyStyleDraft(dialogHolder[0]), "应用排版"), Ui.weight());
        dialogRoot.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        dialogHolder[0] = new AlertDialog.Builder(this)
                .setView(dialogRoot)
                .setOnCancelListener(dialog -> clearStyleDraft())
                .setOnDismissListener(dialog -> clearStyleDraft())
                .create();
        if (dialogHolder[0].getWindow() != null) {
            dialogHolder[0].getWindow().setBackgroundDrawable(Ui.shape(c.color(UiTokens.Role.BACKGROUND), 20, c));
        }
        refreshStylePreview();
        dialogHolder[0].show();
    }

    /** 应用：捕获锚点 → 草稿写回 → 一次落盘 → 一次重排 → dismiss；不做第二遍重排。 */
    private void applyStyleDraft(AlertDialog dialog) {
        StyleDraft draft = styleDraft;
        if (draft == null || dialog == null) return;
        save();
        int anchor = pendingOffset;
        boolean bottom = pendingBottom;
        float fraction = pendingLineFraction;
        boolean fontSizeChanged = draft.fontSize() != fontSize;
        boolean reflowChanged = draft.paragraphReflow() != paragraphReflowEnabled();
        boolean verticalChanged = draft.vertical() != style.vertical;

        draft.copyInto(style);
        SharedPreferences.Editor editor = style.writeTo(prefs.edit());
        // Explicit typography takes precedence over the legacy smart-indent switch.
        if (draft.indent() == 0 && supportsPaging()) {
            editor.putBoolean(ReaderBehavior.Option.SMART_INDENT.key, false);
        }
        if (fontSizeChanged) editor.putInt("fontSize", draft.fontSize());
        if (reflowChanged) editor.putBoolean(PARAGRAPH_REFLOW_KEY, draft.paragraphReflow());
        StylePanelViews views = stylePanelViews;
        if (views != null) {
            editor.putBoolean(CjkTypography.PUNCT_COMPACT, views.cjkOptions[0]);
            editor.putBoolean(CjkTypography.CJK_LATIN_SPACE, views.cjkOptions[1]);
            editor.putBoolean(CjkTypography.STRICT_LINE_BREAK, views.cjkOptions[2]);
        }
        editor.apply();
        syncTypography();
        boolean nextPaged = usesPagedLayout();
        if (horizontalPages != nextPaged) {
            horizontalPages = nextPaged;
            readerPages = null;
            scroll.setPaged(nextPaged);
            scroll.setVerticalScrollBarEnabled(!nextPaged);
            setChromeVisible(true);
            refreshPageControls();
        } else if (verticalChanged) {
            readerPages = null;
        }
        syncPageScrollRange();

        // 字号不在 afterStyleChange() 的职责内，这里同步内存值与正文 TextView 尺寸。
        if (fontSizeChanged) {
            fontSize = draft.fontSize();
            if (text != null) text.setTextSize(fontSize);
        }
        afterStyleChange(anchor, bottom, fraction);
        dialog.dismiss(); // OnDismiss 清 draft
    }

    /** 取消/返回/点外侧：只清引用，零 prefs 写入、零正文重排。 */
    private void clearStyleDraft() {
        styleDraft = null;
        stylePanelViews = null;
    }

    /** 按 FontResolver 的解析结果描述正文当前真正生效的字体（纯展示，不写 prefs）。 */
    private String effectiveFontDescription() {
        Result resolved = FontResolver.resolveEffective(fonts.mode(), fonts.globalFontId(),
                fonts.bookFontId(id), fonts.library(), fonts.legacyAvailable());
        if (resolved.kind == Kind.SYSTEM) return "跟随系统（系统默认字形）";
        if (resolved.kind == Kind.BUILTIN) return "内置默认（系统字体）";
        if (FontLibrary.LEGACY_ID.equals(resolved.fontId)) return "旧版自定义字体";
        for (Entry entry : fonts.library()) {
            if (entry.id.equals(resolved.fontId)) return entry.name;
        }
        return resolved.fontId == null || resolved.fontId.isEmpty() ? "系统默认" : resolved.fontId;
    }

    private static String presetNameFor(int preset) {
        return preset >= ReaderPresets.COMPACT && preset <= ReaderPresets.COMIC
                ? PRESET_NAMES[preset - ReaderPresets.COMPACT] : "自定义";
    }

    /**
     * 只把草稿画到独立小样与按钮文案上；档位换算直接取 ReaderStyle 的档位数组，
     * 不读 style 对象（避免误用已持久化值）。全程不碰成员 text / 章节 / 高亮。
     */
    private void refreshStylePreview() {
        StyleDraft draft = styleDraft;
        StylePanelViews views = stylePanelViews;
        if (draft == null || views == null || views.preview == null) return;

        // 标题/高亮按 7 项实际数值判定，沿用 0.56.0 的 detectPreset 口径；
        // draft.preset 仍保留持久化语义，由 copyInto 写回 style_preset。
        int preset = draft.detectedPreset();
        if (views.presetTitle != null) {
            views.presetTitle.setText("当前：" + presetNameFor(preset));
        }
        if (views.presets != null) {
            for (int i = 0; i < views.presets.length; i++) {
                int current = ReaderPresets.COMPACT + i;
                views.presets[i].setSelected(preset == current);
                views.presets[i].setText((preset == current ? "● " : "○ ") + presetNameFor(current));
            }
        }
        if (views.sizeValue != null) views.sizeValue.setText(String.valueOf(draft.fontSize()));
        if (views.reflow != null) {
            views.reflow.setChecked(draft.paragraphReflow());
            views.reflow.setText("段落重排：" + (draft.paragraphReflow() ? "开（点击关闭）" : "关（点击开启）"));
        }
        if (views.typography != null) views.typography.refresh();
        String[] cjkLabels = {"标点挤压", "中西文间距", "严格禁则"};
        for (int i = 0; i < cjkLabels.length; i++) {
            if (views.cjkButtons[i] == null) continue;
            String state = i == 2 && Build.VERSION.SDK_INT < 33 ? "系统默认（需 Android 13+）"
                    : views.cjkOptions[i] ? "开（点击关闭）" : "关（点击开启）";
            views.cjkButtons[i].setText(cjkLabels[i] + "：" + state);
            views.cjkButtons[i].setContentDescription(cjkLabels[i] + "开关 " + state);
        }
        if (views.options != null && views.options.length >= 9) {
            views.options[4].setText("对齐：" + ALIGN_LABELS[draft.align()]);
            views.options[5].setText("首行缩进：" + ReaderStyle.INDENT[draft.indent()] + " 字  ↻");
            views.options[6].setText("简繁：" + CONVERT_LABELS[draft.convert()]);
            views.options[7].setText("重置为默认");
            views.options[8].setText("竖排：" + (draft.vertical() ? "开（点击关闭）" : "关（点击开启）"));
            // A11Y-1: 档位按钮 desc 带当前值；保留「排版项-N」前缀兼容旧自动化钩子。
            for (int i = 4; i < views.options.length; i++) {
                views.options[i].setContentDescription("排版项-" + i + " " + views.options[i].getText()
                        + (i == 7 ? "" : "，点击切换"));
            }
        }

        TextView preview = views.preview;
        ReaderTypographyUi.applyPreview(preview, draft);
        CjkTypography.strict(preview, views.cjkOptions[2]);
        switch (draft.align()) {
            case ReaderStyle.ALIGN_CENTER: preview.setGravity(android.view.Gravity.CENTER_HORIZONTAL); break;
            case ReaderStyle.ALIGN_RIGHT: preview.setGravity(android.view.Gravity.RIGHT); break;
            case ReaderStyle.ALIGN_JUSTIFY: preview.setGravity(android.view.Gravity.FILL_HORIZONTAL); break;
            default: preview.setGravity(android.view.Gravity.LEFT); break;
        }

        String sample = STYLE_SAMPLE_TEXT;
        if (draft.paragraphReflow()) {
            sample = ParagraphReflow.reflow(sample, true, true, true).displayText;
        }
        sample = ChineseConverter.convert(sample, draft.convert());
        SpannableString marked = new SpannableString(sample);
        ReflowUi.addFirstLineIndent(marked, indentPixels(preview, ReaderStyle.INDENT[draft.indent()]));
        ReaderTypographyUi.addParagraphSpacing(preview, marked, draft.paragraphSpacingSp());
        CjkTypography.apply(marked, views.cjkOptions[0], views.cjkOptions[1]);
        preview.setText(marked);
        if (preview instanceof VerticalTextView) {
            ((VerticalTextView) preview).setVerticalStyle(draft.vertical(),
                    ReaderStyle.LINE_SPACING[draft.lineSpacing()],
                    ReaderStyle.LETTER_SPACING[draft.letterSpacing()],
                    draft.align(), ReaderStyle.INDENT[draft.indent()],
                    draft.paragraphSpacingSp() >= draft.fontSize() ? 1 : 0);
        }
    }

    private static int indentPixels(TextView target, int chars) {
        return Math.round(target.getTextSize() * target.getTextScaleX() * chars);
    }

    /** 横屏/折叠/刘海等边距：挖孔或系统栏占据的左右安全区，正文必须让开。 */
    private int sideSafeInsetPx() {
        if (android.os.Build.VERSION.SDK_INT < 28) return 0;
        android.view.WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
        android.view.DisplayCutout cutout = insets == null ? null : insets.getDisplayCutout();
        if (cutout == null) return 0;
        return Math.max(cutout.getSafeInsetLeft(), cutout.getSafeInsetRight());
    }

    /** 排版项/预设/重排开关套用后的原位恢复：与 afterFontChange() 同一范式。 */
    private void afterStyleChange(int anchor, boolean bottom, float fraction) {
        if (text == null) return;
        restoring = true;
        applyTextStyle();
        applySearchHighlights();
        restore(anchor, bottom, fraction);
    }

    private static String fmt2(float value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private void startReadingWindow(long elapsed) {
        readingWindow = new org.openleaf.reader.core.ReadingTimeWindow(elapsed,
                System.currentTimeMillis(), java.time.ZoneId.systemDefault());
    }

    /** Close the previous foreground interval without counting time spent paused. */
    private void commitReadingSegment() {
        var previous = readingWindow;
        readingWindow = null;
        if (previous == null || id == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (readerResumed) startReadingWindow(now);
        var days = previous.secondsByDay(now, Math.toIntExact(ReadingStatsStore.MIN_SECONDS),
                Math.toIntExact(ReadingStatsStore.MAX_SECONDS));
        if (!days.isEmpty()) {
            try {
                statsStore.recordWindow(java.util.UUID.randomUUID(), id,
                        org.openleaf.reader.core.ReadingLedger.Kind.TEXT, days, null, null);
            } catch (RuntimeException failure) {
                android.util.Log.w("OpenLeafStats", "Cannot commit text reading interval", failure);
            }
        }
    }

    /** 用户主动操作：结算已过去的分段，并推迟自动翻页计时（KOReader autoturn 的输入重置思想）。 */
    private void noteInteraction() {
        commitReadingSegment();
        if (autoTurnIndex > 0) {
            autoHandler.removeCallbacks(autoTurnTask);
            autoHandler.postDelayed(autoTurnTask, AUTO_TURN_INTERVALS[autoTurnIndex]);
        }
    }

    /** Re-read global controls without changing the source anchor or reflowing unchanged values. */
    private void syncReaderSettings() {
        if (prefs == null || style == null || book == null || text == null || isDestroyed() || isFinishing()) return;
        if (restoring) {
            readerSettingsSyncPending = true;
            return;
        }
        readerSettingsSyncPending = false;
        TypographyIntent next = TypographyIntent.load(new PrefsIntStore(prefs, prefs.edit()));
        boolean typographyChanged = fontSize != next.fontSize()
                || style.lineSpacing != next.lineIndex() || style.paraSpacing != next.paraIndex()
                || style.letterSpacing != next.letterIndex() || style.sideMargin != next.marginIndex()
                || style.align != next.align() || style.indent != next.get(TypographyIntent.INDENT_FIELD)
                || style.convert != next.convert() || style.vertical != next.vertical()
                || style.stylePreset != next.preset()
                || !fontSettingsKey().equals(appliedFontSettingsKey);
        boolean nextPaged = (supportsPaging() && prefs.getBoolean("readerHorizontalPages", false))
                || (supportsVerticalReading() && next.vertical());
        boolean pagingChanged = horizontalPages != nextPaged;
        if (typographyChanged || pagingChanged) {
            stopScrollPage();
            save();
            int anchor = pendingOffset;
            boolean bottom = pendingBottom;
            float fraction = pendingLineFraction;
            fontSize = next.fontSize();
            style.lineSpacing = next.lineIndex();
            style.paraSpacing = next.paraIndex();
            style.letterSpacing = next.letterIndex();
            style.sideMargin = next.marginIndex();
            style.align = next.align();
            style.indent = next.get(TypographyIntent.INDENT_FIELD);
            style.convert = next.convert();
            style.vertical = next.vertical();
            style.stylePreset = next.preset();
            if (pagingChanged) {
                horizontalPages = nextPaged;
                readerPages = null;
                scroll.setPaged(nextPaged);
                scroll.setVerticalScrollBarEnabled(!nextPaged);
                syncPageScrollRange();
                setChromeVisible(true);
                refreshPageControls();
            }
            // One reflow covers simultaneous typography and paging changes.
            afterStyleChange(anchor, bottom, fraction);
        }
        if (autoTurnIndex != next.autoTurnIndex()) {
            autoTurnIndex = next.autoTurnIndex();
            if (readerResumed) startAutoTurn();
        }
        volumeKeysEnabled = prefs.getBoolean("volumeKeys", false);
    }

    private String fontSettingsKey() {
        return java.util.Arrays.asList(fonts.mode(), fonts.globalFontId(), fonts.bookFontId(id),
                fonts.userFileName(), fonts.userFileValid(), prefs.getString("font_library", null)).toString();
    }

    private void startAutoTurn() {
        autoHandler.removeCallbacks(autoTurnTask);
        if (autoTurnIndex > 0 && book != null) autoHandler.postDelayed(autoTurnTask, AUTO_TURN_INTERVALS[autoTurnIndex]);
    }

    private void cycleAutoTurn() {
        autoTurnIndex = (autoTurnIndex + 1) % AUTO_TURN_INTERVALS.length;
        prefs.edit().putInt("autoTurn", autoTurnIndex).apply();
        syncTypography();
        startAutoTurn();
        String label = autoTurnIndex == 0 ? "关闭"
                : (AUTO_TURN_INTERVALS[autoTurnIndex] / 1000) + " 秒";
        Toast.makeText(this, "自动翻页：" + label, Toast.LENGTH_SHORT).show();
    }

    /** 焦点在按钮/输入控件/对话框上时，音量键交给系统，不当翻页处理（避免误触）。 */
    private boolean focusOnInteractiveControl() {
        android.view.View focused = getCurrentFocus();
        if (focused == null) return false;
        if (focused instanceof android.widget.Button || focused instanceof android.widget.EditText
                || focused instanceof android.widget.Spinner || focused instanceof android.widget.CheckBox) return true;
        android.view.ViewParent parent = focused.getParent();
        return parent instanceof android.view.ViewGroup
                && ((android.view.ViewGroup) parent).getDescendantFocusability() == android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS;
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (volumeKeysEnabled && !isFinishing()
                && (event.getKeyCode() == android.view.KeyEvent.KEYCODE_VOLUME_UP
                || event.getKeyCode() == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
                && !focusOnInteractiveControl()) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && scroll != null && !restoring) {
                int direction = event.getKeyCode() == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1;
                if (horizontalPages) { turnPage(direction); return true; }
                scrollPage(direction);
            }
            return true; // 吞掉事件，避免弹出系统音量条
        }
        return super.dispatchKeyEvent(event);
    }

    private void settings() {
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 14);
        panel.setBackgroundColor(Ui.color(this, UiTokens.Role.SURFACE));
        panel.addView(Ui.text(this, "按阅读任务分组；每项显示当前值，打开或关闭不会改变正文锚点。", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        Button visualEntry = settingsItemButton("可视选项  ·  字体、字号、主题", this::visualSettings, "可视选项");
        visualEntry.setOnClickListener(v -> { lastOptionsTrigger = v; visualSettings(); });
        panel.addView(visualEntry);
        Button controlEntry = settingsItemButton("控制选项  ·  翻页、动画、手势", this::controlSettings, "控制选项");
        controlEntry.setOnClickListener(v -> { lastOptionsTrigger = v; controlSettings(); });
        panel.addView(controlEntry);
        Button textEntry = settingsItemButton("文本与网络  ·  编码、重排、预取", this::textSettings, "文本与网络");
        textEntry.setOnClickListener(v -> { lastOptionsTrigger = v; textSettings(); });
        panel.addView(textEntry);
        if (supportsPaging()) panel.addView(Ui.secondaryToken(this, "文字替换规则", replacementRules::show, "文字替换规则"));
        showReaderOptions("阅读设置", panel);
    }

    private void visualSettings() {
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 12);
        panel.addView(sectionTitle("排版与字体"));
        panel.addView(settingsItemButton("排版设置…", this::openStyleSettings, "排版设置"));
        panel.addView(settingsItemButton("正文字体：" + fontModeLabel(), this::openFontSettings, "当前正文字体"));
        LinearLayout sizeRow = Ui.row(this);
        TextView sizeVal = Ui.text(this, "字号 " + fontSize, 14, Ui.color(this, UiTokens.Role.PRIMARY));
        sizeVal.setGravity(android.view.Gravity.CENTER);
        sizeRow.addView(Ui.secondaryToken(this, "A−", () -> {
            changeTextOrTheme(() -> fontSize = Math.max(14, fontSize - 2), false);
            sizeVal.setText("字号 " + fontSize);
        }, "字号减小"), Ui.weight());
        Ui.hgap(sizeRow, 8);
        sizeRow.addView(sizeVal, Ui.weight());
        Ui.hgap(sizeRow, 8);
        sizeRow.addView(Ui.secondaryToken(this, "A＋", () -> {
            changeTextOrTheme(() -> fontSize = Math.min(40, fontSize + 2), false);
            sizeVal.setText("字号 " + fontSize);
        }, "字号增大"), Ui.weight());
        panel.addView(sizeRow, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(panel, 4);
        panel.addView(sectionTitle("阅读外观"));
        panel.addView(settingsItemButton(() -> "主题：" + ThemePalette.presetName(theme) + "（点击切换）",
                () -> changeTextOrTheme(() -> theme = (theme + 1) % ThemePalette.PRESET_COUNT, true), "主题"));
        panel.addView(settingsItemButton(() -> {
            boolean f = prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false);
            return f ? "跟随系统：开（手动主题选择将关闭跟随）" : "跟随系统：关（当前：" + themeName() + "）";
        }, () -> {
            boolean wasFollow = prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false);
            prefs.edit().putBoolean(ThemeResolver.KEY_FOLLOW, !wasFollow).apply();
            recomputeTheme();
            themeStatus.setText(wasFollow ? "跟随系统：关（当前：" + themeName() + "）"
                    : "跟随系统：开（夜间系统主题 = 夜间；手动主题选择将关闭跟随）");
            updateStatusVisibility();
        }, "跟随系统"));
        panel.addView(settingsItemButton(() -> "夜间调光：" + Math.round(DIM_LEVELS[dimIndex] * 100) + "%（点击循环）", () -> {
            save();
            dimIndex = (dimIndex + 1) % DIM_LEVELS.length;
            applyDim();
            prefs.edit().putInt("dimLevel", dimIndex).apply();
        }, "夜间调光"));
        panel.addView(settingsItemButton(() -> "墨水屏模式：" + (einkMode ? "开（纯黑白、关动画）" : "关"),
                this::toggleEinkMode, "墨水屏模式"));
        panel.addView(settingsItemButton(
                () -> "护眼提醒：" + EyeCareReminder.label(prefs.getInt("eyeCareMinutes", 0)),
                this::cycleEyeCare, "护眼提醒"));
        panel.addView(settingsItemButton("配色方案…", this::openThemeSchemes, "命名配色方案"));
        showReaderOptions("可视选项", panel);
    }

    private void controlSettings() {
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 12);
        panel.addView(sectionTitle("阅读方式与翻页动画"));
        Button mode = settingsItemButton("", () -> { }, "阅读方式");
        Button motion = settingsItemButton("", () -> { }, "翻页动画");
        Button immersive = settingsItemButton("", () -> { }, "沉浸阅读");
        LinearLayout zones = Ui.column(this);
        Runnable refresh = () -> {
            boolean vertical = verticalReadingEnabled();
            ReaderTapZones.bind(zones, horizontalPages, vertical);
            mode.setText("阅读方式：" + (vertical ? "竖排右到左" : horizontalPages ? "左右分页" : "滚动"));
            mode.setEnabled(supportsPaging() && !vertical);
            // A11Y-1: 禁用态也要让 TalkBack 读出原因，不能只靠下方灰色说明文字。
            mode.setContentDescription(vertical
                    ? "阅读方式：竖排右到左分页；关闭竖排后可切换滚动或横排分页"
                    : supportsPaging()
                    ? "阅读方式：" + (horizontalPages ? "左右分页" : "滚动") + "，点击切换"
                    : "阅读方式不可用：左右分页仅适用于本地 TXT / MD，当前格式不支持");
            motion.setText(horizontalPages ? "翻页动画：" + PAGE_MOTIONS[pageMotion] : "翻页动画（仅左右分页）");
            motion.setEnabled(horizontalPages);
            motion.setContentDescription(horizontalPages
                    ? "翻页动画：" + PAGE_MOTIONS[pageMotion] + "，点击切换"
                    : "翻页动画不可用：仅左右分页模式可选，当前为滚动模式");
            immersive.setText("沉浸阅读：" + (immersiveEnabled ? "开（下滑隐藏工具栏）" : "关"));
            immersive.setEnabled(true);
            immersive.setContentDescription("沉浸阅读：" + (immersiveEnabled ? "开" : "关")
                    + "，点击切换；也可短按屏幕中部随时进入全屏");
        };
        mode.setOnClickListener(v -> {
            if (verticalReadingEnabled()) return;
            new AlertDialog.Builder(this).setTitle("阅读方式")
                .setSingleChoiceItems(new String[]{"滚动", "左右分页"}, horizontalPages ? 1 : 0, (d, selected) -> {
                    setHorizontalPages(selected == 1);
                    refresh.run();
                    d.dismiss();
                }).setNegativeButton("取消", null).show();
        });
        motion.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("翻页动画")
                .setSingleChoiceItems(PAGE_MOTIONS, pageMotion, (d, selected) -> {
                    pageMotion = selected;
                    prefs.edit().putInt("readerPageMotion", selected).apply();
                    refresh.run();
                    d.dismiss();
                }).setNegativeButton("取消", null).show());
        immersive.setOnClickListener(v -> {
            immersiveEnabled = !immersiveEnabled;
            prefs.edit().putBoolean("immersive", immersiveEnabled).apply();
            setChromeVisible(true);
            refresh.run();
        });
        panel.addView(mode);
        panel.addView(motion);
        panel.addView(sectionTitle("点击区域"));
        panel.addView(zones);
        panel.addView(Ui.text(this, supportsPaging() ? "横向分页点左右侧或左右滑动翻页；连续滚动点上下区域翻屏。点正文中央切换全屏，长按正文选词。"
                : "左右分页仅适用于本地 TXT / MD。", 13, Ui.color(this, UiTokens.Role.SECONDARY)));
        panel.addView(sectionTitle("阅读操作"));
        panel.addView(settingsItemButton(
                () -> "自动翻页：" + (autoTurnIndex == 0 ? "关闭" : (AUTO_TURN_INTERVALS[autoTurnIndex] / 1000) + " 秒"),
                () -> { save(); cycleAutoTurn(); }, "自动翻页"));
        panel.addView(settingsItemButton(() -> "音量键翻页：" + (volumeKeysEnabled ? "开" : "关"), () -> {
            save();
            volumeKeysEnabled = !volumeKeysEnabled;
            prefs.edit().putBoolean("volumeKeys", volumeKeysEnabled).apply();
        }, "音量键翻页"));
        panel.addView(immersive);
        refresh.run();
        showReaderOptions("控制选项", panel);
    }

    private void textSettings() {
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 12);
        panel.addView(sectionTitle("文本"));
        panel.addView(settingsItemButton("外部样式…", this::externalCssMenu, "外部样式"));
        panel.addView(settingsItemButton("编码检测 / 乱码修复：" + encodingModeLabel()
                        + (isTextFormat() ? "（TXT/MD）" : "（仅 TXT/MD）"),
                this::openEncodingSettings, "文本编码"));
        panel.addView(sectionTitle("网络"));
        panel.addView(settingsItemButton(() -> "仅 Wi-Fi 预取：" + (prefetchWifiOnly ? "开" : "关"), () -> {
            save();
            prefetchWifiOnly = !prefetchWifiOnly;
            prefs.edit().putBoolean("prefetchWifiOnly", prefetchWifiOnly).apply();
        }, "仅 Wi-Fi 预取"));
        if (supportsPaging() && debugParagraphTools()) {
            panel.addView(sectionTitle("试验功能"));
            panel.addView(settingsItemButton(() -> "显示段落体检入口：" + (prefs.getBoolean("paragraphPreview", true) ? "开" : "关"),
                    () -> prefs.edit().putBoolean("paragraphPreview", !prefs.getBoolean("paragraphPreview", true)).apply(),
                    "段落体检试用"));
        }
        showReaderOptions("文本与网络", panel);
    }

    private void showReaderOptions(String title, LinearLayout panel) {
        createReaderOptions(title, panel).show();
    }

    private AlertDialog createReaderOptions(String title, LinearLayout panel) {
        final View returnTo = lastOptionsTrigger; // 面板创建时快照，避免嵌套层覆盖字段
        int surface = einkMode ? EinkMode.PAPER : 0xFFF0F0ED;
        panel.setBackgroundColor(surface);
        panel.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 14));
        ScrollView settingsScroll = new ScrollView(this);
        settingsScroll.setBackgroundColor(surface);
        settingsScroll.addView(panel, new ScrollView.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(settingsScroll)
                .setNegativeButton("关闭", null).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);
            dialog.getWindow().setBackgroundDrawable(Ui.shape(surface, 18, this));
        }
        dialog.setOnShowListener(d -> {
            // Only color/accessibility changes after show; no second measure pass.
            Button closeButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (closeButton != null) {
                closeButton.setContentDescription("关闭" + title + "面板");
                closeButton.setTextColor(einkMode ? EinkMode.INK : Ui.color(this, UiTokens.Role.ACCENT));
                // Native dialog buttons already provide their minimum touch target.
            }
        });
        dialog.setOnDismissListener(d -> ReaderReturnFocus.restore(returnTo));
        return dialog;
    }

    private void onReaderTap(float xFraction, float yFraction) {
        if (readerSelectionActive) return;
        float fraction = horizontalPages ? xFraction : yFraction;
        int direction = ReaderTapZones.direction(fraction);
        if (direction == 0) {
            // 中区优先收起面板或恢复滚动隐藏的工具栏，再处理显式全屏切换。
            if (readestChrome != null && readestChrome.isPanelOpen()) readestChrome.collapsePanel();
            else if (!fullscreen && !chromeVisible) setChromeVisible(true);
            else toggleFullscreen();
        } else if (horizontalPages) turnPage(verticalReadingEnabled() ? -direction : direction);
        else scrollPage(direction);
    }

    private void scrollPage(int direction) {
        if (scroll == null || restoring) return;
        // 本章到底 / 到顶之后继续朝同方向翻：直接接下一章 / 上一章，
        // 否则滚动模式在章末会「卡住不动」，用户只能去点底栏箭头。
        if (book != null && !scroll.canScrollVertically(direction)) {
            stopScrollPage();
            move(direction, direction < 0);
            return;
        }
        Layout layout = text == null ? null : text.getLayout();
        int overlap = behavior(ReaderBehavior.Option.RETAIN_LINE) && layout != null
                ? Math.max(1, layout.getLineBottom(0) - layout.getLineTop(0)) : 0;
        int step = Math.max(1, scroll.getHeight() - overlap);
        int target = Math.max(0, scroll.getScrollY() + direction * step);
        if (layout != null) {
            int origin = text.getTop() + text.getTotalPaddingTop() + scrollContent.getTop();
            int line = layout.getLineForVertical(Math.max(0, target - origin));
            // 首屏包含上边距。若回翻也对齐到第一行文字，视口会永远停在上边距之后，
            // 导致上一屏无法禁用、也无法继续接到上一章末屏。
            int aligned = origin + layout.getLineTop(line);
            if (direction < 0 && line == 0) target = 0;
            else if (direction < 0 || aligned > scroll.getScrollY()) target = Math.max(0, aligned);
            // 极矮窗口或超高行中，向下对齐可能退回原处，此时保留原来的像素步长。
        }
        animateScrollTo(target);
        noteInteraction();
    }

    /**
     * 短按翻屏的滚动动画。
     * <p>不用 {@link android.widget.ScrollView#smoothScrollTo}：宿主上它在这层
     * 派生视图里不推进（实测 scrollY 不动），改用自有 animator 逐帧 scrollTo，
     * 系统关动画时直接落位。
     */
    private void animateScrollTo(int target) {
        if (scroll == null) return;
        stopScrollPage();
        if (einkMode || (Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled())) {
            scroll.scrollTo(0, target);
            return;
        }
        final int from = scroll.getScrollY();
        if (from == target) return;
        android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofInt(from, target);
        scrollPageAnimator = animator;
        animator.setDuration(220);
        animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            if (scroll != null) scroll.scrollTo(0, (int) a.getAnimatedValue());
        });
        animator.start();
    }

    private void stopScrollPage() {
        if (scrollPageAnimator != null) {
            scrollPageAnimator.cancel();
            scrollPageAnimator = null;
        }
    }

    @Override public void onBackPressed() {
        if (readestChrome != null && readestChrome.isPanelOpen()) {
            readestChrome.collapsePanel();
            return;
        }
        if (fullscreen) {
            toggleFullscreen();
            return;
        }
        if (!chromeVisible) {
            setChromeVisible(true);
            return;
        }
        super.onBackPressed();
    }

    private float edgeFontTravel;

    private void adjustReaderEdge(boolean left, float amount, boolean finish) {
        if (left) {
            android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
            float level = attrs.screenBrightness < 0 ? 0.5f : attrs.screenBrightness;
            attrs.screenBrightness = Math.max(0.03f, Math.min(1f, level + amount * 1.6f));
            getWindow().setAttributes(attrs);
        } else {
            edgeFontTravel += amount;
            if (finish) {
                int value = Math.max(14, Math.min(40, fontSize + Math.round(edgeFontTravel * 24)));
                edgeFontTravel = 0;
                if (value != fontSize) changeTextOrTheme(() -> fontSize = value, false);
            }
        }
    }

    private void toggleFullscreen() {
        fullscreen = !fullscreen;
        stopScrollPage();
        setChromeVisible(!fullscreen);
        chapterLabel.setVisibility(View.VISIBLE);
        boolean showSearch = !fullscreen && (searchFinding || !searchQuery.isEmpty());
        searchControls.setVisibility(showSearch ? View.VISIBLE : View.GONE);
        updateStatusVisibility();
        updateMiniStatus();
        applyImmersiveSystemBars(fullscreen);
    }

    private void animateChromeBar(View bar, boolean show, int direction) {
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

    private void updateMiniStatus() {
        if (miniStatus == null) return;
        String time = android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date());
        // 沉浸分页时同时显示全书进度和本章页码，读者无需打开进度面板确认当前位置。
        String chapterPage = horizontalPages && readerPages != null && readerPages.count() > 0
                ? "  ·  本章 " + (pageIndex + 1) + "/" + readerPages.count() : "";
        miniStatus.setText(globalPageLabel() + chapterPage + "  ·  " + statusPercent + "%  ·  " + time
                + (statusEstimate.isEmpty() ? "" : "  ·  " + statusEstimate));
        // The reserved status strip keeps the body still even when the user turns it off.
        boolean enabled = prefs.getBoolean(ReaderBehavior.Option.SMALL_STATUS.key, true);
        miniStatus.setVisibility(fullscreen && enabled ? View.VISIBLE : View.INVISIBLE);
    }

    private void applyImmersiveSystemBars(boolean hide) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController controller =
                        getWindow().getDecorView().getWindowInsetsController();
                if (controller == null) return;
                if (hide) {
                    controller.setSystemBarsBehavior(
                            android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    controller.hide(android.view.WindowInsets.Type.systemBars());
                } else {
                    controller.show(android.view.WindowInsets.Type.systemBars());
                }
            } else {
                View decor = getWindow().getDecorView();
                int immersiveFlags = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
                int flags = decor.getSystemUiVisibility();
                decor.setSystemUiVisibility(hide ? flags | immersiveFlags : flags & ~immersiveFlags);
            }
        } catch (RuntimeException ignored) { /* 系统栏控制失败不影响阅读 */ }
    }

    private void setChromeVisible(boolean visible) {
        visible &= !fullscreen;
        if (chromeVisible == visible || toolbar == null || footer == null) return;
        chromeVisible = visible;
        if (!visible && readestChrome != null) readestChrome.collapsePanel();
        animateChromeBar(topChrome, visible, -1);
        animateChromeBar(bottomChrome, visible, 1);
    }

    private void settleUiAnimations() {
        if (topChrome != null) topChrome.animate().cancel();
        if (bottomChrome != null) bottomChrome.animate().cancel();
        if (chapterLabel != null) chapterLabel.animate().cancel();
        stopScrollPage();
        if (scroll != null) scroll.stopMotion();
    }

    private String themeName() { return ThemePalette.presetName(theme); }

    /** 系统主题变化后回前台即时重算；跟随关闭时沿用手动 theme SP。 */
    private void recomputeTheme() {
        int next = ThemeResolver.resolve(prefs.getBoolean(ThemeResolver.KEY_FOLLOW, false),
                getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK,
                prefs.getInt("theme", 0));
        int[] palette = ThemePalette.resolve(next,
                prefs.getInt(KEY_CUSTOM_BG, 0), prefs.getInt(KEY_CUSTOM_INK, 0));
        if (ThemePalette.samePalette(next, palette[0], palette[1], theme, paperColor, inkColor)) return;
        theme = next;
        colors();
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
                applyTextStyle();
                if (cssStatus != null) cssStatus.setText(enabled
                        ? (ExternalCssStore.rulesFor(this, id).isEmpty()
                                ? "未导入外部样式（当前使用原书样式 / 应用统一样式）" : cssImportedStatus())
                        : "外部样式已关闭（规则仍在，可随时开启）");
                updateStatusVisibility();
                return;
            }
            if (which == 2) {
                String next = ExternalCssStore.SCOPE_BOOK.equals(scope)
                        ? ExternalCssStore.SCOPE_GLOBAL : ExternalCssStore.SCOPE_BOOK;
                ExternalCssStore.setScope(this, next);
                applyTextStyle();
                if (cssStatus != null) cssStatus.setText(cssImportedStatus());
                updateStatusVisibility();
                return;
            }
            ExternalCssStore.clear(this);
            applyTextStyle();
            if (cssStatus != null) cssStatus.setText(ExternalCssStore.lastStatus());
            updateStatusVisibility();
        }).setNegativeButton("关闭", null).show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        save();
        state.putInt("chapter", chapter);
        state.putInt("offset", pendingOffset);
        state.putBoolean("bottom", pendingBottom);
        state.putFloat("lineFraction", pendingLineFraction);
        state.putString("searchQuery",searchQuery);state.putBoolean("searchCaseSensitive",searchCaseSensitive);state.putInt("searchScope",searchScope);
        state.putInt("searchMode",searchMode);state.putInt("searchWindow",searchWindow);
        if(book!=null&&chapter<book.size()){
            LazyChapterBook.Section section=book.meta(chapter);
            int effective=pendingBottom?section.charCount:pendingOffset;
            long source = section.sourceStart >= 0 ? SourceOffset.of(book, chapter, effective) : -1;
            state.putString("anchor",ReadingAnchor.text(section.chapterKey,chapter,section.spineIndex,source,
                    effective,pendingBottom,pendingLineFraction).serialize());
        }
        if(activeMatch>=0&&activeMatch<searchHits.size()){state.putInt("matchChapter",searchHits.get(activeMatch).chapter);state.putInt("matchStart",searchHits.get(activeMatch).start);}
        super.onSaveInstanceState(state);
        if (replacementRules != null) replacementRules.saveState(state);
    }
    /** 夜间调光：仅调整本窗口亮度，不影响系统设置；退出页面自动还原。 */
    private void applyDim() {
        android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = DIM_LEVELS[dimIndex];
        getWindow().setAttributes(params);
    }

    /**
     * 从听书返回时接上刚听到的位置。
     *
     * <p>阅读页与听书服务共用一组位置键：阅读页被切到后台时 onPause 已把旧位置写回，
     * 之后听书又写了新位置。若回前台不重载，旧的内存位置会在下一次 onPause 覆盖新进度。
     * 修订号只由听书服务写入，所以这里不会把自己保存的位置误判成外部变更。
     */
    private void applyExternalPositionIfNeeded() {
        if (id == null || book == null || progressModel == null) return;
        String revision = prefs.getString(org.openleaf.reader.core.PositionSync.revisionKey(id), null);
        if (revision == null || revision.equals(lastExternalRevision)) return;
        ReadingAnchor anchor = ReadingAnchor.parse(prefs.getString("anchor_" + id, null));
        if (anchor == null || book.size() == 0) return;
        applyReadingAnchor(anchor);
        // 只有真正重载成功才推进基线；解析失败时留着旧值，下次还能重试
        lastExternalRevision = revision;
        showChapter(pendingOffset, pendingBottom, pendingLineFraction);
        // 听书若还在后台念这本书，它会继续改位置、阅读页的 save() 又会把旧位置写回去。
        // 回到同一本书的阅读页就是「我要接着读」，停播以消除双写。
        if (TtsPlaybackService.isPlayingBook(id)) {
            TtsPlaybackService.command(this, TtsPlaybackService.ACTION_STOP);
            Toast.makeText(this, "已停止朗读，从听到的位置继续阅读", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        applyExternalPositionIfNeeded();
        syncReaderSettings();
        applyDim();
        // 系统主题切换后回前台即时生效（跟随开时重算并刷新配色）
        recomputeTheme();
        readerResumed = true;
        if (book != null) startReadingWindow(android.os.SystemClock.elapsedRealtime());
        startAutoTurn();
        startEyeCare();
        chromeHandler.removeCallbacks(statusClock);
        statusClock.run();
    }
    @Override protected void onPause() {
        stopEyeCare();
        readerResumed = false;
        cancelAiRequest(activeAiRequest);
        chromeHandler.removeCallbacks(statusClock);
        save();
        commitReadingSegment();
        autoHandler.removeCallbacks(autoTurnTask);
        // 还原窗口亮度为系统默认
        android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(params);
        settleUiAnimations();
        super.onPause();
    }
    @Override protected void onDestroy() {
        stopEyeCare();
        readerResumed = false;
        cancelAiRequest(activeAiRequest);
        aiWorker.shutdownNow();
        chromeHandler.removeCallbacks(statusClock);
        if (readerOptionsDialog != null) readerOptionsDialog.dismiss();
        searchGeneration++;
        if(searchFuture!=null)searchFuture.cancel(true);
        cancelRulePreview();
        cancelIndexChange();
        rulePreviewWorker.shutdownNow();
        worker.shutdownNow();
        if (onlineFetcher != null) onlineFetcher.shutdown();
        autoHandler.removeCallbacks(autoTurnTask);
        commitReadingSegment();
        if(book!=null)book.close();
        settleUiAnimations();
        super.onDestroy();
    }

    /** 排版与显示面板，从更多阅读操作打开。 */
    private void openUnifiedSettings(int initialTab) {
        if (book == null || text == null) return;
        final String[] tabIcons = { "Aa", "⊞", "◐", "👆", "{ }" };
        final String[] tabTitles = { "字体", "布局", "主题", "行为", "自定义样式" };
        final int[] currentTab = { Math.max(0, Math.min(tabIcons.length - 1, initialTab)) };

        TypographyPanel c = new TypographyPanel(this, paperColor, einkMode);
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = Ui.column(c);
        var sheet = Ui.shape(c.color(UiTokens.Role.BACKGROUND), 0, c);
        float radius = Ui.dp(c, 20);
        sheet.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        root.setBackground(sheet);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 14));

        // 顶部拖拽条
        android.view.View handle = new android.view.View(this);
        android.graphics.drawable.GradientDrawable handleBg = new android.graphics.drawable.GradientDrawable();
        handleBg.setColor(Ui.color(c, UiTokens.Role.DIVIDER));
        handleBg.setCornerRadius(Ui.dp(this, 3));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 4));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Ui.dp(this, 8);
        root.addView(handle, hlp);

        // 顶部标题栏：< 居中标题 详细
        LinearLayout header = Ui.row(c);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button backBtn = Ui.linkButton(c, "‹", dialog::dismiss, "返回");
        backBtn.setTextSize(24);
        header.addView(backBtn);

        TextView titleView = Ui.text(c, tabTitles[currentTab[0]], 19, Ui.color(c, UiTokens.Role.PRIMARY));
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setGravity(android.view.Gravity.CENTER);
        header.addView(titleView, Ui.weight());

        Button legacyBtn = Ui.linkButton(c, "高级", () -> {
            dialog.dismiss();
            openStyleSettings();
        }, "高级");
        legacyBtn.setPadding(0, 0, 0, 0);
        header.addView(legacyBtn);
        root.addView(header);
        Ui.gap(root, 10);

        // 图标 Tab 栏
        LinearLayout tabBar = Ui.row(c);
        tabBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        final TextView[] tabViews = new TextView[tabIcons.length];
        android.widget.ScrollView bodyScroll = new android.widget.ScrollView(this);
        LinearLayout body = Ui.column(c);
        bodyScroll.addView(body, new LinearLayout.LayoutParams(-1, -2));

        final Runnable[] renderRef = new Runnable[1];
        for (int i = 0; i < tabIcons.length; i++) {
            final int idx = i;
            TextView tv = Ui.text(c, tabIcons[i], 19, Ui.color(c, UiTokens.Role.PRIMARY));
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setContentDescription(tabTitles[i]);
            tv.setMinHeight(Ui.dp(this, 48));
            tv.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
            tv.setOnClickListener(v -> {
                currentTab[0] = idx;
                renderRef[0].run();
            });
            c.choice(tv, true);
            tv.setFocusable(true);
            if (i > 0) Ui.hgap(tabBar, 7);
            tabViews[i] = tv;
            tabBar.addView(tv, Ui.weight());
        }
        root.addView(tabBar);
        Ui.gap(root, 12);
        root.addView(bodyScroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, 430)));

        renderRef[0] = () -> {
            titleView.setText(tabTitles[currentTab[0]]);
            for (int i = 0; i < tabViews.length; i++) {
                tabViews[i].setSelected(i == currentTab[0]);
                tabViews[i].setTypeface(i == currentTab[0] ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
            }
            body.removeAllViews();
            switch (currentTab[0]) {
                case 0: renderUnifiedFontTab(body, dialog, renderRef[0]); break;
                case 1: renderUnifiedLayoutTab(body, renderRef[0]); break;
                case 2: renderUnifiedThemeTab(body, dialog, renderRef[0]); break;
                case 3: renderUnifiedBehaviorTab(body, dialog, renderRef[0]); break;
                case 4: renderUnifiedCustomCssTab(body); break;
            }
        };
        renderRef[0].run();

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        }
        dialog.show();
    }

    private LinearLayout settingsCard(android.content.Context c) {
        LinearLayout card = Ui.groupCard(c);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        return card;
    }

    /** 参数行：数值居左（与标签同一行），−/+ 圆按钮居右；圆按钮 description 仍是「标签＋减小/增大」。 */
    private LinearLayout stepperRow(String label, String value, Runnable onMinus, Runnable onPlus) {
        return stepperRow(this, label, value, onMinus, onPlus);
    }

    private LinearLayout stepperRow(android.content.Context c, String label, String value, Runnable onMinus, Runnable onPlus) {
        LinearLayout row = Ui.row(c);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        SpannableString summary = new SpannableString(label + " " + value);
        summary.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), label.length() + 1, summary.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView caption = Ui.text(c, "", 15, Ui.color(c, UiTokens.Role.PRIMARY));
        caption.setText(summary);
        row.addView(caption, Ui.weight());
        row.addView(circleStepBtn(c, "−", label + "减小", onMinus));
        Ui.hgap(row, 8);
        row.addView(circleStepBtn(c, "+", label + "增大", onPlus));
        return row;
    }

    private Button circleStepBtn(android.content.Context c, String label, String description, Runnable onClick) {
        Button button = Ui.secondaryToken(c, label, onClick == null ? () -> { } : onClick, description);
        button.setTextSize(19);
        button.setPadding(0, 0, 0, 0);
        button.setGravity(android.view.Gravity.CENTER);
        button.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        button.setEnabled(onClick != null);
        button.setAlpha(onClick == null ? 0.38f : 1f);
        return button;
    }

    private void renderUnifiedFontTab(LinearLayout body, android.app.Dialog dialog, Runnable refresh) {
        android.content.Context c = body.getContext();
        body.addView(Ui.text(c, "字号", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        LinearLayout sizeCard = settingsCard(c);
        sizeCard.addView(stepperRow(c, "默认字号", String.valueOf(fontSize),
                () -> { changeTextOrTheme(() -> fontSize = Math.max(14, fontSize - 2), false); refresh.run(); },
                () -> { changeTextOrTheme(() -> fontSize = Math.min(40, fontSize + 2), false); refresh.run(); }));
        body.addView(sizeCard);
        Ui.gap(body, 14);

        body.addView(Ui.text(c, "首选字体", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        LinearLayout fontCard = Ui.groupCard(c);
        fontCard.addView(Ui.groupRow(c, "Aa", "正文字体管理",
                effectiveFontDescription() + " · " + ReaderFonts.describeMode(fonts.mode()),
                () -> { dialog.dismiss(); openFontSettings(); }, "打开正文字体管理"));
        body.addView(fontCard);
    }

    private void renderUnifiedLayoutTab(LinearLayout body, Runnable refresh) {
        android.content.Context c = body.getContext();
        int currentPreset = StyleDraft.from(style, paragraphReflowEnabled(), fontSize).detectedPreset();
        body.addView(Ui.text(c, "排版预设", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        LinearLayout presetRow = Ui.row(c);
        for (int i = 0; i < PRESET_NAMES.length; i++) {
            final int presetId = ReaderPresets.COMPACT + i;
            boolean selected = currentPreset == presetId;
            Runnable select = () -> changeQuickLayout(() -> style.applyPreset(presetId), refresh);
            String description = "排版预设-" + PRESET_NAMES[i];
            Button b = selected ? Ui.primaryToken(c, PRESET_NAMES[i], select, description)
                    : Ui.secondaryToken(c, PRESET_NAMES[i], select, description);
            b.setSelected(selected);
            b.setPadding(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            if (Build.VERSION.SDK_INT >= 30 && selected) b.setStateDescription("当前预设");
            if (i > 0) Ui.hgap(presetRow, 6);
            presetRow.addView(b, Ui.weight());
        }
        body.addView(presetRow);
        Ui.gap(body, 14);

        body.addView(Ui.text(c, "段落与页面", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        LinearLayout card = settingsCard(c);
        ReaderStyle.Visual line = ReaderStyle.Visual.LINE, paragraph = ReaderStyle.Visual.PARAGRAPH;
        int lineValue = style.value(line, fontSize), paragraphValue = style.value(paragraph, fontSize);
        card.addView(stepperRow(c, "行间距", fmt2(style.lineSpacingMultiplier()),
                lineValue > line.min ? () -> stepQuickLayout(-1, refresh, line) : null,
                lineValue < line.max ? () -> stepQuickLayout(1, refresh, line) : null));
        card.addView(Ui.rule(c));
        card.addView(stepperRow(c, "段间距", String.format(Locale.ROOT, "%.1f sp", style.paraSpacingSp(fontSize)),
                paragraphValue > paragraph.min ? () -> stepQuickLayout(-10, refresh, paragraph) : null,
                paragraphValue < paragraph.max ? () -> stepQuickLayout(10, refresh, paragraph) : null));
        card.addView(Ui.rule(c));
        ReaderStyle.Visual left = ReaderStyle.Visual.LEFT, right = ReaderStyle.Visual.RIGHT;
        int l = style.value(left, fontSize), r = style.value(right, fontSize);
        card.addView(stepperRow(c, "页边距", (l == r ? String.valueOf(l) : l + " / " + r) + " dp",
                l > left.min || r > right.min ? () -> stepQuickLayout(-4, refresh, left, right) : null,
                l < left.max || r < right.max ? () -> stepQuickLayout(4, refresh, left, right) : null));
        if (supportsTextViewParagraphReflow()) {
            card.addView(Ui.rule(c));
            boolean reflowOn = paragraphReflowEnabled();
            card.addView(Ui.groupRow(c, "¶", "段落智能重排", reflowOn ? "已开启 · 点击关闭" : "已关闭 · 点击开启",
                    () -> changeQuickLayout(() -> prefs.edit().putBoolean(PARAGRAPH_REFLOW_KEY, !reflowOn).apply(), refresh),
                    "切换段落智能重排"));
        }
        body.addView(card);
    }

    private void changeQuickLayout(Runnable change, Runnable refresh) {
        save();
        int anchor = pendingOffset;
        boolean bottom = pendingBottom;
        float fraction = pendingLineFraction;
        change.run();
        style.save();
        syncTypography();
        afterStyleChange(anchor, bottom, fraction);
        refresh.run();
    }

    /** Mirrors the text reader's current tiers into the shared intent (legacy keys are synced by writeTo). */
    private void syncTypography() {
        TypographyIntent intent = TypographyIntent.load(new PrefsIntStore(prefs, prefs.edit()));
        intent.set(TypographyIntent.LINE, style.lineSpacing);
        intent.set(TypographyIntent.PARA, style.paraSpacing);
        intent.set(TypographyIntent.LETTER, style.letterSpacing);
        intent.set(TypographyIntent.MARGIN, style.sideMargin);
        intent.set(TypographyIntent.ALIGN, style.align);
        intent.set(TypographyIntent.INDENT_FIELD, style.indent);
        intent.set(TypographyIntent.CONVERT, style.convert);
        intent.set(TypographyIntent.PRESET, style.stylePreset);
        intent.set(TypographyIntent.FONT, prefs.getInt(TypographyIntent.KEY_FONT_SIZE, fontSize));
        intent.set(TypographyIntent.AUTOTURN, prefs.getInt(TypographyIntent.KEY_AUTO_TURN, autoTurnIndex));
        intent.writeTo(new PrefsIntStore(prefs, prefs.edit()));
    }

    private void stepQuickLayout(int delta, Runnable refresh, ReaderStyle.Visual... options) {
        changeQuickLayout(() -> {
            StyleDraft draft = StyleDraft.from(style, paragraphReflowEnabled(), fontSize);
            for (ReaderStyle.Visual option : options) {
                draft.setVisual(option, style.value(option, fontSize) + delta);
            }
            draft.copyInto(style);
        }, refresh);
    }

    private void renderUnifiedThemeTab(LinearLayout body, android.app.Dialog dialog, Runnable refresh) {
        android.content.Context c = body.getContext();
        body.addView(Ui.text(c, "主题颜色", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 8);
        final String[] names = { "默认", "素雅", "旧韵", "青草", "樱粉", "天青", "日晖", "暖橘", "深夜" };
        final int[] bgs = { 0xFFFFFFFF, 0xFFE5E5E5, 0xFFF2EAD5, 0xFFD2DCC0, 0xFFEED3D7, 0xFFD4E0F5, 0xFFFCF6E3, 0xFFF8EAC0, 0xFF1A1C1E };
        final int[] fgs = { 0xFF1F2329, 0xFF222222, 0xFF3A2E20, 0xFF1E2D1B, 0xFF3A1E24, 0xFF1B2A3E, 0xFF3E3524, 0xFF3E2D14, 0xFFD8DCE0 };
        int currentBg = prefs.getInt(KEY_CUSTOM_BG, 0);

        for (int rowIdx = 0; rowIdx < 3; rowIdx++) {
            LinearLayout row = Ui.row(c);
            for (int col = 0; col < 3; col++) {
                final int idx = rowIdx * 3 + col;
                LinearLayout tile = Ui.column(c);
                tile.setGravity(android.view.Gravity.CENTER);
                tile.setPadding(Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14));
                android.graphics.drawable.GradientDrawable tbg = new android.graphics.drawable.GradientDrawable();
                tbg.setColor(bgs[idx]);
                tbg.setCornerRadius(Ui.dp(this, 12));
                boolean selected = (currentBg == bgs[idx]);
                tbg.setStroke(Ui.dp(this, selected ? 2 : 1), selected ? Ui.color(c, UiTokens.Role.PRIMARY) : 0x22000000);
                tile.setBackground(tbg);

                TextView aa = Ui.text(c, "Aa", 18, fgs[idx]);
                aa.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                tile.addView(aa);
                Ui.gap(tile, 4);
                tile.addView(Ui.text(c, names[idx], 13, fgs[idx]));
                tile.setOnClickListener(v -> {
                    changeTextOrTheme(() -> prefs.edit().putInt(KEY_CUSTOM_BG, bgs[idx])
                            .putInt(KEY_CUSTOM_INK, fgs[idx]).apply(), true);
                    refresh.run();
                });
                if (col > 0) Ui.hgap(row, 8);
                row.addView(tile, Ui.weight());
            }
            body.addView(row);
            Ui.gap(body, 8);
        }
        Ui.gap(body, 6);
        LinearLayout customCard = settingsCard(c);
        customCard.addView(Ui.groupRow(c, "调", "自定义背景与字色",
                "背景 " + colorLabel(true) + " · 字色 " + colorLabel(false),
                () -> { dialog.dismiss(); openColorPicker(true); }, "自定义背景与字色"));
        body.addView(customCard);
    }

    private void renderUnifiedBehaviorTab(LinearLayout body, android.app.Dialog dialog, Runnable refresh) {
        android.content.Context c = body.getContext();
        body.addView(Ui.text(c, "阅读与翻页", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        LinearLayout card = settingsCard(c);
        boolean keepOn = behavior(ReaderBehavior.Option.KEEP_AWAKE);
        card.addView(Ui.groupRow(c, "☀", "屏幕常亮", keepOn ? "已开启 · 阅读时不自动息屏" : "已关闭 · 跟随系统息屏",
                () -> {
                    prefs.edit().putBoolean(ReaderBehavior.Option.KEEP_AWAKE.key, !keepOn).apply();
                    applyBehavior();
                    refresh.run();
                }, "切换屏幕常亮"));
        card.addView(Ui.rule(c));
        card.addView(Ui.groupRow(c, "👆", "控制与翻页选项", "点击翻页、音量键翻页、点击区域与动画",
                () -> { dialog.dismiss(); controlSettings(); }, "打开控制选项"));
        card.addView(Ui.rule(c));
        card.addView(Ui.groupRow(c, "⚙", "其它阅读行为", "状态栏、自动翻页与交互偏好",
                () -> { dialog.dismiss(); ReaderBehaviorOptions.show(this, prefs, this::applyBehavior); }, "打开其它阅读行为"));
        body.addView(card);
    }

    private void renderUnifiedCustomCssTab(LinearLayout body) {
        android.content.Context c = body.getContext();
        body.addView(Ui.text(c, "自定义内容 CSS", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        android.widget.EditText contentCss = new android.widget.EditText(c);
        contentCss.setTextColor(Ui.color(c, UiTokens.Role.PRIMARY));
        contentCss.setHintTextColor(Ui.color(c, UiTokens.Role.SECONDARY));
        contentCss.setMinLines(4);
        contentCss.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        contentCss.setHint("输入书籍内容样式的 CSS...");
        contentCss.setText(prefs.getString("customContentCss", ""));
        contentCss.setTextSize(13);
        android.graphics.drawable.GradientDrawable boxBg = new android.graphics.drawable.GradientDrawable();
        boxBg.setColor(Ui.color(c, UiTokens.Role.SURFACE));
        boxBg.setCornerRadius(Ui.dp(this, 14));
        contentCss.setBackground(boxBg);
        contentCss.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        body.addView(contentCss, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(body, 14);

        body.addView(Ui.text(c, "自定义界面 CSS（预留扩展包槽）", 12, Ui.color(c, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 6);
        android.widget.EditText uiCss = new android.widget.EditText(c);
        uiCss.setTextColor(Ui.color(c, UiTokens.Role.PRIMARY));
        uiCss.setHintTextColor(Ui.color(c, UiTokens.Role.SECONDARY));
        uiCss.setMinLines(4);
        uiCss.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        uiCss.setHint("输入阅读器界面样式的 CSS...");
        uiCss.setText(prefs.getString("customUiCss", ""));
        uiCss.setTextSize(13);
        android.graphics.drawable.GradientDrawable boxBg2 = new android.graphics.drawable.GradientDrawable();
        boxBg2.setColor(Ui.color(c, UiTokens.Role.SURFACE));
        boxBg2.setCornerRadius(Ui.dp(this, 14));
        uiCss.setBackground(boxBg2);
        uiCss.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        body.addView(uiCss, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(body, 12);

        body.addView(Ui.primaryToken(c, "保存自定义 CSS", () -> {
            prefs.edit()
                    .putString("customContentCss", contentCss.getText().toString())
                    .putString("customUiCss", uiCss.getText().toString())
                    .apply();
            Toast.makeText(this, "自定义 CSS 已保存", Toast.LENGTH_SHORT).show();
        }, "保存自定义 CSS"), new LinearLayout.LayoutParams(-1, -2));
    }
}
