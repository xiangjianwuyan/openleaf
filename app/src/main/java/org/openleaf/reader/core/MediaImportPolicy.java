package org.openleaf.reader.core;

import java.util.Locale;

/**
 * 文件名：MediaImportPolicy.java
 * 所属模块：Android / reader.core / 本地统一媒体库
 * 文件职责：按 OpenLeaf 已有处理器支持的后缀或 MIME 类型分类导入内容。
 */
public final class MediaImportPolicy {
    /** 本地媒体库支持的内容大类；不表示任意扩展名都能被对应处理器解码。 */
    public enum Kind { BOOK, COMIC, AUDIO, VIDEO, UNSUPPORTED }

    private MediaImportPolicy() { }

    /**
     * 按既有处理器边界推导媒体大类。已知扩展名优先于 MIME，避免提供方返回宽泛或冲突
     * MIME 时把一个已识别文件改派给另一处理器；未知扩展名才尝试使用明确的 MIME 类型。
     *
     * @param displayName 文件显示名，可为空
     * @param mimeType 提供方 MIME，可为空
     * @return 对应的媒体大类，无法确认时为 {@link Kind#UNSUPPORTED}
     */
    public static Kind kindFor(String displayName, String mimeType) {
        String extension = extensionOf(displayName);
        // BookStore 对 AZW4 有明确拒绝路径；提供方的 ZIP/EPUB MIME 不能覆盖这一边界。
        if ("azw4".equals(extension)) return Kind.UNSUPPORTED;
        Kind byExtension = kindForExtension(extension);
        if (byExtension != Kind.UNSUPPORTED) return byExtension;
        return kindForMime(mimeType);
    }

    private static String extensionOf(String displayName) {
        if (displayName == null) return "";
        String name = displayName.trim();
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static Kind kindForExtension(String extension) {
        switch (extension) {
            case "txt":
            case "md":
            case "epub":
            case "pdf":
            case "mobi":
            case "prc":
            case "azw":
            case "azw3":
                return Kind.BOOK;
            case "cbz":
            case "zip":
            case "cbr":
            case "rar":
                return Kind.COMIC;
            case "mp3":
            case "flac":
            case "wav":
            case "m4a":
            case "aac":
            case "ogg":
            case "opus":
            case "wma":
            case "ape":
            case "alac":
            case "mka":
            case "amr":
                return Kind.AUDIO;
            case "3gp":
            case "avi":
            case "m4v":
            case "mkv":
            case "mov":
            case "mp4":
            case "mpeg":
            case "mpg":
            case "ts":
            case "webm":
            case "wmv":
                return Kind.VIDEO;
            default:
                return Kind.UNSUPPORTED;
        }
    }

    private static Kind kindForMime(String mimeType) {
        String mime = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        if (mime.startsWith("audio/")) return Kind.AUDIO;
        if (mime.startsWith("video/")) return Kind.VIDEO;
        if ("application/pdf".equals(mime)
                || "application/epub+zip".equals(mime)
                || "text/plain".equals(mime)
                || "text/markdown".equals(mime)
                || "text/x-markdown".equals(mime)
                || "application/x-mobipocket-ebook".equals(mime)
                || "application/x-mobi8-ebook".equals(mime)) {
            return Kind.BOOK;
        }
        if ("application/vnd.comicbook+zip".equals(mime)
                || "application/x-cbz".equals(mime)
                || "application/vnd.comicbook-rar".equals(mime)
                || "application/x-cbr".equals(mime)) {
            return Kind.COMIC;
        }
        return Kind.UNSUPPORTED;
    }
}
