package org.openleaf.reader.core;

import java.util.Locale;

/**
 * Maps a {@link TypographyIntent} to a deterministic CSS fragment for the
 * illustrated EPUB reader. Pure JVM class: the host injects the result into a
 * trusted style element after its own base layout rules.
 *
 * <p>The original-layout switch deliberately suppresses the five tiers that
 * belong to the book's own stylesheet (line, paragraph, margin, alignment and
 * indent). Font size and letter spacing remain user-controlled.</p>
 */
public final class TypographyCss {
    private TypographyCss() { }

    public static String build(TypographyIntent intent, boolean originalLayout) {
        StringBuilder out = new StringBuilder();
        out.append("body{font-size:").append(intent.fontSize()).append("px}");
        out.append("#epub-content{letter-spacing:")
                .append(number(intent.letterSpacingEm())).append("em}");
        // EPUB 竖排只覆盖书本方向声明，分页尺寸仍由 EpubPageLayout 根据屏高计算。
        if (intent.vertical()) {
            out.append("#epub-content{writing-mode:vertical-rl!important;")
                    .append("text-orientation:mixed!important}");
        }
        if (originalLayout) return out.toString();
        out.append("#epub-content,#epub-content p,#epub-content li{line-height:")
                .append(number(intent.lineSpacing())).append("!important}");
        out.append("#epub-content p{margin-block-start:0!important;margin-block-end:")
                .append(number(intent.paraSpacing() / (float) intent.fontSize()))
                .append("em!important}");
        out.append("#epub-content{text-align:").append(alignName(intent.align())).append("}");
        out.append("#epub-content p{text-indent:")
                .append(intent.indentChars()).append("em}");
        return out.toString();
    }

    private static String alignName(int align) {
        switch (align) {
            case TypographyIntent.ALIGN_JUSTIFY: return "justify";
            case TypographyIntent.ALIGN_CENTER: return "center";
            case TypographyIntent.ALIGN_RIGHT: return "right";
            default: return "left";
        }
    }

    /** Fixed-point formatting without trailing zeros, so tests and logs are stable. */
    private static String number(float value) {
        String s = String.format(Locale.ROOT, "%.3f", value);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
