/**
 * 文件名：VerticalTextGridTest.java
 * 所属模块：core-tests / 竖排网格
 * 文件职责：验证竖排分页顺序、段首缩进和 UTF-16 源偏移映射。
 */
import java.lang.reflect.Method;

/** 验证原生竖排网格按右到左分页且不改变源文本坐标。 */
public final class VerticalTextGridTest {
    private static int passed, failed;

    private static void check(boolean condition, String label) {
        if (condition) { passed++; System.out.println("PASS " + label); }
        else { failed++; System.out.println("FAIL " + label); }
    }

    private static Object invoke(Object target, String method, Class<?>[] types, Object... args)
            throws Exception {
        Method found = target instanceof Class<?>
                ? ((Class<?>) target).getMethod(method, types)
                : target.getClass().getMethod(method, types);
        return found.invoke(target instanceof Class<?> ? null : target, args);
    }

    private static Object grid(String text, int rows, int columns, int indent, int paragraphGap)
            throws Exception {
        Class<?> type = Class.forName("org.openleaf.reader.core.VerticalTextGrid");
        return invoke(type, "layout",
                new Class<?>[]{String.class, int.class, int.class, int.class, int.class},
                text, rows, columns, indent, paragraphGap);
    }

    private static int number(Object target, String method, int... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        Object[] values = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            types[i] = int.class;
            values[i] = args[i];
        }
        return (Integer) invoke(target, method, types, values);
    }

    private static Object cell(Object grid, int offset) throws Exception {
        return invoke(grid, "cellAt", new Class<?>[]{int.class}, offset);
    }

    private static int cellValue(Object cell, String method) throws Exception {
        return number(cell, method);
    }

    public static void main(String[] args) {
        try {
            columnsFlowDownThenLeft();
            paragraphsStartAtIndentedColumn();
            supplementaryCharactersKeepSourceOffsets();
            emptyTextHasOnePage();
        } catch (Exception missingBehavior) {
            check(false, "vertical grid API is available and behaves as specified: " + missingBehavior);
        }
        System.out.println("VerticalTextGridTest PASS " + passed + " FAIL " + failed);
        if (failed != 0) System.exit(1);
    }

    private static void columnsFlowDownThenLeft() throws Exception {
        Object grid = grid("甲乙丙丁戊己", 2, 2, 0, 0);
        check(number(grid, "pageCount") == 2, "grid creates another page after its columns fill");
        Object first = cell(grid, 0);
        Object second = cell(grid, 1);
        Object third = cell(grid, 2);
        Object fifth = cell(grid, 4);
        check(cellValue(first, "column") == 0 && cellValue(first, "row") == 0,
                "first character starts at the upper-right column");
        check(cellValue(second, "column") == 0 && cellValue(second, "row") == 1,
                "characters flow downward within a column");
        check(cellValue(third, "column") == 1 && cellValue(third, "row") == 0,
                "the next column is to the left");
        check(cellValue(fifth, "page") == 1 && cellValue(fifth, "column") == 0,
                "the next page resumes at its upper-right column");
        check(number(grid, "offsetAt", 1, 1, 1) == 6,
                "empty cells beyond the final character clamp to the text end");
    }

    private static void paragraphsStartAtIndentedColumn() throws Exception {
        Object grid = grid("甲乙\n丙丁", 4, 3, 1, 0);
        Object firstParagraph = cell(grid, 0);
        Object nextParagraph = cell(grid, 3);
        check(cellValue(firstParagraph, "row") == 1,
                "the first paragraph applies the configured first-line indent");
        check(cellValue(nextParagraph, "column") == 1 && cellValue(nextParagraph, "row") == 1,
                "a paragraph break advances to a new column and applies first-line indent");
        check(number(grid, "pageForOffset", 2) == 0,
                "newline offsets resolve to the following visible text page");
    }

    private static void supplementaryCharactersKeepSourceOffsets() throws Exception {
        Object grid = grid("甲😀乙", 3, 2, 0, 0);
        Object emoji = cell(grid, 2);
        check(cellValue(emoji, "startOffset") == 1 && cellValue(emoji, "endOffset") == 3,
                "supplementary characters occupy one cell and retain both UTF-16 units");
        check(cell(grid, 2) == cell(grid, 1),
                "either UTF-16 unit resolves to the same rendered character");
    }

    private static void emptyTextHasOnePage() throws Exception {
        Object grid = grid("", 0, 0, -1, -1);
        check(number(grid, "pageCount") == 1, "empty input still has a stable page");
        check(number(grid, "offsetAt", 0, 0, 0) == 0, "empty page maps to offset zero");
    }
}
