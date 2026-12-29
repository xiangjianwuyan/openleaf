package org.openleaf.reader.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;

/** Compares the emitted ZIP bytes to a fresh read of the saved document. */
public final class BackupExportVerification {
    private BackupExportVerification() { }

    public interface Writer {
        int write(OutputStream out) throws Exception;
    }

    public interface Reader {
        InputStream open() throws IOException;
    }

    public static final class VerificationException extends IOException {
        private VerificationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Owns the output stream. Reopening is deliberately deferred until close succeeds. */
    public static int writeAndVerify(OutputStream target, Reader reopen, Writer writer) throws Exception {
        if (target == null) throw new IOException("无法写入目标文件");
        int entries;
        String written;
        try (OutputStream out = target) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            entries = writer.write(new DigestOutputStream(out, digest));
            written = ContentContracts.toHex(digest.digest());
        }
        String actual;
        try (InputStream in = reopen.open()) {
            if (in == null) throw new IOException("目标文件没有可读流");
            actual = ContentContracts.hashHex(in);
        } catch (IOException | SecurityException error) {
            throw new VerificationException("无法重新读取目标文件", error);
        }
        if (!written.equals(actual)) {
            throw new VerificationException("目标文件与写入内容不一致", null);
        }
        return entries;
    }
}
