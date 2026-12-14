package org.openleaf.reader.core;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 统一存储与虚拟文件系统最小抽象（v0.76.0，纯 JVM，零 Android 依赖）。
 * 供本地 SAF、压缩包透明浏览（ArchiveVirtualProvider）及后续按需扩展（如 WebDAV）共用。
 */
public interface StorageProvider {

    enum ConflictPolicy {
        OVERWRITE,
        SKIP,
        AUTO_RENAME
    }

    final class StorageEntry {
        public final String path;
        public final String name;
        public final boolean directory;
        public final long size;
        public final long lastModifiedMs;
        public final String mimeType;

        public StorageEntry(
                String path,
                String name,
                boolean directory,
                long size,
                long lastModifiedMs,
                String mimeType) {
            this.path = path == null ? "" : path;
            this.name = name == null ? "" : name;
            this.directory = directory;
            this.size = size;
            this.lastModifiedMs = lastModifiedMs;
            this.mimeType = mimeType == null ? "" : mimeType;
        }
    }

    final class Breadcrumb {
        public final String label;
        public final String path;

        public Breadcrumb(String label, String path) {
            this.label = label;
            this.path = path;
        }
    }

    String scheme();

    List<StorageEntry> list(String directoryPath) throws IOException;

    StorageEntry stat(String path) throws IOException;

    InputStream openInputStream(String path) throws IOException;

    /**
     * 校验并规范化压缩包条目相对路径，严防 Zip Slip（../、绝对路径、盘符、空字符）。
     * 返回以 '/' 分隔且无首尾斜杠的规范相对路径；若条目非法则抛出 IllegalArgumentException。
     */
    static String requireSafeArchiveEntryPath(String rawPath) {
        if (rawPath == null) {
            throw new IllegalArgumentException("路径为空");
        }
        if (rawPath.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("路径包含非法空字符");
        }
        String unified = rawPath.replace('\\', '/').trim();
        if (unified.isEmpty()) {
            throw new IllegalArgumentException("路径为空");
        }
        if (unified.startsWith("/")) {
            throw new IllegalArgumentException("禁止绝对路径：" + rawPath);
        }
        if (unified.length() >= 2 && Character.isLetter(unified.charAt(0)) && unified.charAt(1) == ':') {
            throw new IllegalArgumentException("禁止包含盘符路径：" + rawPath);
        }
        String[] parts = unified.split("/");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                throw new IllegalArgumentException("检测到路径穿越：" + rawPath);
            }
            if (out.length() > 0) {
                out.append('/');
            }
            out.append(part);
        }
        if (out.length() == 0) {
            throw new IllegalArgumentException("路径无有效分段：" + rawPath);
        }
        return out.toString();
    }

    /**
     * 规范化虚拟目录路径：根路径返回 ""，子路径返回 "a/b"（无首尾斜杠）。
     * 含 ".." 或空字符时抛出 IllegalArgumentException。
     */
    static String normalizeVirtualPath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        if (rawPath.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("路径包含非法空字符");
        }
        String unified = rawPath.replace('\\', '/').trim();
        while (unified.startsWith("/")) {
            unified = unified.substring(1);
        }
        while (unified.endsWith("/")) {
            unified = unified.substring(0, unified.length() - 1);
        }
        if (unified.isEmpty()) {
            return "";
        }
        return requireSafeArchiveEntryPath(unified);
    }

    /**
     * 校验单个文件名是否合法（不含路径分隔符、控制字符或保留名）。
     */
    static boolean isValidFileName(String rawName) {
        if (rawName == null) {
            return false;
        }
        String name = rawName.trim();
        if (name.isEmpty() || name.length() > 200) {
            return false;
        }
        if (".".equals(name) || "..".equals(name)) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c < 0x20 || c == 0x7F) {
                return false;
            }
        }
        return true;
    }

    /**
     * 按冲突策略计算目标文件名；SKIP 返回 null，OVERWRITE 返回原目标名，AUTO_RENAME 返回不冲突的 "名称 (1).ext"。
     */
    static String resolveConflictName(
            String desiredName,
            Set<String> existingNames,
            ConflictPolicy policy) {
        if (!isValidFileName(desiredName)) {
            throw new IllegalArgumentException("非法文件名：" + desiredName);
        }
        String clean = desiredName.trim();
        ConflictPolicy effective = policy == null ? ConflictPolicy.AUTO_RENAME : policy;
        Set<String> lowerExisting = new HashSet<>();
        if (existingNames != null) {
            for (String item : existingNames) {
                if (item != null) {
                    lowerExisting.add(item.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        if (!lowerExisting.contains(clean.toLowerCase(Locale.ROOT))) {
            return clean;
        }
        if (effective == ConflictPolicy.OVERWRITE) {
            return clean;
        }
        if (effective == ConflictPolicy.SKIP) {
            return null;
        }
        int dot = splitExtensionIndex(clean);
        String base = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        for (int i = 1; i <= 9999; i++) {
            String candidate = base + " (" + i + ")" + ext;
            if (!lowerExisting.contains(candidate.toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
        throw new IllegalStateException("自动重命名次数超过上限：" + clean);
    }

    /**
     * 查找扩展名分隔点索引；隐藏文件（如 ".gitignore"）与无扩展名返回 -1。
     */
    static int splitExtensionIndex(String fileName) {
        if (fileName == null) {
            return -1;
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 && dot < fileName.length() - 1 ? dot : -1;
    }

    /**
     * 将虚拟路径拆分为有序面包屑列表（首项为根标签）。
     */
    static List<Breadcrumb> buildBreadcrumbs(String rootLabel, String virtualPath) {
        String root = (rootLabel == null || rootLabel.trim().isEmpty()) ? "根目录" : rootLabel.trim();
        String norm = normalizeVirtualPath(virtualPath);
        List<Breadcrumb> result = new ArrayList<>();
        result.add(new Breadcrumb(root, ""));
        if (norm.isEmpty()) {
            return Collections.unmodifiableList(result);
        }
        String[] segments = norm.split("/");
        StringBuilder acc = new StringBuilder();
        for (String seg : segments) {
            if (acc.length() > 0) {
                acc.append('/');
            }
            acc.append(seg);
            result.add(new Breadcrumb(seg, acc.toString()));
        }
        return Collections.unmodifiableList(result);
    }
}
