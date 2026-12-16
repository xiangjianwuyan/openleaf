package org.openleaf.reader;

import org.openleaf.reader.core.AnchorResolver;
import org.openleaf.reader.core.AnnotationLabels;
import org.openleaf.reader.core.ReadingAnchor;
import org.openleaf.reader.core.ReaderMenuLabels;

/** v0.75.0 stage 0：把 ReaderActivity 的确定性决策逻辑抽到纯 JVM core 后的回归覆盖。 */
public final class ReaderCoordinatorCoreTest {
    public static void main(String[] args) {
        anchorResolution();
        annotationLabelsAndFilters();
        menuLabelsAndIcons();
        System.out.println("PASS: ReaderCoordinatorCoreTest (anchor/annotation/menu decision logic)");
    }

    private static AnchorResolver.ChapterMeta[] chapters() {
        return new AnchorResolver.ChapterMeta[] {
                new AnchorResolver.ChapterMeta("src:0", 0, 1000),
                new AnchorResolver.ChapterMeta("src:1000", 1, 500),
                new AnchorResolver.ChapterMeta("src:1500", 2, 700),
        };
    }

    private static void anchorResolution() {
        AnchorResolver.ChapterMeta[] cs = chapters();
        expect(AnchorResolver.cumulativeSourceOffset(cs, 0) == 0);
        expect(AnchorResolver.cumulativeSourceOffset(cs, 2) == 1500);
        expect(AnchorResolver.cumulativeSourceOffset(cs, 99) == 2200);

        // source in second chapter, new-anchor style
        ReadingAnchor a = ReadingAnchor.text("src:1000", 1, 1, 1200, 200, false, 0f);
        AnchorResolver.Result r = AnchorResolver.resolve(a, cs);
        expect(r.chapterIndex == 1 && r.chapterCharOffset == 200);

        // atEnd boundary exactly at chapter end
        a = ReadingAnchor.text("src:1000", 1, 1, 1500, 500, true, 0f);
        r = AnchorResolver.resolve(a, cs);
        expect(r.chapterIndex == 1 && r.chapterCharOffset == 500);

        // legacy src source = section.sourceStart + chapter offset -> falls back to chapterKey match
        a = ReadingAnchor.text("src:1000", 1, 1, 1100, 100, false, 0f);
        r = AnchorResolver.resolve(a, cs);
        expect(r.chapterIndex == 1 && r.chapterCharOffset == 100);

        // duplicate keys: nearest ordinal wins even if it cannot fit the offset
        AnchorResolver.ChapterMeta[] dup = {
                new AnchorResolver.ChapterMeta("dup", 0, 100),
                new AnchorResolver.ChapterMeta("other", 1, 500),
                new AnchorResolver.ChapterMeta("dup", 2, 1000),
        };
        a = ReadingAnchor.text("dup", 0, 0, -1, 300, false, 0f);
        r = AnchorResolver.resolve(a, dup);
        expect(r.chapterIndex == 0 && r.chapterCharOffset == 100);
        // equidistant duplicate keys: prefer the one that fits the offset
        a = ReadingAnchor.text("dup", 1, 0, -1, 300, false, 0f);
        r = AnchorResolver.resolve(a, dup);
        expect(r.chapterIndex == 2 && r.chapterCharOffset == 300);

        // spine fallback and clamped ordinal fallback
        a = ReadingAnchor.text("missing", 99, 2, -1, 50, false, 0f);
        r = AnchorResolver.resolve(a, cs);
        expect(r.chapterIndex == 2 && r.chapterCharOffset == 50);
        a = ReadingAnchor.text("missing", 99, -1, -1, 99999, false, 0f);
        r = AnchorResolver.resolve(a, cs);
        expect(r.chapterIndex == 2 && r.chapterCharOffset == 700);

        expect(AnchorResolver.resolve(null, cs).chapterIndex == 0);
        expect(AnchorResolver.resolve(a, new AnchorResolver.ChapterMeta[0]).chapterCharOffset == 0);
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
