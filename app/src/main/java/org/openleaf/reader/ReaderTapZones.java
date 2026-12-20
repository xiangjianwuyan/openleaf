package org.openleaf.reader;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.openleaf.reader.core.UiTokens;

/** Read-only map of the text reader's genuine tap zones (never intercepts reading gestures). */
final class ReaderTapZones {
    private static final float FIRST_EDGE = 0.35f;
    private static final float LAST_EDGE = 0.65f;
    private static final String[] PAGED = {"上一页", "工具栏", "下一页"};
    private static final String[] SCROLL = {"向前翻屏", "工具栏", "向后翻屏"};

    private ReaderTapZones() { }

    static int direction(float position) {
        return position < FIRST_EDGE ? -1 : position > LAST_EDGE ? 1 : 0;
    }

    static void bind(LinearLayout map, boolean paged) {
        bind(map, paged, false);
    }

    /** 竖排按右到左阅读，故左右边缘的上一页/下一页语义与横排相反。 */
    static void bind(LinearLayout map, boolean paged, boolean vertical) {
        Context context = map.getContext();
        map.removeAllViews();
        map.setOrientation(paged ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        map.setLayoutDirection(paged ? android.view.View.LAYOUT_DIRECTION_LTR
                : android.view.View.LAYOUT_DIRECTION_INHERIT);
        String[] labels = paged && vertical ? new String[]{"下一页", "工具栏", "上一页"}
                : paged ? PAGED : SCROLL;
        map.setContentDescription(paged && vertical
                ? "点击区域：左侧下一页，中间显示或隐藏工具栏，右侧上一页"
                : paged ? "点击区域：左侧上一页，中间显示或隐藏工具栏，右侧下一页"
                : "点击区域：上方向前翻屏，中间显示或隐藏工具栏，下方向后翻屏");
        map.setImportantForAccessibility(LinearLayout.IMPORTANT_FOR_ACCESSIBILITY_YES);
        map.setFocusable(true);
        for (int i = 0; i < labels.length; i++) {
            boolean middle = i == 1;
            TextView zone = Ui.text(context, labels[i], 13, Ui.color(context, UiTokens.Role.PRIMARY));
            zone.setGravity(Gravity.CENTER);
            zone.setMinHeight(Ui.dp(context, 44));
            zone.setPadding(Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6));
            zone.setBackground(Ui.borderedCard(context,
                    Ui.color(context, middle ? UiTokens.Role.ACCENT_SOFT : UiTokens.Role.SURFACE),
                    Ui.color(context, UiTokens.Role.DIVIDER), 8));
            zone.setImportantForAccessibility(TextView.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams params = paged
                    ? new LinearLayout.LayoutParams(0, -1, middle ? LAST_EDGE - FIRST_EDGE : FIRST_EDGE)
                    : new LinearLayout.LayoutParams(-1, -2);
            map.addView(zone, params);
        }
    }
}
