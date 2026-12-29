package org.openleaf.reader.core;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 文本编码手动兜底：模式枚举、prefs 索引→Charset、UTF-16 BOM 试探与严格解码。
 *
 * <p>纯 JVM 类，无 Android 依赖。AUTO 返回 null 表示"走 TextChapterIndexer 原自动检测链"，
 * 保证 0.27.0 行为逐字不变。Big5 / GB18030 都是 JDK 标准字符集，零新依赖。</p>
 */
public final class TextEncoding {
    /** 5 档：自动 / UTF-8 / GB18030 / UTF-16 / Big5，索引与 prefs 存储值一致。 */
    public enum Mode { AUTO, UTF_8, GB18030, UTF_16, BIG5 }

    private TextEncoding() { }

    /** prefs 索引→Mode；非法值 clamp 到 AUTO。 */
    public static Mode fromIndex(int index) {
        Mode[] modes = Mode.values();
        return modes[index >= 0 && index < modes.length ? index : Mode.AUTO.ordinal()];
    }

    /**
     * Mode→Charset。AUTO 返回 null（调用方据此跳过 detectCharset）；
     * UTF-16 默认 UTF_16LE，UI 应再用 resolveUtf16 按文件实际 BOM 校正 LE/BE。
     */
    public static Charset charsetOf(Mode mode) {
        if (mode == null) return null;
        switch (mode) {
            case UTF_8: return StandardCharsets.UTF_8;
            case GB18030: return Charset.forName("GB18030");
            case UTF_16: return StandardCharsets.UTF_16LE;
            case BIG5: return Charset.forName("Big5");
            case AUTO:
            default: return null;
        }
    }

    /**
     * UTF-16 字节序试探：FF FE → LE，FE FF → BE；无 BOM 先按 LE（启发式，仍乱码可让用户另存为带 BOM）。
     */
    public static Charset resolveUtf16(byte[] prefix) {
        if (prefix != null && prefix.length >= 2) {
            int first = prefix[0] & 0xFF;
            int second = prefix[1] & 0xFF;
            if (first == 0xFF && second == 0xFE) return StandardCharsets.UTF_16LE;
            if (first == 0xFE && second == 0xFF) return StandardCharsets.UTF_16BE;
        }
        return StandardCharsets.UTF_16LE;
    }

    /** One decision shared by import validation, eager parsing and lazy indexing. */
    public static final class Detection {
        public final Charset charset;
        public final int skip;
        public final boolean tolerant;
        Detection(Charset charset, int skip, boolean tolerant) {
            this.charset = charset; this.skip = skip; this.tolerant = tolerant;
        }
        public java.nio.charset.CharsetDecoder decoder() {
            CodingErrorAction action = tolerant ? CodingErrorAction.REPLACE : CodingErrorAction.REPORT;
            return charset.newDecoder().onMalformedInput(action).onUnmappableCharacter(action);
        }
        public String decode(byte[] bytes) throws CharacterCodingException {
            return decoder().decode(ByteBuffer.wrap(bytes, skip, bytes.length - skip)).toString();
        }
    }

    /** 大文件采样上限：前 256 KiB 足以区分 UTF-8 / GB18030 / Big5 / UTF-16，避免大书开书做 1~5 轮全文件解码。 */
    private static final int FAST_DETECT_THRESHOLD_BYTES = 512 * 1024;
    private static final int FAST_DETECT_SAMPLE_BYTES = 256 * 1024;

    /** BOMs remain authoritative. Unmarked text additionally supports UTF-16 and Big5. */
    public static Detection detect(java.io.File file, Runnable check) throws java.io.IOException {
        if (check != null) check.run();
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("text detection cancelled");
        long fileLength = file.length();
        if (fileLength > BookParser.MAX_TXT_BYTES) throw new java.io.IOException("TXT 文件超过上限");

        // 一次磁盘读取采样缓冲（<=512 KiB 全读，>512 KiB 采样前 256 KiB），所有候选编码共用内存切片。
        int sampleLimit = fileLength > FAST_DETECT_THRESHOLD_BYTES
                ? FAST_DETECT_SAMPLE_BYTES
                : (int) Math.max(0L, fileLength);
        boolean truncated = fileLength > sampleLimit;
        byte[] sample = new byte[sampleLimit];
        int length = 0;
        if (sampleLimit > 0) {
            try (java.io.InputStream in = new java.io.FileInputStream(file)) {
                int n;
                while (length < sample.length && (n = in.read(sample, length, sample.length - length)) > 0) {
                    if (check != null) check.run();
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("text detection cancelled");
                    length += n;
                }
            }
        }
        Detection marked = null;
        if (length >= 2 && (sample[0] & 255) == 255 && (sample[1] & 255) == 254)
            marked = new Detection(StandardCharsets.UTF_16LE, 2, false);
        else if (length >= 2 && (sample[0] & 255) == 254 && (sample[1] & 255) == 255)
            marked = new Detection(StandardCharsets.UTF_16BE, 2, false);
        else if (length >= 3 && (sample[0] & 255) == 239 && (sample[1] & 255) == 187 && (sample[2] & 255) == 191)
            marked = new Detection(StandardCharsets.UTF_8, 3, false);
        if (marked != null) {
            try { inspectBytes(sample, length, truncated, marked, check); return marked; }
            catch (CharacterCodingException invalid) {
                // BOM determines the charset, but a few damaged body bytes should not make a
                // whole book unreadable. This also covers a truncated final UTF-8 sequence
                // (which otherwise leaks the opaque CharsetDecoder message "Input length = 1").
                Detection tolerant = new Detection(marked.charset, marked.skip, true);
                long[] stats = inspectBytes(sample, length, truncated, tolerant, check);
                if (stats[1] > 0 && SparseByteTolerance.DEFAULT.tolerate(stats[0], stats[1], stats[2])) {
                    System.err.println("OpenLeaf: TXT BOM 编码 " + marked.charset.name()
                            + " 使用稀疏容错解码，替换 " + stats[1] + " 处损坏字符");
                    return tolerant;
                }
                throw new java.io.IOException("TXT 的 BOM 与内容编码不一致或损坏字符过多", invalid);
            }
        }
        // Require strong alternating zero-byte evidence, rather than treating arbitrary binary as UTF-16.
        int prefixLen = Math.min(length, 4096);
        int pairs = prefixLen / 2, evenZero = 0, oddZero = 0;
        for (int i = 0; i + 1 < prefixLen; i += 2) {
            if (sample[i] == 0) evenZero++;
            if (sample[i + 1] == 0) oddZero++;
        }
        if (pairs >= 4 && fileLength % 2 == 0
                && (oddZero >= 4 && oddZero * 4 >= pairs && evenZero * 10 < pairs
                || evenZero >= 4 && evenZero * 4 >= pairs && oddZero * 10 < pairs)) {
            Detection utf16 = new Detection(oddZero > evenZero ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE, 0, false);
            try { inspectBytes(sample, length, truncated, utf16, check); return utf16; } catch (CharacterCodingException invalid) { /* Continue the bounded candidates. */ }
        }
        Charset[] candidates = {StandardCharsets.UTF_8, Charset.forName("GB18030"), Charset.forName("Big5")};
        Detection legacy = null;
        long[] legacyStats = null;
        for (Charset charset : candidates) {
            Detection strict = new Detection(charset, 0, false);
            try {
                long[] stats = inspectBytes(sample, length, truncated, strict, check);
                if (charset.equals(StandardCharsets.UTF_8)) return strict;
                if (legacy == null) { legacy = strict; legacyStats = stats; }
                // GB18030 and Big5 overlap. Prefer Big5 only with strong common-Han evidence;
                // otherwise retain GB18030 as the established default and allow manual override.
                else if (stats[3] >= 4 && stats[3] > legacyStats[3] * 2 + 2) return strict;
            } catch (CharacterCodingException invalid) { /* Try the next supported encoding. */ }
        }
        if (legacy != null) return legacy;
        Detection best = null;
        long bestErrors = Long.MAX_VALUE;
        for (int i = 0; i < 2; i++) {
            Detection tolerant = new Detection(candidates[i], 0, true);
            long[] stats = inspectBytes(sample, length, truncated, tolerant, check);
            // Permit isolated damaged bytes in otherwise readable text, never arbitrary byte soup.
            if (stats[0] >= 100 && stats[1] <= 4096 && stats[1] * 100 <= stats[0]
                    && stats[2] * 200 <= stats[0] && stats[1] < bestErrors) {
                best = tolerant; bestErrors = stats[1];
            }
        }
        if (best != null) {
            System.err.println("OpenLeaf: TXT 使用 " + best.charset.name() + " 容错解码，替换 " + bestErrors + " 处损坏字符");
            return best;
        }
        throw new java.io.IOException("TXT 无法按 UTF-8、GB18030、UTF-16 或 Big5 解码");
    }

    private static final String COMMON_HAN = "的一是在不了有和人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经之进等部度家电力里如水化高自二理起小物现实际加量都两体制机当使点从业本去把性好应开合还因由其些然前外天政四日那社义事平形相全表间样与关各重新线内数正心反你明看原利比或但质气向道命此变条结解问意建月公无系军很情者最立代想已通并提直题程展五果料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则任取据处理世车价认字书章正读简繁體測試書籍與閱讀這個來時為後說學國會裡開關無頭點麼愛";
    private static final boolean[] COMMON_HAN_MAP = new boolean[65536];
    static {
        for (int i = 0; i < COMMON_HAN.length(); i++) {
            COMMON_HAN_MAP[COMMON_HAN.charAt(i)] = true;
        }
    }

    private static long[] inspectBytes(byte[] data, int length, boolean truncated, Detection detection, Runnable check)
            throws java.io.IOException {
        long[] stats = new long[4]; // characters, replacements, unexpected controls, common Han
        int start = Math.min(detection.skip, length);
        ByteBuffer inBuf = ByteBuffer.wrap(data, start, length - start);
        java.nio.CharBuffer outBuf = java.nio.CharBuffer.allocate(16384);
        java.nio.charset.CharsetDecoder decoder = detection.decoder();
        boolean endOfInput = !truncated;
        while (true) {
            if (check != null) check.run();
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("text detection cancelled");
            outBuf.clear();
            java.nio.charset.CoderResult result = decoder.decode(inBuf, outBuf, endOfInput);
            if (result.isError()) result.throwException();
            outBuf.flip();
            int n = outBuf.remaining();
            char[] arr = outBuf.array();
            stats[0] += n;
            for (int i = 0; i < n; i++) {
                char c = arr[i];
                if (c == '\uFFFD') stats[1]++;
                if (COMMON_HAN_MAP[c]) stats[3]++;
                if (c < 32 && c != '\n' && c != '\r' && c != '\t' && c != '\f') stats[2]++;
            }
            if (result.isUnderflow()) {
                if (endOfInput) {
                    outBuf.clear();
                    java.nio.charset.CoderResult flushed = decoder.flush(outBuf);
                    if (flushed.isError()) flushed.throwException();
                    outBuf.flip();
                    int fn = outBuf.remaining();
                    stats[0] += fn;
                    for (int i = 0; i < fn; i++) {
                        char c = arr[i];
                        if (c == '\uFFFD') stats[1]++;
                        if (COMMON_HAN_MAP[c]) stats[3]++;
                        if (c < 32 && c != '\n' && c != '\r' && c != '\t' && c != '\f') stats[2]++;
                    }
                }
                break;
            }
        }
        return stats;
    }

    /**
     * 严格解码：malformed / unmappable 一律 REPORT，供 core 单测验证四编码命中预期文字。
     * offset 会 clamp 到 [0, bytes.length]；charset 为 null 时防御性回退 UTF-8。
     */
    public static String decode(byte[] bytes, int offset, Charset charset) throws CharacterCodingException {
        if (bytes == null) return "";
        int start = Math.max(0, Math.min(offset, bytes.length));
        Charset effective = charset == null ? StandardCharsets.UTF_8 : charset;
        return effective.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, bytes.length - start))
                .toString();
    }
}
