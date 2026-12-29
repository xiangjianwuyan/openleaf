/**
 * 文件名：VideoViewportPolicyTest.java
 * 所属模块：核心回归 / 视频
 * 文件职责：验证像素比、窗口限高、可定位性和明确零位置的优先级。
 */
import org.openleaf.reader.core.VideoViewportPolicy;
import org.openleaf.reader.core.VideoViewportPolicy.ClockLayout;

public final class VideoViewportPolicyTest {
    private static void check(boolean ok, String rule) {
        if (!ok) throw new AssertionError(rule);
    }

    public static void main(String[] args) {
        double wide = VideoViewportPolicy.aspect(720, 576, 64f / 45);
        check(Math.abs(wide - 16d / 9) < 0.0001, "非方形像素只校正一次");
        check(VideoViewportPolicy.aspect(0, 0, Float.NaN) == 16d / 9, "未知尺寸占位");
        check(VideoViewportPolicy.aspect(4, 3, Float.NaN) == 4d / 3, "异常像素比");
        check(VideoViewportPolicy.fit(360, 800, Double.NaN).width == 360, "异常画幅回退横片");
        check(VideoViewportPolicy.fit(360, 800, 0).height == 203, "非正画幅回退横片");
        var portrait = VideoViewportPolicy.fit(360, 480, 9d / 16);
        check(portrait.width == 270 && portrait.height == 480, "限高后竖片收窄");
        check(VideoViewportPolicy.fit(360, 800, 16d / 9).height == 203, "横片宽度优先");
        check(VideoViewportPolicy.fit(800, 360, wide).width == 640, "横屏等比");
        check(VideoViewportPolicy.fit(956, 500, 2.39).height == 400, "宽银幕");
        check(VideoViewportPolicy.offerLandscape(360, 800, wide), "横屏面积提升");
        check(!VideoViewportPolicy.offerLandscape(360, 800, 0.56), "竖片不提示");
        check(!VideoViewportPolicy.offerLandscape(360, 370, wide), "近正方形不提示");
        // 留给主键的空间必须同时避开顶部操作和底部时间轴，不能只按窗口中心定位。
        check(VideoViewportPolicy.transportTop(200, 103, 84, 60) == -1, "极矮窗口合并操作行");
        check(VideoViewportPolicy.transportTop(260, 75, 135, 60) == 75, "刚好容纳主键");
        check(VideoViewportPolicy.transportTop(300, 48, 160, 60) == 100, "放大字号后避让时间条");
        check(VideoViewportPolicy.transportTop(300, 130, 260, 60) == 130, "避开顶部安全区");
        check(VideoViewportPolicy.transportTop(800, 72, 670, 60) == 370, "普通窗口仍居中");
        // API 37 挖孔屏的 200dp 窗口：550px 扣除上下安全区 169px、88px，仅剩 293px。
        check(VideoViewportPolicy.compactPlaySize(293, 132, 165) == 161, "给时间轴留足 132px，避免重叠 4px");
        check(VideoViewportPolicy.compactPlaySize(297, 132, 165) == 165, "刚好容纳完整主键");
        check(VideoViewportPolicy.compactPlaySize(400, 132, 165) == 165, "有余量时不放大主键");
        check(VideoViewportPolicy.compactPlaySize(256, 132, 165) == 132, "极限窗口仍保留最小触控尺寸");
        // 320×180dp 内容区扣除挖孔和手势安全区后为 716×238px，两个 132px 热区会重叠 26px。
        check(VideoViewportPolicy.singleRowBarWidth(238, 716, 132) == 320, "单行保留返回、播放、时间轴和更多");
        check(VideoViewportPolicy.singleRowBarWidth(264, 716, 132) == 0, "正好两行时不挪动时间轴");
        check(VideoViewportPolicy.singleRowBarWidth(263, 600, 132) == 264, "不足两行时允许横滑，不压缩拖动距离");
        check(VideoViewportPolicy.singleRowBarWidth(230, 2400, 132) == 792, "宽窗给其他工具留出空间");
        // 320×200dp 模拟器实测：完整长时间码 459px，若仍与时间轴同排只能分得 308px。
        check(VideoViewportPolicy.compactClock(476, 119, 459, 62, 168) == ClockLayout.ABOVE_BAR, "长时间独占一行");
        check(VideoViewportPolicy.compactClock(476, 62, 459, 62, 168) == ClockLayout.ABOVE_BAR, "刚好够一行");
        check(VideoViewportPolicy.compactClock(476, 61, 459, 62, 168) == ClockLayout.POSITION_ONLY, "高度不足保留当前时间");
        check(VideoViewportPolicy.compactClock(450, 100, 459, 62, 168) == ClockLayout.POSITION_ONLY, "单行仍太窄");
        check(VideoViewportPolicy.compactClock(476, 0, 308, 32, 168) == ClockLayout.INLINE, "短时间优先并排");
        check(!VideoViewportPolicy.canSeek(-1, true, true), "未知时长");
        check(!VideoViewportPolicy.canSeek(90000, false, true), "禁用命令");
        check(!VideoViewportPolicy.canSeek(90000, true, false), "不可定位流");
        check(VideoViewportPolicy.canSeek(7200000, true, true), "长片可定位");
        check(VideoViewportPolicy.start(0, 30000, 90000) == 0, "同会话回片头");
        check(VideoViewportPolicy.start(89999, 30000, 90000) == 89999, "同会话片尾不清零");
        check(VideoViewportPolicy.start(-1, 30000, 90000) == 30000, "直开续播");
        check(VideoViewportPolicy.start(-1, 89999, 90000) == 0, "直开忽略旧片尾");
    }
}
