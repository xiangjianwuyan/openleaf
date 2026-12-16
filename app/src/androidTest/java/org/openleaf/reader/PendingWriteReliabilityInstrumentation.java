package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;

import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.PendingWriteReconciler;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** SDK-only SQLite regression. Uses only its own pending IDs and app-owned debug provider paths. */
public final class PendingWriteReliabilityInstrumentation extends Instrumentation {
    private final List<String> ownedIds = new ArrayList<>();
    private final List<File> fixtures = new ArrayList<>();
    private final StringBuilder report = new StringBuilder();
    private Context target;
    private PendingWriteStore store;
    private int passed, failed;

    private String argumentsForPicker;
    private String pickerToken;
    private boolean verifyAfterRestart;
    private boolean keepGrant;
    private String previousPid;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        argumentsForPicker = arguments == null ? null : arguments.getString("systemPicker");
        pickerToken = arguments == null ? null : arguments.getString("pickerToken");
        verifyAfterRestart = arguments != null && "true".equals(arguments.getString("verifyAfterRestart"));
        keepGrant = arguments != null && "true".equals(arguments.getString("keepGrant"));
        previousPid = arguments == null ? null : arguments.getString("previousPid");
        start();
    }

    @Override public void onStart() {
        try {
            target = getTargetContext();
            require("org.openleaf.reader.localreaderqa".equals(target.getPackageName()), "isolated debug QA target");
            store = new PendingWriteStore(target);
            if (verifyAfterRestart) {
                check("persisted read survives a new process without reopening the picker", this::verifyPersistedRead);
                return;
            }
            boolean tree = "tree".equals(argumentsForPicker);
            if (tree || "true".equals(argumentsForPicker)) check(tree
                    ? "system tree grant recovers the exact child document" : "system chooser grants persisted read and recovers exact source", this::systemPicker);
            check("PREPARED unreadable ledger survives and retries", () -> verifyRetry(PendingWriteStore.PREPARED));
            check("COMMITTED unreadable ledger survives and retries", () -> verifyRetry(PendingWriteStore.COMMITTED));
            check("known old bytes alone allow not-written acknowledgement", this::knownOldBytes);
            check("active writes are skipped and copy recovery leaves original revisions alone", this::activeCopy);
            if (!tree && !"true".equals(argumentsForPicker))
                check("picker result rejects a different document and retries only the recorded URI", this::pickerResult);
        } catch (Throwable failure) { fail("setup", failure); }
        finally {
            if (store != null) for (String id : ownedIds) {
                try { store.acknowledge(id); } catch (Throwable failure) { fail("cleanup own ledger", failure); }
            }
            for (File file : fixtures) {
                try { require(!file.exists() || file.delete(), "remove only owned fixture"); }
                catch (Throwable failure) { fail("cleanup own provider file", failure); }
            }
            log("RESULT passed=" + passed + " failed=" + failed);
            log("SCOPE: production recovery, real provider reads and SQLite."
                    + (verifyAfterRestart ? " Existing grant checked after process restart."
                    : argumentsForPicker != null ? " Actual selection via DocumentsUI." : " Picker callback result is synthetic."));
            Bundle result = new Bundle(); result.putString("stream", report.toString());
            result.putInt("passed", passed); result.putInt("failed", failed);
            finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private void verifyRetry(String state) throws Exception {
        byte[] old = "old bytes".getBytes(StandardCharsets.UTF_8);
        byte[] intended = ("new bytes " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        String document = "pending-reliability-" + UUID.randomUUID() + "/fixture.txt";
        File backing = BulkFixtureProvider.fixtureFile(target, document);
        require(backing.getParentFile().isDirectory() || backing.getParentFile().mkdirs(), "provider fixture directory");
        require(!backing.exists() && backing.mkdir(), "directory makes this owned document unreadable as a file");
        fixtures.add(backing);
        Uri uri = DocumentsContract.buildDocumentUri(target.getPackageName() + ".debugfixtures", document);
        String id = store.prepare(uri.toString(), "qa:" + document, sha(old), sha(intended), intended.length, true, null);
        ownedIds.add(id);
        if (!PendingWriteStore.PREPARED.equals(state)) store.updateState(id, state, null);
        String observed = observe(uri);
        require(observed == null, "real resolver cannot hash directory fixture");
        PendingWriteStore.Record record = ownRecord(new PendingWriteStore(target), id);
        PendingWriteRecovery recovery = new PendingWriteRecovery(target);
        require(recovery.recover(record) == PendingWriteReconciler.Decision.UNREADABLE,
                "production recovery preserves unreadable record");
        PendingWriteStore.Record retained = ownRecord(new PendingWriteStore(target), id);
        require(state.equals(retained.state), "unreadable keeps original resumable state");
        require(retained.error != null && !retained.error.isEmpty(), "unreadable explanation persisted");
        require(uri.toString().equals(retained.targetUri) && retained.intendedSha.equals(ContentContracts.toHex(sha(intended))),
                "target and intended fingerprint retained");
        require(backing.delete(), "restore owned target from unreadable directory");
        write(backing, intended);
        String recovered = observe(uri);
        require(recovered != null, "same URI is readable after target recovery");
        require(recovery.recover(retained) == PendingWriteReconciler.Decision.COMMIT_VERSION,
                "production retry identifies bytes already written");
        require(!contains(new PendingWriteStore(target).unfinished(), id), "successful retry clears only its owned ledger");
    }

    private void activeCopy() throws Exception {
        byte[] intended = "copy bytes".getBytes(StandardCharsets.UTF_8);
        String document = "pending-reliability-" + UUID.randomUUID() + "/copy.txt";
        File backing = BulkFixtureProvider.fixtureFile(target, document);
        require(backing.getParentFile().isDirectory() || backing.getParentFile().mkdirs(), "fixture directory");
        fixtures.add(backing);
        write(backing, intended);
        Uri uri = DocumentsContract.buildDocumentUri(target.getPackageName() + ".debugfixtures", document);
        String bookId = "qa-copy-" + UUID.randomUUID();
        String id = store.prepareActive(uri.toString(), "qa:" + document, null, sha(intended), intended.length, false, bookId);
        ownedIds.add(id);
        PendingWriteRecovery recovery = new PendingWriteRecovery(target);
        PendingWriteStore.Record record = ownRecord(store, id);
        try {
            require(recovery.recover(record) == null, "skip active writer");
            require(contains(store.unfinished(), id), "active record retained");
        } finally {
            PendingWriteStore.finishWrite(id);
        }
        require(recovery.recover(record) == PendingWriteReconciler.Decision.COMMIT_VERSION, "verified copy closes journal");
        require(!contains(store.unfinished(), id), "verified copy removed from recovery queue");
        require(new RevisionStore(target).history(bookId).isEmpty(), "copy must never become original revision");
        require(recovery.recover(record) == null, "stale recovery cannot commit again");
    }

    private void knownOldBytes() throws Exception {
        byte[] old = "unchanged old bytes".getBytes(StandardCharsets.UTF_8);
        byte[] intended = "new intended bytes".getBytes(StandardCharsets.UTF_8);
        String document = "pending-reliability-" + UUID.randomUUID() + "/unchanged.txt";
        File backing = BulkFixtureProvider.fixtureFile(target, document);
        require(backing.getParentFile().isDirectory() || backing.getParentFile().mkdirs(), "provider fixture directory");
        require(!backing.exists(), "new old-content fixture"); fixtures.add(backing); write(backing, old);
        Uri uri = DocumentsContract.buildDocumentUri(target.getPackageName() + ".debugfixtures", document);
        String id = store.prepare(uri.toString(), "qa:" + document, sha(old), sha(intended), intended.length, true, null);
        ownedIds.add(id);
        PendingWriteStore.Record record = ownRecord(store, id);
        require(new PendingWriteRecovery(target).recover(record) == PendingWriteReconciler.Decision.NOT_WRITTEN,
                "actual old fingerprint proves not-written");
        require(!contains(new PendingWriteStore(target).unfinished(), id), "known old content safely acknowledged");
        require(backing.isFile(), "acknowledgement does not remove source");
    }

    private void pickerResult() throws Exception {
        ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
        MainActivity screen;
        try {
            ReaderDeviceTestSupport.foreground(this);
            screen = (MainActivity) monitor.waitForActivityWithTimeout(5000);
            require(screen != null, "QA launcher activity not observed");
        } finally { removeMonitor(monitor); }
        try {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if ("openleaf-pending-write-recovery".equals(thread.getName())) {
                    thread.join(8000);
                    require(!thread.isAlive(), "startup recovery finishes before creating the picker fixture");
                }
            }
            String document = "pending-picker-" + UUID.randomUUID() + "/fixture.txt";
            File backing = BulkFixtureProvider.fixtureFile(target, document);
            require(backing.getParentFile().isDirectory() || backing.getParentFile().mkdirs(), "fixture directory");
            require(!backing.exists() && backing.mkdir(), "initially unreadable fixture");
            fixtures.add(backing);
            String authority = target.getPackageName() + ".debugfixtures";
            Uri expected = DocumentsContract.buildDocumentUri(authority, document);
            Uri different = DocumentsContract.buildDocumentUri(authority, document + "-different");
            byte[] contents = document.getBytes(StandardCharsets.UTF_8);
            String id = store.prepare(expected.toString(), "qa:" + document, null, sha(contents), contents.length, false, null);
            ownedIds.add(id);
            require(new PendingWriteRecovery(target).recover(ownRecord(store, id)) == PendingWriteReconciler.Decision.UNREADABLE,
                    "record initially cannot resolve");
            require(backing.delete(), "switch own fixture to readable file");
            write(backing, contents);
            var field = MainActivity.class.getDeclaredField("recoveryTarget");
            field.setAccessible(true);
            var request = MainActivity.class.getDeclaredField("REQUEST_RECOVERY_FILE");
            request.setAccessible(true);
            int code = request.getInt(null);
            for (Uri selected : new Uri[]{different, expected}) {
                java.util.concurrent.FutureTask<Void> callback = new java.util.concurrent.FutureTask<>(() -> {
                    field.set(screen, expected.toString());
                    screen.onActivityResult(code, Activity.RESULT_OK, new android.content.Intent().setData(selected));
                    require(field.get(screen) == null, "picker target is consumed");
                    return null;
                });
                runOnMainSync(callback);
                callback.get();
                if (different.equals(selected)) require(contains(store.unfinished(), id), "wrong selection must preserve the record");
            }
            long deadline = android.os.SystemClock.elapsedRealtime() + 8000;
            while (contains(store.unfinished(), id) && android.os.SystemClock.elapsedRealtime() < deadline)
                android.os.SystemClock.sleep(25);
            require(!contains(store.unfinished(), id), "right selection resolves the same pending record");
            require(ContentContracts.toHex(sha(contents)).equals(observe(expected)),
                    "recovery leaves source bytes intact");
        } finally {
            runOnMainSync(screen::finish);
        }
    }

    private void systemPicker() throws Exception {
        boolean tree = "tree".equals(argumentsForPicker);
        MainActivity screen;
        if (tree) {
            ReaderDeviceTestSupport.foreground(this);
            screen = (MainActivity) ReaderDeviceTestSupport.start(this, new android.content.Intent(target, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        } else {
            ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
            try {
                ReaderDeviceTestSupport.foreground(this);
                screen = (MainActivity) monitor.waitForActivityWithTimeout(5000);
                require(screen != null, "QA launcher activity not observed");
            } finally { removeMonitor(monitor); }
        }
        String token = pickerToken;
        require(token != null && token.matches("[0-9a-f]{32}"), "host-generated fixture token required");
        String name = "openleaf-recovery-" + token + ".txt";
        String authority = "com.android.externalstorage.documents";
        String folderName = "openleaf-recovery-" + token;
        String folderId = "primary:Documents/" + folderName;
        Uri grant = tree ? DocumentsContract.buildTreeDocumentUri(authority, folderId)
                : DocumentsContract.buildDocumentUri(authority, "primary:Documents/" + name);
        Uri expected = tree ? DocumentsContract.buildDocumentUriUsingTree(grant, folderId + "/" + name) : grant;
        int readFlag = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
        boolean handoff = false;
        try {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if ("openleaf-pending-write-recovery".equals(thread.getName())) {
                    thread.join(8000);
                    require(!thread.isAlive(), "startup recovery must settle");
                }
            }
            byte[] bytes = token.getBytes(StandardCharsets.US_ASCII);
            require(observe(expected) == null && !persistedRead(grant), "external source must be unreadable without a grant");
            String id = store.prepare(expected.toString(), "qa:" + token, null, sha(bytes), bytes.length, false, null);
            ownedIds.add(id);
            require(new PendingWriteRecovery(target).recover(ownRecord(store, id)) == PendingWriteReconciler.Decision.UNREADABLE,
                    "pending write stays unreadable before real chooser");
            var field = MainActivity.class.getDeclaredField("recoveryTarget");
            field.setAccessible(true);
            var request = MainActivity.class.getDeclaredField("REQUEST_RECOVERY_FILE");
            request.setAccessible(true);
            int code = request.getInt(null);
            var launch = new java.util.concurrent.FutureTask<Void>(() -> {
                field.set(screen, expected.toString());
                var picker = new android.content.Intent(tree ? android.content.Intent.ACTION_OPEN_DOCUMENT_TREE
                        : android.content.Intent.ACTION_OPEN_DOCUMENT);
                if (!tree) picker.addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("text/plain");
                screen.startActivityForResult(picker.setPackage("com.google.android.documentsui")
                        .addFlags(readFlag | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(authority,
                                tree ? folderId : "primary:Documents")), code);
                return null;
            });
            runOnMainSync(launch);
            launch.get();
            var automation = getUiAutomation();
            if (tree) {
                var info = automation.getServiceInfo();
                info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
                automation.setServiceInfo(info);
            }
            long deadline = android.os.SystemClock.elapsedRealtime() + 15000;
            boolean clicked = false;
            boolean treePicked = false;
            String visible = "";
            while (!clicked && android.os.SystemClock.elapsedRealtime() < deadline) {
                var root = automation.getRootInActiveWindow();
                if (root != null && root.getPackageName() != null) visible = root.getPackageName().toString();
                if (root != null && "com.google.android.documentsui".equals(visible)) {
                    if (tree) {
                        boolean ownedFolder = !root.findAccessibilityNodeInfosByText(folderName).isEmpty();
                        boolean childVisible = !root.findAccessibilityNodeInfosByText(name).isEmpty();
                        if (!treePicked && ownedFolder && childVisible)
                            treePicked = clickPickerControl(root, "android:id/button1");
                        else if (treePicked && ownedFolder && !childVisible)
                            clicked = clickPickerControl(root, "android:id/button1");
                    } else for (var node : root.findAccessibilityNodeInfosByText(name)) {
                        if (!name.contentEquals(node.getText() == null ? "" : node.getText())) continue;
                        for (var clickable = node; clickable != null; clickable = clickable.getParent()) {
                            if (clickable.isClickable() && clickable.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
                                clicked = true;
                                break;
                            }
                        }
                        if (clicked) break;
                    }
                }
                if (!clicked) android.os.SystemClock.sleep(100);
            }
            require(clicked, "system picker did not expose owned fixture; active picker=" + visible);
            deadline = android.os.SystemClock.elapsedRealtime() + 10000;
            while (contains(store.unfinished(), id) && android.os.SystemClock.elapsedRealtime() < deadline)
                android.os.SystemClock.sleep(50);
            require(persistedRead(grant), "Android returned and persisted the read grant for the actual external document");
            require(!contains(store.unfinished(), id), "real picker result resolves the original pending row");
            require(ContentContracts.toHex(sha(bytes)).equals(observe(expected)), "source bytes remain intact");
            if (keepGrant) {
                log("PICKER_PROCESS_PID=" + android.os.Process.myPid());
                handoff = true;
            }
        } finally {
            if (!handoff && persistedRead(grant)) target.getContentResolver().releasePersistableUriPermission(grant, readFlag);
            runOnMainSync(() -> {
                screen.finish();
            });
        }
    }

    private boolean clickPickerControl(android.view.accessibility.AccessibilityNodeInfo root, String id) {
        for (var node : root.findAccessibilityNodeInfosByViewId(id))
            if (node.isVisibleToUser() && node.isEnabled() && node.isClickable()
                    && node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) return true;
        return false;
    }

    private void verifyPersistedRead() throws Exception {
        require(pickerToken != null && pickerToken.matches("[0-9a-f]{32}"), "owned fixture token required");
        String authority = "com.android.externalstorage.documents";
        String folder = "primary:Documents/openleaf-recovery-" + pickerToken;
        String name = "openleaf-recovery-" + pickerToken + ".txt";
        boolean tree = "tree".equals(argumentsForPicker);
        Uri grant = tree ? DocumentsContract.buildTreeDocumentUri(authority, folder)
                : DocumentsContract.buildDocumentUri(authority, "primary:Documents/" + name);
        Uri uri = tree ? DocumentsContract.buildDocumentUriUsingTree(grant, folder + "/" + name) : grant;
        try {
            require(previousPid != null && previousPid.matches("[0-9]+")
                    && Integer.parseInt(previousPid) != android.os.Process.myPid(), "must run in a new process");
            require(persistedRead(grant), "persisted read still registered after force stop");
            require(ContentContracts.toHex(sha(pickerToken.getBytes(StandardCharsets.US_ASCII))).equals(observe(uri)),
                    "reopened the original bytes without launching picker");
        } finally {
            if (persistedRead(grant)) target.getContentResolver().releasePersistableUriPermission(grant,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        require(!persistedRead(grant), "released only the test grant");
        if (tree) require(observe(uri) == null, "child access ends after releasing the test tree grant");
    }

    private boolean persistedRead(Uri uri) {
        for (var grant : target.getContentResolver().getPersistedUriPermissions())
            if (grant.isReadPermission() && uri.equals(grant.getUri())) return true;
        return false;
    }

    private String observe(Uri uri) throws Exception {
        try (InputStream input = target.getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[4096]; int n;
            while ((n = input.read(buffer)) != -1) digest.update(buffer, 0, n);
            return ContentContracts.toHex(digest.digest());
        } catch (java.io.IOException | SecurityException unreadable) { return null; }
    }
    private static PendingWriteStore.Record ownRecord(PendingWriteStore source, String id) {
        for (PendingWriteStore.Record record : source.unfinished()) if (id.equals(record.id)) return record;
        throw new AssertionError("owned pending write missing from resumable ledger: " + id);
    }
    private static boolean contains(List<PendingWriteStore.Record> records, String id) {
        for (PendingWriteStore.Record record : records) if (id.equals(record.id)) return true; return false;
    }
    private static byte[] sha(byte[] bytes) throws Exception { return MessageDigest.getInstance("SHA-256").digest(bytes); }
    private static void write(File file, byte[] bytes) throws Exception { try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes); } }
    private void check(String name, Test test) { try { test.run(); passed++; log("PASS " + name); } catch (Throwable error) { fail(name, error); } }
    private void fail(String name, Throwable error) { failed++; log("FAIL " + name + "\n" + android.util.Log.getStackTraceString(error)); }
    private void log(String text) { report.append(text).append('\n'); Bundle result = new Bundle(); result.putString("stream", text + "\n"); sendStatus(0, result); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private interface Test { void run() throws Exception; }
}
