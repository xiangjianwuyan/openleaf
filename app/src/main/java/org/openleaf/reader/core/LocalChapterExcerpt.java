package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.regex.Pattern;

/** Extracts passages in source order without a model or network. */
public final class LocalChapterExcerpt {
    public static final int MAX_INPUT = 64 * 1024;
    private static final int MAX_POINTS = 8;
    private static final Pattern BREAK = Pattern.compile("\\R");
    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+");
    private static final Pattern SENTENCE = Pattern.compile("(?<=[。！？；!?;])|(?<=\\.)\\s+");

    private LocalChapterExcerpt() { }

    public static List<String> extract(String title, String source) {
        LinkedHashSet<String> excerpts = new LinkedHashSet<>();
        if (source == null || source.isEmpty()) return new ArrayList<>(excerpts);
        int limit = Math.min(source.length(), MAX_INPUT);
        if (limit < source.length() && Character.isHighSurrogate(source.charAt(limit - 1))) limit--;
        String heading = withoutMarker(title == null ? "" : title);
        for (String line : BREAK.split(source.substring(0, limit))) {
            String candidate = withoutMarker(line);
            if (candidate.isEmpty() || candidate.equals(heading)) continue;
            for (String sentence : SENTENCE.split(candidate)) {
                String lead = DigestBuilder.lead("", sentence, DigestBuilder.DEFAULT_LEAD_CHARS);
                if (!lead.isEmpty()) excerpts.add(lead);
                if (excerpts.size() == MAX_POINTS) return new ArrayList<>(excerpts);
            }
        }
        return new ArrayList<>(excerpts);
    }

    private static String withoutMarker(String line) {
        return HEADING.matcher(line.trim()).replaceFirst("").trim();
    }
}
