package org.openleaf.reader.core;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-JVM CUE sheet parser and virtual clip-URI codec (Stage 2.3).
 *
 * <p>Parses lossless whole-album {@code .cue} sheets ({@code FLAC/APE/WAV + .cue})
 * into virtual track entries playable via Media3 {@code ClippingConfiguration}
 * with zero extra decoder dependencies.</p>
 */
public final class CueSheetParser {
    private static final String CUE_FRAGMENT_PREFIX = "#cue=";

    private CueSheetParser() {}

    public static final class Sheet {
        public final String album;
        public final String albumArtist;
        public final int year;
        public final String genre;
        public final List<Track> tracks;

        public Sheet(String album, String albumArtist, int year, String genre, List<Track> tracks) {
            this.album = album == null ? "" : album;
            this.albumArtist = albumArtist == null ? "" : albumArtist;
            this.year = Math.max(0, year);
            this.genre = genre == null ? "" : genre;
            this.tracks = tracks == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(tracks));
        }

        public boolean isEmpty() {
            return tracks.isEmpty();
        }
    }

    public static final class Track {
        public final int trackNumber;
        public final String title;
        public final String performer;
        public final String fileName;
        public final long startMs;
        /** Exclusive end position in milliseconds, or {@code -1L} for end-of-source. */
        public final long endMs;
        public final long durationMs;

        public Track(int trackNumber, String title, String performer, String fileName,
                     long startMs, long endMs, long durationMs) {
            this.trackNumber = Math.max(1, trackNumber);
            this.title = title == null ? "" : title;
            this.performer = performer == null ? "" : performer;
            this.fileName = fileName == null ? "" : fileName;
            this.startMs = Math.max(0L, startMs);
            this.endMs = endMs > this.startMs ? endMs : -1L;
            this.durationMs = Math.max(0L, durationMs);
        }
    }

    public static final class ClipSpec {
        public final String baseUri;
        public final int trackNumber;
        public final long startMs;
        /** Exclusive end position in milliseconds, or {@code -1L} for end-of-source. */
        public final long endMs;

        public ClipSpec(String baseUri, int trackNumber, long startMs, long endMs) {
            this.baseUri = baseUri;
            this.trackNumber = trackNumber;
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    public static boolean isCueFile(String fileName) {
        if (fileName == null) return false;
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        return lower.endsWith(".cue") && lower.length() > 4;
    }

    /** Decode raw .cue bytes: honors UTF-8/UTF-16 BOM, else strict UTF-8 with GB18030 fallback. */
    public static String decodeBytes(byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        int offset = 0;
        if (raw.length >= 3
                && (raw[0] & 0xFF) == 0xEF
                && (raw[1] & 0xFF) == 0xBB
                && (raw[2] & 0xFF) == 0xBF) {
            return new String(raw, 3, raw.length - 3, StandardCharsets.UTF_8);
        }
        if (raw.length >= 2) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            if (b0 == 0xFF && b1 == 0xFE) {
                return new String(raw, 2, raw.length - 2, StandardCharsets.UTF_16LE);
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return new String(raw, 2, raw.length - 2, StandardCharsets.UTF_16BE);
            }
        }
        CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return utf8.decode(ByteBuffer.wrap(raw, offset, raw.length - offset)).toString();
        } catch (CharacterCodingException ignored) {
            Charset fallback;
            try {
                fallback = Charset.forName("GB18030");
            } catch (Exception e) {
                fallback = StandardCharsets.ISO_8859_1;
            }
            return new String(raw, offset, raw.length - offset, fallback);
        }
    }

    public static Sheet parseBytes(byte[] raw, long totalDurationMs) {
        return parse(decodeBytes(raw), totalDurationMs);
    }

    public static Sheet parse(String text) {
        return parse(text, -1L);
    }

    public static Sheet parse(String text, long totalDurationMs) {
        if (text == null || text.isEmpty()) {
            return new Sheet("", "", 0, "", Collections.emptyList());
        }
        if (text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

        String sheetTitle = "";
        String sheetPerformer = "";
        int sheetYear = 0;
        String sheetGenre = "";
        String currentFile = "";

        List<DraftTrack> drafts = new ArrayList<>();
        DraftTrack current = null;
        boolean ignoreCurrentTrack = false;

        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            String upper = line.toUpperCase(Locale.ROOT);
            if (upper.startsWith("REM ")) {
                String remBody = line.substring(4).trim();
                String remUpper = remBody.toUpperCase(Locale.ROOT);
                if (remUpper.startsWith("DATE ")) {
                    int parsedYear = parseYear(unquote(remBody.substring(5).trim()));
                    if (parsedYear > 0) sheetYear = parsedYear;
                } else if (remUpper.startsWith("GENRE ")) {
                    String g = unquote(remBody.substring(6).trim());
                    if (!g.isEmpty()) sheetGenre = g;
                }
                continue;
            }

            if (upper.startsWith("FILE ")) {
                String parsedFile = parseFileDirective(line.substring(5).trim());
                if (!parsedFile.isEmpty()) {
                    currentFile = parsedFile;
                }
                continue;
            }

            if (upper.startsWith("TRACK ")) {
                if (current != null) {
                    drafts.add(current);
                    current = null;
                }
                ignoreCurrentTrack = false;
                String[] parts = line.substring(6).trim().split("\\s+");
                if (parts.length >= 2 && "AUDIO".equalsIgnoreCase(parts[1])) {
                    int num = parsePositiveInt(parts[0]);
                    if (num > 0) {
                        current = new DraftTrack(num, currentFile);
                    } else {
                        ignoreCurrentTrack = true;
                    }
                } else {
                    ignoreCurrentTrack = true;
                }
                continue;
            }

            if (upper.startsWith("TITLE ")) {
                String val = unquote(line.substring(6).trim());
                if (current != null) {
                    current.title = val;
                } else if (!ignoreCurrentTrack) {
                    sheetTitle = val;
                }
                continue;
            }

            if (upper.startsWith("PERFORMER ")) {
                String val = unquote(line.substring(10).trim());
                if (current != null) {
                    current.performer = val;
                } else if (!ignoreCurrentTrack) {
                    sheetPerformer = val;
                }
                continue;
            }

            if (upper.startsWith("INDEX ") && current != null) {
                String[] parts = line.substring(6).trim().split("\\s+");
                if (parts.length >= 2) {
                    long ms = parseTimestampMs(parts[1]);
                    if (ms >= 0L) {
                        if ("01".equals(parts[0]) || "1".equals(parts[0])) {
                            current.index01Ms = ms;
                        } else if ("00".equals(parts[0]) || "0".equals(parts[0])) {
                            current.index00Ms = ms;
                        }
                    }
                }
            }
        }
        if (current != null) {
            drafts.add(current);
        }

        List<DraftTrack> valid = new ArrayList<>();
        for (DraftTrack d : drafts) {
            if (d.index01Ms >= 0L) valid.add(d);
        }

        List<Track> tracks = new ArrayList<>(valid.size());
        for (int i = 0; i < valid.size(); i++) {
            DraftTrack d = valid.get(i);
            long startMs = d.index01Ms;
            long endMs = -1L;
            if (i + 1 < valid.size() && sameFileRef(d.fileName, valid.get(i + 1).fileName)) {
                long nextStart = valid.get(i + 1).index01Ms;
                if (nextStart > startMs) {
                    endMs = nextStart;
                }
            } else if (totalDurationMs > startMs) {
                endMs = totalDurationMs;
            }
            long durationMs = endMs > startMs ? (endMs - startMs) : 0L;
            String title = d.title.isEmpty()
                    ? String.format(Locale.US, "Track %02d", d.trackNumber)
                    : d.title;
            String performer = d.performer.isEmpty() ? sheetPerformer : d.performer;
            tracks.add(new Track(d.trackNumber, title, performer, d.fileName, startMs, endMs, durationMs));
        }

        return new Sheet(sheetTitle, sheetPerformer, sheetYear, sheetGenre, tracks);
    }

    /**
     * Parses CUE timestamp {@code MM:SS:FF} (75 CD frames per second).
     * Returns {@code -1L} if malformed.
     */
    public static long parseTimestampMs(String raw) {
        if (raw == null) return -1L;
        String s = raw.trim();
        String[] parts = s.split(":");
        if (parts.length != 3) return -1L;
        try {
            long min = Long.parseLong(parts[0]);
            long sec = Long.parseLong(parts[1]);
            long frames = Long.parseLong(parts[2]);
            if (min < 0 || sec < 0 || sec >= 60 || frames < 0 || frames >= 75) return -1L;
            return min * 60_000L + sec * 1_000L + Math.round(frames * 1000.0 / 75.0);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    /** Strips quotes and directory prefixes from a CUE FILE directive value. */
    public static String normalizeFileRef(String fileRef) {
        if (fileRef == null) return "";
        String s = unquote(fileRef.trim());
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0 && slash + 1 < s.length()) {
            s = s.substring(slash + 1);
        }
        return s.trim();
    }

    /**
     * Matches a CUE {@code FILE} reference against audio filenames in the same directory.
     * Supports exact case-insensitive match first, then same-stem fallback (e.g. {@code Album.wav}
     * in CUE matching {@code Album.flac} or {@code Album.ape}).
     */
    public static String resolveReferencedAudio(String cueFileRef, Collection<String> siblingAudioNames) {
        if (siblingAudioNames == null || siblingAudioNames.isEmpty()) return null;
        String target = normalizeFileRef(cueFileRef);
        if (target.isEmpty()) return null;
        for (String cand : siblingAudioNames) {
            if (cand != null && cand.equalsIgnoreCase(target)) {
                return cand;
            }
        }
        String targetStem = stripExt(target);
        if (targetStem.isEmpty()) return null;
        for (String cand : siblingAudioNames) {
            if (cand != null && stripExt(cand).equalsIgnoreCase(targetStem)) {
                return cand;
            }
        }
        return null;
    }

    /** Builds a deterministic virtual track URI for Media3 ClippingConfiguration playback. */
    public static String buildClipUri(String baseAudioUri, int trackNumber, long startMs, long endMs) {
        String base = stripClipFragment(baseAudioUri);
        if (base.isEmpty()) return "";
        int num = Math.max(1, trackNumber);
        long start = Math.max(0L, startMs);
        StringBuilder sb = new StringBuilder(base.length() + 40);
        sb.append(base).append(CUE_FRAGMENT_PREFIX).append(num).append("&start=").append(start);
        if (endMs > start) {
            sb.append("&end=").append(endMs);
        }
        return sb.toString();
    }

    /** Parses a virtual CUE track URI back into its base audio URI and clip bounds, or {@code null}. */
    public static ClipSpec parseClipUri(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) return null;
        int idx = rawUri.lastIndexOf(CUE_FRAGMENT_PREFIX);
        if (idx <= 0) return null;
        String base = rawUri.substring(0, idx);
        String frag = rawUri.substring(idx + 1); // cue=...&start=...[&end=...]
        int trackNumber = -1;
        long startMs = -1L;
        long endMs = -1L;
        for (String kv : frag.split("&")) {
            int eq = kv.indexOf('=');
            if (eq <= 0 || eq + 1 >= kv.length()) continue;
            String k = kv.substring(0, eq);
            String v = kv.substring(eq + 1);
            try {
                if ("cue".equals(k)) trackNumber = Integer.parseInt(v);
                else if ("start".equals(k)) startMs = Long.parseLong(v);
                else if ("end".equals(k)) endMs = Long.parseLong(v);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        if (trackNumber <= 0 || startMs < 0L) return null;
        if (endMs > 0L && endMs <= startMs) return null;
        return new ClipSpec(base, trackNumber, startMs, endMs > 0L ? endMs : -1L);
    }

    /** Returns the underlying audio URI with any {@code #cue=...} fragment removed. */
    public static String stripClipFragment(String rawUri) {
        if (rawUri == null) return "";
        int idx = rawUri.lastIndexOf(CUE_FRAGMENT_PREFIX);
        return idx > 0 ? rawUri.substring(0, idx) : rawUri;
    }

    private static final class DraftTrack {
        final int trackNumber;
        final String fileName;
        String title = "";
        String performer = "";
        long index00Ms = -1L;
        long index01Ms = -1L;

        DraftTrack(int trackNumber, String fileName) {
            this.trackNumber = trackNumber;
            this.fileName = fileName == null ? "" : fileName;
        }
    }

    private static String parseFileDirective(String rest) {
        if (rest.isEmpty()) return "";
        if (rest.charAt(0) == '"') {
            int close = rest.indexOf('"', 1);
            if (close > 1) return normalizeFileRef(rest.substring(1, close));
        }
        int sp = rest.indexOf(' ');
        String token = sp > 0 ? rest.substring(0, sp) : rest;
        return normalizeFileRef(token);
    }

    private static String unquote(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() >= 2 && ((t.startsWith("\"") && t.endsWith("\""))
                || (t.startsWith("'") && t.endsWith("'")))) {
            return t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    private static int parsePositiveInt(String s) {
        try {
            int n = Integer.parseInt(s.trim());
            return n > 0 ? n : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static int parseYear(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        for (int i = 0; i + 4 <= raw.length(); i++) {
            if (isDigit(raw.charAt(i)) && isDigit(raw.charAt(i + 1))
                    && isDigit(raw.charAt(i + 2)) && isDigit(raw.charAt(i + 3))) {
                int y = Integer.parseInt(raw.substring(i, i + 4));
                if (y >= 1000 && y <= 2999) return y;
            }
        }
        return 0;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean sameFileRef(String a, String b) {
        return normalizeFileRef(a).equalsIgnoreCase(normalizeFileRef(b));
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0, dot) : name).trim();
    }
}
