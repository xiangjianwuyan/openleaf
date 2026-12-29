package org.openleaf.reader;

import org.openleaf.reader.core.BookSearch;
import org.openleaf.reader.core.DisplayReplacements;
import org.openleaf.reader.core.ParagraphReflow;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.UnderlineSpan;

import java.util.List;

/**
 * P1-4 显示层编排薄类：把"原文 → reflow → 简繁转换(1:1) → mapSpan 映射 → 设 span → setText"
 * 集中到一处，便于 QA 验证顺序。仍由 ReaderActivity.applySearchHighlights() 唯一调用。
 *
 * <p>关闭态（reflowEnabled=false）完全走 0.27.0 原路径：displayText=原 String、恒等坐标，
 * 因此渲染逐字一致。所有偏移映射只改显示坐标，绝不回写 Anchor / Hit / DB / 缓存。</p>
 */
final class ReflowUi {
    private static final int HIT_ACTIVE_BG = 0xFFFFB347;
    private static final int HIT_BG = 0xFFFFE6A3;
    private static final int HIT_ACTIVE_FG = 0xFF672500;
    private static final int HIT_FG = 0xFF502E12;

    private ReflowUi() { }

    /**
     * 渲染当前章文本。indentPx 由调用方按 style.indentChars()*fontSize 换算为像素；
     * 传 0 表示不叠加首行缩进。records / hits 可为空列表，按 chapter 过滤。
     */
    static DisplayReplacements.Result project(String original, boolean merge,
            boolean collapse, boolean top, List<DisplayReplacements.Rule> rules) {
        if (!merge && !collapse && !top)
            return DisplayReplacements.apply(original, null, original.length(), rules);        ParagraphReflow.Result reflowed = ParagraphReflow.reflow(original, merge, collapse, true, top);
        return DisplayReplacements.apply(reflowed.displayText, reflowed.map,
                original.length(), rules);
    }

    /** Applies paragraph spans without inserting characters or moving source offsets. */
    static void addFirstLineIndent(SpannableString text, int indentPx) {
        if (indentPx <= 0 || text.length() == 0) return;
        boolean[] existing = ParagraphReflow.indentDecisions(text.toString());
        int start = 0;
        int paragraph = 0;
        for (int end = 0; end <= text.length(); end++) {
            if (end < text.length() && text.charAt(end) != '\n') continue;
            if (end > start && !existing[paragraph]) {
                int spanEnd = end < text.length() ? end + 1 : end;
                text.setSpan(new LeadingMarginSpan.Standard(indentPx, 0), start,
                        spanEnd, Spanned.SPAN_PARAGRAPH);
            }
            start = end + 1;
            paragraph++;
        }
    }

    static SpannableString renderWithReflow(DisplayReplacements.Result projection,
                                            int convertMode, int indentPx,
                                            List<AnnotationStore.Record> records,
                                            List<BookSearch.Hit> hits,
                                            int chapter, int activeMatch) {
        String display = projection.text;
        String converted = ChineseConverter.convert(display, convertMode);
        if (converted == null || converted.length() != display.length()) converted = display;
        SpannableString marked = new SpannableString(converted);

        addFirstLineIndent(marked, indentPx);

        // 标注 span：原文锚点 → 显示坐标（关闭态恒等，仅做 0.27.0 同款 clamp）
        if (records != null) {
            for (AnnotationStore.Record record : records) {
                // 书签也存放在同一张表，但只负责导航；不能在正文中伪装成高亮。
                if (!AnnotationStore.isContentAnnotation(record) || record.anchor.chapter != chapter) continue;
                int[] span = projection.displaySpan(record.anchor.start, record.anchor.end);
                int start = span[0], end = span[1];
                if (end <= start) continue;
                if (AnnotationStore.STYLE_UNDERLINE.equals(record.style))
                    marked.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                else if (AnnotationStore.STYLE_STRIKE.equals(record.style))
                    marked.setSpan(new StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                else
                    marked.setSpan(new BackgroundColorSpan(record.color), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        // 搜索 span：Hit.matchStarts/matchEnds 也是原文偏移，统一走 mapSpan
        if (hits != null) {
            for (int i = 0; i < hits.size(); i++) {
                BookSearch.Hit hit = hits.get(i);
                if (hit == null || hit.chapter != chapter) continue;
                boolean active = i == activeMatch;
                for (int k = 0; k < hit.matchStarts.length; k++) {
                    int[] span = projection.displaySpan(hit.matchStarts[k], hit.matchEnds[k]);
                    int start = span[0], end = span[1];
                    if (end <= start) continue;
                    marked.setSpan(new BackgroundColorSpan(active ? HIT_ACTIVE_BG : HIT_BG),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    marked.setSpan(new ForegroundColorSpan(active ? HIT_ACTIVE_FG : HIT_FG),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        return marked;
    }

}
