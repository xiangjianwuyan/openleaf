/**
 * 文件名：EpubComicTest.java
 * 所属模块：reader.core / 漫画 EPUB 回归
 * 文件职责：以真实 ZIP 验证书脊、章表、重复用图、封面、错误和取消边界。
 */
import org.openleaf.reader.core.EpubComic;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 使用倒序文件名和导航次序，防止实现误把文件枚举顺序或目录顺序当成阅读顺序。 */
public final class EpubComicTest {
    private static final String NAV = "<html><body><nav><a href='p.svg'>后篇</a>"
            + "<a href='10.png#p'>前篇</a></nav></body></html>";
    private static final String PAGE = "<html><body><img src='../2%20a.jpg'/><img src='../10.png'/></body></html>";

    private static void zip(File file, String body, String nav, String cover, String extra) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            put(out, "META-INF/container.xml", "<container><rootfile full-path='OPS/b.opf'/></container>");
            put(out, "OPS/b.opf", "<package><metadata><title>画册</title><creator>A</creator><creator>B</creator>"
                    + "<meta name='cover' content='" + cover + "'/></metadata><manifest>"
                    + "<item id='a' href='10.png' media-type='image/png'/>"
                    + "<item id='b' href='text/ch.xhtml' media-type='application/xhtml+xml'/>"
                    + "<item id='c' href='p.svg' media-type='image/svg+xml'/>"
                    + "<item id='nav' href='nav.xhtml' media-type='application/xhtml+xml' properties='nav'/>"
                    + "<item id='stale' href='gone.png' media-type='image/png'/></manifest>"
                    + "<spine><itemref idref='a'/><itemref idref='stale' linear='no'/>"
                    + "<itemref idref='b'/><itemref idref='c'/></spine></package>");
            put(out, "OPS/2 a.jpg", "second");
            put(out, "OPS/10.png", "first");
            put(out, "OPS/text/ch.xhtml", body);
            put(out, "OPS/p.svg", "<svg xmlns:xlink='http://www.w3.org/1999/xlink'><image xlink:href='2%20a.jpg'/></svg>");
            put(out, "OPS/nav.xhtml", nav);
            if (extra != null) put(out, extra, "extra");
        }
    }

    private static void put(ZipOutputStream out, String name, String value) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void reject(File source) throws IOException {
        try (EpubComic ignored = EpubComic.open(source, null)) {
            throw new AssertionError("错误输入不应产生漫画");
        } catch (IOException expected) {
            require(expected.getMessage().contains("EPUB"), expected.toString());
        }
    }

    public static void main(String[] args) throws Exception {
        File file = File.createTempFile("epub-comic-", ".epub");
        try {
            zip(file, PAGE, NAV, "a", null);
            boolean[] stop = {false};
            try (EpubComic book = EpubComic.open(file, () -> { if (stop[0]) throw new CancellationException(); })) {
                require("画册".equals(book.title) && "A, B".equals(book.author), "书目缺失");
                require(book.chapters.equals(Map.of(1, "前篇", 4, "后篇")), "无标签中间页应并入前章");
                require(book.images.equals(Arrays.asList("1.png", "2.jpg", "3.png", "4.jpg"))
                        && "1.png".equals(book.sharedCover), "共享封面不能改变页序");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                for (String name : book.images) book.copy(name, bytes, 6);
                require("firstsecondfirstsecond".equals(bytes.toString("UTF-8")), "正文内容不符");
                try {
                    book.copy("1.png", bytes, 4);
                    throw new AssertionError("重复页也必须扣预算");
                } catch (IOException expected) { require(bytes.size() == 22, "超限前不应开始复制"); }
                stop[0] = true;
                try {
                    book.copy("1.png", bytes, 6);
                    throw new AssertionError("复制应可取消");
                } catch (CancellationException expected) { require(bytes.size() == 22, "取消后仍写入"); }
            }
            zip(file, PAGE, "<html/>", "stale", null);
            try (EpubComic book = EpubComic.open(file, null)) {
                require(book.chapters.isEmpty() && book.sharedCover == null && book.images.size() == 4,
                        "失效封面和缺失目录不得影响正文");
            }
            for (String ref : new String[]{"missing.jpg", "%2e%2e/../../10.png", "https://example.invalid/p.png"}) {
                zip(file, PAGE.replace("../2%20a.jpg", ref), NAV, "a", null);
                reject(file);
            }
            zip(file, "<html><body>纯文字章节</body></html>", NAV, "a", null);
            reject(file);
            for (String extra : new String[]{"META-INF/rights.xml", "OPS/./10.png", "../outside"}) {
                zip(file, PAGE, NAV, "a", extra);
                reject(file);
            }
            System.out.println("PASS: EPUB 漫画页序、共享封面、导航、重复用图、容量、取消与错误边界");
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }
}
