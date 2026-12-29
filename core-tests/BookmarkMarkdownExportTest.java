import org.openleaf.reader.core.BookmarkMarkdownExport;

import java.util.Arrays;
import java.util.Collections;

public final class BookmarkMarkdownExportTest {
    public static void main(String[] args) {
        String md = BookmarkMarkdownExport.format(
                "三体\n第一部",
                "EPUB",
                Arrays.asList("1 · 科学边界 · 保存时第 3 页", "2 · 台球 · 保存时第 12 页"));
        assertTrue(md.startsWith("# 三体 第一部 — 书签\n"), "title sanitized");
        assertTrue(md.contains("- 格式：EPUB\n"), "format included");
        assertTrue(md.contains("- 书签数：2\n"), "count included");
        assertTrue(md.contains("1. 1 · 科学边界 · 保存时第 3 页\n"), "first item");
        assertTrue(md.contains("2. 2 · 台球 · 保存时第 12 页\n"), "second item");

        String empty = BookmarkMarkdownExport.format("", "PDF", Collections.emptyList());
        assertTrue(empty.startsWith("# 未命名书籍 — 书签\n"), "fallback title");
        assertTrue(empty.contains("（暂无书签）\n"), "empty notice");

        String name = BookmarkMarkdownExport.suggestedFileName("A/B:C*D?\"<E>");
        assertTrue("A_B_C_D___E_-书签.md".equals(name), "safe filename: " + name);
        assertTrue("openleaf-书签.md".equals(BookmarkMarkdownExport.suggestedFileName("   ")), "blank filename");

        System.out.println("BookmarkMarkdownExportTest: 9 checks passed");
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
