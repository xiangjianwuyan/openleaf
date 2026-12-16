package org.openleaf.reader.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 缓存统计与清理结果快照（纯 JVM 不可变值对象）。
 */
public final class CacheReport {
    public final long evictableBytes;
    public final long protectedBytes;
    public final long freedBytes;
    public final int deletedFiles;
    public final int skippedEntries;
    public final int failedDeletes;
    public final Map<String, Long> categoryBytes;

    public CacheReport(long evictableBytes, long protectedBytes, long freedBytes,
                       int deletedFiles, int skippedEntries, int failedDeletes,
                       Map<String, Long> categoryBytes) {
        this.evictableBytes = Math.max(0L, evictableBytes);
        this.protectedBytes = Math.max(0L, protectedBytes);
        this.freedBytes = Math.max(0L, freedBytes);
        this.deletedFiles = Math.max(0, deletedFiles);
        this.skippedEntries = Math.max(0, skippedEntries);
        this.failedDeletes = Math.max(0, failedDeletes);
        Map<String, Long> copy = new LinkedHashMap<>();
        if (categoryBytes != null) {
            copy.putAll(categoryBytes);
        }
        this.categoryBytes = Collections.unmodifiableMap(copy);
    }

    public long totalBytes() {
        return evictableBytes + protectedBytes;
    }

    public static CacheReport empty() {
        return new CacheReport(0L, 0L, 0L, 0, 0, 0, Collections.emptyMap());
    }
}
