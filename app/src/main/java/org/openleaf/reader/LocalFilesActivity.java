package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.openleaf.reader.core.ArchiveVirtualProvider;
import org.openleaf.reader.core.BatchRenamePolicy;
import org.openleaf.reader.core.StorageProvider;
import org.openleaf.reader.core.StorageProvider.Breadcrumb;
import org.openleaf.reader.core.StorageProvider.ConflictPolicy;
import org.openleaf.reader.core.StorageProvider.StorageEntry;
import org.openleaf.reader.core.UiTokens;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地文件管理器（v0.76.0）：
 * - 仅访问用户授权的 SAF 目录树；
 * - 面包屑导航、多选批量操作、复制/剪切/粘贴剪贴板（含冲突策略）、re2j 正则批量重命名；
 * - ZIP/CBZ 压缩包透明浏览（ArchiveVirtualProvider + Zip Slip 防护）与单文件解压；
 * - 内置文本编辑、音视频直开、漫画直开与前台音频预览。
 */
public final class LocalFilesActivity extends Activity {
    private static final int REQUEST_TREE = 8101, REQUEST_AUDIO = 8102;
    private static final int IO_BUFFER_SIZE = 64 * 1024;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<Entry> files = new ArrayList<>();
    private final ArrayList<Entry> directoryEntries = new ArrayList<>();
    private final ArrayList<String> parentIds = new ArrayList<>();
    private final ArrayList<String> parentNames = new ArrayList<>();

    // 多选与剪贴板状态
    private boolean selectionMode;
    private final LinkedHashSet<String> selectedKeys = new LinkedHashSet<>();
    private final ArrayList<ClipboardItem> clipboard = new ArrayList<>();
    private boolean clipboardCut;

    // 压缩包透明浏览状态（null 表示普通 SAF 目录模式）
    private ArchiveVirtualProvider activeArchive;
    private File activeArchiveTempFile;
    private String activeArchiveName;
    private String archiveVirtualPath = "";

    private EditText fileSearch;
    private int sortMode = 0; // 0=名称, 1=大小(降序), 2=类型
    private Button sortBtn, selectBtn, pasteBtn, up;
    private LinearLayout breadcrumbRow, batchBar;
    private HorizontalScrollView breadcrumbScroll;
    private TextView batchCount, status, audioTitle, audioTime;
    private Button play;
    private SeekBar seek;
    private View audioJumps;
    private FileAdapter adapter;

    private Uri tree;
    private String directoryId, directoryName = "本地文件";
    private boolean directoryLoaded;
    private CancellationSignal query;
    private boolean busy, closed, prepared, seeking, foreground;
    private int requestGeneration, audioGeneration;
    private OpenLeafPlayer player;
    private AlertDialog dialog;

    private static final class Entry {
        final Uri uri;
        final String archivePath;
        final String name;
        final String mime;
        final long size;
        final int flags;
        final boolean isArchiveDir;

        Entry(Uri uri, String name, String mime, long size, int flags) {
            this.uri = uri;
            this.archivePath = null;
            this.name = name;
            this.mime = mime;
            this.size = size;
            this.flags = flags;
            this.isArchiveDir = false;
        }

        Entry(StorageEntry se) {
            this.uri = null;
            this.archivePath = se.path;
            this.name = se.name;
            this.mime = se.directory ? DocumentsContract.Document.MIME_TYPE_DIR : se.mimeType;
            this.size = se.size;
            this.flags = 0;
            this.isArchiveDir = se.directory;
        }

        boolean inArchive() {
            return archivePath != null;
        }

        String key() {
            return archivePath != null ? "arc:" + archivePath : (uri == null ? name : uri.toString());
        }

        boolean directory() {
            return isArchiveDir || DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
        }

        boolean audio() {
            String lower = name.toLowerCase(Locale.ROOT);
            return (mime != null && mime.startsWith("audio/"))
                    || lower.matches(".*\\.(mp3|m4a|aac|ogg|opus|wav|flac)$");
        }

        boolean video() {
            String lower = name.toLowerCase(Locale.ROOT);
            return (mime != null && mime.startsWith("video/"))
                    || (!audio() && lower.matches(".*\\.(mp4|mkv|webm|mov|m4v|avi|3gp)$"));
        }

        boolean zipArchive() {
            return !directory() && ArchiveVirtualProvider.isZipArchiveName(name);
        }

        boolean comicArchive() {
            String lower = name.toLowerCase(Locale.ROOT);
            return !directory() && (lower.endsWith(".cbz") || lower.endsWith(".cbr"));
        }
    }

    private static final class ClipboardItem {
        final Uri uri;
        final String name;
        final String mime;
        final boolean deletable;

        ClipboardItem(Uri uri, String name, String mime, boolean deletable) {
            this.uri = uri;
            this.name = name;
            this.mime = mime;
            this.deletable = deletable;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            String value = saved.getString("tree");
            if (value != null) tree = Uri.parse(value);
            directoryId = saved.getString("directoryId");
            directoryName = saved.getString("directoryName", directoryName);
            ArrayList<String> ids = saved.getStringArrayList("parents");
            ArrayList<String> names = saved.getStringArrayList("parentNames");
            if (ids != null && names != null && ids.size() == names.size()) {
                parentIds.addAll(ids);
                parentNames.addAll(names);
            }
        }
        build();
        if (tree != null && directoryId != null) {
            refresh();
        } else {
            String previous = getSharedPreferences("local_files", 0).getString("tree", null);
            if (previous != null) {
                tree = Uri.parse(previous);
                directoryId = DocumentsContract.getTreeDocumentId(tree);
                directoryName = "已授权目录";
                refresh();
            }
        }
    }

    private void build() {
        LinearLayout root = Ui.column(this);
        Ui.mount(this, root);
        LinearLayout header = Ui.column(this);
        Ui.pad(header, 14);
        root.addView(header);

        LinearLayout nav = Ui.row(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.addView(Ui.linkButton(this, "←", this::onBackPressed, "返回"));
        nav.addView(Ui.title(this, "本地文件与音频", 20), Ui.weight());
        selectBtn = Ui.secondaryToken(this, "多选", this::toggleSelectionMode, "切换多选模式");
        nav.addView(selectBtn);
        header.addView(nav);

        LinearLayout actions = Ui.row(this);
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, -2, 1);
        a1.rightMargin = Ui.dp(this, 8);
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, -2, 1);
        a2.rightMargin = Ui.dp(this, 8);
        actions.addView(Ui.secondaryToken(this, "选择文件夹", this::chooseTree, "选择文件夹"), a1);
        actions.addView(Ui.secondaryToken(this, "选择音频", this::chooseAudio, "选择音频"), a2);
        actions.addView(Ui.secondaryToken(this, "新建文件夹", this::createDirectory, "新建文件夹"), Ui.weight());
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, -2);
        actionsLp.topMargin = Ui.dp(this, 8);
        header.addView(actions, actionsLp);

        // 面包屑路径条
        breadcrumbScroll = new HorizontalScrollView(this);
        breadcrumbScroll.setHorizontalScrollBarEnabled(false);
        breadcrumbRow = Ui.row(this);
        breadcrumbRow.setGravity(Gravity.CENTER_VERTICAL);
        breadcrumbScroll.addView(breadcrumbRow);
        LinearLayout.LayoutParams bcLp = new LinearLayout.LayoutParams(-1, -2);
        bcLp.topMargin = Ui.dp(this, 8);
        bcLp.bottomMargin = Ui.dp(this, 4);
        header.addView(breadcrumbScroll, bcLp);

        LinearLayout tools = Ui.row(this);
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, -2, 1);
        t1.rightMargin = Ui.dp(this, 8);
        up = Ui.secondaryToken(this, "上一级", this::navigateUp, "上一级");
        tools.addView(up, t1);
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, -2, 1);
        t2.rightMargin = Ui.dp(this, 8);
        tools.addView(Ui.secondaryToken(this, "刷新", this::refreshCurrentView, "刷新"), t2);
        pasteBtn = Ui.secondaryToken(this, "粘贴", this::promptPaste, "粘贴剪贴板文件");
        pasteBtn.setVisibility(View.GONE);
        tools.addView(pasteBtn, Ui.weight());
        header.addView(tools);

        // 多选批量操作条
        batchBar = Ui.column(this);
        batchBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams batchLp = new LinearLayout.LayoutParams(-1, -2);
        batchLp.topMargin = Ui.dp(this, 8);
        android.graphics.drawable.GradientDrawable batchBg = Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 12, this);
        batchBg.setStroke(Ui.dp(this, 1), Ui.color(this, UiTokens.Role.DIVIDER));
        batchBar.setBackground(batchBg);
        Ui.pad(batchBar, 8);

        LinearLayout batchTop = Ui.row(this);
        batchTop.setGravity(Gravity.CENTER_VERTICAL);
        batchCount = Ui.text(this, "已选 0 项", 13, Ui.INK);
        batchTop.addView(batchCount, Ui.weight());
        batchTop.addView(Ui.linkButton(this, "全选", this::selectAllVisible, "全选当前列表"));
        Ui.hgap(batchTop, 6);
        batchTop.addView(Ui.linkButton(this, "反选", this::invertSelection, "反选当前列表"));
        Ui.hgap(batchTop, 6);
        batchTop.addView(Ui.linkButton(this, "取消", this::exitSelectionMode, "退出多选"));
        batchBar.addView(batchTop);

        LinearLayout batchActions = Ui.row(this);
        LinearLayout.LayoutParams bActLp = new LinearLayout.LayoutParams(-1, -2);
        bActLp.topMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams bBtnLp = new LinearLayout.LayoutParams(0, -2, 1);
        bBtnLp.rightMargin = Ui.dp(this, 6);
        batchActions.addView(Ui.secondaryToken(this, "复制", () -> stageClipboard(false), "复制选中文件"), bBtnLp);
        batchActions.addView(Ui.secondaryToken(this, "剪切", () -> stageClipboard(true), "剪切选中文件"), bBtnLp);
        batchActions.addView(Ui.secondaryToken(this, "重命名", this::openBatchRenameDialog, "批量重命名"), bBtnLp);
        batchActions.addView(Ui.secondaryToken(this, "删除", this::confirmBatchDelete, "批量删除"), Ui.weight());
        batchBar.addView(batchActions, bActLp);
        header.addView(batchBar, batchLp);

        status = Ui.text(this, "选择文件夹开始浏览；长按文件管理，支持多选、剪贴板、正则批量重命名与压缩包浏览。", 12, Ui.GREEN);
        status.setMaxLines(3);
        status.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 6));
        header.addView(status);

        // IMP-SET 对账口径边界：本页只浏览/管理已授权目录，不在此写入书架；
        // 真正的导入结果按成功/已存在/失败/未处理对账，取消不计失败，重试仅失败项。
        fileSearch = new EditText(this);
        fileSearch.setSingleLine(true);
        fileSearch.setHint("搜索当前目录文件名");
        fileSearch.setTextSize(14);
        fileSearch.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        fileSearch.setHintTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        android.graphics.drawable.GradientDrawable searchBg = Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 20, this);
        searchBg.setStroke(Ui.dp(this, 1), Ui.color(this, UiTokens.Role.DIVIDER));
        fileSearch.setBackground(searchBg);
        fileSearch.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout searchRow = Ui.row(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.addView(fileSearch, Ui.weight());
        Ui.hgap(searchRow, 8);
        sortBtn = Ui.secondaryToken(this, "排序：名称", () -> {
            sortMode = (sortMode + 1) % 3;
            sortBtn.setText(sortMode == 0 ? "排序：名称" : sortMode == 1 ? "排序：大小" : "排序：类型");
            if (!busy && directoryLoaded) filterFiles();
        }, "切换文件排序方式");
        searchRow.addView(sortBtn);
        header.addView(searchRow);
        fileSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!busy && directoryLoaded) filterFiles();
            }
            public void afterTextChanged(Editable s) {}
        });
        header.setFocusableInTouchMode(true);
        header.requestFocus();

        ListView list = new ListView(this);
        adapter = new FileAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((p, v, position, id) -> {
            if (busy || position < 0 || position >= files.size()) return;
            Entry entry = files.get(position);
            if (selectionMode && activeArchive == null) {
                toggleSelect(entry);
            } else {
                open(entry);
            }
        });
        list.setOnItemLongClickListener((p, v, position, id) -> {
            if (busy || position < 0 || position >= files.size()) return true;
            Entry entry = files.get(position);
            if (activeArchive != null) {
                openArchiveEntryDialog(entry);
            } else if (selectionMode) {
                toggleSelect(entry);
            } else {
                fileMenu(entry);
            }
            return true;
        });

        LinearLayout audio = Ui.groupCard(this);
        Ui.pad(audio, 14);
        LinearLayout.LayoutParams audioLp = new LinearLayout.LayoutParams(-1, -2);
        audioLp.setMargins(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 12));
        root.addView(audio, audioLp);
        audioTitle = Ui.text(this, "尚未播放音频", 14, Ui.INK);
        audioTitle.setSingleLine();
        audioTitle.setEllipsize(TextUtils.TruncateAt.END);
        audio.addView(audioTitle);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setEnabled(false);
        audio.addView(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { seeking = true; }
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {}
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (player != null && prepared) {
                    try {
                        player.seekTo((long) (player.duration() * bar.getProgress() / 1000L));
                    } catch (IllegalStateException error) {
                        audioError();
                    }
                }
            }
        });
        LinearLayout controls = Ui.row(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(0, -2, 1);
        c1.rightMargin = Ui.dp(this, 8);
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(0, -2, 1.2f);
        c2.rightMargin = Ui.dp(this, 8);
        play = Ui.secondaryToken(this, "播放", this::togglePlayback, "播放");
        play.setEnabled(false);
        controls.addView(play, c1);
        controls.addView(Ui.secondaryToken(this, "停止并释放", this::stopAudio, "停止并释放"), c2);
        audioTime = Ui.text(this, "00:00 / 00:00", 12, Ui.MUTED);
        audioTime.setGravity(Gravity.END);
        controls.addView(audioTime, Ui.weight());
        audio.addView(controls);
        LinearLayout jumps = Ui.row(this);
        LinearLayout.LayoutParams j1 = new LinearLayout.LayoutParams(0, -2, 1);
        j1.rightMargin = Ui.dp(this, 8);
        jumps.addView(Ui.secondaryToken(this, "后退 10 秒", () -> seekRelative(-10000), "后退 10 秒"), j1);
        jumps.addView(Ui.secondaryToken(this, "前进 10 秒", () -> seekRelative(10000), "前进 10 秒"), Ui.weight());
        LinearLayout.LayoutParams jumpsLp = new LinearLayout.LayoutParams(-1, -2);
        jumpsLp.topMargin = Ui.dp(this, 8);
        audio.addView(jumps, jumpsLp);
        jumps.setVisibility(View.GONE);
        audioJumps = jumps;
        TextView hint = Ui.text(this, "仅本页前台播放；离开应用会暂停，退出此页停止。", 12, Ui.MUTED);
        hint.setPadding(0, Ui.dp(this, 6), 0, 0);
        audio.addView(hint);
        updatePath();
    }

    private void chooseTree() {
        if (busy) return;
        closeArchiveSession();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_TREE);
        } catch (ActivityNotFoundException error) {
            showError("系统没有文件夹选择器", error);
        }
    }

    private void chooseAudio() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_AUDIO);
        } catch (ActivityNotFoundException error) {
            showError("系统没有文件选择器", error);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (request == REQUEST_TREE && (data.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } else if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        } catch (SecurityException | IllegalArgumentException temporary) {
            Toast.makeText(this, "该授权可能仅对本次使用有效", Toast.LENGTH_LONG).show();
        }
        if (request == REQUEST_TREE) {
            closeArchiveSession();
            exitSelectionMode();
            tree = uri;
            directoryId = DocumentsContract.getTreeDocumentId(uri);
            directoryName = "已授权目录";
            parentIds.clear();
            parentNames.clear();
            boolean persistent = false;
            for (android.content.UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
                if (uri.equals(permission.getUri()) && permission.isReadPermission()) persistent = true;
            }
            if (persistent) {
                getSharedPreferences("local_files", 0).edit().putString("tree", uri.toString()).apply();
            }
            refresh();
        } else if (request == REQUEST_AUDIO) {
            startAudio(uri, "所选音频");
        }
    }

    private void updatePath() {
        boolean inArchive = activeArchive != null;
        up.setEnabled(!busy && (inArchive || !parentIds.isEmpty()));
        up.setText(inArchive && archiveVirtualPath.isEmpty() ? "退出压缩包" : "上一级");
        selectBtn.setEnabled(!busy && !inArchive && directoryLoaded);
        selectBtn.setText(selectionMode ? "完成多选" : "多选");
        if (!inArchive && !clipboard.isEmpty() && tree != null && directoryId != null) {
            pasteBtn.setVisibility(View.VISIBLE);
            pasteBtn.setEnabled(!busy);
            pasteBtn.setText((clipboardCut ? "移动粘贴(" : "粘贴(") + clipboard.size() + ")");
        } else {
            pasteBtn.setVisibility(View.GONE);
        }
        rebuildBreadcrumbs();
        updateBatchBar();
    }

    private void rebuildBreadcrumbs() {
        breadcrumbRow.removeAllViews();
        if (activeArchive != null) {
            List<Breadcrumb> crumbs = StorageProvider.buildBreadcrumbs("📦 " + activeArchiveName, archiveVirtualPath);
            for (int i = 0; i < crumbs.size(); i++) {
                final Breadcrumb crumb = crumbs.get(i);
                if (i > 0) {
                    TextView sep = Ui.text(this, " / ", 12, Ui.MUTED);
                    breadcrumbRow.addView(sep);
                }
                Button chip = Ui.linkButton(this, crumb.label, () -> {
                    if (busy || activeArchive == null) return;
                    archiveVirtualPath = crumb.path;
                    loadArchiveDirectory();
                }, "跳转到 " + crumb.label);
                breadcrumbRow.addView(chip);
            }
            breadcrumbScroll.post(() -> breadcrumbScroll.fullScroll(View.FOCUS_RIGHT));
            return;
        }
        if (directoryId == null) {
            breadcrumbRow.addView(Ui.text(this, "仅访问你授权的目录", 13, Ui.MUTED));
            return;
        }
        int levels = parentNames.size();
        for (int i = 0; i < levels; i++) {
            final int targetDepth = i;
            if (i > 0) {
                breadcrumbRow.addView(Ui.text(this, " / ", 12, Ui.MUTED));
            }
            String label = parentNames.get(i);
            breadcrumbRow.addView(Ui.linkButton(this, label, () -> jumpToSafDepth(targetDepth), "跳转到 " + label));
        }
        if (levels > 0) {
            breadcrumbRow.addView(Ui.text(this, " / ", 12, Ui.MUTED));
        }
        TextView current = Ui.text(this, directoryName, 13, Ui.INK);
        current.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        breadcrumbRow.addView(current);
        breadcrumbScroll.post(() -> breadcrumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    private void jumpToSafDepth(int targetDepth) {
        if (busy || targetDepth < 0 || targetDepth >= parentIds.size()) return;
        exitSelectionMode();
        directoryId = parentIds.get(targetDepth);
        directoryName = parentNames.get(targetDepth);
        while (parentIds.size() > targetDepth) {
            parentIds.remove(parentIds.size() - 1);
            parentNames.remove(parentNames.size() - 1);
        }
        refresh();
    }

    private void refreshCurrentView() {
        if (activeArchive != null) {
            loadArchiveDirectory();
        } else {
            refresh();
        }
    }

    private void refresh() {
        if (tree == null || directoryId == null || busy) return;
        if (query != null) query.cancel();
        query = new CancellationSignal();
        final CancellationSignal signal = query;
        final int generation = ++requestGeneration;
        final Uri selectedTree = tree;
        final Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(selectedTree, directoryId);
        directoryLoaded = false;
        busy = true;
        status.setText("正在读取目录…");
        updatePath();
        worker.execute(() -> {
            try {
                ArrayList<Entry> found = new ArrayList<>();
                try (Cursor cursor = getContentResolver().query(
                        children,
                        new String[]{
                                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                DocumentsContract.Document.COLUMN_MIME_TYPE,
                                DocumentsContract.Document.COLUMN_SIZE,
                                DocumentsContract.Document.COLUMN_FLAGS
                        },
                        null, null, null, signal)) {
                    if (cursor == null) throw new IOException("文件提供器没有返回目录");
                    while (cursor.moveToNext()) {
                        signal.throwIfCanceled();
                        if (found.size() >= 20000) throw new IOException("目录超过20000项，请选择更小的目录");
                        String id = cursor.getString(0);
                        String name = cursor.getString(1);
                        String mime = cursor.getString(2);
                        if (id != null) {
                            found.add(new Entry(
                                    DocumentsContract.buildDocumentUriUsingTree(selectedTree, id),
                                    name == null ? "未命名" : name,
                                    mime,
                                    cursor.isNull(3) ? -1 : cursor.getLong(3),
                                    cursor.isNull(4) ? 0 : cursor.getInt(4)));
                        }
                    }
                }
                Collections.sort(found, (a, b) -> a.directory() != b.directory()
                        ? (a.directory() ? -1 : 1)
                        : a.name.compareToIgnoreCase(b.name));
                main.post(() -> {
                    if (closed || generation != requestGeneration) return;
                    directoryEntries.clear();
                    directoryEntries.addAll(found);
                    pruneSelectionToCurrentDir();
                    directoryLoaded = true;
                    busy = false;
                    filterFiles();
                    updatePath();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (closed || generation != requestGeneration) return;
                    busy = false;
                    files.clear();
                    adapter.notifyDataSetChanged();
                    status.setText("无法读取：" + message(error) + "。可重新选择目录授权。");
                    updatePath();
                });
            }
        });
    }

    private void filterFiles() {
        String keyword = fileSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        files.clear();
        for (Entry entry : directoryEntries) {
            if (entry.name.toLowerCase(Locale.ROOT).contains(keyword)) files.add(entry);
        }
        Collections.sort(files, (a, b) -> {
            if (a.directory() != b.directory()) return a.directory() ? -1 : 1;
            if (sortMode == 1) {
                int cmp = Long.compare(b.size, a.size);
                if (cmp != 0) return cmp;
            } else if (sortMode == 2) {
                String ma = a.mime == null ? "" : a.mime;
                String mb = b.mime == null ? "" : b.mime;
                int cmp = ma.compareToIgnoreCase(mb);
                if (cmp != 0) return cmp;
            }
            return a.name.compareToIgnoreCase(b.name);
        });
        adapter.notifyDataSetChanged();
        if (activeArchive != null) {
            String guard = activeArchive.skippedUnsafeEntries() > 0
                    ? " · 已拦截 " + activeArchive.skippedUnsafeEntries() + " 个非法路径"
                    : "";
            status.setText("压缩包内 " + files.size() + " 项 · 点击文件可解压到当前目录" + guard);
        } else {
            status.setText(keyword.isEmpty()
                    ? files.size() + " 项 · 点击打开，长按管理或点右上角多选"
                    : files.isEmpty() ? "当前目录没有匹配文件" : "找到 " + files.size() + " 项（当前目录）");
        }
    }

    private void navigateUp() {
        if (busy) return;
        if (activeArchive != null) {
            if (archiveVirtualPath.isEmpty()) {
                closeArchiveSession();
                refresh();
            } else {
                int slash = archiveVirtualPath.lastIndexOf('/');
                archiveVirtualPath = slash > 0 ? archiveVirtualPath.substring(0, slash) : "";
                loadArchiveDirectory();
            }
            return;
        }
        if (parentIds.isEmpty()) return;
        exitSelectionMode();
        directoryId = parentIds.remove(parentIds.size() - 1);
        directoryName = parentNames.remove(parentNames.size() - 1);
        refresh();
    }

    private void open(Entry entry) {
        if (entry.inArchive()) {
            if (entry.directory()) {
                archiveVirtualPath = entry.archivePath;
                loadArchiveDirectory();
            } else {
                openArchiveEntryDialog(entry);
            }
            return;
        }
        if (entry.directory()) {
            exitSelectionMode();
            parentIds.add(directoryId);
            parentNames.add(directoryName);
            directoryId = DocumentsContract.getDocumentId(entry.uri);
            directoryName = entry.name;
            refresh();
        } else if (editableText(entry)) {
            editText(entry);
        } else if (entry.video()) {
            startActivity(VideoPlayerActivity.createIntent(this, entry.uri, entry.name, "本地文件", 0L));
        } else if (entry.audio()) {
            startAudio(entry.uri, entry.name);
        } else if (entry.comicArchive()) {
            dialog = new AlertDialog.Builder(this)
                    .setTitle(entry.name)
                    .setItems(new String[]{"在漫画阅读器打开", "浏览压缩包内容", "用其他应用打开"}, (d, which) -> {
                        if (which == 0) {
                            startActivity(new Intent(this, ComicActivity.class).setData(entry.uri));
                        } else if (which == 1) {
                            openZipArchive(entry);
                        } else {
                            systemOpen(entry);
                        }
                    }).show();
        } else if (entry.zipArchive()) {
            openZipArchive(entry);
        } else {
            systemOpen(entry);
        }
    }

    // ==================== 压缩包透明浏览（ArchiveVirtualProvider） ====================

    private void openZipArchive(Entry entry) {
        if (busy || entry.uri == null) return;
        closeArchiveSession();
        exitSelectionMode();
        busy = true;
        final int generation = ++requestGeneration;
        status.setText("正在解析压缩包：" + entry.name + "…");
        updatePath();
        worker.execute(() -> {
            File staged = null;
            try {
                // 使用 EvictableCachePolicy 白名单前缀 olbook-archive-*.part
                staged = File.createTempFile("olbook-archive-", ".part", getCacheDir());
                try (InputStream in = getContentResolver().openInputStream(entry.uri);
                     OutputStream out = new FileOutputStream(staged)) {
                    if (in == null) throw new IOException("无法读取压缩包内容");
                    byte[] buf = new byte[IO_BUFFER_SIZE];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (closed || generation != requestGeneration) {
                            throw new IOException("已取消");
                        }
                        if (n > 0) out.write(buf, 0, n);
                    }
                }
                ArchiveVirtualProvider provider = new ArchiveVirtualProvider(staged);
                List<StorageEntry> rootEntries = provider.list("");
                final File finalStaged = staged;
                main.post(() -> {
                    if (closed || generation != requestGeneration) {
                        closeQuietly(provider);
                        deleteQuietly(finalStaged);
                        return;
                    }
                    activeArchive = provider;
                    activeArchiveTempFile = finalStaged;
                    activeArchiveName = entry.name;
                    archiveVirtualPath = "";
                    directoryEntries.clear();
                    for (StorageEntry se : rootEntries) {
                        directoryEntries.add(new Entry(se));
                    }
                    directoryLoaded = true;
                    busy = false;
                    filterFiles();
                    updatePath();
                });
            } catch (Exception error) {
                deleteQuietly(staged);
                main.post(() -> {
                    if (closed || generation != requestGeneration) return;
                    busy = false;
                    showError("无法打开压缩包", error);
                    updatePath();
                });
            }
        });
    }

    private void loadArchiveDirectory() {
        if (activeArchive == null || busy) return;
        final ArchiveVirtualProvider provider = activeArchive;
        final String targetPath = archiveVirtualPath;
        final int generation = ++requestGeneration;
        busy = true;
        status.setText("正在读取压缩包目录…");
        updatePath();
        worker.execute(() -> {
            try {
                List<StorageEntry> items = provider.list(targetPath);
                main.post(() -> {
                    if (closed || generation != requestGeneration || activeArchive != provider) return;
                    directoryEntries.clear();
                    for (StorageEntry se : items) {
                        directoryEntries.add(new Entry(se));
                    }
                    directoryLoaded = true;
                    busy = false;
                    filterFiles();
                    updatePath();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (closed || generation != requestGeneration) return;
                    busy = false;
                    showError("读取压缩包目录失败", error);
                    updatePath();
                });
            }
        });
    }

    private void openArchiveEntryDialog(Entry entry) {
        if (entry.directory() || activeArchive == null) return;
        String sizeLabel = entry.size < 0 ? "未知大小" : formatSize(entry.size);
        dialog = new AlertDialog.Builder(this)
                .setTitle(entry.name)
                .setMessage("压缩包路径：" + entry.archivePath + "\n大小：" + sizeLabel)
                .setNegativeButton("关闭", null)
                .setPositiveButton("解压到当前目录", (d, w) -> extractArchiveEntry(entry))
                .show();
    }

    private void extractArchiveEntry(Entry entry) {
        if (activeArchive == null || tree == null || directoryId == null || busy) return;
        final ArchiveVirtualProvider provider = activeArchive;
        final Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, directoryId);
        final Uri selectedTree = tree;
        final String currentDirId = directoryId;
        busy = true;
        status.setText("正在解压：" + entry.name + "…");
        updatePath();
        worker.execute(() -> {
            try {
                Set<String> existingNames = queryDirectoryNames(selectedTree, currentDirId);
                String targetName = StorageProvider.resolveConflictName(
                        entry.name, existingNames, ConflictPolicy.AUTO_RENAME);
                String mime = TextUtils.isEmpty(entry.mime) ? "application/octet-stream" : entry.mime;
                Uri created = DocumentsContract.createDocument(getContentResolver(), parentUri, mime, targetName);
                if (created == null) throw new IOException("无法在目标目录创建文件");
                long written;
                try (OutputStream out = getContentResolver().openOutputStream(created)) {
                    if (out == null) throw new IOException("无法写入目标文件");
                    written = provider.extractEntryTo(entry.archivePath, out, ArchiveVirtualProvider.DEFAULT_MAX_EXTRACT_BYTES);
                } catch (Exception writeErr) {
                    try { DocumentsContract.deleteDocument(getContentResolver(), created); } catch (Exception ignored) {}
                    throw writeErr;
                }
                final String finalName = targetName;
                final long finalWritten = written;
                main.post(() -> {
                    if (closed) return;
                    busy = false;
                    Toast.makeText(this, "已解压：" + finalName + "（" + formatSize(finalWritten) + "）", Toast.LENGTH_LONG).show();
                    updatePath();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (closed) return;
                    busy = false;
                    showError("解压失败", error);
                    updatePath();
                });
            }
        });
    }

    private void closeArchiveSession() {
        closeQuietly(activeArchive);
        activeArchive = null;
        deleteQuietly(activeArchiveTempFile);
        activeArchiveTempFile = null;
        activeArchiveName = null;
        archiveVirtualPath = "";
    }

    // ==================== 多选与剪贴板（复制 / 剪切 / 粘贴） ====================

    private void toggleSelectionMode() {
        if (busy || activeArchive != null) return;
        if (selectionMode) {
            exitSelectionMode();
        } else {
            selectionMode = true;
            selectedKeys.clear();
            updatePath();
            adapter.notifyDataSetChanged();
        }
    }

    private void exitSelectionMode() {
        selectionMode = false;
        selectedKeys.clear();
        updatePath();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void toggleSelect(Entry entry) {
        String key = entry.key();
        if (selectedKeys.contains(key)) {
            selectedKeys.remove(key);
        } else {
            selectedKeys.add(key);
        }
        updateBatchBar();
        adapter.notifyDataSetChanged();
    }

    private void selectAllVisible() {
        for (Entry e : files) selectedKeys.add(e.key());
        updateBatchBar();
        adapter.notifyDataSetChanged();
    }

    private void invertSelection() {
        for (Entry e : files) {
            String k = e.key();
            if (selectedKeys.contains(k)) selectedKeys.remove(k);
            else selectedKeys.add(k);
        }
        updateBatchBar();
        adapter.notifyDataSetChanged();
    }

    private void pruneSelectionToCurrentDir() {
        Set<String> valid = new HashSet<>();
        for (Entry e : directoryEntries) valid.add(e.key());
        selectedKeys.retainAll(valid);
    }

    private List<Entry> selectedEntries() {
        List<Entry> result = new ArrayList<>();
        for (Entry e : directoryEntries) {
            if (selectedKeys.contains(e.key())) result.add(e);
        }
        return result;
    }

    private void updateBatchBar() {
        if (batchBar == null) return;
        if (selectionMode && activeArchive == null) {
            batchBar.setVisibility(View.VISIBLE);
            batchCount.setText("已选 " + selectedKeys.size() + " 项");
        } else {
            batchBar.setVisibility(View.GONE);
        }
    }

    private void stageClipboard(boolean cut) {
        List<Entry> chosen = selectedEntries();
        if (chosen.isEmpty()) {
            Toast.makeText(this, "请先选择文件", Toast.LENGTH_SHORT).show();
            return;
        }
        clipboard.clear();
        int skippedDirs = 0;
        for (Entry e : chosen) {
            if (e.directory()) {
                skippedDirs++;
                continue;
            }
            boolean canDelete = (e.flags & DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0;
            clipboard.add(new ClipboardItem(e.uri, e.name, e.mime, canDelete));
        }
        if (clipboard.isEmpty()) {
            Toast.makeText(this, "当前仅支持复制/剪切文件（已跳过文件夹）", Toast.LENGTH_LONG).show();
            return;
        }
        clipboardCut = cut;
        exitSelectionMode();
        String msg = (cut ? "已剪切 " : "已复制 ") + clipboard.size() + " 个文件"
                + (skippedDirs > 0 ? "（已跳过 " + skippedDirs + " 个文件夹）" : "")
                + "，进入目标目录后点「粘贴」";
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        updatePath();
    }

    private void promptPaste() {
        if (busy || clipboard.isEmpty() || tree == null || directoryId == null || activeArchive != null) return;
        String title = (clipboardCut ? "移动粘贴 " : "复制粘贴 ") + clipboard.size() + " 个文件到「" + directoryName + "」";
        dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(new String[]{
                        "遇同名自动重命名（推荐）",
                        "遇同名跳过",
                        "遇同名覆盖原文件",
                        "清空剪贴板"
                }, (d, which) -> {
                    if (which == 0) executePaste(ConflictPolicy.AUTO_RENAME);
                    else if (which == 1) executePaste(ConflictPolicy.SKIP);
                    else if (which == 2) executePaste(ConflictPolicy.OVERWRITE);
                    else {
                        clipboard.clear();
                        updatePath();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void executePaste(ConflictPolicy policy) {
        if (busy || clipboard.isEmpty() || tree == null || directoryId == null) return;
        final List<ClipboardItem> items = new ArrayList<>(clipboard);
        final boolean move = clipboardCut;
        final Uri selectedTree = tree;
        final String targetDirId = directoryId;
        final Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(selectedTree, targetDirId);
        busy = true;
        status.setText((move ? "正在移动 " : "正在复制 ") + items.size() + " 个文件…");
        updatePath();
        worker.execute(() -> {
            int ok = 0, skipped = 0, failed = 0;
            String lastErr = null;
            Set<ClipboardItem> moved = new HashSet<>();
            try {
                Map<String, Uri> existingByLower = queryDirectoryUriMap(selectedTree, targetDirId);
                Set<String> existingNames = new HashSet<>(existingByLower.keySet());
                Set<Uri> protectedDocs = new HashSet<>();
                for (ClipboardItem source : items) protectedDocs.add(documentKey(source.uri));
                for (ClipboardItem item : items) {
                    try {
                        checkTransferActive();
                        if (move && !item.deletable) throw new IOException("源文件不可删除，请改用复制");
                        String targetName = StorageProvider.resolveConflictName(item.name, existingNames, policy);
                        if (targetName == null) {
                            skipped++;
                            continue;
                        }
                        String lower = targetName.toLowerCase(Locale.ROOT);
                        Uri existingUri = existingByLower.get(lower);
                        if (existingNames.contains(lower) && (existingUri == null || policy != ConflictPolicy.OVERWRITE
                                || protectedDocs.contains(documentKey(existingUri)))) {
                            skipped++;
                            continue;
                        }
                        Uri destUri = transferVerified(item, parentUri, targetName, existingUri, protectedDocs);
                        existingNames.add(lower);
                        existingByLower.put(lower, destUri);
                        if (move) {
                            checkTransferActive();
                            try {
                                if (!DocumentsContract.deleteDocument(getContentResolver(), item.uri))
                                    throw new IOException("删除被拒绝");
                            } catch (Exception error) {
                                throw new IOException("已复制，但未能删除源文件：" + item.name, error);
                            }
                            moved.add(item);
                        }
                        ok++;
                    } catch (Exception oneErr) {
                        failed++;
                        lastErr = message(oneErr);
                    }
                }
            } catch (Exception fatal) {
                failed = items.size();
                lastErr = message(fatal);
            }
            final int fOk = ok, fSkip = skipped, fFail = failed;
            final String fErr = lastErr;
            main.post(() -> {
                if (closed) return;
                busy = false;
                if (move) clipboard.removeAll(moved);
                String summary = (move ? "移动完成：" : "复制完成：")
                        + "成功 " + fOk + "，跳过 " + fSkip + (fFail > 0 ? "，失败 " + fFail : "");
                if (fErr != null && fFail > 0) summary += "（" + fErr + "）";
                Toast.makeText(this, summary, Toast.LENGTH_LONG).show();
                refresh();
            });
        });
    }

    private static Uri documentKey(Uri uri) {
        return DocumentsContract.buildDocumentUri(uri.getAuthority(), DocumentsContract.getDocumentId(uri));
    }

    private static void checkTransferActive() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("文件传输已中止");
    }

    private byte[] digestStream(InputStream in, OutputStream out, long expected) throws IOException {
        if (in == null) throw new IOException("无法读取文件");
        java.security.MessageDigest digest;
        try {
            digest = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IOException("无法校验文件", unavailable);
        }
        byte[] buf = new byte[IO_BUFFER_SIZE];
        long count = 0;
        for (int n; (n = in.read(buf)) != -1;) {
            checkTransferActive();
            digest.update(buf, 0, n);
            if (out != null) out.write(buf, 0, n);
            count += n;
        }
        if (expected >= 0 && count != expected) throw new IOException("源文件长度发生变化");
        return digest.digest();
    }

    private Uri transferVerified(ClipboardItem item, Uri parent, String name, Uri existing,
                                 Set<Uri> protectedDocs) throws IOException {
        android.content.ContentResolver resolver = getContentResolver();
        String mime = TextUtils.isEmpty(item.mime) ? "application/octet-stream" : item.mime;
        String backupName = "OpenLeaf-" + java.util.UUID.randomUUID() + ".bak";
        Uri backup = null, created = null;
        String originalName = name;
        try {
            long expected = -1;
            try (Cursor c = resolver.query(item.uri, new String[]{DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
                if (c == null || !c.moveToFirst()) throw new IOException("无法读取源文件信息");
                int size = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
                if (size >= 0 && !c.isNull(size)) expected = c.getLong(size);
            }
            byte[] hash;
            try (InputStream in = resolver.openInputStream(item.uri)) {
                if (in == null) throw new IOException("无法读取源文件");
                // SAF has no atomic replace. Never truncate an existing document in place.
                if (existing != null) {
                    try (Cursor c = resolver.query(existing, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
                        if (c == null || !c.moveToFirst()) throw new IOException("无法检查覆盖目标");
                        originalName = c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME));
                        String type = c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE));
                        if (!name.equalsIgnoreCase(originalName) || type == null || DocumentsContract.Document.MIME_TYPE_DIR.equals(type))
                            throw new IOException("无法安全覆盖该目标");
                    }
                    backup = DocumentsContract.renameDocument(resolver, existing, backupName);
                    if (backup == null) throw new IOException("目标不支持安全覆盖");
                }
                Uri candidate = DocumentsContract.createDocument(resolver, parent, mime, name);
                if (candidate == null || (backup != null && documentKey(backup).equals(documentKey(candidate)))
                        || !protectedDocs.add(documentKey(candidate))) throw new IOException("无法安全创建：" + name);
                created = candidate;
                try (OutputStream out = resolver.openOutputStream(created, "wt")) {
                    if (out == null) throw new IOException("无法写入目标文件");
                    hash = digestStream(in, out, expected);
                    out.flush();
                }
            }
            try (InputStream verify = resolver.openInputStream(created)) {
                if (!java.security.MessageDigest.isEqual(hash, digestStream(verify, null, -1)))
                    throw new IOException("目标文件校验失败");
            }
            checkTransferActive();
        } catch (Exception error) {
            boolean cleaned = true;
            try {
                if (created != null) cleaned = DocumentsContract.deleteDocument(resolver, created);
            } catch (Exception cleanup) {
                cleaned = false;
                error.addSuppressed(cleanup);
            }
            if (backup != null) {
                try {
                    if (!cleaned || DocumentsContract.renameDocument(resolver, backup, originalName) == null)
                        throw new IOException("无法还原原名");
                } catch (Exception restore) {
                    error.addSuppressed(restore);
                    throw new IOException("覆盖未完成，原件备份：" + backupName, error);
                }
            }
            if (!cleaned) throw new IOException("写入失败，目标可能残留：" + name, error);
            throw new IOException(message(error), error);
        }
        if (backup != null) {
            try {
                if (!DocumentsContract.deleteDocument(resolver, backup)) throw new IOException("删除被拒绝");
            } catch (Exception error) {
                throw new IOException("目标已写入，旧文件备份未删除：" + backupName, error);
            }
        }
        return created;
    }

    // ==================== 批量删除与 re2j 正则批量重命名 ====================

    private void confirmBatchDelete() {
        List<Entry> chosen = selectedEntries();
        List<Entry> deletableFiles = new ArrayList<>();
        int skippedDirs = 0;
        for (Entry e : chosen) {
            if (e.directory()) {
                skippedDirs++;
            } else if ((e.flags & DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0) {
                deletableFiles.add(e);
            }
        }
        if (deletableFiles.isEmpty()) {
            Toast.makeText(this, "没有可删除的选中文件（不支持递归删除目录）", Toast.LENGTH_LONG).show();
            return;
        }
        String extra = skippedDirs > 0 ? "\n（将跳过 " + skippedDirs + " 个文件夹，不递归删除）" : "";
        dialog = new AlertDialog.Builder(this)
                .setTitle("批量删除 " + deletableFiles.size() + " 个手机原文件？")
                .setMessage("此操作不可撤销，不会删除已有书架副本。" + extra)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认删除", (d, w) -> {
                    stopAudio();
                    exitSelectionMode();
                    mutate("正在批量删除…", () -> {
                        int fail = 0;
                        for (Entry e : deletableFiles) {
                            if (!DocumentsContract.deleteDocument(getContentResolver(), e.uri)) fail++;
                        }
                        if (fail > 0) throw new IOException("有 " + fail + " 个文件未能删除");
                    });
                }).show();
    }

    private void openBatchRenameDialog() {
        List<Entry> chosen = selectedEntries();
        if (chosen.isEmpty()) {
            Toast.makeText(this, "请先选择要重命名的文件", Toast.LENGTH_SHORT).show();
            return;
        }
        List<BatchRenamePolicy.SourceItem> sourceItems = new ArrayList<>();
        Map<String, Entry> entryById = new HashMap<>();
        for (Entry e : chosen) {
            if ((e.flags & DocumentsContract.Document.FLAG_SUPPORTS_RENAME) == 0) continue;
            sourceItems.add(new BatchRenamePolicy.SourceItem(e.key(), e.name, e.directory()));
            entryById.put(e.key(), e);
        }
        if (sourceItems.isEmpty()) {
            Toast.makeText(this, "所选项目均不允许重命名", Toast.LENGTH_LONG).show();
            return;
        }
        Set<String> allDirNames = new HashSet<>();
        for (Entry e : directoryEntries) allDirNames.add(e.name);

        LinearLayout form = Ui.column(this);
        Ui.pad(form, 16);
        EditText findInput = new EditText(this);
        findInput.setSingleLine(true);
        findInput.setHint("查找内容或正则（留空则直接套用模板）");
        form.addView(findInput);

        EditText replaceInput = new EditText(this);
        replaceInput.setSingleLine(true);
        replaceInput.setHint("替换为（支持 {name} {n} {0n} {00n} {ext}）");
        form.addView(replaceInput);

        CheckBox regexBox = new CheckBox(this);
        regexBox.setText("使用正则（re2j 线性时间）");
        regexBox.setChecked(true);
        form.addView(regexBox);

        CheckBox ignoreCaseBox = new CheckBox(this);
        ignoreCaseBox.setText("忽略大小写");
        ignoreCaseBox.setChecked(true);
        form.addView(ignoreCaseBox);

        CheckBox keepExtBox = new CheckBox(this);
        keepExtBox.setText("保留文件扩展名");
        keepExtBox.setChecked(true);
        form.addView(keepExtBox);

        TextView previewView = Ui.text(this, "输入规则以预览重命名结果…", 12, Ui.MUTED);
        previewView.setPadding(0, Ui.dp(this, 8), 0, 0);
        form.addView(previewView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);

        final BatchRenamePolicy.Plan[] currentPlan = new BatchRenamePolicy.Plan[1];
        AlertDialog renameDialog = new AlertDialog.Builder(this)
                .setTitle("批量重命名（" + sourceItems.size() + " 项）")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用重命名", (d, w) -> {
                    BatchRenamePolicy.Plan plan = currentPlan[0];
                    if (plan == null || !plan.canApply()) return;
                    exitSelectionMode();
                    mutate("正在批量重命名…", () -> {
                        int fail = 0;
                        for (BatchRenamePolicy.RenameItem item : plan.items) {
                            if (item.status != BatchRenamePolicy.Status.READY) continue;
                            Entry target = entryById.get(item.id);
                            if (target == null || target.uri == null) continue;
                            if (DocumentsContract.renameDocument(getContentResolver(), target.uri, item.targetName) == null) {
                                fail++;
                            }
                        }
                        if (fail > 0) throw new IOException("有 " + fail + " 项重命名未完成");
                    });
                })
                .create();

        Runnable updatePreview = () -> {
            BatchRenamePolicy.Options opt = new BatchRenamePolicy.Options(
                    findInput.getText().toString(),
                    replaceInput.getText().toString(),
                    regexBox.isChecked(),
                    ignoreCaseBox.isChecked(),
                    keepExtBox.isChecked(),
                    1,
                    1);
            BatchRenamePolicy.Plan plan = BatchRenamePolicy.preview(sourceItems, allDirNames, opt);
            currentPlan[0] = plan;
            Button okBtn = renameDialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (okBtn != null) okBtn.setEnabled(plan.canApply());
            if (plan.patternError != null) {
                previewView.setText("规则错误：" + plan.patternError);
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("可应用 ").append(plan.readyCount)
                    .append(" · 无变化 ").append(plan.unchangedCount);
            if (plan.invalidCount > 0) sb.append(" · 非法 ").append(plan.invalidCount);
            if (plan.duplicateCount > 0) sb.append(" · 批内重名 ").append(plan.duplicateCount);
            if (plan.collisionCount > 0) sb.append(" · 与目录冲突 ").append(plan.collisionCount);
            int limit = Math.min(plan.items.size(), 8);
            for (int i = 0; i < limit; i++) {
                BatchRenamePolicy.RenameItem it = plan.items.get(i);
                sb.append('\n').append(it.currentName).append("  →  ").append(it.targetName);
                if (it.status != BatchRenamePolicy.Status.READY && it.status != BatchRenamePolicy.Status.UNCHANGED) {
                    sb.append(" [").append(it.reason).append(']');
                }
            }
            if (plan.items.size() > limit) {
                sb.append("\n… 共 ").append(plan.items.size()).append(" 项");
            }
            previewView.setText(sb.toString());
        };

        TextWatcher watcher = new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { updatePreview.run(); }
            public void afterTextChanged(Editable s) {}
        };
        findInput.addTextChangedListener(watcher);
        replaceInput.addTextChangedListener(watcher);
        regexBox.setOnCheckedChangeListener((b, c) -> updatePreview.run());
        ignoreCaseBox.setOnCheckedChangeListener((b, c) -> updatePreview.run());
        keepExtBox.setOnCheckedChangeListener((b, c) -> updatePreview.run());

        dialog = renameDialog;
        renameDialog.show();
        updatePreview.run();
    }

    // ==================== 单文件操作与查询辅助 ====================

    private Set<String> queryDirectoryNames(Uri selectedTree, String dirId) throws IOException {
        return queryDirectoryUriMap(selectedTree, dirId).keySet();
    }

    private Map<String, Uri> queryDirectoryUriMap(Uri selectedTree, String dirId) throws IOException {
        Map<String, Uri> map = new HashMap<>();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(selectedTree, dirId);
        try (Cursor cursor = getContentResolver().query(
                children,
                new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                },
                null, null, null)) {
            if (cursor == null) throw new IOException("无法读取目标目录");
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                if (id != null && name != null) {
                    String key = name.toLowerCase(Locale.ROOT);
                    map.put(key, map.containsKey(key) ? null : DocumentsContract.buildDocumentUriUsingTree(selectedTree, id));
                }
            }
        }
        return map;
    }

    private void systemOpen(Entry entry) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(entry.uri, entry.mime == null ? "application/octet-stream" : entry.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException missing) {
            showError("没有可打开此文件的应用", missing);
        }
    }

    private boolean editableText(Entry entry) {
        String name = entry.name.toLowerCase(Locale.ROOT);
        return !entry.directory() && (name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".markdown"));
    }

    private void editText(Entry entry) {
        startActivity(new Intent(this, LocalTextEditorActivity.class).setData(entry.uri).putExtra("title", entry.name));
    }

    private void fileMenu(Entry entry) {
        if (editableText(entry)) {
            dialog = new AlertDialog.Builder(this).setTitle(entry.name)
                    .setItems(new String[]{"在青简中编辑", "用其他应用打开", "重命名", "删除原文件", "进入多选"}, (d, index) -> {
                        if (index == 0) editText(entry);
                        else if (index == 1) systemOpen(entry);
                        else if (index == 2) rename(entry);
                        else if (index == 3) confirmDelete(entry);
                        else enterSelectionWith(entry);
                    }).show();
            return;
        }
        String[] choices = entry.directory()
                ? new String[]{"打开文件夹", "重命名", "进入多选"}
                : new String[]{"打开", "重命名", "删除原文件", "进入多选"};
        dialog = new AlertDialog.Builder(this).setTitle(entry.name).setItems(choices, (d, index) -> {
            if (entry.directory()) {
                if (index == 0) open(entry);
                else if (index == 1) rename(entry);
                else enterSelectionWith(entry);
            } else {
                if (index == 0) open(entry);
                else if (index == 1) rename(entry);
                else if (index == 2) confirmDelete(entry);
                else enterSelectionWith(entry);
            }
        }).show();
    }

    private void enterSelectionWith(Entry entry) {
        if (activeArchive != null) return;
        selectionMode = true;
        selectedKeys.clear();
        selectedKeys.add(entry.key());
        updatePath();
        adapter.notifyDataSetChanged();
    }

    private static String validName(String value) {
        return StorageProvider.isValidFileName(value) ? value.trim() : null;
    }

    private interface Mutation {
        void apply() throws Exception;
    }

    private void mutate(String name, Mutation operation) {
        if (busy) return;
        busy = true;
        status.setText(name);
        updatePath();
        worker.execute(() -> {
            Exception failure = null;
            try {
                operation.apply();
            } catch (Exception error) {
                failure = error;
            }
            final Exception outcome = failure;
            main.post(() -> {
                if (closed) return;
                busy = false;
                if (outcome != null) showError("操作失败；请检查写入授权", outcome);
                refresh();
            });
        });
    }

    private void rename(Entry entry) {
        if ((entry.flags & DocumentsContract.Document.FLAG_SUPPORTS_RENAME) == 0) {
            Toast.makeText(this, "此文件提供器不允许重命名", Toast.LENGTH_LONG).show();
            return;
        }
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText(entry.name);
        dialog = new AlertDialog.Builder(this)
                .setTitle("重命名原文件")
                .setMessage("将改变手机原文件名称；已有书架副本不会自动改名。")
                .setView(name)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    String value = validName(name.getText().toString());
                    if (value == null) {
                        Toast.makeText(this, "名称无效", Toast.LENGTH_LONG).show();
                        return;
                    }
                    mutate("正在重命名…", () -> {
                        if (DocumentsContract.renameDocument(getContentResolver(), entry.uri, value) == null) {
                            throw new IOException("重命名未完成");
                        }
                    });
                }).show();
    }

    private void createDirectory() {
        if (activeArchive != null) {
            Toast.makeText(this, "压缩包浏览模式不支持新建文件夹", Toast.LENGTH_SHORT).show();
            return;
        }
        if (tree == null || directoryId == null || busy) {
            Toast.makeText(this, "请先选择目录", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("文件夹名称");
        final Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, directoryId);
        dialog = new AlertDialog.Builder(this)
                .setTitle("新建本地文件夹")
                .setView(name)
                .setNegativeButton("取消", null)
                .setPositiveButton("创建", (d, w) -> {
                    String value = validName(name.getText().toString());
                    if (value == null) {
                        Toast.makeText(this, "名称无效", Toast.LENGTH_LONG).show();
                        return;
                    }
                    mutate("正在创建…", () -> {
                        if (DocumentsContract.createDocument(
                                getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, value) == null) {
                            throw new IOException("创建未完成");
                        }
                    });
                }).show();
    }

    private void confirmDelete(Entry entry) {
        if (entry.directory()) return;
        if ((entry.flags & DocumentsContract.Document.FLAG_SUPPORTS_DELETE) == 0) {
            Toast.makeText(this, "此文件提供器不允许删除", Toast.LENGTH_LONG).show();
            return;
        }
        dialog = new AlertDialog.Builder(this)
                .setTitle("删除手机原文件？")
                .setMessage(entry.name + "\n" + DocumentsContract.getDocumentId(entry.uri)
                        + "\n\n此操作不可撤销，不会删除已有书架副本；不会递归删除目录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除原文件", (d, w) -> {
                    stopAudio();
                    mutate("正在删除…", () -> {
                        if (!DocumentsContract.deleteDocument(getContentResolver(), entry.uri)) {
                            throw new IOException("删除未完成");
                        }
                    });
                }).show();
    }

    // ==================== 前台音频预览 ====================

    private void seekRelative(long delta) {
        if (player == null || !prepared) return;
        try {
            long duration = player.duration();
            if (duration <= 0) return;
            player.seekTo(Math.max(0, Math.min(duration, player.position() + delta)));
            updateTime();
        } catch (IllegalStateException error) {
            audioError();
        }
    }

    private void startAudio(Uri uri, String title) {
        stopAudio();
        final int generation = ++audioGeneration;
        audioTitle.setText("准备播放：" + title);
        // ExoPlayer 须在主线程 Looper 上构建；generation + isDestroyed 双检沿用 0.13.0 纪律。
        main.post(() -> {
            if (closed || isDestroyed() || generation != audioGeneration) return;
            OpenLeafPlayer candidate = new OpenLeafPlayer(LocalFilesActivity.this);
            candidate.setListener(new OpenLeafPlayer.Listener() {
                public void onPrepared() {
                    if (closed || isDestroyed() || player != candidate) return;
                    prepared = true;
                    audioJumps.setVisibility(View.VISIBLE);
                    seek.setEnabled(true);
                    play.setEnabled(true);
                    audioTitle.setText(title);
                    if (foreground) {
                        candidate.play();
                        play.setText("暂停");
                        main.post(tick);
                    } else {
                        play.setText("播放");
                    }
                }
                public void onCompletion() {
                    if (player == candidate) {
                        play.setText("播放");
                        main.removeCallbacks(tick);
                        updateTime();
                    }
                }
                public void onError(String reason) {
                    if (player == candidate) audioError();
                }
                public void onTracksChanged() {}
            });
            player = candidate;
            prepared = false;
            candidate.setMediaItem(uri, null);
        });
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (closed || player == null || !prepared) return;
            updateTime();
            main.postDelayed(this, 750);
        }
    };

    private void updateTime() {
        if (player == null || !prepared) return;
        try {
            int duration = (int) player.duration();
            int position = (int) player.position();
            if (!seeking) seek.setProgress(duration > 0 ? (int) (position * 1000L / duration) : 0);
            audioTime.setText(time(position) + " / " + time(duration));
        } catch (IllegalStateException error) {
            audioError();
        }
    }

    private static String time(int ms) {
        int seconds = Math.max(0, ms / 1000);
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static String formatSize(long bytes) {
        if (bytes < 0) return "大小未知";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void togglePlayback() {
        if (player == null || !prepared) return;
        try {
            if (player.isPlaying()) {
                player.pause();
                play.setText("播放");
                main.removeCallbacks(tick);
            } else {
                player.play();
                play.setText("暂停");
                main.post(tick);
            }
        } catch (IllegalStateException error) {
            audioError();
        }
    }

    private void audioError() {
        stopAudio();
        audioTitle.setText("音频格式或文件不可播放，请重新选择。");
    }

    private void stopAudio() {
        audioGeneration++;
        main.removeCallbacks(tick);
        prepared = false;
        if (audioJumps != null) audioJumps.setVisibility(View.GONE);
        if (player != null) {
            player.release();
            player = null;
        }
        if (play != null) {
            play.setText("播放");
            play.setEnabled(false);
        }
        if (seek != null) {
            seek.setEnabled(false);
            seek.setProgress(0);
        }
        if (audioTime != null) audioTime.setText("00:00 / 00:00");
    }

    @Override
    protected void onStart() {
        super.onStart();
        foreground = true;
    }

    @Override
    protected void onStop() {
        foreground = false;
        if (player != null) {
            player.pause();
            if (play != null) play.setText("播放");
        }
        main.removeCallbacks(tick);
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        if (busy) {
            Toast.makeText(this, "操作中，请等待完成", Toast.LENGTH_SHORT).show();
            return;
        }
        if (selectionMode) {
            exitSelectionMode();
            return;
        }
        if (activeArchive != null || !parentIds.isEmpty()) {
            navigateUp();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        if (tree != null) state.putString("tree", tree.toString());
        state.putString("directoryId", directoryId);
        state.putString("directoryName", directoryName);
        state.putStringArrayList("parents", new ArrayList<>(parentIds));
        state.putStringArrayList("parentNames", new ArrayList<>(parentNames));
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onDestroy() {
        closed = true;
        requestGeneration++;
        if (query != null) query.cancel();
        closeArchiveSession();
        stopAudio();
        if (dialog != null) dialog.dismiss();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void showError(String title, Exception error) {
        if (!closed && !isFinishing()) {
            dialog = new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message(error))
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    private static String message(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (IOException ignored) {}
    }

    private static void deleteQuietly(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private final class FileAdapter extends BaseAdapter {
        public int getCount() { return files.size(); }
        public Entry getItem(int at) { return files.get(at); }
        public long getItemId(int at) { return at; }

        public View getView(int at, View recycled, ViewGroup parent) {
            TextView label = recycled instanceof TextView
                    ? (TextView) recycled
                    : Ui.text(LocalFilesActivity.this, "", 15, Ui.INK);
            Entry entry = getItem(at);
            label.setMaxLines(3);
            Ui.pad(label, 12);
            String prefix;
            if (selectionMode && !entry.inArchive()) {
                prefix = selectedKeys.contains(entry.key()) ? "[✓] " : "[ ] ";
            } else {
                prefix = "";
            }
            String icon = entry.directory() ? "▣ "
                    : entry.audio() ? "♪ "
                    : entry.video() ? "▶ "
                    : entry.zipArchive() ? "📦 "
                    : "▤ ";
            String meta = entry.directory() ? "文件夹" : formatSize(entry.size);
            String tail = entry.inArchive()
                    ? (entry.directory() ? "  ·  点击进入" : "  ·  点击解压")
                    : (selectionMode ? "  ·  点击勾选" : "  ·  长按管理");
            label.setText(prefix + icon + entry.name + "\n" + meta + tail);
            return label;
        }
    }
}
