package org.openleaf.reader;

import org.openleaf.reader.application.ServiceRegistry;
import org.openleaf.reader.core.Direction;
import org.openleaf.reader.core.DropBatch;
import org.openleaf.reader.core.ImportUseCase;
import org.openleaf.reader.core.NavDestination;
import org.openleaf.reader.core.NavRouter;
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
    /** 阶段 4 精修：封面墙（隐藏网格书卡下方文字，只留封面），借鉴 baca. Hide Book Titles 形态。 */
    private boolean hideBookTitles=false;
    private boolean wide(){return getResources().getConfiguration().screenWidthDp>=720;}
    private EditText searchInput;
    /** v3 续读主卡插槽：位于搜索之后、浏览范围之前；由 renderShelf 的 worker 异步填充。 */
    private LinearLayout resumeSlot;
    /** v4-A：紧凑元信息行左侧计数，由 populateShelf 更新。 */
    private TextView countLabel;
    /** 标题栏导入按钮：有可靠续读时降次操作，空库时升唯一主操作。 */
    private Button importButton;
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
    private String pendingLegacyNotice;
    private String query = "";
    private String folderId;
    private String folderLabel = ROOT_LABEL;
    private volatile long libraryRequest;
    // LIB-1：当前页已发起的封面解码次数（含 LRU 命中），每页上限 4。
    private int coverDecodesThisPage;
    // 容错搜索索引缓存：仅在书库内容签名变化时重建，避免每次查询重新 index()
    private org.openleaf.reader.core.FuzzySearch.Index fuzzyIndex;
    private String fuzzyIndexSignature;
    private boolean organizing;
    private int sortOrder;
    private boolean favoritesOnly;
    /** v4 §6.1：格式筛选（0=全部、1=EPUB、2=PDF、3=TXT/MD、4=漫画）；与范围、排序三者分离。 */
    private int formatFilter;
    private final LinkedHashSet<String> selectedBookIds = new LinkedHashSet<>();
    private final ArrayList<BookStore.Book> visibleBooks = new ArrayList<>();
    private final Map<String, CheckBox> visibleChecks = new HashMap<>();
    private Map<String,BookMetadataStore.Card> cardMetadata=Collections.emptyMap();
    private TextView selectionCount;
    private Button addArchiveButton, moveArchiveButton, unfileButton;
    /** 拖拽落点提示只弹一次；拖拽导入期间禁止重复投递。 */
    private boolean dragHintShown, dropImportRunning;
    /** 拖拽结果 Dialog 旋转恢复：generation 双检 + Bundle 落盘，避免旧 Activity 回调 BadTokenException。 */
    private volatile long dropGeneration;
    private static final String KEY_DROP_RESULT = "openleaf.dropResult";
    private Bundle pendingDropResult;
    private static Bundle retainedDropResult; // worker 完成时旧 Activity 已销毁的进程内兜底


    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new BookStore(this);
        recoverPendingWrites();
        gridMode=getSharedPreferences("shelf",0).getBoolean("grid",true);
        hideBookTitles=getSharedPreferences("shelf",0).getBoolean("hideBookTitles",false);
        if(state==null){folderId=ALL_BOOKS;folderLabel="全部书籍";}
        sortOrder = Math.max(0, Math.min(2, getSharedPreferences("shelf",0).getInt("sort",0)));
        favoritesOnly = getSharedPreferences("shelf",0).getBoolean("favoritesOnly",false);
        // 标签回流：必须在 favoritesOnly 的 prefs 恢复之后调用，否则 applyTagQuery 设的
        // favoritesOnly=false 会被 prefs 值覆盖（冷启动上次停在「★ 珍藏」时叠加珍藏过滤）。
        // state!=null 走 Bundle 恢复路径，不重放 EXTRA_TAG。
        if(state==null) applyTagQuery(getIntent());
        if (state != null) {
            tab = state.getInt("tab", 0);
            query = state.getString("query", "");
            bookPage = state.getInt("bookPage", 0);
            folderId = state.getString("folderId");
            folderLabel = state.getString("folderLabel", ROOT_LABEL);
            organizing = state.getBoolean("organizing", false);
            favoritesOnly = state.getBoolean("favoritesOnly", favoritesOnly);
            shelfScrollY = Math.max(0, state.getInt("shelfScrollY", 0));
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
        // 拖拽结果旋转恢复：Bundle 落盘优先，进程内兜底次之；展示后清标志避免重复弹
        Bundle restoredDrop = state == null ? null : state.getBundle(KEY_DROP_RESULT);
        if (restoredDrop == null) restoredDrop = retainedDropResult;
        if (restoredDrop != null) {
            retainedDropResult = null;
            pendingDropResult = restoredDrop;
            presentDropResult();
            pendingDropResult = null;
        }
        worker.execute(() -> {
            try {
                store.sample();
                runOnUiThread(() -> { if (!isDestroyed()) show(); });
                promptResumableJobsIfNeeded();
            } catch (Exception e) {
                error("书库初始化失败", e);
            }
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);   // 必须：否则 getIntent() 仍指向旧 intent，再次点标签不生效（§10 R5）
        applyTagQuery(intent);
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

    /** 冷启动恢复：检测 SAF 写入与版本登记之间中断的写入，幂等收敛。 */
    private void recoverPendingWrites() {
        final PendingWriteStore pending = ServiceRegistry.of(this).pendingWrites();
        final java.util.List<PendingWriteStore.Record> unfinished = pending.unfinished();
        if (unfinished.isEmpty()) return;
        new Thread(() -> {
            for (PendingWriteStore.Record record : unfinished) {
                try {
                    String observed = null;
                    try (java.io.InputStream in = getContentResolver().openInputStream(android.net.Uri.parse(record.targetUri))) {
                        if (in != null) observed = org.openleaf.reader.core.ContentContracts.hashHex(in);
                    } catch (Exception unreadable) {
                        // 授权失效或目标不可读：保留记录，等重新授权后再收敛
                    }
                    org.openleaf.reader.core.PendingWriteReconciler.Resolution resolution =
                            org.openleaf.reader.core.PendingWriteReconciler.resolve(record.toPending(), observed);
                    if (resolution.decision == org.openleaf.reader.core.PendingWriteReconciler.Decision.COMMIT_VERSION) {
                        if (record.bookId != null && !record.bookId.isEmpty()) {
                            org.openleaf.reader.core.ContentContracts.Revision revision =
                                    new org.openleaf.reader.core.ContentContracts.Revision(
                                            record.targetUri, record.intendedSha, record.size, System.currentTimeMillis());
                            ServiceRegistry.of(MainActivity.this).revisions().register(record.bookId, record.targetUri, revision, record.targetUri);
                        }
                        pending.acknowledge(record.id);
                    } else if (resolution.decision == org.openleaf.reader.core.PendingWriteReconciler.Decision.NOT_WRITTEN
                            || resolution.decision == org.openleaf.reader.core.PendingWriteReconciler.Decision.INVALID) {
                        pending.acknowledge(record.id);
                    } else if (resolution.decision == org.openleaf.reader.core.PendingWriteReconciler.Decision.CONFLICT) {
                        pending.updateState(record.id, PendingWriteStore.CONFLICT, resolution.detail);
                    }
                } catch (Exception ignored) { /* 单条失败不影响其他记录 */ }
            }
        }, "openleaf-pending-write-recovery").start();
    }

    @Override protected void onResume() {
        super.onResume();
        if (root != null) show();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putString("query", query);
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
        if(tab==0 && organizing){organizing=false;selectedBookIds.clear();show();return;}
        if (tab == 0 && favoritesOnly) { allBooks();return; }
        if (tab == 0 && !query.isEmpty()) {
            query = "";
            bookPage = 0;
            // Keep the visible field and the query state in sync.
            if (searchInput != null && searchInput.length() > 0) searchInput.setText("");
            else show();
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
            navigation.setBackgroundColor(Ui.PANEL);Ui.pad(navigation,16);
            workspace.addView(navigation,new LinearLayout.LayoutParams(Ui.dp(this,208),-1));
        }
        page=Ui.column(this);workspace.addView(page,new LinearLayout.LayoutParams(0,-1,1));
        if(!wide()){
            navigation.setBackgroundColor(Ui.color(this,UiTokens.Role.SURFACE));
            Ui.pad(navigation,6);
            root.addView(navigation,new LinearLayout.LayoutParams(-1,-2));
        }
        show();
    }
    private void navigation() {
        navigation.removeAllViews();
        if (wide()) {
            navigation.setBackgroundColor(Ui.color(this, UiTokens.Role.SURFACE));
            TextView brand = Ui.text(this, "青简", 26, Ui.color(this, UiTokens.Role.PRIMARY));
            brand.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
            Ui.pad(brand, 8);
            navigation.addView(brand);
            TextView caption = Ui.text(this, "OpenLeaf · 本地书库", 12, Ui.color(this, UiTokens.Role.SECONDARY));
            Ui.pad(caption, 8);
            navigation.addView(caption);
            Ui.gap(navigation, 24);
        }
        // 四个固定目的地：标签/图标/无障碍描述全部来自 NavDestination 单一真源。
        for (NavDestination dest : NavRouter.destinations()) {
            final int targetTab = dest.id();
            final boolean selected = tab == targetTab;
            final int fg = selected ? Ui.color(this, UiTokens.Role.ACCENT) : Ui.color(this, UiTokens.Role.PRIMARY);
            if (wide()) {
                LinearLayout item = Ui.row(this);
                item.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
                TextView glyph = Ui.text(this, dest.glyph(), 18, fg);
                glyph.setMinWidth(Ui.dp(this, 30));
                item.addView(glyph);
                TextView label = Ui.text(this, dest.label(), 14, fg);
                label.setTypeface(android.graphics.Typeface.create(
                        selected ? "sans-serif-medium" : "sans-serif", android.graphics.Typeface.NORMAL));
                item.addView(label);
                if (selected) item.setBackground(Ui.shape(Ui.color(this, UiTokens.Role.ACCENT_SOFT), 14, this));
                item.setContentDescription(dest.desc());
                item.setOnClickListener(v -> { tab = targetTab; show(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 52));
                lp.bottomMargin = Ui.dp(this, 4);
                navigation.addView(item, lp);
            } else {
                navigation.addView(Ui.iconAction(this, dest.glyph(), dest.label(), selected,
                        () -> { tab = targetTab; show(); }, dest.desc()),
                        new LinearLayout.LayoutParams(0, -2, 1));
            }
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
        return (favoritesOnly ? "favorites:" : "shelf:") + folder + "\n" + query + "\n" + formatFilter;
    }

    private String formatFilterLabel() {
        switch (formatFilter) {
            case 1: return "EPUB";
            case 2: return "PDF";
            case 3: return "TXT/MD";
            case 4: return "漫画";
            default: return "全部格式";
        }
    }

    private void show() {
        if (isDestroyed() || page == null) return;
        // I3：旧深链/自动化钩子只消费一次，给出可解释跳转，不静默丢失 tab=2 等旧语义。
        Intent incoming=getIntent();
        if(incoming!=null){
            String legacyEntry=incoming.getStringExtra(EXTRA_LEGACY_ENTRY);
            int legacyTab=incoming.getIntExtra(EXTRA_LEGACY_TAB,-1);
            NavRouter.Route legacy=null;
            if(legacyEntry!=null) legacy=NavRouter.fromLegacyEntry(legacyEntry);
            else if(legacyTab>=0) legacy=NavRouter.fromLegacyTab(legacyTab);
            if(legacy!=null){
                tab=legacy.destination.id();
                pendingLegacyNotice=legacy.explanation;
                incoming.removeExtra(EXTRA_LEGACY_ENTRY);
                incoming.removeExtra(EXTRA_LEGACY_TAB);
            }
        }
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
        else if (dest == NavDestination.EXTENSIONS) {
            // P1-A：扩展一级目的地承载真实壳层（发现边界 + 已安装真实清单）。
            // 无假市场/假插件/假权限开关；安装/启停/运行/移除的真实路径由 PluginActivity 承接。
            ExtensionScreen.render(this, content());
        }
        else about(); // 我的：阅读与记录 / 文件与任务 / 数据与设置
        if(pendingLegacyNotice!=null){
            Toast.makeText(this,pendingLegacyNotice,Toast.LENGTH_LONG).show();
            pendingLegacyNotice=null;
        }
    }

    private LinearLayout content() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = Ui.column(this);
        Ui.pad(body, wide()?28:16);
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        if (tab == 0) libraryScroll = scroll;
        return body;
    }

    private void library() {
        LinearLayout body = content();
        // v4-A 页首：衬线大标题 + 副标题 + 无底色导入，替代旧标题行的并列关系。
        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.addView(Ui.hero(this, "书库"), Ui.weight());
        importButton = Ui.linkButton(this, "＋ 导入", this::showImportSources, "导入书籍");
        titleRow.addView(importButton);
        body.addView(titleRow);
        body.addView(Ui.subtitle(this, "自己的书，慢慢读。"));
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.LG));

        // 胶囊搜索：整宽浅底、放大镜在框内；查询仍只作用于本地书库。
        LinearLayout searchPill = Ui.row(this);
        searchPill.setBackground(Ui.pill(this, Ui.color(this, UiTokens.Role.SOFT)));
        searchPill.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 4), 0);
        EditText search = new EditText(this);
        searchInput = search;
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        search.setHintTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        search.setHint("搜索书名、作者或格式");
        search.setContentDescription("搜索本地书库");
        search.setText(query);
        search.setBackground(null);
        search.setPadding(0, 0, 0, 0);
        search.setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0);
        search.setCompoundDrawablePadding(Ui.dp(this, 8));
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            search.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                    Ui.color(this, UiTokens.Role.SECONDARY)));
        }
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchPill.addView(search, new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1));
        Button clearSearch = Ui.iconButton(this, "✕", () -> search.setText(""), "清除搜索词");
        clearSearch.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        searchPill.addView(clearSearch);
        body.addView(searchPill);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.LG));

        // 续读主卡插槽：worker 异步填充，有可靠记录才显示、最多 1 个。
        resumeSlot = Ui.column(this);
        body.addView(resumeSlot);

        // 一级 tabs：全部 / 文件夹 / 珍藏；右侧保留网格与列表切换。
        LinearLayout tabsRow = Ui.row(this);
        tabsRow.addView(Ui.tab(this, "全部", ALL_BOOKS.equals(folderId) && !favoritesOnly, this::allBooks, "显示全部书籍"));
        tabsRow.addView(Ui.tab(this, "文件夹", !ALL_BOOKS.equals(folderId) && !favoritesOnly, this::rootFolder, "浏览来源文件夹"));
        tabsRow.addView(Ui.tab(this, "珍藏", favoritesOnly, this::showFavorites, "只看珍藏"));
        // 水平行的弹性空白必须给确定高度：裸 View + MATCH/WRAP 在 AT_MOST 下会吃掉整行剩余高度，
        // 空书库（body 比视口矮）时会把 tabs 撑成半屏并把 meta/列表挤出可视区。
        tabsRow.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 1), 1));
        tabsRow.addView(Ui.iconButton(this, gridMode ? "☷" : "▦", () -> {
            gridMode = !gridMode;
            getSharedPreferences("shelf", 0).edit().putBoolean("grid", gridMode).apply();
            show();
        }, gridMode ? "切换为列表视图" : "切换为网格视图"));
        body.addView(tabsRow);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.SM));

        // 紧凑元信息行：计数 / 格式筛选 / 排序，点开才出现选项，不再堆成表单。
        LinearLayout metaRow = Ui.row(this);
        countLabel = Ui.text(this, "", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        countLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        metaRow.addView(countLabel, Ui.weight());
        TextView formatPick = Ui.text(this, formatFilterLabel(), 12, Ui.color(this, UiTokens.Role.SECONDARY));
        formatPick.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        formatPick.setContentDescription("按格式筛选书库，当前 " + formatFilterLabel());
        formatPick.setMinHeight(Ui.dp(this, 48));
        formatPick.setGravity(Gravity.CENTER_VERTICAL);
        formatPick.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("按格式筛选")
                .setSingleChoiceItems(new String[]{"全部格式", "EPUB", "PDF", "TXT/MD", "漫画"}, formatFilter, (d, which) -> {
                    formatFilter = which;
                    bookPage = 0;
                    shelfScope = libraryScope();
                    shelfScrollY = 0;
                    d.dismiss();
                    show();
                }).show());
        metaRow.addView(formatPick);
        TextView sortPick = Ui.text(this, new String[]{"最近导入", "书名", "最近阅读"}[Math.max(0, Math.min(2, sortOrder))],
                12, Ui.color(this, UiTokens.Role.SECONDARY));
        sortPick.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        sortPick.setContentDescription("选择书籍排序方式");
        sortPick.setMinHeight(Ui.dp(this, 48));
        sortPick.setGravity(Gravity.CENTER_VERTICAL);
        sortPick.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("排序")
                .setSingleChoiceItems(new String[]{"最近导入", "书名", "最近阅读"}, sortOrder, (d, which) -> {
                    sortOrder = which;
                    bookPage = 0;
                    getSharedPreferences("shelf", 0).edit().putInt("sort", which).apply();
                    d.dismiss();
                    show();
                }).show());
        metaRow.addView(sortPick);
        Button select = Ui.linkButton(this, organizing ? "完成" : "选择", () -> {
            organizing = !organizing;
            if (!organizing) selectedBookIds.clear();
            show();
        }, "切换批量选择模式");
        select.setTextSize(12);
        metaRow.addView(select);
        body.addView(metaRow);
        Ui.gap(body, 4);

        if (!ALL_BOOKS.equals(folderId)) breadcrumb(body);
        if (organizing) selectionTools(body);

        LinearLayout list = Ui.column(this);
        shelfList = list;
        body.addView(list);
        renderShelf(list, false);

        // 真实快捷入口保留在列表之后，避免首屏被工具条挤占。
        Ui.gap(body, 12);
        HorizontalScrollView toolStrip = new HorizontalScrollView(this);
        toolStrip.setHorizontalScrollBarEnabled(false);
        toolStrip.setFillViewport(true);
        LinearLayout tools = Ui.row(this);
        String[] toolLabels = {"＋ 新建文件夹", "漫画", "听书", "音频", "任务"};
        Runnable[] toolActions = {
                this::createFolder,
                () -> startActivity(new Intent(this, ComicActivity.class)),
                () -> startActivity(new Intent(this, TtsActivity.class)),
                () -> startActivity(new Intent(this, AudioPlayerActivity.class)),
                () -> startActivity(new Intent(this, JobsActivity.class))
        };
        String[] toolDescs = {"新建文件夹", "打开漫画", "打开听书", "打开音频播放器", "打开任务中心"};
        for (int i = 0; i < toolLabels.length; i++) {
            TextView chip = Ui.chip(this, toolLabels[i], false, toolActions[i], toolDescs[i]);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.rightMargin = Ui.dp(this, 8);
            tools.addView(chip, clp);
        }
        if (gridMode) {
            // 封面墙旧入口保留：网格模式下用它切换是否隐藏书名，不改列表/网格语义。
            TextView wall = Ui.chip(this, hideBookTitles ? "显示书名" : "封面墙", hideBookTitles, () -> {
                hideBookTitles = !hideBookTitles;
                getSharedPreferences("shelf", 0).edit().putBoolean("hideBookTitles", hideBookTitles).apply();
                show();
            }, "切换封面墙：隐藏或显示封面下方书名");
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, -2);
            wlp.rightMargin = Ui.dp(this, 8);
            tools.addView(wall, wlp);
        }
        toolStrip.addView(tools);
        body.addView(toolStrip);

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
    }

    /** v4 §6.2：导入来源面板。内置路径置顶；未安装来源不渲染灰色死入口；末项指向真实扩展边界。 */
    private void showImportSources() {
        LinearLayout panel = Ui.column(this);
        panel.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("导入到书库")
                .setView(panel)
                .setNeutralButton("到扩展查找其他来源", (d, w) -> showExtensionSourceBoundary())
                .create();
        // 用真实两行来源替代 setItems：平台列表在部分设备不渲染，且行样式可复用 v4 分组卡。
        LinearLayout card = Ui.groupCard(this);
        card.addView(Ui.groupRow(this, "⇩", "选择文件", "从系统文件选择器导入单本或多本", () -> {
            dialog.dismiss();
            pickFiles();
        }, "选择文件"));
        card.addView(Ui.rule(this));
        card.addView(Ui.groupRow(this, "⇧", "扫描文件夹", "批量导入已授权的目录", () -> {
            dialog.dismiss();
            startActivity(new Intent(this, FolderImportActivity.class));
        }, "扫描文件夹"));
        panel.addView(card);
        Ui.gap(panel, UiTokens.spacingDp(UiTokens.Spacing.MD));
        panel.addView(Ui.notice(this, PickerImport.sourceNote(this)));
        dialog.show();
    }

    /** 次级链接只指向真实「扩展已安装/暂无来源」说明，P1-B 未就绪时不打开假市场。 */
    private void showExtensionSourceBoundary() {
        new AlertDialog.Builder(this).setTitle("扩展与导入来源")
                .setMessage(PickerImport.extensionBoundaryText(this))
                .setNegativeButton("知道了", null)
                // P1-A：收敛到「扩展」一级目的地（tab=3），不再直跳 PluginActivity 调试入口。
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
        if (folderId != null) body.addView(Ui.button(this, "‹ 返回上一级", this::parentFolder,"返回上一级文件夹"));
        HorizontalScrollView horizontal = new HorizontalScrollView(this);
        horizontal.setHorizontalScrollBarEnabled(false);
        LinearLayout trail = Ui.row(this);
        for (int i = 0; i < ancestorIds.size(); i++) {
            final int index = i;
            trail.addView(Ui.button(this, ancestorLabels.get(i), () -> ancestorFolder(index),"返回文件夹 "+ancestorLabels.get(i)));
            trail.addView(Ui.text(this, "›", 14, Ui.MUTED));
        }
        TextView current = Ui.title(this, folderLabel, 14);
        current.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        trail.addView(current);
        horizontal.addView(trail);
        body.addView(horizontal);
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
                    List<BookStore.Book> all = store.all();
                    for (BookStore.Book book : all) {
                        BookMetadataStore.Card card = metadata.get(book.id);
                        if (!favoriteFilter || (card != null && card.favorite)) books.add(book);
                    }
                    if (tagsOnly) {
                        if (filter.isEmpty()) books.clear();
                        else books.removeIf(book -> !hasMatchingTag(tags, book.id, filter));
                    } else if (searching) {
                        List<BookStore.Book> candidates = new ArrayList<>(books);
                        books.removeIf(book -> !searchKey(book.title).contains(filter)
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
                            default: keep = true;
                        }
                        if (!keep) books.remove(i);
                    }
                }
                SharedPreferences reading = getSharedPreferences("reader", MODE_PRIVATE);
                Map<String,Long> opened=new HashMap<>();
                boolean mayContinue = !searching && !favoriteFilter && currentFormat == 0 && ALL_BOOKS.equals(currentFolder);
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
                    // 主操作按状态迁移：有续读→继续阅读为唯一 primary，导入保持无底文字；
                    // 只有「整个书库为空」才给导入实心强调——不能用「无续读记录」代替空库判定，
                    // 否则 3 本书但进度不可恢复时导入会莫名变成绿色实心按钮。
                    boolean emptyShelf = books.isEmpty() && !searching && !favoriteFilter
                            && currentFormat == 0 && ALL_BOOKS.equals(currentFolder);
                    applyImportButtonStyle(emptyShelf);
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
        coverDecodesThisPage=0; // 每页重置；4 次硬上限只统计真正调用 preview 的卡片
        String summary;
        if (tagsOnly && filter.isEmpty()) summary = "标签搜索";
        else if (searching) summary = (favoritesOnly ? "在珍藏中搜索" : tagsOnly ? "标签搜索" : "全局搜索")
                + " · 找到 " + books.size() + " 本";
        else if (favoritesOnly) summary = "★ 珍藏 · " + books.size() + " 本";
        else if (ALL_BOOKS.equals(folderId)) summary = "全部书籍 · " + books.size() + " 本";
        else summary = "本层 · " + folders.size() + " 个文件夹 / " + books.size() + " 本书";
        if (formatFilter > 0) summary += " · 已应用：" + formatFilterLabel();
        if (favoritesOnly) summary += " · 已应用：珍藏";
        if (countLabel != null) {
            countLabel.setText(summary);
        } else {
            TextView status = Ui.text(this, summary, 12, Ui.color(this, UiTokens.Role.SECONDARY));
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            list.addView(status);
            Ui.gap(list, 12);
        }
        int totalItems = folders.size() + books.size();
        int pages = Math.max(1, (totalItems + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE);
        bookPage = Math.max(0, Math.min(bookPage, pages - 1));
        int start = bookPage * ITEMS_PER_PAGE;
        int end = Math.min(start + ITEMS_PER_PAGE, totalItems);
        LinearLayout gridRow=null;int gridColumn=0;
        int columns=Math.max(2,(getResources().getConfiguration().screenWidthDp-(wide()?264:32))/(wide()?150:112));
        for(int i=start;i<end;i++){
            if(i<folders.size()){addFolderRow(list,folders.get(i));continue;}
            BookStore.Book current=books.get(i-folders.size());visibleBooks.add(current);
            if(!gridMode){addBookCard(list,current,tags.getOrDefault(current.id,Collections.emptyList()));continue;}
            if(gridColumn==0){gridRow=Ui.row(this);gridRow.setGravity(Gravity.TOP);list.addView(gridRow,new LinearLayout.LayoutParams(-1,-2));}
            addBookTile(gridRow,current,tags.getOrDefault(current.id,Collections.emptyList()));gridColumn++;
            if(gridColumn==columns)gridColumn=0;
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

    /** 漫画进度在独立 comicProgress SP 按内容指纹存；书架无 id→指纹索引，按 name_ 轻量匹配，
     *  匹配不到返回 -1（宁可不显示）。不解压归档，开销可控。 */
    private int comicPageFor(BookStore.Book book) {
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

    /** 导入按钮主次迁移：默认无底文字；仅整个书库为空时给唯一实心 PRIMARY 引导导入。 */
    private void applyImportButtonStyle(boolean primary) {
        if (importButton == null) return;
        // v4-A：默认保持原型右上角「＋ 导入」的无底文字形态；只有书库为空、需要引导导入时
        // 才临时给实心强调，仍复用 linkButton 的 48dp 命中区与 14sp 字号。
        int fg = Ui.color(this, primary ? UiTokens.Role.ON_ACCENT : UiTokens.Role.ACCENT);
        importButton.setTextColor(fg);
        android.graphics.drawable.GradientDrawable shape = primary
                ? Ui.shape(Ui.color(this, UiTokens.Role.ACCENT), UiTokens.radiusDp(UiTokens.Radius.BUTTON), this)
                : null;
        importButton.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.color(this, UiTokens.Role.ACCENT) & 0x18FFFFFF),
                shape, null));
    }

    /** v3 续读主卡：ACCENT_SOFT 底 + 20dp 圆角 + 小封面 + 元信息 + 唯一青绿主按钮。
     *  按钮仍走 open(book)，不改阅读页的位置恢复逻辑。 */
    private void renderContinueCard(LinearLayout slot, ResolvedContinueReading r, BookStore.Book book) {
        LinearLayout card = Ui.tokenCard(this, UiTokens.Role.ACCENT_SOFT, UiTokens.Radius.CONTINUE_CARD);
        card.setOrientation(LinearLayout.HORIZONTAL);
        Ui.pad(card, UiTokens.spacingDp(UiTokens.Spacing.LG));
        // 封面占位：浅底 + 竖排衬线书名；没有真实封面图时不假装有图。
        android.widget.FrameLayout cover = new android.widget.FrameLayout(this);
        cover.setBackground(Ui.shape(Ui.coverTint(this, book.title), UiTokens.radiusDp(UiTokens.Radius.COVER), this));
        cover.addView(Ui.verticalTitle(this, book.title, 15, Ui.color(this, UiTokens.Role.PRIMARY), 5),
                new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        TextView mark = Ui.text(this, "OPENLEAF ORIGINAL", 7, Ui.color(this, UiTokens.Role.SECONDARY));
        mark.setLetterSpacing(0.08f);
        android.widget.FrameLayout.LayoutParams markParams = new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        markParams.setMargins(Ui.dp(this, 8), 0, 0, Ui.dp(this, 8));
        cover.addView(mark, markParams);
        card.addView(cover, new LinearLayout.LayoutParams(Ui.dp(this, 96), Ui.dp(this, 136)));
        LinearLayout info = Ui.column(this);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, -2, 1);
        infoParams.leftMargin = Ui.dp(this, 16);
        card.addView(info, infoParams);
        info.addView(Ui.text(this, "继续上次的阅读", 11, Ui.color(this, UiTokens.Role.SECONDARY)));
        TextView heading = Ui.text(this, book.title, 22, Ui.color(this, UiTokens.Role.PRIMARY));
        heading.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL));
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(heading);
        Ui.gap(info, 4);
        TextView position = Ui.text(this, r.positionText, 12, Ui.color(this, UiTokens.Role.SECONDARY));
        position.setMaxLines(2);
        info.addView(position);
        Ui.gap(info, 10);
        // 装饰性进度线：不写具体百分比，避免伪造读数。
        LinearLayout track = Ui.row(this);
        View done = new View(this);
        done.setBackgroundColor(Ui.color(this, UiTokens.Role.ACCENT));
        View rest = new View(this);
        rest.setBackgroundColor(Ui.color(this, UiTokens.Role.DIVIDER));
        track.addView(done, new LinearLayout.LayoutParams(0, Ui.dp(this, 2), 4));
        track.addView(rest, new LinearLayout.LayoutParams(0, Ui.dp(this, 2), 6));
        info.addView(track);
        Ui.gap(info, 12);
        Button resume = Ui.primaryToken(this, "继续阅读 →", () -> open(book), "继续阅读 " + book.title);
        info.addView(resume, new LinearLayout.LayoutParams(-1, Ui.dp(this, 44)));
        card.setContentDescription("继续阅读 " + book.title + "，" + r.positionText);
        card.setOnClickListener(v -> open(book));
        slot.addView(card);
        Ui.gap(slot, UiTokens.spacingDp(UiTokens.Spacing.LG));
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
        boolean emptyLibrary = allBooks && !searching && !favoritesOnly && formatFilter == 0;
        boolean filterActive = favoritesOnly || tagsOnly || formatFilter > 0 || !allBooks;
        // 条件串只用于展示，判断一律取自真实状态；双零时两组条件同时可见，不归咎于某一个。
        StringBuilder conditions = new StringBuilder();
        if (favoritesOnly) conditions.append("珍藏");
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
            message = "导入本地书籍后即可在这里继续阅读；本地导入不需要插件，离线也能使用。";
            cta = "导入文件"; desc = "导入本地书籍"; action = this::pickFiles;
        } else if (filterActive) {
            title = "没有符合筛选条件的书籍";
            message = "已应用：" + shownConditions + "；关键词与合集范围会保留。";
            cta = "清除筛选"; desc = "清除筛选条件，保留关键词"; action = this::clearFiltersKeepKeyword;
        } else {
            title = folderId == null ? "还没有来源文件夹" : "此文件夹为空";
            message = folderId == null ? "可通过导入菜单扫描文件夹后阅读。"
                    : "当前层没有直接归档的书籍或子文件夹；可导入文件或返回上层。";
            cta = "清除筛选"; desc = "清除筛选条件，保留关键词"; action = this::clearFiltersKeepKeyword;
        }
        // SURFACE 卡 + 58dp ACCENT_SOFT 图标底；次级文字只放 SURFACE（4.88:1），不碰 SOFT。
        LinearLayout panel = Ui.tokenCard(this, UiTokens.Role.SURFACE, UiTokens.Radius.CARD);
        int pad = UiTokens.spacingDp(UiTokens.Spacing.LG);
        panel.setPadding(pad, pad, pad, pad);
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
            applyImportButtonStyle(false);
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
        formatFilter = 0; // 格式也是筛选，清除时一并复位；排序与布局不动。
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
        TextView icon = Ui.text(this, "▤", 18, Ui.color(this, UiTokens.Role.ACCENT));
        icon.setGravity(Gravity.CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 44)));
        LinearLayout info = Ui.column(this);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = Ui.text(this, folder.name, 16, Ui.color(this, UiTokens.Role.PRIMARY));
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        name.setMaxLines(2);
        info.addView(name);
        info.addView(Ui.micro(this, folder.bookCount + " 本（当前层）"));
        row.addView(Ui.text(this, "›", 20, Ui.color(this, UiTokens.Role.SECONDARY)));
        row.setContentDescription("打开文件夹 " + folder.name + "，" + folder.bookCount + " 本，当前层");
        row.setOnClickListener(v -> enterFolder(folder));
        if (!BookStore.UNCLASSIFIED.equals(folder.id)) row.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this).setTitle(folder.name).setItems(new String[]{"重命名", "删除文件夹"}, (d, which) -> {
                Intent intent = new Intent(this, OrganizeBooksActivity.class).putExtra("action", which == 0 ? "rename" : "delete")
                        .putExtra("folderId", folder.id).putExtra("folderName", folder.name);
                startActivityForResult(intent, REQUEST_ORGANIZE);
            }).show();
            return true;
        });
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
            TextView star = Ui.text(this, "★", 15, 0xFFBA7517);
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

    private void addBookTile(LinearLayout row, BookStore.Book book, List<String> tags) {
        LinearLayout tile = Ui.column(this);
        Ui.pad(tile, 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.bottomMargin = Ui.dp(this, 14);
        row.addView(tile, lp);
        android.widget.FrameLayout coverFrame = new android.widget.FrameLayout(this);
        coverFrame.setBackground(Ui.shape(Ui.coverTint(this, book.title), UiTokens.radiusDp(UiTokens.Radius.COVER), this));
        // 竖排书名限制在封面内并给底部角标留白：长标题不再压到 OPENLEAF ORIGINAL 上。
        android.widget.FrameLayout.LayoutParams titleParams =
                new android.widget.FrameLayout.LayoutParams(-1, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        titleParams.setMargins(Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 28));
        coverFrame.addView(Ui.verticalTitle(this, book.title, 16, Ui.color(this, UiTokens.Role.PRIMARY), 5),
                titleParams);
        TextView mark = Ui.text(this, "OPENLEAF ORIGINAL", 7, 0xFF6B7A6E);
        mark.setLetterSpacing(0.08f);
        android.widget.FrameLayout.LayoutParams markParams = new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        markParams.setMargins(Ui.dp(this, 8), 0, 0, Ui.dp(this, 8));
        coverFrame.addView(mark, markParams);
        BookMetadataStore.Card metadata = cardMetadata.get(book.id);
        boolean hasCover = metadata != null && !metadata.coverName.isEmpty();
        if (hasCover && coverDecodesThisPage < 4) {
            coverDecodesThisPage++;
            final String coverName = metadata.coverName;
            android.widget.ImageView image = new android.widget.ImageView(this);
            image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription(book.title + " 封面");
            coverFrame.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -1));
            long request = libraryRequest;
            worker.execute(() -> {
                try {
                    android.graphics.Bitmap bitmap = CoverCache.preview(this, coverName, 420);
                    runOnUiThread(() -> {
                        if (!isDestroyed() && request == libraryRequest && bitmap != null) image.setImageBitmap(bitmap);
                    });
                } catch (Exception ignored) { }
            });
        }
        boolean wall = hideBookTitles && !organizing && gridMode; // 封面墙：只留封面，不改变长按/点击/批量选择语义
        coverFrame.setContentDescription("打开 " + book.title);
        tile.addView(coverFrame, new LinearLayout.LayoutParams(-1, Ui.dp(this, wall ? 208 : 150)));
        coverFrame.setOnClickListener(v -> { if (organizing) toggleBook(book.id); else open(book); });
        if (!wall) {
            Ui.gap(tile, 6);
            TextView title = Ui.text(this, book.title, 14, Ui.color(this, UiTokens.Role.PRIMARY));
            title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            title.setSingleLine();
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(title);
            if (metadata != null && !metadata.author.isEmpty()) {
                TextView author = Ui.text(this, metadata.author, 11, Ui.color(this, UiTokens.Role.SECONDARY));
                author.setSingleLine();
                author.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tile.addView(author);
            }
            SharedPreferences reading = getSharedPreferences("reader", 0);
            int progress = reading.getInt("progress_" + book.id, 0);
            if (book.format.equals("pdf")) {
                int count = reading.getInt("pdf_count_" + book.id, 0);
                progress = count > 0 ? Math.round(100f * (reading.getInt("pdf_page_" + book.id, 0) + 1) / count) : 0;
            }
            tile.addView(Ui.micro(this, progress > 0 ? "已读 " + progress + "%"
                    : book.format.toUpperCase(Locale.ROOT) + " · 未读"));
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
        tile.setOnLongClickListener(v -> { showBookMenu(book); return true; });
    }

    /** 书卡长按菜单：在线书多一项「检查更新」，兑现书源页那句「可在书架中检查更新」。 */
    private void showBookMenu(BookStore.Book book){
        boolean online = new OnlineBookStore(this).findByBookId(book.id) != null;
        List<String> items = new ArrayList<>();
        items.add("阅读");
        items.add("详情与书评");
        if (online) items.add("检查更新");
        items.add("删除");
        new AlertDialog.Builder(this).setTitle(book.title)
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    String action = items.get(which);
                    if ("阅读".equals(action)) open(book);
                    else if ("详情与书评".equals(action))
                        startActivity(new Intent(this, BookDetailActivity.class).putExtra("bookId", book.id));
                    else if ("检查更新".equals(action)) checkBookUpdates(book);
                    else openDelete(book);
                }).show();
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

        StringBuilder message = new StringBuilder();
        if (paused) message.append("导入已暂停：新增 ").append(added).append(" 本 · 重复 ")
                .append(duplicates).append(" 本，可在任务中心查看失败明细");
        else message.append("导入完成：新增 ").append(added).append(" 本 · 重复 ")
                .append(duplicates).append(" 本 · 失败 ").append(failed).append(" 项");
        if (comicStrings != null && !comicStrings.isEmpty()) message.append("\n")
                .append(comicStrings.size()).append(" 个漫画文件未入库，可在下方逐个打开");
        LinearLayout content = Ui.column(this);
        Ui.pad(content, 20);
        content.addView(Ui.text(this, message.toString(), 14, Ui.INK));
        if (failures != null && failures.length > 0) {
            TextView detail = Ui.text(this, "失败明细：\n" + String.join("\n", failures), 12, Ui.MUTED);
            detail.setTextIsSelectable(true); // 可复制
            content.addView(detail);
        }
        if (comicStrings != null) for (final String uriString : comicStrings) {
            final Uri comicUri = Uri.parse(uriString);
            String name = displayNameOf(comicUri);
            Button open = Ui.button(this, "打开 " + name, () -> startActivity(
                    new Intent(this, ComicActivity.class).setData(comicUri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
            open.setContentDescription("用漫画阅读器打开 " + name);
            content.addView(open);
        }
        new AlertDialog.Builder(this).setTitle("拖拽导入结果").setView(content)
                .setPositiveButton("知道了", null).show();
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

    private void pickFiles() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setType("*/*");
        // .olbook may be reported as generic binary or ZIP by document providers.
        // The importer validates the filename/format independently.
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(intent, 10); }
        catch (ActivityNotFoundException e) { error("无法打开文件选择器", e); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==REQUEST_ORGANIZE){
            if(result==RESULT_OK){selectedBookIds.clear();bookPage=0;show();}
            return;
        }
        if (request != 10 || result != RESULT_OK || data == null) return;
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
            new AlertDialog.Builder(this).setTitle("导入结果")
                    .setMessage(summary + (task.errors.isEmpty() ? "" : "\n\n" + task.errors))
                    .setPositiveButton("知道了", null).show();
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
        body.addView(Ui.subtitle(this, "声音、漫画与来源，都在这里。"));
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 本地内容入口为主：每个入口都打开真实的内置能力，不做来源聚合假象。
        body.addView(Ui.sectionTitle(this, "本地内容"));
        Ui.gap(body, 8);
        LinearLayout localCard = Ui.groupCard(this);
        localCard.addView(Ui.groupRow(this, "♫", "听书", "当前章节或选中文字，交给系统朗读", () -> startActivity(new Intent(this, TtsActivity.class)), "打开听书"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "▶", "音频", "本地音频播放与播放列表", () -> startActivity(new Intent(this, AudioPlayerActivity.class)), "打开音频播放器"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "▣", "漫画", "CBZ / CBR 与图片目录", () -> startActivity(new Intent(this, ComicActivity.class)), "打开漫画阅读器"));
        localCard.addView(Ui.rule(this));
        localCard.addView(Ui.groupRow(this, "⇧", "本地文件", "从系统文件选择器导入", () -> startActivity(new Intent(this, LocalFilesActivity.class)), "浏览本地文件"));
        body.addView(localCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 来源为次：只列真实存在的来源入口与边界。
        body.addView(Ui.sectionTitle(this, "内容来源"));
        Ui.gap(body, 8);
        LinearLayout sourceCard = Ui.groupCard(this);
        sourceCard.addView(Ui.groupRow(this, "⌘", "OPDS 目录 / 漫画源 / 音乐源", "导入 JSON 源，仅静态 HTTPS", () -> startActivity(new Intent(this, CatalogActivity.class)), "浏览 OPDS 目录与媒体源"));
        sourceCard.addView(Ui.rule(this));
        sourceCard.addView(Ui.groupRow(this, "≡", "Legado 书源", "导入书源，只在打开时联网", () -> startActivity(new Intent(this, LegadoActivity.class)), "在线搜书"));
        body.addView(sourceCard);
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

    private void about() {
        LinearLayout body = content();
        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.BOTTOM);
        titleRow.addView(Ui.hero(this, "我的"), Ui.weight());
        body.addView(titleRow);
        body.addView(Ui.subtitle(this, "阅读、文件与自己的偏好。"));
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 阅读与记录：旧「想法」「记录」外开入口迁入，原内容与编辑态不变。
        body.addView(Ui.sectionTitle(this, "阅读与记录"));
        Ui.gap(body, 8);
        LinearLayout readCard = Ui.groupCard(this);
        readCard.addView(Ui.groupRow(this, "✎", "想法", "摘录与随记", () -> startActivity(new Intent(this, IdeasActivity.class)), "打开想法（阅读与记录）"));
        readCard.addView(Ui.rule(this));
        readCard.addView(Ui.groupRow(this, "▤", "阅读记录", "时长与趋势", () -> startActivity(new Intent(this, StatsActivity.class)), "查看阅读记录（阅读与记录）"));
        body.addView(readCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 文件与任务：备份恢复与任务中心按任务归位。
        body.addView(Ui.sectionTitle(this, "文件与任务"));
        Ui.gap(body, 8);
        LinearLayout fileCard = Ui.groupCard(this);
        fileCard.addView(Ui.groupRow(this, "⇩", "书库备份与恢复", "带校验的 .zip 备份", () -> startActivity(new Intent(this, BackupActivity.class)), "备份与恢复书库"));
        fileCard.addView(Ui.rule(this));
        fileCard.addView(Ui.groupRow(this, "↻", "任务中心", "导入与下载任务", () -> startActivity(new Intent(this, JobsActivity.class)), "查看导入与下载任务"));
        body.addView(fileCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));

        // 数据与设置：关于文本/版本/许可证留我的；旧「应用插件」转向「扩展」一级目的地。
        body.addView(Ui.sectionTitle(this, "数据与设置"));
        Ui.gap(body, 8);
        LinearLayout settingsCard = Ui.groupCard(this);
        // DIR-03：方向是真实用户偏好，入口落在「我的 → 数据与设置」，与 reader/theme 正交。
        settingsCard.addView(Ui.groupRow(this, "◐", "外观与阅读偏好", "三个外观方向，与阅读主题无关", this::showDirectionSettings,
                "选择外观方向：安静书房、效率工具或内容画廊；只改界面外观，不影响阅读主题"));
        settingsCard.addView(Ui.rule(this));
        settingsCard.addView(Ui.groupRow(this, "✧", "应用插件与扩展", "本地 JSON 插件", () -> { tab = NavDestination.EXTENSIONS.id(); show(); }, "打开扩展（原应用插件入口）"));
        settingsCard.addView(Ui.rule(this));
        settingsCard.addView(Ui.groupRow(this, "ℹ", "第三方许可与声明", "MIT License", this::showThirdPartyLicenses, "查看第三方许可与声明"));
        body.addView(settingsCard);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XXL));

        // 关于文本（版本/许可证/边界）原样保留，仅把备份入口路径表述更新为「我的」。
        body.addView(Ui.text(this, "OPEN SOURCE · OFFLINE FIRST", 11, Ui.color(this, UiTokens.Role.SECONDARY)));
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
                + "\n\n开源许可\nMIT License。完整源代码、构建方式与已知限制见项目 README。", 15, Ui.color(this, UiTokens.Role.SECONDARY)));
    }

    /**
     * v4 P1-A / DIR-03：外观方向三选一。只写 openleaf_ui/direction 并重建 chrome；
     * 阅读主题（reader/theme）、阅读位置、书库搜索/筛选/选中、插件启停都不触碰。
     */
    private void showDirectionSettings() {
        LinearLayout list = Ui.column(this);
        Ui.pad(list, 16);
        final int current = UiPrefs.direction(this);
        final AlertDialog[] dialog = new AlertDialog[1];
        for (final Direction direction : Direction.values()) {
            final boolean selected = current == direction.value();
            Button option = Ui.button(this,
                    (selected ? "● " : "○ ") + direction.label(),
                    () -> {
                        UiPrefs.setDirection(this, direction.value());
                        if (dialog[0] != null) dialog[0].dismiss();
                        // 只重建 chrome：tab/query/selection/滚动由 onSaveInstanceState 恢复；
                        // 插件状态在 openleaf_plugins、阅读位置在各阅读器 prefs，均不受影响。
                        recreate();
                    },
                    "外观方向：" + direction.label() + (selected ? "，当前选中" : "，点按切换"));
            styleDirectionOption(option, selected);
            list.addView(option, new LinearLayout.LayoutParams(-1, -2));
            Ui.gap(list, 8);
        }
        list.addView(Ui.text(this,
                "方向只改变界面外观，不会切换阅读主题，也不会重置阅读位置、搜索词或插件状态。",
                13, Ui.color(this, UiTokens.Role.SECONDARY)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        dialog[0] = new AlertDialog.Builder(this).setTitle("外观与阅读偏好 · 方向")
                .setView(scroll).setNegativeButton("取消", null).create();
        PluginScreen.show(dialog[0]);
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

    /** T03：关于页三方许可入口，复用已有 AlertDialog/ScrollView，不新增依赖。 */
    private void showThirdPartyLicenses() {
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        box.addView(Ui.text(this,
                "自 0.14.0 起，应用打包以下第三方组件；其余字体、书籍、统计或广告 SDK 仍不打包。"
                + "\n\nlibmobi（MOBI / PRC / AZW / AZW3 解析）"
                + "\n许可证：LGPL-3.0-or-later；形态：上游 C 源码经 NDK 编成独立 so，动态链接加载。"
                + "\n许可证原文与源码/重建/替换说明见 THIRD_PARTY_LICENSES/libmobi-LGPL-3.0.txt、"
                + "THIRD_PARTY_LICENSES/libmobi-SOURCE-OFFER.md。"
                + "\nDRM 边界：libmobi 的加密文档能力未被启用，加密文档在解析前被硬拒绝，绝不调用解密接口。"
                + "\n\nAndroidX Media3（播放器内核 / UI / 媒体会话）"
                + "\n许可证：Apache-2.0；版本：1.11.1；许可证原文见 THIRD_PARTY_LICENSES/media3-APACHE-2.0.txt。"
                + "\n\n完整声明总览见项目根目录 THIRD_PARTY_NOTICES.md。"
                + "\nOpenLeaf 原创代码仍为 MIT，与 LGPL 组件以动态链接 + 独立 so 方式隔离，MIT 主体不被传染；"
                + "Apache-2.0 组件按 Apache-2.0 条款独立声明，不混入 MIT。",
                14, Ui.MUTED));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this).setTitle("第三方许可与声明")
                .setView(scroll).setPositiveButton("知道了", null).show();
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
