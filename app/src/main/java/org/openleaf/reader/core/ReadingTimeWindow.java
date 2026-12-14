package org.openleaf.reader.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Calendar attribution for one bounded, contiguous interval of actual activity. */
public final class ReadingTimeWindow {
    private final long startElapsedMs;
    private final Instant startWall;
    private final ZoneId startZone;

    public ReadingTimeWindow(long startElapsedMs, long startWallMs, ZoneId startZone) {
        if (startElapsedMs < 0) throw new IllegalArgumentException("单调起始时间不能为负");
        this.startElapsedMs = startElapsedMs;
        this.startWall = Instant.ofEpochMilli(startWallMs);
        this.startZone = Objects.requireNonNull(startZone);
    }

    /**
     * Wall clock and user time zone are sampled at activation only. Project monotonic duration
     * along that timeline; a later clock or zone change affects subsequent windows, not this one.
     * Apply the minimum to the entire window, then cap the earliest portion. Cumulative flooring
     * avoids losing a second per date boundary; fractional carry is credited to the later piece.
     * The caller closes the window at inactivity and must not join samples across process restarts.
     */
    public Map<LocalDate, Long> secondsByDay(long endElapsedMs, int minSeconds, int maxSeconds) {
        if (minSeconds < 1 || maxSeconds < minSeconds) throw new IllegalArgumentException("无效的计时上下限");
        if (endElapsedMs <= startElapsedMs) return Collections.emptyMap();
        long durationMs = Math.min(endElapsedMs - startElapsedMs, maxSeconds * 1000L);
        if (durationMs < minSeconds * 1000L) return Collections.emptyMap();
        return byDay(durationMs, false);
    }

    /** Keeps sub-second contributions for playback that resumes after buffering or pause. */
    public Map<LocalDate, Long> millisByDay(long endElapsedMs) {
        if (endElapsedMs <= startElapsedMs) return Collections.emptyMap();
        return byDay(endElapsedMs - startElapsedMs, true);
    }

    private Map<LocalDate, Long> byDay(long durationMs, boolean milliseconds) {
        Map<LocalDate, Long> result = new LinkedHashMap<>();
        long usedMs = 0;
        while (usedMs < durationMs) {
            Instant cursor = startWall.plusMillis(usedMs);
            var local = cursor.atZone(startZone);
            LocalDate date = local.toLocalDate();
            Instant boundary = date.plusDays(1).atStartOfDay().toInstant(local.getOffset());
            // Project with the current offset only until the next transition. This also handles
            // a rollback across midnight, where the next date's earliest midnight is already past.
            ZoneOffsetTransition transition = startZone.getRules().nextTransition(cursor);
            if (transition != null && transition.getInstant().isBefore(boundary)) boundary = transition.getInstant();
            long sliceMs = Math.min(durationMs - usedMs, java.time.Duration.between(cursor, boundary).toMillis());
            if (sliceMs <= 0) throw new IllegalStateException("日期边界未向前推进");
            long amount = milliseconds ? sliceMs : (usedMs + sliceMs) / 1000 - usedMs / 1000;
            if (amount > 0) result.merge(date, amount, Long::sum);
            usedMs += sliceMs;
        }
        return Collections.unmodifiableMap(result);
    }
}
