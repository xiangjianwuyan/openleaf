import org.openleaf.reader.core.ReplayGainPolicy;
import org.openleaf.reader.core.ReplayGainPolicy.Tag;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Pure-JVM regression suite for v0.73.0 ReplayGainPolicy. */
public final class ReplayGainPolicyTest {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void near(float expected, float actual, float eps, String msg) {
        checks++;
        if (Float.isNaN(actual) || Math.abs(expected - actual) > eps) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void writeBe32(ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeLe32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 24) & 0xFF);
    }

    private static void writeSynchsafe32(ByteArrayOutputStream out, int v) {
        out.write((v >>> 21) & 0x7F);
        out.write((v >>> 14) & 0x7F);
        out.write((v >>> 7) & 0x7F);
        out.write(v & 0x7F);
    }

    private static byte[] buildId3v24(String... kv) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            payload.write(3); // UTF-8
            payload.write(kv[i].getBytes(StandardCharsets.UTF_8));
            payload.write(0);
            payload.write(kv[i + 1].getBytes(StandardCharsets.UTF_8));
            byte[] p = payload.toByteArray();
            body.write("TXXX".getBytes(StandardCharsets.ISO_8859_1));
            writeSynchsafe32(body, p.length);
            body.write(0);
            body.write(0);
            body.write(p);
        }
        byte[] frames = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("ID3".getBytes(StandardCharsets.ISO_8859_1));
        out.write(4); // v2.4
        out.write(0);
        out.write(0); // flags
        writeSynchsafe32(out, frames.length);
        out.write(frames);
        return out.toByteArray();
    }

    private static byte[] buildId3v23Utf16(String key, String value) throws Exception {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(1); // UTF-16 with BOM
        payload.write(0xFF); payload.write(0xFE);
        payload.write(key.getBytes(StandardCharsets.UTF_16LE));
        payload.write(0); payload.write(0);
        payload.write(0xFF); payload.write(0xFE);
        payload.write(value.getBytes(StandardCharsets.UTF_16LE));
        byte[] p = payload.toByteArray();
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        frames.write("TXXX".getBytes(StandardCharsets.ISO_8859_1));
        writeBe32(frames, p.length);
        frames.write(0); frames.write(0);
        frames.write(p);
        byte[] f = frames.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("ID3".getBytes(StandardCharsets.ISO_8859_1));
        out.write(3); // v2.3
        out.write(0);
        out.write(0);
        writeSynchsafe32(out, f.length);
        out.write(f);
        return out.toByteArray();
    }

    private static byte[] buildVorbisComment(String... entries) throws Exception {
        ByteArrayOutputStream vc = new ByteArrayOutputStream();
        byte[] vendor = "OpenLeafTest".getBytes(StandardCharsets.UTF_8);
        writeLe32(vc, vendor.length);
        vc.write(vendor);
        writeLe32(vc, entries.length);
        for (String e : entries) {
            byte[] b = e.getBytes(StandardCharsets.UTF_8);
            writeLe32(vc, b.length);
            vc.write(b);
        }
        return vc.toByteArray();
    }

    private static byte[] buildFlac(String... entries) throws Exception {
        byte[] vc = buildVorbisComment(entries);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("fLaC".getBytes(StandardCharsets.ISO_8859_1));
        out.write(0x80 | 4); // last=1, type=4 (VORBIS_COMMENT)
        out.write((vc.length >>> 16) & 0xFF);
        out.write((vc.length >>> 8) & 0xFF);
        out.write(vc.length & 0xFF);
        out.write(vc);
        return out.toByteArray();
    }

    private static byte[] buildOggOpus(String... entries) throws Exception {
        byte[] vc = buildVorbisComment(entries);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("OggS".getBytes(StandardCharsets.ISO_8859_1));
        out.write(new byte[24]);
        out.write("OpusTags".getBytes(StandardCharsets.ISO_8859_1));
        out.write(vc);
        return out.toByteArray();
    }

    private static byte[] buildMp4(String... kv) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // ftyp box (16 bytes)
        writeBe32(out, 16);
        out.write("ftypM4A ".getBytes(StandardCharsets.ISO_8859_1));
        out.write(new byte[4]);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            ByteArrayOutputStream subs = new ByteArrayOutputStream();
            byte[] mean = "com.apple.iTunes".getBytes(StandardCharsets.UTF_8);
            writeBe32(subs, 12 + mean.length);
            subs.write("mean".getBytes(StandardCharsets.ISO_8859_1));
            subs.write(new byte[4]);
            subs.write(mean);

            byte[] name = kv[i].getBytes(StandardCharsets.UTF_8);
            writeBe32(subs, 12 + name.length);
            subs.write("name".getBytes(StandardCharsets.ISO_8859_1));
            subs.write(new byte[4]);
            subs.write(name);

            byte[] val = kv[i + 1].getBytes(StandardCharsets.UTF_8);
            writeBe32(subs, 16 + val.length);
            subs.write("data".getBytes(StandardCharsets.ISO_8859_1));
            subs.write(new byte[]{0, 0, 0, 1, 0, 0, 0, 0});
            subs.write(val);

            byte[] subBytes = subs.toByteArray();
            writeBe32(out, 8 + subBytes.length);
            out.write("----".getBytes(StandardCharsets.ISO_8859_1));
            out.write(subBytes);
        }
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        // mode helpers & preamp clamping
        eq(ReplayGainPolicy.MODE_OFF, ReplayGainPolicy.clampMode(-1), "clamp negative mode");
        eq(ReplayGainPolicy.MODE_OFF, ReplayGainPolicy.clampMode(99), "clamp unknown mode");
        eq(ReplayGainPolicy.MODE_TRACK, ReplayGainPolicy.nextMode(ReplayGainPolicy.MODE_OFF), "OFF -> TRACK");
        eq(ReplayGainPolicy.MODE_ALBUM, ReplayGainPolicy.nextMode(ReplayGainPolicy.MODE_TRACK), "TRACK -> ALBUM");
        eq(ReplayGainPolicy.MODE_OFF, ReplayGainPolicy.nextMode(ReplayGainPolicy.MODE_ALBUM), "ALBUM -> OFF");
        eq("单曲增益", ReplayGainPolicy.modeLabel(ReplayGainPolicy.MODE_TRACK), "track label");
        eq("专辑增益", ReplayGainPolicy.modeLabel(ReplayGainPolicy.MODE_ALBUM), "album label");
        eq("关闭", ReplayGainPolicy.modeLabel(ReplayGainPolicy.MODE_OFF), "off label");
        near(0f, ReplayGainPolicy.clampPreampDb(Float.NaN), 1e-6f, "clamp NaN preamp");
        near(-12f, ReplayGainPolicy.clampPreampDb(-25f), 1e-6f, "clamp min preamp");
        near(12f, ReplayGainPolicy.clampPreampDb(25f), 1e-6f, "clamp max preamp");

        // gain / peak / R128 parsing
        near(-6.42f, ReplayGainPolicy.parseGainDb("-6.42 dB"), 1e-4f, "parse -6.42 dB");
        near(1.5f, ReplayGainPolicy.parseGainDb("+1.5dB"), 1e-4f, "parse +1.5dB");
        near(-3.2f, ReplayGainPolicy.parseGainDb("-3.2"), 1e-4f, "parse raw float");
        check(Float.isNaN(ReplayGainPolicy.parseGainDb("bad")), "invalid gain NaN");
        check(Float.isNaN(ReplayGainPolicy.parseGainDb("99 dB")), "out-of-range gain NaN");
        near(0.985f, ReplayGainPolicy.parsePeak("0.985"), 1e-5f, "parse peak");
        check(Float.isNaN(ReplayGainPolicy.parsePeak("0")), "zero peak invalid");
        near(5.0f, ReplayGainPolicy.parseR128GainDb("0"), 1e-4f, "R128 0 -> +5 dB");
        near(0.0f, ReplayGainPolicy.parseR128GainDb("-1280"), 1e-4f, "R128 -1280 -> 0 dB");

        // computeLinearGain, fallback, clipping protection, summary
        Tag tag = new Tag(-6.0f, -3.0f, 0.95f, 0.90f);
        near(1.0f, ReplayGainPolicy.computeLinearGain(tag, ReplayGainPolicy.MODE_OFF, 0f, true), 1e-5f, "OFF passthrough");
        near(0.501187f, ReplayGainPolicy.computeLinearGain(tag, ReplayGainPolicy.MODE_TRACK, 0f, true), 1e-4f, "-6 dB linear");
        near(-3.0f, ReplayGainPolicy.effectiveGainDb(tag, ReplayGainPolicy.MODE_ALBUM, 0f, true), 1e-3f, "album -3 dB");

        // fallback when only track or album gain exists
        Tag trackOnly = new Tag(-4.0f, Float.NaN, 0.8f, Float.NaN);
        near(-4.0f, ReplayGainPolicy.effectiveGainDb(trackOnly, ReplayGainPolicy.MODE_ALBUM, 0f, true), 1e-3f, "album falls back to track");

        // clipping protection: +6 dB with peak 0.9 -> raw linear ~2.0, clamped to 1/0.9 = 1.1111
        Tag hot = new Tag(6.0f, Float.NaN, 0.9f, Float.NaN);
        near(1f / 0.9f, ReplayGainPolicy.computeLinearGain(hot, ReplayGainPolicy.MODE_TRACK, 0f, true), 1e-4f, "anti-clip clamps to 1/peak");
        check(ReplayGainPolicy.computeLinearGain(hot, ReplayGainPolicy.MODE_TRACK, 0f, false) > 1.9f, "no anti-clip allows boost");
        String clippedSummary = ReplayGainPolicy.formatGainSummary(hot, ReplayGainPolicy.MODE_TRACK, 0f, true);
        check(clippedSummary.contains("防削波"), "summary marks anti-clip: " + clippedSummary);
        check(ReplayGainPolicy.formatGainSummary(Tag.EMPTY, ReplayGainPolicy.MODE_TRACK, 0f, true).contains("无标签"), "empty tag summary");

        // ID3v2.4 UTF-8 extraction
        Tag id3 = ReplayGainPolicy.extractFromAudioBytes(
                buildId3v24("REPLAYGAIN_TRACK_GAIN", "-5.25 dB", "REPLAYGAIN_TRACK_PEAK", "0.972"),
                "song.mp3");
        near(-5.25f, id3.trackGainDb, 1e-4f, "ID3v2.4 track gain");
        near(0.972f, id3.trackPeak, 1e-4f, "ID3v2.4 track peak");

        // ID3v2.3 UTF-16LE with BOM extraction
        Tag id3u16 = ReplayGainPolicy.extractFromAudioBytes(
                buildId3v23Utf16("replaygain_album_gain", "+2.10 dB"),
                "song.mp3");
        near(2.10f, id3u16.albumGainDb, 1e-4f, "ID3v2.3 UTF-16 album gain");

        // FLAC Vorbis Comment extraction
        Tag flac = ReplayGainPolicy.extractFromAudioBytes(
                buildFlac("REPLAYGAIN_TRACK_GAIN=-7.50 dB", "REPLAYGAIN_ALBUM_GAIN=-6.10 dB", "REPLAYGAIN_TRACK_PEAK=0.99"),
                "lossless.flac");
        near(-7.50f, flac.trackGainDb, 1e-4f, "FLAC track gain");
        near(-6.10f, flac.albumGainDb, 1e-4f, "FLAC album gain");
        near(0.99f, flac.trackPeak, 1e-4f, "FLAC track peak");

        // Ogg Opus R128 extraction
        Tag opus = ReplayGainPolicy.extractFromAudioBytes(
                buildOggOpus("R128_TRACK_GAIN=-1536", "R128_ALBUM_GAIN=-1280"),
                "voice.opus");
        near(-1.0f, opus.trackGainDb, 1e-4f, "Opus R128 track gain");
        near(0.0f, opus.albumGainDb, 1e-4f, "Opus R128 album gain");

        // MP4/M4A freeform atom extraction
        Tag mp4 = ReplayGainPolicy.extractFromAudioBytes(
                buildMp4("replaygain_track_gain", "-4.80 dB", "replaygain_track_peak", "0.91"),
                "track.m4a");
        near(-4.80f, mp4.trackGainDb, 1e-4f, "MP4 track gain");
        near(0.91f, mp4.trackPeak, 1e-4f, "MP4 track peak");

        // malformed / empty safety
        check(!ReplayGainPolicy.extractFromAudioBytes(null, null).hasAnyGain(), "null bytes safe");
        check(!ReplayGainPolicy.extractFromAudioBytes(new byte[]{1, 2, 3}, "a.bin").hasAnyGain(), "short bytes safe");

        System.out.println("PASS ReplayGainPolicyTest (" + checks + " checks)");
    }
}
