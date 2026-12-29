package org.openleaf.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.DocumentsContract;

import org.openleaf.reader.core.VeneraComicsFormat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 文件名：EhViewerImport.java
 * 所属模块：Android / 本地漫画导入
 * 文件职责：读取 EhViewer 下载数据库，把已完成的下载目录交给现有漫画目录导入链。
 *
 * <p>只迁移本地文件和少量书目字段，不读取账号、收藏同步或网络任务。数据库先复制到
 * 应用缓存，再以只读方式打开；下载目录仍通过用户授予的 SAF 树授权读取。</p>
 */
final class EhViewerImport {
    private static final long MAX_DATABASE_BYTES = 128L * 1024 * 1024;
    private static final String[] CATEGORY_TAGS = {
            "MISC", "DOUJINSHI", "MANGA", "ARTISTCG", "GAMECG",
            "IMAGE SET", "COSPLAY", "ASIAN PORN", "NON-H", "WESTERN"
    };

    private EhViewerImport() {}

    static BookStore.ImportBatch run(Context context, BookStore store, Uri databaseUri, Uri treeUri,
                                     CancellationSignal signal, BookStore.ImportProgress progress)
            throws Exception {
        if (context == null || store == null || databaseUri == null || treeUri == null)
            throw new IOException("EhViewer 导入来源不完整");
        if (!"content".equals(databaseUri.getScheme()) || !"content".equals(treeUri.getScheme()))
            throw new IOException("请通过系统文件选择器选择 EhViewer 数据库和下载目录");
        check(signal);
        File database = copyDatabase(context, databaseUri, signal);
        try {
            return importRows(context, store, database, treeUri, signal, progress);
        } finally {
            if (!database.delete()) database.deleteOnExit();
        }
    }

    /** 只为本次迁移携带的书目和分组；统一在每本书的保存事务中使用。 */
    static final class Download {
        final String group, title, tag;
        final long time;

        Download(Cursor row, String path) {
            String label = text(row, 4);
            // 标签是一个逻辑分组，不能通过分隔符创建多层书架目录。
            group = "(EhViewer)" + (label.isEmpty() ? "Default" : label.replace('/', '／').replace('\\', '＼'));
            String name = text(row, 2);
            if (name.isEmpty()) name = text(row, 1);
            if (name.isEmpty()) name = path.substring(path.lastIndexOf('/') + 1);
            title = name.isEmpty() ? "下载记录 " + row.getLong(6) : name;
            time = row.getLong(3);
            int category = row.getInt(5);
            tag = category > 0 && category < (1 << CATEGORY_TAGS.length) ? categoryTag(category) : null;
        }
    }

    private static String text(Cursor row, int index) {
        return row.isNull(index) ? "" : row.getString(index).trim();
    }

    /** 以实际下载表为准；标签索引可能未随备份导出，反向关联才能报告缺少目录映射的已完成记录。 */
    private static Cursor completed(SQLiteDatabase db, CancellationSignal signal) throws IOException {
        java.util.Set<String> columns = new java.util.HashSet<>();
        try (Cursor schema = db.rawQuery("PRAGMA table_info(DOWNLOADS)", null, signal)) {
            while (schema.moveToNext()) columns.add(schema.getString(1).toUpperCase(java.util.Locale.ROOT));
        }
        if (!columns.contains("GID") || !columns.contains("STATE"))
            throw new IOException("EhViewer 下载表缺少 GID 或 STATE 字段");
        // 只拼接固定列名。旧库没有日文标题、时间、分组或分类时按空字段处理。
        StringBuilder sql = new StringBuilder("SELECT DN.DIRNAME");
        for (String field : new String[]{"TITLE", "TITLE_JPN", "TIME", "LABEL", "CATEGORY"}) {
            sql.append(columns.contains(field) ? ",DL." + field : ",NULL");
        }
        sql.append(",DL.GID FROM DOWNLOADS DL LEFT JOIN DOWNLOAD_DIRNAME DN ON DN.GID=DL.GID")
                .append(" WHERE DL.STATE=3 ORDER BY ")
                .append(columns.contains("TIME") ? "DL.TIME DESC, " : "")
                .append("DL.GID LIMIT ").append(DirectoryScanner.MAX_MATCHES + 1);
        Cursor rows = db.rawQuery(sql.toString(), null, signal);
        try {
            if (rows.getCount() > DirectoryScanner.MAX_MATCHES)
                throw new IOException("已完成下载超过 " + DirectoryScanner.MAX_MATCHES + " 本，请分批迁移");
            return rows;
        } catch (IOException | RuntimeException error) {
            rows.close();
            throw error;
        }
    }

    private static BookStore.ImportBatch importRows(Context context, BookStore store, File database,
                                                     Uri treeUri, CancellationSignal signal,
                                                     BookStore.ImportProgress progress) throws Exception {
        BookStore.ImportBatch result = new BookStore.ImportBatch();
        Directories directories = new Directories(context.getContentResolver(), treeUri, signal);
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(database.getPath(), null,
                SQLiteDatabase.OPEN_READONLY)) {
            if (!hasTable(db, "DOWNLOADS") || !hasTable(db, "DOWNLOAD_DIRNAME"))
                throw new IOException("EhViewer 数据库缺少 DOWNLOADS 或 DOWNLOAD_DIRNAME 表");
            try (Cursor rows = completed(db, signal)) {
                while (rows.moveToNext()) {
                    check(signal);
                    String path = rows.isNull(0) ? "" : rows.getString(0).replace('\\', '/');
                    Download download = new Download(rows, path);
                    try {
                        if (progress != null) progress.onProgress(download.title, BookStore.ImportPhase.COPY, 0, -1);
                        check(signal);
                        Uri directory = directories.find(path);
                        result.record(store.importComicFolder(treeUri, directory, signal, null, progress,
                                download.title, download));
                    } catch (Exception failure) {
                        check(signal);
                        String reason = failure.getMessage();
                        if (reason == null || reason.isEmpty()) reason = failure.getClass().getSimpleName();
                        String message = download.title + "：" + reason;
                        result.failures.add(message.length() > 400 ? message.substring(0, 400) + "…" : message);
                    }
                }
            }
        } catch (OperationCanceledException canceled) {
            result.stopped = true;
        }
        return result;
    }

    private static boolean hasTable(SQLiteDatabase db, String table) {
        try (Cursor cursor = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND upper(name)=?", new String[]{table})) {
            return cursor.moveToFirst();
        }
    }

    /** 同一父目录只查询一次。SAF 的文档标识不一定是路径，必须逐级按显示名定位。 */
    private static final class Directories {
        private final ContentResolver resolver;
        private final Uri tree;
        private final CancellationSignal signal;
        private final Map<String, Map<String, String>> children = new HashMap<>();
        private int inspected;

        Directories(ContentResolver resolver, Uri tree, CancellationSignal signal) {
            this.resolver = resolver;
            this.tree = tree;
            this.signal = signal;
        }

        Uri find(String path) throws IOException {
            if (path.trim().isEmpty()) throw new IOException("下载目录为空或未记录");
            if (!VeneraComicsFormat.safeArchiveEntry(path)) throw new IOException("下载目录路径无效");
            String id = DocumentsContract.getTreeDocumentId(tree);
            for (String part : path.split("/")) {
                check(signal);
                Map<String, String> entries = children.get(id);
                if (entries == null) {
                    entries = read(id);
                    children.put(id, entries);
                }
                id = entries.get(part);
                if (id == null || id.isEmpty()) throw new IOException("下载目录不存在、重名或无法读取：" + path);
            }
            return DocumentsContract.buildDocumentUriUsingTree(tree, id);
        }

        private Map<String, String> read(String parent) throws IOException {
            Map<String, String> entries = new HashMap<>();
            Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
            String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
            try (Cursor cursor = resolver.query(uri, projection, null, null, null, signal)) {
                if (cursor == null) throw new IOException("无法读取下载目录");
                while (cursor.moveToNext()) {
                    check(signal);
                    if (++inspected > DirectoryScanner.MAX_ENTRIES) throw new IOException("下载目录条目超过上限");
                    if (!DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) continue;
                    String name = cursor.getString(1), id = cursor.getString(0);
                    // 同一显示名对应不同文档时不猜测，避免错配漫画。重复返回同一条记录则可以复用。
                    if (name != null && id != null) entries.merge(name, id, (a, b) -> a.equals(b) ? a : "");
                }
            }
            return entries;
        }
    }

    private static File copyDatabase(Context context, Uri uri, CancellationSignal signal) throws IOException {
        File target = File.createTempFile("openleaf-ehviewer-", ".db", context.getCacheDir());
        boolean complete = false;
        try {
            ContentResolver resolver = context.getContentResolver();
            try (InputStream input = resolver.openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(target)) {
                if (input == null) throw new IOException("无法读取 EhViewer 数据库");
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    check(signal);
                    total += count;
                    if (total > MAX_DATABASE_BYTES) throw new IOException("EhViewer 数据库超过 128 MiB");
                    output.write(buffer, 0, count);
                }
            }
            check(signal);
            complete = true;
            return target;
        } finally {
            if (!complete && !target.delete()) target.deleteOnExit();
        }
    }

    static String categoryTag(int category) {
        if (category <= 0) return CATEGORY_TAGS[0];
        int bit = 31 - Integer.numberOfLeadingZeros(category);
        return CATEGORY_TAGS[Math.min(bit, CATEGORY_TAGS.length - 1)];
    }

    private static void check(CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
    }
}
