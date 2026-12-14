package org.openleaf.reader;

import org.openleaf.reader.core.AutoImportPolicy;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure JVM tests for the foreground auto-refresh decision layer. */
public final class AutoImportPolicyTest {
    private static int passed, failed;

    private static void check(boolean condition, String label) {
        if (condition) { passed++; System.out.println("PASS " + label); }
        else { failed++; System.out.println("FAIL " + label); }
    }

    public static void main(String[] args) {
        throttle();
        limits();
        selection();
        System.out.println("AutoImportPolicyTest PASS " + passed + " FAIL " + failed);
        if (failed != 0) System.exit(1);
    }

    private static void throttle() {
        long now = 1_700_000_000_000L;
        check(!AutoImportPolicy.shouldRun(false, 0L, now), "disabled never runs");
        check(AutoImportPolicy.shouldRun(true, 0L, now), "first run allowed");
        check(!AutoImportPolicy.shouldRun(true, now - 1000L, now), "inside window skipped");
        check(AutoImportPolicy.shouldRun(true, now - AutoImportPolicy.WINDOW_MS, now), "at window edge runs");
        check(!AutoImportPolicy.shouldRun(true, now + 60_000L, now), "clock rollback skipped");
    }

    private static void limits() {
        long mb = 1024L * 1024L;
        check(AutoImportPolicy.maxBytes(null) == 512L * mb, "null falls back to 512MB");
        check(AutoImportPolicy.maxBytes("abc") == 512L * mb, "garbage falls back to 512MB");
        check(AutoImportPolicy.maxBytes("0") == 1L * mb, "zero clamped to 1MB");
        check(AutoImportPolicy.maxBytes("99999") == 4096L * mb, "huge clamped to 4096MB");
        check(AutoImportPolicy.maxBytes("128") == 128L * mb, "valid value preserved");

        Map<String, Long> hard = new HashMap<String, Long>();
        hard.put("epub", 100L * mb);
        check(AutoImportPolicy.eligible("EPUB", 90L * mb, 200L * mb, hard), "case-insensitive format");
        check(!AutoImportPolicy.eligible("epub", 101L * mb, 200L * mb, hard), "format hard limit wins");
        check(!AutoImportPolicy.eligible("epub", 150L * mb, 100L * mb, hard), "user limit wins");
        check(!AutoImportPolicy.eligible("txt", 0L, 200L * mb, hard), "unknown size skipped");
        check(!AutoImportPolicy.eligible("azw4", 10L, 200L * mb, hard), "unsupported format skipped");
    }

    private static void selection() {
        Map<String, Long> hard = Collections.emptyMap();
        long max = 200L * 1024L * 1024L;
        AutoImportPolicy.Candidate a = new AutoImportPolicy.Candidate("uri-b", "b.epub", "sub/b.epub", "epub", 100L);
        AutoImportPolicy.Candidate b = new AutoImportPolicy.Candidate("uri-a", "a.txt", "a.txt", "txt", 50L);
        AutoImportPolicy.Candidate dup = new AutoImportPolicy.Candidate("uri-a", "a.txt", "a.txt", "txt", 50L);
        AutoImportPolicy.Candidate old = new AutoImportPolicy.Candidate("uri-old", "old.pdf", "old.pdf", "pdf", 10L);
        AutoImportPolicy.Candidate bad = new AutoImportPolicy.Candidate("uri-bad", "x.mobi", "x.mobi", "mobi", -1L);

        Set<String> existing = new HashSet<String>(Arrays.asList("uri-old"));
        List<AutoImportPolicy.Candidate> picked = AutoImportPolicy.selectNew(
                Arrays.asList(a, b, dup, old, bad), existing, max, hard);
        check(picked.size() == 2, "dedup + imported + invalid filtered");
        check(picked.get(0).assetId.equals("uri-a") && picked.get(1).assetId.equals("uri-b"),
                "stable path order");
        check(AutoImportPolicy.selectNew(null, existing, max, hard).isEmpty(), "null input empty");
        check(AutoImportPolicy.selectNew(Arrays.asList(a), null, max, hard).size() == 1,
                "null existing means nothing imported");
    }
}
