/**
 * 文件名：VideoViewportPolicy.java
 * 所属模块：Android / reader.core
 * 文件职责：按解码后的画幅与窗口计算成像边界，并区分会话定位与历史断点。
 */
package org.openleaf.reader.core;

/** 两种视频窗口共用的无状态规则；宽高统一使用实际像素。 */
public final class VideoViewportPolicy {
    private VideoViewportPolicy() {}

    /** 已经转正的解码尺寸只需校正像素宽高比。 */
    public static double aspect(int width, int height, float pixelRatio) {
        if (width <= 0 || height <= 0) return 16d / 9;
        double pixel = Float.isFinite(pixelRatio) && pixelRatio > 0 ? pixelRatio : 1;
        return width * pixel / height;
    }

    /** 对齐到整数像素的最大完整画面。 */
    public static final class Size {
        public final int width, height;
        private Size(int w, int h) { width = w; height = h; }
    }

    public static Size fit(int width, int height, double aspect) {
        double ratio = safeAspect(aspect);
        double h = Math.min(height, width / ratio);
        return new Size(Math.max(1, (int) Math.round(h * ratio)), Math.max(1, (int) Math.round(h)));
    }

    /** 旋转至少能增加四分之一面积时，才值得遮挡一小块画面提示用户。 */
    public static boolean offerLandscape(int width, int height, double aspect) {
        double ratio = safeAspect(aspect);
        if (width <= 0 || width >= height || ratio <= 1) return false;
        Size now = fit(width, height, ratio), turned = fit(height, width, ratio);
        return (long) turned.width * turned.height >= 1.25 * now.width * now.height;
    }

    private static double safeAspect(double aspect) {
        return Double.isFinite(aspect) && aspect > 0 ? aspect : 16d / 9;
    }

    /** 主控尽量对齐画面中心；上下操作区间不足时返回 -1，改用合并工具栏。单位均为像素。 */
    public static int transportTop(int height, int topEnd, int footerStart, int controlsHeight) {
        int last = footerStart - controlsHeight;
        if (last < topEnd) return -1;
        return Math.max(topEnd, Math.min((height - controlsHeight) / 2, last));
    }

    /** 合并工具栏先给时间轴预留一行最小热区，主键按剩余安全高度收窄。参数均为像素。 */
    public static int compactPlaySize(int safeHeight, int minTouch, int preferred) {
        return Math.max(minTouch, Math.min(preferred, safeHeight - minTouch));
    }

    /**
     * 可用高度不足两行热区时，时间轴跟随播放键移入横向工具栏；返回 0 表示仍可独占一行。
     * 宽度已扣除左右安全区，再扣除返回、播放和更多。至少留两格供拖动，宽窗最多占六格，
     * 其余工具仍可横向滚动。所有尺寸均为像素，按实际热区相加以免密度取整少算一像素。
     */
    public static int singleRowBarWidth(int safeHeight, int safeWidth, int minTouch) {
        if (safeHeight >= 2 * minTouch) return 0;
        return Math.max(2 * minTouch, Math.min(6 * minTouch, safeWidth - 3 * minTouch));
    }

    /** 合并工具栏后，按完整时间码的自然宽度分配空间。始终保留拖动距离和顶部按钮热区。 */
    public enum ClockLayout { INLINE, ABOVE_BAR, POSITION_ONLY }

    /** 可用高度已经扣除了安全区、主控和时间轴；所有尺寸均为实测像素。 */
    public static ClockLayout compactClock(int width, int spareHeight, int textWidth, int textHeight, int minBar) {
        if (textWidth + minBar <= width) return ClockLayout.INLINE;
        if (textWidth <= width && textHeight <= spareHeight) return ClockLayout.ABOVE_BAR;
        return ClockLayout.POSITION_ONLY;
    }

    public static boolean canSeek(long durationMs, boolean command, boolean seekable) {
        return durationMs > 0 && command && seekable;
    }

    /** 负数表示没有明确位置。只有冷启动断点才过滤过短、接近结束的进度。 */
    public static long start(long explicitMs, long historyMs, long durationMs) {
        if (explicitMs < 0) return VideoResumePolicy.resolveResumePosition(historyMs, durationMs);
        return durationMs > 0 ? Math.min(explicitMs, durationMs) : explicitMs;
    }
}
