package org.openleaf.reader;

import org.junit.Test;
import org.openleaf.reader.core.PlaybackDayBuffer;
import org.openleaf.reader.core.ReadingTimeWindow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import static org.junit.Assert.*;

public class PlaybackDayBufferTest {
    private static final LocalDate FIRST = LocalDate.of(2026, 1, 1), SECOND = FIRST.plusDays(1);

    @Test public void pausedGapIsNotCountedAndRetryDoesNotChangePayload() {
        var buffer = new PlaybackDayBuffer();
        add(buffer, "2026-01-01T23:59:58Z", 1200);
        assertNull(buffer.next(3, 300));
        add(buffer, "2026-01-02T06:00:00Z", 1999);
        var first = buffer.next(3, 300);
        assertEquals(Map.of(FIRST, 1L, SECOND, 2L), first.seconds);
        add(buffer, "2026-01-02T07:00:00Z", 3000);
        assertSame(first, buffer.next(3, 300));
        buffer.complete(first);
        assertEquals(3199L, buffer.pendingMillis());
        var next = buffer.next(3, 300);
        assertNotEquals(first.id, next.id);
        assertEquals(Map.of(SECOND, 3L), next.seconds);
        buffer.complete(next);
        assertEquals(199L, buffer.pendingMillis());
    }

    @Test public void cappedBatchesConserveWholeSeconds() {
        var buffer = new PlaybackDayBuffer();
        add(buffer, "2026-01-01T23:59:59Z", 361234);
        var first = buffer.next(3, 300);
        assertEquals(Map.of(FIRST, 1L, SECOND, 299L), first.seconds);
        buffer.complete(first);
        var next = buffer.next(3, 300);
        assertEquals(Map.of(SECOND, 61L), next.seconds);
        buffer.complete(next);
        assertEquals(234L, buffer.pendingMillis());
    }

    private static void add(PlaybackDayBuffer buffer, String start, long millis) {
        buffer.add(new ReadingTimeWindow(0L, Instant.parse(start).toEpochMilli(), ZoneOffset.UTC), millis);
    }
}
