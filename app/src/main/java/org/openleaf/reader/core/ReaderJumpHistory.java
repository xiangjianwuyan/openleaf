/**
 * 文件名：ReaderJumpHistory.java
 * 所属模块：Android / reader.core
 * 文件职责：统一纯文字和图文阅读器在一次阅读会话中的后退、前进及分支规则。
 */
package org.openleaf.reader.core;

import java.util.ArrayDeque;

/** 只管理跳转顺序。宿主负责保存格式专属的视口快照，并在排版确认后提交。 */
public final class ReaderJumpHistory<T> {
    public enum Move { NEW, BACK, FORWARD }

    private final ArrayDeque<T> back = new ArrayDeque<>();
    private final ArrayDeque<T> forward = new ArrayDeque<>();
    private final int limit;

    /** 容量按方向独立限制，满时丢弃最远的位置。 */
    public ReaderJumpHistory(int limit) {
        if (limit < 1) throw new IllegalArgumentException("历史容量必须为正数");
        this.limit = limit;
    }

    public int backCount() { return back.size(); }
    public int forwardCount() { return forward.size(); }

    /** 仅读取目标。新跳转由宿主提供目标；读取失败、取消或过期时不消费记录。 */
    public T target(Move move) {
        return switch (move) {
            case BACK -> back.peek();
            case FORWARD -> forward.peek();
            case NEW -> null;
        };
    }

    /**
     * 仅在本次目标成功显示后调用。普通翻页可能已走回历史目标，此时只消费该条，
     * 不把相同视口压回对向栈。原地新跳转保留已有前进分支。
     */
    public void commit(Move move, T source, boolean changed) {
        // 没有可靠的来源快照就无法构造可回退的位置。保留待回放目标，
        // 让宿主后续重试，而不是在异步失败或过期回调中悄悄丢失历史。
        if (source == null) return;
        if (move != Move.NEW) {
            ArrayDeque<T> from = move == Move.BACK ? back : forward;
            if (from.poll() == null) return;
        }
        if (!changed) return;
        ArrayDeque<T> to = move == Move.BACK ? forward : back;
        if (to.size() == limit) to.removeLast();
        to.push(source);
        if (move == Move.NEW) forward.clear();
    }

    /** 换书或重建目录后，旧章节坐标不能再回放。 */
    public void clear() {
        back.clear();
        forward.clear();
    }
}
