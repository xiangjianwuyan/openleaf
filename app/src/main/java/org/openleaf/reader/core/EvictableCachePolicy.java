package org.openleaf.reader.core;

/**
 * 默认可重建缓存白名单策略。
 *
 * <p>仅放行 OpenLeaf 明确生成且可无损重建的缓存目录与临时文件：
 * <ul>
 *   <li>{@code book-index-v1/} — 持久化书籍章节索引缓存（{@link BookIndexCache}）</li>
 *   <li>{@code comic-&lt;id&gt;/}、{@code page-stage-&lt;id&gt;/} — 漫画解压与分页暂存目录（{@link ChapterCache}）</li>
 *   <li>{@code explore-previews/} — 探索页预览缓存</li>
 *   <li>{@code openleaf-source-*.cache}、{@code openleaf-*-idx-*.bin}、
 *       {@code openleaf-chapters-*.bin}、{@code olbook-archive-*.part}、
 *       {@code olbook-content-*} — 导入与索引临时文件</li>
 * </ul>
 * 其余一切目录与文件（含未知文件、数据库、书库目录等）均默认保留。</p>
 */
public final class EvictableCachePolicy implements CachePolicy {
    public static final EvictableCachePolicy DEFAULT = new EvictableCachePolicy();

    public static final String CAT_BOOK_INDEX = "book-index";
    public static final String CAT_COMIC_CACHE = "comic-cache";
    public static final String CAT_EXPLORE_PREVIEW = "explore-preview";
    public static final String CAT_TEMP_CACHE = "temp-cache";

    public EvictableCachePolicy() { }

    @Override
    public boolean isEvictable(String entryName, boolean isDirectory) {
        return category(entryName, isDirectory) != null;
    }

    @Override
    public String category(String entryName, boolean isDirectory) {
        if (entryName == null || entryName.isEmpty()) return null;
        if (entryName.equals(".") || entryName.equals("..") || entryName.indexOf('/') >= 0 || entryName.indexOf('\\') >= 0) {
            return null;
        }
        if (isDirectory) {
            if (entryName.equals("book-index-v1")) return CAT_BOOK_INDEX;
            if (entryName.startsWith(ChapterCache.DIR_PREFIX)) return CAT_COMIC_CACHE;
            if (entryName.startsWith("page-stage-")) return CAT_COMIC_CACHE;
            if (entryName.equals("explore-previews")) return CAT_EXPLORE_PREVIEW;
            return null;
        }
        if (entryName.startsWith("openleaf-source-") && entryName.endsWith(".cache")) return CAT_TEMP_CACHE;
        if (entryName.startsWith("openleaf-txt-idx-") && entryName.endsWith(".bin")) return CAT_BOOK_INDEX;
        if (entryName.startsWith("openleaf-epub-idx-") && entryName.endsWith(".bin")) return CAT_BOOK_INDEX;
        if (entryName.startsWith("openleaf-mobi-idx-") && entryName.endsWith(".bin")) return CAT_BOOK_INDEX;
        if (entryName.startsWith("openleaf-chapters-") && entryName.endsWith(".bin")) return CAT_BOOK_INDEX;
        if (entryName.startsWith("olbook-archive-") && entryName.endsWith(".part")) return CAT_TEMP_CACHE;
        if (entryName.startsWith("olbook-content-")) return CAT_TEMP_CACHE;
        return null;
    }
}
