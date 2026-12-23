package org.openleaf.reader.core;

import java.util.Locale;

/**
 * 独立视频播放器手势与播放参数纯 JVM 策略（v0.72.0，无 Android 依赖）。
 *
 * <p>对齐 Next Player / MX Player 手势规范：左半屏纵滑调亮度、右半屏纵滑调音量、
 * 横滑调进度、上下边缘防误触死区、锁屏状态屏蔽所有滑动手势。</p>
 */
public final class VideoGesturePolicy {
    private VideoGesturePolicy() { }

    public enum GestureKind {
        NONE,
        SEEK,
        BRIGHTNESS,
        VOLUME
    }

    /** 上下边缘 6% 为系统手势防误触死区。 */
    public static final float EDGE_GUARD_RATIO = 0.06f;
    /** 最小手势触发位移（像素）。 */
    public static final float MIN_SLOP_PX = 12f;
    /** 垂直满量程对应的屏幕高度比例（滑动 65% 屏高即可走完 0%→100%）。 */
    public static final float VERTICAL_RANGE_RATIO = 0.65f;
    /** 横滑全屏宽对应的最大快进/快退窗口（90 秒）。 */
    public static final long MAX_SWIPE_SEEK_WINDOW_MS = 90_000L;
    /** 最低窗口亮度（避免黑屏无法恢复）。 */
    public static final float MIN_BRIGHTNESS = 0.01f;
    /** 最高窗口亮度。 */
    public static final float MAX_BRIGHTNESS = 1.0f;
    /** 长按临时倍速。 */
    public static final float LONG_PRESS_SPEED = 2.0f;
    /** 两次抬手之间允许组成双击的最大时间（毫秒，包含边界）。 */
    public static final long DOUBLE_TAP_WINDOW_MS = 280L;

    /** 同一时间窗口且横向距离小于阈值（像素）才合并为双击。 */
    public static boolean isDoubleTap(long elapsedMs, float deltaX, float maxDistancePx) {
        return elapsedMs >= 0 && elapsedMs <= DOUBLE_TAP_WINDOW_MS
                && Math.abs(deltaX) < maxDistancePx;
    }

    /** 画面比例模式索引：0=完整（FIT），1=裁切填满（ZOOM），2=拉伸铺满（FILL）。 */
    public static final int RESIZE_FIT = 0;
    public static final int RESIZE_ZOOM = 1;
    public static final int RESIZE_FILL = 2;

    /** 支持的常规倍速档位。 */
    public static final float[] PLAYBACK_SPEEDS = { 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f };

    /**
     * 判定当前拖动应锁定为哪一类手势。
     */
    public static GestureKind classify(
            float startX,
            float startY,
            float dx,
            float dy,
            int viewWidth,
            int viewHeight,
            float touchSlopPx,
            boolean locked) {
        if (locked || viewWidth <= 0 || viewHeight <= 0) {
            return GestureKind.NONE;
        }
        float edgeGuard = viewHeight * EDGE_GUARD_RATIO;
        if (startY < edgeGuard || startY > (viewHeight - edgeGuard)) {
            return GestureKind.NONE;
        }
        float slop = Math.max(MIN_SLOP_PX, touchSlopPx);
        float absX = Math.abs(dx);
        float absY = Math.abs(dy);
        if (absX < slop && absY < slop) {
            return GestureKind.NONE;
        }
        if (absX >= absY) {
            return GestureKind.SEEK;
        }
        return startX < (viewWidth * 0.5f) ? GestureKind.BRIGHTNESS : GestureKind.VOLUME;
    }

    /**
     * 根据水平位移计算目标播放位置（毫秒），自动钳位到 [0, durationMs]。
     */
    public static long computeSeekTargetMs(long startPosMs, long durationMs, float dx, int viewWidth) {
        if (durationMs <= 0L || viewWidth <= 0) {
            return 0L;
        }
        long clampedStart = clampLong(startPosMs, 0L, durationMs);
        long windowMs = Math.min(durationMs, MAX_SWIPE_SEEK_WINDOW_MS);
        long deltaMs = Math.round((dx / (double) viewWidth) * windowMs);
        return clampLong(clampedStart + deltaMs, 0L, durationMs);
    }

    /**
     * 根据垂直位移计算目标窗口亮度（上滑 dy &lt; 0 增亮，下滑 dy &gt; 0 变暗），钳位到 [0.01, 1.0]。
     */
    public static float computeBrightness(float startBrightness, float dy, int viewHeight) {
        float base = clampFloat(startBrightness, MIN_BRIGHTNESS, MAX_BRIGHTNESS);
        if (viewHeight <= 0) {
            return base;
        }
        float rangePx = Math.max(1f, viewHeight * VERTICAL_RANGE_RATIO);
        float delta = -dy / rangePx;
        return clampFloat(base + delta, MIN_BRIGHTNESS, MAX_BRIGHTNESS);
    }

    /**
     * 根据垂直位移计算目标媒体音量格数（上滑 dy &lt; 0 增音，下滑 dy &gt; 0 减音），钳位到 [0, maxVolume]。
     */
    public static int computeVolumeIndex(int startVolume, int maxVolume, float dy, int viewHeight) {
        if (maxVolume <= 0) {
            return 0;
        }
        int base = Math.max(0, Math.min(startVolume, maxVolume));
        if (viewHeight <= 0) {
            return base;
        }
        float rangePx = Math.max(1f, viewHeight * VERTICAL_RANGE_RATIO);
        float deltaSteps = (-dy / rangePx) * maxVolume;
        int target = Math.round(base + deltaSteps);
        return Math.max(0, Math.min(target, maxVolume));
    }

    /** 循环切换画面比例模式：完整 → 裁切填满 → 拉伸铺满 → 完整。 */
    public static int nextResizeMode(int currentMode) {
        if (currentMode == RESIZE_FIT) return RESIZE_ZOOM;
        if (currentMode == RESIZE_ZOOM) return RESIZE_FILL;
        return RESIZE_FIT;
    }

    /** 画面比例模式中文标签。 */
    public static String resizeModeLabel(int mode) {
        if (mode == RESIZE_ZOOM) return "画面：裁切填满";
        if (mode == RESIZE_FILL) return "画面：拉伸铺满";
        return "画面：完整";
    }

    /** 循环切换常规倍速档位。 */
    public static float nextSpeed(float currentSpeed) {
        for (int i = 0; i < PLAYBACK_SPEEDS.length; i++) {
            if (Math.abs(PLAYBACK_SPEEDS[i] - currentSpeed) < 0.01f) {
                return PLAYBACK_SPEEDS[(i + 1) % PLAYBACK_SPEEDS.length];
            }
        }
        return 1.0f;
    }

    /** 合法化倍速，超出区间回退 1.0x。 */
    public static float sanitizeSpeed(float speed) {
        if (Float.isNaN(speed) || Float.isInfinite(speed) || speed < 0.25f || speed > 4.0f) {
            return 1.0f;
        }
        return speed;
    }

    /** 格式化毫秒时间戳为 MM:SS 或 HH:MM:SS。 */
    public static String formatTimeMs(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    private static long clampLong(long value, long min, long max) {
        return Math.max(min, Math.min(value, max));
    }

    private static float clampFloat(float value, float min, float max) {
        if (Float.isNaN(value)) return min;
        return Math.max(min, Math.min(value, max));
    }
}
