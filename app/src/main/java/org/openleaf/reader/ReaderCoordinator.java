package org.openleaf.reader;

import org.openleaf.reader.core.AnchorResolver;
import org.openleaf.reader.core.AnnotationLabels;
import org.openleaf.reader.core.LazyChapterBook;
import org.openleaf.reader.core.ReadingAnchor;
import org.openleaf.reader.core.ReaderMenuLabels;

/**
 * v0.75.0 stage 0 — named coordinator for ReaderActivity's deterministic
 * decisions. ReaderActivity keeps all Android UI/state; this coordinator
 * exposes pure delegates so the Activity's method bodies shrink to one-liners
 * without changing any call site, signature, or behavior.
 */
final class ReaderCoordinator {
    private ReaderCoordinator() { }

    // ---- Pagination / anchor ------------------------------------------------

    static AnchorResolver.Result resolveAnchor(ReadingAnchor anchor, LazyChapterBook book) {
        // 开书、分章和朗读交接均直接使用当前书的索引，避免在主线程复制整份目录。
        return AnchorResolver.resolve(anchor, book);
    }

    // ---- Annotation labels --------------------------------------------------

    static String annotationKind(String type, String bookmarkType,
                                 String underlineStyle, String strikeStyle, String style) {
        return AnnotationLabels.kind(type, bookmarkType, underlineStyle, strikeStyle, style);
    }

    static String annotationRow(String type, String bookmarkType, String underlineStyle,
                                String strikeStyle, String style, String quote, String note,
                                int maxQuoteChars) {
        return AnnotationLabels.row(type, bookmarkType, underlineStyle, strikeStyle, style,
                quote, note, maxQuoteChars);
    }

    static int[] annotationCounts(String[] types, String[] notes, String bookmarkType) {
        return AnnotationLabels.counts(types, notes, bookmarkType);
    }

    static boolean annotationNavigates(String label) {
        return ReaderMenuLabels.navigates(label);
    }

    static String annotationSortName(int sort) {
        return AnnotationLabels.sortName(sort);
    }

    static int annotationToggleSort(int sort) {
        return AnnotationLabels.toggleSort(sort);
    }

    static int annotationCycleColor(int current, int[] colors) {
        return AnnotationLabels.cycleColor(current, colors);
    }

    // ---- Menu chrome --------------------------------------------------------

    static boolean menuNavigates(String label) {
        return ReaderMenuLabels.navigates(label);
    }

    static String menuSubtitle(String label) {
        return ReaderMenuLabels.subtitle(label);
    }

    static String menuIconKind(String label) {
        return ReaderMenuLabels.iconKind(label);
    }
}
