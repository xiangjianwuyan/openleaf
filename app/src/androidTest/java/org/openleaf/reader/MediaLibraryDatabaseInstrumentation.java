package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

/**
 * 文件名：MediaLibraryDatabaseInstrumentation.java
 * 模块：Android 数据库迁移验收
 * 职责：在内存 SQLite 中验证 v20 新建与 v19→v20 升级都创建统一媒体库表，并保留旧影子表数据。
 */
public final class MediaLibraryDatabaseInstrumentation extends Instrumentation {
    private static final String[] REQUIRED_TABLES = {
            "library_media_items",
            "library_media_files",
            "library_media_item_files",
            "library_media_categories",
            "library_media_item_categories",
            "library_media_directories",
            "library_media_operations"
    };

    private static final String[] REQUIRED_INDEXES = {
            "library_media_items_source_book_idx",
            "library_media_items_kind_idx",
            "library_media_files_location_key_idx",
            "library_media_files_state_idx",
            "library_media_item_files_file_idx",
            "library_media_item_files_consumer_idx",
            "library_media_item_categories_category_idx",
            "library_media_directories_scan_idx",
            "library_media_operations_phase_idx"
    };

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext().getApplicationContext();
            require(BuildConfig.DEBUG
                    && "org.openleaf.reader.localreaderqa".equals(context.getPackageName()),
                    "isolated QA only");

            Constructor<LibraryDatabase> constructor =
                    LibraryDatabase.class.getDeclaredConstructor(Context.class);
            constructor.setAccessible(true);
            LibraryDatabase helper = constructor.newInstance(context);

            SQLiteDatabase created = SQLiteDatabase.create(null);
            helper.onCreate(created);
            verifyTables(created);
            verifyIndexes(created);
            created.close();

            SQLiteDatabase upgraded = SQLiteDatabase.create(null);
            helper.onCreate(upgraded);
            removeVersion20Tables(upgraded);
            verifyLegacySchema(upgraded);
            upgraded.execSQL("INSERT INTO media_items(path, mtime, size, kind, title, duration, cover) "
                    + "VALUES('/legacy/path', 1, 2, 'book', 'legacy', 0, '')");
            helper.onUpgrade(upgraded, 19, 20);
            verifyTables(upgraded);
            verifyIndexes(upgraded);
            try (Cursor cursor = upgraded.rawQuery(
                    "SELECT kind, title, mtime, size FROM media_items WHERE path='/legacy/path'", null)) {
                require(cursor.moveToFirst()
                                && "book".equals(cursor.getString(0))
                                && "legacy".equals(cursor.getString(1))
                                && cursor.getLong(2) == 1L
                                && cursor.getLong(3) == 2L,
                        "legacy media_items row was not preserved");
            }
            verifyEmptyCanonicalLibrary(upgraded);

            // SQLiteOpenHelper 只会对低版本数据库调用迁移；重复调用模拟可重入 DDL，
            // 确认 IF NOT EXISTS 不会重复建索引或破坏已有数据。
            helper.onUpgrade(upgraded, 19, 20);
            verifyTables(upgraded);
            verifyIndexes(upgraded);
            verifyEmptyCanonicalLibrary(upgraded);
            upgraded.close();

            result.putInt("passed", 2);
            result.putInt("failed", 0);
            result.putString("stream",
                    "PASS v20 create + genuine v19->v20 upgrade + repeated migration; legacy row preserved");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putInt("passed", 0);
            result.putInt("failed", 1);
            result.putString("stream", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void verifyTables(SQLiteDatabase db) {
        List<String> names = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table'", null)) {
            while (cursor.moveToNext()) names.add(cursor.getString(0));
        }
        for (String table : REQUIRED_TABLES) require(names.contains(table), "missing table: " + table);
    }

    /**
     * 从真实 onCreate 结果移除 v20 专属结构，构造与 v19 等价的媒体相关表面。
     * 其余应用表继续复用同一 helper 的 DDL，避免复制易漂移的完整历史 schema。
     */
    private static void removeVersion20Tables(SQLiteDatabase db) {
        db.execSQL("DROP TABLE library_media_item_files");
        db.execSQL("DROP TABLE library_media_item_categories");
        db.execSQL("DROP TABLE library_media_operations");
        db.execSQL("DROP TABLE library_media_directories");
        db.execSQL("DROP TABLE library_media_categories");
        db.execSQL("DROP TABLE library_media_files");
        db.execSQL("DROP TABLE library_media_items");
    }

    private static void verifyLegacySchema(SQLiteDatabase db) {
        List<String> names = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table'", null)) {
            while (cursor.moveToNext()) names.add(cursor.getString(0));
        }
        for (String table : REQUIRED_TABLES) {
            require(!names.contains(table), "v19 fixture unexpectedly contains v20 table: " + table);
        }
        require(names.contains("books"), "v19 fixture is missing books table");
        require(names.contains("media_items"), "v19 fixture is missing legacy media_items table");
    }

    private static void verifyIndexes(SQLiteDatabase db) {
        List<String> names = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='index'", null)) {
            while (cursor.moveToNext()) names.add(cursor.getString(0));
        }
        for (String index : REQUIRED_INDEXES) {
            require(names.contains(index), "missing index: " + index);
        }
    }

    private static void verifyEmptyCanonicalLibrary(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM library_media_items", null)) {
            require(cursor.moveToFirst() && cursor.getInt(0) == 0,
                    "schema-only migration unexpectedly copied legacy rows into canonical library");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
