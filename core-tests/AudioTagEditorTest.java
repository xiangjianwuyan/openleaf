import org.openleaf.reader.core.AudioTagEditor;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class AudioTagEditorTest {
    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("PASS: " + name);
    }

    private static byte[] minimalMp3() {
        // Minimal fake MPEG frame sync bytes
        return new byte[]{(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00, 0x11, 0x22, 0x33, 0x44};
    }

    private static byte[] minimalFlac() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write('f'); out.write('L'); out.write('a'); out.write('C');
        // STREAMINFO block (type 0, last=1, length=34)
        out.write(0x80);
        out.write(0); out.write(0); out.write(34);
        for (int i = 0; i < 34; i++) out.write(i & 0xFF);
        // Fake audio frame tail
        out.write(0x55); out.write(0x66); out.write(0x77);
        return out.toByteArray();
    }

    private static byte[] minimalMp4WithLyrics(String title, String lyrics) {
        ByteArrayOutputStream lyrData = box("data", concat(new byte[8], lyrics.getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream lyrAtom = box("\u00A9lyr", lyrData.toByteArray());
        ByteArrayOutputStream namData = box("data", concat(new byte[8], title.getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream namAtom = box("\u00A9nam", namData.toByteArray());
        ByteArrayOutputStream ilst = box("ilst", concat(namAtom.toByteArray(), lyrAtom.toByteArray()));
        ByteArrayOutputStream meta = box("meta", concat(new byte[4], ilst.toByteArray()));
        ByteArrayOutputStream udta = box("udta", meta.toByteArray());
        ByteArrayOutputStream moov = box("moov", udta.toByteArray());
        ByteArrayOutputStream ftyp = box("ftyp", "M4A \0\0\0\0".getBytes(StandardCharsets.ISO_8859_1));
        return concat(ftyp.toByteArray(), moov.toByteArray());
    }

    private static ByteArrayOutputStream box(String type, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int size = 8 + body.length;
        out.write((size >> 24) & 0xFF);
        out.write((size >> 16) & 0xFF);
        out.write((size >> 8) & 0xFF);
        out.write(size & 0xFF);
        byte[] tb = type.getBytes(StandardCharsets.ISO_8859_1);
        out.write(tb, 0, 4);
        out.write(body, 0, body.length);
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    public static void main(String[] args) {
        // 1. MP3 write + read roundtrip (including Chinese UTF-16 & LRC lyrics)
        byte[] mp3 = minimalMp3();
        AudioTagEditor.TagData inMp3 = new AudioTagEditor.TagData(
                "青花瓷", "周杰伦", "我很忙", "[00:01.00]素胚勾勒出青花\n[00:05.00]笔锋浓转淡");
        AudioTagEditor.WriteResult wrMp3 = AudioTagEditor.writeTags(mp3, "test.mp3", inMp3);
        check(wrMp3.ok && "mp3".equals(wrMp3.format) && wrMp3.bytes != null, "mp3 write ok");
        AudioTagEditor.TagData outMp3 = AudioTagEditor.readTags(wrMp3.bytes, "test.mp3");
        check("青花瓷".equals(outMp3.title), "mp3 title roundtrip");
        check("周杰伦".equals(outMp3.artist), "mp3 artist roundtrip");
        check("我很忙".equals(outMp3.album), "mp3 album roundtrip");
        check(outMp3.lyrics.contains("素胚勾勒出青花"), "mp3 USLT lyrics roundtrip");
        // Audio tail preserved
        int n = wrMp3.bytes.length;
        check(wrMp3.bytes[n - 1] == 0x44 && wrMp3.bytes[n - 2] == 0x33, "mp3 audio tail preserved");

        // 2. FLAC write + read roundtrip
        byte[] flac = minimalFlac();
        AudioTagEditor.TagData inFlac = new AudioTagEditor.TagData(
                "夜曲", "周杰伦", "十一月的萧邦", "[00:02.00]一群嗜血的蚂蚁");
        AudioTagEditor.WriteResult wrFlac = AudioTagEditor.writeTags(flac, "test.flac", inFlac);
        check(wrFlac.ok && "flac".equals(wrFlac.format) && wrFlac.bytes != null, "flac write ok");
        AudioTagEditor.TagData outFlac = AudioTagEditor.readTags(wrFlac.bytes, "test.flac");
        check("夜曲".equals(outFlac.title) && "周杰伦".equals(outFlac.artist) && "十一月的萧邦".equals(outFlac.album), "flac meta roundtrip");
        check(outFlac.lyrics.contains("一群嗜血的蚂蚁"), "flac LYRICS roundtrip");
        int fn = wrFlac.bytes.length;
        check(wrFlac.bytes[fn - 1] == 0x77 && wrFlac.bytes[fn - 2] == 0x66, "flac audio tail preserved");

        // 3. MP4/M4A read-only embedded lyrics + unsupported write
        byte[] mp4 = minimalMp4WithLyrics("晴天", "[00:03.00]故事的小黄花");
        AudioTagEditor.TagData outMp4 = AudioTagEditor.readTags(mp4, "song.m4a");
        check("晴天".equals(outMp4.title), "mp4 title read");
        check(outMp4.lyrics.contains("故事的小黄花"), "mp4 ©lyr lyrics read");
        AudioTagEditor.WriteResult wrMp4 = AudioTagEditor.writeTags(mp4, "song.m4a", inFlac);
        check(!wrMp4.ok && "mp4".equals(wrMp4.format), "mp4 write returns unsupported cleanly");

        System.out.println("AudioTagEditorTest: ALL PASS");
    }
}
