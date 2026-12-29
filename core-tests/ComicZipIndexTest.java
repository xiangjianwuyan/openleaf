/**
 * 文件名：ComicZipIndexTest.java
 * 所属模块：core-tests / 漫画归档
 * 文件职责：在没有 Android 重名误判的 JVM 上直接验证兼容分支的内容、冲突和清理约束。
 */
package org.openleaf.reader.core;

import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class ComicZipIndexTest {
    private static final Charset GBK = Charset.forName("GBK");

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("comic-index").toFile();
        File source = new File(dir, "test.zip");
        try {
            byte[] archive = archive(GBK, "合集/坏册.cbz", "合集/旧书.cbz");
            Files.write(source.toPath(), archive);
            try (ZipFile zip = ComicZipIndex.open(source, dir, () -> {})) {
                require(zip.size() == 2);
                require(zip.getInputStream(zip.getEntry("合集/旧书.cbz")).read() == 2);
                require(zip.getInputStream(zip.getEntry("合集/坏册.cbz")).read() == 1);
            }
            require(Arrays.equals(archive, Files.readAllBytes(source.toPath())) && dir.list().length == 1);
            // 旧中文索引只负责转码，逻辑目录由使用方统一处理；读数据仍应能按原始名称定位。
            byte[] windows = archive(GBK, ".\\合集\\旧书.cbz", "合集//下一册.cbz");
            Files.write(source.toPath(), windows);
            try (ZipFile zip = ComicZipIndex.open(source, dir, () -> {})) {
                require(zip.getInputStream(zip.getEntry(".\\合集\\旧书.cbz")).read() == 1);
            }
            require(Arrays.equals(windows, Files.readAllBytes(source.toPath())) && dir.list().length == 1);
            reject(source, archive(GBK, ".\\书\\图.png", "书/图.png"));
            Files.write(source.toPath(), archive);
            // 在复制已开始后取消，不能留下临时索引，也不能吞掉取消异常。
            int[] checked = {0};
            try (ZipFile ignored = ComicZipIndex.open(source, dir, () -> {
                if (++checked[0] == 3) throw new CancellationException();
            })) {
                throw new AssertionError("取消后仍返回了索引");
            } catch (CancellationException expected) {
                require(dir.list().length == 1);
            }
            // 相同中文名以两种未标记的编码出现，按解码结果而非原始字节判断重名。
            Charset raw = StandardCharsets.ISO_8859_1;
            reject(source, archive(raw, new String("旧书".getBytes(GBK), raw),
                    new String("旧书".getBytes(StandardCharsets.UTF_8), raw)));
            reject(source, archive(GBK, "A", "a/1.png"));
            reject(source, archive(GBK, "../1.png", "2.png"));
            // 只改本地头，中央目录仍是原书名，流式阅读与按名读取会产生分歧。
            archive[30] ^= 1;
            reject(source, archive);
            rejectCollection(source, archive, "不一致");
            // Unix external attributes 由中央目录决定；普通文件允许，符号链接和 FIFO 必须拒绝。
            byte[] regular = archive(GBK, "普通页.png");
            setUnixMode(regular, 0100644);
            Files.write(source.toPath(), regular);
            try (ZipFile zip = ComicZipIndex.open(source, dir, () -> {})) {
                require(zip.getEntry("普通页.png") != null);
            }
            reject(source, withUnixMode(archive(GBK, "链接"), 0120777));
            reject(source, withUnixMode(archive(GBK, "管道"), 0010644));
            verifyLegacyNames(source);
            verifyLargeCollection(source);
            System.out.println("PASS: GBK 索引、原件、重名、路径一致性、取消清理及 ZIP64 文件类型和条目上限");
        } finally {
            Files.deleteIfExists(source.toPath());
            Files.delete(dir.toPath());
        }
    }

    /** 独立写出原始名称和扩展字段，核对中央目录、从头流式重开和临时视图的实际取页结果。 */
    private static void verifyLegacyNames(File source) throws Exception {
        Charset cp437 = Charset.forName("IBM437");
        byte[] latin = archive(cp437, "café/001.jpg");
        verifyName(source, latin, "café/001.jpg");
        // 已明确声明 UTF-8 时，同样的字节不能被当作旧编码挽救。
        ByteBuffer marked = ByteBuffer.wrap(latin).order(ByteOrder.LITTLE_ENDIAN);
        int central = marked.getInt(latin.length - "archive comment".length() - 6);
        latin[7] |= 8;
        latin[central + 9] |= 8;
        rejectCollection(source, latin, "");

        byte[] good = withAlias("旧卷/001.jpg", "第02卷/001.jpg", true);
        verifyName(source, good, "第02卷/001.jpg");
        verifyName(source, withAlias("旧卷/001.jpg", "wrong.jpg", false), "旧卷/001.jpg");
        verifyName(source, withAlias("fallback.jpg", "Ã©.jpg", true), "Ã©.jpg");
        rejectCollection(source, withAlias("a.jpg", "../escape.jpg", true), "不安全");
        rejectCollection(source, withAlias("../escape.jpg", "safe.jpg", true), "不安全");
        // 只改本地头的别名，原始名和 CRC 不变。两条读取路径必须拒绝这种歧义。
        good[30 + "旧卷/001.jpg".getBytes(GBK).length + 9 + 3] = '9';
        rejectCollection(source, good, "不一致");
    }

    private static void verifyName(File file, byte[] bytes, String name) throws Exception {
        Files.write(file.toPath(), bytes);
        try (ZipFile zip = ComicZipNames.open(file, file.getParentFile(), () -> {});
             var stream = ComicZipNames.stream(new ByteArrayInputStream(bytes))) {
            require(zip.getEntry(name) != null && zip.getInputStream(zip.getEntry(name)).read() == 1);
            require(name.equals(stream.getNextEntry().getName()) && stream.read() == 1);
            require(stream.getNextEntry() == null);
        }
        require(Arrays.equals(bytes, Files.readAllBytes(file.toPath())) && file.getParentFile().list().length == 1);
    }

    /** 0x7075 校验对象是原始文件名字节，不是图片内容或已转码的字符串。 */
    private static byte[] withAlias(String raw, String alias, boolean valid) throws Exception {
        CRC32 crc = new CRC32();
        crc.update(raw.getBytes(GBK));
        byte[] utf8 = alias.getBytes(StandardCharsets.UTF_8);
        ByteBuffer extra = ByteBuffer.allocate(9 + utf8.length).order(ByteOrder.LITTLE_ENDIAN);
        extra.putShort((short) 0x7075).putShort((short) (5 + utf8.length)).put((byte) 1)
                .putInt((int) crc.getValue() ^ (valid ? 0 : 1)).put(utf8);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes, GBK)) {
            ZipEntry entry = new ZipEntry(raw);
            entry.setExtra(extra.array());
            out.putNextEntry(entry);
            out.write(1);
            out.closeEntry();
        }
        return bytes.toByteArray();
    }

    /** 外层包允许 10 万项。用 JDK 自动写出的单卷 ZIP64 覆盖普通入口，不能依赖旧编码恢复分支。 */
    private static void verifyLargeCollection(File file) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(file.toPath())))) {
            for (int i = 0; i < 65536; i++) {
                ZipEntry entry = new ZipEntry("comics/" + i + ".png");
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(0);
                entry.setCrc(0);
                zip.putNextEntry(entry);
                zip.closeEntry();
            }
        }
        try (ZipFile zip = ComicZipNames.open(file)) {
            require(zip.size() == 65536 && zip.getEntry("comics/65535.png") != null);
        }
        // 本夹具没有注释、扩展字段或额外卷。最后一条超出 16 位计数，仍需检查它的文件类型。
        byte[] bytes = Files.readAllBytes(file.toPath());
        ByteBuffer view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int record = bytes.length - 22 - 20 - 56;
        int last = record - 46 - "comics/65535.png".length();
        require(view.getInt(record) == 0x06064b50 && view.getInt(last) == 0x02014b50);
        view.putShort(last + 4, (short) (3 << 8));
        view.putInt(last + 38, 0120777 << 16);
        rejectCollection(file, bytes, "符号链接");
        view.putInt(last + 38, 0100644 << 16);
        view.putLong(record + 24, 100001L);
        view.putLong(record + 32, 100001L);
        rejectCollection(file, bytes, "条目数超过上限");
        view.putLong(record + 24, 65536L);
        rejectCollection(file, bytes, "目录不一致");
    }

    private static void rejectCollection(File file, byte[] data, String reason) throws Exception {
        Files.write(file.toPath(), data);
        try (ZipFile ignored = ComicZipNames.open(file)) {
            throw new AssertionError("预检未拒绝：" + reason);
        } catch (IOException expected) {
            require(expected.getMessage().contains(reason));
        }
    }

    private static byte[] archive(Charset encoding, String... names) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes, encoding)) {
            out.setComment("archive comment");
            int n = 0;
            for (String name : names) {
                out.putNextEntry(new ZipEntry(name));
                out.write(++n);
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void reject(File file, byte[] bytes) throws Exception {
        Files.write(file.toPath(), bytes);
        try (ZipFile ignored = ComicZipIndex.open(file, file.getParentFile(), () -> {})) {
            throw new AssertionError("错误归档被接受");
        } catch (IOException expected) {
            require(file.getParentFile().list().length == 1);
        }
    }

    private static byte[] withUnixMode(byte[] bytes, int mode) {
        setUnixMode(bytes, mode);
        return bytes;
    }

    private static void setUnixMode(byte[] bytes, int mode) {
        ByteBuffer view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int offset = 0; offset + 46 <= bytes.length; offset++) {
            if (view.getInt(offset) != 0x02014b50) continue;
            view.putShort(offset + 4, (short) (3 << 8)); // Unix creator.
            view.putInt(offset + 38, mode << 16);
            return;
        }
        throw new AssertionError("未找到 ZIP 中央目录");
    }

    private static void require(boolean valid) {
        if (!valid) throw new AssertionError("临时索引内容或生命周期不符");
    }
}
