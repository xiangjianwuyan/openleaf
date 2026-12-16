package org.openleaf.reader;

import android.app.Activity;
import android.app.Dialog;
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
        boolean canJumpBack();
        boolean canJumpForward();
        boolean hasPrevNavigation();
        boolean hasNextNavigation();

        // 排版面板状态与动作
        int getFontSizeSp();
        void onSetFontSizeSp(int sp, boolean finished);
        int getMarginDp();
        void onSetMarginDp(int dp, boolean finished);
        int getLineLevel();
        void onSetLineLevel(int level, boolean finished);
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
        wrapper.addView(topBar, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 52)));
        wrapper.addView(topDivider, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(activity, 1) / 2)));
        return wrapper;
    }

    View buildBottomChrome() {
        bottomContainer = Ui.column(activity);

        panelSlot = new FrameLayout(activity);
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
                false, 0, () -> { collapsePanel(); host.onOpenSpeech(); }, "听书控制");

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
            if (progressPill != null) progressPill.setText(host.getProgressPillLabel());
            if (progressSlider != null) progressSlider.setValue(host.getProgressPercent());
            refreshProgressNavButtons();
        } else if (activeTab == TAB_TYPOGRAPHY) {
            if (fontSlider != null) fontSlider.setValue(host.getFontSizeSp());
            if (marginSlider != null) marginSlider.setValue(host.getMarginDp());
            if (lineSlider != null) lineSlider.setValue(host.getLineLevel());
        }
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
        fontSlider.configureRange(12, 36, host.getFontSizeSp());
        fontSlider.setEndLabels("A", 13f, "A", 19f);
        fontSlider.setThumbNumeric(false);
        fontSlider.applyColors(darkChrome, einkChrome);
        fontSlider.setContentDescription("字号调节滑块");
        fontSlider.setListener((val, finished) -> host.onSetFontSizeSp(val, finished));
        panel.addView(fontSlider, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 46)));

        Ui.gap(panel, 14);

        LinearLayout secondRow = Ui.row(activity);
        marginSlider = new ReadestPillSlider(activity);
        marginSlider.configureRange(0, 48, host.getMarginDp());
        marginSlider.setEndLabels("小", 13f, "大", 13f);
        marginSlider.setThumbIcon(ReadestIcons.Kind.MARGIN_BOX);
        marginSlider.applyColors(darkChrome, einkChrome);
        marginSlider.setContentDescription("页边距滑块");
        marginSlider.setListener((val, finished) -> host.onSetMarginDp(val, finished));

        lineSlider = new ReadestPillSlider(activity);
        lineSlider.configureRange(0, 20, host.getLineLevel());
        lineSlider.setEndLabels("小", 13f, "大", 13f);
        lineSlider.setThumbIcon(ReadestIcons.Kind.LINE_SPACING);
        lineSlider.applyColors(darkChrome, einkChrome);
        lineSlider.setContentDescription("行距滑块");
        lineSlider.setListener((val, finished) -> host.onSetLineLevel(val, finished));

        LinearLayout.LayoutParams halfLeft = new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f);
        halfLeft.rightMargin = Ui.dp(activity, 12);
        secondRow.addView(marginSlider, halfLeft);
        secondRow.addView(lineSlider, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        panel.addView(secondRow);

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

    /** 截图 3：Readest 进度面板（居中白色页码胶囊 + 百分比胶囊滑块 + 六键导航行）。 */
    private View buildProgressPanel() {
        LinearLayout panel = Ui.column(activity);
        int padH = Ui.dp(activity, 16);
        panel.setPadding(padH, Ui.dp(activity, 16), padH, Ui.dp(activity, 8));

        // 居中页码白色胶囊（1 / 1146）
        LinearLayout pillRow = Ui.row(activity);
        pillRow.setGravity(Gravity.CENTER);
        progressPill = new TextView(activity);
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
        pillRow.addView(progressPill);
        panel.addView(pillRow);

        Ui.gap(panel, 14);

        // 全宽百分比胶囊滑块
        progressSlider = new ReadestPillSlider(activity);
        progressSlider.configureRange(0, 100, host.getProgressPercent());
        progressSlider.setThumbNumeric(true);
        progressSlider.applyColors(darkChrome, einkChrome);
        progressSlider.setContentDescription("全书阅读进度滑块");
        progressSlider.setListener((pct, finished) -> {
            if (progressPill != null && !finished) {
                progressPill.setText(pct + "%");
            }
            host.onSeekProgressPercent(pct, finished);
        });
        panel.addView(progressSlider, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 42)));

        Ui.gap(panel, 10);

        // 六键导航行：«  ‹  ↶  ↷  ›  »
        LinearLayout navRow = Ui.row(activity);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        int ic = primaryIconColor();
        navPrevChapter = ReadestIcons.iconButton(activity, ReadestIcons.Kind.DOUBLE_LEFT, 20, ic,
                false, 0, host::onPrevChapter, "上一章");
        navPrevPage = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SINGLE_LEFT, 20, ic,
                false, 0, host::onPrevPage, "上一页");
        navUndo = ReadestIcons.iconButton(activity, ReadestIcons.Kind.UNDO, 20, ic,
                false, 0, host::onJumpBack, "返回上次位置");
        navRedo = ReadestIcons.iconButton(activity, ReadestIcons.Kind.REDO, 20, ic,
                false, 0, host::onJumpForward, "前进到下次位置");
        navNextPage = ReadestIcons.iconButton(activity, ReadestIcons.Kind.SINGLE_RIGHT, 20, ic,
                false, 0, host::onNextPage, "下一页");
        navPrevPage.setId(R.id.readerPrevPage);
        navNextPage.setId(R.id.readerNextPage);
        navNextChapter = ReadestIcons.iconButton(activity, ReadestIcons.Kind.DOUBLE_RIGHT, 20, ic,
                false, 0, host::onNextChapter, "下一章");

        navRow.addView(navPrevChapter, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        navRow.addView(navPrevPage, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        navRow.addView(navUndo, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        navRow.addView(navRedo, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        navRow.addView(navNextPage, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        navRow.addView(navNextChapter, new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
        panel.addView(navRow);

        refreshProgressNavButtons();
        return panel;
    }

    private void refreshProgressNavButtons() {
        if (navUndo != null) {
            boolean canBack = host.canJumpBack();
            navUndo.setEnabled(canBack);
            navUndo.setAlpha(canBack ? 1f : 0.35f);
        }
        if (navRedo != null) {
            boolean canFwd = host.canJumpForward();
            navRedo.setEnabled(canFwd);
            navRedo.setAlpha(canFwd ? 1f : 0.35f);
        }
        if (navPrevChapter != null) {
            boolean hp = host.hasPrevNavigation();
            navPrevChapter.setAlpha(hp ? 1f : 0.35f);
            if (navPrevPage != null) navPrevPage.setAlpha(hp ? 1f : 0.35f);
        }
        if (navNextChapter != null) {
            boolean hn = host.hasNextNavigation();
            navNextChapter.setAlpha(hn ? 1f : 0.35f);
            if (navNextPage != null) navNextPage.setAlpha(hn ? 1f : 0.35f);
        }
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
            chip.setTextColor(Color.WHITE);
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
        if (tabProgress != null) ReadestIcons.tintIconButton(tabProgress, ReadestIcons.Kind.PROGRESS, 23,
                activeTab == TAB_PROGRESS ? active : normal);
        if (tabTypography != null) ReadestIcons.tintIconButton(tabTypography, ReadestIcons.Kind.FONT_A, 22,
                activeTab == TAB_TYPOGRAPHY ? active : normal);
        if (tabTts != null) ReadestIcons.tintIconButton(tabTts, ReadestIcons.Kind.HEADPHONES, 22, normal);
    }

    private int surfaceColor() {
        if (einkChrome) return Color.WHITE;
        return darkChrome ? 0xFF17181C : 0xFFFAFAFC;
    }

    private int panelBackgroundColor() {
        if (einkChrome) return Color.WHITE;
        return darkChrome ? 0xFF1D1F24 : 0xFFF3F4F6;
    }

    private int cardSurfaceColor() {
        if (einkChrome) return Color.WHITE;
        return darkChrome ? 0xFF2B2E36 : Color.WHITE;
    }

    private int chipBackgroundColor() {
        if (einkChrome) return 0xFFEEEEEE;
        return darkChrome ? 0xFF2B2E36 : 0xFFECEEF2;
    }

    private int dividerColor() {
        if (einkChrome) return 0xFF111111;
        return darkChrome ? 0x22FFFFFF : 0x14000000;
    }

    private int primaryIconColor() {
        if (einkChrome) return EinkMode.INK;
        return darkChrome ? 0xFFE5E7EB : 0xFF1F2937;
    }

    private int secondaryIconColor() {
        if (einkChrome) return EinkMode.INK;
        return darkChrome ? 0xFF9CA3AF : 0xFF6B7280;
    }

    private int accentColor() {
        if (einkChrome) return EinkMode.INK;
        return 0xFF3B82F6;
    }

    /**
     * 截图 4：Readest 底部抽屉式目录 / 笔记 / 书签三标签页弹窗。
     */
    static Dialog showTocSheet(Activity activity, boolean dark, boolean eink, TocHost tocHost) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int bg = eink ? Color.WHITE : (dark ? 0xFF18191E : 0xFFF7F8FA);
        int cardBg = eink ? Color.WHITE : (dark ? 0xFF22242B : Color.WHITE);
        int primary = eink ? EinkMode.INK : (dark ? 0xFFF3F4F6 : 0xFF111827);
        int secondary = eink ? EinkMode.INK : (dark ? 0xFF9CA3AF : 0xFF6B7280);
        int accent = eink ? EinkMode.INK : 0xFF3B82F6;
        int divider = eink ? 0xFF111111 : (dark ? 0x1FFFFFFF : 0x12000000);
        int pillActive = eink ? 0xFFE5E5E5 : (dark ? 0xFF2E313B : 0xFFE5E7EB);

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
        hBg.setColor(eink ? 0xFF111111 : (dark ? 0xFF4B5563 : 0xFF9CA3AF));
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
            tabBar.addView(tabBtns[i], new LinearLayout.LayoutParams(0, Ui.dp(activity, 44), 1f));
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
