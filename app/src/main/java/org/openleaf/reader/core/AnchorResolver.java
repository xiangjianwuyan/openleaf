package org.openleaf.reader.core;

/**
 * Resolves a persisted {@link ReadingAnchor} to a concrete chapter index and
 * in-chapter character offset. Extracted from ReaderActivity's pagination
 * cluster so the matching rules can be exercised without an Android runtime.
 *
 * The rules are intentionally byte-for-byte equivalent to the original
 * ReaderActivity.resolveAnchor implementation (legacy src: key handling,
 * nearest-key tie-breaking, spine fallback, clamped ordinal fallback).
 */
public final class AnchorResolver {
    public static final class ChapterMeta {
        public final String chapterKey;
        public final int spineIndex;
        public final int charCount;

        public ChapterMeta(String chapterKey, int spineIndex, int charCount) {
            this.chapterKey = chapterKey;
            this.spineIndex = spineIndex;
            this.charCount = charCount;
        }
    }

    /** Resolved position: chapter index in [0, size-1] plus a clamped in-chapter offset. */
    public static final class Result {
        public final int chapterIndex;
        public final int chapterCharOffset;

        public Result(int chapterIndex, int chapterCharOffset) {
            this.chapterIndex = chapterIndex;
            this.chapterCharOffset = chapterCharOffset;
        }
    }

    private AnchorResolver() { }

    /**
     * Cumulative source character count of chapters strictly before {@code ordinal}.
     */
    public static long cumulativeSourceOffset(ChapterMeta[] chapters, int ordinal) {
        long cum = 0;
        int limit = Math.max(0, Math.min(ordinal, chapters.length));
        for (int i = 0; i < limit; i++) cum += Math.max(0, chapters[i].charCount);
        return cum;
    }

    public static Result resolve(ReadingAnchor anchor, ChapterMeta[] chapters) {
        if (anchor == null || chapters.length == 0) return new Result(0, 0);
        int ordinal = Math.max(0, Math.min(anchor.chapterOrdinal, chapters.length - 1));
        long source = anchor.sourceCharOffset;
        boolean legacySource = false;
        if (source >= 0 && source < cumulativeSourceOffset(chapters, ordinal)
                && anchor.chapterKey != null && anchor.chapterKey.startsWith("src:")) {
            try {
                long keySource = Long.parseLong(anchor.chapterKey.substring(4));
                if (source - keySource == anchor.chapterCharOffset) legacySource = true;
            } catch (NumberFormatException ignored) {
                // key 不是数值时按新锚点处理
            }
        }
        if (source >= 0 && !legacySource) {
            long cum = 0;
            for (int i = 0; i < chapters.length; i++) {
                long count = Math.max(0, chapters[i].charCount);
                if (source == cum + count && anchor.atEnd) {
                    return new Result(i, (int) count);
                }
                if (source >= cum && source < cum + count) {
                    return new Result(i, (int) Math.max(0, Math.min(source - cum, count)));
                }
                cum += count;
            }
        }
        if (anchor.chapterKey != null && !anchor.chapterKey.isEmpty()) {
            int best = -1;
            for (int i = 0; i < chapters.length; i++) {
                if (!anchor.chapterKey.equals(chapters[i].chapterKey)) continue;
                if (best < 0) { best = i; continue; }
                int bestDistance = Math.abs(best - ordinal), distance = Math.abs(i - ordinal);
                boolean bestFits = chapters[best].charCount >= anchor.chapterCharOffset;
                boolean fits = chapters[i].charCount >= anchor.chapterCharOffset;
                if (distance < bestDistance
                        || (distance == bestDistance
                            && ((fits && !bestFits) || (fits == bestFits && i < best)))) {
                    best = i;
                }
            }
            if (best >= 0) {
                return new Result(best,
                        (int) Math.max(0, Math.min(anchor.chapterCharOffset, chapters[best].charCount)));
            }
        }
        if (anchor.spineIndex >= 0) {
            for (int i = 0; i < chapters.length; i++) {
                if (chapters[i].spineIndex == anchor.spineIndex) {
                    return new Result(i,
                            (int) Math.max(0, Math.min(anchor.chapterCharOffset, chapters[i].charCount)));
                }
            }
        }
        return new Result(ordinal,
                (int) Math.max(0, Math.min(anchor.chapterCharOffset, chapters[ordinal].charCount)));
    }
}
