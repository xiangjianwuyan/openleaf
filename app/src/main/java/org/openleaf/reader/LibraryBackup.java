package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.openleaf.reader.core.BackupBookFiles;
import org.openleaf.reader.core.BackupManifest;
import org.openleaf.reader.core.BackupCapacity;
import org.openleaf.reader.core.BackupStage;
import org.openleaf.reader.core.ContentContracts;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 可迁移书库备份导出。
 *
 * 打包内容：
 * - manifest.json：版本 + 逐项 SHA-256/字节数 + 能力分类（结构由 BackupManifest 校验）
 * - data/<table>.json：白名单数据段（设备字段已剥离）
 * - files/<bookId>.<ext>：书文件本体（books.file 由导出侧引用，恢复时重新生成）
 *
 * 严格排除：SAF URI、任务/待写事务、缓存路径、迁移标记（见 BackupManifest.DEVICE_ONLY_TABLES/FIELDS）。
 */
public final class LibraryBackup {
    private static final String MANIFEST = "manifest.json";
    private static final int BUFFER = 64 * 1024;

    /** 参与备份的数据表（顺序即恢复写入顺序，保证外键先行）。 */
    private static final String[] TABLES = {
            "books", "book_metadata", "book_tags", "book_reviews", "book_folders",
            "folders", "annotations", "ideas", "reading_time", "reading_sessions",
            "media_sources", "media_time", "media_items", "asset_revisions", "online_books"
    };

    /** 需要连同书文件一起备份的表（目前仅 books）。 */
    private static final String BOOKS = "books";

    private final Context context;
    private final LibraryDatabase database;
    private final BackupProgress progress;

    /** 本次导出中「库里有记录但磁盘上找不到书文件」的清单（书名 + 期望文件名），供 UI 如实告知。 */
    private final List<String> missingFiles = new ArrayList<>();

    public interface BackupProgress { void onProgress(String stage); }

    public LibraryBackup(Context context, BackupProgress progress) {
        this.context = context.getApplicationContext();
        this.database = LibraryDatabase.get(this.context);
        this.progress = progress;
    }

    /** 导出到输出流；parts 决定包含哪些能力段。返回生成的清单条目数。 */
    public int export(OutputStream out, Set<BackupManifest.Part> parts) throws Exception {
        try (Prepared prepared = prepare(parts)) { return prepared.writeTo(out); }
    }

    /** 先在私有缓存中生成可恢复的完整快照，直到容量与清单通过才允许创建外部文档。 */
    Prepared prepare(Set<BackupManifest.Part> parts) throws Exception {
        missingFiles.clear();
        BackupStage stage = new BackupStage(context.getCacheDir());
        try {
            // ZIP 关闭时释放压缩器，但保留暂存文件供系统选择保存位置后使用。
            int count;
            try (ZipOutputStream zip = new ZipOutputStream(new java.io.BufferedOutputStream(stage, BUFFER) {
                @Override public void close() throws IOException { flush(); }
            })) {
                zip.setLevel(6);
                count = buildArchive(zip, parts);
            }
            return new Prepared(stage, count, missingFiles());
        } catch (Exception | Error failure) {
            try { stage.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** 选择器返回时复制同一份已校验的归档，避免预检与实际导出使用不同的书库快照。 */
    static final class Prepared implements AutoCloseable {
        private final BackupStage stage;
        private final int count;
        final List<String> missing;
        Prepared(BackupStage stage, int count, List<String> missing) {
            this.stage = stage;
            this.count = count;
            this.missing = missing;
        }
        int writeTo(OutputStream out) throws IOException {
            stage.copy(0, stage.size(), out);
            out.flush();
            return count;
        }
        @Override public void close() throws IOException { stage.close(); }
    }

    private int buildArchive(ZipOutputStream zip, Set<BackupManifest.Part> parts) throws Exception {
        BackupCapacity budget = new BackupCapacity();
        budget.begin(MANIFEST);
        List<BackupManifest.Entry> entries = new ArrayList<>();

        SQLiteDatabase db = database.getReadableDatabase();
        db.beginTransaction();
        try {
            for (String table : TABLES) {
                BackupManifest.Part part = partOf(table);
                if (!parts.contains(part)) continue;
                stage("正在打包 " + table);
                byte[] payload = exportTable(db, table);
                if (payload == null) continue;
                String path = "data/" + table + ".json";
                budget.begin(path);
                budget.add(payload.length);
                writeEntry(zip, path, payload);
                entries.add(new BackupManifest.Entry(path, BackupManifest.EntryKind.DATA,
                        sha(payload), payload.length, part.name()));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }

        // 阅读位置在 SharedPreferences 里，不在任何表中。此前备份完全没有它，
        // 跨设备恢复后只剩「书在、进度不在」——界面却承诺进度会迁移。
        if (parts.contains(BackupManifest.Part.LIBRARY)) {
            byte[] payload = exportReaderPrefs();
            if (payload != null && payload.length > 2) {
                String path = "data/reader_prefs.json";
                budget.begin(path);
                budget.add(payload.length);
                writeEntry(zip, path, payload);
                entries.add(new BackupManifest.Entry(path, BackupManifest.EntryKind.DATA,
                        sha(payload), payload.length, BackupManifest.Part.LIBRARY.name()));
            }
        }

        // 书文件本体：跟随 books 段（ARCHIVE 能力）
        if (parts.contains(BackupManifest.Part.ARCHIVE)) {
            for (String table : TABLES) {
                if (!BOOKS.equals(table)) continue;
                for (FileRecord record : listBookFiles(db)) {
                    File file = new File(context.getFilesDir(), "books/" + record.file);
                    if (file.isFile()) {
                        // 本地书：路径、哈希、字节数、条目顺序、进度文案全部保持原样
                        stage("正在打包书文件 " + record.title);
                        String path = "files/" + record.id + extensionOf(record.file);
                        entries.add(writeFileEntry(zip, budget, path, file));
                        continue;
                    } else {
                        // 本地副本不可用（SAF 引用书的 file 为空，或本地文件被删）：
                        // 尝试从 SAF 原文件读取内容字节。source_uri 本身仍是设备字段，绝不进备份。
                        File staged = stageReferencedFile(db, record);
                        if (staged == null) {
                            // 不中止导出（部分备份仍有价值），但必须让用户看见漏了哪本，
                            // 且要区分「本地文件缺失」与「SAF 原文件读取失败」。
                            String reason = (record.file == null || record.file.isEmpty())
                                    ? "（SAF 原文件读取失败）"
                                    : "（本地文件缺失；SAF 原文件读取失败）";
                            missingFiles.add(record.title + reason);
                            continue;
                        }
                        try {
                            stage("正在打包书文件 " + record.title);
                            String path = "files/" + record.id + BackupBookFiles.extensionFor(
                                    record.file, record.format, record.title);
                            entries.add(writeFileEntry(zip, budget, path, staged));
                        } finally {
                            if (staged.exists() && !staged.delete())
                                android.util.Log.w("LibraryBackup", "Could not remove staged SAF backup file");
                        }
                    }
                }
            }
        }

        List<BackupManifest.Issue> issues = selfCheck(BackupManifest.SCHEMA_VERSION, entries);
        if (!issues.isEmpty()) throw new IOException("备份清单自检失败：" + issues.get(0));
        // 清单最后写入（声明的条目已全部落盘）
        JSONObject manifest = new JSONObject();
        manifest.put("schemaVersion", BackupManifest.SCHEMA_VERSION);
        manifest.put("createdAt", System.currentTimeMillis());
        manifest.put("app", "OpenLeaf/" + BuildConfig.VERSION_NAME);
        JSONArray array = new JSONArray();
        for (BackupManifest.Entry e : entries) {
            JSONObject item = new JSONObject();
            item.put("path", e.path);
            item.put("kind", e.kind.name());
            item.put("sha256", e.sha256);
            item.put("size", e.size);
            item.put("part", e.part);
            array.put(item);
        }
        manifest.put("entries", array);
        byte[] manifestBytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
        // 核对实测载荷与最终序列化清单的总字节数，包含清单自身且只计一次。
        BackupCapacity complete = new BackupCapacity();
        for (BackupManifest.Entry entry : entries) {
            complete.begin(entry.path);
            complete.add(entry.size);
        }
        complete.begin(MANIFEST);
        complete.add(manifestBytes.length);
        writeEntry(zip, MANIFEST, manifestBytes);

        zip.finish();
        zip.flush();
        return entries.size();
    }

    /**
     * 最近一次 {@link #export} 中缺失的书文件清单（书名 + 期望文件名）。
     * 空列表表示没有漏书；非空时调用方必须在结果文案里明确告知，不能静默。
     */
    public List<String> missingFiles() {
        return new ArrayList<>(missingFiles);
    }

    /** 结构自检（供 UI 在导出后核对）。 */
    public List<BackupManifest.Issue> selfCheck(int schemaVersion, List<BackupManifest.Entry> entries) {
        return BackupManifest.validateStructure(schemaVersion, entries);
    }

    private BackupManifest.Part partOf(String table) {
        if ("online_books".equals(table)) return BackupManifest.Part.CATALOG;
        return BackupManifest.Part.LIBRARY;
    }

    /**
     * 导出每本书的阅读位置键。格式与表数据段一样是 {rows:[]}，但每行是
     * {book_id,suffix,type,value}，恢复时按书 id 重映射后写回目标设备的 prefs。
     */
    private byte[] exportReaderPrefs() throws Exception {
        JsonRows rows = new JsonRows(new JSONObject());
        SharedPreferences prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        String[] suffixes = {"anchor_", "chapter_", "offset_", "bottom_", "lineFraction_",
                "progress_", "text_layout_version_", "opened_", "pdf_page_", "pdf_count_",
                "epub_chapter_", "epub_scroll_", "epubCfi_", EpubActivity.BOOKMARK_PREFIX, PdfActivity.BOOKMARK_PREFIX};
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            String suffix = null;
            for (String candidate : suffixes) {
                if (key.startsWith(candidate)) { suffix = candidate; break; }
            }
            Object value = entry.getValue();
            if (suffix == null || value == null || key.length() <= suffix.length()) continue;
            String type;
            if (value instanceof Integer) type = "int";
            else if (value instanceof Long) type = "long";
            else if (value instanceof Float) type = "float";
            else if (value instanceof Boolean) type = "bool";
            else type = "string";
            JSONObject row = new JSONObject();
            row.put("book_id", key.substring(suffix.length()));
            row.put("suffix", suffix);
            row.put("type", type);
            row.put("value", String.valueOf(value));
            rows.put(row);
        }
        return rows.finish();
    }

    /** 把一张表导出为 {columns:[], rows:[]}，剥离设备字段。 */
    private byte[] exportTable(SQLiteDatabase db, String table) throws Exception {
        if (BackupManifest.isDeviceOnlyTable(table)) return null;
        // reading_sessions 没有外键：删书不会级联删会话，库里可能残留孤儿行。
        // 导出时按现存书过滤，避免备份里的分列合计大于 reading_time 的总计。
        // 0.22.0：分列会话还可能属于非书媒体（漫画/音频），它们没有 books 行，
        // 只按 books 过滤会把新增的 media_* 会话悄悄丢掉。
        String selection = "reading_sessions".equals(table)
                ? "book_id IN (SELECT id FROM books) OR book_id IN (SELECT id FROM media_sources)" : null;
        Cursor c = db.query(table, null, selection, null, null, null, null);
        try {
            String[] columns = c.getColumnNames();
            JsonRows rows = new JsonRows(new JSONObject().put("table", table)
                    .put("columns", new JSONArray(Arrays.asList(columns))));
            while (c.moveToNext()) {
                BackupCapacity.checkCancelled();
                JSONObject row = new JSONObject();
                for (int i = 0; i < columns.length; i++) {
                    String column = columns[i];
                    if (BackupManifest.isDeviceOnly(table + "." + column)) continue;
                    if (BackupManifest.isRegenerateField(table + "." + column)) continue;
                    int type = c.getType(i);
                    if (type == 0) row.put(column, JSONObject.NULL);          // Cursor.TYPE_NULL
                    else if (type == 1) row.put(column, c.getLong(i));         // Cursor.TYPE_INTEGER
                    else if (type == 2) row.put(column, c.getDouble(i));       // Cursor.TYPE_FLOAT
                    else row.put(column, c.getString(i));
                }
                rows.put(row);
            }
            return rows.finish();
        } finally { c.close(); }
    }

    /** 逐行序列化并在累积前核对 UTF-8 长度，避免超大表先构建整棵 JSON 再发现超限。 */
    private static final class JsonRows {
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private boolean first = true;

        JsonRows(JSONObject header) throws IOException {
            String prefix = header.toString();
            append(prefix.substring(0, prefix.length() - 1) + (header.length() == 0 ? "" : ",") + "\"rows\":[");
        }

        void put(JSONObject row) throws IOException {
            if (!first) append(",");
            append(row.toString());
            first = false;
        }

        private void append(String text) throws IOException {
            BackupCapacity.checkCancelled();
            byte[] part = text.getBytes(StandardCharsets.UTF_8);
            if (part.length > BackupCapacity.MAX_JSON_BYTES - bytes.size())
                throw new IOException("备份数据段过大，请缩小备份范围");
            bytes.write(part);
        }

        byte[] finish() throws IOException {
            append("]}");
            return bytes.toByteArray();
        }
    }

    private static final class FileRecord {
        final String id, file, title, format;
        FileRecord(String id, String file, String title, String format) {
            this.id = id; this.file = file; this.title = title; this.format = format;
        }
    }

    private List<FileRecord> listBookFiles(SQLiteDatabase db) {
        List<FileRecord> result = new ArrayList<>();
        Cursor c = db.query("books", new String[]{"id", "file", "title", "format"},
                null, null, null, null, null);
        try {
            while (c.moveToNext()) result.add(new FileRecord(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3)));
        } finally { c.close(); }
        return result;
    }

    /** 查 SAF 原文件引用：只在导出端用于读取字节，book_references 整表仍不进备份。 */
    private String lookupSourceUri(SQLiteDatabase db, String bookId) {
        if (bookId == null || bookId.isEmpty()) return null;
        Cursor c = db.query("book_references", new String[]{"source_uri"},
                "book_id=?", new String[]{bookId}, null, null, null, "1");
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally { c.close(); }
    }

    /**
     * 将 SAF 引用书先暂存到私有缓存，再写入 ZIP。这样授权失效或读取中断时，
     * 可以按缺失文件继续生成结构完整的部分备份，而不会留下半个 ZIP 条目。
     */
    private File stageReferencedFile(SQLiteDatabase db, FileRecord record) throws IOException {
        String sourceUri = lookupSourceUri(db, record.id);
        if (sourceUri == null) return null;
        Uri uri = Uri.parse(sourceUri);
        if (!"content".equalsIgnoreCase(uri.getScheme())) return null;

        BackupCapacity capacity = new BackupCapacity();
        capacity.begin("files/reference");
        File staged = null;
        boolean complete = false;
        try {
            staged = File.createTempFile("olbook-archive-", ".part", context.getCacheDir());
            // 提供器读失败沿用缺项提示；私有暂存写失败、容量不足和中断均必须向上传递。
            InputStream raw;
            try { raw = context.getContentResolver().openInputStream(uri); }
            catch (IOException | SecurityException unavailable) { BackupCapacity.checkCancelled(); return null; }
            if (raw == null) return null;
            try (InputStream in = new BufferedInputStream(raw);
                 OutputStream out = new FileOutputStream(staged)) {
                byte[] buffer = new byte[BUFFER];
                long reserved = 0;
                while (true) {
                    int n;
                    try { n = in.read(buffer); }
                    catch (IOException | SecurityException unavailable) { BackupCapacity.checkCancelled(); return null; }
                    if (n == -1) break;
                    if (n == 0) continue;
                    capacity.add(n);
                    if (reserved < n) {
                        reserved = 1024 * 1024;
                        BackupCapacity.requireSpace(staged.getUsableSpace(), reserved);
                    }
                    reserved -= n;
                    out.write(buffer, 0, n);
                }
            }
            complete = true;
            return staged;
        } finally {
            if (!complete && staged != null && staged.exists() && !staged.delete())
                android.util.Log.w("LibraryBackup", "Could not remove incomplete SAF backup file");
        }
    }

    private String extensionOf(String file) {
        int dot = file.lastIndexOf('.');
        return dot >= 0 ? file.substring(dot) : "";
    }

    /** 写书文件时按块计算实际字节数和 SHA-256，不在堆上保留整本书。 */
    private BackupManifest.Entry writeFileEntry(ZipOutputStream zip, BackupCapacity budget, String path, File file)
            throws IOException {
        budget.begin(path);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException("SHA-256 不可用", impossible);
        }
        ZipEntry entry = new ZipEntry(path);
        entry.setTime(System.currentTimeMillis());
        zip.putNextEntry(entry);
        long size = 0;
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[BUFFER];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (n == 0) continue;
                budget.add(n);
                zip.write(buffer, 0, n);
                digest.update(buffer, 0, n);
                size += n;
            }
        }
        zip.closeEntry();
        return new BackupManifest.Entry(path, BackupManifest.EntryKind.FILE,
                ContentContracts.toHex(digest.digest()), size, BackupManifest.Part.ARCHIVE.name());
    }

    private String sha(byte[] bytes) { return ContentContracts.hashHex(bytes); }

    private void writeEntry(ZipOutputStream zip, String path, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(path);
        entry.setTime(System.currentTimeMillis());
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private void stage(String stage) { if (progress != null) progress.onProgress(stage); }
}
