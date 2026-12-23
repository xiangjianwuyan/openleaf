/**
 * 文件名：TypographyPanel.java
 * 所属模块：Android 原生阅读器 / 排版面板
 * 文件职责：为快捷面板与高级草稿提供局部配色和选中态，不持有或写入阅读设置。
 */
package org.openleaf.reader;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.ContextThemeWrapper;
import android.widget.TextView;

import org.openleaf.reader.core.Direction;
import org.openleaf.reader.core.ThemePalette;
import org.openleaf.reader.core.UiTokens;
import org.openleaf.reader.core.UiTokens.Role;

/** 每次打开面板时取一次阅读纸面明暗和界面方向，避免滑动微调时反复读偏好。 */
final class TypographyPanel extends ContextThemeWrapper implements Ui.Palette {
    private final int direction;
    private final boolean dark, blue, eink;

    TypographyPanel(Context host, int paper, boolean eink) {
        super(host, host.getTheme());
        direction = UiPrefs.direction(host);
        dark = ThemePalette.isDark(paper) || direction == Direction.GALLERY.value();
        blue = direction == Direction.TOOL.value();
        this.eink = eink;
    }

    /** 原型的墨绿与工具蓝共用中性底；淡化文字加深以保持小字号可读。 */
    @Override public int color(Role role) {
        if (eink) return switch (role) {
            case BACKGROUND, SURFACE, SOFT, ACCENT_SOFT, ON_ACCENT -> android.graphics.Color.WHITE;
            default -> android.graphics.Color.BLACK;
        };
        return switch (role) {
            case BACKGROUND -> dark ? 0xFF151A18 : 0xFFF2F3F1;
            case SURFACE -> dark ? 0xFF202724 : 0xFFFFFFFF;
            case SOFT -> dark ? 0xFF1D2421 : 0xFFFFFDF9;
            case PRIMARY -> dark ? 0xFFEDF2EE : 0xFF252A27;
            case SECONDARY -> dark ? 0xFFAAB6AF : 0xFF606963;
            case DIVIDER -> dark ? 0xFF35423B : 0xFFE2E7E3;
            case ACCENT -> blue ? (dark ? 0xFFA9C5E5 : 0xFF436793) : (dark ? 0xFF91CBB2 : 0xFF28614F);
            case ACCENT_SOFT -> blue ? (dark ? 0xFF29374A : 0xFFE9EFF8) : (dark ? 0xFF263C33 : 0xFFE5F0EB);
            case ON_ACCENT -> dark ? 0xFF151A18 : 0xFFFFFFFF;
            default -> UiTokens.color(direction, role);
        };
    }

    /** 状态背景只创建一次；预设或分类变化时仅切换 View 的 selected 属性。 */
    void choice(TextView item, boolean tab) {
        int[][] states = {{android.R.attr.state_selected}, {}};
        StateListDrawable bg = new StateListDrawable();
        bg.addState(states[0], Ui.borderedCard(this, color(Role.ACCENT_SOFT), color(Role.ACCENT), 12));
        bg.addState(states[1], tab ? Ui.shape(0, 12, this)
                : Ui.borderedCard(this, color(Role.SURFACE), color(Role.DIVIDER), 12));
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(color(Role.ACCENT) & 0x20FFFFFF),
                bg, Ui.shape(android.graphics.Color.WHITE, 12, this)));
        item.setTextColor(new ColorStateList(states, new int[]{color(Role.ACCENT), color(Role.PRIMARY)}));
    }

    /** 保留原按钮的可访问描述与整行点击范围，箭头只作导航提示。 */
    android.widget.Button link(String label, Runnable click, String description) {
        var button = Ui.secondaryToken(this, label, click, description);
        button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                ReadestIcons.drawable(this, ReadestIcons.Kind.SINGLE_RIGHT, 18, color(Role.SECONDARY)), null);
        return button;
    }

    /** 小标题不参与正文排版，跟随系统字体倍率。 */
    TextView label(String text) {
        TextView label = Ui.text(this, text, 12, color(Role.SECONDARY));
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return label;
    }
}
