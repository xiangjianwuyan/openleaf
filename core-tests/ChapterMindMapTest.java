import org.openleaf.reader.core.ChapterMindMap;

public class ChapterMindMapTest {
    public static void main(String[] args) {
        String sample = "第一章 启程\n\n清晨的雾气笼罩着山谷，主角收拾好行囊踏上旅途。他在路口遇到了一位神秘的老人，老人递给他一张泛黄的地图。地图上标记着三处遗迹，每一处都隐藏着古老的秘密。";
        String md = ChapterMindMap.buildLocalMarkdown("测试小说", "第一章 启程", sample);
        if (!md.startsWith("# 第一章 启程")) throw new AssertionError("missing h1 chapter title");
        if (!md.contains("## 核心要点")) throw new AssertionError("missing core points heading");
        if (!md.contains("本地离线提取")) throw new AssertionError("missing offline mode marker");
        String tree = ChapterMindMap.toTreePreview(md);
        if (!tree.contains("【第一章 启程】") || !tree.contains("◆ 核心要点")) {
            throw new AssertionError("tree preview formatting mismatch: " + tree);
        }
        System.out.println("ChapterMindMapTest PASS");
    }
}
