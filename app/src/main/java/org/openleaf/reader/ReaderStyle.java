package org.openleaf.reader;

import org.openleaf.reader.core.ReaderPresets;
import org.openleaf.reader.core.TypographyIntent;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 阅读排版设置。借鉴 Anx Reader BookStyle 模型与 KOReader 档位化设计，
 * 由 OpenLeaf 自行实现。所有参数经 SharedPreferences 持久化，字号沿用阅读器既有键。
 */
final class ReaderStyle {
    // 行距倍数档位（对应 KOReader 70%–200% 区间；1.25 为 OpenLeaf 原默认值）
    // 档位真源在 core/TypographyIntent；这里只保留既有 package-private 名称，避免两处漂移。
    static final float[] LINE_SPACING = TypographyIntent.LINE_SPACING;
    // 段距（sp）
    static final int[] PARA_SPACING = TypographyIntent.PARA_SPACING;
    // 字距（em 的千分比，Paint.setLetterSpacing 使用 px = em*值）
    static final float[] LETTER_SPACING = TypographyIntent.LETTER_SPACING;
    // 左右页边距（dp）
    static final int[] SIDE_MARGIN = TypographyIntent.SIDE_MARGIN;
    // 对齐：0 左 / 1 两端 / 2 居中 / 3 右
    static final int ALIGN_LEFT = TypographyIntent.ALIGN_LEFT,
            ALIGN_JUSTIFY = TypographyIntent.ALIGN_JUSTIFY,
            ALIGN_CENTER = TypographyIntent.ALIGN_CENTER,
            ALIGN_RIGHT = TypographyIntent.ALIGN_RIGHT;
    // 首行缩进字符数
    static final int[] INDENT = TypographyIntent.INDENT;
    // 简繁转换：0 原 / 1 简转繁 / 2 繁转简
    static final int CONVERT_OFF = TypographyIntent.CONVERT_OFF,
            CONVERT_S2T = TypographyIntent.CONVERT_S2T,
            CONVERT_T2S = TypographyIntent.CONVERT_T2S;

    static final int AUTOMATIC = Integer.MIN_VALUE;
    enum Visual {
        PARAGRAPH("段间距", 0, 150, "%"), LINE("行间距", 0, 20, ""),
        LETTER("字间距", 0, 20, ""), SCALE("字体伸缩", -30, 30, ""),
        LEFT("左边页面空白", 0, 64, ""), RIGHT("右边页面空白", 0, 64, ""),
        TOP("上边页面空白", 0, 64, ""), BOTTOM("下边页面空白", 0, 64, "");

        final String label, suffix;
        final int min, max;
        Visual(String label, int min, int max, String suffix) {
            this.label = label;
            this.min = min;
            this.max = max;
            this.suffix = suffix;
        }
        int clamp(int value) { return Math.max(min, Math.min(max, value)); }
        String key() { return "style_visual_" + name().toLowerCase(java.util.Locale.ROOT); }
        boolean isMargin() { return ordinal() >= LEFT.ordinal(); }
    }

    final int[] visual = new int[Visual.values().length];
    final SharedPreferences prefs;
    int lineSpacing, paraSpacing, letterSpacing, sideMargin, align, indent, convert;
    boolean vertical;
    /** 当前套用的预设（0 自定义 / 1 紧凑 / 2 标准 / 3 宽松 / 4 小说 / 5 漫画），读取即 clamp。 */
    int stylePreset;

    private ReaderStyle(SharedPreferences prefs) {
        this.prefs = prefs;
        stylePreset = clamp(prefs.getInt("style_preset", 0), 6);
        lineSpacing = clamp(prefs.getInt("style_line", 2), LINE_SPACING.length);
        paraSpacing = clamp(prefs.getInt("style_para", 1), PARA_SPACING.length);
        letterSpacing = clamp(prefs.getInt("style_letter", 0), LETTER_SPACING.length);
        sideMargin = clamp(prefs.getInt("style_margin", 2), SIDE_MARGIN.length);
        align = clamp(prefs.getInt("style_align", ALIGN_LEFT), 4);
        indent = clamp(prefs.getInt("style_indent", 0), INDENT.length);
        convert = clamp(prefs.getInt("style_convert", CONVERT_OFF), 3);
        vertical = prefs.getInt("style_vertical", 0) != 0;
        for (Visual option : Visual.values()) {
            int value = prefs.getInt(option.key(), AUTOMATIC);
            visual[option.ordinal()] = value == AUTOMATIC ? value : option.clamp(value);
        }
    }

    static ReaderStyle get(Context context) {
        return new ReaderStyle(context.getSharedPreferences("reader", 0));
    }

    private static int clamp(int value, int length) {
        return value < 0 || value >= length ? 0 : value;
    }

    void save() {
        SharedPreferences.Editor editor = writeTo(prefs.edit());
        editor.apply();
    }

    SharedPreferences.Editor writeTo(SharedPreferences.Editor editor) {
        editor
                .putInt("style_line", lineSpacing)
                .putInt("style_para", paraSpacing)
                .putInt("style_letter", letterSpacing)
                .putInt("style_margin", sideMargin)
                .putInt("style_align", align)
                .putInt("style_indent", indent)
                .putInt("style_convert", convert)
                .putInt("style_vertical", vertical ? 1 : 0)
                .putInt("style_preset", stylePreset);
        for (Visual option : Visual.values()) {
            int value = visual[option.ordinal()];
            if (value == AUTOMATIC) editor.remove(option.key());
            else editor.putInt(option.key(), value);
        }
        return editor;
    }

    /**
     * P1-1：套用预设，只把 core 映射出的 7 个索引写回现有字段；
     * 不改任何档位数组、不改 7 个 style_* 键的语义。落盘由调用方 save() 完成。
     */
    boolean applyPreset(int presetId) {
        int effective = ReaderPresets.isValid(presetId) ? presetId : ReaderPresets.STANDARD;
        int[] values = ReaderPresets.valuesFor(effective);
        lineSpacing = values[0];
        paraSpacing = values[1];
        letterSpacing = values[2];
        sideMargin = values[3];
        align = values[4];
        indent = values[5];
        convert = values[6];
        stylePreset = effective;
        java.util.Arrays.fill(visual, AUTOMATIC);
        return true;
    }

    static int fallback(Visual option, int line, int para, int letter, int side, int fontSize) {
        switch (option) {
            case PARAGRAPH: return Math.round(PARA_SPACING[para] * 100f / fontSize);
            case LINE: return Math.round((LINE_SPACING[line] - 1f) * 20f);
            case LETTER: return Math.round(LETTER_SPACING[letter] * 100f);
            case LEFT: case RIGHT: return Math.max(24, SIDE_MARGIN[side]);
            case TOP: return 28;
            case BOTTOM: return 48;
            default: return 0;
        }
    }

    int value(Visual option, int fontSize) {
        int raw = visual[option.ordinal()];
        return raw == AUTOMATIC ? fallback(option, lineSpacing, paraSpacing, letterSpacing, sideMargin, fontSize) : raw;
    }

    float lineSpacingMultiplier() { return 1f + value(Visual.LINE, 20) / 20f; }
    float paraSpacingSp(int fontSize) {
        int raw = visual[Visual.PARAGRAPH.ordinal()];
        return raw == AUTOMATIC ? PARA_SPACING[paraSpacing] : fontSize * raw / 100f;
    }
    float letterSpacingEm() { return value(Visual.LETTER, 20) / 100f; }
    float fontScale() { return 1f + value(Visual.SCALE, 20) / 100f; }
    int marginDp(Visual option, int screenWidthDp) {
        int value = value(option, 20);
        if (option == Visual.LEFT || option == Visual.RIGHT) {
            // Keep the wide-screen column centered without hiding low settings on phones.
            return value + Math.max(0, (screenWidthDp - 680) / 2);
        }
        return value;
    }
    int indentChars() { return INDENT[indent]; }

    /**
     * 左右页边空白（dp）：两侧可独立设置，正文按较大一侧留白以保持观感对称；
     * 宽屏再叠加居中留白（与既有「宽屏不隐藏低档」规则一致）。
     */
    int sideMarginDp(int screenWidthDp) {
        int widest = Math.max(value(Visual.LEFT, 20), value(Visual.RIGHT, 20));
        return widest + Math.max(0, (screenWidthDp - 680) / 2);
    }

    int topMarginDp() { return value(Visual.TOP, 20); }

    int bottomMarginDp() { return value(Visual.BOTTOM, 20); }
}
