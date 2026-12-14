import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** EPUB 视频回归：兼容 <video><source src> 结构（多看/标准 EPUB 常见写法）。 */
public final class EpubVideoSourceTest {
    private static int passed, failed;
    private static void check(String name, boolean condition) {
        if (condition) passed++;
        else { failed++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) throws Exception {
        File zip = File.createTempFile("openleaf-epub-video-", ".epub");
        try {
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                put(out, "mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII));
                put(out, "META-INF/container.xml", ("<?xml version=\"1.0\"?>"
                        + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                        + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                        + "</rootfiles></container>").getBytes(StandardCharsets.UTF_8));
                put(out, "OEBPS/content.opf", ("<?xml version=\"1.0\"?>"
                        + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">"
                        + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                        + "<dc:title>Video Source Test</dc:title><dc:identifier id=\"id\">vst-1</dc:identifier>"
                        + "</metadata><manifest>"
                        + "<item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                        + "<item id=\"v1\" href=\"v/clip.mp4\" media-type=\"video/mp4\"/>"
                        + "</manifest><spine><itemref idref=\"c1\"/></spine></package>").getBytes(StandardCharsets.UTF_8));
                put(out, "OEBPS/c1.xhtml", ("<?xml version=\"1.0\"?>"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>"
                        + "<div class=\"videoplay\"><video controls=\"controls\" poster=\"p.jpg\">"
                        + "<source src=\"v/clip.mp4\" type=\"video/mp4\"/>"
                        + "<span>fallback</span></video></div>"
                        + "</body></html>").getBytes(StandardCharsets.UTF_8));
                // Minimal MP4 signature accepted by videoMime(); content is never decoded here.
                put(out, "OEBPS/v/clip.mp4", new byte[]{0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'});
            }
            org.openleaf.reader.core.BookParser.IllustratedBook book =
                    org.openleaf.reader.core.BookParser.openIllustratedForReading(zip);
            try {
                String html = book.html(0);
                check("nested source emits video card", html.contains("epub-video-card"));
                check("card carries video token", html.contains("data-epub-video=\"v0\""));
                check("fallback text dropped", !html.contains("fallback"));
                check("no unavailable marker", !html.contains("视频资源不可用"));
                check("video entry readable", book.video("v0") != null);
            } finally {
                book.close();
            }
        } finally {
            if (zip.exists() && !zip.delete()) zip.deleteOnExit();
        }
        System.out.println("EpubVideoSourceTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void put(ZipOutputStream out, String name, byte[] bytes) throws Exception {
        out.putNextEntry(new ZipEntry(name));
        out.write(bytes);
        out.closeEntry();
    }
}
