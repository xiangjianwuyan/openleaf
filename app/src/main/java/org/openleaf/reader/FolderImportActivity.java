package org.openleaf.reader;

import org.openleaf.reader.application.ServiceRegistry;
import org.openleaf.reader.core.ImportFolderDisplay;
import org.openleaf.reader.core.VeneraComicsFormat;
import org.openleaf.reader.core.ContentContracts.ItemState;
import org.openleaf.reader.core.ContentContracts.JobState;
import org.openleaf.reader.core.ScanStorageAnalysis;
import org.openleaf.reader.core.UiTokens;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Folder chooser and retained, cancellable batch importer. Parent registers this Activity. */
public final class FolderImportActivity extends Activity {
    static final int RESULT_OTHER_SOURCES = RESULT_FIRST_USER;
    private static final int REQUEST_BOOKS = 7020;
    private static final int REQUEST_TREE=7021;
    private static final int REQUEST_REPORT=7022;
    private static final int REQUEST_IMAGE_COLLECTION = 7023;
    private static final int REQUEST_EHVIEWER_DATABASE = 7024;
    private static final int REQUEST_EHVIEWER_TREE = 7025;
    private static final int REQUEST_EPUB_COMIC = 7026;
    private static final int REQUEST_PDF_COMIC = 7027;
    private static final String PREFS="folder_import";
    /**
     * 书架里的导入根分组名。{@link BookStore#ensureImportFolder} 按 (source_tree, relative_path) 找到既有行时
     * 会顺手把 name 改成传入的 rootName，所以重试执行器（JobRetryRunner）必须复用同一个字面量，
     * 否则会把用户已有的「导入文件夹」改名。
     */
    static final String IMPORT_ROOT_NAME = "导入文件夹";
    private static ImportTask task;

    /** 前台自动刷新用它避让手动导入：task 是进程内单例，正在跑时不要让两条管线同时写库。 */
    static boolean isBusy() {
        ImportTask current = task;
        return current != null && current.running();
    }
    private LinearLayout root, body, actions, footer, scanIntro;
    private android.widget.ScrollView browseScroll;
    private LinearLayout formatChipsRow, emptyStateCard, warningBanner, quickFoldersBox;
    private Button importButton, smartTab, browseTab;
    private boolean browsing;
    private AlertDialog settingsDialog, confirmDialog;
    /** 导入完成后的结果对话框与可复制/可导出的失败明细文本。 */
    private AlertDialog resultDialog;
    private String pendingReport;
    private TextView status, summary, errors, source, sourceSub, emptyTitle, emptyDesc;
    private Button emptyPrimaryBtn, emptySecondaryBtn;
    private ProgressBar importProgress;
    private ListView list;
    private CandidateAdapter adapter;
    private String activeFormatFilter = "";
    private ImportFolderDisplay.SortOrder sortOrder = ImportFolderDisplay.SortOrder.NEW_FIRST;
    private Button stopButton, selectionButton, searchButton, sortButton, comicGroupingButton;
    private String fileQuery = "";
    private CheckBox autoVenera,epubFormat,pdfFormat,txtFormat,mobiFormat,referenceFiles,autoImport,groupFolders;
    private android.widget.RadioButton structureSubfolders, structureFlat;
    private TextView configFolderPath;
    private EditText maxSize, minSizeKb;
    private AlertDialog importDialog;
    private AlertDialog choiceDialog;
    private AlertDialog ehViewerDialog;
    private AlertDialog ehViewerResultDialog;
    private TextView importStatus;
    private ProgressBar importBar;
    private final Runnable importListener = this::renderPickerImport;

    // 只保留后台任务，不让任务持有重建前的页面或对话框。
    private PickerImport picker;
    private boolean directPickFiles;
    private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean attached;
    private Uri ehViewerDatabase;
    private Uri ehViewerTree;
    private static EhViewerJob ehViewerJob;
    private final EhViewerJob.Listener ehViewerListener = new EhViewerJob.Listener() {
        @Override public void changed() {
            if (attached && !isFinishing() && !isDestroyed()) main.post(FolderImportActivity.this::renderEhViewer);
        }
        @Override public void finished() {
            if (attached && !isFinishing() && !isDestroyed()) main.post(FolderImportActivity.this::renderEhViewer);
        }
    };
    private final TaskListener listener=new TaskListener() {
        public void changed() { if (attached && !isFinishing() && !isDestroyed()) main.post(() -> { if (attached && !isFinishing() && !isDestroyed()) render(); }); }
        public void batch() { if (attached && !isFinishing() && !isDestroyed()) main.post(() -> { if (attached && !isFinishing() && !isDestroyed()) renderImportSummary(); }); }
        public void progress() { if (attached && !isFinishing() && !isDestroyed()) main.post(() -> { if (attached && !isFinishing() && !isDestroyed()) renderProgress(); }); }
        public void finished() { main.post(() -> {
            // 与 changed/batch/progress 同一口径：Activity 已不可见（按 Home/切走）时不在其上弹窗，
            // 交给 onStart 的 offerPendingResult() 补弹。
            if (!attached || isFinishing() || isDestroyed()) return;
            // 不在这里置 resultShown：失败明细是异步读出来的，置早了会在
            // 「结果还没 show 出来、Activity 就被销毁」的窗口里把补弹机会一起吃掉。
            offerPendingResult();
        }); }
    };

    static final String EXTRA_STORAGE_ANALYSIS = "org.openleaf.reader.STORAGE_ANALYSIS";
    static final String EXTRA_START_MODE = "org.openleaf.reader.START_MODE";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (task == null) task = new ImportTask(getApplicationContext());
        picker = (PickerImport) getLastNonConfigurationInstance();
        directPickFiles = "pickFiles".equals(getIntent().getStringExtra(EXTRA_START_MODE));
        browsing = state != null && state.getBoolean("browsing") && !task.running();
        fileQuery = state == null ? "" : state.getString("fileQuery", "");
        if (state != null) {
            activeFormatFilter = state.getString("formatKey", "");
            int sortIdx = state.getInt("sortOrder", 0);
            ImportFolderDisplay.SortOrder[] allSorts = ImportFolderDisplay.SortOrder.values();
            sortOrder = (sortIdx >= 0 && sortIdx < allSorts.length) ? allSorts[sortIdx] : ImportFolderDisplay.SortOrder.NEW_FIRST;
            String savedDatabase = state.getString("ehViewerDatabase", "");
            String savedTree = state.getString("ehViewerTree", "");
            ehViewerDatabase = savedDatabase.isEmpty() ? null : Uri.parse(savedDatabase);
            ehViewerTree = savedTree.isEmpty() ? null : Uri.parse(savedTree);
        }
        build();
        if (adapter != null) adapter.filter = activeFormatFilter;
        renderMode();
        if (state == null && !task.running()) {
            String startMode = getIntent().getStringExtra(EXTRA_START_MODE);
            if (directPickFiles) {
                pickBooks();
            } else if ("config".equals(startMode)) {
                main.post(this::showSettings);
            }
        }
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("formatKey", activeFormatFilter);
        out.putInt("sortOrder", sortOrder.ordinal());
        out.putBoolean("browsing", browsing);
        out.putString("fileQuery", fileQuery);
        out.putString("ehViewerDatabase", ehViewerDatabase == null ? "" : ehViewerDatabase.toString());
        out.putString("ehViewerTree", ehViewerTree == null ? "" : ehViewerTree.toString());
        super.onSaveInstanceState(out);
    }
    @Override public Object onRetainNonConfigurationInstance() { return picker; }

    @Override protected void onStart() {
        super.onStart();
        attached = true;
        task.attach(listener);
        if (picker != null) {
            picker.listener = importListener;
            renderPickerImport();
        } else {
            render();
            offerPendingResult();
        }
        if (ehViewerJob != null) {
            ehViewerJob.attach(ehViewerListener);
            renderEhViewer();
        }
    }

    @Override protected void onStop() {
        attached = false;
        task.detach(listener);
        if (picker != null && picker.listener == importListener) picker.listener = null;
        if (ehViewerJob != null) ehViewerJob.detach(ehViewerListener);
        closeImportDialog();
        closeChoiceDialog();
        closeEhViewerDialogs();
        super.onStop();
    }

    @Override public void onBackPressed() {
        if (task.running()) { new AlertDialog.Builder(this).setTitle("导入正在进行")
                .setMessage("返回会停止扫描或等待当前文件解析完成，已经导入的书籍会保留。")
                .setNegativeButton("继续",null).setPositiveButton("停止并返回",(d,w)->{task.cancel();finish();}).show(); }
        else if (ehViewerJob != null && ehViewerJob.running) {
            new AlertDialog.Builder(this).setTitle("EhViewer 导入正在进行")
                    .setMessage("返回会停止后续导入，已经加入书架的漫画会保留。")
                    .setNegativeButton("继续", null)
                    .setPositiveButton("停止并返回", (d, w) -> {
                        ehViewerJob.cancel();
                        finish();
                    }).show();
        }
        else super.onBackPressed();
    }

    private void showImportProblems() {
        final String details = task.errorText();
        if (details.isEmpty()) return;
        TextView message = Ui.text(this, details, 14, Ui.color(this, UiTokens.Role.PRIMARY));
        message.setTextIsSelectable(true);
        message.setLineSpacing(Ui.dp(this, 4), 1f);
        message.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12));
        android.widget.ScrollView detailScroll = new android.widget.ScrollView(this);
        detailScroll.addView(message, new android.widget.ScrollView.LayoutParams(-1, -2));
        LinearLayout panel = Ui.column(this);
        panel.addView(detailScroll, new LinearLayout.LayoutParams(-1,
                Math.round(getResources().getDisplayMetrics().heightPixels * .58f)));
        new AlertDialog.Builder(this).setTitle("扫描与导入详情")
                .setView(panel).setNeutralButton("复制详情", (d, w) -> {
                    android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText("扫描与导入详情", details));
                    Toast.makeText(this, "已复制导入详情", Toast.LENGTH_SHORT).show();
                }).setPositiveButton("知道了", null).show();
    }

    private void build() {
        root=Ui.column(this); Ui.mount(this,root,Ui.color(this,UiTokens.Role.BACKGROUND));
        buildImportModes();
        body=Ui.column(this);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        root.addView(body,new LinearLayout.LayoutParams(-1,0,1));

        // 1. 目录卡片：友好路径 + 书架归档 + 有合理间距的操作按钮
        LinearLayout dirCard = Ui.column(this);
        dirCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 16));
        Ui.pad(dirCard, 14);
        source = Ui.tokenText(this, "尚未选择目录", UiTokens.Typography.BODY, UiTokens.Role.PRIMARY);
        source.setTypeface(Typeface.DEFAULT_BOLD);
        source.setMaxLines(2);
        source.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        dirCard.addView(source);
        Ui.gap(dirCard, 3);
        sourceSub = Ui.tokenText(this, "单本引用原文件，漫画目录和合集按本复制", UiTokens.Typography.AUX, UiTokens.Role.SECONDARY);
        sourceSub.setMaxLines(1);
        sourceSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        dirCard.addView(sourceSub);
        Ui.gap(dirCard, 12);
        actions = Ui.row(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        Button pickDirBtn = Ui.secondaryToken(this, "换目录", this::chooseOrSwitchTree, "选择或切换要扫描的文件夹");
        Button rescanBtn = Ui.secondaryToken(this, "重新扫描", this::scanAuthorizedTree, "重新扫描当前已授权的目录");
        Button moreBtn = Ui.secondaryToken(this, "更多", this::showScanOptions, "增量差异、存储分析与导入设置");
        LinearLayout.LayoutParams btnLp1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
        btnLp1.rightMargin = Ui.dp(this, 8);
        LinearLayout.LayoutParams btnLp2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
        btnLp2.rightMargin = Ui.dp(this, 8);
        actions.addView(pickDirBtn, btnLp1);
        actions.addView(rescanBtn, btnLp2);
        actions.addView(moreBtn, new LinearLayout.LayoutParams(-2, Ui.dp(this, 44)));
        dirCard.addView(actions);
        body.addView(dirCard);

        if (getIntent().getBooleanExtra(EXTRA_STORAGE_ANALYSIS, false)) {
            Ui.gap(body, 8);
            LinearLayout storageBar = Ui.row(this);
            storageBar.setGravity(Gravity.CENTER_VERTICAL);
            storageBar.addView(Ui.tokenText(this, "大文件分析模式", UiTokens.Typography.AUX, UiTokens.Role.SECONDARY), Ui.weight());
            Button analysis = Ui.linkButton(this, "查看最大文件 ›", this::showStorageAnalysis, "查看扫描结果中的最大文件");
            storageBar.addView(analysis);
            body.addView(storageBar);
        }

        LinearLayout settings=Ui.column(this);
        settings.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 16));
        addImportSettings(settings);
        android.widget.ScrollView settingsScroll=new android.widget.ScrollView(this);
        settingsScroll.addView(settings);
        settingsDialog=new AlertDialog.Builder(this).setView(settingsScroll).create();

        // 2. 横向格式筛选胶囊条（替代分散的原生 Spinner）
        Ui.gap(body, 10);
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        formatChipsRow = Ui.row(this);
        formatChipsRow.setGravity(Gravity.CENTER_VERTICAL);
        chipScroll.addView(formatChipsRow);
        body.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));

        // 3. 搜索 / 排序 / 批量选择紧凑工具行
        Ui.gap(body, 8);
        LinearLayout utilityRow = Ui.row(this);
        utilityRow.setGravity(Gravity.CENTER_VERTICAL);
        searchButton = smallPillButton("搜索", this::showFileSearch, "按文件名或路径搜索");
        sortButton = smallPillButton("排序：" + sortOrder.label, this::cycleSortOrder, "切换文件排序方式");
        selectionButton = smallPillButton("批量选择", this::showSelectionMenu, "批量选择文件");
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1f);
        uLp.rightMargin = Ui.dp(this, 8);
        LinearLayout.LayoutParams uLp2 = new LinearLayout.LayoutParams(-2, Ui.dp(this, 36));
        uLp2.rightMargin = Ui.dp(this, 8);
        utilityRow.addView(searchButton, uLp);
        utilityRow.addView(sortButton, uLp2);
        utilityRow.addView(selectionButton, new LinearLayout.LayoutParams(-2, Ui.dp(this, 36)));
        body.addView(utilityRow);

        // 4. 紧凑统计与进度行
        Ui.gap(body, 8);
        summary = Ui.tokenText(this, "尚未扫描", UiTokens.Typography.AUX, UiTokens.Role.SECONDARY);
        body.addView(summary);
        status = Ui.tokenText(this, "", UiTokens.Typography.AUX, UiTokens.Role.ACCENT);
        status.setMaxLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setVisibility(View.GONE);
        LinearLayout scanStatus = Ui.row(this);
        scanStatus.setGravity(Gravity.CENTER_VERTICAL);
        scanStatus.addView(status, Ui.weight());
        comicGroupingButton = Ui.linkButton(this, "", this::showComicGrouping, null);
        comicGroupingButton.setVisibility(View.GONE);
        scanStatus.addView(comicGroupingButton);
        body.addView(scanStatus);
        importProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        importProgress.setMax(1000);
        importProgress.setVisibility(View.GONE);
        importProgress.setContentDescription("当前文件导入进度");
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 5));
        progLp.topMargin = Ui.dp(this, 6);
        body.addView(importProgress, progLp);

        // 5. 独立扫描异常提示条（暖色底，一眼可见）
        warningBanner = Ui.row(this);
        warningBanner.setGravity(Gravity.CENTER_VERTICAL);
        warningBanner.setBackground(Ui.borderedCard(this, Ui.statusBackground(this, UiTokens.Status.WARN), Ui.color(this, UiTokens.Role.DIVIDER), 12));
        warningBanner.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        errors = Ui.tokenText(this, "", UiTokens.Typography.AUX, UiTokens.Role.PRIMARY);
        errors.setTextColor(Ui.statusForeground(this, UiTokens.Status.WARN));
        errors.setMaxLines(2);
        errors.setEllipsize(android.text.TextUtils.TruncateAt.END);
        warningBanner.addView(errors, Ui.weight());
        warningBanner.setOnClickListener(v -> showImportProblems());
        warningBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams warnLp = new LinearLayout.LayoutParams(-1, -2);
        warnLp.topMargin = Ui.dp(this, 8);
        body.addView(warningBanner, warnLp);

        // 6. 可操作空态引导卡（0 发现或筛选无结果时展示，不再留大片空白）
        emptyStateCard = Ui.column(this);
        emptyStateCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 16));
        Ui.pad(emptyStateCard, 20);
        emptyTitle = Ui.tokenText(this, "未在此文件夹找到支持的书籍", UiTokens.Typography.BODY, UiTokens.Role.PRIMARY);
        emptyTitle.setTypeface(Typeface.DEFAULT_BOLD);
        emptyStateCard.addView(emptyTitle);
        Ui.gap(emptyStateCard, 6);
        emptyDesc = Ui.tokenText(this, "支持 EPUB、PDF、TXT、MD、MOBI 系列、漫画压缩包、图片目录和 Venera 漫画包",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY);
        emptyStateCard.addView(emptyDesc);
        Ui.gap(emptyStateCard, 14);
        LinearLayout emptyBtns = Ui.row(this);
        emptyPrimaryBtn = Ui.secondaryToken(this, "重新选择文件夹", this::chooseTree, "重新选择文件夹");
        emptySecondaryBtn = Ui.secondaryToken(this, "单选本地文件", this::pickBooks, "直接选择本机文件");
        LinearLayout.LayoutParams eb1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
        eb1.rightMargin = Ui.dp(this, 8);
        emptyBtns.addView(emptyPrimaryBtn, eb1);
        emptyBtns.addView(emptySecondaryBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f));
        emptyStateCard.addView(emptyBtns);
        emptyStateCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(-1, -2);
        emptyLp.topMargin = Ui.dp(this, 10);
        body.addView(emptyStateCard, emptyLp);

        // 7. 文件候选列表（卡片间距 8dp）
        Ui.gap(body, 8);
        list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(Ui.dp(this, 8));
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(this, 8));
        adapter = new CandidateAdapter(this);
        list.setAdapter(adapter);
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        // 8. 底部操作栏（唯一主按钮，禁用态与启用态视觉明确区分）
        footer = Ui.row(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 14));
        stopButton = Ui.secondaryToken(this, "停止任务", task::cancel, "停止当前扫描或导入任务");
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 50));
        stopLp.rightMargin = Ui.dp(this, 10);
        footer.addView(stopButton, stopLp);
        importButton = Ui.primaryToken(this, "导入选中的文件", this::startImport, "导入选中的文件");
        footer.addView(importButton, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1f));
        root.addView(footer, new LinearLayout.LayoutParams(-1, -2));
    }

    private Button smallPillButton(String text, Runnable onClick, String desc) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(12);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        b.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        b.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setContentDescription(desc);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private void buildImportModes() {
        LinearLayout header = Ui.column(this);
        header.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        LinearLayout title = Ui.row(this);
        title.setGravity(Gravity.CENTER_VERTICAL);
        Button backBtn = Ui.linkButton(this, "←", this::onBackPressed, "返回书库");
        backBtn.setTextSize(20);
        backBtn.setMinWidth(Ui.dp(this, 44));
        backBtn.setMinimumWidth(Ui.dp(this, 44));
        title.addView(backBtn, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        TextView pageTitle = Ui.tokenText(this, "导入本机书籍", UiTokens.Typography.PAGE_TITLE, UiTokens.Role.PRIMARY);
        pageTitle.setTypeface(Typeface.DEFAULT_BOLD);
        title.addView(pageTitle, Ui.weight());
        Button topSettings = Ui.linkButton(this, "设置", this::showSettings, "打开导入设置");
        title.addView(topSettings);
        header.addView(title);
        Ui.gap(header, 10);

        // 分段切换槽（统一圆角轨道，选中项浮起白底卡片）
        LinearLayout tabsTrack = Ui.row(this);
        tabsTrack.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.BACKGROUND),
                Ui.color(this, UiTokens.Role.DIVIDER), 14));
        tabsTrack.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        smartTab = Ui.linkButton(this, "智能导入书籍", () -> showMode(false), "智能导入书籍");
        browseTab = Ui.linkButton(this, "浏览本机书籍", () -> showMode(true), "浏览本机书籍");
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f);
        tabsTrack.addView(smartTab, tabLp);
        tabsTrack.addView(browseTab, new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f));
        header.addView(tabsTrack);
        root.addView(header);

        // 首次未扫描引导页
        scanIntro = Ui.column(this);
        scanIntro.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 16));
        LinearLayout introCard = Ui.column(this);
        introCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        Ui.pad(introCard, 18);
        TextView introTitle = Ui.tokenText(this, getIntent().getBooleanExtra(EXTRA_STORAGE_ANALYSIS, false)
                ? "扫描已授权目录 · 大文件分析" : "扫描本地文件夹导入书籍",
                UiTokens.Typography.BODY, UiTokens.Role.PRIMARY);
        introTitle.setTypeface(Typeface.DEFAULT_BOLD);
        introCard.addView(introTitle);
        Ui.gap(introCard, 6);
        introCard.addView(Ui.tokenText(this,
                "扫描电子书、漫画压缩包、图片目录和 Venera 漫画包。漫画目录和合集会按本复制到书库。",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        Ui.gap(introCard, 16);
        introCard.addView(Ui.primaryToken(this, "选择文件夹并扫描", this::scanAuthorizedTree, "选择文件夹并扫描"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        Ui.gap(introCard, 10);
        introCard.addView(Ui.secondaryToken(this, "单选本机文件", this::pickBooks, "直接选择一本或多本文件"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 46)));
        scanIntro.addView(introCard);
        quickFoldersBox = Ui.column(this);
        scanIntro.addView(quickFoldersBox);
        root.addView(scanIntro);

        // 浏览本机书籍页
        LinearLayout browsePane = Ui.column(this);
        browsePane.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 16));
        LinearLayout browseCard = Ui.column(this);
        browseCard.setBackground(Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE),
                Ui.color(this, UiTokens.Role.DIVIDER), 18));
        Ui.pad(browseCard, 18);
        TextView browseTitle = Ui.tokenText(this, "选择单本或多本书籍", UiTokens.Typography.BODY, UiTokens.Role.PRIMARY);
        browseTitle.setTypeface(Typeface.DEFAULT_BOLD);
        browseCard.addView(browseTitle);
        Ui.gap(browseCard, 6);
        browseCard.addView(Ui.tokenText(this,
                "长按可多选。支持单本、.venera_comics 和多本 CBZ 的 ZIP 合集，合集按本复制到书库。",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        Ui.gap(browseCard, 16);
        browseCard.addView(Ui.primaryToken(this, "打开系统文件选择器", this::pickBooks, "选择一本或多本文件"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        Ui.gap(browseCard, 12);
        browseCard.addView(Ui.secondaryToken(this, "按文件夹拆分漫画 ZIP",
                () -> pickBooks(REQUEST_IMAGE_COLLECTION), "按文件夹拆分漫画 ZIP"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 46)));
        Ui.gap(browseCard, 6);
        browseCard.addView(Ui.tokenText(this, "默认每个图片文件夹复制为一本；若子目录也可能是同一本书的章节，导入前会让你选择合为一本或分开导入。",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        Ui.gap(browseCard, 12);
        browseCard.addView(Ui.secondaryToken(this, "导入 EhViewer 下载",
                this::startEhViewerImport, "从 EhViewer 数据库和下载目录迁移已完成的漫画"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 46)));
        Ui.gap(browseCard, 6);
        browseCard.addView(Ui.tokenText(this,
                "需要选择 EhViewer 的数据库文件和下载目录；只迁移已完成的本地漫画，不读取账号或网络任务。",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        Ui.gap(browseCard, 12);
        browseCard.addView(Ui.secondaryToken(this, "将 EPUB 作为漫画导入",
                () -> pickBooks(REQUEST_EPUB_COMIC), "将 EPUB 作为漫画导入"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 46)));
        Ui.gap(browseCard, 6);
        browseCard.addView(Ui.tokenText(this, "按阅读顺序复制图片，不保留正文文字和排版。图文混排的书请用上方的普通文件选择器。",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        Ui.gap(browseCard, 12);
        browseCard.addView(Ui.secondaryToken(this, "将 PDF 作为漫画导入",
                () -> pickBooks(REQUEST_PDF_COMIC), "将 PDF 作为漫画导入"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 46)));
        Ui.gap(browseCard, 6);
        browseCard.addView(Ui.tokenText(this, "逐页转成图片，第一页兼作封面。副本会占用额外空间，不支持需要密码的 PDF。",
                UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        browsePane.addView(browseCard);
        Ui.gap(browsePane, 12);
        LinearLayout extCard = Ui.groupCard(this);
        extCard.addView(Ui.groupRow(this, "⌘", "外部来源与扩展", "查看 OPDS、本地 JSON 等其他来源", () -> {
            setResult(RESULT_OTHER_SOURCES);
            finish();
        }, "到扩展查找其他来源"));
        browsePane.addView(extCard);
        // 新增分册操作后，横屏或大字号下仍须能滚动到原有的扩展入口。
        browseScroll = new android.widget.ScrollView(this);
        browseScroll.addView(browsePane);
        root.addView(browseScroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void showMode(boolean browse) {
        if (browse && task.running()) { toast("请先等待当前任务结束"); return; }
        browsing = browse;
        renderMode();
    }

    private void renderMode() {
        styleTab(smartTab, !browsing);
        styleTab(browseTab, browsing);
        boolean hasScan = task.sourceTree != null;
        scanIntro.setVisibility(!browsing && !hasScan ? View.VISIBLE : View.GONE);
        if (!browsing && !hasScan) renderQuickFolders();
        browseScroll.setVisibility(browsing ? View.VISIBLE : View.GONE);
        body.setVisibility(!browsing && hasScan ? View.VISIBLE : View.GONE);
        footer.setVisibility(body.getVisibility());
    }

    private void renderQuickFolders() {
        if (quickFoldersBox == null) return;
        quickFoldersBox.removeAllViews();
        List<Uri> persisted = persistedTreeUris();
        if (persisted.isEmpty()) return;
        Ui.gap(quickFoldersBox, 14);
        quickFoldersBox.addView(Ui.tokenText(this, "已授权目录（点按直接扫描）", UiTokens.Typography.AUX, UiTokens.Role.SECONDARY));
        Ui.gap(quickFoldersBox, 8);
        LinearLayout card = Ui.groupCard(this);
        int limit = Math.min(persisted.size(), 5);
        for (int i = 0; i < limit; i++) {
            final Uri uri = persisted.get(i);
            String label = friendlyTree(uri);
            card.addView(Ui.groupRow(this, "▤", label, "点击立即扫描此文件夹", () -> beginScan(uri), "扫描目录 " + label));
        }
        quickFoldersBox.addView(card);
    }

    private List<Uri> persistedTreeUris() {
        List<Uri> out = new ArrayList<>();
        try {
            for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions()) {
                if (!p.isReadPermission() || p.getUri() == null) continue;
                try {
                    DocumentsContract.getTreeDocumentId(p.getUri());
                    out.add(p.getUri());
                } catch (RuntimeException ignored) {}
            }
        } catch (RuntimeException ignored) {}
        return out;
    }

    private String friendlyTree(Uri uri) {
        if (uri == null) return "尚未选择目录";
        try {
            return ImportFolderDisplay.friendlyTreePath(DocumentsContract.getTreeDocumentId(uri), uri.toString());
        } catch (RuntimeException invalid) {
            return uri.toString();
        }
    }

    private void chooseOrSwitchTree() {
        if (task.running()) { toast("请先等待当前任务结束"); return; }
        List<Uri> persisted = persistedTreeUris();
        if (persisted.size() <= 1) {
            chooseTree();
            return;
        }
        String[] labels = new String[persisted.size() + 1];
        for (int i = 0; i < persisted.size(); i++) labels[i] = friendlyTree(persisted.get(i));
        labels[persisted.size()] = "＋ 选择其他新文件夹…";
        new AlertDialog.Builder(this).setTitle("切换扫描目录")
                .setItems(labels, (d, which) -> {
                    if (which == persisted.size()) chooseTree();
                    else {
                        Uri chosen = persisted.get(which);
                        getSharedPreferences(PREFS, 0).edit().putString("lastTree", chosen.toString()).apply();
                        beginScan(chosen);
                    }
                }).show();
    }

    private void cycleSortOrder() {
        ImportFolderDisplay.SortOrder[] all = ImportFolderDisplay.SortOrder.values();
        sortOrder = all[(sortOrder.ordinal() + 1) % all.length];
        if (sortButton != null) sortButton.setText("排序：" + sortOrder.label);
        if (adapter != null) adapter.refresh();
        list.setSelection(0);
    }

    private void styleTab(Button tab, boolean selected) {
        tab.setSelected(selected);
        tab.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tab.setTextColor(Ui.color(this, selected ? UiTokens.Role.PRIMARY : UiTokens.Role.SECONDARY));
        tab.setBackground(selected
                ? Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE), Ui.color(this, UiTokens.Role.DIVIDER), 11)
                : new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    }

    private void showScanOptions() {
        if (task.running()) { toast("请先等待当前任务结束"); return; }
        new AlertDialog.Builder(this).setTitle("扫描选项")
                .setItems(new String[]{"增量差异", "导入设置", "存储分析"}, (dialog, which) -> {
                    if (which == 0) showDelta();
                    else if (which == 1) showSettings();
                    else showStorageAnalysis();
                }).show();
    }

    /** 同一棵图片树可能是章节，也可能是多本书。只在扫描完整且存在两种解释时让用户切换。 */
    private void showComicGrouping() {
        DirectoryScanner.Result scan = task.scanResult;
        if (task.running() || scan == null || !scan.canRegroup()) return;
        String[] choices = {
                "整个文件夹合为一本\n包含根目录和子目录中的图片",
                "每个子目录一本（" + scan.childComics.size() + " 本）\n"
                        + (scan.rootImages ? "不含根目录中的图片" : "保留各子目录内的章节")
        };
        new AlertDialog.Builder(this).setTitle("漫画图片如何分册")
                .setSingleChoiceItems(choices, task.wholeComicSelected ? 0 : 1, (dialog, which) -> {
                    dialog.dismiss();
                    if (task.regroupComics(scan, which == 0)) {
                        render();
                        toast("请重新勾选要导入的漫画文件夹");
                    }
                }).setNegativeButton("取消", null).show();
    }

    private void showStorageAnalysis() {
        if (task.running()) return;
        DirectoryScanner.Result scan = task.scanResult;
        if (scan == null) { toast("没有可分析的扫描结果，请先扫描文件夹"); return; }
        ScanStorageAnalysis.Report<DirectoryScanner.Candidate> report = ScanStorageAnalysis.summarize(
                task.snapshotCandidates(), file -> file.size, FolderImportActivity::candidatePath);
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 20);
        panel.addView(Ui.subtitle(this, "本次扫描的书籍文件"));
        Ui.gap(panel, 8);
        panel.addView(Ui.text(this, "已知大小合计", 13, Ui.color(this, UiTokens.Role.SECONDARY)));
        panel.addView(Ui.text(this, (report.overflow ? "超过 " : "") + analysisSize(report.knownBytes),
                26, Ui.color(this, UiTokens.Role.PRIMARY)));
        panel.addView(Ui.subtitle(this, "共 " + report.files + " 项 · 大小未知 " + report.unknown
                + " · 空文件 " + report.empty));
        if (scan.partial) {
            Ui.gap(panel, 6);
            panel.addView(Ui.subtitle(this, "扫描结果不完整，合计仅包含已发现文件。"));
        }
        Ui.gap(panel, 16);
        if (report.largest.isEmpty()) {
            panel.addView(Ui.subtitle(this, "没有可按大小排序的文件。"));
        } else {
            panel.addView(Ui.text(this, "最大文件 · " + report.largest.size() + " 项", 16,
                    Ui.color(this, UiTokens.Role.PRIMARY)));
            for (int i = 0; i < report.largest.size(); i++) {
                DirectoryScanner.Candidate file = report.largest.get(i);
                Ui.gap(panel, 10);
                panel.addView(Ui.text(this, (i + 1) + ". " + candidatePath(file), 14,
                        Ui.color(this, UiTokens.Role.PRIMARY)));
                panel.addView(Ui.subtitle(this, analysisSize(file.size)));
            }
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(panel);
        new AlertDialog.Builder(this).setTitle("存储分析").setView(scroll)
                .setPositiveButton("关闭", null).show();
    }

    private static String candidatePath(DirectoryScanner.Candidate file) {
        return file.relativePath == null || file.relativePath.isEmpty() ? file.name : file.relativePath;
    }

    private String analysisSize(long bytes) {
        return bytes < 1024 ? bytes + " B" : android.text.format.Formatter.formatShortFileSize(this, bytes);
    }

    private void showSelectionMenu() {
        new AlertDialog.Builder(this).setTitle("批量选择")
                .setItems(new String[]{"仅选未导入新书", "全选当前结果", "取消当前结果", "全选全部文件", "清空全部选择"},
                        (dialog, which) -> {
                            if (which == 0) selectNewOnly();
                            else setAll(which == 1 || which == 3, which == 1 || which == 2);
                        }).show();
    }

    private void selectNewOnly() {
        if (task.running()) { toast("请等待当前任务结束后修改选择"); return; }
        int picked = 0;
        synchronized (task.dataLock) {
            for (DirectoryScanner.Candidate c : task.candidates) {
                boolean eligible = c.size != 0 && !task.isAlreadyImported(c);
                task.selected.put(c.uri.toString(), eligible);
                if (eligible) picked++;
            }
        }
        if (adapter != null) adapter.refresh();
        renderSummary();
        toast(picked == 0 ? "当前没有未导入的新书" : "已选中 " + picked + " 本未导入新书");
    }

    private void showFileSearch() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("文件名或相对路径");
        input.setText(fileQuery);
        input.selectAll();
        LinearLayout panel = Ui.column(this);
        Ui.pad(panel, 16);
        panel.addView(input);
        new AlertDialog.Builder(this).setTitle("搜索扫描结果").setView(panel)
                .setNegativeButton("取消", null).setNeutralButton("清除", (d,w) -> applyFileQuery(""))
                .setPositiveButton("搜索", (d,w) -> applyFileQuery(input.getText().toString())).show();
    }

    private void applyFileQuery(String query) {
        fileQuery = query.trim();
        adapter.refresh();
        list.setSelection(0);
        renderSummary();
    }

    private void closeImportDialog() {
        if (importDialog != null) importDialog.dismiss();
        importDialog = null;
        importStatus = null;
        importBar = null;
    }

    /** 离开前台只移除窗口，不代替用户作决定。回到页面时由同一任务重新展示请求。 */
    private void closeChoiceDialog() {
        if (choiceDialog != null) choiceDialog.dismiss();
        choiceDialog = null;
    }

    private void closeEhViewerDialogs() {
        if (ehViewerDialog != null) ehViewerDialog.dismiss();
        ehViewerDialog = null;
        if (ehViewerResultDialog != null) ehViewerResultDialog.dismiss();
        ehViewerResultDialog = null;
    }

    private void startEhViewerImport() {
        if (task.running() || (ehViewerJob != null && ehViewerJob.running)) {
            toast("已有导入任务正在进行");
            return;
        }
        ehViewerDatabase = null;
        ehViewerTree = null;
        // 只在本次迁移期间读取来源，不占用用户的持久授权名额。
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "application/octet-stream", "application/x-sqlite3", "application/vnd.sqlite3"
                });
        try {
            startActivityForResult(intent, REQUEST_EHVIEWER_DATABASE);
        } catch (android.content.ActivityNotFoundException missing) {
            toast("无法打开文件选择器");
        }
    }

    private void pickEhViewerTree() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_EHVIEWER_TREE);
        } catch (android.content.ActivityNotFoundException missing) {
            toast("无法打开文件夹选择器");
        }
    }

    private void startEhViewerJob() {
        if (ehViewerDatabase == null || ehViewerTree == null) {
            toast("请先选择 EhViewer 数据库和下载目录");
            return;
        }
        if (task.running() || (ehViewerJob != null && ehViewerJob.running)) {
            toast("已有导入任务正在进行");
            return;
        }
        ehViewerJob = new EhViewerJob(getApplicationContext(), ehViewerDatabase, ehViewerTree);
        ehViewerJob.attach(ehViewerListener);
        ehViewerJob.start();
        renderEhViewer();
    }

    private void renderEhViewer() {
        EhViewerJob job = ehViewerJob;
        if (!attached || job == null || isDestroyed() || isFinishing()) return;
        if (job.running) {
            if (ehViewerDialog == null) {
                LinearLayout content = Ui.column(this);
                Ui.pad(content, 20);
                TextView message = Ui.text(this, "", 14, Ui.INK);
                message.setTag("ehViewerStatus");
                content.addView(message);
                Ui.gap(content, 12);
                ProgressBar bar = new ProgressBar(this);
                bar.setTag("ehViewerProgress");
                content.addView(bar);
                ehViewerDialog = new AlertDialog.Builder(this)
                        .setTitle("导入 EhViewer 下载")
                        .setView(content)
                        .setCancelable(false)
                        .setNegativeButton("停止导入", null)
                        .create();
                ehViewerDialog.show();
                ehViewerDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> job.cancel());
            }
            View dialogRoot = ehViewerDialog.getWindow() == null ? null
                    : ehViewerDialog.getWindow().getDecorView();
            TextView message = dialogRoot == null ? null
                    : (TextView) dialogRoot.findViewWithTag("ehViewerStatus");
            if (message != null) message.setText(job.status());
            Button stop = ehViewerDialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (stop != null) stop.setEnabled(!job.cancelled);
            return;
        }
        closeEhViewerProgressDialog();
        if (job.done && !job.resultShown && ehViewerResultDialog == null) showEhViewerResult(job);
    }

    private void closeEhViewerProgressDialog() {
        if (ehViewerDialog != null) ehViewerDialog.dismiss();
        ehViewerDialog = null;
    }

    private void showEhViewerResult(EhViewerJob job) {
        String title = job.cancelled || job.stopped ? "EhViewer 导入已停止"
                : job.fatal.isEmpty() ? "EhViewer 导入完成" : "EhViewer 导入失败";
        String summary = (job.cancelled || job.stopped ? "已停止 · " : "")
                + "成功 " + job.added + " · 已存在 " + job.duplicates + " · 失败 " + job.failed;
        // 显示和复制使用同一份明细；仅限制页面布局的行数，不截掉复制结果中的后续失败项。
        String report = summary + (job.fatal.isEmpty() ? "" : "\n\n" + job.fatal) + job.failureText();
        if (!job.cancelled && !job.stopped && job.added + job.duplicates + job.failed == 0)
            report += "\n\n数据库中没有已完成的下载。";
        final String details = report;
        // 超长文本不能直接经过剪贴板的 Binder 事务，沿用导入页已有的文件保存流程。
        boolean saveInstead = details.length() > 120000;
        String action = saveInstead ? "另存为 txt" : "复制详情";
        TextView text = Ui.text(this, visibleDetail(details, "「" + action + "」"), 14, Ui.color(this, UiTokens.Role.PRIMARY));
        text.setTextIsSelectable(true);
        text.setLineSpacing(Ui.dp(this, 4), 1f);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(text, new android.widget.ScrollView.LayoutParams(-1, -2));
        LinearLayout panel = Ui.column(this);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1,
                Math.round(getResources().getDisplayMetrics().heightPixels * .58f)));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(panel)
                .setCancelable(false)
                .setNeutralButton(action, (d, w) -> {
                    if (saveInstead) {
                        pendingReport = details;
                        finishEhViewerJob(job);
                        saveReport();
                        return;
                    }
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("EhViewer 导入详情", details));
                        toast("导入详情已复制");
                    }
                    // 中立按钮也会关闭窗口。只在用户主动操作后消费结果，旋转或切后台时仍由 onStart 恢复。
                    finishEhViewerJob(job);
                })
                .setPositiveButton("完成", (d, w) -> finishEhViewerJob(job))
                .create();
        ehViewerResultDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (ehViewerResultDialog == dialog) ehViewerResultDialog = null;
        });
        dialog.show();
    }

    private void finishEhViewerJob(EhViewerJob job) {
        job.resultShown = true;
        job.detach(ehViewerListener);
        if (ehViewerJob == job) ehViewerJob = null;
        ehViewerDatabase = null;
        ehViewerTree = null;
        if (ehViewerResultDialog != null) {
            ehViewerResultDialog.dismiss();
            ehViewerResultDialog = null;
        }
    }

    /** 目录名来自压缩包，限制首屏预览长度；只展示前六个，实际选择适用于所有可读子目录。 */
    private void showImageFolderChoice(PickerImport task, PickerImport.ChoiceRequest request) {
        if (choiceDialog != null) return;
        int count = request.folders.size();
        StringBuilder message = new StringBuilder();
        if (task.total > 1) message.append("第 ").append(task.item).append(" / ").append(task.total)
                .append(" 个文件：").append(previewName(task.name)).append("\n\n");
        message.append("合为一本：把「").append(previewName(request.title)).append("」里的子目录作为章节。")
                .append("\n分开导入：每个子目录一本。").append("\n\n共 ").append(count).append(" 个子目录");
        if (count > 6) message.append("，仅列出前 6 个");
        for (int i = 0; i < Math.min(6, count); i++) message.append('\n').append(previewName(request.folders.get(i)));
        if (task.total > 1) message.append("\n\n取消将停止本批导入，已添加的书会保留。");
        choiceDialog = new AlertDialog.Builder(this)
                .setTitle("选择漫画分册方式")
                .setMessage(message)
                .setNegativeButton("取消", (d, w) -> { if (task.choice == request) task.stop(); })
                .setOnCancelListener(d -> { if (task.choice == request) task.stop(); })
                .setNeutralButton("分开导入", (d, w) -> task.answer(request, false))
                .setPositiveButton("合为一本", (d, w) -> task.answer(request, true))
                .create();
        choiceDialog.setCanceledOnTouchOutside(false);
        choiceDialog.show();
    }

    /** 仅缩短预览，避免拆开补充平面汉字；归档查找和写入仍使用原始名称。 */
    private static String previewName(String name) {
        String line = name.replace('\r', ' ').replace('\n', ' ');
        return line.codePointCount(0, line.length()) <= 64 ? line : line.substring(0, line.offsetByCodePoints(0, 63)) + "…";
    }

    private void renderPickerImport() {
        PickerImport task = picker;
        if (!attached || task == null || isDestroyed() || isFinishing()) return;
        // 页面重建时两个窗口都不存在。只显示当前步骤，不能再用进度窗挡住待答的选择框。
        if (task.choice != null) {
            closeImportDialog();
            showImageFolderChoice(task, task.choice);
            return;
        }
        closeChoiceDialog();
        if (task.done) {
            task.listener = null;
            closeImportDialog();
            setResult(RESULT_OK, task.receipt());
            finish();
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
        // 转漫画时进度单位为正文页，复用进度条，不把页数格式化成字节数。
        boolean pages = task.phase == BookStore.ImportPhase.COMIC_PAGES;
        boolean determinate = !task.stopping && (task.phase == BookStore.ImportPhase.COPY || pages) && task.size > 0;
        if (task.stopping) state = "正在停止…已经导入的书籍会保留。";
        else if (task.item > 0) {
            state = "第 " + task.item + " / " + task.total + " 个文件";
            if (!task.name.isEmpty()) state += "\n" + task.name;
            if (task.phase == BookStore.ImportPhase.COPY) {
                state += "\n正在读取";
                if (task.bytes > 0 || determinate) state += " · " + android.text.format.Formatter.formatFileSize(this, task.bytes);
                if (determinate) state += " / " + android.text.format.Formatter.formatFileSize(this, task.size);
            } else if (pages) state += "\n正在生成漫画 · " + task.bytes + " / " + task.size + " 页";
            else if (task.phase == BookStore.ImportPhase.VALIDATE) state += "\n正在校验文件…";
            else if (task.phase == BookStore.ImportPhase.SAVE) state += "\n正在更新书库…";
        }
        importStatus.setText(state);
        importBar.setIndeterminate(!determinate);
        if (determinate) importBar.setProgress((int) Math.min(100, task.bytes * 100 / task.size));
        importDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!task.stopping);
    }

    private void pickBooks() {
        pickBooks(REQUEST_BOOKS);
    }

    /** 用独立请求码保存用户选择，系统返回时即使页面重建也不会丢掉分册意图。 */
    private void pickBooks(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                .setType(request == REQUEST_PDF_COMIC ? "application/pdf" : "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        // Providers may report .olbook as generic binary or ZIP; the importer validates it.
        try { startActivityForResult(intent, request); }
        catch (android.content.ActivityNotFoundException missing) { toast("无法打开文件选择器"); }
    }

    private void showSettings() {
        if (task.running()) { toast("请先等待当前任务结束"); return; }
        refreshConfigFolderLabel();
        settingsDialog.show();
        if (settingsDialog.getWindow() != null) {
            android.view.Window w = settingsDialog.getWindow();
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Ui.color(this, UiTokens.Role.SURFACE));
            float r = Ui.dp(this, 20);
            bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            w.setBackgroundDrawable(bg);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.gravity = Gravity.BOTTOM;
            lp.width = android.view.WindowManager.LayoutParams.MATCH_PARENT;
            w.setAttributes(lp);
        }
    }
    private void refreshConfigFolderLabel() {
        if (configFolderPath == null) return;
        String raw = getSharedPreferences(PREFS, 0).getString("lastTree", null);
        Uri uri = raw == null || raw.trim().isEmpty() ? null : Uri.parse(raw);
        configFolderPath.setText(uri == null ? "点击选择本地文件夹…" : friendlyTree(uri));
    }
    @Override protected void onDestroy() {
        if (picker != null && !isChangingConfigurations()) picker.stop();
        closeChoiceDialog();
        closeEhViewerDialogs();
        if (settingsDialog != null) settingsDialog.dismiss();
        if (confirmDialog != null) confirmDialog.dismiss();
        if (resultDialog != null) resultDialog.dismiss();
        super.onDestroy();
    }
    private void addImportSettings(LinearLayout body){
        SharedPreferences sp = getSharedPreferences(PREFS, 0);
        int primary = Ui.color(this, UiTokens.Role.PRIMARY);
        int secondary = Ui.color(this, UiTokens.Role.SECONDARY);
        int subtleBg = Ui.color(this, UiTokens.Role.BACKGROUND);
        int divider = Ui.color(this, UiTokens.Role.DIVIDER);

        // 顶部拖拽条 + Readest 风格标题栏（< | 导入书籍）
        View handle = new View(this);
        android.graphics.drawable.GradientDrawable hBg = new android.graphics.drawable.GradientDrawable();
        hBg.setColor(0xFFCCCCCC);
        hBg.setCornerRadius(Ui.dp(this, 2));
        handle.setBackground(hBg);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = Ui.dp(this, 10);
        body.addView(handle, hLp);

        LinearLayout headerRow = Ui.row(this);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        Button closeBtn = Ui.linkButton(this, "‹", () -> { if (settingsDialog != null) settingsDialog.dismiss(); }, "关闭");
        closeBtn.setTextSize(24);
        closeBtn.setTextColor(primary);
        headerRow.addView(closeBtn, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView sheetTitle = Ui.text(this, "导入书籍", 18, primary);
        sheetTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sheetTitle.setGravity(Gravity.CENTER);
        headerRow.addView(sheetTitle, Ui.weight());
        View rightSpacer = new View(this);
        headerRow.addView(rightSpacer, new LinearLayout.LayoutParams(Ui.dp(this, 40), 1));
        body.addView(headerRow);
        Ui.gap(body, 12);

        // 1. 文件夹选择胶囊
        body.addView(Ui.text(this, "文件夹", 13, secondary));
        Ui.gap(body, 6);
        LinearLayout folderBox = Ui.row(this);
        folderBox.setGravity(Gravity.CENTER_VERTICAL);
        folderBox.setBackground(Ui.borderedCard(this, subtleBg, divider, 12));
        folderBox.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        configFolderPath = Ui.text(this, "点击选择本地文件夹…", 14, primary);
        configFolderPath.setSingleLine(true);
        configFolderPath.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        folderBox.addView(configFolderPath, Ui.weight());
        TextView switchHint = Ui.text(this, "更换", 13, Ui.color(this, UiTokens.Role.ACCENT));
        switchHint.setPadding(Ui.dp(this, 8), 0, 0, 0);
        folderBox.addView(switchHint);
        folderBox.setOnClickListener(v -> {
            if (settingsDialog != null) settingsDialog.dismiss();
            chooseOrSwitchTree();
        });
        body.addView(folderBox);
        refreshConfigFolderLabel();
        Ui.gap(body, 16);

        // 2. 文件格式（Readest 两列网格）
        body.addView(Ui.text(this, "文件格式", 13, secondary));
        Ui.gap(body, 6);
        epubFormat = check("EPUB", sp.getBoolean("fmt_epub", true));
        pdfFormat = check("PDF", sp.getBoolean("fmt_pdf", true));
        mobiFormat = check("MOBI/AZW/AZW3", sp.getBoolean("fmt_mobi", true));
        txtFormat = check("TXT/MD", sp.getBoolean("fmt_txt", true));
        LinearLayout fmtRow1 = Ui.row(this);
        fmtRow1.addView(epubFormat, Ui.weight());
        fmtRow1.addView(pdfFormat, Ui.weight());
        body.addView(fmtRow1);
        LinearLayout fmtRow2 = Ui.row(this);
        fmtRow2.addView(mobiFormat, Ui.weight());
        fmtRow2.addView(txtFormat, Ui.weight());
        body.addView(fmtRow2);
        Ui.gap(body, 14);

        // 3. 文件大小大于（KB）— 过滤微小杂项文件
        LinearLayout minRow = Ui.row(this);
        minRow.setGravity(Gravity.CENTER_VERTICAL);
        minRow.addView(Ui.text(this, "文件大小大于", 15, primary), Ui.weight());
        LinearLayout minInputBox = Ui.row(this);
        minInputBox.setGravity(Gravity.CENTER_VERTICAL);
        minInputBox.setBackground(Ui.borderedCard(this, subtleBg, divider, 10));
        minInputBox.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        minSizeKb = new EditText(this);
        minSizeKb.setSingleLine(true);
        minSizeKb.setBackground(null);
        minSizeKb.setTextColor(primary);
        minSizeKb.setTextSize(14);
        minSizeKb.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        minSizeKb.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        minSizeKb.setHint("20");
        minSizeKb.setText(sp.getString("minKb", "20"));
        minInputBox.addView(minSizeKb, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 36)));
        TextView kbLabel = Ui.text(this, "KB", 13, secondary);
        kbLabel.setPadding(Ui.dp(this, 4), 0, 0, 0);
        minInputBox.addView(kbLabel);
        minRow.addView(minInputBox);
        body.addView(minRow);
        Ui.gap(body, 10);

        // 保留最大体积保护（折叠为紧凑行）
        LinearLayout limit = Ui.row(this);
        limit.setGravity(Gravity.CENTER_VERTICAL);
        limit.addView(Ui.text(this, "单文件上限（保护内存）", 13, secondary), Ui.weight());
        maxSize = new EditText(this);
        maxSize.setSingleLine(true);
        maxSize.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        maxSize.setHint("512");
        maxSize.setText(sp.getString("maxMb", "512"));
        maxSize.setTextSize(13);
        maxSize.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        limit.addView(maxSize, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 40)));
        limit.addView(Ui.text(this, "MB", 13, secondary));
        body.addView(limit);
        Ui.gap(body, 10);

        // 4. 原位读取图书 + 自动导入子卡片
        referenceFiles = check("原位读取图书", true);
        referenceFiles.setEnabled(false);
        body.addView(referenceFiles);
        TextView refDesc = Ui.text(this, "单本从原位置读取。漫画图片目录和合集需生成本地副本。", 12, secondary);
        refDesc.setPadding(Ui.dp(this, 32), 0, 0, Ui.dp(this, 10));
        body.addView(refDesc);

        LinearLayout autoCard = Ui.column(this);
        autoCard.setBackground(Ui.borderedCard(this, subtleBg, divider, 12));
        autoCard.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 10));
        autoImport = check("自动导入此文件夹中的新书", sp.getBoolean("auto", false));
        autoCard.addView(autoImport);
        TextView autoDesc = Ui.text(this, "当此文件夹中添加了新书时，下次打开 OpenLeaf 或返回前台时将自动增量导入。", 12, secondary);
        autoDesc.setPadding(Ui.dp(this, 32), 0, 0, 0);
        autoCard.addView(autoDesc);
        // 旧版自动导入授权只涵盖电子书。批量生成本地副本必须显式开启。
        autoVenera = check("同时导入新 .venera_comics 包（按本复制）",
                sp.getBoolean(AutoImportRunner.KEY_VENERA, false));
        autoVenera.setEnabled(autoImport.isChecked());
        autoImport.setOnCheckedChangeListener((button, enabled) -> autoVenera.setEnabled(enabled));
        autoCard.addView(autoVenera);
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(-1, -2);
        autoLp.leftMargin = Ui.dp(this, 24);
        body.addView(autoCard, autoLp);
        Ui.gap(body, 16);

        // 5. 文件夹结构（Readest 单选组）
        body.addView(Ui.text(this, "文件夹结构", 13, secondary));
        Ui.gap(body, 6);
        boolean defaultGroup = sp.getBoolean("group", true);
        groupFolders = check("", defaultGroup);
        groupFolders.setVisibility(View.GONE);
        body.addView(groupFolders);

        structureSubfolders = new android.widget.RadioButton(this);
        structureSubfolders.setText("从子文件夹创建分组");
        structureSubfolders.setTextSize(15);
        structureSubfolders.setTextColor(primary);
        structureSubfolders.setChecked(defaultGroup);
        body.addView(structureSubfolders);
        TextView subDesc = Ui.text(this, "每个一级子文件夹将成为一个书库分组。", 12, secondary);
        subDesc.setPadding(Ui.dp(this, 32), 0, 0, Ui.dp(this, 8));
        body.addView(subDesc);

        structureFlat = new android.widget.RadioButton(this);
        structureFlat.setText("全部导入到书库");
        structureFlat.setTextSize(15);
        structureFlat.setTextColor(primary);
        structureFlat.setChecked(!defaultGroup);
        body.addView(structureFlat);
        TextView flatDesc = Ui.text(this, "递归地将所有匹配的文件直接添加到书库。", 12, secondary);
        flatDesc.setPadding(Ui.dp(this, 32), 0, 0, Ui.dp(this, 16));
        body.addView(flatDesc);

        structureSubfolders.setOnClickListener(v -> {
            structureSubfolders.setChecked(true);
            structureFlat.setChecked(false);
            groupFolders.setChecked(true);
        });
        structureFlat.setOnClickListener(v -> {
            structureSubfolders.setChecked(false);
            structureFlat.setChecked(true);
            groupFolders.setChecked(false);
        });

        // 6. 底部 取消 / 确定 按钮行
        LinearLayout bottomRow = Ui.row(this);
        bottomRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button cancelBtn = Ui.linkButton(this, "取消", () -> {
            if (settingsDialog != null) settingsDialog.dismiss();
        }, "取消");
        cancelBtn.setTextColor(primary);
        cancelBtn.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        bottomRow.addView(cancelBtn);

        Button confirmBtn = new Button(this);
        confirmBtn.setAllCaps(false);
        confirmBtn.setText("确定");
        confirmBtn.setTextSize(15);
        confirmBtn.setTextColor(Color.WHITE);
        android.graphics.drawable.GradientDrawable okBg = new android.graphics.drawable.GradientDrawable();
        okBg.setColor(0xFF1F2328);
        okBg.setCornerRadius(Ui.dp(this, 12));
        confirmBtn.setBackground(okBg);
        confirmBtn.setPadding(Ui.dp(this, 24), Ui.dp(this, 10), Ui.dp(this, 24), Ui.dp(this, 10));
        confirmBtn.setOnClickListener(v -> {
            saveSettings();
            if (settingsDialog != null) settingsDialog.dismiss();
            scanAuthorizedTree();
        });
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
        okLp.leftMargin = Ui.dp(this, 10);
        bottomRow.addView(confirmBtn, okLp);
        body.addView(bottomRow);
    }
    private CheckBox check(String label,boolean checked){CheckBox box=new CheckBox(this);box.setText(label);box.setTextSize(15);box.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));box.setChecked(checked);return box;}
    private void saveSettings(){
        boolean grp = structureSubfolders != null ? structureSubfolders.isChecked() : groupFolders.isChecked();
        if (groupFolders != null) groupFolders.setChecked(grp);
        getSharedPreferences(PREFS,0).edit()
                .putString("maxMb", maxSize.getText().toString())
                .putString("minKb", minSizeKb == null ? "20" : minSizeKb.getText().toString())
                .putBoolean("fmt_epub", epubFormat == null || epubFormat.isChecked())
                .putBoolean("fmt_pdf", pdfFormat == null || pdfFormat.isChecked())
                .putBoolean("fmt_txt", txtFormat == null || txtFormat.isChecked())
                .putBoolean("fmt_mobi", mobiFormat == null || mobiFormat.isChecked())
                .putBoolean("auto", autoImport.isChecked())
                .putBoolean(AutoImportRunner.KEY_VENERA, autoVenera.isChecked())
                .putBoolean("group", grp)
                .apply();
    }
    private boolean formatEnabled(String format){return ("epub".equals(format)&&epubFormat.isChecked())||("pdf".equals(format)&&pdfFormat.isChecked())||("txt".equals(format)&&txtFormat.isChecked())||("mobi".equals(format)&&mobiFormat.isChecked());}
    private long minBytes(){try{String s=minSizeKb==null?"20":minSizeKb.getText().toString().trim();if(s.isEmpty())return 0L;long kb=Math.max(0L,Math.min(1024L*1024L,Long.parseLong(s)));return kb*1024L;}catch(Exception ignored){return 0L;}}
    private long maxBytes(){try{long mb=Math.max(1,Long.parseLong(maxSize.getText().toString().trim()));return mb>Long.MAX_VALUE/(1024L*1024L)?Long.MAX_VALUE:mb*1024L*1024L;}catch(Exception ignored){return org.openleaf.reader.core.BookParser.MAX_IMPORT_BYTES;}}

    private void chooseTree(){
        if(task.running()){toast("请先等待当前任务结束");return;}
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),REQUEST_TREE);}
        catch(android.content.ActivityNotFoundException missing){new AlertDialog.Builder(this).setTitle("无法选择文件夹")
                .setMessage("系统未提供文件夹选择器，请启用系统文件管理器后重试。").setPositiveButton("知道了",null).show();}
    }
    /**
     * 阶段 3-B Y-1：增量差异（只读展示，不自动入库/删行）。
     * 对比 media_items 快照与本次扫描候选的路径集合；mtime/size 变化在 Y-1 不判 modified
     * （SAF 不返回可靠 mtime，避免全量误报），只展示新增/消失，符合设计 Y 的"候选"边界。
     */
    private void showDelta() {
        if (task == null || task.snapshotCandidates().isEmpty()) {
            toast("请先扫描文件夹"); return;
        }
        try {
            android.database.Cursor c = LibraryDatabase.get(this).getReadableDatabase()
                    .query("media_items", new String[]{"path"}, null, null, null, null, null);
            java.util.Set<String> dbPaths = new java.util.HashSet<>();
            while (c.moveToNext()) { String p = c.getString(0); if (p != null) dbPaths.add(p); }
            c.close();
            java.util.Set<String> diskPaths = new java.util.HashSet<>();
            for (DirectoryScanner.Candidate cand : task.snapshotCandidates()) {
                String p = cand.relativePath == null || cand.relativePath.isEmpty() ? cand.name : cand.relativePath;
                if (p != null) diskPaths.add(p);
            }
            java.util.List<String> added = new java.util.ArrayList<>(diskPaths); added.removeAll(dbPaths);
            java.util.List<String> gone = new java.util.ArrayList<>(dbPaths); gone.removeAll(diskPaths);
            java.util.Collections.sort(added); java.util.Collections.sort(gone);
            String body = "快照 " + dbPaths.size() + " 项 / 本次扫描 " + diskPaths.size() + " 项\n\n"
                    + "磁盘新增（未入库候选）：" + added.size() + "\n"
                    + (added.isEmpty() ? "" : String.join("\n", added.subList(0, Math.min(12, added.size()))) + "\n")
                    + "\n快照中但本次未见：" + gone.size() + "\n"
                    + (gone.isEmpty() ? "" : String.join("\n", gone.subList(0, Math.min(12, gone.size()))))
                    + "\n\n仅展示差异，不会自动导入或删除书库中的书。";
            TextView text = Ui.text(this, body, 13, Ui.INK);
            text.setTextIsSelectable(true); Ui.pad(text, 16);
            new AlertDialog.Builder(this).setTitle("媒体库增量差异").setView(text)
                    .setPositiveButton("关闭", null).show();
        } catch (Exception e) { toast("读取媒体库快照失败：" + e.getMessage()); }
    }

    private void scanAuthorizedTree() {
        if (task.running()) { toast("扫描或导入正在进行"); return; }
        String raw = getSharedPreferences(PREFS, 0).getString("lastTree", null);
        Uri tree = raw == null ? null : Uri.parse(raw);
        if (tree != null && hasPermission(tree)) beginScan(tree);
        else chooseTree();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if (request == REQUEST_BOOKS || request == REQUEST_IMAGE_COLLECTION
                || request == REQUEST_EPUB_COMIC || request == REQUEST_PDF_COMIC) {
            // 临时授权随接收结果的页面结束而失效。保持本页存活直到所有文件完成或停止，
            // 只把回执送回书架，避免系统在 finish 时尝试把文档的读取或写入权限再次转授。
            List<Uri> selected = result == RESULT_OK && data != null
                    ? PickerImport.selectedUris(data) : Collections.emptyList();
            if (!selected.isEmpty() && PickerImport.active == null) {
                PickerImport.Mode mode = request == REQUEST_IMAGE_COLLECTION ? PickerImport.Mode.IMAGE_FOLDERS
                        : request == REQUEST_EPUB_COMIC ? PickerImport.Mode.EPUB_COMIC
                        : request == REQUEST_PDF_COMIC ? PickerImport.Mode.PDF_COMIC : PickerImport.Mode.BOOKS;
                picker = new PickerImport(this, selected, mode);
                PickerImport.active = picker;
                if (attached) {
                    picker.listener = importListener;
                    renderPickerImport();
                }
            } else {
                if (!selected.isEmpty()) toast("文件导入正在进行，请完成后重试");
                if (directPickFiles) finish();
            }
            return;
        }
        if (request == REQUEST_EHVIEWER_DATABASE) {
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            Uri uri = data.getData();
            if (!"content".equals(uri.getScheme())) {
                toast("EhViewer 数据库必须来自系统文件选择器");
                return;
            }
            ehViewerDatabase = uri;
            pickEhViewerTree();
            return;
        }
        if (request == REQUEST_EHVIEWER_TREE) {
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            Uri uri = data.getData();
            if (!"content".equals(uri.getScheme()) || !DocumentsContract.isTreeUri(uri)) {
                toast("请通过系统选择器选择 EhViewer 下载目录");
                return;
            }
            ehViewerTree = uri;
            startEhViewerJob();
            return;
        }
        if(request==REQUEST_REPORT){
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)writeReport(data.getData());
            else{ toast("已取消保存"); finish(); }
            return;
        }
        if(request!=REQUEST_TREE||result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if((data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0){
            try{
                if((data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0)
                    getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                else getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            catch(SecurityException|IllegalArgumentException temporary){
                try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
                catch(SecurityException|IllegalArgumentException unavailable){/* Check persisted read permission below. */}
            }
        }
        if(!hasPermission(uri)){new AlertDialog.Builder(this).setTitle("需要长期读取授权").setMessage("直接引用原文件需要文件夹的长期读取权限。请重新选择支持授权的目录；本次未扫描或复制文件。").setPositiveButton("重新选择",(d,w)->chooseTree()).setNegativeButton("取消",null).show();return;}
        getSharedPreferences(PREFS,0).edit().putString("lastTree",uri.toString()).apply();
        beginScan(uri);
    }
    private boolean hasPermission(Uri uri){for(android.content.UriPermission p:getContentResolver().getPersistedUriPermissions())if(uri.equals(p.getUri())&&p.isReadPermission())return true;return false;}
    private void beginScan(Uri uri){saveSettings();synchronized(task.dataLock){task.enabledFormats.clear();if(epubFormat.isChecked())task.enabledFormats.add("epub");if(pdfFormat.isChecked())task.enabledFormats.add("pdf");if(txtFormat.isChecked())task.enabledFormats.add("txt");if(mobiFormat.isChecked())task.enabledFormats.add("mobi");task.minBytes=minBytes();task.maxBytes=maxBytes();task.groupFolders=groupFolders.isChecked();}task.startScan(uri,getApplicationContext().getContentResolver());render();}
    private void startImport(){
        if(task.running()){status.setText("任务已在进行");return;}
        final int count=task.selectedCount();
        // 未选/授权失效就地说明（status 常驻），不用 Toast 作唯一持续状态。
        if(count==0){renderSummary();status.setText("尚未选择文件：勾选文件或用「全选当前 / 全选全部」后再导入。");return;}
        if(task.sourceTree==null||!hasPermission(task.sourceTree)){status.setText("目录长期读取授权已失效，请重新选择文件夹；不会复制导入");return;}
        long size=0;
        for(DirectoryScanner.Candidate c:task.snapshotCandidates()) if(task.isSelected(c)&&c.size>0) size+=c.size;
        LinearLayout view=Ui.column(this);Ui.pad(view,20);
        CheckBox group=check("同时导入目录分组信息",getSharedPreferences(PREFS,0).getBoolean("group",true));
        group.setContentDescription("同时导入目录分组信息");
        view.addView(group);
        view.addView(Ui.tokenText(this,"关闭后，所选文件会直接放在导入文件夹的直接层级。",UiTokens.Typography.AUX,UiTokens.Role.PRIMARY));
        view.addView(Ui.tokenText(this,"单本引用原文件，移动或撤销授权后需重新关联。图片目录和漫画合集会按本复制到书库，请预留空间。",UiTokens.Typography.AUX,UiTokens.Role.SECONDARY));
        confirmDialog=new AlertDialog.Builder(this).setTitle("导入确认")
                .setMessage("提交总数：" + count + " 个来源" + (size>0?"，约 "+sizeText(size):"") + "。"
                        + "\n目标合集：" + IMPORT_ROOT_NAME + "（" + (group.isChecked() ? "按子文件夹建立分组" : "直接放在导入文件夹") + "）")
                .setView(view).setNegativeButton("取消",null)
                .setPositiveButton("确认",(d,w)->{
                    // 提交当下重新读取已选集合与分组选项，不沿用弹层打开时的快照。
                    if(task.running()){status.setText("任务已在进行");return;}
                    int fresh=task.selectedCount();
                    if(fresh==0){renderSummary();status.setText("提交时已无选中文件，未执行导入。");return;}
                    if(fresh!=count){renderSummary();status.setText("选择已变化（原 "+count+" 项，现 "+fresh+" 项），请重新确认。");return;}
                    if(task.sourceTree==null||!hasPermission(task.sourceTree)){status.setText("目录长期读取授权已失效，请重新选择文件夹；不会复制导入");return;}
                    synchronized(task.dataLock){task.groupFolders=group.isChecked();}
                    getSharedPreferences(PREFS,0).edit().putBoolean("group",group.isChecked()).apply();
                    if(groupFolders!=null) groupFolders.setChecked(group.isChecked());
                    task.startImport();render();
                }).create();
        confirmDialog.show();
        if (confirmDialog.getWindow()!=null) {
            android.view.WindowManager.LayoutParams lp=confirmDialog.getWindow().getAttributes();
            lp.gravity=Gravity.BOTTOM;
            lp.width=android.view.WindowManager.LayoutParams.MATCH_PARENT;
            confirmDialog.getWindow().setAttributes(lp);
        }
    }

    /**
     * 结果回调没送达时（用户离开页面、或 Activity 不可见时 early-return）回到页面补一次结果页。
     * 成功与有失败都补：只补失败会让「全部导入成功」的用户回来看到书架多了书却没有任何回执，
     * 无法确认是否导入完整。processed/failed/added/duplicates 是 ImportTask 上的 volatile 字段，
     * 由 worker 直接维护，所以不依赖 finished() 是否执行过。
     */
    private void offerPendingResult() {
        if (task == null || task.running() || task.resultShown || task.resultOpening) return;
        // 一个包是一个检查点。首包中途停止时 processed 仍为零，包内却可能已有书入库。
        if (task.processed == 0 && task.added == 0 && task.duplicates == 0 && task.failed == 0) return;
        showResult();
    }

    /**
     * 导入完成后的结果页。旧实现只弹一个「失败 N」的 Toast 就 finish()，
     * 失败明细随 Activity 一起消失：用户既不知道是哪本书，也不知道原因。
     * 现在结果对话框常驻，明细可滚动阅读、可长按复制、可另存为 txt；
     * 数据源是 job_items 的持久化记录（不经过 MAX_ERRORS 截断，重启后仍可在任务中心查看）。
     *
     * <p>取消态也要出结果页（用户需要知道停止前导入了多少），但**不能写「导入完成」**：
     * 明明是自己按的停止，却提示"完成"，等于告知错误事实。
     */
    private void showResult() {
        final boolean stopped = task.cancelled;
        final String title = stopped ? "导入已取消" : "导入完成";
        final String summary = (stopped ? "已取消 · " : "")
                + "成功 " + task.added + " · 已存在 " + task.duplicates + " · 失败 " + task.failed
                + " · 未完成来源 " + Math.max(0, task.total - task.processed);
        if (task.failed <= 0) {
            task.resultShown = true;
            // 全重复必须单独说明：「已添加 0」很容易被读成"一本都没导入，坏了"。
            String conclusion = stopped
                    ? "已停止导入，已经导入的书籍会保留。"
                    : task.added == 0 && task.duplicates > 0
                        ? "这些书已在书架中，未重复入库。"
                        : "全部文件已加入书架。";
            final String buttonLabel = stopped ? "关闭" : "完成";
            final AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setCancelable(false).create();
            dialog.setView(importResultCard(summary, conclusion, task.added, task.duplicates, task.failed,
                    null, buttonLabel, () -> { dialog.dismiss(); finish(); }));
            resultDialog = dialog;
            dialog.show();
            return;
        }
        // 失败明细要读一次 job_items（可能上千行），放到后台线程，避免主线程掉帧。
        // resultOpening 只挡住「读到一半又被 onStart 触发一次」的重入；resultShown 要等
        // 弹窗真正 show 出来才置位——否则 Activity 在此期间销毁，补弹机会就被永久吃掉。
        task.resultOpening = true;
        new Thread(() -> {
            final String detail = task.failureReport();
            main.post(() -> {
                task.resultOpening = false;
                if (isFinishing() || isDestroyed()) return;
                showFailureDetail(title, summary, detail);
            });
        }, "openleaf-import-report").start();
    }

    /**
     * Readest 风格导入结果卡：结论句 + 「新增 / 重复 / 失败」三个强调色数值块
     * + 可滚动可复制失败明细 + 可选的主色按钮。计数与文案口径由调用方原样传入。
     */
    private LinearLayout importResultCard(String summary, String conclusion, int added, int duplicates,
                                           int failed, String failureDetail, String buttonLabel, Runnable onButton) {
        LinearLayout card = Ui.column(this);
        Ui.pad(card, 20);
        card.addView(Ui.text(this, conclusion, 15, Ui.color(this, UiTokens.Role.PRIMARY)));
        Ui.gap(card, 6);
        card.addView(Ui.text(this, summary, 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(card, 14);
        card.addView(importStatRow(added, duplicates, failed));
        if (failureDetail != null && !failureDetail.isEmpty()) {
            Ui.gap(card, 14);
            card.addView(Ui.text(this, "失败明细（同一包中已成功的漫画会保留）", 12,
                    Ui.color(this, UiTokens.Role.SECONDARY)));
            Ui.gap(card, 6);
            TextView body = Ui.text(this, failureDetail, 12, Ui.color(this, UiTokens.Role.PRIMARY));
            body.setTextIsSelectable(true);
            android.widget.ScrollView detailScroll = new android.widget.ScrollView(this);
            detailScroll.addView(body);
            card.addView(detailScroll, new LinearLayout.LayoutParams(-1, Ui.dp(this, 260)));
        }
        if (buttonLabel != null) {
            Ui.gap(card, 16);
            card.addView(Ui.primaryToken(this, buttonLabel, onButton, buttonLabel),
                    new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        }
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
        number.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        number.setGravity(Gravity.CENTER);
        block.addView(number);
        TextView caption = Ui.text(this, label, 11, Ui.color(this, UiTokens.Role.SECONDARY));
        caption.setGravity(Gravity.CENTER);
        block.addView(caption);
        return block;
    }

    private void showFailureDetail(String title, String summary, String detail) {
        pendingReport = summary + "\n\n" + detail;
        // 只截断「界面显示」；pendingReport 保存的是全量明细，复制与另存导出的都是完整清单。
        LinearLayout view = importResultCard(summary, "有内容未能加入书架，重试会跳过已导入的书。", task.added, task.duplicates,
                task.failed, visibleDetail(detail), null, null);
        Ui.gap(view, 6);
        view.addView(Ui.text(this, "同一份明细也记录在「任务中心」，重启后仍可查看。", 12,
                Ui.color(this, UiTokens.Role.SECONDARY)));
        Ui.gap(view, 6);
        // 结果页只给入口，不直接调 jobs.retryFailed()：重试仍走任务中心既有的
        // JobRetryRunner.start(Context, String) 链路；补弹路径同样经过 showFailureDetail。
        view.addView(Ui.button(this, "到任务中心重试",
                () -> startActivity(new Intent(this, JobsActivity.class)),
                "到任务中心重试：打开任务中心，使用重试失败项入口继续导入失败的文件"),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        resultDialog = new AlertDialog.Builder(this).setTitle(title).setView(view).setCancelable(false)
                .setPositiveButton("复制清单", (d, w) -> { copyReport(); finish(); })
                .setNeutralButton("另存为 txt", (d, w) -> saveReport())
                .setNegativeButton("关闭", (d, w) -> finish()).create();
        resultDialog.show();
        // 真正 show 出来才算「已展示过」，此后 offerPendingResult 不再补弹。
        task.resultShown = true;
    }

    /**
     * 明细过长时只截断界面显示（上千条失败会让单次 setText 的主线程 layout 明显卡顿）。
     * 省略行只存在于 TextView，不会进入 pendingReport —— 复制与另存拿到的始终是全量清单。
     */
    private String visibleDetail(String detail) {
        return visibleDetail(detail, "「复制清单」或「另存为 txt」");
    }

    private String visibleDetail(String detail, String action) {
        final int limit = 300;
        String body = detail.endsWith("\n") ? detail.substring(0, detail.length() - 1) : detail;
        String[] lines = body.split("\n", -1);
        if (lines.length <= limit) return detail;
        StringBuilder shown = new StringBuilder();
        for (int i = 0; i < limit; i++) shown.append(lines[i]).append('\n');
        shown.append("（此处仅显示前 ").append(limit).append(" 条，共 ").append(lines.length)
                .append(" 条；用").append(action).append("获取完整清单）");
        return shown.toString();
    }

    private void copyReport() {
        String text = pendingReport == null ? "" : pendingReport;
        if (text.isEmpty()) return;
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) { toast("当前系统不支持剪贴板"); return; }
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("导入失败明细", text));
        toast("失败明细已复制");
    }

    private void saveReport() {
        String text = pendingReport == null ? "" : pendingReport;
        if (text.isEmpty()) return;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "OpenLeaf-导入失败明细.txt");
        try { startActivityForResult(intent, REQUEST_REPORT); }
        catch (android.content.ActivityNotFoundException missing) { toast("系统没有可用的保存位置，可改用复制清单"); }
    }

    private void writeReport(Uri target) {
        String text = pendingReport == null ? "" : pendingReport;
        try (java.io.OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
            if (out == null) throw new java.io.IOException("无法写入所选位置");
            out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            toast("失败明细已保存");
        } catch (Exception error) {
            toast("保存失败：" + ImportTask.msg(error));
        }
        finish();
    }

    private void setAll(boolean checked){setAll(checked,false);}
    /** visibleOnly=true 只改当前筛选可见集合；false 改全部候选（含隐藏项）。筛选本身不清空选择。 */
    private void setAll(boolean checked,boolean visibleOnly){
        if(task.running()){toast("请等待当前任务结束后修改选择");return;}
        int skipped=0;
        synchronized(task.dataLock){
            for(DirectoryScanner.Candidate c:task.candidates){
                if(visibleOnly&&adapter!=null&&!adapter.matches(c))continue;
                // 空文件（0 字节）导入必然失败：全选也不勾上，否则等于没修默认勾选。
                // 大小未知（-1）保留勾选——用户按下「全选」是明确意图，导入时会按上限复核。
                if(checked&&c.size==0){skipped++;continue;}
                task.selected.put(c.uri.toString(),checked);
            }
        }
        if(adapter!=null){adapter.refresh();}
        renderSummary();
        if(skipped>0)toast("已跳过 "+skipped+" 个空文件（0 字节）");
    }
    private void render(){
        renderMode();
        if(adapter!=null)adapter.refresh();
        renderFormatChips();
        renderSummary();
        String problems = task.errorText();
        int errCount = task.errorCount();
        errors.setText(problems.isEmpty() ? "" : "发现 " + errCount + " 项扫描/导入异常，点击查看详情 ›");
        warningBanner.setVisibility(problems.isEmpty() ? View.GONE : View.VISIBLE);
        source.setText(task.sourceTitle());
        sourceSub.setText(task.sourceSubtitle());
        renderProgress();
    }

    private void renderFormatChips() {
        if (formatChipsRow == null) return;
        formatChipsRow.removeAllViews();
        int all = 0, comics = 0, epub = 0, pdf = 0, txt = 0, mobi = 0;
        for (DirectoryScanner.Candidate c : task.snapshotCandidates()) {
            all++;
            if ("epub".equals(c.format)) epub++;
            else if ("pdf".equals(c.format)) pdf++;
            else if ("txt".equals(c.format)) txt++;
            else if ("mobi".equals(c.format)) mobi++;
            else if (VeneraComicsFormat.isComicFormat(c.format)) comics++;
        }
        String[] labels = {"全部", "EPUB", "PDF", "TXT/MD", "MOBI", "漫画"};
        String[] keys = {"", "epub", "pdf", "txt", "mobi", "comic"};
        int[] counts = {all, epub, pdf, txt, mobi, comics};
        for (int i = 0; i < labels.length; i++) {
            final String key = keys[i];
            boolean selected = key.equals(activeFormatFilter);
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setText(counts[i] > 0 || i == 0 ? labels[i] + " (" + counts[i] + ")" : labels[i]);
            chip.setTextSize(12);
            chip.setSingleLine(true);
            chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            chip.setTextColor(selected ? Color.WHITE : Ui.color(this, UiTokens.Role.SECONDARY));
            chip.setBackground(selected
                    ? Ui.shape(Ui.color(this, UiTokens.Role.ACCENT), 18, this)
                    : Ui.borderedCard(this, Ui.color(this, UiTokens.Role.SURFACE), Ui.color(this, UiTokens.Role.DIVIDER), 18));
            chip.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
            chip.setMinWidth(0);
            chip.setMinimumWidth(0);
            chip.setContentDescription("筛选格式：" + labels[i]);
            chip.setOnClickListener(v -> {
                activeFormatFilter = key;
                if (adapter != null) {
                    adapter.filter = key;
                    adapter.refresh();
                }
                renderFormatChips();
                renderSummary();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 34));
            if (i > 0) lp.leftMargin = Ui.dp(this, 8);
            formatChipsRow.addView(chip, lp);
        }
    }

    private void renderImportSummary(){
        if(summary!=null)summary.setText("已选 "+task.total+" 项 · 正在导入 "+Math.min(task.processed+1,task.total)+" / "+task.total
                +"\n成功 "+task.added+" · 已存在 "+task.duplicates+" · 失败 "+task.failed
                +" · 未处理 "+Math.max(0,task.total-task.processed));
        renderProgress();
    }
    private void renderProgress(){
        if(status==null||importProgress==null)return;
        status.setText(task.status());
        status.setVisibility(status.length() == 0 ? View.GONE : View.VISIBLE);
        DirectoryScanner.Result scan = task.scanResult;
        boolean canRegroup = !task.running() && scan != null && scan.canRegroup();
        comicGroupingButton.setVisibility(canRegroup ? View.VISIBLE : View.GONE);
        if (canRegroup) {
            String mode = task.wholeComicSelected ? "合为一本" : "每个子目录一本";
            comicGroupingButton.setText("漫画：" + mode + " ▾");
            comicGroupingButton.setContentDescription("更改漫画分册方式，当前" + mode);
        }
        stopButton.setEnabled(task.running() && !task.cancelled);
        stopButton.setVisibility(task.running() ? View.VISIBLE : View.GONE);
        if(task.scanning){
            importProgress.setIndeterminate(true);
            importProgress.setContentDescription("扫描进行中");
            importProgress.setVisibility(View.VISIBLE);
            return;
        }
        if(!task.importing){importProgress.setVisibility(View.GONE);return;}
        importProgress.setContentDescription("当前文件导入进度");
        importProgress.setVisibility(View.VISIBLE);
        long total=task.copyTotal,done=task.copiedBytes;
        if(task.importPhase==BookStore.ImportPhase.COPY&&total>0){
            importProgress.setIndeterminate(false);
            importProgress.setProgress((int)Math.min(1000,Math.max(0,(1000.0*done)/total)));
        }else{
            importProgress.setIndeterminate(true);
        }
    }
    private void renderSummary(){
        if(summary==null)return;
        int count=0,unknown=0,visible=0,hidden=0,newCount=0;long size=0;
        for(DirectoryScanner.Candidate c:task.snapshotCandidates()){
            if(!task.isAlreadyImported(c)) newCount++;
            boolean matches=adapter==null||adapter.matches(c);
            if(matches)visible++;
            if(task.isSelected(c)){
                count++;
                if(!matches)hidden++;
                if(c.size<0)unknown++;else size+=c.size;
            }
        }
        int discovered=task.candidateCount();
        boolean filtered=!activeFormatFilter.isEmpty()||!fileQuery.isEmpty();
        String counts="发现 "+discovered+"（新书 "+newCount+"） · "+(filtered?"匹配 "+visible+" · ":"")+"已选 "+count
                +(hidden==0?"":"（含隐藏 "+hidden+"）")+(size==0?"":" · "+sizeText(size))
                +(unknown==0?"":"（另 "+unknown+" 项大小未知）");
        summary.setText(counts);
        searchButton.setText(fileQuery.isEmpty()?"搜索":"搜索："+fileQuery);
        selectionButton.setEnabled(!task.running() && discovered > 0);
        if (sortButton != null) sortButton.setEnabled(!task.running() && discovered > 1);

        // 可操作空态引导：区分「0 发现（含异常/无书）」与「筛选无匹配」
        boolean showEmptyDir = discovered == 0 && !task.scanning && !task.cancelled && task.scanResult != null;
        boolean showEmptyFilter = discovered > 0 && visible == 0 && !task.scanning;
        if (emptyStateCard != null) {
            if (showEmptyDir) {
                boolean hasErr = task.errorCount() > 0;
                emptyTitle.setText(hasErr ? "该目录未能读取到书籍" : "未在此文件夹找到支持的书籍");
                emptyDesc.setText(hasErr
                        ? "目录可能已删除、外置存储已移除或授权已失效。可点击上方黄色提示查看原因，或重新选择目录。"
                        : "支持 EPUB、PDF、TXT、MD、MOBI 系列、漫画压缩包、图片目录和 Venera 漫画包。你可以换一个文件夹，或直接单选本机文件。");
                emptyPrimaryBtn.setText("重新选择文件夹");
                emptyPrimaryBtn.setOnClickListener(v -> chooseTree());
                emptySecondaryBtn.setText("单选本地文件");
                emptySecondaryBtn.setOnClickListener(v -> pickBooks());
                emptySecondaryBtn.setVisibility(View.VISIBLE);
                emptyStateCard.setVisibility(View.VISIBLE);
                list.setVisibility(View.GONE);
            } else if (showEmptyFilter) {
                emptyTitle.setText("当前筛选条件下没有匹配文件");
                emptyDesc.setText("共有 " + discovered + " 本待选书籍被当前格式或搜索词隐藏。");
                emptyPrimaryBtn.setText("清除筛选条件");
                emptyPrimaryBtn.setOnClickListener(v -> {
                    activeFormatFilter = "";
                    fileQuery = "";
                    if (adapter != null) { adapter.filter = ""; adapter.refresh(); }
                    renderFormatChips();
                    renderSummary();
                });
                emptySecondaryBtn.setVisibility(View.GONE);
                emptyStateCard.setVisibility(View.VISIBLE);
                list.setVisibility(View.GONE);
            } else {
                emptyStateCard.setVisibility(View.GONE);
                list.setVisibility(View.VISIBLE);
            }
        }

        if(importButton!=null){
            boolean enabled = !task.running() && count > 0;
            importButton.setText(task.importing ? "正在导入…"
                    : task.scanning ? "正在扫描…"
                    : count > 0 ? "导入选中的文件（" + count + "）"
                    : discovered == 0 ? "暂无可导入文件" : "请先勾选要导入的文件");
            importButton.setEnabled(enabled);
            importButton.setBackground(enabled
                    ? Ui.shape(Ui.color(this, UiTokens.Role.ACCENT), 14, this)
                    : Ui.borderedCard(this, Ui.color(this, UiTokens.Role.BACKGROUND), Ui.color(this, UiTokens.Role.DIVIDER), 14));
            importButton.setTextColor(enabled ? Color.WHITE : Ui.color(this, UiTokens.Role.SECONDARY));
        }
    }
    private String sizeText(long size){if(size<0)return "大小未知";if(size<1024)return size+" B";if(size<1024*1024)return (size/1024)+" KB";return (size/(1024*1024))+" MB";}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}

    private interface TaskListener { void changed(); void batch(); void progress(); void finished(); }

    private static final class EhViewerJob {
        interface Listener { void changed(); void finished(); }

        final Context app;
        final Uri database;
        final Uri tree;
        final List<String> failures = Collections.synchronizedList(new ArrayList<String>());
        volatile Listener listener;
        volatile CancellationSignal signal;
        volatile boolean running;
        volatile boolean cancelled;
        volatile boolean stopped;
        volatile boolean done;
        volatile boolean resultShown;
        volatile int added;
        volatile int duplicates;
        volatile int failed;
        volatile String current = "准备读取 EhViewer 数据库";
        volatile BookStore.ImportPhase phase;
        volatile long copiedBytes;
        volatile long copyTotal;
        volatile String fatal = "";

        EhViewerJob(Context context, Uri database, Uri tree) {
            this.app = context.getApplicationContext();
            this.database = database;
            this.tree = tree;
        }

        void attach(Listener value) { listener = value; }
        void detach(Listener value) { if (listener == value) listener = null; }

        void start() {
            if (running) return;
            running = true;
            cancelled = false;
            stopped = false;
            done = false;
            resultShown = false;
            added = duplicates = failed = 0;
            failures.clear();
            fatal = "";
            current = "准备读取 EhViewer 数据库";
            signal = new CancellationSignal();
            // 每次迁移只执行一个任务，完成后退出线程，避免反复导入留下空闲执行器。
            new Thread(this::run, "openleaf-ehviewer-import").start();
        }

        private void run() {
            try {
                BookStore.ImportBatch batch = new BookStore(app).importEhViewer(
                        database, tree, signal, (name, importPhase, bytes, total) -> {
                            current = name == null || name.isEmpty() ? "正在导入漫画" : name;
                            phase = importPhase;
                            copiedBytes = Math.max(0L, bytes);
                            copyTotal = Math.max(0L, total);
                            notifyChanged();
                        });
                if (batch != null) {
                    added = batch.added;
                    duplicates = batch.duplicates;
                    failures.addAll(batch.failures);
                    failed = failures.size();
                    stopped = batch.stopped;
                }
                if (signal != null && signal.isCanceled()) cancelled = true;
            } catch (Exception failure) {
                if (signal != null && signal.isCanceled()) {
                    cancelled = true;
                    stopped = true;
                } else {
                    fatal = message(failure);
                    failed++;
                }
            } finally {
                phase = null;
                current = cancelled || stopped ? "导入已停止" : fatal.isEmpty() ? "导入完成" : "导入失败";
                running = false;
                done = true;
                Listener value = listener;
                if (value != null) value.finished();
            }
        }

        void cancel() {
            if (!running || cancelled) return;
            cancelled = true;
            stopped = true;
            CancellationSignal value = signal;
            if (value != null) {
                try { value.cancel(); } catch (RuntimeException ignored) {}
            }
            current = "正在停止…已导入的漫画会保留";
            notifyChanged();
        }

        String status() {
            StringBuilder text = new StringBuilder();
            if (cancelled && running) text.append("正在停止…\n");
            else if (phase == BookStore.ImportPhase.COPY) text.append("正在读取：");
            else if (phase == BookStore.ImportPhase.VALIDATE) text.append("正在校验：");
            else if (phase == BookStore.ImportPhase.SAVE) text.append("正在保存：");
            text.append(current);
            if (phase == BookStore.ImportPhase.COPY && copiedBytes > 0) {
                text.append("\n").append(progressSize(copiedBytes));
                if (copyTotal > 0) text.append(" / ").append(progressSize(copyTotal));
            }
            return text.toString();
        }

        String failureText() {
            synchronized (failures) {
                if (failures.isEmpty()) return "";
                StringBuilder text = new StringBuilder("\n\n失败明细：\n");
                for (String failure : failures) {
                    text.append("• ").append(failure).append('\n');
                }
                return text.toString();
            }
        }

        private void notifyChanged() {
            Listener value = listener;
            if (value != null) value.changed();
        }

        private static String message(Throwable failure) {
            String text = failure == null ? "" : failure.getMessage();
            if (text == null || text.trim().isEmpty()) {
                text = failure == null ? "未知错误" : failure.getClass().getSimpleName();
            }
            return text;
        }

        private static String progressSize(long bytes) {
            if (bytes < 1024L) return bytes + " B";
            if (bytes < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
            if (bytes < 1024L * 1024L * 1024L)
                return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
            return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
    }

    private static final class ImportTask {
        final Context app; final Object dataLock=new Object(); final ExecutorService executor=Executors.newSingleThreadExecutor();
        volatile CancellationSignal activeSignal;
        /** 只属于当前扫描结果；任务重试使用已确认的目录 URI，换目录或重新扫描重新自动判断。 */
        volatile boolean wholeComicSelected;
        volatile Uri sourceTree; volatile String rootName=IMPORT_ROOT_NAME; volatile java.util.HashSet<String> enabledFormats=new java.util.HashSet<String>(); volatile long minBytes=20L*1024L; volatile long maxBytes=org.openleaf.reader.core.BookParser.MAX_IMPORT_BYTES; volatile boolean groupFolders=true;
        final List<DirectoryScanner.Candidate> candidates=new ArrayList<DirectoryScanner.Candidate>(); final java.util.HashMap<String,Boolean> selected=new java.util.HashMap<String,Boolean>(); final List<String> errorList=new ArrayList<String>();
        final Set<String> existingUris = new HashSet<>();
        volatile TaskListener attached; volatile boolean scanning, importing, cancelled; volatile boolean resultShown, resultOpening; volatile int visited, added, duplicates, failed, processed, total; volatile String current=""; volatile DirectoryScanner.Result scanResult; volatile long lastNotify;
        volatile BookStore.ImportPhase importPhase; volatile String currentFile=""; volatile long copiedBytes,copyTotal; volatile long lastProgressNotify,lastBatchNotify;
        volatile String jobId; final org.openleaf.reader.core.ContentContracts.JobRepository jobRepo;
        ImportTask(Context c){app=c.getApplicationContext();jobRepo=ServiceRegistry.of(c).jobs();}
        int candidateCount(){synchronized(dataLock){return candidates.size();}}
        int selectedCount(){synchronized(dataLock){int n=0;for(DirectoryScanner.Candidate c:candidates)if(Boolean.TRUE.equals(selected.get(c.uri.toString())))n++;return n;}}
        ArrayList<DirectoryScanner.Candidate> snapshotCandidates(){synchronized(dataLock){return new ArrayList<DirectoryScanner.Candidate>(candidates);}}
        boolean isSelected(DirectoryScanner.Candidate c){synchronized(dataLock){return Boolean.TRUE.equals(selected.get(c.uri.toString()));}}
        boolean isAlreadyImported(DirectoryScanner.Candidate c){if(c==null||c.uri==null)return false;synchronized(dataLock){return existingUris.contains(c.uri.toString());}}
        int errorCount(){synchronized(errorList){return errorList.size();}}
        void attach(TaskListener l){attached=l;}
        void detach(TaskListener l){if(attached==l)attached=null;}
        boolean running(){return scanning||importing;}
        void notifyChanged(){long now=android.os.SystemClock.uptimeMillis();if(now-lastNotify<100)return;lastNotify=now;TaskListener l=attached;if(l!=null)l.changed();}
        void notifyBatch(){long now=android.os.SystemClock.uptimeMillis();if(now-lastBatchNotify<150)return;lastBatchNotify=now;TaskListener l=attached;if(l!=null)l.batch();}
        void notifyProgress(){long now=android.os.SystemClock.uptimeMillis();if(now-lastProgressNotify<150)return;lastProgressNotify=now;TaskListener l=attached;if(l!=null)l.progress();}
        void notifyFinal(){lastNotify=0;lastBatchNotify=lastProgressNotify=0;TaskListener l=attached;if(l!=null)l.changed();}
        ArrayList<DirectoryScanner.Candidate> snapshotSelected(){ArrayList<DirectoryScanner.Candidate> out=new ArrayList<DirectoryScanner.Candidate>();synchronized(dataLock){for(DirectoryScanner.Candidate c:candidates)if(Boolean.TRUE.equals(selected.get(c.uri.toString())))out.add(c);}return out;}
        private void refreshExistingUris() {
            Set<String> uris = new HashSet<>();
            try {
                android.database.sqlite.SQLiteDatabase db = LibraryDatabase.get(app).getReadableDatabase();
                for (String table : new String[]{"book_references", "book_sources"}) {
                    android.database.Cursor cur = db.query(table, new String[]{"source_uri"}, null, null, null, null, null);
                    try {
                        while (cur.moveToNext()) {
                            String u = cur.getString(0);
                            if (u != null && !u.isEmpty()) uris.add(u);
                        }
                    } finally { cur.close(); }
                }
            } catch (RuntimeException ignored) {}
            synchronized (dataLock) {
                existingUris.clear();
                existingUris.addAll(uris);
            }
        }
        /** 只替换漫画目录。原来勾选的一章不能自动扩大为整本，普通文件和归档的选择保持不变。 */
        boolean regroupComics(DirectoryScanner.Result scan, boolean whole) {
            synchronized (dataLock) {
                if (running() || scan != scanResult || !scan.canRegroup() || whole == wholeComicSelected)
                    return false;
                candidates.removeIf(c -> {
                    if (!VeneraComicsFormat.FOLDER.equals(c.format)) return false;
                    selected.remove(c.uri.toString());
                    return true;
                });
                if (whole) candidates.add(scan.wholeComic);
                else candidates.addAll(scan.childComics);
                wholeComicSelected = whole;
                return true;
            }
        }

        void startScan(final Uri tree,final ContentResolver resolver){if(running())return;sourceTree=tree;scanResult=null;rootName=IMPORT_ROOT_NAME;synchronized(dataLock){candidates.clear();selected.clear();}synchronized(errorList){errorList.clear();}added=duplicates=failed=processed=visited=0;cancelled=false;current="准备扫描";scanning=true;
            final CancellationSignal fresh=new CancellationSignal(); activeSignal=fresh;
            executor.execute(() -> {
                try {
                    refreshExistingUris();
                    scanResult = DirectoryScanner.scan(resolver, tree, fresh, new DirectoryScanner.Listener() {
                        public void onCandidate(DirectoryScanner.Candidate c) {
                            synchronized (dataLock) {
                                candidates.add(c);
                                boolean imported = existingUris.contains(c.uri.toString());
                                boolean enabled = VeneraComicsFormat.FOLDER.equals(c.format)
                                        || VeneraComicsFormat.BUNDLE.equals(c.format) || enabledFormats.contains(c.format);
                                selected.put(c.uri.toString(), !imported && enabled && c.size > 0 && c.size >= minBytes
                                        && c.size <= maxBytes && c.size <= BookStore.importLimit(c.format));
                            }
                        }
                        public void onProgress(int v, int m) { visited = v; notifyChanged(); }
                    });
                    rootName = scanResult.rootName;
                    wholeComicSelected = scanResult.rootImages;
                    for (String e : scanResult.errors) addError(e);
                } catch (Exception e) {
                    if (!cancelled) addError("扫描失败：" + msg(e));
                } finally {
                    activeSignal = null;
                    scanning = false;
                    current = cancelled ? "扫描已取消" : "扫描完成";
                    notifyFinal();
                }
            });
        }
        void startImport(){if(running()||sourceTree==null)return;cancelled=false;synchronized(errorList){errorList.clear();}added=duplicates=failed=processed=0;lastBatchNotify=0;resultShown=false;resultOpening=false;current="准备书库";importPhase=null;currentFile="";copiedBytes=copyTotal=0;importing=true;final ArrayList<DirectoryScanner.Candidate> picked=snapshotSelected();total=picked.size();final CancellationSignal fresh=new CancellationSignal();activeSignal=fresh;
            // 持久化任务与逐项检查点：进程死亡后可从 jobId 续跑
            jobId="folder-"+System.currentTimeMillis();
            ArrayList<org.openleaf.reader.core.ImportUseCase.Candidate> jobCandidates=new ArrayList<>();
            for(int seq=0;seq<picked.size();seq++){DirectoryScanner.Candidate c=picked.get(seq);jobCandidates.add(new org.openleaf.reader.core.ImportUseCase.Candidate(c.uri.toString(),c.relativePath,c.format,c.size));}
            // 保存当次确认的归档方式，而非在重试时读取可能已变化的全局偏好。
            final boolean grouped = groupFolders;
            jobRepo.create(jobId, grouped ? SqliteJobRepository.FOLDER : SqliteJobRepository.FLAT_FOLDER, sourceTree.toString(),
                    org.openleaf.reader.core.ImportUseCase.toJobItems(jobCandidates));
            jobRepo.updateState(jobId, JobState.RUNNING, 0, 0, 0, 0);
            executor.execute(() -> runImport(picked, fresh, grouped));
        }

        /** 结果页统计实际书籍，任务中心以来源为单位，部分失败的包仍可整体重试。 */
        private void runImport(List<DirectoryScanner.Candidate> picked, CancellationSignal fresh, boolean grouped) {
            int doneItems = 0, duplicateItems = 0, failedItems = 0;
            boolean broken = false;
            try {
                BookStore store = new BookStore(app);
                store.prepareImport(fresh);
                String storedName = store.importRootName(sourceTree);
                String archiveName = storedName != null ? storedName : rootName;
                java.util.Map<String, String> folderIds = new java.util.HashMap<>();
                for (DirectoryScanner.Candidate c : picked) {
                    if (cancelled) break;
                    current = currentFile = c.relativePath;
                    importPhase = null;
                    copiedBytes = copyTotal = 0;
                    String itemBook = null, itemError = null;
                    ItemState itemState;
                    try {
                        int slash = c.relativePath.lastIndexOf('/');
                        String parent = grouped && slash >= 0 ? c.relativePath.substring(0, slash) : "";
                        fresh.throwIfCanceled();
                        String folderId = folderIds.get(parent);
                        if (folderId == null) {
                            folderId = store.ensureImportFolder(sourceTree, archiveName, parent);
                            folderIds.put(parent, folderId);
                        }
                        BookStore.ImportBatch batch = store.importSelection(c.uri, sourceTree, fresh, folderId,
                                (name, phase, bytes, totalBytes) -> {
                                    currentFile = name == null || name.isEmpty() ? c.relativePath : name;
                                    importPhase = phase;
                                    copiedBytes = Math.max(0, bytes);
                                    copyTotal = Math.max(0, totalBytes);
                                    notifyProgress();
                                }, c.name, c.format);
                        added += batch.added;
                        duplicates += batch.duplicates;
                        failed += batch.failures.size();
                        itemBook = batch.firstBookId;
                        itemState = batch.state();
                        if (!batch.failures.isEmpty()) itemError = String.join("；", batch.failures);
                    } catch (Exception error) {
                        if (cancelled) break;
                        failed++;
                        itemError = PickerImport.message(error);
                        itemState = ItemState.FAILED;
                    }
                    if (itemError != null) addError(c.relativePath + "：" + itemError);
                    int seq = processed;
                    if (itemState == ItemState.DONE) doneItems++;
                    if (itemState == ItemState.DUPLICATE) duplicateItems++;
                    if (itemState == ItemState.FAILED) failedItems++;
                    if (itemState != ItemState.PENDING) processed++;
                    try {
                        jobRepo.checkpoint(jobId, seq, itemState, itemBook, itemError,
                                cancelled ? JobState.PAUSED : JobState.RUNNING,
                                processed, doneItems, duplicateItems, failedItems);
                    } catch (RuntimeException bookkeeping) {
                        // 已入库的书不能因任务记账失败再次记为失败。
                        android.util.Log.w("OpenLeafImport", "checkpoint failed: " + c.relativePath, bookkeeping);
                    }
                    if (itemState == ItemState.PENDING) break;
                    importPhase = null;
                    notifyBatch();
                }
            } catch (Exception error) {
                broken = !cancelled;
                if (broken) addError("准备书库失败：" + msg(error));
            } finally {
                activeSignal = null;
                importPhase = null;
                current = cancelled ? "导入已取消" : broken ? "导入失败" : "导入完成";
                try {
                    jobRepo.updateState(jobId, cancelled ? JobState.CANCELLED : broken ? JobState.FAILED : JobState.DONE,
                            processed, doneItems, duplicateItems, failedItems);
                } catch (RuntimeException updateFailure) {
                    android.util.Log.w("OpenLeafImport", "updateState failed", updateFailure);
                }
                importing = false;
                notifyFinal();
                TaskListener finished = attached;
                // 停止只中止后续工作，已提交的子书仍要通过正常回调告知用户。
                if (!broken && finished != null) finished.finished();
            }
        }
        void cancel(){
            if(cancelled||!running())return;
            cancelled=true;
            CancellationSignal signal=activeSignal;
            notifyFinal();
            if(signal!=null)new Thread(signal::cancel,"openleaf-folder-cancel").start();
        }
        void addError(String s){synchronized(errorList){if(errorList.size()<DirectoryScanner.MAX_ERRORS)errorList.add(s);}}
        String sourceTitle(){
            if(sourceTree==null)return "尚未选择目录";
            String docId;
            try{docId=DocumentsContract.getTreeDocumentId(sourceTree);}
            catch(RuntimeException invalid){docId="";}
            return ImportFolderDisplay.friendlyTreePath(docId, sourceTree.toString());
        }
        String sourceSubtitle(){
            if(sourceTree==null)return "单本引用原文件，漫画目录和合集按本复制";
            return "书架归档：" + rootName + (groupFolders ? "（按子文件夹分组）" : "（直接归档）");
        }
        String status(){
            if(cancelled&&running())return "正在停止…已导入的书籍会保留";
            if(scanning)return "正在扫描 · 已检查 "+visited+" 项";
            if(importing){
                String batch="导入 "+Math.min(processed+1,total)+" / "+total;
                if(importPhase==null)return batch+"\n准备："+current;
                String phase=importPhase==BookStore.ImportPhase.COPY?"读取":importPhase==BookStore.ImportPhase.VALIDATE?"校验":"保存";
                String detail=phase+"："+(currentFile.isEmpty()?current:currentFile);
                if(importPhase==BookStore.ImportPhase.COPY){
                    detail+=" · "+progressSize(copiedBytes);
                    if(copyTotal>0){
                        int percent=(int)Math.min(100,Math.max(0,(100.0*copiedBytes)/copyTotal));
                        detail+=" / "+progressSize(copyTotal)+"（"+percent+"%）";
                    }else detail+=" · 总大小未知";
                }
                return batch+"\n"+detail;
            }
            return current;
        }
        private static String progressSize(long bytes){
            if(bytes<1024)return bytes+" B";
            if(bytes<1024L*1024)return String.format(Locale.ROOT,"%.1f KB",bytes/1024.0);
            if(bytes<1024L*1024*1024)return String.format(Locale.ROOT,"%.1f MB",bytes/(1024.0*1024));
            return String.format(Locale.ROOT,"%.2f GB",bytes/(1024.0*1024*1024));
        }

        String errorText(){synchronized(errorList){if(errorList.isEmpty())return "";StringBuilder b=new StringBuilder("问题（最多显示 20 条）：\n");for(String s:errorList)b.append("• ").append(s).append('\n');return b.toString();}}

        /**
         * 失败明细（文件名 + 原因）。数据源是 job_items 的持久化记录，因此
         * 不受 errorList 的 MAX_ERRORS 截断，读完结果页、重启应用后仍可从任务中心取回。
         */
        String failureReport(){
            if(jobId==null)return "本次导入没有生成任务记录，无法读取明细。";
            StringBuilder out=new StringBuilder();
            int count=0;
            try{
                for(org.openleaf.reader.core.ContentContracts.JobItem item:jobRepo.items(jobId)){
                    if (item.state != ItemState.FAILED && !(item.state == ItemState.PENDING
                            && item.error != null && !item.error.isEmpty())) continue;
                    count++;
                    String name=item.relativePath==null||item.relativePath.isEmpty()?item.uri:item.relativePath;
                    String reason=item.error==null||item.error.isEmpty()?"未知原因":item.error;
                    out.append(count).append(". ").append(name).append("：").append(reason).append('\n');
                }
            }catch(RuntimeException unreadable){
                return "读取失败明细出错："+msg(unreadable);
            }
            return count==0?"没有失败项。":out.toString();
        }
        static String msg(Exception e){String s=e.getMessage();return s==null||s.length()==0?e.getClass().getSimpleName():s;}
    }
    private final class CandidateAdapter extends BaseAdapter {
        final Context context; String filter=""; final ArrayList<DirectoryScanner.Candidate> visible=new ArrayList<DirectoryScanner.Candidate>(); CandidateAdapter(Context c){context=c;}
        boolean matches(DirectoryScanner.Candidate c){
            if ("comic".equals(filter)) {
                if (!VeneraComicsFormat.isComicFormat(c.format)) return false;
            } else if (!filter.isEmpty() && !filter.equals(c.format)) return false;
            String query=fileQuery.toLowerCase(Locale.ROOT);
            return query.isEmpty()||c.name.toLowerCase(Locale.ROOT).contains(query)
                    ||(c.relativePath!=null&&c.relativePath.toLowerCase(Locale.ROOT).contains(query));
        }
        void refresh(){
            synchronized(task.dataLock){
                visible.clear();
                for(DirectoryScanner.Candidate c:task.candidates) if(matches(c)) visible.add(c);
                final java.util.Comparator<ImportFolderDisplay.SortItem> cmp = ImportFolderDisplay.comparator(sortOrder);
                Collections.sort(visible, (a, b) -> cmp.compare(
                        asSortItem(a, task.existingUris.contains(a.uri.toString())),
                        asSortItem(b, task.existingUris.contains(b.uri.toString()))));
            }
            notifyDataSetChanged();
        }
        private ImportFolderDisplay.SortItem asSortItem(final DirectoryScanner.Candidate c, final boolean imported) {
            return new ImportFolderDisplay.SortItem() {
                public String name() { return c.name; }
                public String relativePath() { return c.relativePath; }
                public long size() { return c.size; }
                public boolean alreadyImported() { return imported; }
            };
        }
        public int getCount(){return visible.size();}
        public Object getItem(int p){return p>=0&&p<visible.size()?visible.get(p):null;}
        public long getItemId(int p){return p;}
        private TextView pill(String text, int bgColor, int fgColor) {
            TextView tv = new TextView(context);
            tv.setText(text);
            tv.setTextSize(10);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(fgColor);
            tv.setBackground(Ui.shape(bgColor, 6, context));
            tv.setPadding(Ui.dp(context, 6), Ui.dp(context, 2), Ui.dp(context, 6), Ui.dp(context, 2));
            return tv;
        }
        private int formatBg(String fmt) {
            // 素笺：格式徽章底走令牌（epub=accent-soft、pdf=危险底、mobi=暖色底），其余保留冷蓝作类别区分。
            if ("epub".equals(fmt)) return Ui.color(context, UiTokens.Role.ACCENT_SOFT);
            if ("pdf".equals(fmt)) return Ui.statusBackground(context, UiTokens.Status.DANGER);
            if ("mobi".equals(fmt)) return Ui.statusBackground(context, UiTokens.Status.WARN);
            return Color.parseColor("#E9EEF5");
        }
        private int formatFg(String fmt) {
            if ("epub".equals(fmt)) return Ui.color(context, UiTokens.Role.ACCENT);
            if ("pdf".equals(fmt)) return Ui.statusForeground(context, UiTokens.Status.DANGER);
            if ("mobi".equals(fmt)) return Ui.statusForeground(context, UiTokens.Status.WARN);
            return Color.parseColor("#355273");
        }
        public View getView(int p,View convert,android.view.ViewGroup parent){
            LinearLayout row=convert instanceof LinearLayout?(LinearLayout)convert:Ui.row(context);
            if(convert==null){
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(context, 8), Ui.dp(context, 10), Ui.dp(context, 12), Ui.dp(context, 10));
                row.setBackground(Ui.borderedCard(context, Ui.color(context, UiTokens.Role.SURFACE),
                        Ui.color(context, UiTokens.Role.DIVIDER), UiTokens.radiusDp(UiTokens.Radius.CARD)));
                CheckBox box=new CheckBox(context);
                box.setTag("check");
                box.setFocusable(false);
                row.addView(box);
                LinearLayout info=Ui.column(context);
                info.setTag("info");
                LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1f);
                infoLp.leftMargin = Ui.dp(context, 4);
                row.addView(info, infoLp);
            }
            CheckBox box=(CheckBox)row.findViewWithTag("check");
            LinearLayout info=(LinearLayout)row.findViewWithTag("info");
            DirectoryScanner.Candidate c=(DirectoryScanner.Candidate)getItem(p);
            if(c==null)return row;
            boolean already = task.isAlreadyImported(c);
            info.removeAllViews();

            // 第一行：文件名
            TextView title = Ui.tokenText(context, c.name, UiTokens.Typography.BODY, UiTokens.Role.PRIMARY);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            info.addView(title);
            Ui.gap(info, 4);

            // 第二行：格式徽章 + 状态徽章 + 大小
            LinearLayout meta = Ui.row(context);
            meta.setGravity(Gravity.CENTER_VERTICAL);
            meta.addView(pill(ImportFolderDisplay.formatBadgeLabel(c.format), formatBg(c.format), formatFg(c.format)));

            String badgeText;
            int badgeBg, badgeFg;
            if (c.size == 0) {
                badgeText = "空文件"; badgeBg = Ui.statusBackground(context, UiTokens.Status.DANGER); badgeFg = Ui.statusForeground(context, UiTokens.Status.DANGER);
            } else if (c.size < 0) {
                badgeText = "大小未知"; badgeBg = Ui.statusBackground(context, UiTokens.Status.WARN); badgeFg = Ui.statusForeground(context, UiTokens.Status.WARN);
            } else if (c.size > BookStore.importLimit(c.format)) {
                badgeText = "超上限"; badgeBg = Ui.statusBackground(context, UiTokens.Status.DANGER); badgeFg = Ui.statusForeground(context, UiTokens.Status.DANGER);
            } else if (already) {
                badgeText = "已在书库"; badgeBg = Ui.color(context, UiTokens.Role.BACKGROUND); badgeFg = Ui.color(context, UiTokens.Role.SECONDARY);
            } else {
                badgeText = "新书"; badgeBg = Ui.color(context, UiTokens.Role.ACCENT_SOFT); badgeFg = Ui.color(context, UiTokens.Role.ACCENT);
            }
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
            bLp.leftMargin = Ui.dp(context, 6);
            meta.addView(pill(badgeText, badgeBg, badgeFg), bLp);

            TextView sizeTv = Ui.tokenText(context, "  ·  " + sizeText(c.size), UiTokens.Typography.AUX, UiTokens.Role.SECONDARY);
            meta.addView(sizeTv);
            info.addView(meta);

            // 第三行：相对路径（若与文件名不同）或异常提示
            String sub = (c.relativePath != null && !c.relativePath.equals(c.name)) ? c.relativePath : "";
            if (c.size == 0) sub = "0 字节空文件无法导入";
            else if (c.size > BookStore.importLimit(c.format)) sub = "超出格式上限，可手动勾选尝试";
            if (!sub.isEmpty()) {
                Ui.gap(info, 2);
                TextView subTv = Ui.tokenText(context, sub, UiTokens.Typography.AUX, UiTokens.Role.SECONDARY);
                subTv.setMaxLines(1);
                subTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                info.addView(subTv);
            }

            boolean selectable = !task.running() && c.size != 0;
            box.setOnCheckedChangeListener(null);
            box.setChecked(task.isSelected(c));
            box.setEnabled(selectable);
            box.setContentDescription((VeneraComicsFormat.FOLDER.equals(c.format)?"选择漫画文件夹：":"选择文件：") + c.name);
            box.setOnCheckedChangeListener((button, checked) -> {
                synchronized (task.dataLock) { task.selected.put(c.uri.toString(), checked); }
                renderSummary();
            });
            // 整行点击直接切换勾选，提升单手操作效率
            row.setOnClickListener(v -> {
                if (!selectable) return;
                box.setChecked(!box.isChecked());
            });
            return row;
        }
    }
}
