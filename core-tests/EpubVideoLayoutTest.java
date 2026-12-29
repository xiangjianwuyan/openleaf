import org.openleaf.reader.core.EpubVideoLayout;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import java.lang.reflect.Method;

/** Pure-JVM policy tests: no Android, network or third-party assets. */
public final class EpubVideoLayoutTest {
    private static int passed, failed;
    private static void check(String name, boolean condition) {
        if (condition) passed++;
        else { failed++; System.out.println("FAIL " + name); }
    }
    private static void contains(String name, String text, String part) {
        check(name, text != null && text.contains(part));
    }
    public static void main(String[] args) {
        // Volume title: fenjuan + head detection, not a normal chapter.
        check("fenjuan body class", EpubVideoLayout.isVolumeTitleClass("fenjuan"));
        check("fenjuan among classes", EpubVideoLayout.isVolumeTitleClass("epub-body fenjuan extra"));
        check("case/whitespace tolerant", EpubVideoLayout.isVolumeTitleClass("  FENJUAN  "));
        check("normal chapter body rejected", !EpubVideoLayout.isVolumeTitleClass("chapter sec1"));
        check("null body class rejected", !EpubVideoLayout.isVolumeTitleClass(null));
        check("needsVolumeOverride positive", EpubVideoLayout.needsVolumeOverride("fenjuan", "head"));
        check("needsVolumeOverride head among classes", EpubVideoLayout.needsVolumeOverride("epub-body fenjuan", "a head b"));
        check("no false positive on normal chapter", !EpubVideoLayout.needsVolumeOverride("chapter", "head"));
        check("fenjuan without head rejected", !EpubVideoLayout.needsVolumeOverride("fenjuan", "title"));
        // Generated CSS must carry contain sizing, contain object fit and natural width.
        String volumeCss = EpubVideoLayout.volumeTitleCss();
        contains("volume background-size:contain", volumeCss, "background-size:contain");
        contains("volume width:auto", volumeCss, "width:auto");
        contains("volume bounded top margin", volumeCss, "margin:12% auto 0");
        String imageCss = EpubVideoLayout.imageFitCss();
        contains("image object-fit:contain", imageCss, "object-fit:contain");
        contains("image width:auto", imageCss, "height:auto");
        // Video card selector matching.
        check("video card selector", EpubVideoLayout.isVideoCard(".epub-video-card"));
        check("video card html", EpubVideoLayout.isVideoCard("<div class=\"epub-video-card\" data-epub-video=\"v1\">"));
        check("qualified selector", EpubVideoLayout.isVideoCard("div.epub-video-card[data-epub-video]"));
        check("ordinary image rejected as card", !EpubVideoLayout.isVideoCard("img[data-epub-preview]"));
        check("null selector rejected", !EpubVideoLayout.isVideoCard(null));
        // Token validation.
        check("valid token", EpubVideoLayout.isValidVideoToken("v12"));
        check("valid single digit token", EpubVideoLayout.isValidVideoToken("v0"));
        check("negative token rejected", !EpubVideoLayout.isValidVideoToken("v-1"));
        check("injection token rejected", !EpubVideoLayout.isValidVideoToken("v1;alert(1)"));
        check("bare numeric rejected as video token", !EpubVideoLayout.isValidVideoToken("12"));
        check("v prefix required", !EpubVideoLayout.isValidVideoToken("x12"));
        check("huge token rejected", !EpubVideoLayout.isValidVideoToken("v999999999999"));
        check("extract attribute token", "v3".equals(EpubVideoLayout.videoTokenFromDataAttr("\"v3\"")));
        check("extract selector token", "v7".equals(EpubVideoLayout.videoTokenFromDataAttr("v7")));
        check("reject bad attribute", EpubVideoLayout.videoTokenFromDataAttr("v1;alert(1)") == null);
        check("image action", "image:42".equals(EpubVideoLayout.imageAction("42")));
        check("video action", "video:v2".equals(EpubVideoLayout.videoAction("v2")));
        check("bad image action rejected", EpubVideoLayout.imageAction("42x").isEmpty());
        // Real-book regression: 多看 fenjuan volume page with a <style>-block background and
        // a direct <h2 class=head> child used to be rejected by the layout detector.
        Method isVolumeTitle;
        try {
            isVolumeTitle = Class.forName("org.openleaf.reader.EpubPageLayout")
                    .getDeclaredMethod("isVolumeTitle", Document.class);
            isVolumeTitle.setAccessible(true);
            Document doc = Jsoup.parse("<html><head></head><body><style>"
                    + ".fenjuan{background-image:url('image/1');background-size:auto 100%;}</style>"
                    + "<div class='epub-body fenjuan'>"
                    + "<h2 class='head'>第一卷</h2></div></body></html>");
            check("fenjuan style-block volume detected", (Boolean) isVolumeTitle.invoke(null, doc));
            Document ordinary = Jsoup.parse("<html><head></head><body>"
                    + "<div class='epub-body sec1'><div><h2 class='sectitle'>第一卷</h2></div></div>"
                    + "</body></html>");
            check("ordinary volume cover not misclassified", !(Boolean) isVolumeTitle.invoke(null, ordinary));
        } catch (ReflectiveOperationException e) {
            check("volume-title detector accessible", false);
        }
        System.out.println("EpubVideoLayoutTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
