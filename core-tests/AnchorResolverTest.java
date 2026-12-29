/**
 * 文件名：AnchorResolverTest.java
 * 所属模块：纯 JVM / 阅读进度回归
 * 文件职责：验证重新分章、章界、旧存档及无原文坐标的章节回退。
 */
package org.openleaf.reader.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

/** 通过真实分章和持久化索引入口验证恢复结果，不依赖 Android 排版。 */
public final class AnchorResolverTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("reader-anchors-");
        try {
            mergeAndSplit(root);
            cachedChapters(root);
            System.out.println("PASS: merged, split, empty, legacy, duplicate and spine anchors");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList())
                    Files.deleteIfExists(path);
            }
        }
    }

    /** 两种目录来自同一份 Unicode 正文。旧章末在合并后是行首，而非新章末。 */
    private static void mergeAndSplit(Path root) throws Exception {
        Path file = root.resolve("merge.txt");
        String first = "第一章 开端\n🌱过河。\n";
        Files.writeString(file, first + "河畔重逢\n尚未读到的段落。\n");
        ChapterRule split = ChapterRule.of(ChapterRule.Mode.CUSTOM, "^河畔重逢$");
        try (var two = LazyChapterBook.open(file.toFile(), "txt", root.toFile(), split);
             var one = LazyChapterBook.open(file.toFile(), "txt", root.toFile())) {
            int boundary = first.length();
            if (two.size() != 2 || one.size() != 1 || two.meta(0).charCount != boundary)
                throw new AssertionError("样书分章不符");
            ReadingAnchor end = ReadingAnchor.text(two.meta(0).chapterKey, 0, -1, boundary, boundary, true, .6f);
            expect(two, end, 0, boundary, true);
            expect(one, ReadingAnchor.parse(end.serialize()), 0, boundary, false);
            expect(two, ReadingAnchor.text("", 0, -1, boundary, boundary, false, 0), 1, 0, false);
            expect(two, ReadingAnchor.text("", 0, -1, boundary + 2, 0, false, 0), 1, 2, false);
            expect(two, ReadingAnchor.text("", 0, -1, one.totalChars(), 0, true, 0),
                    1, two.meta(1).charCount, true);
            int[] offset = {0};
            if (new ProgressModel(two).resolve(end, offset) != 0 || offset[0] != boundary)
                throw new AssertionError("进度模型必须使用与阅读页相同的章界规则");
        }
    }

    /** 构造含空章、重复键和非累加 src 键的旧索引，校验正文偏移失效时的优先级。 */
    private static void cachedChapters(Path root) throws Exception {
        var rule = ChapterRule.conservative();
        Path file = Files.writeString(root.resolve("cached.txt"), "原书");
        String key = BookIndexCache.cacheKey(file.toFile(), "txt", rule, null, null);
        var sections = new LazyChapterBook.Section[] {
                new LazyChapterBook.Section("甲", "dup", 0, 0, 100, 200),
                new LazyChapterBook.Section("空", "empty", 1, -1, 0, 0),
                new LazyChapterBook.Section("乙", "dup", 2, -1, 1000, 2000),
                new LazyChapterBook.Section("丙", "src:10", 2, 10, 500, 1000),
                new LazyChapterBook.Section("尾", "tail", 3, -1, 0, 0)
        };
        var bin = Files.write(root.resolve("cache.bin"), new byte[3200]);
        if (BookIndexCache.commit(root.toFile(), key, bin.toFile(), "书", sections,
                new long[]{0, 200, 200, 2200, 3200}, new int[]{200, 0, 2000, 1000, 0},
                Collections.emptyList()) == null) throw new AssertionError("旧索引写入失败");
        try (var book = LazyChapterBook.open(file.toFile(), "txt", root.toFile(), rule)) {
            expect(book, null, 0, 0, false);
            expect(book, ReadingAnchor.text("", 0, -1, 100, 0, false, 0), 2, 0, false);
            expect(book, ReadingAnchor.text("", 0, -1, 100, 0, true, 0), 0, 100, true);
            expect(book, ReadingAnchor.text("", 0, -1, 1600, 0, true, 0), 3, 500, true);
            expect(book, ReadingAnchor.text("src:10", 3, -1, 15, 5, false, 0), 3, 5, false);
            expect(book, ReadingAnchor.text("src:bad", 3, -1, 15, 5, false, 0), 0, 15, false);
            expect(book, ReadingAnchor.text("dup", 0, 0, -1, 300, false, 0), 0, 100, false);
            expect(book, ReadingAnchor.text("dup", 1, 0, -1, 300, false, 0), 2, 300, false);
            expect(book, ReadingAnchor.text("dup", 1, 0, -1, 50, false, 0), 0, 50, false);
            expect(book, ReadingAnchor.text("missing", 99, 2, Long.MAX_VALUE, 50, false, 0), 2, 50, false);
            expect(book, ReadingAnchor.text("missing", 99, -1, -1, 99999, false, 0), 4, 0, false);
            expect(book, ReadingAnchor.text("src:10", 3, -1, -1, 500, true, 0), 3, 500, true);
        }
    }

    private static void expect(LazyChapterBook book, ReadingAnchor anchor, int chapter, int offset, boolean end) {
        var result = AnchorResolver.resolve(anchor, book);
        if (result.chapterIndex != chapter || result.chapterCharOffset != offset || result.atEnd != end)
            throw new AssertionError("预期 " + chapter + "/" + offset + "/" + end + "，实际 "
                    + result.chapterIndex + "/" + result.chapterCharOffset + "/" + result.atEnd);
    }
}
