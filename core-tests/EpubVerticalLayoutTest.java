/**
 * 文件名：EpubVerticalLayoutTest.java
 * 所属模块：core-tests / EPUB 页面排版
 * 文件职责：验证 EPUB 竖排使用纵向行长、横向分页与右到左阅读锚点。
 */
package org.openleaf.reader;

import java.lang.reflect.Method;

/** EPUB 竖排仍按屏幕宽度分页，逻辑下一页向物理左侧移动。 */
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
                    && result.contains("column-width:calc(100vh - 32px)")
                    && result.contains("overflow-x:auto") && result.contains("overflow-y:hidden"),
                    "vertical EPUB geometry keeps horizontal page overflow");
            check(!result.contains("column-width:calc(100vw"),
                    "vertical writing does not use the horizontal page-column width");
            check(EpubPageLayout.css(true, 20, false).contains("column-width:calc(100vw - 40px)"),
                    "the existing horizontal EPUB geometry remains unchanged");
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
            check(result.contains("vertical?-window.scrollX:window.scrollX")
                    && result.contains("vertical?viewW()-22:22")
                    && result.contains("width()-(r.left+window.scrollX)"),
                    "vertical progress, CFI capture and restore use the right-to-left page origin");
        } catch (ReflectiveOperationException missingVerticalScript) {
            check(false, "vertical page script overload exists: " + missingVerticalScript);
        }
    }
}
