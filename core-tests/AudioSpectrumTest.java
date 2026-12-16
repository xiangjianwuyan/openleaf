import org.openleaf.reader.core.AudioDsp;
import org.openleaf.reader.core.AudioSpectrum;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Standalone lifecycle/publication tests; no Android or wall-clock sleeps. */
public final class AudioSpectrumTest {
    private static final int FFT = 2048, BANDS = 64, RATE = 44100;
    private static int passed;

    private static final class Clock implements LongSupplier {
        volatile long now = 1_000_000_000L;
        int readsUntilAction;
        Runnable action;
        @Override public long getAsLong() {
            if (readsUntilAction > 0 && --readsUntilAction == 0) {
                Runnable run = action;
                action = null;
                run.run();
            }
            return now;
        }
    }

    public static void main(String[] args) throws Exception {
        gatesAndIdempotency();
        resetRejectsInFlight();
        freshnessAndResume();
        snapshotAgeIsSampleAge();
        ringAndOversizedBlocks();
        configureAndSmoothingReset();
        resetDuringAnalysis();
        expiryDuringAnalysis();
        defensiveCopies();
        concurrentLifecycle();
        System.out.println("PASS: " + passed + " audio spectrum lifecycle checks");
    }

    private static AudioSpectrum create(Clock clock) {
        return new AudioSpectrum(FFT, BANDS, RATE, clock);
    }
    private static AudioSpectrum active(Clock clock) {
        AudioSpectrum s = create(clock);
        s.setEnabled(true);
        s.setActive(true);
        return s;
    }
    private static float[] tone(int frames, int rate) {
        float[] ring = new float[FFT];
        for (int i = 0; i < frames; i++) ring[i % FFT] = (float) (0.8 * Math.sin(2 * Math.PI * 997 * i / rate));
        return ring;
    }
    private static void feed(AudioSpectrum s, float[] ring, int frames) {
        long token = s.beginBlock();
        check(token != 0, "active capture token");
        s.publish(token, ring, frames);
    }
    private static void gatesAndIdempotency() {
        Clock c = new Clock();
        AudioSpectrum s = create(c);
        check(s.beginBlock() == 0, "default inactive and disabled");
        s.setEnabled(true);
        check(s.beginBlock() == 0, "enabled alone does not sample");
        s.setActive(true);
        feed(s, tone(FFT, RATE), FFT);
        s.refresh();
        float[] before = s.drain();
        nonzero(before);
        s.setActive(true);
        s.setEnabled(true);
        equal(before, s.drain(), "idempotent activation retains current snapshot");
        check(s.sampledFrames() == FFT, "accepted frame count");
        s.setActive(false);
        zeros(s.drain());
        check(s.beginBlock() == 0, "hidden/stopped gate");
        s.setActive(true);
        zeros(s.drain());
        s.setEnabled(false);
        check(s.beginBlock() == 0, "state spectrumEnabled gates sampling");
        zeros(s.drain());
        passed++;
    }
    private static void resetRejectsInFlight() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        float[] tone = tone(FFT, RATE);
        for (int mode = 0; mode < 4; mode++) {
            long token = s.beginBlock();
            if (mode == 0) s.clear();
            if (mode == 1) { s.setActive(false); s.setActive(true); }
            if (mode == 2) { s.setEnabled(false); s.setEnabled(true); }
            if (mode == 3) s.configure(48000);
            s.publish(token, tone, FFT);
            s.refresh();
            zeros(s.drain());
        }
        s.publish(0, tone, FFT);
        check(s.sampledFrames() == 0, "reset generations reject pending blocks");
        passed++;
    }
    private static void freshnessAndResume() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        feed(s, tone(FFT, RATE), FFT);
        s.refresh();
        c.now += 249_999_999L;
        nonzero(s.drain());
        c.now++;
        zeros(s.drain());
        s.refresh();
        zeros(s.drain());
        // Fresh silence must not include old waveform or old release smoothing.
        feed(s, new float[FFT], 64);
        s.refresh();
        zeros(s.drain());
        c.now += 16_000_000L;
        feed(s, tone(FFT, RATE), FFT);
        s.refresh();
        nonzero(s.drain());
        // Also expire without a UI drain/refresh before audio resumes.
        c.now += 250_000_000L;
        feed(s, new float[FFT], 64);
        s.refresh();
        zeros(s.drain());
        passed++;
    }
    private static void snapshotAgeIsSampleAge() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        feed(s, tone(FFT, RATE), FFT);
        s.refresh();
        float[] first = s.drain();
        c.now += 100_000_000L;
        s.refresh();
        equal(first, s.drain(), "no new block does not reanalyze old waveform");
        c.now += 100_000_000L;
        feed(s, tone(FFT, RATE), FFT); // New PCM alone must not freshen an old UI snapshot.
        c.now += 50_000_000L;
        zeros(s.drain());
        s.refresh();
        nonzero(s.drain());
        passed++;
    }
    private static void ringAndOversizedBlocks() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        float[] first = tone(731, RATE), second = tone(907, RATE);
        feed(s, first, 731);
        feed(s, second, 907);
        AudioDsp.SpectrumAnalyzer expected = new AudioDsp.SpectrumAnalyzer(FFT, BANDS, RATE);
        for (int i = 0; i < 731; i++) expected.push(first[i]);
        for (int i = 0; i < 907; i++) expected.push(second[i]);
        s.refresh();
        equal(expected.analyze(c.now, 30, 180), s.drain(), "partial block ordering and zero padding");
        s.clear();
        int frames = FFT * 4 + 53;
        float[] oversized = tone(frames, RATE);
        feed(s, oversized, frames);
        expected = new AudioDsp.SpectrumAnalyzer(FFT, BANDS, RATE);
        for (int i = frames - FFT; i < frames; i++) expected.push(oversized[i % FFT]);
        s.refresh();
        equal(expected.analyze(c.now, 30, 180), s.drain(), "oversized block keeps only latest bounded window");
        check(s.sampledFrames() == 731L + 907 + frames, "sample count includes all staged frames");
        passed++;
    }
    private static void configureAndSmoothingReset() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        feed(s, tone(FFT, RATE), FFT);
        s.refresh();
        nonzero(s.drain());
        s.configure(48000);
        zeros(s.drain());
        float[] fresh = tone(FFT, 48000);
        feed(s, fresh, FFT);
        s.refresh();
        AudioDsp.SpectrumAnalyzer expected = new AudioDsp.SpectrumAnalyzer(FFT, BANDS, 48000);
        for (float value : fresh) expected.push(value);
        equal(expected.analyze(c.now, 30, 180), s.drain(), "new sample rate and fresh smoothing");
        s.clear();
        feed(s, new float[FFT], FFT);
        s.refresh();
        zeros(s.drain());
        passed++;
    }
    private static void resetDuringAnalysis() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        feed(s, tone(FFT, RATE), FFT);
        c.readsUntilAction = 2; // refresh capture clock, then post-FFT commit clock
        c.action = s::clear;
        s.refresh();
        zeros(s.drain());
        check(c.action == null, "reset executed at post-analysis publication");
        feed(s, new float[FFT], FFT);
        s.refresh();
        zeros(s.drain());
        passed++;
    }
    private static void expiryDuringAnalysis() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        feed(s, tone(FFT, RATE), FFT);
        c.readsUntilAction = 2;
        c.action = () -> c.now += AudioSpectrum.MAX_AGE_NANOS;
        s.refresh();
        zeros(s.drain());
        check(c.action == null, "sample expired while FFT was in flight");
        feed(s, new float[FFT], 64);
        s.refresh();
        zeros(s.drain());
        passed++;
    }
    private static void defensiveCopies() {
        Clock c = new Clock();
        AudioSpectrum s = active(c);
        float[] samples = tone(FFT, RATE);
        feed(s, samples, FFT);
        Arrays.fill(samples, 0f);
        s.refresh();
        nonzero(s.drain());
        float[] first = s.drain();
        Arrays.fill(first, Float.NaN);
        for (float v : s.drain()) check(Float.isFinite(v) && v >= 0 && v <= 1, "snapshot copy bounds");
        passed++;
    }
    private static void concurrentLifecycle() throws Exception {
        AudioSpectrum s = new AudioSpectrum(FFT, BANDS, RATE);
        s.setEnabled(true);
        s.setActive(true);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread audio = new Thread(() -> {
            try {
                float[] staging = tone(FFT, RATE);
                for (int i = 0; i < 10000; i++) {
                    long token = s.beginBlock();
                    if (token != 0) s.publish(token, staging, FFT);
                }
            } catch (Throwable t) { failure.set(t); }
        }, "spectrum-test-audio");
        audio.start();
        for (int i = 0; i < 1000; i++) {
            s.refresh();
            for (float v : s.drain()) check(Float.isFinite(v) && v >= 0 && v <= 1, "concurrent snapshot bounds");
            s.setActive(false);
            zeros(s.drain());
            s.setActive(true);
            if (i % 7 == 0) s.configure(i % 2 == 0 ? RATE : 48000);
        }
        audio.join(10000);
        check(!audio.isAlive(), "audio producer completes without FFT lock deadlock");
        if (failure.get() != null) throw new AssertionError("producer failed", failure.get());
        s.setActive(false);
        s.refresh();
        zeros(s.drain());
        passed++;
    }
    private static void nonzero(float[] values) {
        check(values.length == BANDS, "64 bands");
        for (float v : values) if (v > 0) return;
        throw new AssertionError("expected fresh nonzero spectrum");
    }
    private static void zeros(float[] values) {
        check(values.length == BANDS, "64 zero bands");
        for (float v : values) check(Float.floatToIntBits(v) == 0, "exact positive zero after reset/expiry");
    }
    private static void equal(float[] expected, float[] actual, String message) {
        check(Arrays.equals(expected, actual), message);
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
