package org.openleaf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.CancellationSignal;
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import org.openleaf.reader.core.ComicZipNames;
import org.openleaf.reader.core.VeneraComicsFormat;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.function.Supplier;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Validate a CBZ and prepare a shelf thumbnail without extracting its pages to disk. */
final class ComicZipImport {
    final ComicFlow.ComicMeta meta;
    final String coverName;
    final ComicInfo info;
    final List<String> tags;

    private ComicZipImport(ComicFlow.ComicMeta meta, String coverName, ComicInfo info, List<String> tags) {
        this.meta = meta;
        this.coverName = coverName;
        this.info = info;
        this.tags = tags;
    }

    static ComicZipImport prepare(Context context, File file, CancellationSignal signal) throws IOException {
        return prepare(context, file, signal, null);
    }

    /** 自选封面只用作书架缩略图；正文校验和归档内的原封面索引保持独立。 */
    static ComicZipImport prepare(Context context, File file, CancellationSignal signal,
                                  Supplier<byte[]> shelfCover) throws IOException {
        String saved = null;
        try {
            ComicZipImport result;
            // 书架封面、页数与阅读器复用同一条目名，不能在原始 CBZ 上另做转码副本。
            try (ZipFile zip = ComicZipNames.open(file, context.getCacheDir(), () -> check(signal))) {
                if (zip.size() > ComicFlow.MAX_ENTRIES) throw new IOException("压缩包条目数超限");
                List<String> names = new ArrayList<>();
                VeneraComicsFormat.ArchivePaths paths = new VeneraComicsFormat.ArchivePaths();
                long total = 0;
                VeneraComicMetadata metadata = new VeneraComicMetadata();
                byte[] buffer = new byte[32 * 1024];
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    check(signal);
                    ZipEntry entry = entries.nextElement();
                    String name = paths.addZipEntry(entry.getName());
                    if (name != null) names.add(name);
                    if (entry.getSize() > ComicFlow.MAX_ENTRY_BYTES || entry.getSize() > ComicFlow.MAX_UNCOMPRESSED - total)
                        throw new IOException("漫画压缩包展开大小超限");
                    CRC32 crc = new CRC32();
                    try (InputStream in = zip.getInputStream(entry)) {
                        // 逐条按已预留的声明长度读取，避免损坏的内层条目突破合集累计预算。
                        long count = transfer(in, name == null ? null : metadata.capture(name), buffer,
                                entry.getSize(), crc, () -> check(signal));
                        if (count != entry.getSize() || crc.getValue() != entry.getCrc())
                            throw new IOException("漫画压缩包条目校验失败");
                        total += count;
                    }
                }
                paths.verifyParents(() -> check(signal));
                // 书架和阅读器使用逻辑路径排序、记录封面，仅在取原图时换回 ZIP 原名。
                ComicFlow.ArchivePages meta = ComicFlow.archivePages(names);
                // XML 已随条目校验收集，不再为书架单独打开它，保证与流式阅读采用相同书根。
                ComicInfo info = metadata.info();
                List<String> pages = meta.pages;
                // 指定的正文封面本身即可证明有可解码的正文，不需要改动页序或复制一份图片。
                String shared = metadata.sharedCover(pages);
                Bitmap bitmap = shared == null ? null : decode(zip, paths.originalName(shared), signal);
                String selected = shared;
                if (bitmap == null) {
                    for (String page : pages) {
                        if (page.equals(shared)) continue;
                        bitmap = decode(zip, paths.originalName(page), signal);
                        if (bitmap != null) { selected = page; break; }
                    }
                }
                if (bitmap == null) throw new IOException("漫画没有可解码的正文图片");
                // A dedicated cover must not make an otherwise unreadable archive importable.
                if (!pages.contains(meta.coverEntry)) {
                    Bitmap fallback = bitmap;
                    try {
                        Bitmap dedicated = decode(zip, paths.originalName(meta.coverEntry), signal);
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
                if (shelfCover != null) {
                    try {
                        check(signal);
                        byte[] bytes = shelfCover.get();
                        if (bytes != null) saved = CoverFiles.importBytes(context, bytes);
                    } catch (IOException invalidCover) {
                        // 图片损坏、尺寸超限或当前设备不支持时，继续使用已验证的原封面。
                    } catch (RuntimeException canceled) {
                        bitmap.recycle();
                        throw canceled;
                    }
                }
                if (saved == null) saved = CoverFiles.saveJpeg(context, bitmap);
                else bitmap.recycle();
                result = new ComicZipImport(new ComicFlow.ComicMeta(pages.size(), selected), saved, info, metadata.tags());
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
