package org.openleaf.reader.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 纯 Java 音频文件元数据读写器（无外部依赖，洁净室实现）：
 * <ul>
 *   <li><b>读取内嵌歌词与基础标签</b>：MP3 (ID3v2.3/2.4 USLT/TIT2/TPE1/TALB)、FLAC (Vorbis Comment LYRICS/UNSYNCEDLYRICS/TITLE/ARTIST/ALBUM)、MP4/M4A (ilst ©lyr/©nam/©ART/©alb)。</li>
 *   <li><b>修改并回写元数据</b>：MP3 (ID3v2.3 头部重建/替换，保留原有非目标帧与音频体)、FLAC (Vorbis Comment 块重建/替换，保留 STREAMINFO/PICTURE/音频帧)。</li>
 * </ul>
 */
public final class AudioTagEditor {

    public static final class TagData {
        public final String title;
        public final String artist;
        public final String album;
        public final String lyrics;

        public TagData(String title, String artist, String album, String lyrics) {
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.album = album == null ? "" : album.trim();
            this.lyrics = lyrics == null ? "" : lyrics.trim();
        }

        public boolean hasLyrics() {
            return !lyrics.isEmpty();
        }
    }

    public static final class WriteResult {
        public final boolean ok;
        public final String format;
        public final String message;
        public final byte[] bytes;

        private WriteResult(boolean ok, String format, String message, byte[] bytes) {
            this.ok = ok;
            this.format = format;
            this.message = message;
            this.bytes = bytes;
        }

        public static WriteResult success(String format, byte[] bytes, String message) {
            return new WriteResult(true, format, message, bytes);
        }

        public static WriteResult unsupported(String format, String message) {
            return new WriteResult(false, format, message, null);
        }
    }

    private AudioTagEditor() {}

    public static String detectFormat(byte[] data, String fileName) {
        if (data != null && data.length >= 4) {
            if (data[0] == 'f' && data[1] == 'L' && data[2] == 'a' && data[3] == 'C') return "flac";
            if (data[0] == 'I' && data[1] == 'D' && data[2] == '3') return "mp3";
            if (data.length >= 8 && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') return "mp4";
            if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0) return "mp3";
        }
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".flac")) return "flac";
        if (lower.endsWith(".mp3")) return "mp3";
        if (lower.endsWith(".m4a") || lower.endsWith(".mp4") || lower.endsWith(".aac")) return "mp4";
        return "unknown";
    }

    public static TagData readTags(byte[] data, String fileName) {
        if (data == null || data.length < 4) return new TagData("", "", "", "");
        String fmt = detectFormat(data, fileName);
        if ("flac".equals(fmt)) return readFlacTags(data);
        if ("mp3".equals(fmt)) return readId3v2Tags(data);
        if ("mp4".equals(fmt)) return readMp4Tags(data);
        return new TagData("", "", "", "");
    }

    public static String extractLyrics(byte[] data, String fileName) {
        return readTags(data, fileName).lyrics;
    }

    public static WriteResult writeTags(byte[] data, String fileName, TagData tags) {
        if (data == null || data.length < 4) {
            return WriteResult.unsupported("unknown", "音频数据为空");
        }
        if (tags == null) tags = new TagData("", "", "", "");
        String fmt = detectFormat(data, fileName);
        if ("mp3".equals(fmt)) {
            byte[] out = writeId3v2Tags(data, tags);
            return WriteResult.success("mp3", out, "已写入 MP3 (ID3v2.3) 标签");
        }
        if ("flac".equals(fmt)) {
            byte[] out = writeFlacTags(data, tags);
            if (out == null) return WriteResult.unsupported("flac", "FLAC 元数据块结构异常，未修改原文件");
            return WriteResult.success("flac", out, "已写入 FLAC (Vorbis Comment) 标签");
        }
        return WriteResult.unsupported(fmt, "当前格式（" + fmt.toUpperCase(Locale.ROOT) + "）仅支持读取元数据与更新曲库索引，暂不支持直接改写文件头");
    }

    // ==================== MP3 ID3v2.3 / ID3v2.4 ====================

    private static TagData readId3v2Tags(byte[] data) {
        if (data.length < 10 || data[0] != 'I' || data[1] != 'D' || data[2] != '3') {
            return new TagData("", "", "", "");
        }
        int major = data[3] & 0xFF;
        if (major != 3 && major != 4) return new TagData("", "", "", "");
        int flags = data[5] & 0xFF;
        int tagSize = readSynchsafe32(data, 6);
        int end = Math.min(data.length, 10 + tagSize);
        int pos = 10;
        if ((flags & 0x40) != 0 && pos + 4 <= end) {
            int extSize = major == 4 ? readSynchsafe32(data, pos) : readBe32(data, pos);
            pos += (major == 4 ? extSize : extSize + 4);
        }
        String title = "", artist = "", album = "", lyrics = "";
        while (pos + 10 <= end) {
            if (data[pos] == 0) break;
            String frameId = new String(data, pos, 4, StandardCharsets.ISO_8859_1);
            int frameSize = major == 4 ? readSynchsafe32(data, pos + 4) : readBe32(data, pos + 4);
            pos += 10;
            if (frameSize <= 0 || pos + frameSize > end) break;
            if ("TIT2".equals(frameId)) title = decodeId3TextFrame(data, pos, frameSize);
            else if ("TPE1".equals(frameId)) artist = decodeId3TextFrame(data, pos, frameSize);
            else if ("TALB".equals(frameId)) album = decodeId3TextFrame(data, pos, frameSize);
            else if ("USLT".equals(frameId) && lyrics.isEmpty()) lyrics = decodeId3UsltFrame(data, pos, frameSize);
            pos += frameSize;
        }
        return new TagData(title, artist, album, lyrics);
    }

    private static byte[] writeId3v2Tags(byte[] data, TagData tags) {
        int audioOffset = 0;
        List<byte[]> preservedFrames = new ArrayList<>();
        if (data.length >= 10 && data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
            int major = data[3] & 0xFF;
            int flags = data[5] & 0xFF;
            int tagSize = readSynchsafe32(data, 6);
            int end = Math.min(data.length, 10 + tagSize);
            audioOffset = end;
            int pos = 10;
            if ((flags & 0x40) != 0 && pos + 4 <= end) {
                int extSize = major == 4 ? readSynchsafe32(data, pos) : readBe32(data, pos);
                pos += (major == 4 ? extSize : extSize + 4);
            }
            if (major == 3 || major == 4) {
                while (pos + 10 <= end) {
                    if (data[pos] == 0) break;
                    String frameId = new String(data, pos, 4, StandardCharsets.ISO_8859_1);
                    int frameSize = major == 4 ? readSynchsafe32(data, pos + 4) : readBe32(data, pos + 4);
                    int bodyStart = pos + 10;
                    if (frameSize <= 0 || bodyStart + frameSize > end) break;
                    boolean replace = "TIT2".equals(frameId) || "TPE1".equals(frameId) || "TALB".equals(frameId)
                            || ("USLT".equals(frameId) && !tags.lyrics.isEmpty());
                    if (!replace && major == 3) {
                        preservedFrames.add(Arrays.copyOfRange(data, pos, bodyStart + frameSize));
                    }
                    pos = bodyStart + frameSize;
                }
            }
        }
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        for (byte[] f : preservedFrames) frames.write(f, 0, f.length);
        if (!tags.title.isEmpty()) writeId3v23TextFrame(frames, "TIT2", tags.title);
        if (!tags.artist.isEmpty()) writeId3v23TextFrame(frames, "TPE1", tags.artist);
        if (!tags.album.isEmpty()) writeId3v23TextFrame(frames, "TALB", tags.album);
        if (!tags.lyrics.isEmpty()) writeId3v23UsltFrame(frames, tags.lyrics);

        byte[] frameBytes = frames.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(10 + frameBytes.length + (data.length - audioOffset));
        out.write('I');
        out.write('D');
        out.write('3');
        out.write(3); // ID3v2.3
        out.write(0);
        out.write(0);
        writeSynchsafe32(out, frameBytes.length);
        out.write(frameBytes, 0, frameBytes.length);
        out.write(data, audioOffset, data.length - audioOffset);
        return out.toByteArray();
    }

    private static void writeId3v23TextFrame(ByteArrayOutputStream out, String frameId, String value) {
        byte[] textBytes = encodeUtf16LeWithBom(value);
        byte[] idBytes = frameId.getBytes(StandardCharsets.ISO_8859_1);
        out.write(idBytes, 0, 4);
        writeBe32(out, 1 + textBytes.length);
        out.write(0);
        out.write(0);
        out.write(1); // UTF-16 with BOM
        out.write(textBytes, 0, textBytes.length);
    }

    private static void writeId3v23UsltFrame(ByteArrayOutputStream out, String lyrics) {
        byte[] textBytes = encodeUtf16LeWithBom(lyrics);
        byte[] idBytes = "USLT".getBytes(StandardCharsets.ISO_8859_1);
        // encoding(1) + lang(3: "xxx") + empty desc(2: 0x00,0x00) + textBytes
        int payloadLen = 1 + 3 + 2 + textBytes.length;
        out.write(idBytes, 0, 4);
        writeBe32(out, payloadLen);
        out.write(0);
        out.write(0);
        out.write(1); // UTF-16 with BOM
        out.write('x');
        out.write('x');
        out.write('x');
        out.write(0);
        out.write(0);
        out.write(textBytes, 0, textBytes.length);
    }

    private static byte[] encodeUtf16LeWithBom(String s) {
        byte[] raw = s.getBytes(StandardCharsets.UTF_16LE);
        byte[] out = new byte[raw.length + 2];
        out[0] = (byte) 0xFF;
        out[1] = (byte) 0xFE;
        System.arraycopy(raw, 0, out, 2, raw.length);
        return out;
    }

    private static String decodeId3TextFrame(byte[] data, int off, int len) {
        if (len <= 1) return "";
        int enc = data[off] & 0xFF;
        return decodeId3String(data, off + 1, len - 1, enc).trim();
    }

    private static String decodeId3UsltFrame(byte[] data, int off, int len) {
        if (len <= 5) return "";
        int enc = data[off] & 0xFF;
        int pos = off + 4; // skip encoding + 3-byte lang
        int end = off + len;
        if (enc == 1 || enc == 2) {
            while (pos + 1 < end) {
                if (data[pos] == 0 && data[pos + 1] == 0) {
                    pos += 2;
                    break;
                }
                pos += 2;
            }
        } else {
            while (pos < end) {
                if (data[pos] == 0) {
                    pos++;
                    break;
                }
                pos++;
            }
        }
        if (pos >= end) return "";
        return decodeId3String(data, pos, end - pos, enc).trim();
    }

    private static String decodeId3String(byte[] data, int off, int len, int enc) {
        if (len <= 0) return "";
        if (enc == 0) return stripTrailingNulls(new String(data, off, len, StandardCharsets.ISO_8859_1));
        if (enc == 3) return stripTrailingNulls(new String(data, off, len, StandardCharsets.UTF_8));
        if (enc == 2) return stripTrailingNulls(new String(data, off, len, StandardCharsets.UTF_16BE));
        if (enc == 1) {
            if (len >= 2 && (data[off] & 0xFF) == 0xFF && (data[off + 1] & 0xFF) == 0xFE) {
                return stripTrailingNulls(new String(data, off + 2, len - 2, StandardCharsets.UTF_16LE));
            }
            if (len >= 2 && (data[off] & 0xFF) == 0xFE && (data[off + 1] & 0xFF) == 0xFF) {
                return stripTrailingNulls(new String(data, off + 2, len - 2, StandardCharsets.UTF_16BE));
            }
            return stripTrailingNulls(new String(data, off, len, StandardCharsets.UTF_16));
        }
        return stripTrailingNulls(new String(data, off, len, StandardCharsets.UTF_8));
    }

    private static String stripTrailingNulls(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\0') end--;
        return s.substring(0, end);
    }

    // ==================== FLAC Vorbis Comment ====================

    private static TagData readFlacTags(byte[] data) {
        if (data.length < 8 || data[0] != 'f' || data[1] != 'L' || data[2] != 'a' || data[3] != 'C') {
            return new TagData("", "", "", "");
        }
        int pos = 4;
        String title = "", artist = "", album = "", lyrics = "";
        while (pos + 4 <= data.length) {
            int header = data[pos] & 0xFF;
            boolean isLast = (header & 0x80) != 0;
            int blockType = header & 0x7F;
            int blockLen = ((data[pos + 1] & 0xFF) << 16) | ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            pos += 4;
            if (pos + blockLen > data.length) break;
            if (blockType == 4) { // VORBIS_COMMENT
                int p = pos;
                int end = pos + blockLen;
                if (p + 4 <= end) {
                    int vendorLen = readLe32(data, p);
                    p += 4 + Math.max(0, vendorLen);
                    if (p + 4 <= end) {
                        int count = readLe32(data, p);
                        p += 4;
                        for (int i = 0; i < count && p + 4 <= end; i++) {
                            int cLen = readLe32(data, p);
                            p += 4;
                            if (cLen < 0 || p + cLen > end) break;
                            String entry = new String(data, p, cLen, StandardCharsets.UTF_8);
                            p += cLen;
                            int eq = entry.indexOf('=');
                            if (eq <= 0) continue;
                            String key = entry.substring(0, eq).toUpperCase(Locale.ROOT);
                            String val = entry.substring(eq + 1);
                            if ("TITLE".equals(key)) title = val;
                            else if ("ARTIST".equals(key)) artist = val;
                            else if ("ALBUM".equals(key)) album = val;
                            else if (("LYRICS".equals(key) || "UNSYNCEDLYRICS".equals(key)) && lyrics.isEmpty()) lyrics = val;
                        }
                    }
                }
                break;
            }
            pos += blockLen;
            if (isLast) break;
        }
        return new TagData(title, artist, album, lyrics);
    }

    private static byte[] writeFlacTags(byte[] data, TagData tags) {
        if (data.length < 8 || data[0] != 'f' || data[1] != 'L' || data[2] != 'a' || data[3] != 'C') {
            return null;
        }
        int pos = 4;
        List<int[]> otherBlocks = new ArrayList<>(); // {blockType, offset, len}
        String vendor = "OpenLeaf";
        List<String> preservedComments = new ArrayList<>();
        boolean sawLast = false;
        while (pos + 4 <= data.length) {
            int header = data[pos] & 0xFF;
            boolean isLast = (header & 0x80) != 0;
            int blockType = header & 0x7F;
            int blockLen = ((data[pos + 1] & 0xFF) << 16) | ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            int bodyStart = pos + 4;
            if (bodyStart + blockLen > data.length) return null;
            if (blockType == 4) {
                int p = bodyStart;
                int end = bodyStart + blockLen;
                if (p + 4 <= end) {
                    int vendorLen = readLe32(data, p);
                    p += 4;
                    if (vendorLen >= 0 && p + vendorLen <= end) {
                        vendor = new String(data, p, vendorLen, StandardCharsets.UTF_8);
                        p += vendorLen;
                    }
                    if (p + 4 <= end) {
                        int count = readLe32(data, p);
                        p += 4;
                        for (int i = 0; i < count && p + 4 <= end; i++) {
                            int cLen = readLe32(data, p);
                            p += 4;
                            if (cLen < 0 || p + cLen > end) break;
                            String entry = new String(data, p, cLen, StandardCharsets.UTF_8);
                            p += cLen;
                            int eq = entry.indexOf('=');
                            String key = eq > 0 ? entry.substring(0, eq).toUpperCase(Locale.ROOT) : "";
                            boolean replace = "TITLE".equals(key) || "ARTIST".equals(key) || "ALBUM".equals(key)
                                    || (("LYRICS".equals(key) || "UNSYNCEDLYRICS".equals(key)) && !tags.lyrics.isEmpty());
                            if (!replace) preservedComments.add(entry);
                        }
                    }
                }
            } else {
                otherBlocks.add(new int[]{blockType, bodyStart, blockLen});
            }
            pos = bodyStart + blockLen;
            if (isLast) {
                sawLast = true;
                break;
            }
        }
        if (!sawLast || otherBlocks.isEmpty()) return null;

        List<String> comments = new ArrayList<>(preservedComments);
        if (!tags.title.isEmpty()) comments.add("TITLE=" + tags.title);
        if (!tags.artist.isEmpty()) comments.add("ARTIST=" + tags.artist);
        if (!tags.album.isEmpty()) comments.add("ALBUM=" + tags.album);
        if (!tags.lyrics.isEmpty()) comments.add("LYRICS=" + tags.lyrics);

        ByteArrayOutputStream vc = new ByteArrayOutputStream();
        byte[] vendorBytes = vendor.getBytes(StandardCharsets.UTF_8);
        writeLe32(vc, vendorBytes.length);
        vc.write(vendorBytes, 0, vendorBytes.length);
        writeLe32(vc, comments.size());
        for (String c : comments) {
            byte[] cb = c.getBytes(StandardCharsets.UTF_8);
            writeLe32(vc, cb.length);
            vc.write(cb, 0, cb.length);
        }
        byte[] vcBytes = vc.toByteArray();

        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + vcBytes.length + 16);
        out.write('f');
        out.write('L');
        out.write('a');
        out.write('C');
        for (int[] blk : otherBlocks) {
            out.write(blk[0] & 0x7F); // not last
            writeBe24(out, blk[2]);
            out.write(data, blk[1], blk[2]);
        }
        out.write(0x80 | 4); // last block = VORBIS_COMMENT
        writeBe24(out, vcBytes.length);
        out.write(vcBytes, 0, vcBytes.length);
        out.write(data, pos, data.length - pos);
        return out.toByteArray();
    }

    // ==================== MP4 / M4A (read-only ilst) ====================

    private static TagData readMp4Tags(byte[] data) {
        String[] fields = new String[]{"", "", "", ""}; // title, artist, album, lyrics
        scanMp4Boxes(data, 0, data.length, fields);
        return new TagData(fields[0], fields[1], fields[2], fields[3]);
    }

    private static void scanMp4Boxes(byte[] data, int start, int end, String[] fields) {
        int pos = start;
        while (pos + 8 <= end) {
            long size = readBe32Unsigned(data, pos);
            int headerLen = 8;
            if (size == 1 && pos + 16 <= end) {
                size = readBe64(data, pos + 8);
                headerLen = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < headerLen || pos + size > end) break;
            String type = new String(data, pos + 4, 4, StandardCharsets.ISO_8859_1);
            int bodyStart = pos + headerLen;
            int boxEnd = (int) (pos + size);
            if ("moov".equals(type) || "udta".equals(type) || "ilst".equals(type)) {
                scanMp4Boxes(data, bodyStart, boxEnd, fields);
            } else if ("meta".equals(type)) {
                if (bodyStart + 4 <= boxEnd) scanMp4Boxes(data, bodyStart + 4, boxEnd, fields);
            } else if ("\u00A9nam".equals(type)) {
                fields[0] = readMp4DataAtom(data, bodyStart, boxEnd);
            } else if ("\u00A9ART".equals(type)) {
                fields[1] = readMp4DataAtom(data, bodyStart, boxEnd);
            } else if ("\u00A9alb".equals(type)) {
                fields[2] = readMp4DataAtom(data, bodyStart, boxEnd);
            } else if ("\u00A9lyr".equals(type)) {
                fields[3] = readMp4DataAtom(data, bodyStart, boxEnd);
            }
            pos = boxEnd;
        }
    }

    private static String readMp4DataAtom(byte[] data, int start, int end) {
        int pos = start;
        while (pos + 8 <= end) {
            long size = readBe32Unsigned(data, pos);
            if (size < 8 || pos + size > end) break;
            String type = new String(data, pos + 4, 4, StandardCharsets.ISO_8859_1);
            if ("data".equals(type) && size > 16) {
                return new String(data, pos + 16, (int) (size - 16), StandardCharsets.UTF_8).trim();
            }
            pos += (int) size;
        }
        return "";
    }

    // ==================== Byte Helpers ====================

    private static int readSynchsafe32(byte[] d, int off) {
        return ((d[off] & 0x7F) << 21) | ((d[off + 1] & 0x7F) << 14) | ((d[off + 2] & 0x7F) << 7) | (d[off + 3] & 0x7F);
    }

    private static void writeSynchsafe32(ByteArrayOutputStream out, int v) {
        out.write((v >> 21) & 0x7F);
        out.write((v >> 14) & 0x7F);
        out.write((v >> 7) & 0x7F);
        out.write(v & 0x7F);
    }

    private static int readBe32(byte[] d, int off) {
        return ((d[off] & 0xFF) << 24) | ((d[off + 1] & 0xFF) << 16) | ((d[off + 2] & 0xFF) << 8) | (d[off + 3] & 0xFF);
    }

    private static long readBe32Unsigned(byte[] d, int off) {
        return readBe32(d, off) & 0xFFFFFFFFL;
    }

    private static long readBe64(byte[] d, int off) {
        long hi = readBe32Unsigned(d, off);
        long lo = readBe32Unsigned(d, off + 4);
        return (hi << 32) | lo;
    }

    private static void writeBe32(ByteArrayOutputStream out, int v) {
        out.write((v >> 24) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeBe24(ByteArrayOutputStream out, int v) {
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static int readLe32(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8) | ((d[off + 2] & 0xFF) << 16) | ((d[off + 3] & 0xFF) << 24);
    }

    private static void writeLe32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }
}
