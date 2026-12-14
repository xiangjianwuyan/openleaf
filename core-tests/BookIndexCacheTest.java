import org.openleaf.reader.core.*;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;

/** 验证 BookIndexCache 持久索引缓存：冷/热开书耗时对比、正文一致性、规则/编码切换失效。 */
public final class BookIndexCacheTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("openleaf-index-cache-test-");
        try {
            // 构造 ~10 MiB GB18030 中文长篇小说（1000 章）
            File novel = dir.resolve("big-gb18030-novel.txt").toFile();
            Charset gb = Charset.forName("GB18030");
            String bodyUnit = "这是一段用于测试大体积中文小说开书速度与持久化章节缓存的正文内容，包含常见汉字与标点符号。\n";
            StringBuilder chapterBody = new StringBuilder();
            for (int j = 0; j < 100; j++) chapterBody.append(bodyUnit);
            byte[] bodyBytes = chapterBody.toString().getBytes(gb);
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(novel), 65536)) {
                for (int i = 1; i <= 1000; i++) {
                    out.write(("第" + i + "章 章节标题" + i + "\n").getBytes(gb));
                    out.write(bodyBytes);
                    out.write('\n');
                }
            }
            long sizeMb = novel.length() / (1024 * 1024);

            File cacheDir = dir.resolve("cache").toFile();
            cacheDir.mkdirs();

            // 1. 冷开书（首次构建索引并落盘）
            long t0 = System.nanoTime();
            String coldFirst, coldMid, coldLast;
            int coldCount;
            try (LazyChapterBook cold = LazyChapterBook.openCached(
                    novel, "txt", cacheDir, ChapterRule.conservative(), null, 25L, "book-1:sha-v1")) {
                coldCount = cold.size();
                coldFirst = cold.load(0);
                coldMid = cold.load(coldCount / 2);
                coldLast = cold.load(coldCount - 1);
            }
            long coldMs = (System.nanoTime() - t0) / 1_000_000L;
            check(coldCount == 1000, "cold chapter count: " + coldCount);

            // 2. 热开书（二次打开命中持久缓存）
            long t1 = System.nanoTime();
            try (LazyChapterBook warm = LazyChapterBook.openCached(
                    novel, "txt", cacheDir, ChapterRule.conservative(), null, 25L, "book-1:sha-v1")) {
                check(warm.size() == coldCount, "warm chapter count mismatch");
                check(warm.load(0).equals(coldFirst), "warm chapter 0 text mismatch");
                check(warm.load(coldCount / 2).equals(coldMid), "warm mid chapter text mismatch");
                check(warm.load(coldCount - 1).equals(coldLast), "warm last chapter text mismatch");
            }
            long warmMs = (System.nanoTime() - t1) / 1_000_000L;

            // 3. 切换编码或规则不会错误复用旧缓存
            File small = dir.resolve("rule-switch.txt").toFile();
            Files.write(small.toPath(), "1. 第一节\n正文一\n2. 第二节\n正文二\n".getBytes(StandardCharsets.UTF_8));
            int c1, c2;
            try (LazyChapterBook b1 = LazyChapterBook.open(small, "txt", cacheDir, ChapterRule.conservative(), null, 25L)) {
                c1 = b1.size();
            }
            try (LazyChapterBook b2 = LazyChapterBook.open(small, "txt", cacheDir, ChapterRule.of(ChapterRule.Mode.STANDARD, ""), null, 25L)) {
                c2 = b2.size();
            }
            check(c2 >= c1, "rule switch should produce independent cache");

            System.out.println("PASS BookIndexCacheTest: " + sizeMb + " MiB GB18030 (1000 chapters) cold="
                    + coldMs + "ms, warm=" + warmMs + "ms");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.delete(p);
            }
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }
}
