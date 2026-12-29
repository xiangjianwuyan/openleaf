package org.openleaf.reader.core;

/**
 * 作品级 UTF-16 字符偏移换算（纯 JVM，无 Android 依赖）。
 *
 * <p>唯一口径：作品级源偏移 = Σ 前序章 {@code meta(i).charCount} + 章内偏移。
 * 阅读进度、编辑器与搜索共用同一本书的字符索引；分章方式改变时按同一份解码文本重新定位。
 *
 * <p>历史索引的 {@code sourceStart} 未必是累加值，不能替代字符索引。
 */
public final class SourceOffset {
    private SourceOffset() { }

    /** Σ_{k<chapter} max(0, meta(k).charCount)；book 为 null 或 chapter 越界返回 -1。 */
    public static long cumulative(LazyChapterBook book, int chapter) {
        if (book == null || chapter < 0 || chapter >= book.size()) return -1;
        return book.charStart(chapter);
    }

    /** cumulative(book, chapter) + max(0, inChapter)；章无效返回 -1。 */
    public static long of(LazyChapterBook book, int chapter, int inChapter) {
        long base = cumulative(book, chapter);
        return base < 0 ? -1 : base + Math.max(0, inChapter);
    }

    /**
     * 反解作品级偏移 → {chapter, inChapter}。落在章边界取后一章 0 偏移；
     * 负偏移、空书、超出全书总长返回 {-1,-1}（调用方据此提示"请重新查找"，不猜跳）。
     */
    public static int[] resolve(LazyChapterBook book, long sourceOffset) {
        int chapter = chapterContaining(book, sourceOffset);
        if (chapter < 0) return new int[]{-1, -1};
        return new int[]{chapter, (int) (sourceOffset - book.charStart(chapter))};
    }

    /** 查找拥有该 UTF-16 码元的章节；书末光标不属于任何字符，由各入口决定如何处理。 */
    static int chapterContaining(LazyChapterBook book, long sourceOffset) {
        if (book == null || sourceOffset < 0 || sourceOffset >= book.totalChars()) return -1;
        // 找最后一个不大于目标的起点。连续空章起点相同，必须跳过它们，落到有正文的那章。
        int low = 0, high = book.size();
        while (low + 1 < high) {
            int mid = (low + high) >>> 1;
            if (book.charStart(mid) <= sourceOffset) low = mid;
            else high = mid;
        }
        return low;
    }

    /** 编辑和重分章后允许在末尾落光标；搜索仍用 resolve 严格拒绝过期坐标。 */
    public static int[] resolveClamped(LazyChapterBook book, long sourceOffset) {
        if (book == null || book.size() == 0 || sourceOffset < 0) return new int[]{-1, -1};
        if (sourceOffset < book.totalChars()) return resolve(book, sourceOffset);
        int last = book.size() - 1;
        return new int[]{last, Math.max(0, book.meta(last).charCount)};
    }
}
