package org.openleaf.reader.core;

import java.util.List;

/**
 * 0.67.0 本地优先章节思维导图生成器（纯核心，无 Android 依赖）。
 * 零网络、零模型即可基于本地章节提纲生成标准 Markdown 层级导图（兼容 XMind / Markmap / Obsidian）；
 * 配置 AI API 后可在同一弹窗内按需触发 AI 深度提炼。
 */
public final class ChapterMindMap {

    private ChapterMindMap() {}

    /** 生成零网络本地结构化 Markdown 导图。 */
    public static String buildLocalMarkdown(String bookTitle, String chapterTitle, String source) {
        String safeBook = (bookTitle == null || bookTitle.trim().isEmpty()) ? "未命名书籍" : bookTitle.trim();
        String safeChapter = (chapterTitle == null || chapterTitle.trim().isEmpty()) ? "当前章节" : chapterTitle.trim();
        String safeSource = source == null ? "" : source;
        List<String> points = LocalChapterExcerpt.extract(safeChapter, safeSource);

        StringBuilder md = new StringBuilder();
        md.append("# ").append(safeChapter).append("\n\n");
        md.append("- 所属书籍：").append(safeBook).append("\n");
        md.append("- 正文字数：约 ").append(safeSource.trim().length()).append(" 字\n");
        md.append("- 生成方式：本地离线提取（零网络）\n\n");
        md.append("## 核心要点\n");
        if (points.isEmpty()) {
            md.append("- （本章暂无可提取的正文要点）\n");
        } else {
            for (int i = 0; i < points.size(); i++) {
                md.append("- ").append(i + 1).append(". ").append(points.get(i)).append("\n");
            }
        }
        return md.toString();
    }

    /** 将 Markdown 导图转为弹窗可读的缩进树形预览。 */
    public static String toTreePreview(String markdown) {
        if (markdown == null || markdown.trim().isEmpty()) return "";
        String[] lines = markdown.replace("\r\n", "\n").split("\n");
        StringBuilder out = new StringBuilder();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("### ")) {
                out.append("    ├─ ").append(line.substring(4).trim()).append("\n");
            } else if (line.startsWith("## ")) {
                out.append("  ◆ ").append(line.substring(3).trim()).append("\n");
            } else if (line.startsWith("# ")) {
                out.append("【").append(line.substring(2).trim()).append("】\n");
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                out.append("    • ").append(line.substring(2).trim()).append("\n");
            } else {
                out.append("    ").append(line).append("\n");
            }
        }
        return out.toString().trim();
    }
}
