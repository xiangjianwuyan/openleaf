/**
 * 文件名：ComicFolderGroupingTest.java
 * 所属模块：core-tests / 图片目录
 * 文件职责：防止嵌套章节误拆、数字同值目录误合并。
 */
import org.openleaf.reader.core.ComicFolderGrouping;

import java.util.Arrays;
import java.util.List;

/** 验证图片目录作为单本漫画的归组边界，尤其防止把章节目录拆成独立漫画。 */
public final class ComicFolderGroupingTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // 同一棵树可从批量切换为单本；大小按各自范围计算，章节不能再单独出现。
        ComicFolderGrouping tree = new ComicFolderGrouping();
        for (String path : List.of(".hidden/1.jpg", "__MACOSX/2.jpg", "../3.jpg", "说明.txt"))
            tree.add(path, 100);
        check(tree.isEmpty() && tree.children().isEmpty(), "隐藏、不安全或非图片文件不形成漫画");
        tree.add("卷10/1.jpg", 10);
        tree.add("卷2/10.jpg", 2);
        tree.add("卷2/卷一/2.jpg", 4);
        check(!tree.isEmpty() && !tree.hasRootImages(), "没有根目录页图时默认按子目录分册");
        check(List.copyOf(tree.children()).equals(Arrays.asList("卷2", "卷10")), "一级目录自然序且不拆章节");
        check(tree.sizeOf("") == 16 && tree.sizeOf("卷2") == 6, "整本大小应含嵌套章节");
        tree.add("cover.png", 3);
        check(tree.hasRootImages() && tree.sizeOf("") == 19 && tree.sizeOf("卷10") == 10,
                "根目录有图时默认合并，拆分后散图不计入任何子目录");
        tree.add("卷10/2.jpg", -1);
        check(tree.sizeOf("") == -1 && tree.sizeOf("卷10") == -1 && tree.sizeOf("卷2") == 6,
                "未知大小不能污染同级目录或被后续页覆盖");
        ComicFolderGrouping ties = new ComicFolderGrouping();
        ties.add("01/1.jpe", Long.MAX_VALUE);
        ties.add("1/2.jpg", 1);
        check(ties.children().size() == 2 && ties.sizeOf("") == -1, "数字同值目录不合并，总大小溢出按未知处理");
        ComicFolderGrouping flat = new ComicFolderGrouping();
        flat.add("1.jpg", 1);
        check(flat.hasRootImages() && flat.children().isEmpty(), "只有根目录页图时没有分册选项");
        System.out.println("PASS ComicFolderGroupingTest");
    }
}
