import org.openleaf.reader.core.EpubStyles;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** Pure-JVM behavior and adversarial tests; no Android, network or third-party assets. */
public final class EpubStylesTest {
    private static int passed;
    private static final List<String> requests = new ArrayList<String>();
    private static final EpubStyles.Resources RESOURCES = new EpubStyles.Resources() {
        public String resolve(String reference, boolean font) {
            requests.add((font ? "font:" : "image:") + reference);
            if (font && reference.equals("../Fonts/BookSerif.TTF")) return "font/42";
            if (!font && reference.equals("../Images/Paper.PNG")) return "image/17";
            if (!font && reference.equals("../Images/Corner A.PNG")) return "image/18";
            return null;
        }
    };
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }
    private static void contains(String actual, String expected) {
        check(actual.contains(expected), "Missing [" + expected + "] in [" + actual + "]");
    }
    private static void excludes(String actual, String expected) {
        check(!actual.contains(expected), "Unexpected [" + expected + "] in [" + actual + "]");
    }
    private static String repeat(String s, int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) out.append(s);
        return out.toString();
    }
    public static void main(String[] args) throws Exception {
        originalBookLayout();
        decorativeBorderImages();
        scopedSelectors();
        collapsedRootSelectors();
        fontsAndResources();
        mediaAndUnknownBlocks();
        rejectedSyntax();
        recoveryAndNulls();
        backgroundAndPrivateIndent();
        optionalCjkFallback();
        duokanFontAliases();
        fallbackIsolation();
        fallbackSafety();
        bounds();
        System.out.println("PASS EpubStylesTest (" + passed + " checks)");
    }
    private static void originalBookLayout() {
        String css = EpubStyles.stylesheet("body{background-color:#f4ecd8;color:rgb(63,42,25)}"
                + ".page.frame{position:relative;border:1px solid #987451;border-radius:2px 3px / 4px 5px;padding:1.5em 4%;margin:-2px auto}"
                + ".page.frame img.corner{position:absolute;top:-4px;right:2%;width:33vw;height:auto;max-width:100%;z-index:8;opacity:.8}"
                + ".page::before{content:\"\";background:url('../Images/Paper.PNG') center top / cover no-repeat;position:absolute;left:0;top:0;width:100%;height:100%}", RESOURCES);
        contains(css, "#epub-content .epub-body{");
        contains(css, "background-color:#f4ecd8;");
        contains(css, "border:1px solid #987451;");
        contains(css, "border-radius:2px 3px / 4px 5px;");
        contains(css, "margin:-2px auto;");
        contains(css, "#epub-content .page.frame img.corner{");
        contains(css, "position:absolute;");
        contains(css, "width:33vw;height:auto;max-width:100%;z-index:8;opacity:.8;");
        contains(css, "content:\"\";");
        contains(css, "url(\"image/17\") center top / cover no-repeat");
        String values = EpubStyles.declarations("border-top:thin dotted brown;border-left-color:rgba(80,50,20,.7);border-color:red #abc hsl(30,40%,50%) transparent;"
                + "background-repeat:no-repeat;background-position:100% 0;background-size:80% auto;"
                + "font-family:'书宋体','BookSerif.TTF',serif;font-weight:700;font-style:italic;font-size:12pt;line-height:1.6;"
                + "display:flex;flex-direction:column;text-align:justify;text-indent:2em;vertical-align:middle;float:right;clear:both;break-inside:avoid;"
                + "box-shadow:1px 2px 3px rgba(1,2,3,.4);color:rebeccapurple", RESOURCES);
        contains(values, "border-top:thin dotted brown;");
        contains(values, "border-left-color:rgba(80,50,20,.7);");
        contains(values, "hsl(30,40%,50%)");
        contains(values, "background-size:80% auto;");
        contains(values, "font-family:'书宋体','BookSerif.TTF',serif;");
        contains(values, "font-size:12pt;line-height:1.6;");
        contains(values, "break-inside:avoid;");
        contains(values, "box-shadow:1px 2px 3px rgba(1,2,3,.4);");
        contains(values, "color:rebeccapurple;");
    }
    private static void decorativeBorderImages() {
        // The chapter title page in the sample uses a 180px transparent image border.
        String rule = ".sec{border:180px solid transparent;border-image:url('../Images/Paper.PNG') 306 306 stretch;}";
        String css = EpubStyles.stylesheet(rule, RESOURCES);
        contains(css, "border:180px solid transparent;");
        contains(css, "border-image:url(\"image/17\") 306 306 stretch;");
        contains(EpubStyles.stylesheetForMedia(rule, RESOURCES, "screen"), "border-image:url(\"image/17\") 306 306 stretch;");
        String[] valid = {
                "url('../Images/Corner A.PNG') 20% fill / 1 2px auto 4% / 0 2px round space",
                "url('../Images/Paper.PNG')", "none", "20 30 40 50", "fill 25%",
                "stretch repeat", "20 / 2", "20 // 2", "20 / 2 / 3", "20 repeat url('../Images/Paper.PNG')"
        };
        for (String value : valid) check(!EpubStyles.declarations("border-image:" + value, RESOURCES).isEmpty(), "Valid border image: " + value);
        String values = EpubStyles.declarations("border-image-source:url('../Images/Corner A.PNG');border-image-slice:306 306 fill;"
                + "border-image-width:auto 2 4px 5%;border-image-outset:0 2px;border-image-repeat:round space", RESOURCES);
        contains(values, "border-image-source:url(\"image/18\");");
        contains(values, "border-image-slice:306 306 fill;");
        contains(values, "border-image-width:auto 2 4px 5%;");
        contains(values, "border-image-outset:0 2px;");
        contains(values, "border-image-repeat:round space;");
        String[] invalid = {
                "url(https://evil.invalid/frame.png) 30", "url(data:image/png,abc) 30", "url(javascript:alert) 30",
                "url(/Images/Paper.PNG) 30", "url('../Images/Paper.PNG?x') 30", "url('../Images/Paper.PNG#x') 30",
                "url('../Images/Missing.PNG') 30", "url('../Fonts/BookSerif.TTF') 30", "linear-gradient(red,blue) 30",
                "url('../Images/Paper.PNG') url('../Images/Paper.PNG') 30", "-1", "30px", "fill", "30 fill fill",
                "1 2 3 4 5", "30 /", "30 / /", "30 / 1 / 1 / 1", "30 / -1", "30 / 1 / 1%",
                "30 repeat repeat round", "calc(1 + 2)", "var(--frame)", "30,40", "inherit", "10001"
        };
        for (String value : invalid) check(EpubStyles.declarations("border-image:" + value, RESOURCES).isEmpty(), "Rejected border image: " + value);
        String[] badLonghands = {"source:url(https://evil.invalid/frame.png)", "source:url('../Images/Missing.PNG')",
                "source:url('../Fonts/BookSerif.TTF')", "source:linear-gradient(red,blue)", "slice:-1", "slice:fill", "slice:1px",
                "width:-1", "width:1 2 3 4 5", "width:expression(x)", "outset:20%", "outset:auto", "repeat:stretch repeat round"};
        for (String suffix : badLonghands) check(EpubStyles.declarations("border-image-" + suffix, RESOURCES).isEmpty(), "Rejected border longhand: " + suffix);
        check(EpubStyles.declarations("border-image:url('../Images/Paper.PNG') 30", null).isEmpty(), "Border image needs resolver");
        EpubStyles.Resources unsafe = (reference, font) -> "https://evil.invalid/frame.png";
        check(EpubStyles.declarations("border-image:url('../Images/Paper.PNG') 30", unsafe).isEmpty(), "Border image resolver cannot escape image tokens");
        contains(EpubStyles.declarations("background:url('../Images/Paper.PNG') no-repeat center bottom;background-size:auto 230px;padding:0 0 300px 0", RESOURCES),
                "background:url(\"image/17\") no-repeat center bottom;background-size:auto 230px;padding:0 0 300px 0;");
    }

    private static void scopedSelectors() {
        String css = EpubStyles.stylesheet("html,body.foo>.frame,p.a.b #id+span~em:first-child{color:brown}"
                + "p:nth-child(2n + 1):not(.hidden)::after{content:'章'}"
                + "div:last-child img:first-of-type{width:50%}", null);
        contains(css, "#epub-content .epub-body,#epub-content .epub-body.foo>.frame,#epub-content p.a.b #id+span~em:first-child{");
        contains(css, "#epub-content p:nth-child(2n+1):not(.hidden)::after{");
        contains(css, "#epub-content div:last-child img:first-of-type{");
        String[] invalid = {"[href]", "a[href='x']", "body:has(+ #outside)", ":not(.a,#outside)", ":is(body,p)", "svg|a", "@bad", "p >", "p+~a", "p:not(:not(.a))", "p:visited", "p:nth-child(url(x))", "p,", ",p"};
        for (String selector : invalid) check(EpubStyles.stylesheet(selector + "{color:red}", null).isEmpty(), "Unsafe selector: " + selector);
        excludes(css, "<");
        excludes(css, "</style");
    }
    private static void collapsedRootSelectors() {
        String[][] cases = {
            {"html body", ".epub-body"},
            {"HTML BODY", ".epub-body"},
            {"html>body", ".epub-body"},
            {"html > body.foo>.frame", ".epub-body.foo>.frame"},
            {"html\t>\nbody#chapter .frame.a", ".epub-body#chapter .frame.a"},
            {"html body .frame", ".epub-body .frame"},
            {"html body:not(.hidden)::before", ".epub-body:not(.hidden)::before"},
            {"html/* gap */body", ".epub-body"},
            {"html/* gap */>/* gap */body.foo", ".epub-body.foo"},
            {"html.foo body.bar", ".epub-body.foo .epub-body.bar"},
            {"html#document > body", ".epub-body#document>.epub-body"},
            {"html:first-child body", ".epub-body:first-child .epub-body"},
            {"html + body", ".epub-body+.epub-body"},
            {"html ~ body", ".epub-body~.epub-body"},
            {"main html body", "main .epub-body .epub-body"},
            {".epub-body .epub-body", ".epub-body .epub-body"},
            {"htmlx body", "htmlx .epub-body"},
            {"html bodyguard", ".epub-body bodyguard"}
        };
        for (String[] item : cases) {
            String actual = EpubStyles.stylesheet(item[0] + "{color:#ABC}", null);
            String expected = "#epub-content " + item[1] + "{color:#ABC;}";
            check(expected.equals(actual), "Root selector [" + item[0] + "] expected [" + expected + "] but got [" + actual + "]");
        }
        check(EpubStyles.stylesheet("html >> body{color:red}", null).isEmpty(), "Root folding rejects duplicate combinators");
        check(EpubStyles.stylesheet("html > body[href]{color:red}", null).isEmpty(), "Root folding keeps attribute selectors rejected");
    }
    private static void fontsAndResources() {
        requests.clear();
        String css = EpubStyles.stylesheet("@font-face{font-family:'书宋体';src:url('../Fonts/BookSerif.TTF') format('truetype');font-weight:400;font-style:normal;font-display:swap}"
                + "p{font-family:'书宋体';background-image:URL('../Images/Paper.PNG')}"
                + "img{background-image:url(\"../Images/Corner A.PNG\")}", RESOURCES);
        contains(css, "@font-face{font-family:'书宋体';src:url(\"font/42\") format('truetype');");
        contains(css, "font-display:swap;");
        contains(css, "background-image:url(\"image/17\");");
        contains(css, "background-image:url(\"image/18\");");
        check(requests.contains("font:../Fonts/BookSerif.TTF"), "Font reference case preserved");
        check(requests.contains("image:../Images/Paper.PNG"), "Image reference case preserved");
        check(requests.contains("image:../Images/Corner A.PNG"), "Spaces preserved in quoted URI");
        String[] external = {"https://example.com/a.png", "http://a", "//example.com/a", "data:image/png;base64,AAAA", "javascript:alert(1)", "file:///x", "content://x", "/image/2", "#id"};
        for (String uri : external) {
            String output = EpubStyles.declarations("background-image:url('" + uri + "');color:brown", RESOURCES);
            excludes(output, "url("); contains(output, "color:brown;");
        }
        String[] invalidTokens = {"https://example.com/1", "image/1?x", "image/1#x", "image/123456789", "image/-1", "image/1\"", "font/1", "image/1/../../a", "image/1; color:red", "image/١"};
        for (final String token : invalidTokens) {
            EpubStyles.Resources malicious = new EpubStyles.Resources() { public String resolve(String r, boolean f) { return token; } };
            check(EpubStyles.declarations("background:url(A.PNG)", malicious).isEmpty(), "Bad callback token rejected: " + token);
        }
        String[] invalidSources = {"local('Arial')", "url('../Fonts/missing.TTF')", "url('https://example.com/F.ttf')", "url('../Fonts/BookSerif.TTF') local('Arial')"};
        for (String src : invalidSources) check(EpubStyles.stylesheet("@font-face{font-family:Book;src:" + src + "}", RESOURCES).isEmpty(), "Invalid font source rejected");
        EpubStyles.Resources unavailable = new EpubStyles.Resources() { public String resolve(String r, boolean f) { throw new IllegalArgumentException("missing"); } };
        check(EpubStyles.declarations("background:url(x)", unavailable).isEmpty(), "Resource callback failure rejects declaration");
        contains(EpubStyles.declarations("background:url('../Images/Paper.PNG');border:1px solid brown", null), "border:1px solid brown;");
        check(EpubStyles.stylesheet("@font-face{font-family:Book;src:url('../Fonts/BookSerif.TTF')}", null).isEmpty(), "Missing resolver drops font face");
    }
    private static void mediaAndUnknownBlocks() {
        String css = EpubStyles.stylesheet("@import url('https://evil/x');"
                + "@unknown screen{p{color:red}@media screen{#outside{color:red}}}"
                + "@keyframes move{from{left:0}to{left:100%}}"
                + "@media screen and (min-width:400px) and (max-width:80em){body>.frame{border:1px solid brown}@supports(display:grid){#outside{color:red}}}"
                + "@media print{p{color:red}}@media (max-width:600px){p{font-size:1em}}"
                + "p{color:green}", RESOURCES);
        excludes(css, "@import"); excludes(css, "@unknown"); excludes(css, "@supports"); excludes(css, "@keyframes"); excludes(css, "#outside");
        contains(css, "@media print{#epub-content p{color:red;}}");
        excludes(css.replace("@media print{#epub-content p{color:red;}}", ""), "color:red");
        contains(css, "@media screen and (min-width:400px) and (max-width:80em){#epub-content .epub-body>.frame{");
        contains(css, "@media (max-width:600px){#epub-content p{");
        contains(css, "#epub-content p{color:green;}");
        String[] invalid = {"speech", "screen and (prefers-color-scheme:dark)", "screen and (min-width:expression(x))", "screen and (max-width:99999999px)", "screen or all", "screen,speech", "screen and (min-width:0px)garbage"};
        for (String media : invalid) check(EpubStyles.stylesheet("@media " + media + "{p{color:red}}", null).isEmpty(), "Unsupported media rejected: " + media);
        check(EpubStyles.stylesheet("@unknown{p{color:red}", null).isEmpty(), "Unclosed unknown block cannot leak");
        check(EpubStyles.stylesheet("@media screen{@unknown{p{color:red}}}", null).isEmpty(), "Nested unknown blocks cannot leak");
    }
    private static void rejectedSyntax() {
        String[] attacks = {
            "color:expression(alert(1))", "color:blue blueviolet", "position:static relative", "display:block inline", "background:linear-gradient(red,blue)", "-moz-binding:url(x)", "behavior:url(x)",
            "color:var(--x)", "width:calc(100% - 2px)", "position:fixed", "position:sticky", "z-index:99999999", "width:999999999px", "opacity:4",
            "content:'</style><script>alert(1)</script>'", "font-family:'</STYLE>'", "background:url('x</style>')", "color:red!important!important", "--arbitrary:red",
            "src:url('../Fonts/BookSerif.TTF')", "font-display:swap", "font-family:foo;bad-property:url(x)", "color:rgb(1;2;3)", "color:rgba(1,2,3,1;)",
            "font-family:'x; color:red'", "content:attr(title)", "background-image:local('foo')"
        };
        for (String attack : attacks) {
            String css = EpubStyles.declarations(attack, RESOURCES);
            if (attack.startsWith("font-family:foo;")) check(css.equals("font-family:foo;"), "Unsupported declaration must drop independently");
            else check(css.isEmpty(), "Attack/unsupported syntax must drop: " + attack + " => " + css);
        }
        String[] ambiguities = {"color:r\\65 d", "color:red\u0000", "color:red\u000b", "color:red\u007f", "color:red\u0085"};
        for (String input : ambiguities) check(EpubStyles.declarations(input, null).isEmpty(), "Escape/control ambiguity rejected");
        String output = EpubStyles.stylesheet("p{color:red;content:'</style>';background:javascript(alert(1));width:40%}", RESOURCES);
        excludes(output, "<"); excludes(output, ">"); excludes(output, "script"); contains(output, "width:40%;");
        contains(EpubStyles.declarations("color:brown ! IMPORTANT;border:1px solid tan!important", null), "color:brown;border:1px solid tan;");
    }
    private static void recoveryAndNulls() {
        check(EpubStyles.stylesheet(null, null).isEmpty(), "Null stylesheet");
        check(EpubStyles.declarations(null, null).isEmpty(), "Null declarations");
        check(EpubStyles.stylesheet("", null).isEmpty(), "Empty stylesheet");
        String output = EpubStyles.declarations("color:rgba(40,30,20,.5);font-family:'bad;family';/* fake ; } */ border:1px solid brown;"
                + "color:rgba(1;2;3;.5);padding:2px;invalid:value;line-height:1.7", null);
        contains(output, "color:rgba(40,30,20,.5);");
        contains(output, "border:1px solid brown;");
        contains(output, "padding:2px;line-height:1.7;");
        excludes(output, "bad;family"); excludes(output, "1;2;3");
        check(EpubStyles.declarations("color:r/**/ed", null).isEmpty(), "Comment cannot splice tokens");
        check(EpubStyles.declarations("color:red;/* unfinished", null).isEmpty(), "Unclosed comment rejects input");
        check(EpubStyles.declarations("font-family:'unfinished", null).isEmpty(), "Unclosed quote rejects input");
        String comments = EpubStyles.stylesheet("/* {p{color:red}} */p/**/.one{background-color:rgb(1,2,3); /* ; */ color:tan}", null);
        contains(comments, "#epub-content p .one{");
        contains(comments, "background-color:rgb(1,2,3);color:tan;");
        check(EpubStyles.declarations("font-family:'/* literal */'", null).isEmpty(), "Unsupported family punctuation discarded");
    }
    private static void backgroundAndPrivateIndent() {
        String css = EpubStyles.declarations("background-attachment:fixed;duokan-text-indent:2em!important", null);
        check("background-attachment:fixed;text-indent:2em;".equals(css), "Fixed background and private indent normalize: " + css);
        check("text-indent:-2em;text-indent:10%;text-indent:0;".equals(EpubStyles.declarations(
                "DUOKAN-TEXT-INDENT:-2EM;duokan-text-indent:10%;duokan-text-indent:0", null)), "Private indent uses standard length grammar");
        check("text-indent:2em;text-indent:3em;".equals(EpubStyles.declarations(
                "text-indent:2em;duokan-text-indent:3em", null)), "Alias retains source declaration order");
        check("text-indent:3em;text-indent:2em;".equals(EpubStyles.declarations(
                "duokan-text-indent:3em;text-indent:2em", null)), "Standard indent retains later precedence");
        check("background-attachment:scroll;".equals(EpubStyles.declarations("background-attachment:scroll", null)), "Scrolling attachment remains supported");
        contains(EpubStyles.stylesheet("p{background-attachment:fixed;duokan-text-indent:2em}", null), "background-attachment:fixed;text-indent:2em;");
        String[] invalid = {"background-attachment:fixed fixed", "background-attachment:local", "position:fixed",
                "duokan-text-indent:auto", "duokan-text-indent:expression(x)", "duokan-text-indent:calc(2em)",
                "duokan-text-indent:99999999px", "duokan-text-indent:2em!important!important", "-duokan-text-indent:2em"};
        for (String attack : invalid) check(EpubStyles.declarations(attack, null).isEmpty(), "Private indent/attachment rejects: " + attack);
    }
    private static void optionalCjkFallback() {
        String[][] changed = {
            {"宋体,sans-serif", "宋体,serif"},
            {"'仿宋_GB2312',sans-serif", "'仿宋_GB2312',serif"},
            {"Times New Roman,宋体,sans-serif", "Times New Roman,宋体,serif"},
            {"'Book Serif, Edition',\"华文中宋\", Sans-Serif", "'Book Serif, Edition',\"华文中宋\", serif"},
            {"SimSun,sans-serif", "SimSun,serif"},
            {"FangSong,sans-serif", "FangSong,serif"},
            {"STSong,sans-serif", "STSong,serif"},
            {"'Noto Serif CJK SC',sans-serif", "'Noto Serif CJK SC',serif"},
            {"'Source Han Serif SC',sans-serif", "'Source Han Serif SC',serif"}
        };
        for (String[] pair : changed) {
            String input = "font-family:" + pair[0] + ";color:brown";
            String original = "font-family:" + pair[0] + ";color:brown;";
            String expected = "font-family:" + pair[1] + ";color:brown;";
            check(original.equals(EpubStyles.declarations(input, null)), "Legacy family output: " + input);
            check(original.equals(EpubStyles.declarations(input, null, false)), "Disabled output matches legacy byte for byte: " + input);
            check(expected.equals(EpubStyles.declarations(input, null, true)), "Enabled CJK fallback: " + input);
        }
        String[] unchanged = {
            "宋体,黑体,sans-serif", "宋体,Microsoft YaHei,sans-serif", "宋体,'Microsoft YaHei',sans-serif",
            "宋体,Microsoft Ya Hei,sans-serif", "宋体,Noto Sans CJK SC,sans-serif", "宋体,'Noto Sans CJK SC',sans-serif",
            "宋体,Source Han Sans SC,sans-serif", "宋体,思源黑体,sans-serif", "宋体,SimHei,sans-serif",
            "宋体,'sans-serif'", "宋体,\"sans-serif\"", "宋体,sans-serif,monospace", "sans-serif,宋体",
            "Times New Roman,sans-serif", "'Book Song',sans-serif", "宋体,serif", "宋体", "sans-serif"
        };
        for (String families : unchanged) {
            String input = "font-family:" + families;
            check(EpubStyles.declarations(input, null).equals(EpubStyles.declarations(input, null, true)), "Family intent preserved: " + families);
        }
        String input = "@media screen{p{font-family:'仿宋',sans-serif}}";
        String expected = "@media screen{#epub-content p{font-family:'仿宋',serif;}}";
        check(expected.equals(EpubStyles.stylesheet(input, null, true)), "Option flows through nested sheet rules");
        check(EpubStyles.stylesheet(input, null).equals(EpubStyles.stylesheet(input, null, false)), "Disabled stylesheet matches legacy");
        check(("@media print{" + expected + "}").equals(EpubStyles.stylesheetForMedia(input, null, "print", true)), "Option flows through media wrapper");
        check(EpubStyles.stylesheetForMedia(input, null, "print").equals(EpubStyles.stylesheetForMedia(input, null, "print", false)), "Disabled media wrapper matches legacy");
        check(expected.equals(EpubStyles.stylesheetForMedia(input, null, null, true)), "Option flows through absent media");
        check(expected.equals(EpubStyles.stylesheetForMedia(input, null, " ", true)), "Option flows through blank media");
        check(EpubStyles.stylesheetForMedia(input, null, "speech", true).isEmpty(), "Enabled option retains media filtering");
        EpubStyles.Resources font = new EpubStyles.Resources() { public String resolve(String reference, boolean isFont) { return isFont ? "font/42" : null; } };
        String face = "@font-face{font-family:宋体,sans-serif;src:url(Book.ttf)}p{font-family:宋体,sans-serif}";
        String faceOutput = EpubStyles.stylesheet(face, font, true);
        contains(faceOutput, "@font-face{font-family:宋体,sans-serif;src:url(\"font/42\");}");
        contains(faceOutput, "#epub-content p{font-family:宋体,serif;}");
    }
    private static void duokanFontAliases() {
        String[] serifAliases = {"dk-fangsong", "dk-songti", "dk-kaiti", "songti", "llgt", "明朝"};
        for (String alias : serifAliases) {
            String upper = alias.toUpperCase(java.util.Locale.ROOT);
            String[] variants = {alias, upper, "'" + alias + "'", "\"" + upper + "\""};
            for (String variant : variants) {
                String input = "font-family:" + variant + ",sans-serif";
                String original = input + ";";
                String expected = "font-family:" + variant + ",serif;";
                check(original.equals(EpubStyles.declarations(input, null)), "Legacy alias output: " + variant);
                check(original.equals(EpubStyles.declarations(input, null, false)), "Disabled alias output: " + variant);
                check(expected.equals(EpubStyles.declarations(input, null, true)), "Enabled serif alias: " + variant);
            }
        }
        String[] sansAliases = {"dk-heiti", "dk-xiheiti", "xihei", "microsoftyahei"};
        for (String alias : sansAliases) {
            String upper = alias.toUpperCase(java.util.Locale.ROOT);
            String[] variants = {alias, upper, "'" + alias + "'", "\"" + upper + "\""};
            for (String variant : variants) {
                String input = "font-family:'宋体'," + variant + ",sans-serif";
                String original = input + ";";
                check(original.equals(EpubStyles.declarations(input, null, true)), "Sans alias preserves author intent: " + variant);
            }
        }
        check("font-family:'Dk-FaNgSoNg',serif;".equals(EpubStyles.declarations(
                "font-family:'Dk-FaNgSoNg',sans-serif", null, true)), "Mixed-case serif alias");
        check("font-family:宋体,'Dk-HeItI',sans-serif;".equals(EpubStyles.declarations(
                "font-family:宋体,'Dk-HeItI',sans-serif", null, true)), "Mixed-case sans alias");
        String[] unrelated = {"Book Song", "NewSong Festival", "DK-FANGSONG-Decorative", "DK-SONGTIExtra", "LLGTBook"};
        for (String family : unrelated) {
            String input = "font-family:'" + family + "',sans-serif";
            check((input + ";").equals(EpubStyles.declarations(input, null, true)), "Alias matching uses whole names: " + family);
        }
        check("font-family:宋体,DK-HEITI-Decorative,serif;".equals(EpubStyles.declarations(
                "font-family:宋体,DK-HEITI-Decorative,sans-serif", null, true)), "Sans alias matching uses whole names");
        check("#epub-content p{font-family:DK-FANGSONG,serif;}".equals(EpubStyles.stylesheet(
                "p{font-family:DK-FANGSONG,sans-serif}", null, true)), "Serif alias flows through stylesheet");
        check("@media screen{#epub-content p{font-family:宋体,'DK-HEITI',sans-serif;}}".equals(EpubStyles.stylesheetForMedia(
                "p{font-family:宋体,'DK-HEITI',sans-serif}", null, "screen", true)), "Sans alias flows through media stylesheet");
    }
    private static void fallbackIsolation() throws Exception {
        final String input = "font-family:'宋体',sans-serif";
        final String disabled = "font-family:'宋体',sans-serif;";
        final String enabled = "font-family:'宋体',serif;";
        for (int i = 0; i < 30; i++) {
            check(enabled.equals(EpubStyles.declarations(input, null, true)), "Alternating enabled call");
            check(disabled.equals(EpubStyles.declarations(input, null, false)), "Alternating disabled call");
            check(disabled.equals(EpubStyles.declarations(input, null)), "Alternating legacy call");
        }
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
        Thread[] threads = new Thread[6];
        for (int t = 0; t < threads.length; t++) {
            final boolean option = (t & 1) == 0;
            threads[t] = new Thread(new Runnable() { public void run() {
                try {
                    start.await();
                    for (int i = 0; i < 250; i++) {
                        String expected = option ? enabled : disabled;
                        if (!expected.equals(EpubStyles.declarations(input, null, option))) throw new AssertionError("Concurrent declarations option leaked");
                        String sheet = "#epub-content p{" + expected + "}";
                        if (!sheet.equals(EpubStyles.stylesheet("p{" + input + "}", null, option))) throw new AssertionError("Concurrent stylesheet option leaked");
                        if (!("@media screen{" + sheet + "}").equals(EpubStyles.stylesheetForMedia("p{" + input + "}", null, "screen", option))) throw new AssertionError("Concurrent media option leaked");
                        if (!disabled.equals(EpubStyles.declarations(input, null))) throw new AssertionError("Concurrent legacy call changed");
                    }
                } catch (Throwable error) { failure.compareAndSet(null, error); }
            } }, "cjk-css-" + t);
            threads[t].setDaemon(true);
            threads[t].start();
        }
        start.countDown();
        for (Thread thread : threads) { thread.join(10000); check(!thread.isAlive(), "Concurrent CSS worker completed"); }
        check(failure.get() == null, "Concurrent options remain isolated: " + failure.get());
        EpubStyles.Resources nested = new EpubStyles.Resources() { public String resolve(String reference, boolean font) {
            if (!disabled.equals(EpubStyles.declarations(input, null, false))) throw new AssertionError("Reentrant disabled option changed");
            return "image/17";
        } };
        check((enabled + "background-image:url(\"image/17\");").equals(EpubStyles.declarations(input + ";background-image:url(Paper.png)", nested, true)), "Reentrant calls retain outer option");
    }
    private static void fallbackSafety() {
        String[] attacks = {"font-family:宋体,sans-serif!important!important", "font-family:'宋体; color:red',sans-serif",
                "font-family:宋体,'</style><script>',sans-serif", "font-family:宋体,url(x),sans-serif",
                "font-family:宋体,,sans-serif", "duokan-text-indent:expression(alert(1))", "background-attachment:fixed!important!important"};
        for (boolean enabled : new boolean[] {false, true}) {
            for (String attack : attacks) check(EpubStyles.declarations(attack, null, enabled).isEmpty(), "Option retains injection rejection: " + attack);
            String css = EpubStyles.stylesheet("p{font-family:宋体,sans-serif!important;color:expression(x);duokan-text-indent:2em!important}#bad[href]{color:red}", null, enabled);
            check(("#epub-content p{font-family:宋体," + (enabled ? "serif" : "sans-serif") + ";text-indent:2em;}").equals(css), "Option retains selector/value filtering and important stripping");
            check(EpubStyles.stylesheet(null, null, enabled).isEmpty(), "Null stylesheet with option");
            check(EpubStyles.declarations(null, null, enabled).isEmpty(), "Null declarations with option");
        }
    }
    private static void bounds() {
        check(EpubStyles.stylesheet(repeat(" ", 512 * 1024 + 1), null).isEmpty(), "Stylesheet input bound");
        check(EpubStyles.declarations(repeat(" ", 16 * 1024 + 1), null).isEmpty(), "Declaration input bound");
        String decl = EpubStyles.declarations(repeat("color:brown;", 1300), null);
        check(decl.length() <= 4096 && decl.endsWith(";"), "Bounded declarations output, no partial declaration");
        String css = EpubStyles.stylesheet(repeat("p{color:brown}", 2500), null);
        check(css.split("#epub-content", -1).length - 1 == 2000, "At most 2000 rules");
        check(css.length() <= 1024 * 1024 && css.endsWith("}"), "Bounded stylesheet output, no partial rule");
        String expanded = EpubStyles.stylesheet(repeat(repeat("span,", 31) + "span{color:brown}", 2000), null);
        check(expanded.length() <= 1024 * 1024 && expanded.endsWith("}"), "Selector-prefix expansion obeys total output bound");
        check(expanded.length() > 1000000, "Output-bound case actually approaches one MiB");
        String nestedExpanded = EpubStyles.stylesheet("@media screen{" + repeat(repeat("span,", 31) + "span{color:brown}", 2000) + "}", null);
        check(nestedExpanded.length() <= 1024 * 1024 && nestedExpanded.endsWith("}}"), "Media wrapper included in total output bound");
        String hugeSelector = "." + repeat("x", 3000);
        check(EpubStyles.stylesheet(hugeSelector + "{color:red}", null).isEmpty(), "Bounded selector");
        String nesting = repeat("@media screen{", 40) + "p{color:red}" + repeat("}", 40);
        check(EpubStyles.stylesheet(nesting, null).isEmpty(), "Deep nesting bounded");
        String functions = "color:" + repeat("rgb(", 40) + "0" + repeat(")", 40);
        check(EpubStyles.declarations(functions, null).isEmpty(), "Function depth bounded");
        String nearLimit = repeat("p{color:brown;", 1000);
        check(EpubStyles.stylesheet(nearLimit, null).isEmpty(), "Malformed repeated opening blocks bounded");
    }
}
