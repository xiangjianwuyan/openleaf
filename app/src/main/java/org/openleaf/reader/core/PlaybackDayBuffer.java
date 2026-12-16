package org.openleaf.reader.core;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Buffers active playback only; a failed write leaves the exact same batch available for retry. */
public final class PlaybackDayBuffer {
    private final Map<LocalDate, Long> pending = new LinkedHashMap<>();
    private Batch inFlight;
    private long totalMs;

    public static final class Batch {
        public final UUID id = UUID.randomUUID();
        public final Map<LocalDate, Long> seconds;
        private final Map<LocalDate, Long> consumed;
        private final long millis;

        private Batch(Map<LocalDate, Long> seconds, Map<LocalDate, Long> consumed, long millis) {
            this.seconds = Collections.unmodifiableMap(seconds);
            this.consumed = consumed;
            this.millis = millis;
        }
    }

    public void add(ReadingTimeWindow window, long endElapsedMs) {
        window.millisByDay(endElapsedMs).forEach((day, millis) -> {
            pending.merge(day, millis, Long::sum);
            totalMs += millis;
        });
    }

    public long pendingMillis() { return totalMs; }

    public Batch next(long minSeconds, long maxSeconds) {
        if (minSeconds < 1 || maxSeconds < minSeconds || maxSeconds > Long.MAX_VALUE / 1000L)
            throw new IllegalArgumentException("无效的音频统计上下限");
        if (inFlight != null) return inFlight;
        long budget = Math.min(totalMs / 1000L, maxSeconds) * 1000L;
        if (budget < minSeconds * 1000L) return null;
        Map<LocalDate, Long> seconds = new LinkedHashMap<>(), consumed = new LinkedHashMap<>();
        long used = 0L;
        for (var part : pending.entrySet()) {
            long take = Math.min(part.getValue(), budget - used);
            long whole = (used + take) / 1000L - used / 1000L;
            if (whole > 0L) seconds.put(part.getKey(), whole);
            consumed.put(part.getKey(), take);
            used += take;
            if (used == budget) break;
        }
        return inFlight = new Batch(seconds, consumed, used);
    }

    public void complete(Batch batch) {
        if (batch == null || batch != inFlight) throw new IllegalArgumentException("音频统计批次不匹配");
        batch.consumed.forEach((day, used) -> pending.compute(day, (key, value) -> value.equals(used) ? null : value - used));
        totalMs -= batch.millis;
        inFlight = null;
    }
}
