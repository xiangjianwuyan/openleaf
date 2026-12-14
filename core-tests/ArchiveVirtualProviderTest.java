import org.openleaf.reader.core.ArchiveVirtualProvider;
import org.openleaf.reader.core.StorageProvider.StorageEntry;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Pure JVM tests for ArchiveVirtualProvider: virtual directory tree, Zip Slip filtering,
 * streaming reads, and bounded single-entry extraction.
 */
public final class ArchiveVirtualProviderTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }

    private static void checkEq(Object actual, Object expected, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL: " + msg + " expected=" + expected + " actual=" + actual);
        }
        passed++;
    }

    public static void main(String[] args) throws Exception {
        testHelpers();
        testVirtualTreeAndZipSlipGuard();
        testBoundedExtractAndZipBombGuard();
        System.out.println("ArchiveVirtualProviderTest PASS (" + passed + " checks)");
    }

    private static void testHelpers() {
        check(ArchiveVirtualProvider.isZipArchiveName("vol1.zip"), "zip detected");
        check(ArchiveVirtualProvider.isZipArchiveName("Comic_01.CBZ"), "cbz case-insensitive");
        check(!ArchiveVirtualProvider.isZipArchiveName("book.epub"), "epub not treated as generic zip");
        check(!ArchiveVirtualProvider.isZipArchiveName(null), "null safe");
        checkEq(ArchiveVirtualProvider.guessMimeType("a.txt"), "text/plain", "txt mime");
        checkEq(ArchiveVirtualProvider.guessMimeType("cover.WEBP"), "image/webp", "webp mime");
        checkEq(ArchiveVirtualProvider.guessMimeType("track.flac"), "audio/flac", "flac mime");
        checkEq(ArchiveVirtualProvider.guessMimeType("clip.mkv"), "video/x-matroska", "mkv mime");
        checkEq(ArchiveVirtualProvider.guessMimeType("unknown.xyz"), "application/octet-stream", "fallback mime");
    }

    private static void testVirtualTreeAndZipSlipGuard() throws Exception {
        File tempZip = Files.createTempFile("openleaf-archive-test-", ".cbz").toFile();
        tempZip.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tempZip))) {
            // File nested inside implicit directories (no explicit dir entries)
            zos.putNextEntry(new ZipEntry("vol1/ch01/002.jpg"));
            zos.write("IMG2".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("vol1/ch01/001.jpg"));
            zos.write("IMG1".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("readme.txt"));
            zos.write("hello openleaf".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            // Malicious Zip Slip & absolute paths must be filtered out safely
            zos.putNextEntry(new ZipEntry("../evil.txt"));
            zos.write("BAD".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("/etc/passwd"));
            zos.write("BAD2".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        try (ArchiveVirtualProvider provider = new ArchiveVirtualProvider(tempZip)) {
            checkEq(provider.scheme(), "archive", "scheme");
            checkEq(provider.skippedUnsafeEntries(), 2, "2 unsafe entries skipped");

            List<StorageEntry> root = provider.list("");
            checkEq(root.size(), 2, "root has synthetic dir vol1 + readme.txt");
            check(root.get(0).directory, "directories sorted first");
            checkEq(root.get(0).name, "vol1", "first root item is vol1");
            checkEq(root.get(1).name, "readme.txt", "second root item is readme.txt");

            List<StorageEntry> vol1 = provider.list("vol1");
            checkEq(vol1.size(), 1, "vol1 has ch01");
            check(vol1.get(0).directory, "ch01 is directory");
            checkEq(vol1.get(0).path, "vol1/ch01", "ch01 path");

            List<StorageEntry> ch01 = provider.list("/vol1/ch01/");
            checkEq(ch01.size(), 2, "ch01 has 2 images");
            checkEq(ch01.get(0).name, "001.jpg", "sorted ascending");
            checkEq(ch01.get(1).name, "002.jpg", "sorted ascending");

            StorageEntry readmeStat = provider.stat("readme.txt");
            check(!readmeStat.directory, "readme is file");
            checkEq(readmeStat.mimeType, "text/plain", "readme mime");
            checkEq(readmeStat.size, 14L, "readme size");

            try (InputStream in = provider.openInputStream("readme.txt")) {
                byte[] buf = new byte[64];
                int n = in.read(buf);
                checkEq(new String(buf, 0, n, StandardCharsets.UTF_8), "hello openleaf", "stream content");
            }

            boolean threwOnTraversal = false;
            try {
                provider.list("../vol1");
            } catch (IllegalArgumentException expected) {
                threwOnTraversal = true;
            }
            check(threwOnTraversal, "list rejects traversal path");
        } finally {
            tempZip.delete();
        }
    }

    private static void testBoundedExtractAndZipBombGuard() throws Exception {
        File tempZip = Files.createTempFile("openleaf-archive-bomb-", ".zip").toFile();
        tempZip.deleteOnExit();
        byte[] payload = new byte[4096];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ('A' + (i % 26));
        }
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tempZip))) {
            zos.putNextEntry(new ZipEntry("data/sample.bin"));
            zos.write(payload);
            zos.closeEntry();
        }

        try (ArchiveVirtualProvider provider = new ArchiveVirtualProvider(tempZip)) {
            ByteArrayOutputStream okOut = new ByteArrayOutputStream();
            long written = provider.extractEntryTo("data/sample.bin", okOut, 8192L);
            checkEq(written, 4096L, "extract within limit succeeds");
            checkEq(okOut.size(), 4096, "extracted bytes match");

            boolean threwOverLimit = false;
            try {
                provider.extractEntryTo("data/sample.bin", new ByteArrayOutputStream(), 1024L);
            } catch (IOException expected) {
                threwOverLimit = expected.getMessage() != null && expected.getMessage().contains("安全上限");
            }
            check(threwOverLimit, "extract over limit throws IOException");
        } finally {
            tempZip.delete();
        }
    }
}
