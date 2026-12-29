/**
 * 文件名：ComicArchiveCoverTest.java
 * 所属模块：core-tests / 漫画页索引
 * 文件职责：区分独立封面和普通正文页，验证共同目录判定的边界。
 */
import org.openleaf.reader.core.ComicFlow;
import java.util.Arrays;
import java.util.List;

public final class ComicArchiveCoverTest {
    public static void main(String[] args) throws Exception {
        List<String> venera = Arrays.asList("10.png", "cover.PNG", "2.webp", "metadata.json",
                "ComicInfo.xml", "../cover.jpg");
        ComicFlow.ComicMeta indexed = ComicFlow.metaFrom(venera);
        same(2, indexed.pageCount);
        same("cover.PNG", indexed.coverEntry);
        same(Arrays.asList("2.webp", "10.png"), ComicFlow.imagePages(venera));
        // Next 的页码按文件名确定，不能随中央目录和本地文件头的枚举顺序变化。
        for (List<String> entries : List.of(List.of("1.png", "01.png", "10.png", "2.png"),
                List.of("2.png", "10.png", "01.png", "1.png"))) {
            same(List.of("01.png", "1.png", "2.png", "10.png"), ComicFlow.imagePages(entries));
            same("01.png", ComicFlow.metaFrom(entries).coverEntry);
        }
        ComicFlow.ComicMeta normal = ComicFlow.metaFrom(Arrays.asList("10.png", "2.png", "cover.jpg"));
        same(3, normal.pageCount);
        same("2.png", normal.coverEntry);
        same("cover.jpg", ComicFlow.metaFrom(Arrays.asList("cover.jpg", "ComicInfo.xml")).coverEntry);
        // 隐藏的系统缩略图不能干扰单一目录；散页、兄弟目录和过深目录都不提升清单。
        List<String> wrapped = Arrays.asList("包/Metadata.JSON", "包/cover.jpg", "包/1.png",
                "__MACOSX/包/._1.png", "包/.thumb.png");
        same("包/cover.jpg", ComicFlow.metaFrom(wrapped).coverEntry);
        same(List.of("包/1.png"), ComicFlow.imagePages(wrapped));
        for (String extra : List.of("另一本/1.jpg", "散页.jpg", "说明.txt")) {
            same(3 - (extra.endsWith(".txt") ? 1 : 0), ComicFlow.imagePages(
                    List.of("包/metadata.json", "包/cover.jpg", "包/1.png", extra)).size());
        }
        same(2, ComicFlow.imagePages(List.of("包/卷/metadata.json", "包/卷/cover.jpg", "包/卷/1.png")).size());
        // 有标记的书根与章目录各自识别独立封面；只有封面的目录不形成章节，也不能抢占首章封面。
        List<String> chapters = List.of("包/metadata.json", "包/1/cover.jpg", "包/10/cover.png",
                "包/10/1.jpg", "包/2/COVER.webp", "包/2/1.jpg", "包/2/cover.extra.jpg");
        same(List.of("包/2/1.jpg", "包/2/cover.extra.jpg", "包/10/1.jpg"), ComicFlow.imagePages(chapters));
        same("包/2/COVER.webp", ComicFlow.metaFrom(chapters).coverEntry);
        same(3, ComicFlow.metaFrom(chapters).pageCount);
        List<String> covers = List.of("metadata.json", "cover.webp", "cover.jpg", "2/cover.png", "2/p.jpg");
        same("cover.jpg", ComicFlow.metaFrom(covers).coverEntry);
        same(List.of("2/p.jpg"), ComicFlow.imagePages(covers));
        same("2/p.jpg", ComicFlow.metaFrom(List.of("metadata.json", "10/cover.jpg", "10/p.jpg", "2/p.jpg")).coverEntry);
        same(List.of("2/cover.png", "2/p.jpg"), ComicFlow.imagePages(List.of("2/cover.png", "2/p.jpg")));
        same(List.of("卷/2/cover.jpg"), ComicFlow.imagePages(List.of("metadata.json", "卷/2/cover.jpg")));
        try {
            ComicFlow.imagePages(List.of("metadata.json", "cover.jpg", "第1话/cover.png"));
            throw new AssertionError("只有封面的漫画不应入库");
        } catch (java.io.IOException expected) {
            same("未找到可用图片页", expected.getMessage());
        }
        System.out.println("PASS: comic archive cover checks");
    }

    private static void same(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected=" + expected + " actual=" + actual);
    }
}
