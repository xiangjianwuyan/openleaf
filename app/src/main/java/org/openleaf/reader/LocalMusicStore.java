package org.openleaf.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import org.openleaf.reader.core.LocalMusicTrack;
import org.openleaf.reader.core.MediaShadowPolicy;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 0.68.0 本地音乐库 SQLite 存储 + 原生 MediaMetadataRetriever 元数据解析器。
 * Stage 2.3：扩展专辑艺术家、年份、曲目号、文件夹路径索引与本地歌单表。
 */
final class LocalMusicStore extends SQLiteOpenHelper {
    private final Context context;
    private static final String DB_NAME = "openleaf_music.db";
    // v2：cover_name；v3：album_artist / year / track_number / folder_path + playlists / playlist_tracks。
    private static final int DB_VERSION = 3;
    private static final int COVER_MAX_BYTES = 2 * 1024 * 1024;

    static final class Playlist {
        final long id;
        final String name;
        final long createdAtMs;
        final int trackCount;

        Playlist(long id, String name, long createdAtMs, int trackCount) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.createdAtMs = createdAtMs;
            this.trackCount = Math.max(0, trackCount);
        }
    }

    static final class AudioProbe {
        final long durationMs;
        final String coverName;

        AudioProbe(long durationMs, String coverName) {
            this.durationMs = Math.max(0L, durationMs);
            this.coverName = coverName == null ? "" : coverName;
        }
    }

    LocalMusicStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
        this.context = context.getApplicationContext();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tracks ("
                + "uri TEXT PRIMARY KEY,"
                + "title TEXT NOT NULL,"
                + "artist TEXT NOT NULL,"
                + "album TEXT NOT NULL,"
                + "duration_ms INTEGER NOT NULL,"
                + "file_name TEXT NOT NULL,"
                + "size_bytes INTEGER NOT NULL,"
                + "added_at INTEGER NOT NULL,"
                + "cover_name TEXT NOT NULL DEFAULT '',"
                + "album_artist TEXT NOT NULL DEFAULT '',"
                + "year INTEGER NOT NULL DEFAULT 0,"
                + "track_number INTEGER NOT NULL DEFAULT 0,"
                + "folder_path TEXT NOT NULL DEFAULT ''"
                + ")");
        ensurePlaylistTables(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 迁移而非重建：清库会丢失用户已导入的曲目、元数据编辑与歌单。
        if (oldVersion < 2 && !hasColumn(db, "tracks", "cover_name")) {
            db.execSQL("ALTER TABLE tracks ADD COLUMN cover_name TEXT NOT NULL DEFAULT ''");
        }
        if (oldVersion < 3) {
            if (!hasColumn(db, "tracks", "album_artist")) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN album_artist TEXT NOT NULL DEFAULT ''");
            }
            if (!hasColumn(db, "tracks", "year")) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN year INTEGER NOT NULL DEFAULT 0");
            }
            if (!hasColumn(db, "tracks", "track_number")) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN track_number INTEGER NOT NULL DEFAULT 0");
            }
            if (!hasColumn(db, "tracks", "folder_path")) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN folder_path TEXT NOT NULL DEFAULT ''");
            }
            ensurePlaylistTables(db);
        }
    }

    private static void ensurePlaylistTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS playlists ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT NOT NULL UNIQUE,"
                + "created_at INTEGER NOT NULL"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS playlist_tracks ("
                + "playlist_id INTEGER NOT NULL,"
                + "track_uri TEXT NOT NULL,"
                + "position INTEGER NOT NULL,"
                + "PRIMARY KEY (playlist_id, track_uri)"
                + ")");
    }

    private static boolean hasColumn(SQLiteDatabase db, String table, String column) {
        try (Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            if (c == null) return false;
            while (c.moveToNext()) {
                if (column.equalsIgnoreCase(c.getString(c.getColumnIndexOrThrow("name")))) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** 事务内批量写入/更新曲目，返回本次写入条数。 */
    int upsertAll(List<LocalMusicTrack> tracks) {
        if (tracks == null || tracks.isEmpty()) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int written = 0;
        db.beginTransaction();
        try {
            for (LocalMusicTrack t : tracks) {
                if (t == null || t.uri.isEmpty()) continue;
                ContentValues cv = new ContentValues();
                cv.put("uri", t.uri);
                cv.put("title", t.title);
                cv.put("artist", t.artist);
                cv.put("album", t.album);
                cv.put("duration_ms", t.durationMs);
                cv.put("file_name", t.fileName);
                cv.put("size_bytes", t.sizeBytes);
                cv.put("added_at", t.addedAtMs);
                cv.put("cover_name", t.coverName);
                cv.put("album_artist", t.albumArtist);
                cv.put("year", t.year);
                cv.put("track_number", t.trackNumber);
                cv.put("folder_path", t.folderPath);
                db.insertWithOnConflict("tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                // v0.75.0 — unified media_items shadow for local audio.
                LibraryDatabase.upsertMediaShadow(LibraryDatabase.get(context).getWritableDatabase(),
                        MediaShadowPolicy.audioPath(t.uri), "audio", t.title,
                        t.durationMs, t.sizeBytes, t.coverName);
                written++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return written;
    }

    List<LocalMusicTrack> listAll() {
        List<LocalMusicTrack> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(
                "tracks",
                new String[]{
                        "uri", "title", "artist", "album", "duration_ms",
                        "file_name", "size_bytes", "added_at", "cover_name",
                        "album_artist", "year", "track_number", "folder_path"
                },
                null, null, null, null, "added_at DESC")) {
            while (c.moveToNext()) {
                out.add(new LocalMusicTrack(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                        c.getLong(4), c.getString(5), c.getLong(6), c.getLong(7),
                        c.getColumnCount() > 8 ? c.getString(8) : "",
                        c.getColumnCount() > 9 ? c.getString(9) : "",
                        c.getColumnCount() > 10 ? c.getInt(10) : 0,
                        c.getColumnCount() > 11 ? c.getInt(11) : 0,
                        c.getColumnCount() > 12 ? c.getString(12) : ""));
            }
        }
        return out;
    }

    int count() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM tracks", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    void remove(String uri) {
        if (uri == null) return;
        SQLiteDatabase db = getWritableDatabase();
        db.delete("tracks", "uri=?", new String[]{uri});
        db.delete("playlist_tracks", "track_uri=?", new String[]{uri});
        LibraryDatabase.deleteMediaShadows(LibraryDatabase.get(context).getWritableDatabase(),
                MediaShadowPolicy.audioPath(uri));
    }

    void clear() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("tracks", null, null);
        db.delete("playlist_tracks", null, null);
        // v0.75.0 — keep unified media_items in sync: remove all audio shadows
        // (video shadows are owned by VideoDownloadIndex and remain untouched).
        SQLiteDatabase libraryDb = LibraryDatabase.get(context).getWritableDatabase();
        libraryDb.delete("media_items", "path LIKE 'audio://v1_%'", null);
    }

    // ==================== 本地歌单 CRUD ====================

    List<Playlist> listPlaylists() {
        List<Playlist> out = new ArrayList<>();
        String sql = "SELECT p.id, p.name, p.created_at, COUNT(pt.track_uri) "
                + "FROM playlists p LEFT JOIN playlist_tracks pt ON p.id = pt.playlist_id "
                + "GROUP BY p.id ORDER BY p.created_at DESC";
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) {
                out.add(new Playlist(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3)));
            }
        }
        return out;
    }

    long createPlaylist(String name) {
        if (name == null || name.trim().isEmpty()) return -1L;
        ContentValues cv = new ContentValues();
        cv.put("name", name.trim());
        cv.put("created_at", System.currentTimeMillis());
        try {
            return getWritableDatabase().insertOrThrow("playlists", null, cv);
        } catch (Exception ignored) {
            return -1L;
        }
    }

    boolean renamePlaylist(long id, String newName) {
        if (id <= 0 || newName == null || newName.trim().isEmpty()) return false;
        ContentValues cv = new ContentValues();
        cv.put("name", newName.trim());
        try {
            return getWritableDatabase().update("playlists", cv, "id=?", new String[]{String.valueOf(id)}) > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    void deletePlaylist(long id) {
        if (id <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("playlist_tracks", "playlist_id=?", new String[]{String.valueOf(id)});
            db.delete("playlists", "id=?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    int addTracksToPlaylist(long playlistId, List<String> uris) {
        if (playlistId <= 0 || uris == null || uris.isEmpty()) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int nextPos = 0;
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlist_id=?",
                new String[]{String.valueOf(playlistId)})) {
            if (c.moveToFirst()) nextPos = c.getInt(0) + 1;
        }
        int added = 0;
        db.beginTransaction();
        try {
            for (String u : uris) {
                if (u == null || u.isEmpty()) continue;
                ContentValues cv = new ContentValues();
                cv.put("playlist_id", playlistId);
                cv.put("track_uri", u);
                cv.put("position", nextPos++);
                long row = db.insertWithOnConflict("playlist_tracks", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                if (row >= 0) added++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return added;
    }

    void removeTrackFromPlaylist(long playlistId, String uri) {
        if (playlistId <= 0 || uri == null) return;
        getWritableDatabase().delete(
                "playlist_tracks", "playlist_id=? AND track_uri=?",
                new String[]{String.valueOf(playlistId), uri});
    }

    List<String> listPlaylistTrackUris(long playlistId) {
        List<String> out = new ArrayList<>();
        if (playlistId <= 0) return out;
        try (Cursor c = getReadableDatabase().query(
                "playlist_tracks",
                new String[]{"track_uri"},
                "playlist_id=?",
                new String[]{String.valueOf(playlistId)},
                null, null, "position ASC")) {
            while (c.moveToNext()) {
                out.add(c.getString(0));
            }
        }
        return out;
    }

    // ==================== 原生元数据提取 ====================

    /** 使用 Android 原生 MediaMetadataRetriever 离线读取音频标签（标题/歌手/专辑/时长）。 */
    static LocalMusicTrack extractMetadata(Context context, Uri uri, String fileName, long sizeBytes) {
        return extractMetadata(context, uri, fileName, sizeBytes, null, "");
    }

    static LocalMusicTrack extractMetadata(Context context, Uri uri, String fileName, long sizeBytes, Uri siblingImage) {
        return extractMetadata(context, uri, fileName, sizeBytes, siblingImage, "");
    }

    /**
     * 读取音频标签（标题/歌手/专辑/专辑艺术家/年份/曲目号/时长）并提取封面。
     * 优先内嵌 artwork，缺失时回退到同目录同名图片；封面字节上限 2MiB。
     */
    static LocalMusicTrack extractMetadata(Context context, Uri uri, String fileName, long sizeBytes,
                                           Uri siblingImage, String folderPath) {
        String title = null, artist = null, album = null, albumArtist = null;
        int year = 0, trackNumber = 0;
        long durationMs = 0L;
        String coverName = "";
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(context, uri);
            title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            albumArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            String yearStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR);
            year = LocalMusicTrack.parseYear(yearStr);
            if (year == 0) {
                year = LocalMusicTrack.parseYear(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE));
            }
            trackNumber = LocalMusicTrack.parseTrackNumber(
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER));
            String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (dur != null && !dur.trim().isEmpty()) {
                try { durationMs = Long.parseLong(dur.trim()); } catch (NumberFormatException ignored) {}
            }
            byte[] embedded = null;
            try { embedded = mmr.getEmbeddedPicture(); } catch (Exception ignored) {}
            if (embedded != null && embedded.length > 0 && embedded.length <= COVER_MAX_BYTES) {
                coverName = CoverFiles.importBytes(context, embedded);
            }
        } catch (Exception ignored) {
            // 损坏或不支持标签的音频自动回退到文件名
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        if (coverName.isEmpty() && siblingImage != null) {
            coverName = importSiblingCover(context, siblingImage);
        }
        return new LocalMusicTrack(uri.toString(), title, artist, album, durationMs,
                fileName, sizeBytes, System.currentTimeMillis(), coverName,
                albumArtist, year, trackNumber, folderPath);
    }

    /** 探测整轨音频的总时长与封面，供 CUE 虚拟分轨复用（每个整轨文件仅读取一次）。 */
    static AudioProbe probeDurationAndCover(Context context, Uri uri, Uri siblingImage) {
        long durationMs = 0L;
        String coverName = "";
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(context, uri);
            String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (dur != null && !dur.trim().isEmpty()) {
                try { durationMs = Long.parseLong(dur.trim()); } catch (NumberFormatException ignored) {}
            }
            byte[] embedded = null;
            try { embedded = mmr.getEmbeddedPicture(); } catch (Exception ignored) {}
            if (embedded != null && embedded.length > 0 && embedded.length <= COVER_MAX_BYTES) {
                coverName = CoverFiles.importBytes(context, embedded);
            }
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        if (coverName.isEmpty() && siblingImage != null) {
            coverName = importSiblingCover(context, siblingImage);
        }
        return new AudioProbe(durationMs, coverName);
    }

    /** 同名图片回退：从 SAF content Uri 读取字节，走 CoverFiles 的统一压缩与命名校验。 */
    private static String importSiblingCover(Context context, Uri imageUri) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = context.getContentResolver().openInputStream(imageUri)) {
            if (in == null) return "";
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() + n > COVER_MAX_BYTES) return "";
                out.write(buffer, 0, n);
            }
            return CoverFiles.importBytes(context, out.toByteArray());
        } catch (Exception ignored) {
            return "";
        }
    }
}
