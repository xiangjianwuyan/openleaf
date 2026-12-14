package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.util.List;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.MediaDownloads;
import org.openleaf.reader.core.MediaShadowPolicy;

/** Registers a completed video from the exact journal item, never by scanning downloads. */
final class VideoDownloadIndex {
    private VideoDownloadIndex() {}

    static MediaDownloads.Entry candidate(File root, List<ContentContracts.JobItem> items, String title)
            throws IOException {
        if (items.size() != 1) return null;
        ContentContracts.JobItem item = items.get(0);
        if (item.seq != 0 || item.state != ContentContracts.ItemState.DONE) return null;
        return MediaDownloads.publishedEntry(root, item.bookId, title == null ? item.relativePath : title);
    }

    static boolean needsRegistration(Context app, String source, List<ContentContracts.JobItem> items) {
        String key = MediaDownloads.keyFromJobSource(source);
        if (key == null || prefs(app).contains(key)) return false;
        try { return candidate(app.getFilesDir(), items, null) != null; }
        catch (IOException unavailable) { return false; }
    }

    static synchronized boolean register(Context app, String key, List<ContentContracts.JobItem> items, String title)
            throws IOException {
        MediaDownloads.Entry entry = candidate(app.getFilesDir(), items, title);
        if (entry == null) return false;
        SharedPreferences index = prefs(app);
        // Never replace a different indexed download for the same media item.
        MediaDownloads.Entry previous = MediaDownloads.decode(index.getString(key, null));
        if (index.contains(key) && (previous == null || !previous.relPath.equals(entry.relPath))) return false;
        boolean ok = index.edit().putString(key, MediaDownloads.encode(entry)).commit();
        if (ok) {
            // v0.75.0 — unified media_items shadow; rebuildable from this index.
            LibraryDatabase.upsertMediaShadow(LibraryDatabase.get(app).getWritableDatabase(),
                    MediaShadowPolicy.videoPath(key), "video",
                    title == null || title.isEmpty() ? entry.relPath : title,
                    0L, new File(app.getFilesDir(), entry.relPath).length(), "");
        }
        return ok;
    }

    /** v0.75.0 — drop a video shadow when its download index entry is removed. */
    static void unregister(Context app, String key) {
        if (key == null || key.isEmpty()) return;
        LibraryDatabase.deleteMediaShadows(LibraryDatabase.get(app).getWritableDatabase(),
                MediaShadowPolicy.videoPath(key));
    }

    private static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences(MediaDownloads.PREFS, Context.MODE_PRIVATE);
    }
}
