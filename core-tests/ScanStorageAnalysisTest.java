import org.openleaf.reader.core.ScanStorageAnalysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class ScanStorageAnalysisTest {
    private static final class File {
        final String path;
        final long bytes;
        File(String path, long bytes) { this.path = path; this.bytes = bytes; }
    }

    private static ScanStorageAnalysis.Report<File> report(List<File> files) {
        return ScanStorageAnalysis.summarize(files, f -> f.bytes, f -> f.path);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    public static void main(String[] args) {
        File unknown = new File("unknown", -1), empty = new File("empty", 0);
        File a = new File("a", 300), b = new File("b", 300), small = new File("x/alpha", 9);
        ScanStorageAnalysis.Report<File> mixed = report(Arrays.asList(unknown, empty, b, small, a));
        require(mixed.files == 5 && mixed.unknown == 1 && mixed.empty == 1, "counts include every scan entry");
        require(mixed.knownBytes == 609 && !mixed.overflow, "negative size is excluded");
        require(mixed.largest.equals(Arrays.asList(a, b, small)), "descending size and path tie-break");
        require(report(Collections.emptyList()).largest.isEmpty(), "empty scan");
        require(report(Arrays.asList(empty, unknown)).largest.isEmpty(), "no positive sizes");
        List<File> sample = new ArrayList<>();
        for (int i = 1; i <= 10000; i++) sample.add(new File("part/" + i, i));
        ScanStorageAnalysis.Report<File> large = report(sample);
        require(large.knownBytes == 50005000L && large.largest.size() == 10, "bounded top ten with full total");
        for (int i = 0; i < large.largest.size(); i++) {
            require(large.largest.get(i).bytes == 10000 - i, "exact rank at " + i);
        }
        Collections.reverse(sample);
        require(report(sample).largest.equals(large.largest), "discovery order does not matter");
        require(!report(Collections.singletonList(new File("max", Long.MAX_VALUE))).overflow, "exact max remains exact");
        ScanStorageAnalysis.Report<File> overflow = report(Arrays.asList(new File("max", Long.MAX_VALUE), small));
        require(overflow.knownBytes == Long.MAX_VALUE && overflow.overflow, "total saturates without wrapping");
        System.out.println("PASS ScanStorageAnalysisTest (counts, ordering, limit, empty and overflow)");
    }
}
