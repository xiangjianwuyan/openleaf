package org.openleaf.reader.core;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 纯 JVM ZIP/CBZ 压缩包虚拟文件系统（v0.76.0，零 Android 依赖）。
 * 支持透明目录树浏览（自动补全隐式父目录）、Zip Slip 路径穿越拦截与有界单文件解压。
 */
public final class ArchiveVirtualProvider implements StorageProvider, Closeable {

    public static final int MAX_ENTRIES = 20000;
    public static final long DEFAULT_MAX_EXTRACT_BYTES = 256L * 1024L * 1024L;

    private final File archiveFile;
    private final ZipFile zipFile;
    private final Map<String, StorageEntry> entryByPath = new LinkedHashMap<>();
    private final Map<String, ZipEntry> zipEntryByPath = new HashMap<>();
    private final Map<String, List<StorageEntry>> childrenByDir = new HashMap<>();
    private final int skippedUnsafeCount;

    public ArchiveVirtualProvider(File archiveFile) throws IOException {
        if (archiveFile == null || !archiveFile.isFile()) {
            throw new IOException("压缩包文件不存在");
        }
        this.archiveFile = archiveFile;
        this.zipFile = new ZipFile(archiveFile);
        int unsafe = 0;
        try {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            int accepted = 0;
            while (entries.hasMoreElements()) {
                ZipEntry ze = entries.nextElement();
                String rawName = ze.getName();
                String safePath;
                try {
                    safePath = StorageProvider.requireSafeArchiveEntryPath(rawName);
                } catch (IllegalArgumentException badPath) {
                    unsafe++;
                    continue;
                }
                if (++accepted > MAX_ENTRIES) {
                    throw new IOException("压缩包条目超过上限（" + MAX_ENTRIES + "）");
                }
                boolean isDir = ze.isDirectory() || (rawName != null && (rawName.endsWith("/") || rawName.endsWith("\\")));
                long time = ze.getTime() > 0 ? ze.getTime() : archiveFile.lastModified();
                ensureParentDirs(safePath, time);
                if (isDir) {
                    if (!entryByPath.containsKey(safePath)) {
                        entryByPath.put(safePath, new StorageEntry(
                                safePath,
                                baseName(safePath),
                                true,
                                0L,
                                time,
                                "vnd.android.document/directory"));
                    }
                } else {
                    String name = baseName(safePath);
                    entryByPath.put(safePath, new StorageEntry(
                            safePath,
                            name,
                            false,
                            Math.max(0L, ze.getSize()),
                            time,
                            guessMimeType(name)));
                    zipEntryByPath.put(safePath, ze);
                }
            }
            buildChildrenIndex();
            this.skippedUnsafeCount = unsafe;
        } catch (IOException | RuntimeException error) {
            try {
                zipFile.close();
            } catch (IOException ignored) {
            }
            throw error;
        }
    }

    public static boolean isZipArchiveName(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        return lower.endsWith(".zip") || lower.endsWith(".cbz");
    }

    public String archiveName() {
        return archiveFile.getName();
    }

    public int entryCount() {
        return entryByPath.size();
    }

    public int skippedUnsafeEntries() {
        return skippedUnsafeCount;
    }

    @Override
    public String scheme() {
        return "archive";
    }

    @Override
    public List<StorageEntry> list(String directoryPath) throws IOException {
        String norm = StorageProvider.normalizeVirtualPath(directoryPath);
        if (!norm.isEmpty()) {
            StorageEntry dir = entryByPath.get(norm);
            if (dir == null || !dir.directory) {
                throw new IOException("压缩包内目录不存在：" + norm);
            }
        }
        List<StorageEntry> children = childrenByDir.get(norm);
        if (children == null || children.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(children);
    }

    @Override
    public StorageEntry stat(String path) throws IOException {
        String norm = StorageProvider.normalizeVirtualPath(path);
        if (norm.isEmpty()) {
            return new StorageEntry("", archiveFile.getName(), true, 0L, archiveFile.lastModified(), "vnd.android.document/directory");
        }
        StorageEntry entry = entryByPath.get(norm);
        if (entry == null) {
            throw new IOException("压缩包内条目不存在：" + norm);
        }
        return entry;
    }

    @Override
    public InputStream openInputStream(String path) throws IOException {
        String norm = StorageProvider.normalizeVirtualPath(path);
        ZipEntry ze = zipEntryByPath.get(norm);
        if (ze == null) {
            throw new IOException("压缩包内文件不存在或为目录：" + norm);
        }
        return zipFile.getInputStream(ze);
    }

    /**
     * 将单个压缩包文件有界解压至目标输出流，防止异常膨胀（Zip Bomb）。
     */
    public long extractEntryTo(String path, OutputStream out, long maxBytes) throws IOException {
        if (out == null) {
            throw new IllegalArgumentException("输出流为空");
        }
        long limit = maxBytes <= 0 ? DEFAULT_MAX_EXTRACT_BYTES : maxBytes;
        long total = 0L;
        byte[] buffer = new byte[16384];
        try (InputStream in = openInputStream(path)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > limit) {
                    throw new IOException("解压文件体积超过安全上限（" + limit + " 字节）");
                }
                out.write(buffer, 0, read);
            }
            out.flush();
        }
        return total;
    }

    @Override
    public void close() throws IOException {
        zipFile.close();
    }

    private void ensureParentDirs(String safePath, long time) {
        int slash = safePath.indexOf('/');
        while (slash > 0) {
            String dirPath = safePath.substring(0, slash);
            if (!entryByPath.containsKey(dirPath)) {
                entryByPath.put(dirPath, new StorageEntry(
                        dirPath,
                        baseName(dirPath),
                        true,
                        0L,
                        time,
                        "vnd.android.document/directory"));
            }
            slash = safePath.indexOf('/', slash + 1);
        }
    }

    private void buildChildrenIndex() {
        childrenByDir.put("", new ArrayList<StorageEntry>());
        for (StorageEntry entry : entryByPath.values()) {
            String parent = parentDir(entry.path);
            List<StorageEntry> siblings = childrenByDir.get(parent);
            if (siblings == null) {
                siblings = new ArrayList<>();
                childrenByDir.put(parent, siblings);
            }
            siblings.add(entry);
            if (entry.directory && !childrenByDir.containsKey(entry.path)) {
                childrenByDir.put(entry.path, new ArrayList<StorageEntry>());
            }
        }
        Comparator<StorageEntry> order = new Comparator<StorageEntry>() {
            @Override
            public int compare(StorageEntry a, StorageEntry b) {
                if (a.directory != b.directory) {
                    return a.directory ? -1 : 1;
                }
                return a.name.compareToIgnoreCase(b.name);
            }
        };
        for (List<StorageEntry> list : childrenByDir.values()) {
            Collections.sort(list, order);
        }
    }

    private static String parentDir(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static String baseName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    public static String guessMimeType(String name) {
        if (name == null) {
            return "application/octet-stream";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".markdown") || lower.endsWith(".lrc")) {
            return "text/plain";
        }
        if (lower.endsWith(".epub")) return "application/epub+zip";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".flac")) return "audio/flac";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".ogg") || lower.endsWith(".opus")) return "audio/ogg";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".zip") || lower.endsWith(".cbz")) return "application/zip";
        return "application/octet-stream";
    }
}
