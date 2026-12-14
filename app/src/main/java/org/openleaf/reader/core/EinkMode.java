package org.openleaf.reader.core;

/**
 * 墨水屏（e-ink）阅读模式：纯黑白高对比 + 关闭翻页/滚动动画（纯 JVM，无 Android 依赖）。
 *
 * <p>设计取舍：
 * <ul>
 *   <li>不新增主题档位：{@link ThemePalette} 的 4 档预设是既有契约，墨水屏是「叠加在主题之上的
 *       显示模式」，只在渲染时把纸/墨换成纯白/纯黑，不写回 theme SP，关闭后逐字节回到原主题。</li>
 *   <li>纯白纸 + 纯黑墨对比度 21:1，远高于 WCAG AA 的 4.5:1；不引入灰阶纸色，避免反光屏上
 *       灰底看起来像残影。</li>
 *   <li>动画在墨水屏上有可见拖影，故滚动/翻页动画一律直接落位。</li>
 *   <li>图片（PDF、漫画）走灰度矩阵：彩色在 16 级灰面板上会糊成一片，灰度化后线稿更清楚。</li>
 * </ul>
 */
public final class EinkMode {

    /** 纯白纸。 */
    public static final int PAPER = 0xFFFFFFFF;
    /** 纯黑墨。 */
    public static final int INK = 0xFF000000;
    /**
     * 共享偏好键：文本、EPUB、PDF、漫画四个阅读器共用同一个开关。
     * 墨水屏设备上换格式阅读时不必每种格式重设一次；关闭后主题逐字节复原。
     */
    public static final String KEY = "readerEinkMode";

    private EinkMode() {
        // 纯工具类，禁止实例化。
    }

    /** 有效纸色：开启墨水屏时纯白，否则沿用主题解析结果。 */
    public static int paper(boolean enabled, int themePaper) {
        return enabled ? PAPER : themePaper;
    }

    /** 有效墨色：开启墨水屏时纯黑，否则沿用主题解析结果。 */
    public static int ink(boolean enabled, int themeInk) {
        return enabled ? INK : themeInk;
    }

    /** 解析成对配色，返回 {@code [纸, 墨]}。 */
    public static int[] resolve(boolean enabled, int themePaper, int themeInk) {
        return new int[]{paper(enabled, themePaper), ink(enabled, themeInk)};
    }

    /**
     * 是否跳过滚动/翻页动画：墨水屏模式本身关动画；系统已关动画时同样跳过。
     * 调用方把两个原因合并成一个判定，避免两处各写一遍。
     */
    public static boolean skipMotion(boolean eink, boolean systemSkip) {
        return eink || systemSkip;
    }

    /** 墨水屏下有效的翻页动画档位：0 = 无动画，其余原样透传。 */
    public static int motionLevel(boolean eink, int configuredLevel) {
        return eink ? 0 : configuredLevel;
    }

    /**
     * 图片灰度化用的 4×5 ColorMatrix（RGB 取 BT.601 亮度、Alpha 不变）。
     * 返回纯 float 数组，便于 core-tests 在无 Android 环境校验。
     */
    public static float[] grayscaleMatrix() {
        return new float[]{
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
        };
    }
}
