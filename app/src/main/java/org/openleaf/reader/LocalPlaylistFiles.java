package org.openleaf.reader;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import org.openleaf.reader.core.LocalM3u;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Resolves only named children of a user-selected local Android document tree. */
final class LocalPlaylistFiles {
    private static final String AUTHORITY = "com.android.externalstorage.documents";
    private final ContentResolver resolver;
    private final Uri tree;
    private final String root;
    private final Map<String, Map<String, Entry>> directories = new HashMap<>();
    private int rows;

    LocalPlaylistFiles(ContentResolver resolver, Uri tree) throws IOException {
        if (!"content".equals(tree.getScheme()) || !AUTHORITY.equals(tree.getAuthority())
                || !DocumentsContract.isTreeUri(tree)) throw new IOException("请选择设备上的本地文件夹");
        this.resolver = resolver;
        this.tree = tree;
        root = DocumentsContract.getTreeDocumentId(tree);
    }

    Map<String, Uri> playlists() throws IOException {
        Map<String, Uri> result = new TreeMap<>();
        for (Map.Entry<String, Entry> row : children(root).entrySet()) {
            Entry file = row.getValue();
            String name = row.getKey().toLowerCase(Locale.ROOT);
            if (file != null && !file.directory && (name.endsWith(".m3u") || name.endsWith(".m3u8"))) {
                result.put(row.getKey(), document(file));
            }
        }
        return result;
    }

    Result read(Uri playlist) throws IOException {
        LocalM3u.Result parsed;
        try (InputStream in = resolver.openInputStream(playlist)) {
            if (in == null) throw new IOException("无法读取清单");
            parsed = LocalM3u.parse(in);
        } catch (IOException failure) {
            throw new IOException("无法读取清单，请使用不超过 256 KB 的 UTF-8 文件", failure);
        }
        if (parsed.hls) throw new IOException("这是 HLS 流媒体清单，未导入或联网");
        Result result = new Result(parsed.skipped);
        for (String path : parsed.paths) {
            String[] names = path.split("/");
            String parent = root;
            for (int i = 0; i < names.length; i++) {
                Entry file = children(parent).get(names[i]);
                if (file == null || file.directory != (i < names.length - 1)) { result.missing++; break; }
                if (file.directory) parent = file.id;
                else result.uris.add(document(file).toString());
            }
        }
        return result;
    }

    private Uri document(Entry file) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, file.id);
    }

    private Map<String, Entry> children(String parent) throws IOException {
        Map<String, Entry> cached = directories.get(parent);
        if (cached != null) return cached;
        if (directories.size() >= 256) throw new IOException("清单引用的目录过多");
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        Map<String, Entry> files = new HashMap<>();
        try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cursor == null) throw new IOException("无法读取所选文件夹");
            while (cursor.moveToNext()) {
                if (++rows > 20000) throw new IOException("文件夹条目过多，请选择更小的目录");
                String name = cursor.getString(0);
                String id = cursor.getString(1);
                if (name == null || id == null) continue;
                if (files.containsKey(name)) files.put(name, null);
                else files.put(name, new Entry(id, Document.MIME_TYPE_DIR.equals(cursor.getString(2))));
            }
        }
        directories.put(parent, files);
        return files;
    }

    private static final class Entry {
        final String id;
        final boolean directory;
        Entry(String id, boolean directory) { this.id = id; this.directory = directory; }
    }

    static final class Result {
        final List<String> uris = new ArrayList<>();
        final int skipped;
        int missing;
        Result(int skipped) { this.skipped = skipped; }
    }
}
