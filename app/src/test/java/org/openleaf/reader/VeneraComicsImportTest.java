/**
 * 文件名：VeneraComicsImportTest.java
 * 所属模块：Android / 漫画归档本地单测
 * 文件职责：使用真实 ZIP 和 JSON 验证逐本转换、损坏隔离、安全上限与取消清理。
 */
package org.openleaf.reader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import org.openleaf.reader.core.ComicZipNames;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/** 在 JVM 上即可覆盖从用户归档到待入库 CBZ 的完整字节流。 */
public final class VeneraComicsImportTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private static final String ROW = "{\"id\":\"a_b\",\"comicType\":-7,\"title\":\"A\",\"hasImages\":true}";
    private static final String MANIFEST = "{\"version\":1,\"exportedAt\":1,\"comics\":[" + ROW + "]}";
    private static final String ROOT = "comics/a_b_-7/";

    /** X 的原时间不是文件内容，只有合理的正整数毫秒值可交给书库，任何改动都不影响去重。 */
    @Test public void creationTimeIsPerBookAndOutsideFingerprint() throws Exception {
        byte[] previous = null;
        for (String time : List.of("1700000000000", "null", "-1", "0", "\"1700000000000\"", "1.5", "9223372036854775807")) {
            String meta = ROW.replace("}", ",\"createdAt\":" + time + "}");
            try (ZipFile archive = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta, ROOT + "1.png", "p"))) {
                var source = new VeneraComicsImport(archive, true, () -> {});
                var book = source.comics.get(0);
                byte[] bytes = Files.readAllBytes(source.extractComic(tmp.newFolder(), book).toPath());
                assertEquals(time.equals("1700000000000") ? 1700000000000L : 0L, book.createdAt);
                if (previous != null) assertArrayEquals(previous, bytes);
                previous = bytes;
            }
        }
    }

    /** Next 导出的根 OPF、独立封面和 NCX 目录应能由实际 CBZ 阅读路径还原，章名重复也不能覆盖页。 */
    @Test public void epubConversionKeepsNcxAndOriginalImages() throws Exception {
        File source = tmp.newFile("input.epub");
        String opf = "<package><metadata><title>画册 &amp; 续</title><creator>作者</creator></metadata><manifest>"
                + "<item id='cover' href='OEBPS/cover.jpg' media-type='image/jpeg' properties='cover-image'/>"
                + "<item id='a' href='OEBPS/0.html' media-type='application/xhtml+xml'/>"
                + "<item id='b' href='OEBPS/1.html' media-type='application/xhtml+xml'/>"
                + "<item id='toc' href='toc.ncx' media-type='application/x-dtbncx+xml'/></manifest>"
                + "<spine toc='toc'><itemref idref='a'/><itemref idref='b'/></spine></package>";
        String point = "<navPoint><navLabel><text>同名</text></navLabel><content src='OEBPS/0.html'/></navPoint>";
        String html = "<html><body><h1>章名</h1><img src='10.png'/></body></html>";
        byte[] original = zip("META-INF/container.xml", "<container><rootfile full-path='content.opf'/></container>",
                "content.opf", opf, "toc.ncx", "<ncx><navMap>" + point + point.replace("0.html","1.html") + "</navMap></ncx>",
                "OEBPS/cover.jpg", "cover", "OEBPS/1.html", html.replace("10.png","2.png"), "OEBPS/0.html", html,
                "OEBPS/2.png", "last", "OEBPS/10.png", "first");
        Files.write(source.toPath(), original);
        File target = tmp.newFile("out.cbz");
        List<Integer> progress = new ArrayList<>();
        EpubComicImport.write(source, target, () -> {}, (done, total) -> progress.add(done));
        assertEquals(List.of(1, 2), progress);
        assertArrayEquals(original, Files.readAllBytes(source.toPath()));
        try (ZipFile cbz = new ZipFile(target)) {
            VeneraComicMetadata meta = new VeneraComicMetadata();
            meta.capture("metadata.json").write(cbz.getInputStream(cbz.getEntry("metadata.json")).readAllBytes());
            assertEquals("画册 & 续", meta.info().title);
            assertEquals("作者", meta.info().author);
            var index = ComicFlow.archivePages(cbz.stream().map(ZipEntry::getName).toList());
            assertEquals("cover.jpg", index.coverEntry);
            assertEquals(List.of("1.png", "2.png"), index.pages);
            List<String> labels = new ArrayList<>();
            assertEquals(2, meta.split(index.pages, labels).size());
            assertEquals(List.of("同名", "同名"), labels);
            assertArrayEquals("first".getBytes(StandardCharsets.UTF_8), cbz.getInputStream(cbz.getEntry("1.png")).readAllBytes());
            assertArrayEquals("last".getBytes(StandardCharsets.UTF_8), cbz.getInputStream(cbz.getEntry("2.png")).readAllBytes());
        }
    }

    private static byte[] zip(Object... pairs) throws IOException {
        return encodedZip(StandardCharsets.UTF_8, pairs);
    }

    /** 仅条目路径使用旧编码，清单正文始终按 UTF-8 写入。 */
    private static byte[] encodedZip(Charset charset, Object... pairs) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes, charset)) {
            for (int i = 0; i < pairs.length; i += 2) {
                out.putNextEntry(new ZipEntry((String) pairs[i]));
                Object value = pairs[i + 1];
                out.write(value instanceof byte[] ? (byte[]) value : value.toString().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private ZipFile open(byte[] bytes) throws IOException {
        File file = tmp.newFile();
        Files.write(file.toPath(), bytes);
        return new ZipFile(file);
    }

    private static byte[] withPersonalCover(String key, String name, String content) throws IOException {
        String meta = ROW.replace("}", ",\"cover\":\"1.png\",\"customCover\":\"collection://user.png\","
                + "\"coverSourceKey\":\"" + key + "\"}");
        return zip("manifest.json", MANIFEST, ROOT + "meta.json", meta, ROOT + "1.png", "page",
                "collection_covers/" + name, content);
    }

    /** 替换个人封面后，正文兼原封面的文件仍只有一页，生成的副本也应逐字节相同。 */
    @Test public void personalCoverIsSeparateFromBodyAndDeduplication() throws Exception {
        byte[] previous = null;
        for (String image : List.of("green", "blue")) {
            try (ZipFile zip = open(withPersonalCover("Unknown:-7", "user.png", image))) {
                VeneraComicsImport source = new VeneraComicsImport(zip, true, () -> {});
                var entry = source.comics.get(0);
                File result = source.extractComic(tmp.newFolder(), entry);
                assertNull(source.readCustomCover(entry, 3));
                assertArrayEquals(image.getBytes(StandardCharsets.UTF_8), source.readCustomCover(entry, 5));
                try (ZipFile cbz = new ZipFile(result)) {
                    assertEquals(List.of("1.png"), ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList()));
                }
                byte[] bytes = Files.readAllBytes(result.toPath());
                if (previous != null) assertArrayEquals(previous, bytes);
                previous = bytes;
            }
        }
    }

    /** 仅最后一项是可选图片，损坏其中央目录 CRC 后仍应保留可用的漫画；取消不能当坏图吞掉。 */
    @Test public void invalidPersonalCoverFallsBackButCancellationPropagates() throws Exception {
        byte[] damaged = withPersonalCover("Unknown:-7", "user.png", "green");
        var directory = java.nio.ByteBuffer.wrap(damaged).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int offset = directory.getInt(damaged.length - 6);
        for (int i = 0; i < 3; i++) {
            offset += 46 + directory.getShort(offset + 28) + directory.getShort(offset + 30) + directory.getShort(offset + 32);
        }
        damaged[offset + 16] ^= 1;
        for (byte[] data : List.of(damaged, withPersonalCover("local", "user.png", "other"),
                withPersonalCover("Unknown:-7", "other.png", "absent"))) {
            try (ZipFile zip = open(data)) {
                boolean[] stop = {false};
                VeneraComicsImport source = new VeneraComicsImport(zip, true, () -> {
                    if (stop[0]) throw new CancellationException();
                });
                var entry = source.comics.get(0);
                assertTrue(source.extractComic(tmp.newFolder(), entry).isFile());
                assertNull(source.readCustomCover(entry, 20));
                if (data == damaged) {
                    stop[0] = true;
                    assertThrows(CancellationException.class, () -> source.readCustomCover(entry, 20));
                }
            }
        }
    }

    /** X 允许正文直接兼任封面，只有这一张图片时也必须可以导入。 */
    @Test public void xSinglePageCanAlsoBeItsCover() throws Exception {
        String meta = ROW.replace("}", ",\"cover\":\"1.jpg\"}");
        try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta, ROOT + "1.jpg", "A"))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                assertEquals(List.of("1.jpg"), ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList()));
            }
        }
    }

    /** 仅文件主名恰好为 cover 的图片才是独立封面，其他前缀相同的正文不能被过滤。 */
    @Test public void xCoverPrefixIsNotADedicatedCover() throws Exception {
        try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", ROW,
                ROOT + "cover.png", "cover", ROOT + "cover.extra.png", "page"))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                assertEquals(List.of("cover.extra.png"), ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList()));
            }
        }
    }

    /** 第一章的唯一一页也是封面；跨平台的清单分隔符不应导致丢章或整本失败。 */
    @Test public void xChapterCoverRemainsInReadingOrder() throws Exception {
        for (String cover : List.of("z/1.png", "z\\\\1.png", ".\\\\z//./1.png")) {
            String meta = ROW.replace("}", ",\"cover\":\"" + cover
                    + "\",\"chapters\":{\"z\":\"上\",\"a\":\"下\"},\"downloadedChapters\":[\"a\",\"z\"]}");
            try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta,
                    ROOT + "a/1.png", "B", ROOT + "z/1.png", "A"))) {
                VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
                try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                    assertEquals(List.of("1.png", "2.png"), ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList()));
                    assertEquals("A", new String(cbz.getInputStream(cbz.getEntry("1.png")).readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    /** 生成的 ComicInfo.xml 与 Next 导出字段对齐，标签命名空间和章节范围均保持可读。 */
    @Test public void generatedComicInfoContainsStandardMetadataFields() throws Exception {
        String meta = ROW.replace("\"title\":\"A\"",
                "\"title\":\"书&名\",\"subtitle\":\"主作者\",\"description\":\"简介 <x>\","
                        + "\"tags\":[\"author:作者二\",\"genre:科幻,冒险\",\"tag:短篇，短篇2\",\"普通&标签\"],"
                        + "\"chapters\":{\"a\":\"第一 & 章\",\"b\":\"第二\"},"
                        + "\"downloadedChapters\":[\"a\",\"b\"]");
        try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta,
                ROOT + "a/1.png", "A", ROOT + "b/1.png", "B"))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                String xml = new String(cbz.getInputStream(cbz.getEntry("ComicInfo.xml")).readAllBytes(),
                        StandardCharsets.UTF_8);
                assertTrue(xml.contains("<Title>书&amp;名</Title>"));
                assertTrue(xml.contains("<Series>书&amp;名</Series>"));
                assertTrue(xml.contains("<Writer>主作者, 作者二</Writer>"));
                assertTrue(xml.contains("<Genre>科幻, 冒险</Genre>"));
                assertTrue(xml.contains("<Tags>短篇, 短篇2, 普通&amp;标签</Tags>"));
                assertTrue(xml.contains("<PageCount>2</PageCount>"));
                assertTrue(xml.contains("<Notes>Chapters: 第一 &amp; 章: 1-1; 第二: 2-2</Notes>"));
                assertTrue(xml.contains("<Summary>简介 &lt;x&gt;</Summary>"));
                assertEquals("简介 <x>", ComicInfo.parse(xml.getBytes(StandardCharsets.UTF_8)).description);
                var json = VeneraComicMetadata.parse(cbz.getInputStream(cbz.getEntry("metadata.json")).readAllBytes());
                assertEquals("主作者", json.getString("author"));
                assertEquals("书&名", json.getString("title"));
                assertEquals(4, json.getJSONArray("tags").length());
            }
        }
    }

    /** Next 缺少任何一个必填字段就丢弃整份清单，包括有效章表。没有作者或标签也要写入正确类型。 */
    @Test public void xWithoutAuthorOrTagsKeepsNextChapterTable() throws Exception {
        String meta = ROW.replace("}", ",\"chapters\":{\"b\":\"上\",\"a\":\"下\"},"
                + "\"downloadedChapters\":[\"a\",\"b\"]}");
        try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta,
                ROOT + "a/1.png", "A", ROOT + "b/1.png", "B"))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                var json = VeneraComicMetadata.parse(cbz.getInputStream(cbz.getEntry("metadata.json")).readAllBytes());
                assertEquals("", json.getString("author"));
                assertEquals(0, json.getJSONArray("tags").length());
                assertEquals("上", json.getJSONArray("chapters").getJSONObject(0).getString("title"));
                assertEquals("B", new String(cbz.getInputStream(cbz.getEntry("1.png")).readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    /** 一份合法章表可能因 XML 转义超过 256 KiB。仍应保留 XML 简介和完整 JSON 的正文编号。 */
    @Test public void longChapterNotesDoNotDisplaceTheSummary() throws Exception {
        var chapters = new org.json.JSONObject();
        var ids = new org.json.JSONArray();
        List<Object> files = new ArrayList<>(List.of("manifest.json", MANIFEST));
        for (int i = 0; i < 120; i++) {
            String id = "c" + i;
            ids.put(id);
            chapters.put(id, id + "&".repeat(480));
            files.add(ROOT + id + "/1.png");
            files.add("page");
        }
        files.add(ROOT + "meta.json");
        files.add(new org.json.JSONObject(ROW).put("description", "原简介")
                .put("downloadedChapters", ids).put("chapters", chapters));
        try (ZipFile file = open(zip(files.toArray()))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                var json = VeneraComicMetadata.parse(cbz.getInputStream(cbz.getEntry("metadata.json")).readAllBytes());
                assertEquals(120, json.getJSONArray("chapters").getJSONObject(119).getInt("end"));
                assertEquals("原简介", ComicInfo.read(cbz, cbz.stream().map(ZipEntry::getName).toList()).description);
            }
        }
    }

    /** 解压再导入的 Next 清单不能因为合法的空作者或空标签而失效；共享封面仍应指向原正文。 */
    @Test public void folderKeepsEmptyNextFieldsAndSharedPage() throws Exception {
        String meta = "{\"title\":\"合订本\",\"author\":\"\",\"tags\":[],\"cover\":\"2.png\"}";
        var folder = streamMetadata("metadata.json", meta);
        List<String> pages = List.of("1.png", "2.png");
        byte[] marker = folder.folderMarker(pages);
        var json = VeneraComicMetadata.parse(marker);
        assertEquals("", json.getString("author"));
        assertEquals(0, json.getJSONArray("tags").length());
        var restored = new VeneraComicMetadata();
        restored.capture("metadata.json").write(marker);
        assertEquals("2.png", restored.sharedCover(pages));
        assertFalse(VeneraComicMetadata.parse(folder.folderMarker(List.of("1.png"))).has("cover"));
    }

    /** 封面引用相对当前书根，不能把绝对路径拼接到书根下变成一个看似存在的正文页。 */
    @Test public void sharedCoverResolvesOnlyWithinTheSelectedBook() throws Exception {
        for (String cover : List.of(".\\章//2.png", "/章/2.png", "../章/2.png", "章/2.png/")) {
            var meta = streamMetadata("书/metadata.json", "{\"cover\":" + org.json.JSONObject.quote(cover) + "}",
                    "书/章/1.png", "A", "书/章/2.png", "B");
            assertEquals(cover, cover.startsWith(".\\") ? "书/章/2.png" : null,
                    meta.sharedCover(List.of("书/章/1.png", "书/章/2.png")));
        }
    }

    /** 文件在一个共同目录下时，页码与章表相对该目录，访问 ZIP 仍须使用原条目名。 */
    @Test public void wrappedNextComicKeepsItsBookAndChapterNames() throws Exception {
        String json = "{\"title\":\"书\",\"author\":\"作者\",\"chapters\":["
                + "{\"title\":\"甲\",\"start\":1,\"end\":1},{\"title\":\"乙\",\"start\":2,\"end\":2}]}";
        try (ZipFile zip = open(zip(".DS_Store", "x", "卷/metadata.json", json, "卷/cover.png", "C",
                "卷/ComicInfo.xml", "<ComicInfo><Title>原题</Title></ComicInfo>", "卷/10.png", "B", "卷/2.png", "A"))) {
            List<String> names = zip.stream().map(ZipEntry::getName).toList();
            VeneraComicMetadata metadata = new VeneraComicMetadata();
            for (String name : names) {
                var stream = metadata.capture(name);
                if (stream != null) stream.write(zip.getInputStream(zip.getEntry(name)).readAllBytes());
            }
            List<String> pages = ComicFlow.imagePages(names);
            assertEquals(List.of("卷/2.png", "卷/10.png"), pages);
            ComicInfo info = metadata.supplement(ComicInfo.read(zip, names));
            assertEquals("原题", info.title);
            assertEquals("作者", info.author);
            List<String> labels = new ArrayList<>();
            assertEquals(2, metadata.split(pages, labels).size());
            assertEquals(List.of("甲", "乙"), labels);
        }
    }

    /** 不能用某一章的清单改写全书；真正的根清单无论先后都应优先。 */
    @Test public void lateSiblingInvalidatesWrappedMetadata() throws Exception {
        VeneraComicMetadata meta = new VeneraComicMetadata();
        meta.capture("甲/metadata.json").write("{\"tags\":[\"子章\"]}".getBytes(StandardCharsets.UTF_8));
        meta.capture("乙/1.jpg");
        assertTrue(meta.tags().isEmpty());
        meta.capture("metadata.json").write("{\"tags\":[\"全书\"]}".getBytes(StandardCharsets.UTF_8));
        assertNull(meta.capture("乙/metadata.json"));
        assertEquals(List.of("全书"), meta.tags());
    }

    /** 像阅读器一样顺序访问真实 ZIP；不能依赖可回退的文件句柄或 XML 恰好排在 JSON 之后。 */
    private VeneraComicMetadata streamMetadata(Object... pairs) throws Exception {
        VeneraComicMetadata meta = new VeneraComicMetadata();
        try (var zip = ComicZipNames.stream(new ByteArrayInputStream(zip(pairs)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                var sink = meta.capture(e.getName());
                if (sink != null) zip.transferTo(sink);
            }
        }
        return meta;
    }

    private static final String NEXT_XML = "<ComicInfo><Genre>科幻, Ａ</Genre><Tags>a, 星海，短篇</Tags>"
            + "<PageCount>3</PageCount><Notes>Chapters: 上: 出发 &amp; 启程: 1-2; 下: 3-3</Notes></ComicInfo>";

    /** Next 重读时只看 JSON。仅 XML、损坏 JSON 与缺字段三种来源都应保住可用的完整书目。 */
    @Test public void folderCopyMakesXmlFieldsAvailableToJsonOnlyReaders() throws Exception {
        String xml = NEXT_XML.replace("<ComicInfo>", "<ComicInfo><Title>星图</Title><Writer>绘者</Writer>");
        byte[] previous = null;
        for (String json : List.of("", "{", "{\"author\":\"旧值\",\"chapters\":[{\"title\":\"残章\",\"start\":1,\"end\":1}]}")) {
            List<Object> entries = new ArrayList<>(List.of("图册/ComicInfo.xml", xml, "图册/cover.png", "C",
                    "图册/10.png", "十", "图册/2.png", "二", "图册/1.png", "一"));
            if (!json.isEmpty()) entries.addAll(List.of("图册/metadata.json", json));
            try (ZipFile file = open(zip(entries.toArray()))) {
                var source = new VeneraComicsImport(file, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {});
                File copy = source.extractComic(tmp.newFolder(), source.comics.get(0));
                try (ZipFile book = new ZipFile(copy)) {
                    var marker = VeneraComicMetadata.parse(book.getInputStream(book.getEntry("metadata.json")).readAllBytes());
                    assertEquals("星图", marker.getString("title"));
                    assertEquals("绘者", marker.getString("author"));
                    var tags = marker.getJSONArray("tags");
                    assertEquals(4, tags.length());
                    assertEquals("科幻", tags.getString(0));
                    assertEquals("A", tags.getString(1));
                    assertEquals("星海", tags.getString(2));
                    assertEquals("短篇", tags.getString(3));
                    var ranges = marker.getJSONArray("chapters");
                    assertEquals(2, ranges.length());
                    assertEquals("上: 出发 & 启程", ranges.getJSONObject(0).getString("title"));
                    assertEquals(2, ranges.getJSONObject(0).getInt("end"));
                    assertEquals(3, ranges.getJSONObject(1).getInt("start"));
                    assertArrayEquals(xml.getBytes(StandardCharsets.UTF_8),
                            book.getInputStream(book.getEntry("ComicInfo.xml")).readAllBytes());
                }
                byte[] bytes = Files.readAllBytes(copy.toPath());
                if (previous != null) assertArrayEquals(previous, bytes);
                previous = bytes;
            }
        }
    }

    /** 书名作者采用 XML 优先级，但有效 JSON 标签与章表优先；不能因 XML 的页数不符而少页。 */
    @Test public void folderMarkerUsesTheSamePrecedenceAsTheShelf() throws Exception {
        String xml = NEXT_XML.replace("<ComicInfo>", "<ComicInfo><Writer>原画</Writer>");
        String json = "{\"title\":\"合订\",\"author\":\"画师\",\"tags\":[\"短篇\"],\"chapters\":["
                + "{\"title\":\"开篇\",\"start\":1,\"end\":1},{\"title\":\"尾声\",\"start\":2,\"end\":3}]}";
        var meta = streamMetadata("metadata.json", json, "ComicInfo.xml", xml);
        var marker = VeneraComicMetadata.parse(meta.folderMarker(List.of("1.png","2.png","3.png")));
        assertEquals("合订", marker.getString("title"));
        assertEquals("原画", marker.getString("author"));
        assertEquals(1, marker.getJSONArray("tags").length());
        assertEquals("短篇", marker.getJSONArray("tags").getString(0));
        assertEquals("尾声", marker.getJSONArray("chapters").getJSONObject(1).getString("title"));
        assertFalse(VeneraComicMetadata.parse(meta.folderMarker(List.of("1.png","2.png"))).has("chapters"));
    }

    /** JSON 不可用时，按 Next 导出的 XML 取标签和覆盖全部正文的章表。 */
    @Test public void nextXmlRecoversChaptersAndTags() throws Exception {
        VeneraComicMetadata meta = streamMetadata("包/ComicInfo.xml", NEXT_XML, "包/metadata.json", "{",
                "包/cover.png", "封面", "包/3.png", "C", "包/1.png", "A", "包/2.png", "B");
        List<String> labels = new ArrayList<>();
        var parts = meta.split(List.of("包/1.png", "包/2.png", "包/3.png"), labels);
        assertEquals(List.of("上: 出发 & 启程", "下"), labels);
        assertEquals(List.of("包/1.png", "包/2.png"), parts.get(0).images);
        assertEquals(List.of("包/3.png"), parts.get(1).images);
        assertEquals("range_3", parts.get(1).eid);
        assertEquals(List.of("科幻", "A", "星海", "短篇"), meta.tags());
        assertEquals(meta.tags(), streamMetadata("ComicInfo.xml", NEXT_XML, "1.png", "A").tags());
    }

    /** JSON 与 XML 各字段独立选取，不能把同一个标签的两种导出写法重复加入书架。 */
    @Test public void validJsonWinsAndInvalidXmlDoesNotDropPages() throws Exception {
        List<String> pages = List.of("1.png", "2.png", "3.png");
        List<String> labels = new ArrayList<>();
        String json = "{\"tags\":[\"genre:科幻\"],\"chapters\":[{\"title\":\"先\",\"start\":1,\"end\":1},"
                + "{\"title\":\"后\",\"start\":2,\"end\":3}]}";
        var meta = streamMetadata("metadata.json", json, "ComicInfo.xml", NEXT_XML);
        assertEquals(List.of("genre:科幻"), meta.tags());
        assertEquals(List.of("1.png"), meta.split(pages, labels).get(0).images);
        assertEquals(List.of("先", "后"), labels);
        labels.clear();
        // 无效 JSON 即使只在末章断档，也要整表回退，首章标题不能串入 XML 结果。
        var incomplete = streamMetadata("ComicInfo.xml", NEXT_XML, "metadata.json", json.replace("\"end\":3", "\"end\":2"));
        assertEquals(List.of("1.png", "2.png"), incomplete.split(pages, labels).get(0).images);
        assertEquals(List.of("上: 出发 & 启程", "下"), labels);
        assertEquals(List.of("genre:科幻"), incomplete.tags());
        labels.clear();
        // 没有 JSON 的普通 CBZ 仍将 cover 当正文，XML 的三页不能吞掉第四页。
        var ordinary = streamMetadata("ComicInfo.xml", NEXT_XML, "cover.png", "A");
        assertTrue(ordinary.split(List.of("1.png", "2.png", "3.png", "cover.png"), labels).isEmpty());
        for (String xml : List.of(NEXT_XML.replace("3-3", "2-3"), NEXT_XML.replace("1-2", "1-1"),
                NEXT_XML.replace("3-3", "3-4"), NEXT_XML.replace(">3<", ">4<"), NEXT_XML.replace("3-3", "3-2147483648"),
                NEXT_XML.replace("Chapters: ", "Notes: "), NEXT_XML.replace("<Notes>", "<Notes>章节</Notes><Notes>"),
                "<!DOCTYPE ComicInfo>" + NEXT_XML, NEXT_XML + "x".repeat(ComicInfo.MAX_XML_BYTES))) {
            assertTrue(streamMetadata("ComicInfo.xml", xml).split(pages, labels).isEmpty());
            assertTrue(labels.isEmpty());
        }
        assertTrue(streamMetadata("ComicInfo.xml", NEXT_XML).split(List.of("1.png", "2.png", "a/3.png"), labels).isEmpty());
        assertTrue(streamMetadata("ComicInfo.xml", NEXT_XML, "COMICINFO.XML", NEXT_XML).tags().isEmpty());
        assertTrue(streamMetadata("甲/ComicInfo.xml", NEXT_XML, "乙/1.png", "A").tags().isEmpty());
    }

    /** 两类副本都应只带走可入库的标签；重复、非文本和过长字段不占名额。 */
    @Test public void tagsSurviveBothCopyPathsAndRespectLibraryBounds() throws Exception {
        StringBuilder labels = new StringBuilder("[\" Ａ \",\"a\",1,null,\"错\\n误\",\"")
                .append("长".repeat(33)).append('"');
        for (int i = 1; i <= 25; i++) labels.append(",\"标签").append(i).append('"');
        String json = ROW.replace("}", ",\"tags\":" + labels + "],\"cover\":\"2.png\"}");
        VeneraComicMetadata source = new VeneraComicMetadata();
        source.capture("metadata.json").write(json.getBytes(StandardCharsets.UTF_8));
        List<String> pages = List.of("1.png", "2.png");
        byte[] marker = source.folderMarker(pages);
        try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", json,
                ROOT + "1.png", "A", ROOT + "2.png", "B"))) {
            VeneraComicsImport bundle = new VeneraComicsImport(file, true, () -> {});
            try (ZipFile cbz = new ZipFile(bundle.extractComic(tmp.newFolder(), bundle.comics.get(0)))) {
                assertEquals(pages, ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList()));
                byte[] x = cbz.getInputStream(cbz.getEntry("metadata.json")).readAllBytes();
                for (byte[] data : List.of(x, marker)) {
                    VeneraComicMetadata result = new VeneraComicMetadata();
                    result.capture("metadata.json").write(data);
                    List<String> tags = result.tags();
                    assertEquals(24, tags.size());
                    assertEquals("A", tags.get(0));
                    assertEquals("标签23", tags.get(23));
                    if (data == x) assertEquals("2.png", result.sharedCover(pages));
                }
            }
        }
    }

    /** X 以章节 ID 命名目录；清单顺序既不等于下载顺序，也不等于目录自然序。 */
    @Test public void xChaptersKeepSourceOrderAndSkipUndownloadedChapters() throws Exception {
        for (String chapters : List.of(
                "{\"z:9\":\"开篇\",\"missing\":\"未下载\",\"a\":\"尾声\"}",
                "{\"卷二\":{\"z:9\":\"开篇\",\"missing\":\"未下载\"},\"卷一\":{\"a\":\"尾声\"}}")) {
            String meta = ROW.replace("}", ",\"chapters\":" + chapters
                    + ",\"downloadedChapters\":[\"a\",\"z:9\"]}");
            try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta,
                    ROOT + "cover.png", "cover", ROOT + "a/1.png", "C",
                    ROOT + "z_9/10.jpg", "B", ROOT + "z_9/2.jpg", "A"))) {
                VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
                File work = tmp.newFolder();
                File book = source.extractComic(work, source.comics.get(0));
                assertArrayEquals(Files.readAllBytes(book.toPath()),
                        Files.readAllBytes(source.extractComic(work, source.comics.get(0)).toPath()));
                try (ZipFile cbz = new ZipFile(book)) {
                    VeneraComicMetadata metadata = new VeneraComicMetadata();
                    metadata.capture("metadata.json").write(cbz.getInputStream(cbz.getEntry("metadata.json")).readAllBytes());
                    List<String> names = ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList());
                    List<String> titles = new ArrayList<>();
                    List<ComicFlow.Segment> segments = metadata.split(names, titles);
                    assertEquals(List.of("开篇", "尾声"), titles);
                    assertEquals(2, segments.get(0).images.size());
                    assertEquals(1, segments.get(1).images.size());
                    StringBuilder content = new StringBuilder();
                    for (String name : names)
                        content.append(new String(cbz.getInputStream(cbz.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8));
                    assertEquals("ABC", content.toString());
                }
            }
        }
    }

    /** 只要有未匹配的正文、映射冲突或结构损坏，就回退到原目录，不能只保留已匹配的页。 */
    @Test public void ambiguousXChaptersKeepOriginalDirectories() throws Exception {
        for (String chapters : List.of("{\"z:9\":\"甲\",\"a\":\"乙\"}",
                "{\"z:9\":\"甲\",\"z/9\":\"乙\",\"a\":\"丙\",\"x\":\"丁\"}",
                "{\"z:9\":\"甲\",\"a\":null,\"x\":\"丁\"}")) {
            String meta = ROW.replace("}", ",\"chapters\":" + chapters
                    + ",\"downloadedChapters\":[\"a\",\"z:9\",\"z/9\",\"x\"]}");
            try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta,
                    ROOT + "a/1.png", "A", ROOT + "z_9/1.jpg", "Z", ROOT + "x/1.jpg", "X"))) {
                VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
                try (ZipFile cbz = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(0)))) {
                    assertEquals(List.of("a/1.png", "x/1.jpg", "z_9/1.jpg"),
                            ComicFlow.imagePages(cbz.stream().map(ZipEntry::getName).toList()));
                }
            }
        }
    }

    /** 文件夹清单只带走有效书目和分章，跳过无关内容；损坏、重复、超限均退回普通图片目录。 */
    @Test public void folderMetadataPreservesOnlyUsableFields() throws Exception {
        List<String> images = List.of("2.png", "10.png", "cover.png");
        String json = "{\"other\":\"ignore\",\"title\":\"解压书\",\"author\":\"原作者\",\"chapters\":["
                + "{\"title\":\"第一话\",\"start\":1,\"end\":1},{\"title\":\"第二话\",\"start\":2,\"end\":2}]}";
        VeneraComicMetadata metadata = new VeneraComicMetadata();
        metadata.capture("metadata.json").write(json.getBytes(StandardCharsets.UTF_8));
        byte[] marker = metadata.folderMarker(images);
        assertFalse(VeneraComicMetadata.parse(marker).has("other"));
        assertEquals("原作者", VeneraComicMetadata.parse(marker).getString("author"));
        VeneraComicMetadata readBack = new VeneraComicMetadata();
        readBack.capture("metadata.json").write(marker);
        List<String> titles = new ArrayList<>();
        readBack.split(images.subList(0, 2), titles);
        assertEquals(List.of("第一话", "第二话"), titles);
        assertFalse(VeneraComicMetadata.parse(metadata.folderMarker(List.of("1.png"))).has("chapters"));
        metadata.capture("METADATA.JSON");
        assertEquals("{}", new String(metadata.folderMarker(images), StandardCharsets.UTF_8));
        for (byte[] invalid : List.of((json + "{}").getBytes(StandardCharsets.UTF_8),
                new byte[1024 * 1024 + 1], "{\"unrelated\":1}".getBytes(StandardCharsets.UTF_8))) {
            VeneraComicMetadata broken = new VeneraComicMetadata();
            broken.capture("metadata.json").write(invalid);
            assertEquals("{}", new String(broken.folderMarker(images), StandardCharsets.UTF_8));
        }
    }

    @Test public void missingMetaDoesNotDiscardOtherBooks() throws Exception {
        String manifest = MANIFEST.replace(ROW, ROW.replace("a_b", "missing") + "," + ROW);
        String meta = ROW.replace("\"A\"", "\"甲 & 乙\",\"subtitle\":\"作者\",\"cover\":\"front.jpe\"");
        try (ZipFile file = open(zip("manifest.json", manifest, ROOT + "meta.json", meta,
                ROOT + "第10话/1.jpg", "10", ROOT + "第2话/1.jpg", "2", ROOT + "front.jpe", "C"))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            File work = tmp.newFolder();
            assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            assertEquals(0, work.list().length);
            File first = source.extractComic(work, source.comics.get(1));
            File again = source.extractComic(work, source.comics.get(1));
            assertArrayEquals(Files.readAllBytes(first.toPath()), Files.readAllBytes(again.toPath()));
            try (ZipFile cbz = new ZipFile(first)) {
                List<String> names = cbz.stream().map(ZipEntry::getName).toList();
                assertEquals(List.of("第2话/1.jpg", "第10话/1.jpg"), ComicFlow.imagePages(names));
                assertEquals("cover.jpe", ComicFlow.metaFrom(names).coverEntry);
                ComicInfo info = ComicInfo.read(cbz, names);
                assertEquals("甲 & 乙", info.title);
                assertEquals("作者", info.author);
            }
        }
    }

    @Test public void invalidManifestAndUnsafePathsFailBeforeWriting() throws Exception {
        for (byte[] bytes : List.of(zip("manifest.json", MANIFEST.replace(ROW, ROW + "," + ROW)),
                zip("manifest.json", MANIFEST.replace("version\":1", "version\":1.5")),
                zip("manifest.json", MANIFEST, "../bad.jpg", "bad"),
                zip("manifest.json", MANIFEST, "CON.jpg", "bad"),
                zip("manifest.json", MANIFEST, "folder/page.jpg ", "bad"),
                zip("manifest.json", MANIFEST, String.join("/", java.util.Collections.nCopies(33, "x"))
                        + "/bad.jpg", "bad"),
                zip("manifest.json", MANIFEST, ROOT + "1.png", "A", ROOT + "1.PNG", "B"),
                zip("manifest.json", new byte[1024 * 1024 + 1]))) {
            try (ZipFile file = open(bytes)) {
                assertThrows(IOException.class, () -> new VeneraComicsImport(file, true, () -> {}));
            }
        }
    }

    /** 显式目录可以晚于子页出现，普通文件则不能同时充当隐式父目录。 */
    @Test public void parentFileConflictIsIndependentOfEntryOrder() throws Exception {
        for (byte[] bytes : List.of(zip("A", "file", "a/章/1.jpg", "p"),
                zip("a/章/1.jpg", "p", "A", "file"), zip("a/章/", "", "A", "file"))) {
            try (ZipFile file = open(bytes)) {
                IOException error = assertThrows(IOException.class, () -> new VeneraComicsImport(file, false, () -> {}));
                assertTrue(error.getMessage().contains("冲突"));
            }
        }
        try (ZipFile file = open(zip("a/1.jpg", "page", "a/", "", "ab", "other"))) {
            assertEquals(1, new VeneraComicsImport(file, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {}).comics.size());
        }
    }

    /** 合集中的冲突仅影响该子书；另一册的中文目录仍可读，内容指纹保持不变。 */
    @Test public void legacyChapterNamesAndConflictingChildAreIndependent() throws Exception {
        byte[] valid = encodedZip(Charset.forName("GBK"), "第十章/彩图.jpe", "page", "第二章/01.jpg", "p");
        try (ZipFile file = open(zip("1.cbz", zip("a/1.png", "x", "A", "file"), "2.cbz", valid))) {
            File work = tmp.newFolder();
            var source = new VeneraComicsImport(file, false, () -> {});
            assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            assertEquals(0, work.list().length);
            assertArrayEquals(valid, Files.readAllBytes(source.extractComic(work, source.comics.get(1)).toPath()));
        }
    }

    /** 内层目录名应能用于按名取页，阅读器流式打开同一份原始 CBZ 时也必须得到相同的名字。 */
    @Test public void legacyGbkChildCanBeIndexed() throws Exception {
        String path = "第2章/1.jpg";
        byte[] book = encodedZip(Charset.forName("GBK"), path, "page");
        try (ZipFile file = open(zip("1.cbz", book))) {
            var source = new VeneraComicsImport(file, false, () -> {});
            File copy = source.extractComic(tmp.newFolder(), source.comics.get(0));
            assertArrayEquals(book, Files.readAllBytes(copy.toPath()));
            try (ZipFile index = ComicZipNames.open(copy);
                 var stream = ComicZipNames.stream(Files.newInputStream(copy.toPath()))) {
                assertEquals(path, stream.getNextEntry().getName());
                assertArrayEquals("page".getBytes(StandardCharsets.UTF_8), index.getInputStream(index.getEntry(path)).readAllBytes());
                assertArrayEquals("page".getBytes(StandardCharsets.UTF_8), stream.readAllBytes());
            }
        }
    }

    /** 外层是 CP437 书名，子册的旧文件名没有图片后缀。必须从实际原件还原页名和清单。 */
    @Test public void unicodePathsResolveNestedBookAndKeepOriginalBytes() throws Exception {
        byte[] child = aliasArchive("metadata.json", "第2章\\01.png");
        File file = tmp.newFile();
        Files.write(file.toPath(), encodedZip(Charset.forName("IBM437"), "café.cbz", child));
        try (ZipFile zip = ComicZipNames.open(file)) {
            var source = new VeneraComicsImport(zip, false, () -> {});
            assertEquals("café.cbz", source.comics.get(0).title);
            File copy = source.extractComic(tmp.newFolder(), source.comics.get(0));
            assertArrayEquals(child, Files.readAllBytes(copy.toPath()));
            try (ZipFile book = ComicZipNames.open(copy);
                 var stream = ComicZipNames.stream(Files.newInputStream(copy.toPath()))) {
                assertEquals("metadata.json", stream.getNextEntry().getName());
                assertEquals("第2章\\01.png", stream.getNextEntry().getName());
                assertEquals(2, book.getInputStream(book.getEntry("第2章\\01.png")).read());
                assertEquals(2, stream.read());
            }
        }
    }

    /** 两个不同旧名还原后指向同一页时只拒绝该册；其他原件仍可单独导入。 */
    @Test public void unicodeAliasesCannotShadowAnotherPage() throws Exception {
        byte[] bad = aliasArchive("A\\1.png", "./a/1.png");
        byte[] good = zip("1.png", "page");
        try (ZipFile zip = open(zip("1.cbz", bad, "2.cbz", good))) {
            var source = new VeneraComicsImport(zip, false, () -> {});
            File work = tmp.newFolder();
            IOException error = assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            assertTrue(error.getMessage().contains("冲突"));
            assertEquals(0, work.list().length);
            assertArrayEquals(good, Files.readAllBytes(source.extractComic(work, source.comics.get(1)).toPath()));
        }
    }

    /** 在 Unicode 路径之前插入无关扩展，确保按字段长度遍历；旧名一律为 ASCII。 */
    private static byte[] aliasArchive(String... names) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes, StandardCharsets.US_ASCII)) {
            int i = 0;
            for (String name : names) {
                ZipEntry entry = new ZipEntry(++i + ".dat");
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                crc.update(entry.getName().getBytes(StandardCharsets.US_ASCII));
                byte[] text = name.getBytes(StandardCharsets.UTF_8);
                entry.setExtra(java.nio.ByteBuffer.allocate(14 + text.length).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putShort((short) 0x1234).putShort((short) 1).put((byte) 0)
                        .putShort((short) 0x7075).putShort((short) (5 + text.length)).put((byte) 1)
                        .putInt((int) crc.getValue()).put(text).array());
                out.putNextEntry(entry);
                out.write(i);
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /** 外层按规范目录认出合集，仍用原条目名取出内层 CBZ。坏册别名冲突不能波及另一册。 */
    @Test public void windowsCollectionPreservesChildBytesAndIsolatesAliases() throws Exception {
        byte[] child = zip(".\\书\\metadata.json", "{\"title\":\"旧书\"}", "书//./第2章\\1.png", "A");
        try (ZipFile file = open(zip("./", "", ".\\合集\\", "", "./合集//2.cbz", child,
                "合集\\1.cbz", zip("卷/1.png", "x", ".\\卷\\1.png", "y")))) {
            var source = new VeneraComicsImport(file, false, () -> {});
            assertEquals(List.of("1.cbz", "2.cbz"), source.comics.stream().map(e -> e.title).toList());
            File work = tmp.newFolder();
            assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            assertEquals(0, work.list().length);
            assertArrayEquals(child, Files.readAllBytes(source.extractComic(work, source.comics.get(1)).toPath()));
        }
    }

    /** 同一句柄上的清单、封面和正文都要用原名取字节；转换后的副本不保留平台分隔符。 */
    @Test public void windowsManifestUsesOriginalNamesForEveryPayload() throws Exception {
        String meta = ROW.replace("}", ",\"cover\":\"卷\\\\1.png\",\"coverSourceKey\":\"Unknown:-7\","
                + "\"customCover\":\"collection://x.png\"}");
        try (ZipFile file = open(zip("./manifest.json", MANIFEST, ".\\comics\\a_b_-7\\meta.json", meta,
                "comics//a_b_-7/./卷\\1.png", "正文", "collection_covers\\x.png", "C"))) {
            var source = new VeneraComicsImport(file, true, () -> {});
            var entry = source.comics.get(0);
            try (ZipFile copy = new ZipFile(source.extractComic(tmp.newFolder(), entry))) {
                assertArrayEquals("正文".getBytes(StandardCharsets.UTF_8), copy.getInputStream(copy.getEntry("卷/1.png")).readAllBytes());
                assertArrayEquals(new byte[]{'C'}, source.readCustomCover(entry, 100));
            }
        }
    }

    /** 路径整理不能把盘符、共享路径、向上跳转或同名文件变成可导入条目。 */
    @Test public void windowsPathsCannotEscapeOrShadowOtherEntries() throws Exception {
        for (String path : List.of("\\\\server\\book.cbz", "\\1.cbz", ".\\D:\\1.cbz", "a\\.\\..\\1.cbz",
                "a\\CON.png", ".\\A//1.PNG", "./a\\1.png\\b", "a\\.", "././.")) {
            try (ZipFile file = open(zip("a/1.png", "x", path, "bad"))) {
                assertThrows(path, IOException.class, () -> new VeneraComicsImport(file, false, () -> {}));
            }
        }
    }

    /** 用单字节字符集保留未标记的原始名称字节；同包两种编码不能整包猜测，也不能绕过重名检查。 */
    @Test public void unflaggedMixedNamesAreDecodedBeforeGroupingAndCollisionChecks() throws Exception {
        Charset raw = StandardCharsets.ISO_8859_1;
        String first = new String("合集/旧卷/1.png".getBytes(Charset.forName("GBK")), raw);
        String second = new String("合集/新卷/1.png".getBytes(StandardCharsets.UTF_8), raw);
        byte[] bytes = encodedZip(raw, first, "A", second, "B");
        File archive = tmp.newFile();
        Files.write(archive.toPath(), bytes);
        try (ZipFile index = ComicZipNames.open(archive);
             var stream = ComicZipNames.stream(new ByteArrayInputStream(bytes))) {
            var source = new VeneraComicsImport(index, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {});
            assertEquals(List.of("新卷", "旧卷"), source.comics.stream().map(e -> e.title).toList());
            assertEquals("合集/旧卷/1.png", stream.getNextEntry().getName());
            assertEquals("合集/新卷/1.png", stream.getNextEntry().getName());
            try (ZipFile copy = new ZipFile(source.extractComic(tmp.newFolder(), source.comics.get(1)))) {
                assertEquals('A', copy.getInputStream(copy.getEntry("1.png")).read());
            }
        }
        String duplicate = new String("合集/旧卷/1.png".getBytes(StandardCharsets.UTF_8), raw);
        Files.write(archive.toPath(), encodedZip(raw, first, "A", duplicate, "B"));
        try (ZipFile index = ComicZipNames.open(archive)) {
            assertThrows(IOException.class, () -> new VeneraComicsImport(index, false, () -> {}));
        }
    }

    /** 只有主动分册才拆 ZIP，书目只取当册根目录，换外壳、换顺序都不能造成重复入库。 */
    @Test public void splitFolderZipKeepsChaptersAndStableCopies() throws Exception {
        String xml = "<ComicInfo><Writer>画师</Writer></ComicInfo>";
        byte[] previous = null;
        for (String outer : List.of("", "外壳/")) {
            String root = outer + "2/";
            try (ZipFile file = open(zip(outer + "10/1.png", "B", root + "章10/1.png", "10",
                    root + "metadata.json", "{\"title\":\"新书\"}", root + "章2/ComicInfo.xml", "不应复制",
                    root + "COMICINFO.XML", xml, root + "cover.png", "C", root + "章2/1.png", "2"))) {
                assertTrue(new VeneraComicsImport(file, false, () -> {}).comics.isEmpty());
                var source = new VeneraComicsImport(file, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {});
                assertEquals(List.of("2", "10"), source.comics.stream().map(book -> book.title).toList());
                File copy = source.extractComic(tmp.newFolder(), source.comics.get(0));
                try (ZipFile book = new ZipFile(copy)) {
                    var names = book.stream().map(ZipEntry::getName).toList();
                    assertEquals(List.of("章2/1.png", "章10/1.png"), ComicFlow.imagePages(names));
                    assertEquals("画师", ComicInfo.read(book, names).author);
                    assertNull(book.getEntry("章2/ComicInfo.xml"));
                }
                byte[] bytes = Files.readAllBytes(copy.toPath());
                if (previous != null) assertArrayEquals(previous, bytes);
                previous = bytes;
            }
        }
    }

    /** 同一份 ZIP 合并时取外层书目，分册时只取各自书目，两种选择都保留正文。 */
    @Test public void ambiguousFolderZipCanBeCombinedByChoice() throws Exception {
        byte[] bytes = zip("外/章10/1.png", "B", "外/章2/1.png", "A",
                "外/章2/metadata.json", "{\"title\":\"子册\",\"author\":\"内层作者\"}",
                "外/metadata.json", "{\"title\":\"整本书\",\"author\":\"外层作者\"}");
        try (ZipFile file = open(bytes)) {
            var source = new VeneraComicsImport(file, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {},
                    (outer, folders) -> {
                        assertEquals("外", outer);
                        assertEquals(List.of("章2", "章10"), folders);
                        return true;
                    });
            assertEquals(1, source.comics.size());
            File copy = source.extractComic(tmp.newFolder(), source.comics.get(0));
            try (ZipFile book = new ZipFile(copy)) {
                var meta = VeneraComicMetadata.parse(book.getInputStream(book.getEntry("metadata.json")).readAllBytes());
                assertEquals("整本书", meta.getString("title"));
                assertEquals("外层作者", meta.getString("author"));
                assertNull(book.getEntry("章2/metadata.json"));
                assertNotNull(book.getEntry("章2/1.png"));
                assertNotNull(book.getEntry("章10/1.png"));
                assertEquals(List.of("章2/1.png", "章10/1.png"),
                        ComicFlow.imagePages(book.stream().map(ZipEntry::getName).toList()));
            }
            var split = new VeneraComicsImport(file, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {},
                    (outer, folders) -> false);
            assertEquals(2, split.comics.size());
            try (ZipFile book = new ZipFile(split.extractComic(tmp.newFolder(), split.comics.get(0)))) {
                var meta = VeneraComicMetadata.parse(book.getInputStream(book.getEntry("metadata.json")).readAllBytes());
                assertEquals("子册", meta.getString("title"));
                assertEquals("内层作者", meta.getString("author"));
                assertEquals('A', book.getInputStream(book.getEntry("1.png")).read());
            }
            try (ZipFile book = new ZipFile(split.extractComic(tmp.newFolder(), split.comics.get(1)))) {
                assertEquals('B', book.getInputStream(book.getEntry("1.png")).read());
                assertFalse(VeneraComicMetadata.parse(book.getInputStream(book.getEntry("metadata.json"))
                        .readAllBytes()).has("title"));
            }
        }
    }

    /** 损坏的原图不得通过重新压缩洗掉 CRC 错误；取消时同样清除正在生成的副本。 */
    @Test public void folderZipCrcAndCancellationArePerBook() throws Exception {
        byte[] bytes = zip("1/1.png", "bad", "2/1.png", "ok");
        int central = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(bytes.length - 6);
        bytes[central + 16] ^= 1;
        try (ZipFile file = open(bytes)) {
            int[] left = {100};
            var source = new VeneraComicsImport(file, VeneraComicsImport.Mode.IMAGE_FOLDERS, () -> {
                if (--left[0] == 0) throw new CancellationException();
            });
            File work = tmp.newFolder();
            assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            left[0] = 2;
            assertThrows(CancellationException.class, () -> source.extractComic(work, source.comics.get(1)));
            assertEquals(0, work.list().length);
            assertTrue(source.extractComic(work, source.comics.get(1)).isFile());
        }
    }

    @Test public void childErrorsAndCancellationLeaveNoTemporaryFiles() throws Exception {
        byte[] valid = zip("01.jpg", "page");
        try (ZipFile file = open(zip("外层/10.cbz", valid, "外层/2.cbz", "bad"))) {
            File work = tmp.newFolder();
            int[] remaining = {100};
            VeneraComicsImport source = new VeneraComicsImport(file, false, () -> {
                if (--remaining[0] == 0) throw new CancellationException();
            });
            assertEquals("2.cbz", source.comics.get(0).title);
            assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            remaining[0] = 2;
            assertThrows(CancellationException.class, () -> source.extractComic(work, source.comics.get(1)));
            assertEquals(0, work.list().length);
            assertArrayEquals(valid, Files.readAllBytes(source.extractComic(work, source.comics.get(1)).toPath()));
        }
    }

    @Test public void rejectDamagedSourceCrcBeforeRepacking() throws Exception {
        byte[] bytes = zip("1.cbz", zip("1.png", "page"));
        // 改动中央目录中的 CRC，解压后的正文仍可读，但不应被重新打包成有效内容。
        int central = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(bytes.length - 6);
        bytes[central + 16] ^= 1;
        try (ZipFile file = open(bytes)) {
            VeneraComicsImport source = new VeneraComicsImport(file, false, () -> {});
            File work = tmp.newFolder();
            assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
            assertEquals(0, work.list().length);
        }
    }

    /** Next 用根目录平铺的页图和闭区间分章，读回时不能把独立封面算作第一页。 */
    @Test public void nextChaptersUseBodyPageNumbersAndKeepTheOriginalArchive() throws Exception {
        String meta = "{\"title\":\"书名\",\"author\":\"作者\",\"tags\":[],\"chapters\":["
                + "{\"title\":\"同名|章\",\"start\":1,\"end\":2},"
                + "{\"title\":\"同名|章\",\"start\":3,\"end\":3}]}";
        byte[] book = zip("metadata.json", meta, "cover.png", "cover", "10.png", "c", "2.png", "b", "1.png", "a");
        try (ZipFile outer = open(zip("书.cbz", book))) {
            VeneraComicsImport source = new VeneraComicsImport(outer, false, () -> {});
            File copy = source.extractComic(tmp.newFolder(), source.comics.get(0));
            assertArrayEquals(book, Files.readAllBytes(copy.toPath()));
            try (ZipFile inner = new ZipFile(copy)) {
                VeneraComicMetadata sidecar = new VeneraComicMetadata();
                sidecar.capture("metadata.json").write(inner.getInputStream(inner.getEntry("metadata.json")).readAllBytes());
                List<String> names = inner.stream().map(ZipEntry::getName).toList();
                ComicInfo info = sidecar.supplement(ComicInfo.read(inner, names));
                assertEquals("书名", info.title);
                assertEquals("作者", info.author);
                List<String> titles = new ArrayList<>();
                List<ComicFlow.Segment> segments = sidecar.split(ComicFlow.imagePages(names), titles);
                assertEquals(List.of("同名｜章", "同名｜章"), titles);
                assertNotEquals(segments.get(0).eid, segments.get(1).eid);
                assertEquals(List.of("1.png", "2.png"), segments.get(0).images);
                assertEquals(List.of("10.png"), segments.get(1).images);
            }
        }
    }

    /** 可选的分章信息无效时回退整本，不能遗漏或重复正文，也不能覆盖 ComicInfo.xml。 */
    @Test public void malformedMetadataDoesNotHidePagesOrOverrideComicInfo() throws Exception {
        List<String> pages = List.of("1.jpg", "2.jpg", "3.jpg");
        for (String second : List.of("1,3", "3,3", "2,4", "2,2", "2.0,3", "\"2\",3")) {
            String data = "{\"chapters\":[{\"title\":\"甲\",\"start\":1,\"end\":1},"
                    + "{\"title\":\"乙\",\"start\":" + second.replace(",", ",\"end\":") + "}]}";
            VeneraComicMetadata sidecar = new VeneraComicMetadata();
            sidecar.capture("metadata.json").write(data.getBytes(StandardCharsets.UTF_8));
            List<String> titles = new ArrayList<>();
            assertTrue(sidecar.split(pages, titles).isEmpty());
            assertTrue(titles.isEmpty());
        }
        try (ZipFile inner = open(zip("ComicInfo.xml", "<ComicInfo><Title>原书名</Title></ComicInfo>"))) {
            ComicInfo xml = ComicInfo.read(inner, List.of("ComicInfo.xml"));
            VeneraComicMetadata sidecar = new VeneraComicMetadata();
            sidecar.capture("metadata.json").write("{\"title\":\"其他\",\"author\":\"作者\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals("原书名", sidecar.supplement(xml).title);
            assertEquals("作者", sidecar.supplement(xml).author);
            assertNull(sidecar.capture("METADATA.JSON"));
            assertEquals("", sidecar.supplement(xml).author);
        }
    }

    /** X 元数据只有封面没有正文、封面越界或 JSON 嵌套过深时，单本失败且清理暂存。 */
    @Test public void invalidOrMetadataOnlyBooksDoNotBecomeReadableCopies() throws Exception {
        for (String cover : List.of("", "../cover.jpg", "C:/front.png", "..\\\\cover.jpg", "C:\\\\front.png")) {
            String meta = ROW.replace("}", ",\"cover\":\"" + cover + "\"}");
            try (ZipFile file = open(zip("manifest.json", MANIFEST, ROOT + "meta.json", meta, ROOT + "1.png", "p"))) {
                VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
                File work = tmp.newFolder();
                assertThrows(IOException.class, () -> source.extractComic(work, source.comics.get(0)));
                assertEquals(0, work.list().length);
            }
        }
        try (ZipFile file = open(zip("manifest.json", MANIFEST.replace("true", "false"),
                ROOT + "meta.json", ROW, ROOT + "cover.png", "c"))) {
            VeneraComicsImport source = new VeneraComicsImport(file, true, () -> {});
            assertThrows(IOException.class, () -> source.extractComic(tmp.newFolder(), source.comics.get(0)));
        }
        String nested = "{\"data\":" + "[".repeat(64) + "]".repeat(64) + "}";
        assertThrows(IOException.class, () -> VeneraComicMetadata.parse(nested.getBytes(StandardCharsets.UTF_8)));
    }
}
