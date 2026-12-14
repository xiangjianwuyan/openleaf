package org.openleaf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.CancellationSignal;
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Validate a CBZ and prepare a shelf thumbnail without extracting its pages to disk. */
final class ComicZipImport {
    final ComicFlow.ComicMeta meta;
    final String coverName;
    final ComicInfo info;

    private ComicZipImport(ComicFlow.ComicMeta meta, String coverName, ComicInfo info) {
        this.meta = meta;
        this.coverName = coverName;
        this.info = info;
    }

    static ComicZipImport prepare(Context context, File file, CancellationSignal signal) throws IOException {
        String saved = null;
        try {
            ComicZipImport result;
            try (ZipFile zip = new ZipFile(file)) {
                if (zip.size() > ComicFlow.MAX_ENTRIES) throw new IOException("压缩包条目数超限");
                List<String> names = new ArrayList<>();
                java.util.Set<String> seen = new java.util.HashSet<>();
                long total = 0;
                byte[] buffer = new byte[32 * 1024];
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    check(signal);
                    ZipEntry entry = entries.nextElement();
                    if (!seen.add(entry.getName())) throw new IOException("漫画压缩包含重复条目");
                    if (!entry.isDirectory()) names.add(entry.getName());
                    if (entry.getSize() > ComicFlow.MAX_ENTRY_BYTES || entry.getSize() > ComicFlow.MAX_UNCOMPRESSED - total)
                        throw new IOException("漫画压缩包展开大小超限");
                    CRC32 crc = new CRC32();
                    try (InputStream in = zip.getInputStream(entry)) {
                        long count = transfer(in, null, buffer, ComicFlow.MAX_UNCOMPRESSED - total, crc, () -> check(signal));
                        if (count != entry.getSize() || crc.getValue() != entry.getCrc())
                            throw new IOException("漫画压缩包条目校验失败");
                        total += count;
                    }
                }
                ComicFlow.ComicMeta meta = ComicFlow.metaFrom(names);
                ComicInfo info = ComicInfo.read(zip, names);
                List<String> pages = ComicFlow.imagePages(names);
                String selected = pages.get(0);
                Bitmap bitmap = null;
                for (String page : pages) {
                    bitmap = decode(zip, page, signal);
                    if (bitmap != null) { selected = page; break; }
                }
                if (bitmap == null) throw new IOException("漫画没有可解码的正文图片");
                // A dedicated cover must not make an otherwise unreadable archive importable.
                if (!pages.contains(meta.coverEntry)) {
                    Bitmap fallback = bitmap;
                    try {
                        Bitmap dedicated = decode(zip, meta.coverEntry, signal);
                        if (dedicated != null) {
                            fallback.recycle();
                            bitmap = dedicated;
                            selected = meta.coverEntry;
                        }
                    } catch (IOException | RuntimeException error) {
                        fallback.recycle();
                        throw error;
                    }
                }
                saved = CoverFiles.saveJpeg(context, bitmap);
                result = new ComicZipImport(new ComicFlow.ComicMeta(meta.pageCount, selected), saved, info);
            }
            check(signal);
            saved = null; // Ownership transfers to the caller on success.
            return result;
        } finally {
            CoverFiles.discard(context, saved);
        }
    }

    private static Bitmap decode(ZipFile zip, String name, CancellationSignal signal) throws IOException {
        check(signal);
        ZipEntry entry = zip.getEntry(name);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream in = zip.getInputStream(entry)) { BitmapFactory.decodeStream(in, null, options); }
        if (options.outWidth < 1 || options.outHeight < 1 || options.outWidth > 60000 || options.outHeight > 60000) return null;
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1280) options.inSampleSize *= 2;
        try (InputStream in = zip.getInputStream(entry)) { return BitmapFactory.decodeStream(in, null, options); }
    }

    private static void check(CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
    }

    static long transfer(InputStream in, OutputStream out, byte[] buffer, long remaining, CRC32 crc, Runnable check)
            throws IOException {
        long count = 0;
        long limit = Math.min(remaining, ComicFlow.MAX_ENTRY_BYTES);
        while (true) {
            check.run();
            int n = in.read(buffer, 0, (int) Math.min(buffer.length, limit - count + 1));
            if (n < 0) return count;
            if (n > limit - count) throw new IOException("漫画压缩包展开大小超限");
            if (out != null) out.write(buffer, 0, n);
            if (crc != null) crc.update(buffer, 0, n);
            count += n;
        }
    }
}
