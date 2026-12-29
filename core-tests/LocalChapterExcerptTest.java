package org.openleaf.reader.core;

import java.util.Arrays;
import java.util.List;

public final class LocalChapterExcerptTest {
    public static void main(String[] args) {
        require(LocalChapterExcerpt.extract("Title", null).isEmpty(), "missing text");
        require(LocalChapterExcerpt.extract("Title", "# Title\r\n\n").isEmpty(), "bare title");
        List<String> points = LocalChapterExcerpt.extract("Title", "# Title\r\n第一句。第二句！\r\n第一句。\n### Detail\nOne. Two.");
        require(points.equals(Arrays.asList("第一句。", "第二句！", "Detail", "One.", "Two.")), points.toString());
        require(LocalChapterExcerpt.extract("", "1。2。3。4。5。6。7。8。9。").size() == 8, "bounded results");
        String source = " ".repeat(LocalChapterExcerpt.MAX_INPUT - 1) + "😀later";
        require(LocalChapterExcerpt.extract("", source).isEmpty(), "input boundary must not cut a surrogate pair");
        String emoji = "😀".repeat(61);
        require(LocalChapterExcerpt.extract("", emoji).get(0).equals("😀".repeat(60) + "…"), "excerpt clip");
        System.out.println("LocalChapterExcerptTest: extraction, order, deduplication and bounds passed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
