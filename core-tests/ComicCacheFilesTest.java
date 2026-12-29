import java.io.File;
import java.nio.file.Files;
import org.openleaf.reader.core.ComicCacheFiles;

public final class ComicCacheFilesTest {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("comic-cache-test").toFile();
        File page0 = new File(dir, "000000.img"), page1 = new File(dir, "000001.img");
        try {
            Files.write(page0.toPath(), new byte[]{1});
            require(!ComicCacheFiles.publishedAs(dir, false), "interrupted cache must not be published");
            require(ComicCacheFiles.completePages(dir, 2) == null, "missing page must be rejected");
            Files.write(page1.toPath(), new byte[0]);
            require(ComicCacheFiles.completePages(dir, 2) == null, "truncated page must be rejected");
            Files.write(page1.toPath(), new byte[]{1});
            // 旧版可能已成功写完全部图片，但缓存中的 GBK 文件名及章号是乱码，不能直接复用。
            Files.write(new File(dir, "complete.v2").toPath(), new byte[]{2});
            require(!ComicCacheFiles.publishedAs(dir, true), "旧章节索引应从原件重建");
            Files.write(new File(dir, "complete.v2").toPath(), new byte[]{1});
            require(!ComicCacheFiles.publishedAs(dir, false), "旧平铺页名应从原件重建");
            // v3 有可能将封面作为独立章节，命中它会让阅读器继续显示错误页数。
            Files.write(new File(dir, "complete.v3").toPath(), new byte[]{2});
            require(!ComicCacheFiles.publishedAs(dir, true), "旧封面索引应从原件重建");
            // v4 的平铺页序可能取决于打包顺序，章节标题也可能已被替换成内部编号。
            Files.write(new File(dir, "complete.v4").toPath(), new byte[]{1});
            require(!ComicCacheFiles.publishedAs(dir, false), "旧页序不能直接复用");
            Files.write(new File(dir, "complete.v4").toPath(), new byte[]{2});
            require(!ComicCacheFiles.publishedAs(dir, true), "旧章名应从原件重建");
            // 旧流式读取会忽略反斜杠和 ./ 开头的页；混用两种写法时旧缓存可能只有部分正文。
            Files.write(new File(dir, "complete.v5").toPath(), new byte[]{1});
            require(!ComicCacheFiles.publishedAs(dir, false), "含旧路径的平铺页应重新提取");
            Files.write(new File(dir, "complete.v5").toPath(), new byte[]{2});
            require(!ComicCacheFiles.publishedAs(dir, true), "含旧路径的章节应重新提取");
            // v6 只认识旧文件名，真实图片后缀或章名可能仅保存在 Unicode Path 中。
            Files.write(new File(dir, "complete.v6").toPath(), new byte[]{2});
            require(!ComicCacheFiles.publishedAs(dir, true), "不能沿用缺页的旧编码缓存");
            ComicCacheFiles.publish(dir, false);
            require(ComicCacheFiles.publishedAs(dir, false), "complete flat cache must be reusable");
            require(!ComicCacheFiles.publishedAs(dir, true), "cache layouts cannot be confused");
            File[] pages = ComicCacheFiles.completePages(dir, 2);
            require(pages != null && pages[0].equals(page0) && pages[1].equals(page1), "stable page order");
            Files.delete(page1.toPath());
            require(ComicCacheFiles.completePages(dir, 2) == null, "evicted page forces rebuild");
            ComicCacheFiles.publish(dir, true);
            require(ComicCacheFiles.publishedAs(dir, true), "split cache completion must be distinct");
            System.out.println("PASS ComicCacheFilesTest");
        } finally {
            for (File file : dir.listFiles()) Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(dir.toPath());
        }
    }
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
