package org.openleaf.reader.core;

/**
 * 全书页码估算：把字符进度换算成「第 X 页 / 共 Y 页」。
 *
 * 纯文本阅读器没有固定分页——字号、屏幕尺寸、页边距都会改变每屏字数，
 * 因此页码是「按当前排版密度派生」的估算值，不写入阅读锚点（锚点仍然是字符位置）。
 * 这样字号变化后页码会跟着变化，但阅读位置不丢。
 *
 * 纯 JVM 实现，不依赖 Android，便于单元测试。
 */
public final class BookPageEstimator {
    /** 无排版数据时的保守默认值：每屏约 450 个汉字（400dp 屏 / 16sp / 标准行距）。 */
    public static final int DEFAULT_CHARS_PER_PAGE = 450;

    private BookPageEstimator() { }

    /** 全书估算总页数，至少 1 页。 */
    public static int totalPages(long totalChars, int charsPerPage) {
        int per = charsPerPage > 0 ? charsPerPage : DEFAULT_CHARS_PER_PAGE;
        if (totalChars <= 0) return 1;
        long pages = (totalChars + per - 1) / per;
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, pages));
    }

    /**
     * 当前位置对应的全局页码（1-based）。
     *
     * @param prefixChars  本章之前的累计字符数
     * @param chapterChars 本章字符数
     * @param offset       本章内已读字符偏移
     * @param atEnd        是否已读到本章末尾
     * @param charsPerPage 每屏估算字数
     */
    public static int pageAt(long prefixChars, int chapterChars, int offset,
                             boolean atEnd, int charsPerPage) {
        int per = charsPerPage > 0 ? charsPerPage : DEFAULT_CHARS_PER_PAGE;
        int within = atEnd ? Math.max(0, chapterChars)
                : Math.max(0, Math.min(offset, chapterChars));
        long read = prefixChars + within;
        long page = read / per + 1;
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, page));
    }
}
