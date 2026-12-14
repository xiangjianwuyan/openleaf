package org.openleaf.reader.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** UTF-8 local audio playlists; never resolves URLs or paths outside the selected directory. */
public final class LocalM3u {
    public static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_TRACKS = 1000;
    private LocalM3u() { }

    public static final class Result {
        public final List<String> paths;
        public final int skipped;
        public final boolean hls;
        private Result(List<String> paths, int skipped, boolean hls) {
            this.paths = Collections.unmodifiableList(paths);
            this.skipped = skipped;
            this.hls = hls;
        }
    }

    public static Result parse(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int n; (n = in.read(buffer)) != -1; ) {
            if (n > MAX_BYTES - bytes.size()) throw new IOException("Playlist too large");
            bytes.write(buffer, 0, n);
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        if (text.startsWith("\ufeff")) text = text.substring(1);
        List<String> paths = new ArrayList<>();
        int skipped = 0;
        for (String raw : text.split("\\r\\n|\\n|\\r")) {
            String line = raw.trim();
            if (line.startsWith("#EXT-X-")) return new Result(Collections.emptyList(), 0, true);
            if (line.isEmpty() || line.startsWith("#")) continue;
            String path = relativeAudio(line);
            if (path == null || paths.size() >= MAX_TRACKS) skipped++;
            else paths.add(path);
        }
        return new Result(paths, skipped, false);
    }

    /** Formats local display names into a UTF-8 M3U playlist; strips line breaks to prevent directive injection. */
    public static String format(List<String> trackNames) {
        StringBuilder out = new StringBuilder("#EXTM3U\n");
        if (trackNames == null) return out.toString();
        int written = 0;
        for (String raw : trackNames) {
            if (written >= MAX_TRACKS) break;
            if (raw == null) continue;
            String clean = raw.replace('\r', ' ').replace('\n', ' ').trim();
            if (clean.isEmpty() || clean.startsWith("#")) continue;
            out.append(clean).append('\n');
            written++;
        }
        return out.toString();
    }

    private static String relativeAudio(String line) {
        String path = line.replace('\\', '/');
        while (path.startsWith("./")) path = path.substring(2);
        if (path.length() > 1024 || path.indexOf(':') >= 0 || path.chars().anyMatch(Character::isISOControl)) return null;
        String[] segments = path.split("/", -1);
        if (segments.length > 12) return null;
        for (String part : segments) if (part.isEmpty() || part.equals(".") || part.equals("..")) return null;
        int dot = path.lastIndexOf('.');
        if (dot < 0) return null;
        switch (path.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "mp3": case "m4a": case "m4b": case "aac": case "wav": case "ogg":
            case "opus": case "flac": case "amr": case "wma": case "aiff": case "alac": return path;
            default: return null;
        }
    }
}
