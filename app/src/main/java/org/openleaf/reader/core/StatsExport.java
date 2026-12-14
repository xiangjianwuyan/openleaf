package org.openleaf.reader.core;

import java.util.Map;

/** Formats the ordered ISO-date buckets supplied by the local statistics store. */
public enum StatsExport {
    MARKDOWN(".md", "text/markdown"), CSV(".csv", "text/csv");

    public static final int DAYS = 84;
    public final String extension;
    public final String mimeType;

    StatsExport(String extension, String mimeType) {
        this.extension = extension;
        this.mimeType = mimeType;
    }

    public String render(Map<String, Long> days) {
        StringBuilder result = new StringBuilder(this == CSV
                ? "\uFEFF日期,时长（秒）\r\n"
                : "# 阅读记录（近 12 周）\n\n| 日期 | 时长（秒） |\n| --- | ---: |\n");
        for (Map.Entry<String, Long> day : days.entrySet()) {
            if (this == CSV) result.append(day.getKey()).append(',').append(day.getValue()).append("\r\n");
            else result.append("| ").append(day.getKey()).append(" | ").append(day.getValue()).append(" |\n");
        }
        return result.toString();
    }
}
