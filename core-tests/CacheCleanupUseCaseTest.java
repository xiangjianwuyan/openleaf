import org.openleaf.reader.core.CacheCleanupUseCase;
import org.openleaf.reader.core.CacheReport;
import org.openleaf.reader.core.EvictableCachePolicy;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 纯 JVM 单元测试：验证可重建缓存白名单策略、inspect/clean 统计与符号链接安全防护。
 */
public final class CacheCleanupUseCaseTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testPolicyAllowlist();
        testInspectAndCleanPreservesProtected();
        testSymlinkSkippedWhenSupported();
        System.out.println("CacheCleanupUseCaseTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + name);
        }
    }

    private static void testPolicyAllowlist() {
        EvictableCachePolicy p = EvictableCachePolicy.DEFAULT;
        check("book-index-v1 dir allowed", p.isEvictable("book-index-v1", true));
        check("comic-* dir allowed", p.isEvictable("comic-abc123", true));
        check("page-stage-* dir allowed", p.isEvictable("page-stage-1", true));
        check("explore-previews dir allowed", p.isEvictable("explore-previews", true));
        check("openleaf-source-*.cache allowed", p.isEvictable("openleaf-source-1.cache", false));
        check("openleaf-txt-idx-*.bin allowed", p.isEvictable("openleaf-txt-idx-1.bin", false));
        check("olbook-archive-*.part allowed", p.isEvictable("olbook-archive-1.part", false));

        check("user books dir protected", !p.isEvictable("books", true));
        check("databases dir protected", !p.isEvictable("databases", true));
        check("arbitrary file protected", !p.isEvictable("important.db", false));
        check("dotdot rejected", !p.isEvictable("..", true));
        check("slash rejected", !p.isEvictable("comic-a/b", true));
    }

    private static void writeBytes(File f, int size) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            byte[] buf = new byte[size];
            for (int i = 0; i < size; i++) buf[i] = (byte) ('a' + (i % 26));
            out.write(buf);
        }
    }

    private static void testInspectAndCleanPreservesProtected() throws Exception {
        Path root = Files.createTempDirectory("openleaf-cache-test-");
        try {
            File dir = root.toFile();
            File idxFile = new File(dir, "book-index-v1/abc.bin");
            File comicPage = new File(dir, "comic-123/001.jpg");
            File tmpCache = new File(dir, "openleaf-source-99.cache");
            File userDb = new File(dir, "user-data/progress.db");
            File stray = new File(dir, "keep-me.txt");

            writeBytes(idxFile, 1200);
            writeBytes(comicPage, 800);
            writeBytes(tmpCache, 500);
            writeBytes(userDb, 400);
            writeBytes(stray, 300);

            CacheCleanupUseCase uc = new CacheCleanupUseCase();
            CacheReport before = uc.inspect(dir);
            check("inspect evictableBytes == 2500", before.evictableBytes == 2500L);
            check("inspect protectedBytes == 700", before.protectedBytes == 700L);
            check("inspect freedBytes == 0", before.freedBytes == 0L);
            check("inspect keeps idxFile", idxFile.exists());

            CacheReport cleaned = uc.clean(dir);
            check("clean freedBytes == 2500", cleaned.freedBytes == 2500L);
            check("clean deletedFiles == 3", cleaned.deletedFiles == 3);
            check("clean failedDeletes == 0", cleaned.failedDeletes == 0);
            check("idxFile deleted", !idxFile.exists());
            check("comicPage deleted", !comicPage.exists());
            check("tmpCache deleted", !tmpCache.exists());
            check("userDb preserved", userDb.isFile() && userDb.length() == 400L);
            check("stray preserved", stray.isFile() && stray.length() == 300L);

            CacheReport after = uc.inspect(dir);
            check("after clean evictableBytes == 0", after.evictableBytes == 0L);
            check("after clean protectedBytes == 700", after.protectedBytes == 700L);
        } finally {
            deleteTree(root.toFile());
        }
    }

    private static void testSymlinkSkippedWhenSupported() throws Exception {
        Path root = Files.createTempDirectory("openleaf-cache-sym-");
        Path outside = Files.createTempDirectory("openleaf-outside-");
        try {
            File target = new File(outside.toFile(), "secret.txt");
            Files.write(target.toPath(), "do-not-delete".getBytes(StandardCharsets.UTF_8));
            Path link = root.resolve("comic-symlink");
            boolean created = false;
            try {
                Files.createSymbolicLink(link, outside);
                created = true;
            } catch (Exception ignored) {
                // Windows without developer mode / SeCreateSymbolicLinkPrivilege may refuse symlinks.
            }
            if (created) {
                CacheReport report = new CacheCleanupUseCase().clean(root.toFile());
                check("symlink skipped", report.skippedEntries >= 1);
                check("outside target untouched", target.isFile());
            } else {
                passed++;
            }
        } finally {
            deleteTree(root.toFile());
            deleteTree(outside.toFile());
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (Files.isSymbolicLink(f.toPath())) {
            f.delete();
            return;
        }
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        f.delete();
    }
}
