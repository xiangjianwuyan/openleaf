import org.openleaf.reader.core.CueSheetParser;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

public class CueSheetParserTest {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void checkEq(Object expected, Object actual, String msg) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL: " + msg + " expected=" + expected + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        testIsCueFile();
        testParseTimestampMs();
        testDecodeBytesUtf8AndGb18030();
        testParseSingleFileCue();
        testParseMultiFileCue();
        testResolveReferencedAudio();
        testClipUriRoundTrip();
        testMalformedInputs();
        System.out.println("CueSheetParserTest PASS (" + checks + " checks)");
    }

    private static void testIsCueFile() {
        check(CueSheetParser.isCueFile("Album.cue"), "lowercase .cue");
        check(CueSheetParser.isCueFile("CDImage.CUE"), "uppercase .CUE");
        check(!CueSheetParser.isCueFile(".cue"), "bare .cue rejected");
        check(!CueSheetParser.isCueFile("track.flac"), "flac not cue");
        check(!CueSheetParser.isCueFile(null), "null not cue");
    }

    private static void testParseTimestampMs() {
        checkEq(0L, CueSheetParser.parseTimestampMs("00:00:00"), "zero timestamp");
        checkEq(225_000L, CueSheetParser.parseTimestampMs("03:45:00"), "3m45s");
        // 75 frames = 1000ms -> 37.5 frames = 500ms; 15 frames = 200ms
        checkEq(61_200L, CueSheetParser.parseTimestampMs("01:01:15"), "1m1s15f");
        checkEq(6_000_000L, CueSheetParser.parseTimestampMs("100:00:00"), "100 minutes allowed");
        checkEq(-1L, CueSheetParser.parseTimestampMs("01:60:00"), "sec >= 60 invalid");
        checkEq(-1L, CueSheetParser.parseTimestampMs("01:00:75"), "frames >= 75 invalid");
        checkEq(-1L, CueSheetParser.parseTimestampMs("bad"), "non-numeric invalid");
        checkEq(-1L, CueSheetParser.parseTimestampMs(null), "null invalid");
    }

    private static void testDecodeBytesUtf8AndGb18030() {
        String sample = "TITLE \"叶惠美\"\nPERFORMER \"周杰伦\"\n";
        byte[] utf8 = sample.getBytes(StandardCharsets.UTF_8);
        checkEq(sample, CueSheetParser.decodeBytes(utf8), "plain UTF-8");

        byte[] bomUtf8 = new byte[utf8.length + 3];
        bomUtf8[0] = (byte) 0xEF;
        bomUtf8[1] = (byte) 0xBB;
        bomUtf8[2] = (byte) 0xBF;
        System.arraycopy(utf8, 0, bomUtf8, 3, utf8.length);
        checkEq(sample, CueSheetParser.decodeBytes(bomUtf8), "UTF-8 BOM stripped");

        byte[] gb = sample.getBytes(Charset.forName("GB18030"));
        checkEq(sample, CueSheetParser.decodeBytes(gb), "GB18030 fallback");

        checkEq("", CueSheetParser.decodeBytes(null), "null bytes");
        checkEq("", CueSheetParser.decodeBytes(new byte[0]), "empty bytes");
    }

    private static void testParseSingleFileCue() {
        String cue = ""
                + "REM GENRE Pop\n"
                + "REM DATE 2003\n"
                + "PERFORMER \"周杰伦\"\n"
                + "TITLE \"叶惠美\"\n"
                + "FILE \"Jay - Ye Hui Mei.wav\" WAVE\n"
                + "  TRACK 01 AUDIO\n"
                + "    TITLE \"以父之名\"\n"
                + "    PERFORMER \"周杰伦\"\n"
                + "    INDEX 01 00:00:00\n"
                + "  TRACK 02 AUDIO\n"
                + "    TITLE \"懦夫\"\n"
                + "    INDEX 00 05:39:00\n"
                + "    INDEX 01 05:42:00\n"
                + "  TRACK 03 AUDIO\n"
                + "    TITLE \"晴天\"\n"
                + "    PERFORMER \"周杰伦 (Feat. Chorus)\"\n"
                + "    INDEX 01 09:20:30\n";

        CueSheetParser.Sheet sheet = CueSheetParser.parse(cue, 870_000L);
        check(!sheet.isEmpty(), "sheet non-empty");
        checkEq("叶惠美", sheet.album, "album title");
        checkEq("周杰伦", sheet.albumArtist, "album artist");
        checkEq(2003, sheet.year, "year");
        checkEq("Pop", sheet.genre, "genre");
        checkEq(3, sheet.tracks.size(), "track count");

        CueSheetParser.Track t1 = sheet.tracks.get(0);
        checkEq(1, t1.trackNumber, "t1 num");
        checkEq("以父之名", t1.title, "t1 title");
        checkEq("周杰伦", t1.performer, "t1 performer");
        checkEq("Jay - Ye Hui Mei.wav", t1.fileName, "t1 fileName");
        checkEq(0L, t1.startMs, "t1 start");
        checkEq(342_000L, t1.endMs, "t1 end = t2 index 01");
        checkEq(342_000L, t1.durationMs, "t1 duration");

        CueSheetParser.Track t2 = sheet.tracks.get(1);
        checkEq(2, t2.trackNumber, "t2 num");
        checkEq("懦夫", t2.title, "t2 title");
        checkEq("周杰伦", t2.performer, "t2 inherits sheet performer");
        checkEq(342_000L, t2.startMs, "t2 start uses INDEX 01 not INDEX 00");
        checkEq(560_400L, t2.endMs, "t2 end = 09:20:30");

        CueSheetParser.Track t3 = sheet.tracks.get(2);
        checkEq(3, t3.trackNumber, "t3 num");
        checkEq("周杰伦 (Feat. Chorus)", t3.performer, "t3 custom performer");
        checkEq(560_400L, t3.startMs, "t3 start");
        checkEq(870_000L, t3.endMs, "t3 end uses totalDurationMs");
        checkEq(870_000L - 560_400L, t3.durationMs, "t3 duration");
    }

    private static void testParseMultiFileCue() {
        String cue = ""
                + "TITLE \"Multi\"\n"
                + "FILE \"01.flac\" WAVE\n"
                + "  TRACK 01 AUDIO\n"
                + "    TITLE \"Part A\"\n"
                + "    INDEX 01 00:00:00\n"
                + "FILE \"02.flac\" WAVE\n"
                + "  TRACK 02 AUDIO\n"
                + "    TITLE \"Part B\"\n"
                + "    INDEX 01 00:00:00\n";
        CueSheetParser.Sheet sheet = CueSheetParser.parse(cue, 0L);
        checkEq(2, sheet.tracks.size(), "multi-file track count");
        checkEq(-1L, sheet.tracks.get(0).endMs, "different next file leaves endMs=-1");
        checkEq("02.flac", sheet.tracks.get(1).fileName, "second track fileName");
    }

    private static void testResolveReferencedAudio() {
        java.util.List<String> siblings = Arrays.asList("Album.flac", "Bonus.mp3");
        checkEq("Album.flac", CueSheetParser.resolveReferencedAudio("Album.flac", siblings), "exact match");
        checkEq("Album.flac", CueSheetParser.resolveReferencedAudio("C:\\rips\\ALBUM.WAV", siblings), "stem fallback wav->flac");
        checkEq(null, CueSheetParser.resolveReferencedAudio("Missing.wav", siblings), "missing returns null");
        checkEq(null, CueSheetParser.resolveReferencedAudio("Album.flac", Collections.emptyList()), "empty siblings");
    }

    private static void testClipUriRoundTrip() {
        String base = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FAlbum.flac";
        String clipUri = CueSheetParser.buildClipUri(base, 3, 560_400L, 870_000L);
        check(clipUri.startsWith(base + "#cue=3"), "clip uri format");
        CueSheetParser.ClipSpec spec = CueSheetParser.parseClipUri(clipUri);
        check(spec != null, "parse clip uri");
        checkEq(base, spec.baseUri, "roundtrip baseUri");
        checkEq(3, spec.trackNumber, "roundtrip trackNumber");
        checkEq(560_400L, spec.startMs, "roundtrip startMs");
        checkEq(870_000L, spec.endMs, "roundtrip endMs");
        checkEq(base, CueSheetParser.stripClipFragment(clipUri), "stripClipFragment");

        // Open-ended clip (endMs <= 0)
        String openUri = CueSheetParser.buildClipUri(base, 10, 120_000L, -1L);
        CueSheetParser.ClipSpec openSpec = CueSheetParser.parseClipUri(openUri);
        check(openSpec != null, "open-ended clip parses");
        checkEq(-1L, openSpec.endMs, "open-ended endMs = -1");

        // Non-clip URI
        checkEq(null, CueSheetParser.parseClipUri(base), "plain URI returns null");
        checkEq(base, CueSheetParser.stripClipFragment(base), "strip on plain URI is no-op");
    }

    private static void testMalformedInputs() {
        check(CueSheetParser.parse(null, 0L).isEmpty(), "null cue");
        check(CueSheetParser.parse("", 0L).isEmpty(), "empty cue");
        check(CueSheetParser.parse("TITLE \"No Tracks\"\nFILE \"a.flac\" WAVE\n", 0L).isEmpty(), "no tracks");
        checkEq(null, CueSheetParser.parseClipUri("file:///a.flac#cue=0&start=10"), "track 0 rejected");
        checkEq(null, CueSheetParser.parseClipUri("file:///a.flac#cue=1&start=100&end=50"), "end<=start rejected");
        checkEq(null, CueSheetParser.parseClipUri("file:///a.flac#cue=abc&start=0"), "non-int rejected");
    }
}
