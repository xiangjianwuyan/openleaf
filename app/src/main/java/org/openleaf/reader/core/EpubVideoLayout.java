package org.openleaf.reader.core;

import java.util.Locale;

/** Pure decision/CSS policy for EPUB volume titles, images and embedded video cards.
 * No Android, network or third-party APIs; shared by the renderer and its JVM tests. */
public final class EpubVideoLayout {
    private EpubVideoLayout() {}

    /** CSS injected for a detected volume cover page. Keeps the background art complete,
     * lets the heading use its natural width and removes the author's oversized top margin. */
    public static String volumeTitleCss() {
        StringBuilder out = new StringBuilder();
        out.append("#epub-content .epub-body.fenjuan{background-size:contain!important;");
        out.append("background-position:center!important;background-repeat:no-repeat!important;");
        out.append("background-attachment:scroll!important;}\n");
        out.append("#epub-content .epub-body.fenjuan h2.head,");
        out.append("#epub-content .epub-body.fenjuan h1.head,");
        out.append("#epub-content .epub-body.fenjuan h3.head,");
        out.append("#epub-content .epub-body.fenjuan h4.head,");
        out.append("#epub-content .epub-body.fenjuan h5.head,");
        out.append("#epub-content .epub-body.fenjuan h6.head{");
        out.append("width:auto!important;max-width:none!important;margin:12% auto 0!important;");
        out.append("text-align:center!important;}\n");
        return out.toString();
    }

    /** Standard image-page rule: show the whole image instead of cropping/filling it. */
    public static String imageFitCss() {
        return "img,svg{max-width:100%;height:auto;object-fit:contain;}";
    }

    /** True for the Known "fenjuan" (volume cover) body class. Case/whitespace tolerant. */
    public static boolean isVolumeTitleClass(String bodyClass) {
        return hasClass(bodyClass, "fenjuan");
    }

    /** True only when a fenjuan body carries a .head heading whose author CSS needs overriding. */
    public static boolean needsVolumeOverride(String bodyClass, String h2Class) {
        return isVolumeTitleClass(bodyClass) && hasClass(h2Class, "head");
    }

    /** Bare token is accepted; "v<digits>" is the BookParser video token form. */
    public static boolean isValidVideoToken(String value) {
        if (value == null) return false;
        int length = value.length();
        if (length < 2 || length > 9 || value.charAt(0) != 'v') return false;
        for (int i = 1; i < length; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /** Extracts a video token from a BookParser data attribute value or from a selector. */
    public static String videoTokenFromDataAttr(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        int quote = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '"' || c == '\'') {
                if (quote == 0) quote = c;
                else if (quote == c) quote = 0;
            }
        }
        if (quote != 0) return null;
        int start = 0;
        int end = trimmed.length();
        if (end > 1 && (trimmed.charAt(0) == '"' || trimmed.charAt(0) == '\'')) {
            start = 1;
            end--;
        }
        StringBuilder token = new StringBuilder();
        for (int i = start; i < end; i++) {
            char c = trimmed.charAt(i);
            if (c == '\\') {
                if (i + 1 >= end) return null;
                char escaped = trimmed.charAt(++i);
                if (escaped != '"' && escaped != '\'' && escaped != '\\') return null;
                token.append(escaped);
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                token.append(c);
            } else return null;
        }
        String candidate = token.toString();
        return isValidVideoToken(candidate) ? (isLargeToken(candidate) ? null : candidate) : null;
    }

    private static boolean isLargeToken(String token) {
        // BookParser numbers are sequential and stay far below this; guard against absurd allocations.
        try { return Long.parseLong(token.substring(1)) > 1_000_000L; }
        catch (NumberFormatException ignored) { return true; }
    }

    /** True for the canonical BookParser video-card selector. */
    public static boolean isVideoCard(String htmlOrSelector) {
        if (htmlOrSelector == null) return false;
        String text = htmlOrSelector.trim().toLowerCase(Locale.ROOT);
        return text.equals(".epub-video-card")
                || text.contains("div.epub-video-card")
                || text.contains("class=\"epub-video-card\"")
                || text.contains("class='epub-video-card'");
    }

    /** Prefix used by illustrationAt() for poster image tokens; kept here so JS and Activity agree. */
    public static String imageAction(String token) {
        return isValidImageToken(token) ? "image:" + token : "";
    }

    /** Prefix used by illustrationAt() for video-card tokens. */
    public static String videoAction(String token) {
        return isValidVideoToken(token) ? "video:" + token : "";
    }

    private static boolean isValidImageToken(String value) {
        if (value == null || value.length() < 1 || value.length() > 24) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static boolean hasClass(String classAttribute, String wanted) {
        if (classAttribute == null) return false;
        String[] names = classAttribute.trim().split("\\s+");
        for (String name : names) if (wanted.equals(name.toLowerCase(Locale.ROOT))) return true;
        return false;
    }
}
