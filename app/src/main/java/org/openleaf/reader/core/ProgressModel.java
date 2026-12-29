package org.openleaf.reader.core;

/** Byte-weighted global progress plus structural-anchor resolution. */
public final class ProgressModel {
    private final LazyChapterBook book;
    private final long[] prefix;
    private final long totalBytes;

    public ProgressModel(LazyChapterBook book) {
        this.book = book;
        prefix = new long[book.size() + 1];
        long sum = 0;
        for (int i = 0; i < book.size(); i++) {
            prefix[i] = sum;
            sum += Math.max(0, book.meta(i).byteSize);
        }
        prefix[book.size()] = sum;
        totalBytes = sum;
    }

    public int percent(int chapter, int charOffset, boolean atEnd) {
        if (chapter < 0 || chapter >= book.size()) return 0;
        LazyChapterBook.Section section = book.meta(chapter);
        long within = atEnd ? section.byteSize
                : (long) section.byteSize * Math.max(0, Math.min(charOffset, section.charCount))
                        / Math.max(1, section.charCount);
        long done = prefix[chapter] + within;
        return totalBytes <= 0 ? 0 : (int) Math.min(100, Math.round(100.0 * done / totalBytes));
    }

    /** 正文权重为零时不应提供可拖动的全书进度。 */
    public boolean canSeek() { return totalBytes > 0; }

    /** 返回章号和原文字偏移；按前缀和二分，避免滑块每次移动都从头扫描整本目录。 */
    public int[] fromPercent(int percent) {
        int value = Math.max(0, Math.min(100, percent));
        if (totalBytes <= 0 || book.size() == 0) return new int[]{0, 0};
        long target = (long) Math.ceil(totalBytes * value / 100.0);
        int chapter = 0, high = book.size();
        // 末端只用最后一个有效字节确定章节，偏移仍指向正文末尾，跳过尾部空章。
        long lookup = Math.min(totalBytes - 1, target);
        while (chapter + 1 < high) {
            int mid = (chapter + high) >>> 1;
            if (prefix[mid] <= lookup) chapter = mid;
            else high = mid;
        }
        LazyChapterBook.Section section = book.meta(chapter);
        long within = Math.max(0, target - prefix[chapter]);
        int offset = within >= section.byteSize ? section.charCount
                : (int) (section.charCount * within / Math.max(1, section.byteSize));
        return new int[]{chapter, Math.max(0, Math.min(offset, section.charCount))};
    }

    /** 百分比使用字节权重；存档身份始终交给阅读页共用的原文锚点规则。 */
    public int resolve(ReadingAnchor anchor, int[] offsetOut) {
        AnchorResolver.Result position = AnchorResolver.resolve(anchor, book);
        offsetOut[0] = position.chapterCharOffset;
        return position.chapterIndex;
    }
}
