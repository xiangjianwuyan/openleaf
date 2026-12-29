package org.openleaf.reader;

import android.app.Activity;
import android.app.Dialog;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.openleaf.reader.core.ChapterOutline;
import org.openleaf.reader.core.EinkMode;
import org.openleaf.reader.core.ThemePalette;
import org.openleaf.reader.core.TocFilter;
import org.openleaf.reader.core.Direction;
import org.openleaf.reader.core.ReaderNavigationState;
import org.openleaf.reader.core.ReaderJumpTarget;
import org.openleaf.reader.core.TypographyIntent;
import org.openleaf.reader.core.UiTokens;

import java.util.ArrayList;
import java.util.List;

/**
 * Readest 风格阅读器工具栏与浮层面板组件。
 *
 * <p>对应 4 个核心视图：
 * 1. 极简无字单色图标顶栏（书签 / AI翻译 / 标注 / 查找 / 菜单 / 圆形关闭）
 * 2. 固定五图标底栏（目录 / 亮度主题 / 进度 / 排版 / 听书）+ 锚定于底栏上方的内联浮层面板
 * 3. Readest 胶囊滑块排版面板（字号 + 并排页边距/行距 + 更多设置）与进度面板（页码胶囊 + 百分比滑块 + 六键导航）
 * 4. Readest 底部抽屉式目录/笔记/书签三标签页弹窗</p>
 */
final class ReadestReaderChrome {
    static final int TAB_NONE = -1;
    static final int TAB_BRIGHTNESS = 1;
    static final int TAB_PROGRESS = 2;
    static final int TAB_TYPOGRAPHY = 3;

    interface Host {
        // 顶栏动作
        void onToggleBookmark();
        boolean isCurrentChapterBookmarked();
        void onOpenTranslateOrAi();
        void onOpenAnnotations();
        void onOpenSearch();
        void onOpenMoreMenu(View anchor);
        void onCloseReader();
        void onOpenBookDetail();

        // 底栏动作
        void onOpenTocSheet();
        void onOpenSpeech();

        // 进度面板状态与动作
        String getProgressPillLabel();
        int getProgressPercent();
        void onSeekProgressPercent(int percent, boolean finished);
        void onPrevChapter();
        void onPrevPage();
        void onNextPage();
        void onNextChapter();
        void onJumpBack();
        void onJumpForward();
        /** 一次刷新只取一个快照，章节、页、历史和跳转入口共享同一组就绪条件。 */
        ReaderNavigationState navigationState();
        boolean hasProgressIndex();
        String getProgressChapterTitle(int index);
        String getProgressPreviewForPercent(int percent);
        String getProgressHistoryLabel();
        void onSeekChapterPage(int chapterIndex, int pageIndex);

        // 排版面板状态与动作
        int getFontSizeSp();
        void onSetFontSizeSp(int sp);
        // TXT 使用实际边距和行距，EPUB 使用共享排版档位，不能把档位当作 dp 写回。
        int getMarginLevel();
        int maxMarginLevel();
        void onSetMarginLevel(int value);
        int getLineLevel();
        int maxLineLevel();
        void onSetLineLevel(int level);
        boolean canOverrideSpacing();
        void onOpenMoreTypographySettings();

        // 亮度与主题面板状态与动作
        int getThemeIndex();
        boolean isEinkMode();
        void onSelectTheme(int themeIndex);
        void onToggleEinkMode();
        void onOpenThemeSchemes();
        void onBrightnessUpdated();
    }

    interface TocHost {
        String getBookTitle();
        String getBookSubtitle();
        int getCurrentChapterIndex();
        String getCurrentPositionBadge();
        int getChapterCount();
        String getChapterTitle(int index);
        String getChapterBadge(int index);
        boolean isTextFormat();
        void onSelectChapter(int index);
        void onOpenBookDetail();
        void onOpenChapterRules();
        List<AnnotationStore.Record> listAnnotations(boolean bookmarksOnly);
        void onSelectRecord(AnnotationStore.Record record);
        void onAddQuickBookmark();
    }

    private final Activity activity;
    private final Host host;

    private LinearLayout topBar;
    private View topDivider;
    private FrameLayout btnBookmark, btnTranslate, btnAnnotate, btnSearch, btnMenu, btnClose;

    private LinearLayout bottomContainer;
    private FrameLayout panelSlot;
    private View bottomDivider;
    private LinearLayout navBar;
    private FrameLayout tabToc, tabBrightness, tabProgress, tabTypography, tabTts;

    // 内联面板引用，便于实时同步
    private int activeTab = TAB_NONE;
    private TextView progressPill;
    private ReadestPillSlider progressSlider;
    private FrameLayout navPrevChapter, navPrevPage, navUndo, navRedo, navNextPage, navNextChapter;
    private ReadestPillSlider fontSlider, marginSlider, lineSlider;
    private ReadestPillSlider brightnessSlider;
    private TextView followSystemChip;
    private boolean darkChrome;
    private boolean einkChrome;

    ReadestReaderChrome(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    View buildTopBar() {
        LinearLayout wrapper = Ui.column(activity);
        topBar = Ui.row(activity);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        int padH = Ui.dp(activity, 8);
        int padV = Ui.dp(activity, 4);
        topBar.setPadding(padH, padV, padH, padV);

        int iconColor = primaryIconColor();
        btnBookmark = ReadestIcons.iconButton(activity, ReadestIcons.Kind.BOOKMARK, 20, iconColor,
                false, 0, () -> { host.onToggleBookmark(); refreshBookmarkIcon(); }, "添加或查看书签");
        btnTranslate = ReadestIcons.iconButton(activity, ReadestIcons.Kind.TRANSLATE, 21, iconColor,
                false, 0, host::onOpenTranslateOrAi, "AI 翻译与工具");
        btnAnnotate = ReadestIcons.iconButton(activity, ReadestIcons.Kind.HIGHLIGHTER, 20, iconColor,
                false, 0, host::onOpenAnnotations, "本书标注与笔记");
        btnSearch = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SEARCH, 20, iconColor,
                false, 0, host::onOpenSearch, "书内查找");
        btnMenu = ReadestIcons.iconButton(activity, ReadestIcons.Kind.MENU, 20, iconColor,
                false, 0, null, "更多阅读操作");
        btnMenu.setOnClickListener(v -> host.onOpenMoreMenu(v));
        btnClose = ReadestIcons.iconButton(activity, ReadestIcons.Kind.CLOSE, 16, iconColor,
                true, chipBackgroundColor(), host::onCloseReader, "返回书架");

        topBar.addView(btnBookmark);
        topBar.addView(btnTranslate);
        topBar.addView(btnAnnotate);
        View spacer = new View(activity);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        topBar.addView(btnSearch);
        topBar.addView(btnMenu);
        topBar.addView(btnClose);

        topDivider = new View(activity);
        // 48dp 按钮之外仍保留上下各 4dp，不让父栏压缩实际命中区。
        wrapper.addView(topBar, new LinearLayout.LayoutParams(-1, -2));
        wrapper.addView(topDivider, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));
        return wrapper;
    }

    View buildBottomChrome() {
        bottomContainer = Ui.column(activity);

        panelSlot = new FrameLayout(activity);
        // 禁用的动作不响应点击，面板空白和禁用区域也不能把点按传到底下的正文。
        panelSlot.setClickable(true);
        panelSlot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panelSlot.setVisibility(View.GONE);
        bottomContainer.addView(panelSlot, new LinearLayout.LayoutParams(-1, -2));

        bottomDivider = new View(activity);
        bottomContainer.addView(bottomDivider, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));

        navBar = Ui.row(activity);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        navBar.setPadding(Ui.dp(activity, 6), Ui.dp(activity, 4), Ui.dp(activity, 6), Ui.dp(activity, 6));

        int iconColor = primaryIconColor();
        tabToc = ReadestIcons.iconButton(activity, ReadestIcons.Kind.TOC, 22, iconColor,
                false, 0, () -> { collapsePanel(); host.onOpenTocSheet(); }, "章节目录");
        tabToc.setId(R.id.readerToc);

        tabBrightness = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SUN, 22, iconColor,
                false, 0, () -> toggleInlineTab(TAB_BRIGHTNESS), "亮度与主题");

        tabProgress = ReadestIcons.iconButton(activity, ReadestIcons.Kind.PROGRESS, 23, iconColor,
                false, 0, () -> toggleInlineTab(TAB_PROGRESS), "阅读进度与跳转");

        tabTypography = ReadestIcons.iconButton(activity, ReadestIcons.Kind.FONT_A, 22, iconColor,
                false, 0, () -> toggleInlineTab(TAB_TYPOGRAPHY), "排版与字号");

        tabTts = ReadestIcons.iconButton(activity, ReadestIcons.Kind.HEADPHONES, 22, iconColor,
                false, 0, () -> { collapsePanel(); host.onOpenSpeech(); }, activity.getString(R.string.reader_speech));

        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f);
        navBar.addView(tabToc, tabLp);
        navBar.addView(tabBrightness, new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f));
        navBar.addView(tabProgress, new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f));
        navBar.addView(tabTypography, new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f));
        navBar.addView(tabTts, new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f));

        bottomContainer.addView(navBar, new LinearLayout.LayoutParams(-1, -2));
        return bottomContainer;
    }

    void toggleInlineTab(int tab) {
        if (activeTab == tab) {
            collapsePanel();
        } else {
            activeTab = tab;
            renderActivePanel();
            panelSlot.setVisibility(View.VISIBLE);
            refreshTabColors();
        }
    }

    void collapsePanel() {
        if (activeTab == TAB_NONE) return;
        activeTab = TAB_NONE;
        if (panelSlot != null) {
            panelSlot.removeAllViews();
            panelSlot.setVisibility(View.GONE);
        }
        clearPanelRefs();
        refreshTabColors();
    }

    boolean isPanelOpen() {
        return activeTab != TAB_NONE;
    }

    void applyTheme(boolean dark, boolean eink) {
        this.darkChrome = dark;
        this.einkChrome = eink;
        int surface = surfaceColor();
        int divider = dividerColor();
        if (topBar != null) topBar.setBackgroundColor(surface);
        if (topDivider != null) topDivider.setBackgroundColor(divider);
        if (navBar != null) navBar.setBackgroundColor(surface);
        if (bottomDivider != null) bottomDivider.setBackgroundColor(divider);
        if (panelSlot != null) panelSlot.setBackgroundColor(panelBackgroundColor());

        int iconColor = primaryIconColor();
        refreshBookmarkIcon();
        if (btnTranslate != null) ReadestIcons.tintIconButton(btnTranslate, ReadestIcons.Kind.TRANSLATE, 21, iconColor);
        if (btnAnnotate != null) ReadestIcons.tintIconButton(btnAnnotate, ReadestIcons.Kind.HIGHLIGHTER, 20, iconColor);
        if (btnSearch != null) ReadestIcons.tintIconButton(btnSearch, ReadestIcons.Kind.SEARCH, 20, iconColor);
        if (btnMenu != null) ReadestIcons.tintIconButton(btnMenu, ReadestIcons.Kind.MENU, 20, iconColor);
        if (btnClose != null) {
            ReadestIcons.tintIconButton(btnClose, ReadestIcons.Kind.CLOSE, 16, iconColor);
            if (btnClose.getChildCount() > 0 && btnClose.getChildAt(0).getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) btnClose.getChildAt(0).getBackground()).setColor(chipBackgroundColor());
            }
        }
        refreshTabColors();
        if (activeTab != TAB_NONE) renderActivePanel();
    }

    void refreshBookmarkIcon() {
        if (btnBookmark == null) return;
        boolean bookmarked = host.isCurrentChapterBookmarked();
        ReadestIcons.tintIconButton(btnBookmark,
                bookmarked ? ReadestIcons.Kind.BOOKMARK_FILLED : ReadestIcons.Kind.BOOKMARK,
                20, bookmarked ? accentColor() : primaryIconColor());
    }

    void setAvailable(boolean toc, boolean speech) {
        tabToc.setEnabled(toc);
        tabTts.setEnabled(speech);
    }

    void syncDynamicState() {
        refreshBookmarkIcon();
        if (activeTab == TAB_PROGRESS) {
            refreshProgressNavButtons();
        } else if (activeTab == TAB_TYPOGRAPHY) {
            if (fontSlider != null) fontSlider.setValue(host.getFontSizeSp());
            if (marginSlider != null) marginSlider.setValue(host.getMarginLevel());
            if (lineSlider != null) lineSlider.setValue(host.getLineLevel());
        }
    }

    /** 同章滚动不会改变书签或排版；只刷新可见的进度面板，避免逐帧读取整本书的标注。 */
    void syncScrollProgress() {
        if (activeTab == TAB_PROGRESS) refreshProgressNavButtons();
    }

    private void clearPanelRefs() {
        progressPill = null;
        progressSlider = null;
        navPrevChapter = navPrevPage = navUndo = navRedo = navNextPage = navNextChapter = null;
        fontSlider = marginSlider = lineSlider = null;
        brightnessSlider = null;
        followSystemChip = null;
    }

    private void renderActivePanel() {
        if (panelSlot == null) return;
        panelSlot.removeAllViews();
        clearPanelRefs();
        panelSlot.setBackgroundColor(panelBackgroundColor());

        View content;
        if (activeTab == TAB_TYPOGRAPHY) content = buildTypographyPanel();
        else if (activeTab == TAB_PROGRESS) content = buildProgressPanel();
        else if (activeTab == TAB_BRIGHTNESS) content = buildBrightnessPanel();
        else return;

        LinearLayout wrap = Ui.column(activity);
        View topRule = new View(activity);
        topRule.setBackgroundColor(dividerColor());
        wrap.addView(topRule, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));
        wrap.addView(content, new LinearLayout.LayoutParams(-1, -2));
        panelSlot.addView(wrap, new FrameLayout.LayoutParams(-1, -2));
    }

    /** 截图 2：Readest 排版面板（字号胶囊滑块 + 并排页边距/行距胶囊滑块 + 更多设置）。 */
    private View buildTypographyPanel() {
        LinearLayout panel = Ui.column(activity);
        int padH = Ui.dp(activity, 16);
        panel.setPadding(padH, Ui.dp(activity, 18), padH, Ui.dp(activity, 10));

        fontSlider = new ReadestPillSlider(activity);
        fontSlider.configureRange(TypographyIntent.FONT_MIN, TypographyIntent.FONT_MAX, host.getFontSizeSp());
        fontSlider.setEndLabels("A", 13f, "A", 19f);
        fontSlider.setThumbNumeric(false);
        fontSlider.applyColors(darkChrome, einkChrome);
        fontSlider.setContentDescription("字号调节滑块");
        // 移动时只更新滑块，重排会重建面板并打断尚未结束的拖动。
        fontSlider.setListener((val, finished) -> { if (finished) host.onSetFontSizeSp(val); });
        panel.addView(fontSlider, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 46)));

        Ui.gap(panel, 14);

        LinearLayout secondRow = Ui.row(activity);
        marginSlider = new ReadestPillSlider(activity);
        marginSlider.configureRange(0, host.maxMarginLevel(), host.getMarginLevel());
        marginSlider.setEndLabels("小", 13f, "大", 13f);
        marginSlider.setThumbIcon(ReadestIcons.Kind.MARGIN_BOX);
        marginSlider.applyColors(darkChrome, einkChrome);
        marginSlider.setContentDescription("页边距滑块");
        marginSlider.setListener((val, finished) -> { if (finished) host.onSetMarginLevel(val); });

        lineSlider = new ReadestPillSlider(activity);
        lineSlider.configureRange(0, host.maxLineLevel(), host.getLineLevel());
        lineSlider.setEndLabels("小", 13f, "大", 13f);
        lineSlider.setThumbIcon(ReadestIcons.Kind.LINE_SPACING);
        lineSlider.applyColors(darkChrome, einkChrome);
        lineSlider.setContentDescription("行距滑块");
        lineSlider.setListener((val, finished) -> { if (finished) host.onSetLineLevel(val); });

        LinearLayout.LayoutParams halfLeft = new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f);
        halfLeft.rightMargin = Ui.dp(activity, 12);
        secondRow.addView(marginSlider, halfLeft);
        secondRow.addView(lineSlider, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        panel.addView(secondRow);
        if (!host.canOverrideSpacing()) {
            setNavButtonState(marginSlider, false);
            setNavButtonState(lineSlider, false);
            panel.addView(Ui.text(activity, activity.getString(R.string.reader_original_spacing_hint),
                    12, secondaryIconColor()));
        }

        Ui.gap(panel, 10);

        LinearLayout moreRow = Ui.row(activity);
        moreRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout moreBtn = Ui.row(activity);
        moreBtn.setGravity(Gravity.CENTER_VERTICAL);
        moreBtn.setPadding(Ui.dp(activity, 10), Ui.dp(activity, 6), Ui.dp(activity, 4), Ui.dp(activity, 6));
        int muted = secondaryIconColor();
        ImageView gear = ReadestIcons.iconView(activity, ReadestIcons.Kind.GEAR, 16, muted);
        TextView moreText = Ui.text(activity, "更多设置", 13, muted);
        moreText.setPadding(Ui.dp(activity, 5), 0, 0, 0);
        moreBtn.addView(gear);
        moreBtn.addView(moreText);
        moreBtn.setClickable(true);
        moreBtn.setFocusable(true);
        moreBtn.setContentDescription("更多排版与字体设置");
        moreBtn.setOnClickListener(v -> {
            collapsePanel();
            host.onOpenMoreTypographySettings();
        });
        moreRow.addView(moreBtn);
        panel.addView(moreRow);
        return panel;
    }

    /** 当前位置打开精确跳转；全书滑块和六个常用导航动作始终留在原面板。 */
    private View buildProgressPanel() {
        LinearLayout panel = Ui.column(activity);
        int width = activity.getResources().getConfiguration().screenWidthDp;
        int padH = Ui.dp(activity, width < 320 ? 8 : 16);
        panel.setPadding(padH, Ui.dp(activity, 10), padH, Ui.dp(activity, 8));

        // 居中页码白色胶囊（1 / 1146）
        LinearLayout pillRow = Ui.row(activity);
        pillRow.setGravity(Gravity.CENTER);
        progressPill = new TextView(activity);
        progressPill.setId(R.id.readerProgressPill);
        progressPill.setText(host.getProgressPillLabel());
        progressPill.setTextSize(15f);
        progressPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        progressPill.setTextColor(primaryIconColor());
        progressPill.setPadding(Ui.dp(activity, 22), Ui.dp(activity, 8), Ui.dp(activity, 22), Ui.dp(activity, 8));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(Ui.dp(activity, 20));
        pillBg.setColor(cardSurfaceColor());
        if (einkChrome) pillBg.setStroke(Ui.dp(activity, 1), 0xFF111111);
        progressPill.setBackground(pillBg);
        progressPill.setElevation(einkChrome ? 0f : Ui.dp(activity, 2));
        progressPill.setClickable(true);
        progressPill.setFocusable(true);
        progressPill.setMinHeight(Ui.dp(activity, 48));
        progressPill.setGravity(Gravity.CENTER);
        progressPill.setOnClickListener(v -> showProgressNavigator());
        pillRow.addView(progressPill);
        panel.addView(pillRow);

        Ui.gap(panel, 6);
        progressSlider = new ReadestPillSlider(activity);
        progressSlider.setId(R.id.readerProgressSlider);
        progressSlider.configureRange(0, 100, host.getProgressPercent());
        progressSlider.setThumbNumeric(true);
        progressSlider.applyColors(darkChrome, einkChrome);
        progressSlider.setContentDescription("全书阅读进度滑块");
        // 读屏双击和键盘确认没有轨道坐标，复用页码入口；指定数值、相对翻页仍各走原路径。
        progressSlider.setOnClickListener(v -> showProgressNavigator());
        progressSlider.setListener(new ReadestPillSlider.Listener() {
            @Override public void onChanged(int pct, boolean finished) {
                if (progressPill != null && !finished) {
                    progressPill.setText(host.getProgressPreviewForPercent(pct));
                }
                if (finished) {
                    host.onSeekProgressPercent(pct, true);
                    refreshProgressNavButtons();
                }
            }

            @Override public void onCancelled(int value) {
                refreshProgressNavButtons();
            }
        });
        panel.addView(progressSlider, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 48)));

        Ui.gap(panel, 6);
        int ic = primaryIconColor();
        navPrevChapter = ReadestIcons.iconButton(activity, ReadestIcons.Kind.DOUBLE_LEFT, 20, ic,
                false, 0, host::onPrevChapter, "上一章");
        navPrevChapter.setId(R.id.readerPrevChapter);
        navPrevPage = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SINGLE_LEFT, 20, ic,
                false, 0, host::onPrevPage, "上一页");
        navUndo = ReadestIcons.iconButton(activity, ReadestIcons.Kind.UNDO, 20, ic,
                false, 0, host::onJumpBack, "返回上次位置");
        navUndo.setId(R.id.readerJumpBack);
        navRedo = ReadestIcons.iconButton(activity, ReadestIcons.Kind.REDO, 20, ic,
                false, 0, host::onJumpForward, "前进到下次位置");
        navRedo.setId(R.id.readerJumpForward);
        navNextPage = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SINGLE_RIGHT, 20, ic,
                false, 0, host::onNextPage, "下一页");
        navPrevPage.setId(R.id.readerPrevPage);
        navNextPage.setId(R.id.readerNextPage);
        navNextChapter = ReadestIcons.iconButton(activity, ReadestIcons.Kind.DOUBLE_RIGHT, 20, ic,
                false, 0, host::onNextChapter, "下一章");
        navNextChapter.setId(R.id.readerNextChapter);
        progressSlider.setStepButtons(navPrevPage, navNextPage);

        // 窄分屏放不下六个 48dp 触区时折成两行；大字号下保留图标、长按说明和完整读屏名称。
        int columns = width < 304 ? 3 : 6;
        boolean labels = activity.getResources().getConfiguration().fontScale <= 1.2f;
        FrameLayout[] buttons = {navPrevChapter, navPrevPage, navUndo, navRedo, navNextPage, navNextChapter};
        String[] names = {"上一章", "上一页", "后退", "前进", "下一页", "下一章"};
        for (int start = 0; start < buttons.length; start += columns) {
            LinearLayout row = Ui.row(activity);
            for (int i = start; i < start + columns; i++) {
                FrameLayout button = buttons[i];
                button.setTooltipText(button.getContentDescription());
                if (labels) {
                    button.getChildAt(0).setTranslationY(-Ui.dp(activity, 8));
                    TextView name = Ui.text(activity, names[i], 11, ic);
                    name.setSingleLine(true);
                    name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    lp.bottomMargin = Ui.dp(activity, 3);
                    button.addView(name, lp);
                }
                row.addView(button, new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f));
            }
            panel.addView(row);
        }

        refreshProgressNavButtons();
        return panel;
    }

    private void refreshProgressNavButtons() {
        if (progressPill == null || progressSlider == null) return;
        ReaderNavigationState state = host.navigationState();
        boolean indexed = host.hasProgressIndex();
        boolean seek = state.canSeek() && (indexed || state.chapterCount() > 1 || state.localPageCount() > 1);
        setNavButtonState(navPrevChapter, state.canPreviousChapter());
        setNavButtonState(navPrevPage, state.canPreviousPage());
        setNavButtonState(navUndo, state.canJumpBack());
        setNavButtonState(navRedo, state.canJumpForward());
        setNavButtonState(navNextPage, state.canNextPage());
        setNavButtonState(navNextChapter, state.canNextChapter());
        boolean paged = state.localPageCount() > 0;
        setPageName(navPrevPage, paged ? "上一页" : "上一屏");
        setPageName(navNextPage, paged ? "下一页" : "下一屏");
        setNavButtonState(progressSlider, seek && indexed);
        progressPill.setEnabled(seek);
        progressPill.setClickable(seek);
        progressPill.setFocusable(seek);
        if (progressSlider.isTracking()) return;
        String label = host.getProgressPillLabel();
        if (!TextUtils.equals(label, progressPill.getText())) progressPill.setText(label);
        progressPill.setContentDescription(seek ? activity.getString(R.string.reader_jump_hint, label) : label);
        progressSlider.setValue(host.getProgressPercent());
    }

    private void setPageName(FrameLayout button, String label) {
        if (TextUtils.equals(label, button.getContentDescription())) return;
        button.setContentDescription(label);
        button.setTooltipText(label);
        if (button.getChildCount() > 1 && button.getChildAt(1) instanceof TextView name) name.setText(label);
    }

    /** 同时切断点击、焦点和按压反馈，避免禁用图标继续把触摸透传给正文。 */
    private void setNavButtonState(View button, boolean enabled) {
        if (button == null) return;
        button.setEnabled(enabled);
        button.setClickable(enabled);
        button.setFocusable(enabled);
        button.setAlpha(enabled ? 1f : 0.35f);
    }

    /** 对话框只收集目标；空白输入框不会把当前位置混入百分比请求。 */
    private void showProgressNavigator() {
        ReaderNavigationState state = host.navigationState();
        if (!state.canSeek()) return;
        boolean paged = state.localPageCount() > 0;
        boolean indexed = host.hasProgressIndex();
        LinearLayout body = Ui.column(activity);
        body.setPadding(Ui.dp(activity, 20), Ui.dp(activity, 4), Ui.dp(activity, 20), 0);
        String hint = paged ? "填章节号可跳到章首，单填页码跳到本章指定页。" : "填章节号可跳到章首。";
        body.addView(Ui.micro(activity, hint + (indexed ? "全书百分比请单独填写。" : "当前没有可用的全书进度索引。")));
        LinearLayout fields = Ui.row(activity);
        body.addView(fields);
        EditText chapter = progressInput(fields, "章节号", true);
        EditText page = progressInput(fields, "页码", paged);
        EditText percent = progressInput(fields, "全书%", indexed);
        TextView preview = Ui.text(activity, "", 14, secondaryIconColor());
        preview.setPadding(0, Ui.dp(activity, 10), 0, Ui.dp(activity, 6));
        preview.setMinHeight(Ui.dp(activity, 48));
        preview.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(preview);
        body.addView(Ui.micro(activity, host.getProgressHistoryLabel()));
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.reader_jump_title)
                .setView(scroll).setNegativeButton("取消", null).setPositiveButton(R.string.reader_jump_action, null).create();
        dialog.setOnShowListener(d -> {
            View submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            // 提交前再取一次快照，防止键盘弹出引起的重排改变页数。
            java.util.function.Supplier<ReaderJumpTarget> refresh = () -> {
                ReaderNavigationState current = host.navigationState();
                ReaderJumpTarget target = ReaderJumpTarget.parse(chapter.getText().toString(),
                        page.getText().toString(), percent.getText().toString(), current, host.hasProgressIndex());
                submit.setEnabled(target.error == null);
                if (target.error != null) preview.setText(target.error);
                else if (target.percent >= 0) preview.setText(host.getProgressPreviewForPercent(target.percent));
                else {
                    String position = target.page < 0 ? "章首" : "第 " + (target.page + 1) + " 页";
                    if (target.page >= 0 && target.chapter != current.chapterIndex())
                        position += "（超出时定位到该章末页）";
                    preview.setText(activity.getString(R.string.reader_jump_preview, target.chapter + 1,
                            position, host.getProgressChapterTitle(target.chapter)));
                }
                return target;
            };
            TextWatcher watcher = new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                public void onTextChanged(CharSequence s, int start, int before, int count) { refresh.get(); }
                public void afterTextChanged(Editable s) { }
            };
            chapter.addTextChangedListener(watcher);
            page.addTextChangedListener(watcher);
            percent.addTextChangedListener(watcher);
            refresh.get();
            submit.setOnClickListener(v -> {
                ReaderJumpTarget target = refresh.get();
                if (target.error != null) return;
                if (target.percent >= 0) host.onSeekProgressPercent(target.percent, true);
                else host.onSeekChapterPage(target.chapter, target.page);
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private EditText progressInput(LinearLayout row, String hint, boolean visible) {
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setTextSize(14f);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSelectAllOnFocus(true);
        input.setContentDescription(hint);
        input.setMinHeight(Ui.dp(activity, 52));
        if (visible) row.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        return input;
    }

    /** 亮度与主题内联面板（☀ 选中态）。 */
    private View buildBrightnessPanel() {
        LinearLayout panel = Ui.column(activity);
        int padH = Ui.dp(activity, 16);
        panel.setPadding(padH, Ui.dp(activity, 16), padH, Ui.dp(activity, 12));

        boolean[] follow = { ReaderBrightness.isFollowSystem(activity) };
        int[] level = { ReaderBrightness.level(activity) };

        LinearLayout brightRow = Ui.row(activity);
        brightRow.setGravity(Gravity.CENTER_VERTICAL);

        brightnessSlider = new ReadestPillSlider(activity);
        brightnessSlider.setLiveValue(true);
        brightnessSlider.configureRange(5, 100, level[0]);
        brightnessSlider.setEndLabels("暗", 12f, "亮", 12f);
        brightnessSlider.setThumbText(follow[0] ? "自动" : (level[0] + "%"));
        brightnessSlider.applyColors(darkChrome, einkChrome);
        brightnessSlider.setContentDescription("屏幕亮度滑块");
        brightnessSlider.setListener((val, finished) -> {
            follow[0] = false;
            level[0] = val;
            brightnessSlider.setThumbText(val + "%");
            styleFollowChip(followSystemChip, false);
            ReaderBrightness.save(activity, false, val);
            ReaderBrightness.apply(activity);
            host.onBrightnessUpdated();
        });
        LinearLayout.LayoutParams sliderLp = new LinearLayout.LayoutParams(0, Ui.dp(activity, 42), 1f);
        sliderLp.rightMargin = Ui.dp(activity, 10);
        brightRow.addView(brightnessSlider, sliderLp);

        followSystemChip = new TextView(activity);
        followSystemChip.setText("系统");
        followSystemChip.setTextSize(13f);
        followSystemChip.setGravity(Gravity.CENTER);
        followSystemChip.setPadding(Ui.dp(activity, 14), Ui.dp(activity, 10), Ui.dp(activity, 14), Ui.dp(activity, 10));
        styleFollowChip(followSystemChip, follow[0]);
        followSystemChip.setOnClickListener(v -> {
            follow[0] = !follow[0];
            styleFollowChip(followSystemChip, follow[0]);
            brightnessSlider.setThumbText(follow[0] ? "自动" : (level[0] + "%"));
            ReaderBrightness.save(activity, follow[0], level[0]);
            ReaderBrightness.apply(activity);
            host.onBrightnessUpdated();
        });
        brightRow.addView(followSystemChip);
        panel.addView(brightRow);

        Ui.gap(panel, 14);

        // 主题色板行 + 墨水屏 + 配色方案
        LinearLayout themeRow = Ui.row(activity);
        themeRow.setGravity(Gravity.CENTER_VERTICAL);
        int currentTheme = host.getThemeIndex();
        boolean eink = host.isEinkMode();
        int count = Math.min(ThemePalette.PRESET_COUNT, 5);
        for (int i = 0; i < count; i++) {
            final int idx = i;
            int[] pal = ThemePalette.resolve(i, 0, 0);
            boolean selected = !eink && currentTheme == i;
            TextView swatch = new TextView(activity);
            swatch.setText(ThemePalette.presetName(i));
            swatch.setTextSize(12f);
            swatch.setGravity(Gravity.CENTER);
            swatch.setTextColor(pal[1]);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(activity, 18));
            bg.setColor(pal[0]);
            bg.setStroke(Ui.dp(activity, selected ? 2 : 1), selected ? accentColor() : dividerColor());
            swatch.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(activity, 36), 1f);
            if (i > 0) lp.leftMargin = Ui.dp(activity, 8);
            swatch.setOnClickListener(v -> host.onSelectTheme(idx));
            themeRow.addView(swatch, lp);
        }
        panel.addView(themeRow);

        Ui.gap(panel, 10);

        LinearLayout footerRow = Ui.row(activity);
        footerRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView einkBtn = Ui.text(activity, eink ? "✓ 墨水屏模式" : "墨水屏模式", 13,
                eink ? accentColor() : secondaryIconColor());
        einkBtn.setPadding(Ui.dp(activity, 10), Ui.dp(activity, 6), Ui.dp(activity, 10), Ui.dp(activity, 6));
        einkBtn.setOnClickListener(v -> host.onToggleEinkMode());
        footerRow.addView(einkBtn);

        TextView schemeBtn = Ui.text(activity, "配色方案 ›", 13, secondaryIconColor());
        schemeBtn.setPadding(Ui.dp(activity, 10), Ui.dp(activity, 6), Ui.dp(activity, 4), Ui.dp(activity, 6));
        schemeBtn.setOnClickListener(v -> {
            collapsePanel();
            host.onOpenThemeSchemes();
        });
        footerRow.addView(schemeBtn);
        panel.addView(footerRow);
        return panel;
    }

    private void styleFollowChip(TextView chip, boolean active) {
        if (chip == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(activity, 20));
        if (active) {
            bg.setColor(accentColor());
            chip.setTextColor(chromeColor(darkChrome, einkChrome, UiTokens.Role.ON_ACCENT));
        } else {
            bg.setColor(cardSurfaceColor());
            bg.setStroke(Ui.dp(activity, 1), dividerColor());
            chip.setTextColor(primaryIconColor());
        }
        chip.setBackground(bg);
    }

    private void refreshTabColors() {
        int normal = primaryIconColor();
        int active = accentColor();
        if (tabToc != null) ReadestIcons.tintIconButton(tabToc, ReadestIcons.Kind.TOC, 22, normal);
        if (tabBrightness != null) ReadestIcons.tintIconButton(tabBrightness, ReadestIcons.Kind.SUN, 22,
                activeTab == TAB_BRIGHTNESS ? active : normal);
        if (tabProgress != null) tabProgress.setSelected(activeTab == TAB_PROGRESS);
        if (tabProgress != null) ReadestIcons.tintIconButton(tabProgress, ReadestIcons.Kind.PROGRESS, 23,
                activeTab == TAB_PROGRESS ? active : normal);
        if (tabTypography != null) ReadestIcons.tintIconButton(tabTypography, ReadestIcons.Kind.FONT_A, 22,
                activeTab == TAB_TYPOGRAPHY ? active : normal);
        if (tabTts != null) ReadestIcons.tintIconButton(tabTts, ReadestIcons.Kind.HEADPHONES, 22, normal);
    }

    /** 按阅读纸的明暗为控件选取整套令牌，墨水屏优先保留高对比灰阶。 */
    static int chromeColor(boolean dark, boolean eink, UiTokens.Role role) {
        if (eink) {
            return switch (role) {
                case BACKGROUND, SURFACE, ON_ACCENT -> Color.WHITE;
                case SOFT, ACCENT_SOFT -> 0xFFEDEDED;
                default -> EinkMode.INK;
            };
        }
        return UiTokens.color((dark ? Direction.GALLERY : Direction.STUDY).value(), role);
    }

    private int surfaceColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.SURFACE);
    }

    private int panelBackgroundColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.BACKGROUND);
    }

    private int cardSurfaceColor() {
        return surfaceColor();
    }

    private int chipBackgroundColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.SOFT);
    }

    private int dividerColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.DIVIDER);
    }

    private int primaryIconColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.PRIMARY);
    }

    private int secondaryIconColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.SECONDARY);
    }

    private int accentColor() {
        return chromeColor(darkChrome, einkChrome, UiTokens.Role.ACCENT);
    }

    /**
     * 截图 4：Readest 底部抽屉式目录 / 笔记 / 书签三标签页弹窗。
     */
    static Dialog showTocSheet(Activity activity, boolean dark, boolean eink, TocHost tocHost) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int bg = chromeColor(dark, eink, UiTokens.Role.BACKGROUND);
        int cardBg = chromeColor(dark, eink, UiTokens.Role.SURFACE);
        int primary = chromeColor(dark, eink, UiTokens.Role.PRIMARY);
        int secondary = chromeColor(dark, eink, UiTokens.Role.SECONDARY);
        int accent = chromeColor(dark, eink, UiTokens.Role.ACCENT);
        int divider = chromeColor(dark, eink, UiTokens.Role.DIVIDER);
        int pillActive = chromeColor(dark, eink, UiTokens.Role.ACCENT_SOFT);

        LinearLayout sheet = Ui.column(activity);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(bg);
        float r = Ui.dp(activity, 20);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(sheetBg);

        // 顶部拖拽指示条
        LinearLayout handleWrap = Ui.row(activity);
        handleWrap.setGravity(Gravity.CENTER);
        handleWrap.setPadding(0, Ui.dp(activity, 10), 0, Ui.dp(activity, 6));
        View handle = new View(activity);
        GradientDrawable hBg = new GradientDrawable();
        hBg.setCornerRadius(Ui.dp(activity, 2));
        hBg.setColor(divider);
        handle.setBackground(hBg);
        handleWrap.addView(handle, new LinearLayout.LayoutParams(Ui.dp(activity, 36), Ui.dp(activity, 4)));
        sheet.addView(handleWrap);

        // 状态：0 目录 / 1 笔记 / 2 书签
        final int[] activeTab = {0};
        final boolean[] reversed = {false};
        final boolean[] searchOpen = {false};

        // 顶栏：<  [spacer]  🔍  ≡
        LinearLayout topRow = Ui.row(activity);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(Ui.dp(activity, 8), 0, Ui.dp(activity, 8), 0);

        final EditText searchInput = new EditText(activity);
        searchInput.setSingleLine(true);
        searchInput.setHint("搜索章节标题…");
        searchInput.setTextColor(primary);
        searchInput.setHintTextColor(secondary);
        searchInput.setTextSize(14f);
        searchInput.setPadding(Ui.dp(activity, 14), Ui.dp(activity, 8), Ui.dp(activity, 14), Ui.dp(activity, 8));
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setCornerRadius(Ui.dp(activity, 10));
        searchBg.setColor(cardBg);
        searchBg.setStroke(Ui.dp(activity, 1), divider);
        searchInput.setBackground(searchBg);
        searchInput.setVisibility(View.GONE);

        final Runnable[] refreshList = new Runnable[1];

        FrameLayout backBtn = ReadestIcons.iconButton(activity, ReadestIcons.Kind.CHEVRON_LEFT, 22, primary,
                false, 0, dialog::dismiss, "关闭目录");
        FrameLayout searchBtn = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SEARCH, 20, primary,
                false, 0, () -> {
                    searchOpen[0] = !searchOpen[0];
                    searchInput.setVisibility(searchOpen[0] ? View.VISIBLE : View.GONE);
                    if (!searchOpen[0] && searchInput.length() > 0) searchInput.setText("");
                }, "搜索目录");
        FrameLayout optBtn = ReadestIcons.iconButton(activity, ReadestIcons.Kind.MENU, 20, primary,
                false, 0, () -> {
                    List<String> opts = new ArrayList<>();
                    opts.add(reversed[0] ? "正序排列目录" : "倒序排列目录");
                    if (tocHost.isTextFormat()) opts.add("章节识别规则…");
                    opts.add("添加当前页书签");
                    new android.app.AlertDialog.Builder(activity)
                            .setItems(opts.toArray(new String[0]), (d, which) -> {
                                String picked = opts.get(which);
                                if (picked.contains("排列目录")) {
                                    reversed[0] = !reversed[0];
                                    if (refreshList[0] != null) refreshList[0].run();
                                } else if (picked.contains("识别规则")) {
                                    dialog.dismiss();
                                    tocHost.onOpenChapterRules();
                                } else {
                                    tocHost.onAddQuickBookmark();
                                    if (activeTab[0] == 2 && refreshList[0] != null) refreshList[0].run();
                                }
                            }).show();
                }, "目录选项");

        topRow.addView(backBtn);
        topRow.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        topRow.addView(searchBtn);
        topRow.addView(optBtn);
        sheet.addView(topRow);

        // 书名 + 作者/格式 + (i) 详情
        LinearLayout metaRow = Ui.row(activity);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(Ui.dp(activity, 18), Ui.dp(activity, 6), Ui.dp(activity, 10), Ui.dp(activity, 10));
        LinearLayout titleCol = Ui.column(activity);
        TextView bookTitle = Ui.text(activity, tocHost.getBookTitle(), 16, primary);
        bookTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        bookTitle.setSingleLine(true);
        bookTitle.setEllipsize(TextUtils.TruncateAt.END);
        TextView bookSub = Ui.text(activity, tocHost.getBookSubtitle(), 12, secondary);
        bookSub.setSingleLine(true);
        bookSub.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(bookTitle);
        titleCol.addView(bookSub);
        metaRow.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));
        metaRow.addView(ReadestIcons.iconButton(activity, ReadestIcons.Kind.INFO, 20, primary,
                false, 0, () -> { dialog.dismiss(); tocHost.onOpenBookDetail(); }, "书籍详情"));
        sheet.addView(metaRow);

        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1, -2);
        searchLp.setMargins(Ui.dp(activity, 16), 0, Ui.dp(activity, 16), Ui.dp(activity, 8));
        sheet.addView(searchInput, searchLp);

        View topRule = new View(activity);
        topRule.setBackgroundColor(divider);
        sheet.addView(topRule, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));

        // 「当前位置」蓝字高亮行（仅目录 Tab 显示）
        final LinearLayout currentRow = Ui.row(activity);
        currentRow.setGravity(Gravity.CENTER_VERTICAL);
        currentRow.setBackgroundColor(cardBg);
        currentRow.setPadding(Ui.dp(activity, 18), Ui.dp(activity, 13), Ui.dp(activity, 18), Ui.dp(activity, 13));
        ImageView curIcon = ReadestIcons.iconView(activity, ReadestIcons.Kind.BOOK_OPEN, 18, accent);
        TextView curText = Ui.text(activity, "当前位置", 15, accent);
        curText.setPadding(Ui.dp(activity, 8), 0, 0, 0);
        TextView curBadge = Ui.text(activity, tocHost.getCurrentPositionBadge(), 13, secondary);
        currentRow.addView(curIcon);
        currentRow.addView(curText, new LinearLayout.LayoutParams(0, -2, 1f));
        currentRow.addView(curBadge);
        sheet.addView(currentRow);

        final View curRule = new View(activity);
        curRule.setBackgroundColor(divider);
        sheet.addView(curRule, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));

        // 主列表
        final ListView listView = new ListView(activity);
        listView.setDivider(new ColorDrawable(divider));
        listView.setDividerHeight(Math.max(1, Ui.dp(activity, 1) / 2));
        listView.setBackgroundColor(cardBg);
        listView.setContentDescription("章节与阅读记录列表");
        sheet.addView(listView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 预先构建目录索引（复用 ChapterOutline + TocFilter）
        final int total = tocHost.getChapterCount();
        final List<String> allTitles = new ArrayList<>(total);
        for (int i = 0; i < total; i++) allTitles.add(tocHost.getChapterTitle(i));
        final List<ChapterOutline.Node> outlineNodes = ChapterOutline.build(allTitles);
        final int[] visibleIdx = ChapterOutline.visible(outlineNodes, null);
        final List<Integer> displayedChapters = new ArrayList<>();
        final List<AnnotationStore.Record> displayedRecords = new ArrayList<>();

        currentRow.setOnClickListener(v -> {
            if (activeTab[0] == 0) {
                if (searchInput.length() > 0) searchInput.setText("");
                int pos = displayedChapters.indexOf(tocHost.getCurrentChapterIndex());
                if (pos >= 0) listView.setSelection(Math.max(0, pos - 2));
            }
        });

        // 底部三标签分段栏（目录 / 笔记 / 书签）
        View footRule = new View(activity);
        footRule.setBackgroundColor(divider);
        sheet.addView(footRule, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));

        LinearLayout tabBar = Ui.row(activity);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setBackgroundColor(bg);
        tabBar.setPadding(Ui.dp(activity, 10), Ui.dp(activity, 8), Ui.dp(activity, 10), Ui.dp(activity, 12));

        final FrameLayout[] tabBtns = new FrameLayout[3];
        ReadestIcons.Kind[] tabIcons = {ReadestIcons.Kind.TOC, ReadestIcons.Kind.EDIT_NOTE, ReadestIcons.Kind.BOOKMARK};
        String[] tabDescs = {"目录", "笔记与标注", "书签"};

        Runnable updateTabBar = () -> {
            for (int i = 0; i < 3; i++) {
                boolean sel = activeTab[0] == i;
                GradientDrawable tb = new GradientDrawable();
                tb.setCornerRadius(Ui.dp(activity, 10));
                tb.setColor(sel ? pillActive : Color.TRANSPARENT);
                tabBtns[i].setBackground(tb);
                ReadestIcons.tintIconButton(tabBtns[i], tabIcons[i], 21, primary);
            }
        };

        for (int i = 0; i < 3; i++) {
            final int idx = i;
            tabBtns[i] = ReadestIcons.iconButton(activity, tabIcons[i], 21, primary, false, 0, () -> {
                activeTab[0] = idx;
                updateTabBar.run();
                if (refreshList[0] != null) refreshList[0].run();
            }, tabDescs[i]);
            tabBar.addView(tabBtns[i], new LinearLayout.LayoutParams(0, Ui.dp(activity, 48), 1f));
        }
        sheet.addView(tabBar);

        refreshList[0] = () -> {
            if (activeTab[0] == 0) {
                currentRow.setVisibility(View.VISIBLE);
                curRule.setVisibility(View.VISIBLE);
                displayedChapters.clear();
                String q = searchInput.getText() == null ? "" : searchInput.getText().toString();
                int[] filtered = TocFilter.filterVisible(outlineNodes, visibleIdx, q);
                if (reversed[0]) {
                    for (int i = filtered.length - 1; i >= 0; i--) displayedChapters.add(filtered[i]);
                } else {
                    for (int idx : filtered) displayedChapters.add(idx);
                }
                final int curChap = tocHost.getCurrentChapterIndex();
                listView.setAdapter(new BaseAdapter() {
                    @Override public int getCount() { return displayedChapters.size(); }
                    @Override public Object getItem(int pos) { return displayedChapters.get(pos); }
                    @Override public long getItemId(int pos) { return pos; }
                    @Override public View getView(int pos, View convertView, ViewGroup parent) {
                        LinearLayout row = convertView instanceof LinearLayout ? (LinearLayout) convertView : null;
                        TextView titleTv, badgeTv;
                        if (row == null) {
                            row = Ui.row(activity);
                            row.setGravity(Gravity.CENTER_VERTICAL);
                            row.setPadding(Ui.dp(activity, 18), Ui.dp(activity, 15), Ui.dp(activity, 18), Ui.dp(activity, 15));
                            titleTv = new TextView(activity);
                            titleTv.setTextSize(15f);
                            titleTv.setSingleLine(true);
                            titleTv.setEllipsize(TextUtils.TruncateAt.END);
                            badgeTv = new TextView(activity);
                            badgeTv.setTextSize(13f);
                            badgeTv.setPadding(Ui.dp(activity, 12), 0, 0, 0);
                            row.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1f));
                            row.addView(badgeTv);
                        } else {
                            titleTv = (TextView) row.getChildAt(0);
                            badgeTv = (TextView) row.getChildAt(1);
                        }
                        int ch = displayedChapters.get(pos);
                        boolean isCur = ch == curChap;
                        titleTv.setText(tocHost.getChapterTitle(ch));
                        titleTv.setTextColor(isCur ? accent : primary);
                        titleTv.setTypeface(isCur ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT);
                        badgeTv.setText(tocHost.getChapterBadge(ch));
                        badgeTv.setTextColor(isCur ? accent : secondary);
                        return row;
                    }
                });
                int curRowPos = displayedChapters.indexOf(curChap);
                if (curRowPos >= 0) listView.setSelection(Math.max(0, curRowPos - 3));
            } else {
                currentRow.setVisibility(View.GONE);
                curRule.setVisibility(View.GONE);
                boolean bookmarksOnly = activeTab[0] == 2;
                displayedRecords.clear();
                List<AnnotationStore.Record> recs = tocHost.listAnnotations(bookmarksOnly);
                if (recs != null) displayedRecords.addAll(recs);
                listView.setAdapter(new BaseAdapter() {
                    @Override public int getCount() { return Math.max(1, displayedRecords.size()); }
                    @Override public Object getItem(int pos) { return pos < displayedRecords.size() ? displayedRecords.get(pos) : null; }
                    @Override public long getItemId(int pos) { return pos; }
                    @Override public View getView(int pos, View convertView, ViewGroup parent) {
                        LinearLayout box = Ui.column(activity);
                        box.setPadding(Ui.dp(activity, 18), Ui.dp(activity, 14), Ui.dp(activity, 18), Ui.dp(activity, 14));
                        if (displayedRecords.isEmpty()) {
                            TextView empty = Ui.text(activity,
                                    bookmarksOnly ? "暂无书签，点击顶栏书签图标即可添加" : "暂无标注与笔记，长按正文划词即可添加",
                                    14, secondary);
                            empty.setGravity(Gravity.CENTER);
                            empty.setPadding(0, Ui.dp(activity, 32), 0, Ui.dp(activity, 32));
                            box.addView(empty);
                            return box;
                        }
                        AnnotationStore.Record r = displayedRecords.get(pos);
                        int recChap = r.anchor == null ? 0 : r.anchor.chapter;
                        String recQuote = r.anchor == null ? null : r.anchor.quote;
                        String head = tocHost.getChapterTitle(Math.max(0, Math.min(recChap, Math.max(0, total - 1))));
                        TextView t1 = Ui.text(activity, head, 13, secondary);
                        t1.setSingleLine(true);
                        t1.setEllipsize(TextUtils.TruncateAt.END);
                        String snippet = recQuote != null && !recQuote.trim().isEmpty() ? recQuote.trim()
                                : (r.note != null && !r.note.trim().isEmpty() ? r.note.trim() : "已保存位置");
                        TextView t2 = Ui.text(activity, snippet, 15, primary);
                        t2.setMaxLines(2);
                        t2.setEllipsize(TextUtils.TruncateAt.END);
                        t2.setPadding(0, Ui.dp(activity, 4), 0, 0);
                        box.addView(t1);
                        box.addView(t2);
                        if (r.note != null && !r.note.trim().isEmpty() && recQuote != null && !recQuote.trim().isEmpty()) {
                            TextView t3 = Ui.text(activity, "笔记：" + r.note.trim(), 13, accent);
                            t3.setMaxLines(2);
                            t3.setEllipsize(TextUtils.TruncateAt.END);
                            t3.setPadding(0, Ui.dp(activity, 4), 0, 0);
                            box.addView(t3);
                        }
                        return box;
                    }
                });
            }
        };

        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (activeTab[0] == 0) {
                if (position >= 0 && position < displayedChapters.size()) {
                    int target = displayedChapters.get(position);
                    dialog.dismiss();
                    tocHost.onSelectChapter(target);
                }
            } else {
                if (position >= 0 && position < displayedRecords.size()) {
                    AnnotationStore.Record rec = displayedRecords.get(position);
                    dialog.dismiss();
                    tocHost.onSelectRecord(rec);
                }
            }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (activeTab[0] == 0 && refreshList[0] != null) refreshList[0].run();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        updateTabBar.run();
        refreshList[0].run();

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screenH = activity.getResources().getDisplayMetrics().heightPixels;
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = Math.round(screenH * 0.88f);
            lp.gravity = Gravity.BOTTOM;
            window.setAttributes(lp);
        }
        dialog.show();
        return dialog;
    }
}
