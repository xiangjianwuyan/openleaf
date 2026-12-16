import org.openleaf.reader.core.TextChapterHeadings;

/** No Android or third-party dependencies. Exercises discovery, not book-order reconstruction. */
public final class TextChapterHeadingsTest {
    private static int checks;

    private static void expect(boolean expected, boolean isolated, String... lines) {
        for (String line : lines) {
            boolean actual = TextChapterHeadings.isHeading(line, isolated);
            if (actual != expected) throw new AssertionError("Unexpected classification for " + line
                    + " (isolated=" + isolated + "): " + actual);
            checks++;
        }
    }

    public static void main(String[] args) {
        expect(true, false, "第１２章　月下归来", "第十二节", "第兩百零一回：远方的风", "第四卷：启程",
                "第廿三章　再会", "第壹佰貳拾章 星夜", "章3 · 小镇", "【第一话】远方", "【第一话】 远方", "【第一话】",
                "[第３章]：秘密", "（第二幕：重逢）", "第３話 闇の入口", "巻三 出発", "제 2장 돌아온 밤",
                "Chapter 10 — Next Steps", "CHAPTER V: FIRST LIGHT", "Chapter Two", "Chapter twenty-one — Home",
                "Part II", "Section 1.2: Methods", "Episode #03: April", "VOL. 7", "Act 3.", "Appendix A",
                "Prologue", "尾聲", "番外二", "後記", "附录", "\uFEFF  第一章　夜风\t",
                "# 一个无数字的 Markdown 章名", "### Chapter Ends ###", "## 开篇", "###### 尾注");
        expect(true, true, "第十二章归来", "序章：夜航", "后记 一封信", "Epilogue — Goodbye",
                "01. 初识", "1.2.3 内容", "００１ 启程", "二十、故事", "IV. Home");
        expect(false, false, "我们讨论第一章的内容。", "第一章讲述了雨夜里的故事", "第十二章归来",
                "1. 温习一遍", "IV. Home", "2.3 方法", "001 初识", "1、条目", "第一章。", "序章 一封信",
                "第一章\n第二章", "#标签", "# ###", "###", "###   ", "##no-space", "####### 七个井号");
        expect(false, true, "", "   \t　", null, "第八章的内容", "第八章中提到作者的源流", "第八章讲述了迷失的经过",
                "序章的内容是这样", "Chapter 4 introduces new material.", "Chapter Civil", "ChapterXylophone", "chocolate II",
                "1.2.3", "1. 20", "12:30 开会", "1. https://example.invalid/path", "1. 接下来继续阅读。", "没有结构记号的短句");
        expect(true, false, "卷一", "章一 风起", "Chapter xiv: Home", "Volume XXI");
        expect(true, true, "【雨夜归来】");
        expect(false, false, "【雨夜归来】", "第一章：", "Chapter IV —");
        expect(false, true, "第十二章已经读完了", "第十二章 已经读完了", "第十二章 新旅程，",
                "【重要提示】", "【目录】", "【夜雨，】", "IIX. Invalid", "Episode IIX");
        expect(false, false, "# " + new String(new char[520]).replace('\0', '长'));
        // 网文常见装饰前缀、卷名/分卷标签、括号后缀、讲/折/课、书名/直角引号装饰与扩展特殊章
        expect(true, false,
                "☆、第001章 初遇", "◆ 第12章 暗涌", "※ 第九回 问剑",
                "正文卷 第一章 初入江湖", "正文 第100章 终局", "VIP卷 第256章 决战",
                "作品相关 上架感言", "番外卷 番外一 归途",
                "第一章（上）", "第12章(1/2)", "第88章【求月票】", "第十二章 01",
                "第一折 游园惊梦", "第一讲 绪论", "第三课 导论",
                "「第一章」归来", "『第二回』风起", "〔第三章〕暗流",
                "自序", "最终章", "大结局", "完本感言", "人物表", "内容简介");
        expect(true, true,
                "「雨夜归来」", "『风起云涌』", "番外篇（上）", "自序：写给读者", "终篇 — 尾声");
        expect(false, false,
                "「雨夜归来」", "『风起云涌』", "正文卷 这是一段普通正文。", "☆、普通装饰句子不是章节");
        expect(false, true,
                "【求月票】", "【本章未完】", "「求订阅」", "『笔趣阁』", "第一章：   ", "正文卷");
        System.out.println("PASS: " + checks + " text chapter heading cases");
    }
}
