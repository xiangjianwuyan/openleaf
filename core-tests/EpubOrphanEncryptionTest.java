import org.openleaf.reader.core.BookParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Deterministic orphan-encryption fixtures, including independent ZIP-header mutations. */
public final class EpubOrphanEncryptionTest {
    static Path dir;
    static int sequence, passed;
    interface Work { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        dir = Files.createTempDirectory("openleaf-orphan-encryption-");
        try {
            accept("missing CSS", fixture("lost.css", null));
            accept("missing XML", fixture("old/config.xml", null));
            accept("escaped absent target", fixture("old/a%20b.css", null));
            accept("inert key with local reference", keyed("lost.css", "#key1", "key1"));
            reject("key metadata with existing target", keyed("one.xhtml", "#key1", "key1"));
            reject("external key retrieval", keyed("lost.css", "https://example.invalid/key", "key1"));
            reject("unresolved key retrieval", keyed("lost.css", "#other", "key1"));
            reject("invalid key id", keyed("lost.css", "#key1", "../key1"));
            Map<String,byte[]> duplicateKey = keyed("lost.css", "#key1", "key1");
            String keyXml = new String(duplicateKey.get("META-INF/encryption.xml"), StandardCharsets.UTF_8);
            duplicateKey.put("META-INF/encryption.xml", b(keyXml.replace("</encryption>", keyRecord("key1") + "</encryption>")));
            reject("duplicate key id", duplicateKey);
            Map<String,byte[]> transform = keyed("lost.css", "#key1", "key1");
            transform.put("META-INF/encryption.xml", b(new String(transform.get("META-INF/encryption.xml"), StandardCharsets.UTF_8).replace("</KeyInfo>", "<Transforms/></KeyInfo>")));
            reject("key reference transforms", transform);
            Map<String,byte[]> wrongRoot = fixture("lost.css", null);
            wrongRoot.put("META-INF/encryption.xml", b("<wrapper>" + record("lost.css") + "</wrapper>"));
            reject("wrong encryption root", wrongRoot);
            Map<String,byte[]> duplicateCipher = fixture("lost.css", null);
            duplicateCipher.put("META-INF/encryption.xml", b("<encryption>" + record("lost.css").replace("</EncryptedData>", "<CipherData/></EncryptedData>") + "</encryption>"));
            reject("duplicate CipherData", duplicateCipher);
            reject("existing target", fixture("OPS/one.xhtml", null));
            reject("OPF relative target", fixture("one.xhtml", null));
            reject("same leaf alias", fixture("elsewhere/one.xhtml", null));
            reject("case alias", fixture("ONE.XHTML", null));
            for (String target : new String[]{"", "old/", "../old.css", "%2e%2e/old.css", "https://a/b", "/old.css", "old.css#x", "old.css?q", "a//b", "a/./b"})
                reject("unsafe target " + target, fixture(target, null));
            Map<String,byte[]> rights = fixture("lost.css", null);
            rights.put("META-INF/rights.xml", b("<rights/>")); reject("rights", rights);
            Map<String,byte[]> license = fixture("lost.css", null);
            license.put("META-INF/license.lcpl", b("{}")); reject("license", license);
            Map<String,byte[]> directory = fixture("lost.css", null);
            directory.put("OPS/lost.css/", new byte[0]); reject("directory alias", directory);
            Map<String,byte[]> literal = fixture("lost.css", null);
            literal.put("OPS/%6cost.css", b("hidden")); reject("escaped ZIP alias", literal);
            Map<String,byte[]> missing = fixture("lost.css", null);
            missing.put("META-INF/encryption.xml", b("<encryption><EncryptedData><EncryptionMethod Algorithm='AES'/></EncryptedData></encryption>"));
            reject("missing CipherReference", missing);
            Map<String,byte[]> multiple = fixture("lost.css", null);
            multiple.put("META-INF/encryption.xml", b("<encryption>" + record("lost.css") + record("one.xhtml") + "</encryption>"));
            reject("each record checked", multiple);
            Map<String,byte[]> malformed = fixture("lost.css", null);
            malformed.put("META-INF/encryption.xml", b("<encryption><EncryptedData>")); reject("malformed metadata", malformed);
            reject("later invalid bytes", fixture("lost.css", new byte[]{(byte)255}));
            reject("later non HTML XML", fixture("lost.css", b("<root><body>text</body></root>")));
            reject("later missing body", fixture("lost.css", b("<html><head/></html>")));
            accept("existing controlled HTML recovery", fixture("lost.css", b("<html><body><p>second<br>text</body></html>")));
            acceptFile("maximum ZIP comment", zip(fixture("lost.css", null), "x".repeat(65535)));
            File normal = zip(fixture("lost.css", null));
            byte[] bytes = Files.readAllBytes(normal.toPath());
            mutateReject("local encryption flag", bytes, 0x04034b50, 6, 1);
            mutateReject("central encryption flag", bytes, 0x02014b50, 8, 1);
            mutateReject("central strong encryption flag", bytes, 0x02014b50, 8, 64);
            mutateReject("multidisk", bytes, 0x06054b50, 4, 1);
            mutateReject("ZIP64 uncertainty", bytes, 0x06054b50, 10, 255);
            byte[] mismatch = bytes.clone(); int central = signature(mismatch, 0x02014b50); mismatch[central + 46] ^= 1;
            rejectFile("local/CEN name mismatch", save(mismatch));
            System.out.println("EpubOrphanEncryptionTest: " + passed + " passed, 0 failed");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException e) { throw new UncheckedIOException(e); } });
            }
        }
    }
    static void accept(String label, Map<String,byte[]> entries) throws Exception {
        acceptFile(label, zip(entries));
    }
    static void acceptFile(String label, File file) throws Exception {
        BookParser.validateForImport(file,"epub",null);
        if (BookParser.parse(file,"epub").chapters.isEmpty()) throw new AssertionError(label);
        int[] emitted = {0}; BookParser.indexEpub(file,(title,text,spine)->emitted[0]++);
        if (emitted[0] == 0) throw new AssertionError(label);
        try (BookParser.IllustratedBook book = BookParser.openIllustrated(file)) { }
        BookParser.discoverCover(file);
        passed++; System.out.println("PASS " + label);
    }
    static void reject(String label, Map<String,byte[]> entries) throws Exception { rejectFile(label,zip(entries)); }
    static void rejectFile(String label, File file) throws Exception {
        fail(label + " validate", () -> BookParser.validateForImport(file,"epub",null));
        fail(label + " parse", () -> BookParser.parse(file,"epub"));
        int[] emitted = {0}; fail(label + " index", () -> BookParser.indexEpub(file,(title,text,spine)->emitted[0]++));
        if (emitted[0] != 0) throw new AssertionError(label + " partial sink output=" + emitted[0]);
        fail(label + " illustrated", () -> { try (BookParser.IllustratedBook book = BookParser.openIllustrated(file)) { } });
        fail(label + " cover", () -> BookParser.discoverCover(file));
        passed++; System.out.println("PASS " + label);
    }
    static void fail(String label, Work work) throws Exception {
        try { work.run(); } catch (IOException expected) { return; }
        throw new AssertionError(label + " accepted");
    }
    static Map<String,byte[]> fixture(String target, byte[] second) {
        Map<String,byte[]> e = new LinkedHashMap<>();
        e.put("mimetype",b("application/epub+zip"));
        e.put("META-INF/container.xml",b("<container><rootfiles><rootfile full-path='OPS/package.opf'/></rootfiles></container>"));
        e.put("OPS/package.opf",b("<package><metadata><title>Test</title></metadata><manifest><item id='one' href='one.xhtml' media-type='application/xhtml+xml'/><item id='two' href='two.xhtml' media-type='application/xhtml+xml'/></manifest><spine><itemref idref='one'/><itemref idref='two'/></spine></package>"));
        e.put("OPS/one.xhtml",b("<html><body><p>first readable chapter</p></body></html>"));
        e.put("OPS/two.xhtml",second == null ? b("<html><body><p>second readable chapter</p></body></html>") : second);
        e.put("META-INF/encryption.xml",b("<encryption>" + record(target) + "</encryption>"));
        return e;
    }
    static String record(String target) { return "<EncryptedData><EncryptionMethod Algorithm='http://www.w3.org/2001/04/xmlenc#aes128-cbc'/><CipherData><CipherReference URI='" + target.replace("&","&amp;").replace("'","&apos;") + "'/></CipherData></EncryptedData>"; }
    static String keyRecord(String id) {
        return "<EncryptedKey Id='" + id + "'><EncryptionMethod Algorithm='urn:test:wrap'/><KeyInfo><KeyName>test</KeyName></KeyInfo><CipherData><CipherValue>YWJj</CipherValue></CipherData></EncryptedKey>";
    }
    static Map<String,byte[]> keyed(String target, String ref, String id) {
        Map<String,byte[]> e = fixture(target, null);
        String data = record(target).replace("<CipherData>", "<KeyInfo><RetrievalMethod URI='" + ref + "' Type='http://www.w3.org/2001/04/xmlenc#EncryptedKey'/></KeyInfo><CipherData>");
        e.put("META-INF/encryption.xml", b("<encryption>" + keyRecord(id) + data + "</encryption>"));
        return e;
    }
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static File zip(Map<String,byte[]> entries) throws Exception {
        return zip(entries, "");
    }
    static File zip(Map<String,byte[]> entries, String comment) throws Exception {
        File f = dir.resolve("fixture-" + sequence++ + ".epub").toFile();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            z.setComment(comment);
            for (Map.Entry<String,byte[]> e : entries.entrySet()) { z.putNextEntry(new ZipEntry(e.getKey())); z.write(e.getValue()); z.closeEntry(); }
        } return f;
    }
    static File save(byte[] bytes) throws Exception { Path p=dir.resolve("mutated-" + sequence++ + ".epub"); Files.write(p,bytes); return p.toFile(); }
    static int signature(byte[] b,int value) {
        for(int i=0;i+4<=b.length;i++) if((b[i]&255)==(value&255)&&(b[i+1]&255)==((value>>>8)&255)&&(b[i+2]&255)==((value>>>16)&255)&&(b[i+3]&255)==((value>>>24)&255))return i;
        throw new AssertionError("signature absent");
    }
    static void mutateReject(String label,byte[] original,int sig,int field,int bits) throws Exception {
        byte[] bytes=original.clone(); bytes[signature(bytes,sig)+field]|=(byte)bits; rejectFile(label,save(bytes));
    }
}
