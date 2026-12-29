import org.openleaf.reader.core.GaplessQueuePolicy;
import org.openleaf.reader.core.GaplessQueuePolicy.RepeatMode;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Pure-JVM regression suite for v0.73.0 GaplessQueuePolicy. */
public final class GaplessQueuePolicyTest {
    private static int checks = 0;

    private static void eq(Object expected, Object actual, String msg) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    public static void main(String[] args) {
        // clampIndex
        eq(-1, GaplessQueuePolicy.clampIndex(0, 0), "empty queue clamp");
        eq(-1, GaplessQueuePolicy.clampIndex(2, -3), "negative size clamp");
        eq(0, GaplessQueuePolicy.clampIndex(-5, 3), "negative index clamp");
        eq(2, GaplessQueuePolicy.clampIndex(9, 3), "overflow index clamp");
        eq(1, GaplessQueuePolicy.clampIndex(1, 3), "in-range index");

        // parseRepeatMode / nextRepeatMode
        eq(RepeatMode.NONE, GaplessQueuePolicy.parseRepeatMode(null), "parse null");
        eq(RepeatMode.NONE, GaplessQueuePolicy.parseRepeatMode(""), "parse empty");
        eq(RepeatMode.NONE, GaplessQueuePolicy.parseRepeatMode("INVALID"), "parse invalid");
        eq(RepeatMode.ONE, GaplessQueuePolicy.parseRepeatMode(" ONE "), "parse ONE");
        eq(RepeatMode.ALL, GaplessQueuePolicy.parseRepeatMode("ALL"), "parse ALL");
        eq(RepeatMode.ONE, GaplessQueuePolicy.nextRepeatMode(null), "next from null");
        eq(RepeatMode.ONE, GaplessQueuePolicy.nextRepeatMode(RepeatMode.NONE), "NONE -> ONE");
        eq(RepeatMode.ALL, GaplessQueuePolicy.nextRepeatMode(RepeatMode.ONE), "ONE -> ALL");
        eq(RepeatMode.NONE, GaplessQueuePolicy.nextRepeatMode(RepeatMode.ALL), "ALL -> NONE");

        // nextIndex autoAdvance vs manual
        eq(-1, GaplessQueuePolicy.nextIndex(0, 0, RepeatMode.ALL, true), "empty auto");
        eq(-1, GaplessQueuePolicy.nextIndex(0, 0, RepeatMode.ALL, false), "empty manual");
        eq(1, GaplessQueuePolicy.nextIndex(1, 3, RepeatMode.ONE, true), "ONE auto stays");
        eq(2, GaplessQueuePolicy.nextIndex(1, 3, RepeatMode.ONE, false), "ONE manual advances");
        eq(-1, GaplessQueuePolicy.nextIndex(2, 3, RepeatMode.NONE, true), "NONE auto stops at end");
        eq(0, GaplessQueuePolicy.nextIndex(2, 3, RepeatMode.NONE, false), "NONE manual wraps");
        eq(0, GaplessQueuePolicy.nextIndex(2, 3, RepeatMode.ALL, true), "ALL auto wraps");
        eq(2, GaplessQueuePolicy.nextIndex(1, 3, RepeatMode.NONE, true), "NONE auto middle");

        // prevIndex
        eq(-1, GaplessQueuePolicy.prevIndex(0, 0), "prev empty");
        eq(2, GaplessQueuePolicy.prevIndex(0, 3), "prev wraps to last");
        eq(0, GaplessQueuePolicy.prevIndex(1, 3), "prev middle");

        // shouldRebuildPlaylist
        List<String> a = Arrays.asList("file:///a.mp3", "file:///b.mp3");
        List<String> aCopy = Arrays.asList("file:///a.mp3", "file:///b.mp3");
        List<String> b = Arrays.asList("file:///a.mp3", "file:///c.mp3");
        List<String> shorter = Collections.singletonList("file:///a.mp3");
        check(!GaplessQueuePolicy.shouldRebuildPlaylist(a, a), "same ref no rebuild");
        check(!GaplessQueuePolicy.shouldRebuildPlaylist(a, aCopy), "equal contents no rebuild");
        check(GaplessQueuePolicy.shouldRebuildPlaylist(a, b), "different uri rebuilds");
        check(GaplessQueuePolicy.shouldRebuildPlaylist(a, shorter), "different size rebuilds");
        check(GaplessQueuePolicy.shouldRebuildPlaylist(null, a), "null vs non-null rebuilds");
        check(!GaplessQueuePolicy.shouldRebuildPlaylist(null, null), "null vs null no rebuild");

        System.out.println("PASS GaplessQueuePolicyTest (" + checks + " checks)");
    }
}
