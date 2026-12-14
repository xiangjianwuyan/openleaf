import org.openleaf.reader.core.ParagraphReflow;
import org.openleaf.reader.core.PunctuationCompactor;
import org.openleaf.reader.core.PunctuationCompactor.Spacing;

import java.util.Arrays;
import java.util.List;

/** JVM checks for display-only punctuation and Han/Latin boundaries, including UTF-16 offsets. */
public final class PunctuationCompactorTest {
    private static int checks;

    public static void main(String[] args) {
        ranges("甲……乙！？丙。丁", new int[][]{{1, 3}, {4, 6}});
        ranges("！？；：、", new int[][]{{0, 5}});
        ranges("（《「『【〔“‘", new int[][]{});
        ranges("，。）》」』】〕”’…—～", new int[][]{{0, 13}});
        ranges("！？ !? .. ， 。 ……\n——", new int[][]{{0, 2}, {13, 15}, {16, 18}});
        ranges("", new int[][]{});
        ranges(null, new int[][]{});
        ranges("单个，标点。以及ASCII!?不压", new int[][]{});
        ranges("😀！？", new int[][]{{2, 4}});

        gaps("中文English42测试", new Object[][]{{1, 2, false, true}, {11, 12, true, false}});
        gaps("A中2", new Object[][]{{1, 2, true, true}});
        gaps("中文 English 42 中文", new Object[][]{});
        gaps("甲，A。乙\nB\t丙😀C丁", new Object[][]{{12, 13, true, false}});
        gaps("A\uD840\uDC00B", new Object[][]{{1, 3, true, true}});
        gaps("é中９", new Object[][]{{1, 2, true, true}});
        gaps("e\u0301中A", new Object[][]{{2, 3, true, true}});
        gaps("A中\uFE00B", new Object[][]{{1, 3, true, true}});
        gaps("", new Object[][]{});
        gaps(null, new Object[][]{});

        String original = "😀第一行，\n还有OpenLeaf！？\n\n下一段。";
        ParagraphReflow.Result projection = ParagraphReflow.reflow(original, true, true, true);
        String unchanged = projection.displayText;
        int[] originalMap = Arrays.copyOf(projection.map, projection.map.length);
        PunctuationCompactor.runs(projection.displayText);
        PunctuationCompactor.cjkLatinSpacing(projection.displayText);
        check(unchanged.equals(projection.displayText), "display characters changed");
        check(Arrays.equals(originalMap, projection.map), "reflow map changed");
        check(projection.displayText.length() == projection.map.length, "M1 map length");
        for (Spacing spacing : PunctuationCompactor.cjkLatinSpacing(projection.displayText)) {
            check(!Character.isLowSurrogate(projection.displayText.charAt(spacing.start)), "split surrogate");
            check(spacing.end <= projection.map.length, "range exceeds projection");
        }
        System.out.println("PunctuationCompactorTest: " + checks + " checks passed");
    }

    private static void ranges(String input, int[][] expected) {
        List<int[]> actual = PunctuationCompactor.runs(input);
        check(actual.size() == expected.length, "run count for " + input + ": " + actual.size());
        for (int i = 0; i < expected.length; i++) {
            check(Arrays.equals(expected[i], actual.get(i)), "run offsets for " + input + ": "
                    + Arrays.toString(actual.get(i)) + " expected " + Arrays.toString(expected[i]));
        }
    }

    private static void gaps(String input, Object[][] expected) {
        List<Spacing> actual = PunctuationCompactor.cjkLatinSpacing(input);
        check(actual.size() == expected.length, "gap count for " + input + ": " + actual.size());
        for (int i = 0; i < expected.length; i++) {
            Spacing got = actual.get(i);
            Object[] want = expected[i];
            check(got.start == (Integer) want[0] && got.end == (Integer) want[1]
                    && got.leading == (Boolean) want[2] && got.trailing == (Boolean) want[3],
                    "gap offsets for " + input + ": " + got.start + "," + got.end);
        }
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
}
