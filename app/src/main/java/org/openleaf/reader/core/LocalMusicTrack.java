package org.openleaf.reader.core;

import java.util.Locale;

/**
 * 0.68.0 本地音乐库曲目与元数据模型（纯核心，无 Android 依赖）。
 */
public final class LocalMusicTrack {
    public final String uri;
    public final String title;
    public final String artist;
    public final String album;
    public final long durationMs;
    public final String fileName;
    public final long sizeBytes;
    public final long addedAtMs;
    /** CoverFiles 缓存名（UUID.jpg）；空表示无封面，由 RN 回退色块。 */
    public final String coverName;
    /** 2.3 多维索引字段：专辑艺术家（空时回退 artist）、年份（0 表示未知）、曲目号、显式文件夹名。 */
    public final String albumArtist;
    public final int year;
    public final int trackNumber;
    public final String folderPath;

    public LocalMusicTrack(String uri, String title, String artist, String album,
                           long durationMs, String fileName, long sizeBytes, long addedAtMs) {
        this(uri, title, artist, album, durationMs, fileName, sizeBytes, addedAtMs, null, null, 0, 0, null);
    }

    public LocalMusicTrack(String uri, String title, String artist, String album,
                           long durationMs, String fileName, long sizeBytes, long addedAtMs, String coverName) {
        this(uri, title, artist, album, durationMs, fileName, sizeBytes, addedAtMs, coverName, null, 0, 0, null);
    }

    public LocalMusicTrack(String uri, String title, String artist, String album,
                           long durationMs, String fileName, long sizeBytes, long addedAtMs,
                           String coverName, String albumArtist, int year, int trackNumber, String folderPath) {
        this.uri = uri == null ? "" : uri;
        this.fileName = fileName == null ? "" : fileName;
        this.coverName = coverName == null ? "" : coverName;
        String cleanTitle = title == null ? "" : title.trim();
        this.title = cleanTitle.isEmpty() ? fallbackTitle(this.fileName) : cleanTitle;
        String cleanArtist = artist == null ? "" : artist.trim();
        this.artist = cleanArtist.isEmpty() ? "未知歌手" : cleanArtist;
        String cleanAlbum = album == null ? "" : album.trim();
        this.album = cleanAlbum.isEmpty() ? "未知专辑" : cleanAlbum;
        String cleanAlbumArtist = albumArtist == null ? "" : albumArtist.trim();
        this.albumArtist = cleanAlbumArtist.isEmpty() ? this.artist : cleanAlbumArtist;
        this.year = (year >= 1000 && year <= 2999) ? year : 0;
        this.trackNumber = Math.max(0, trackNumber);
        this.folderPath = folderPath == null ? "" : folderPath.trim();
        this.durationMs = Math.max(0L, durationMs);
        this.sizeBytes = Math.max(0L, sizeBytes);
        this.addedAtMs = addedAtMs;
    }

    public boolean isCueTrack() {
        return CueSheetParser.parseClipUri(uri) != null;
    }

    /** Returns an index-only metadata edit while retaining the source and grouping fields. */
    public LocalMusicTrack withEditedMetadata(String title, String artist, String album) {
        return new LocalMusicTrack(uri, title, artist, album, durationMs, fileName, sizeBytes,
                addedAtMs, coverName, albumArtist, year, trackNumber, folderPath);
    }

    public String effectiveAlbumArtist() {
        return albumArtist.isEmpty() ? artist : albumArtist;
    }

    public static int parseYear(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        for (int i = 0; i + 4 <= raw.length(); i++) {
            char c0 = raw.charAt(i), c1 = raw.charAt(i + 1), c2 = raw.charAt(i + 2), c3 = raw.charAt(i + 3);
            if (c0 >= '0' && c0 <= '9' && c1 >= '0' && c1 <= '9'
                    && c2 >= '0' && c2 <= '9' && c3 >= '0' && c3 <= '9') {
                int y = Integer.parseInt(raw.substring(i, i + 4));
                if (y >= 1000 && y <= 2999) return y;
            }
        }
        return 0;
    }

    public static int parseTrackNumber(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0;
        String s = raw.trim();
        int slash = s.indexOf('/');
        if (slash > 0) s = s.substring(0, slash).trim();
        try {
            int n = Integer.parseInt(s);
            return Math.max(0, n);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static boolean isSupportedAudio(String name, String mime) {
        if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/")) return true;
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot < 0 || dot == lower.length() - 1) return false;
        String ext = lower.substring(dot + 1);
        return "mp3".equals(ext) || "flac".equals(ext) || "wav".equals(ext)
                || "m4a".equals(ext) || "aac".equals(ext) || "ogg".equals(ext)
                || "opus".equals(ext) || "wma".equals(ext) || "ape".equals(ext)
                || "alac".equals(ext) || "mka".equals(ext) || "amr".equals(ext);
    }

    public static String fallbackTitle(String fileName) {
        if (fileName == null || fileName.trim().isEmpty()) return "未命名音频";
        String name = fileName.trim();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    public static String formatDuration(long ms) {
        if (ms <= 0) return "--:--";
        long totalSec = ms / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public boolean matches(String query) {
        if (query == null || query.trim().isEmpty()) return true;
        String q = query.trim().toLowerCase(Locale.ROOT);
        return title.toLowerCase(Locale.ROOT).contains(q)
                || artist.toLowerCase(Locale.ROOT).contains(q)
                || albumArtist.toLowerCase(Locale.ROOT).contains(q)
                || album.toLowerCase(Locale.ROOT).contains(q)
                || fileName.toLowerCase(Locale.ROOT).contains(q)
                || folderName().toLowerCase(Locale.ROOT).contains(q)
                || (year > 0 && String.valueOf(year).contains(q));
    }

    public String subtitle() {
        StringBuilder sb = new StringBuilder();
        sb.append(artist).append(" · ").append(album);
        if (year > 0) sb.append(" (").append(year).append(")");
        sb.append(" · ").append(formatDuration(durationMs));
        if (isCueTrack()) sb.append(" · CUE");
        return sb.toString();
    }

    /** 0.68.0 从显式 folderPath 或 SAF URI / 路径提取父目录名，供「文件夹」分组视图使用（借鉴 XY-Music）。 */
    public String folderName() {
        if (!folderPath.isEmpty()) return folderPath;
        String cleanUri = CueSheetParser.stripClipFragment(uri);
        if (cleanUri == null || cleanUri.isEmpty()) return "根目录";
        String decoded = cleanUri.replace("%2F", "/").replace("%2f", "/").replace("%3A", ":").replace("%3a", ":");
        int slash = decoded.lastIndexOf('/');
        if (slash <= 0) return "根目录";
        int prev = decoded.lastIndexOf('/', slash - 1);
        int colon = decoded.lastIndexOf(':', slash - 1);
        int start = Math.max(prev, colon);
        String folder = decoded.substring(start + 1, slash).trim();
        if (folder.isEmpty() || "document".equalsIgnoreCase(folder) || "tree".equalsIgnoreCase(folder)) {
            return "根目录";
        }
        return folder;
    }
}
