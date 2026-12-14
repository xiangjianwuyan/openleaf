import org.openleaf.reader.core.EinkMode;

public final class EinkModeTest {
    public static void main(String[] args) {
        // 关闭时逐字节沿用主题色，不引入任何变化（既有阅读主题零回归）。
        eq(0xFFF7F5EF, EinkMode.paper(false, 0xFFF7F5EF), "paper must pass through when off");
        eq(0xFF24302A, EinkMode.ink(false, 0xFF24302A), "ink must pass through when off");
        eq(0xFFF7F5EF, EinkMode.resolve(false, 0xFFF7F5EF, 0xFF24302A)[0], "resolve keeps theme paper");
        eq(0xFF24302A, EinkMode.resolve(false, 0xFFF7F5EF, 0xFF24302A)[1], "resolve keeps theme ink");

        // 开启时强制纯白/纯黑，且不依赖传入的主题档。
        int[] mono = EinkMode.resolve(true, 0xFF18221F, 0xFFD3DBD4);
        eq(0xFFFFFFFF, mono[0], "e-ink paper must be pure white");
        eq(0xFF000000, mono[1], "e-ink ink must be pure black");
        eq(21.0, ratio(mono[1], mono[0]), "e-ink contrast must be the maximum 21:1");

        // 动画：墨水屏自身关动画；系统关动画时同样跳过。
        ok(EinkMode.skipMotion(true, false), "e-ink must skip motion on its own");
        ok(EinkMode.skipMotion(false, true), "system-disabled motion must still skip");
        ok(!EinkMode.skipMotion(false, false), "motion must stay enabled when off and system allows");
        eq(0, EinkMode.motionLevel(true, 2), "e-ink must force the no-motion level");
        eq(2, EinkMode.motionLevel(false, 2), "configured motion level must survive when off");

        // 灰度矩阵：每个 RGB 输出行取同一 BT.601 亮度，Alpha 直通。
        float[] matrix = EinkMode.grayscaleMatrix();
        eq(20, matrix.length, "matrix must be 4x5");
        for (int row = 0; row < 3; row++) {
            eq(0.299f, matrix[row * 5], "row " + row + " red weight");
            eq(0.587f, matrix[row * 5 + 1], "row " + row + " green weight");
            eq(0.114f, matrix[row * 5 + 2], "row " + row + " blue weight");
            eq(0f, matrix[row * 5 + 3], "row " + row + " must ignore alpha");
            eq(0f, matrix[row * 5 + 4], "row " + row + " must have no offset");
        }
        eq(0f, matrix[15], "alpha row must ignore red");
        eq(0f, matrix[16], "alpha row must ignore green");
        eq(0f, matrix[17], "alpha row must ignore blue");
        eq(1f, matrix[18], "alpha row must keep alpha");
        eq(0f, matrix[19], "alpha row must have no offset");
        // 纯白与纯黑在灰度化后仍是纯白/纯黑（不改变图像明暗端点）。
        eq(1f, gray(matrix, 1f, 1f, 1f), "white must stay white after grayscale");
        eq(0f, gray(matrix, 0f, 0f, 0f), "black must stay black after grayscale");
        System.out.println("EinkModeTest: mono palette, motion suppression and grayscale matrix passed");
    }

    private static float gray(float[] m, float r, float g, float b) {
        return m[0] * r + m[1] * g + m[2] * b + m[4];
    }

    /** WCAG 相对亮度，和 ThemePalette 同一公式，避免跨包样例重复实现走样。 */
    private static double luminance(int color) {
        double r = channel(color >> 16 & 0xFF);
        double g = channel(color >> 8 & 0xFF);
        double b = channel(color & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double channel(int value) {
        double normalized = value / 255.0;
        return normalized <= 0.03928 ? normalized / 12.92 : Math.pow((normalized + 0.055) / 1.055, 2.4);
    }

    private static double ratio(int foreground, int background) {
        double first = luminance(foreground), second = luminance(background);
        return (Math.max(first, second) + 0.05) / (Math.min(first, second) + 0.05);
    }

    private static void eq(float expected, float actual, String message) {
        if (Math.abs(expected - actual) > 1e-6f) throw new AssertionError(message + ": " + actual);
    }

    private static void eq(int expected, int actual, String message) {
        if (expected != actual) throw new AssertionError(message + ": " + actual);
    }

    private static void eq(double expected, double actual, String message) {
        if (Math.abs(expected - actual) > 1e-6) throw new AssertionError(message + ": " + actual);
    }

    private static void ok(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
