/**
 * 文件名：ReaderRecordTargetTest.java
 * 所属模块：纯 JVM 阅读器回归
 * 文件职责：验证书签和标注在重分章后按作品级偏移回到原文位置。
 */
package org.openleaf.reader.core;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ReaderRecordTargetTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("reader-record-target-");
        try {
            Path file = root.resolve("book.txt");
            // 自定义规则只能补充分章，不能取消默认编号章节。用两个普通行移动分界。
            String first = "第一章 开端\n🌱过河。\n";
            String middle = "河畔重逢\n沿岸前行。\n";
            String last = "夜渡归舟\n在这里做标注。\n后面的文字还有很多。\n";
            String source = first + middle + last;
            Files.writeString(file, source);
            try (LazyChapterBook split = LazyChapterBook.open(file.toFile(), "txt", root.toFile(),
                         ChapterRule.of(ChapterRule.Mode.CUSTOM, "^河畔重逢$"));
                 LazyChapterBook shifted = LazyChapterBook.open(file.toFile(), "txt", root.toFile(),
                         ChapterRule.of(ChapterRule.Mode.CUSTOM, "^夜渡归舟$"));
                 LazyChapterBook merged = LazyChapterBook.open(file.toFile(), "txt", root.toFile())) {
                check(split.size() == 2 && shifted.size() == 2 && merged.size() == 1, "样书目录不符");

                int originalOffset = 3;
                long sourceOffset = first.length() + originalOffset;
                ReaderRecordTarget mergedTarget = ReaderRecordTarget.resolve(
                        merged, 1, originalOffset, sourceOffset);
                check(mergedTarget.isValid() && mergedTarget.chapter == 0,
                        "合章后应落在合并章");
                check(mergedTarget.offset == (int) sourceOffset,
                        "合章后应保留作品级偏移");

                int firstChapterOffset = 2;
                long firstSource = firstChapterOffset;
                ReaderRecordTarget sameChapter = ReaderRecordTarget.resolve(
                        split, 0, firstChapterOffset, firstSource);
                check(sameChapter.chapter == 0 && sameChapter.offset == firstChapterOffset,
                        "同目录应保留章内位置");

                ReaderRecordTarget legacy = ReaderRecordTarget.resolve(
                        split, 0, firstChapterOffset, Long.MAX_VALUE);
                check(legacy.chapter == 0 && legacy.offset == firstChapterOffset,
                        "无效作品偏移应回退旧记录");

                ReaderRecordTarget missing = ReaderRecordTarget.resolve(split, 99, 0, -1);
                check(!missing.isValid(), "无章节且无作品偏移不能猜跳");
                // 正文截短后，章号仍有效不代表旧字符存在。不能把越界记录折算成章末。
                int stale = first.length() + 1;
                check(!ReaderRecordTarget.resolve(split, 0, stale, -1).isValid(),
                        "无作品偏移的越界标注不能跳到章末");
                check(!ReaderRecordTarget.bookmark(split, 0, stale, source.length() + 1, "旧书签").isValid(),
                        "两种坐标都越界的书签不可跳转");
                ReaderRecordTarget edge = ReaderRecordTarget.resolve(split, 0, first.length(), -1);
                check(edge.chapter == 0 && edge.offset == first.length(), "旧记录恰在章末仍可定位");

                int absolute = source.indexOf("在这里");
                ReaderRecordTarget moved = ReaderRecordTarget.resolve(
                        shifted, 1, absolute - first.length(), absolute);
                check(moved.chapter == 1 && moved.offset == last.indexOf("在这里"),
                        "章号相同但分界移动，要回到原文；实际偏移 " + moved.offset);
                ReaderRecordTarget boundary = ReaderRecordTarget.resolve(split, 0, first.length(), first.length());
                check(boundary.chapter == 1 && boundary.offset == 0, "新章首的字符归下一章");
                ReaderRecordTarget end = ReaderRecordTarget.resolve(merged, 1, last.length(), source.length());
                check(end.chapter == 0 && end.offset == source.length(), "全书末尾允许落在最后一个字符之后");

                // 旧快捷书签的 sourceStart 是章首；管理面板和新版书签存的是字符本身。
                int within = absolute - first.length();
                ReaderRecordTarget quick = ReaderRecordTarget.bookmark(merged, 1, within, first.length(), "在这里做标注。");
                check(quick.chapter == 0 && quick.offset == absolute, "合章后仍能识别旧快捷书签");
                ReaderRecordTarget modern = ReaderRecordTarget.bookmark(shifted, 1, within, absolute, "在这里做标注。");
                check(modern.chapter == 1 && modern.offset == last.indexOf("在这里"), "作品偏移不能重复加章内位置");
                ReaderRecordTarget atHeading = ReaderRecordTarget.bookmark(
                        shifted, 1, middle.length(), first.length() + middle.length(), "夜渡归舟");
                check(atHeading.chapter == 1 && atHeading.offset == 0, "恰好变成新章首的书签不能误判为旧版");
                ReaderRecordTarget oldFirst = ReaderRecordTarget.bookmark(split, 0, absolute, 0, "在这里做标注。");
                check(oldFirst.chapter == 1 && oldFirst.offset == within, "旧首章书签在拆章后仍指向原文");
            }
            System.out.println("PASS: ReaderRecordTargetTest");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                    Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
