package org.openleaf.reader.core;

/**
 * Shared typography intent: the single source of truth for options that both the
 * plain-text reader and the illustrated EPUB reader expose.
 *
 * <p>Pure JVM class: no Android dependency. Values are tier indexes, not device
 * pixels, so the two renderers can map one intent to their own implementation
 * without drifting apart. Legacy preference keys are read on first load and
 * kept in sync on write; deleting the {@code typo_v} key restores legacy reads.</p>
 */
public final class TypographyIntent {
    /** Preference accessor supplied by the host; flush() commits a migrated or updated write. */
    public interface IntStore {
        int get(String key, int fallback);
        void put(String key, int value);
        void flush();
    }

    public static final int SCHEMA = 2;
    public static final String KEY_SCHEMA = "typo_v";
    public static final String KEY_VERTICAL = "typo_vertical";

    public static final int FONT_MIN = 14, FONT_MAX = 40, FONT_STEP = 2;
    public static final float[] LINE_SPACING = {1.0f, 1.15f, 1.25f, 1.5f, 1.75f, 2.0f};
    public static final int[] PARA_SPACING = {0, 4, 8, 12, 20};
    public static final float[] LETTER_SPACING = {0f, 0.03f, 0.06f, 0.1f, 0.15f};
    public static final int[] SIDE_MARGIN = {12, 20, 28, 36, 48, 64};
    public static final int[] INDENT = {0, 1, 2};
    public static final int[] AUTO_TURN_MS = {0, 4000, 8000, 15000, 30000, 60000};

    public static final int ALIGN_LEFT = 0, ALIGN_JUSTIFY = 1, ALIGN_CENTER = 2, ALIGN_RIGHT = 3;
    public static final int CONVERT_OFF = 0, CONVERT_S2T = 1, CONVERT_T2S = 2;

    public static final int FONT = 0, LINE = 1, PARA = 2, LETTER = 3, MARGIN = 4;
    public static final int ALIGN = 5, INDENT_FIELD = 6, CONVERT = 7, PRESET = 8, AUTOTURN = 9;
    public static final int VERTICAL = 10;
    private static final int SIZE = 11;

    public static final String KEY_FONT_SIZE = "fontSize";
    public static final String KEY_AUTO_TURN = "autoTurn";

    private static final String[] KEYS = {
            "typo_font", "typo_line", "typo_para", "typo_letter", "typo_margin",
            "typo_align", "typo_indent", "typo_convert", "typo_preset", "typo_autoturn",
            KEY_VERTICAL
    };
    private static final String[] STYLE_KEYS = {
            "style_line", "style_para", "style_letter", "style_margin",
            "style_align", "style_indent", "style_convert", "style_preset"
    };
    private static final String[] EPUB_KEYS = {
            "epub_layout_line", "epub_layout_paragraph", "epub_layout_margin"
    };
    private static final int[] DEFAULTS = {20, 2, 1, 0, 2, ALIGN_LEFT, 0, CONVERT_OFF, 0, 0, 0};
    private static final int[] LIMITS = {
            FONT_MAX, LINE_SPACING.length, PARA_SPACING.length, LETTER_SPACING.length,
            SIDE_MARGIN.length, 4, INDENT.length, 3, ReaderPresets.COMIC + 1,
            AUTO_TURN_MS.length, 2
    };
    // EPUB three-tier -> shared tier (the shared index is the meaningful one).
    private static final int[] EPUB_TO_SHARED = {0, 2, 4};

    private final int[] values = DEFAULTS.clone();

    public TypographyIntent() { }

    private TypographyIntent(int[] source) {
        for (int i = 0; i < SIZE; i++) values[i] = clamp(i, source[i]);
    }

    public int get(int index) { return index >= 0 && index < SIZE ? values[index] : 0; }

    public void set(int index, int value) {
        if (index >= 0 && index < SIZE) values[index] = clamp(index, value);
    }

    public int fontSize() { return values[FONT]; }
    public int lineIndex() { return values[LINE]; }
    public int paraIndex() { return values[PARA]; }
    public int letterIndex() { return values[LETTER]; }
    public int marginIndex() { return values[MARGIN]; }
    public int align() { return values[ALIGN]; }
    public int convert() { return values[CONVERT]; }
    public int preset() { return values[PRESET]; }
    public int autoTurnIndex() { return values[AUTOTURN]; }
    public boolean vertical() { return values[VERTICAL] != 0; }

    public void setVertical(boolean value) { values[VERTICAL] = value ? 1 : 0; }

    public float lineSpacing() { return LINE_SPACING[values[LINE]]; }
    public int paraSpacing() { return PARA_SPACING[values[PARA]]; }
    public float letterSpacingEm() { return LETTER_SPACING[values[LETTER]]; }
    public int sideMarginDp() { return SIDE_MARGIN[values[MARGIN]]; }
    public int indentChars() { return INDENT[values[INDENT_FIELD]]; }
    public int autoTurnIntervalMs() { return AUTO_TURN_MS[values[AUTOTURN]]; }

    /** Loads the intent, migrating legacy preferences once when the schema key is absent. */
    public static TypographyIntent load(IntStore store) {
        int version = store.get(KEY_SCHEMA, 0);
        if (version == SCHEMA) {
            int[] loaded = new int[SIZE];
            for (int i = 0; i < SIZE; i++) loaded[i] = store.get(KEYS[i], DEFAULTS[i]);
            return new TypographyIntent(loaded);
        }
        if (version == 1) {
            int[] loaded = DEFAULTS.clone();
            for (int i = 0; i < VERTICAL; i++) loaded[i] = store.get(KEYS[i], DEFAULTS[i]);
            TypographyIntent migrated = new TypographyIntent(loaded);
            migrated.writeTo(store);
            return migrated;
        }
        if (version == 0) {
            TypographyIntent migrated = fromLegacy(store);
            migrated.writeTo(store);
            return migrated;
        }
        // Downgrade from a newer schema: never feed unknown keys into known fields.
        return new TypographyIntent();
    }

    /** Writes the intent and mirrors it into legacy keys so older code and rollbacks still work. */
    public void writeTo(IntStore store) {
        store.put(KEY_SCHEMA, SCHEMA);
        for (int i = 0; i < SIZE; i++) store.put(KEYS[i], values[i]);
        for (int i = 0; i < STYLE_KEYS.length; i++) store.put(STYLE_KEYS[i], values[i + LINE]);
        store.put(KEY_FONT_SIZE, values[FONT]);
        store.put(KEY_AUTO_TURN, values[AUTOTURN]);
        store.put("style_vertical", values[VERTICAL]);
        store.put(EPUB_KEYS[0], toEpubTier(values[LINE]));
        store.put(EPUB_KEYS[1], toEpubTier(values[PARA]));
        store.put(EPUB_KEYS[2], toEpubTier(values[MARGIN]));
        store.flush();
    }

    /** Applies a named preset to the seven shared style tiers; font size and auto-turn are untouched. */
    public void applyPreset(int presetId) {
        int[] tiers = ReaderPresets.valuesFor(presetId);
        set(LINE, tiers[0]);
        set(PARA, tiers[1]);
        set(LETTER, tiers[2]);
        set(MARGIN, tiers[3]);
        set(ALIGN, tiers[4]);
        set(INDENT_FIELD, tiers[5]);
        set(CONVERT, tiers[6]);
        set(PRESET, ReaderPresets.isValid(presetId) ? presetId : ReaderPresets.STANDARD);
    }

    public int detectPreset() { return ReaderPresets.detectPreset(asReaderPresets7()); }

    /** Order matches ReaderPresets.valuesFor: line, para, letter, margin, align, indent, convert. */
    public int[] asReaderPresets7() {
        return new int[]{
                values[LINE], values[PARA], values[LETTER], values[MARGIN],
                values[ALIGN], values[INDENT_FIELD], values[CONVERT]
        };
    }

    private static TypographyIntent fromLegacy(IntStore store) {
        TypographyIntent result = new TypographyIntent();
        result.values[FONT] = clamp(FONT, store.get(KEY_FONT_SIZE, DEFAULTS[FONT]));
        result.values[AUTOTURN] = clamp(AUTOTURN, store.get(KEY_AUTO_TURN, DEFAULTS[AUTOTURN]));
        result.values[VERTICAL] = clamp(VERTICAL,
                store.get("style_vertical", store.get(KEYS[VERTICAL], DEFAULTS[VERTICAL])));

        boolean hasTextTiers = store.get(STYLE_KEYS[0], -1) >= 0;
        if (hasTextTiers) {
            // The text reader has finer granularity; prefer it when both sides have data.
            for (int i = 0; i < STYLE_KEYS.length; i++) {
                result.values[LINE + i] = clamp(LINE + i, store.get(STYLE_KEYS[i], DEFAULTS[LINE + i]));
            }
        } else {
            result.values[LINE] = fromEpubTier(store.get(EPUB_KEYS[0], 1));
            result.values[PARA] = fromEpubTier(store.get(EPUB_KEYS[1], 1));
            result.values[MARGIN] = fromEpubTier(store.get(EPUB_KEYS[2], 1));
        }
        return result;
    }

    private static int fromEpubTier(int tier) {
        int safe = tier < 0 || tier >= EPUB_TO_SHARED.length ? 1 : tier;
        return EPUB_TO_SHARED[safe];
    }

    /** Mirrors a shared tier back to the three EPUB buckets used by EPUB_TO_SHARED. */
    private static int toEpubTier(int value) {
        if (value <= 1) return 0;
        return value <= 3 ? 1 : 2;
    }

    private static int clamp(int index, int value) {
        if (index == FONT) return Math.max(FONT_MIN, Math.min(FONT_MAX, value));
        int limit = LIMITS[index];
        return value < 0 || value >= limit ? DEFAULTS[index] : value;
    }
}
