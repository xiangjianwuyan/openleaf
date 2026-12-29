/**
 * 文件名：ReaderFormatCapabilitiesTest.java
 * 所属模块：core-tests / 阅读格式能力
 * 文件职责：验证文本编码、重排与原生竖排能力的格式边界。
 */
import org.openleaf.reader.core.ReaderFormatCapabilities;

/** ReaderFormatCapabilities 回归：文本规则、重排与原生/固定版式边界必须分开。 */
public final class ReaderFormatCapabilitiesTest {
    public static void main(String[] args) {
        textEncodingAndChapterRulesStayOnSourceText();
        paragraphReflowCoversTextViewFormats();
        nativeVerticalTextCoversReflowableTextViewFormats();
        nativeAndFixedLayoutFormatsRemainSeparate();
        System.out.println("ReaderFormatCapabilitiesTest: passed");
    }

    private static void textEncodingAndChapterRulesStayOnSourceText() {
        check(true, "txt");
        check(true, ".TXT");
        check(true, "md");
        check(false, "mobi");
        check(false, "epub");
        check(false, "pdf");
    }

    private static void paragraphReflowCoversTextViewFormats() {
        reflow(true, "txt");
        reflow(true, "md");
        reflow(true, "mobi");
        reflow(true, "prc");
        reflow(true, "azw");
        reflow(true, "azw3");
    }

    private static void nativeVerticalTextCoversReflowableTextViewFormats() {
        vertical(true, "txt");
        vertical(true, "md");
        vertical(true, "mobi");
        vertical(true, "prc");
        vertical(true, "azw3");
        vertical(false, "epub");
        vertical(false, "pdf");
        vertical(false, "comic");
        vertical(false, null);
    }

    private static void nativeAndFixedLayoutFormatsRemainSeparate() {
        reflow(false, "epub");
        reflow(false, "azw4");
        reflow(false, "pdf");
        reflow(false, "djvu");
        reflow(false, "comic");
        reflow(false, null);
        check(false, "epub");
        check(false, "pdf");
        check(false, null);
    }

    private static void check(boolean expected, String format) {
        boolean actual = ReaderFormatCapabilities.supportsTextEncodingAndChapterRules(format);
        if (actual != expected) throw new AssertionError("text capability for " + format + ": " + actual);
    }

    private static void reflow(boolean expected, String format) {
        boolean actual = ReaderFormatCapabilities.supportsTextViewParagraphReflow(format);
        if (actual != expected) throw new AssertionError("paragraph reflow for " + format + ": " + actual);
    }

    private static void vertical(boolean expected, String format) {
        boolean actual = ReaderFormatCapabilities.supportsNativeVerticalText(format);
        if (actual != expected) throw new AssertionError("native vertical text for " + format + ": " + actual);
    }
}
