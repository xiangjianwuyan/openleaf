package org.openleaf.reader;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.Test;
import org.openleaf.reader.core.ReadingTimeWindow;
import static org.junit.Assert.*;

public final class ReadingTimeWindowTest {
    private static ReadingTimeWindow at(String instant, String zone) {
        return new ReadingTimeWindow(1000, Instant.parse(instant).toEpochMilli(), ZoneId.of(zone));
    }

    private static LocalDate day(String value) { return LocalDate.parse(value); }

    @Test public void midnightConservesSecondsWithFractionalBoundary() {
        var window = at("2026-12-05T15:59:58.500Z", "Asia/Shanghai");
        assertEquals(Map.of(day("2026-12-05"), 1L, day("2026-12-06"), 3L),
                window.secondsByDay(5100, 3, 300));
        assertEquals(Map.of(day("2026-12-05"), 1L), window.secondsByDay(2500, 1, 300));
    }

    @Test public void wallClockAndZoneChangesOnlyAffectNewWindows() {
        var current = at("2026-12-05T15:59:58Z", "Asia/Shanghai");
        var expected = Map.of(day("2026-12-05"), 2L, day("2026-12-06"), 3L);
        assertEquals(expected, current.secondsByDay(6000, 3, 300));
        var afterForwardChange = at("2026-12-10T00:10:00Z", "America/Los_Angeles");
        var afterBackwardChange = at("2026-12-01T00:10:00Z", "America/Los_Angeles");
        assertEquals(Map.of(day("2026-12-09"), 5L), afterForwardChange.secondsByDay(6000, 3, 300));
        assertEquals(Map.of(day("2026-11-30"), 5L), afterBackwardChange.secondsByDay(6000, 3, 300));
        assertEquals(expected, current.secondsByDay(6000, 3, 300));
    }

    @Test public void daylightSavingUsesElapsedTimeAcrossGapAndFold() {
        assertEquals(Map.of(day("2026-03-08"), 5L),
                at("2026-03-08T06:59:58Z", "America/New_York").secondsByDay(6000, 3, 300));
        assertEquals(Map.of(day("2026-11-01"), 5L),
                at("2026-11-01T05:59:58Z", "America/New_York").secondsByDay(6000, 3, 300));
    }

    @Test public void offsetChangeCanSkipACalendarDate() {
        assertEquals(Map.of(day("2011-12-29"), 2L, day("2011-12-31"), 3L),
                at("2011-12-30T09:59:58Z", "Pacific/Apia").secondsByDay(6000, 3, 300));
    }

    @Test public void minimumAndCapApplyToWholeWindow() {
        var window = at("2026-12-05T15:59:58Z", "Asia/Shanghai");
        assertTrue(window.secondsByDay(-1, 3, 300).isEmpty());
        assertTrue(window.secondsByDay(1000, 3, 300).isEmpty());
        assertTrue(window.secondsByDay(3999, 3, 300).isEmpty());
        assertEquals(Map.of(day("2026-12-05"), 2L, day("2026-12-06"), 1L), window.secondsByDay(4000, 3, 300));
        assertEquals(Map.of(day("2026-12-05"), 2L, day("2026-12-06"), 298L),
                window.secondsByDay(Long.MAX_VALUE, 3, 300));
        assertThrows(IllegalArgumentException.class, () -> window.secondsByDay(4000, 0, 300));
        assertThrows(IllegalArgumentException.class, () -> window.secondsByDay(4000, 4, 3));
    }
}
