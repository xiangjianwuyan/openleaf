/**
 * 文件名：ReaderRecordTarget.java
 * 所属模块：Android / reader.core
 * 文件职责：把持久书签和标注解析为当前目录中的章节与原文偏移。
 */
package org.openleaf.reader.core;

/**
 * 书签、标注等记录不能只依赖创建时的章节序号；目录规则变化后应优先使用
 * 作品级 UTF-16 偏移，旧记录再回退到保存的章节和章内位置。
 */
public final class ReaderRecordTarget {
    public final int chapter;
    public final int offset;

    private ReaderRecordTarget(int chapter, int offset) {
        this.chapter = chapter;
        this.offset = offset;
    }

    private static ReaderRecordTarget invalid() {
        return new ReaderRecordTarget(-1, -1);
    }

    public boolean isValid() {
        return chapter >= 0 && offset >= 0;
    }

    /** 本地原文偏移以 UTF-16 计。允许恰在章末的光标，但不把已删除的字符吸附到末屏。 */
    public static boolean containsOffset(LazyChapterBook book, int chapter, int offset) {
        return book != null && chapter >= 0 && chapter < book.size()
                && offset >= 0 && offset <= book.meta(chapter).charCount;
    }

    /** 同一章号不保证章首不变。以原文坐标为准，只有缺失、越界或已知旧索引才回退。 */
    public static ReaderRecordTarget resolve(LazyChapterBook book, int storedChapter,
                                             int storedOffset, long sourceOffset) {
        if (book == null || book.size() == 0) return invalid();
        boolean storedValid = storedChapter >= 0 && storedChapter < book.size();
        if (storedValid) {
            LazyChapterBook.Section section = book.meta(storedChapter);
            // 早期标注按索引的 sourceStart 加章内偏移保存，旧索引的起点可能不是累加值。
            if (sourceOffset < 0 || sourceOffset > book.totalChars()
                    || (section.sourceStart >= 0 && section.sourceStart != book.charStart(storedChapter)
                        && sourceOffset == (long) section.sourceStart + storedOffset)) {
                return containsOffset(book, storedChapter, storedOffset)
                        ? new ReaderRecordTarget(storedChapter, storedOffset) : invalid();
            }
        }
        if (sourceOffset < 0 || sourceOffset > book.totalChars()) return invalid();
        int[] target = SourceOffset.resolveClamped(book, sourceOffset);
        return new ReaderRecordTarget(target[0], target[1]);
    }

    /** 旧快捷书签把章首写入作品偏移。只在两种解释有冲突时核对摘录，不改写原记录。 */
    public static ReaderRecordTarget bookmark(LazyChapterBook book, int chapter, int offset,
                                              long source, String quote) {
        ReaderRecordTarget direct = resolve(book, chapter, offset, source);
        if (!direct.isValid() || offset <= 0 || source < 0 || source > book.totalChars()
                || (direct.chapter == chapter && direct.offset == offset)) return direct;
        boolean knownStart = chapter >= 0 && chapter < book.size()
                && source == book.meta(chapter).sourceStart;
        long alternate = knownStart ? SourceOffset.of(book, chapter, offset) : source + offset;
        if (alternate > book.totalChars()) return direct;
        ReaderRecordTarget quick = resolve(book, chapter, offset, alternate);
        if (chapter == 0) return source == 0 ? quick : direct;
        if (quote != null && !quote.isBlank() && !"书签".equals(quote)) {
            try {
                if (direct.matches(book, quote)) return direct;
                if (quick.matches(book, quote)) return quick;
            } catch (java.io.UncheckedIOException ignored) {
                // 摘录核对失败不应中断阅读，仍可按索引中可确认的章首回退。
            }
        }
        return knownStart && !"书签".equals(quote) ? quick : direct;
    }

    /** 与快捷书签保存时相同的截取和换行处理；重分章截断摘录时只比较可用的前缀。 */
    private boolean matches(LazyChapterBook book, String quote) {
        String text = book.excerpt(chapter, offset, 60).replace('\n', ' ').trim();
        return !text.isEmpty() && (text.startsWith(quote) || quote.startsWith(text));
    }
}
