package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 漫画阅读增强策略（纯 JVM，无 Android 依赖）：
 * 1) 条漫（Webtoon）竖向连续滚动与左右留白计算；
 * 2) 自动裁切白边/黑边/纯色边距（借鉴 Mihon / Tachiyomi 裁边守卫）；
 * 3) 跨页宽图自动切分（按 LTR/RTL 映射虚拟页与物理页闭环）；
 * 4) 本地图片文件夹直读的文件名过滤与自然排序。
 */
public final class ComicViewerPolicy {
    private ComicViewerPolicy() { }

    /** 阅读模式：翻页（单页/双页）或 条漫（竖向无缝连续滚动）。 */
    public enum ReadingMode { PAGED, WEBTOON }

    /** 跨页切分后的逻辑半页。 */
    public enum PageHalf { FULL, LEFT, RIGHT }

    /** 判定跨页宽图的默认宽高比阈值（width / height >= 1.20）。 */
    public static final double WIDE_ASPECT_THRESHOLD = 1.20;

    /** 自动裁边守卫参数：防空白页/极简分镜被过度裁切。 */
    public static final double MAX_SINGLE_SIDE_RATIO = 0.35;
    public static final double MIN_REMAINING_RATIO = 0.45;
    public static final double MIN_CROP_MARGIN_RATIO = 0.01;
    public static final double BORDER_MATCH_RATIO = 0.98;
    public static final int COLOR_TOLERANCE = 18;
    public static final int WHITE_LUMA_THRESHOLD = 238;
    public static final int BLACK_LUMA_THRESHOLD = 20;

    /** 条漫左右留白百分比上限。 */
    public static final int MAX_WEBTOON_PADDING_PERCENT = 25;

    /** 虚拟页：指向物理图片索引及逻辑半页（整页 / 左半 / 右半）。 */
    public static final class VirtualPage {
        public final int physicalIndex;
        public final PageHalf half;

        public VirtualPage(int physicalIndex, PageHalf half) {
            if (physicalIndex < 0 || half == null) throw new IllegalArgumentException();
            this.physicalIndex = physicalIndex;
            this.half = half;
        }

        public String cacheKey(boolean autoCrop) {
            return physicalIndex + ":" + half.name() + ":" + (autoCrop ? '1' : '0');
        }

        @Override public String toString() {
            return physicalIndex + ":" + half.name();
        }
    }

    /** 自动裁边结果矩形（左闭右开：[left, right) × [top, bottom)）。 */
    public static final class CropRect {
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;
        public final boolean cropped;

        public CropRect(int left, int top, int right, int bottom, boolean cropped) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.cropped = cropped;
        }

        public static CropRect full(int width, int height) {
            return new CropRect(0, 0, Math.max(0, width), Math.max(0, height), false);
        }

        public int width() { return Math.max(0, right - left); }
        public int height() { return Math.max(0, bottom - top); }

        /** 把在降采样图 (sampleW × sampleH) 上检测到的裁切框映射到目标图 (targetW × targetH)。 */
        public CropRect scaleTo(int targetW, int targetH, int sampleW, int sampleH) {
            if (targetW <= 0 || targetH <= 0) return full(0, 0);
            if (!cropped || sampleW <= 0 || sampleH <= 0) return full(targetW, targetH);
            int l = clamp((int) Math.round((double) left * targetW / sampleW), 0, targetW - 1);
            int t = clamp((int) Math.round((double) top * targetH / sampleH), 0, targetH - 1);
            int r = clamp((int) Math.round((double) right * targetW / sampleW), l + 1, targetW);
            int b = clamp((int) Math.round((double) bottom * targetH / sampleH), t + 1, targetH);
            boolean actuallyCropped = l > 0 || t > 0 || r < targetW || b < targetH;
            return new CropRect(l, t, r, b, actuallyCropped);
        }
    }

    /** 是否属于需要切分的跨页宽图。 */
    public static boolean isWideSpread(int width, int height) {
        if (width <= 0 || height <= 0) return false;
        return ((double) width / (double) height) >= WIDE_ASPECT_THRESHOLD;
    }

    /**
     * 按物理页宽高表构建虚拟页列表。
     * splitWidePages=false 时一一对应 FULL；
     * splitWidePages=true 时宽图拆成两半：RTL 先右后左，LTR 先左后右。
     */
    public static List<VirtualPage> buildVirtualPages(int[] widths, int[] heights,
                                                      boolean splitWidePages, boolean rtl) {
        if (widths == null || heights == null) return Collections.emptyList();
        int count = Math.min(widths.length, heights.length);
        if (count <= 0) return Collections.emptyList();
        List<VirtualPage> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (splitWidePages && isWideSpread(widths[i], heights[i])) {
                if (rtl) {
                    out.add(new VirtualPage(i, PageHalf.RIGHT));
                    out.add(new VirtualPage(i, PageHalf.LEFT));
                } else {
                    out.add(new VirtualPage(i, PageHalf.LEFT));
                    out.add(new VirtualPage(i, PageHalf.RIGHT));
                }
            } else {
                out.add(new VirtualPage(i, PageHalf.FULL));
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** 将物理页索引映射到首个对应的虚拟页索引（进度恢复 / 切换切分开关时保位）。 */
    public static int mapPhysicalToVirtual(List<VirtualPage> pages, int physicalIndex) {
        if (pages == null || pages.isEmpty()) return 0;
        if (physicalIndex <= 0) return 0;
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i).physicalIndex >= physicalIndex) return i;
        }
        return pages.size() - 1;
    }

    /** 将虚拟页索引映射回物理页索引（落盘进度始终用物理页，避免切换设置导致进度错乱）。 */
    public static int mapVirtualToPhysical(List<VirtualPage> pages, int virtualIndex) {
        if (pages == null || pages.isEmpty()) return 0;
        int idx = clamp(virtualIndex, 0, pages.size() - 1);
        return pages.get(idx).physicalIndex;
    }

    /** 计算半页切分边界：[left, top, right, bottom]。 */
    public static int[] halfCropBounds(int width, int height, PageHalf half) {
        int w = Math.max(0, width);
        int h = Math.max(0, height);
        if (w <= 1 || h <= 0 || half == null || half == PageHalf.FULL) {
            return new int[]{0, 0, w, h};
        }
        int mid = w / 2;
        if (half == PageHalf.LEFT) return new int[]{0, 0, mid, h};
        return new int[]{mid, 0, w, h};
    }

    /**
     * 计算自适应 BitmapFactory inSampleSize（2 的幂），既防止超大图 OOM，又避免小图被过度降采样。
     */
    public static int computeSampleSize(int rawWidth, int rawHeight, int maxDim) {
        if (rawWidth <= 0 || rawHeight <= 0 || maxDim <= 0) return 1;
        int sample = 1;
        int longest = Math.max(rawWidth, rawHeight);
        while ((longest / (sample * 2)) >= maxDim) {
            sample *= 2;
        }
        return sample;
    }

    /** 限制条漫左右留白百分比在 [0, MAX_WEBTOON_PADDING_PERCENT]。 */
    public static int clampWebtoonPaddingPercent(int percent) {
        return clamp(percent, 0, MAX_WEBTOON_PADDING_PERCENT);
    }

    /** 根据视口宽度与留白百分比计算单侧留白像素。 */
    public static int webtoonSidePaddingPx(int viewportWidthPx, int percent) {
        if (viewportWidthPx <= 0) return 0;
        int clamped = clampWebtoonPaddingPercent(percent);
        return (int) Math.round(viewportWidthPx * (clamped / 100.0));
    }

    /**
     * 预估条漫单张图片在目标宽度下的显示高度（供 ListView 占位，避免异步解码导致滚动跳动）。
     * 未知尺寸时回退为 4:3 竖页比例。
     */
    public static int estimateWebtoonItemHeightPx(int rawWidth, int rawHeight, PageHalf half, int targetWidthPx) {
        int w = Math.max(1, targetWidthPx);
        if (rawWidth <= 0 || rawHeight <= 0) {
            return (int) Math.round(w * 1.35);
        }
        double effectiveW = (half == PageHalf.LEFT || half == PageHalf.RIGHT) ? (rawWidth / 2.0) : rawWidth;
        if (effectiveW < 1.0) effectiveW = 1.0;
        int h = (int) Math.round(w * (rawHeight / effectiveW));
        return Math.max(1, h);
    }

    /**
     * 纯 JVM 自动裁切白边/黑边/纯色边框。
     * pixels 为 ARGB 扁平数组（length >= width * height）。
     */
    public static CropRect detectCropRect(int[] pixels, int width, int height) {
        if (pixels == null || width < 8 || height < 8 || pixels.length < width * height) {
            return CropRect.full(width, height);
        }
        int refTop = medianEdgeColor(pixels, width, height, 0);
        int refBottom = medianEdgeColor(pixels, width, height, 1);
        int refLeft = medianEdgeColor(pixels, width, height, 2);
        int refRight = medianEdgeColor(pixels, width, height, 3);

        int maxTop = (int) Math.floor(height * MAX_SINGLE_SIDE_RATIO);
        int maxBottom = (int) Math.floor(height * MAX_SINGLE_SIDE_RATIO);
        int maxLeft = (int) Math.floor(width * MAX_SINGLE_SIDE_RATIO);
        int maxRight = (int) Math.floor(width * MAX_SINGLE_SIDE_RATIO);

        int top = 0;
        while (top < maxTop && isBorderRow(pixels, width, top, refTop)) top++;

        int bottom = height;
        while (bottom > height - maxBottom && bottom > top + 1
                && isBorderRow(pixels, width, bottom - 1, refBottom)) bottom--;

        int left = 0;
        while (left < maxLeft && isBorderCol(pixels, width, height, left, top, bottom, refLeft)) left++;

        int right = width;
        while (right > width - maxRight && right > left + 1
                && isBorderCol(pixels, width, height, right - 1, top, bottom, refRight)) right--;

        int newW = right - left;
        int newH = bottom - top;
        if (newW < width * MIN_REMAINING_RATIO || newH < height * MIN_REMAINING_RATIO) {
            return CropRect.full(width, height);
        }

        int minMarginX = Math.max(2, (int) Math.round(width * MIN_CROP_MARGIN_RATIO));
        int minMarginY = Math.max(2, (int) Math.round(height * MIN_CROP_MARGIN_RATIO));
        int croppedX = left + (width - right);
        int croppedY = top + (height - bottom);
        if (croppedX < minMarginX && croppedY < minMarginY) {
            return CropRect.full(width, height);
        }
        return new CropRect(left, top, right, bottom, true);
    }

    /** 扫描计数与实际打包共用同一条件，避免隐藏缩略图改变默认分册方式。 */
    public static boolean isFolderImage(String name) {
        return VeneraComicsFormat.safeArchiveEntry(name) && !VeneraComicsFormat.hidden(name) && ComicFlow.isImage(name);
    }

    /** 过滤并自然排序图片相对路径；路径参与排序可让嵌套章节在同一漫画中保持稳定顺序。 */
    public static List<String> filterAndSortFolderImages(List<String> names) {
        if (names == null || names.isEmpty()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String name : names) {
            if (isFolderImage(name)) out.add(name);
        }
        Collections.sort(out, VeneraComicsFormat::comparePaths);
        return Collections.unmodifiableList(out);
    }

    // ---------- 内部像素辅助 ----------

    private static int medianEdgeColor(int[] pixels, int width, int height, int edge) {
        // 采样 5 个点，取与亮度中位最接近的颜色作为该边参考色
        int[] samples = new int[5];
        for (int k = 0; k < 5; k++) {
            double t = (k + 0.5) / 5.0;
            int x, y;
            if (edge == 0) { x = (int) (t * width); y = 0; }
            else if (edge == 1) { x = (int) (t * width); y = height - 1; }
            else if (edge == 2) { x = 0; y = (int) (t * height); }
            else { x = width - 1; y = (int) (t * height); }
            x = clamp(x, 0, width - 1);
            y = clamp(y, 0, height - 1);
            samples[k] = pixels[y * width + x];
        }
        // 按亮度排序取中位样本
        for (int i = 1; i < samples.length; i++) {
            int key = samples[i];
            int keyLuma = luma(key);
            int j = i - 1;
            while (j >= 0 && luma(samples[j]) > keyLuma) {
                samples[j + 1] = samples[j];
                j--;
            }
            samples[j + 1] = key;
        }
        return samples[2];
    }

    private static boolean isBorderRow(int[] pixels, int width, int y, int refColor) {
        int step = Math.max(1, width / 128);
        int total = 0;
        int matched = 0;
        int rowOffset = y * width;
        for (int x = 0; x < width; x += step) {
            total++;
            if (isBorderPixel(pixels[rowOffset + x], refColor)) matched++;
        }
        return total > 0 && ((double) matched / total) >= BORDER_MATCH_RATIO;
    }

    private static boolean isBorderCol(int[] pixels, int width, int height, int x,
                                       int top, int bottom, int refColor) {
        int span = Math.max(1, bottom - top);
        int step = Math.max(1, span / 128);
        int total = 0;
        int matched = 0;
        for (int y = top; y < bottom; y += step) {
            total++;
            if (isBorderPixel(pixels[y * width + x], refColor)) matched++;
        }
        return total > 0 && ((double) matched / total) >= BORDER_MATCH_RATIO;
    }

    private static boolean isBorderPixel(int argb, int refColor) {
        int a = (argb >>> 24) & 0xFF;
        if (a < 16) return true; // 全透明视为边距
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        int refLuma = luma(refColor);
        int pxLuma = (r * 77 + g * 150 + b * 29) >> 8;
        if (refLuma >= WHITE_LUMA_THRESHOLD && pxLuma >= WHITE_LUMA_THRESHOLD) return true;
        if (refLuma <= BLACK_LUMA_THRESHOLD && pxLuma <= BLACK_LUMA_THRESHOLD) return true;
        int rr = (refColor >>> 16) & 0xFF;
        int rg = (refColor >>> 8) & 0xFF;
        int rb = refColor & 0xFF;
        return Math.abs(r - rr) <= COLOR_TOLERANCE
                && Math.abs(g - rg) <= COLOR_TOLERANCE
                && Math.abs(b - rb) <= COLOR_TOLERANCE;
    }

    private static int luma(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 77 + g * 150 + b * 29) >> 8;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
