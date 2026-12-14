package org.openleaf.reader.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 安全的可重建缓存巡检与清理用例（纯 JVM，无 Android 依赖）。
 *
 * <p>安全不变量：
 * <ol>
 *   <li>只删除 {@link CachePolicy#isEvictable} 显式放行的顶层条目；</li>
 *   <li>绝不跟随符号链接（symlink），发现符号链接一律跳过并计入 {@code skippedEntries}；</li>
 *   <li>删除前校验规范路径仍位于 {@code cacheDir} 之下，防止路径穿越。</li>
 * </ol></p>
 */
public final class CacheCleanupUseCase {
    private static final int MAX_VISITED_NODES = 50_000;

    private final CachePolicy policy;

    public CacheCleanupUseCase() {
        this(EvictableCachePolicy.DEFAULT);
    }

    public CacheCleanupUseCase(CachePolicy policy) {
        this.policy = policy == null ? EvictableCachePolicy.DEFAULT : policy;
    }

    /** 只读统计：区分可清理缓存与受保护条目，不执行任何删除。 */
    public CacheReport inspect(File cacheDir) {
        return run(cacheDir, false);
    }

    /** 执行清理：仅删除白名单内的可重建缓存，返回释放字节数与保留统计。 */
    public CacheReport clean(File cacheDir) {
        return run(cacheDir, true);
    }

    private CacheReport run(File cacheDir, boolean deleteEvictable) {
        if (cacheDir == null || !cacheDir.isDirectory() || isSymlink(cacheDir)) {
            return CacheReport.empty();
        }
        Path canonicalRoot;
        try {
            canonicalRoot = cacheDir.toPath().toRealPath();
        } catch (IOException e) {
            return CacheReport.empty();
        }
        File[] children = cacheDir.listFiles();
        if (children == null || children.length == 0) {
            return CacheReport.empty();
        }

        long evictableBytes = 0L;
        long protectedBytes = 0L;
        long freedBytes = 0L;
        int deletedFiles = 0;
        int skippedEntries = 0;
        int failedDeletes = 0;
        Map<String, Long> categoryBytes = new LinkedHashMap<>();
        int[] visited = new int[1];

        for (File child : children) {
            if (child == null) continue;
            if (isSymlink(child) || !isWithinRoot(canonicalRoot, child)) {
                skippedEntries++;
                continue;
            }
            boolean isDir = child.isDirectory();
            String category = policy.category(child.getName(), isDir);
            if (category == null) {
                skippedEntries++;
                protectedBytes += measureSafe(child, canonicalRoot, visited);
                continue;
            }
            if (deleteEvictable) {
                DeleteStats stats = deleteSafe(child, canonicalRoot, visited);
                evictableBytes += stats.totalBytes;
                freedBytes += stats.freedBytes;
                deletedFiles += stats.deletedFiles;
                skippedEntries += stats.skipped;
                failedDeletes += stats.failed;
                addCategory(categoryBytes, category, stats.totalBytes);
            } else {
                long bytes = measureSafe(child, canonicalRoot, visited);
                evictableBytes += bytes;
                addCategory(categoryBytes, category, bytes);
            }
        }

        return new CacheReport(evictableBytes, protectedBytes, freedBytes,
                deletedFiles, skippedEntries, failedDeletes, categoryBytes);
    }

    private static void addCategory(Map<String, Long> map, String category, long delta) {
        if (delta <= 0L) return;
        Long prev = map.get(category);
        map.put(category, (prev == null ? 0L : prev) + delta);
    }

    private static boolean isSymlink(File file) {
        try {
            return Files.isSymbolicLink(file.toPath());
        } catch (Exception e) {
            return true;
        }
    }

    private static boolean isWithinRoot(Path canonicalRoot, File target) {
        try {
            Path real = target.toPath().toRealPath();
            return real.startsWith(canonicalRoot) && !real.equals(canonicalRoot);
        } catch (IOException e) {
            return false;
        }
    }

    private static long measureSafe(File node, Path canonicalRoot, int[] visited) {
        if (node == null || visited[0] >= MAX_VISITED_NODES) return 0L;
        visited[0]++;
        if (isSymlink(node) || !isWithinRoot(canonicalRoot, node)) return 0L;
        if (node.isFile()) return Math.max(0L, node.length());
        if (!node.isDirectory()) return 0L;
        long sum = 0L;
        File[] children = node.listFiles();
        if (children != null) {
            for (File c : children) {
                sum += measureSafe(c, canonicalRoot, visited);
            }
        }
        return sum;
    }

    private static final class DeleteStats {
        long totalBytes;
        long freedBytes;
        int deletedFiles;
        int skipped;
        int failed;
    }

    private static DeleteStats deleteSafe(File node, Path canonicalRoot, int[] visited) {
        DeleteStats stats = new DeleteStats();
        deleteRecursive(node, canonicalRoot, visited, stats);
        return stats;
    }

    private static void deleteRecursive(File node, Path canonicalRoot, int[] visited, DeleteStats stats) {
        if (node == null || visited[0] >= MAX_VISITED_NODES) {
            stats.skipped++;
            return;
        }
        visited[0]++;
        if (isSymlink(node) || !isWithinRoot(canonicalRoot, node)) {
            stats.skipped++;
            return;
        }
        if (node.isDirectory()) {
            File[] children = node.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursive(c, canonicalRoot, visited, stats);
                }
            }
            if (!node.delete() && node.exists()) {
                stats.failed++;
            }
            return;
        }
        long size = Math.max(0L, node.length());
        stats.totalBytes += size;
        if (node.delete()) {
            stats.freedBytes += size;
            stats.deletedFiles++;
        } else {
            stats.failed++;
        }
    }
}
