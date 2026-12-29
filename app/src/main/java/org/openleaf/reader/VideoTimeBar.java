/**
 * 文件名：VideoTimeBar.java
 * 所属模块：Android / 视频控制
 * 文件职责：让系统读屏节点和调节进度的反馈沿用画面时间，并按片源能力提供操作。
 */
package org.openleaf.reader;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.DefaultTimeBar;

/** 保留 Media3 的绘制、触控和键盘步长；可访问时间由两页共用的控制层提供。 */
@UnstableApi
public final class VideoTimeBar extends DefaultTimeBar {
    public VideoTimeBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        // Media3 在父类初始化后又写入四舍五入的秒数。最后写回控制层的完整时间，
        // 避免画面仍显示 00:11 时，进度条已读成 00:12 且遗漏总时长。
        info.setContentDescription(getContentDescription());
        if (!isEnabled()) {
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
        super.onInitializeAccessibilityEvent(event);
        // 读屏调节后 Media3 另发选中事件。清除其中重复且与画面口径不同的时间。
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_SELECTED) {
            event.getText().clear();
            event.setContentDescription(getContentDescription());
        }
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        // 已知时长不代表可定位，旧节点也可能在片源能力变化后发来操作。
        if (!isEnabled() && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return false;
        return super.performAccessibilityAction(action, args);
    }
}
