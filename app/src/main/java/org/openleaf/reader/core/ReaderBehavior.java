package org.openleaf.reader.core;

/** Shared keys for native reading options. Opt-in settings leave existing reading behavior intact. */
public final class ReaderBehavior {
    private ReaderBehavior() { }

    public enum Option {
        KEEP_AWAKE("readerKeepAwake"),
        EDGE_BRIGHTNESS("readerEdgeBrightness"),
        EDGE_FONT_SIZE("readerEdgeFontSize"),
        RETAIN_LINE("readerRetainLine"),
        SMALL_STATUS("readerSmallStatus"),
        REMAINING_TIME("readerRemainingTime"),
        REOPEN_LAST("readerReopenLast"),
        SMART_INDENT("readerSmartIndent"),
        COLLAPSE_BLANKS("readerCollapseBlanks"),
        REMOVE_TOP_BLANKS("readerRemoveTopBlanks");

        public final String key;

        Option(String key) { this.key = key; }
    }

    @FunctionalInterface
    public interface BooleanPreference {
        boolean get(String key, boolean fallback);
    }

    public static boolean enabled(Option option, BooleanPreference preferences) {
        return preferences.get(option.key, false);
    }
}
