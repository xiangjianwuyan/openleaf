/**
 * 文件名：VeneraComicsFormatTest.java
 * 所属模块：core-tests / 漫画导入
 * 文件职责：验证归档分类、路径和跨层共享容量限制。
 */
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.VeneraComicsFormat;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 验证 Venera `.venera_comics` 包名、路径穿越和漫画根目录契约。 */
public final class VeneraComicsFormatTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) throws IOException {
        check(VeneraComicsFormat.isBundleName("backup.VENERA_COMICS"), "扩展名应大小写不敏感");
        check(VeneraComicsFormat.safeArchiveEntry("comics/id_1/meta.json"), "普通相对路径应通过");
        check(!VeneraComicsFormat.safeArchiveEntry("../meta.json"), "父目录越界应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("/absolute/page.jpg"), "绝对路径应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("C:/page.jpg"), "盘符路径应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("chapter\\page.jpg"), "反斜杠路径应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("chapter/\u0000page.jpg"), "NUL 路径应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("chapter/CON.txt"), "Windows 保留名应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("chapter/page.jpg "), "尾随空格应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry("chapter/page./x.jpg"), "尾随点应拒绝");
        check(!VeneraComicsFormat.safeArchiveEntry(String.join("/", java.util.Collections.nCopies(33, "x"))),
                "过深路径应拒绝");
        check(!VeneraComicsFormat.safeComponent("id/escape"), "漫画 ID 不得携带路径");
        check(!VeneraComicsFormat.safeComponent("NUL"), "漫画 ID 不得使用 Windows 保留名");
        check("comic-id_7".equals(VeneraComicsFormat.comicDirectory("comic-id", 7)),
                "漫画目录名应稳定");
        check("local_book_-7".equals(VeneraComicsFormat.comicDirectory("local_book", -7)),
                "下划线是 ID 的一部分");
        // 只信任同来源的包内文件引用，不能把借用的网络封面或伪造路径当作本地文件。
        String ref = "collection://my_1-A.PNG";
        for (String key : List.of("local", "Unknown:0")) {
            check("collection_covers/my_1-A.PNG".equals(VeneraComicsFormat.customCoverPath(ref, key, 0)),
                    "本地封面保持原名：" + key);
        }
        check(VeneraComicsFormat.customCoverPath(ref, "Unknown:-7", -7) != null, "未知来源保留带符号的类型");
        check(VeneraComicsFormat.customCoverPath(ref, "mangadex", 420737007) != null, "插件键按 Dart VM 的来源编号匹配");
        for (String key : List.of("local", "Unknown:0", "Unknown:bad", "mangadex", "")) {
            check(VeneraComicsFormat.customCoverPath(ref, key, -7) == null, "不能套用其他来源的封面：" + key);
        }
        for (String bad : List.of("https://a.png", "collection://../a.png", "collection://a\\b.png",
                "collection://a.png.exe", "collection://a.svg", "collection://a.png\n",
                "collection://" + "x".repeat(197) + ".png")) {
            check(VeneraComicsFormat.customCoverPath(bad, "local", 0) == null, "应忽略非法引用：" + bad);
        }
        check(VeneraComicsFormat.collectionMembers(List.of("10.cbz", "2.CBZ", ".DS_Store"))
                .equals(List.of("2.CBZ", "10.cbz")), "根目录合集自然序");
        boolean conflict = false;
        try {
            VeneraComicsFormat.collectionMembers(List.of("Book.cbz", "book.CBZ"));
        } catch (IOException expected) {
            conflict = true;
        }
        check(conflict, "大小写冲突的合集文件应拒绝");
        check(VeneraComicsFormat.collectionMembers(List.of("卷/1.cbz", "__MACOSX/卷/a", "卷/2.cbz"))
                .equals(List.of("卷/1.cbz", "卷/2.cbz")), "共同外层目录应识别");
        for (List<String> single : List.of(List.of("01/1.cbz", "02/2.cbz"),
                List.of("卷/1.cbz", "正文.jpg"), List.of("a/b/c.cbz"), List.of("1.cbz", "a/2.cbz"))) {
            check(VeneraComicsFormat.collectionMembers(single).isEmpty(), "不能拆分：" + single);
        }
        // 同一批图片用普通入口必须仍为单本；只有显式分册才剥去外壳并按书根分组。
        List<String> wrapped = List.of("合集/书10/1.jpg", "合集/书2/章2/1.png",
                "合集/书2/章1/1.png", "__MACOSX/._1.png", ".隐藏.png", "说明.txt");
        check(VeneraComicsFormat.collectionMembers(wrapped).isEmpty(), "普通入口不能误拆章节");
        var books = VeneraComicsFormat.imageFolders(wrapped);
        check(new ArrayList<>(books.keySet()).equals(List.of("合集/书2", "合集/书10")), "分册应保留书根并按自然序排列");
        check(books.get("合集/书2").containsAll(List.of("章1/1.png", "章2/1.png")), "章节路径应相对于书根");
        check(VeneraComicsFormat.imageFolders(List.of("甲/1.png","乙/一/1.png")).size() == 2, "无外壳时按一级分册");
        check(VeneraComicsFormat.imageFolders(List.of("甲/cover.png", "甲/一/1.png", "甲/二/1.png"))
                .keySet().equals(Set.of("甲")), "带封面书根必须保留");
        // 同一层目录既可以是书名也可以是章名。单个子目录也有两种可能的书名和书目。
        List<String> ambiguous = List.of("外/章10/1.png", "外/章2/1.png", "外/章2/cover.png",
                "外/metadata.json", "__MACOSX/._1.png", "说明.txt");
        var whole = VeneraComicsFormat.imageFolders(ambiguous, (outer, titles) -> {
            check(outer.equals("外") && titles.equals(List.of("章2", "章10")), "预览应按自然序显示子目录");
            return true;
        });
        check(whole.equals(Map.of("外", List.of("章10/1.png", "章2/1.png", "章2/cover.png"))),
                "合为一本应保留所有图片相对路径");
        check(VeneraComicsFormat.imageFolders(ambiguous, (outer, titles) -> false)
                .equals(VeneraComicsFormat.imageFolders(ambiguous)), "选择分册沿用原有指纹");
        check(VeneraComicsFormat.imageFolders(List.of("书/卷/页.png"), (outer, titles) -> true)
                .containsKey("书"), "仅一卷时仍可使用外层书名");
        // 与 Next 一致：只有独立封面的目录不是一本可读的漫画，预览和实际分册必须一致。
        var split = VeneraComicsFormat.imageFolders(List.of("外/甲/1.png", "外/乙/Cover.png"), (outer, titles) -> {
            check(titles.equals(List.of("甲")), "封面目录不应计入预览");
            return false;
        });
        check(split.keySet().equals(Set.of("外/甲")), "不能把仅有封面的目录计为失败的一本");
        // 每本固定写一份 JSON；外层 XML 也要随整本写出，不能给用户一个选了就会超限的选项。
        List<String> full = new ArrayList<>();
        for (int i = 1; i < ComicFlow.MAX_ENTRIES; i++) full.add("外/" + (i % 2) + "/" + i + ".png");
        check(VeneraComicsFormat.imageFolders(full, (outer, titles) -> true).size() == 1, "只留一个清单位仍可合并");
        full.add("外/COMICINFO.XML");
        check(VeneraComicsFormat.imageFolders(full, (outer, titles) -> {
            throw new AssertionError("合并时还需预留 XML 条目");
        }).size() == 2, "整本超限仍能逐册导入");
        for (List<String> clear : List.of(wrapped, List.of("甲/1.png", "乙/2.png"),
                List.of("甲/cover.png", "甲/卷/1.png"), List.of("甲/卷/cover.png"))) {
            VeneraComicsFormat.imageFolders(clear, (outer, titles) -> {
                throw new AssertionError("无歧义或缺少正文时不应询问：" + clear);
            });
        }
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i <= VeneraComicsFormat.MAX_COMICS; i++) tooMany.add(i + "/1.png");
        for (List<String> bad : List.of(List.of("1.png", "书/2.png"), List.of("书/2.png", "附件.CBZ"),
                List.of("书/../2.png"), List.of("说明.txt"), tooMany)) {
            try {
                VeneraComicsFormat.imageFolders(bad);
                throw new AssertionError("不应接受不完整或超限的分册：" + bad.get(0));
            } catch (IOException expected) {
                check(!expected.getMessage().isEmpty(), "应告知拒绝分册的原因");
            }
        }
        for (String archive : List.of("book/inner.rar", "book/inner.7z", "book/inner.tar")) {
            try {
                VeneraComicsFormat.imageFolders(List.of("book/1.png", archive));
                throw new AssertionError("图片合集不应静默忽略嵌套归档：" + archive);
            } catch (IOException expected) {
                check(expected.getMessage().contains("压缩包"), "嵌套归档应给出明确原因");
            }
        }
        List<String> ids = List.of("z/9", "未下载", "a");
        Set<String> downloaded = Set.of("a", "z/9");
        Map<String, List<String>> chapters = VeneraComicsFormat.offlineChapters(
                List.of("a/1.png", "z_9/2.png", "z_9/10.png"), ids, downloaded);
        check(new ArrayList<>(chapters.keySet()).equals(List.of("z/9", "a")), "按原目录章序跳过未下载章");
        check(chapters.get("z/9").equals(List.of("z_9/2.png", "z_9/10.png")), "章内自然序不变");
        for (String extra : List.of("loose.png", "new/1.png", "a/sub/2.png")) {
            check(VeneraComicsFormat.offlineChapters(List.of("a/1.png", "z_9/2.png", extra), ids, downloaded)
                    .isEmpty(), "存在无法归属的正文不得部分转换：" + extra);
        }
        VeneraComicsFormat.Budget limits = new VeneraComicsFormat.Budget();
        limits.reserve(1024);
        limits.reserve(VeneraComicsFormat.MAX_ARCHIVE_BYTES - 1024);
        try {
            limits.reserve(1);
            throw new AssertionError("外层和内层的字节数必须累计");
        } catch (IOException expected) {
            check(expected.getMessage().contains("累计"), "错误原因应明确");
        }
        System.out.println("PASS VeneraComicsFormatTest");
    }
}
