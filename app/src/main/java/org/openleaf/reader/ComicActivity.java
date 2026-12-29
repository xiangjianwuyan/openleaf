package org.openleaf.reader;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicCacheFiles;
import org.openleaf.reader.core.ComicChapters;
import org.openleaf.reader.core.ComicSlots;
import org.openleaf.reader.core.ComicSlots.CoverMode;
import org.openleaf.reader.core.ComicTapZones;
import org.openleaf.reader.core.ComicViewerPolicy;
import org.openleaf.reader.core.ComicZipNames;
import org.openleaf.reader.core.VeneraComicsFormat;
import org.openleaf.reader.core.ComicViewerPolicy.CropRect;
import org.openleaf.reader.core.ComicViewerPolicy.PageHalf;
import org.openleaf.reader.core.ComicViewerPolicy.VirtualPage;
import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.UiTokens;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 本地漫画阅读：CBZ/ZIP 安全页索引 + 跨章连读（借鉴 Venera 的分段全局索引设计）。
 * 夜间调光用应用内黑色遮罩实现，不改图片像素、不影响原文件。
 */
public final class ComicActivity extends Activity {
    /** SAF 漫画目录最多递归 128 层，避免异常提供器构造过深目录导致扫描失控。 */
    private static final int MAX_FOLDER_DEPTH = 128;
    /** 页文件路径（一次解压写入私有缓存，避免逐页重扫 ZIP） */
    private final List<File> pageFiles = new ArrayList<>();
    /** v0.74.0：图片文件夹直读时的 SAF Document URI 列表（与 pageFiles 互斥，零拷贝直读）。 */
    private final List<Uri> folderPageUris = new ArrayList<>();
    private final List<String> pageNames = new ArrayList<>();
    /** v0.74.0：物理页原始宽高缓存（inJustDecodeBounds 惰性探测），用于跨页切分与条漫占位高度。 */
    private int[] pageWidths = new int[0];
    private int[] pageHeights = new int[0];
    private volatile boolean boundsProbed;
    /** v0.74.0：逻辑虚拟页列表（支持跨页宽图切分；未开启切分时与物理页 1:1 对应）。 */
    private List<VirtualPage> virtualPages = new ArrayList<>();
    private int currentVirtualPage;
    /** LRU 位图缓存：按 VirtualPage.cacheKey(autoCrop) 索引，只驻留当前及邻近页。 */
    private final LinkedHashMap<String, Bitmap> bitmapCache =
            new LinkedHashMap<String, Bitmap>(12, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                    return size() > 8;
                }
            };
    /** v0.74.0：条漫模式异步解码线程池（单线程顺序解码，避免滚动掉帧与 OOM）。 */
    private final java.util.concurrent.ExecutorService webtoonDecodeExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private android.widget.ListView webtoonList;
    private WebtoonAdapter webtoonAdapter;
    private boolean webtoonMode;
    private boolean tapZonesEnabled;
    private float lastTapX = Float.NaN;
    private View lastTapView;
    private boolean autoCropBorders;
    private boolean splitWidePages;
    private int webtoonSidePaddingPercent;
    private static final int[] WEBTOON_PADDING_VALUES = { 0, 5, 10, 15 };
    private static final String[] WEBTOON_PADDING_LABELS = { "0%（无留白）", "5%", "10%", "15%" };
    private File comicCacheDir;
    /** 阶段 2-B：当前章节稳定 ID（缓存目录名 + 进度归属）。 */
    private String comicChapterId;
    private Uri comicCurrentUri;
    /** 阶段 2-B：同系列漫画章节（书库内所有 comic 书按标题自然序），当前位置。 */
    private java.util.List<BookStore.Book> comicSeries = new ArrayList<>();
    /** 与 comicSeries 逐项对应的章节稳定 ID（缓存目录名后缀），buildComicSeries 时预计算。 */
    private java.util.List<String> comicSeriesChapterIds = new ArrayList<>();
    private int comicSeriesIndex = -1;
    /** 阶段 2-B 补遗：单个 CBZ 内按子目录分出的子章（含独立缓存目录/页名）。 */
    private static final class SubChapter {
        final String eid;
        final String title;
        final File dir;
        final java.util.List<String> pageNames;
        SubChapter(String eid, String title, File dir, java.util.List<String> pageNames) {
            this.eid = eid; this.title = title; this.dir = dir; this.pageNames = pageNames;
        }
    }
    private java.util.List<SubChapter> subChapters = new ArrayList<>();
    private int subChapterIndex = -1;
    /** 子章清单文件名（写在整包缓存目录下，冷启动据此恢复）。 */
    private static final String SUB_INDEX = "subchapters.json";
    /** 阶段 4：大图查看浮层（点页放大，Dialog 承载，不干扰阅读页布局）。 */
    private android.app.Dialog zoomDialog;
    private int currentPage;
    /** 0.43.0：本屏真实图片索引（1 或 2 个），供点击放大/页码标签使用。 */
    private int[] screenIndices = new int[0];
    /** 漫画进度指纹（T02 数据侧；「继续？」弹窗入口留 T03） */
    private ComicProgressStore progressStore;
    private String comicKey;
    private String comicDisplayName;
    private ImageView imageView;      // 单页模式
    private ImageView leftView, rightView; // 双页模式
    private TextView comicStatus;
    private Button pageLabel, autoButton;
    private View dimOverlay;
    private android.widget.FrameLayout stageView;
    private int comicBgMode = 0; // 0=深黑, 1=暗灰, 2=暖纸（借鉴 VeneraX 阅读背景色）
    private boolean keepScreenOn = false;
    private static final int[] COMIC_BG_COLORS = { 0xFF111111, 0xFF262626, 0xFFF5F2EB };
    private static final String[] COMIC_BG_LABELS = { "深黑", "暗灰", "暖纸" };
    private int dimPercent = 100;
    /** 墨水屏：三张图片视图统一灰度化；与文本/EPUB/PDF 共用 reader SP 里的同一个开关。 */
    private boolean einkMode;
    private Button einkButton;
    /** 0.43.0：排版三态。旧 doublePage 默认 false（单页），故默认 ALL_SINGLE。 */
    private CoverMode coverMode = CoverMode.ALL_SINGLE;
    private Button layoutButton;
    private boolean rtl;
    /** v2.1：翻页按钮引用（首末页边界禁用 + 灰化）。 */
    private Button prevPageButton, nextPageButton;
    /** v2.1：阅读方式二级面板，选中项后关闭。 */
    private android.app.Dialog methodDialog;
    /** v2.1：本屏解码失败标记（单页/双页左右），供就地提示与点击重试使用。 */
    private boolean failedSingle, failedLeft, failedRight;
    private boolean lastFailureShown;
    private boolean autoRunning;
    private final org.openleaf.reader.core.AutoRead.Controller autoController =
            new org.openleaf.reader.core.AutoRead.Controller();
    private final android.os.Handler autoHandler = new android.os.Handler();
    /** 主线程 Handler：后台解压结果回主线程更新 UI */
    private android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    /** 载入代次号：销毁/重载后丢弃过期回调 */
    private volatile int loadGeneration;
    /** 当前解压后台线程 */
    private volatile Thread loadThread;
    private long lastAutoFrameNanos;
    private float autoAccum;
    private final Runnable autoTick = new Runnable() {
        @Override public void run() {
            long now = android.os.SystemClock.elapsedRealtimeNanos();
            long frameDelta = lastAutoFrameNanos == 0 ? 16_000_000L : (now - lastAutoFrameNanos) / 1_000_000L;
            lastAutoFrameNanos = now;
            float distance = org.openleaf.reader.core.AutoRead.stepDistance(
                    1000f, 0.35f, frameDelta, autoController.intervalMs());
            if (webtoonMode && webtoonList != null && webtoonList.getVisibility() == View.VISIBLE) {
                int dy = Math.max(1, Math.round(distance * 0.5f));
                if (webtoonList.canScrollList(1)) {
                    webtoonList.scrollListBy(dy);
                } else {
                    next();
                }
            } else {
                autoAccum += distance;
                // 每累计约 350px 切一页（视口高 1000 × 0.35）
                if (autoAccum >= 350f) { autoAccum = 0f; next(); }
            }
            if (autoRunning) autoHandler.postDelayed(this, 16);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        progressStore = new ComicProgressStore(this);
        LinearLayout root = Ui.column(this);
        // v4 I2b：chrome 走方向令牌；漫画图像区与调光遮罩像素不动。
        Ui.mount(this, root, Ui.color(this, UiTokens.Role.BACKGROUND));
        TextView heading = Ui.title(this, "漫画", 20);
        heading.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        root.addView(heading);

        // 图片 + 调光遮罩叠放在 FrameLayout 中（遮罩纯视图层，不改图片像素）
        android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
        stageView = stage;
        android.content.SharedPreferences readerPrefs = getSharedPreferences("reader", MODE_PRIVATE);
        comicBgMode = Math.max(0, Math.min(COMIC_BG_COLORS.length - 1, readerPrefs.getInt("comic_bg_mode", 0)));
        keepScreenOn = readerPrefs.getBoolean("comic_keep_screen_on", false);
        webtoonMode = readerPrefs.getBoolean("comic_webtoon_mode", false);
        tapZonesEnabled = readerPrefs.getBoolean("comic_tap_zones", false);
        autoCropBorders = readerPrefs.getBoolean("comic_auto_crop", false);
        splitWidePages = readerPrefs.getBoolean("comic_split_wide", false);
        webtoonSidePaddingPercent = ComicViewerPolicy.clampWebtoonPaddingPercent(
                readerPrefs.getInt("comic_webtoon_padding", 0));
        applyComicBgAndAwake();
        imageView = new ImageView(this);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageView.setContentDescription("漫画页面");
        // 阶段 4：点页放大；v2.1：失败页先重试（openZoom 本身不变）；v0.68：长按图片操作菜单（借鉴 VeneraX）
        rememberTapX(imageView);
        imageView.setOnClickListener(v -> onPageClick(v, failedSingle, screenIndices.length > 0 ? screenIndices[0] : currentVirtualPage));
        imageView.setOnLongClickListener(v -> {
            showPageActionsMenu(screenIndices.length > 0 ? screenIndices[0] : currentVirtualPage);
            return true;
        });
        stage.addView(imageView, new android.widget.FrameLayout.LayoutParams(-1, -1));
        // 双页视图：左右各半，默认隐藏
        LinearLayout doubleRow = new LinearLayout(this);
        doubleRow.setOrientation(LinearLayout.HORIZONTAL);
        leftView = new ImageView(this); rightView = new ImageView(this);
        leftView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        rightView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        scaleTypeIndex = getSharedPreferences("reader", MODE_PRIVATE).getInt("comic_scale_type", 0);
        applyScaleType();
        leftView.setContentDescription("左页漫画");
        rememberTapX(leftView);
        leftView.setOnClickListener(v -> onPageClick(v, failedLeft, visualLeftIndex()));
        leftView.setOnLongClickListener(v -> { showPageActionsMenu(visualLeftIndex()); return true; });
        rightView.setContentDescription("右页漫画");
        rememberTapX(rightView);
        rightView.setOnClickListener(v -> onPageClick(v, failedRight, visualRightIndex()));
        rightView.setOnLongClickListener(v -> { showPageActionsMenu(visualRightIndex()); return true; });
        leftView.setVisibility(View.GONE); rightView.setVisibility(View.GONE);
        doubleRow.addView(leftView, new LinearLayout.LayoutParams(0, -1, 1f));
        doubleRow.addView(rightView, new LinearLayout.LayoutParams(0, -1, 1f));
        stage.addView(doubleRow, new android.widget.FrameLayout.LayoutParams(-1, -1));
        // v0.74.0：条漫（Webtoon）竖向无缝连续滚动列表
        webtoonList = new android.widget.ListView(this);
        webtoonList.setDivider(null);
        webtoonList.setDividerHeight(0);
        webtoonList.setScrollingCacheEnabled(false);
        webtoonList.setSelector(android.R.color.transparent);
        webtoonList.setVisibility(View.GONE);
        webtoonAdapter = new WebtoonAdapter();
        webtoonList.setAdapter(webtoonAdapter);
        webtoonList.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView view, int scrollState) {
                if (scrollState == SCROLL_STATE_IDLE && webtoonMode && !virtualPages.isEmpty()) {
                    persistProgress();
                }
            }
            @Override public void onScroll(android.widget.AbsListView view, int firstVisible,
                                           int visibleCount, int totalCount) {
                if (!webtoonMode || virtualPages.isEmpty() || totalCount <= 0) return;
                int clamped = Math.max(0, Math.min(virtualPages.size() - 1, firstVisible));
                if (clamped != currentVirtualPage) {
                    currentVirtualPage = clamped;
                    currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
                    updateWebtoonChrome();
                }
            }
        });
        stage.addView(webtoonList, new android.widget.FrameLayout.LayoutParams(-1, -1));
        dimOverlay = new android.view.View(this);
        dimOverlay.setBackgroundColor(0x00000000);
        stage.addView(dimOverlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1f));
        comicStatus = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        comicStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(comicStatus);

        LinearLayout nav = Ui.row(this);
        nav.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 4));
        prevPageButton = Ui.secondaryToken(this, "上一页", this::previous, "上一页");
        pageLabel = Ui.secondaryToken(this, "未载入", this::showPageJumpDialog, "页码跳转");
        nextPageButton = Ui.secondaryToken(this, "下一页", this::next, "下一页");
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(-2, -2);
        prevLp.rightMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams pageLp = new LinearLayout.LayoutParams(0, -2, 1f);
        pageLp.rightMargin = Ui.dp(this, 6);
        nav.addView(prevPageButton, prevLp);
        nav.addView(pageLabel, pageLp);
        nav.addView(nextPageButton);
        root.addView(nav);
        addReaderTools(root);
        applyNavEnabled();

        // Q4：拖入的 CBZ/ZIP 以 setData(uri) 打开；签名校验不通过时不进入阅读器
        android.net.Uri dropped = getIntent() == null ? null : getIntent().getData();
        // 阶段 2-B：从书架打开（只带 bookId）时，按 bookId 取回已入库漫画的引用 URI
        if (dropped == null && getIntent() != null) {
            String bookId = getIntent().getStringExtra("bookId");
            if (bookId != null && !bookId.isEmpty()) {
                try {
                    BookStore.Book book = new BookStore(this).find(bookId);
                    if (book != null) dropped = new BookStore(this).comicUri(book);
                } catch (Exception ignored) { /* 取不到引用时回退到文件选择器 */ }
            }
        }
        if (dropped != null) {
            // 阶段 3-B 验证补全：ZIP/CBZ 与 RAR/CBR 都允许进入阅读器。
            // 旧实现一律走 zipSignatureOk，RAR4 魔数必被拒，loadComic 里的 RarArchive 分支不可达。
            if (archiveSignatureOk(dropped)) { buildComicSeries(); loadComic(dropped); }
            else comicStatus.setText(ComicProgressStore.displayNameFor(this, dropped)
                    + "：不是有效的 ZIP/CBZ/RAR/CBR 文件");
        } else pickComic();
    }

    /**
     * 漫画归档签名校验：ZIP 三签名 或 RAR4 魔数 "Rar!\u001a\u0007\u0000"。
     * RAR5（"Rar!\u001a\u0007\u0001"）虽能通过此校验，但 loadComic/RarArchive 会明确拒绝并提示，
     * 这里放行是为了让拒绝路径的提示能到用户眼前，而不是笼统报"不是有效文件"。
     */
    private boolean archiveSignatureOk(android.net.Uri uri) {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return false;
            byte[] head = new byte[8];
            int read = in.read(head);
            if (read <= 0) return false;
            if (read < 4) return false;
            if (org.openleaf.reader.core.DropBatch.isZipSignature(java.util.Arrays.copyOf(head, 4)))
                return true;
            if (read >= 7 && head[0] == 'R' && head[1] == 'a' && head[2] == 'r' && head[3] == '!'
                    && head[4] == 0x1a && head[5] == 0x07)
                return true; // RAR4/RAR5，具体由 RarArchive 判定与提示
            return false;
        } catch (Exception invalid) { return false; }
    }

    /** 拖拽/CBZ 入口的 ZIP 三签名校验（与 core/DropBatch.isZipSignature 同口径）。 */
    private boolean zipSignatureOk(android.net.Uri uri) {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return false;
            byte[] head = new byte[4];
            int read = in.read(head);
            return org.openleaf.reader.core.DropBatch.isZipSignature(
                    read == 4 ? head : java.util.Arrays.copyOf(head, Math.max(0, read)));
        } catch (Exception invalid) { return false; }
    }

    private void addReaderTools(LinearLayout root) {
        int gap = Ui.dp(this, 6);
        LinearLayout tools = Ui.row(this);
        tools.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 4));
        Button openBtn = Ui.secondaryToken(this, "打开", this::showOpenSourceDialog, "打开漫画文件或图片文件夹");
        openBtn.setSingleLine(true);
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(-2, -2);
        openLp.rightMargin = gap;
        tools.addView(openBtn, openLp);
        layoutButton = Ui.secondaryToken(this, "", this::showReadingMethodDialog, "阅读方式");
        updateReadingMethodLabel();
        LinearLayout.LayoutParams layLp = new LinearLayout.LayoutParams(0, -2, 1f);
        layLp.rightMargin = gap;
        tools.addView(layoutButton, layLp);
        autoButton = Ui.secondaryToken(this, "自动阅读", this::toggleAuto, "自动阅读");
        autoButton.setSingleLine(true);
        tools.addView(autoButton);
        root.addView(tools);

        LinearLayout tools2 = Ui.row(this);
        tools2.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 10));
        Button dimBtn = Ui.secondaryToken(this, "夜间调光", this::cycleDim, "夜间调光档位");
        dimBtn.setSingleLine(true);
        dimBtn.setTextSize(12);
        LinearLayout.LayoutParams dimLp = new LinearLayout.LayoutParams(0, -2, 1f);
        dimLp.rightMargin = gap;
        tools2.addView(dimBtn, dimLp);

        einkMode = getSharedPreferences("reader", 0).getBoolean(EinkMode.KEY, false);
        ReaderBrightness.apply(this);
        einkButton = Ui.secondaryToken(this, einkMode ? "墨水屏：开" : "墨水屏：关", this::toggleEink,
                "切换墨水屏灰度显示");
        einkButton.setSingleLine(true);
        einkButton.setTextSize(12);
        LinearLayout.LayoutParams einkLp = new LinearLayout.LayoutParams(0, -2, 1.15f);
        einkLp.rightMargin = gap;
        tools2.addView(einkButton, einkLp);

        Button clearBtn = Ui.secondaryToken(this, "清除漫画阅读记录", this::clearComicProgress,
                "清除本机全部漫画阅读进度");
        clearBtn.setSingleLine(true);
        clearBtn.setTextSize(12);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(0, -2, 1.55f);
        clearLp.rightMargin = gap;
        tools2.addView(clearBtn, clearLp);

        Button backBtn = Ui.secondaryToken(this, "返回", this::finish, "返回书架");
        backBtn.setSingleLine(true);
        backBtn.setTextSize(12);
        tools2.addView(backBtn, new LinearLayout.LayoutParams(0, -2, 0.8f));
        root.addView(tools2);
    }

    private static final ImageView.ScaleType[] SCALE_TYPES = {
            ImageView.ScaleType.FIT_CENTER,
            ImageView.ScaleType.CENTER_CROP,
            ImageView.ScaleType.FIT_XY,
            ImageView.ScaleType.FIT_START,
            ImageView.ScaleType.FIT_END
    };
    private static final String[] SCALE_TYPE_LABELS = {
            "适屏居中（默认）", "铺满裁切", "拉伸填满", "顶对齐", "底对齐"
    };
    private int scaleTypeIndex;

    private void applyScaleType() {
        ImageView.ScaleType st = SCALE_TYPES[Math.max(0, Math.min(SCALE_TYPES.length - 1, scaleTypeIndex))];
        if (imageView != null) imageView.setScaleType(st);
        if (leftView != null) leftView.setScaleType(st);
        if (rightView != null) rightView.setScaleType(st);
    }

    /** 方向、布局、阅读模式与图像增强配置；确认后一次应用，取消不改变当前阅读状态。 */
    private void showReadingMethodDialog() {
        stopAuto();
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 16);
        panel.addView(Ui.text(this, "阅读模式（v0.74.0）", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        RadioGroup modeGroup = new RadioGroup(this);
        int pagedModeOpt = addReadingChoice(modeGroup, "翻页模式（单页 / 双页）");
        int webtoonModeOpt = addReadingChoice(modeGroup, "条漫模式（竖向无缝连续滚动）");
        modeGroup.check(webtoonMode ? webtoonModeOpt : pagedModeOpt);
        panel.addView(modeGroup);
        Ui.gap(panel, 12);
        panel.addView(Ui.text(this, "阅读方向", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        RadioGroup directions = new RadioGroup(this);
        int ltrOption = addReadingChoice(directions, "从左到右");
        int rtlOption = addReadingChoice(directions, "从右到左");
        directions.check(rtl ? rtlOption : ltrOption);
        panel.addView(directions);
        Ui.gap(panel, 12);
        panel.addView(Ui.text(this, "页面布局（翻页模式）", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        RadioGroup layouts = new RadioGroup(this);
        int singleOption = addReadingChoice(layouts, "单页");
        int doubleOption = addReadingChoice(layouts, "双页");
        int coverOption = addReadingChoice(layouts, "双页（封面单独显示）");
        layouts.check(coverMode == CoverMode.ALL_SINGLE ? singleOption
                : coverMode == CoverMode.DOUBLE_NO_COVER ? coverOption : doubleOption);
        panel.addView(layouts);
        Ui.gap(panel, 12);
        panel.addView(Ui.text(this, "图像增强（Mihon 风格）", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        android.widget.CheckBox autoCropBox = new android.widget.CheckBox(this);
        autoCropBox.setText("自动裁切白边 / 黑边");
        autoCropBox.setChecked(autoCropBorders);
        panel.addView(autoCropBox);
        android.widget.CheckBox splitWideBox = new android.widget.CheckBox(this);
        splitWideBox.setText("跨页宽图自动切分为两页（按阅读方向排序）");
        splitWideBox.setChecked(splitWidePages);
        panel.addView(splitWideBox);
        Ui.gap(panel, 12);
        panel.addView(Ui.text(this, "条漫左右留白", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        RadioGroup paddingGroup = new RadioGroup(this);
        int[] paddingIds = new int[WEBTOON_PADDING_LABELS.length];
        int checkedPaddingIdx = 0;
        for (int i = 0; i < WEBTOON_PADDING_LABELS.length; i++) {
            paddingIds[i] = addReadingChoice(paddingGroup, WEBTOON_PADDING_LABELS[i]);
            if (WEBTOON_PADDING_VALUES[i] == webtoonSidePaddingPercent) checkedPaddingIdx = i;
        }
        paddingGroup.check(paddingIds[checkedPaddingIdx]);
        panel.addView(paddingGroup);
        Ui.gap(panel, 12);
        panel.addView(Ui.text(this, "显示适配（翻页模式）", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        RadioGroup scales = new RadioGroup(this);
        int[] scaleIds = new int[SCALE_TYPE_LABELS.length];
        for (int i = 0; i < SCALE_TYPE_LABELS.length; i++) {
            scaleIds[i] = addReadingChoice(scales, SCALE_TYPE_LABELS[i]);
        }
        scales.check(scaleIds[Math.max(0, Math.min(scaleIds.length - 1, scaleTypeIndex))]);
        panel.addView(scales);
        if (subChapters.size() > 1 && subChapterIndex >= 0) {
            Ui.gap(panel, 12);
            panel.addView(Ui.secondaryToken(this, "章节 · " + (subChapterIndex + 1) + " / " + subChapters.size(),
                    () -> { if (methodDialog != null) methodDialog.dismiss(); showSubChapterDialog(); }, "选择章节"));
        }
        Ui.gap(panel, 12);
        panel.addView(Ui.text(this, "阅读背景色", 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        RadioGroup bgGroup = new RadioGroup(this);
        int[] bgIds = new int[COMIC_BG_LABELS.length];
        for (int i = 0; i < COMIC_BG_LABELS.length; i++) {
            bgIds[i] = addReadingChoice(bgGroup, COMIC_BG_LABELS[i]);
        }
        bgGroup.check(bgIds[Math.max(0, Math.min(bgIds.length - 1, comicBgMode))]);
        panel.addView(bgGroup);
        Ui.gap(panel, 8);
        android.widget.CheckBox awakeBox = new android.widget.CheckBox(this);
        awakeBox.setText("阅读时保持屏幕常亮");
        awakeBox.setChecked(keepScreenOn);
        panel.addView(awakeBox);
        android.widget.CheckBox tapZonesBox = new android.widget.CheckBox(this);
        tapZonesBox.setText("点击分区翻页（左右翻页，中间放大）");
        tapZonesBox.setChecked(tapZonesEnabled);
        panel.addView(tapZonesBox);
        Ui.gap(panel, 12);
        // Keep pending reading-method choices in the parent; Back from brightness reveals them.
        panel.addView(Ui.secondaryToken(this, "☀ 阅读亮度…",
                () -> ReaderBrightness.showDialog(this), "阅读亮度"));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        trackReadingDialog(new android.app.AlertDialog.Builder(this)
                .setTitle("阅读方式")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", (dialog, which) -> {
                    boolean prevAutoCrop = autoCropBorders;
                    boolean prevSplit = splitWidePages;
                    boolean prevRtl = rtl;
                    webtoonMode = modeGroup.getCheckedRadioButtonId() == webtoonModeOpt;
                    rtl = directions.getCheckedRadioButtonId() == rtlOption;
                    int layout = layouts.getCheckedRadioButtonId();
                    coverMode = layout == coverOption ? CoverMode.DOUBLE_NO_COVER
                            : layout == doubleOption ? CoverMode.ALL_DOUBLE : CoverMode.ALL_SINGLE;
                    autoCropBorders = autoCropBox.isChecked();
                    splitWidePages = splitWideBox.isChecked();
                    int checkedPadding = paddingGroup.getCheckedRadioButtonId();
                    for (int i = 0; i < paddingIds.length; i++) {
                        if (paddingIds[i] == checkedPadding) {
                            webtoonSidePaddingPercent = WEBTOON_PADDING_VALUES[i];
                            break;
                        }
                    }
                    int checkedScale = scales.getCheckedRadioButtonId();
                    for (int i = 0; i < scaleIds.length; i++) {
                        if (scaleIds[i] == checkedScale) { scaleTypeIndex = i; break; }
                    }
                    int checkedBg = bgGroup.getCheckedRadioButtonId();
                    for (int i = 0; i < bgIds.length; i++) {
                        if (bgIds[i] == checkedBg) { comicBgMode = i; break; }
                    }
                    keepScreenOn = awakeBox.isChecked();
                    tapZonesEnabled = tapZonesBox.isChecked();
                    getSharedPreferences("reader", MODE_PRIVATE).edit()
                            .putBoolean("comic_webtoon_mode", webtoonMode)
                            .putBoolean("comic_auto_crop", autoCropBorders)
                            .putBoolean("comic_split_wide", splitWidePages)
                            .putInt("comic_webtoon_padding", webtoonSidePaddingPercent)
                            .putInt("comic_scale_type", scaleTypeIndex)
                            .putInt("comic_bg_mode", comicBgMode)
                            .putBoolean("comic_keep_screen_on", keepScreenOn)
                            .putBoolean("comic_tap_zones", tapZonesEnabled)
                            .apply();
                    if (prevAutoCrop != autoCropBorders) {
                        synchronized (bitmapCache) { bitmapCache.clear(); }
                    }
                    if (prevSplit != splitWidePages || prevRtl != rtl) {
                        rebuildVirtualPages(true);
                        if (splitWidePages && !boundsProbed && physicalPageCount() > 0) {
                            probeBoundsAsync(loadGeneration);
                        }
                    }
                    applyComicBgAndAwake();
                    applyScaleType();
                    updateReadingMethodLabel();
                    showPage();
                }).show(), true);
    }

    private void trackReadingDialog(android.app.Dialog dialog, boolean bottom) {
        methodDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (methodDialog == dialog) methodDialog = null;
        });
        if (bottom && dialog.getWindow() != null) {
            dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);
        }
    }

    private void showSubChapterDialog() {
        if (subChapterIndex < 0 || subChapters.size() < 2) return;
        stopAuto();
        String[] titles = new String[subChapters.size()];
        for (int i = 0; i < titles.length; i++) {
            titles[i] = (i + 1) + " · " + subChapters.get(i).title;
        }
        trackReadingDialog(new android.app.AlertDialog.Builder(this)
                .setTitle("选择章节")
                .setSingleChoiceItems(titles, subChapterIndex, (dialog, which) -> {
                    dialog.dismiss();
                    if (which != subChapterIndex) enterSubChapter(which, comicCurrentUri, true);
                })
                .setNegativeButton("关闭", null).show(), true);
    }

    private int addReadingChoice(RadioGroup group, String label) {
        RadioButton choice = new RadioButton(this);
        choice.setId(View.generateViewId());
        choice.setText(label);
        choice.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        choice.setMinHeight(Ui.dp(this, 48));
        group.addView(choice);
        return choice.getId();
    }

    /** 输入的是本章真实页号（或开启跨页切分后的逻辑页号）。 */
    private void showPageJumpDialog() {
        int total = virtualPageCount();
        if (total == 0) return;
        int generation = loadGeneration;
        stopAuto();
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 16);
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine();
        input.setHint("输入页码（1–" + total + "）");
        input.setText(Integer.toString(currentVirtualPage + 1));
        input.setSelectAllOnFocus(true);
        panel.addView(input);
        android.widget.SeekBar pageSlider = new android.widget.SeekBar(this);
        pageSlider.setContentDescription("拖动选择页码，确认后跳转");
        pageSlider.setMax(total - 1);
        pageSlider.setProgress(Math.max(0, Math.min(total - 1, currentVirtualPage)));
        pageSlider.setEnabled(total > 1);
        pageSlider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(android.widget.SeekBar bar) { }
            public void onStopTrackingTouch(android.widget.SeekBar bar) { }
            public void onProgressChanged(android.widget.SeekBar bar, int value, boolean fromUser) {
                if (fromUser) input.setText(Integer.toString(value + 1));
            }
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                try {
                    int page = Integer.parseInt(text.toString().trim());
                    if (page >= 1 && page <= total) { input.setError(null); pageSlider.setProgress(page - 1); }
                } catch (NumberFormatException invalid) { /* 提交时显示输入错误 */ }
            }
            public void afterTextChanged(android.text.Editable text) { }
        });
        panel.addView(pageSlider);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("跳转页码")
                .setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("跳转", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (generation != loadGeneration || virtualPages.isEmpty()) { dialog.dismiss(); return; }
                int page;
                try { page = Integer.parseInt(input.getText().toString().trim()); }
                catch (NumberFormatException invalid) { page = 0; }
                if (page < 1 || page > total) {
                    input.setError("请输入 1–" + total + " 之间的页码");
                    return;
                }
                currentVirtualPage = page - 1;
                currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
                showPage();
                dialog.dismiss();
            });
        });
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        trackReadingDialog(dialog, false);
    }

    /** 清除确认走 Dialog（§12 明确交互），成功后进度从 0 起。 */
    private void clearComicProgress() {
        new android.app.AlertDialog.Builder(this).setTitle("清除漫画阅读记录")
                .setMessage("将删除本机全部漫画阅读进度，不影响书籍与时长统计。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", (d, w) -> {
                    progressStore.clearAll();
                    comicStatus.setText("从第 1 页开始");
                }).show();
    }

    /** 自动阅读按屏翻页，到真正的阅读末端后停止。 */
    private void toggleAuto() {
        if (autoRunning) {
            stopAuto();
        } else if (canGoNext()) {
            autoRunning = true;
            autoButton.setText("暂停自动");
            autoController.configure(true, 1200, false, true);
            lastAutoFrameNanos = 0; autoAccum = 0;
            autoHandler.post(autoTick);
        }
    }

    private void stopAuto() {
        if (!autoRunning) return;
        autoRunning = false;
        autoHandler.removeCallbacks(autoTick);
        autoButton.setText("自动阅读");
    }

    /** v0.74.0：支持打开漫画归档（CBZ/ZIP/CBR/RAR）或直接打开本地图片文件夹（SAF 零拷贝）。 */
    private void showOpenSourceDialog() {
        stopAuto();
        String[] choices = {
                "打开漫画文件（CBZ / ZIP / CBR / RAR）",
                "打开本地图片文件夹（直读免解压）"
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle("打开漫画")
                .setItems(choices, (d, which) -> {
                    if (which == 0) pickComic();
                    else pickComicFolder();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickComic() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, 3001);
    }

    private void pickComicFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, 3002);
        } catch (Exception e) {
            Toast.makeText(this, "当前设备不支持文件夹选择", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == 3001) {
            loadComic(data.getData());
        } else if (request == 3002) {
            Uri treeUri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { /* 某些文档提供器不支持持久化，本次会话仍可读 */ }
            loadComicFolder(treeUri);
        }
    }

    /** v0.74.0：SAF 本地图片文件夹直读（零拷贝、按自然序过滤图片并恢复进度）。 */
    private void loadComicFolder(Uri treeUri) {
        if (isFinishing() || isDestroyed() || treeUri == null) return;
        final int gen = ++loadGeneration;
        if (loadThread != null) loadThread.interrupt();
        comicCurrentUri = treeUri;
        subChapters = new ArrayList<>();
        subChapterIndex = -1;
        comicSeries = new ArrayList<>();
        comicSeriesChapterIds = new ArrayList<>();
        comicSeriesIndex = -1;
        releasePages();
        resetPageDisplay("正在扫描图片文件夹…");
        loadThread = new Thread(() -> {
            try {
                String docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri);
                final class Folder {
                    final String id;
                    final String path;
                    final int depth;
                    Folder(String id, String path, int depth) {
                        this.id = id; this.path = path; this.depth = depth;
                    }
                }
                ArrayDeque<Folder> pending = new ArrayDeque<>();
                Set<String> visited = new HashSet<>();
                java.util.Map<String, Uri> byName = new java.util.LinkedHashMap<>();
                List<String> rawNames = new ArrayList<>();
                String[] proj = {
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                };
                pending.add(new Folder(docId, "", 0));
                visited.add(docId);
                int inspected = 0;
                while (!pending.isEmpty()) {
                    checkLoad(gen);
                    Folder folder = pending.removeFirst();
                    if (folder.depth > MAX_FOLDER_DEPTH) {
                        throw new java.io.IOException("漫画文件夹层级超过安全上限");
                    }
                    Uri childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                            treeUri, folder.id);
                    try (android.database.Cursor c = getContentResolver().query(childrenUri, proj, null, null, null)) {
                        if (c == null) throw new java.io.IOException("无法读取文件夹：" + folder.path);
                        while (c.moveToNext()) {
                            checkLoad(gen);
                            if (++inspected > ComicFlow.MAX_ENTRIES) {
                                throw new java.io.IOException("漫画文件夹条目超过 " + ComicFlow.MAX_ENTRIES + " 个");
                            }
                            String childId = c.getString(0);
                            String name = c.getString(1);
                            String mime = c.getString(2);
                            if (childId == null || childId.isEmpty() || name == null || name.isEmpty()) continue;
                            String relativePath = folder.path.isEmpty() ? name : folder.path + "/" + name;
                            if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                                if (visited.add(childId)) {
                                    pending.addLast(new Folder(childId, relativePath, folder.depth + 1));
                                }
                                continue;
                            }
                            rawNames.add(relativePath);
                            byName.put(relativePath, android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                    treeUri, childId));
                        }
                    }
                }
                List<String> orderedNames = ComicViewerPolicy.filterAndSortFolderImages(rawNames);
                if (orderedNames.isEmpty()) throw new java.io.IOException("文件夹内未找到可用图片");
                List<Uri> orderedUris = new ArrayList<>(orderedNames.size());
                for (String n : orderedNames) orderedUris.add(byName.get(n));
                String folderTitle = ComicProgressStore.displayNameFor(this, treeUri);
                if (folderTitle == null || folderTitle.isEmpty()) {
                    folderTitle = docId == null ? "图片文件夹" : docId;
                }
                final String finalTitle = folderTitle;
                mainHandler.post(() -> {
                    if (gen != loadGeneration) return;
                    applyLoadedFolder(orderedUris, orderedNames, finalTitle);
                });
            } catch (Exception error) {
                final String message = error.getMessage();
                mainHandler.post(() -> {
                    if (gen == loadGeneration) {
                        resetPageDisplay("载入文件夹失败：" + (message == null ? "无法读取目录" : message));
                    }
                });
            }
        });
        loadThread.start();
    }

    private void applyLoadedFolder(List<Uri> uris, List<String> names, String folderTitle) {
        releasePages();
        folderPageUris.addAll(uris);
        pageNames.addAll(names);
        if (folderPageUris.isEmpty()) { resetPageDisplay("未找到可用图片页"); return; }
        comicDisplayName = folderTitle;
        comicKey = progressStore.keyFor("folder:" + comicDisplayName, folderPageUris.size(), pageNames.get(0));
        int savedPage = progressStore.page(comicKey, folderPageUris.size());
        boolean hasProgress = savedPage > 0;
        currentPage = hasProgress ? Math.min(savedPage, folderPageUris.size() - 1) : 0;
        prepareVirtualPages(false);
        showPage();
        Toast.makeText(this, "已直读文件夹 · 共 " + folderPageUris.size() + " 页", Toast.LENGTH_SHORT).show();
        if (hasProgress) {
            final int resumeAt = currentPage;
            new android.app.AlertDialog.Builder(this).setTitle("继续阅读？")
                    .setMessage("将从第 " + (resumeAt + 1) + " / " + folderPageUris.size() + " 页继续。")
                    .setNegativeButton("从头", (d, w) -> {
                        currentPage = 0;
                        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, 0);
                        showPage();
                    })
                    .setPositiveButton("继续", (d, w) -> {
                        currentPage = resumeAt;
                        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, resumeAt);
                        showPage();
                    })
                    .setOnCancelListener(d -> {
                        currentPage = resumeAt;
                        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, resumeAt);
                        showPage();
                    })
                    .show();
        } else {
            comicStatus.setText("文件夹直读 · 从第 1 页开始");
        }
    }

    /** 从 ZIP 流式读取图片页：先做安全索引，再按页解码，全程限制条目/字节预算。 */
    /**
     * 一次遍历解压：先把每个图片条目写入私有缓存文件，记录路径；
     * 阅读时按 LRU 按需解码，避免对每页重新扫描 ZIP（原 O(n²)）。
     */
    /** 阶段 2-B：从书库构建漫画章节序列（同系列=所有 comic 书按标题自然序）。 */
    private void buildComicSeries() {
        comicSeries = new ArrayList<>();
        comicSeriesChapterIds = new ArrayList<>();
        comicSeriesIndex = -1;
        String bookId = getIntent() == null ? null : getIntent().getStringExtra("bookId");
        BookStore store;
        try { store = new BookStore(this); }
        catch (Exception ignored) { return; }
        try {
            for (BookStore.Book b : store.all()) if ("comic".equals(b.format)) comicSeries.add(b);
        } catch (Exception ignored) { return; }
        java.util.Collections.sort(comicSeries, (a, b) -> org.openleaf.reader.core.ComicFlow.naturalCompare(
                a.title == null ? "" : a.title, b.title == null ? "" : b.title));
        // 预计算每章稳定 ID：与 loadComic 用同一来源（sourceUri 的 displayName），保证缓存目录名一致
        for (BookStore.Book b : comicSeries) {
            String id;
            try {
                Uri u = store.comicUri(b);
                id = u == null ? org.openleaf.reader.core.ComicChapters.stableId(b.title) : archiveCacheId(u);
            } catch (Exception e) {
                id = org.openleaf.reader.core.ComicChapters.stableId(b.title);
            }
            comicSeriesChapterIds.add(id);
        }
        if (bookId != null) {
            for (int i = 0; i < comicSeries.size(); i++)
                if (bookId.equals(comicSeries.get(i).id)) { comicSeriesIndex = i; break; }
        }
    }

    /** 切到系列中的另一章（章末/章首自动连读入口）。 */
    private boolean loadSiblingChapter(int delta) {
        int target = comicSeriesIndex + delta;
        if (comicSeriesIndex < 0 || target < 0 || target >= comicSeries.size()) return false;
        BookStore.Book sibling = comicSeries.get(target);
        Uri uri;
        try { uri = new BookStore(this).comicUri(sibling); } catch (Exception e) { return false; }
        if (uri == null) return false;
        comicSeriesIndex = target;
        Toast.makeText(this, "第 " + (target + 1) + " 章 · " + sibling.title, Toast.LENGTH_SHORT).show();
        loadComic(uri);
        return true;
    }

    private String archiveCacheId(Uri uri) {
        // 合集拆出的私有文件可能共享很长的路径前缀，直接截断 URI 会读到另一本的页。
        // 新缓存使用完整 URI 指纹，同时使旧版未分章的缓存重新按 Next 清单建立索引。
        return "archive-v3-" + org.openleaf.reader.core.ContentContracts.hashHex(
                uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void loadComic(Uri uri) {
        if (isFinishing() || isDestroyed()) return;
        final int gen = ++loadGeneration;
        if (loadThread != null) loadThread.interrupt();
        comicCurrentUri = uri;
        subChapters = new ArrayList<>();
        subChapterIndex = -1;
        releasePages();
        resetPageDisplay("正在载入漫画…");
        // 阶段 2-B 下半场：目录按章节稳定 ID 命名（不再时间戳），为跨章保留 ±1 章打基础。
        // 关键修复：不再无条件删光所有 comic-*（旧实现打开第二章会删掉第一章已解压页）。
        String chapterId = archiveCacheId(uri);
        String filename = ComicProgressStore.displayNameFor(this, uri).toLowerCase(java.util.Locale.ROOT);
        boolean rar = filename.endsWith(".rar") || filename.endsWith(".cbr");
        comicChapterId = chapterId;
        File target = new File(getCacheDir(), org.openleaf.reader.core.ChapterCache.dirName(chapterId));
        if (target.isDirectory()) {
            // 复用已解压缓存（force-stop 冷启动/切回本章），无需重新解压
            comicCacheDir = target;
            // 阶段 2-B 补遗：若缓存里有子章清单，恢复子章列表并进入上次子章
            if (!rar && ComicCacheFiles.publishedAs(target, true) && restoreSubChapters(target)) {
                enterSubChapter(resumeChapterIndex(), uri, false);
                return;
            }
            List<String> names = readCachedNames(target);
            File[] verified = ComicCacheFiles.publishedAs(target, false)
                    ? ComicCacheFiles.completePages(target, names.size()) : null;
            List<File> cached = verified == null ? java.util.Collections.emptyList() : java.util.Arrays.asList(verified);
            if (!cached.isEmpty()) {
                folderPageUris.clear();
                pageFiles.addAll(cached); pageNames.addAll(names);
                restoreProgressForCurrent();
                prepareVirtualPages(false);
                showPage();
                comicStatus.setText("已从缓存打开 · 共 " + pageFiles.size() + " 页");
                return;
            }
            deleteRecursive(target);
        }
        // 保留当前章 ±1 的缓存，只淘汰过远章节（路线图头号坑：切章不能删掉相邻章已解压页）
        java.util.Set<String> keepIds = new java.util.HashSet<>();
        keepIds.add(chapterId); // 单文件打开（无 series）时至少保当前章
        if (comicSeriesIndex >= 0 && comicSeriesIndex < comicSeriesChapterIds.size()) {
            for (Integer idx : org.openleaf.reader.core.ChapterCache.keepIndices(
                    comicSeriesIndex, comicSeriesChapterIds.size())) {
                keepIds.add(comicSeriesChapterIds.get(idx));
            }
        }
        pruneCacheDirs(keepIds, gen);
        comicCacheDir = target;
        final Uri finalUri = uri;
        comicStatus.setText("正在载入漫画…");
        loadThread = new Thread(() -> {
            File staging = null;
            try {
                staging = java.nio.file.Files.createTempDirectory(getCacheDir().toPath(), "page-stage-").toFile();
                if (rar) extractRarInto(finalUri, staging, gen);
                else extractZipInto(finalUri, staging, gen);
                checkLoad(gen);
                java.nio.file.Files.move(staging.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                mainHandler.post(() -> {
                    if (gen != loadGeneration) return;
                    if (ComicCacheFiles.publishedAs(target, true) && restoreSubChapters(target)) {
                        enterSubChapter(resumeChapterIndex(), finalUri, true);
                    } else {
                        List<String> names = readCachedNames(target);
                        File[] pages = ComicCacheFiles.completePages(target, names.size());
                        if (ComicCacheFiles.publishedAs(target, false) && pages != null)
                            applyLoadedPages(java.util.Arrays.asList(pages), names, finalUri);
                        else resetPageDisplay("漫画缓存不完整，请重新打开");
                    }
                });
            } catch (Exception error) {
                final String message = error.getMessage();
                mainHandler.post(() -> {
                    if (gen == loadGeneration) resetPageDisplay("载入失败：" +
                            (message == null ? "无法读取漫画归档" : message));
                });
            } finally {
                if (staging != null) deleteRecursive(staging);
            }
        });
        loadThread.start();
    }

    private void checkLoad(int generation) {
        if (Thread.currentThread().isInterrupted() || generation != loadGeneration)
            throw new android.os.OperationCanceledException();
    }

    private void extractZipInto(Uri finalUri, File cacheDir, int gen) throws java.io.IOException {
        int extracted = 0;
        long totalBytes = 0;
        Runnable check = () -> checkLoad(gen);
        try (InputStream raw = getContentResolver().openInputStream(finalUri);
             // 原位引用和逐字节复制的旧 CBZ 都保留来源编码，冷启动必须与导入时解析出相同的章名。
             ZipInputStream zip = raw == null ? null : ComicZipNames.stream(raw)) {
            if (raw == null) throw new java.io.IOException("无法打开文件");
            ZipEntry entry;
            List<String> names = new ArrayList<>();
            VeneraComicsFormat.ArchivePaths paths = new VeneraComicsFormat.ArchivePaths();
            int entryCount = 0;
            java.util.Map<String, File> extractedFiles = new java.util.LinkedHashMap<>();
            VeneraComicMetadata metadata = new VeneraComicMetadata();
            byte[] buffer = new byte[32 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                check.run();
                // 直接打开和重建缓存时按导入的规则解析原件。显式目录也扣除条目数和展开预算。
                if (++entryCount > ComicFlow.MAX_ENTRIES) throw new java.io.IOException("压缩包条目数超限");
                String name = paths.addZipEntry(entry.getName());
                if (name != null) names.add(name);
                File pageFile = name != null && ComicFlow.isImage(name)
                        ? new File(cacheDir, "entry-" + (extracted++) + ".part") : null;
                // 目录判定依赖所有可见文件，包括清单之后才出现的图片。目录项本身不参与判定。
                OutputStream sidecar = name == null ? null : metadata.capture(name);
                try (OutputStream out = pageFile == null ? sidecar : new FileOutputStream(pageFile)) {
                    totalBytes += ComicZipImport.transfer(zip, out, buffer,
                            ComicFlow.MAX_UNCOMPRESSED - totalBytes, null, check);
                }
                if (pageFile != null) extractedFiles.put(name, pageFile);
            }
            paths.verifyParents(check);
            List<String> ordered = ComicFlow.imagePages(names);
            for (int i = 0; i < ordered.size(); i++) {
                check.run();
                String name = ordered.get(i);
                File page = new File(cacheDir, String.format(java.util.Locale.ROOT, "%06d.img", i));
                if (!extractedFiles.get(name).renameTo(page)) throw new java.io.IOException("无法保存漫画页缓存");
                extractedFiles.put(name, page);
            }
            java.util.Set<String> readingPages = new java.util.HashSet<>(ordered);
            for (java.util.Map.Entry<String, File> cached : extractedFiles.entrySet()) {
                if (!readingPages.contains(cached.getKey())) cached.getValue().delete();
            }
            if (ordered.isEmpty()) throw new java.io.IOException("未找到可用图片页");
            boolean split = subChaptersFromOrdered(ordered, extractedFiles, cacheDir, metadata, check);
            if (!split) writeCachedNames(cacheDir, ordered);
            ComicCacheFiles.publish(cacheDir, split);
        }
    }

    /** 解压完成后回主线程统一设置页列表/进度/继续弹窗（ZIP 与 RAR 共用，逐字取自原 ZIP 分支）。 */
    private void noteSourceComicOpened(Uri uri) {
        if (ComicProgressStore.sourceKeyFor(uri) == null) return;
        String bookId = SourceComicIndex.bookIdFromFile(uri.getLastPathSegment());
        getSharedPreferences("reader", 0).edit().putLong("opened_" + bookId, System.currentTimeMillis()).apply();
    }

    private void applyLoadedPages(java.util.List<File> pages, java.util.List<String> names, Uri finalUri) {
        releasePages();
        pageFiles.addAll(pages); pageNames.addAll(names);
        if (pageFiles.isEmpty()) { resetPageDisplay("未找到可用图片页"); return; }
        comicDisplayName = ComicProgressStore.displayNameFor(this, finalUri);
        String sourceKey = ComicProgressStore.sourceKeyFor(finalUri);
        if (sourceKey != null) noteSourceComicOpened(finalUri);
        comicKey = sourceKey != null ? sourceKey : progressStore.keyFor(comicDisplayName, pageFiles.size(), pageNames.get(0));
        int savedPage = sourceKey != null ? progressStore.page(comicKey) : progressStore.page(comicKey, pageFiles.size());
        boolean hasProgress = savedPage > 0;
        currentPage = hasProgress ? Math.min(savedPage, pageFiles.size() - 1) : 0;
        prepareVirtualPages(false);
        showPage();
        Toast.makeText(this, "共 " + pageFiles.size() + " 页", Toast.LENGTH_SHORT).show();
        if (hasProgress) {
            final int resumeAt = currentPage;
            new android.app.AlertDialog.Builder(this).setTitle("继续阅读？")
                    .setMessage("将从第 " + (resumeAt + 1) + " / " + pageFiles.size() + " 页继续。")
                    .setNegativeButton("从头", (d, w) -> {
                        currentPage = 0;
                        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, 0);
                        showPage();
                    })
                    .setPositiveButton("继续", (d, w) -> {
                        currentPage = resumeAt;
                        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, resumeAt);
                        showPage();
                    })
                    .setOnCancelListener(d -> {
                        currentPage = resumeAt;
                        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, resumeAt);
                        showPage();
                    })
                    .show();
        } else {
            comicStatus.setText("从第 1 页开始");
        }
    }

    /**
     * 阶段 2-B 补遗：把已解压的扁平页按子目录分章（仅 ≥2 章时启用，单章保持旧行为）。
     * 每个子章的页移动（rename）到独立子目录，写 subchapters.json 供冷启动恢复。
     * @return true 表示已成功拆分并填充 subChapters（调用方应改走 enterSubChapter）
     */
    private boolean subChaptersFromOrdered(List<String> ordered, Map<String, File> extractedFiles,
                                           File cacheDir, VeneraComicMetadata metadata, Runnable check) throws java.io.IOException {
        List<String> titles = new ArrayList<>();
        List<ComicFlow.Segment> segments = metadata.split(ordered, titles);
        if (segments.isEmpty()) segments = ComicChapters.fromEntryNames(ordered);
        if (segments.size() < 2) return false;
        StringBuilder index = new StringBuilder();
        for (ComicFlow.Segment segment : segments) {
            check.run();
            File subDir = new File(cacheDir, "sub-" + segment.eid);
            if (!subDir.mkdir()) throw new java.io.IOException("无法创建漫画子章缓存");
            int page = 0;
            for (String image : segment.images) {
                check.run();
                File dest = new File(subDir, String.format(java.util.Locale.ROOT, "%06d.img", page++));
                java.nio.file.Files.move(extractedFiles.get(image).toPath(), dest.toPath());
            }
            writeCachedNames(subDir, segment.images);
            // 缓存键会折叠大小写、空格和标点，不能直接用作书中的章名。
            String title = titles.isEmpty() ? ComicChapters.directoryTitle(segment, metadata.bookRoot())
                    : titles.get(segment.chapter - 1);
            index.append(segment.eid).append('|').append(title).append('|').append(page).append('\n');
        }
        java.nio.file.Files.write(new File(cacheDir, SUB_INDEX).toPath(),
                index.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return true;
    }

    /** 缓存命中与重新解压使用同一定位规则。章节缺失或从未阅读时，安全回到首章。 */
    private int resumeChapterIndex() {
        String saved = progressStore.lastChapter(comicChapterId);
        for (int i = 0; i < subChapters.size(); i++) {
            if (subChapters.get(i).eid.equals(saved)) return i;
        }
        return 0;
    }

    /** 进入指定子章：加载该子目录的页到 pageFiles/pageNames 并显示。 */
    private void enterSubChapter(int index, Uri finalUri, boolean showToast) {
        if (index < 0 || index >= subChapters.size()) return;
        SubChapter sc = subChapters.get(index);
        java.util.List<File> files = listPageFiles(sc.dir);
        if (files.isEmpty()) {
            Toast.makeText(this, "该章节没有可用图片页", Toast.LENGTH_SHORT).show();
            return;
        }
        subChapterIndex = index;
        java.util.List<String> names = readCachedNames(sc.dir);
        if (names.size() != files.size()) {
            names = new ArrayList<>();
            for (int i = 0; i < files.size(); i++) names.add(String.format(java.util.Locale.ROOT, "%06d.img", i));
        }
        releasePages(); // 子章的页索引从 0 开始，不能复用上一章同索引的位图。
        pageFiles.addAll(files); pageNames.addAll(names);
        comicDisplayName = ComicProgressStore.displayNameFor(this, finalUri);
        // 子章进度键：书名 + 子章 eid，保证不同子章进度独立
        comicKey = progressStore.keyFor(comicDisplayName + "#" + sc.eid, pageFiles.size(),
                names.isEmpty() ? "" : names.get(0));
        int saved = progressStore.page(comicKey, pageFiles.size());
        currentPage = saved > 0 ? Math.min(saved, pageFiles.size() - 1) : 0;
        prepareVirtualPages(false);
        showPage();
        if (showToast) Toast.makeText(this, "第 " + (index + 1) + " 章 · " + sc.title, Toast.LENGTH_SHORT).show();
    }

    /** 从缓存目录的 subchapters.json 恢复子章列表；无清单/解析失败返回 false。 */
    private boolean restoreSubChapters(File dir) {
        File index = new File(dir, SUB_INDEX);
        if (!index.isFile()) return false;
        subChapters = new ArrayList<>();
        try {
            String content = new String(java.nio.file.Files.readAllBytes(index.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            for (String line : content.split("\n")) {
                if (line.trim().isEmpty()) continue;
                String[] parts = line.split("\\|", -1);
                if (parts.length != 3 || !ComicChapters.validCacheId(parts[0]))
                    throw new java.io.IOException("漫画子章清单无效");
                File subDir = new File(dir, "sub-" + parts[0]);
                int expected = Integer.parseInt(parts[2]);
                java.util.List<String> names = readCachedNames(subDir);
                if (names.size() != expected || ComicCacheFiles.completePages(subDir, expected) == null)
                    throw new java.io.IOException("漫画子章缓存不完整");
                subChapters.add(new SubChapter(parts[0], parts[1], subDir, names));
            }
            if (subChapters.size() < 2) { subChapters.clear(); return false; }
            subChapterIndex = -1;
            return true;
        } catch (Exception e) { subChapters.clear(); return false; }
    }

    /** 切到相邻子章；无相邻返回 false。 */
    private boolean switchSubChapter(int delta, Uri finalUri) {
        int target = subChapterIndex + delta;
        if (subChapterIndex < 0 || target < 0 || target >= subChapters.size()) return false;
        enterSubChapter(target, finalUri, true);
        return true;
    }

    /** RAR 解压到缓存目录；成功 true，失败在 UI 线程提示并清理目录（与 ZIP 分支同口径）。 */
    private void extractRarInto(Uri uri, File cacheDir, int gen) throws Exception {
        long limit = org.openleaf.reader.core.BookParser.MAX_IMPORT_BYTES;
        // Use the chosen chapter URI, never the first book ID from the launch intent.
        try (BookAccess access = "file".equals(uri.getScheme())
                ? BookAccess.local(new File(uri.getPath())) : BookAccess.source(this, uri, limit, null)) {
            List<String> entries = RarArchive.imageEntries(access.file);
            if (entries.isEmpty() || entries.size() > ComicFlow.MAX_ENTRIES)
                throw new java.io.IOException("图片条目数无效或超限");
            long total = 0;
            for (int i = 0; i < entries.size(); i++) {
                checkLoad(gen);
                File page = new File(cacheDir, String.format(java.util.Locale.ROOT, "%06d.img", i));
                RarArchive.extract(access.file, entries.get(i), page);
                total += page.length();
                if (total > ComicFlow.MAX_UNCOMPRESSED) throw new java.io.IOException("总展开超过 512MB");
            }
            writeCachedNames(cacheDir, entries);
            ComicCacheFiles.publish(cacheDir, false);
        }
    }

    private int physicalPageCount() {
        return !folderPageUris.isEmpty() ? folderPageUris.size() : pageFiles.size();
    }

    private int virtualPageCount() {
        return virtualPages.size();
    }

    /** 初始化物理页宽高表并构建逻辑虚拟页列表。 */
    private void prepareVirtualPages(boolean keepPosition) {
        int count = physicalPageCount();
        pageWidths = new int[count];
        pageHeights = new int[count];
        boundsProbed = false;
        rebuildVirtualPages(keepPosition);
        if (splitWidePages && count > 0) {
            probeBoundsAsync(loadGeneration);
        }
    }

    /** 后台探测所有物理页宽高（仅 inJustDecodeBounds，零像素分配），完成后刷新跨页切分虚拟页。 */
    private void probeBoundsAsync(int gen) {
        final int count = physicalPageCount();
        if (count <= 0) return;
        webtoonDecodeExecutor.execute(() -> {
            for (int i = 0; i < count; i++) {
                if (gen != loadGeneration || isFinishing() || isDestroyed()) return;
                probeBoundsFor(i);
            }
            boundsProbed = true;
            mainHandler.post(() -> {
                if (gen != loadGeneration || isFinishing() || isDestroyed()) return;
                rebuildVirtualPages(true);
                showPage();
            });
        });
    }

    /** 根据 splitWidePages / rtl 重建虚拟页列表（纯内存映射，不阻塞主线程）。 */
    private void rebuildVirtualPages(boolean keepPosition) {
        int anchorPhysical = keepPosition
                ? ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage)
                : currentPage;
        int count = physicalPageCount();
        if (count <= 0) {
            virtualPages = new ArrayList<>();
            currentVirtualPage = 0;
            currentPage = 0;
            if (webtoonAdapter != null) webtoonAdapter.notifyDataSetChanged();
            return;
        }
        if (pageWidths.length != count || pageHeights.length != count) {
            pageWidths = new int[count];
            pageHeights = new int[count];
            boundsProbed = false;
        }
        virtualPages = ComicViewerPolicy.buildVirtualPages(pageWidths, pageHeights, splitWidePages, rtl);
        currentVirtualPage = ComicViewerPolicy.mapPhysicalToVirtual(virtualPages, anchorPhysical);
        currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
        if (webtoonAdapter != null) webtoonAdapter.notifyDataSetChanged();
    }

    /** 惰性探测单张物理页原始尺寸（inJustDecodeBounds，不分配像素内存）。 */
    private void probeBoundsFor(int physicalIndex) {
        if (physicalIndex < 0 || physicalIndex >= physicalPageCount()) return;
        if (pageWidths[physicalIndex] > 0 && pageHeights[physicalIndex] > 0) return;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        try {
            if (!folderPageUris.isEmpty()) {
                try (InputStream in = getContentResolver().openInputStream(folderPageUris.get(physicalIndex))) {
                    if (in != null) BitmapFactory.decodeStream(in, null, opts);
                }
            } else if (physicalIndex < pageFiles.size()) {
                BitmapFactory.decodeFile(pageFiles.get(physicalIndex).getAbsolutePath(), opts);
            }
        } catch (Exception ignored) { }
        if (opts.outWidth > 0 && opts.outHeight > 0) {
            pageWidths[physicalIndex] = opts.outWidth;
            pageHeights[physicalIndex] = opts.outHeight;
        }
    }

    /** 按自适应采样率解码物理页（同时支持缓存文件与 SAF 图片文件夹直读）。 */
    private Bitmap decodePhysicalBitmap(int physicalIndex, int maxDim) {
        if (physicalIndex < 0 || physicalIndex >= physicalPageCount()) return null;
        probeBoundsFor(physicalIndex);
        BitmapFactory.Options options = new BitmapFactory.Options();
        int rawW = physicalIndex < pageWidths.length ? pageWidths[physicalIndex] : 0;
        int rawH = physicalIndex < pageHeights.length ? pageHeights[physicalIndex] : 0;
        options.inSampleSize = (rawW > 0 && rawH > 0)
                ? ComicViewerPolicy.computeSampleSize(rawW, rawH, maxDim)
                : 2;
        try {
            if (!folderPageUris.isEmpty()) {
                try (InputStream in = getContentResolver().openInputStream(folderPageUris.get(physicalIndex))) {
                    return in == null ? null : BitmapFactory.decodeStream(in, null, options);
                }
            }
            return BitmapFactory.decodeFile(pageFiles.get(physicalIndex).getAbsolutePath(), options);
        } catch (OutOfMemoryError oom) {
            options.inSampleSize = Math.max(4, options.inSampleSize * 2);
            try {
                if (!folderPageUris.isEmpty()) {
                    try (InputStream in = getContentResolver().openInputStream(folderPageUris.get(physicalIndex))) {
                        return in == null ? null : BitmapFactory.decodeStream(in, null, options);
                    }
                }
                return BitmapFactory.decodeFile(pageFiles.get(physicalIndex).getAbsolutePath(), options);
            } catch (Throwable ignored) { return null; }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** v0.74.0：Mihon 风格自动裁切白边/黑边/纯色边距（降采样快速检测，原图精确映射）。 */
    private Bitmap applyAutoCrop(Bitmap src) {
        if (src == null || src.getWidth() < 16 || src.getHeight() < 16) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        int maxSample = 160;
        int sampleW = w;
        int sampleH = h;
        Bitmap probe = src;
        if (Math.max(w, h) > maxSample) {
            double scale = (double) maxSample / Math.max(w, h);
            sampleW = Math.max(16, (int) Math.round(w * scale));
            sampleH = Math.max(16, (int) Math.round(h * scale));
            probe = Bitmap.createScaledBitmap(src, sampleW, sampleH, false);
        }
        int[] pixels = new int[sampleW * sampleH];
        probe.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH);
        if (probe != src) probe.recycle();
        CropRect detected = ComicViewerPolicy.detectCropRect(pixels, sampleW, sampleH);
        if (!detected.cropped) return src;
        CropRect mapped = detected.scaleTo(w, h, sampleW, sampleH);
        if (!mapped.cropped || mapped.width() <= 0 || mapped.height() <= 0) return src;
        try {
            return Bitmap.createBitmap(src, mapped.left, mapped.top, mapped.width(), mapped.height());
        } catch (Throwable ignored) {
            return src;
        }
    }

    /** 按虚拟页索引取位图：LRU 缓存 + 跨页半页切分 + 自动裁边。 */
    private Bitmap bitmapOf(int virtualIndex) {
        if (virtualIndex < 0 || virtualIndex >= virtualPages.size()) return null;
        VirtualPage vp = virtualPages.get(virtualIndex);
        String key = vp.cacheKey(autoCropBorders);
        synchronized (bitmapCache) {
            Bitmap cached = bitmapCache.get(key);
            if (cached != null && !cached.isRecycled()) return cached;
        }
        int screenMax = Math.max(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        int maxDim = Math.max(1600, Math.min(2560, screenMax));
        Bitmap full = decodePhysicalBitmap(vp.physicalIndex, maxDim);
        if (full == null) return null;
        Bitmap result = full;
        if (vp.half != PageHalf.FULL) {
            int[] bounds = ComicViewerPolicy.halfCropBounds(full.getWidth(), full.getHeight(), vp.half);
            int bw = bounds[2] - bounds[0];
            int bh = bounds[3] - bounds[1];
            if (bw > 0 && bh > 0) {
                try {
                    result = Bitmap.createBitmap(full, bounds[0], bounds[1], bw, bh);
                } catch (Throwable ignored) {
                    result = full;
                }
            }
        }
        if (autoCropBorders && result != null) {
            result = applyAutoCrop(result);
        }
        if (result != null) {
            synchronized (bitmapCache) {
                bitmapCache.put(key, result);
            }
        }
        return result;
    }

    /**
     * 阶段 2-B：按 core/ChapterCache 策略淘汰过远章节缓存，保留 keepIds 指定章节。
     * 当前单章模型传入当前章；接入多章后传入当前 ±1 章。
     */
    private void pruneCacheDirs(java.util.Set<String> keepIds, int gen) {
        java.io.File[] dirs = getCacheDir().listFiles((dir, name) -> name.startsWith("comic-"));
        if (dirs == null) return;
        java.util.Set<String> names = new java.util.HashSet<>();
        for (java.io.File d : dirs) names.add(d.getName());
        java.util.List<String> evictable = org.openleaf.reader.core.ChapterCache.evictable(names, keepIds);
        for (String name : evictable) {
            if (gen != loadGeneration) return; // 代次变了（用户切章）立即停手
            deleteRecursive(new java.io.File(getCacheDir(), name));
        }
    }

    /** 把原始页名清单写入缓存目录（UTF-8，每行一名），供缓存命中时恢复进度指纹。 */
    private static void writeCachedNames(File dir, List<String> names) throws java.io.IOException {
        try (java.io.BufferedWriter w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                new java.io.FileOutputStream(new File(dir, "names.txt")), java.nio.charset.StandardCharsets.UTF_8))) {
            for (String name : names) { w.write(name == null ? "" : name.replace('\r', '_').replace('\n', '_')); w.newLine(); }
        }
    }

    /** 读回原始页名清单；文件不存在返回空列表。 */
    private java.util.List<String> readCachedNames(File dir) {
        java.util.List<String> out = new ArrayList<>();
        File f = new File(dir, "names.txt");
        if (!f.isFile()) return out;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) out.add(line);
        } catch (Exception ignored) { }
        return out;
    }

    /** 从已缓存目录列出页文件（按 000000.img 自然序）。 */
    private java.util.List<File> listPageFiles(File dir) {
        java.util.List<File> out = new java.util.ArrayList<>();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".img"));
        if (files == null) return out;
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        out.addAll(java.util.Arrays.asList(files));
        return out;
    }

    /** 从已缓存章节恢复阅读进度（复用现有指纹进度逻辑）。 */
    private void restoreProgressForCurrent() {
        if (pageFiles.isEmpty()) return;
        comicDisplayName = ComicProgressStore.displayNameFor(this, comicCurrentUri);
        String sourceKey = ComicProgressStore.sourceKeyFor(comicCurrentUri);
        if (sourceKey != null) noteSourceComicOpened(comicCurrentUri);
        comicKey = sourceKey != null ? sourceKey : progressStore.keyFor(comicDisplayName, pageFiles.size(),
                pageNames.isEmpty() ? "" : pageNames.get(0));
        int saved = sourceKey != null ? progressStore.page(comicKey) : progressStore.page(comicKey, pageFiles.size());
        currentPage = saved > 0 ? Math.min(saved, pageFiles.size() - 1) : 0;
    }

    private static void deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteRecursive(child);
        }
        file.delete();
    }

    /** 阶段 4：点页打开大图浮层（双指缩放/双击切换/拖动平移/点击关闭）。 */
    private void openZoom(int virtualIndex) {
        if (isFinishing() || isDestroyed() || virtualIndex < 0 || virtualIndex >= virtualPages.size()) return;
        Bitmap bmp = bitmapOf(virtualIndex);
        if (bmp == null) return;
        if (zoomDialog != null && zoomDialog.isShowing()) zoomDialog.dismiss();
        ZoomImageView zoom = new ZoomImageView(this, bmp, einkMode);
        int paper = EinkMode.paper(einkMode, 0xFF000000);
        int ink = EinkMode.ink(einkMode, 0xFFF5F5F5);
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout content = Ui.column(this);
        content.setBackgroundColor(paper);
        LinearLayout bar = Ui.row(this);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 8), 0);
        TextView page = Ui.text(this, (virtualIndex + 1) + " / " + virtualPages.size(), 14, ink);
        page.setContentDescription("第 " + (virtualIndex + 1) + " 页，共 " + virtualPages.size() + " 页");
        bar.addView(page, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(zoomAction("适屏", "恢复适屏", ink, zoom::reset));
        bar.addView(zoomAction("关闭", "关闭漫画大图", ink, dialog::dismiss));
        content.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        zoom.setOnClickListener(v -> dialog.dismiss());
        content.addView(zoom, new LinearLayout.LayoutParams(-1, 0, 1f));
        dialog.setContentView(content);
        dialog.setOnDismissListener(d -> { if (zoomDialog == dialog) zoomDialog = null; });
        zoomDialog = dialog;
        dialog.show();
    }

    private Button zoomAction(String label, String description, int ink, Runnable action) {
        Button button = Ui.linkButton(this, label, action, description);
        button.setTextColor(ink);
        return button;
    }

    private String pageLabelSuffix(VirtualPage vp) {
        if (vp == null || vp.half == PageHalf.FULL) return "";
        return vp.half == PageHalf.LEFT ? "（左半）" : "（右半）";
    }

    private void updateWebtoonChrome() {
        int total = virtualPages.size();
        if (total <= 0) return;
        int idx = Math.max(0, Math.min(total - 1, currentVirtualPage));
        VirtualPage vp = virtualPages.get(idx);
        screenIndices = new int[]{idx};
        pageLabel.setText((idx + 1) + " / " + total + "\n条漫");
        pageLabel.setContentDescription("跳转页码：第 " + (idx + 1) + " 页，共 " + total + " 页，条漫");
        String chapter = subChapterIndex >= 0 && subChapters.size() > 1
                ? "第 " + (subChapterIndex + 1) + " / " + subChapters.size() + " 章" : "";
        String detail = vp.physicalIndex < pageNames.size()
                ? pageNames.get(vp.physicalIndex) + pageLabelSuffix(vp) : "";
        comicStatus.setText(chapter.isEmpty() ? detail : detail.isEmpty() ? chapter : chapter + " · " + detail);
        if (!canGoNext()) stopAuto();
        applyNavEnabled();
    }

    private void showPage() {
        int total = virtualPages.size();
        if (total == 0) return;
        if (webtoonMode) {
            imageView.setVisibility(View.GONE);
            leftView.setVisibility(View.GONE);
            rightView.setVisibility(View.GONE);
            webtoonList.setVisibility(View.VISIBLE);
            int stageW = stageView != null && stageView.getWidth() > 0
                    ? stageView.getWidth() : getResources().getDisplayMetrics().widthPixels;
            int padPx = ComicViewerPolicy.webtoonSidePaddingPx(stageW, webtoonSidePaddingPercent);
            webtoonList.setPadding(padPx, 0, padPx, 0);
            currentVirtualPage = Math.max(0, Math.min(total - 1, currentVirtualPage));
            currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
            if (webtoonAdapter != null) webtoonAdapter.notifyDataSetChanged();
            webtoonList.setSelection(currentVirtualPage);
            updateWebtoonChrome();
            applyDim();
            applyEinkFilter();
            persistProgress();
            return;
        }
        webtoonList.setVisibility(View.GONE);
        // 对齐所有入口（恢复、跳页、切布局），避免从双页的第二张开始漏翻。
        currentVirtualPage = ComicSlots.alignFirstIndex(currentVirtualPage, coverMode, total);
        currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
        // 0.43.0：本屏索引统一由 ComicSlots 计算（单页 1 张，双页最多 2 张）
        screenIndices = ComicSlots.screenImages(currentVirtualPage, total, coverMode);
        failedSingle = false; failedLeft = false; failedRight = false;
        if (screenIndices.length == 2) {
            // 双页：RTL 时视觉左=第二张、视觉右=第一张（先读右），沿用原映射
            imageView.setVisibility(View.GONE);
            leftView.setVisibility(View.VISIBLE); rightView.setVisibility(View.VISIBLE);
            Bitmap first = bitmapOf(screenIndices[0]);
            Bitmap second = bitmapOf(screenIndices[1]);
            failedLeft = (rtl ? second : first) == null;
            failedRight = (rtl ? first : second) == null;
            leftView.setImageBitmap(rtl ? second : first);
            rightView.setImageBitmap(rtl ? first : second);
        } else {
            // 单页（含双页模式下封面独占/末页仅剩一张）
            leftView.setVisibility(View.GONE); rightView.setVisibility(View.GONE);
            imageView.setVisibility(View.VISIBLE);
            Bitmap single = bitmapOf(screenIndices.length > 0 ? screenIndices[0] : currentVirtualPage);
            failedSingle = single == null;
            imageView.setImageBitmap(single);
        }
        // 页码标签用虚拟页索引（本屏首/尾 +1）
        int firstIndex = screenIndices.length > 0 ? screenIndices[0] : currentVirtualPage;
        int lastIndex = screenIndices.length > 0 ? screenIndices[screenIndices.length - 1] : currentVirtualPage;
        int firstPage = firstIndex + 1;
        int lastPage = lastIndex + 1;
        String failHint = failureHint();
        String range = firstPage == lastPage ? String.valueOf(firstPage) : firstPage + "–" + lastPage;
        String spread = screenIndices.length == 2 ? "双页"
                : coverMode == CoverMode.DOUBLE_NO_COVER && firstIndex == 0 ? "封面"
                : coverMode != CoverMode.ALL_SINGLE && firstIndex == total - 1 ? "单张末页" : "单页";
        pageLabel.setText(range + " / " + total + "\n" + spread);
        pageLabel.setContentDescription("跳转页码：第 " + range + " 页，共 " + total + " 页，" + spread);
        String chapter = subChapterIndex >= 0 && subChapters.size() > 1
                ? "第 " + (subChapterIndex + 1) + " / " + subChapters.size() + " 章" : "";
        VirtualPage firstVp = firstIndex >= 0 && firstIndex < virtualPages.size() ? virtualPages.get(firstIndex) : null;
        String detail = !failHint.isEmpty() ? failHint
                : screenIndices.length == 1 && firstVp != null && firstVp.physicalIndex < pageNames.size()
                ? pageNames.get(firstVp.physicalIndex) + pageLabelSuffix(firstVp) : "";
        comicStatus.setText(chapter.isEmpty() ? detail : detail.isEmpty() ? chapter : chapter + " · " + detail);
        // 一次性 Toast：仅在"无失败 → 有失败"跃迁时提醒，自动翻页不反复打扰
        boolean hasFailure = !failHint.isEmpty();
        if (hasFailure && !lastFailureShown)
            Toast.makeText(this, "图片加载失败，点失败页可重试", Toast.LENGTH_SHORT).show();
        lastFailureShown = hasFailure;
        if (!canGoNext()) stopAuto();
        applyNavEnabled();
        applyDim();
        applyEinkFilter();
        persistProgress();
    }

    /** v2.1：失败页就地提示文案（单页/双页左右各自带真实页码）。 */
    private String failureHint() {
        StringBuilder sb = new StringBuilder();
        if (failedSingle && screenIndices.length > 0)
            sb.append(" · 第 ").append(screenIndices[0] + 1).append(" 页加载失败，点该页重试");
        if (failedLeft && screenIndices.length == 2)
            sb.append(" · 第 ").append(visualLeftIndex() + 1).append(" 页加载失败，点该页重试");
        if (failedRight && screenIndices.length == 2)
            sb.append(" · 第 ").append(visualRightIndex() + 1).append(" 页加载失败，点该页重试");
        return sb.toString();
    }

    /** 记录每次点击的按下坐标；只有 tapgrid 开启且非条漫时才使用。 */
    private void rememberTapX(View view) {
        view.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                lastTapX = event.getX();
                lastTapView = v;
            }
            // 返回 false：不拦截长按、点击等既有手势，仅旁路记录坐标。
            return false;
        });
    }

    /** v2.1：点页——失败页就地重试；正常页仍进大图缩放（openZoom 未改）。 */
    private void onPageClick(boolean failed, int index) {
        if (failed && index >= 0) retryPage(index);
        else openZoom(index);
    }

    /**
     * 点击分区（借鉴 Kotatsu tapgrid）：默认关闭，行为完全等同旧版点页放大/失败重试；
     * 开启且为翻页模式时，按点击横坐标与阅读方向映射上一页/下一页，中央区保留原放大行为。
     * 失败页优先重试，避免分区把加载失败误当成翻页。
     */
    private void onPageClick(View view, boolean failed, int index) {
        if (!tapZonesEnabled || webtoonMode) {
            onPageClick(failed, index);
            return;
        }
        if (failed && index >= 0) {
            retryPage(index);
            return;
        }
        float rawX = lastTapView == view ? lastTapX : view.getWidth() / 2f;
        lastTapX = Float.NaN;
        lastTapView = null;
        // 分区按整块舞台宽度判定：双页视图的左右 ImageView 各占半宽，但触摸 x 是相对各自的；
        // 加上 view 在舞台中的偏移即可得到整屏坐标，三区语义与单页、LTR/RTL 保持一致。
        float stageX = view.getX() + rawX;
        ComicTapZones.Zone zone = ComicTapZones.zone(
                stageX, Math.max(stageView != null ? stageView.getWidth() : view.getWidth(), 1), rtl);
        if (zone == ComicTapZones.Zone.CENTER) {
            openZoom(index);
        } else if (zone == ComicTapZones.Zone.NEXT) {
            next();
        } else {
            previous();
        }
    }

    private void applyComicBgAndAwake() {
        if (stageView != null) {
            int color = einkMode ? EinkMode.PAPER
                    : COMIC_BG_COLORS[Math.max(0, Math.min(COMIC_BG_COLORS.length - 1, comicBgMode))];
            stageView.setBackgroundColor(color);
        }
        if (getWindow() != null) {
            if (keepScreenOn) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /** v0.68：长按漫画页弹出图片操作菜单（借鉴 VeneraX v3.0.4 图片操作菜单）。 */
    private void showPageActionsMenu(int virtualIndex) {
        if (virtualIndex < 0 || virtualIndex >= virtualPages.size()) return;
        VirtualPage vp = virtualPages.get(virtualIndex);
        int phys = vp.physicalIndex;
        File pageFile = phys >= 0 && phys < pageFiles.size() ? pageFiles.get(phys) : null;
        String displayName = phys >= 0 && phys < pageNames.size() ? pageNames.get(phys)
                : (pageFile == null ? "未知" : pageFile.getName());
        String[] actions = {
                "查看大图缩放",
                "查看当前页信息",
                "重新加载本页",
                "☀ 阅读亮度设置",
                "页码跳转"
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle("第 " + (virtualIndex + 1) + " / " + virtualPages.size() + " 页" + pageLabelSuffix(vp))
                .setItems(actions, (d, which) -> {
                    if (which == 0) openZoom(virtualIndex);
                    else if (which == 1) {
                        Bitmap bmp = bitmapOf(virtualIndex);
                        String res = bmp == null ? "未解码" : (bmp.getWidth() + " × " + bmp.getHeight() + " px");
                        String sizeStr = pageFile != null && pageFile.exists()
                                ? ((pageFile.length() / 1024L) + " KB")
                                : (!folderPageUris.isEmpty() ? "文件夹直读" : "未知");
                        String info = "页码：第 " + (virtualIndex + 1) + " / " + virtualPages.size() + " 页" + pageLabelSuffix(vp) + "\n"
                                + "文件名：" + displayName + "\n"
                                + "分辨率：" + res + "\n"
                                + "来源：" + sizeStr + "\n"
                                + "阅读模式：" + (webtoonMode ? "条漫（留白 " + webtoonSidePaddingPercent + "%）" : "翻页") + "\n"
                                + "自动裁边：" + (autoCropBorders ? "已开启" : "已关闭") + "\n"
                                + "跨页切分：" + (splitWidePages ? "已开启" : "已关闭") + "\n"
                                + "阅读背景：" + COMIC_BG_LABELS[Math.max(0, Math.min(COMIC_BG_LABELS.length - 1, comicBgMode))] + "\n"
                                + "墨水屏灰度：" + (einkMode ? "已开启" : "已关闭");
                        new android.app.AlertDialog.Builder(this)
                                .setTitle("当前页信息")
                                .setMessage(info)
                                .setPositiveButton("确定", null)
                                .show();
                    } else if (which == 2) retryPage(virtualIndex);
                    else if (which == 3) ReaderBrightness.showDialog(this);
                    else if (which == 4) showPageJumpDialog();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** v2.1：重试入口——清掉该页位图缓存后重新解码本屏。 */
    private void retryPage(int virtualIndex) {
        if (virtualIndex < 0 || virtualIndex >= virtualPages.size()) return;
        VirtualPage vp = virtualPages.get(virtualIndex);
        synchronized (bitmapCache) {
            bitmapCache.remove(vp.cacheKey(autoCropBorders));
        }
        showPage();
        boolean ok = bitmapOf(virtualIndex) != null;
        Toast.makeText(this, "第 " + (virtualIndex + 1) + " 页" + (ok ? "已重新加载" : "仍无法加载，请检查文件"),
                Toast.LENGTH_SHORT).show();
    }

    /**
     * v2.1：首末页禁用。仅当"本章已到边界"且"无相邻子章/兄弟章可翻"时才禁用并灰化；
     * 有子章或兄弟章时一律保持 enabled，避免误禁用导致翻不了章。
     */
    private void applyNavEnabled() {
        int total = virtualPages.size();
        boolean loaded = total > 0;
        int prevTarget = !loaded ? -1
                : webtoonMode ? (currentVirtualPage > 0 ? currentVirtualPage - 1 : -1)
                : ComicSlots.advanceFirst(currentVirtualPage, total, coverMode, false);
        int nextTarget = !loaded ? -1
                : webtoonMode ? (currentVirtualPage < total - 1 ? currentVirtualPage + 1 : -1)
                : ComicSlots.advanceFirst(currentVirtualPage, total, coverMode, true);
        boolean hasPrev = loaded && (prevTarget >= 0 || hasPrevSubChapter() || hasPrevSibling());
        boolean hasNext = canGoNext();
        prevPageButton.setEnabled(hasPrev);
        nextPageButton.setEnabled(hasNext);
        pageLabel.setEnabled(loaded);
        autoButton.setEnabled(hasNext);
        prevPageButton.setAlpha(hasPrev ? 1f : 0.4f);
        nextPageButton.setAlpha(hasNext ? 1f : 0.4f);
        prevPageButton.setText(loaded && prevTarget < 0 && hasPrev ? "上一章" : "上一页");
        nextPageButton.setText(loaded && nextTarget < 0 && hasNext ? "下一章" : "下一页");
    }

    private boolean canGoNext() {
        int total = virtualPages.size();
        if (total == 0) return false;
        boolean hasNextInChapter = webtoonMode
                ? currentVirtualPage < total - 1
                : ComicSlots.advanceFirst(currentVirtualPage, total, coverMode, true) >= 0;
        return hasNextInChapter || hasNextSubChapter() || hasNextSibling();
    }

    /** 是否还有上一/下一子章（与 next()/previous() 的 switchSubChapter 口径一致）。 */
    private boolean hasPrevSubChapter() { return !subChapters.isEmpty() && subChapterIndex > 0; }
    private boolean hasNextSubChapter() {
        return !subChapters.isEmpty() && subChapterIndex >= 0 && subChapterIndex < subChapters.size() - 1;
    }
    /** 是否还有上一/下一兄弟章（与 loadSiblingChapter 口径一致）；无法确认时返回 false。 */
    private boolean hasPrevSibling() { return comicSeriesIndex > 0 && comicSeriesIndex < comicSeries.size(); }
    private boolean hasNextSibling() {
        return comicSeriesIndex >= 0 && comicSeriesIndex < comicSeries.size() - 1;
    }

    private void updateReadingMethodLabel() {
        String base;
        if (webtoonMode) {
            base = "条漫" + (webtoonSidePaddingPercent > 0 ? "·留白" + webtoonSidePaddingPercent + "%" : "");
        } else {
            String direction = rtl ? "从右到左" : "从左到右";
            String layout = coverMode == CoverMode.ALL_SINGLE ? "单页"
                    : coverMode == CoverMode.DOUBLE_NO_COVER ? "双页·封面单独" : "双页";
            base = direction + " · " + layout;
        }
        StringBuilder tags = new StringBuilder(base);
        if (autoCropBorders) tags.append(" · 裁边");
        if (splitWidePages) tags.append(" · 切分");
        if (tapZonesEnabled && !webtoonMode) tags.append(" · 分区翻页");
        String summary = tags.toString();
        layoutButton.setText("阅读方式\n" + summary);
        layoutButton.setContentDescription("阅读方式：" + summary);
    }

    /** 视觉左页对应的真实索引：RTL 时是本屏第二张，非 RTL 是第一张。 */
    private int visualLeftIndex() {
        if (screenIndices.length == 0) return -1;
        return screenIndices.length == 1 || !rtl ? screenIndices[0] : screenIndices[1];
    }

    /** 视觉右页对应的真实索引：RTL 时是本屏第一张，非 RTL 是第二张。 */
    private int visualRightIndex() {
        if (screenIndices.length == 0) return -1;
        return screenIndices.length == 1 || rtl ? screenIndices[0] : screenIndices[1];
    }

    /** 数据侧：页码写入独立 SP，apply() 不阻塞 UI。 */
    private void persistProgress() {
        int physCount = physicalPageCount();
        if (progressStore != null && comicKey != null && !comicKey.isEmpty() && physCount > 0) {
            String chapter = subChapterIndex >= 0 && subChapterIndex < subChapters.size()
                    ? subChapters.get(subChapterIndex).eid : null;
            progressStore.save(comicKey, currentPage, physCount, comicDisplayName, comicChapterId, chapter);
        }
    }

    /** 0.43.0 + v0.74.0：按翻页三态或条漫模式计算下一屏；越界(-1)保持原跨章切换逻辑。 */
    private void next() {
        int total = virtualPages.size();
        if (total == 0) return;
        int target = webtoonMode
                ? (currentVirtualPage + 1 < total ? currentVirtualPage + 1 : -1)
                : ComicSlots.advanceFirst(currentVirtualPage, total, coverMode, true);
        if (target >= 0) {
            currentVirtualPage = target;
            currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
            if (webtoonMode) {
                webtoonList.setSelection(currentVirtualPage);
                updateWebtoonChrome();
                persistProgress();
            } else {
                showPage();
            }
        } else {
            // 章末：子目录分章优先（同包内），否则走系列下一章（阶段 2-B 跨章连读）
            boolean moved = !subChapters.isEmpty() && switchSubChapter(1, comicCurrentUri);
            if (!moved && !loadSiblingChapter(1))
                Toast.makeText(this, "已是最后一章", Toast.LENGTH_SHORT).show();
        }
    }

    private void previous() {
        int total = virtualPages.size();
        if (total == 0) return;
        int target = webtoonMode
                ? (currentVirtualPage - 1 >= 0 ? currentVirtualPage - 1 : -1)
                : ComicSlots.advanceFirst(currentVirtualPage, total, coverMode, false);
        if (target >= 0) {
            currentVirtualPage = target;
            currentPage = ComicViewerPolicy.mapVirtualToPhysical(virtualPages, currentVirtualPage);
            if (webtoonMode) {
                webtoonList.setSelection(currentVirtualPage);
                updateWebtoonChrome();
                persistProgress();
            } else {
                showPage();
            }
        } else {
            boolean moved = !subChapters.isEmpty() && switchSubChapter(-1, comicCurrentUri);
            if (!moved && !loadSiblingChapter(-1))
                Toast.makeText(this, "已是第一章", Toast.LENGTH_SHORT).show();
        }
    }

    /** 夜间调光循环：100% → 75% → 50% → 100%；纯视图遮罩，不改图片。 */
    private void cycleDim() {
        dimPercent = dimPercent == 100 ? 75 : dimPercent == 75 ? 50 : 100;
        applyDim();
        Toast.makeText(this, "亮度 " + dimPercent + "%", Toast.LENGTH_SHORT).show();
    }

    private void applyDim() {
        int alpha = (int) ((1f - dimPercent / 100f) * 255);
        dimOverlay.setBackgroundColor(android.graphics.Color.argb(alpha, 0, 0, 0));
    }

    /** 墨水屏开关：灰度滤镜只作用于漫画图片，调光遮罩与页码文字不变。 */
    private void toggleEink() {
        einkMode = !einkMode;
        getSharedPreferences("reader", 0).edit().putBoolean(EinkMode.KEY, einkMode).apply();
        if (einkButton != null) {
            einkButton.setText(einkMode ? "墨水屏：开" : "墨水屏：关");
            einkButton.setContentDescription(einkMode ? "墨水屏：开" : "墨水屏：关");
        }
        applyComicBgAndAwake();
        applyEinkFilter();
    }

    private void applyEinkFilter() {
        android.graphics.ColorMatrixColorFilter filter = einkMode
                ? new android.graphics.ColorMatrixColorFilter(
                        new android.graphics.ColorMatrix(EinkMode.grayscaleMatrix())) : null;
        imageView.setColorFilter(filter);
        leftView.setColorFilter(filter);
        rightView.setColorFilter(filter);
        if (webtoonList != null) {
            for (int i = 0; i < webtoonList.getChildCount(); i++) {
                View child = webtoonList.getChildAt(i);
                if (child instanceof ImageView) ((ImageView) child).setColorFilter(filter);
            }
        }
    }

    private void resetPageDisplay(String status) {
        stopAuto();
        screenIndices = new int[0];
        imageView.setImageDrawable(null);
        leftView.setImageDrawable(null);
        rightView.setImageDrawable(null);
        imageView.setVisibility(View.GONE);
        leftView.setVisibility(View.GONE);
        rightView.setVisibility(View.GONE);
        if (webtoonList != null) webtoonList.setVisibility(View.GONE);
        if (webtoonAdapter != null) webtoonAdapter.notifyDataSetChanged();
        lastFailureShown = false;
        pageLabel.setText("未载入");
        pageLabel.setContentDescription(null);
        comicStatus.setText(status);
        applyNavEnabled();
    }

    private void releasePages() {
        // 不主动 recycle：ImageView 可能仍持有同一 Bitmap 引用，recycle 会导致绘制崩溃；交给 GC
        synchronized (bitmapCache) {
            bitmapCache.clear();
        }
        pageFiles.clear();
        folderPageUris.clear();
        pageNames.clear();
        virtualPages = new ArrayList<>();
        pageWidths = new int[0];
        pageHeights = new int[0];
        boundsProbed = false;
        currentVirtualPage = 0;
        if (webtoonAdapter != null) webtoonAdapter.notifyDataSetChanged();
    }

    // 漫画阅读时长：会话级分段（进入→离开），按 COMIC 口径分列
    private long comicSessionStartMs;

    @Override protected void onResume() {
        super.onResume();
        comicSessionStartMs = System.currentTimeMillis();
    }

    @Override protected void onPause() {
        commitComicSession();
        super.onPause();
    }

    private void commitComicSession() {
        if (comicSessionStartMs <= 0) return;
        long seconds = (System.currentTimeMillis() - comicSessionStartMs) / 1000;
        long startedAt = comicSessionStartMs;
        comicSessionStartMs = 0;
        String bookId = getIntent() == null ? null : getIntent().getStringExtra("bookId");
        if (seconds < org.openleaf.reader.ReadingStatsStore.MIN_SECONDS) return;
        org.openleaf.reader.ReadingStatsStore store = new org.openleaf.reader.ReadingStatsStore(this);
        if (bookId != null && !bookId.isEmpty()) {
            store.addSeconds(bookId, seconds, org.openleaf.reader.core.ReadingLedger.Kind.COMIC, startedAt);
        } else if (comicKey != null && !comicKey.isEmpty()) {
            // 按文件直接打开的漫画没有书库 id：用已有的阅读进度指纹做稳定归属，
            // 写无外键的媒体统计；不塞进 books，也不碰书架心智模型。
            store.addMediaSeconds(org.openleaf.reader.core.ReadingLedger.Kind.COMIC,
                    comicKey, comicDisplayName, seconds, startedAt);
        }
    }

    @Override protected void onDestroy() {
        if (zoomDialog != null && zoomDialog.isShowing()) zoomDialog.dismiss(); // 阶段 4：浮层不泄漏
        zoomDialog = null;
        if (methodDialog != null) methodDialog.dismiss();
        stopAuto();
        loadGeneration++;
        if (loadThread != null) { loadThread.interrupt(); loadThread = null; }
        webtoonDecodeExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        autoHandler.removeCallbacks(autoTick);
        commitComicSession();
        persistProgress(); // onDestroy 兜底一次，必须在 releasePages() 之前
        releasePages();
        super.onDestroy();
    }

    /**
     * v0.74.0：条漫（Webtoon）竖向无缝连续滚动适配器。
     * 按需异步解码 + LRU 命中即显 + 占位高度预估防跳动 + 支持跨页切分/自动裁边/墨水屏滤镜。
     */
    private final class WebtoonAdapter extends android.widget.BaseAdapter {
        @Override public int getCount() { return virtualPages.size(); }
        @Override public Object getItem(int position) {
            return position >= 0 && position < virtualPages.size() ? virtualPages.get(position) : null;
        }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            ImageView iv;
            if (convertView instanceof ImageView) {
                iv = (ImageView) convertView;
            } else {
                iv = new ImageView(ComicActivity.this);
                iv.setAdjustViewBounds(true);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            }
            if (position < 0 || position >= virtualPages.size()) {
                iv.setImageDrawable(null);
                return iv;
            }
            VirtualPage vp = virtualPages.get(position);
            int targetW = (parent != null && parent.getWidth() > 0)
                    ? Math.max(1, parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight())
                    : getResources().getDisplayMetrics().widthPixels;
            int rawW = vp.physicalIndex < pageWidths.length ? pageWidths[vp.physicalIndex] : 0;
            int rawH = vp.physicalIndex < pageHeights.length ? pageHeights[vp.physicalIndex] : 0;
            int estH = ComicViewerPolicy.estimateWebtoonItemHeightPx(rawW, rawH, vp.half, targetW);
            iv.setMinimumHeight(estH);
            iv.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                    android.widget.AbsListView.LayoutParams.MATCH_PARENT,
                    android.widget.AbsListView.LayoutParams.WRAP_CONTENT));
            android.graphics.ColorMatrixColorFilter filter = einkMode
                    ? new android.graphics.ColorMatrixColorFilter(
                            new android.graphics.ColorMatrix(EinkMode.grayscaleMatrix())) : null;
            iv.setColorFilter(filter);
            iv.setContentDescription("条漫第 " + (position + 1) + " 页");
            iv.setOnClickListener(v -> openZoom(position));
            iv.setOnLongClickListener(v -> { showPageActionsMenu(position); return true; });

            String key = vp.cacheKey(autoCropBorders);
            String tag = loadGeneration + ":" + key;
            iv.setTag(tag);
            Bitmap cached;
            synchronized (bitmapCache) {
                cached = bitmapCache.get(key);
            }
            if (cached != null && !cached.isRecycled()) {
                iv.setMinimumHeight(0);
                iv.setImageBitmap(cached);
                return iv;
            }
            iv.setImageDrawable(null);
            final int gen = loadGeneration;
            webtoonDecodeExecutor.execute(() -> {
                if (gen != loadGeneration || isFinishing() || isDestroyed()) return;
                Bitmap decoded = bitmapOf(position);
                mainHandler.post(() -> {
                    if (gen != loadGeneration || isFinishing() || isDestroyed()) return;
                    if (!tag.equals(iv.getTag())) return;
                    if (decoded != null && !decoded.isRecycled()) {
                        iv.setMinimumHeight(0);
                        iv.setImageBitmap(decoded);
                    }
                });
            });
            return iv;
        }
    }
}
