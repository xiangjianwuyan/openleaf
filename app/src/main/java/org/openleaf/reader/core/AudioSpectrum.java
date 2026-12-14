package org.openleaf.reader.core;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Bounded spectrum handoff for one audio producer and a UI consumer.
 * The producer owns its staging array; only beginBlock/publish take the short
 * mailbox lock. Lifecycle changes invalidate pending blocks with an epoch.
 * The consumer copies a complete window under that lock, then owns its analyzer
 * exclusively. Neither FFT nor the PCM loop holds the mailbox lock.
 */
public final class AudioSpectrum {
    public static final long MAX_AGE_NANOS = 250_000_000L;

    private final Object mailbox = new Object();
    private final Object consumer = new Object();
    private final int fftSize, bandCount;
    private final LongSupplier clock;
    private final float[] ring, window;
    // All fields below except the consumer-only analyzer fields use mailbox.
    private float[] snapshot;
    private boolean enabled, active, hasSamples, hasSnapshot;
    private int sampleRate, writePos;
    private long generation = 1, sequence, lastSampleNanos, snapshotNanos, sampledFrames;
    // Only refresh accesses these fields, serialized by consumer.
    private AudioDsp.SpectrumAnalyzer analyzer;
    private long analyzerGeneration, analyzedSequence;

    public AudioSpectrum(int fftSize, int bandCount, int sampleRate) {
        this(fftSize, bandCount, sampleRate, System::nanoTime);
    }

    /** Injectable monotonic clock for deterministic expiry tests. */
    public AudioSpectrum(int fftSize, int bandCount, int sampleRate, LongSupplier clock) {
        if (fftSize < 64 || (fftSize & (fftSize - 1)) != 0 || bandCount <= 0)
            throw new IllegalArgumentException("power-of-two fftSize >= 64 and positive bandCount required");
        this.fftSize = fftSize;
        this.bandCount = bandCount;
        this.clock = Objects.requireNonNull(clock);
        this.sampleRate = validSampleRate(sampleRate);
        ring = new float[fftSize];
        window = new float[fftSize];
        snapshot = new float[bandCount];
    }

    public void setEnabled(boolean enabled) {
        synchronized (mailbox) {
            if (this.enabled == enabled) return;
            this.enabled = enabled;
            clearLocked();
        }
    }

    /** Active means visible and playing; defaults to false and is idempotent. */
    public void setActive(boolean active) {
        synchronized (mailbox) {
            if (this.active == active) return;
            this.active = active;
            clearLocked();
        }
    }

    /** Invalidates ring, smoothing epoch, snapshot and all in-flight blocks. */
    public void clear() {
        synchronized (mailbox) { clearLocked(); }
    }

    public void configure(int sampleRate) {
        synchronized (mailbox) {
            this.sampleRate = validSampleRate(sampleRate);
            clearLocked();
        }
    }

    /** Audio thread, once per PCM block. Zero means skip all sampling. */
    public long beginBlock() {
        synchronized (mailbox) {
            if (!enabled || !active) return 0;
            expireLocked(clock.getAsLong());
            return generation;
        }
    }

    /**
     * Audio thread, after processing a block. staging[i % fftSize] contains
     * frame i's first-channel output; at most the newest fftSize samples are
     * copied. Caller retains the preallocated staging array. Reset may reject
     * the entire block. sampledFrames counts accepted staged frames over this
     * helper's lifetime, including frames overwritten in an oversized block.
     */
    public void publish(long token, float[] staging, int frames) {
        if (token == 0 || frames <= 0) return;
        if (staging.length != fftSize) throw new IllegalArgumentException("staging size must equal fftSize");
        synchronized (mailbox) {
            if (!enabled || !active || token != generation) return;
            int count = Math.min(frames, fftSize);
            int start = frames > fftSize ? frames % fftSize : 0;
            // Bounded by fftSize even for unusually large PCM input buffers.
            for (int i = 0; i < count; i++) {
                ring[writePos] = staging[(start + i) & (fftSize - 1)];
                writePos = (writePos + 1) & (fftSize - 1);
            }
            lastSampleNanos = clock.getAsLong();
            hasSamples = true;
            sequence++;
            sampledFrames += frames;
        }
    }

    /** UI thread. One analysis per new publication; no FFT on the producer. */
    public void refresh() {
        synchronized (consumer) {
            final long epoch, version, sampleTime, now;
            final int rate;
            synchronized (mailbox) {
                now = clock.getAsLong();
                expireLocked(now);
                if (!enabled || !active || !hasSamples) return;
                epoch = generation;
                version = sequence;
                if (analyzerGeneration == epoch && analyzedSequence == version) return;
                sampleTime = lastSampleNanos;
                rate = sampleRate;
                int tail = fftSize - writePos;
                System.arraycopy(ring, writePos, window, 0, tail);
                System.arraycopy(ring, 0, window, tail, writePos);
            }
            // Reset smoothing lazily on the consumer, never waiting for FFT
            // from an audio lifecycle callback. The epoch already hides it.
            if (analyzerGeneration != epoch) {
                analyzer = new AudioDsp.SpectrumAnalyzer(fftSize, bandCount, rate);
                analyzerGeneration = epoch;
            }
            for (float sample : window) analyzer.push(sample);
            float[] result = analyzer.analyze(now, 30f, 180f);
            analyzedSequence = version;
            synchronized (mailbox) {
                long finished = clock.getAsLong();
                expireLocked(finished);
                if (enabled && active && generation == epoch && !expired(finished, sampleTime)) {
                    snapshot = result;
                    snapshotNanos = sampleTime;
                    hasSnapshot = true;
                }
            }
        }
    }

    /** Defensive UI snapshot. Expiry is measured from PCM, never UI polling. */
    public float[] drain() {
        synchronized (mailbox) {
            long now = clock.getAsLong();
            expireLocked(now);
            if (!enabled || !active || !hasSnapshot || expired(now, snapshotNanos))
                return new float[bandCount];
            return snapshot.clone();
        }
    }

    public long sampledFrames() {
        synchronized (mailbox) { return sampledFrames; }
    }

    private void expireLocked(long now) {
        if (hasSamples && expired(now, lastSampleNanos)) clearLocked();
    }

    private static boolean expired(long now, long then) {
        long age = now - then;
        return age < 0 || age >= MAX_AGE_NANOS;
    }

    private void clearLocked() {
        generation++;
        if (generation == 0) generation++; // zero is the inactive token
        sequence = 0;
        writePos = 0;
        hasSamples = hasSnapshot = false;
        lastSampleNanos = snapshotNanos = 0;
        Arrays.fill(ring, 0f);
        Arrays.fill(snapshot, 0f);
    }

    private static int validSampleRate(int rate) {
        return rate >= 8000 && rate <= 384000 ? rate : 44100;
    }
}
