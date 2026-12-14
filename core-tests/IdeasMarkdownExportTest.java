import org.openleaf.reader.core.IdeasMarkdownExport;

import java.util.Arrays;
import java.util.Collections;

public final class IdeasMarkdownExportTest {
    public static void main(String[] args) {
        String empty = IdeasMarkdownExport.render(Collections.emptyList());
        if (!empty.contains("# OpenLeaf 阅读想法") || !empty.contains("暂无想法")) {
            throw new AssertionError("empty render mismatch: " + empty);
        }

        IdeasMarkdownExport.Entry e1 = new IdeasMarkdownExport.Entry(
                "我", "测试书籍\n副标题", "第一行思考\r\n第二行补充", "12-03 09:20");
        IdeasMarkdownExport.Entry e2 = new IdeasMarkdownExport.Entry(
                null, "", "", null);
        String md = IdeasMarkdownExport.render(Arrays.asList(e1, e2));
        if (!md.contains("共 2 条")) throw new AssertionError("count missing");
        if (!md.contains("## 1. 测试书籍 副标题")) throw new AssertionError("title sanitize failed: " + md);
        if (!md.contains("- 记录者：我 · 12-03 09:20")) throw new AssertionError("meta missing: " + md);
        if (!md.contains("> 第一行思考\n> 第二行补充\n")) throw new AssertionError("multiline quote failed: " + md);
        if (!md.contains("## 2. 未关联书籍") || !md.contains("（无正文）")) {
            throw new AssertionError("fallback missing: " + md);
        }
        System.out.println("IdeasMarkdownExportTest: 6 checks passed");
    }
}
