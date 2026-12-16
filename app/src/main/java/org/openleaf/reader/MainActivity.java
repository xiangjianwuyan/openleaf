package org.openleaf.reader;

import org.openleaf.reader.application.ServiceRegistry;
import org.openleaf.reader.core.Direction;
import org.openleaf.reader.core.DropBatch;
import org.openleaf.reader.core.ImportUseCase;
import org.openleaf.reader.core.NavDestination;
import org.openleaf.reader.core.NavRouter;
import org.openleaf.reader.core.ReaderBehavior;
import org.openleaf.reader.core.ResolvedContinueReading;
import org.openleaf.reader.core.UiTokens;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.DragEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Collections;
import java.text.Collator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int ITEMS_PER_PAGE = 40;
    private static final int REQUEST_ORGANIZE = 51;
    private static final int REQUEST_CURRENT_FOLDER_ACTION = 53;
    private static final int REQUEST_LOCAL_IMPORT = 52;
    // A UI-only state; it is never passed to BookStore.shelf().
    private static final String ALL_BOOKS = "@main-all-books";
    private static final String ROOT_LABEL = "来源文件夹";
    /** 标签视图回流：点标签时携带 normalizeTag 后的 tag_key，书库翻译成 #tag 查询。 */
    public static final String EXTRA_TAG = "openleaf.extra.tag";
    /** I3：旧深链/自动化钩子的兼容入口键；路由由 NavRouter 纯函数给出可解释跳转。 */
    public static final String EXTRA_LEGACY_TAB = NavRouter.LEGACY_TAB;
    public static final String EXTRA_LEGACY_ENTRY = NavRouter.LEGACY_ENTRY;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    // 封面占位色板是装饰色，刻意不随主题变化（书架固定使用 Ui 全局色），不是散落的语义令牌。
    private final int[] covers = {0xFF315D4F, 0xFF8B6249, 0xFF59687A, 0xFF8C7752};
    private final ArrayList<String> ancestorIds = new ArrayList<>();
    private final ArrayList<String> ancestorLabels = new ArrayList<>();
    private BookStore store;
    private LinearLayout page, root, navigation;
    private boolean gridMode=true;
    private boolean shelfDropRunning;
    private static final class ShelfDrag {
        final BookStore.Book book;
        ShelfDrag(BookStore.Book book) { this.book = book; }
    }

    /** 阶段 4 精修：封面墙（隐藏网格书卡下方文字，只留封面），借鉴 baca. Hide Book Titles 形态。 */
    private boolean hideBookTitles=false;
    private boolean wide(){return getResources().getConfiguration().screenWidthDp>=720;}
    private EditText searchInput;
    /** v3 续读主卡插槽：位于搜索之后、浏览范围之前；由 renderShelf 的 worker 异步填充。 */
    private LinearLayout resumeSlot;
    /** v4-A：紧凑元信息行左侧计数，由 populateShelf 更新。 */
    private TextView countLabel;
    /** 标题栏导入按钮：有可靠续读时降次操作，空库时升唯一主操作。 */
    // 搜索防抖：快速输入时合并为一次书库渲染，避免每次按键都 removeAllViews + 入队
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private LinearLayout shelfList;
    private final Runnable delayedSearch = () -> renderShelf(shelfList, true);
    private ScrollView libraryScroll;
    private String shelfScope;
    private int shelfScrollY;
    private boolean shelfPopulated;
    private int tab, bookPage;
    /** I3：旧入口兼容跳转的一次性说明，由 show() 消费后清空，不静默丢失。 */
    private static final String EXTRA_OLD_TAB = "tab";
    private String query = "";
    private String folderId;
    private String folderLabel = ROOT_LABEL;
    private volatile long libraryRequest;
    // LIB-1：当前页已发起的封面解码次数（含 LRU 命中），每页上限 4。
    private int folderCoverDecodesThisPage;
    private int coverDecodesThisPage;
    // 容错搜索索引缓存：仅在书库内容签名变化时重建，避免每次查询重新 index()
    private org.openleaf.reader.core.FuzzySearch.Index fuzzyIndex;
    private String fuzzyIndexSignature;
    private boolean organizing;
    private int sortOrder;
    private boolean favoritesOnly;
    /** v4 §6.1：格式筛选（0=全部、1=EPUB、2=PDF、3=TXT/MD、4=漫画）；与范围、排序三者分离。 */
    private int formatFilter;
    /** 阅读状态筛选（0=全部、1=正在读、2=未开始、3=已读完）。 */
    private int statusFilter;
    private String selectedShelfTag = "";
    private final LinkedHashSet<String> selectedBookIds = new LinkedHashSet<>();
    private final ArrayList<BookStore.Book> visibleBooks = new ArrayList<>();
    private final Map<String, CheckBox> visibleChecks = new HashMap<>();
    private Map<String,BookMetadataStore.Card> cardMetadata=Collections.emptyMap();
    private TextView selectionCount;
    private Button addArchiveButton, moveArchiveButton, unfileButton;
    /** 拖拽落点提示只弹一次；拖拽导入期间禁止重复投递。 */
    private boolean dragHintShown, dropImportRunning;
    private AlertDialog shelfBookMenuDialog, shelfGroupDialog;
    /** 拖拽结果 Dialog 旋转恢复：generation 双检 + Bundle 落盘，避免旧 Activity 回调 BadTokenException。 */
    private volatile long dropGeneration;
    private static final String KEY_DROP_RESULT = "openleaf.dropResult";
    private Bundle pendingDropResult;
    private static Bundle retainedDropResult; // worker 完成时旧 Activity 已销毁的进程内兜底
    private OpenWithRequest openWith;
    private boolean startupReopenPending;
    /** 外部「用青简打开」：只导入一次；旋转恢复靠 Bundle 记住，避免重复入库。 */
    private boolean openWithHandled;


    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof OpenWithRequest) openWith = (OpenWithRequest) retained;
        store = new BookStore(this);
        recoveryTarget = state == null ? null : state.getString("recoveryTarget");
        recoverPendingWrites();
        gridMode=getSharedPreferences("shelf",0).getBoolean("grid",true);
        hideBookTitles=getSharedPreferences("shelf",0).getBoolean("hideBookTitles",false);
        if(state==null){folderId=ALL_BOOKS;folderLabel="全部书籍";}
        sortOrder = Math.max(0, Math.min(2, getSharedPreferences("shelf",0).getInt("sort",2)));
        favoritesOnly = getSharedPreferences("shelf",0).getBoolean("favoritesOnly",false);
        // 标签回流：必须在 favoritesOnly 的 prefs 恢复之后调用，否则 applyTagQuery 设的
        // favoritesOnly=false 会被 prefs 值覆盖（冷启动上次停在「★ 珍藏」时叠加珍藏过滤）。
        // state!=null 走 Bundle 恢复路径，不重放 EXTRA_TAG。
        Intent launch = getIntent();
        NavRouter.Route launchRoute = state == null ? legacyRoute(launch) : null;
        // A restored Activity already has its selected tab; do not reopen a legacy child.
        if (launchRoute != null) tab = launchRoute.destination.id();
        else if (state == null) applyTagQuery(launch);
        if (state != null) {
            tab = state.getInt("tab", 0);
            openWithHandled = state.getBoolean("openWithHandled", false);
            query = state.getString("query", "");
            bookPage = state.getInt("bookPage", 0);
            folderId = state.getString("folderId");
            folderLabel = state.getString("folderLabel", ROOT_LABEL);
            organizing = state.getBoolean("organizing", false);
            favoritesOnly = state.getBoolean("favoritesOnly", favoritesOnly);
            shelfScrollY = Math.max(0, state.getInt("shelfScrollY", 0));
            selectedShelfTag = state.getString("selectedShelfTag", "");
            formatFilter = Math.max(0, Math.min(5, state.getInt("shelfFormat", 0)));
            statusFilter = Math.max(0, Math.min(3, state.getInt("shelfStatus", 0)));
            shelfScope = state.getString("shelfScope", libraryScope());
            ArrayList<String> selectedBooks = state.getStringArrayList("selectedBookIds");
            if (selectedBooks != null) selectedBookIds.addAll(selectedBooks);
            ArrayList<String> ids = state.getStringArrayList("ancestorIds");
            ArrayList<String> labels = state.getStringArrayList("ancestorLabels");
            if (ids != null && labels != null && ids.size() == labels.size()) {
                ancestorIds.addAll(ids);
                ancestorLabels.addAll(labels);
            }
        }
        shell();
        finishLegacyRoute(launchRoute);
        // 拖拽结果旋转恢复：Bundle 落盘优先，进程内兜底次之；展示后清标志避免重复弹
        Bundle restoredDrop = state == null ? null : state.getBundle(KEY_DROP_RESULT);
        if (restoredDrop == null) restoredDrop = retainedDropResult;
        if (restoredDrop != null) {
            retainedDropResult = null;
            pendingDropResult = restoredDrop;
            presentDropResult();
            pendingDropResult = null;
        }
        SharedPreferences reading = getSharedPreferences("reader", MODE_PRIVATE);
        boolean reopen = state == null && restoredDrop == null && launchRoute == null && launch != null
                && Intent.ACTION_MAIN.equals(launch.getAction()) && launch.hasCategory(Intent.CATEGORY_LAUNCHER)
                && !launch.hasExtra(EXTRA_TAG) && launch.getData() == null
                && ReaderBehavior.enabled(ReaderBehavior.Option.REOPEN_LAST, reading::getBoolean);
        startupReopenPending = reopen;
        worker.execute(() -> {
            try {
                store.sample();
                BookStore.Book resumeBook = reopen ? resolveStartupBook(reading) : null;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    boolean canReopen = startupReopenPending && getIntent() == launch;
                    startupReopenPending = false;
                    show();
                    if (canReopen && resumeBook != null) open(resumeBook);
                });
                promptResumableJobsIfNeeded();
            } catch (Exception e) {
                error("书库初始化失败", e);
            }
        });
        maybeImportOpenWith(launch, state == null);
    }

    // 只在主线程交接导入结果。旋转时沿用同一次请求，不让其他任务或书库初始化消费它。
    private static final class OpenWithRequest {
        MainActivity owner;
        BookStore.ImportResult result;
        Exception failure;

        void complete(BookStore.ImportResult result, Exception failure) {
            this.result = result;
            this.failure = failure;
            if (owner != null) owner.deliverOpenWith();
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return openWith; }

    private void deliverOpenWith() {
        OpenWithRequest request = openWith;
        if (request == null || isFinishing() || isDestroyed()) return;
        request.owner = this;
        if (request.result == null && request.failure == null) return;
        openWith = null;
        request.owner = null;
        if (request.failure != null) {
            error("无法导入此文件", request.failure);
            return;
        }
        show();
        Toast.makeText(this, request.result.duplicate ? "已在书库，直接打开" : "已加入书库", Toast.LENGTH_SHORT).show();
        open(request.result.book);
    }

    /**
     * Open With / share entry: import the shared file into the library as a durable local copy,
     * then open it. Guarded by openWithHandled so a rotation cannot import twice.
     */
    private void maybeImportOpenWith(Intent intent, boolean freshStart) {
        if (intent == null || !freshStart || openWithHandled) return;
        Uri shared = null;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) shared = intent.getData();
        else if (Intent.ACTION_SEND.equals(action)) {
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) shared = (Uri) stream;
            else if (stream != null) {
                Toast.makeText(this, "一次只能从外部打开一本书，请在应用内批量导入", Toast.LENGTH_SHORT).show();
                openWithHandled = true;
                return;
            }
        }
        if (shared == null || !"content".equals(shared.getScheme())) {
            if (shared != null) Log.w("OpenLeafOpenWith", "unsupported scheme: " + shared.getScheme());
            return;
        }
        openWithHandled = true;
        OpenWithRequest request = new OpenWithRequest();
        openWith = request;
        // lambda 只能捕获 final / effectively final 局部变量；shared 在分支中被多次赋值，
        // 因此在跨线程前冻结成不可变快照，语义与改动前逐字一致。
        final Uri sharedForImport = shared;
        worker.execute(() -> {
            try {
                BookStore.ImportResult result = store.importOpenWithUri(sharedForImport, null);
                runOnUiThread(() -> request.complete(result, null));
            } catch (Exception e) {
                Log.w("OpenLeafOpenWith", "导入外部文件失败", e);
                runOnUiThread(() -> request.complete(null, e));
            }
        });
    }

    /** Reuse the continue-reading validator; never fall back to a different book automatically. */
    private BookStore.Book resolveStartupBook(SharedPreferences reading) {
        try {
            BookStore.Book latest = null;
            long lastOpened = 0;
            for (BookStore.Book book : store.all()) {
                long opened = reading.getLong("opened_" + book.id, 0);
                if (opened > 0 && (latest == null || opened > lastOpened
                        || (opened == lastOpened && book.id.compareTo(latest.id) < 0))) {
                    latest = book;
                    lastOpened = opened;
                }
            }
            return resolveContinue(reading, latest, true) == null ? null : latest;
        } catch (Exception unreadable) {
            return null;
        }
    }

    @Override public void onUserInteraction() {
        startupReopenPending = false;
        super.onUserInteraction();
    }

    @Override protected void onPause() {
        if (openWith != null) openWith.owner = null;
        startupReopenPending = false;
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);   // 标签回流必须看到最新 intent。
        maybeImportOpenWith(intent, true);
        NavRouter.Route route = legacyRoute(intent);
        if (route != null) {
            startupReopenPending = false;
            selectDestination(route.destination);
            finishLegacyRoute(route);
        } else {
            applyTagQuery(intent);
        }
    }

    private static NavRouter.Route legacyRoute(Intent intent) {
        if (intent == null) return null;
        String entry = intent.getStringExtra(EXTRA_LEGACY_ENTRY);
        Integer legacyTab = null;
        if (intent.hasExtra(EXTRA_LEGACY_TAB)) legacyTab = intent.getIntExtra(EXTRA_LEGACY_TAB, -1);
        else if (intent.hasExtra(EXTRA_OLD_TAB)) legacyTab = intent.getIntExtra(EXTRA_OLD_TAB, -1);
        return NavRouter.fromLegacyIntent(entry, legacyTab);
    }

    private void finishLegacyRoute(NavRouter.Route route) {
        if (route == null) return;
        Toast.makeText(this, route.explanation, Toast.LENGTH_LONG).show();
        // The router supplies a fixed in-app component, never the caller's raw string.
        if (route.targetActivity != null) {
            startActivity(new Intent().setClassName(this, route.targetActivity));
        }
    }

    private void selectDestination(NavDestination destination) {
        tab = destination.id();
        show();
    }

    /** 标签回流：EXTRA_TAG(tag_key) → 书库 #tag 查询；其余过滤状态归零，复用既有 tagsOnly 分支。 */
    private void applyTagQuery(Intent intent) {
        if (intent == null) return;
        String tag = intent.getStringExtra(EXTRA_TAG);
        if (tag == null || tag.isEmpty()) return;
        query = "#" + tag;
        tab = 0;
        folderId = ALL_BOOKS;
        folderLabel = "全部书籍";
        favoritesOnly = false;
        organizing = false;
        bookPage = 0;
        selectedBookIds.clear();
        ancestorIds.clear();
        ancestorLabels.clear();
        if (searchInput != null && !query.equals(searchInput.getText().toString()))
            searchInput.setText(query);   // TextWatcher 会再写回 query，值相同无害
        show();
    }

    /** 冷启动时若有未完成/暂停任务，提示一次（用户可到任务中心恢复）。 */
    /** 容错搜索索引：按书库内容签名缓存，仅书籍/标签变化时重建。 */
    private org.openleaf.reader.core.FuzzySearch.Index fuzzyIndexFor(
            List<BookStore.Book> all, Map<String, List<String>> tags) {
        StringBuilder signature = new StringBuilder();
        for (BookStore.Book book : all) {
            signature.append(book.id).append('|').append(book.title).append('|')
                    .append(String.join(",", tags.getOrDefault(book.id, Collections.emptyList()))).append(';');
        }
        String sig = org.openleaf.reader.core.ContentContracts.hashHex(
                signature.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (fuzzyIndex != null && sig.equals(fuzzyIndexSignature)) return fuzzyIndex;
        List<org.openleaf.reader.core.FuzzySearch.Document> docs = new ArrayList<>();
        for (BookStore.Book book : all) docs.add(new org.openleaf.reader.core.FuzzySearch.Document(
                book.id, book.title, "", String.join(" ", tags.getOrDefault(book.id, Collections.emptyList()))));
        fuzzyIndex = org.openleaf.reader.core.FuzzySearch.index(docs);
        fuzzyIndexSignature = sig;
        return fuzzyIndex;
    }

    private void promptResumableJobsIfNeeded() {
        try {
            final List<String> resumable = new SqliteJobRepository(this).resumableJobs();
            if (resumable.isEmpty()) return;
            // 同一批任务只提示一次，避免每次启动打扰
            String signature = resumable.size() + ":" + resumable.get(0);
            android.content.SharedPreferences prefs = getSharedPreferences("shelf", 0);
            if (signature.equals(prefs.getString("lastResumableHint", ""))) return;
            prefs.edit().putString("lastResumableHint", signature).apply();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                new AlertDialog.Builder(this).setTitle("有未完成的任务")
                        .setMessage("检测到 " + resumable.size() + " 个未完成/暂停的任务。可到任务中心查看并重试。")
                        .setNegativeButton("稍后", null)
                        .setPositiveButton("前往任务中心", (d, w) ->
                                startActivity(new Intent(this, JobsActivity.class))).show();
            });
        } catch (Exception ignored) { /* 提示失败不影响书库加载 */ }
    }

    private AlertDialog importDialog;
    private TextView importStatus;
    private ProgressBar importBar;
    private final Runnable importListener = this::renderPickerImport;

    @Override protected void onStart() {
        super.onStart();
        attachPickerImport();
    }

    @Override protected void onStop() {
        PickerImport task = PickerImport.active;
        if (task != null && task.listener == importListener) task.listener = null;
        closeImportDialog();
        super.onStop();
    }

    private static final int REQUEST_RECOVERY_FILE = 54;
    private String recoveryTarget;

    private void recoverPendingWrites() {
        recoverPendingWrites(null, false);
    }

    private void recoverPendingWrites(String target, boolean showResult) {
        new Thread(() -> {
            PendingWriteStore pending = ServiceRegistry.of(this).pendingWrites();
            PendingWriteRecovery recovery = new PendingWriteRecovery(this);
            int resolved = 0;
            for (PendingWriteStore.Record record : pending.unfinished()) {
                if (target != null && !target.equals(record.targetUri)) continue;
                synchronized (PendingWriteStore.targetLock(record.targetUri)) {
                    try {
                        org.openleaf.reader.core.PendingWriteReconciler.Decision decision = recovery.recover(record);
                        if (decision == org.openleaf.reader.core.PendingWriteReconciler.Decision.COMMIT_VERSION
                                || decision == org.openleaf.reader.core.PendingWriteReconciler.Decision.NOT_WRITTEN) resolved++;
                    } catch (Exception failure) {
                        android.util.Log.w("OpenLeaf", "Pending save recovery could not complete", failure);
                    }
                }
            }
            final int count = resolved;
            if (showResult) runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    Toast.makeText(this, count == 0 ? "尚未完成核对，已保留恢复记录"
                            : "已完成 " + count + " 条保存记录的核对", Toast.LENGTH_LONG).show();
                    showPendingWrites();
                }
            });
        }, "openleaf-pending-write-recovery").start();
    }

    private void showPendingWrites() {
        new Thread(() -> {
            java.util.List<PendingWriteStore.Record> records = ServiceRegistry.of(this).pendingWrites().all();
            records.removeIf(record -> PendingWriteStore.isActive(record.id));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("保存恢复")
                        .setNegativeButton("关闭", null);
                if (records.isEmpty()) {
                    dialog.setMessage("当前没有待核对的保存记录").show();
                    return;
                }
                String[] labels = new String[records.size()];
                for (int i = 0; i < labels.length; i++) {
                    PendingWriteStore.Record record = records.get(i);
                    String name = Uri.parse(record.targetUri).getLastPathSegment();
                    labels[i] = (name == null ? "文件" : name) + " · "
                            + (PendingWriteStore.CONFLICT.equals(record.state) ? "内容冲突"
                            : PendingWriteStore.FAILED.equals(record.state) ? "保存失败" : "待核对");
                }
                dialog.setItems(labels, (d, index) -> {
                    PendingWriteStore.Record record = records.get(index);
                    if (!PendingWriteStore.PREPARED.equals(record.state) && !PendingWriteStore.COMMITTED.equals(record.state)) {
                        new AlertDialog.Builder(this).setTitle(labels[index])
                                .setMessage(record.error == null ? "已保留保存记录。" : record.error)
                                .setPositiveButton("关闭", null).show();
                        return;
                    }
                    recoveryTarget = record.targetUri;
                    boolean tree = android.provider.DocumentsContract.isTreeUri(Uri.parse(recoveryTarget));
                    Intent picker = new Intent(tree ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
                    if (!tree) picker.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    try { startActivityForResult(picker, REQUEST_RECOVERY_FILE); }
                    catch (android.content.ActivityNotFoundException unavailable) {
                        recoveryTarget = null;
                        Toast.makeText(this, "系统文件选择器不可用，已保留恢复记录", Toast.LENGTH_LONG).show();
                    }
                }).show();
            });
        }, "openleaf-pending-write-list").start();
    }

    @Override protected void onResume() {
        super.onResume();
        if (root != null) show();
        deliverOpenWith();
        AutoImportRunner.maybeStart(this, () -> {
            // 用户正在搜索或批量整理时不重建整页，避免丢输入焦点与选中态。
            if (!isFinishing() && !isDestroyed() && query.isEmpty()
                    && selectedBookIds.isEmpty() && !organizing) show();
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("openWithHandled", openWithHandled);
        out.putString("recoveryTarget", recoveryTarget);
        out.putInt("tab", tab);
        out.putString("query", query);
        out.putString("selectedShelfTag", selectedShelfTag);
        out.putInt("shelfFormat", formatFilter);
        out.putInt("shelfStatus", statusFilter);
        out.putString("shelfScope", shelfScope);
        out.putInt("shelfScrollY", shelfPopulated && libraryScroll != null ? libraryScroll.getScrollY() : shelfScrollY);
        out.putInt("bookPage", bookPage);
        out.putString("folderId", folderId);
        out.putString("folderLabel", folderLabel);
        out.putBoolean("organizing", organizing);
        out.putBoolean("favoritesOnly", favoritesOnly);
        out.putStringArrayList("selectedBookIds", new ArrayList<>(selectedBookIds));
        out.putStringArrayList("ancestorIds", new ArrayList<>(ancestorIds));
        out.putStringArrayList("ancestorLabels", new ArrayList<>(ancestorLabels));
        if (pendingDropResult != null) out.putBundle(KEY_DROP_RESULT, pendingDropResult);
    }

    @Override public void onBackPressed() {
        if (tab == NavDestination.EXTENSIONS.id()) {
            selectDestination(NavDestination.MINE);
            return;
        }
        if(tab==0 && organizing){organizing=false;selectedBookIds.clear();show();return;}
        if (tab == 0 && favoritesOnly) { allBooks();return; }
        if (tab == 0 && !query.isEmpty()) {
            // Let the watcher observe the old query before clearing the field.
            if (searchInput != null && searchInput.length() > 0) searchInput.setText("");
            else {
                query = "";
                bookPage = 0;
                show();
            }
            return;
        }
        if (tab == 0 && folderId != null) {
            parentFolder();
            return;
        }
        super.onBackPressed();
    }

    private void shell() {
        root=Ui.column(this); Ui.mount(this,root,UiTokens.color(UiTokens.Role.BACKGROUND));
        root.setOnDragListener(this::onDrag); // 拖拽批量导入落点（第二入口，不改 SAF 多选链路）
        LinearLayout workspace=Ui.row(this);workspace.setGravity(Gravity.TOP);
        root.addView(workspace,new LinearLayout.LayoutParams(-1,0,1));
        navigation=wide()?Ui.column(this):Ui.row(this);
        if(wide()){
            Ui.pad(navigation, shortSidebar() ? 8 : 16);
            ScrollView sidebar = new ScrollView(this);
            sidebar.setFillViewport(true);
            sidebar.addView(navigation, new ScrollView.LayoutParams(-1, -2));
            workspace.addView(sidebar, new LinearLayout.LayoutParams(Ui.dp(this,208), -1));
        }
        page=Ui.column(this);workspace.addView(page,new LinearLayout.LayoutParams(0,-1,1));
        if(!wide()){
            navigation.setBackground(Ui.borderedCard(this,
                    Ui.color(this, UiTokens.Role.SURFACE),
                    Ui.color(this, UiTokens.Role.DIVIDER), 28));
            navigation.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            navigation.setElevation(Ui.dp(this, 4));
            navigation.setClipToOutline(true);
            LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(-1, -2);
            navLp.setMargins(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 10));
            root.addView(navigation, navLp);
        }
        show();
    }
    private boolean shortSidebar() {
        return wide() && getResources().getConfiguration().screenHeightDp < 460;
    }

    private void navigation() {
        navigation.removeAllViews();
        if (wide()) {
            navigation.setBackgroundColor(Ui.color(this, UiTokens.Role.SURFACE));
            boolean shortRail = shortSidebar();
            TextView brand = Ui.text(this, "青简", shortRail ? 20 : 26, Ui.color(this, UiTokens.Role.PRIMARY));
            brand.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
            Ui.pad(brand, shortRail ? 4 : 8);
            navigation.addView(brand);
            TextView caption = Ui.text(this, "OpenLeaf · 本地书库", 12, Ui.color(this, UiTokens.Role.SECONDARY));
            Ui.pad(caption, 8);
            if (shortRail) caption.setVisibility(View.GONE);
            navigation.addView(caption);
            Ui.gap(navigation, shortRail ? 4 : 24);
        }
        final boolean sidebar = wide();
        // 四个固定目的地共用显示顺序、选中态和无障碍语义。
        NavDestination current = NavRouter.primarySelection(NavRouter.destination(tab));
        for (NavDestination dest : NavRouter.primaryDestinations()) {
            boolean selected = current == dest;
            int fg = Ui.color(this, selected ? (sidebar ? UiTokens.Role.ACCENT : UiTokens.Role.ON_ACCENT) : UiTokens.Role.SECONDARY);
            LinearLayout item = sidebar ? Ui.row(this) : Ui.column(this);
            item.setGravity(sidebar ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
            item.setPadding(Ui.dp(this, sidebar ? 10 : 4), 0, Ui.dp(this, sidebar ? 10 : 4), 0);
            item.setMinimumHeight(Ui.dp(this, sidebar ? 52 : 56));
            TextView glyph = Ui.text(this, dest.glyph(), sidebar ? 18 : 20, fg);
            glyph.setGravity(Gravity.CENTER);
            glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (sidebar) {
                glyph.setMinWidth(Ui.dp(this, 30));
                item.addView(glyph);
            } else {
                if (selected) item.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.ACCENT), 16, this));
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(-2, -2);
                iconParams.bottomMargin = Ui.dp(this, 2);
                glyph.setMinWidth(Ui.dp(this, 56));
                glyph.setMinHeight(Ui.dp(this, 28));
                item.addView(glyph, iconParams);
            }
            TextView label = Ui.text(this, dest.label(), sidebar ? 14 : 12, fg);
            if (!sidebar) label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setSingleLine();
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (selected) {
                label.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                if (sidebar) item.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.ACCENT_SOFT), 14, this));
            }
            item.addView(label);
            item.setForeground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf((fg & 0x00FFFFFF) | 0x24000000),
                    null, Ui.shape(android.graphics.Color.WHITE, sidebar ? 14 : 16, this)));
            item.setSelected(selected);
            item.setFocusable(true);
            item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo node) {
                    super.onInitializeAccessibilityNodeInfo(host, node);
                    node.setClassName(android.widget.Button.class.getName());
                }
            });
            item.setContentDescription(dest.desc());
            item.setOnClickListener(v -> selectDestination(dest));
            LinearLayout.LayoutParams lp = sidebar
                    ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1);
            if (sidebar) lp.bottomMargin = Ui.dp(this, 4);
            navigation.addView(item, lp);
        }
        if (wide()) {
            Ui.gap(navigation, 24);
            TextView favoriteLabel = Ui.text(this, "我的收藏", 11, Ui.color(this, UiTokens.Role.SECONDARY));
            Ui.pad(favoriteLabel, 8);
            navigation.addView(favoriteLabel);
            navigation.addView(Ui.button(this, "全部书籍", () -> { tab = NavDestination.SHELF.id(); favoritesOnly = false; allBooks(); }, "显示全部书籍"));
            Ui.gap(navigation, 6);
            navigation.addView(Ui.button(this, "★ 珍藏", this::showFavorites, "查看珍藏书籍"));
            Ui.gap(navigation, 6);
            navigation.addView(Ui.button(this, "文件夹", () -> { tab = NavDestination.SHELF.id(); favoritesOnly = false; rootFolder(); }, "浏览来源文件夹"));
            Ui.gap(navigation, 6);
            navigation.addView(Ui.button(this, "最近阅读", () -> { sortOrder = 2; tab = NavDestination.SHELF.id(); favoritesOnly = false; allBooks(); }, "按最近阅读排序"));
            Ui.gap(navigation, 6);
            navigation.addView(Ui.button(this, "阅读与记录", () -> { tab = NavDestination.MINE.id(); show(); }, "打开我的阅读与记录"));
            Ui.gap(navigation, 6);
            navigation.addView(Ui.button(this, "听书", () -> startActivity(new Intent(this, TtsActivity.class)), "打开听书"));
            Ui.gap(navigation, 6);
            navigation.addView(Ui.button(this, "音频", () -> startActivity(new Intent(this, AudioPlayerActivity.class)), "打开音频播放器"));
            View spacer = new View(this);
            navigation.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1));
            TextView local = Ui.text(this, "本地书库\n离线也能安心阅读", 12, Ui.color(this, UiTokens.Role.SECONDARY));
            local.setLineSpacing(Ui.dp(this, 6), 1);
            Ui.pad(local, 8);
            navigation.addView(local);
        }
    }

    private String libraryScope() {
        String folder = folderId == null ? "" : folderId;
        return (favoritesOnly ? "favorites:" : "shelf:") + folder + "\n" + query + "\n"
                + formatFilter + "\n" + statusFilter + "\n" + selectedShelfTag;
    }

    private String statusFilterLabel() {
        switch (statusFilter) {
            case 1: return "正在读";
            case 2: return "未开始";
            case 3: return "已读完";
            default: return "";
        }
    }

    private String formatFilterLabel() {
        switch (formatFilter) {
            case 1: return "EPUB";
            case 2: return "PDF";
            case 3: return "TXT/MD";
            case 4: return "漫画";
            case 5: return "文字";
            default: return "全部格式";
        }
    }

    private void show() {
        if (isDestroyed() || page == null) return;
        if (shelfPopulated && libraryScroll != null) shelfScrollY = libraryScroll.getScrollY();
        if (tab == NavDestination.SHELF.id()) {
            String scope = libraryScope();
            if (!scope.equals(shelfScope)) shelfScrollY = 0;
            shelfScope = scope;
        }
        mainHandler.removeCallbacks(delayedSearch);
        navigation();
        libraryRequest++;
        selectionCount = null; addArchiveButton = null; moveArchiveButton = null; unfileButton = null;
        visibleBooks.clear();visibleChecks.clear();
        searchInput = null;
        shelfList = null;
        libraryScroll = null;
        shelfPopulated = false;
        page.removeAllViews();
        // 切目的地只换承载页：query/选中/滚动由字段保存，返回原目的地时由 library() 还原。
        NavDestination dest=NavRouter.destination(tab);
        if (dest == NavDestination.SHELF) library();
        else if (dest == NavDestination.MEDIA) network();
        else if (dest == NavDestination.EXPLORE) {
            LinearLayout body = content();
            ExploreScreen.render(this, body);
            renderWebTools(body);
        }
        else if (dest == NavDestination.EXTENSIONS) {
            // P1-A：扩展一级目的地只承载扩展包、来源与 AI 能力，不再混入书架发现。
            LinearLayout body = content();
            ExtensionScreen.render(this, body);
        }
        else about(); // 我的：阅读与记录 / 文件与任务 / 数据与设置
    }

    private void renderShelfDiscovery(LinearLayout body) {
        body.addView(Ui.title(this, "从书架发现", 24));
        LinearLayout picks = Ui.column(this);
        body.addView(picks);
        picks.addView(Ui.micro(this, "正在读取本地书架…"));
        worker.execute(() -> {
            try {
                SharedPreferences reading = getSharedPreferences("reader", MODE_PRIVATE);
                java.util.Set<String> online = new java.util.HashSet<>();
                for (OnlineBookStore.OnlineBook book : new OnlineBookStore(this).allBindings()) online.add(book.bookId);
                List<BookStore.Book> recent = new ArrayList<>(), fresh = new ArrayList<>();
                int maxCards = 6;
                List<BookStore.Book> local = store.all();
                local.removeIf(book -> online.contains(book.id));
                Map<String, Long> opened = new HashMap<>();
                for (BookStore.Book book : local) {
                    long at = reading.getLong("opened_" + book.id, 0);
                    opened.put(book.id, at);
                    if (at == 0) fresh.add(book);
                    else if (!finishedForDiscovery(reading, book)) recent.add(book);
                }
                recent.sort((a,b) -> Long.compare(opened.get(b.id), opened.get(a.id)));
                fresh.sort((a,b) -> Long.compare(b.added, a.added));
                runOnUiThread(() -> {
                    if (!picks.isAttachedToWindow() || isDestroyed()) return;
                    picks.removeAllViews();
                    addDiscoveryRail(picks, "继续阅读", recent.subList(0, Math.min(maxCards, recent.size())), "暂无最近阅读");
                    addDiscoveryRail(picks, "尚未开始", fresh.subList(0, Math.min(maxCards, fresh.size())), "没有尚未打开的本地书籍");
                });
            } catch (Exception error) {
                Log.w("OpenLeaf", "Unable to read shelf discovery", error);
                runOnUiThread(() -> {
                    if (!picks.isAttachedToWindow() || isDestroyed()) return;
                    picks.removeAllViews();
                    picks.addView(Ui.micro(this, "暂时无法读取本地书架"));
                });
            }
        });
    }

    private static boolean finishedForDiscovery(SharedPreferences reading, BookStore.Book book) {
        if ("pdf".equals(book.format)) {
            int count = reading.getInt("pdf_count_" + book.id, 0);
            return count > 0 && reading.getInt("pdf_page_" + book.id, -1) >= count - 1;
        }
        return reading.getInt("progress_" + book.id, 0) >= 100;
    }

    private void addDiscoveryRail(LinearLayout parent, String title, List<BookStore.Book> books, String empty) {
        parent.addView(Ui.text(this, title, 16, Ui.color(this, UiTokens.Role.PRIMARY)));
        if (books.isEmpty()) parent.addView(Ui.micro(this, empty));
        else {
            HorizontalScrollView strip = new HorizontalScrollView(this);
            strip.setHorizontalScrollBarEnabled(false);
            LinearLayout cards = Ui.row(this);
            strip.addView(cards);
            parent.addView(strip);
            for (BookStore.Book book : books) {
                LinearLayout card = Ui.tokenCard(this, UiTokens.Role.SURFACE, UiTokens.Radius.CARD);
                Ui.pad(card, 12);
                card.setMinimumHeight(Ui.dp(this, 82));
                TextView name = Ui.text(this, book.title, 15, Ui.color(this, UiTokens.Role.PRIMARY));
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setTypeface(android.graphics.Typeface.SERIF);
                card.addView(name);
                card.addView(Ui.micro(this, displayFormat(book.format)));
                card.setContentDescription(title + "：" + book.title);
                card.setFocusable(true);
                card.setOnClickListener(v -> open(book));
                LinearLayout.LayoutParams width = new LinearLayout.LayoutParams(Ui.dp(this, 134), -1);
                width.setMarginEnd(Ui.dp(this, 8));
                cards.addView(card, width);
            }
        }
        Ui.gap(parent, 12);
    }

    private static String displayFormat(String format) {
        return "comic".equals(format) ? "漫画" : format.toUpperCase(Locale.ROOT);
    }

    private LinearLayout content() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = Ui.column(this);
        int hPad = wide() ? 28 : (tab == 0 ? 16 : 20);
        int vPad = wide() ? 24 : (tab == 0 ? 12 : 20);
        body.setPadding(Ui.dp(this, hPad), Ui.dp(this, vPad), Ui.dp(this, hPad), Ui.dp(this, 20));
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        if (tab == 0) libraryScroll = scroll;
        return body;
    }

    private void library() {
        LinearLayout body = content();
        var config = getResources().getConfiguration();
        boolean stackSearch = config.screenWidthDp < 310 || (config.screenWidthDp < 460 && config.fontScale >= 1.4f);
        LinearLayout heading = Ui.row(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setBaselineAligned(false);
        LinearLayout headingLabels = Ui.column(this);
        TextView title = Ui.text(this, "书库", 30, Ui.color(this, UiTokens.Role.PRIMARY));
        title.setTypeface(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        headingLabels.addView(title);
        countLabel = Ui.micro(this, "本地书籍");
        countLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        headingLabels.addView(countLabel);
        heading.addView(headingLabels, Ui.weight());
        Button importButton = shelfCommand("导入书籍", this::openLocalBookImport, "导入本机书籍", true);
        heading.addView(importButton, new LinearLayout.LayoutParams(-2, -2));
        body.addView(heading);
        Ui.gap(body, 14);
        LinearLayout searchRow = stackSearch ? Ui.column(this) : Ui.row(this);
        searchRow.setBaselineAligned(false);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout searchPill = Ui.row(this);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 16));
        searchPill.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
        EditText search = new EditText(this);
        searchInput = search;
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        search.setHintTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        search.setHint("搜索书库");
        search.setContentDescription("搜索本地书库");
        search.setText(query);
        search.setBackground(null);
        search.setPadding(0, 0, 0, 0);
        search.setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0);
        search.setCompoundDrawablePadding(Ui.dp(this, 6));
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            search.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                    Ui.color(this, UiTokens.Role.SECONDARY)));
        }
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setMinHeight(Ui.dp(this, 48));
        searchPill.addView(search, new LinearLayout.LayoutParams(0, -2, 1));

        Button clearSearch = capsuleIconButton("✕", () -> search.setText(""), "清除搜索词",
                Ui.color(this, UiTokens.Role.SECONDARY));
        clearSearch.setTextSize(14);
        clearSearch.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        searchPill.addView(clearSearch, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        Button selectBtn = shelfCommand(organizing ? "退出批量选择" : "批量选择", () -> {
            organizing = !organizing;
            if (!organizing) selectedBookIds.clear();
            show();
        }, organizing ? "退出批量选择模式" : "切换批量选择模式", organizing);
        LinearLayout.LayoutParams pillParams = stackSearch
                ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1);
        if (stackSearch) pillParams.bottomMargin = Ui.dp(this, 6);
        else pillParams.setMarginEnd(Ui.dp(this, 8));
        searchRow.addView(searchPill, pillParams);
        searchRow.addView(selectBtn, new LinearLayout.LayoutParams(stackSearch ? -1 : -2, -2));
        body.addView(searchRow);
        Ui.gap(body, 6);
        LinearLayout commands = Ui.row(this);
        commands.setBaselineAligned(false);
        LinearLayout.LayoutParams firstCommand = new LinearLayout.LayoutParams(0, -2, 1);
        firstCommand.setMarginEnd(Ui.dp(this, 8));
        commands.addView(shelfCommand("书库操作", this::showShelfMoreMenu, "更多书库操作与工具", false), firstCommand);
        commands.addView(shelfCommand(gridMode ? "切换列表" : "切换网格", () -> {
            gridMode = !gridMode;
            getSharedPreferences("shelf", 0).edit().putBoolean("grid", gridMode).apply();
            show();
        }, gridMode ? "切换为列表视图" : "切换为网格视图", false), new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(commands);
        Ui.gap(body, 12);

        // 紧凑续读条插槽：worker 异步填充，有可靠记录才显示、最多 1 个。
        resumeSlot = Ui.column(this);
        body.addView(resumeSlot);

        // 文件夹面包屑（仅在进入文件夹视图时展示，大字级极简层级路径）。
        if (!ALL_BOOKS.equals(folderId)) breadcrumb(body);

        // 一级范围切换（全部 / 文件夹 / 珍藏）+ 右侧轻量排序与标签入口。
        LinearLayout tabsRow = Ui.row(this);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabsRow.addView(Ui.tab(this, "全部", ALL_BOOKS.equals(folderId) && !favoritesOnly, this::allBooks, "显示全部书籍"));
        tabsRow.addView(Ui.tab(this, "文件夹", !ALL_BOOKS.equals(folderId) && !favoritesOnly, this::rootFolder, "浏览来源文件夹"));
        tabsRow.addView(Ui.tab(this, "珍藏", favoritesOnly, this::showFavorites, "只看珍藏"));
        tabsRow.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 1), 1));
        TextView sortPick = Ui.text(this, new String[]{"最近导入", "书名", "最近阅读"}[Math.max(0, Math.min(2, sortOrder))] + " ▾",
                12, Ui.color(this, UiTokens.Role.SECONDARY));
        sortPick.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        sortPick.setContentDescription("选择书籍排序方式，当前：" + new String[]{"最近导入", "书名", "最近阅读"}[Math.max(0, Math.min(2, sortOrder))]);
        sortPick.setFocusable(true);
        sortPick.setMinHeight(Ui.dp(this, 40));
        sortPick.setGravity(Gravity.CENTER_VERTICAL);
        sortPick.setOnClickListener(v -> showShelfSortDialog());
        tabsRow.addView(sortPick);
        TextView tagPick = Ui.text(this, selectedShelfTag.isEmpty() ? "标签" : "#" + selectedShelfTag,
                12, Ui.color(this, selectedShelfTag.isEmpty() ? UiTokens.Role.SECONDARY : UiTokens.Role.ACCENT));
        tagPick.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        tagPick.setMinHeight(Ui.dp(this, 40));
        tagPick.setGravity(Gravity.CENTER_VERTICAL);
        tagPick.setFocusable(true);
        if (!selectedShelfTag.isEmpty()) {
            tagPick.setBackground(Ui.pill(this, Ui.color(this, UiTokens.Role.ACCENT_SOFT)));
        }
        tagPick.setContentDescription(selectedShelfTag.isEmpty() ? "按标签筛选" : "按标签筛选，当前：" + selectedShelfTag);
        tagPick.setOnClickListener(v -> showShelfTags());
        tabsRow.addView(tagPick);
        body.addView(tabsRow);

        // 格式筛选胶囊条（轻量圆角 chip，配合右侧当前范围计数）。
        HorizontalScrollView formats = new HorizontalScrollView(this);
        formats.setHorizontalScrollBarEnabled(false);
        LinearLayout formatRow = Ui.row(this);
        formatRow.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        String[] statusLabels = {"正在读", "未开始", "已读完"};
        int[] statusValues = {1, 2, 3};
        for (int i = 0; i < statusLabels.length; i++) {
            int st = statusValues[i];
            boolean active = st == statusFilter;
            TextView chip = shelfFilterPill(statusLabels[i], active, () -> {
                shelfPopulated = false;
                statusFilter = statusFilter == st ? 0 : st;
                bookPage = 0;
                shelfScope = libraryScope();
                shelfScrollY = 0;
                show();
            }, "按阅读状态筛选：" + statusLabels[i]);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.setMarginEnd(Ui.dp(this, 6));
            formatRow.addView(chip, slp);
        }
        View filterDiv = new View(this);
        filterDiv.setBackgroundColor(Ui.color(this, UiTokens.Role.DIVIDER));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(Math.max(1, Ui.dp(this, 1)), Ui.dp(this, 18));
        divLp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 8), 0);
        formatRow.addView(filterDiv, divLp);
        String[] labels = {"全部格式", "文字", "PDF", "漫画", "EPUB", "TXT/MD"};
        int[] values = {0, 5, 2, 4, 1, 3};
        View selectedChip = null;
        for (int i = 0; i < labels.length; i++) {
            int filter = values[i];
            boolean active = filter == formatFilter;
            TextView chip = shelfFilterPill(labels[i], active, () -> {
                if (formatFilter == filter) return;
                shelfPopulated = false;
                formatFilter = filter;
                bookPage = 0;
                shelfScope = libraryScope();
                shelfScrollY = 0;
                show();
            }, "筛选格式：" + labels[i]);
            if (active) selectedChip = chip;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.setMarginEnd(Ui.dp(this, 6));
            formatRow.addView(chip, clp);
        }
        if (!selectedShelfTag.isEmpty() || formatFilter != 0 || statusFilter != 0 || favoritesOnly) {
            TextView resetChip = shelfFilterPill("清除筛选 ✕", false, this::clearFiltersKeepKeyword, "清除筛选条件，保留关键词");
            resetChip.setTextColor(Ui.color(this, UiTokens.Role.ACCENT));
            formatRow.addView(resetChip);
        }
        formats.addView(formatRow);
        body.addView(formats);
        if (selectedChip != null && formatFilter != 0) {
            View active = selectedChip;
            formats.post(() -> {
                android.graphics.Rect bounds = new android.graphics.Rect();
                active.getDrawingRect(bounds);
                formats.offsetDescendantRectToMyCoords(active, bounds);
                formats.requestChildRectangleOnScreen(formatRow, bounds, true);
            });
        }



        if (organizing) selectionTools(body);
        else if (gridMode && !getSharedPreferences("shelf", 0).getBoolean("groupDragHintDismissed", false)) {
            TextView hint = Ui.text(this, "长按封面拖到另一本书创建分组，拖到分组加入 · 知道了 ×", 12,
                    Ui.color(this, UiTokens.Role.SECONDARY));
            hint.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 12));
            hint.setFocusable(true);
            hint.setOnClickListener(v -> {
                getSharedPreferences("shelf", 0).edit().putBoolean("groupDragHintDismissed", true).apply();
                hint.setVisibility(View.GONE);
            });
            body.addView(hint);
        }

        LinearLayout list = Ui.column(this);
        shelfList = list;
        body.addView(list);
        renderShelf(list, false);
        if (folderId == null && query.isEmpty() && statusFilter == 0 && formatFilter == 0 && selectedShelfTag.isEmpty()) {
            Ui.gap(body, 20);
            renderShelfDiscovery(body);
        }

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void afterTextChanged(Editable s) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String nextQuery = s.toString();
                if (query.equals(nextQuery)) return;
                clearForScopeChange();
                query = nextQuery;
                clearSearch.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                bookPage = 0;
                shelfScope = libraryScope();
                shelfScrollY = 0;
                shelfPopulated = false;
                libraryRequest++; // Do not show results for an older query during the debounce window.
                if (visibleBooks.size() > 0 || list.getChildCount() > 1) showShelfLoading(list);
                mainHandler.removeCallbacks(delayedSearch);
                mainHandler.postDelayed(delayedSearch, 250);
            }
        });
        search.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            mainHandler.removeCallbacks(delayedSearch);
            renderShelf(list, true);
            android.view.inputmethod.InputMethodManager keyboard =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
            return true;
        });
        maybeShowGroupHint();
    }

    /** 首次进入书库提示分组入口：拖拽是快捷方式，长按菜单是等价的显式入口。只显示一次。 */
    private void maybeShowGroupHint() {
        android.content.SharedPreferences prefs = getSharedPreferences("shelf", 0);
        if (prefs.getBoolean("groupHintShown", false)) return;
        prefs.edit().putBoolean("groupHintShown", true).apply();
        Toast.makeText(this, "长按书封可拖动分组；也可在菜单中选「加入分组」或「与其它书建组」",
                Toast.LENGTH_LONG).show();
    }

    private Button capsuleIconButton(String glyph, Runnable onClick, String desc, int color) {
        Button b = new Button(this);
        b.setText(glyph);
        b.setTextColor(color);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(Ui.dp(this, 36));
        b.setMinimumWidth(Ui.dp(this, 36));
        b.setMinHeight(Ui.dp(this, 44));
        b.setMinimumHeight(Ui.dp(this, 44));
        b.setStateListAnimator(null);
        b.setElevation(0);
        android.graphics.drawable.ShapeDrawable halo = new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.OvalShape());
        halo.getPaint().setColor(Color.WHITE);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.color(this, UiTokens.Role.PRIMARY) & 0x16FFFFFF), null, halo));
        b.setOnClickListener(v -> onClick.run());
        b.setContentDescription(desc);
        return b;
    }

    private Button shelfCommand(String label, Runnable onClick, String description, boolean accent) {
        Button button = Ui.button(this, label, onClick, description);
        button.setMinHeight(Ui.dp(this, 48));
        button.setMinimumHeight(Ui.dp(this, 48));
        button.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        button.setSingleLine(false);
        int text = Ui.color(this, accent ? UiTokens.Role.ON_ACCENT : UiTokens.Role.PRIMARY);
        int fill = Ui.color(this, accent ? UiTokens.Role.ACCENT : UiTokens.Role.SURFACE);
        int stroke = Ui.color(this, accent ? UiTokens.Role.ACCENT : UiTokens.Role.DIVIDER);
        button.setTextColor(text);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf((text & 0x00ffffff) | 0x20000000),
                Ui.borderedCard(this, fill, stroke, 14), null));
        return button;
    }

    private TextView shelfFilterPill(String label, boolean selected, Runnable onClick, String desc) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setTypeface(android.graphics.Typeface.create(selected ? "sans-serif-medium" : "sans-serif",
                android.graphics.Typeface.NORMAL));
        t.setTextColor(Ui.color(this, selected ? UiTokens.Role.ON_ACCENT : UiTokens.Role.PRIMARY));
        android.graphics.drawable.GradientDrawable bg = selected
                ? Ui.shape(Ui.color(this, UiTokens.Role.ACCENT), 8, this)
                : Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                        Ui.color(this, UiTokens.Role.DIVIDER), 8);
        t.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.color(this, UiTokens.Role.PRIMARY) & 0x14FFFFFF),
                bg, null));
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        t.setMinHeight(Ui.dp(this, 34));
        t.setGravity(Gravity.CENTER);
        t.setSelected(selected);
        t.setFocusable(true);
        t.setContentDescription(desc);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private void showShelfSortDialog() {
        new AlertDialog.Builder(this).setTitle("排序方式")
                .setSingleChoiceItems(new String[]{"最近导入", "书名", "最近阅读"}, sortOrder, (d, which) -> {
                    sortOrder = which;
                    bookPage = 0;
                    getSharedPreferences("shelf", 0).edit().putInt("sort", which).apply();
                    d.dismiss();
                    show();
                }).setNegativeButton("取消", null).show();
    }

    private void showShelfMoreMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add("新建文件夹");
        actions.add(this::createFolder);
        labels.add("导入本机书籍");
        actions.add(this::openLocalBookImport);
        labels.add("排序方式：" + new String[]{"最近导入", "书名", "最近阅读"}[Math.max(0, Math.min(2, sortOrder))]);
        actions.add(this::showShelfSortDialog);
        labels.add(selectedShelfTag.isEmpty() ? "按标签筛选" : "按标签筛选（当前：" + selectedShelfTag + "）");
        actions.add(this::showShelfTags);
        if (gridMode) {
            labels.add(hideBookTitles ? "显示封面下方书名" : "封面墙（隐藏书名）");
            actions.add(() -> {
                hideBookTitles = !hideBookTitles;
                getSharedPreferences("shelf", 0).edit().putBoolean("hideBookTitles", hideBookTitles).apply();
                show();
            });
        }
        // Keep the old direct shortcuts; their primary homes are 我的 and 媒体.
        labels.add("阅读洞察");
        actions.add(() -> startActivity(new Intent(this, StatsActivity.class)));
        labels.add("笔记与摘录");
        actions.add(() -> startActivity(new Intent(this, IdeasActivity.class)));
        labels.add("扫描大文件");
        actions.add(() -> startActivityForResult(new Intent(this, FolderImportActivity.class)
                .putExtra(FolderImportActivity.EXTRA_STORAGE_ANALYSIS, true), REQUEST_LOCAL_IMPORT));
        labels.add("漫画 · 听书 · 音频 · 任务");
        actions.add(() -> new AlertDialog.Builder(this).setTitle("快捷工具")
                .setItems(new String[]{"漫画", "听书", "音频播放器", "任务中心"}, (d, which) -> {
                    if (which == 0) startActivity(new Intent(this, ComicActivity.class));
                    else if (which == 1) startActivity(new Intent(this, TtsActivity.class));
                    else if (which == 2) startActivity(new Intent(this, AudioPlayerActivity.class));
                    else startActivity(new Intent(this, JobsActivity.class));
                }).setNegativeButton("关闭", null).show());
        new AlertDialog.Builder(this).setTitle("书库操作")
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton("关闭", null).show();
    }

    private Button shelfAction(String label, String description, Runnable action) {
        Button button = Ui.linkButton(this, label, action, description);
        button.setMinHeight(Ui.dp(this, 48));
        button.setMinWidth(Ui.dp(this, 48));
        return button;
    }

    private void showShelfTags() {
        worker.execute(() -> {
            try {
                java.util.TreeMap<String, String> unique = new java.util.TreeMap<>();
                for (List<String> values : store.allTags().values()) {
                    for (String name : values) unique.putIfAbsent(searchKey(name), name);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || tab != NavDestination.SHELF.id()) return;
                    List<String> names = new ArrayList<>(unique.values());
                    names.sort(Collator.getInstance(Locale.CHINA));
                    if (names.isEmpty() && selectedShelfTag.isEmpty()) {
                        new AlertDialog.Builder(this).setTitle("用户标签")
                                .setMessage("还没有标签。可在书籍详情添加标签，再回书库筛选。")
                                .setPositiveButton("关闭", null).show();
                        return;
                    }
                    names.add(0, "不限定标签");
                    int active = selectedShelfTag.isEmpty() ? 0 : -1;
                    for (int i = 1; i < names.size(); i++) {
                        if (searchKey(names.get(i)).equals(searchKey(selectedShelfTag))) { active = i; break; }
                    }
                    new AlertDialog.Builder(this).setTitle("用户标签")
                            .setSingleChoiceItems(names.toArray(new String[0]), active, (d, which) -> {
                                d.dismiss();
                                selectedShelfTag = which == 0 ? "" : names.get(which);
                                clearForScopeChange();
                                bookPage = 0;
                                show();
                            }).setNegativeButton("关闭", null).show();
                });
            } catch (java.io.IOException | RuntimeException error) {
                android.util.Log.w("OpenLeaf", "Could not read library tags", error);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed())
                        Toast.makeText(this, "读取本地标签失败", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void openLocalBookImport() {
        startActivityForResult(new Intent(this, FolderImportActivity.class), REQUEST_LOCAL_IMPORT);
    }

    /** 次级链接只指向真实「扩展已安装/暂无来源」说明，P1-B 未就绪时不打开假市场。 */
    private void showExtensionSourceBoundary() {
        new AlertDialog.Builder(this).setTitle("扩展与导入来源")
                .setMessage(PickerImport.extensionBoundaryText(this))
                .setNegativeButton("知道了", null)
                // P1-A：收敛到「扩展」一级目的地（tab=3），不再直跳 ExtensionPackActivity 调试入口。
                .setPositiveButton("查看已安装扩展", (d, w) -> {
                    tab = NavDestination.EXTENSIONS.id();
                    show();
                })
                .show();
    }

    /** segment 单项：选中=ACCENT 文字 + SURFACE 底 11dp 圆角；未选中=次操作描边。 */
    private Button segmentItem(String label,Runnable click,String desc,boolean selected){
        Button b=Ui.secondaryToken(this,label,click,desc);
        b.setMinWidth(0);b.setMinimumWidth(0);
        b.setPadding(Ui.dp(this,8),Ui.dp(this,4),Ui.dp(this,8),Ui.dp(this,4));
        if(selected){
            b.setBackground(Ui.shape(Ui.color(this,UiTokens.Role.SURFACE),
                    UiTokens.radiusDp(UiTokens.Radius.SEGMENT_ITEM),this));
            b.setTextColor(Ui.color(this,UiTokens.Role.ACCENT));
            b.setTypeface(android.graphics.Typeface.create(
                    UiTokens.fontFamily(UiTokens.Typography.AUX),android.graphics.Typeface.BOLD));
        }
        return b;
    }

    private void selectionTools(LinearLayout body){
        selectionCount=Ui.text(this,"",14,Ui.GREEN);body.addView(selectionCount);
        LinearLayout pageActions=Ui.row(this);
        pageActions.addView(Ui.button(this,"选择当前页",()->{
            for(BookStore.Book book:visibleBooks)selectedBookIds.add(book.id);
            syncVisibleChecks();updateSelectionCount();
        },"选中当前页全部书籍"),Ui.weight());
        pageActions.addView(Ui.button(this,"取消选择",()->{
            selectedBookIds.clear();syncVisibleChecks();updateSelectionCount();
        },"清空全部选择"),Ui.weight());body.addView(pageActions);
        LinearLayout actions=Ui.row(this);
        addArchiveButton=Ui.button(this,"归档到",()->organize("add"),"归档选中书籍");actions.addView(addArchiveButton,Ui.weight());
        moveArchiveButton=Ui.button(this,"移动到",()->organize("move"),"移动选中书籍");actions.addView(moveArchiveButton,Ui.weight());
        unfileButton=Ui.button(this,"移出文件夹",()->organize("unfile"),"将选中书籍移出文件夹");actions.addView(unfileButton,Ui.weight());body.addView(actions);
        body.addView(Ui.text(this,"跨页保留选择；切换目录或搜索会清空选择。",12,Ui.MUTED));
        updateSelectionCount();
    }
    private void updateSelectionCount(){
        if(selectionCount!=null)selectionCount.setText("已选 "+selectedBookIds.size()+" 本");
        boolean hasSelection=!selectedBookIds.isEmpty();
        if(addArchiveButton!=null)addArchiveButton.setEnabled(hasSelection);
        if(moveArchiveButton!=null)moveArchiveButton.setEnabled(hasSelection);
        if(unfileButton!=null)unfileButton.setEnabled(hasSelection);
    }
    private void setBookSelected(String id,boolean checked){
        if(checked)selectedBookIds.add(id);else selectedBookIds.remove(id);
        updateSelectionCount();
    }
    private void syncVisibleChecks(){
        for(Map.Entry<String,CheckBox> item:visibleChecks.entrySet())item.getValue().setChecked(selectedBookIds.contains(item.getKey()));
    }
    private void toggleBook(String id){
        boolean checked=!selectedBookIds.contains(id);
        CheckBox check=visibleChecks.get(id);
        if(check!=null)check.setChecked(checked);else setBookSelected(id,checked);
    }
    private void clearForScopeChange(){
        if(!selectedBookIds.isEmpty()){
            selectedBookIds.clear();
            Toast.makeText(this,"已切换浏览范围，选择已清空",Toast.LENGTH_SHORT).show();
        }
        updateSelectionCount();
    }
    private String currentArchiveFolder(){
        return !query.isEmpty()||ALL_BOOKS.equals(folderId)||BookStore.UNCLASSIFIED.equals(folderId)?null:folderId;
    }
    private void organize(String action){
        if(selectedBookIds.isEmpty()){Toast.makeText(this,"请先选择书籍",Toast.LENGTH_SHORT).show();return;}
        Intent intent=new Intent(this,OrganizeBooksActivity.class).putExtra("action",action)
                .putStringArrayListExtra("bookIds",new ArrayList<>(selectedBookIds))
                .putExtra("fromFolderId",currentArchiveFolder()).putExtra("fromFolderName",folderLabel);
        startActivityForResult(intent,REQUEST_ORGANIZE);
    }
    private void createFolder(){
        startActivityForResult(new Intent(this,OrganizeBooksActivity.class).putExtra("action","create")
                .putExtra("parentFolderId",currentArchiveFolder())
                .putExtra("parentFolderName",currentArchiveFolder()==null?"书架顶层":folderLabel),REQUEST_ORGANIZE);
    }

    private void breadcrumb(LinearLayout body) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView horizontal = new HorizontalScrollView(this);
        horizontal.setHorizontalScrollBarEnabled(false);
        LinearLayout trail = Ui.row(this);
        trail.setGravity(Gravity.CENTER_VERTICAL);

        TextView allLink = breadcrumbSegment("全部", false, this::allBooks, "返回全部书籍");
        trail.addView(allLink);
        for (int i = 0; i < ancestorIds.size(); i++) {
            final int index = i;
            String label = ROOT_LABEL.equals(ancestorLabels.get(i)) ? "文件夹" : ancestorLabels.get(i);
            trail.addView(breadcrumbChevron());
            trail.addView(breadcrumbSegment(label, false, () -> ancestorFolder(index), "返回文件夹 " + label));
        }
        String currentName = folderId == null ? "文件夹" : folderLabel;
        trail.addView(breadcrumbChevron());
        trail.addView(breadcrumbSegment(currentName, true, null, null));

        horizontal.addView(trail);
        row.addView(horizontal, new LinearLayout.LayoutParams(0, -2, 1));
        if (folderId != null && !BookStore.UNCLASSIFIED.equals(folderId)) {
            String id = folderId, name = folderLabel;
            Button manage = Ui.linkButton(this, "管理", () -> showFolderActions(id, name, true), "管理分组 " + name);
            manage.setMinHeight(Ui.dp(this, 40));
            manage.setMinimumHeight(Ui.dp(this, 40));
            row.addView(manage);
        }
        body.addView(row);
        Ui.gap(body, 6);
    }

    private TextView breadcrumbSegment(String label, boolean current, Runnable onClick, String desc) {
        TextView t = Ui.text(this, label, current ? 18 : 16,
                Ui.color(this, current ? UiTokens.Role.PRIMARY : UiTokens.Role.SECONDARY));
        if (current) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        t.setSingleLine(true);
        t.setPadding(Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6));
        t.setMinHeight(Ui.dp(this, 40));
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (onClick != null) {
            t.setFocusable(true);
            t.setOnClickListener(v -> onClick.run());
            if (desc != null) t.setContentDescription(desc);
        }
        return t;
    }

    private TextView breadcrumbChevron() {
        TextView c = Ui.text(this, "›", 16, Ui.color(this, UiTokens.Role.SECONDARY));
        c.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        c.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return c;
    }

    private void rootFolder() {
        clearForScopeChange();
        if (favoritesOnly) getSharedPreferences("shelf",0).edit().putBoolean("favoritesOnly",false).apply();
        favoritesOnly = false;
        folderId = null;
        folderLabel = ROOT_LABEL;
        ancestorIds.clear();
        ancestorLabels.clear();
        query = "";
        bookPage = 0;
        show();
    }

    private void allBooks() {
        clearForScopeChange();
        if (favoritesOnly) getSharedPreferences("shelf",0).edit().putBoolean("favoritesOnly",false).apply();
        favoritesOnly = false;
        folderId = ALL_BOOKS;
        folderLabel = "全部书籍";
        ancestorIds.clear();
        ancestorLabels.clear();
        ancestorIds.add("");
        ancestorLabels.add(ROOT_LABEL);
        query = "";
        bookPage = 0;
        show();
    }

    private void showFavorites() {
        clearForScopeChange();
        favoritesOnly = true;
        folderId = ALL_BOOKS;
        folderLabel = "★ 珍藏";
        ancestorIds.clear();
        ancestorLabels.clear();
        ancestorIds.add("");
        ancestorLabels.add(ROOT_LABEL);
        // R-A-09：施加珍藏筛选时保留纯文字关键词（如 qqq）。仅当当前是 #标签查询时才清空，
        // 避免标签查询与珍藏筛选叠加；纯文字词原样保留，show()→library() 会 setText(query) 恢复输入框。
        if (searchKey(query).trim().startsWith("#")) query = "";
        bookPage = 0;
        getSharedPreferences("shelf",0).edit().putBoolean("favoritesOnly",true).apply();
        show();
    }

    private void enterFolder(BookStore.Folder folder) {
        clearForScopeChange();
        ancestorIds.add(folderId == null ? "" : folderId);
        ancestorLabels.add(folderLabel);
        folderId = folder.id;
        folderLabel = folder.name;
        bookPage = 0;
        show();
    }

    private void parentFolder() {
        if (ancestorIds.isEmpty()) {
            rootFolder();
            return;
        }
        ancestorFolder(ancestorIds.size() - 1);
    }

    private void ancestorFolder(int index) {
        clearForScopeChange();
        String target = ancestorIds.get(index);
        folderId = target.isEmpty() ? null : target;
        folderLabel = ancestorLabels.get(index);
        while (ancestorIds.size() > index) {
            ancestorIds.remove(ancestorIds.size() - 1);
            ancestorLabels.remove(ancestorLabels.size() - 1);
        }
        query = "";
        bookPage = 0;
        show();
    }

    private void showShelfLoading(LinearLayout list) {
        if (list == null) return;
        // LIB-STATE 加载态：列表区域局部加载，已有条目不整屏清空、仍可点击。
        // 旧提示行先摘掉，避免防抖期间重复入队叠出多行；populateShelf 会整体重绘。
        View prior = list.findViewWithTag("shelf-loading");
        if (prior != null) list.removeView(prior);
        TextView hint = Ui.text(this, list.getChildCount() == 0
                ? "正在读取书架…" : "正在更新书架…（已有书籍仍可打开）", 13,
                Ui.color(this, UiTokens.Role.SECONDARY));
        hint.setTag("shelf-loading");
        list.addView(hint);
        if (list.getChildCount() == 1) {
            visibleBooks.clear();visibleChecks.clear();
        }
    }

    private void renderShelf(LinearLayout list, boolean scrollTop) {
        if (list == null || list != shelfList || isDestroyed()) return;
        if (scrollTop) shelfScrollY = 0;
        else if (shelfPopulated && libraryScroll != null) shelfScrollY = libraryScroll.getScrollY();
        shelfPopulated = false;
        final long request = ++libraryRequest;
        // T10：debug 包渲染计时起点；release 包恒为 0，不打日志、不做额外计算。
        final long perfStart = BuildConfig.DEBUG ? SystemClock.elapsedRealtime() : 0L;
        final String rawFilter = searchKey(query).trim();
        final boolean tagsOnly = rawFilter.startsWith("#");
        final String filter = tagsOnly ? rawFilter.substring(1).trim() : rawFilter;
        final String currentFolder = folderId;
        final int sorting = sortOrder;
        final int currentFormat = formatFilter;
        final int currentStatus = statusFilter;
        final String tagKey = searchKey(selectedShelfTag);
        final boolean favoriteFilter = favoritesOnly;
        showShelfLoading(list);
        worker.execute(() -> {
            if (request != libraryRequest) return;
            try {
                List<BookStore.Folder> folders = new ArrayList<>();
                List<BookStore.Book> books = new ArrayList<>();
                Map<String, List<String>> tags = store.allTags();
                Map<String,BookMetadataStore.Card> metadata=new BookMetadataStore(this).cards();
                boolean searching = tagsOnly || !filter.isEmpty();
                if (searching || ALL_BOOKS.equals(currentFolder)) {
                    List<BookStore.Book> all = searching && currentFolder != null && !currentFolder.isEmpty()
                            && !ALL_BOOKS.equals(currentFolder) && !favoriteFilter
                            ? store.booksBelow(currentFolder) : store.all();
                    for (BookStore.Book book : all) {
                        BookMetadataStore.Card card = metadata.get(book.id);
                        if (!favoriteFilter || (card != null && card.favorite)) books.add(book);
                    }
                    if (!tagKey.isEmpty()) books.removeIf(book -> !hasExactShelfTag(tags, book.id, tagKey));
                    if (tagsOnly) {
                        if (filter.isEmpty()) books.clear();
                        else books.removeIf(book -> !hasMatchingTag(tags, book.id, filter));
                    } else if (searching) {
                        List<BookStore.Book> candidates = new ArrayList<>(books);
                        books.removeIf(book -> !searchKey(book.title).contains(filter)
                                && !searchKey(displayFormat(book.format)).contains(filter)
                                && !(metadata.containsKey(book.id) && searchKey(metadata.get(book.id).author).contains(filter))
                                && !hasMatchingTag(tags, book.id, filter));
                        // 容错只在当前范围没有直接匹配时启用，不遮盖书名或标签的普通匹配。
                        if (books.isEmpty() && !candidates.isEmpty()) {
                            org.openleaf.reader.core.FuzzySearch.Index index = fuzzyIndexFor(all, tags);
                            java.util.Set<String> matched = new java.util.HashSet<>();
                            int limit = favoriteFilter ? all.size() : 60;
                            for (org.openleaf.reader.core.FuzzySearch.Hit hit : org.openleaf.reader.core.FuzzySearch.search(index, filter, limit))
                                matched.add(hit.document.id);
                            for (BookStore.Book book : candidates) if (matched.contains(book.id)) books.add(book);
                        }
                    }
                } else {
                    BookStore.ShelfContents contents = store.shelf(currentFolder);
                    folders.addAll(contents.folders);
                    books.addAll(contents.books);
                    if (!tagKey.isEmpty()) books.removeIf(book -> !hasExactShelfTag(tags, book.id, tagKey));
                }
                Collator collator=Collator.getInstance(Locale.CHINA);
                Collections.sort(folders,(a,b)->{int byName=collator.compare(a.name,b.name);return byName!=0?byName:a.id.compareTo(b.id);});
                // v4 §6.1：格式是筛选（不是范围、也不是排序），只收窄当前结果。
                if (currentFormat > 0) {
                    for (int i = books.size() - 1; i >= 0; i--) {
                        String f = books.get(i).format;
                        boolean keep;
                        switch (currentFormat) {
                            case 1: keep = "epub".equals(f); break;
                            case 2: keep = "pdf".equals(f); break;
                            case 3: keep = "txt".equals(f) || "md".equals(f); break;
                            case 4: keep = "comic".equals(f); break;
                            case 5: keep = "epub".equals(f) || "txt".equals(f) || "md".equals(f); break;
                            default: keep = true;
                        }
                        if (!keep) books.remove(i);
                    }
                }
                SharedPreferences reading = getSharedPreferences("reader", MODE_PRIVATE);
                if (currentStatus > 0) {
                    for (int i = books.size() - 1; i >= 0; i--) {
                        int p = bookProgressPercent(reading, books.get(i));
                        boolean keep = currentStatus == 1 ? (p > 0 && p < 100)
                                : currentStatus == 2 ? (p <= 0)
                                : (p >= 100);
                        if (!keep) books.remove(i);
                    }
                }
                Map<String,Long> opened=new HashMap<>();
                boolean mayContinue = !searching && tagKey.isEmpty() && !favoriteFilter && currentFormat == 0 && currentStatus == 0 && ALL_BOOKS.equals(currentFolder);
                BookStore.Book latest = null;
                long latestOpened = 0;
                if (sorting == 2 || mayContinue) {
                    for (BookStore.Book book : books) {
                        long time = reading.getLong("opened_" + book.id, 0);
                        if (sorting == 2) opened.put(book.id, time);
                        if (mayContinue && time > 0 && (time > latestOpened
                                || (time == latestOpened && latest != null && book.id.compareTo(latest.id) < 0))) {
                            latest = book;
                            latestOpened = time;
                        }
                    }
                }
                // G2 三闸门：① opened_ 降序/id 升序取 latest（上面已选）；② 进度键严格有效；
                // ③ 文件可读（BookStore.open() 口径，含 SAF 授权与 SHA）。只校验 latest 一本。
                final BookStore.Book resumeBook = latest;
                final ResolvedContinueReading resolved = resolveContinue(reading, resumeBook, mayContinue);
                Collections.sort(books,(a,b)->{
                    int result=sorting==1?collator.compare(a.title,b.title):sorting==2
                            ?Long.compare(opened.get(b.id),opened.get(a.id)):Long.compare(b.added,a.added);
                    if(result==0)result=collator.compare(a.title,b.title);
                    return result!=0?result:a.id.compareTo(b.id);
                });
                runOnUiThread(() -> {
                    if (isDestroyed() || request != libraryRequest) return;
                    cardMetadata=metadata;
                    // 续读主卡出现在搜索之后、浏览范围之前；有可靠记录才显示，最多 1 个。
                    LinearLayout slot=resumeSlot;
                    if(slot!=null){
                        slot.removeAllViews();
                        if(resolved!=null&&!organizing&&bookPage==0) renderContinueCard(slot,resolved,resumeBook);
                    }
                    populateShelf(list, folders, books, searching, tagsOnly, filter, tags);
                    if (BuildConfig.DEBUG && request == libraryRequest) {
                        Log.d("PERF_SHELF", "request=" + request
                                + " ms=" + (SystemClock.elapsedRealtime() - perfStart)
                                + " books=" + books.size() + " page=" + bookPage
                                + " mode=" + (scrollTop ? "top" : "keep"));
                    }
                    ScrollView scroll = libraryScroll;
                    if (scroll != null) scroll.post(() -> {
                        if (!isDestroyed() && request == libraryRequest && scroll == libraryScroll) {
                            scroll.scrollTo(0, shelfScrollY);
                            shelfPopulated = true;
                        }
                    });
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || request != libraryRequest) return;
                    list.removeAllViews();
                    // LIB-STATE 读取失败：区分受影响范围与原因；不伪装成空库，也不假装拥有重新授权能力。
                    String message = currentFolder != null && !ALL_BOOKS.equals(currentFolder)
                            ? "当前文件夹无法读取：可能已被移除或目录授权已失效。可返回顶层重新选择，其他书籍不受影响。"
                            : "书架读取失败，本次未改动任何书籍；请保留应用数据后重试。";
                    list.addView(Ui.text(this, message, 14, Ui.color(this, UiTokens.Role.PRIMARY)));
                    list.addView(Ui.text(this, exceptionMessage(e), 12, Ui.color(this, UiTokens.Role.SECONDARY)));
                    list.addView(Ui.button(this, "重试读取", () -> renderShelf(list, false), "重新读取当前书架"));
                    list.addView(Ui.button(this, "返回来源文件夹顶层", this::rootFolder,"回到来源文件夹根目录"));
                });
            }
        });
    }

    private void populateShelf(LinearLayout list, List<BookStore.Folder> folders,
                               List<BookStore.Book> books, boolean searching, boolean tagsOnly, String filter,
                               Map<String, List<String>> tags) {
        list.removeAllViews();
        visibleBooks.clear();visibleChecks.clear();
        folderCoverDecodesThisPage = 0;
        coverDecodesThisPage=0; // 每页重置；4 次硬上限只统计真正调用 preview 的卡片
        String summary;
        if (tagsOnly && filter.isEmpty()) summary = "标签搜索";
        else if (searching) summary = (favoritesOnly ? "在珍藏中搜索" : tagsOnly ? "标签搜索" : "全局搜索")
                + " · 找到 " + books.size() + " 本";
        else if (favoritesOnly) summary = "★ 珍藏 · " + books.size() + " 本";
        else if (ALL_BOOKS.equals(folderId)) summary = "全部书籍 · " + books.size() + " 本";
        else summary = "本层 · " + folders.size() + " 个文件夹 / " + books.size() + " 本书";
        if (!selectedShelfTag.isEmpty()) summary += " · 标签：" + selectedShelfTag;
        if (statusFilter > 0) summary += " · " + statusFilterLabel();
        if (formatFilter > 0) summary += " · " + formatFilterLabel();
        if (favoritesOnly) summary += " · 珍藏";
        if (countLabel != null) {
            countLabel.setText(summary);
        } else {
            TextView status = Ui.text(this, summary, 12, Ui.color(this, UiTokens.Role.SECONDARY));
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            list.addView(status);
            Ui.gap(list, 12);
        }
        if (searchInput != null && query.isEmpty()) {
            searchInput.setHint(books.isEmpty() ? "搜索书名、作者或格式"
                    : "在 " + books.size() + " 本书中搜索…");
        }
        int totalItems = folders.size() + books.size();
        int pages = Math.max(1, (totalItems + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE);
        bookPage = Math.max(0, Math.min(bookPage, pages - 1));
        int start = bookPage * ITEMS_PER_PAGE;
        int end = Math.min(start + ITEMS_PER_PAGE, totalItems);
        LinearLayout gridRow=null;int gridColumn=0;
        int shelfWidthDp = getResources().getConfiguration().screenWidthDp - (wide() ? 264 : 32);
        int columns = wide() ? Math.max(2, shelfWidthDp / 150) : shelfWidthDp >= 308 ? 3 : 2;
        for(int i=start;i<end;i++){
            boolean isFolder = i < folders.size();
            BookStore.Book current = isFolder ? null : books.get(i - folders.size());
            if (current != null) visibleBooks.add(current);
            if (!gridMode) {
                if (isFolder) addFolderRow(list, folders.get(i));
                else addBookCard(list, current, tags.getOrDefault(current.id, Collections.emptyList()));
                continue;
            }
            if (gridColumn == 0) {
                gridRow = Ui.row(this);
                gridRow.setGravity(Gravity.TOP);
                list.addView(gridRow, new LinearLayout.LayoutParams(-1, -2));
            }
            if (isFolder) addFolderTile(gridRow, folders.get(i));
            else addBookTile(gridRow, current, tags.getOrDefault(current.id, Collections.emptyList()));
            gridColumn = (gridColumn + 1) % columns;
        }
        boolean showAddFolderTile = gridMode && !ALL_BOOKS.equals(folderId) && !searching && !organizing
                && !favoritesOnly && bookPage == pages - 1 && totalItems > 0;
        if (showAddFolderTile) {
            if (gridColumn == 0) {
                gridRow = Ui.row(this);
                gridRow.setGravity(Gravity.TOP);
                list.addView(gridRow, new LinearLayout.LayoutParams(-1, -2));
            }
            addCreateFolderTile(gridRow);
            gridColumn = (gridColumn + 1) % columns;
        }
        if(gridMode&&gridColumn>0&&gridRow!=null)for(int n=gridColumn;n<columns;n++)gridRow.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        updateSelectionCount();
        if (totalItems == 0) addShelfEmptyState(list, searching, tagsOnly, filter);
        if (pages > 1) {
            LinearLayout pager = Ui.row(this);
            Button previous = Ui.button(this, "上一页", () -> {
                bookPage--;
                renderShelf(list, true);
            },"翻到上一页书单");
            previous.setEnabled(bookPage > 0);
            pager.addView(previous, Ui.weight());
            TextView label = Ui.text(this, (bookPage + 1) + " / " + pages, 14, Ui.MUTED);
            label.setGravity(Gravity.CENTER);
            pager.addView(label, Ui.weight());
            Button next = Ui.button(this, "下一页", () -> {
                bookPage++;
                renderShelf(list, true);
            },"翻到下一页书单");
            next.setEnabled(bookPage + 1 < pages);
            pager.addView(next, Ui.weight());
            list.addView(pager);
            list.addView(Ui.text(this, "文件夹与书籍合计每页最多 " + ITEMS_PER_PAGE + " 项。", 12, Ui.MUTED));
        }
    }

    /**
     * G2 三闸门的 ②③：① opened_ 已由 renderShelf 的 latest 选出并只在 mayContinue 视图生效；
     * 这里校验进度键严格有效与文件可读（BookStore.open() 完整口径，含 SAF 授权与 SHA）。
     * 任一失败返回 null → 不显示卡，绝不显示“点开报错”的卡。只在 worker 线程对 latest 一本调用。
     */
    private ResolvedContinueReading resolveContinue(SharedPreferences reading, BookStore.Book book,
                                                    boolean mayContinue) {
        if (!mayContinue || book == null) return null;
        try {
            if (store.find(book.id) == null) return null;
            ResolvedContinueReading.Format format;
            switch (book.format) {
                case "epub": format = ResolvedContinueReading.Format.EPUB; break;
                case "pdf": format = ResolvedContinueReading.Format.PDF; break;
                case "comic": format = ResolvedContinueReading.Format.COMIC; break;
                default: format = ResolvedContinueReading.Format.TEXT; break;
            }
            int progress = reading.getInt("progress_" + book.id, -1);
            String anchor = reading.getString("anchor_" + book.id, null);
            int spine = reading.getInt("epub_chapter_" + book.id, -1);
            String cfi = reading.getString("epubCfi_" + book.id, "");
            int page = reading.getInt("pdf_page_" + book.id, -1);
            int count = reading.getInt("pdf_count_" + book.id, 0);
            int comicPage = comicPageFor(book);
            if (!ResolvedContinueReading.isReliable(format, progress, anchor, spine, cfi, page, count, comicPage))
                return null;
            // 位置文案复用 savedPosition() 的取值口径；漫画与 CFI-only 由其纯 JVM 兜底。
            String text = savedPosition(reading, book);
            if (text.isEmpty())
                text = ResolvedContinueReading.positionText(format, progress, spine, cfi, page, count, comicPage);
            if (text.isEmpty()) return null;
            // ③ 文件可读：本地 isFile/canRead；SAF 持久授权 + 内容 SHA 与 books.sha256 一致。
            try (BookAccess ignored = store.open(book)) {
                // opened() 成功即通过；位置恢复由阅读页负责，这里不手动 seek。
            }
            return new ResolvedContinueReading(book.id, book.title, format, text);
        } catch (Exception unreadable) {
            return null;
        }
    }

    /** 源章节按稳定书目 ID 查页码；未建立索引的旧归档保留历史显示名匹配。 */
    private int comicPageFor(BookStore.Book book) {
        String stable = ComicProgressStore.sourceKeyFor(book);
        if (stable != null) return new ComicProgressStore(this).page(stable);
        try {
            android.content.SharedPreferences comic = getSharedPreferences(ComicProgressStore.SP, 0);
            String keys = comic.getString(ComicProgressStore.KEY_KEYS, "");
            if (keys == null || keys.isEmpty()) return -1;
            for (String key : keys.split(",")) {
                if (key.isEmpty()) continue;
                String name = comic.getString(ComicProgressStore.KEY_NAME + key, "");
                if (book.title.equals(name)) return comic.getInt(ComicProgressStore.KEY_PAGE + key, -1);
            }
        } catch (Exception ignored) { /* 读不到独立 SP 视为无可靠进度 */ }
        return -1;
    }

    /** 紧凑续读条：左侧织布缩略封、中间书名与位置、右侧继续阅读，为首屏书架留出更多空间。 */
    private void renderContinueCard(LinearLayout slot, ResolvedContinueReading r, BookStore.Book book) {
        LinearLayout card = Ui.tokenCard(this, UiTokens.Role.ACCENT_SOFT, UiTokens.Radius.CARD);
        boolean stacked = getResources().getConfiguration().screenWidthDp < 340
                || getResources().getConfiguration().fontScale > 1.35f;
        card.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        card.setGravity(stacked ? Gravity.START : Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));

        if (!stacked) {
            android.widget.FrameLayout thumb = new android.widget.FrameLayout(this);
            thumb.setBackground(Ui.shape(Ui.bookclothColor(book.title), 6, this));
            thumb.setClipToOutline(true);
            TextView badge = Ui.text(this, displayFormat(book.format), 9, Ui.BOOKCLOTH_INK);
            badge.setGravity(Gravity.CENTER);
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            thumb.addView(badge, new android.widget.FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 48));
            thumbLp.setMarginEnd(Ui.dp(this, 10));
            card.addView(thumb, thumbLp);
        }

        LinearLayout info = Ui.column(this);
        card.addView(info, stacked ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(0, -2, 1));
        TextView heading = Ui.text(this, book.title, 15, Ui.color(this, UiTokens.Role.PRIMARY));
        heading.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.BOLD));
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(heading);
        Ui.gap(info, 2);
        TextView position = Ui.text(this, "上次阅读 · " + r.positionText, 12, Ui.color(this, UiTokens.Role.SECONDARY));
        position.setSingleLine(true);
        position.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(position);

        Button resume = Ui.primaryToken(this, "继续阅读", () -> open(book), "继续阅读 " + book.title);
        resume.setTextSize(13);
        resume.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 4));
        resume.setMinHeight(Ui.dp(this, 40));
        resume.setMinimumHeight(Ui.dp(this, 40));
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-2, -2);
        if (stacked) actionParams.topMargin = Ui.dp(this, 8);
        else actionParams.setMarginStart(Ui.dp(this, 10));
        card.addView(resume, actionParams);
        slot.addView(card);
        Ui.gap(slot, 8);
    }

    private static String savedPosition(SharedPreferences reading, BookStore.Book book) {
        String id = book.id;
        switch (book.format) {
            case "pdf":
                int count = reading.getInt("pdf_count_" + id, 0);
                int page = reading.getInt("pdf_page_" + id, -1);
                return page >= 0 && page < count ? "第 " + (page + 1) + " / " + count + " 页" : "";
            case "epub":
                int epubChapter = reading.getInt("epub_chapter_" + id, -1);
                // EPUB 首章不一定是正文；用阅读位置序号而非章节标题或完成率。
                return epubChapter >= 0 ? "阅读位置 " + ((long) epubChapter + 1) : "";
            case "comic":
                // 漫画进度由 ComicActivity 按内容键恢复，书架不推算百分比。
                return "";
            default:
                int progress = reading.getInt("progress_" + id, -1);
                return progress >= 0 && progress <= 100 ? "进度 " + progress + "%" : "";
        }
    }

    private void addShelfEmptyState(LinearLayout list, boolean searching, boolean tagsOnly, String filter) {
        boolean allBooks = ALL_BOOKS.equals(folderId);
        boolean emptyLibrary = allBooks && !searching && !favoritesOnly && formatFilter == 0 && selectedShelfTag.isEmpty();
        boolean filterActive = favoritesOnly || tagsOnly || formatFilter > 0 || !allBooks || !selectedShelfTag.isEmpty();
        // 条件串只用于展示，判断一律取自真实状态；双零时两组条件同时可见，不归咎于某一个。
        StringBuilder conditions = new StringBuilder();
        if (favoritesOnly) conditions.append("珍藏");
        if (!selectedShelfTag.isEmpty()) {
            if (conditions.length() > 0) conditions.append("、");
            conditions.append("标签：").append(selectedShelfTag);
        }
        if (formatFilter > 0) {
            if (conditions.length() > 0) conditions.append("、");
            conditions.append(formatFilterLabel());
        }
        if (tagsOnly && !filter.isEmpty()) {
            if (conditions.length() > 0) conditions.append("、");
            conditions.append("标签 ").append(filter);
        } else if (!searching && !allBooks) {
            if (conditions.length() > 0) conditions.append("、");
            conditions.append("文件夹范围");
        }
        String shownConditions = conditions.length() > 0 ? conditions.toString() : "当前文件夹范围";
        String title, message, cta, desc;
        Runnable action;
        if (searching && tagsOnly && filter.isEmpty()) {
            title = "请输入标签名"; message = "例如：#旅行；当前范围与筛选会保留。";
            cta = "输入标签"; desc = "聚焦搜索框以输入标签名"; action = this::focusSearchInput;
        } else if (searching && filterActive) {
            title = "没有匹配的书籍";
            message = "已保留关键词「" + filter + "」与筛选条件（" + shownConditions + "）。可清除筛选或修改关键词。";
            cta = "清除筛选"; desc = "清除筛选条件，保留关键词"; action = this::clearFiltersKeepKeyword;
        } else if (searching) {
            title = "没有匹配的书籍";
            message = "已保留关键词「" + filter + "」；试试更短的书名、作者或标签。";
            cta = "修改关键词"; desc = "聚焦搜索框以修改搜索词"; action = this::focusSearchInput;
        } else if (emptyLibrary) {
            title = "从本地文件开始阅读";
            message = "导入本地书籍后即可在这里继续阅读；本地导入不需要扩展包，离线也能使用。";
            cta = "导入本机书籍"; desc = cta; action = this::openLocalBookImport;
        } else if (filterActive) {
            title = "没有符合筛选条件的书籍";
            message = "已应用：" + shownConditions + "；关键词与合集范围会保留。";
            cta = "清除筛选"; desc = "清除筛选条件，保留关键词"; action = this::clearFiltersKeepKeyword;
        } else {
            title = folderId == null ? "还没有来源文件夹" : "此文件夹为空";
            message = folderId == null ? "可通过「导入本机书籍」扫描文件夹后阅读。"
                    : "当前层没有直接归档的书籍或子文件夹；可导入文件或返回上层。";
            cta = "清除筛选"; desc = "清除筛选条件，保留关键词"; action = this::clearFiltersKeepKeyword;
        }
        // SURFACE 卡 + 58dp ACCENT_SOFT 图标底；次级文字只放 SURFACE（4.88:1），不碰 SOFT。
        LinearLayout panel = Ui.tokenCard(this, UiTokens.Role.SURFACE, UiTokens.Radius.CARD);
        int pad = UiTokens.spacingDp(UiTokens.Spacing.LG);
        Ui.pad(panel, pad);
        TextView icon = Ui.text(this, "▤", 25, Ui.color(this, UiTokens.Role.ACCENT));
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.ACCENT_SOFT),
                UiTokens.radiusDp(UiTokens.Radius.PILL), this));
        panel.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 58)));
        Ui.gap(panel, UiTokens.spacingDp(UiTokens.Spacing.MD));
        panel.addView(Ui.tokenText(this, title, UiTokens.Typography.GROUP_TITLE, UiTokens.Role.PRIMARY));
        Ui.gap(panel, UiTokens.spacingDp(UiTokens.Spacing.XS));
        panel.addView(Ui.tokenText(this, message, UiTokens.Typography.BODY, UiTokens.Role.SECONDARY));
        if (searching && filterActive) {
            Ui.gap(panel, UiTokens.spacingDp(UiTokens.Spacing.XS));
            panel.addView(Ui.tokenText(this, "关键词：" + filter + " · 筛选：" + shownConditions,
                    UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        }
        Ui.gap(panel, UiTokens.spacingDp(UiTokens.Spacing.MD));
        // 每屏至多一个 PRIMARY：空库时标题栏导入已是 primary，此处 CTA 降次；
        // 搜索/筛选无结果时标题栏导入降次，此处 CTA 升 primary。
        if (emptyLibrary) {
            panel.addView(Ui.secondaryToken(this, cta, action, desc));
        } else {
            panel.addView(Ui.primaryToken(this, cta, action, desc));
            if (searching && filterActive) {
                Ui.gap(panel, UiTokens.spacingDp(UiTokens.Spacing.SM));
                panel.addView(Ui.secondaryToken(this, "修改关键词", this::focusSearchInput,
                        "聚焦搜索框以修改搜索词"));
            }
        }
        list.addView(panel, new LinearLayout.LayoutParams(-1, -2));
    }

    /** 空态 CTA「清除筛选」：清掉珍藏/文件夹/标签查询(#tag)筛选，但保留纯文字关键词与搜索框输入。 */
    private void clearFiltersKeepKeyword() {
        if (favoritesOnly) getSharedPreferences("shelf", 0).edit().putBoolean("favoritesOnly", false).apply();
        favoritesOnly = false;
        folderId = ALL_BOOKS;
        folderLabel = "全部书籍";
        ancestorIds.clear();
        ancestorIds.add("");
        ancestorLabels.clear();
        ancestorLabels.add(ROOT_LABEL);
        // 标签查询以 #tag 形式存在 query 中，属于筛选需清掉；纯文字关键词必须原样保留。
        if (searchKey(query).trim().startsWith("#")) query = "";
        selectedShelfTag = "";
        formatFilter = 0; // 格式也是筛选，清除时一并复位；排序与布局不动。
        statusFilter = 0;
        bookPage = 0;
        clearForScopeChange();
        show();
    }

    /** 空态 CTA「换个关键词」：聚焦并全选搜索词，用户可直接输入新词覆盖。 */
    private void focusSearchInput() {
        if (searchInput != null) {
            searchInput.requestFocus();
            searchInput.selectAll();
            android.view.inputmethod.InputMethodManager keyboard =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void addFolderRow(LinearLayout list, BookStore.Folder folder) {
        LinearLayout row = Ui.tokenCard(this, UiTokens.Role.SURFACE, UiTokens.Radius.CARD);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Ui.pad(row, 12);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = Ui.dp(this, 8);
        list.addView(row, params);
        LinearLayout preview = Ui.column(this);
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        preview.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        LinearLayout.LayoutParams previewSize = new LinearLayout.LayoutParams(Ui.dp(this, 64), -2);
        previewSize.setMarginEnd(Ui.dp(this, 10));
        row.addView(preview, previewSize);
        populateFolderPreview(preview, folder, false);
        LinearLayout info = Ui.column(this);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = Ui.text(this, folder.name, 16, Ui.color(this, UiTokens.Role.PRIMARY));
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        name.setMaxLines(2);
        info.addView(name);
        info.addView(Ui.micro(this, folder.bookCount + " 本（当前层）"));
        row.addView(Ui.text(this, "›", 20, Ui.color(this, UiTokens.Role.SECONDARY)));
        bindFolderActions(row, folder);
    }

    private void addFolderTile(LinearLayout row, BookStore.Folder folder) {
        LinearLayout tile = shelfTile(row);
        android.widget.FrameLayout frame = shelfCoverFrame();
        frame.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 2));
        frame.setElevation(Ui.dp(this, 3));
        frame.setClipToOutline(true);
        LinearLayout preview = Ui.column(this);
        Ui.pad(preview, 6);
        preview.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        frame.addView(preview, new android.widget.FrameLayout.LayoutParams(-1, -1));
        tile.addView(frame, new LinearLayout.LayoutParams(-1, -2));
        populateFolderPreview(preview, folder, true);
        Ui.gap(tile, 6);
        TextView name = Ui.text(this, folder.name, 14, Ui.color(this, UiTokens.Role.PRIMARY));
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        name.setMinLines(2);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tile.addView(name);
        tile.addView(Ui.micro(this, folder.bookCount + " 本"));
        bindFolderActions(tile, folder);
    }

    private void addCreateFolderTile(LinearLayout row) {
        LinearLayout tile = shelfTile(row);
        android.widget.FrameLayout frame = shelfCoverFrame();
        frame.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SOFT),
                Ui.color(this, UiTokens.Role.DIVIDER), UiTokens.radiusDp(UiTokens.Radius.COVER)));
        frame.setClipToOutline(true);
        TextView plus = Ui.text(this, "＋", 30, Ui.color(this, UiTokens.Role.SECONDARY));
        plus.setGravity(Gravity.CENTER);
        plus.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(plus, new android.widget.FrameLayout.LayoutParams(-1, -1));
        tile.addView(frame, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(tile, 6);
        TextView label = Ui.text(this, "新建文件夹", 13, Ui.color(this, UiTokens.Role.SECONDARY));
        label.setSingleLine();
        tile.addView(label);
        tile.setContentDescription("新建文件夹");
        tile.setFocusable(true);
        tile.setOnClickListener(v -> createFolder());
    }

    private void bindFolderActions(View view, BookStore.Folder folder) {
        view.setContentDescription("打开文件夹 " + folder.name + "，" + folder.bookCount + " 本，当前层");
        view.setFocusable(true);
        view.setOnClickListener(v -> enterFolder(folder));
        if (!BookStore.UNCLASSIFIED.equals(folder.id)) bindShelfDrop(view, null, folder);
        if (!BookStore.UNCLASSIFIED.equals(folder.id)) view.setOnLongClickListener(v -> {
            showFolderActions(folder.id, folder.name, false);
            return true;
        });
    }

    private void populateFolderPreview(LinearLayout preview, BookStore.Folder folder, boolean grid) {
        long request = libraryRequest;
        for (int i = 0; i < 2; i++) {
            LinearLayout pair = Ui.row(this);
            preview.addView(pair, new LinearLayout.LayoutParams(-1, grid ? 0 : -2, grid ? 1 : 0));
            for (int j = 0; j < 2; j++) {
                if (grid) addFolderMiniCover(pair, null, request);
                else addPreviewCover(pair, null, i * 2 + j);
            }
        }
        worker.execute(() -> {
            if (request != libraryRequest) return;
            try {
                List<BookStore.Book> covers = store.folderPreview(folder.id);
                runOnUiThread(() -> {
                    if (request != libraryRequest || !preview.isAttachedToWindow() || isDestroyed()) return;
                    for (int i = 0; i < 2; i++) {
                        LinearLayout pair = (LinearLayout) preview.getChildAt(i);
                        pair.removeAllViews();
                        for (int j = 0; j < 2; j++) {
                            int slot = i * 2 + j;
                            BookStore.Book book = slot < covers.size() ? covers.get(slot) : null;
                            if (grid) addFolderMiniCover(pair, book, request);
                            else addPreviewCover(pair, book, slot);
                        }
                    }
                });
            } catch (java.io.IOException | android.database.SQLException failure) {
                Log.w("OpenLeaf", "Unable to load folder preview", failure);
            }
        });
    }

    private void addFolderMiniCover(LinearLayout pair, BookStore.Book book, long request) {
        android.widget.FrameLayout mini = new android.widget.FrameLayout(this);
        int background = book == null ? Ui.color(this, UiTokens.Role.SOFT) : Ui.bookclothColor(book.title);
        mini.setBackground(new ShelfJacketDrawable(background));
        mini.setClipToOutline(true);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
        int gutter = Ui.dp(this, 2);
        size.setMargins(gutter, gutter, gutter, gutter);
        pair.addView(mini, size);
        if (book == null) return;
        TextView title = Ui.text(this, book.title, 9, Ui.BOOKCLOTH_INK);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(android.graphics.Typeface.SERIF);
        title.setMaxLines(3);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ui.pad(title, 3);
        mini.addView(title, new android.widget.FrameLayout.LayoutParams(-1, -1));
        BookMetadataStore.Card card = cardMetadata.get(book.id);
        // Small folder thumbnails have a separate budget; they cannot starve regular book covers.
        if (card == null || card.coverName.isEmpty() || folderCoverDecodesThisPage >= ITEMS_PER_PAGE * 4) return;
        folderCoverDecodesThisPage++;
        android.widget.ImageView image = new android.widget.ImageView(this);
        image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        mini.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -1));
        worker.execute(() -> {
            if (request != libraryRequest) return;
            try {
                android.graphics.Bitmap bitmap = CoverCache.preview(this, card.coverName, 180);
                if (bitmap != null) runOnUiThread(() -> {
                    if (request == libraryRequest && !isDestroyed() && image.isAttachedToWindow()) {
                        image.setImageBitmap(bitmap);
                        title.setVisibility(View.INVISIBLE);
                    }
                });
            } catch (Exception failure) {
                Log.w("OpenLeaf", "Unable to decode folder cover", failure);
            }
        });
    }

    private static int bookProgressPercent(SharedPreferences reading, BookStore.Book book) {
        if ("pdf".equals(book.format)) {
            int count = reading.getInt("pdf_count_" + book.id, 0);
            return count > 0 ? Math.round(100f * (reading.getInt("pdf_page_" + book.id, 0) + 1) / count) : 0;
        }
        return Math.max(0, reading.getInt("progress_" + book.id, 0));
    }

    private void showFolderActions(String id, String name, boolean inside) {
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 22));
        card.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 14));

        AlertDialog dialog = new AlertDialog.Builder(this).setView(card).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }

        LinearLayout header = Ui.row(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, name, 18, Ui.color(this, UiTokens.Role.PRIMARY));
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button renameBtn = capsuleIconButton("✎", () -> {
            dialog.dismiss();
            Intent intent = new Intent(this, OrganizeBooksActivity.class).putExtra("action", "rename")
                    .putExtra("folderId", id).putExtra("folderName", name);
            startActivityForResult(intent, inside ? REQUEST_CURRENT_FOLDER_ACTION : REQUEST_ORGANIZE);
        }, "重命名分组 " + name, Ui.color(this, UiTokens.Role.ACCENT));
        renameBtn.setTextSize(18);
        header.addView(renameBtn);
        card.addView(header);
        Ui.gap(card, 12);

        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        LinearLayout booksRow = Ui.row(this);
        booksRow.addView(Ui.micro(this, "正在读取分组书籍…"));
        strip.addView(booksRow);
        card.addView(strip, new LinearLayout.LayoutParams(-1, -2));

        worker.execute(() -> {
            try {
                List<BookStore.Book> previewBooks = store.folderPreview(id);
                SharedPreferences reading = getSharedPreferences("reader", MODE_PRIVATE);
                runOnUiThread(() -> {
                    if (isDestroyed() || !dialog.isShowing()) return;
                    booksRow.removeAllViews();
                    if (previewBooks.isEmpty()) {
                        booksRow.addView(Ui.micro(this, "当前分组暂无书籍"));
                        return;
                    }
                    for (BookStore.Book b : previewBooks) {
                        LinearLayout item = Ui.column(this);
                        android.widget.FrameLayout cover = new android.widget.FrameLayout(this);
                        cover.setBackground(Ui.shape(Ui.bookclothColor(b.title), 8, this));
                        cover.setClipToOutline(true);
                        TextView ct = Ui.text(this, b.title, 11, Ui.BOOKCLOTH_INK);
                        ct.setTypeface(android.graphics.Typeface.SERIF);
                        ct.setGravity(Gravity.CENTER);
                        ct.setMaxLines(3);
                        ct.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        Ui.pad(ct, 6);
                        cover.addView(ct, new android.widget.FrameLayout.LayoutParams(-1, -1));
                        item.addView(cover, new LinearLayout.LayoutParams(Ui.dp(this, 86), Ui.dp(this, 120)));
                        Ui.gap(item, 6);
                        TextView bt = Ui.text(this, b.title, 12, Ui.color(this, UiTokens.Role.PRIMARY));
                        bt.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                        bt.setSingleLine(true);
                        bt.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        item.addView(bt, new LinearLayout.LayoutParams(Ui.dp(this, 86), -2));
                        int pct = bookProgressPercent(reading, b);
                        item.addView(Ui.micro(this, pct > 0 ? pct + "%" : "未读"));
                        item.setFocusable(true);
                        item.setContentDescription("打开 " + b.title);
                        item.setOnClickListener(v -> {
                            dialog.dismiss();
                            open(b);
                        });
                        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, -2);
                        ilp.setMarginEnd(Ui.dp(this, 10));
                        booksRow.addView(item, ilp);
                    }
                });
            } catch (Exception ignored) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && dialog.isShowing()) {
                        booksRow.removeAllViews();
                        booksRow.addView(Ui.micro(this, "暂时无法读取分组预览"));
                    }
                });
            }
        });

        Ui.gap(card, 16);
        LinearLayout footer = Ui.row(this);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button dissolve = Ui.linkButton(this, "解散", () -> {
            dialog.dismiss();
            Intent intent = new Intent(this, OrganizeBooksActivity.class).putExtra("action", "delete")
                    .putExtra("folderId", id).putExtra("folderName", name);
            startActivityForResult(intent, inside ? REQUEST_CURRENT_FOLDER_ACTION : REQUEST_ORGANIZE);
        }, "解散分组 " + name);
        dissolve.setTextColor(Ui.color(this, UiTokens.Role.DANGER));
        footer.addView(dissolve);
        if (inside) {
            Button editBooks = Ui.linkButton(this, "编辑", () -> {
                dialog.dismiss();
                organizing = true;
                show();
            }, "批量编辑分组书籍");
            footer.addView(editBooks);
        } else {
            Button closeBtn = Ui.linkButton(this, "关闭", dialog::dismiss, "关闭分组预览");
            footer.addView(closeBtn);
        }
        card.addView(footer);
        dialog.show();
    }

    private void addPreviewCover(LinearLayout pair, BookStore.Book book, int slot) {
        String glyph = book == null || book.title.isEmpty() ? "" : book.title.substring(0, book.title.offsetByCodePoints(0, 1));
        boolean accent = book != null && slot % 3 == 0;
        TextView cover = Ui.text(this, glyph, 12, Ui.color(this, accent ? UiTokens.Role.ON_ACCENT : UiTokens.Role.PRIMARY));
        cover.setGravity(Gravity.CENTER);
        cover.setTypeface(android.graphics.Typeface.SERIF);
        cover.setBackground(Ui.shape(Ui.color(this, accent ? UiTokens.Role.ACCENT : UiTokens.Role.SOFT), 4, this));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, Ui.dp(this, 22), 1);
        size.setMargins(0, 0, Ui.dp(this, 3), Ui.dp(this, 3));
        pair.addView(cover, size);
    }

    private static boolean hasMatchingTag(Map<String, List<String>> tags, String id, String filter) {
        for (String tag : tags.getOrDefault(id, Collections.emptyList())) {
            if (searchKey(tag).contains(filter)) return true;
        }
        return false;
    }

    private static String searchKey(String text) { return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT); }

    /** 书卡标签渲染为可点 pill：点标签按该标签筛选（R-A-11）。intent 只带 EXTRA_TAG，
     *  旧筛选由接收端 applyTagQuery 归零；不 finish 书库，返回键可回到原书库。 */
    private void addTagPills(LinearLayout container, List<String> tags, int color, int textSize) {
        if (tags == null || tags.isEmpty()) return;
        LinearLayout row = Ui.row(this);
        for (String tag : tags) {
            final String target = tag;
            Button pill = Ui.button(this, "#" + target, () -> {
                Intent i = new Intent(this, MainActivity.class);
                i.putExtra(EXTRA_TAG, target);
                startActivity(i);
            }, "按标签" + target + "筛选");
            pill.setTextColor(color);
            pill.setTextSize(textSize);
            // 视觉轻量：去 Ui.button 默认 44dp 最小尺寸，收紧 padding。
            pill.setMinHeight(0); pill.setMinimumHeight(0);
            pill.setMinWidth(0); pill.setMinimumWidth(0);
            pill.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, Ui.dp(this, 6), 0);
            pill.setLayoutParams(lp);
            row.addView(pill);
        }
        container.addView(row);
    }

    private void addBookCard(LinearLayout list, BookStore.Book book, List<String> tags) {
        LinearLayout card = Ui.tokenCard(this, UiTokens.Role.SURFACE, UiTokens.Radius.CARD);
        card.setOrientation(LinearLayout.HORIZONTAL);
        Ui.pad(card, 12);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = Ui.dp(this, 8);
        list.addView(card, params);
        if (organizing) {
            CheckBox check = new CheckBox(this);
            check.setChecked(selectedBookIds.contains(book.id));
            check.setContentDescription("选择书籍 " + book.title);
            check.setOnCheckedChangeListener((button, checked) -> setBookSelected(book.id, checked));
            card.addView(check);
            visibleChecks.put(book.id, check);
        }
        android.widget.FrameLayout coverFrame = new android.widget.FrameLayout(this);
        coverFrame.setBackground(Ui.shape(Ui.coverTint(this, book.title), UiTokens.radiusDp(UiTokens.Radius.COVER), this));
        coverFrame.addView(Ui.verticalTitle(this, book.title, 12, Ui.color(this, UiTokens.Role.PRIMARY), 5),
                new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        card.addView(coverFrame, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 92)));
        LinearLayout info = Ui.column(this);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, -2, 1);
        infoParams.leftMargin = Ui.dp(this, 14);
        card.addView(info, infoParams);
        LinearLayout titleLine = Ui.row(this);
        TextView title = Ui.text(this, book.title, 16, Ui.color(this, UiTokens.Role.PRIMARY));
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setMaxLines(2);
        titleLine.addView(title, Ui.weight());
        BookMetadataStore.Card meta = cardMetadata.get(book.id);
        if (meta != null && meta.favorite) {
            // 星标是装饰色，刻意不随主题变化。
            TextView star = Ui.text(this, "★", 15, 0xFFB86A3B); // 素笺 --accent-warm
            star.setContentDescription("已珍藏");
            titleLine.addView(star);
        }
        info.addView(titleLine);
        Ui.gap(info, 4);
        SharedPreferences prefs = getSharedPreferences("reader", 0);
        int progress = prefs.getInt("progress_" + book.id, 0);
        if (book.format.equals("pdf")) {
            int count = prefs.getInt("pdf_count_" + book.id, 0);
            progress = count > 0 ? Math.round(100f * (prefs.getInt("pdf_page_" + book.id, 0) + 1) / count) : 0;
        }
        info.addView(Ui.text(this, book.format.toUpperCase(Locale.ROOT) + " · "
                + (progress == 0 ? "尚未开始" : "已读 " + progress + "%"), 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        int pending = ChapterUpdateChecker.pendingCount(this, book.id);
        if (pending > 0) info.addView(Ui.text(this, "● 有 " + pending + " 章更新", 12, Ui.color(this, UiTokens.Role.ACCENT)));
        addTagPills(info, tags, Ui.color(this, UiTokens.Role.SECONDARY), 11);
        if (!organizing) {
            LinearLayout actions = Ui.row(this);
            actions.setGravity(Gravity.END);
            Button details = Ui.linkButton(this, "详情", () -> startActivity(new Intent(this, BookDetailActivity.class).putExtra("bookId", book.id)), "书籍详情 " + book.title);
            details.setTextSize(12);
            Button delete = Ui.linkButton(this, "删除", () -> openDelete(book), "删除选项 " + book.title);
            delete.setTextSize(12);
            actions.addView(details);
            actions.addView(delete);
            info.addView(actions);
        }
        card.setContentDescription("打开 " + book.title);
        card.setOnClickListener(v -> { if (organizing) toggleBook(book.id); else open(book); });
        card.setOnLongClickListener(v -> { if (organizing) toggleBook(book.id); else showBookMenu(book); return true; });
    }

    private LinearLayout shelfTile(LinearLayout row) {
        LinearLayout tile = Ui.column(this);
        tile.setPadding(Ui.dp(this, 7), Ui.dp(this, 4), Ui.dp(this, 7), Ui.dp(this, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.bottomMargin = Ui.dp(this, 18);
        row.addView(tile, lp);
        return tile;
    }

    private android.widget.FrameLayout shelfCoverFrame() {
        boolean wall = hideBookTitles && !organizing && gridMode;
        return new android.widget.FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.EXACTLY) {
                    int height = Math.round(View.MeasureSpec.getSize(widthSpec) * (wall ? 1.60f : 1.40f));
                    heightSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
    }

    private static boolean hasExactShelfTag(Map<String, List<String>> tags, String bookId, String key) {
        for (String name : tags.getOrDefault(bookId, Collections.emptyList())) {
            if (searchKey(name).equals(key)) return true;
        }
        return false;
    }

    private void addBookTile(LinearLayout row, BookStore.Book book, List<String> tags) {
        LinearLayout tile = shelfTile(row);
        boolean wall = hideBookTitles && !organizing && gridMode;
        android.widget.FrameLayout coverFrame = shelfCoverFrame();
        coverFrame.setBackground(new ShelfJacketDrawable(Ui.bookclothColor(book.title)));
        coverFrame.setElevation(Ui.dp(this, 3));
        coverFrame.setClipToOutline(true);
        // 左侧细书脊高光条，增强实体书封层次感。
        View spine = new View(this);
        spine.setBackgroundColor(0x24FFFFFF);
        spine.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.FrameLayout.LayoutParams spineLp =
                new android.widget.FrameLayout.LayoutParams(Ui.dp(this, 3), -1, Gravity.START);
        spineLp.setMarginStart(Ui.dp(this, 5));
        coverFrame.addView(spine, spineLp);
        TextView mark = Ui.text(this, displayFormat(book.format), 9, Ui.BOOKCLOTH_INK_SUB);
        mark.setGravity(Gravity.CENTER);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.FrameLayout.LayoutParams markParams =
                new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        markParams.setMargins(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 8), 0);
        coverFrame.addView(mark, markParams);
        TextView jacketTitle = Ui.text(this, book.title, 13, Ui.BOOKCLOTH_INK);
        jacketTitle.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
        jacketTitle.setGravity(Gravity.CENTER);
        jacketTitle.setMaxLines(3);
        jacketTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        jacketTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.FrameLayout.LayoutParams titleParams =
                new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        titleParams.setMargins(Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 10));
        coverFrame.addView(jacketTitle, titleParams);
        BookMetadataStore.Card metadata = cardMetadata.get(book.id);
        boolean hasCover = metadata != null && !metadata.coverName.isEmpty();
        if (hasCover && coverDecodesThisPage < ITEMS_PER_PAGE) {
            coverDecodesThisPage++;
            final String coverName = metadata.coverName;
            android.widget.ImageView image = new android.widget.ImageView(this);
            image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            image.setVisibility(View.INVISIBLE);
            coverFrame.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -1));
            long request = libraryRequest;
            worker.execute(() -> {
                try {
                    if (request != libraryRequest || isDestroyed()) return;
                    android.graphics.Bitmap bitmap = CoverCache.preview(this, coverName, 420);
                    runOnUiThread(() -> {
                        if (!isDestroyed() && request == libraryRequest && image.isAttachedToWindow() && bitmap != null) {
                            image.setImageBitmap(bitmap);
                            image.setVisibility(View.VISIBLE);
                        }
                    });
                } catch (Exception failure) { Log.w("OpenLeaf", "Unable to load shelf cover", failure); }
            });
        }
        coverFrame.setContentDescription("打开 " + book.title);
        tile.addView(coverFrame, new LinearLayout.LayoutParams(-1, -2));
        coverFrame.setOnClickListener(v -> { if (organizing) toggleBook(book.id); else open(book); });
        coverFrame.setLongClickable(true);
        coverFrame.setOnLongClickListener(v -> { if (organizing) toggleBook(book.id); else startShelfDrag(v, book); return true; });
        bindShelfDrop(coverFrame, book, null);
        if (!wall) {
            Ui.gap(tile, 4);
            TextView title = Ui.text(this, book.title, 14, Ui.color(this, UiTokens.Role.PRIMARY));
            title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            title.setSingleLine();
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(title);

            SharedPreferences reading = getSharedPreferences("reader", 0);
            int progress = bookProgressPercent(reading, book);
            String status = progress > 0 ? "已读 " + progress + "%" : "未读";
            LinearLayout statusRow = Ui.row(this);
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView progressLabel = Ui.micro(this, status);
            progressLabel.setSingleLine();
            progressLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
            statusRow.addView(progressLabel, Ui.weight());
            if (!organizing) {
                statusRow.addView(shelfBookMenu(book), new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
            }
            tile.addView(statusRow, new LinearLayout.LayoutParams(-1, -2));

            if (metadata != null && !metadata.author.isEmpty()) {
                TextView author = Ui.text(this, metadata.author, 11, Ui.color(this, UiTokens.Role.SECONDARY));
                author.setSingleLine();
                author.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tile.addView(author);
            }
            int pending = ChapterUpdateChecker.pendingCount(this, book.id);
            if (pending > 0) tile.addView(Ui.text(this, "● 有 " + pending + " 章更新", 11, Ui.color(this, UiTokens.Role.ACCENT)));
            addTagPills(tile, tags, Ui.color(this, UiTokens.Role.SECONDARY), 11);
        }
        if (organizing) {
            CheckBox check = new CheckBox(this);
            check.setText("选择");
            check.setChecked(selectedBookIds.contains(book.id));
            check.setContentDescription("选择书籍 " + book.title);
            check.setOnCheckedChangeListener((v, checked) -> setBookSelected(book.id, checked));
            tile.addView(check);
            visibleChecks.put(book.id, check);
        }
        tile.setContentDescription("打开 " + book.title);
        tile.setOnClickListener(v -> { if (organizing) toggleBook(book.id); else open(book); });
        tile.setLongClickable(true);
        tile.setOnLongClickListener(v -> { if (organizing) toggleBook(book.id); else showBookMenu(book); return true; });
        if (wall) tile.addView(shelfBookMenu(book), new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
    }

    private TextView shelfBookMenu(BookStore.Book book) {
        TextView more = Ui.text(this, "⋯", 20, Ui.color(this, UiTokens.Role.SECONDARY));
        more.setGravity(Gravity.CENTER);
        more.setContentDescription("管理书籍 " + book.title);
        more.setFocusable(true);
        more.setOnClickListener(v -> showBookMenu(book));
        return more;
    }

    private void startShelfDrag(View view, BookStore.Book book) {
        if (shelfDropRunning) return;
        view.startDragAndDrop(android.content.ClipData.newPlainText("OpenLeaf book", book.id),
                new View.DragShadowBuilder(view), new ShelfDrag(book), 0);
    }

    private void bindShelfDrop(View view, BookStore.Book target, BookStore.Folder folder) {
        view.setOnDragListener((v, event) -> {
            if (!(event.getLocalState() instanceof ShelfDrag) || organizing) return false;
            ShelfDrag drag = (ShelfDrag) event.getLocalState();
            if (target != null && target.id.equals(drag.book.id)) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED: return !shelfDropRunning;
                case DragEvent.ACTION_DRAG_ENTERED: v.setAlpha(.65f); return true;
                case DragEvent.ACTION_DRAG_EXITED:
                case DragEvent.ACTION_DRAG_ENDED: v.setAlpha(1f); return true;
                case DragEvent.ACTION_DROP:
                    v.setAlpha(1f);
                    if (shelfDropRunning) return false;
                    if (target != null) promptShelfGroup(drag.book, target);
                    else addShelfGroupBook(drag.book, folder);
                    return true;
                default: return true;
            }
        });
    }

    private void promptShelfGroup(BookStore.Book first, BookStore.Book second) {
        final String parent = currentArchiveFolder();
        EditText name = new EditText(this);
        name.setSingleLine(true); name.setHint("分组名称"); name.setText("新分组"); name.selectAll();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("创建书籍分组")
                .setMessage("将两本书加入新分组，保留已有分组。")
                .setView(name).setNegativeButton("取消", null).setPositiveButton("创建", null).create();
        shelfGroupDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (shelfGroupDialog == dialog) shelfGroupDialog = null;
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (shelfDropRunning) return;
            shelfDropRunning = true;
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            String label = name.getText().toString();
            worker.execute(() -> {
                try {
                    String id = store.groupBooks(parent, label, java.util.Arrays.asList(first.id, second.id));
                    runOnUiThread(() -> {
                        shelfDropRunning = false;
                        if (isDestroyed()) return;
                        dialog.dismiss(); renderShelf(shelfList, false);
                        Toast.makeText(this, "已创建分组，可在文件夹中查看", Toast.LENGTH_LONG).show();
                    });
                } catch (Exception failure) {
                    Log.w("OpenLeaf", "Unable to create shelf group", failure);
                    runOnUiThread(() -> {
                        shelfDropRunning = false;
                        if (isDestroyed() || !dialog.isShowing()) return;
                        name.setError(exceptionMessage(failure));
                        dialog.setCancelable(true);
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    });
                }
            });
        }));
        dialog.show();
    }

    private void addShelfGroupBook(BookStore.Book book, BookStore.Folder folder) {
        shelfDropRunning = true;
        worker.execute(() -> {
            String result;
            try {
                store.organizeBooks(Collections.singletonList(book.id), folder.id, null, false);
                result = "已加入分组，原有归属保持不变";
            } catch (Exception failure) {
                Log.w("OpenLeaf", "Unable to add book to shelf group", failure);
                result = "加入失败：" + exceptionMessage(failure);
            }
            final String message = result;
            runOnUiThread(() -> {
                shelfDropRunning = false;
                if (isDestroyed()) return;
                renderShelf(shelfList, false);
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            });
        });
    }

    /** 书卡长按菜单：支持直接进入编辑书籍详情，在线书多一项「检查更新」。 */
    private void showBookMenu(BookStore.Book book){
        boolean online = new OnlineBookStore(this).findByBookId(book.id) != null;
        List<String> items = new ArrayList<>();
        items.add("编辑书籍详情");
        items.add("阅读");
        items.add("加入分组");
        items.add("与其它书建组");
        if (online) items.add("检查更新");
        items.add("删除");
        AlertDialog menuDialog = new AlertDialog.Builder(this).setTitle(book.title)
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    String action = items.get(which);
                    if ("编辑书籍详情".equals(action))
                        startActivity(new Intent(this, BookDetailActivity.class).putExtra("bookId", book.id));
                    else if ("阅读".equals(action)) open(book);
                    else if ("加入分组".equals(action)) {
                        startActivityForResult(new Intent(this, OrganizeBooksActivity.class)
                                .putExtra("action", "add")
                                .putStringArrayListExtra("bookIds", new ArrayList<>(Collections.singletonList(book.id))), REQUEST_ORGANIZE);
                    }
                    else if ("与其它书建组".equals(action)) pickGroupPartner(book);
                    else if ("检查更新".equals(action)) checkBookUpdates(book);
                    else openDelete(book);
                }).create();
        shelfBookMenuDialog = menuDialog;
        menuDialog.setOnDismissListener(ignored -> {
            if (shelfBookMenuDialog == menuDialog) shelfBookMenuDialog = null;
        });
        menuDialog.show();
    }

    /**
     * 拖拽成组的显式入口（无障碍/键盘替代）：拖书 A 到书 B 会建组，
     * 但拖拽是纯指针操作，读屏与键盘用户无法使用。这里选第二本书后
     * 复用 {@link #promptShelfGroup(BookStore.Book, BookStore.Book)}，
     * 保证菜单路径与拖拽路径产生完全相同的结果。
     */
    private void pickGroupPartner(BookStore.Book first) {
        List<BookStore.Book> others = new ArrayList<>();
        for (BookStore.Book b : visibleBooks) if (!b.id.equals(first.id)) others.add(b);
        if (others.isEmpty()) {
            Toast.makeText(this, "当前列表没有其它书可选", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[others.size()];
        for (int i = 0; i < others.size(); i++) names[i] = others.get(i).title;
        new AlertDialog.Builder(this)
                .setTitle("与哪本书建组：" + first.title)
                .setMessage("将这两本书加入新分组，保留已有分组。")
                .setItems(names, (d, which) -> promptShelfGroup(first, others.get(which)))
                .setNegativeButton("取消", null).show();
    }

    /** 真抓一次远端目录，发现新章就给角标并提供「重新解析」。 */
    private void checkBookUpdates(BookStore.Book book){
        worker.execute(() -> {
            OnlineBookStore.OnlineBook binding = new OnlineBookStore(this).findByBookId(book.id);
            final ChapterUpdateChecker.Result result = binding == null
                    ? new ChapterUpdateChecker.Result(book.id, book.title,
                            ChapterUpdateChecker.Status.NO_META, "未找到在线书绑定", 0, 0, 0)
                    : ChapterUpdateChecker.check(this, binding, new android.os.CancellationSignal());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, ChapterUpdateChecker.describe(result), Toast.LENGTH_LONG).show();
                if (!result.canReparse()) return;
                String message = result.status == ChapterUpdateChecker.Status.RULE_CHANGED
                        ? "书源规则已变化，需要重新抓目录；进度与已缓存章节会保留。"
                        : "远端目录新增 " + result.added + " 章；重新解析会保留进度与缓存。";
                new AlertDialog.Builder(this).setTitle("在线书有更新")
                        .setMessage(message)
                        .setPositiveButton("重新解析", (d, w) -> reparseOnlineBook(book))
                        .setNegativeButton("稍后", null).show();
            });
        });
    }

    private void reparseOnlineBook(BookStore.Book book){
        worker.execute(() -> {
            OnlineBookReparser.Result result = new OnlineBookReparser(this).reparse(book.id);
            if (result.success) ChapterUpdateChecker.clearPending(this, book.id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, result.success
                        ? "已更新目录，共 " + result.chapterCount + " 章" : result.message,
                        Toast.LENGTH_LONG).show();
                if (result.success) recreate();
            });
        });
    }

    private void openDelete(BookStore.Book book){
        startActivity(new Intent(this,DeleteBookActivity.class).putExtra("bookId",book.id));
    }

    private void open(BookStore.Book book) {
        try {
            // 阶段 2-B：漫画走 ComicActivity（与 BookDetailActivity 路由对称），其余格式不变
            Class<?> reader = "comic".equals(book.format) ? ComicActivity.class
                    : book.format.equals("pdf") ? PdfActivity.class
                    : book.format.equals("epub") ? EpubActivity.class : ReaderActivity.class;
            Intent intent = new Intent(this, reader);
            intent.putExtra("bookId", book.id);
            intent.putExtra("format", book.format);
            intent.putExtra("title", book.title);
            getSharedPreferences("reader",0).edit().putLong("opened_"+book.id,System.currentTimeMillis()).apply();
            startActivity(intent);
        } catch (Exception e) { error("无法打开书籍", e); }
    }

    // ---------- 拖拽批量导入（缺口 3 / Q4）----------

    private boolean onDrag(View view, DragEvent event) {
        if (event.getLocalState() instanceof ShelfDrag) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return true; // 不依赖文件管理器是否填 ClipDescription
            case DragEvent.ACTION_DRAG_ENTERED:
                if (root != null) root.setAlpha(0.85f);
                if (!dragHintShown) {
                    dragHintShown = true;
                    Toast.makeText(this, "松开即可批量导入（最多 20 个文件）", Toast.LENGTH_SHORT).show();
                }
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
            case DragEvent.ACTION_DRAG_ENDED:
                if (root != null) root.setAlpha(1f);
                dragHintShown = false;
                return true;
            case DragEvent.ACTION_DROP:
                if (root != null) root.setAlpha(1f);
                dragHintShown = false;
                handleDrop(event.getClipData());
                return true;
            default:
                return true;
        }
    }

    private void handleDrop(android.content.ClipData clip) {
        if (clip == null || dropImportRunning) return;
        if (PickerImport.active != null) {
            Toast.makeText(this, "已有导入任务进行中，请稍后再拖入", Toast.LENGTH_SHORT).show();
            return;
        }
        final long gen = ++dropGeneration; // 每次投递世代 +1；旧 Activity 的 worker 回调据此丢弃
        // 不预截断：全部名字交给 DropBatch.split 统一计数 overflow，否则 split.overflow 恒 0
        int count = clip.getItemCount();
        List<Uri> uris = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> mimes = new ArrayList<>();
        final List<String> failures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Uri uri = clip.getItemAt(i).getUri();
            if (uri == null) continue;
            String name = displayNameOf(uri);
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException | IllegalArgumentException expired) {
                failures.add(DropBatch.reasonPermission(name));
                continue;
            }
            uris.add(uri); names.add(name); mimes.add(clip.getDescription().getMimeType(i));
        }
        if (uris.isEmpty() && failures.isEmpty()) return;
        // 纯 JVM 一次扫描分流；不在此类重写分类规则
        DropBatch.Batch batch = DropBatch.split(names, mimes);
        for (DropBatch.Rejected rejected : batch.rejected) failures.add(rejected.reason);
        for (String duplicate : batch.duplicates) failures.add(duplicate + "：同名文件已跳过");
        if (batch.overflow > 0) failures.add("另有 " + batch.overflow + " 个文件超出单次 20 个上限，未处理");

        Map<String, Uri> uriByName = new HashMap<>();
        for (int i = 0; i < names.size(); i++) uriByName.put(names.get(i), uris.get(i));
        final List<Uri> comicsToOpen = new ArrayList<>();
        for (String comicName : batch.comics) {
            Uri comicUri = uriByName.get(comicName);
            if (comicUri != null && zipSignatureOk(comicUri)) comicsToOpen.add(comicUri);
            else failures.add(DropBatch.reasonInvalidZip(comicName));
        }
        if (batch.books.isEmpty()) {
            showDropResult(0, 0, failures.size(), comicsToOpen, failures, false);
        } else {
            startDropImport(batch.books, uriByName, comicsToOpen, failures, gen);
        }
    }

    /** BOOK 项走既有 job 体系（ImportUseCase + JobRepository），结果进任务中心与结果 Dialog。 */
    private void startDropImport(List<String> books, Map<String, Uri> uriByName,
                                 final List<Uri> comicsToOpen, final List<String> failures,
                                 final long gen) {
        dropImportRunning = true;
        final org.openleaf.reader.core.ContentContracts.JobRepository jobs = ServiceRegistry.of(this).jobs();
        final String jobId = "drag-" + System.currentTimeMillis();
        final List<ImportUseCase.Candidate> candidates = new ArrayList<>();
        for (String name : books) {
            Uri uri = uriByName.get(name);
            if (uri != null) candidates.add(new ImportUseCase.Candidate(uri.toString(), name, "", 0));
        }
        jobs.create(jobId, "import", "drop", ImportUseCase.toJobItems(candidates));
        jobs.updateState(jobId, org.openleaf.reader.core.ContentContracts.JobState.RUNNING, 0, 0, 0, 0);
        worker.execute(() -> {
            try {
                ImportUseCase.Summary summary = ImportUseCase.run(candidates, jobs, jobId, candidate -> {
                    try {
                        Uri uri = Uri.parse(candidate.assetId);
                        BookStore.ImportResult result = new BookStore(getApplicationContext())
                                .importUri(uri, new android.os.CancellationSignal());
                        String bookId = result.book == null ? candidate.assetId : result.book.id;
                        return result.duplicate
                                ? ImportUseCase.ItemResult.duplicate(candidate.assetId, bookId)
                                : ImportUseCase.ItemResult.added(candidate.assetId, bookId);
                    } catch (Exception error) {
                        // §13.4：原始 getMessage() 可能含本地路径，只给稳定中文短串
                        return ImportUseCase.ItemResult.failed(candidate.assetId,
                                safeError(error) + detailOf(error));
                    }
                }, null);
                final Bundle result = makeDropBundle(summary.added, summary.duplicates,
                        summary.failed + failures.size(), comicsToOpen, failures, summary.paused);
                retainedDropResult = result;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || gen != dropGeneration) return;
                    dropImportRunning = false;
                    pendingDropResult = result;
                    presentDropResult();
                });
            } catch (Exception error) {
                failures.add("导入失败：" + safeError(error) + detailOf(error));
                final Bundle result = makeDropBundle(0, 0, failures.size(), comicsToOpen, failures, false);
                retainedDropResult = result;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || gen != dropGeneration) return;
                    dropImportRunning = false;
                    pendingDropResult = result;
                    presentDropResult();
                });
            }
        });
    }

    /** §13.4：已知异常类型 → 稳定中文短串，绝不把原始 getMessage() 暴露给用户。 */
    private static String safeError(Exception error) {
        if (error instanceof SecurityException) return "授权失效";
        if (error instanceof java.io.FileNotFoundException) return "文件不可用";
        if (error instanceof IllegalArgumentException || error instanceof UnsupportedOperationException)
            return "格式不支持";
        if (error instanceof java.io.IOException) return "读取失败";
        return "文件不可用";
    }

    /**
     * 失败原因的可选短注解。{@link #safeError} 的「绝不暴露原始 message」原则不变，这里只放行
     * 明显是产品自己写的短文案（例如「导入文件超过 512 MiB 上限」），其余一律空串：
     * 过长、带路径分隔符、像类名或像栈帧，都视为可能泄漏本地路径/实现细节。
     */
    private static String detailOf(Exception error) {
        String message = error.getMessage();
        if (message == null) return "";
        String text = message.trim();
        if (text.isEmpty() || text.length() > 80) return "";
        if (text.indexOf('/') >= 0 || text.indexOf('\\') >= 0 || text.contains("java.")
                || text.contains("Exception") || text.contains("at ")) return "";
        return "（" + text + "）";
    }

    /** 结果落 Bundle：旋转后由 onSaveInstanceState/onCreate 还原，不依赖旧 Activity 引用。 */
    private static Bundle makeDropBundle(int added, int duplicates, int failed,
                                         List<Uri> comicsToOpen, List<String> failures, boolean paused) {
        Bundle out = new Bundle();
        out.putInt("added", added);
        out.putInt("duplicates", duplicates);
        out.putInt("failed", failed);
        out.putBoolean("paused", paused);
        out.putStringArray("failures", failures.toArray(new String[0]));
        ArrayList<String> comicUris = new ArrayList<String>();
        for (Uri comic : comicsToOpen) comicUris.add(comic.toString());
        out.putStringArrayList("comics", comicUris);
        return out;
    }

    /** UI 线程直出结果（无 books 分支）：先落 Bundle，再展示；保留字段供旋转恢复。 */
    private void showDropResult(int added, int duplicates, int failed, List<Uri> comicsToOpen,
                                List<String> failures, boolean paused) {
        pendingDropResult = makeDropBundle(added, duplicates, failed, comicsToOpen, failures, paused);
        presentDropResult();
    }

    /** §12 逐字三态 + 漫画分流 + 可复制失败明细；漫画只给「打开」按钮，不入库。 */
    private void presentDropResult() {
        if (pendingDropResult == null || isFinishing() || isDestroyed()) return;
        final Bundle result = pendingDropResult;
        int added = result.getInt("added", 0), duplicates = result.getInt("duplicates", 0);
        int failed = result.getInt("failed", 0);
        boolean paused = result.getBoolean("paused", false);
        String[] failures = result.getStringArray("failures");
        ArrayList<String> comicStrings = result.getStringArrayList("comics");

        StringBuilder conclusion = new StringBuilder();
        if (paused) conclusion.append("导入已暂停：新增 ").append(added).append(" 本 · 重复 ")
                .append(duplicates).append(" 本，可在任务中心查看失败明细");
        else conclusion.append("导入完成：新增 ").append(added).append(" 本 · 重复 ")
                .append(duplicates).append(" 本 · 失败 ").append(failed).append(" 项");
        if (comicStrings != null && !comicStrings.isEmpty()) conclusion.append("\n")
                .append(comicStrings.size()).append(" 个漫画文件未入库，可在下方逐个打开");

        List<View> comicEntries = new ArrayList<>();
        if (comicStrings != null) for (final String uriString : comicStrings) {
            final Uri comicUri = Uri.parse(uriString);
            String name = displayNameOf(comicUri);
            Button open = Ui.button(this, "打开 " + name, () -> startActivity(
                    new Intent(this, ComicActivity.class).setData(comicUri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
            open.setContentDescription("用漫画阅读器打开 " + name);
            comicEntries.add(open);
        }
        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("拖拽导入结果").create();
        dialog.setView(importResultCard(conclusion.toString(), added, duplicates, failed,
                failures == null || failures.length == 0 ? null : String.join("\n", failures),
                "知道了", () -> dialog.dismiss(), comicEntries));
        dialog.show();
    }

    /**
     * Readest 风格导入结果卡：顶部一句结论，中部「新增 / 重复 / 失败」三个强调色数值块，
     * 失败时给可滚动、可选中复制的明细，底部一个主色按钮。文案与计数口径由调用方原样传入。
     */
    private LinearLayout importResultCard(String conclusion, int added, int duplicates, int failed,
                                           String failureDetail, String buttonLabel, Runnable onButton,
                                           List<View> beforeButton) {
        LinearLayout card = Ui.column(this);
        Ui.pad(card, 20);
        card.addView(Ui.text(this, conclusion, 15, Ui.color(this, UiTokens.Role.PRIMARY)));
        Ui.gap(card, 14);
        card.addView(importStatRow(added, duplicates, failed));
        if (failureDetail != null && !failureDetail.isEmpty()) {
            Ui.gap(card, 14);
            card.addView(Ui.text(this, "失败明细：", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
            Ui.gap(card, 4);
            TextView detail = Ui.text(this, failureDetail, 12, Ui.color(this, UiTokens.Role.PRIMARY));
            detail.setTextIsSelectable(true); // 可复制
            ScrollView detailScroll = new ScrollView(this);
            detailScroll.addView(detail);
            card.addView(detailScroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, 180)));
        }
        if (beforeButton != null) for (View entry : beforeButton) {
            Ui.gap(card, 10);
            card.addView(entry);
        }
        Ui.gap(card, 16);
        card.addView(Ui.primaryToken(this, buttonLabel, onButton, buttonLabel),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        return card;
    }

    /** 「新增 / 重复 / 失败」三个等宽数值块：数值用强调角色色，标签保持 SECONDARY。 */
    private LinearLayout importStatRow(int added, int duplicates, int failed) {
        LinearLayout row = Ui.row(this);
        row.addView(importStatBlock("新增", added, UiTokens.Role.ACCENT), Ui.weight());
        Ui.hgap(row, 8);
        row.addView(importStatBlock("重复", duplicates, UiTokens.Role.SECONDARY), Ui.weight());
        Ui.hgap(row, 8);
        row.addView(importStatBlock("失败", failed, UiTokens.Role.DANGER), Ui.weight());
        return row;
    }

    private LinearLayout importStatBlock(String label, int value, UiTokens.Role role) {
        LinearLayout block = Ui.column(this);
        block.setGravity(Gravity.CENTER);
        block.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.SOFT),
                UiTokens.radiusDp(UiTokens.Radius.SEGMENT_ITEM), this));
        block.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
        TextView number = Ui.text(this, String.valueOf(value), 20, Ui.color(this, role));
        number.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        number.setGravity(Gravity.CENTER);
        block.addView(number);
        TextView caption = Ui.text(this, label, 11, Ui.color(this, UiTokens.Role.SECONDARY));
        caption.setGravity(Gravity.CENTER);
        block.addView(caption);
        return block;
    }

    private String displayNameOf(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Exception ignored) { /* 回退到 URI 末段 */ }
        String last = uri.getLastPathSegment();
        return last == null ? "未命名文件" : last;
    }

    /** CBZ/ZIP 三签名校验，与 core/DropBatch.isZipSignature 同口径。 */
    private boolean zipSignatureOk(Uri uri) {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return false;
            byte[] head = new byte[4];
            int read = in.read(head);
            return DropBatch.isZipSignature(read == 4 ? head : java.util.Arrays.copyOf(head, Math.max(0, read)));
        } catch (Exception invalid) { return false; }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_RECOVERY_FILE) {
            String target = recoveryTarget;
            recoveryTarget = null;
            if (result != RESULT_OK || target == null || data == null || data.getData() == null) return;
            Uri selected = data.getData();
            Uri expected = Uri.parse(target);
            if (android.provider.DocumentsContract.isTreeUri(expected)) {
                expected = android.provider.DocumentsContract.buildTreeDocumentUri(expected.getAuthority(),
                        android.provider.DocumentsContract.getTreeDocumentId(expected));
            }
            if (!expected.equals(selected)) {
                Toast.makeText(this, "所选文件或目录与保存目标不一致，已保留恢复记录", Toast.LENGTH_LONG).show();
                return;
            }
            try { getContentResolver().takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException | IllegalArgumentException temporary) {
                // The temporary read grant can still support this recovery attempt.
            }
            recoverPendingWrites(target, true);
            return;
        }
        if (request == REQUEST_CURRENT_FOLDER_ACTION) {
            if (result == RESULT_OK) parentFolder();
            return;
        }
        if(request==REQUEST_ORGANIZE){
            if(result==RESULT_OK){selectedBookIds.clear();bookPage=0;show();}
            return;
        }
        if (request != REQUEST_LOCAL_IMPORT) return;
        if (result == FolderImportActivity.RESULT_OTHER_SOURCES) {
            showExtensionSourceBoundary();
            return;
        }
        if (result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < Math.min(20, data.getClipData().getItemCount()); i++)
                uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        for(Uri uri:uris){
            try{
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }catch(SecurityException|IllegalArgumentException unavailable){/* The importer checks durable permission and reports the affected file. */}
        }
        if (uris.isEmpty() || PickerImport.active != null) return;
        PickerImport.active = new PickerImport(this, uris);
        attachPickerImport();
    }

    private void attachPickerImport() {
        PickerImport task = PickerImport.active;
        if (task == null) return;
        task.listener = importListener;
        renderPickerImport();
    }

    private void closeImportDialog() {
        if (importDialog != null) importDialog.dismiss();
        importDialog = null;
        importStatus = null;
        importBar = null;
    }

    private void renderPickerImport() {
        PickerImport task = PickerImport.active;
        if (task == null || isDestroyed() || isFinishing()) return;
        if (task.done) {
            task.listener = null;
            PickerImport.active = null;
            closeImportDialog();
            bookPage = 0;
            show();
            String summary = (task.stopping ? "已停止 · " : "") + "已添加 " + task.added + " 本，跳过重复 "
                    + task.duplicates + " 本，失败 " + task.failed + " 本";
            final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("导入结果").create();
            dialog.setView(importResultCard(summary, task.added, task.duplicates, task.failed,
                    task.errors.isEmpty() ? null : task.errors, "知道了", () -> dialog.dismiss(), null));
            dialog.show();
            return;
        }
        if (importDialog == null) {
            LinearLayout content = Ui.column(this);
            Ui.pad(content, 20);
            importStatus = Ui.text(this, "", 14, Ui.INK);
            importStatus.setMaxLines(4);
            importStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
            content.addView(importStatus);
            Ui.gap(content, 12);
            importBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            importBar.setMax(100);
            content.addView(importBar);
            importDialog = new AlertDialog.Builder(this).setTitle("导入到书架").setView(content)
                    .setCancelable(false).setNegativeButton("停止导入", null).create();
            importDialog.show();
            importDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> task.stop());
        }
        String state = "准备书库…";
        boolean determinate = !task.stopping && task.phase == BookStore.ImportPhase.COPY && task.size > 0;
        if (task.stopping) state = "正在停止…已经导入的书籍会保留。";
        else if (task.item > 0) {
            state = "第 " + task.item + " / " + task.total + " 个文件";
            if (!task.name.isEmpty()) state += "\n" + task.name;
            if (task.phase == BookStore.ImportPhase.COPY) {
                state += "\n正在读取";
                if (task.bytes > 0 || determinate) state += " · " + android.text.format.Formatter.formatFileSize(this, task.bytes);
                if (determinate) state += " / " + android.text.format.Formatter.formatFileSize(this, task.size);
            } else if (task.phase == BookStore.ImportPhase.VALIDATE) state += "\n正在校验文件…";
            else if (task.phase == BookStore.ImportPhase.SAVE) state += "\n正在更新书库…";
        }
        importStatus.setText(state);
        importBar.setIndeterminate(!determinate);
        if (determinate) importBar.setProgress((int) Math.min(100, task.bytes * 100 / task.size));
        importDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!task.stopping);
    }

    private void network() {
        LinearLayout body = content();
        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.addView(Ui.hero(this, "媒体"), Ui.weight());
        body.addView(titleRow);
        body.addView(Ui.subtitle(this, "本机音视频、离线播放与系统朗读"));
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 本地内容入口为主：按「听、看、管」操作逻辑分组，视频/音乐/漫画/文件各有清晰入口。
        body.addView(Ui.sectionTitle(this, "本地音视频与漫画"));
        Ui.gap(body, 8);
        LinearLayout localCard = Ui.groupCard(this);
        localCard.addView(Ui.groupRow(this, "♪", "本地音乐库", "目录批量扫描、歌手/专辑/文件夹分组、元数据与歌词", () -> startActivity(new Intent(this, LocalMusicLibraryActivity.class)), "打开本地音乐库"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "▶", "音频播放器", "当前播放队列、5段均衡器 / 响度 / 混响 DSP 与歌词跳转", () -> startActivity(new Intent(this, AudioPlayerActivity.class)), "打开音频播放器"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "▷", "播放本机视频", "选择设备文件，保留视频续播、比例与音轨工具", () -> startActivity(MediaSourceActivity.localVideoIntent(this)), "打开本地视频"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "⇩", "已下载视频", "从本机下载记录中打开，无需配置在线来源", () -> startActivity(MediaSourceActivity.downloadedVideosIntent(this)), "查看已下载视频"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "▣", "临时打开本地漫画", "选择 CBZ、CBR 或图片目录；已入库漫画在书库管理", () -> startActivity(new Intent(this, ComicActivity.class)), "打开漫画阅读器"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "⇧", "本地文件管理", "按名称/大小/类型排序浏览，一键导入书库或打开编辑", () -> startActivity(new Intent(this, LocalFilesActivity.class)), "浏览本地文件"));
        body.addView(localCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));
        body.addView(Ui.sectionTitle(this, "听书与朗读"));
        Ui.gap(body, 8);
        LinearLayout listeningCard = Ui.groupCard(this);
        listeningCard.addView(Ui.groupRow(this, "♫", "听书（TTS 朗读）", "系统语音朗读文本与定时关闭，与音乐播放器独立运行", () -> startActivity(new Intent(this, TtsActivity.class)), "打开听书"));
        body.addView(listeningCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 在线聚合入口收敛至「探索」页，避免与媒体页重复；保留一键跳转。
        body.addView(Ui.sectionTitle(this, "在线内容与网页"));
        Ui.gap(body, 8);
        LinearLayout sourceCard = Ui.groupCard(this);
        sourceCard.addView(Ui.groupRow(this, "✦", "前往「探索」查找在线资源", "书源 / 漫画 / 影视 / 音乐 / OPDS 聚合搜索与分类入口", () -> selectDestination(NavDestination.EXPLORE), "前往探索页"));
        body.addView(sourceCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

    }

    private void renderWebTools(LinearLayout body) {
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));
        body.addView(Ui.sectionTitle(this, "网页"));
        Ui.gap(body, 8);
        body.addView(Ui.subtitle(this, "输入 HTTPS 网址阅读静态网页。首版关闭 JavaScript，部分动态网站和登录页面无法使用。"));
        Ui.gap(body, 10);
        LinearLayout urlRow = Ui.row(this);
        urlRow.setBackground(Ui.pill(this, Ui.color(this, UiTokens.Role.SOFT)));
        urlRow.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 6), 0);
        EditText url = new EditText(this);
        url.setHint("https://example.org/article");
        url.setSingleLine(true);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        url.setContentDescription("输入 HTTPS 网页地址");
        url.setBackground(null);
        url.setPadding(0, 0, 0, 0);
        url.setTextSize(14);
        url.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        url.setHintTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        urlRow.addView(url, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));
        urlRow.addView(Ui.linkButton(this, "打开", () -> openUrl(url.getText().toString()), "打开输入的网页"));
        body.addView(urlRow);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        body.addView(Ui.sectionTitle(this, "网页收藏"));
        Ui.gap(body, 8);
        try {
            org.json.JSONArray bookmarks = new org.json.JSONArray(getSharedPreferences("web", 0)
                    .getString("bookmarks", "[]"));
            if (bookmarks.length() == 0) body.addView(Ui.micro(this, "打开网页后，点“收藏”保存在这里。"));
            for (int i = 0; i < bookmarks.length(); i++) {
                String address = bookmarks.getString(i);
                Button item = Ui.linkButton(this, address, () -> openUrl(address), "打开网页收藏 " + address);
                item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                item.setSingleLine(true);
                item.setEllipsize(android.text.TextUtils.TruncateAt.END);
                item.setMaxLines(1);
                item.setOnLongClickListener(v -> {
                    new AlertDialog.Builder(this).setTitle("移除此收藏？").setMessage(address)
                            .setNegativeButton("取消", null).setPositiveButton("移除", (d, w) -> {
                                try {
                                    org.json.JSONArray fresh = new org.json.JSONArray(getSharedPreferences("web", 0)
                                            .getString("bookmarks", "[]"));
                                    org.json.JSONArray keep = new org.json.JSONArray();
                                    for (int j = 0; j < fresh.length(); j++)
                                        if (!address.equals(fresh.getString(j))) keep.put(fresh.getString(j));
                                    getSharedPreferences("web", 0).edit().putString("bookmarks", keep.toString()).apply();
                                    show();
                                } catch (Exception e) { error("移除失败", e); }
                            }).show();
                    return true;
                });
                body.addView(item);
            }
        } catch (Exception e) { error("收藏读取失败", e); }
    }

    private void openUrl(String raw) {
        String value = raw.trim();
        if (!value.contains("://")) value = "https://" + value;
        Uri uri = Uri.parse(value);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
            Toast.makeText(this, "请输入有效的 HTTPS 网址", Toast.LENGTH_LONG).show();
            return;
        }
        startActivity(new Intent(this, WebActivity.class).putExtra("url", value));
    }

    private String preferenceQuery = "";

    private void about() {
        LinearLayout body = content();
        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.addView(Ui.hero(this, "我的"), Ui.weight());
        body.addView(titleRow);
        body.addView(Ui.subtitle(this, "阅读、文件与自己的偏好。"));
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        LinearLayout searchBar = Ui.row(this);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(Ui.pill(this, Ui.color(this, UiTokens.Role.SOFT)));
        searchBar.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 4), 0);
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        search.setHint("搜索设置和工具");
        search.setBackground(null);
        search.setTextSize(15);
        search.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        search.setHintTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        search.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        search.setMinimumHeight(Ui.dp(this, 48));
        searchBar.addView(search, Ui.weight());
        Button clear = Ui.linkButton(this, "×", () -> search.setText(""), "清空设置搜索");
        clear.setVisibility(View.INVISIBLE);
        searchBar.addView(clear);
        body.addView(searchBar);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        LinearLayout groups = Ui.column(this);
        body.addView(groups);
        TextView noResults = Ui.subtitle(this, "没有找到匹配的设置或工具");
        noResults.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        noResults.setVisibility(View.GONE);
        body.addView(noResults);
        LinearLayout appInfo = Ui.column(this);
        body.addView(appInfo);

        PreferenceRow[][] rows = {
                {
                        new PreferenceRow("✎", "想法与批注", "摘录、随记与 Markdown 导出", "笔记 标注 导出", () -> startActivity(new Intent(this, IdeasActivity.class))),
                        new PreferenceRow("▤", "阅读统计与记录", "阅读时长、趋势与数据导出", "统计 导出 CSV Markdown", () -> startActivity(new Intent(this, StatsActivity.class)))
                }, {
                        new PreferenceRow("⇅", "整理书库", "批量分组、重命名与整理书籍", "书架 分组 整理", () -> startActivity(new Intent(this, OrganizeBooksActivity.class))),
                        new PreferenceRow("⇧", "本地文件管理", "按名称/大小/类型浏览本机文件", "文件 导入 目录", () -> startActivity(new Intent(this, LocalFilesActivity.class))),
                        new PreferenceRow("⇩", "书库备份与恢复", "整库打包备份与跨设备迁移", "数据 备份 迁移 ZIP", () -> startActivity(new Intent(this, BackupActivity.class))),
                        new PreferenceRow("↻", "保存恢复", "重新授权并核对中断的文件保存", "授权 保存 文件", this::showPendingWrites),
                        new PreferenceRow("↻", "任务中心", "导入、缓存与下载任务进度", "进度 重试 下载", () -> startActivity(new Intent(this, JobsActivity.class))),
                        new PreferenceRow("🧹", "缓存占用与清理", "查看真实缓存并安全清理", "存储 空间 缓存 清理", this::showCacheCleanupDialog)
                }, {
                        new PreferenceRow("◐", "阅读设置", "亮度、主题与阅读偏好", "主题 亮度 字体 排版", () -> ReaderSettingsUi.showHome(this, this::showDirectionSettings)),
                        new PreferenceRow("☷", "阅读与显示偏好", "主题外观 · 亮度 · 墨水屏 · 屏幕常亮", "墨水屏 外观 偏好 常亮 亮度", this::showDirectionSettings),
                        new PreferenceRow("✧", "扩展与 AI", "本地扩展包、AI 翻译/导图与能力插槽", "导入 启用 AI 翻译 导图", () -> selectDestination(NavDestination.EXTENSIONS))
                }
        };
        String[] headings = {"阅读与记录", "文件与任务", "数据与设置"};
        search.setText(preferenceQuery);
        String initialQuery = preferenceQuery.trim().toLowerCase(Locale.ROOT);
        clear.setVisibility(preferenceQuery.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        noResults.setVisibility(renderPreferenceGroups(groups, headings, rows, initialQuery) ? View.GONE : View.VISIBLE);
        appInfo.setVisibility(initialQuery.isEmpty() ? View.VISIBLE : View.GONE);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                preferenceQuery = s.toString();
                String query = preferenceQuery.trim().toLowerCase(Locale.ROOT);
                clear.setVisibility(s.length() == 0 ? View.INVISIBLE : View.VISIBLE);
                noResults.setVisibility(renderPreferenceGroups(groups, headings, rows, query) ? View.GONE : View.VISIBLE);
                appInfo.setVisibility(query.isEmpty() ? View.VISIBLE : View.GONE);
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        // 关于信息显示在未筛选的「我的」页。
        body = appInfo;
        body.addView(Ui.text(this, "OFFLINE FIRST", 11, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 12);
        TextView brand = Ui.text(this, "青简 OpenLeaf", 30, Ui.color(this, UiTokens.Role.PRIMARY));
        brand.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
        body.addView(brand);
        Ui.gap(body, 6);
        String buildLabel = "开发版";
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (version != null && !version.isEmpty()) buildLabel = version + "  /  " + buildLabel;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        body.addView(Ui.text(this, buildLabel, 14, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 16);
        Ui.gap(body, 24);
        body.addView(Ui.text(this, "让每一本书，都有安静的一页。", 20, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(body, 24);
        body.addView(Ui.text(this,
                "本地优先\n普通书籍通过系统授权直接读取原文件。阅读进度、标签和收藏保存在本机应用目录。"
                + "\n\n来源归档\n扫描文件夹导入的书按原目录层级浏览；单文件导入在未分类。重新扫描原目录，可为已导入书籍补充归档。全局搜索和全部书籍包含所有藏书；详情勾选「珍藏」后可在本页按「★ 珍藏」筛选。"
                + "\n\n格式支持\nTXT / MD：UTF-8、GB18030、带 BOM 的 UTF-16，支持章节目录与书内查找。"
                + "\nEPUB：不带 DRM；纯文字与图文两种模式，可显示书内嵌图片、表格和基础样式，插图可放大。"
                + "图文模式可切换「原书样式」（仅套用原书 CSS 中的排版声明，忽略颜色与脚本），阅读位置用 CFI 结构锚点记录，切换模式或样式后仍能回到相近位置。不保证固定版式。"
                + "\nPDF：逐页查看、页码跳转和进度保存；暂不支持密码文件、搜索和批注。"
                + "\n\n阅读与统计\n文本、漫画、听书时长分列统计，剩余时间标注为估算；同一计时段用稳定事件键去重，避免重复计时。"
                + "\n\n备份与迁移\n「我的 → 文件与任务 → 书库备份与恢复」导出带版本清单的 .zip：逐项 SHA-256 校验，恢复前完整预检，损坏即中止不写入；相同内容的书按哈希去重，进度、标注、想法自动迁移。SAF 授权、任务记录、缓存与设备字段不导出。"
                + "\n\n在线发现\n可自行导入 Legado 书源、OPDS 目录及音乐 / 漫画 JSON 源；仅静态 HTTPS，不执行脚本、不支持登录或 DRM，不内置第三方内容站。网页阅读关闭脚本、文件访问及明文 HTTP。"
                + "\n书源规则变化时可一键重新解析目录（保留进度与已缓存章节）；下载支持可验证时的断点续传，标识不符则明确重下；任务中心可重试失败项。"
                + "\n仅在主动打开网址或书源时联网。"
                + "\n\n无障碍\n支持系统大字体；音量键翻页仅在阅读内容聚焦时生效，控件聚焦时交给系统。"
                + "\n\n项目文档\n构建方式与已知限制见项目 README。", 15, Ui.color(this, UiTokens.Role.SECONDARY)));
    }

    private static final class PreferenceRow {
        final String icon, title, detail, keywords;
        final Runnable action;

        PreferenceRow(String icon, String title, String detail, String keywords, Runnable action) {
            this.icon = icon;
            this.title = title;
            this.detail = detail;
            this.keywords = keywords;
            this.action = action;
        }
    }

    private boolean renderPreferenceGroups(LinearLayout target, String[] headings, PreferenceRow[][] groups, String query) {
        target.removeAllViews();
        for (int i = 0; i < groups.length; i++) {
            LinearLayout card = null;
            for (PreferenceRow row : groups[i]) {
                String index = (headings[i] + " " + row.title + " " + row.detail + " " + row.keywords).toLowerCase(Locale.ROOT);
                if (!index.contains(query)) continue;
                if (card == null) {
                    target.addView(Ui.sectionTitle(this, headings[i]));
                    Ui.gap(target, 8);
                    card = Ui.groupCard(this);
                    target.addView(card);
                } else {
                    card.addView(Ui.rule(this));
                }
                card.addView(Ui.groupRow(this, row.icon, row.title, row.detail, row.action, row.title));
            }
            if (card != null) Ui.gap(target, UiTokens.spacingDp(UiTokens.Spacing.XL));
        }
        return target.getChildCount() > 0;
    }

    /**
     * v4 P1-A / DIR-03：外观方向三选一。只写 openleaf_ui/direction 并重建 chrome；
     * 阅读主题（reader/theme）、阅读位置、书库搜索/筛选/选中、扩展包启停都不触碰。
     */
    private void showCacheCleanupDialog() {
        File cacheDir = getCacheDir();
        worker.execute(() -> {
            long[] breakdown = measureCacheBreakdown(cacheDir);
            long total = breakdown[0] + breakdown[1] + breakdown[2];
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                String msg = total <= 0
                        ? "当前暂无可清理缓存。\n（仅统计应用临时缓存目录，不影响本地书籍原件、阅读进度与数据库。）"
                        : "当前缓存总计：" + formatCacheBytes(total)
                                + "\n• 漫画解压缓存：" + formatCacheBytes(breakdown[0])
                                + "\n• 封面与缩略缓存：" + formatCacheBytes(breakdown[1])
                                + "\n• 其他临时缓存：" + formatCacheBytes(breakdown[2])
                                + "\n\n清理仅删除临时缓存，不影响本地书籍原件、书架记录、标注与进度。";
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                        .setTitle("缓存占用与清理")
                        .setMessage(msg)
                        .setNegativeButton("关闭", null);
                if (total > 0) {
                    b.setPositiveButton("清理缓存", (d, w) -> worker.execute(() -> {
                        long freed = clearCacheChildren(cacheDir);
                        runOnUiThread(() -> {
                            if (!isDestroyed()) {
                                android.widget.Toast.makeText(this,
                                        "已清理 " + formatCacheBytes(freed) + " 缓存",
                                        android.widget.Toast.LENGTH_SHORT).show();
                            }
                        });
                    }));
                }
                b.show();
            });
        });
    }

    private static long[] measureCacheBreakdown(File cacheDir) {
        long[] res = new long[3];
        if (cacheDir == null || !cacheDir.isDirectory()) return res;
        File[] children = cacheDir.listFiles();
        if (children == null) return res;
        for (File f : children) {
            long bytes = dirBytes(f);
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.startsWith("comic")) res[0] += bytes;
            else if (n.contains("cover") || n.contains("thumb")) res[1] += bytes;
            else res[2] += bytes;
        }
        return res;
    }

    private static long dirBytes(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) sum += dirBytes(c);
        return sum;
    }

    private static long clearCacheChildren(File cacheDir) {
        if (cacheDir == null || !cacheDir.isDirectory()) return 0;
        long freed = 0;
        File[] children = cacheDir.listFiles();
        if (children != null) {
            for (File c : children) freed += deleteRecursively(c);
        }
        return freed;
    }

    private static long deleteRecursively(File f) {
        if (f == null || !f.exists()) return 0;
        long freed = 0;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) freed += deleteRecursively(c);
        } else {
            freed = f.length();
        }
        return f.delete() ? freed : 0;
    }

    private static String formatCacheBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private void showDirectionSettings() {
        SharedPreferences readerPrefs = getSharedPreferences("reader", MODE_PRIVATE);
        LinearLayout list = Ui.column(this);
        Ui.pad(list, 16);
        final AlertDialog[] dialog = new AlertDialog[1];
        Runnable rebuild = () -> {
            if (dialog[0] != null) dialog[0].dismiss();
            showDirectionSettings();
        };
        boolean eink = readerPrefs.getBoolean(org.openleaf.reader.core.EinkMode.KEY, false);
        boolean eta = org.openleaf.reader.core.ReaderBehavior.enabled(
                org.openleaf.reader.core.ReaderBehavior.Option.REMAINING_TIME, readerPrefs::getBoolean);
        boolean awake = org.openleaf.reader.core.ReaderBehavior.enabled(
                org.openleaf.reader.core.ReaderBehavior.Option.KEEP_AWAKE, readerPrefs::getBoolean);

        Button einkBtn = Ui.button(this, (eink ? "● " : "○ ") + "墨水屏模式（全局黑白高对比 · 关闭动画）", () -> {
            readerPrefs.edit().putBoolean(org.openleaf.reader.core.EinkMode.KEY, !eink).apply();
            Toast.makeText(this, !eink ? "已开启全局墨水屏模式" : "已关闭全局墨水屏模式", Toast.LENGTH_SHORT).show();
            rebuild.run();
        });
        styleDirectionOption(einkBtn, eink);
        list.addView(einkBtn, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(list, 8);

        Button etaBtn = Ui.button(this, (eta ? "● " : "○ ") + "阅读页脚显示剩余时间（TXT / MD / EPUB）", () -> {
            readerPrefs.edit().putBoolean(org.openleaf.reader.core.ReaderBehavior.Option.REMAINING_TIME.key, !eta).apply();
            Toast.makeText(this, !eta ? "已开启剩余阅读时间" : "已关闭剩余阅读时间", Toast.LENGTH_SHORT).show();
            rebuild.run();
        });
        styleDirectionOption(etaBtn, eta);
        list.addView(etaBtn, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(list, 8);

        Button awakeBtn = Ui.button(this, (awake ? "● " : "○ ") + "阅读时保持屏幕常亮", () -> {
            readerPrefs.edit().putBoolean(org.openleaf.reader.core.ReaderBehavior.Option.KEEP_AWAKE.key, !awake).apply();
            Toast.makeText(this, !awake ? "已开启阅读常亮" : "已关闭阅读常亮", Toast.LENGTH_SHORT).show();
            rebuild.run();
        });
        styleDirectionOption(awakeBtn, awake);
        list.addView(awakeBtn, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(list, 8);

        Button brightBtn = Ui.button(this, "☀ 阅读亮度设置（" + ReaderBrightness.summary(this) + "）", () -> {
            if (dialog[0] != null) dialog[0].dismiss();
            ReaderBrightness.showDialog(this);
        });
        styleDirectionOption(brightBtn, !ReaderBrightness.isFollowSystem(this));
        list.addView(brightBtn, new LinearLayout.LayoutParams(-1, -2));
        Ui.gap(list, 10);

        list.addView(Ui.text(this,
                "以上偏好对 TXT / MD / EPUB / PDF / 漫画阅读器立即生效，不影响当前阅读进度。",
                13, Ui.color(this, UiTokens.Role.SECONDARY)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        dialog[0] = new AlertDialog.Builder(this).setTitle("阅读与显示偏好")
                .setView(scroll).setNegativeButton("关闭", null).create();
        ExtensionPackScreen.show(dialog[0]);
    }

    /** 方向选项选中态全部取自方向令牌；文字标记 + 读屏说明保证不靠颜色 alone。 */
    private void styleDirectionOption(Button option, boolean selected) {
        int bg = Ui.color(this, selected ? UiTokens.Role.ACCENT_SOFT : UiTokens.Role.SURFACE);
        int fg = Ui.color(this, selected ? UiTokens.Role.ACCENT : UiTokens.Role.PRIMARY);
        option.setTextColor(fg);
        option.setMinHeight(Ui.dp(this, 48));
        option.setMinimumHeight(Ui.dp(this, 48));
        option.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(fg & 0x18FFFFFF),
                Ui.shape(bg, UiTokens.radiusDp(UiTokens.Radius.SEGMENT_ITEM), this), null));
        if (selected) {
            option.setTypeface(android.graphics.Typeface.create(
                    UiTokens.fontFamily(UiTokens.Typography.AUX), android.graphics.Typeface.BOLD));
        }
    }

    private static String exceptionMessage(Exception e) {
        String message = e.getMessage();
        return message == null ? e.getClass().getSimpleName() : message;
    }

    private void error(String title, Exception e) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) new AlertDialog.Builder(this)
                    .setTitle(title).setMessage(exceptionMessage(e)).setPositiveButton("知道了", null).show();
        });
    }

    @Override protected void onDestroy() {
        libraryRequest++;
        mainHandler.removeCallbacksAndMessages(null);
        worker.shutdown();
        super.onDestroy();
    }
}
