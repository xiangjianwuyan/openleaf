package org.openleaf.reader.core;

/**
 * Menu label classification extracted verbatim from ReaderActivity.menuNavigates /
 * menuSubtitle / menuIconKind. Icon kinds are returned as stable names that the
 * Activity maps back to ReadestIcons.Kind, keeping this class Android-free.
 */
public final class ReaderMenuLabels {
    private ReaderMenuLabels() { }

    public static final String ICON_SUN = "SUN";
    public static final String ICON_FONT_A = "FONT_A";
    public static final String ICON_GEAR = "GEAR";
    public static final String ICON_SPARKLES = "SPARKLES";
    public static final String ICON_SEARCH = "SEARCH";
    public static final String ICON_CLOCK = "CLOCK";
    public static final String ICON_MARGIN_BOX = "MARGIN_BOX";
    public static final String ICON_PROGRESS = "PROGRESS";
    public static final String ICON_BOOK_OPEN = "BOOK_OPEN";
    public static final String ICON_HIGHLIGHTER = "HIGHLIGHTER";
    public static final String ICON_TOC = "TOC";
    public static final String ICON_TRANSLATE = "TRANSLATE";
    public static final String ICON_EDIT_NOTE = "EDIT_NOTE";
    public static final String ICON_MENU = "MENU";

    public static boolean navigates(String label) {
        return !label.startsWith("主题");
    }

    /** Exact user-facing subtitles from ReaderActivity — no paraphrasing. */
    public static String subtitle(String label) {
        if (label.startsWith("主题")) return "点击循环切换护眼与夜间配色";
        if (label.startsWith("完整排版设置")) return "字体、布局、页边距与行距";
        if (label.startsWith("亮度")) return "系统亮度与夜间模式";
        if (label.startsWith("阅读设置")) return "主题、排版、手势与朗读";
        if (label.startsWith("阅读扩展")) return "AI 摘要、翻译与文本工具";
        if (label.startsWith("查找") || label.startsWith("书内查找")) return "全文检索与标注定位";
        if (label.startsWith("本书阅读记录")) return "阅读时长与历史进度";
        if (label.startsWith("可视选项") || label.startsWith("显示与控制")) return "状态栏、页眉页脚与界面元素";
        if (label.startsWith("控制选项")) return "翻页方式、音量键与点击区域";
        if (label.startsWith("其它选项")) return "自动翻页与交互偏好";
        if (label.startsWith("切换图文")) return "EPUB 排版 / 图文模式";
        if (label.startsWith("段落体检")) return "试用工具";
        if (label.startsWith("章节工具")) return "章节概览、目录规则与 AI 摘要";
        if (label.startsWith("章节思维导图")) return "离线结构提取或 AI 梳理";
        if (label.startsWith("AI 翻译")) return "配置模型与翻译参数";
        if (label.startsWith("扩展包工具")) return "词典、翻译与朗读扩展";
        if (label.startsWith("编辑正文")) return "原生文本编辑器修改内容";
        if (label.startsWith("文字替换")) return "自定义净化与错别字替换";
        return null;
    }

    public static String iconKind(String label) {
        if (label.startsWith("主题")) return ICON_SUN;
        if (label.startsWith("完整排版设置")) return ICON_FONT_A;
        if (label.startsWith("亮度")) return ICON_SUN;
        if (label.startsWith("阅读设置")) return ICON_GEAR;
        if (label.startsWith("阅读扩展")) return ICON_SPARKLES;
        if (label.startsWith("查找")) return ICON_SEARCH;
        if (label.startsWith("本书阅读记录")) return ICON_CLOCK;
        if (label.startsWith("可视选项") || label.startsWith("显示与控制")) return ICON_MARGIN_BOX;
        if (label.startsWith("控制选项")) return ICON_PROGRESS;
        if (label.startsWith("其它选项")) return ICON_GEAR;
        if (label.startsWith("切换图文")) return ICON_BOOK_OPEN;
        if (label.startsWith("段落体检")) return ICON_HIGHLIGHTER;
        if (label.startsWith("章节")) return ICON_TOC;
        if (label.startsWith("AI 翻译")) return ICON_TRANSLATE;
        if (label.startsWith("编辑正文") || label.startsWith("文字替换")) return ICON_EDIT_NOTE;
        if (label.startsWith("扩展包")) return ICON_MENU;
        return ICON_SPARKLES;
    }
}
