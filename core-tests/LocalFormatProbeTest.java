import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.io.ByteArrayOutputStream;
import org.openleaf.reader.core.LocalFormatProbe;

public class LocalFormatProbeTest {
    public static void main(String[] args) throws Exception {
        expect("pdf", probe(ascii("%PDF-1.7\n")));
        expect("epub", probe(zip("mimetype", "application/epub+zip")));
        expect(null, probe(zip("mimetype", "application/epub+zipx")));
        expect(null, probe(zip("mimetype", "application/zip")));
        expect(null, probe(zip("page.jpg", "application/epub+zip")));
        expect(null, probe(Arrays.copyOf(zip("mimetype", "application/epub+zip"), 57)));
        expect(null, probe(ascii("%PDF-")));
        expect(null, probe(ascii("ordinary text")));
        expect(null, probe(new byte[0]));
        byte[] epub = zip("mimetype", "application/epub+zip");
        epub[8] = 8; // A compressed EPUB marker is not a strong signature.
        expect(null, probe(epub));
        epub[8] = 0;
        epub[6] = 1;
        expect(null, probe(epub));
        ByteArrayInputStream bounded = new ByteArrayInputStream(new byte[4096]);
        LocalFormatProbe.detect(bounded);
        if (bounded.available() != 4096 - 58) throw new AssertionError("probe read budget");
    }

    private static String probe(byte[] bytes) throws IOException {
        return LocalFormatProbe.detect(new ByteArrayInputStream(bytes) {
            @Override public synchronized int read(byte[] out, int offset, int len) {
                return super.read(out, offset, Math.min(1, len));
            }
        });
    }

    private static byte[] zip(String name, String value) throws IOException {
        byte[] data = ascii(value);
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(sink)) {
            ZipEntry entry = new ZipEntry(name);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(data.length);
            CRC32 crc = new CRC32();
            crc.update(data);
            entry.setCrc(crc.getValue());
            zip.putNextEntry(entry);
            zip.write(data);
        }
        return sink.toByteArray();
    }

    private static byte[] ascii(String value) { return value.getBytes(StandardCharsets.US_ASCII); }

    private static void expect(String wanted, String actual) {
        if (!java.util.Objects.equals(wanted, actual)) {
            throw new AssertionError("expected " + wanted + ", got " + actual);
        }
    }
}
