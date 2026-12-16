import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.openleaf.reader.core.LocalM3u;

public class LocalM3uTest {
    private static LocalM3u.Result parse(String text) throws IOException {
        return LocalM3u.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }
    private static void require(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        LocalM3u.Result m = parse("\ufeff#EXTM3U\r\n#EXTINF:8,Song\r\n./音乐/A.MP3\nsub\\b.flac\n音乐/A.MP3\n../no.mp3\n/a.mp3\nhttps://example.org/a.mp3\nC:\\a.mp3\ncontent://a/t.mp3\nno.txt\n");
        require(m.paths.equals(Arrays.asList("音乐/A.MP3", "sub/b.flac", "音乐/A.MP3")) && m.skipped == 6);
        require(parse("#EXTM3U\n#EXT-X-TARGETDURATION:10\na.mp3").hls);
        require(parse("  \n#ignored\n").paths.isEmpty());
        try { LocalM3u.parse(new ByteArrayInputStream(new byte[]{(byte) 0xff})); throw new AssertionError(); }
        catch (IOException expected) { }
        try { LocalM3u.parse(new ByteArrayInputStream(new byte[LocalM3u.MAX_BYTES + 1])); throw new AssertionError(); }
        catch (IOException expected) { }
        String exported = LocalM3u.format(Arrays.asList("Alpha.wav", "Beta.mp3\n#EXT-X-FAKE", null, "  ", "#comment.mp3", "Gamma.flac"));
        LocalM3u.Result roundTrip = parse(exported);
        require(!roundTrip.hls && roundTrip.paths.equals(Arrays.asList("Alpha.wav", "Gamma.flac")));
        require(LocalM3u.format(null).equals("#EXTM3U\n"));
        System.out.println("PASS local M3U order, repeats, relative paths, rejects URLs and HLS, UTF-8, limit and format export");
    }
}
