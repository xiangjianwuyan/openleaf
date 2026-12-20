package org.openleaf.reader;

import org.openleaf.reader.core.ReaderPresets;
import org.openleaf.reader.core.TypographyIntent;

/** Pure JVM tests; run with javac/java, no emulator required. */
public final class TypographyIntentTest {
    private static int passed, failed;

    static final class Store implements TypographyIntent.IntStore {
        final java.util.Map<String, Integer> map = new java.util.HashMap<String, Integer>();
        int flushes;
        public int get(String key, int fallback) {
            Integer value = map.get(key);
            return value == null ? fallback : value;
        }
        public void put(String key, int value) { map.put(key, value); }
        public void flush() { flushes++; }
    }

    private static void check(boolean condition, String label) {
        if (condition) { passed++; System.out.println("PASS " + label); }
        else { failed++; System.out.println("FAIL " + label); }
    }

    private static void eq(int actual, int expected, String label) {
        check(actual == expected, label + " (got " + actual + ", want " + expected + ")");
    }

    public static void main(String[] args) {
        roundTrip();
        migrateFromTextReader();
        migrateFromEpubReader();
        textReaderWinsWhenBothExist();
        futureSchemaFallsBackToDefaults();
        clampBoundaries();
        presetMapping();
        System.out.println("TypographyIntentTest PASS " + passed + " FAIL " + failed);
        if (failed != 0) System.exit(1);
    }

    private static void roundTrip() {
        Store store = new Store();
        TypographyIntent intent = new TypographyIntent();
        intent.set(TypographyIntent.FONT, 36);
        intent.set(TypographyIntent.LINE, 5);
        intent.set(TypographyIntent.PARA, 4);
        intent.set(TypographyIntent.LETTER, 3);
        intent.set(TypographyIntent.MARGIN, 5);
        intent.set(TypographyIntent.ALIGN, TypographyIntent.ALIGN_CENTER);
        intent.set(TypographyIntent.INDENT_FIELD, 2);
        intent.set(TypographyIntent.CONVERT, TypographyIntent.CONVERT_T2S);
        intent.set(TypographyIntent.PRESET, ReaderPresets.COMIC);
        intent.set(TypographyIntent.AUTOTURN, 4);
        intent.writeTo(store);
        eq(store.get(TypographyIntent.KEY_SCHEMA, -1), TypographyIntent.SCHEMA, "schema written");
        check(store.flushes > 0, "writeTo flushes");
        TypographyIntent loaded = TypographyIntent.load(store);
        for (int i = 0; i <= TypographyIntent.AUTOTURN; i++) {
            eq(loaded.get(i), intent.get(i), "round-trip tier " + i);
        }
        eq(loaded.sideMarginDp(), 64, "side margin accessor");
        eq(loaded.autoTurnIntervalMs(), 30000, "auto-turn accessor");
    }

    private static void migrateFromTextReader() {
        Store store = new Store();
        store.put("fontSize", 36);
        store.put("autoTurn", 3);
        store.put("style_line", 4);
        store.put("style_para", 3);
        store.put("style_letter", 2);
        store.put("style_margin", 5);
        store.put("style_align", TypographyIntent.ALIGN_JUSTIFY);
        store.put("style_indent", 2);
        store.put("style_convert", TypographyIntent.CONVERT_S2T);
        store.put("style_preset", ReaderPresets.NOVEL);
        TypographyIntent intent = TypographyIntent.load(store);
        eq(intent.fontSize(), 36, "migrate font size");
        eq(intent.lineIndex(), 4, "migrate line tier");
        eq(intent.paraIndex(), 3, "migrate paragraph tier");
        eq(intent.letterIndex(), 2, "migrate letter tier");
        eq(intent.marginIndex(), 5, "migrate margin tier");
        eq(intent.align(), TypographyIntent.ALIGN_JUSTIFY, "migrate alignment");
        eq(intent.indentChars(), 2, "migrate indent");
        eq(intent.convert(), TypographyIntent.CONVERT_S2T, "migrate conversion");
        eq(intent.preset(), ReaderPresets.NOVEL, "migrate preset");
        eq(intent.autoTurnIndex(), 3, "migrate auto-turn");
        check(store.flushes > 0, "migration flushes once");
    }

    private static void migrateFromEpubReader() {
        Store store = new Store();
        store.put("fontSize", 28);
        store.put("epub_layout_line", 2);
        store.put("epub_layout_paragraph", 0);
        store.put("epub_layout_margin", 1);
        TypographyIntent intent = TypographyIntent.load(store);
        eq(intent.lineIndex(), 4, "epub loose line -> shared tier 4");
        eq(intent.paraIndex(), 0, "epub compact paragraph -> shared tier 0");
        eq(intent.marginIndex(), 2, "epub standard margin -> shared tier 2");
        intent.writeTo(store);
        eq(store.get("epub_layout_line", -1), 2, "loose tier mirrors back to epub 2");
        eq(store.get("epub_layout_paragraph", -1), 0, "compact tier mirrors back to epub 0");
        eq(store.get("epub_layout_margin", -1), 1, "standard tier mirrors back to epub 1");
    }

    private static void textReaderWinsWhenBothExist() {
        Store store = new Store();
        store.put("style_line", 5);
        store.put("style_para", 4);
        store.put("style_margin", 3);
        store.put("epub_layout_line", 0);
        store.put("epub_layout_paragraph", 2);
        store.put("epub_layout_margin", 0);
        TypographyIntent intent = TypographyIntent.load(store);
        eq(intent.lineIndex(), 5, "text line wins");
        eq(intent.paraIndex(), 4, "text paragraph wins");
        eq(intent.marginIndex(), 3, "text margin wins");
    }

    private static void futureSchemaFallsBackToDefaults() {
        Store store = new Store();
        store.put(TypographyIntent.KEY_SCHEMA, 99);
        store.put("typo_font", 40);
        store.put("style_line", 5);
        TypographyIntent intent = TypographyIntent.load(store);
        eq(intent.fontSize(), 20, "future schema ignores font key");
        eq(intent.lineIndex(), 2, "future schema ignores legacy key");
    }

    private static void clampBoundaries() {
        TypographyIntent intent = new TypographyIntent();
        intent.set(TypographyIntent.FONT, -1);
        eq(intent.fontSize(), TypographyIntent.FONT_MIN, "font lower bound");
        intent.set(TypographyIntent.FONT, 999);
        eq(intent.fontSize(), TypographyIntent.FONT_MAX, "font upper bound");
        intent.set(TypographyIntent.LINE, -1);
        eq(intent.lineIndex(), 2, "line underflow falls back to default");
        intent.set(TypographyIntent.LINE, 999);
        eq(intent.lineIndex(), 2, "line overflow falls back to default");
        intent.set(TypographyIntent.ALIGN, 99);
        eq(intent.align(), TypographyIntent.ALIGN_LEFT, "align overflow falls back");
    }

    private static void presetMapping() {
        TypographyIntent intent = new TypographyIntent();
        intent.applyPreset(ReaderPresets.COMIC);
        int[] expected = ReaderPresets.valuesFor(ReaderPresets.COMIC);
        int[] actual = intent.asReaderPresets7();
        for (int i = 0; i < expected.length; i++) {
            eq(actual[i], expected[i], "comic preset tier " + i);
        }
        eq(intent.preset(), ReaderPresets.COMIC, "preset id recorded");
        eq(intent.detectPreset(), ReaderPresets.COMIC, "preset detected");
        intent.set(TypographyIntent.LETTER, 1);
        eq(intent.detectPreset(), ReaderPresets.CUSTOM, "tier change makes preset custom");
    }

}
