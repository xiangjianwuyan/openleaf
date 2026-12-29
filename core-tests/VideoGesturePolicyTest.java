import org.openleaf.reader.core.VideoGesturePolicy;
import org.openleaf.reader.core.VideoGesturePolicy.GestureKind;

/**
 * 纯 JVM 单元测试：验证独立视频播放器手势判定、进度/亮度/音量映射与倍速/画面比例循环策略。
 */
public final class VideoGesturePolicyTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testClassifyGestures();
        testDoubleTapBoundaries();
        testComputeSeekTarget();
        testComputeBrightness();
        testComputeVolume();
        testResizeAndSpeedAndTime();
        System.out.println("VideoGesturePolicyTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + name);
        }
    }

    private static void testClassifyGestures() {
        int w = 1000;
        int h = 2000;
        float slop = 16f;

        check("locked blocks all",
                VideoGesturePolicy.classify(200f, 1000f, 100f, 0f, w, h, slop, true) == GestureKind.NONE);
        check("zero width blocked",
                VideoGesturePolicy.classify(200f, 1000f, 100f, 0f, 0, h, slop, false) == GestureKind.NONE);
        check("top edge guard blocks",
                VideoGesturePolicy.classify(200f, 50f, 0f, 100f, w, h, slop, false) == GestureKind.NONE);
        check("bottom edge guard blocks",
                VideoGesturePolicy.classify(800f, 1950f, 0f, -100f, w, h, slop, false) == GestureKind.NONE);
        check("below slop returns NONE",
                VideoGesturePolicy.classify(500f, 1000f, 10f, 12f, w, h, slop, false) == GestureKind.NONE);
        check("horizontal drag classifies SEEK",
                VideoGesturePolicy.classify(300f, 1000f, 40f, 10f, w, h, slop, false) == GestureKind.SEEK);
        check("left vertical drag classifies BRIGHTNESS",
                VideoGesturePolicy.classify(200f, 1000f, 5f, -50f, w, h, slop, false) == GestureKind.BRIGHTNESS);
        check("right vertical drag classifies VOLUME",
                VideoGesturePolicy.classify(750f, 1000f, 5f, 50f, w, h, slop, false) == GestureKind.VOLUME);
    }

    /** 验证窗口末端仍可合并，超时或跨区的两次点按应分别处理。 */
    private static void testDoubleTapBoundaries() {
        long limit = VideoGesturePolicy.DOUBLE_TAP_WINDOW_MS;
        check("end of window still matches", VideoGesturePolicy.isDoubleTap(limit, -95f, 1f, 96f));
        check("expired tap remains separate", !VideoGesturePolicy.isDoubleTap(limit + 1, 0f, 0f, 96f));
        check("distance boundary stays separate", !VideoGesturePolicy.isDoubleTap(20, 96f, 0f, 96f));
        check("out of order taps stay separate", !VideoGesturePolicy.isDoubleTap(-1, 0f, 0f, 96f));
        check("同列远隔的点击不合并", !VideoGesturePolicy.isDoubleTap(60, 0f, -120f, 96f));
        check("斜向距离超过半径不合并", !VideoGesturePolicy.isDoubleTap(60, 70f, 70f, 96f));
        check("手指轻微移位仍为双击", VideoGesturePolicy.isDoubleTap(60, 12f, -16f, 96f));
    }

    private static void testComputeSeekTarget() {
        check("zero duration returns 0",
                VideoGesturePolicy.computeSeekTargetMs(10_000L, 0L, 100f, 1000) == 0L);
        check("half width right on long video advances 45s",
                VideoGesturePolicy.computeSeekTargetMs(60_000L, 600_000L, 500f, 1000) == 105_000L);
        check("half width left clamps at 0",
                VideoGesturePolicy.computeSeekTargetMs(10_000L, 600_000L, -500f, 1000) == 0L);
        check("seek right clamps at duration",
                VideoGesturePolicy.computeSeekTargetMs(580_000L, 600_000L, 500f, 1000) == 600_000L);
        check("short video scales to duration not 90s",
                VideoGesturePolicy.computeSeekTargetMs(10_000L, 30_000L, 500f, 1000) == 25_000L);
    }

    private static void testComputeBrightness() {
        float up = VideoGesturePolicy.computeBrightness(0.5f, -325f, 1000);
        check("swipe up half range increases brightness to ~1.0", Math.abs(up - 1.0f) < 0.01f);
        float down = VideoGesturePolicy.computeBrightness(0.5f, 650f, 1000);
        check("swipe down full range clamps to MIN_BRIGHTNESS",
                Math.abs(down - VideoGesturePolicy.MIN_BRIGHTNESS) < 0.001f);
        float nanBase = VideoGesturePolicy.computeBrightness(Float.NaN, 0f, 1000);
        check("NaN brightness clamped safely", Math.abs(nanBase - VideoGesturePolicy.MIN_BRIGHTNESS) < 0.001f);
    }

    private static void testComputeVolume() {
        check("maxVolume 0 returns 0", VideoGesturePolicy.computeVolumeIndex(5, 0, -100f, 1000) == 0);
        int up = VideoGesturePolicy.computeVolumeIndex(5, 15, -325f, 1000);
        check("swipe up increases volume", up > 5 && up <= 15);
        int down = VideoGesturePolicy.computeVolumeIndex(5, 15, 650f, 1000);
        check("swipe down clamps to 0", down == 0);
        int maxClamp = VideoGesturePolicy.computeVolumeIndex(14, 15, -650f, 1000);
        check("swipe up clamps to maxVolume", maxClamp == 15);
    }

    private static void testResizeAndSpeedAndTime() {
        check("FIT -> ZOOM", VideoGesturePolicy.nextResizeMode(VideoGesturePolicy.RESIZE_FIT) == VideoGesturePolicy.RESIZE_ZOOM);
        check("ZOOM -> FIT", VideoGesturePolicy.nextResizeMode(VideoGesturePolicy.RESIZE_ZOOM) == VideoGesturePolicy.RESIZE_FIT);
        check("FILL -> FIT", VideoGesturePolicy.nextResizeMode(VideoGesturePolicy.RESIZE_FILL) == VideoGesturePolicy.RESIZE_FIT);
        check("resize labels",
                "画面：完整".equals(VideoGesturePolicy.resizeModeLabel(VideoGesturePolicy.RESIZE_FIT))
                        && "画面：裁切填满".equals(VideoGesturePolicy.resizeModeLabel(VideoGesturePolicy.RESIZE_ZOOM))
                        && "画面：拉伸铺满".equals(VideoGesturePolicy.resizeModeLabel(VideoGesturePolicy.RESIZE_FILL)));

        check("speed 1.0 -> 1.25", Math.abs(VideoGesturePolicy.nextSpeed(1.0f) - 1.25f) < 0.001f);
        check("speed 2.0 wraps to 0.5", Math.abs(VideoGesturePolicy.nextSpeed(2.0f) - 0.5f) < 0.001f);
        check("invalid speed sanitizes to 1.0", Math.abs(VideoGesturePolicy.sanitizeSpeed(-1f) - 1.0f) < 0.001f);
        check("NaN speed sanitizes to 1.0", Math.abs(VideoGesturePolicy.sanitizeSpeed(Float.NaN) - 1.0f) < 0.001f);

        check("format mm:ss", "05:09".equals(VideoGesturePolicy.formatTimeMs(309_000L)));
        check("format h:mm:ss", "1:02:03".equals(VideoGesturePolicy.formatTimeMs(3_723_000L)));
        check("format negative clamps 00:00", "00:00".equals(VideoGesturePolicy.formatTimeMs(-500L)));
    }
}
