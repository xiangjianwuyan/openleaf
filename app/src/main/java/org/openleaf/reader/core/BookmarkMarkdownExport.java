package org.openleaf.reader.core;

import java.util.List;

/**
 * Pure UTF-8 Markdown formatter for local EPUB/PDF reading bookmarks.
 */
public final class BookmarkMarkdownExport {
    private BookmarkMarkdownExport() {}

    public static String format(String bookTitle, String formatLabel, List<String> entries) {
        String title = sanitizeSingleLine(bookTitle);
        if (title.isEmpty()) title = "未命名书籍";
        String fmt = sanitizeSingleLine(formatLabel);
        int count = entries == null ? 0 : entries.size();
        StringBuilder out = new StringBuilder();
        out.append("# ").append(title).append(" — 书签\n\n");
        if (!fmt.isEmpty()) out.append("- 格式：").append(fmt).append('\n');
        out.append("- 书签数：").append(count).append("\n\n");
        if (count == 0) {
            out.append("（暂无书签）\n");
            return out.toString();
        }
        for (int i = 0; i < count; i++) {
            String item = sanitizeSingleLine(entries.get(i));
            if (item.isEmpty()) continue;
            out.append(i + 1).append(". ").append(item).append('\n');
        }
        return out.toString();
    }

    public static String suggestedFileName(String bookTitle) {
        String base = sanitizeSingleLine(bookTitle)
                .replaceAll("[/\\\\:*?\"<>|]", "_")
                .trim();
        if (base.isEmpty()) base = "openleaf";
        if (base.length() > 64) base = base.substring(0, 64).trim();
        return base + "-书签.md";
    }

    private static String sanitizeSingleLine(String value) {
        if (value == null) return "";
        return value.replace('\r', ' ').replace('\n', ' ').trim();
    }
}
