package org.openleaf.reader.core;

/**
 * 文件名：ReaderNavigationStateTest.java
 * 所属模块：纯 JVM core 测试
 * 文件职责：验证跨章、章内页/屏和历史动作必须独立判断，覆盖报告中的边界表。
 */
public final class ReaderNavigationStateTest {
    public static void main(String[] args) throws Exception {
        ReaderNavigationState singleEnd = ReaderNavigationState.of(
                true, false, 0, 1, 6, 7, false, false, true, false);
        check(!singleEnd.canPreviousChapter(), "单章末页不应显示上一章");
        check(singleEnd.canPreviousPage(), "单章末页应可上一页");
        check(!singleEnd.canNextPage(), "单章末页不应可下一页");
        check(singleEnd.canJumpBack() && !singleEnd.canJumpForward(), "历史状态错误");

        ReaderNavigationState firstChapterEnd = ReaderNavigationState.of(
                true, false, 0, 2, 4, 5, false, false, false, false);
        check(!firstChapterEnd.canPreviousChapter(), "首章不应可上一章");
        check(firstChapterEnd.canNextChapter(), "首章应可下一章");
        check(firstChapterEnd.canPreviousPage(), "章内末页应可上一页");
        check(firstChapterEnd.canNextPage(), "多章末页应可由下一页承接下一章");

        ReaderNavigationState scrolling = ReaderNavigationState.of(
                true, false, 1, 3, -1, 0, true, true, false, false);
        check(scrolling.canPreviousChapter() && scrolling.canNextChapter(), "滚动模式章边界错误");
        check(scrolling.canPreviousPage() && scrolling.canNextPage(), "滚动模式屏边界错误");

        ReaderNavigationState busy = ReaderNavigationState.of(
                true, true, 1, 3, 1, 3, true, true, true, true);
        check(!busy.canPreviousChapter() && !busy.canNextPage()
                        && !busy.canJumpBack(), "忙碌状态不应执行动作");

        ReaderNavigationState onePage = ReaderNavigationState.of(
                true, false, 0, 1, 0, 1, false, false, false, false);
        check(onePage.isReadOnlyPosition(), "单页单章应为只读位置");
        ReaderNavigationState singleScroll = ReaderNavigationState.of(
                true, false, 0, 1, -1, 0, false, true, false, false);
        check(singleScroll.canNextPage() && !singleScroll.canNextChapter()
                && !singleScroll.canPreviousPage(), "单章滚动首屏只能往下翻");
        check(!busy.canSeek() && !onePage.canSeek()
                && !ReaderNavigationState.of(true, false, 0, 0, -1, 0, true, true, true, true).canSeek(),
                "加载中、单页和空书均不应跳转");
        check(ReaderNavigationState.of(true, false, 0, 1, -1, 0, false, false, false, false)
                .isReadOnlyPosition(), "不满一屏时也应只读");
        // 旧页码落在重排后的页数之外时，不能把它当作末页放开历史或跳章。
        for (ReaderNavigationState stale : new ReaderNavigationState[]{
                ReaderNavigationState.of(true, false, 2, 2, 0, 1, false, false, true, true),
                ReaderNavigationState.of(true, false, 1, 2, 4, 3, false, false, true, true),
                ReaderNavigationState.of(true, false, 0, 2, 0, 0, true, true, true, true)}) {
            check(!stale.canSeek() && !stale.canJumpBack() && !stale.canJumpForward()
                    && !stale.isReadOnlyPosition(), "过期索引应等待重排完成");
        }
        // 两种输入不能相互覆盖；章内页号不能受另一章的页数限制。
        ReaderJumpTarget percent = ReaderJumpTarget.parse("", "", "75", firstChapterEnd, true);
        check(percent.error == null && percent.percent == 75 && percent.chapter == -1, "百分比被当前章覆盖");
        check(ReaderJumpTarget.parse("", "", "0", singleScroll, true).percent == 0, "书首不是空值");
        check(ReaderJumpTarget.parse("1", "1", "75", firstChapterEnd, true).error != null, "混填应拒绝");
        check(ReaderJumpTarget.parse("", "2", "", singleScroll, true).error != null, "滚动不能按页跳");
        check(ReaderJumpTarget.parse("", "", "20", singleScroll, false).error != null, "无索引不跳百分比");
        ReaderJumpTarget local = ReaderJumpTarget.parse("", "3", "", firstChapterEnd, true);
        check(local.chapter == 0 && local.page == 2, "单填页码应定位本章");
        check(ReaderJumpTarget.parse("2", "7", "", firstChapterEnd, true).page == 6, "跨章等待实际分页");
        for (String[] input : new String[][]{{"", "", ""}, {"0", "", ""}, {"3", "", ""},
                {"1", "0", ""}, {"1", "6", ""}, {"1", "99999999999", ""}, {"", "", "101"}}) {
            check(ReaderJumpTarget.parse(input[0], input[1], input[2], firstChapterEnd, true).error != null,
                    "无效输入应拒绝：" + java.util.Arrays.toString(input));
        }
        textProgress();
        System.out.println("PASS: reader navigation state independent action availability");
    }

    /** 通过真实 TXT 索引核对单章章内位置和极不等长的两章，防止回退到按章数等分。 */
    private static void textProgress() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("reader-progress");
        java.nio.file.Path file = dir.resolve("sample.txt");
        try {
            for (int count : new int[]{1, 2}) {
                java.nio.file.Files.writeString(file, "第一章 起点\n" + "长段落测试。\n".repeat(800)
                        + (count == 1 ? "" : "\n第二章 终点\n" + "短段落。\n".repeat(40)));
                try (LazyChapterBook book = LazyChapterBook.open(file.toFile(), "txt", dir.toFile())) {
                    check(book.size() == count, "样书分章数不符");
                    ProgressModel model = new ProgressModel(book);
                    check(model.canSeek() && model.fromPercent(50)[0] == 0
                            && model.fromPercent(50)[1] > 0, "半程应在首章内部");
                    for (int p : new int[]{0, 1, 25, 50, 99, 100}) {
                        int[] target = model.fromPercent(p);
                        check(model.percent(target[0], target[1], false) == p, "百分比往返失败：" + p);
                    }
                    int[] end = model.fromPercent(100);
                    check(end[0] == count - 1 && end[1] == book.meta(count - 1).charCount, "书末锚点错误");
                }
            }
        } finally {
            // LazyChapterBook 会在本次专属临时目录里保留索引，关闭书后按子项优先清理。
            try (var paths = java.nio.file.Files.walk(dir)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                    java.nio.file.Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
