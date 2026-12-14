package org.openleaf.reader;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import org.openleaf.reader.core.AudioDsp;
import org.openleaf.reader.core.AudioEq;
import org.openleaf.reader.core.AudioSpectrum;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 阶段 2-A：挂在 DefaultAudioSink 上的音频处理器（5 段 EQ + softClip 限幅 + 频谱旁路采样）。
 *
 * <p>只处理 16-bit PCM 与 float PCM；其他编码通过 {@link #onConfigure} 返回 NOT_SET 让
 * Media3 硬旁路。EQ 状态由 {@link #setState} 原子换入并标脏，下次 {@link #queueInput} 时
 * 按当前采样率重建滤波器组（每声道独立的 5 段 Biquad，避免声道间状态串扰）。
 * 频谱旁路采样来自输出端第 0 声道，不改变输出缓冲；仅在 UI 生命周期与频谱开关均启用时采样。
 * UI 线程用 {@link #refreshSpectrum} 分析安全复制的快照，音频线程复用固定大小的采样缓冲。</p>
 */
@UnstableApi
final class AudioProcessorChain extends BaseAudioProcessor {
    private static final int BAND_COUNT = 64;
    private static final int FFT_SIZE = 2048;

    private static final class State {
        final boolean eqEnabled, clipEnabled, spectrumEnabled, loudnessEnabled;
        final float[] gains;
        final float preampLinear;
        final float stereoWidth;
        final float reverbWet;
        State(boolean eq, boolean clip, boolean spectrum, float[] gains,
              float preampDb, float stereoWidth, boolean loudness, float reverbWet) {
            this.eqEnabled = eq; this.clipEnabled = clip; this.spectrumEnabled = spectrum;
            this.loudnessEnabled = loudness;
            this.gains = AudioEq.clampGains(gains);
            this.preampLinear = AudioEq.preampLinear(preampDb);
            this.stereoWidth = AudioEq.clampStereoWidth(stereoWidth);
            this.reverbWet = AudioDsp.SimpleReverb.clampWet(reverbWet);
        }
    }

    private final Object lock = new Object();
    private volatile State state = new State(false, false, false, new float[AudioEq.BANDS.length], 0f, 1f, false, 0f);
    /** v0.73.0 ReplayGain 线性增益（1.0f 表示直通）；独立 volatile 字段避免 Gapless 切歌时重建 Biquad 滤波器。 */
    private volatile float replayGainLinear = 1f;
    private volatile boolean dirty = true;
    /** 只读旁路事实：最近一次 onConfigure 是否识别为 PCM；未配置时按 PCM 处理。 */
    private volatile boolean lastFormatPcm = true;
    private final AudioSpectrum spectrum = new AudioSpectrum(FFT_SIZE, BAND_COUNT, 44100);
    /** Audio-thread-only staging; lifecycle callbacks never touch this array. */
    private final float[] spectrumInput = new float[FFT_SIZE];

    // 以下字段只在音频线程访问
    private volatile int sampleRate = 44100, channelCount = 1, encoding = C.ENCODING_PCM_16BIT;
    /** [声道][频段的 Biquad]。 */
    private AudioEq.Biquad[][] filtersByChannel;
    private AudioDsp.LoudnessNormalizer normalizer;
    private AudioDsp.SimpleReverb reverb;
    /** Written by the audio thread, read by UI/device QA. */
    private volatile long frameCounter;

    /** 原子换入状态（兼容旧 4 参调用）。 */
    void setState(boolean eqEnabled, boolean clipEnabled, boolean spectrumEnabled, float[] gainsDb) {
        setState(eqEnabled, clipEnabled, spectrumEnabled, gainsDb, 0f, 1f, false, 0f);
    }

    /** 兼容 6 参调用。 */
    void setState(boolean eqEnabled, boolean clipEnabled, boolean spectrumEnabled,
                  float[] gainsDb, float preampDb, float stereoWidth) {
        setState(eqEnabled, clipEnabled, spectrumEnabled, gainsDb, preampDb, stereoWidth, false, 0f);
    }

    /** 0.68.0 原子换入完整 DSP 管线状态：响度归一化 → 前级增益 → 5 段 EQ → 声场宽度 → 空间混响 → 峰值限幅。 */
    void setState(boolean eqEnabled, boolean clipEnabled, boolean spectrumEnabled,
                  float[] gainsDb, float preampDb, float stereoWidth,
                  boolean loudnessEnabled, float reverbWet) {
        synchronized (lock) {
            state = new State(eqEnabled, clipEnabled, spectrumEnabled, gainsDb,
                    preampDb, stereoWidth, loudnessEnabled, reverbWet);
            spectrum.setEnabled(spectrumEnabled);
            dirty = true;
        }
    }

    /** v0.73.0 原子更新 ReplayGain 线性倍率（安全钳制到 [0.0625, 8.0]，不标脏 Biquad）。 */
    void setReplayGainLinear(float linear) {
        if (!Float.isFinite(linear) || linear <= 0f) {
            replayGainLinear = 1f;
            return;
        }
        replayGainLinear = Math.max(0.0625f, Math.min(8f, linear));
    }

    public float replayGainLinear() { return replayGainLinear; }

    /** UI lifecycle gate: active only while the enabled panel is visible and playing. */
    void setSpectrumActive(boolean active) { spectrum.setActive(active); }

    /** Seek/track/lifecycle reset; pending audio and analysis cannot republish old data. */
    void clearSpectrum() { spectrum.clear(); }

    /** UI snapshot copy, 0..1; inactive, reset or >=250ms old returns exact zeros. */
    float[] drainSpectrum() { return spectrum.drain(); }

    /** Lifetime frames accepted by spectrum publication (independent of processedFrames). */
    long sampledSpectrumFrames() { return spectrum.sampledFrames(); }

    /** 已处理的帧数（QA 验证处理器真在链上）。 */
    long processedFrames() { return frameCounter; }

    /** 只读：最近一次 onConfigure 是否识别为 PCM（音效面板文案用，不改变任何音频处理）。 */
    public boolean lastFormatPcm() { return lastFormatPcm; }

    /** 只读：当前 PCM 采样率（Hz）。 */
    public int currentSampleRate() { return sampleRate; }

    /** 只读：当前声道数。 */
    public int currentChannelCount() { return channelCount; }

    /** 只读：当前 DSP 管道是否处于生效状态。 */
    public boolean isDspActive() { return isActive(); }

    @Override protected AudioFormat onConfigure(AudioFormat input) throws UnhandledAudioFormatException {
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT) {
            this.lastFormatPcm = false;
            clearSpectrum();
            return AudioFormat.NOT_SET; // 非 PCM 硬旁路
        }
        this.lastFormatPcm = true;
        this.encoding = input.encoding;
        this.channelCount = Math.max(1, input.channelCount);
        this.sampleRate = input.sampleRate > 0 && input.sampleRate <= 384000 ? input.sampleRate : 44100;
        spectrum.configure(sampleRate);
        this.normalizer = new AudioDsp.LoudnessNormalizer(sampleRate);
        this.reverb = new AudioDsp.SimpleReverb(sampleRate);
        synchronized (lock) { dirty = true; }
        return input; // 同格式：只做增益/限幅，不重采样、不换声道
    }

    @Override public boolean isActive() {
        State s = state;
        // 频谱/响度归一化/混响/声场/前级任一启用时均激活音频处理链
        return super.isActive()
                || s.eqEnabled
                || s.clipEnabled
                || s.spectrumEnabled
                || s.loudnessEnabled
                || s.reverbWet > 1e-4f
                || Math.abs(s.preampLinear - 1f) > 1e-5f
                || Math.abs(replayGainLinear - 1f) > 1e-5f
                || Math.abs(s.stereoWidth - 1f) > 1e-4f;
    }

    private void ensureFilters() {
        if (!dirty && filtersByChannel != null) return;
        State s = state;
        AudioEq.Coeff[] bands = AudioEq.coefficients(sampleRate, s.gains);
        AudioEq.Biquad[][] built = new AudioEq.Biquad[channelCount][bands.length];
        for (int ch = 0; ch < channelCount; ch++)
            for (int b = 0; b < bands.length; b++) built[ch][b] = new AudioEq.Biquad(bands[b]);
        filtersByChannel = built;
        dirty = false;
    }

    @Override public void queueInput(ByteBuffer input) {
        if (!input.hasRemaining()) return;
        // Media3 PCM 一律小端；显式设定避免上游 ByteBuffer 默认 BIG_ENDIAN 导致样本读反
        input.order(ByteOrder.LITTLE_ENDIAN);
        ensureFilters();
        if (encoding == C.ENCODING_PCM_FLOAT) processFloat(input);
        else processPcm16(input);
        // QA 可观测：每约 1 秒一条，证明确有音频帧流经本处理器（非被 offload 绕过）
        if (frameCounter - lastLoggedFrames >= sampleRate) {
            lastLoggedFrames = frameCounter;
            android.util.Log.d("OL-AudioChain", "frames=" + frameCounter + " active=" + isActive());
        }
    }
    private long lastLoggedFrames;

    private void processPcm16(ByteBuffer input) {
        int bytesPerFrame = 2 * channelCount;
        int frames = input.remaining() / bytesPerFrame;
        if (frames <= 0) { input.position(input.limit()); return; }
        ByteBuffer out = replaceOutputBuffer(frames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN);
        State s = state;
        boolean eq = s.eqEnabled, clip = s.clipEnabled, loud = s.loudnessEnabled && normalizer != null;
        float preamp = s.preampLinear * replayGainLinear, width = s.stereoWidth, reverbWet = s.reverbWet;
        boolean applyStereoChain = channelCount == 2
                && (Math.abs(width - 1f) > 1e-4f || (reverbWet > 1e-4f && reverb != null));
        AudioEq.Biquad[][] fs = filtersByChannel;
        AudioDsp.LoudnessNormalizer norm = normalizer;
        AudioDsp.SimpleReverb rev = reverb;
        long spectrumToken = s.spectrumEnabled && lastFormatPcm ? spectrum.beginBlock() : 0;
        for (int i = 0; i < frames; i++) {
            if (channelCount == 2 && (applyStereoChain || loud)) {
                float rawL = input.getShort() / 32768f;
                float rawR = input.getShort() / 32768f;
                float normGain = loud ? norm.updateFrameGain(0.5f * (rawL * rawL + rawR * rawR)) : 1f;
                float l = applyEqAndPreamp(rawL * normGain, preamp, eq, fs, 0);
                float r = applyEqAndPreamp(rawR * normGain, preamp, eq, fs, 1);
                if (Math.abs(width - 1f) > 1e-4f) {
                    float mid = 0.5f * (l + r);
                    float side = 0.5f * (l - r) * width;
                    l = mid + side;
                    r = mid - side;
                }
                if (reverbWet > 1e-4f && rev != null) {
                    l = rev.processLeft(l, reverbWet);
                    r = rev.processRight(r, reverbWet);
                }
                float outL = finalizeSample(l, clip);
                float outR = finalizeSample(r, clip);
                out.putShort(toPcm16(outL));
                out.putShort(toPcm16(outR));
                if (spectrumToken != 0) spectrumInput[i & (FFT_SIZE - 1)] = outL;
            } else {
                float mono = 0f;
                for (int ch = 0; ch < channelCount; ch++) {
                    float raw = input.getShort() / 32768f;
                    float g = (loud && ch == 0) ? norm.updateFrameGain(raw * raw) : (loud ? norm.currentGain() : 1f);
                    float sample = applyEqAndPreamp(raw * g, preamp, eq, fs, ch);
                    if (reverbWet > 1e-4f && rev != null && ch == 0) sample = rev.processLeft(sample, reverbWet);
                    sample = finalizeSample(sample, clip);
                    if (ch == 0) mono = sample;
                    out.putShort(toPcm16(sample));
                }
                if (spectrumToken != 0) spectrumInput[i & (FFT_SIZE - 1)] = mono;
            }
        }
        if (spectrumToken != 0) spectrum.publish(spectrumToken, spectrumInput, frames);
        frameCounter += frames;
        input.position(input.limit());
        out.flip();
    }

    private void processFloat(ByteBuffer input) {
        int bytesPerFrame = 4 * channelCount;
        int frames = input.remaining() / bytesPerFrame;
        if (frames <= 0) { input.position(input.limit()); return; }
        ByteBuffer out = replaceOutputBuffer(frames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN);
        State s = state;
        boolean eq = s.eqEnabled, clip = s.clipEnabled, loud = s.loudnessEnabled && normalizer != null;
        float preamp = s.preampLinear * replayGainLinear, width = s.stereoWidth, reverbWet = s.reverbWet;
        boolean applyStereoChain = channelCount == 2
                && (Math.abs(width - 1f) > 1e-4f || (reverbWet > 1e-4f && reverb != null));
        AudioEq.Biquad[][] fs = filtersByChannel;
        AudioDsp.LoudnessNormalizer norm = normalizer;
        AudioDsp.SimpleReverb rev = reverb;
        long spectrumToken = s.spectrumEnabled && lastFormatPcm ? spectrum.beginBlock() : 0;
        for (int i = 0; i < frames; i++) {
            if (channelCount == 2 && (applyStereoChain || loud)) {
                float rawL = input.getFloat();
                float rawR = input.getFloat();
                float normGain = loud ? norm.updateFrameGain(0.5f * (rawL * rawL + rawR * rawR)) : 1f;
                float l = applyEqAndPreamp(rawL * normGain, preamp, eq, fs, 0);
                float r = applyEqAndPreamp(rawR * normGain, preamp, eq, fs, 1);
                if (Math.abs(width - 1f) > 1e-4f) {
                    float mid = 0.5f * (l + r);
                    float side = 0.5f * (l - r) * width;
                    l = mid + side;
                    r = mid - side;
                }
                if (reverbWet > 1e-4f && rev != null) {
                    l = rev.processLeft(l, reverbWet);
                    r = rev.processRight(r, reverbWet);
                }
                float outL = finalizeSample(l, clip);
                float outR = finalizeSample(r, clip);
                out.putFloat(outL);
                out.putFloat(outR);
                if (spectrumToken != 0) spectrumInput[i & (FFT_SIZE - 1)] = outL;
            } else {
                float mono = 0f;
                for (int ch = 0; ch < channelCount; ch++) {
                    float raw = input.getFloat();
                    float g = (loud && ch == 0) ? norm.updateFrameGain(raw * raw) : (loud ? norm.currentGain() : 1f);
                    float sample = applyEqAndPreamp(raw * g, preamp, eq, fs, ch);
                    if (reverbWet > 1e-4f && rev != null && ch == 0) sample = rev.processLeft(sample, reverbWet);
                    sample = finalizeSample(sample, clip);
                    if (ch == 0) mono = sample;
                    out.putFloat(sample);
                }
                if (spectrumToken != 0) spectrumInput[i & (FFT_SIZE - 1)] = mono;
            }
        }
        if (spectrumToken != 0) spectrum.publish(spectrumToken, spectrumInput, frames);
        frameCounter += frames;
        input.position(input.limit());
        out.flip();
    }

    private static short toPcm16(float sample) {
        int v = Math.round(sample * 32767f);
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
    }

    private float applyEqAndPreamp(float sample, float preamp, boolean eq, AudioEq.Biquad[][] fs, int ch) {
        if (!Float.isFinite(sample)) sample = 0f;
        if (Math.abs(preamp - 1f) > 1e-6f) sample *= preamp;
        if (eq && fs != null && ch < fs.length) {
            AudioEq.Biquad[] bands = fs[ch];
            for (AudioEq.Biquad band : bands) {
                if (band.coeff().isIdentity()) continue;
                sample = band.process(sample);
            }
        }
        return Float.isFinite(sample) ? sample : 0f;
    }

    private float finalizeSample(float sample, boolean clip) {
        if (!Float.isFinite(sample)) return 0f;
        if (clip) sample = AudioDsp.softClip(sample);
        return Float.isFinite(sample) ? sample : 0f;
    }

    /** UI-only FFT over a stable private copy; never reads an audio-owned array. */
    void refreshSpectrum() { spectrum.refresh(); }

    @Override protected void onFlush() {
        clearSpectrum();
        resetFilters();
        if (normalizer != null) normalizer.reset();
        if (reverb != null) reverb.reset();
        frameCounter = 0;
    }

    @Override protected void onReset() {
        clearSpectrum();
        resetFilters();
        filtersByChannel = null;
        normalizer = null;
        reverb = null;
        frameCounter = 0;
    }

    private void resetFilters() {
        if (filtersByChannel != null)
            for (AudioEq.Biquad[] bands : filtersByChannel)
                for (AudioEq.Biquad band : bands) band.reset();
    }
}
