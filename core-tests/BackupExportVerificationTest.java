package org.openleaf.reader.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class BackupExportVerificationTest {
    public static void main(String[] args) throws Exception {
        Target target = new Target();
        int count = export(target, bytes -> bytes);
        require(count == 1 && target.closed && target.size() > 0, "valid ZIP result");
        expectMismatch(bytes -> Arrays.copyOf(bytes, bytes.length - 1));
        expectMismatch(bytes -> { bytes[10] ^= 1; return bytes; });
        expectMismatch(bytes -> Arrays.copyOf(bytes, bytes.length + 1));
        try {
            BackupExportVerification.writeAndVerify(new Target(), () -> null, BackupExportVerificationTest::writeZip);
            throw new AssertionError("missing read stream accepted");
        } catch (BackupExportVerification.VerificationException expected) {
            require(expected.getCause() instanceof IOException, "read error retained");
        }
        Target failedClose = new Target() {
            @Override public void close() throws IOException { throw new IOException("close failed"); }
        };
        try {
            BackupExportVerification.writeAndVerify(failedClose, () -> {
                throw new AssertionError("reopened after close failed");
            }, BackupExportVerificationTest::writeZip);
            throw new AssertionError("failed close accepted");
        } catch (IOException expected) {
            require("close failed".equals(expected.getMessage()), "close failure preserved");
        }
        System.out.println("PASS: 6 backup export verification checks");
    }

    private static int writeZip(java.io.OutputStream out) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(out);
        zip.putNextEntry(new ZipEntry("data/books.json"));
        zip.write(new byte[]{'[', ']'});
        zip.closeEntry();
        zip.finish();
        return 1;
    }

    private static int export(Target out, java.util.function.UnaryOperator<byte[]> readback) throws Exception {
        return BackupExportVerification.writeAndVerify(out, () -> {
            require(out.closed, "reopened before output closed");
            return new ByteArrayInputStream(readback.apply(out.toByteArray()));
        }, BackupExportVerificationTest::writeZip);
    }

    private static void expectMismatch(java.util.function.UnaryOperator<byte[]> readback) throws Exception {
        try {
            export(new Target(), readback);
            throw new AssertionError("changed ZIP accepted");
        } catch (BackupExportVerification.VerificationException expected) {
            require(expected.getCause() == null, "expected a mismatch, not inability to read");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static class Target extends ByteArrayOutputStream {
        boolean closed;
        @Override public void close() throws IOException { closed = true; }
    }
}
