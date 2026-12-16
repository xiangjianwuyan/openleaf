import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.openleaf.reader.core.EpubDialogueColorizer;
import java.util.ArrayList;
import java.util.List;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;

/** Quote-coloring stays optional, text-preserving and transparent to rendered EPUB anchors. */
public final class EpubDialogueColorizerTest {
    private static int passed;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }

    private static Document parse(String html) {
        return Jsoup.parseBodyFragment(html);
    }

    private static List<String> anchors(Element root) {
        List<String> result = new ArrayList<String>();
        for (Element element : root.select("[data-cfi]")) result.add(element.attr("data-cfi"));
        return result;
    }

    private static String exactText(Element root) {
        StringBuilder result = new StringBuilder();
        NodeTraversor.traverse(new NodeVisitor() {
            @Override public void head(Node node, int depth) {
                if (node instanceof TextNode) result.append(((TextNode) node).getWholeText());
            }
            @Override public void tail(Node node, int depth) { }
        }, root);
        return result.toString();
    }

    public static void main(String[] args) {
        Document basic = parse("<p data-cfi='0'>旁白“你好”结束。<em data-cfi='0/0'>她说「真的」</em></p>"
                + "<p title='“属性不处理”'>普通文字</p>");
        String originalText = exactText(basic.body());
        List<String> originalAnchors = anchors(basic.body());
        int spans = EpubDialogueColorizer.colorize(basic.body());
        check(spans == 2, "ordinary dialogue pairs should create two spans, got " + spans);
        check(originalText.equals(exactText(basic.body())), "coloring must preserve all exact text");
        check(originalAnchors.equals(anchors(basic.body())), "coloring must preserve ordered CFI anchors");
        check(basic.select("span." + EpubDialogueColorizer.DIALOGUE_CLASS).size() == 2,
                "both common Chinese dialogue quote styles should use the primary class");
        check(basic.select("[title*=不处理]").size() == 1, "attributes must remain unchanged");

        Document inline = parse("<p data-cfi='0'>他说“<em>这</em>是真的”</p>");
        String inlineText = exactText(inline.body());
        check(EpubDialogueColorizer.colorize(inline.body()) == 3,
                "a quote split over inline markup should wrap each text node segment");
        check(inlineText.equals(exactText(inline.body())), "inline wrapping must preserve exact text and offsets");
        check(inline.select("span." + EpubDialogueColorizer.DIALOGUE_CLASS).size() == 3,
                "all pieces of a quote split by emphasis should retain the dialogue class");

        Document nested = parse("<p data-cfi='0'>“外面‘里面’外面”</p>");
        EpubDialogueColorizer.colorize(nested.body());
        check(nested.select("span." + EpubDialogueColorizer.DIALOGUE_CLASS).size() == 2,
                "the outer quote should be split around nested speech");
        check(nested.select("span." + EpubDialogueColorizer.INNER_CLASS).size() == 1,
                "nested quotes should receive the secondary class");

        Document skipped = parse("<h1>“标题”</h1><p><code>“代码”</code><pre>“原样”</pre>"
                + "<script>“脚本”</script><style>“样式”</style><svg><text>“图形”</text></svg>"
                + "<p data-cfi='safe'>“正文”</p>");
        EpubDialogueColorizer.colorize(skipped.body());
        check(skipped.select("span." + EpubDialogueColorizer.DIALOGUE_CLASS).size() == 1,
                "only regular prose should be colorized");
        check(skipped.select("h1 span, code span, pre span, script span, style span, svg span").isEmpty(),
                "headings, code and non-prose elements must remain untouched");

        Document malformed = parse("<p>“未闭合</p><p>旁白”</p><p>正常文字</p>"
                + "<p><pre>“不配对</pre></p>");
        check(EpubDialogueColorizer.colorize(malformed.body()) == 0,
                "unmatched quotes and quotes split across paragraphs should be ignored");
        check(malformed.select("span." + EpubDialogueColorizer.DIALOGUE_CLASS).isEmpty(),
                "malformed quotes must not color adjacent paragraphs");

        Document idempotent = parse("<p>“重复运行安全”</p>");
        check(EpubDialogueColorizer.colorize(idempotent.body()) == 1, "first pass should wrap the dialogue");
        check(EpubDialogueColorizer.colorize(idempotent.body()) == 0, "second pass should not add nested wrappers");
        check(idempotent.select("span." + EpubDialogueColorizer.DIALOGUE_CLASS).size() == 1,
                "repeated passes must not duplicate spans");

        System.out.println("PASS EpubDialogueColorizerTest (" + passed + " checks)");
    }
}
