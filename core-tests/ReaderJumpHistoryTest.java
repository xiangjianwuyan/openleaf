/**
 * 文件名：ReaderJumpHistoryTest.java
 * 所属模块：纯 JVM 阅读器回归
 * 文件职责：验证异步定位、普通翻页和连续显式跳转交错时的历史分支与容量。
 */
package org.openleaf.reader.core;

import static org.openleaf.reader.core.ReaderJumpHistory.Move.*;

public final class ReaderJumpHistoryTest {
    public static void main(String[] args) {
        ReaderJumpHistory<String> history = new ReaderJumpHistory<>(2);
        history.commit(NEW, "起点", true);
        history.commit(NEW, "目录", true);
        history.commit(NEW, "书签", true);
        // 第一次尝试加载失败，不提交；重试仍能返回书签，再返回目录。
        check("书签".equals(history.target(BACK)), "最近的来源是书签");
        check("书签".equals(history.target(BACK)) && history.forwardCount() == 0, "失败不能消费历史");
        history.commit(BACK, "标注", true);
        check("目录".equals(history.target(BACK)) && "标注".equals(history.target(FORWARD)), "退回书签");
        history.commit(BACK, "书签", true);
        check(history.backCount() == 0 && history.forwardCount() == 2, "只淘汰最远的起点");
        history.commit(NEW, "目录", false);
        check("书签".equals(history.target(FORWARD)), "原地选择保留前进");
        history.commit(FORWARD, "目录", true);
        check("标注".equals(history.target(FORWARD)) && "目录".equals(history.target(BACK)), "逐级前进");
        // 已通过普通翻页走回目录，后退不应再制造一条指向目录的前进记录。
        history.commit(BACK, "目录", false);
        check(history.backCount() == 0 && history.forwardCount() == 1, "同一视口不重复入栈");
        history.commit(NEW, "目录", true);
        check(history.forwardCount() == 0 && history.backCount() == 1, "新分支切断旧前进");
        // 异步回调没有拿到稳定来源时，不能先消费待回放目标；后续重试仍应回到同一位置。
        history.commit(BACK, null, true);
        check("目录".equals(history.target(BACK)) && history.forwardCount() == 0,
                "缺少来源快照不能消费后退目标");
        history.clear();
        check(history.target(BACK) == null && history.target(FORWARD) == null, "重建索引后清空");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
