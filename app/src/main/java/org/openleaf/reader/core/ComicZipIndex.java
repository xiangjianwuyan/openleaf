/**
 * 文件名：ComicZipIndex.java
 * 所属模块：reader.core / 漫画归档
 * 文件职责：预检漫画归档的中央目录和文件类型；必要时为旧编码和 Unicode Path 构建临时 UTF-8 索引。
 */
package org.openleaf.reader.core;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;

/** 只读预检单卷 ZIP 和 ZIP64。旧编码恢复仅支持普通 ZIP，保留原始压缩数据、偏移和 CRC。 */
final class ComicZipIndex {
    private ComicZipIndex() {}

    private static final int UTF8 = 0x800;
    private static final int MAX_INDEX_BYTES = 16 * 1024 * 1024;

    /** 临时视图仅限随机访问，绝不作为入库文件。打开成功后由 ZipFile 在关闭时负责删除。 */
    static ZipFile open(File file, File cache, Runnable check) throws IOException {
        check.run();
        File view = File.createTempFile("comic-index-", ".zip", cache);
        boolean opened = false;
        try {
            try (RandomAccessFile in = new RandomAccessFile(file, "r");
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(view))) {
                rewriteIndex(in, out, check);
            }
            check.run();
            ZipFile result = new ZipFile(view, ZipFile.OPEN_READ | ZipFile.OPEN_DELETE, StandardCharsets.UTF_8);
            opened = true;
            return result;
        } finally {
            if (!opened) view.delete();
        }
    }

    /** 预检类型和名称。未标记编码时还要检查本地头，不能让单边扩展改变流式阅读看到的页名。 */
    static boolean needsNameIndex(File file, Runnable check) throws IOException {
        if (file == null || check == null) throw new IOException("漫画归档来源无效");
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            Directory dir = new Directory(in);
            long pos = dir.start;
            boolean rewrite = false;
            ByteBuffer header = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer local = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
            byte[] raw = new byte[256], localName = new byte[256];
            for (int i = 0; i < dir.count; i++) {
                check.run();
                require(pos + 46 <= dir.limit);
                in.seek(pos);
                in.readFully(header.array());
                require(header.getInt(0) == 0x02014b50);
                int nameLength = u16(header, 28);
                pos += 46L + nameLength + u16(header, 30) + u16(header, 32);
                require(nameLength > 0 && pos <= dir.limit && u16(header, 34) == 0);
                validateUnixType(header);
                // 与流式阅读核对原名字节。复用缓冲区，不为没有名称扩展的每一页创建字符串。
                if (nameLength > raw.length) {
                    raw = new byte[Math.min(65535, nameLength * 2)];
                    localName = new byte[raw.length];
                }
                in.readFully(raw, 0, nameLength);
                long offset = u32(header, 42);
                require(offset + 30 <= dir.start);
                in.seek(offset);
                in.readFully(local.array());
                require(local.getInt(0) == 0x04034b50 && u16(local, 6) == u16(header, 8)
                        && u16(local, 26) == nameLength && offset + 30 + nameLength + u16(local, 28) <= dir.start);
                in.readFully(localName, 0, nameLength);
                for (int j = 0; j < nameLength; j++) require(raw[j] == localName[j]);
                if ((u16(header, 8) & UTF8) == 0 && (u16(header, 30) != 0 || u16(local, 28) != 0)) {
                    byte[] bytes = Arrays.copyOf(raw, nameLength);
                    String original = ComicZipNames.decode(bytes, false);
                    String name = resolveName(in, bytes, original, pos - u16(header, 32) - u16(header, 30),
                            u16(header, 30), u16(local, 28));
                    if (!name.equals(original)) rewrite = true;
                }
            }
            require(pos == dir.limit);
            return rewrite;
        }
    }

    /** 进入时指针在本地头原名之后。两处可以有不同时间戳等扩展，但最终文件名必须一致。 */
    private static String resolveName(RandomAccessFile in, byte[] raw, String original, long extraOffset,
                                      int centralSize, int localSize) throws IOException {
        if (centralSize == 0 && localSize == 0) return original;
        CRC32 crc = new CRC32();
        crc.update(raw);
        byte[] localExtra = new byte[localSize];
        in.readFully(localExtra);
        String name = ComicZipNames.resolve(original, crc.getValue(), localExtra);
        in.seek(extraOffset);
        byte[] extra = new byte[centralSize];
        in.readFully(extra);
        require(name.equals(ComicZipNames.resolve(original, crc.getValue(), extra)));
        return name;
    }

    /** 预检与旧编码恢复共用结束记录。单卷大合集可能仅因条目数溢出 16 位就采用 ZIP64。 */
    private static final class Directory {
        final long start, limit;
        final int count;
        final ByteBuffer tail;
        final int end;
        final boolean zip64;

        Directory(RandomAccessFile in) throws IOException {
            long length = in.length();
            require(length >= 22 && length <= VeneraComicsFormat.MAX_ARCHIVE_BYTES);
            int tailSize = (int) Math.min(length, 65535 + 22);
            tail = read(in, length - tailSize, tailSize);
            end = findEnd(tail);
            require(end >= 0 && tail.getInt(end + 4) == 0);
            long eocd = length - tailSize + end;
            long offset = u32(tail, end + 16), size = u32(tail, end + 12);
            int entries = u16(tail, end + 10);
            require(entries == u16(tail, end + 8));
            zip64 = offset + size != eocd;
            if (!zip64) {
                start = offset;
                limit = eocd;
                count = entries;
                return;
            }
            // 从定位记录校验总卷数、偏移和记录长度；拒绝与普通结束记录不一致的非占位字段。
            require(eocd >= 76);
            ByteBuffer locator = read(in, eocd - 20, 20);
            require(locator.getInt(0) == 0x07064b50 && locator.getInt(4) == 0 && locator.getInt(16) == 1);
            limit = locator.getLong(8);
            require(limit >= 0 && limit <= eocd - 76);
            ByteBuffer record = read(in, limit, 56);
            require(record.getInt(0) == 0x06064b50 && record.getLong(4) == eocd - 20 - limit - 12
                    && record.getLong(16) == 0);
            long total = record.getLong(32);
            require(total >= 0 && total == record.getLong(24) && (entries == 65535 || entries == total));
            if (total > VeneraComicsFormat.MAX_ARCHIVE_ENTRIES) throw new IOException("漫画包条目数超过上限");
            count = (int) total;
            start = record.getLong(48);
            require(start >= 0 && start <= limit && record.getLong(40) == limit - start
                    && (offset == 0xffffffffL || offset == start) && (size == 0xffffffffL || size == limit - start));
        }
    }

    private static void rewriteIndex(RandomAccessFile in, OutputStream out, Runnable check) throws IOException {
        Directory dir = new Directory(in);
        // 临时 UTF-8 索引只写普通结束记录，不能截断 ZIP64 的条目数或丢弃必要扩展。
        if (dir.zip64 || dir.count == 65535) throw new IOException("旧编码漫画 ZIP 目录超出兼容范围");
        long start = dir.start, limit = dir.limit;
        // 原件可能是只读的 SAF 文件描述符。只复制压缩字节，不展开任何页或子书。
        in.seek(0);
        byte[] block = new byte[64 * 1024];
        for (long left = start; left > 0;) {
            check.run();
            int n = (int) Math.min(left, block.length);
            in.readFully(block, 0, n);
            out.write(block, 0, n);
            left -= n;
        }

        VeneraComicsFormat.ArchivePaths paths = new VeneraComicsFormat.ArchivePaths();
        long pos = start;
        int size = 0;
        for (int i = 0; i < dir.count; i++) {
            check.run();
            require(pos + 46 <= limit);
            ByteBuffer header = read(in, pos, 46);
            int flags = u16(header, 8), nameLength = u16(header, 28);
            long local = u32(header, 42);
            pos += 46L + nameLength + u16(header, 30) + u16(header, 32);
            require(header.getInt(0) == 0x02014b50 && (flags & 0x2041) == 0 && u16(header, 34) == 0
                    && nameLength > 0 && pos <= limit && local + 30 <= start);
            byte[] raw = new byte[nameLength];
            in.readFully(raw);
            long extraOffset = in.getFilePointer();
            // 阅读器直接读原件的本地头。两处原始名称或编码标记不同就拒绝，不能猜测哪份为准。
            ByteBuffer entry = read(in, local, 30);
            require(entry.getInt(0) == 0x04034b50 && u16(entry, 6) == flags && u16(entry, 8) == u16(header, 10)
                    && u16(entry, 26) == nameLength && local + 30 + nameLength + u16(entry, 28)
                    + u32(header, 20) <= start && u32(header, 24) <= VeneraComicsFormat.MAX_ARCHIVE_BYTES);
            boolean utf8 = (flags & UTF8) != 0;
            String name = ComicZipNames.decode(raw, utf8);
            byte[] localName = new byte[nameLength];
            in.readFully(localName);
            require(Arrays.equals(raw, localName));
            if (!utf8) name = resolveName(in, raw, name, extraOffset, u16(header, 30), u16(entry, 28));
            validateUnixType(header);
            // 按逻辑路径查冲突，临时索引写入与流式阅读一致的名称，保留原分隔符供按名读取。
            paths.addZipEntry(name);
            byte[] encoded = name.getBytes(StandardCharsets.UTF_8);
            size += 46 + encoded.length;
            require(encoded.length <= 65535 && size <= MAX_INDEX_BYTES);
            // 临时目录不需要原编码的注释与扩展字段，所有后续取页仍走平台 ZipFile 和原有预算、CRC 检查。
            header.putShort(8, (short) (flags | UTF8));
            header.putShort(28, (short) encoded.length);
            header.putInt(30, 0);
            out.write(header.array());
            out.write(encoded);
        }
        require(pos == limit);
        paths.verifyParents(check);
        dir.tail.putInt(dir.end + 12, size);
        dir.tail.putShort(dir.end + 20, (short) 0);
        out.write(dir.tail.array(), dir.end, 22);
    }

    private static ByteBuffer read(RandomAccessFile in, long offset, int size) throws IOException {
        byte[] bytes = new byte[size];
        in.seek(offset);
        in.readFully(bytes);
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int u16(ByteBuffer bytes, int pos) { return bytes.getShort(pos) & 0xffff; }
    private static long u32(ByteBuffer bytes, int pos) { return bytes.getInt(pos) & 0xffffffffL; }

    private static int findEnd(ByteBuffer tail) {
        int end = tail.capacity() - 22;
        while (end >= 0 && (tail.getInt(end) != 0x06054b50
                || end + 22 + u16(tail, end + 20) != tail.capacity())) end--;
        return end;
    }

    /** Unix mode 的高四位是文件类型；仅普通文件、目录和未声明类型可导入。 */
    private static void validateUnixType(ByteBuffer header) throws IOException {
        int madeBy = u16(header, 4);
        int platform = (madeBy >>> 8) & 0xff;
        if (platform != 3) return;
        int mode = (int) ((u32(header, 38) >>> 16) & 0xffff);
        int type = mode & 0170000;
        if (type != 0 && type != 0100000 && type != 0040000) {
            throw new IOException("漫画归档包含符号链接或特殊文件");
        }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("漫画 ZIP 目录不一致或超出兼容范围");
    }
}
