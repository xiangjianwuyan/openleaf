package org.openleaf.reader;

import java.lang.reflect.Method;

/** Vertical EPUB pages use right-to-left horizontal overflow instead of horizontal columns. */
public final class EpubVerticalLayoutTest {
    private static int passed, failed;

    private static void check(boolean condition, String label) {
        if (condition) { passed++; System.out.println("PASS " + label); }
        else { failed++; System.out.println("FAIL " + label); }
    }

    public static void main(String[] args) {
        verticalPagedCssDoesNotReuseHorizontalColumns();
        verticalBootstrapNavigatesFromRightToLeft();
        System.out.println("EpubVerticalLayoutTest PASS " + passed + " FAIL " + failed);
        if (failed != 0) System.exit(1);
    }

    private static void verticalPagedCssDoesNotReuseHorizontalColumns() {
        try {
            Method css = EpubPageLayout.class.getDeclaredMethod(
                    "css", boolean.class, int.class, boolean.class, boolean.class);
            String result = (String) css.invoke(null, true, 20, false, true);
            check(result.contains("writing-mode:vertical-rl")
                    && result.contains("overflow-x:auto") && result.contains("overflow-y:hidden"),
                    "vertical EPUB geometry keeps horizontal page overflow");
            check(!result.contains("column-width:calc(100vw"),
                    "vertical writing does not use the horizontal page-column width");
        } catch (ReflectiveOperationException missingVerticalLayout) {
            check(false, "vertical EPUB layout overload exists: " + missingVerticalLayout);
        }
    }

    private static void verticalBootstrapNavigatesFromRightToLeft() {
        try {
            Method bootstrap = EpubPageLayout.class.getDeclaredMethod(
                    "bootstrap", boolean.class, boolean.class, int.class, boolean.class);
            String result = (String) bootstrap.invoke(null, true, false, 1, true);
            check(result.contains("vertical=true"), "vertical mode reaches the page script");
            check(result.contains("-n*width()"), "next logical page scrolls physically left");
        } catch (ReflectiveOperationException missingVerticalScript) {
            check(false, "vertical page script overload exists: " + missingVerticalScript);
        }
    }
}
