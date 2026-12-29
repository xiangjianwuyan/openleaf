/** 文件名：BackupCapacityTest.java；模块：core 回归；职责：检查备份边界、流式暂存和取消清理。 */
import org.openleaf.reader.core.BackupCapacity;
import org.openleaf.reader.core.BackupManifest;
import org.openleaf.reader.core.BackupStage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;

public final class BackupCapacityTest {
    private interface Action { void run() throws Exception; }
    private static void reject(Action action) throws Exception {
        try { action.run(); throw new AssertionError("未拒绝超限、空间不足或中断"); }
        catch (IOException expected) { }
    }

    public static void main(String[] args) throws Exception {
        // 声明中没有清单自身，归档中必须为它留出一项。
        var entries = new ArrayList<BackupManifest.Entry>();
        var count = new BackupCapacity();
        count.begin("manifest.json");
        for (int i = 1; i <= 5000; i++) {
            String path = "files/" + i;
            entries.add(new BackupManifest.Entry(path, BackupManifest.EntryKind.FILE, "a".repeat(64), 1, "ARCHIVE"));
            if (i == 5000) reject(() -> count.begin(path)); else count.begin(path);
            if (i >= 4998 && BackupManifest.validateStructure(6, entries).isEmpty() != (i < 5000))
                throw new AssertionError("总条目数 " + (i + 1));
        }
        var budget = new BackupCapacity();
        for (int i = 0; i < 4; i++) {
            budget.begin("files/" + i);
            budget.add(BackupCapacity.MAX_ENTRY_BYTES);
            reject(() -> budget.add(1));
        }
        budget.begin("manifest.json");
        reject(() -> budget.add(1));
        var json = new BackupCapacity();
        json.begin("data/books.json");
        json.add(BackupCapacity.MAX_JSON_BYTES);
        reject(() -> json.add(1));
        reject(() -> json.add(Long.MAX_VALUE));
        reject(() -> BackupCapacity.requireSpace(16L << 20, 1));
        // 以固定缓冲区搬运大于测试堆的文件，并验证跨块偏移、取消及文件回收。
        Path dir = Files.createTempDirectory("openleaf-capacity-");
        try (var stage = new BackupStage(dir.toFile())) {
            byte[] block = new byte[65536];
            for (int i = 0; i < 1024; i++) {
                Arrays.fill(block, (byte) i);
                stage.write(block);
            }
            if (!Arrays.equals(stage.json(65535, 2), new byte[]{0, 1})) throw new AssertionError("偏移错误");
            stage.copy(0, stage.size(), OutputStream.nullOutputStream());
            try {
                Thread.currentThread().interrupt();
                reject(() -> stage.copy(0, stage.size(), OutputStream.nullOutputStream()));
            } finally { Thread.interrupted(); }
        } finally { Files.delete(dir); }
        System.out.println("PASS: 4999/5000/5001 entries, byte limits, low space, 64 MiB stream, cancellation");
    }
}
