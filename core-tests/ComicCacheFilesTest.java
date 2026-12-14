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
            ComicCacheFiles.publish(dir, false);
            require(ComicCacheFiles.publishedAs(dir, false), "complete flat cache must be reusable");
            require(!ComicCacheFiles.publishedAs(dir, true), "cache layouts cannot be confused");
            File[] pages = ComicCacheFiles.completePages(dir, 2);
            require(pages != null && pages[0].equals(page0) && pages[1].equals(page1), "stable page order");
            Files.delete(page1.toPath());
            require(ComicCacheFiles.completePages(dir, 2) == null, "evicted page forces rebuild");
            ComicCacheFiles.publish(dir, true);
            require(ComicCacheFiles.publishedAs(dir, true), "split cache completion must be distinct");
            System.out.println("PASS ComicCacheFilesTest (8 checks)");
        } finally {
            for (File file : dir.listFiles()) Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(dir.toPath());
        }
    }
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
