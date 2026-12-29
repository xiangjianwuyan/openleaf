package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;
import org.openleaf.reader.core.BackupManifest;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.MediaAttribution;
import org.openleaf.reader.core.ReadingAnchor;
import org.openleaf.reader.core.ReadingLedger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 备份恢复端到端回归：此前 51 项插桩一项都没碰过 LibraryBackup / LibraryRestore，
 * 而界面明确承诺 SHA-256 校验、不部分写入、ID 重映射与统计迁移。这里用两个隔离的
 * FixtureContext 做真实导出→恢复往返，不靠改断言放过缺陷。
 */
public final class BackupRoundtripInstrumentation extends Instrumentation {
    private static final String MEDIA_KEY = "backup-roundtrip-comic";
    private static final long SEGMENT = 1_700_000_123_000L;

    private final StringBuilder report = new StringBuilder();
    private int passed;
    private FixtureContext source;
    private FixtureContext target;
    private String sourceBookId;
    private String targetBookId;
    private byte[] backup;

    // SAF 引用书回归：0.62.0 真机回环失败模式的固定夹具（books.file 为空、字节在 source_uri）。
    private static final String SAF_BOOK_ID = "saf-fixture-book";
    private static final String SAF_DOCUMENT_ID = "backup-saf/saf-fixture.txt";
    private static final String FIXTURE_FOLDER_ID = "backup-fixture-folder";
    private byte[] safExpectedBytes;
    private String safExpectedSha;
    private List<String> safMissing;

    private interface Check { void run() throws Exception; }

    private boolean capacityOnly;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        capacityOnly = args != null && "true".equals(args.getString("capacity"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (capacityOnly) {
                check("4999/5000 entries roundtrip, 5001 rejected before writing", this::capacityRoundtrip);
                result.putString("stream", "\nPASS capacity\n" + report);
                result.putInt("passed", passed);
                finish(-1, result);
                return;
            }
            prepare();
            check("export manifest declares " + BackupManifest.DATA_SECTIONS.length
                    + " sections at version " + BackupManifest.SCHEMA_VERSION, this::manifestShape);
            check("export self-check reports no issue", this::selfCheck);
            check("roundtrip restores book, progress and annotation", this::libraryRoundtrip);
            check("roundtrip restores book and media statistics", this::statsRoundtrip);
            check("restoring the same backup twice keeps totals stable", this::idempotentRestore);
            check("corrupted payload is rejected before commit", this::corruptRejected);
            check("SAF-referenced book bytes survive export/restore", this::safReferencedBookRoundtrip);
            check("large SAF reference exports with bounded-memory streaming", this::largeSafReferenceExport);
            check("native delete receipts keep referenced originals and retry only failures", this::deleteReceipts);
            result.putString("stream", "\nPASS: " + passed + " backup roundtrip checks\n" + report);
            result.putInt("passed", passed);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL after " + passed + " checks\n" + report
                    + android.util.Log.getStackTraceString(error));
            result.putString("failure", error.toString());
            finish(1, result);
        }
    }

    /** 合成独立源库，跨过实际清单边界。每次均恢复到全新目录，避免已有书掩盖漏写。 */
    private void capacityRoundtrip() throws Exception {
        require("org.openleaf.reader.localreaderqa".equals(getTargetContext().getPackageName()), "QA only");
        FixtureContext origin = new FixtureContext(getTargetContext());
        try {
            BookStore.Book seed = new BookStore(origin).importPastedText("容量样书", "第一章 正文内容用于往返校验。");
            origin.getSharedPreferences("reader", 0).edit().putInt("offset_" + seed.id, 5).commit();
            new AnnotationStore(origin).insert(seed.id, new AnnotationStore.Anchor(0, 1, 5, -1, -1, "正文"), AnnotationStore.TYPE_HIGHLIGHT,
                    AnnotationStore.COLORS[0], "容量标注", AnnotationStore.STYLE_HIGHLIGHT);
            SQLiteDatabase db = LibraryDatabase.get(origin).getWritableDatabase();
            int total = 1;
            for (int size : new int[]{4999, 5000, 5001}) {
                int books = size - BackupManifest.DATA_SECTIONS.length - 1;
                db.beginTransaction();
                try {
                    while (total < books) {
                        String id = "capacity-" + total++;
                        byte[] text = id.getBytes(StandardCharsets.UTF_8);
                        java.nio.file.Files.write(new File(origin.getFilesDir(), "books/" + id + ".txt").toPath(), text);
                        var row = LibraryDatabase.values(id, id, "txt", id + ".txt", SEGMENT, ContentContracts.hashHex(text));
                        row.put("order_index", total);
                        db.insertOrThrow("books", null, row);
                    }
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
                var writer = new LibraryBackup(origin, null);
                var out = new ByteArrayOutputStream();
                try {
                    int actual = writer.export(out, EnumSet.allOf(BackupManifest.Part.class));
                    eq(size, actual + 1, "条目数含清单");
                    require(size <= 5000, "超限导出被接受");
                } catch (IOException error) {
                    if (size != 5001 || !error.getMessage().contains("条目过多")) throw error;
                    eq(0, out.size(), "拒绝前不能写入目标");
                    record("5001 rejected with 0 target bytes");
                    continue;
                }
                FixtureContext fresh = new FixtureContext(getTargetContext());
                var restore = new LibraryRestore(fresh, null);
                try (var plan = restore.preflight(new ByteArrayInputStream(out.toByteArray()))) {
                    require(plan.ok(), "预检失败");
                    eq(books, restore.commitTracked(plan), "书籍数");
                    String id = plan.bookIdMap.get(seed.id);
                    eq(5, fresh.getSharedPreferences("reader", 0).getInt("offset_" + id, -1), "阅读进度");
                    eq(1, new AnnotationStore(fresh).list(id).size(), "标注");
                    var store = new BookStore(fresh);
                    try (BookAccess access = store.open(store.find(id))) {
                        require(access.file.length() > 0, "无法打开样书");
                    }
                    record(size + " entries, " + books + " books, progress + annotation + open OK");
                } finally { fresh.deleteOwnedData(); }
            }
        } finally { origin.deleteOwnedData(); }
    }

    /** 复用导出用的隔离库和提供器；强制一次数据库删除失败，核对原件、副本与逐项回执。 */
    private void deleteReceipts() throws Exception {
        require("org.openleaf.reader.localreaderqa".equals(getTargetContext().getPackageName()), "QA only");
        BookStore store = new BookStore(source);
        var copy = store.importPastedText("删除副本", "独立的删除样本");
        var failed = store.importPastedText("失败重试", "独立的重试样本");
        File local = store.file(copy), retained = store.file(failed);
        var db = LibraryDatabase.get(source).getWritableDatabase();
        var react = new com.facebook.react.bridge.BridgeReactContext(source);
        require(react.getApplicationContext() == source, "must use isolated fixture");
        var module = new OpenLeafNativeModule(react);
        db.execSQL("CREATE TEMP TRIGGER block_fixture BEFORE DELETE ON books WHEN OLD.id='" + failed.id
                + "' BEGIN SELECT RAISE(ABORT, 'fixture'); END");
        try {
            var receipt = delete(module, SAF_BOOK_ID, failed.id, "missing", copy.id, copy.id);
            require(Arrays.asList(SAF_BOOK_ID, copy.id).equals(receipt.get("removedIds")), "removed IDs");
            require(Arrays.asList("missing").equals(receipt.get("missingIds")), "missing ID");
            require(Arrays.asList(failed.id).equals(receipt.get("failedIds")), "failed ID");
            require(!local.exists() && retained.exists() && store.find(failed.id) != null, "local file or row mismatch");
            Uri uri = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, SAF_DOCUMENT_ID);
            try (InputStream in = source.getContentResolver().openInputStream(uri)) {
                require(Arrays.equals(safExpectedBytes, readAllBytes(in)), "SAF original changed");
            }
        } finally { db.execSQL("DROP TRIGGER block_fixture"); }
        require(Arrays.asList(failed.id).equals(delete(module, failed.id).get("removedIds")) && !retained.exists(),
                "retry failed item");
    }

    private static java.util.Map<String, Object> delete(OpenLeafNativeModule module, Object... ids) throws Exception {
        var result = new java.util.concurrent.CompletableFuture<com.facebook.react.bridge.ReadableMap>();
        Class<?> promise = com.facebook.react.bridge.Promise.class;
        module.deleteBooks(com.facebook.react.bridge.JavaOnlyArray.of(ids), (com.facebook.react.bridge.Promise)
                java.lang.reflect.Proxy.newProxyInstance(promise.getClassLoader(), new Class<?>[]{promise},
                        (proxy, method, args) -> {
                            if ("resolve".equals(method.getName())) result.complete((com.facebook.react.bridge.ReadableMap) args[0]);
                            else result.completeExceptionally(new AssertionError("bridge rejected batch"));
                            return null;
                        }));
        return result.get(10, java.util.concurrent.TimeUnit.SECONDS).toHashMap();
    }

    private void prepare() throws Exception {
        source = new FixtureContext(getTargetContext());
        File text = new File(source.getCacheDir(), "backup-source.txt");
        java.nio.file.Files.write(text.toPath(),
                "第一章 备份测试\n正文内容用于往返校验。\n".getBytes(StandardCharsets.UTF_8));
        File pack = new File(source.getCacheDir(), "backup-source.olbook");
        try (FileOutputStream out = new FileOutputStream(pack)) {
            TaggedBookPackage.write(out, text, "备份往返样书", "txt", java.util.Collections.emptyList());
        }
        BookStore store = new BookStore(source);
        BookStore.ImportResult imported = store.importTagged(Uri.fromFile(pack), null);
        require(imported != null && imported.book != null, "源书导入失败");
        sourceBookId = imported.book.id;

        SharedPreferences prefs = source.getSharedPreferences("reader", 0);
        prefs.edit()
                .putInt("chapter_" + sourceBookId, 0)
                .putInt("offset_" + sourceBookId, 5)
                .putString("anchor_" + sourceBookId,
                        ReadingAnchor.text("src:0", 0, 0, 5, 5, false, 0f).serialize())
                .putInt("progress_" + sourceBookId, 12)
                .apply();

        AnnotationStore.Anchor anchor = new AnnotationStore.Anchor(0, 1, 5, -1, -1, "正文");
        new AnnotationStore(source).insert(sourceBookId, anchor,
                AnnotationStore.TYPE_HIGHLIGHT, AnnotationStore.COLORS[0], "往返标注",
                AnnotationStore.STYLE_HIGHLIGHT);

        ReadingStatsStore stats = new ReadingStatsStore(source);
        stats.addSeconds(sourceBookId, 90, ReadingLedger.Kind.TEXT, SEGMENT);
        stats.addMediaSeconds(ReadingLedger.Kind.COMIC, MEDIA_KEY, "备份漫画", 60, SEGMENT + 1);

        prepareSafReferencedBook();
        preparePdfBookmark(store);
        prepareFolderFixture();

        // SAF 书与本地书放进同一个包：保留原 6 个 check 的目标书不变，同时让 SAF 书走真实导出路径。
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        LibraryBackup writer = new LibraryBackup(source, null);
        writer.export(out, EnumSet.allOf(BackupManifest.Part.class));
        backup = out.toByteArray();
        safMissing = writer.missingFiles();
        require(backup.length > 0, "导出为空");
    }

    /**
     * 造一本 0.62.0 失败模式下的 SAF 引用书：books.file 为空、字节只在 ContentResolver 可读的
     * source_uri 里。authority 必须用 provider 常量，isolation 包 suffix 下硬编码会失效。
     */
    private void prepareSafReferencedBook() throws Exception {
        Context context = getTargetContext();
        Uri safUri = DocumentsContract.buildDocumentUri(
                BulkFixtureProvider.AUTHORITY, SAF_DOCUMENT_ID);
        require(safUri != null, "无法构造 SAF 文档 URI");
        try (InputStream in = context.getContentResolver().openInputStream(safUri)) {
            require(in != null, "SAF fixture 输入流为空：" + safUri);
            safExpectedBytes = readAllBytes(in);
        }
        require(safExpectedBytes.length > 0, "SAF fixture 字节不应为空");
        safExpectedSha = ContentContracts.hashHex(safExpectedBytes);

        SQLiteDatabase db = LibraryDatabase.get(source).getWritableDatabase();
        android.content.ContentValues book = new android.content.ContentValues();
        book.put("id", SAF_BOOK_ID);
        book.put("title", "SAF往返样书");
        book.put("format", "txt");
        book.put("file", "");
        book.put("added", SEGMENT + 2);
        book.put("sha256", safExpectedSha);
        book.put("order_index", 1);
        require(db.insert("books", null, book) != -1, "SAF 引用书插入失败");
        android.content.ContentValues ref = new android.content.ContentValues();
        ref.put("book_id", SAF_BOOK_ID);
        ref.put("source_uri", safUri.toString());
        require(db.insert("book_references", null, ref) != -1, "SAF 引用行插入失败");
        record("saf sha=" + safExpectedSha.substring(0, 12) + " size=" + safExpectedBytes.length);
    }

    /** A larger synthetic provider file exercises streaming without touching the installed library. */
    private void largeSafReferenceExport() throws Exception {
        Context base = getTargetContext();
        FixtureContext fixture = new FixtureContext(base);
        String bookId = "stream-" + UUID.randomUUID().toString().replace("-", "");
        String documentId = "backup-stream/" + bookId + ".txt";
        Uri uri = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, documentId);
        File providerFile = BulkFixtureProvider.fixtureFile(base, documentId);
        File archive = File.createTempFile("backup-stream-qa-", ".zip", base.getCacheDir());
        final long expectedSize = 32L * 1024 * 1024;
        String expectedSha;
        try {
            File parent = providerFile.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs())
                throw new IOException("cannot create synthetic provider directory");
            byte[] block = new byte[64 * 1024];
            for (int i = 0; i < block.length; i++) block[i] = (byte) (i * 31 + 17);
            try (FileOutputStream out = new FileOutputStream(providerFile)) {
                long remaining = expectedSize;
                while (remaining > 0) {
                    int count = (int) Math.min(block.length, remaining);
                    out.write(block, 0, count);
                    remaining -= count;
                }
            }
            try (InputStream in = new FileInputStream(providerFile)) {
                expectedSha = ContentContracts.hashHex(in);
            }

            SQLiteDatabase db = LibraryDatabase.get(fixture).getWritableDatabase();
            android.content.ContentValues book = new android.content.ContentValues();
            book.put("id", bookId);
            book.put("title", "大文件流式备份.txt");
            book.put("format", "txt");
            book.put("file", "");
            book.put("added", System.currentTimeMillis());
            book.put("sha256", expectedSha);
            book.put("order_index", 1);
            require(db.insert("books", null, book) != -1, "large SAF fixture book insert failed");
            android.content.ContentValues ref = new android.content.ContentValues();
            ref.put("book_id", bookId);
            ref.put("source_uri", uri.toString());
            require(db.insert("book_references", null, ref) != -1, "large SAF reference insert failed");

            LibraryBackup writer = new LibraryBackup(fixture, null);
            try (FileOutputStream out = new FileOutputStream(archive)) {
                writer.export(out, EnumSet.allOf(BackupManifest.Part.class));
            }
            require(writer.missingFiles().isEmpty(), "large synthetic SAF file was reported missing");

            // 真实大文件恢复：流式预检、写入、读回内容一致；另在首块后取消并核对回滚。
            FixtureContext fresh = new FixtureContext(getTargetContext());
            try {
                var interrupted = new LibraryRestore(fresh, label -> {
                    if ("正在写入恢复书籍文件".equals(label)) Thread.currentThread().interrupt();
                });
                try (var in = new FileInputStream(archive); var plan = interrupted.preflight(in)) {
                    require(plan.ok(), "大文件预检失败");
                    try { interrupted.commit(plan); throw new AssertionError("取消未中断写入"); }
                    catch (java.io.InterruptedIOException expected) { /* 取消必须回滚本次写入。 */ }
                    finally { Thread.interrupted(); }
                    String[] names = new File(fresh.getFilesDir(), "books").list();
                    require(names != null && names.length == 0, "中断后遗留文件");
                }
                var restore = new LibraryRestore(fresh, null);
                try (var in = new FileInputStream(archive); var plan = restore.preflight(in)) {
                    eq(1, restore.commitTracked(plan), "大文件恢复数量");
                    BookStore restored = new BookStore(fresh);
                    try (var access = restored.open(restored.find(plan.bookIdMap.get(bookId)));
                         var input = new FileInputStream(access.file)) {
                        eq(expectedSha, ContentContracts.hashHex(input), "大文件恢复摘要");
                    }
                }
            } finally { fresh.deleteOwnedData(); }
            String entryPath = "files/" + bookId + ".txt";
            try (ZipFile zip = new ZipFile(archive)) {
                ZipEntry entry = zip.getEntry(entryPath);
                require(entry != null, "large SAF entry is missing from backup");
                eq(expectedSize, entry.getSize(), "large SAF entry size differs");
                String actualSha;
                try (InputStream in = zip.getInputStream(entry)) {
                    actualSha = ContentContracts.hashHex(in);
                }
                eq(expectedSha, actualSha, "large SAF entry SHA differs");

                JSONObject manifest = new JSONObject(new String(
                        readAllBytes(zip.getInputStream(zip.getEntry("manifest.json"))),
                        StandardCharsets.UTF_8));
                JSONArray entries = manifest.optJSONArray("entries");
                boolean declared = false;
                if (entries != null) {
                    for (int i = 0; i < entries.length(); i++) {
                        JSONObject item = entries.getJSONObject(i);
                        if (entryPath.equals(item.optString("path"))) {
                            declared = expectedSha.equals(item.optString("sha256"))
                                    && expectedSize == item.optLong("size", -1);
                            break;
                        }
                    }
                }
                require(declared, "manifest does not declare the streamed entry hash and size");
            }
            record("size=" + expectedSize + " sha=" + expectedSha.substring(0, 12));
        } finally {
            if (archive.exists() && !archive.delete())
                android.util.Log.w("BackupRoundtrip", "Could not remove large QA backup archive");
            if (providerFile.exists() && !providerFile.delete())
                android.util.Log.w("BackupRoundtrip", "Could not remove large QA provider fixture");
            fixture.deleteOwnedData();
        }
    }

    /** 最小手工文件夹夹具：让 folderIdMap 修复有可验证的行（source_tree/relative_path 导出时会剥离）。 */
    private void prepareFolderFixture() {
        android.content.ContentValues folder = new android.content.ContentValues();
        folder.put("id", FIXTURE_FOLDER_ID);
        folder.put("name", "备份往返文件夹");
        folder.put("source_tree", "manual:" + FIXTURE_FOLDER_ID);
        folder.put("relative_path", "");
        require(LibraryDatabase.get(source).getWritableDatabase()
                .insert("folders", null, folder) != -1, "文件夹夹具插入失败");
    }

    private String sourcePdfId;

    private void preparePdfBookmark(BookStore store) throws Exception {
        File pdf = new File(source.getCacheDir(), "backup-bookmark.pdf");
        java.nio.file.Files.write(pdf.toPath(), PdfInstrumentation.minimalPdf());
        File pack = new File(source.getCacheDir(), "backup-bookmark.olbook");
        try (FileOutputStream out = new FileOutputStream(pack)) {
            TaggedBookPackage.write(out, pdf, "PDF 书签备份样书", "pdf", java.util.Collections.emptyList());
        }
        BookStore.ImportResult imported = store.importTagged(Uri.fromFile(pack), null);
        require(imported != null && imported.book != null, "PDF 样书导入失败");
        sourcePdfId = imported.book.id;
        source.getSharedPreferences("reader", 0).edit()
                .putString(PdfActivity.BOOKMARK_PREFIX + sourcePdfId, "[0]").apply();
    }

    private void manifestShape() throws Exception {
        JSONObject manifest = new JSONObject(new String(readEntry(backup, "manifest.json"), StandardCharsets.UTF_8));
        eq(BackupManifest.SCHEMA_VERSION, manifest.optInt("schemaVersion"),
                "清单版本应为 " + BackupManifest.SCHEMA_VERSION);
        String installed = getTargetContext().getPackageManager()
                .getPackageInfo(getTargetContext().getPackageName(), 0).versionName;
        eq("OpenLeaf/" + installed, manifest.optString("app"), "备份来源应与已安装版本一致");
        JSONArray entries = manifest.optJSONArray("entries");
        require(entries != null, "清单缺少 entries");
        int dataCount = 0;
        for (int i = 0; i < entries.length(); i++) {
            if ("DATA".equals(entries.getJSONObject(i).optString("kind"))) dataCount++;
        }
        eq(BackupManifest.DATA_SECTIONS.length, dataCount,
                "应有 " + BackupManifest.DATA_SECTIONS.length + " 个数据段（含 reader_prefs）");
        record("sections=" + dataCount);
    }

    private void selfCheck() throws Exception {
        JSONObject manifest = new JSONObject(new String(readEntry(backup, "manifest.json"), StandardCharsets.UTF_8));
        List<BackupManifest.Issue> issues = new LibraryBackup(source, null)
                .selfCheck(manifest.optInt("schemaVersion"), parseEntries(manifest));
        require(issues.isEmpty(), "自检不应有问题：" + issues);
        record("issues=0");
    }

    private void libraryRoundtrip() throws Exception {
        LibraryRestore.Preflight plan = restoreIntoFreshTarget();
        String pdfTarget = plan.bookIdMap.get(sourcePdfId);
        require(pdfTarget != null && !pdfTarget.equals(sourcePdfId), "PDF 书籍 ID 没有重映射");
        require("[0]".equals(target.getSharedPreferences("reader", 0)
                .getString(PdfActivity.BOOKMARK_PREFIX + pdfTarget, null)), "PDF 书签未随备份恢复");
        BookStore store = new BookStore(target);
        BookStore.Book restored = store.find(targetBookId);
        require(restored != null, "恢复后找不到书");
        require("备份往返样书".equals(restored.title), "书名未恢复，实际 " + restored.title);
        SharedPreferences prefs = target.getSharedPreferences("reader", 0);
        require(prefs.getInt("chapter_" + targetBookId, -1) >= 0, "章节进度未恢复");
        require(prefs.getString("anchor_" + targetBookId, null) != null, "锚点未恢复");
        require(new AnnotationStore(target).list(targetBookId).size() >= 1, "标注未恢复");
        record("book=" + targetBookId);
    }

    private void statsRoundtrip() throws Exception {
        SQLiteDatabase db = LibraryDatabase.get(target).getReadableDatabase();
        long bookSeconds = scalar(db, "SELECT COALESCE(SUM(seconds),0) FROM reading_time WHERE book_id=?", targetBookId);
        require(bookSeconds >= 90, "书籍时长未恢复，实际 " + bookSeconds);
        String mediaId = MediaAttribution.id(ReadingLedger.Kind.COMIC, MEDIA_KEY);
        require(mediaId != null, "媒体 id 生成失败");
        eq(1L, count(db, "SELECT COUNT(*) FROM media_sources WHERE id=?", mediaId), "媒体归属未恢复");
        eq(60L, scalar(db, "SELECT COALESCE(SUM(seconds),0) FROM media_time WHERE source_id=?", mediaId),
                "媒体时长未恢复");
        require(count(db, "SELECT COUNT(*) FROM reading_sessions WHERE book_id=?", mediaId) >= 1,
                "媒体分列会话未恢复");
        record("book=" + bookSeconds + " media=60");
    }

    private void idempotentRestore() throws Exception {
        long before = scalar(LibraryDatabase.get(target).getReadableDatabase(),
                "SELECT COALESCE(SUM(seconds),0) FROM reading_time WHERE book_id=?", targetBookId);
        LibraryRestore restore = new LibraryRestore(target, null);
        LibraryRestore.Preflight plan = restore.preflight(new ByteArrayInputStream(backup));
        require(plan.ok(), "重复恢复的预检应通过");
        try (plan) { restore.commit(plan); }
        long after = scalar(LibraryDatabase.get(target).getReadableDatabase(),
                "SELECT COALESCE(SUM(seconds),0) FROM reading_time WHERE book_id=?", targetBookId);
        eq(before, after, "重复恢复不应让时长翻倍");
        record("stable=" + after);
    }

    private void corruptRejected() throws Exception {
        byte[] tampered = replaceEntry(backup, "data/reading_time.json",
                "{}".getBytes(StandardCharsets.UTF_8));
        FixtureContext clean = new FixtureContext(getTargetContext());
        LibraryRestore.Preflight plan = new LibraryRestore(clean, null)
                .preflight(new ByteArrayInputStream(tampered));
        plan.close();
        require(!plan.ok(), "载荷被篡改后预检必须失败");
        boolean fatal = false;
        for (BackupManifest.Issue issue : plan.issues) fatal |= issue.fatal;
        require(fatal, "应有一条致命问题阻止恢复");
        eq(0L, count(LibraryDatabase.get(clean).getReadableDatabase(),
                "SELECT COUNT(*) FROM books", null), "预检失败时不应写入任何数据");
        record("rejected before commit");
    }

    /**
     * 0.62.0 真机 FAIL 的可重复回归：SAF「添加文件」的书 books.file 为空、字节只在 source_uri。
     * 修复前导出判「书文件缺失，已跳过」，空库恢复后这本书打不开；此处逐项断言修复后的行为。
     */
    private void safReferencedBookRoundtrip() throws Exception {
        String safPath = "files/" + SAF_BOOK_ID + ".txt";
        JSONObject manifest = new JSONObject(new String(readEntry(backup, "manifest.json"), StandardCharsets.UTF_8));
        JSONArray entries = manifest.optJSONArray("entries");
        require(entries != null, "清单缺少 entries");
        BackupManifest.Entry safEntry = null;
        java.util.Set<String> declaredPaths = new java.util.LinkedHashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject item = entries.getJSONObject(i);
            String path = item.optString("path", "");
            declaredPaths.add(path);
            if (safPath.equals(path)) {
                safEntry = new BackupManifest.Entry(path,
                        "FILE".equals(item.optString("kind"))
                                ? BackupManifest.EntryKind.FILE : BackupManifest.EntryKind.DATA,
                        item.optString("sha256", ""), item.optLong("size", -1), item.optString("part", ""));
            }
        }
        require(safEntry != null, "清单缺少 SAF 书文件条目：" + safPath);
        require(safEntry.kind == BackupManifest.EntryKind.FILE,
                "SAF 条目类型应为 FILE，实际 " + safEntry.kind);
        require(safExpectedSha.equalsIgnoreCase(safEntry.sha256),
                "SAF 条目 sha256 不符：期望 " + safExpectedSha + "，实际 " + safEntry.sha256);
        eq(safExpectedBytes.length, safEntry.size, "SAF 条目 size 不符");
        require(safMissing.isEmpty(), "导出不应漏书（0.62 SAF 修复点）：" + safMissing);
        require(!declaredPaths.contains("data/book_references.json"),
                "SAF 授权属设备字段，不得在清单中声明");
        require(!zipEntryNames(backup).contains("data/book_references.json"),
                "导出包不得包含 data/book_references.json");
        record("entry=" + safPath + " kind=FILE size=" + safEntry.size + " missing=" + safMissing.size());

        // 取证：区分 (a) 导出没写 SAF 书行 与 (b) books.json 有行但 planIdMap 没映射。
        JSONObject booksSection = new JSONObject(
                new String(readEntry(backup, "data/books.json"), StandardCharsets.UTF_8));
        JSONArray bookRows = booksSection.optJSONArray("rows");
        require(bookRows != null && bookRows.length() >= 1, "books.json 应至少含一行书");
        StringBuilder rowsDump = new StringBuilder();
        boolean safRowPresent = false;
        for (int i = 0; i < bookRows.length(); i++) {
            JSONObject row = bookRows.getJSONObject(i);
            String rowId = row.optString("id", "");
            if (SAF_BOOK_ID.equals(rowId)) safRowPresent = true;
            rowsDump.append("{id=").append(rowId)
                    .append(",sha256=").append(row.optString("sha256", ""))
                    .append(",file=").append(row.has("file") ? row.optString("file", "") : "<stripped>")
                    .append("} ");
        }
        record("books.json rows=" + rowsDump);
        LibraryRestore.Preflight plan = restoreIntoFreshTarget();
        record("bookIdMap.keySet()=" + plan.bookIdMap.keySet());
        String targetFolderId = plan.folderIdMap.get(FIXTURE_FOLDER_ID);
        require(targetFolderId != null && !targetFolderId.isEmpty(),
                "folderIdMap 应含源文件夹 " + FIXTURE_FOLDER_ID + " 的映射，实际 " + plan.folderIdMap.keySet());
        eq(1L, count(LibraryDatabase.get(target).getReadableDatabase(),
                "SELECT COUNT(*) FROM folders WHERE id=?", targetFolderId), "目标库应含重映射后的文件夹");
        record("folderIdMap.keySet()=" + plan.folderIdMap.keySet());
        record("target books with SAF sha256=" + count(
                LibraryDatabase.get(target).getReadableDatabase(),
                "SELECT COUNT(*) FROM books WHERE sha256=?", safExpectedSha));
        require(safRowPresent, "导出侧 books.json 缺少 SAF 书行（夹具/导出问题）");
        String targetSafId = plan.bookIdMap.get(SAF_BOOK_ID);
        require(targetSafId != null && !targetSafId.isEmpty(),
                "SAF 书未被恢复：books.json 有行但 bookIdMap 没有该源 id 的映射");
        SQLiteDatabase db = LibraryDatabase.get(target).getReadableDatabase();
        String restoredFile = null;
        android.database.Cursor cursor = db.query("books", new String[]{"file"}, "id=?",
                new String[]{targetSafId}, null, null, null, "1");
        try { if (cursor.moveToFirst()) restoredFile = cursor.getString(0); }
        finally { cursor.close(); }
        require(restoredFile != null, "目标库缺少恢复的 SAF 书");
        eq(targetSafId + ".txt", restoredFile, "books.file 应为映射后的 <targetId>.txt");
        eq(0L, count(db, "SELECT COUNT(*) FROM book_references", null),
                "目标库不应恢复任何 SAF 授权引用行");

        File restored = new File(target.getFilesDir(), "books/" + restoredFile);
        require(restored.isFile(), "恢复后的 SAF 书文件不存在：" + restored);
        byte[] actual = java.nio.file.Files.readAllBytes(restored.toPath());
        require(Arrays.equals(safExpectedBytes, actual), "恢复的 SAF 书字节与源字节不一致");
        require(safExpectedSha.equals(ContentContracts.hashHex(actual)), "恢复的 SAF 书 SHA 不符");

        BookStore store = new BookStore(target);
        BookStore.Book book = store.find(targetSafId);
        require(book != null, "BookStore.find 找不到恢复的 SAF 书");
        eq(restoredFile, book.file, "BookStore 看到的 books.file 与库不一致");
        try (BookAccess access = store.open(book)) {
            byte[] opened = java.nio.file.Files.readAllBytes(access.file.toPath());
            require(Arrays.equals(safExpectedBytes, opened), "BookStore.open 读回字节不一致");
            require(safExpectedSha.equals(ContentContracts.hashHex(opened)), "BookStore.open 读回 SHA 不符");
        }
        record("targetId=" + targetSafId + " file=" + restoredFile + " bytes=" + actual.length
                + " opened via BookStore.open (no UI)");
    }

    private LibraryRestore.Preflight restoreIntoFreshTarget() throws Exception {
        target = new FixtureContext(getTargetContext());
        LibraryRestore restore = new LibraryRestore(target, null);
        LibraryRestore.Preflight plan = restore.preflight(new ByteArrayInputStream(backup));
        require(plan.ok(), "预检失败：" + plan.issues);
        String mapped = plan.bookIdMap.get(sourceBookId);
        targetBookId = mapped == null ? sourceBookId : mapped;
        try (plan) { require(restore.commit(plan) >= 1, "恢复的书籍数应至少为 1"); }
        return plan;
    }

    private static List<BackupManifest.Entry> parseEntries(JSONObject manifest) throws Exception {
        List<BackupManifest.Entry> entries = new java.util.ArrayList<>();
        JSONArray array = manifest.optJSONArray("entries");
        if (array == null) return entries;
        for (int i = 0; i < array.length(); i++) {
            JSONObject e = array.getJSONObject(i);
            entries.add(new BackupManifest.Entry(e.optString("path", ""),
                    "FILE".equals(e.optString("kind")) ? BackupManifest.EntryKind.FILE : BackupManifest.EntryKind.DATA,
                    e.optString("sha256", ""), e.optLong("size", -1), e.optString("part", "")));
        }
        return entries;
    }

    private static byte[] readEntry(byte[] zipBytes, String name) throws Exception {
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes));
        try {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (name.equals(entry.getName())) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int n;
                    while ((n = zip.read(buffer)) > 0) out.write(buffer, 0, n);
                    return out.toByteArray();
                }
            }
        } finally { zip.close(); }
        throw new Exception("备份缺少条目：" + name);
    }

    private static java.util.Set<String> zipEntryNames(byte[] zipBytes) throws Exception {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes));
        try {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) names.add(entry.getName());
        } finally { zip.close(); }
        return names;
    }

    private static byte[] readAllBytes(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static byte[] replaceEntry(byte[] zipBytes, String name, byte[] replacement) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(out);
        ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zipBytes));
        try {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = in.getNextEntry()) != null) {
                ZipEntry copy = new ZipEntry(entry.getName());
                zip.putNextEntry(copy);
                if (name.equals(entry.getName())) zip.write(replacement);
                else { int n; while ((n = in.read(buffer)) > 0) zip.write(buffer, 0, n); }
                zip.closeEntry();
            }
        } finally { in.close(); zip.close(); }
        return out.toByteArray();
    }

    private static long scalar(SQLiteDatabase db, String sql, String arg) {
        android.database.Cursor c = arg == null ? db.rawQuery(sql, null) : db.rawQuery(sql, new String[]{arg});
        try { return c.moveToFirst() ? c.getLong(0) : 0L; } finally { c.close(); }
    }

    private static long count(SQLiteDatabase db, String sql, String arg) { return scalar(db, sql, arg); }

    private void check(String name, Check body) throws Exception {
        try {
            body.run();
            passed++;
            report.append("PASS ").append(passed).append("  ").append(name).append('\n');
        } catch (Throwable error) {
            report.append("FAIL  ").append(name).append(" -> ").append(error).append('\n');
            throw error;
        }
    }

    private void record(String detail) { report.append("      ").append(detail).append('\n'); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void eq(long expected, long actual, String message) {
        if (expected != actual) throw new AssertionError(message + "：期望 " + expected + "，实际 " + actual);
    }

    private static void eq(String expected, String actual, String message) {
        if (!expected.equals(actual))
            throw new AssertionError(message + "：期望 " + expected + "，实际 " + actual);
    }

    private static final class FixtureContext extends android.content.ContextWrapper {
        private final File root;
        private final String prefix = "backup-fixture-" + UUID.randomUUID();

        FixtureContext(Context base) {
            super(base);
            root = new File(base.getCacheDir(), prefix);
            if (!root.mkdirs()) throw new IllegalStateException("cannot create isolated fixture");
        }

        @Override public Context getApplicationContext() { return this; }
        @Override public File getFilesDir() { File dir = new File(root, "files"); dir.mkdirs(); return dir; }
        @Override public File getNoBackupFilesDir() { File dir = new File(root, "no-backup"); dir.mkdirs(); return dir; }
        @Override public File getDatabasePath(String name) {
            File dir = new File(root, "databases"); dir.mkdirs(); return new File(dir, name);
        }
        @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode,
                SQLiteDatabase.CursorFactory factory) { return openOrCreateDatabase(name, mode, factory, null); }
        @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode,
                SQLiteDatabase.CursorFactory factory, DatabaseErrorHandler handler) {
            return SQLiteDatabase.openDatabase(getDatabasePath(name).getPath(), factory,
                    SQLiteDatabase.CREATE_IF_NECESSARY, handler);
        }
        @Override public boolean deleteDatabase(String name) {
            return SQLiteDatabase.deleteDatabase(getDatabasePath(name));
        }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return getBaseContext().getSharedPreferences(prefix + "-" + name, mode);
        }

        void deleteOwnedData() throws IOException {
            LibraryDatabase.get(this).close();
            getBaseContext().getSharedPreferences(prefix + "-reader", Context.MODE_PRIVATE)
                    .edit().clear().commit();
            deleteTree(root);
        }

        private static void deleteTree(File file) throws IOException {
            if (!file.exists()) return;
            if (file.isDirectory()) {
                File[] children = file.listFiles();
                if (children == null) throw new IOException("cannot enumerate isolated fixture directory");
                for (File child : children) deleteTree(child);
            }
            if (!file.delete()) throw new IOException("cannot remove isolated fixture path");
        }
    }
}
