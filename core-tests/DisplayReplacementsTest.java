import java.util.List;
import org.openleaf.reader.core.DisplayReplacements;
import org.openleaf.reader.core.DisplayReplacements.Rule;
import org.openleaf.reader.core.ParagraphReflow;

public final class DisplayReplacementsTest {
    public static void main(String[] args) {
        Rule literal = new Rule("Alice.", "$王\\", false);
        String raw = "Alice. Alice! Alice.";
        var rendered = DisplayReplacements.apply(raw, null, raw.length(), List.of(literal));
        check(rendered.text.equals("$王\\ Alice! $王\\"), "literal syntax and output");
        span(rendered.sourceSpan(1, 2), 0, 6);
        span(rendered.displaySpan(2, 3), 0, 3);
        check(rendered.sourceOffset(4) == 7, "after shortened replacement");
        check(rendered.sourceOffset(rendered.text.length()) == raw.length(), "end boundary");
        check(raw.equals("Alice. Alice! Alice."), "source unchanged");

        String broken = "长段文字\n继续阅读";
        var reflow = ParagraphReflow.reflow(broken, true, true, true);
        var combined = DisplayReplacements.apply(reflow.displayText, reflow.map, broken.length(),
                List.of(new Rule("文字继续", "新内容", false)));
        check(combined.text.equals("长段新内容阅读"), "reflow then replacement");
        span(combined.sourceSpan(2, 5), 2, 7);
        span(combined.displaySpan(5, 7), 2, 5);

        var regex = DisplayReplacements.apply("A12 abc A1", null, 10,
                List.of(new Rule("A\\d{1,2}", "$1", true), new Rule("$1", "甲", false)));
        check(regex.text.equals("甲 abc 甲"), "regex search with literal replacement, in order");
        span(regex.sourceSpan(6, 7), 8, 10);
        check(DisplayReplacements.apply("aaa", null, 3, List.of(new Rule("^", "X", true)))
                .text.equals("aaa"), "ignore zero-length matches");
        var deleted = DisplayReplacements.apply("abc", null, 3, List.of(new Rule("b", "", false)));
        check(deleted.text.equals("ac") && deleted.displayOffset(1) == 1, "deleted position uses next character");
        span(deleted.displaySpan(1, 2), 1, 1);
        var blank = DisplayReplacements.apply("abc", null, 3, List.of(new Rule("abc", "", false)));
        check(blank.text.isEmpty() && blank.sourceOffset(0) == 0, "fully hidden chapter keeps start");

        rejected("(a+)\\1");
        rejected("(a{64}){64}");
        rejected("[");
        String hostile = "a".repeat(100_000) + "!";
        check(DisplayReplacements.apply(hostile, null, hostile.length(), List.of(new Rule("^(a+)+$", "x", true)))
                .text.equals(hostile), "linear-time nested regex");
        var limited = DisplayReplacements.apply(hostile, null, hostile.length(),
                List.of(new Rule("a", "x".repeat(128), false)));
        check(limited.limited && limited.text.equals(hostile), "expanding rule is applied atomically or skipped");
        String oversized = "a".repeat(DisplayReplacements.MAX_INPUT + 1);
        check(DisplayReplacements.apply(oversized, null, oversized.length(), List.of(literal)).limited,
                "oversized chapter is left intact");
        System.out.println("DisplayReplacementsTest PASS");
    }

    private static void rejected(String expression) {
        try { new Rule(expression, "", true); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("accepted invalid regex: " + expression);
    }

    private static void span(int[] actual, int start, int end) {
        check(actual[0] == start && actual[1] == end,
                "expected " + start + ":" + end + ", got " + actual[0] + ":" + actual[1]);
    }

    private static void check(boolean value, String detail) {
        if (!value) throw new AssertionError(detail);
    }
}
