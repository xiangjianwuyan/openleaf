package org.openleaf.reader.core;

import java.util.List;

/** Pure Markdown exporter for local & shared reading ideas. */
public final class IdeasMarkdownExport {
    private IdeasMarkdownExport() { }

    public static final class Entry {
        public final String sharer;
        public final String bookTitle;
        public final String review;
        public final String timeLabel;

        public Entry(String sharer, String bookTitle, String review, String timeLabel) {
            this.sharer = sharer;
            this.bookTitle = bookTitle;
            this.review = review;
            this.timeLabel = timeLabel;
        }
    }

    public static String render(List<Entry> entries) {
        StringBuilder out = new StringBuilder("# OpenLeaf 阅读想法\n\n");
        if (entries == null || entries.isEmpty()) {
            out.append("（暂无想法记录）\n");
            return out.toString();
        }
        out.append("共 ").append(entries.size()).append(" 条\n\n");
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e == null) continue;
            String book = cleanSingleLine(e.bookTitle, "未关联书籍");
            String sharer = cleanSingleLine(e.sharer, "我");
            String time = cleanSingleLine(e.timeLabel, "");
            String body = e.review == null ? "" : e.review.replace("\r\n", "\n").replace('\r', '\n').trim();
            out.append("## ").append(i + 1).append(". ").append(book).append('\n');
            out.append("- 记录者：").append(sharer);
            if (!time.isEmpty()) out.append(" · ").append(time);
            out.append("\n\n");
            if (body.isEmpty()) {
                out.append("（无正文）\n\n");
            } else {
                for (String line : body.split("\n", -1)) {
                    out.append("> ").append(line).append('\n');
                }
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static String cleanSingleLine(String raw, String fallback) {
        if (raw == null) return fallback;
        String cleaned = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.isEmpty() ? fallback : cleaned;
    }
}
