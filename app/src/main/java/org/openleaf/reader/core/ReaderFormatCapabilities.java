package org.openleaf.reader.core;

import java.util.Locale;

/**
 * ReaderFormatCapabilities：阅读器 core 格式能力策略。
 *
 * <p>把纯文本重排、文本分章/编码覆盖与原生文档结构分开判定，避免将 TXT 规则套到
 * EPUB 的 XHTML、MOBI 的原生章节或 PDF/漫画固定版式上。</p>
 */
public final class ReaderFormatCapabilities {
    private ReaderFormatCapabilities() { }

    /** TXT/Markdown 是可安全重新解码的原始文本，也使用可配置的文本分章规则。 */
    public static boolean supportsTextEncodingAndChapterRules(String format) {
        String kind = normalize(format);
        return "txt".equals(kind) || "md".equals(kind);
    }

    /**
     * ReaderActivity 以普通文本显示的可重排格式。
     * EPUB 由独立 WebView 按 XHTML 的 p/br 等语义排版；PDF、DJVU、漫画按固定版式显示。
     */
    public static boolean supportsTextViewParagraphReflow(String format) {
        String kind = normalize(format);
        return supportsTextEncodingAndChapterRules(kind)
                || "mobi".equals(kind) || "prc".equals(kind)
                || "azw".equals(kind) || "azw3".equals(kind);
    }

    private static String normalize(String format) {
        if (format == null) return "";
        String kind = format.trim().toLowerCase(Locale.ROOT);
        if (kind.startsWith(".")) kind = kind.substring(1);
        return kind;
    }
}
