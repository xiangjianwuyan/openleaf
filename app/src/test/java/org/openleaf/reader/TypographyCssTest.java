package org.openleaf.reader;

import org.openleaf.reader.core.TypographyCss;
import org.openleaf.reader.core.TypographyIntent;

/** Pure JVM tests for the intent -> CSS mapping. */
public final class TypographyCssTest {
    private static int passed, failed;

    private static void check(boolean condition, String label) {
        if (condition) { passed++; System.out.println("PASS " + label); }
        else { failed++; System.out.println("FAIL " + label); }
    }

    public static void main(String[] args) {
        fullIntent();
        originalLayoutYieldsToBook();
        boundaries();
        System.out.println("TypographyCssTest PASS " + passed + " FAIL " + failed);
        if (failed != 0) System.exit(1);
    }

    private static void fullIntent() {
        TypographyIntent intent = new TypographyIntent();
        intent.set(TypographyIntent.FONT, 40);
        intent.set(TypographyIntent.LINE, 5);
        intent.set(TypographyIntent.PARA, 4);
        intent.set(TypographyIntent.LETTER, 4);
        intent.set(TypographyIntent.ALIGN, TypographyIntent.ALIGN_JUSTIFY);
        intent.set(TypographyIntent.INDENT_FIELD, 2);
        String css = TypographyCss.build(intent, false);
        check(css.contains("font-size:40px"), "40px font survives");
        check(css.contains("line-height:2!important"), "loosest line spacing");
        check(css.contains("margin-block-end:0.5em!important"), "20sp paragraph gap at 40px");
        check(css.contains("letter-spacing:0.15em"), "widest letter spacing");
        check(css.contains("text-align:justify"), "justify alignment");
        check(css.contains("text-indent:2em"), "two-character indent");
    }

    private static void originalLayoutYieldsToBook() {
        TypographyIntent intent = new TypographyIntent();
        intent.set(TypographyIntent.FONT, 32);
        intent.set(TypographyIntent.LINE, 0);
        intent.set(TypographyIntent.LETTER, 2);
        intent.set(TypographyIntent.ALIGN, TypographyIntent.ALIGN_CENTER);
        intent.set(TypographyIntent.INDENT_FIELD, 2);
        String css = TypographyCss.build(intent, true);
        check(css.contains("font-size:32px"), "font size still applies");
        check(css.contains("letter-spacing:0.06em"), "letter spacing still applies");
        check(!css.contains("line-height"), "line spacing yields to book");
        check(!css.contains("margin-block-end"), "paragraph gap yields to book");
        check(!css.contains("text-align"), "alignment yields to book");
        check(!css.contains("text-indent"), "indent yields to book");
    }

    private static void boundaries() {
        TypographyIntent intent = new TypographyIntent();
        String css = TypographyCss.build(intent, false);
        check(css.contains("letter-spacing:0em"), "zero letter spacing is explicit");
        check(!css.contains("NaN") && !css.contains("Infinity"), "no invalid numeric output");
        check(css.indexOf("font-size") < css.indexOf("line-height"), "font rule precedes line rule");
    }
}
