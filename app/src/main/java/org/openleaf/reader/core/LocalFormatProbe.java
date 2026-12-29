package org.openleaf.reader.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Strong signatures only, for files without supported filename or MIME metadata. */
public final class LocalFormatProbe {
    private static final int ZIP_HEADER = 30;
    private static final byte[] MIMETYPE = "mimetype".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] EPUB = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
    private static final int LIMIT = ZIP_HEADER + MIMETYPE.length + EPUB.length;
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private LocalFormatProbe() {}

    public static String detect(InputStream input) throws IOException {
        byte[] bytes = new byte[LIMIT];
        int size = 0;
        while (size < bytes.length) {
            int count = input.read(bytes, size, bytes.length - size);
            if (count < 0) break;
            if (count == 0) {
                int next = input.read();
                if (next < 0) break;
                bytes[size++] = (byte) next;
            } else {
                size += count;
            }
        }
        if (size >= 8 && matches(bytes, 0, PDF) && digit(bytes[5]) && bytes[6] == '.'
                && digit(bytes[7])) return "pdf";
        // EPUB OCF requires the first entry to be stored, unencrypted, with no extra field.
        if (size == LIMIT && le32(bytes, 0) == 0x04034b50 && (le16(bytes, 6) & 9) == 0
                && le16(bytes, 8) == 0 && le32(bytes, 18) == EPUB.length
                && le32(bytes, 22) == EPUB.length && le16(bytes, 26) == MIMETYPE.length
                && le16(bytes, 28) == 0 && matches(bytes, ZIP_HEADER, MIMETYPE)
                && matches(bytes, ZIP_HEADER + MIMETYPE.length, EPUB)) return "epub";
        return null;
    }

    private static boolean digit(byte value) { return value >= '0' && value <= '9'; }

    private static boolean matches(byte[] bytes, int offset, byte[] expected) {
        for (int i = 0; i < expected.length; i++) if (bytes[offset + i] != expected[i]) return false;
        return true;
    }

    private static int le16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) | ((bytes[offset + 1] & 0xff) << 8);
    }

    private static int le32(byte[] bytes, int offset) {
        return le16(bytes, offset) | (le16(bytes, offset + 2) << 16);
    }
}
