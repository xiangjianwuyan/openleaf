package org.openleaf.reader;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.HashMap;
import java.util.Map;

/** Stable chapter identity, deliberately separate from the archive content hash. */
final class SourceComicIndex {
    static final String TABLE = "source_comic_chapters";
    private static final String WORK = "source_id=? AND work_id=?";

    static final class Key {
        final String source, work, chapter;
        Key(String source, String work, String chapter) {
            this.source = source; this.work = work; this.chapter = chapter;
        }
        String[] args() { return new String[]{source, work, chapter}; }
    }

    private static final String UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static final java.util.regex.Pattern ARCHIVE = java.util.regex.Pattern.compile(
            "(" + UUID + ")--" + UUID + "\\.cbz");

    static String bookIdFromFile(String name) {
        if (name == null) return null;
        java.util.regex.Matcher match = ARCHIVE.matcher(name);
        return match.matches() ? match.group(1) : null;
    }

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " (source_id TEXT NOT NULL, work_id TEXT NOT NULL,"
                + "chapter_id TEXT NOT NULL, book_id TEXT NOT NULL UNIQUE REFERENCES books(id) ON DELETE CASCADE,"
                + "PRIMARY KEY(source_id, work_id, chapter_id))");
    }

    static String find(SQLiteDatabase db, Key key) {
        try (Cursor rows = db.query(TABLE, new String[]{"book_id"}, WORK + " AND chapter_id=?",
                key.args(), null, null, null)) {
            return rows.moveToFirst() ? rows.getString(0) : null;
        }
    }

    static Map<String, String> chapters(SQLiteDatabase db, String source, String work) {
        Map<String, String> found = new HashMap<>();
        try (Cursor rows = db.rawQuery("SELECT chapter_id, file FROM " + TABLE
                + " JOIN books ON books.id=book_id WHERE " + WORK, new String[]{source, work})) {
            while (rows.moveToNext()) found.put(rows.getString(0), rows.getString(1));
        }
        return found;
    }

    static void insert(SQLiteDatabase db, Key key, String bookId) {
        ContentValues row = new ContentValues();
        row.put("source_id", key.source); row.put("work_id", key.work);
        row.put("chapter_id", key.chapter); row.put("book_id", bookId);
        db.insertOrThrow(TABLE, null, row);
    }
}
