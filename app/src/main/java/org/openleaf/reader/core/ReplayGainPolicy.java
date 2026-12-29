package org.openleaf.reader.core;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 纯 JVM ReplayGain 解析与响度增益计算策略（无 Android 依赖，可独立单测）。
 *
 * <p>支持从本地音频文件头部字节解析标准 ReplayGain 标签：
 * <ul>
 *   <li>MP3 (ID3v2.3 / ID3v2.4 {@code TXXX} 帧)：{@code REPLAYGAIN_TRACK_GAIN} / {@code REPLAYGAIN_ALBUM_GAIN} / {@code REPLAYGAIN_TRACK_PEAK} / {@code REPLAYGAIN_ALBUM_PEAK}</li>
 *   <li>FLAC (Vorbis Comment 块，type=4)：同上键值及 {@code R128_TRACK_GAIN} / {@code R128_ALBUM_GAIN}</li>
 *   <li>Ogg (Vorbis / Opus)：扫描首部页中的 {@code OpusTags} 或 Vorbis Comment 注释块</li>
 *   <li>MP4 / M4A ({@code ----} freeform atom)：{@code mean/name/data} 结构</li>
 * </ul>
 * </p>
 */
public final class ReplayGainPolicy {
    public static final int MODE_OFF = 0;
    public static final int MODE_TRACK = 1;
    public static final int MODE_ALBUM = 2;

    public static final float MIN_PREAMP_DB = -12f;
    public static final float MAX_PREAMP_DB = 12f;
    public static final float MIN_TOTAL_DB = -24f;
    public static final float MAX_TOTAL_DB = 18f;
    /** ReplayGain 头部扫描上限（256 KiB 足以覆盖几乎所有 ID3v2/Vorbis/Ogg/MP4 标签，且不加载整首无损音频）。 */
    public static final int MAX_HEADER_SCAN_BYTES = 256 * 1024;

    private ReplayGainPolicy() { }

    public static final class Tag {
        public static final Tag EMPTY = new Tag(Float.NaN, Float.NaN, Float.NaN, Float.NaN);

        public final float trackGainDb;
        public final float albumGainDb;
        public final float trackPeak;
        public final float albumPeak;

        public Tag(float trackGainDb, float albumGainDb, float trackPeak, float albumPeak) {
            this.trackGainDb = Float.isFinite(trackGainDb) ? trackGainDb : Float.NaN;
            this.albumGainDb = Float.isFinite(albumGainDb) ? albumGainDb : Float.NaN;
            this.trackPeak = (Float.isFinite(trackPeak) && trackPeak > 0f && trackPeak <= 10f) ? trackPeak : Float.NaN;
            this.albumPeak = (Float.isFinite(albumPeak) && albumPeak > 0f && albumPeak <= 10f) ? albumPeak : Float.NaN;
        }

        public boolean hasTrackGain() { return Float.isFinite(trackGainDb); }
        public boolean hasAlbumGain() { return Float.isFinite(albumGainDb); }
        public boolean hasAnyGain() { return hasTrackGain() || hasAlbumGain(); }
    }

    public static int clampMode(int mode) {
        if (mode == MODE_TRACK || mode == MODE_ALBUM) return mode;
        return MODE_OFF;
    }

    public static int nextMode(int mode) {
        int m = clampMode(mode);
        if (m == MODE_OFF) return MODE_TRACK;
        if (m == MODE_TRACK) return MODE_ALBUM;
        return MODE_OFF;
    }

    public static String modeLabel(int mode) {
        switch (clampMode(mode)) {
            case MODE_TRACK: return "单曲增益";
            case MODE_ALBUM: return "专辑增益";
            default: return "关闭";
        }
    }

    public static float clampPreampDb(float db) {
        if (!Float.isFinite(db)) return 0f;
        return Math.max(MIN_PREAMP_DB, Math.min(MAX_PREAMP_DB, db));
    }

    /** 解析诸如 "-6.42 dB" / "+1.5dB" / "-3.2" 的增益值；非法返回 NaN。 */
    public static float parseGainDb(String raw) {
        if (raw == null) return Float.NaN;
        String s = raw.trim();
        if (s.isEmpty()) return Float.NaN;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.endsWith("db")) {
            s = s.substring(0, s.length() - 2).trim();
        }
        if (s.isEmpty()) return Float.NaN;
        try {
            float v = Float.parseFloat(s);
            if (!Float.isFinite(v) || v < -60f || v > 60f) return Float.NaN;
            return v;
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    /** 解析峰值（通常 0.0 < peak <= 2.0）；非法返回 NaN。 */
    public static float parsePeak(String raw) {
        if (raw == null) return Float.NaN;
        String s = raw.trim();
        if (s.isEmpty()) return Float.NaN;
        try {
            float v = Float.parseFloat(s);
            if (!Float.isFinite(v) || v <= 0f || v > 10f) return Float.NaN;
            return v;
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    /**
     * 解析 Opus/Vorbis 的 R128_*_GAIN（Q7.8 整数，以 -23 LUFS 为基准）。
     * 换算到 ReplayGain (-18 LUFS) 口径：value / 256.0 + 5.0 dB。
     */
    public static float parseR128GainDb(String raw) {
        if (raw == null) return Float.NaN;
        String s = raw.trim();
        if (s.isEmpty()) return Float.NaN;
        try {
            int q78 = Integer.parseInt(s);
            if (q78 < -32768 || q78 > 32767) return Float.NaN;
            return (q78 / 256f) + 5f;
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    /** 计算最终线性倍率（1.0f 表示 0 dB 直通）。 */
    public static float computeLinearGain(Tag tag, int mode, float preampDb, boolean preventClipping) {
        int m = clampMode(mode);
        if (m == MODE_OFF || tag == null || !tag.hasAnyGain()) return 1f;
        float gainDb;
        float peak;
        if (m == MODE_ALBUM) {
            if (tag.hasAlbumGain()) {
                gainDb = tag.albumGainDb;
                peak = tag.albumPeak;
            } else {
                gainDb = tag.trackGainDb;
                peak = tag.trackPeak;
            }
        } else {
            if (tag.hasTrackGain()) {
                gainDb = tag.trackGainDb;
                peak = tag.trackPeak;
            } else {
                gainDb = tag.albumGainDb;
                peak = tag.albumPeak;
            }
        }
        if (!Float.isFinite(gainDb)) return 1f;
        float totalDb = Math.max(MIN_TOTAL_DB, Math.min(MAX_TOTAL_DB, gainDb + clampPreampDb(preampDb)));
        float linear = (float) Math.pow(10.0, totalDb / 20.0);
        if (preventClipping && Float.isFinite(peak) && peak > 0f && linear * peak > 1f) {
            linear = 1f / peak;
        }
        if (!Float.isFinite(linear) || linear <= 0f) return 1f;
        return Math.max(0.0625f, Math.min(8f, linear));
    }

    /** 返回最终生效的 dB 值（OFF 或无标签时返回 0.0f）。 */
    public static float effectiveGainDb(Tag tag, int mode, float preampDb, boolean preventClipping) {
        float linear = computeLinearGain(tag, mode, preampDb, preventClipping);
        if (Math.abs(linear - 1f) < 1e-6f) return 0f;
        return (float) (20.0 * Math.log10(linear));
    }

    /** 生成用于播放器/音效面板展示的简短状态文案。 */
    public static String formatGainSummary(Tag tag, int mode, float preampDb, boolean preventClipping) {
        int m = clampMode(mode);
        if (m == MODE_OFF) return "关闭";
        if (tag == null || !tag.hasAnyGain()) return modeLabel(m) + " · 当前曲目无标签";
        float rawLinear = computeLinearGain(tag, m, preampDb, false);
        float clippedLinear = computeLinearGain(tag, m, preampDb, preventClipping);
        float db = (float) (20.0 * Math.log10(clippedLinear));
        boolean clipped = preventClipping && clippedLinear < rawLinear - 1e-4f;
        return modeLabel(m) + " " + String.format(Locale.ROOT, "%+.1f dB", db) + (clipped ? "（防削波）" : "");
    }

    // ==================== 头部字节标签解析 ====================

    private static final class Accumulator {
        float trackGain = Float.NaN;
        float albumGain = Float.NaN;
        float trackPeak = Float.NaN;
        float albumPeak = Float.NaN;

        void accept(String key, String value) {
            if (key == null || value == null) return;
            String k = key.trim().toUpperCase(Locale.ROOT);
            if (k.isEmpty()) return;
            switch (k) {
                case "REPLAYGAIN_TRACK_GAIN": {
                    float v = parseGainDb(value);
                    if (Float.isFinite(v)) trackGain = v;
                    break;
                }
                case "REPLAYGAIN_ALBUM_GAIN": {
                    float v = parseGainDb(value);
                    if (Float.isFinite(v)) albumGain = v;
                    break;
                }
                case "REPLAYGAIN_TRACK_PEAK": {
                    float v = parsePeak(value);
                    if (Float.isFinite(v)) trackPeak = v;
                    break;
                }
                case "REPLAYGAIN_ALBUM_PEAK": {
                    float v = parsePeak(value);
                    if (Float.isFinite(v)) albumPeak = v;
                    break;
                }
                case "R128_TRACK_GAIN": {
                    if (!Float.isFinite(trackGain)) {
                        float v = parseR128GainDb(value);
                        if (Float.isFinite(v)) trackGain = v;
                    }
                    break;
                }
                case "R128_ALBUM_GAIN": {
                    if (!Float.isFinite(albumGain)) {
                        float v = parseR128GainDb(value);
                        if (Float.isFinite(v)) albumGain = v;
                    }
                    break;
                }
                default: break;
            }
        }

        Tag build() {
            if (!Float.isFinite(trackGain) && !Float.isFinite(albumGain)
                    && !Float.isFinite(trackPeak) && !Float.isFinite(albumPeak)) {
                return Tag.EMPTY;
            }
            return new Tag(trackGain, albumGain, trackPeak, albumPeak);
        }
    }

    /** 从音频文件（或前 256 KiB 头部字节）提取 ReplayGain 标签；任何异常/未知格式均安全返回 Tag.EMPTY。 */
    public static Tag extractFromAudioBytes(byte[] data, String fileName) {
        if (data == null || data.length < 10) return Tag.EMPTY;
        if (data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
            return parseId3v2(data);
        }
        if (data[0] == 'f' && data[1] == 'L' && data[2] == 'a' && data[3] == 'C') {
            return parseFlac(data);
        }
        if (data[0] == 'O' && data[1] == 'g' && data[2] == 'g' && data[3] == 'S') {
            return parseOgg(data);
        }
        if (data.length >= 12 && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
            return parseMp4(data);
        }
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".m4a") || lower.endsWith(".mp4") || lower.endsWith(".aac")) {
            return parseMp4(data);
        }
        return Tag.EMPTY;
    }

    private static Tag parseId3v2(byte[] data) {
        int major = data[3] & 0xFF;
        if (major != 3 && major != 4) return Tag.EMPTY;
        int flags = data[5] & 0xFF;
        int tagSize = readSynchsafe32(data, 6);
        int end = Math.min(data.length, 10 + tagSize);
        int pos = 10;
        if ((flags & 0x40) != 0 && pos + 4 <= end) {
            int extSize = major == 4 ? readSynchsafe32(data, pos) : readBe32(data, pos);
            pos += (major == 4 ? extSize : extSize + 4);
        }
        Accumulator acc = new Accumulator();
        while (pos + 10 <= end) {
            if (data[pos] == 0) break;
            String frameId = new String(data, pos, 4, StandardCharsets.ISO_8859_1);
            int frameSize = major == 4 ? readSynchsafe32(data, pos + 4) : readBe32(data, pos + 4);
            pos += 10;
            if (frameSize <= 0 || pos + frameSize > end) break;
            if ("TXXX".equals(frameId)) {
                parseId3Txxx(data, pos, frameSize, acc);
            }
            pos += frameSize;
        }
        return acc.build();
    }

    private static void parseId3Txxx(byte[] data, int off, int len, Accumulator acc) {
        if (len < 2) return;
        int enc = data[off] & 0xFF;
        int start = off + 1;
        int end = off + len;
        if (enc == 1 || enc == 2) {
            int sep = -1;
            for (int i = start; i + 1 < end; i += 2) {
                if (data[i] == 0 && data[i + 1] == 0) { sep = i; break; }
            }
            if (sep < 0) return;
            String desc = decodeId3String(enc, data, start, sep - start);
            String val = decodeId3String(enc, data, sep + 2, end - (sep + 2));
            acc.accept(desc, val);
        } else {
            int sep = -1;
            for (int i = start; i < end; i++) {
                if (data[i] == 0) { sep = i; break; }
            }
            if (sep < 0) return;
            String desc = decodeId3String(enc, data, start, sep - start);
            String val = decodeId3String(enc, data, sep + 1, end - (sep + 1));
            acc.accept(desc, val);
        }
    }

    private static String decodeId3String(int enc, byte[] data, int off, int len) {
        if (len <= 0) return "";
        if (enc == 0) return trimNulls(new String(data, off, len, StandardCharsets.ISO_8859_1));
        if (enc == 3) return trimNulls(new String(data, off, len, StandardCharsets.UTF_8));
        if (enc == 2) return trimNulls(new String(data, off, len, StandardCharsets.UTF_16BE));
        if (enc == 1) {
            if (len >= 2 && (data[off] & 0xFF) == 0xFF && (data[off + 1] & 0xFF) == 0xFE) {
                return trimNulls(new String(data, off + 2, len - 2, StandardCharsets.UTF_16LE));
            }
            if (len >= 2 && (data[off] & 0xFF) == 0xFE && (data[off + 1] & 0xFF) == 0xFF) {
                return trimNulls(new String(data, off + 2, len - 2, StandardCharsets.UTF_16BE));
            }
            return trimNulls(new String(data, off, len, StandardCharsets.UTF_16));
        }
        return trimNulls(new String(data, off, len, StandardCharsets.UTF_8));
    }

    private static Tag parseFlac(byte[] data) {
        int pos = 4;
        Accumulator acc = new Accumulator();
        while (pos + 4 <= data.length) {
            int header = data[pos] & 0xFF;
            boolean last = (header & 0x80) != 0;
            int type = header & 0x7F;
            int len = ((data[pos + 1] & 0xFF) << 16)
                    | ((data[pos + 2] & 0xFF) << 8)
                    | (data[pos + 3] & 0xFF);
            pos += 4;
            if (len < 0 || pos + len > data.length) break;
            if (type == 4) { // VORBIS_COMMENT
                parseVorbisCommentBlock(data, pos, len, acc);
                break;
            }
            pos += len;
            if (last) break;
        }
        return acc.build();
    }

    private static Tag parseOgg(byte[] data) {
        Accumulator acc = new Accumulator();
        int limit = Math.min(data.length, 64 * 1024);
        // 1) OpusTags
        int opusIdx = indexOfAscii(data, 0, limit, "OpusTags");
        if (opusIdx >= 0 && opusIdx + 8 < limit) {
            parseVorbisCommentBlock(data, opusIdx + 8, limit - (opusIdx + 8), acc);
            return acc.build();
        }
        // 2) Vorbis comment header packet: 0x03 + "vorbis"
        for (int i = 0; i + 7 < limit; i++) {
            if (data[i] == 0x03 && data[i + 1] == 'v' && data[i + 2] == 'o'
                    && data[i + 3] == 'r' && data[i + 4] == 'b' && data[i + 5] == 'i' && data[i + 6] == 's') {
                parseVorbisCommentBlock(data, i + 7, limit - (i + 7), acc);
                return acc.build();
            }
        }
        return acc.build();
    }

    private static void parseVorbisCommentBlock(byte[] data, int off, int len, Accumulator acc) {
        int end = Math.min(data.length, off + len);
        int pos = off;
        if (pos + 4 > end) return;
        int vendorLen = readLe32(data, pos);
        pos += 4;
        if (vendorLen < 0 || pos + vendorLen + 4 > end) return;
        pos += vendorLen;
        int count = readLe32(data, pos);
        pos += 4;
        if (count < 0 || count > 4096) return;
        for (int i = 0; i < count && pos + 4 <= end; i++) {
            int entryLen = readLe32(data, pos);
            pos += 4;
            if (entryLen < 0 || pos + entryLen > end) break;
            String entry = new String(data, pos, entryLen, StandardCharsets.UTF_8);
            int eq = entry.indexOf('=');
            if (eq > 0) {
                acc.accept(entry.substring(0, eq), entry.substring(eq + 1));
            }
            pos += entryLen;
        }
    }

    /** 扫描 MP4/M4A 字节中的 freeform '----' atom（mean/name/data）。 */
    private static Tag parseMp4(byte[] data) {
        Accumulator acc = new Accumulator();
        int limit = data.length;
        for (int i = 4; i + 8 <= limit; i++) {
            if (data[i] == '-' && data[i + 1] == '-' && data[i + 2] == '-' && data[i + 3] == '-') {
                int boxSize = readBe32(data, i - 4);
                if (boxSize < 16 || i - 4 + boxSize > limit) continue;
                int boxEnd = i - 4 + boxSize;
                int cur = i + 4;
                String name = null;
                String value = null;
                while (cur + 8 <= boxEnd) {
                    int subSize = readBe32(data, cur);
                    if (subSize < 8 || cur + subSize > boxEnd) break;
                    String type = new String(data, cur + 4, 4, StandardCharsets.ISO_8859_1);
                    if ("name".equals(type) && subSize > 12) {
                        name = trimNulls(new String(data, cur + 12, subSize - 12, StandardCharsets.UTF_8));
                    } else if ("data".equals(type) && subSize > 16) {
                        value = trimNulls(new String(data, cur + 16, subSize - 16, StandardCharsets.UTF_8));
                    }
                    cur += subSize;
                }
                if (name != null && value != null) {
                    acc.accept(name, value);
                }
                i = boxEnd - 1;
            }
        }
        return acc.build();
    }

    private static int indexOfAscii(byte[] data, int start, int limit, String needle) {
        int n = needle.length();
        for (int i = start; i + n <= limit; i++) {
            boolean ok = true;
            for (int j = 0; j < n; j++) {
                if ((data[i + j] & 0xFF) != needle.charAt(j)) { ok = false; break; }
            }
            if (ok) return i;
        }
        return -1;
    }

    private static String trimNulls(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\0') end--;
        return s.substring(0, end).trim();
    }

    private static int readSynchsafe32(byte[] d, int off) {
        return ((d[off] & 0x7F) << 21)
                | ((d[off + 1] & 0x7F) << 14)
                | ((d[off + 2] & 0x7F) << 7)
                | (d[off + 3] & 0x7F);
    }

    private static int readBe32(byte[] d, int off) {
        return ((d[off] & 0xFF) << 24)
                | ((d[off + 1] & 0xFF) << 16)
                | ((d[off + 2] & 0xFF) << 8)
                | (d[off + 3] & 0xFF);
    }

    private static int readLe32(byte[] d, int off) {
        return (d[off] & 0xFF)
                | ((d[off + 1] & 0xFF) << 8)
                | ((d[off + 2] & 0xFF) << 16)
                | ((d[off + 3] & 0xFF) << 24);
    }
}
