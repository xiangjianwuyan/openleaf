package org.openleaf.reader;

import org.openleaf.reader.core.AnnotationLabels;
import org.openleaf.reader.core.ReaderMenuLabels;

/** 验证阅读器的标注和菜单决策；存档定位由 AnchorResolverTest 使用真实目录索引验证。 */
public final class ReaderCoordinatorCoreTest {
    public static void main(String[] args) {
        annotationLabelsAndFilters();
        menuLabelsAndIcons();
        System.out.println("PASS: ReaderCoordinatorCoreTest (annotation/menu decision logic)");
    }

    private static void annotationLabelsAndFilters() {
        expect("书签".equals(AnnotationLabels.kind("bookmark", "bookmark", "u", "s", "h")));
        expect("下划线".equals(AnnotationLabels.kind("h", "bookmark", "u", "s", "u")));
        expect("删除线".equals(AnnotationLabels.kind("h", "bookmark", "u", "s", "s")));
        expect("高亮".equals(AnnotationLabels.kind("h", "bookmark", "u", "s", "h")));
        expect("一二三四五六七八…".equals(AnnotationLabels.shortenQuote("一二三四五六七八九十", 8)));
        expect("一二三".equals(AnnotationLabels.shortenQuote("一二三", 8)));
        String row = AnnotationLabels.row("h", "bookmark", "u", "s", "h", "引文", "想法", 18);
        expect(row.equals("高亮 · 引文  [想法]"));
        expect(AnnotationLabels.row("bookmark", "bookmark", "u", "s", "h", "引文", "", 18)
                .equals("书签 · 引文"));

        int[] counts = AnnotationLabels.counts(
                new String[]{"bookmark", "h", "h"}, new String[]{"", "note", "  "}, "bookmark");
        expect(counts[0] == 1 && counts[1] == 2 && counts[2] == 1);
        expect("按时间".equals(AnnotationLabels.sortName(AnnotationLabels.SORT_TIME)));
        expect("按章节".equals(AnnotationLabels.sortName(AnnotationLabels.SORT_CHAPTER)));
        expect(AnnotationLabels.toggleSort(AnnotationLabels.SORT_TIME) == AnnotationLabels.SORT_CHAPTER);
        expect(AnnotationLabels.toggleSort(AnnotationLabels.SORT_CHAPTER) == AnnotationLabels.SORT_TIME);
        expect(AnnotationLabels.filterSummary(AnnotationLabels.SORT_CHAPTER, true, "黄色", "全部")
                .equals("排序：按章节  ·  范围：本章  ·  颜色：黄色"));
        expect("排序：按时间  ·  范围：全书  ·  颜色：全部"
                .equals(AnnotationLabels.filterSummary(AnnotationLabels.SORT_TIME, false, null, "全部")));
        int[] colors = {11, 22, 33};
        expect(AnnotationLabels.cycleColor(-1, colors) == 11);
        expect(AnnotationLabels.cycleColor(22, colors) == 33);
        expect(AnnotationLabels.cycleColor(33, colors) == -1);
    }

    private static void menuLabelsAndIcons() {
        expect(!ReaderMenuLabels.navigates("主题 · 羊皮纸"));
        expect(ReaderMenuLabels.navigates("查找"));
        expect("字体、布局、页边距与行距".equals(ReaderMenuLabels.subtitle("完整排版设置")));
        expect("全文检索与标注定位".equals(ReaderMenuLabels.subtitle("书内查找")));
        expect(ReaderMenuLabels.subtitle("未知菜单") == null);
        expect(ReaderMenuLabels.ICON_FONT_A.equals(ReaderMenuLabels.iconKind("完整排版设置")));
        expect(ReaderMenuLabels.ICON_SEARCH.equals(ReaderMenuLabels.iconKind("查找")));
        expect(ReaderMenuLabels.ICON_TOC.equals(ReaderMenuLabels.iconKind("章节思维导图")));
        expect(ReaderMenuLabels.ICON_EDIT_NOTE.equals(ReaderMenuLabels.iconKind("文字替换")));
        expect(ReaderMenuLabels.ICON_GEAR.equals(ReaderMenuLabels.iconKind("其它选项")));
        expect(ReaderMenuLabels.ICON_SPARKLES.equals(ReaderMenuLabels.iconKind("未知")));
    }

    private static void expect(boolean condition) {
        if (!condition) throw new AssertionError("ReaderCoordinatorCoreTest assertion failed");
    }
}
