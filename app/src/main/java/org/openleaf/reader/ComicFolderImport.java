package org.openleaf.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;

import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.VeneraComicsFormat;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 文件名：ComicFolderImport.java
 * 所属模块：Android / 本地漫画导入
 * 文件职责：将 SAF 授权漫画目录中的图片按稳定自然序封装为 CBZ，交给现有漫画入库校验和持久化流程。
 */
final class ComicFolderImport {
    private ComicFolderImport() {}

    private static final class Folder {
        final String id;
        final String path;
        final int depth;

        Folder(String id, String path, int depth) {
            this.id = id;
            this.path = path;
            this.depth = depth;
        }
    }

    /**
     * 将所选目录内可读图片制成临时 CBZ。条目名保留相对目录，从而兼容 ComicActivity 的章节识别。
     * 临时文件归调用方负责删除；任何取消、权限或容量错误都会在返回前清理半成品。
     */
    static File createArchive(Context context, Uri treeUri, Uri directoryUri, CancellationSignal signal)
            throws IOException {
        if (context == null || treeUri == null || directoryUri == null) throw new IOException("漫画文件夹来源无效");
        ContentResolver resolver = context.getContentResolver();
        String rootId;
        try {
            rootId = DocumentsContract.getDocumentId(directoryUri);
        } catch (RuntimeException invalid) {
            throw new IOException("无法读取漫画文件夹授权", invalid);
        }
        if (rootId == null || rootId.isEmpty()) throw new IOException("漫画文件夹缺少目录标识");

        ArrayDeque<Folder> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        Map<String, Uri> pages = new HashMap<>();
        ComicFolderArchive<Uri> book = new ComicFolderArchive<>();
        pending.add(new Folder(rootId, "", 0));
        visited.add(rootId);
        int inspected = 0;
        long totalBytes = 0;
        String[] projection = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
        };
        while (!pending.isEmpty()) {
            check(signal);
            Folder folder = pending.removeFirst();
            if (folder.depth > DirectoryScanner.MAX_DEPTH) throw new IOException("漫画文件夹层级过深");
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, folder.id);
            try (Cursor cursor = resolver.query(children, projection, null, null, null, signal)) {
                if (cursor == null) throw new IOException("无法读取漫画文件夹：" + folder.path);
                while (cursor.moveToNext()) {
                    check(signal);
                    if (++inspected > ComicFlow.MAX_ENTRIES) throw new IOException("漫画文件夹条目超过上限");
                    String childId = cursor.getString(0);
                    String name = cursor.getString(1);
                    String mime = cursor.getString(2);
                    if (childId == null || childId.isEmpty() || name == null || name.isEmpty()) continue;
                    // 提供器返回的是单个显示名，不允许它伪造章节目录或覆盖同名图片。
                    if (!VeneraComicsFormat.safeComponent(name)) throw new IOException("漫画文件名无效：" + name);
                    if (VeneraComicsFormat.hidden(name)) continue;
                    String path = folder.path.isEmpty() ? name : folder.path + "/" + name;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if (visited.add(childId)) pending.addLast(new Folder(childId, path, folder.depth + 1));
                        continue;
                    }
                    long size = cursor.isNull(3) ? -1 : cursor.getLong(3);
                    if (folder.depth == 0 && ("metadata.json".equalsIgnoreCase(name) || "ComicInfo.xml".equalsIgnoreCase(name))) {
                        book.sidecar(name, DocumentsContract.buildDocumentUriUsingTree(treeUri, childId));
                        continue;
                    }
                    if (!ComicFlow.isImage(name)) continue;
                    if (size > ComicFlow.MAX_ENTRY_BYTES || (size >= 0 && size > ComicFlow.MAX_UNCOMPRESSED - totalBytes))
                        throw new IOException("漫画图片总大小超过安全上限");
                    if (size > 0) totalBytes += size;
                    Uri imageUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    if (pages.put(path, imageUri) != null) throw new IOException("漫画图片路径重复：" + path);
                }
            }
        }

        File archive = File.createTempFile("openleaf-comic-folder-", ".cbz", context.getCacheDir());
        boolean complete = false;
        try {
            // 提供器可能不报告大小，正文和可选清单都必须按实际读取量限流。
            byte[] buffer = new byte[64 * 1024];
            ComicFolderArchive.Copy<Uri> copy = (uri, output, limit) -> {
                check(signal);
                try (InputStream input = resolver.openInputStream(uri)) {
                    if (input == null) throw new IOException("无法打开漫画文件夹中的文件");
                    return ComicZipImport.transfer(input, output, buffer, limit, null, () -> check(signal));
                }
            };
            book.write(archive, new ArrayList<>(pages.keySet()), copy,
                    (name, output, limit) -> copy.transfer(pages.get(name), output, limit));
            check(signal);
            complete = true;
            return archive;
        } catch (SecurityException denied) {
            throw new IOException("漫画文件夹读取授权已失效", denied);
        } finally {
            if (!complete) archive.delete();
        }
    }

    private static void check(CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
    }
}
