import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class ComicInfoTest {
    private static final String XML = "<ComicInfo><Title> 月 &amp; 星 </Title><Writer>甲</Writer>"
            + "<Penciller>乙</Penciller><Series>夜空</Series><Volume>2</Volume><Number>3.5</Number>"
            + "<Summary>第一行\n<![CDATA[第二行 <完>]]></Summary><Pages><Page><Title>忽略</Title></Page></Pages></ComicInfo>";
    private static int cases;

    public static void main(String[] args) throws Exception {
        fixture(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("\uFEFF" + XML)}, info -> {
            eq("月 & 星", info.titleOr("档名"));
            eq("甲", info.author);
            eq("系列：夜空 · 卷号：2 · 期号：3.5\n\n第一行\n第二行 <完>", info.description);
        });
        fixture(new String[]{"comicinfo.XML"}, new byte[][]{bytes("<ComicInfo><Penciller>乙</Penciller></ComicInfo>")}, info -> {
            eq("乙", info.author); eq("档名", info.titleOr("档名"));
        });
        // Next 会同时写入同名 Title 和 Series。不能把书名重复放进简介，也不能丢掉卷号。
        fixture(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<ComicInfo><Title>月</Title><Series>月</Series>"
                + "<Volume>2</Volume><Summary>序言</Summary></ComicInfo>")}, info ->
                eq("卷号：2\n\n序言", info.description));
        // Next 的 Notes 中章名本身可以包含冒号，页数必须独立与实际页表核对。
        fixture(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<ComicInfo><Genre>日常, 喜剧</Genre>"
                + "<Tags>单行本</Tags><PageCount>2</PageCount><Notes>Chapters: 上: 初遇: 1-1; 下: 2-2</Notes>"
                + "</ComicInfo>")}, info -> {
            eq(java.util.List.of("日常", "喜剧", "单行本"), info.tags());
            eq(2, info.chapterRanges(2).size());
            eq(true, info.chapterRanges(3).isEmpty());
        });
        ignored(new String[0], new byte[0][]);
        ignored(new String[]{"nested/ComicInfo.xml"}, new byte[][]{bytes(XML)});
        ignored(new String[]{"ComicInfo.xml", "comicinfo.xml"}, new byte[][]{bytes(XML), bytes(XML)});
        ignored(new String[]{"ComicInfo.xml"}, new byte[][]{bytes(XML + "<another/>")});
        ignored(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<other><Title>忽略</Title></other>")});
        ignored(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<!DOCTYPE ComicInfo [<!ENTITY a SYSTEM 'file:///not-allowed'>]>"
                + "<ComicInfo><Title>&a;</Title></ComicInfo>")});
        ignored(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<ComicInfo><Title>" + "x".repeat(262144) + "</Title></ComicInfo>")});
        ignored(new String[]{"ComicInfo.xml"}, new byte[][]{new byte[]{(byte) 0xc3, 0x28}});
        ignored(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<ComicInfo><Title>not retained</Title>" + "<x>".repeat(40) + "</x>".repeat(40) + "</ComicInfo>")});
        fixture(new String[]{"ComicInfo.xml"}, new byte[][]{bytes("<ComicInfo><Title>" + "字".repeat(4096)
                + "</Title><Summary>" + "字".repeat(9000) + "</Summary></ComicInfo>")}, info -> {
            eq("档名", info.titleOr("档名")); eq("", info.description);
        });
        System.out.println("ComicInfoTest: " + cases + " archive fixtures passed");
    }

    private static void ignored(String[] names, byte[][] contents) throws Exception {
        fixture(names, contents, info -> { eq("档名", info.titleOr("档名")); eq("", info.author); eq("", info.description); });
    }
    private static void fixture(String[] names, byte[][] contents, java.util.function.Consumer<ComicInfo> test) throws Exception {
        Path temp = Files.createTempFile("openleaf-comic-info-", ".cbz");
        try {
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(temp))) {
                entry(out, "10.jpg", new byte[]{10}); entry(out, "2.jpg", new byte[]{2});
                entry(out, "cover.jpg", new byte[]{3}); entry(out, "metadata.json", bytes("{}"));
                for (int i = 0; i < names.length; i++) entry(out, names[i], contents[i]);
            }
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                var all = Collections.list(zip.entries()).stream().map(ZipEntry::getName).toList();
                eq(java.util.List.of("2.jpg", "10.jpg"), ComicFlow.imagePages(all));
                eq("cover.jpg", ComicFlow.metaFrom(all).coverEntry);
                test.accept(ComicInfo.read(zip, all));
            }
            cases++;
        } finally { Files.deleteIfExists(temp); }
    }
    private static void entry(ZipOutputStream out, String name, byte[] bytes) throws Exception {
        out.putNextEntry(new ZipEntry(name)); out.write(bytes); out.closeEntry();
    }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected=" + expected + ", actual=" + actual);
    }
}
