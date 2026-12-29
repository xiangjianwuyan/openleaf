package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.openleaf.reader.core.AutoImportPolicy;
import org.openleaf.reader.core.VeneraComicsFormat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 回前台时的增量登记：只把新出现的文件登记进书库，不删除、不改用户手拖分组。
 *
 * <p>与 {@link JobRetryRunner} 同款：进程内单例互斥、只持有 applicationContext、后台线程执行、
 * 不把 Activity 带进 worker。与 {@link FolderImportActivity} 的手动导入完全独立——不复用它的
 * static ImportTask，因此不会占用其 UI 状态，也不弹结果对话框。</p>
 *
 * <p>不做真后台监视：SAF 授权目录拿不到可靠真实路径，FileObserver/WorkManager 既耗电又不可靠。
 * 触发点只有 {@code MainActivity.onResume()}，并由 {@link AutoImportPolicy#WINDOW_MS} 节流。</p>
 */
final class AutoImportRunner {
    private static final String TAG = "OpenLeafAutoImport";
    private static final String PREFS = "folder_import";
    private static final String KEY_AUTO = "auto";
    static final String KEY_VENERA = "autoVeneraPackages";
    private static final String KEY_TREE = "lastTree";
    private static final String KEY_MAX_MB = "maxMb";
    private static final String KEY_GROUP = "group";
    private static final String KEY_LAST_RUN = "autoLastRun";

    /** 进程内互斥：同一时刻只允许一次前台扫描，避免两个 onResume 重叠写库。 */
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private AutoImportRunner() { }

    /**
     * 由 MainActivity.onResume() 调用。同步返回，重活全在后台线程。
     * 开关未开、无授权目录、节流窗口内、授权失效、手动导入正在进行——全部静默跳过。
     *
     * @param onImported 确实有新书入库时在主线程回调，用于刷新书库列表
     */
    static void maybeStart(Context context, Runnable onImported) {
        if (context == null || !RUNNING.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        try {
            SharedPreferences prefs = app.getSharedPreferences(PREFS, 0);
            if (!prefs.getBoolean(KEY_AUTO, false)) { release(); return; }
            String raw = prefs.getString(KEY_TREE, "");
            if (raw == null || raw.trim().isEmpty()) { release(); return; }
            Uri tree;
            try { tree = Uri.parse(raw); }
            catch (RuntimeException invalid) { release(); return; }

            long now = System.currentTimeMillis();
            long previousRun = prefs.getLong(KEY_LAST_RUN, 0L);
            if (!AutoImportPolicy.shouldRun(true, previousRun, now)) {
                release(); return;
            }
            if (!hasReadPermission(app, tree)) { release(); return; }
            // 三条导入管线都可能写同一批书与分组，任何一条在跑都让路。
            if (FolderImportActivity.isBusy() || PickerImport.active != null
                    || JobRetryRunner.isAnythingRunning()) { release(); return; }

            long maxBytes = AutoImportPolicy.maxBytes(prefs.getString(KEY_MAX_MB, null));
            long minBytes = parseMinBytes(prefs.getString("minKb", "20"));
            Set<String> enabledFormats = new HashSet<String>();
            if (prefs.getBoolean("fmt_epub", true)) enabledFormats.add("epub");
            if (prefs.getBoolean("fmt_pdf", true)) enabledFormats.add("pdf");
            if (prefs.getBoolean("fmt_txt", true)) enabledFormats.add("txt");
            if (prefs.getBoolean("fmt_mobi", true)) enabledFormats.add("mobi");
            if (prefs.getBoolean(KEY_VENERA, false)) enabledFormats.add(VeneraComicsFormat.BUNDLE);
            boolean group = prefs.getBoolean(KEY_GROUP, true);
            // 先写时间戳再启动线程：进程在扫描中被杀也不会造成下次回前台重复全盘扫描。
            // 若扫描本身没跑成，Refresh 会把它回滚，避免用户放新书后白等一个节流窗口。
            prefs.edit().putLong(KEY_LAST_RUN, now).apply();
            Log.i(TAG, "foreground refresh started: " + raw);
            Executors.defaultThreadFactory().newThread(
                    new Refresh(app, tree, minBytes, maxBytes, enabledFormats, group, previousRun, onImported)).start();
        } catch (RuntimeException failure) {
            release();
            Log.w(TAG, "failed to start foreground refresh", failure);
        }
    }

    private static void release() { RUNNING.set(false); }

    private static boolean hasReadPermission(Context app, Uri tree) {
        for (android.content.UriPermission permission : app.getContentResolver().getPersistedUriPermissions()) {
            if (tree.equals(permission.getUri()) && permission.isReadPermission()) return true;
        }
        return false;
    }

    /** 与 ImportTask.refreshExistingUris 同一判据：source_uri 命中即视为已入库。 */
    private static Set<String> loadExistingUris(Context app) {
        Set<String> uris = new HashSet<String>();
        try {
            android.database.sqlite.SQLiteDatabase db = LibraryDatabase.get(app).getReadableDatabase();
            for (String table : new String[]{"book_references", "book_sources"}) {
                android.database.Cursor cursor = db.query(table, new String[]{"source_uri"},
                        null, null, null, null, null);
                try {
                    while (cursor.moveToNext()) {
                        String value = cursor.getString(0);
                        if (value != null && !value.isEmpty()) uris.add(value);
                    }
                } finally { cursor.close(); }
            }
        } catch (RuntimeException databaseUnavailable) {
            // 查不到已入库清单时必须放弃本轮，而不是当作"全是新书"批量重复入库。
            Log.w(TAG, "cannot read imported URIs; skipping this refresh", databaseUnavailable);
            return null;
        }
        return uris;
    }

    private static Map<String, Long> hardLimits() {
        Map<String, Long> limits = new HashMap<String, Long>();
        for (String format : AutoImportPolicy.ALLOWED_FORMATS)
            limits.put(format, BookStore.importLimit(format));
        return limits;
    }

    private static long parseMinBytes(String rawKb) {
        if (rawKb == null || rawKb.trim().isEmpty()) return 0L;
        try {
            long kb = Math.max(0L, Math.min(1024L * 1024L, Long.parseLong(rawKb.trim())));
            return kb * 1024L;
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static final class Refresh implements Runnable {
        private final Context app;
        private final Uri tree;
        private final long minBytes;
        private final long maxBytes;
        private final Set<String> enabledFormats;
        private final boolean group;
        private final long previousRun;
        private final Runnable onImported;
        private boolean scanCompleted;

        Refresh(Context app, Uri tree, long minBytes, long maxBytes, Set<String> enabledFormats,
                boolean group, long previousRun, Runnable onImported) {
            this.app = app; this.tree = tree; this.minBytes = minBytes; this.maxBytes = maxBytes;
            this.enabledFormats = enabledFormats;
            this.group = group; this.previousRun = previousRun; this.onImported = onImported;
        }

        @Override public void run() {
            int added = 0, duplicates = 0, failed = 0;
            try {
                Set<String> existing = loadExistingUris(app);
                if (existing == null) return;

                // 合集不能绑定为任何一本书的可删除来源。独立记住当前树中已处理的包，
                // 仅在自动扫描时跳过相同 URI 和长度，手工选择始终允许重新校验。
                SharedPreferences history = app.getSharedPreferences("auto_venera_imports", Context.MODE_PRIVATE);
                Set<String> prior = history.getStringSet(tree.toString(), java.util.Collections.emptySet());
                Set<String> completed = new HashSet<>();
                final List<AutoImportPolicy.Candidate> found = new ArrayList<AutoImportPolicy.Candidate>();
                DirectoryScanner.Result result = DirectoryScanner.scan(app.getContentResolver(), tree, null,
                        new DirectoryScanner.Listener() {
                            @Override public void onCandidate(DirectoryScanner.Candidate candidate) {
                                if (!enabledFormats.contains(candidate.format)) return;
                                if (minBytes > 0L && candidate.size >= 0L && candidate.size < minBytes) return;
                                if (VeneraComicsFormat.BUNDLE.equals(candidate.format)) {
                                    String key = candidate.uri + "#" + candidate.size;
                                    if (prior.contains(key)) {
                                        completed.add(key);
                                        return;
                                    }
                                }
                                found.add(new AutoImportPolicy.Candidate(candidate.uri.toString(), candidate.name,
                                        candidate.relativePath, candidate.format, candidate.size));
                            }
                            @Override public void onProgress(int visited, int matches) { }
                        });
                for (String error : result.errors) Log.w(TAG, "scan: " + error);
                scanCompleted = true;

                List<AutoImportPolicy.Candidate> picked = AutoImportPolicy.selectNew(
                        found, existing, maxBytes, hardLimits());
                if (picked.isEmpty()) {
                    if (!result.partial && !completed.equals(prior)) history.edit().putStringSet(tree.toString(), completed).apply();
                    return;
                }

                BookStore store = new BookStore(app);
                CancellationSignal signal = new CancellationSignal();
                store.prepareImport(signal);
                String storedName = store.importRootName(tree);
                String archiveName = storedName != null ? storedName : result.rootName;
                Map<String, String> folderIds = new HashMap<String, String>();
                for (AutoImportPolicy.Candidate candidate : picked) {
                    try {
                        int slash = candidate.relativePath.lastIndexOf('/');
                        String relativeDirectory = group && slash >= 0
                                ? candidate.relativePath.substring(0, slash) : "";
                        String folderId = folderIds.get(relativeDirectory);
                        if (folderId == null) {
                            folderId = store.ensureImportFolder(tree, archiveName, relativeDirectory);
                            folderIds.put(relativeDirectory, folderId);
                        }
                        BookStore.ImportBatch batch = store.importSelection(Uri.parse(candidate.assetId), tree,
                                signal, folderId, null, candidate.name, candidate.format);
                        added += batch.added;
                        duplicates += batch.duplicates;
                        failed += batch.failures.size();
                        if (VeneraComicsFormat.BUNDLE.equals(candidate.format) && !batch.stopped
                                && batch.failures.isEmpty()) {
                            completed.add(candidate.assetId + "#" + candidate.size);
                        }
                    } catch (Exception itemFailure) {
                        failed++;
                        Log.w(TAG, "import failed: " + candidate.relativePath, itemFailure);
                    }
                }
                if (result.partial) completed.addAll(prior);
                if (!completed.equals(prior)) history.edit().putStringSet(tree.toString(), completed).apply();
            } catch (Exception failure) {
                Log.w(TAG, "foreground refresh failed", failure);
            } finally {
                if (!scanCompleted) {
                    app.getSharedPreferences(PREFS, 0).edit().putLong(KEY_LAST_RUN, previousRun).apply();
                    Log.i(TAG, "foreground refresh incomplete; throttle timestamp rolled back");
                }
                RUNNING.set(false);
                Log.i(TAG, "foreground refresh done: added=" + added + " duplicate=" + duplicates
                        + " failed=" + failed);
                if (added > 0 && onImported != null)
                    new Handler(Looper.getMainLooper()).post(onImported);
            }
        }
    }
}
