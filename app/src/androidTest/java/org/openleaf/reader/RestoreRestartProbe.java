package org.openleaf.reader;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;
import android.os.Process;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.openleaf.reader.core.ContentContracts;

/** T02 evidence for the post-SQLite, pre-preferences crash boundary. */
final class RestoreRestartProbe {
    private static final String SOURCE = "source-book";
    private RestoreRestartProbe() {}

    static String run(Context app, String phase, String token) throws Exception {
        require(token != null && token.matches("[0-9a-f]{32}"), "invalid QA fixture token");
        boolean duringWrite = "kill-during-write".equals(phase) || "inspect-during-write".equals(phase);
        boolean preCommit = duringWrite || "kill-before-commit".equals(phase) || "inspect-before-commit".equals(phase);
        boolean splitPrefs = "kill-between-prefs".equals(phase) || "retry-split-prefs".equals(phase);
        require(preCommit || splitPrefs || "kill-before-prefs".equals(phase) || "retry-after-kill".equals(phase), "invalid QA phase");
        boolean seed = phase.startsWith("kill-");
        File root = new File(app.getCacheDir(), "qa-t02-" + token);
        File marker = new File(root, "checkpoint");
        String prefsName = "qa-t02-" + token;
        SharedPreferences prefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        if (seed) {
            Files.createDirectory(root.toPath());
            if (splitPrefs) require(prefs.edit().putInt("offset_" + SOURCE, 43).commit(), "seed legacy offset");
        }
        else require(root.isDirectory() && marker.isFile(), "missing owned checkpoint");
        byte[] payload = ("OpenLeaf QA T02 " + token).getBytes(StandardCharsets.UTF_8);
        String digest = ContentContracts.hashHex(payload);
        var isolated = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return root; }
            @Override public File getDatabasePath(String name) { return new File(root, name); }
            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) {
                return openOrCreateDatabase(name, mode, factory, null);
            }
            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory,
                    DatabaseErrorHandler handler) {
                return SQLiteDatabase.openDatabase(getDatabasePath(name).getPath(), factory,
                        SQLiteDatabase.CREATE_IF_NECESSARY, handler);
            }
            private int preferenceReads;
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                if (!seed || (splitPrefs && ++preferenceReads == 1)) return prefs;
                try {
                    var db = LibraryDatabase.get(this).getWritableDatabase();
                    require(!db.inTransaction(), "expected completed SQLite transaction");
                    String id = verifyOwnedBook(db, root, digest, payload);
                    if (splitPrefs) {
                        require(prefs.getInt("chapter_" + id, -1) == 7, "first preference write missing");
                        require(!prefs.contains("offset_" + id), "second preference write already happened");
                    } else require(!prefs.contains("chapter_" + id), "preferences must not yet be written");
                    throw killAtCheckpoint(marker, id);
                } catch (java.io.IOException error) { throw new IllegalStateException(error); }
            }
        };
        String[] plannedId = new String[1];
        var restore = new LibraryRestore(isolated, seed && preCommit ? stage -> {
            if (!(duringWrite ? "正在写入恢复书籍文件" : "正在恢复 reader_prefs").equals(stage)) return;
            try {
                var db = LibraryDatabase.get(isolated).getWritableDatabase();
                require(db.inTransaction(), "expected active SQLite transaction");
                if (duringWrite) {
                    requirePartial(root, plannedId[0], payload);
                    throw killAtCheckpoint(marker, plannedId[0]);
                }
                String id = verifyOwnedBook(db, root, digest, payload);
                require(!prefs.contains("chapter_" + id), "preferences must not yet be written");
                throw killAtCheckpoint(marker, id);
            } catch (java.io.IOException error) { throw new IllegalStateException(error); }
        } : null);
        var book = new JSONObject().put("id", SOURCE).put("title", "T02 synthetic")
                .put("format", "txt").put("added", 1).put("sha256", digest);
        var reader = new JSONObject().put("suffix", "chapter_").put("book_id", SOURCE)
                .put("type", "int").put("value", "7");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("files/" + SOURCE + ".txt", payload);
        entries.put("data/books.json", rows(book));
        entries.put("data/reader_prefs.json", rows(reader));
        byte[] fixture = BackupReadbackInstrumentation.commitFixture(entries);
        var plan = restore.preflight(new ByteArrayInputStream(fixture));
        require(plan.ok(), "synthetic restore preflight failed");
        plannedId[0] = plan.bookIdMap.get(SOURCE);
        if (seed) {
            require(LibraryRestore.pendingBatchCount(isolated) == 0, "unexpected pending fixture before restore");
            restore.commitTracked(plan);
            throw new AssertionError("expected process death at restore checkpoint");
        }
        var checkpoint = Files.readAllLines(marker.toPath(), StandardCharsets.US_ASCII);
        require(checkpoint.size() == 2 && Integer.parseInt(checkpoint.get(0)) != Process.myPid(), "expected fresh process");
        String id = checkpoint.get(1);
        require(id.matches("[0-9a-f-]{36}"), "invalid fixture book ID");
        require(LibraryRestore.pendingBatchCount(isolated) == 1, "fresh process did not detect pending restore batch");
        var helper = LibraryDatabase.get(isolated);
        var db = helper.getWritableDatabase();
        if (preCommit) {
            try (var rows = db.rawQuery("SELECT id FROM books", null)) {
                require(rows.getCount() == 0, "uncommitted SQLite row must roll back");
            }
            File books = new File(root, "books");
            File orphan = new File(books, id + ".txt");
            if (duringWrite) requirePartial(root, id, payload);
            else require(Arrays.equals(books.list(), new String[]{orphan.getName()})
                    && Arrays.equals(payload, Files.readAllBytes(orphan.toPath())), "expected only the exact orphan file");
            require(!prefs.contains("chapter_" + id), "unexpected preference on interrupted batch");
            require(restore.commitTracked(plan) == 1, "explicit retry did not complete");
            String retryId = verifyOwnedBook(db, root, digest, payload);
            require(retryId.equals(id), "retry must preserve the original mapped ID");
            require(Arrays.equals(books.list(), new String[]{orphan.getName()})
                    && Arrays.equals(payload, Files.readAllBytes(orphan.toPath())), "retry must reuse one exact file");
            require(prefs.getInt("chapter_" + retryId, -1) == 7, "retry did not restore progress");
            clean(app, isolated, helper, root, marker, prefsName, id);
            return duringWrite ? "T02 PASS partial write; no published file before retry; one exact file after retry"
                    : "T02 PASS precommit new process; SQLite rolled back; retry reused original ID and exact file";
        }
        require(id.equals(verifyOwnedBook(db, root, digest, payload)), "committed file/row must survive process exit");
        if (splitPrefs) {
            require(prefs.getInt("chapter_" + id, -1) == 7 && prefs.getInt("offset_" + SOURCE, -1) == 43,
                    "first preference write or legacy offset not persisted across restart");
            require(!prefs.contains("offset_" + id), "expected missing migrated offset");
            require(prefs.edit().putInt("chapter_" + id, 9).commit(), "seed newer chapter before retry");
        } else require(!prefs.contains("chapter_" + id), "expected preference gap on restart");
        var otherBatch = new File(root, "restore-pending-v1/" + new String(new char[64]).replace('\0', 'a')).toPath();
        Files.createFile(otherBatch);
        require(LibraryRestore.pendingBatchCount(isolated) == 2, "both pending batches must be visible");
        require(restore.commitTracked(plan) == 1, "explicit retry did not complete");
        require(Files.isRegularFile(otherBatch) && LibraryRestore.pendingBatchCount(isolated) == 1,
                "retry must clear only its own batch");
        Files.delete(otherBatch);
        require(id.equals(verifyOwnedBook(db, root, digest, payload)), "retry duplicated the file/row or changed ID");
        require(prefs.getInt("chapter_" + id, -1) == (splitPrefs ? 9 : 7), "retry did not preserve expected chapter");
        if (splitPrefs) require(prefs.getInt("offset_" + id, -1) == 43, "retry did not migrate missing offset");
        clean(app, isolated, helper, root, marker, prefsName, id);
        if (splitPrefs) return "T02 PASS split preferences; fresh process retained chapter; same archive repaired offset without duplication";
        return "T02 PASS new process; file+SQLite survived, preference absent; same archive retry restored it without duplicate";
    }

    private static void requirePartial(File root, String id, byte[] payload) throws java.io.IOException {
        File books = new File(root, "books");
        var target = new File(books, id + ".txt").toPath();
        var part = LibraryRestore.restorePartPath(target);
        require(!Files.exists(target) && Arrays.equals(books.list(), new String[]{part.getFileName().toString()})
                && Arrays.equals(Arrays.copyOf(payload, payload.length / 2), Files.readAllBytes(part)),
                "expected exact partial bytes in an unpublished file");
    }

    private static void clean(Context app, Context isolated, LibraryDatabase helper, File root, File marker,
            String prefsName, String id) throws Exception {
        require(LibraryRestore.pendingBatchCount(isolated) == 0, "successful retry did not clear its batch");
        Files.delete(new File(root, "restore-pending-v1").toPath());
        helper.close();
        require(app.deleteSharedPreferences(prefsName), "isolated preference cleanup failed");
        Files.delete(new File(root, "books/" + id + ".txt").toPath());
        Files.delete(new File(root, "books").toPath());
        require(SQLiteDatabase.deleteDatabase(isolated.getDatabasePath("openleaf-library.db")), "isolated database cleanup failed");
        Files.delete(marker.toPath());
        Files.delete(root.toPath());
    }

    private static AssertionError killAtCheckpoint(File marker, String id) throws java.io.IOException {
        Files.createFile(marker.toPath());
        try (FileOutputStream out = new FileOutputStream(marker)) {
            out.write((Process.myPid() + "\n" + id + "\n").getBytes(StandardCharsets.US_ASCII));
            out.getFD().sync();
        }
        Process.killProcess(Process.myPid());
        return new AssertionError("kill returned without stopping instrumentation");
    }

    private static byte[] rows(JSONObject row) throws Exception {
        return new JSONObject().put("rows", new JSONArray().put(row)).toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String verifyOwnedBook(SQLiteDatabase db, File root, String digest, byte[] bytes) throws java.io.IOException {
        try (var rows = db.rawQuery("SELECT id,file,sha256 FROM books", null)) {
            require(rows.getCount() == 1 && rows.moveToFirst(), "expected exactly one committed book row");
            String id = rows.getString(0);
            require((id + ".txt").equals(rows.getString(1)) && digest.equals(rows.getString(2)), "restored book metadata differs");
            File bookPath = new File(root, "books");
            String[] names = bookPath.list();
            require(names != null && names.length == 1 && names[0].equals(rows.getString(1)), "duplicate or missing restored file");
            require(Arrays.equals(bytes, Files.readAllBytes(new File(bookPath, names[0]).toPath())), "restored bytes differ");
            return id;
        }
    }

    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
