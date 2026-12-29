package org.openleaf.reader.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 持久化书籍章节索引缓存（跨开书复用）。
 *
 * <p>解决「每次打开同一本书都要从零扫描全本、重新检测编码、重新按正则分章、重新写 20MB UTF-16LE 临时文件，
 * 退出阅读器时又直接删除」的根本瓶颈。缓存落盘在 {@code cacheDir/book-index-v1/}，
 * 按源文件指纹（路径/稳定标识 + 长度 + mtime + 格式 + 分章规则 + 编码覆盖）索引，
 * 二次开书只需读几十 KB 的 {@code .meta} 元数据并直接打开已落盘的 {@code .bin}。</p>
 */
public final class BookIndexCache {
    private static final String SUBDIR = "book-index-v1";
    private static final int MAGIC = 0x4F4C4958; // "OLIX"
    private static final int FORMAT_VERSION = 1;
    private static final int MAX_ENTRIES = 24;
    private static final long MAX_TOTAL_BYTES = 200L * 1024L * 1024L;

    private BookIndexCache() { }

    static final class Entry {
        final String title;
        final LazyChapterBook.Section[] sections;
        final long[] offsets;
        final int[] byteLengths;
        final List<MobiChapters.TocEntry> toc;
        final File binFile;

        Entry(String title, LazyChapterBook.Section[] sections, long[] offsets, int[] byteLengths,
              List<MobiChapters.TocEntry> toc, File binFile) {
            this.title = title;
            this.sections = sections;
            this.offsets = offsets;
            this.byteLengths = byteLengths;
            this.toc = toc;
            this.binFile = binFile;
        }
    }

    /**
     * 计算稳定缓存键。若文件为无稳定标识的 {@code /proc/self/fd/*}，返回 null（不走持久缓存）。
     */
    static String cacheKey(File file, String kind, ChapterRule rule, Charset override, String stableIdentity) {
        if (file == null) return null;
        String baseId;
        if (stableIdentity != null && !stableIdentity.isEmpty()) {
            baseId = "id:" + stableIdentity;
        } else {
            String path = file.getAbsolutePath();
            if (path.startsWith("/proc/self/fd/")) return null;
            baseId = "file:" + path + "|" + file.length() + "|" + file.lastModified();
        }
        String ruleKey = rule == null
                ? "conservative"
                : rule.mode().name() + ":" + rule.presetMask() + ":" + rule.customRegex();
        String encKey = override == null ? "auto" : override.name();
        String raw = "v" + FORMAT_VERSION + "|" + baseId + "|" + (kind == null ? "" : kind)
                + "|" + ruleKey + "|" + encKey
                + ("txt".equals(kind) ? "|txt-heading-v3" : "");
        return sha256Prefix(raw);
    }

    static File cacheDir(File rootCacheDir) {
        if (rootCacheDir == null) return null;
        File dir = new File(rootCacheDir, SUBDIR);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        return dir;
    }

    /** 尝试命中持久化索引缓存；校验魔数、版本及 .bin 文件大小，任意异常均静默回退重建。 */
    static Entry load(File rootCacheDir, String key, int maxChapters) {
        if (key == null || rootCacheDir == null) return null;
        File dir = new File(rootCacheDir, SUBDIR);
        if (!dir.isDirectory()) return null;
        File metaFile = new File(dir, key + ".meta");
        File binFile = new File(dir, key + ".bin");
        if (!metaFile.isFile() || !binFile.isFile()) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(metaFile), 16384))) {
            int magic = in.readInt();
            int version = in.readInt();
            if (magic != MAGIC || version != FORMAT_VERSION) return null;
            long expectedBinSize = in.readLong();
            if (expectedBinSize <= 0 || binFile.length() != expectedBinSize) return null;
            String title = in.readUTF();
            int count = in.readInt();
            if (count <= 0 || count > maxChapters)
                throw new IOException("索引章节数超出当前格式上限");
            LazyChapterBook.Section[] sections = new LazyChapterBook.Section[count];
            long[] offsets = new long[count];
            int[] byteLengths = new int[count];
            for (int i = 0; i < count; i++) {
                String sTitle = in.readUTF();
                String chapterKey = in.readUTF();
                int spineIndex = in.readInt();
                int sourceStart = in.readInt();
                int charCount = in.readInt();
                int byteSize = in.readInt();
                long offset = in.readLong();
                int cacheLen = in.readInt();
                if (offset < 0 || cacheLen < 0 || offset + cacheLen > expectedBinSize) return null;
                sections[i] = new LazyChapterBook.Section(sTitle, chapterKey, spineIndex, sourceStart, charCount, byteSize);
                offsets[i] = offset;
                byteLengths[i] = cacheLen;
            }
            int tocCount = in.readInt();
            if (tocCount < 0 || tocCount > 50000) return null;
            List<MobiChapters.TocEntry> toc = new ArrayList<>(tocCount);
            for (int i = 0; i < tocCount; i++) {
                String tTitle = in.readUTF();
                int depth = in.readInt();
                int chapterIndex = in.readInt();
                int charOffset = in.readInt();
                toc.add(new MobiChapters.TocEntry(tTitle, depth, chapterIndex, charOffset));
            }
            // 更新 mtime 用于 LRU 淘汰
            long now = System.currentTimeMillis();
            metaFile.setLastModified(now);
            binFile.setLastModified(now);
            return new Entry(title, sections, offsets, byteLengths, toc, binFile);
        } catch (Throwable ignored) {
            // 缓存损坏时静默删除并回退到重建
            metaFile.delete();
            binFile.delete();
            return null;
        }
    }

    /**
     * 原子提交：把临时生成的 .bin 移入缓存目录并写入 .meta。
     * 成功返回持久化后的 .bin 文件；失败返回 null（调用方继续使用原临时文件）。
     */
    static File commit(File rootCacheDir, String key, File tempBin, String title,
                       LazyChapterBook.Section[] sections, long[] offsets, int[] byteLengths,
                       List<MobiChapters.TocEntry> toc) {
        if (key == null || rootCacheDir == null || tempBin == null || !tempBin.isFile()) return null;
        File dir = cacheDir(rootCacheDir);
        if (dir == null) return null;
        File targetBin = new File(dir, key + ".bin");
        File targetMeta = new File(dir, key + ".meta");
        File tempMeta = new File(dir, key + ".meta.tmp." + System.nanoTime());
        try {
            // 优先原子 rename，同一 cacheDir 下 O(1) 完成
            if (targetBin.exists()) targetBin.delete();
            boolean moved = tempBin.renameTo(targetBin);
            if (!moved) {
                copyFile(tempBin, targetBin);
                tempBin.delete();
            }
            long binSize = targetBin.length();
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tempMeta), 16384))) {
                out.writeInt(MAGIC);
                out.writeInt(FORMAT_VERSION);
                out.writeLong(binSize);
                out.writeUTF(title == null ? "" : title);
                out.writeInt(sections.length);
                for (int i = 0; i < sections.length; i++) {
                    LazyChapterBook.Section s = sections[i];
                    out.writeUTF(s.title == null ? "" : s.title);
                    out.writeUTF(s.chapterKey == null ? "" : s.chapterKey);
                    out.writeInt(s.spineIndex);
                    out.writeInt(s.sourceStart);
                    out.writeInt(s.charCount);
                    out.writeInt(s.byteSize);
                    out.writeLong(offsets[i]);
                    out.writeInt(byteLengths[i]);
                }
                int tocSize = toc == null ? 0 : toc.size();
                out.writeInt(tocSize);
                for (int i = 0; i < tocSize; i++) {
                    MobiChapters.TocEntry e = toc.get(i);
                    out.writeUTF(e.title == null ? "" : e.title);
                    out.writeInt(e.depth);
                    out.writeInt(e.chapterIndex);
                    out.writeInt(e.charOffset);
                }
                out.flush();
            }
            if (targetMeta.exists()) targetMeta.delete();
            if (!tempMeta.renameTo(targetMeta)) {
                tempMeta.delete();
                return null;
            }
            evictIfNeeded(dir, key);
            return targetBin;
        } catch (Throwable ignored) {
            tempMeta.delete();
            return null;
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        byte[] buf = new byte[65536];
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void evictIfNeeded(File dir, String keepKey) {
        File[] metas = dir.listFiles((d, name) -> name.endsWith(".meta"));
        if (metas == null || metas.length == 0) return;
        Arrays.sort(metas, Comparator.comparingLong(File::lastModified));
        long totalBytes = 0;
        for (File meta : metas) {
            String k = meta.getName().substring(0, meta.getName().length() - 5);
            File bin = new File(dir, k + ".bin");
            totalBytes += meta.length() + (bin.isFile() ? bin.length() : 0);
        }
        int remaining = metas.length;
        for (File meta : metas) {
            if (remaining <= MAX_ENTRIES && totalBytes <= MAX_TOTAL_BYTES) break;
            String k = meta.getName().substring(0, meta.getName().length() - 5);
            if (k.equals(keepKey)) continue;
            File bin = new File(dir, k + ".bin");
            long freed = meta.length() + (bin.isFile() ? bin.length() : 0);
            meta.delete();
            if (bin.isFile()) bin.delete();
            totalBytes -= freed;
            remaining--;
        }
    }

    private static String sha256Prefix(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                int v = digest[i] & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }
}
