/**
 * 文件名：PdfComicTest.java
 * 所属模块：纯 JVM / 漫画文件导入回归
 * 文件职责：验证 PDF 页面的缩放、归档容量和编码失败边界。
 */
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.PdfComic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

public final class PdfComicTest {
    public static void main(String[] args) throws IOException {
        size(595, 842, 1785, 2526);
        size(1600, 600, 3000, 1125);
        size(501, 1600, 939, 3000);
        size(1, Integer.MAX_VALUE, 1, 3000);
        size(Integer.MAX_VALUE, Integer.MAX_VALUE, 3000, 3000);
        reject(() -> PdfComic.renderSize(0, 20));
        reject(() -> PdfComic.renderSize(10, -1));
        reject(() -> PdfComic.pageNames(0));
        // 归档中还要给 metadata.json 留一个条目。
        reject(() -> PdfComic.pageNames(ComicFlow.MAX_ENTRIES));
        if (!"10.jpg".equals(PdfComic.pageNames(ComicFlow.MAX_ENTRIES - 1).get(9)))
            throw new AssertionError("正文页码必须从 1 开始");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PdfComic.PageOutput out = new PdfComic.PageOutput(bytes, 3);
        out.write(1);
        out.write(new byte[]{0, 2, 3}, 1, 2);
        if (out.finish(true) != 3) throw new AssertionError("恰好达到限额也应成功");
        reject(() -> out.write(new byte[]{4, 5}));
        // 原生编码器可能只返回布尔值，不把 Java 异常交回调用者。
        reject(() -> out.finish(true));
        if (bytes.size() != 3) throw new AssertionError("超限部分不得写入归档");
        reject(() -> new PdfComic.PageOutput(bytes, 4).finish(true));
        reject(() -> new PdfComic.PageOutput(bytes, 4).finish(false));
        System.out.println("PASS: PDF 漫画尺寸、页数和逐页输出限额");
    }

    private static void size(int w, int h, int x, int y) throws IOException {
        if (!Arrays.equals(PdfComic.renderSize(w, h), new int[]{x, y}))
            throw new AssertionError("尺寸错误：" + w + " × " + h);
    }

    private interface Action { void run() throws IOException; }

    private static void reject(Action invalid) {
        try {
            invalid.run();
            throw new AssertionError("应拒绝无效页面或超限写入");
        } catch (IOException expected) {
            // 通过：坏书应能作为单项失败交还批量导入器。
        }
    }
}
