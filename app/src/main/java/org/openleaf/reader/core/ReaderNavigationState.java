package org.openleaf.reader.core;

/**
 * 文件名：ReaderNavigationState.java
 * 所属模块：Android / reader.core
 * 文件职责：以同一时刻的阅读位置和历史栈状态计算六个导航动作的可用性。
 *
 * <p>该类不访问 Android View。分页模式传入实际页索引和页数，滚动模式传入
 * {@code localPageIndex=-1/localPageCount=0}，并用两个滚动能力表示上一屏和下一屏。
 * 这样双箭头（跨章）与单箭头（章内页/屏）不会再共用一个方向布尔值。</p>
 */
public final class ReaderNavigationState {
    private final boolean ready;
    private final boolean busy;
    private final int chapterIndex;
    private final int chapterCount;
    private final int localPageIndex;
    private final int localPageCount;
    private final boolean canScrollPrevious;
    private final boolean canScrollNext;
    private final boolean canBack;
    private final boolean canForward;

    private ReaderNavigationState(boolean ready, boolean busy, int chapterIndex, int chapterCount,
                                  int localPageIndex, int localPageCount,
                                  boolean canScrollPrevious, boolean canScrollNext,
                                  boolean canBack, boolean canForward) {
        this.ready = ready;
        this.busy = busy;
        this.chapterIndex = chapterIndex;
        this.chapterCount = chapterCount;
        this.localPageIndex = localPageIndex;
        this.localPageCount = localPageCount;
        this.canScrollPrevious = canScrollPrevious;
        this.canScrollNext = canScrollNext;
        this.canBack = canBack;
        this.canForward = canForward;
    }

    /** 显示值可归一化，但不能把重排期间过期的章页索引当成有效落点。 */
    public static ReaderNavigationState of(boolean ready, boolean busy,
                                           int chapterIndex, int chapterCount,
                                           int localPageIndex, int localPageCount,
                                           boolean canScrollPrevious, boolean canScrollNext,
                                           boolean canBack, boolean canForward) {
        int count = Math.max(0, chapterCount);
        int chapter = count == 0 ? 0 : Math.max(0, Math.min(count - 1, chapterIndex));
        int pages = Math.max(0, localPageCount);
        int page = pages == 0 ? -1 : Math.max(0, Math.min(pages - 1, localPageIndex));
        boolean validChapter = chapterIndex >= 0 && chapterIndex < count;
        boolean validPage = localPageCount == 0 ? localPageIndex == -1
                : localPageIndex >= 0 && localPageIndex < localPageCount;
        return new ReaderNavigationState(ready && validChapter && validPage, busy, chapter, count, page, pages,
                canScrollPrevious, canScrollNext, canBack, canForward);
    }

    private boolean active() {
        return ready && !busy && chapterCount > 0;
    }

    public boolean canPreviousChapter() {
        return active() && chapterIndex > 0;
    }

    public boolean canNextChapter() {
        return active() && chapterIndex + 1 < chapterCount;
    }

    public boolean canPreviousPage() {
        if (!active()) return false;
        boolean local = localPageCount > 0 ? localPageIndex > 0 : canScrollPrevious;
        return local || canPreviousChapter();
    }

    public boolean canNextPage() {
        if (!active()) return false;
        boolean local = localPageCount > 0 ? localPageIndex + 1 < localPageCount : canScrollNext;
        return local || canNextChapter();
    }

    public boolean canJumpBack() {
        return active() && canBack;
    }

    public boolean canJumpForward() {
        return active() && canForward;
    }

    public int chapterIndex() { return chapterIndex; }
    public int chapterCount() { return chapterCount; }
    public int localPageIndex() { return localPageIndex; }
    public int localPageCount() { return localPageCount; }

    /** 只有实际存在另一页、屏或章节时才允许定位，历史按钮单独判定。 */
    public boolean canSeek() {
        return canPreviousPage() || canNextPage();
    }

    /** 单章单页或正文不满一屏时，显示当前位置但不提供空跳转。 */
    public boolean isReadOnlyPosition() {
        return active() && !canSeek();
    }
}
