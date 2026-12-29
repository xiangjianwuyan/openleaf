/**
 * 文件名：ComicZipNames.java
 * 所属模块：reader.core / 漫画归档
 * 文件职责：为漫画导入和流式阅读统一 ZIP 文件名解码和 Unicode Path 校验，正文和清单内容不转码。
 */
package org.openleaf.reader.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** 只给 ZIP 读取器使用。带 UTF-8 标记的条目由平台直接解码，无标记的条目逐个判断。 */
public final class ComicZipNames {
    private ComicZipNames() {}

    /** 选择器、合集中单册的索引和书架封面读取必须使用相同的名字查找原始条目。 */
    public static ZipFile open(File file) throws IOException {
        return open(file, null, () -> {});
    }

    /** 只有扩展字段改变了名称，或平台把不同旧名称误判为重复时，才需要临时 UTF-8 索引。 */
    public static ZipFile open(File file, File cache, Runnable check) throws IOException {
        if (ComicZipIndex.needsNameIndex(file, check)) return ComicZipIndex.open(file, cache, check);
        try {
            return new ZipFile(file, NAMES);
        } catch (ZipException error) {
            String message = error.getMessage();
            if (message == null || !message.startsWith("Duplicate entry name:") || message.indexOf('\ufffd') < 0)
                throw error;
            return ComicZipIndex.open(file, cache, check);
        }
    }

    /** 显式 UTF-8 标记优先，不能对格式错误的已标记名称再猜测 GBK。 */
    static String decode(byte[] name, boolean utf8) throws IOException {
        return (utf8 ? StandardCharsets.UTF_8 : NAMES).newDecoder().decode(ByteBuffer.wrap(name)).toString();
    }

    /** 阅读器只有顺序流。每条未标记的名称在解码时保留原字节的 CRC，不靠重新编码猜测。 */
    public static ZipInputStream stream(InputStream input) {
        NameCharset names = new NameCharset(new CRC32());
        return new ZipInputStream(input, names) {
            @Override protected ZipEntry createZipEntry(String name) {
                return new PageEntry(name);
            }

            @Override public ZipEntry getNextEntry() throws IOException {
                names.decoded = false;
                PageEntry entry = (PageEntry) super.getNextEntry();
                // 带 UTF-8 标记的名称由平台直接处理，不经过自定义解码器。
                if (entry != null && names.decoded && entry.getExtra() != null) {
                    entry.path = resolve(entry.getName(), names.crc.getValue(), entry.getExtra());
                }
                return entry;
            }
        };
    }

    /** 仍返回解压器持有的条目，让它在读取数据描述符后正常更新大小与 CRC。 */
    private static final class PageEntry extends ZipEntry {
        String path;
        PageEntry(String name) { super(name); path = name; }
        @Override public String getName() { return path; }
    }

    /** 只信任版本 1 且校验匹配的 0x7075；旧名和替代名都不能绕过路径、目录类型检查。 */
    static String resolve(String original, long checksum, byte[] extra) throws IOException {
        ByteBuffer fields = ByteBuffer.wrap(extra).order(ByteOrder.LITTLE_ENDIAN);
        String path = null;
        while (fields.remaining() >= 4) {
            int id = fields.getShort() & 0xffff, size = fields.getShort() & 0xffff;
            if (size > fields.remaining()) break;
            int end = fields.position() + size;
            if (id == 0x7075 && size > 5 && fields.get() == 1 && (fields.getInt() & 0xffffffffL) == checksum) {
                ByteBuffer text = fields.slice();
                text.limit(size - 5);
                String candidate;
                try {
                    candidate = StandardCharsets.UTF_8.newDecoder().decode(text).toString();
                } catch (CharacterCodingException invalid) {
                    // 只有字段自身损坏；回到旧名，不能用替代字符覆盖另一张图片。
                    fields.position(end);
                    continue;
                }
                if (path != null && !path.equals(candidate)) throw new IOException("漫画 ZIP 文件名扩展不一致");
                path = candidate;
            }
            fields.position(end);
        }
        if (path == null || original.equals(path)) return original;
        VeneraComicsFormat.ArchivePaths.validateReplacement(original, path);
        return path;
    }

    // 部分 Android 设备没有 IBM437 字符集。高半区按字节顺序排列，低半区与 ASCII 一致。
    private static final String CP437 =
            "ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒáíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐"
          + "└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■\u00a0";
    private static final Charset NAMES = new NameCharset(null);

    /** 共享的随机读取解码器不记状态；仅顺序流使用独立的校验器，避免不同书之间串名。 */
    private static final class NameCharset extends Charset {
        final CRC32 crc;
        boolean decoded;
        NameCharset(CRC32 crc) {
            super("X-OpenLeaf-Comic-Zip", null);
            this.crc = crc;
        }
        @Override public boolean contains(Charset other) {
            return StandardCharsets.UTF_8.contains(other);
        }

        @Override public CharsetEncoder newEncoder() {
            return StandardCharsets.UTF_8.newEncoder();
        }

        @Override public CharsetDecoder newDecoder() {
            return new CharsetDecoder(this, 1, 1) {
                // 每个 ZIP 解码器独立复用缓冲区，纯 ASCII 和 UTF-8 路径无需分配中间字符串或异常。
                private final CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder();
                private CharsetDecoder gbk;

                @Override protected CoderResult decodeLoop(ByteBuffer input, CharBuffer output) {
                    if (!input.hasRemaining()) return CoderResult.UNDERFLOW;
                    if (crc != null) {
                        crc.reset();
                        crc.update(input.duplicate());
                        decoded = true;
                    }
                    int start = input.position(), written = output.position();
                    CoderResult result = utf8.reset().decode(input, output, true);
                    if (!result.isError()) return result;
                    // UTF-8 可能已消费部分路径。必须从头解码，不能沿用误读的目录前缀。
                    input.position(start);
                    output.position(written);
                    if (gbk == null) gbk = Charset.forName("GBK").newDecoder();
                    result = gbk.reset().decode(input, output, true);
                    if (result.isOverflow()) return result;
                    // 对齐 Next 的中文判据，不能把任意损坏字节替换成问号后合并为同一路径。
                    if (!result.isError() && hasHan(output, written)) return result;
                    input.position(start);
                    output.position(written);
                    // Next 最后按 ZIP 的传统单字节编码识别旧西文名。显式 UTF-8 不进入此分支。
                    while (input.hasRemaining()) {
                        if (!output.hasRemaining()) return CoderResult.OVERFLOW;
                        int value = input.get() & 0xff;
                        output.put(value < 128 ? (char) value : CP437.charAt(value - 128));
                    }
                    return CoderResult.UNDERFLOW;
                }
            };
        }
    }

    private static boolean hasHan(CharBuffer output, int start) {
        for (int i = start; i < output.position(); i++) {
            char c = output.get(i);
            if ((c >= '\u3400' && c <= '\u9fff') || (c >= '\uf900' && c <= '\ufaff')) return true;
        }
        return false;
    }
}
