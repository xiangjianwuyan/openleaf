import org.openleaf.reader.core.*;
import org.openleaf.reader.core.BookParser.BookContent;
import org.openleaf.reader.core.BookParser.Chapter;
import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Generated fixtures; no downloaded books, Android or Gradle required. */
public final class ImportCompatibilityRegressionTest {
    private static Path temporary;
    private static int sequence, passed, failed;
    public static void main(String[] args) throws Exception {
        temporary = Files.createTempDirectory("openleaf-import-compat-");
        try {
            run("UTF16 LE without BOM", () -> text("Chapter 1\n这是正文\n".getBytes(StandardCharsets.UTF_16LE), "这是正文"));
            run("UTF16 BE without BOM", () -> text("Chapter 1\n这是正文\n".getBytes(StandardCharsets.UTF_16BE), "这是正文"));
            run("Big5 fallback", () -> text("第一章\n繁體測試書籍與閱讀\n".getBytes(Charset.forName("Big5")), "閱讀"));
            run("sparse damaged UTF8", () -> {
                byte[] bytes = ("第一章\n" + "可读正文和标点。\n".repeat(200)).getBytes(StandardCharsets.UTF_8);
                bytes[bytes.length - 1] = (byte) 0xFF;
                text(bytes, "可读正文");
            });
            run("BOM UTF8 truncated tail uses sparse replacement", () -> {
                byte[] body = ("第一章\n" + "可读正文和标点。\n".repeat(200)).getBytes(StandardCharsets.UTF_8);
                byte[] bytes = new byte[body.length + 4];
                bytes[0] = (byte) 0xEF; bytes[1] = (byte) 0xBB; bytes[2] = (byte) 0xBF;
                System.arraycopy(body, 0, bytes, 3, body.length);
                bytes[bytes.length - 1] = (byte) 0xE4; // incomplete final three-byte UTF-8 sequence
                text(bytes, "可读正文");
            });
            run("binary fragment rejected", () -> failure("TXT", () -> BookParser.validateForImport(file("txt", new byte[]{(byte)0x81}), "txt", null)));
            run("BOM mismatch rejected", () -> failure("BOM", () -> BookParser.validateForImport(file("txt", new byte[]{(byte)0xEF,(byte)0xBB,(byte)0xBF,(byte)0x81}), "txt", null)));
            run("dot segments and literal stars", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='./Text*/chapter.one.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                entries.put("./OPS/./Text*/chapter.one.xhtml", utf8(html("路径正文")));
                entries.put("OPS/font*/font.name*.ttf", new byte[]{1,2,3});
                epub(entries, "路径正文", 1);
            });
            run("missing manifest inferred chapter33", () -> {
                Map<String,byte[]> entries = base("", "<itemref idref='chapter33'/>");
                entries.put("OPS/Text/chapter33.xhtml", utf8(html("第三十三章正文")));
                epub(entries, "第三十三章正文", 1);
            });
            for (String directory : new String[]{"Text#", "Text?", "Text%20"}) {
                run("recovered href encodes literal " + directory, () -> {
                    Map<String,byte[]> entries = base("", "<itemref idref='chapter33'/>");
                    entries.put("OPS/" + directory + "/chapter33.xhtml", utf8(html("保留URI字面路径")));
                    epub(entries, "保留URI字面路径", 1);
                });
            }
            run("literal colon pipe star paths are local archive names", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='Text/_*::::|name.html' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                entries.put("OPS/Text/_*::::|name.html", utf8(html("特殊文件名正文")));
                entries.put("OPS/Fonts/**::**::::*******:**.ttf", new byte[]{1});
                entries.put("OPS/||:|___:___*|_|||_|*.png", new byte[]{1});
                epub(entries, "特殊文件名正文", 1);
            });
            run("identical duplicate manifest id accepted", () -> {
                String item = "<item id='one' href='one.xhtml' media-type='application/xhtml+xml'/>";
                Map<String,byte[]> entries = base(item + item, "<itemref idref='one'/>");
                entries.put("OPS/one.xhtml", utf8(html("重复声明未丢正文")));
                epub(entries, "重复声明未丢正文", 1);
            });
            run("conflicting duplicate manifest id rejected", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='a.xhtml' media-type='application/xhtml+xml'/><item id='one' href='b.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                epubFailure(zip(entries, null, 0), "定义冲突");
            });
            run("unique cover XHTML recovered without skipping", () -> {
                Map<String,byte[]> entries = base("", "<itemref idref='cover'/>");
                entries.put("OPS/Text/cover.xhtml", utf8(html("封面正文")));
                epub(entries, "封面正文", 1);
            });
            run("dangling spine rejected despite readable remainder", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='one.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/><itemref idref='chapter33'/>");
                entries.put("OPS/one.xhtml", utf8(html("保留正文")));
                epubFailure(zip(entries, null, 0), "chapter33");
            });
            run("missing spine resource rejected during import", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='missing.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                epubFailure(zip(entries, null, 0), "缺少 ZIP 条目");
            });
            run("directory spine resource rejected during import", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='Text/' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                entries.put("OPS/Text/", new byte[0]);
                epubFailure(zip(entries, null, 0), "缺少 ZIP 条目");
            });
            run("unsafe spine href rejected during import", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='../../outside.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                epubFailure(zip(entries, null, 0), "路径穿越");
            });
            run("oversized actual spine rejected without decoding", () -> {
                Map<String,byte[]> entries = base("<item id='one' href='large.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
                File file = zip(entries, "OPS/large.xhtml", BookParser.MAX_EPUB_READ_BYTES + 1);
                epubFailure(file, "资源读取超过");
            });
            run("ambiguous recovery never guesses", () -> {
                Map<String,byte[]> entries = base("", "<itemref idref='chapter33'/>");
                entries.put("OPS/A/chapter33.xhtml", utf8(html("甲")));
                entries.put("OPS/B/chapter33.xhtml", utf8(html("乙")));
                failure("缺失的 manifest", () -> BookParser.validateForImport(zip(entries, null, 0), "epub", null));
            });
            run("canonical duplicate rejected", () -> {
                Map<String,byte[]> entries = base("", "<itemref idref='chapter33'/>");
                entries.put("OPS/chapter33.xhtml", utf8(html("正文")));
                entries.put("./OPS/chapter33.xhtml", utf8(html("另一正文")));
                failure("重复路径", () -> BookParser.validateForImport(zip(entries, null, 0), "epub", null));
            });
            run("traversal rejected", () -> {
                Map<String,byte[]> entries = base("", "<itemref idref='x'/>");
                entries.put("OPS/../outside.xhtml", utf8(html("正文")));
                failure("路径穿越", () -> BookParser.validateForImport(zip(entries, null, 0), "epub", null));
            });
            run("25MiB unused font accepted", () -> {
                Map<String,byte[]> entries = readable();
                File epub = zip(entries, "OPS/font*/big.font.ttf", 25L * 1024 * 1024);
                BookParser.validateForImport(epub, "epub", null);
                check(BookParser.parse(epub, "epub").chapters.get(0).text.contains("正常正文"), "font hid text");
            });
            run("25MiB HTML accepted", () -> {
                Map<String,byte[]> entries = readable();
                entries.put("OPS/one.xhtml", utf8("<html><body><!--" + " ".repeat(25 * 1024 * 1024) + "--><p>大章正文</p></body></html>"));
                epub(entries, "大章正文", 1);
            });
            run("single entry expansion guard", () -> {
                File epub = zip(readable(), "unused.bin", BookParser.MAX_EPUB_ENTRY_BYTES + 1);
                failure("单项展开", () -> BookParser.validateForImport(epub, "epub", null));
            });
            run("forged entry size still bounded", () -> {
                File epub = zip(readable(), "forged.bin", BookParser.MAX_EPUB_ENTRY_BYTES + 1);
                byte[] bytes = Files.readAllBytes(epub.toPath()); boolean patched = false;
                for (int i = 0; i + 46 < bytes.length; i++) {
                    if (bytes[i] == 0x50 && bytes[i+1] == 0x4B && bytes[i+2] == 1 && bytes[i+3] == 2) {
                        int nameLength = (bytes[i+28]&255) | ((bytes[i+29]&255)<<8);
                        if (new String(bytes, i+46, nameLength, StandardCharsets.UTF_8).equals("forged.bin")) {
                            bytes[i+24] = 1; bytes[i+25] = bytes[i+26] = bytes[i+27] = 0; patched = true;
                        }
                    }
                }
                check(patched, "central directory not patched"); Files.write(epub.toPath(), bytes);
                failure("单项展开", () -> BookParser.validateForImport(epub, "epub", null));
            });
            run("total expansion still bounded", () -> {
                File epub = zip(readable(), null, 0);
                try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(epub))) {
                    byte[] buffer = new byte[16384];
                    for (int i = 0; i < 5; i++) {
                        zip.putNextEntry(new ZipEntry("large-" + i + ".bin"));
                        for (long remaining = 110L * 1024 * 1024; remaining > 0; remaining -= buffer.length) zip.write(buffer);
                        zip.closeEntry();
                    }
                }
                failure("总展开", () -> BookParser.validateForImport(epub, "epub", null));
            });
            run("large text streaming tolerant path", () -> {
                File txt = temporary.resolve("large.txt").toFile();
                try (OutputStream out = new FileOutputStream(txt)) {
                    byte[] block = utf8("Readable text paragraph.\n".repeat(1024));
                    for (int i = 0; i < 1400; i++) out.write(block);
                    out.write(255);
                }
                check(txt.length() > 32L * 1024 * 1024, "not on streaming path");
                BookParser.validateForImport(txt, "txt", null);
                check(TextChapterIndexer.readSample(txt, null, 100).startsWith("Readable text"), "stream text differs");
            });
            run("medium text (>512KiB) sparse trailing damaged bytes tolerated", () -> {
                File txt = temporary.resolve("medium-sparse.txt").toFile();
                try (OutputStream out = new FileOutputStream(txt)) {
                    byte[] block = utf8("第一章 正文段落可读内容。\n".repeat(1024));
                    for (int i = 0; i < 20; i++) out.write(block);
                    out.write(0xFF);
                    out.write(new byte[]{(byte) 0xE4, (byte) 0xB8});
                }
                check(txt.length() > 512L * 1024 && txt.length() < 32L * 1024 * 1024, "not on medium path");
                BookParser.validateForImport(txt, "txt", null);
                BookContent parsed = BookParser.parse(txt, "txt");
                check(!parsed.chapters.isEmpty() && parsed.chapters.get(0).text.contains("正文段落可读内容"), "medium text differs");
            });
            run("sparse dangling spine skipped when valid majority remains", () -> {
                StringBuilder manifest = new StringBuilder();
                StringBuilder spine = new StringBuilder();
                Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
                for (int i = 1; i <= 20; i++) {
                    String id = "c" + i;
                    manifest.append("<item id='").append(id).append("' href='").append(id).append(".xhtml' media-type='application/xhtml+xml'/>");
                    spine.append("<itemref idref='").append(id).append("'/>");
                    entries.put("OPS/" + id + ".xhtml", utf8(html("第" + i + "章正文")));
                }
                spine.append("<itemref idref='chapter33'/>");
                Map<String, byte[]> full = base(manifest.toString(), spine.toString());
                full.putAll(entries);
                epub(full, "第1章正文", 20);
            });
            run("detection cancellation propagates", () -> {
                File txt = file("txt", utf8("正文".repeat(10000)));
                RuntimeException cancelled = new RuntimeException("cancelled"); int[] calls = {0};
                try { BookParser.validateForImport(txt, "txt", () -> { if (++calls[0] == 3) throw cancelled; }); }
                catch (RuntimeException error) { check(error == cancelled, "cancellation replaced"); return; }
                throw new AssertionError("cancellation ignored");
            });
            System.out.println("ImportCompatibilityRegressionTest: " + passed + " passed, " + failed + " failed");
            if (failed != 0) throw new AssertionError("regressions failed: " + failed);
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(temporary)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> { try { Files.delete(path); } catch (IOException e) { throw new UncheckedIOException(e); } });
            }
        }
    }
    private static void text(byte[] bytes, String expected) throws Exception {
        File txt = file("txt", bytes);
        BookParser.validateForImport(txt, "txt", null);
        BookContent book = BookParser.parse(txt, "txt");
        StringBuilder text = new StringBuilder();
        for (Chapter c : book.chapters) text.append(c.text);
        check(text.toString().contains(expected), "decoded text: " + text);
        check(TextChapterIndexer.readSample(txt, null, 10000).contains(expected), "lazy encoding differs");
    }
    private static void epub(Map<String,byte[]> entries, String expected, int count) throws Exception {
        File file = zip(entries, null, 0);
        BookParser.validateForImport(file, "epub", null);
        BookContent book = BookParser.parse(file, "epub");
        check(book.chapters.size() == count, "chapter count");
        check(book.chapters.get(0).text.contains(expected), "text lost");
        List<String> indexed = new ArrayList<>();
        BookParser.indexEpub(file, (title, text, spine) -> indexed.add(text));
        check(indexed.size() == count && indexed.get(0).contains(expected), "index differs");
        try (BookParser.IllustratedBook illustrated = BookParser.openIllustrated(file)) {
            check(illustrated.size() == count && illustrated.html(0).contains(expected), "illustrated differs");
        }
    }
    private static Map<String,byte[]> readable() {
        Map<String,byte[]> entries = base("<item id='one' href='one.xhtml' media-type='application/xhtml+xml'/>", "<itemref idref='one'/>");
        entries.put("OPS/one.xhtml", utf8(html("正常正文"))); return entries;
    }
    private static Map<String,byte[]> base(String manifest, String spine) {
        Map<String,byte[]> entries = new LinkedHashMap<>();
        entries.put("mimetype", utf8("application/epub+zip"));
        entries.put("META-INF/container.xml", utf8("<container><rootfiles><rootfile full-path='OPS/package.opf'/></rootfiles></container>"));
        entries.put("OPS/package.opf", utf8("<package><metadata><title>测试</title></metadata><manifest>" + manifest + "</manifest><spine>" + spine + "</spine></package>"));
        return entries;
    }
    private static String html(String text) { return "<html><body><p>" + text + "</p></body></html>"; }
    private static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static File file(String ext, byte[] bytes) throws IOException {
        Path path = temporary.resolve("fixture-" + (++sequence) + "." + ext); Files.write(path, bytes); return path.toFile();
    }
    private static File zip(Map<String,byte[]> entries, String largePath, long largeBytes) throws IOException {
        File file = temporary.resolve("fixture-" + (++sequence) + ".epub").toFile();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            for (Map.Entry<String,byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry();
            }
            if (largePath != null) {
                zip.putNextEntry(new ZipEntry(largePath)); byte[] buffer = new byte[16384];
                for (long remaining = largeBytes; remaining > 0; remaining -= Math.min(remaining, buffer.length)) zip.write(buffer, 0, (int)Math.min(remaining, buffer.length));
                zip.closeEntry();
            }
        } return file;
    }
    private static void epubFailure(File file, String diagnostic) throws Exception {
        failure(diagnostic, () -> BookParser.validateForImport(file, "epub", null));
        failure(diagnostic, () -> BookParser.parse(file, "epub"));
        failure(diagnostic, () -> BookParser.indexEpub(file, (title, text, spine) -> {
            throw new AssertionError("partial spine emitted before validation failure");
        }));
        failure(diagnostic, () -> {
            try (BookParser.IllustratedBook ignored = BookParser.openIllustrated(file)) {
                throw new AssertionError("invalid illustrated book accepted");
            }
        });
    }
    private static void failure(String message, Action action) throws Exception {
        try { action.run(); } catch (IOException error) { check(error.getMessage().contains(message), error.toString()); return; }
        throw new AssertionError("expected failure: " + message);
    }
    private static void check(boolean condition, String reason) { if (!condition) throw new AssertionError(reason); }
    private static void run(String name, Action action) { try { action.run(); passed++; System.out.println("PASS " + name); } catch (Throwable error) { failed++; System.out.println("FAIL " + name + ": " + error); } }
    private interface Action { void run() throws Exception; }
}
