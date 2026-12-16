package org.openleaf.reader.core;

/**
 * Deterministic label/count/filter logic for the in-reader annotation panel.
 * Extracted from ReaderActivity.showAnnotations / showAnnotFilters so it can
 * be unit-tested; the Activity keeps ownership of AlertDialog and list views.
 */
public final class AnnotationLabels {
    /** Mirrors AnnotationStore.SORT_CHAPTER=0 / SORT_TIME=1. */
    public static final int SORT_CHAPTER = 0;
    public static final int SORT_TIME = 1;

    private AnnotationLabels() { }

    public static String kind(String type, String bookmarkType, String underlineStyle,
                              String strikeStyle, String style) {
        if (bookmarkType.equals(type)) return "书签";
        if (underlineStyle.equals(style)) return "下划线";
        if (strikeStyle.equals(style)) return "删除线";
        return "高亮";
    }

    public static String shortenQuote(String quote, int maxChars) {
        if (quote == null) return "";
        return quote.length() > maxChars ? quote.substring(0, maxChars) + "…" : quote;
    }

    public static String row(String type, String bookmarkType, String underlineStyle,
                             String strikeStyle, String style, String quote, String note,
                             int quoteMaxChars) {
        String label = kind(type, bookmarkType, underlineStyle, strikeStyle, style)
                + " · " + shortenQuote(quote, quoteMaxChars);
        return note == null || note.isEmpty() ? label : label + "  [" + note + "]";
    }

    /** Counts by category: index 0=bookmark, 1=highlight, 2=note (note counted among highlights too). */
    public static int[] counts(String[] types, String[] notes, String bookmarkType) {
        int[] out = new int[3];
        for (int i = 0; i < types.length; i++) {
            if (bookmarkType.equals(types[i])) out[0]++;
            else out[1]++;
            if (notes[i] != null && !notes[i].trim().isEmpty()) out[2]++;
        }
        return out;
    }

    public static String sortName(int sort) {
        return sort == SORT_CHAPTER ? "按章节" : "按时间";
    }

    public static int toggleSort(int sort) {
        return sort == SORT_CHAPTER ? SORT_TIME : SORT_CHAPTER;
    }

    /** Filter row summary matching ReaderActivity line 3741-3743. */
    public static String filterSummary(int sort, boolean currentChapterOnly,
                                       String colorName, String allName) {
        return "排序：" + sortName(sort) + "  ·  范围：" + (currentChapterOnly ? "本章" : "全书")
                + "  ·  颜色：" + (colorName == null ? allName : colorName);
    }

    /** Cycle through {@code colors}; -1 means "all": first click selects the first color. */
    public static int cycleColor(int current, int[] colors) {
        if (current < 0) return colors.length > 0 ? colors[0] : -1;
        for (int i = 0; i < colors.length; i++) {
            if (colors[i] == current) {
                return i + 1 < colors.length ? colors[i + 1] : -1;
            }
        }
        return colors.length > 0 ? colors[0] : -1;
    }
}
