package org.openleaf.reader.core;

/**
 * 缓存清理策略接口（纯 JVM，无 Android 依赖）。
 *
 * <p>通过显式白名单区分「可安全重建的缓存」与「不可触碰的用户/未知目录」，
 * 避免把书库原件、数据库或未知插件数据误删。</p>
 */
public interface CachePolicy {
    /**
     * 判断 cacheDir 下的顶层条目是否允许清理。
     *
     * @param entryName   顶层文件或目录名（不含路径分隔符）
     * @param isDirectory 是否为目录
     * @return true 表示属于可重建缓存，允许删除；false 表示必须保留
     */
    boolean isEvictable(String entryName, boolean isDirectory);

    /**
     * 返回可清理条目的逻辑分类名（如 book-index / comic-cache / explore-preview / temp-cache）；
     * 不可清理条目返回 null。
     */
    String category(String entryName, boolean isDirectory);
}
