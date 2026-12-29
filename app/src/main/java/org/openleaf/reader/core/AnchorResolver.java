package org.openleaf.reader.core;

/** 将持久化阅读锚点映射到当前目录，优先使用原文的 UTF-16 坐标，其次使用章节身份。 */
public final class AnchorResolver {
    /** 章号和偏移均从零开始。只有旧章末仍是当前章末时，才允许视口强制贴底。 */
    public static final class Result {
        public final int chapterIndex;
        public final int chapterCharOffset;
        public final boolean atEnd;

        private Result(int chapter, int offset, boolean atEnd) {
            this.chapterIndex = chapter;
            this.chapterCharOffset = offset;
            this.atEnd = atEnd;
        }
    }

    private AnchorResolver() { }

    /** 直接查询已打开的目录；正文并未加载时也可恢复，不需要临时复制各章元数据。 */
    public static Result resolve(ReadingAnchor anchor, LazyChapterBook book) {
        if (anchor == null || book == null || book.size() == 0) return new Result(0, 0, false);
        int ordinal = Math.max(0, Math.min(anchor.chapterOrdinal, book.size() - 1));
        long source = anchor.sourceCharOffset;
        if (source >= 0 && !legacySource(anchor, book.charStart(ordinal))) {
            // 章界通常属于下一章。保存末屏时查询前一个码元的归属，再用原坐标计算偏移，
            // 既可跨过连续空章，也能区分“真正的末屏”和“合并后正文中间的旧章末”。
            int chapter = anchor.atEnd && source == 0 ? 0
                    : SourceOffset.chapterContaining(book, anchor.atEnd ? source - 1 : source);
            if (chapter >= 0) {
                int offset = (int) (source - book.charStart(chapter));
                return new Result(chapter, offset, anchor.atEnd && offset == book.meta(chapter).charCount);
            }
        }
        int chapter = matchChapter(anchor, book, ordinal);
        int count = Math.max(0, book.meta(chapter).charCount);
        int offset = Math.max(0, Math.min(anchor.chapterCharOffset, count));
        return new Result(chapter, offset, anchor.atEnd && offset == count);
    }

    /** 早期存档用 src 键加章内偏移，可能落到当前章首之前；这种坐标不能当作累加偏移。 */
    private static boolean legacySource(ReadingAnchor anchor, long start) {
        if (anchor.sourceCharOffset >= start || !anchor.chapterKey.startsWith("src:")) return false;
        try {
            return anchor.sourceCharOffset - Long.parseLong(anchor.chapterKey.substring(4))
                    == anchor.chapterCharOffset;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    /** 同键优先最近序号；等距时优先容得下偏移的章，仍相同时取前章。再退到首个匹配的 spine 和序号。 */
    private static int matchChapter(ReadingAnchor anchor, LazyChapterBook book, int ordinal) {
        String key = anchor.chapterKey;
        if (!key.isEmpty() && key.equals(book.meta(ordinal).chapterKey)) return ordinal;
        int best = -1, spine = -1;
        for (int i = 0; i < book.size(); i++) {
            LazyChapterBook.Section section = book.meta(i);
            if (spine < 0 && anchor.spineIndex >= 0 && section.spineIndex == anchor.spineIndex) spine = i;
            if (key.isEmpty() || !key.equals(section.chapterKey)) continue;
            if (best < 0 || Math.abs(i - ordinal) < Math.abs(best - ordinal)
                    || (Math.abs(i - ordinal) == Math.abs(best - ordinal)
                        && section.charCount >= anchor.chapterCharOffset
                        && book.meta(best).charCount < anchor.chapterCharOffset)) best = i;
        }
        return best >= 0 ? best : spine >= 0 ? spine : ordinal;
    }
}
