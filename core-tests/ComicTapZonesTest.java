package org.openleaf.reader.core;

/** ComicTapZones 纯 JVM 回归：三区边界、LTR/RTL、越界与非正宽度。 */
public final class ComicTapZonesTest {
    private static int checks;

    private static void check(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        // LTR：左 1/3 上一页，中间保留放大，右 1/3 下一页
        check(ComicTapZones.zone(10, 100, false) == ComicTapZones.Zone.PREVIOUS, "LTR 左侧上一页");
        check(ComicTapZones.zone(50, 100, false) == ComicTapZones.Zone.CENTER, "LTR 中央放大");
        check(ComicTapZones.zone(90, 100, false) == ComicTapZones.Zone.NEXT, "LTR 右侧下一页");
        // RTL：左右语义相反
        check(ComicTapZones.zone(10, 100, true) == ComicTapZones.Zone.NEXT, "RTL 左侧下一页");
        check(ComicTapZones.zone(90, 100, true) == ComicTapZones.Zone.PREVIOUS, "RTL 右侧上一页");
        check(ComicTapZones.zone(50, 100, true) == ComicTapZones.Zone.CENTER, "RTL 中央放大");
        // 边界：左区为 [0,33)，中央区为 [33,67)，右区为 [67,100]。
        check(ComicTapZones.zone(32.99f, 100, false) == ComicTapZones.Zone.PREVIOUS, "左边界");
        check(ComicTapZones.zone(33, 100, false) == ComicTapZones.Zone.CENTER, "中央起点");
        check(ComicTapZones.zone(66.99f, 100, false) == ComicTapZones.Zone.CENTER, "中央末点");
        check(ComicTapZones.zone(67, 100, false) == ComicTapZones.Zone.NEXT, "右边界");
        // 越界夹到最近边缘；未布局宽度回退中央
        check(ComicTapZones.zone(-10, 100, false) == ComicTapZones.Zone.PREVIOUS, "负 x 夹到左侧");
        check(ComicTapZones.zone(110, 100, false) == ComicTapZones.Zone.NEXT, "超宽 x 夹到右侧");
        check(ComicTapZones.zone(5, 0, false) == ComicTapZones.Zone.CENTER, "零宽回退中央");
        check(ComicTapZones.zone(5, -3, true) == ComicTapZones.Zone.CENTER, "负宽回退中央");
        System.out.println("PASS " + checks + " comic tap-zone checks");
    }
}
