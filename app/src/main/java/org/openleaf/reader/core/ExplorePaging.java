package org.openleaf.reader.core;

/** Search adapters must distinguish a known final page from missing metadata. */
public final class ExplorePaging {
    private static final int MAX_PAGE = 1000;

    private ExplorePaging() {}

    private static void requireValidPage(int page) {
        if (page < 1 || page > MAX_PAGE) throw new IllegalArgumentException("页码无效");
    }

    public static void checkPage(int page, boolean pageable) {
        requireValidPage(page);
        if (!pageable && page > 1) throw new IllegalArgumentException("该来源不支持搜索翻页");
    }

    public static String next(int page, boolean pageable, Boolean more) {
        requireValidPage(page);
        if (!pageable || page == MAX_PAGE) return "no";
        return more == null ? "unknown" : more ? "yes" : "no";
    }
}
