package org.openleaf.reader.core;

/**
 * 能力降级策略契约（纯 JVM，无 Android 依赖）。
 *
 * <p>统一表达「是否发生降级」「面向用户的可读提示」「是否需要一次性提醒」，
 * 供音效能力探测与存储/统计降级复用。</p>
 */
public interface DegradationPolicy {
    DegradationKind kind();

    boolean isDegraded();

    String userMessage();

    boolean shouldNotifyOnce();
}
