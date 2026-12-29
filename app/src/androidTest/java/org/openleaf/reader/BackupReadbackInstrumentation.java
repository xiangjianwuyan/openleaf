package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.widget.TextView;
import java.io.File;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.zip.ZipFile;

/** Runs the production export after supplying a synthetic document-picker result. */
public final class BackupReadbackInstrumentation extends Instrumentation {
    private Bundle arguments;

    @Override public void onCreate(Bundle args) { super.onCreate(args); arguments = args; start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context app = getTargetContext().getApplicationContext();
            require(BuildConfig.DEBUG && "org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "isolated QA only");
            String phase = arguments == null ? null : arguments.getString("t02Phase");
            if (phase != null) {
                result.putString("stream", RestoreRestartProbe.run(app, phase, arguments.getString("t02Token")));
                result.putInt("passed", 1);
                result.putInt("failed", 0);
                finish(Activity.RESULT_OK, result);
                return;
            }
            ReaderDeviceTestSupport.foreground(this);
            int existing = LibraryRestore.pendingBatchCount(app);
            File pendingDir = new File(app.getFilesDir(), "restore-pending-v1");
            Files.createDirectories(pendingDir.toPath());
            var marker = new File(pendingDir, UUID.randomUUID().toString().replace("-", "")
                    + UUID.randomUUID().toString().replace("-", "")).toPath();
            Files.createFile(marker);
            BackupActivity screen = null;
            try {
                screen = (BackupActivity) ReaderDeviceTestSupport.start(this, new Intent(app, BackupActivity.class));
                verifyPendingBatchNotice(screen, existing + 1);
                verifyExport(app, screen, false);
                verifyExport(app, screen, true);
                verifyRestoreRejectsChangedPayload(app, screen);
                verifyFailedCommitPreservesFiles(app);
                verifyPreferencesFollowDatabaseCommit(app);
            } finally {
                try { if (screen != null) runOnMainSync(screen::finish); }
                finally { Files.delete(marker); }
            }
            require(LibraryRestore.pendingBatchCount(app) == existing, "unrelated batch records changed");
            result.putInt("passed", 6);
            result.putInt("failed", 0);
            result.putString("stream", "PASS production backup: verified export, truncated readback, tampered restore rejected");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putInt("failed", 1);
            result.putString("stream", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void verifyPendingBatchNotice(BackupActivity screen, int count) throws Exception {
        String expected = "有 " + count + " 个恢复批次未确认完成。可从备份恢复入口重新选择原备份。";
        var field = BackupActivity.class.getDeclaredField("status");
        field.setAccessible(true);
        long deadline = SystemClock.elapsedRealtime() + 5000;
        while (SystemClock.elapsedRealtime() < deadline) {
            FutureTask<Boolean> observed = new FutureTask<>(() -> {
                TextView status = (TextView) field.get(screen);
                return status.isShown() && status.isAttachedToWindow()
                        && expected.contentEquals(status.getText());
            });
            runOnMainSync(observed);
            if (observed.get()) {
                sendStatus(0, stream("PASS pending restore notice on production backup screen: " + count));
                return;
            }
            SystemClock.sleep(50);
        }
        throw new AssertionError("missing visible pending restore notice: " + expected);
    }

    private void verifyExport(Context app, BackupActivity screen, boolean truncated) throws Exception {
        String id = "backup-export/" + UUID.randomUUID().toString().replace("-", "")
                + (truncated ? "/truncated.zip" : "/complete.zip");
        File file = BulkFixtureProvider.fixtureFile(app, id);
        Files.createDirectories(file.getParentFile().toPath());
        Files.createFile(file.toPath());
        boolean completed = false;
        try {
            var uri = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id);
            var request = BackupActivity.class.getDeclaredField("EXPORT");
            request.setAccessible(true);
            var status = BackupActivity.class.getDeclaredField("status");
            status.setAccessible(true);
            int code = request.getInt(null);
            runOnMainSync(() -> screen.onActivityResult(code, Activity.RESULT_OK, new Intent().setData(uri)));
            long deadline = SystemClock.elapsedRealtime() + 90000;
            String message = "";
            while (SystemClock.elapsedRealtime() < deadline) {
                FutureTask<String> read = new FutureTask<>(() -> ((TextView) status.get(screen)).getText().toString());
                runOnMainSync(read);
                message = read.get();
                if (message.startsWith("导出完成") || message.startsWith("导出文件未通过校验") || message.startsWith("导出失败")) {
                    completed = true;
                    break;
                }
                SystemClock.sleep(50);
            }
            require(completed, "backup did not settle: " + message);
            require(truncated ? message.startsWith("导出文件未通过校验：目标文件与写入内容不一致") && !message.contains("导出完成")
                            : message.startsWith("导出完成，已通过完整性校验"), "unexpected backup status: " + message);
            // The stored ZIP is still intact in both cases; only the provider's readback stream is shortened.
            try (ZipFile zip = new ZipFile(file)) {
                require(zip.size() > 1 && zip.getEntry("manifest.json") != null, "actual backup ZIP and manifest required");
            }
            sendStatus(0, stream((truncated ? "TRUNCATED " : "COMPLETE ") + file.length() + " stored bytes: " + message.split("。")[0]));
        } finally {
            if (completed) Files.deleteIfExists(file.toPath());
        }
    }

    private void verifyRestoreRejectsChangedPayload(Context app, BackupActivity screen) throws Exception {
        String id = "backup-export/" + UUID.randomUUID().toString().replace("-", "") + "/complete.zip";
        File file = BulkFixtureProvider.fixtureFile(app, id);
        Files.createDirectories(file.getParentFile().toPath());
        Files.createFile(file.toPath());
        boolean completed = false;
        boolean restoreStarted = false;
        try {
            byte[] original = "[] ".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] changed = "[ ]".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] control = restoreFixture(original, original);
            LibraryRestore restore = new LibraryRestore(app, null);
            try (var plan = restore.preflight(new java.io.ByteArrayInputStream(control))) {
                require(plan.ok(), "intact control must pass preflight");
            }
            Files.write(file.toPath(), restoreFixture(original, changed));
            var uri = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, id);
            var request = BackupActivity.class.getDeclaredField("IMPORT");
            request.setAccessible(true);
            var status = BackupActivity.class.getDeclaredField("status");
            status.setAccessible(true);
            var before = bookIds(app);
            int code = request.getInt(null);
            runOnMainSync(() -> screen.onActivityResult(code, Activity.RESULT_OK, new Intent().setData(uri)));
            waitForIdleSync();
            FutureTask<Boolean> click = new FutureTask<>(() -> {
                for (android.view.View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    android.view.View button = window.findViewById(android.R.id.button1);
                    if (button instanceof TextView && "开始校验并恢复".contentEquals(((TextView) button).getText())) {
                        return button.performClick();
                    }
                }
                return false;
            });
            restoreStarted = true;
            runOnMainSync(click);
            require(click.get(), "restore confirmation button must be clicked");
            long deadline = SystemClock.elapsedRealtime() + 15000;
            String message = "";
            while (SystemClock.elapsedRealtime() < deadline) {
                FutureTask<String> read = new FutureTask<>(() -> ((TextView) status.get(screen)).getText().toString());
                runOnMainSync(read);
                message = read.get();
                completed = message.startsWith("备份校验失败") || message.startsWith("恢复完成")
                        || message.startsWith("恢复失败");
                if (completed) break;
                SystemClock.sleep(50);
            }
            require(completed && message.startsWith("备份校验失败，已中止（未写入任何数据）")
                    && message.contains("data/books.json") && message.contains("内容哈希不符"),
                    "expected checksum rejection, not missing ZIP or a success message: " + message);
            require(before.equals(bookIds(app)), "book identities changed during rejected restore");
            sendStatus(0, stream("RESTORE rejected same-size changed payload; valid control passed preflight; shelf IDs unchanged (" + before.size() + ")"));
        } finally {
            if (!restoreStarted || completed) Files.deleteIfExists(file.toPath());
        }
    }

    private void verifyFailedCommitPreservesFiles(Context app) throws Exception {
        File dir = new File(app.getFilesDir(), "books");
        Files.createDirectories(dir.toPath());
        File existing = new File(dir, UUID.randomUUID() + ".txt");
        File fresh = new File(dir, UUID.randomUUID() + ".txt");
        byte[] original = {1, 2, 3};
        byte[] archived = {4, 5, 6};
        try (var out = Files.newOutputStream(existing.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE)) { out.write(original); }
        try {
            var before = bookIds(app);
            var restore = new LibraryRestore(app, null);
            // Valid ZIP/manifest; a later data segment fails only after the archive file is written.
            var badSegment = "not JSON".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var entries = new java.util.LinkedHashMap<String, byte[]>();
            entries.put("files/" + fresh.getName(), archived);
            entries.put("data/media_sources.json", badSegment);
            var plan = restore.preflight(new java.io.ByteArrayInputStream(commitFixture(entries)));
            require(plan.ok(), "late-failure fixture must pass preflight");
            try { restore.commit(plan); throw new AssertionError("malformed data segment committed"); }
            catch (org.json.JSONException expected) { /* failure after file stage */ }
            require(!fresh.exists(), "rollback left a newly written book file");
            require(before.equals(bookIds(app)), "failed commit changed book identities");

            entries.clear();
            entries.put("files/" + existing.getName(), archived);
            entries.put("data/media_sources.json", badSegment);
            plan.close();
            plan = restore.preflight(new java.io.ByteArrayInputStream(commitFixture(entries)));
            require(plan.ok(), "collision fixture must pass preflight");
            try { restore.commit(plan); throw new AssertionError("colliding data committed"); }
            catch (java.io.IOException expected) {
                require(expected.getMessage().contains("已有同名书文件但内容不同"), "explicit collision refusal required");
            }
            require(java.util.Arrays.equals(original, Files.readAllBytes(existing.toPath())), "failed restore overwrote existing book bytes");
            entries.put("files/" + existing.getName(), original);
            plan.close();
            plan = restore.preflight(new java.io.ByteArrayInputStream(commitFixture(entries)));
            require(plan.ok(), "matching file fixture must pass preflight");
            try { restore.commit(plan); throw new AssertionError("malformed data segment committed"); }
            catch (org.json.JSONException expected) { /* matching existing file passed the file stage */ }
            require(java.util.Arrays.equals(original, Files.readAllBytes(existing.toPath())), "rollback removed a reused file");
            require(before.equals(bookIds(app)), "collision/reuse changed book identities");
            entries.clear();
            var reserved = LibraryRestore.restorePartPath(fresh.toPath());
            entries.put("files/" + reserved.getFileName(), archived);
            plan.close();
            plan = restore.preflight(new java.io.ByteArrayInputStream(commitFixture(entries)));
            require(plan.ok(), "reserved-name fixture must pass archive verification");
            try { restore.commit(plan); throw new AssertionError("archive used restore staging namespace"); }
            catch (java.io.IOException expected) {
                require(expected.getMessage().contains("书文件名无效"), "reserved staging name not refused");
            }
            require(!Files.exists(reserved), "reserved name was created by archive");
            plan.close();
            sendStatus(0, stream("COMMIT failure: new file cleaned; collision and reserved name refused; identical file reused; shelf IDs unchanged"));
        } finally {
            Files.deleteIfExists(fresh.toPath());
            Files.deleteIfExists(existing.toPath());
        }
    }

    private void verifyPreferencesFollowDatabaseCommit(Context app) throws Exception {
        String id = UUID.randomUUID().toString();
        String preferencesName = "qa-restore-" + id;
        var prefs = app.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
        final android.database.sqlite.SQLiteOpenHelper[] helpers = {null};
        final boolean[] rejectWrites = {true};
        var failingPrefs = (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{android.content.SharedPreferences.class}, (proxy, method, args) -> {
                    if (!"edit".equals(method.getName())) return method.invoke(prefs, args);
                    return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                            new Class<?>[]{android.content.SharedPreferences.Editor.class}, (editor, operation, values) -> {
                                if ("commit".equals(operation.getName())) return false;
                                if ("apply".equals(operation.getName())) return null;
                                if (operation.getReturnType() == android.content.SharedPreferences.Editor.class) return editor;
                                throw new AssertionError("Unexpected Editor operation: " + operation.getName());
                            });
                });
        var isolatedPrefs = new android.content.ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }

            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                require(!helpers[0].getWritableDatabase().inTransaction(),
                        "restore accessed reader preferences before SQLite finished");
                return rejectWrites[0] ? failingPrefs : prefs;
            }
        };
        try {
            var restore = new LibraryRestore(isolatedPrefs, null);
            var database = LibraryRestore.class.getDeclaredField("database");
            database.setAccessible(true);
            helpers[0] = (android.database.sqlite.SQLiteOpenHelper) database.get(restore);
            var row = new org.json.JSONObject().put("suffix", "chapter_").put("book_id", id)
                    .put("type", "int").put("value", "7");
            byte[] payload = new org.json.JSONObject().put("rows", new org.json.JSONArray().put(row))
                    .toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var plan = restore.preflight(new java.io.ByteArrayInputStream(
                    commitFixture(java.util.Collections.singletonMap("data/reader_prefs.json", payload))));
            require(plan.ok(), "reader preferences fixture must pass preflight");
            try {
                restore.commit(plan);
                throw new AssertionError("reported successful restore despite failed preference persistence");
            } catch (java.io.IOException expected) {
                require(expected.getMessage().contains("数据库已恢复") && expected.getMessage().contains("重试"),
                        "failure must disclose the committed database and how to retry");
            }
            require(!prefs.contains("chapter_" + id), "rejected preference write changed fixture");
            rejectWrites[0] = false;
            restore.commit(plan);
            require(prefs.getInt("chapter_" + id, -1) == 7, "typed reading progress was not restored");
            require(prefs.edit().putInt("chapter_" + id, 9).commit(), "could not persist local progress fixture");
            restore.commit(plan);
            require(prefs.getInt("chapter_" + id, -1) == 9, "restore overwrote existing local progress");
            plan.close();
            sendStatus(0, stream("PREFERENCES write failure reported after SQLite; retry stored integer and preserved newer local key"));
        } finally {
            app.deleteSharedPreferences(preferencesName);
        }
    }

    static byte[] commitFixture(java.util.Map<String, byte[]> entries) throws Exception {
        var metadata = new org.json.JSONArray();
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            for (var item : entries.entrySet()) {
                String name = item.getKey();
                byte[] payload = item.getValue();
                boolean file = name.startsWith("files/");
                metadata.put(new org.json.JSONObject().put("path", name).put("kind", file ? "FILE" : "DATA")
                        .put("part", file ? "archive" : "library").put("size", payload.length)
                        .put("sha256", org.openleaf.reader.core.ContentContracts.hashHex(payload)));
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write(payload);
                zip.closeEntry();
            }
            zip.putNextEntry(new java.util.zip.ZipEntry("manifest.json"));
            zip.write(new org.json.JSONObject().put("schemaVersion", org.openleaf.reader.core.BackupManifest.SCHEMA_VERSION)
                    .put("entries", metadata).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static java.util.Set<String> bookIds(Context app) throws java.io.IOException {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (BookStore.Book book : new BookStore(app).all()) ids.add(book.id);
        return ids;
    }

    private static byte[] restoreFixture(byte[] intended, byte[] actual) throws Exception {
        var entry = new org.json.JSONObject().put("path", "data/books.json").put("kind", "DATA")
                .put("part", "library").put("size", intended.length)
                .put("sha256", org.openleaf.reader.core.ContentContracts.hashHex(intended));
        byte[] manifest = new org.json.JSONObject()
                .put("schemaVersion", org.openleaf.reader.core.BackupManifest.SCHEMA_VERSION)
                .put("entries", new org.json.JSONArray().put(entry)).toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("manifest.json"));
            zip.write(manifest);
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("data/books.json"));
            zip.write(actual);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static Bundle stream(String message) {
        Bundle result = new Bundle();
        result.putString("stream", message);
        return result;
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
