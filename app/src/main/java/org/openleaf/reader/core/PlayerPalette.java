/**
 * 文件名：PlayerPalette.java
 * 所属模块：Android / reader.core
 * 文件职责：从封面或视频缩略图中提取播控强调色，保证图标与底色可区分。
 */
package org.openleaf.reader.core;

/** 只接收小尺寸 ARGB 样本，不持有图片、播放器或界面。 */
public final class PlayerPalette {
    private PlayerPalette() {}

    /**
     * 取面积最大的彩色区域，忽略透明像素、黑边和灰阶。
     * background 是控件所在的底色，onAccent 是实心按钮上的图标色。
     * 没有代表色时使用调用方的高对比主题色。
     */
    public static int accent(int[] pixels, int background, int onAccent, int fallback) {
        if (pixels == null || pixels.length == 0) return fallback;
        // 各通道保留两位做粗分组，组内再用原色求均值，避免互补色混成灰色。
        int[] count = new int[64], red = new int[64], green = new int[64], blue = new int[64];
        int best = 0, colored = 0;
        for (int pixel : pixels) {
            if ((pixel >>> 24) < 128) continue;
            int r = (pixel >> 16) & 255, g = (pixel >> 8) & 255, b = pixel & 255;
            if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 28) continue;
            int bin = (r >> 6) * 16 + (g >> 6) * 4 + (b >> 6);
            red[bin] += r;
            green[bin] += g;
            blue[bin] += b;
            colored++;
            if (++count[bin] > count[best]) best = bin;
        }
        // 少量角标、片头文字不能决定整套控件的颜色。
        if (colored * 16 < pixels.length) return fallback;
        int n = count[best];
        int r = red[best] / n, g = green[best] / n, b = blue[best] / n;
        // 先把阴影中的颜色提亮，再沿原色向白或黑逐档调整，保留色相。
        int peak = Math.max(r, Math.max(g, b));
        float scale = 210f / peak;
        int end = ThemePalette.luminance(background) < .18 ? 255 : 0;
        for (int i = 1; i <= 16; i++) {
            float weight = scale * (16 - i) / 16;
            int base = end * i / 16;
            int color = 0xff000000 | ((base + Math.round(r * weight)) << 16)
                    | ((base + Math.round(g * weight)) << 8) | (base + Math.round(b * weight));
            if (!ThemePalette.lowContrast(color, background)
                    && !ThemePalette.lowContrast(onAccent, color)) return color;
        }
        return fallback;
    }
}
