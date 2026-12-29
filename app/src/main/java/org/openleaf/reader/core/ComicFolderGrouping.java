package org.openleaf.reader.core;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 文件名：ComicFolderGrouping.java
 * 所属模块：Android / reader.core
 * 文件职责：一次扫描同时统计合为一本和按一级目录分册的图片范围，不长期保存单页路径。
 */
public final class ComicFolderGrouping {
    // 自然序相等不代表同一个目录，例如 1 与 01 都可能是独立作品。
    private final Map<String, Long> directories = new TreeMap<>(VeneraComicsFormat::comparePaths);
    private boolean rootImages;
    private long total;

    /**
     * 每个已去重的文档只统计一次。合为一本时包含根目录散图；分册只计入各一级子目录的图片，
     * 更深层的子目录保留作章节。负数表示提供器没有给出长度。
     */
    public void add(String path, long bytes) {
        if (!ComicViewerPolicy.isFolderImage(path)) return;
        total = sum(total, bytes);
        int slash = path.indexOf('/');
        if (slash < 0) rootImages = true;
        else directories.merge(path.substring(0, slash), Math.max(-1L, bytes), ComicFolderGrouping::sum);
    }

    private static long sum(long left, long right) {
        return left < 0 || right < 0 || right > Long.MAX_VALUE - left ? -1L : left + right;
    }

    /** 零字节图片也要在扫描结果中展示，不能用总大小判断目录是否为空。 */
    public boolean isEmpty() { return !rootImages && directories.isEmpty(); }

    /** 兼容原来的自动归组：根目录有图片时默认合为一本。 */
    public boolean hasRootImages() { return rootImages; }

    /** 按自然序返回含图的一级目录，供扫描结束后创建各册的授权地址。 */
    public Set<String> children() { return Collections.unmodifiableSet(directories.keySet()); }

    /** 空路径代表整本，任一页未知或总和溢出都返回 -1。 */
    public long sizeOf(String path) { return path.isEmpty() ? total : directories.getOrDefault(path, -1L); }
}
