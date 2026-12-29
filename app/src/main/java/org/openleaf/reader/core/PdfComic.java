/**
 * 文件名：PdfComic.java
 * 所属模块：Android / reader.core
 * 文件职责：计算 PDF 转漫画的页面尺寸、文件顺序并限制每页实际编码输出。
 */
package org.openleaf.reader.core;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public final class PdfComic {
    private PdfComic() {}

    /** 按 Next 的 3 倍点尺寸渲染，最长边 3000 像素。先求比例，避免大尺寸乘法溢出。 */
    public static int[] renderSize(int width, int height) throws IOException {
        if (width <= 0 || height <= 0) throw new IOException("PDF 页面尺寸无效");
        double scale = Math.min(3.0, 3000.0 / Math.max(width, height));
        return new int[]{Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale))};
    }

    /** 第一页同时作为封面，不再生成重复的 cover.jpg；书根清单占用一个条目。 */
    public static List<String> pageNames(int count) throws IOException {
        if (count < 1) throw new IOException("PDF 没有可读页面");
        if (count >= ComicFlow.MAX_ENTRIES) throw new IOException("PDF 转漫画页数超过上限");
        List<String> names = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) names.add(i + ".jpg");
        return names;
    }

    /** 直接向当前 ZIP 条目写 JPEG，不缓存整张编码结果。调用方持有归档流。 */
    public static final class PageOutput extends OutputStream {
        private final OutputStream target;
        private final long limit;
        private long count;
        private IOException failure;

        public PageOutput(OutputStream target, long limit) {
            this.target = target;
            this.limit = limit;
        }

        @Override public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override public void write(byte[] data, int offset, int length) throws IOException {
            if (failure != null) throw failure;
            try {
                if (length > limit - count) throw new IOException("漫画单页或全书大小超过上限");
                target.write(data, offset, length);
                count += length;
            } catch (IOException error) {
                // 部分系统的 Bitmap.compress 只返回 false，保留磁盘写入或超限的真实原因。
                failure = error;
                throw error;
            }
        }

        public long finish(boolean encoded) throws IOException {
            if (failure != null) throw failure;
            if (!encoded || count == 0) throw new IOException("无法生成漫画图片");
            return count;
        }
    }
}
