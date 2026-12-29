/**
 * 文件名：PlayerPaletteTest.java
 * 所属模块：纯 JVM / 播放器配色测试
 * 文件职责：验证极端明暗、稀疏杂色、主色选择及不同界面下的实际对比度。
 */
import java.util.Arrays;
import org.openleaf.reader.core.PlayerPalette;
import org.openleaf.reader.core.ThemePalette;
import org.openleaf.reader.core.UiTokens;
import org.openleaf.reader.core.UiTokens.Role;

/** 覆盖三种界面方向以及视频半透明底叠加白色画面时的最亮情况。 */
public final class PlayerPaletteTest {
    public static void main(String[] args) {
        for (int direction = 0; direction < 3; direction++) {
            verify(UiTokens.color(direction, Role.BACKGROUND), UiTokens.color(direction, Role.ON_ACCENT),
                    UiTokens.color(direction, Role.PRIMARY));
        }
        verify(0xff353635, 0xff171917, 0xfff0eddf);
        System.out.println("PlayerPaletteTest: PASS");
    }

    private static void verify(int bg, int ink, int fallback) {
        int[] sample = new int[256];
        Arrays.fill(sample, 0xff000000);
        Arrays.fill(sample, 32, 128, 0xffffffff);
        Arrays.fill(sample, 128, 240, 0x00ff0000);
        sample[255] = 0xffee7700;
        if (PlayerPalette.accent(null, bg, ink, fallback) != fallback
                || PlayerPalette.accent(sample, bg, ink, fallback) != fallback) {
            throw new AssertionError("无图、透明像素或小角标应回退");
        }
        Arrays.fill(sample, 32, 128, 0xff143aae);
        Arrays.fill(sample, 128, 160, 0xffef2345);
        int blue = PlayerPalette.accent(sample, bg, ink, fallback);
        if ((blue & 255) <= ((blue >> 16) & 255)) throw new AssertionError("主体蓝色丢失");
        for (int rgb = 0; rgb <= 0xffffff; rgb += 7919) {
            sample[0] = 0xff000000 | rgb;
            int accent = PlayerPalette.accent(new int[]{sample[0]}, bg, ink, fallback);
            if (ThemePalette.lowContrast(accent, bg) || ThemePalette.lowContrast(ink, accent)) {
                throw new AssertionError("图标或实心按钮对比度不足：" + Integer.toHexString(rgb));
            }
        }
    }
}
