package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.List;

/** Display-only typography ranges, expressed in unchanged UTF-16 source offsets. */
public final class PunctuationCompactor {
    private static final String CLOSING = "，。！？；：、）》」』】〕”’…—～";

    private PunctuationCompactor() { }

    /** Closing punctuation runs of at least two characters; opening marks stay full width. */
    public static List<int[]> runs(CharSequence text) {
        List<int[]> result = new ArrayList<>();
        if (text == null) return result;
        int i = 0;
        while (i < text.length()) {
            if (CLOSING.indexOf(text.charAt(i)) < 0) { i++; continue; }
            int start = i++;
            while (i < text.length() && CLOSING.indexOf(text.charAt(i)) >= 0) i++;
            if (i - start >= 2) result.add(new int[]{start, i});
        }
        return result;
    }

    /** One range per Han grapheme, even when it has a Latin boundary on both sides. */
    public static List<Spacing> cjkLatinSpacing(CharSequence text) {
        List<Spacing> result = new ArrayList<>();
        if (text == null) return result;
        for (int start = 0; start < text.length();) {
            int cp = Character.codePointAt(text, start);
            int end = start + Character.charCount(cp);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                // Keep variation selectors/combining marks with the ideograph being drawn.
                while (end < text.length() && isMark(Character.codePointAt(text, end))) {
                    end += Character.charCount(Character.codePointAt(text, end));
                }
                int before = start;
                while (before > 0 && isMark(Character.codePointBefore(text, before))) {
                    before -= Character.charCount(Character.codePointBefore(text, before));
                }
                boolean leading = before > 0 && isLatinOrDigit(Character.codePointBefore(text, before));
                boolean trailing = end < text.length() && isLatinOrDigit(Character.codePointAt(text, end));
                if (leading || trailing) result.add(new Spacing(start, end, leading, trailing));
            }
            start = end;
        }
        return result;
    }

    private static boolean isLatinOrDigit(int cp) {
        return Character.isDigit(cp) || Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN;
    }

    private static boolean isMark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    public static final class Spacing {
        public final int start;
        public final int end;
        public final boolean leading;
        public final boolean trailing;

        private Spacing(int start, int end, boolean leading, boolean trailing) {
            this.start = start;
            this.end = end;
            this.leading = leading;
            this.trailing = trailing;
        }
    }
}
