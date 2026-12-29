/** 文件名：BackupCapacity.java；模块：core / 备份；职责：统一清单声明、导出和实际解压的容量口径。 */
package org.openleaf.reader.core;

import java.io.IOException;
import java.io.InterruptedIOException;

/** 每个归档独占一个计数器。书文件分块传输，需构建对象树的 JSON 使用独立的小预算。 */
public final class BackupCapacity {
    public static final int MAX_ENTRIES = 5000;
    public static final long MAX_ENTRY_BYTES = 512L << 20;
    public static final long MAX_TOTAL_BYTES = 2L << 30;
    public static final int MAX_JSON_BYTES = 8 << 20;
    private int count;
    private long total, current, limit;

    /** 包含清单本身和旧版附加条目，不信任 ZIP 头的大小声明。 */
    public void begin(String path) throws IOException {
        checkCancelled();
        if (++count > MAX_ENTRIES) throw new IOException("备份包条目过多（含清单最多 5000 项），请缩小备份范围");
        current = 0;
        limit = path != null && (path.equals("manifest.json") || path.startsWith("data/"))
                ? MAX_JSON_BYTES : MAX_ENTRY_BYTES;
    }

    /** 在写入每块前检查剩余额度，避免累加超长声明导致整数溢出。 */
    public void add(long bytes) throws IOException {
        checkCancelled();
        if (bytes < 0 || bytes > limit - current)
            throw new IOException("单个备份条目超过 " + (limit >> 20) + " MiB，请缩小备份范围");
        if (bytes > MAX_TOTAL_BYTES - total)
            throw new IOException("备份解压总量超过 2 GiB，请缩小备份范围");
        current += bytes;
        total += bytes;
    }

    public static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("备份操作已取消");
    }

    /** 预留数据库事务和系统运行余量，暂存区不吃尽设备空间。 */
    public static void requireSpace(long available, long required) throws IOException {
        if (required < 0 || available - (16L << 20) < required)
            throw new IOException("备份暂存空间不足，请先释放存储空间");
    }
}
