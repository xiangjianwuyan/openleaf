/**
 * 文件名：ReaderJumpTarget.java
 * 所属模块：Android / reader.core
 * 文件职责：把精确跳转表单转换为唯一的跳转目标，供预览和提交共同使用。
 */
package org.openleaf.reader.core;

/** 章、页在输入时从 1 开始，传给阅读器时从 0 开始；-1 表示未指定该单位。 */
public final class ReaderJumpTarget {
    public final int chapter, page, percent;
    public final String error;

    private ReaderJumpTarget(int chapter, int page, int percent, String error) {
        this.chapter = chapter;
        this.page = page;
        this.percent = percent;
        this.error = error;
    }

    private static ReaderJumpTarget invalid(String message) {
        return new ReaderJumpTarget(-1, -1, -1, message);
    }

    /** 仅百分比允许零。空白与非法输入分开处理，防止超长数字被当成未填而误跳章首。 */
    private static int number(String text) {
        if (text.isEmpty()) return -1;
        try {
            int value = Integer.parseInt(text);
            return value >= 0 ? value : -2;
        } catch (NumberFormatException invalid) {
            return -2;
        }
    }

    /** 单填页码默认本章；跨章时目标的实际页数要等宿主排版完成才能确定。 */
    public static ReaderJumpTarget parse(String chapterText, String pageText, String percentText,
                                         ReaderNavigationState state, boolean percentAvailable) {
        int chapter = number(chapterText.trim());
        int page = number(pageText.trim());
        int percent = number(percentText.trim());
        if (!state.canSeek()) return invalid("当前位置暂不可跳转");
        if (percent != -1) {
            if (chapter != -1 || page != -1) return invalid("全书百分比请单独填写");
            if (!percentAvailable) return invalid("当前只能按章节跳转");
            if (percent < 0 || percent > 100) return invalid("请输入 0–100 的整数百分比");
            return new ReaderJumpTarget(-1, -1, percent, null);
        }
        if (chapter == -1 && page == -1) return invalid("请输入跳转目标");
        if (chapter == -1) chapter = state.chapterIndex() + 1;
        if (chapter < 1 || chapter > state.chapterCount())
            return invalid("章节范围为 1–" + state.chapterCount());
        if (page != -1) {
            if (state.localPageCount() == 0) return invalid("滚动模式不支持按页跳转");
            if (page < 1) return invalid("页码应为正整数");
            if (chapter - 1 == state.chapterIndex() && page > state.localPageCount())
                return invalid("本章页码范围为 1–" + state.localPageCount());
        }
        return new ReaderJumpTarget(chapter - 1, page == -1 ? -1 : page - 1, -1, null);
    }
}
