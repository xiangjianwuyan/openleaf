/** 文件名：BackupStage.java；模块：core / 备份；职责：将归档或解压内容分块写入单个私有临时文件。 */
package org.openleaf.reader.core;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** 每次操作只占一个文件描述符；Android 打开时即解除目录链接，异常退出也不会遗留书籍内容。 */
public final class BackupStage extends OutputStream {
    private final File directory;
    private final FileChannel file;
    private long checkedUntil;
    private final byte[] block = new byte[64 * 1024];

    public BackupStage(File directory) throws IOException {
        this.directory = directory;
        BackupCapacity.requireSpace(directory.getUsableSpace(), 0);
        file = FileChannel.open(directory.toPath().resolve("openleaf-" + UUID.randomUUID() + ".tmp"),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE,
                StandardOpenOption.DELETE_ON_CLOSE);
    }

    public long size() throws IOException { return file.position(); }

    @Override public void write(int value) throws IOException { write(new byte[]{(byte) value}, 0, 1); }

    @Override public void write(byte[] bytes, int start, int length) throws IOException {
        BackupCapacity.checkCancelled();
        long end = size() + length;
        if (end > checkedUntil) {
            long reserve = Math.max(length, 1024 * 1024);
            BackupCapacity.requireSpace(directory.getUsableSpace(), reserve);
            checkedUntil = size() + reserve;
        }
        ByteBuffer data = ByteBuffer.wrap(bytes, start, length);
        while (data.hasRemaining()) file.write(data);
    }

    /** 只有已计量的 JSON 需要在内存中完整解析，书籍始终使用 copy。 */
    public byte[] json(long offset, long length) throws IOException {
        if (length < 0 || length > BackupCapacity.MAX_JSON_BYTES) throw new IOException("数据段过大");
        ByteBuffer data = ByteBuffer.allocate((int) length);
        while (data.hasRemaining()) read(data, offset + data.position());
        return data.array();
    }

    /** 使用绝对偏移，不改变末尾写指针，允许校验后重试同一份计划。 */
    public void copy(long offset, long length, OutputStream out) throws IOException {
        while (length > 0) {
            int n = read(ByteBuffer.wrap(block, 0, (int) Math.min(length, block.length)), offset);
            out.write(block, 0, n);
            offset += n;
            length -= n;
        }
    }

    private int read(ByteBuffer data, long offset) throws IOException {
        BackupCapacity.checkCancelled();
        int n = file.read(data, offset);
        if (n <= 0) throw new IOException("备份暂存内容不完整");
        return n;
    }

    @Override public void close() throws IOException { file.close(); }
}
