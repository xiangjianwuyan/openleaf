/**
 * 文件名：PdfComicImport.java
 * 所属模块：Android / 漫画文件导入
 * 文件职责：将系统选择的 PDF 逐页渲染为 JPEG，生成可离线阅读的单本 CBZ。
 */
package org.openleaf.reader;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import org.openleaf.reader.core.PdfComic;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BiConsumer;

final class PdfComicImport {
    private PdfComicImport() {}

    /** 使用 BookAccess 已取得的可定位描述符。渲染器接管副本，原描述符和临时文件仍由调用方释放。 */
    static void write(ParcelFileDescriptor source, File staged, Runnable check,
                      BiConsumer<Integer, Integer> progress) throws IOException {
        check.run();
        try (ParcelFileDescriptor fd = source.dup(); PdfRenderer pdf = open(fd)) {
            List<String> pages = PdfComic.pageNames(pdf.getPageCount());
            progress.accept(0, pages.size());
            // 文件名只用于书架标题，改名后再导入仍能按内容命中原有副本。
            byte[] marker = "{\"cover\":\"1.jpg\"}".getBytes(StandardCharsets.UTF_8);
            int[] completed = {0};
            ComicFolderArchive.writePrepared(staged, pages, marker, null, (name, out, limit) -> {
                check.run();
                int index = completed[0];
                long size = render(pdf, index, out, limit, check);
                progress.accept(++completed[0], pages.size());
                return size;
            });
            check.run();
        }
    }

    private static PdfRenderer open(ParcelFileDescriptor fd) throws IOException {
        try {
            return new PdfRenderer(fd);
        } catch (SecurityException | IOException | IllegalArgumentException error) {
            throw new IOException("无法打开 PDF，请检查文件是否损坏或需要密码", error);
        }
    }

    /** 始终只有一页位图驻留；原生渲染和编码之间检查停止请求，避免继续处理下一页。 */
    private static long render(PdfRenderer pdf, int index, OutputStream out, long limit, Runnable check)
            throws IOException {
        try (PdfRenderer.Page page = pdf.openPage(index)) {
            int[] size = PdfComic.renderSize(page.getWidth(), page.getHeight());
            Bitmap image = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
            try {
                image.eraseColor(Color.WHITE);
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                check.run();
                PdfComic.PageOutput output = new PdfComic.PageOutput(out, limit);
                long bytes = output.finish(image.compress(Bitmap.CompressFormat.JPEG, 92, output));
                check.run();
                return bytes;
            } finally {
                image.recycle();
            }
        } catch (OutOfMemoryError insufficient) {
            throw new IOException("内存不足，无法转换 PDF 第 " + (index + 1) + " 页", insufficient);
        } catch (IOException | IllegalArgumentException | IllegalStateException error) {
            throw new IOException("PDF 第 " + (index + 1) + " 页转换失败：" + error.getMessage(), error);
        }
    }
}
