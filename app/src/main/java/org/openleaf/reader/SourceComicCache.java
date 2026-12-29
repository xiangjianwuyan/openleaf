package org.openleaf.reader;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import org.json.JSONObject;
import org.openleaf.reader.core.ComicFlow;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Serializes one adapter chapter to a private CBZ and hands it to the common importer. */
final class SourceComicCache {
    private static final int IMAGE_LIMIT = 12 * 1024 * 1024;
    private static final long ZIP_OVERHEAD = 512 * 1024;
    interface Progress { void update(int done, int total); }

    static BookStore.ImportResult save(Context app, MediaSourceClient client, MediaSourceClient.Source source,
            MediaSourceClient.Detail detail, MediaSourceClient.Chapter chapter, CancellationSignal signal,
            Progress progress) throws Exception {
        return save(app, client, source, detail, chapter, signal, progress, false);
    }

    static SourceComicIndex.Key key(MediaSourceClient.Source source, MediaSourceClient.Detail detail,
                                    MediaSourceClient.Chapter chapter) {
        return new SourceComicIndex.Key(source.id, detail.workId, chapter.id);
    }

    static BookStore.ImportResult save(Context app, MediaSourceClient client, MediaSourceClient.Source source,
            MediaSourceClient.Detail detail, MediaSourceClient.Chapter chapter, CancellationSignal signal,
            Progress progress, boolean refresh) throws Exception {
        return save(app, key(source, detail, chapter), detail, chapter, signal, progress, refresh,
                () -> client.pages(source, chapter.id, signal),
                (url, cover, limit) -> client.image(url, limit, signal));
    }

    interface Pages { List<String> load() throws Exception; }
    interface Images { byte[] load(String url, boolean cover, int limit) throws Exception; }

    static BookStore.ImportResult save(Context app, SourceComicIndex.Key key,
            MediaSourceClient.Detail detail, MediaSourceClient.Chapter chapter, CancellationSignal signal,
            Progress progress, boolean refresh, Pages pageLoader, Images images) throws Exception {
        signal.throwIfCanceled();
        BookStore store = new BookStore(app);
        BookStore.SourceComicSnapshot before = store.sourceComic(key, signal);
        if (before.usable && !refresh) return new BookStore.ImportResult(before.book, true);
        List<String> pages = pageLoader.load();
        if (pages.isEmpty() || pages.size() > MediaSourceClient.MAX_PAGES) throw new IOException("图片页数须在1–2000之间");
        File directory = new File(app.getFilesDir(), "downloads");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("无法创建应用下载目录");
        File staged = File.createTempFile("comic-cache-", ".cbz", directory);
        String title = detail.chapters.size() == 1 && detail.title.equals(chapter.title)
                ? detail.title : detail.title + " · " + chapter.title;
        try {
            byte[] metadata = new JSONObject().put("title", title).toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream file = new FileOutputStream(staged);
                    ZipOutputStream out = new ZipOutputStream(file)) {
                // Source images are already compressed; fixed timestamps keep byte dedup stable.
                out.setLevel(0);
                long budget = ComicFlow.MAX_UNCOMPRESSED - ZIP_OVERHEAD - metadata.length;
                entry(out, "metadata.json", metadata);
                for (int i = 0; i < pages.size(); i++) {
                    signal.throwIfCanceled();
                    if (budget < 1) throw new IOException("章节超过缓存大小上限");
                    byte[] bytes = images.load(pages.get(i), false, (int) Math.min(budget, IMAGE_LIMIT));
                    String extension = imageExtension(bytes);
                    if (extension == null) throw new IOException("第 " + (i + 1) + " 页不是支持的图片");
                    entry(out, String.format(Locale.ROOT, "%06d%s", i + 1, extension), bytes);
                    budget -= bytes.length;
                    if (progress != null) progress.update(i + 1, pages.size());
                }
                if (detail.cover != null && budget > 0) {
                    byte[] cover = null;
                    try { cover = images.load(detail.cover, true, (int) Math.min(budget, IMAGE_LIMIT)); }
                    catch (OperationCanceledException cancelled) { throw cancelled; }
                    catch (Exception unavailable) { signal.throwIfCanceled(); /* The first page covers offline fallback. */ }
                    if (cover != null) {
                        String extension = imageExtension(cover);
                        if (extension != null) entry(out, "cover" + extension, cover);
                    }
                }
                out.finish();
                file.getFD().sync();
            }
            signal.throwIfCanceled();
            return store.publishSourceComic(key, before, staged, title, signal);
        } finally {
            staged.delete();
        }
    }

    private static String imageExtension(byte[] bytes) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (opts.outMimeType == null || opts.outWidth < 1 || opts.outHeight < 1
                || opts.outWidth > 60000 || opts.outHeight > 60000) return null;
        String mime = opts.outMimeType;
        BitmapFactory.Options sampled = new BitmapFactory.Options();
        sampled.inSampleSize = 1;
        while (opts.outWidth / sampled.inSampleSize > 1024 || opts.outHeight / sampled.inSampleSize > 1024)
            sampled.inSampleSize *= 2;
        android.graphics.Bitmap preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, sampled);
        if (preview == null) return null;
        preview.recycle();
        switch (mime) {
            case "image/jpeg": return ".jpg";
            case "image/png": return ".png";
            case "image/webp": return ".webp";
            case "image/gif": return ".gif";
            case "image/bmp": case "image/x-ms-bmp": return ".bmp";
            case "image/avif": return ".avif";
            case "image/heif": case "image/heic": return ".heic";
            default: return null;
        }
    }

    private static void entry(ZipOutputStream out, String name, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }
}
