package org.openleaf.reader;

import android.content.Context;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.openleaf.reader.core.ContentContracts;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 漫画阅读进度（0.13.0 缺口 5）。
 *
 * ComicActivity 没有可用 bookId，按「显示名|页数|首页名」文件指纹做键（Q6 / §5.2）。
 * 独立 SP 文件 "comicProgress"；子章定位随原进度一起保存和淘汰，keys 列表 LRU 上限 50。
 */
final class ComicProgressStore {
    static final String SP = "comicProgress";
    static final String KEY_PAGE = "page_";
    static final String KEY_TOTAL = "total_";
    static final String KEY_NAME = "name_";
    private static final String KEY_CHAPTER = "chapter_";
    static final String KEY_KEYS = "keys";
    static final int COMIC_PROGRESS_MAX_KEYS = 50;

    private final android.content.SharedPreferences prefs;

    ComicProgressStore(Context c) { prefs = c.getSharedPreferences(SP, 0); }

    static String sourceKeyFor(Uri uri) {
        if (uri == null || !"file".equals(uri.getScheme())) return null;
        String id = SourceComicIndex.bookIdFromFile(uri.getLastPathSegment());
        return sourceKey(id);
    }

    static String sourceKeyFor(BookStore.Book book) {
        if (book == null || !"comic".equals(book.format)) return null;
        String id = SourceComicIndex.bookIdFromFile(book.file);
        return book.id.equals(id) ? sourceKey(id) : null;
    }

    private static String sourceKey(String id) { return id == null ? null : "source-" + id; }

    /** 无 bookId 时的稳定指纹：SHA-256 前 16 位 hex，URI 变化不影响。 */
    String keyFor(String displayName, int pageCount, String firstPageName) {
        String fallback = displayName == null ? "" : displayName;
        String first = firstPageName == null ? "" : firstPageName;
        String fingerprint = fallback + "|" + pageCount + "|" + first;
        return ContentContracts.hashHex(fingerprint.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    /** SAF 显示名；查询失败回退 URI 末段。 */
    static String displayNameFor(Context c, Uri uri) {
        if (uri == null) return "未命名漫画";
        try (android.database.Cursor cursor = c.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (RuntimeException ignored) { /* 回退到 URI 末段 */ }
        String last = uri.getLastPathSegment();
        return last == null ? "未命名漫画" : last;
    }

    /** 无子章的漫画沿用原有进度键。 */
    void save(String key, int page, int total, String name) {
        save(key, page, total, name, null, null);
    }

    /** 归档指纹与子章 ID 只用于重开定位，旧版按章存储的页码仍可直接使用。 */
    void save(String key, int page, int total, String name, String archive, String chapter) {
        if (key == null || key.isEmpty()) return;
        List<String> keys = loadKeys();
        keys.remove(key);
        keys.add(0, key);
        android.content.SharedPreferences.Editor editor = prefs.edit()
                .putInt(KEY_PAGE + key, page)
                .putInt(KEY_TOTAL + key, total)
                .putString(KEY_NAME + key, name == null ? "" : name);
        if (archive != null && chapter != null) editor.putString(KEY_CHAPTER + key, archive + ":" + chapter);
        else editor.remove(KEY_CHAPTER + key);
        while (keys.size() > COMIC_PROGRESS_MAX_KEYS) {
            removeEntry(editor, keys.remove(keys.size() - 1));
        }
        editor.putString(KEY_KEYS, join(keys)).apply();
    }

    /** 从最近读过的记录中找同一归档的章节；旧记录没有定位信息时从首章开始。 */
    String lastChapter(String archive) {
        String prefix = archive + ":";
        for (String key : loadKeys()) {
            String marker = prefs.getString(KEY_CHAPTER + key, "");
            if (marker.startsWith(prefix)) return marker.substring(prefix.length());
        }
        return null;
    }

    private static void removeEntry(android.content.SharedPreferences.Editor editor, String key) {
        editor.remove(KEY_PAGE + key).remove(KEY_TOTAL + key).remove(KEY_NAME + key).remove(KEY_CHAPTER + key);
    }

    /** -1 表示无进度或总页数已变（换版本）；其余为 0 起页码。 */
    int page(String key) {
        if (key == null || key.isEmpty() || !prefs.contains(KEY_PAGE + key)) return -1;
        int page = prefs.getInt(KEY_PAGE + key, -1);
        return page < 0 ? -1 : page;
    }

    /** 显式校验总页数，供「换版本从 0 起」使用；与 key 中的 pageCount 双保险。 */
    int page(String key, int expectedTotal) {
        if (key == null || key.isEmpty() || !prefs.contains(KEY_PAGE + key)) return -1;
        if (prefs.getInt(KEY_TOTAL + key, Integer.MIN_VALUE) != expectedTotal) return -1;
        int page = prefs.getInt(KEY_PAGE + key, -1);
        return page < 0 ? -1 : page;
    }

    /** 清除漫画阅读记录时同时移除章节定位。 */
    void clearAll() {
        android.content.SharedPreferences.Editor editor = prefs.edit();
        for (String key : loadKeys()) removeEntry(editor, key);
        editor.remove(KEY_KEYS).apply();
    }

    private List<String> loadKeys() {
        String raw = prefs.getString(KEY_KEYS, "");
        if (raw == null || raw.isEmpty()) return new ArrayList<String>();
        return new ArrayList<String>(Arrays.asList(raw.split(",")));
    }

    private static String join(List<String> keys) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) out.append(',');
            out.append(keys.get(i));
        }
        return out.toString();
    }
}
