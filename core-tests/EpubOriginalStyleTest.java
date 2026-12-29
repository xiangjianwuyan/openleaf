import org.openleaf.reader.core.BookParser;
import org.openleaf.reader.core.BookParser.EpubFont;
import org.openleaf.reader.core.BookParser.EpubImage;
import org.openleaf.reader.core.BookParser.IllustratedBook;
import org.openleaf.reader.core.EpubStyles;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.IOException;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Standalone JVM contract tests through openIllustrated/html/image/font only.
 * No JUnit, Android, network dependencies, reflection, or sanitizer reimplementation.
 * The miniature SFNT files exercise signature/table bounds and byte transport ONLY;
 * they have no glyph tables and do not establish that an Android font renderer works.
 */
public final class EpubOriginalStyleTest {
    private static int assertions, failed, groups, errors;
    private static Path temporary;
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a0c0AAAAASUVORK5CYII=");
    private static final Map<String, String> EMPTY = new LinkedHashMap<String, String>();

    public static void main(String[] args) throws Exception {
        temporary = Files.createTempDirectory("openleaf-original-style-");
        try {
            run("linked sheets, scoped selectors, relative case-sensitive images", EpubOriginalStyleTest::linkedStyles);
            run("author attributes, style switch, extra rules and stable CFI", EpubOriginalStyleTest::attributesAndSwitch);
            run("SVG page image scaling, background images and stable CFI", EpubOriginalStyleTest::svgPageImages);
            run("embedded style is sanitized markup", EpubOriginalStyleTest::embeddedStyle);
            run("media conditions stay conditional for linked and embedded CSS", EpubOriginalStyleTest::media);
            run("unsafe HTML/CSS URLs, script, escaping and zero loopback requests", EpubOriginalStyleTest::security);
            run("manifest fonts, opaque access, signatures and 8 MiB limit", EpubOriginalStyleTest::fonts);
            run("closed archive denies HTML/image/font access", EpubOriginalStyleTest::closed);
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(temporary)) {
                Path[] ordered = paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
                for (Path path : ordered) Files.deleteIfExists(path);
            }
        }
        System.out.println("ASSERTIONS total=" + assertions + " passed=" + (assertions - failed)
                + " failed=" + failed + " groups=" + groups + " errors=" + errors);
        if (failed != 0) throw new AssertionError("EPUB original-style contract: " + failed + " failure(s)");
    }

    private static void linkedStyles() throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        put(entries, "OPS/Text/One.xhtml", xhtml("<link rel='stylesheet' href='../Styles/Nested/One.css'/>",
                "id='body-id' class='author-body'", "<section class='panel' id='panel'><p class='descendant' id='desc'>First</p>"
                + "<p class='child' id='child'>Child</p><div><p class='child' id='nested'>Nested</p></div></section>"
                + "<p class='linked'>Visible linked text</p>"));
        put(entries, "OPS/Text/Two.xhtml", xhtml("<link rel='stylesheet' href='../Styles/Two.css'/>", "", "<p class='linked'>Second</p>"));
        put(entries, "OPS/Styles/Nested/One.css", ".linked{color:#123456}"
                + "html body .descendant{font-weight:700}body > .panel > .child{margin-left:7px}"
                + "html > body{line-height:1.75}body.author-body{padding-top:9px}"
                + ".panel{background-image:url('../../Art/Backdrop.PNG')}" );
        put(entries, "OPS/Styles/Two.css", ".linked{color:#654321}");
        put(entries, "OPS/Styles/Unused.css", ".unlinked{color:#abcdef}");
        byte[] expected = markedPng(11);
        entries.put("OPS/Art/Backdrop.PNG", expected);
        entries.put("OPS/Art/backdrop.png", markedPng(22));
        entries.put("Art/Backdrop.PNG", markedPng(33));
        String manifest = item("a", "Text/One.xhtml", "application/xhtml+xml")
                + item("b", "Text/Two.xhtml", "application/xhtml+xml")
                + item("cssA", "Styles/Nested/One.css", "text/css") + item("cssB", "Styles/Two.css", "text/css")
                + item("unused", "Styles/Unused.css", "text/css") + item("image", "Art/Backdrop.PNG", "image/png")
                + item("lower", "Art/backdrop.png", "image/png") + item("wrongBase", "../Art/Backdrop.PNG", "image/png");
        try (IllustratedBook book = BookParser.openIllustrated(epub(entries, manifest, "a", "b").toFile())) {
            equal(2, book.size(), "two spine items remain distinct");
            String first = book.html(0, true, EMPTY), second = book.html(1, true, EMPTY);
            String css = styles(dom(first));
            contains(rule(css, "#epub-content .linked"), "color:#123456;", "linked CSS is loaded from actual ZIP entry");
            excludes(css, "#654321", "second spine stylesheet cannot leak into first");
            contains(styles(dom(second)), "#654321", "second spine loads its own linked sheet");
            excludes(styles(dom(second)), "#123456", "first spine stylesheet cannot leak into second");
            excludes(css + styles(dom(second)), "#abcdef", "unlinked manifest sheet is not globally applied");
            equal(first, book.html(0, true, EMPTY), "reading another spine does not change first chapter");
            contains(rule(css, "#epub-content .epub-body .descendant"), "font-weight:700;", "html body descendant targets rendered body");
            contains(rule(css, "#epub-content .epub-body>.panel>.child"), "margin-left:7px;", "child combinators survive scoping");
            contains(rule(css, "#epub-content .epub-body"), "line-height:1.75;", "html > body collapses to the rendered root");
            contains(rule(css, "#epub-content .epub-body.author-body"), "padding-top:9px;", "body qualifiers target its preserved class");
            Document document = dom(first);
            Element child = byId(document, "child"), nested = byId(document, "nested"), panel = byId(document, "panel");
            check(child.getParentNode() == panel, "direct child selector has a direct child in output");
            check(nested.getParentNode() != panel, "nested child remains distinguishable from direct child");
            check(panel.getParentNode() == byId(document, "body-id"), "scoped body > panel matches rendered ancestry");
            String background = rule(css, "#epub-content .panel");
            String token = token(background, "image", "CSS background uses an opaque image URL");
            EpubImage image = book.image(token);
            check(image != null, "CSS image opaque token is readable");
            if (image != null) {
                equal("image/png", image.mime, "CSS image MIME");
                bytes(expected, image.bytes, "CSS URL uses stylesheet directory and preserves Backdrop.PNG case");
            }
            excludes(first, "Backdrop.PNG", "archive image path is absent from emitted HTML/CSS");
            excludes(first, "Styles/Nested", "linked stylesheet archive path is not exposed");
            check(book.image("OPS/Art/Backdrop.PNG") == null, "image API rejects raw archive paths");
            check(book.image("image/" + token) == null, "image API takes token, not public URL");
            check(book.image("999999") == null, "unissued image token is unavailable");
        }
    }

    private static void attributesAndSwitch() throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        put(entries, "OPS/Text/One.xhtml", xhtml("<style>.author-body{line-height:1.8}</style>",
                "id='body-id' class='author-body' align='center' style='margin-left:3em;color:#135724' onload='evil()'",
                "<p id='text-id' class='paragraph' style='font-weight:bold' align='right'>Text</p>"
                + "<img id='picture-id' class='picture' src='../Art/Inline.PNG' width='00320' height='180'"
                + " style='max-width:90%;border:1px solid red' onerror='evil()' alt='A &quot;quote&quot; &lt;tag&gt; &amp; B'/>"
                + "<img id='bad-size' src='../Art/Inline.PNG' width='20px' height='-1'/>"));
        entries.put("OPS/Art/Inline.PNG", markedPng(44));
        try (IllustratedBook book = BookParser.openIllustrated(epub(entries,
                item("a", "Text/One.xhtml", "application/xhtml+xml") + item("image", "Art/Inline.PNG", "image/png"), "a").toFile())) {
            String on = book.html(0, true, EMPTY), off = book.html(0, false, EMPTY);
            Document styled = dom(on), plain = dom(off);
            Element body = byId(styled, "body-id"), image = byId(styled, "picture-id");
            equal("div", body.getTagName(), "body becomes a safe content wrapper");
            check(hasClass(body, "epub-body") && hasClass(body, "author-body"), "body class and host marker survive");
            contains(body.getAttribute("style"), "margin-left:3em;", "body inline author declaration survives on");
            contains(body.getAttribute("style"), "text-align:center;", "body align becomes safe CSS");
            check(hasClass(image, "picture"), "image class survives on");
            contains(image.getAttribute("style"), "max-width:90%;", "image inline layout survives on");
            contains(image.getAttribute("style"), "border:1px solid red;", "image border survives on");
            equal("320", image.getAttribute("width"), "numeric image width survives with normalized integer");
            equal("180", image.getAttribute("height"), "numeric image height survives");
            equal("A \"quote\" <tag> & B", image.getAttribute("alt"), "attribute escaping round trips without creating markup");
            check(!byId(styled, "bad-size").hasAttribute("width") && !byId(styled, "bad-size").hasAttribute("height"), "non-numeric image dimensions are stripped");
            equal(cfi(styled), cfi(plain), "CFI anchors remain identical across original-style toggle");
            check(!cfi(styled).isEmpty(), "CFI output is not vacuously empty");
            equal(bodyText(styled), bodyText(plain), "style toggle preserves visible chapter text");
            equal("", styles(plain), "off emits no author stylesheet");
            for (Element element : elements(plain)) {
                check(!element.hasAttribute("style"), "off strips author inline style from " + element.getTagName());
                check(!element.hasAttribute("align"), "off strips author align from " + element.getTagName());
                if (element.getTagName().equals("img")) check(!element.hasAttribute("width") && !element.hasAttribute("height"), "off strips author image dimensions");
            }
            Map<String, String> extra = BookParser.parseCss("#body-id{color:blue}.picture{font-style:italic}p{color:purple}");
            Document userOff = dom(book.html(0, false, extra)), userOn = dom(book.html(0, true, extra));
            equal("color:blue;", byId(userOff, "body-id").getAttribute("style"), "extra body rule applies alone with original style off");
            equal("font-style:italic;", byId(userOff, "picture-id").getAttribute("style"), "extra class rule applies with original style off");
            equal("color:purple;", byId(userOff, "text-id").getAttribute("style"), "extra tag rule applies with original style off");
            check(byId(userOn, "body-id").getAttribute("style").endsWith("color:blue;"), "extra rule follows author inline color on");
            equal(cfi(styled), cfi(userOff), "extra rule injection does not alter CFI anchors");
            equal(on, book.html(0), "default API keeps original style on");
            equal(on, book.html(0, true), "two-argument and empty extra rules agree");
            equal(on, book.html(0, true, null), "null extra rules agrees with empty rules");
            String src = image.getAttribute("src");
            check(src.matches("image/[0-9]+"), "inline image source is an opaque URL");
            EpubImage data = book.image(src.substring("image/".length()));
            check(data != null && Arrays.equals(markedPng(44), data.bytes), "inline image resolves relative to XHTML");
        }
    }

    private static void svgPageImages() throws Exception {
        String page = "<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink'"
                + " width='100%' height='100%' viewBox='0 0 1080 1440' preserveAspectRatio='xMidYMid meet'>"
                + "<image id='cover-image' width='1080' height='1440' xlink:href='../Art/Cover.PNG' onload='evil()'/>"
                + "</svg>";
        String ordinary = "<svg xmlns='http://www.w3.org/2000/svg' width='120' height='80' viewBox='0 0 120 80'>"
                + "<image id='inline-svg' width='120' height='80' href='../Art/Cover.PNG'/></svg>";
        Map<String, byte[]> entries = single(xhtml("<style>.speci{background:#FFEFD5 url('../Art/Logo.PNG') no-repeat bottom left;background-size:55% auto}"
                + ".oval{background:url('../Art/Pattern.PNG') repeat}</style>", "class='speci'", page + ordinary
                + "<div class='oval'><p id='after-cover'>After cover</p></div>"));
        entries.put("OPS/Art/Cover.PNG", markedPng(71));
        entries.put("OPS/Art/Logo.PNG", markedPng(72));
        entries.put("OPS/Art/Pattern.PNG", markedPng(73));
        String manifest = chapterItem() + item("cover", "Art/Cover.PNG", "image/png")
                + item("logo", "Art/Logo.PNG", "image/png") + item("pattern", "Art/Pattern.PNG", "image/png");
        try (IllustratedBook book = BookParser.openIllustrated(epub(entries, manifest, "a").toFile())) {
            String on = book.html(0, true, EMPTY), off = book.html(0, false, EMPTY);
            Document styled = dom(on), plain = dom(off);
            Element cover = byId(styled, "cover-image"), inline = byId(styled, "inline-svg");
            equal("img", cover.getTagName(), "SVG page raster becomes a safe image");
            equal("true", cover.getAttribute("data-epub-page-image"), "full-page meet image retains viewport-fit semantics");
            equal("true", byId(plain, "cover-image").getAttribute("data-epub-page-image"), "page fit survives author-style toggle");
            check(!inline.hasAttribute("data-epub-page-image"), "ordinary inline SVG image is not expanded to a page");
            equal(cfi(styled), cfi(plain), "SVG page fitting preserves CFI paths across style toggle");
            equal("0/0/0", cover.getAttribute("data-cfi"), "SVG ancestry remains in image CFI path");
            equal("0/2/2", byId(styled, "after-cover").getAttribute("data-cfi"), "following text CFI keeps original sibling positions");
            excludes(on + off, "<svg", "raw SVG markup is never emitted");
            excludes(on + off, "onload", "SVG and image event handlers stay stripped");
            String css = styles(styled);
            String logo = rule(css, "#epub-content .speci"), pattern = rule(css, "#epub-content .oval");
            contains(logo, "no-repeat bottom left;", "body background retains author placement");
            contains(logo, "background-size:55% auto;", "body background retains relative size");
            EpubImage logoData = book.image(token(logo, "image", "body background uses opaque URL"));
            EpubImage patternData = book.image(token(pattern, "image", "panel background uses opaque URL"));
            check(logoData != null && Arrays.equals(markedPng(72), logoData.bytes), "body illustration resource remains readable");
            check(patternData != null && Arrays.equals(markedPng(73), patternData.bytes), "panel texture resource remains readable");
        }
        String[] notPages = {
                "width='100%' height='100%' viewBox='0 0 1080 1440' preserveAspectRatio='none'",
                "width='100%' height='100%' viewBox='0 0 1080 1440' preserveAspectRatio='xMidYMid slice'",
                "width='100%' height='100%' viewBox='0 0 0 1440'",
                "width='100%' height='100%' viewBox='0 0 1080 1440'"
        };
        for (int i = 0; i < notPages.length; i++) {
            String image = i == 3 ? "x='25' width='500' height='700'" : "width='1080' height='1440'";
            Map<String, byte[]> unsafe = single(xhtml("", "", "<svg xmlns='http://www.w3.org/2000/svg' " + notPages[i]
                    + "><image id='not-page' " + image + " href='../Art/Cover.PNG'/></svg>"));
            unsafe.put("OPS/Art/Cover.PNG", markedPng(71));
            try (IllustratedBook book = BookParser.openIllustrated(epub(unsafe,
                    chapterItem() + item("cover", "Art/Cover.PNG", "image/png"), "a").toFile())) {
                check(!byId(dom(book.html(0)), "not-page").hasAttribute("data-epub-page-image"),
                        "non-meet, invalid or positioned SVG composition does not get page fit " + i);
            }
        }
    }

    private static void embeddedStyle() throws Exception {
        String raw = ".embedded { color: green; behavior: url(evil.htc); background-image:url(https://example.invalid/track); }"
                + ".breakout{content:\"</style><script>evil()</script>\";font-weight:700}";
        Map<String, byte[]> entries = single(xhtml("<style><![CDATA[" + raw + "]]></style>", "", "<p class='embedded'>Embedded</p>"));
        try (IllustratedBook book = BookParser.openIllustrated(epub(entries, chapterItem(), "a").toFile())) {
            String html = book.html(0, true, EMPTY);
            Document document = dom(html);
            equal(1, document.getElementsByTagName("style").getLength(), "embedded CSS is emitted as one actual style element");
            contains(rule(styles(document), "#epub-content .embedded"), "color:green;", "safe embedded declaration remains usable");
            contains(rule(styles(document), "#epub-content .breakout"), "font-weight:700;", "bad content value does not erase unrelated safe declaration");
            excludes(styles(document), "behavior", "embedded behavior property is removed");
            excludes(styles(document), "example.invalid", "embedded remote image is removed");
            excludes(styles(document), "<", "embedded CSS cannot close its style element");
            equal(0, document.getElementsByTagName("script").getLength(), "embedded CSS cannot inject script markup");
            excludes(html, "&lt;style", "embedded CSS is not escaped raw style markup");
            excludes(html, "behavior: url", "raw embedded stylesheet is not copied through");
            equal("", styles(dom(book.html(0, false, EMPTY))), "embedded sheet is absent when original style is off");
        }
    }

    private static void media() throws Exception {
        String print = EpubStyles.stylesheetForMedia("img{display:none}", null, "print");
        check(print.matches("(?s)\\s*@media print\\s*\\{\\s*#epub-content img\\s*\\{display:none;\\}\\s*\\}\\s*"), "print-only image rule stays entirely inside a print wrapper: " + print);
        equal("", EpubStyles.stylesheetForMedia("img{display:none}", null, "speech"), "unsupported speech media is discarded");
        String screen = EpubStyles.stylesheetForMedia("img{display:none}", null, "screen and (min-width:800px)");
        check(screen.matches("(?s)\\s*@media screen and \\(min-width:800px\\)\\s*\\{\\s*#epub-content img\\s*\\{display:none;\\}\\s*\\}\\s*"), "screen size condition stays entirely around its rule: " + screen);
        Map<String, byte[]> entries = single(xhtml("<link rel='stylesheet' media='print' href='../Styles/Print.css'/>"
                + "<link rel='stylesheet' media='speech' href='../Styles/Speech.css'/>"
                + "<style media='screen and (min-width:800px)'>.screen-only{margin-left:17px}</style>"
                + "<style media='speech'>.speech-only{color:#987654}</style>", "", "<p>Media</p>"));
        put(entries, "OPS/Styles/Print.css", ".print-only{display:none}");
        put(entries, "OPS/Styles/Speech.css", ".speech-link{color:#456789}");
        try (IllustratedBook book = BookParser.openIllustrated(epub(entries, chapterItem()
                + item("print", "Styles/Print.css", "text/css") + item("speech", "Styles/Speech.css", "text/css"), "a").toFile())) {
            String css = styles(dom(book.html(0, true, EMPTY)));
            check(css.matches("(?s).*@media print\\s*\\{\\s*#epub-content \\.print-only\\s*\\{display:none;\\}\\s*\\}.*"), "linked print stylesheet retains media condition: " + css);
            check(css.matches("(?s).*@media screen and \\(min-width:800px\\)\\s*\\{\\s*#epub-content \\.screen-only\\s*\\{margin-left:17px;\\}\\s*\\}.*"), "embedded screen stylesheet retains size condition: " + css);
            excludes(css, "#987654", "unsupported embedded media is not made unconditional");
            excludes(css, "#456789", "unsupported linked media is not made unconditional");
            equal("", styles(dom(book.html(0, false, EMPTY))), "off removes media-conditioned author sheets too");
        }
    }

    private static void security() throws Exception {
        try (NetworkSentry sentry = new NetworkSentry()) {
            String remote = sentry.url();
            String css = "@import url('" + remote + "import.css');"
                    + ".safe{color:red;background-image:url('" + remote + "bg.png')}"
                    + ".js{background:url('javascript:evil()')}.data{background:url('data:image/svg+xml,bad')}"
                    + ".file{background:url('file:///etc/passwd')}.scheme{background:url('//127.0.0.1/x')}"
                    + "@font-face{font-family:Remote;src:url('" + remote + "font.ttf')}";
            String escapedAttack = ".escaped{background-image:url('\\68 ttp://127.0.0.1/x')}";
            Map<String, byte[]> entries = single(xhtml("<link rel='stylesheet' href='" + remote + "remote.css'/>"
                    + "<style><![CDATA[" + css + "]]></style><style><![CDATA[" + escapedAttack + "]]></style>",
                    "onload='evil()' style='color:blue;background-image:url(javascript:evil)'",
                    "<script src='" + remote + "script.js'>SCRIPT_SENTINEL</script>"
                    + "<iframe src='" + remote + "frame'>IFRAME_SENTINEL</iframe><object data='" + remote + "obj'>OBJECT_SENTINEL</object>"
                    + "<p id='safe-id' onclick='evil()'>literal &lt;img src=x onerror=evil()&gt; &amp; &quot;quotes&quot;</p>"
                    + "<a href='javascript:evil()' onmouseover='evil()'>Unsafe link</a>"
                    + "<img src='" + remote + "img.png' alt='remote'/><img src='data:image/png;base64,AAAA' alt='data'/>"
                    + "<img src='file:///etc/passwd' alt='file'/><img src='../../../../escape.png' alt='traversal'/>"
                    + "<p style='background-image:url(&quot;../Art/evil.png&quot;);color:#112233'>Safe tail</p>"));
            try (IllustratedBook book = BookParser.openIllustrated(epub(entries, chapterItem(), "a").toFile())) {
                String on = book.html(0, true, EMPTY), off = book.html(0, false, EMPTY);
                for (String html : Arrays.asList(on, off)) {
                    Document document = dom(html);
                    for (String forbidden : Arrays.asList("script", "iframe", "object", "embed", "link"))
                        equal(0, document.getElementsByTagName(forbidden).getLength(), "dangerous element removed: " + forbidden);
                    for (Element element : elements(document)) for (int i = 0; i < element.getAttributes().getLength(); i++) {
                        Node attribute = element.getAttributes().item(i);
                        check(!attribute.getNodeName().toLowerCase(Locale.ROOT).startsWith("on"), "event handler removed from " + element.getTagName());
                        if (attribute.getNodeName().equals("src") || attribute.getNodeName().equals("href"))
                            check(attribute.getNodeValue().matches("(?:image|preview)/[0-9]+"), "only opaque offline resource URLs survive");
                    }
                    equal("literal <img src=x onerror=evil()> & \"quotes\"", byId(document, "safe-id").getTextContent(), "text is escaped without becoming an element");
                    equal(0, document.getElementsByTagName("img").getLength(), "unsafe source URLs never produce renderable images");
                    excludes(html, "SCRIPT_SENTINEL", "script content is not visible");
                    excludes(html, "IFRAME_SENTINEL", "iframe content is not visible");
                    excludes(html, "OBJECT_SENTINEL", "object content is not visible");
                    for (String unsafe : Arrays.asList("javascript:", "data:image", "file:", "http://", "https://", "@import", "\\68"))
                        excludes(styles(document), unsafe, "unsafe CSS token absent: " + unsafe);
                }
                contains(rule(styles(dom(on)), "#epub-content .safe"), "color:red;", "safe declaration survives alongside unsafe URL");
                contains(on, "&lt;img", "less-than is escaped in visible text");
                contains(on, "&amp;", "ampersand is escaped in visible text");
            }
            sentry.close();
            equal(0, sentry.requests.get(), "rendering did not fetch linked CSS, images, fonts, import or script over loopback");
        }
    }

    private static void fonts() throws Exception {
        byte[] ttf = sfnt(false), otf = sfnt(true), boundary = Arrays.copyOf(ttf, 8 * 1024 * 1024);
        byte[] overflow = Arrays.copyOf(ttf, 8 * 1024 * 1024 + 1), badRange = sfnt(false);
        ByteBuffer.wrap(badRange).putInt(20, 2000);
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        String sheet = face("Plain", "../../Fonts/Plain.TTF") + face("Open", "../../Fonts/Open.OTF")
                + face("Boundary", "../../Fonts/Boundary.ttf") + face("Oversized", "../../Fonts/Oversized.ttf")
                + face("BadRange", "../../Fonts/BadRange.ttf") + face("Truncated", "../../Fonts/Truncated.ttf")
                + face("Unknown", "../../Fonts/Unknown.ttf") + face("Undeclared", "../../Fonts/Undeclared.ttf")
                + face("WrongType", "../../Fonts/WrongType.ttf") + face("Missing", "../../Fonts/Missing.ttf");
        put(entries, "OPS/Text/One.xhtml", xhtml("<link rel='stylesheet' href='../Styles/Nested/Fonts.css'/>", "", "<p>Font pipeline only</p>"));
        put(entries, "OPS/Styles/Nested/Fonts.css", sheet);
        entries.put("OPS/Fonts/Plain.TTF", ttf); entries.put("OPS/Fonts/Open.OTF", otf);
        entries.put("OPS/Fonts/Boundary.ttf", boundary); entries.put("OPS/Fonts/Oversized.ttf", overflow);
        entries.put("OPS/Fonts/BadRange.ttf", badRange); entries.put("OPS/Fonts/Truncated.ttf", Arrays.copyOf(ttf, 12));
        entries.put("OPS/Fonts/Unknown.ttf", new byte[32]); entries.put("OPS/Fonts/Undeclared.ttf", ttf);
        entries.put("OPS/Fonts/WrongType.ttf", ttf);
        String manifest = chapterItem() + item("css", "Styles/Nested/Fonts.css", "text/css")
                + item("plain", "Fonts/Plain.TTF", "application/font-sfnt") + item("open", "Fonts/Open.OTF", "font/otf")
                + item("boundary", "Fonts/Boundary.ttf", "font/ttf") + item("over", "Fonts/Oversized.ttf", "font/ttf")
                + item("range", "Fonts/BadRange.ttf", "font/ttf") + item("truncated", "Fonts/Truncated.ttf", "font/ttf")
                + item("unknown", "Fonts/Unknown.ttf", "font/ttf") + item("wrong", "Fonts/WrongType.ttf", "application/octet-stream")
                + item("missing", "Fonts/Missing.ttf", "font/ttf");
        try (IllustratedBook book = BookParser.openIllustrated(epub(entries, manifest, "a").toFile())) {
            String html = book.html(0, true, EMPTY), css = styles(dom(html));
            String token = token(fontFace(css, "Plain"), "font", "plain manifest SFNT emits opaque font URL");
            EpubFont font = book.font(token);
            check(font != null, "plain unencrypted manifest font is served");
            if (font != null) { equal("font/ttf", font.mime, "SFNT MIME"); bytes(ttf, font.bytes, "SFNT bytes preserved"); }
            String openToken = token(fontFace(css, "Open"), "font", "OTTO signature emits opaque font URL");
            EpubFont open = book.font(openToken);
            check(open != null && "font/otf".equals(open.mime) && Arrays.equals(otf, open.bytes), "OTTO signature pipeline preserves bytes and MIME");
            String limitToken = token(fontFace(css, "Boundary"), "font", "exactly 8 MiB font remains addressable");
            EpubFont limit = book.font(limitToken);
            check(limit != null && Arrays.equals(boundary, limit.bytes), "exactly 8 MiB font is not rejected by off-by-one limit");
            for (String family : Arrays.asList("Oversized", "Undeclared", "WrongType", "Missing"))
                check(!fontFace(css, family).contains("font/"), family + " font cannot obtain an opaque URL");
            for (String family : Arrays.asList("BadRange", "Truncated", "Unknown")) {
                Matcher emitted = Pattern.compile("font/([0-9]+)").matcher(fontFace(css, family));
                check(!emitted.find() || book.font(emitted.group(1)) == null, family + " font is refused by signature/bounds validation");
            }
            for (String invalid : Arrays.asList("OPS/Fonts/Plain.TTF", "Fonts/Undeclared.ttf", "font/" + token, "../Fonts/Plain.TTF", "https://example.invalid/f.ttf", "999999"))
                check(book.font(invalid) == null, "font API rejects unissued/path/URL input: " + invalid);
            check(book.font(null) == null, "null font token is unavailable");
            excludes(html, "Fonts/", "font archive directory is hidden from output");
            excludes(html, "Plain.TTF", "font archive basename is hidden from output");
            equal("", styles(dom(book.html(0, false, EMPTY))), "style off emits no author font faces");
        }
    }

    private static void closed() throws Exception {
        Map<String, byte[]> entries = single(xhtml("<style>" + face("Plain", "../Fonts/Plain.TTF") + "</style>", "", "<p>Close</p><img src='../Art/Inline.PNG'/>"));
        entries.put("OPS/Fonts/Plain.TTF", sfnt(false)); entries.put("OPS/Art/Inline.PNG", markedPng(55));
        IllustratedBook book = BookParser.openIllustrated(epub(entries, chapterItem()
                + item("font", "Fonts/Plain.TTF", "font/ttf") + item("image", "Art/Inline.PNG", "image/png"), "a").toFile());
        try {
            String html = book.html(0, true, EMPTY);
            String imageToken = token(html, "image", "close fixture issued an image token");
            String fontToken = token(styles(dom(html)), "font", "close fixture issued a font token");
            check(book.image(imageToken) != null && book.font(fontToken) != null, "close fixture resources are accessible while open");
            book.close();
            rejectsClosed(() -> book.html(0, true, EMPTY), "closed book rejects original-style HTML");
            rejectsClosed(() -> book.html(0, false, EMPTY), "closed book rejects plain HTML");
            rejectsClosed(() -> book.image(imageToken), "closed book rejects previously issued image token");
            rejectsClosed(() -> book.font(fontToken), "closed book rejects previously issued font token");
            rejectsClosed(() -> book.font("999999"), "closed book rejects even unknown font access");
            book.close();
            check(true, "close is idempotent");
        } finally { book.close(); }
    }

    private static Path epub(Map<String, byte[]> entries, String manifest, String... spine) throws IOException {
        StringBuilder order = new StringBuilder();
        for (String id : spine) order.append("<itemref idref='").append(id).append("'/>");
        put(entries, "mimetype", "application/epub+zip");
        put(entries, "META-INF/container.xml", "<?xml version='1.0'?><container xmlns='urn:oasis:names:tc:opendocument:xmlns:container' version='1.0'><rootfiles><rootfile full-path='OPS/book.opf' media-type='application/oebps-package+xml'/></rootfiles></container>");
        put(entries, "OPS/book.opf", "<?xml version='1.0'?><package xmlns='http://www.idpf.org/2007/opf' version='3.0' unique-identifier='id'><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:title>Original style fixture</dc:title><dc:identifier id='id'>urn:test:original-style</dc:identifier></metadata><manifest>" + manifest + "</manifest><spine>" + order + "</spine></package>");
        Path path = Files.createTempFile(temporary, "fixture-", ".epub");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry();
            }
        }
        return path;
    }

    private static String xhtml(String head, String bodyAttributes, String body) {
        return "<?xml version='1.0'?><html xmlns='http://www.w3.org/1999/xhtml'><head><title>Fixture</title>" + head + "</head><body " + bodyAttributes + ">" + body + "</body></html>";
    }
    private static Map<String, byte[]> single(String html) { Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>(); put(entries, "OPS/Text/One.xhtml", html); return entries; }
    private static String chapterItem() { return item("a", "Text/One.xhtml", "application/xhtml+xml"); }
    private static String item(String id, String path, String type) { return "<item id='" + id + "' href='" + path + "' media-type='" + type + "'/>"; }
    private static void put(Map<String, byte[]> entries, String path, String text) { entries.put(path, text.getBytes(StandardCharsets.UTF_8)); }
    private static byte[] markedPng(int marker) { byte[] bytes = Arrays.copyOf(PNG, PNG.length + 1); bytes[PNG.length] = (byte) marker; return bytes; }
    private static String face(String family, String path) { return "@font-face{font-family:" + family + ";src:url('" + path + "')}"; }
    private static byte[] sfnt(boolean otf) {
        return ByteBuffer.allocate(32).putInt(otf ? 0x4f54544f : 0x00010000).putShort((short) 1)
                .putShort((short) 16).putShort((short) 0).putShort((short) 0).putInt(0x74657374)
                .putInt(0x01020304).putInt(28).putInt(4).putInt(0x01020304).array();
    }
    private static Document dom(String fragment) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false); factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader("<main id='epub-content'>" + fragment + "</main>")));
    }
    private static List<Element> elements(Document document) { List<Element> list = new ArrayList<Element>(); NodeList nodes = document.getElementsByTagName("*"); for (int i = 0; i < nodes.getLength(); i++) list.add((Element) nodes.item(i)); return list; }
    private static Element byId(Document document, String id) {
        for (Element element : elements(document)) if (id.equals(element.getAttribute("id"))) return element;
        check(false, "missing output element id=" + id); return document.createElement("missing");
    }
    private static boolean hasClass(Element element, String cls) { return (" " + element.getAttribute("class") + " ").contains(" " + cls + " "); }
    private static String styles(Document document) { StringBuilder css = new StringBuilder(); NodeList nodes = document.getElementsByTagName("style"); for (int i = 0; i < nodes.getLength(); i++) css.append(nodes.item(i).getTextContent()); return css.toString(); }
    private static String rule(String css, String selector) { Matcher match = Pattern.compile(Pattern.quote(selector) + "\\s*\\{([^{}]*)\\}").matcher(css.replaceAll("\\s*>\\s*", ">")); return match.find() ? match.group(1) : ""; }
    private static String fontFace(String css, String family) { Matcher match = Pattern.compile("@font-face\\s*\\{([^{}]*)\\}").matcher(css); while (match.find()) if (Pattern.compile("font-family:\\s*" + Pattern.quote(family) + "\\s*;").matcher(match.group(1)).find()) return match.group(1); return ""; }
    private static List<String> cfi(Document document) { List<String> values = new ArrayList<String>(); for (Element element : elements(document)) if (element.hasAttribute("data-cfi")) values.add(element.getTagName() + ":" + element.getAttribute("data-cfi")); return values; }
    private static String bodyText(Document document) { StringBuilder text = new StringBuilder(); for (Element element : elements(document)) if (hasClass(element, "epub-body")) text.append(element.getTextContent()); return text.toString(); }
    private static String token(String text, String kind, String label) { Matcher match = Pattern.compile("(?:^|[^a-zA-Z0-9_/])" + kind + "/([0-9]+)(?![a-zA-Z0-9_/])").matcher(text); boolean found = match.find(); check(found, label + ": " + brief(text)); return found ? match.group(1) : "unissued"; }
    private static void check(boolean value, String label) { assertions++; if (!value) { failed++; System.err.println("FAIL [" + assertions + "] " + label); } }
    private static void equal(Object expected, Object actual, String label) { check(expected.equals(actual), label + " expected=" + brief(String.valueOf(expected)) + " actual=" + brief(String.valueOf(actual))); }
    private static void bytes(byte[] expected, byte[] actual, String label) { check(Arrays.equals(expected, actual), label + " expectedBytes=" + expected.length + " actualBytes=" + (actual == null ? "null" : actual.length)); }
    private static void contains(String text, String wanted, String label) { check(text.contains(wanted), label + " expected fragment=" + wanted + " actual=" + brief(text)); }
    private static void excludes(String text, String unwanted, String label) { check(!text.contains(unwanted), label + " forbidden=" + unwanted + " actual=" + brief(text)); }
    private static String brief(String text) { return text.length() <= 300 ? text : text.substring(0, 300) + "..."; }
    private static void rejectsClosed(Checked action, String label) throws Exception { try { action.run(); check(false, label + " (no IOException)"); } catch (IOException expected) { check(true, label); } }
    private static void run(String name, Checked action) { groups++; try { action.run(); System.out.println("EXECUTED " + name); } catch (Exception | AssertionError failure) { errors++; check(false, name + " threw " + failure); failure.printStackTrace(System.err); } }
    private interface Checked { void run() throws Exception; }

    private static final class NetworkSentry implements AutoCloseable {
        final AtomicInteger requests = new AtomicInteger();
        final ServerSocket server;
        final Thread thread;
        NetworkSentry() throws IOException {
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")); server.setSoTimeout(100);
            thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket socket = server.accept()) {
                        requests.incrementAndGet();
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    } catch (SocketTimeoutException idle) { /* Recheck close state. */ }
                    catch (IOException end) { if (!server.isClosed()) requests.incrementAndGet(); break; }
                }
            }, "epub-style-network-sentry");
            thread.setDaemon(true); thread.start();
        }
        String url() { return "http://127.0.0.1:" + server.getLocalPort() + "/"; }
        @Override public void close() throws Exception { server.close(); thread.join(1000); if (thread.isAlive()) throw new IOException("network sentry did not terminate"); }
    }
}
