import org.openleaf.reader.core.LocalMusicTrack;

public class LocalMusicTrackTest {
    public static void main(String[] args) {
        if (!LocalMusicTrack.isSupportedAudio("demo.flac", null))
            throw new AssertionError("flac should be supported");
        if (!LocalMusicTrack.isSupportedAudio("unknown.bin", "audio/mpeg"))
            throw new AssertionError("audio/mpeg mime should be supported");
        if (LocalMusicTrack.isSupportedAudio("readme.txt", "text/plain"))
            throw new AssertionError("txt should not be audio");
        if (!"03:45".equals(LocalMusicTrack.formatDuration(225_000L)))
            throw new AssertionError("duration format mismatch");
        if (!"1:01:05".equals(LocalMusicTrack.formatDuration(3_665_000L)))
            throw new AssertionError("hour duration format mismatch");
        LocalMusicTrack t = new LocalMusicTrack("content://a/1", "", null, "Night", 180_000L, "Moonlight.mp3", 4096, 1L);
        if (!"Moonlight".equals(t.title)) throw new AssertionError("fallback title failed: " + t.title);
        if (!"未知歌手".equals(t.artist)) throw new AssertionError("fallback artist failed");
        if (!t.matches("night") || !t.matches("moon")) throw new AssertionError("matches failed");
        LocalMusicTrack saf = new LocalMusicTrack(
                "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FAnime%2F01.flac",
                "Track 1", "Artist", "Album", 60_000L, "01.flac", 1024, 1L);
        if (!"Anime".equals(saf.folderName())) throw new AssertionError("folderName mismatch: " + saf.folderName());
        if (saf.isCueTrack()) throw new AssertionError("plain flac should not be CUE track");

        // Stage 2.3: multi-dimensional metadata + CUE virtual track
        if (LocalMusicTrack.parseYear("2024-05-01") != 2024) throw new AssertionError("parseYear failed");
        if (LocalMusicTrack.parseYear("99") != 0) throw new AssertionError("invalid year should be 0");
        if (LocalMusicTrack.parseTrackNumber("3/12") != 3) throw new AssertionError("parseTrackNumber 3/12 failed");
        if (LocalMusicTrack.parseTrackNumber("07") != 7) throw new AssertionError("parseTrackNumber 07 failed");

        LocalMusicTrack cue = new LocalMusicTrack(
                "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FLossless%2FAlbum.flac#cue=2&start=180000&end=420000",
                "Second Movement", "Soloist", "Symphony", 240_000L, "Album.flac", 50_000_000L, 2L,
                "cover.jpg", "Orchestra", 2019, 2, "Classical/Lossless");
        if (!cue.isCueTrack()) throw new AssertionError("CUE track should be detected");
        if (!"Orchestra".equals(cue.effectiveAlbumArtist())) throw new AssertionError("albumArtist mismatch");
        if (cue.year != 2019 || cue.trackNumber != 2) throw new AssertionError("year/trackNumber mismatch");
        if (!"Classical/Lossless".equals(cue.folderName())) throw new AssertionError("explicit folderPath mismatch");
        if (!cue.matches("orchestra") || !cue.matches("2019") || !cue.matches("classical"))
            throw new AssertionError("extended matches failed");
        if (!cue.subtitle().contains("(2019)") || !cue.subtitle().contains("CUE"))
            throw new AssertionError("subtitle missing year/CUE: " + cue.subtitle());
        LocalMusicTrack editedCue = cue.withEditedMetadata("Edited Movement", "Edited Soloist", "Edited Symphony");
        if (!editedCue.isCueTrack() || !"Edited Movement".equals(editedCue.title)
                || !"Edited Soloist".equals(editedCue.artist) || !"Edited Symphony".equals(editedCue.album))
            throw new AssertionError("CUE index metadata edit failed");
        if (!cue.uri.equals(editedCue.uri) || cue.durationMs != editedCue.durationMs
                || cue.sizeBytes != editedCue.sizeBytes || cue.year != editedCue.year
                || cue.trackNumber != editedCue.trackNumber || !cue.folderPath.equals(editedCue.folderPath)
                || !cue.coverName.equals(editedCue.coverName) || !cue.albumArtist.equals(editedCue.albumArtist))
            throw new AssertionError("CUE metadata edit must preserve clip and grouping fields");

        LocalMusicTrack cueFallbackFolder = new LocalMusicTrack(
                "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FJazz%2FCD.ape#cue=1&start=0",
                "Intro", "Band", "Live", 120_000L, "CD.ape", 1024, 3L);
        if (!"Jazz".equals(cueFallbackFolder.folderName()))
            throw new AssertionError("CUE fallback folderName mismatch: " + cueFallbackFolder.folderName());

        System.out.println("LocalMusicTrackTest PASS");
    }
}
