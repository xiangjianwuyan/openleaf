package org.openleaf.reader.core;

import java.util.Comparator;
import java.util.Locale;

/**
 * 文件夹导入页的纯 JVM 显示与排序规则：
 * 1) 把生硬的 SAF Tree Document ID（如 primary:Download/Books、B68D-37C9:OLMix）格式化为可读路径；
 * 2) 提供新书优先 / 按名称 / 按大小的确定性候选排序。
 */
public final class ImportFolderDisplay {
    public enum SortOrder {
        NEW_FIRST("新书优先"),
        NAME_ASC("按名称"),
        SIZE_DESC("按大小");

        public final String label;
        SortOrder(String label) { this.label = label; }
    }

    public interface SortItem {
        String name();
        String relativePath();
        long size();
        boolean alreadyImported();
    }

    private ImportFolderDisplay() {}

    public static String friendlyTreePath(String treeDocId, String fallback) {
        String raw = treeDocId == null ? "" : treeDocId.trim();
        if (raw.isEmpty()) {
            return fallback == null || fallback.trim().isEmpty() ? "未命名目录" : fallback.trim();
        }
        int colon = raw.indexOf(':');
        if (colon < 0) return normalizeSlashes(raw);
        String volume = raw.substring(0, colon).trim();
        String sub = normalizeSlashes(raw.substring(colon + 1));
        String prefix;
        if ("primary".equalsIgnoreCase(volume)) prefix = "内部存储";
        else if ("home".equalsIgnoreCase(volume)) prefix = "主目录";
        else if (volume.isEmpty()) prefix = "本机存储";
        else prefix = "外置存储 (" + volume + ")";
        return sub.isEmpty() ? prefix : prefix + " / " + sub;
    }

    private static String normalizeSlashes(String path) {
        if (path == null) return "";
        String[] parts = path.trim().split("/");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(t);
        }
        return sb.toString();
    }

    public static String formatBadgeLabel(String format) {
        if (format == null) return "文件";
        String f = format.trim().toLowerCase(Locale.ROOT);
        if ("txt".equals(f)) return "TXT/MD";
        if ("epub".equals(f)) return "EPUB";
        if ("pdf".equals(f)) return "PDF";
        if ("mobi".equals(f)) return "MOBI";
        if (VeneraComicsFormat.BUNDLE.equals(f)) return "Venera 漫画包";
        if (VeneraComicsFormat.FOLDER.equals(f)) return "漫画文件夹";
        if ("comic".equals(f)) return "漫画压缩包";
        return f.isEmpty() ? "文件" : f.toUpperCase(Locale.ROOT);
    }

    public static <T extends SortItem> Comparator<T> comparator(final SortOrder order) {
        final SortOrder actual = order == null ? SortOrder.NEW_FIRST : order;
        return new Comparator<T>() {
            @Override public int compare(T a, T b) {
                if (actual == SortOrder.NEW_FIRST && a.alreadyImported() != b.alreadyImported()) {
                    return a.alreadyImported() ? 1 : -1;
                }
                if (actual == SortOrder.SIZE_DESC) {
                    int bySize = Long.compare(b.size(), a.size());
                    if (bySize != 0) return bySize;
                }
                String an = a.name() == null ? "" : a.name().toLowerCase(Locale.ROOT);
                String bn = b.name() == null ? "" : b.name().toLowerCase(Locale.ROOT);
                int byName = an.compareTo(bn);
                if (byName != 0) return byName;
                String ap = a.relativePath() == null ? "" : a.relativePath().toLowerCase(Locale.ROOT);
                String bp = b.relativePath() == null ? "" : b.relativePath().toLowerCase(Locale.ROOT);
                return ap.compareTo(bp);
            }
        };
    }
}
