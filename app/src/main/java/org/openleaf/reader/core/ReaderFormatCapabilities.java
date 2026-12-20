package org.openleaf.reader.core;

import java.util.Locale;

/**
 * 文件名：ReaderFormatCapabilities.java
 * 所属模块：Android / reader.core 格式能力
 * 文件职责：集中判断编码、分章、段落修复和本地竖排可用的阅读格式边界。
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

    /** ReaderActivity 可用原生竖排网格呈现的可重排文本，不含独立 WebView 的 EPUB。 */
    public static boolean supportsNativeVerticalText(String format) {
        return supportsTextViewParagraphReflow(format);
    }

    private static String normalize(String format) {
        if (format == null) return "";
        String kind = format.trim().toLowerCase(Locale.ROOT);
        if (kind.startsWith(".")) kind = kind.substring(1);
        return kind;
    }
}
