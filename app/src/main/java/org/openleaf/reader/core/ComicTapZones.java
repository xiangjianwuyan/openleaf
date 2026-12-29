package org.openleaf.reader.core;

/**
 * 漫画阅读点击分区（借鉴 Kotatsu tapgrid 的可测试纯逻辑，无 Android 依赖）。
 * 把 view 内的横坐标映射成「上一页 / 中央（保留原放大行为）/ 下一页」三区，
 * 并按 LTR/RTL 阅读方向交换左右语义。条漫模式不启用分区，避免劫持竖向滚动。
 */
public final class ComicTapZones {
    private ComicTapZones() { }

    public enum Zone { CENTER, PREVIOUS, NEXT }

    /** 中央区占宽度比例；左右两区各占 (1 - CENTER_BAND_FRACTION) / 2。 */
    public static final float CENTER_BAND_FRACTION = 0.34f;

    /**
     * 把 view 内横坐标映射为分区。x 超出 [0, width] 时按最近边缘处理；
     * 宽度非正时返回 CENTER，使尚未布局的视图回退到原有单击行为。
     */
    public static Zone zone(float x, int width, boolean rtl) {
        if (width <= 0) return Zone.CENTER;
        float px = x;
        if (px < 0f) px = 0f;
        else if (px > width) px = width;
        float leftBound = width * (1f - CENTER_BAND_FRACTION) / 2f;
        float rightBound = width - leftBound;
        if (px < leftBound) return rtl ? Zone.NEXT : Zone.PREVIOUS;
        if (px >= rightBound) return rtl ? Zone.PREVIOUS : Zone.NEXT;
        return Zone.CENTER;
    }
}
