import org.openleaf.reader.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Run with -Xmx32m: the source line itself is larger than the available heap. */
public final class TextChapterIndexerBoundsTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("openleaf-txt-bounds-");
        try {
            String source = "第一章 开始\n正文一\n\n第二章 继续\n正文二\n\n第三章 结束\n正文三\n";
            Path small = dir.resolve("offsets.txt");
            Files.write(small, source.getBytes(StandardCharsets.UTF_8));
            TextChapterIndexer.Result ordinary = TextChapterIndexer.index(small.toFile(), dir.toFile());
            check(ordinary.chapters.size() == 3, "ordinary heading count");
            for (int i = 0; i < 3; i++) {
                String heading = new String[]{"第一章", "第二章", "第三章"}[i];
                check(ordinary.chapters.get(i).sourceStart == source.indexOf(heading), "wrong source offset for " + heading + ": " + ordinary.chapters.get(i).sourceStart);
            }
            System.out.println("PASS cumulative heading source offsets");

            Path huge = dir.resolve("single-line.txt");
            int length = 48 * 1024 * 1024;
            byte[] block = new byte[16384]; Arrays.fill(block, (byte)'a');
            try (OutputStream out = Files.newOutputStream(huge)) {
                for (int remaining = length; remaining > 0; remaining -= Math.min(remaining, block.length))
                    out.write(block, 0, Math.min(remaining, block.length));
            }
            BookParser.validateForImport(huge.toFile(), "txt", null);
            TextChapterIndexer.Result result = TextChapterIndexer.index(huge.toFile(), dir.toFile());
            int total = 0;
            try (Reader cached = new InputStreamReader(new FileInputStream(result.cacheFile), StandardCharsets.UTF_16LE)) {
                for (TextChapterIndexer.ChapterMeta chapter : result.chapters) {
                    check(chapter.charCount > 0 && chapter.charCount <= BookParser.MAX_CHAPTER_CHARS, "unbounded chapter: " + chapter.charCount);
                    check(chapter.sourceStart == total, "slice offset repeated: " + chapter.sourceStart + " expected " + total);
                    check(chapter.chapterKey.equals("src:" + total), "source key differs");
                    for (int i = 0; i < chapter.charCount; i++) {
                        int value = cached.read();
                        check(value == (total < length ? 'a' : '\n'), "lost or inserted source character at " + total);
                        total++;
                    }
                }
                check(cached.read() == -1, "extra cached content");
            }
            check(total == length + 1, "incorrect total chars: " + total);
            System.out.println("PASS 48MiB single line under " + (Runtime.getRuntime().maxMemory() / 1024 / 1024) + "MiB heap, " + result.chapters.size() + " bounded slices");

            String paired = "a".repeat(BookParser.MAX_CHAPTER_CHARS - 1) + "😀" + "b".repeat(600) + "\n\n第二章 之后\n正文\n";
            Path unicode = dir.resolve("surrogate.txt"); Files.write(unicode, paired.getBytes(StandardCharsets.UTF_8));
            TextChapterIndexer.Result unicodeResult = TextChapterIndexer.index(unicode.toFile(), dir.toFile());
            StringBuilder restored = new StringBuilder();
            try (RandomAccessFile cached = new RandomAccessFile(unicodeResult.cacheFile, "r")) {
                for (TextChapterIndexer.ChapterMeta chapter : unicodeResult.chapters) {
                    byte[] bytes = new byte[chapter.byteSize]; cached.seek(chapter.offset); cached.readFully(bytes);
                    String text = new String(bytes, StandardCharsets.UTF_16LE);
                    check(!Character.isLowSurrogate(text.charAt(0)) && !Character.isHighSurrogate(text.charAt(text.length() - 1)), "split surrogate pair");
                    check(chapter.sourceStart == restored.length(), "unicode source offset");
                    restored.append(text);
                }
            }
            check(restored.toString().equals(paired), "long-line text changed");
            check(unicodeResult.chapters.get(unicodeResult.chapters.size() - 1).title.equals("第二章 之后"), "heading after long line lost");
            System.out.println("PASS surrogate boundaries and heading after long line");
            check(BookParser.MAX_TEXT_CHAPTERS == 50000, "expected bounded 50000 text chapter limit");
            for (int chapterCount : new int[]{5071, BookParser.MAX_TEXT_CHAPTERS}) {
                Path many = dir.resolve("chapters-" + chapterCount + ".txt");
                writeChapters(many, chapterCount);
                long started = System.nanoTime();
                BookParser.validateForImport(many.toFile(), "txt", null);
                TextChapterIndexer.Result indexed = TextChapterIndexer.index(many.toFile(), dir.toFile());
                check(indexed.chapters.size() == chapterCount, "chapter count changed");
                String[] titles = new String[chapterCount];
                for (int i = 0; i < chapterCount; i++) titles[i] = indexed.chapters.get(i).title;
                List<ChapterOutline.Node> nodes = ChapterOutline.build(Arrays.asList(titles));
                int[] visible = ChapterOutline.visible(nodes, null);
                check(TocFilter.filterVisible(nodes, visible, "").length == chapterCount, "TOC lost chapters");
                check(TocFilter.filterVisible(nodes, visible, "第5071章").length == 1, "TOC search lost reported chapter");
                check(indexed.cacheFile.delete(), "cache deletion failed");
                System.out.println("PASS " + chapterCount + " chapters validated, indexed and TOC searched in " + ((System.nanoTime() - started) / 1000000) + "ms under 32MiB heap");
            }
            Path excess = dir.resolve("chapters-50001.txt"); writeChapters(excess, 50001);
            expectLimit(() -> BookParser.validateForImport(excess.toFile(), "txt", null));
            long cacheCount;
            try (java.util.stream.Stream<Path> files = Files.list(dir)) { cacheCount = files.filter(p -> p.getFileName().toString().startsWith("openleaf-txt-idx-")).count(); }
            expectLimit(() -> TextChapterIndexer.index(excess.toFile(), dir.toFile()));
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                check(files.filter(p -> p.getFileName().toString().startsWith("openleaf-txt-idx-")).count() == cacheCount, "failed limit left cache");
            }
            System.out.println("PASS 50001 chapters rejected by import and indexing, partial cache removed");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
    private static void writeChapters(Path path, int count) throws IOException {
        try (Writer out = new OutputStreamWriter(Files.newOutputStream(path), StandardCharsets.UTF_8)) {
            for (int i = 1; i <= count; i++) out.write("第" + i + "章 " + "长标题".repeat(20) + "\n正文\n");
        }
    }
    private static void expectLimit(Action action) throws Exception {
        try { action.run(); } catch (IOException error) {
            check(error.getMessage().contains("50000"), "wrong limit error: " + error); return;
        }
        throw new AssertionError("over-limit book accepted");
    }
    private interface Action { void run() throws Exception; }
    private static void check(boolean value, String reason) { if (!value) throw new AssertionError(reason); }
}
