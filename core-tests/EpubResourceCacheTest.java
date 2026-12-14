import org.openleaf.reader.core.BookParser;
import org.openleaf.reader.core.BookParser.IllustratedBook;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

/** ZIP-backed resource transport/cache tests. Reflection observes private cache/ZIP state only;
 * all resource requests use public html/image/font APIs. SFNT fixtures test transport, not glyph rendering. */
public final class EpubResourceCacheTest {
    private static final int MIB = 1024 * 1024;
    private static int passed;
    private static Path temporary;
    private static volatile long sink;
    public static void main(String[] args) throws Exception {
        temporary = Files.createTempDirectory("epub-resource-cache-");
        try {
            if (args.length > 0 && args[0].equals("--benchmark")) {
                benchmark(args.length > 1 ? Paths.get(args[1]) : null);
            } else {
                repeatAndMutation(); evictionAndLimits(); invalidAndFailure(); closeAndLifetime();
                System.out.println("PASS " + passed + " FAIL 0 (resource cache)");
            }
        } finally {
            try (java.util.stream.Stream<Path> all = Files.walk(temporary)) {
                for (Path p : all.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(p);
            }
        }
    }
    private static void repeatAndMutation() throws Exception {
        byte[] image = png(8192, 1), font = sfnt(4096, 2);
        Fixture f = fixture(new byte[][]{image}, new byte[][]{font}, null);
        try (Observed b = open(f)) {
            byte[] firstImage = b.book.image(b.images.get(0)).bytes;
            byte[] firstFont = b.book.font(b.fonts.get(0)).bytes;
            firstImage[0] = 0; firstImage[100] ^= 1; firstFont[0] = 9; firstFont[100] ^= 1;
            check(Arrays.equals(image, b.book.image(b.images.get(0)).bytes), "cold image mutation isolated");
            check(Arrays.equals(font, b.book.font(b.fonts.get(0)).bytes), "cold font mutation isolated");
            byte[] warmImage = b.book.image(b.images.get(0)).bytes;
            byte[] warmFont = b.book.font(b.fonts.get(0)).bytes;
            warmImage[1] = 0; warmFont[1] = 0;
            check(Arrays.equals(image, b.book.image(b.images.get(0)).bytes), "warm image mutation isolated");
            check(Arrays.equals(font, b.book.font(b.fonts.get(0)).bytes), "warm font mutation isolated");
            check(b.zip.opens == 2, "one real ZIP inflation per image/font: " + b.zip.opens);
            check(b.book.image("unissued") == null && b.book.font("unissued") == null, "optional unknown tokens null");
            check(b.zip.opens == 2, "unknown tokens do not read ZIP");
            check(cacheBytes(b.book) == image.length + font.length, "shared payload accounting");
        }
    }
    private static void evictionAndLimits() throws Exception {
        byte[][] images = {png(MIB, 1), png(MIB, 2), png(MIB, 3), png(MIB, 4), png(MIB + 1, 5)};
        Fixture f = fixture(images, new byte[][]{sfnt(MIB, 6), sfnt(MIB + 1, 7)}, null);
        try (Observed b = open(f)) {
            for (int i = 0; i < 4; i++) b.book.image(b.images.get(i));
            check(cacheBytes(b.book) == 4L * MIB, "exact total cap reached");
            b.book.image(b.images.get(0)); // touch oldest: image 1 becomes LRU
            b.book.font(b.fonts.get(0));
            check(cacheBytes(b.book) == 4L * MIB && cache(b.book).size() == 4, "mixed image/font budget capped");
            int reads = b.zip.opens;
            b.book.image(b.images.get(0));
            check(b.zip.opens == reads, "access order retains recently touched image");
            b.book.image(b.images.get(1));
            check(b.zip.opens == reads + 1, "least recently used image evicted by font");
            check(cacheBytes(b.book) <= 4L * MIB, "cap holds after reinsert");
            long retained = cacheBytes(b.book);
            reads = b.zip.opens;
            for (int i = 0; i < 2; i++) {
                check(Arrays.equals(images[4], b.book.image(b.images.get(4)).bytes), "large image still readable");
                check(b.book.font(b.fonts.get(1)).bytes.length == MIB + 1, "large font still readable");
            }
            check(b.zip.opens == reads + 4, "over cutoff image and font bypass cache");
            check(cacheBytes(b.book) == retained, "large resources do not displace small working set");
        }
        try (Observed b = open(fixture(new byte[][]{png(MIB - 1, 8)}, new byte[][]{sfnt(MIB - 1, 9)}, null))) {
            b.book.image(b.images.get(0)); b.book.font(b.fonts.get(0));
            b.book.image(b.images.get(0)); b.book.font(b.fonts.get(0));
            check(b.zip.opens == 2, "just below single-resource cutoff cached");
        }
    }
    private static void invalidAndFailure() throws Exception {
        byte[] mismatch = png(100, 1), badFont = sfnt(100, 2);
        ByteBuffer.wrap(badFont).putInt(20, 9999);
        Fixture f = fixture(new byte[][]{new byte[100], mismatch}, new byte[][]{badFont, sfnt(8 * MIB + 1, 4)},
                new String[]{"image/png", "image/jpeg"});
        try (Observed b = open(f)) {
            for (int round = 0; round < 2; round++) {
                check(b.book.image(b.images.get(0)) == null, "invalid image signature null");
                check(b.book.image(b.images.get(1)) == null, "image MIME mismatch null");
                check(b.book.font(b.fonts.get(0)) == null, "invalid font table bounds null");
            }
            check(b.zip.opens == 6 && cache(b.book).isEmpty(), "invalid results are not cached");
            check(b.fonts.size() == 1, "existing 8 MiB font limit still excludes oversized token");
        }
        try (Observed b = open(fixture(new byte[][]{png(512, 1)}, new byte[][]{sfnt(512, 2)}, null))) {
            b.zip.failNext = true;
            expectIo(() -> b.book.image(b.images.get(0)), "injected ZIP read failure preserved");
            check(cache(b.book).isEmpty(), "failed read not cached");
            check(b.book.image(b.images.get(0)) != null && b.zip.opens == 2, "failed resource can retry successfully");
            b.zip.failNext = true;
            expectIo(() -> b.book.font(b.fonts.get(0)), "font ZIP read failure preserved");
            check(b.book.font(b.fonts.get(0)) != null && b.zip.opens == 4, "font failure not cached");
        }
    }
    private static void closeAndLifetime() throws Exception {
        Fixture f = fixture(new byte[][]{png(512, 1)}, new byte[][]{sfnt(512, 2)}, null);
        try (Observed b = open(f); Observed other = open(f)) {
            b.book.image(b.images.get(0)); b.book.font(b.fonts.get(0));
            check(cache(other.book).isEmpty(), "cache belongs to one book instance");
            b.book.close(); b.book.close();
            check(cache(b.book).isEmpty() && cacheBytes(b.book) == 0, "close clears cache and accounting, idempotent");
            expectIo(() -> b.book.image(b.images.get(0)), "warm image requires open book");
            expectIo(() -> b.book.font(b.fonts.get(0)), "warm font requires open book");
            expectIo(() -> b.book.image("unknown"), "unknown image after close still throws");
            expectIo(() -> b.book.font("unknown"), "unknown font after close still throws");
            expectIo(() -> b.book.html(0), "HTML after close still throws");
            other.book.image(other.images.get(0));
            check(other.zip.opens == 1, "another live book remains independently usable");
        }
    }
    private static void benchmark(Path fontPath) throws Exception {
        BufferedImage image = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(70082);
        for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) image.setRGB(x, y, random.nextInt());
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream(); ImageIO.write(image, "PNG", pngOut);
        byte[] png = pngOut.toByteArray(), font = fontPath == null ? sfnt(192 * 1024, 70082) : Files.readAllBytes(fontPath);
        Fixture f = fixture(new byte[][]{png}, new byte[][]{font}, null);
        System.out.println("BENCH fresh_zip=" + Files.size(f.path) + " image_bytes=" + png.length + " font_bytes=" + font.length
                + " font_source=" + (fontPath == null ? "synthetic_sfnt_transport_only" : fontPath));
        // Fresh object for each trial; constructor preflight/HTML excluded. OS ZIP data may already be warm.
        for (int trial = 0; trial < 5; trial++) try (Observed b = open(f)) {
            long start = System.nanoTime(); long cold = loadPair(b, png, font, 1); long coldNs = System.nanoTime() - start;
            int coldReads = b.zip.opens;
            start = System.nanoTime(); long warm = loadPair(b, png, font, 300); long warmNs = System.nanoTime() - start;
            check(warm == cold * 300, "benchmark bytes/MIME match expected on every call");
            System.out.printf(Locale.ROOT, "TRIAL %d cold_pair_ms=%.3f repeat_300_pairs_ms=%.3f cold_zip_inflations=%d repeated_zip_inflations=%d inflated_bytes=%d checksum=%d%n",
                    trial, coldNs / 1e6, warmNs / 1e6, coldReads, b.zip.opens - coldReads, b.zip.bytes, warm);
            sink = warm;
        }
    }
    private static long loadPair(Observed b, byte[] image, byte[] font, int n) throws Exception {
        long sum = 0;
        for (int i = 0; i < n; i++) {
            BookParser.EpubImage a = b.book.image(b.images.get(0)); BookParser.EpubFont z = b.book.font(b.fonts.get(0));
            if (a == null || z == null || !a.mime.equals("image/png") || !z.mime.equals("font/ttf")
                    || !Arrays.equals(a.bytes, image) || !Arrays.equals(z.bytes, font)) throw new AssertionError("resource equivalence");
            sum += a.bytes.length + z.bytes.length + (a.bytes[100] & 255) + (z.bytes[100] & 255);
        }
        return sum;
    }
    private static Observed open(Fixture f) throws Exception { return new Observed(f); }
    private static final class Observed implements AutoCloseable {
        final IllustratedBook book; final CountingZip zip; final List<String> images, fonts;
        Observed(Fixture fixture) throws Exception {
            book = BookParser.openIllustrated(fixture.path.toFile());
            String html = book.html(0);
            images = tokens(html, "image"); fonts = tokens(html, "font");
            Object archive = field(book, "archive"); Field z = archive.getClass().getDeclaredField("zip"); z.setAccessible(true);
            ZipFile original = (ZipFile) z.get(archive);
            zip = new CountingZip(fixture.path.toFile()); z.set(archive, zip); original.close();
        }
        public void close() throws IOException { book.close(); }
    }
    private static final class CountingZip extends ZipFile {
        int opens; long bytes; boolean failNext;
        CountingZip(File f) throws IOException { super(f); }
        @Override public InputStream getInputStream(ZipEntry entry) throws IOException {
            opens++;
            if (failNext) { failNext = false; throw new IOException("injected resource ZIP failure"); }
            return new FilterInputStream(super.getInputStream(entry)) {
                @Override public int read() throws IOException { int n = in.read(); if (n >= 0) bytes++; return n; }
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    int n = in.read(b, off, len); if (n > 0) bytes += n; return n;
                }
            };
        }
    }
    private static Object field(Object object, String name) throws Exception {
        Field f = object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object);
    }
    private static Map<?, ?> cache(IllustratedBook book) throws Exception { return (Map<?, ?>) field(book, "resourceCache"); }
    private static long cacheBytes(IllustratedBook book) throws Exception { return ((Number) field(book, "resourceCacheBytes")).longValue(); }
    private static List<String> tokens(String html, String type) {
        List<String> result = new ArrayList<String>(); Matcher m = Pattern.compile(type + "/([0-9]+)").matcher(html);
        while (m.find()) if (!result.contains(m.group(1))) result.add(m.group(1)); return result;
    }
    private static byte[] png(int size, int seed) {
        byte[] b = new byte[size]; new Random(seed).nextBytes(b);
        byte[] signature = {(byte)137,80,78,71,13,10,26,10}; System.arraycopy(signature, 0, b, 0, 8); return b;
    }
    private static byte[] sfnt(int size, int seed) {
        byte[] b = new byte[size]; new Random(seed).nextBytes(b);
        Arrays.fill(b, 0, 28, (byte)0); ByteBuffer v = ByteBuffer.wrap(b); v.putInt(0, 0x00010000); v.putShort(4, (short)1);
        v.putInt(12, 0x74657374); v.putInt(20, 28); v.putInt(24, size - 28); return b;
    }
    private static Fixture fixture(byte[][] images, byte[][] fonts, String[] imageTypes) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        String manifest = "<item id='c' href='chapter.xhtml' media-type='application/xhtml+xml'/>";
        StringBuilder body = new StringBuilder(), css = new StringBuilder();
        for (int i = 0; i < images.length; i++) {
            String path = "image" + i + ".bin"; entries.put("OPS/" + path, images[i]);
            manifest += "<item id='i" + i + "' href='" + path + "' media-type='" + (imageTypes == null ? "image/png" : imageTypes[i]) + "'/>";
            body.append("<img src='").append(path).append("'/>");
        }
        for (int i = 0; i < fonts.length; i++) {
            String path = "font" + i + ".ttf"; entries.put("OPS/" + path, fonts[i]);
            manifest += "<item id='f" + i + "' href='" + path + "' media-type='font/ttf'/>";
            css.append("@font-face{font-family:Family").append(i).append(";src:url('").append(path).append("')}");
        }
        put(entries, "META-INF/container.xml", "<container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>");
        put(entries, "OPS/book.opf", "<package xmlns='http://www.idpf.org/2007/opf' version='3.0'><metadata xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:title>Resource cache</dc:title></metadata><manifest>" + manifest + "</manifest><spine><itemref idref='c'/></spine></package>");
        put(entries, "OPS/chapter.xhtml", "<html xmlns='http://www.w3.org/1999/xhtml'><head><title>Cache</title><style>" + css + "</style></head><body><p>Fresh resource fixture</p>" + body + "</body></html>");
        Path path = Files.createTempFile(temporary, "fresh-", ".epub");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey())); out.write(e.getValue()); out.closeEntry();
            }
        }
        return new Fixture(path);
    }
    private static final class Fixture { final Path path; Fixture(Path path) { this.path = path; } }
    private static void put(Map<String, byte[]> entries, String path, String value) { entries.put(path, value.getBytes(StandardCharsets.UTF_8)); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); passed++; }
    private interface IoAction { void run() throws Exception; }
    private static void expectIo(IoAction action, String message) throws Exception {
        try { action.run(); } catch (IOException expected) { passed++; return; } throw new AssertionError(message);
    }
}
