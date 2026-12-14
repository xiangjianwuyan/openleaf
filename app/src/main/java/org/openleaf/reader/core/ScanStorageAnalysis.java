package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/** Totals and a bounded size ranking over the existing scan metadata. */
public final class ScanStorageAnalysis {
    public static final int RANK_LIMIT = 10;

    private ScanStorageAnalysis() { }

    public static final class Report<T> {
        public final int files, unknown, empty;
        public final long knownBytes;
        public final boolean overflow;
        public final List<T> largest;

        private Report(int files, int unknown, int empty, long knownBytes, boolean overflow, List<T> largest) {
            this.files = files;
            this.unknown = unknown;
            this.empty = empty;
            this.knownBytes = knownBytes;
            this.overflow = overflow;
            this.largest = Collections.unmodifiableList(largest);
        }
    }

    public static <T> Report<T> summarize(Iterable<T> entries, ToLongFunction<T> size, Function<T, String> path) {
        Comparator<T> rank = Comparator.comparingLong(size).reversed().thenComparing(path);
        PriorityQueue<T> top = new PriorityQueue<>(RANK_LIMIT, rank.reversed());
        int files = 0, unknown = 0, empty = 0;
        long bytes = 0;
        boolean overflow = false;
        for (T entry : entries) {
            files++;
            long length = size.applyAsLong(entry);
            if (length < 0) { unknown++; continue; }
            if (length == 0) { empty++; continue; }
            if (length > Long.MAX_VALUE - bytes) {
                bytes = Long.MAX_VALUE;
                overflow = true;
            } else {
                bytes += length;
            }
            if (top.size() < RANK_LIMIT) top.add(entry);
            else if (rank.compare(entry, top.element()) < 0) {
                top.remove();
                top.add(entry);
            }
        }
        List<T> largest = new ArrayList<>(top);
        largest.sort(rank);
        return new Report<>(files, unknown, empty, bytes, overflow, largest);
    }
}
