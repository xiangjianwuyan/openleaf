package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import org.openleaf.reader.core.CueSheetParser;
import org.openleaf.reader.core.LocalMusicTrack;
import org.openleaf.reader.core.UiTokens;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地音乐库：支持 SAF 目录递归批量导入、原生音频元数据（曲名/歌手/专辑/专辑艺术家/年份/曲目号/时长）、
 * 无损整轨 FLAC/APE/WAV + .cue 虚拟分轨、多维浏览（歌曲/专辑/歌手/文件夹/歌单）与本地歌单管理。
 */
public class LocalMusicLibraryActivity extends Activity {
    private static final int REQ_IMPORT_FOLDER = 2401;
    static final String EXTRA_PICK_IMPORT_FOLDER_ON_START = "org.openleaf.reader.extra.PICK_MUSIC_FOLDER_ON_START";
    private static final int MAX_BATCH_TRACKS = 10000;
    private static final int MAX_CUE_BYTES = 512 * 1024;
    private static final int TAB_SONGS = 0;
    private static final int TAB_ALBUMS = 1;
    private static final int TAB_ARTISTS = 2;
    private static final int TAB_FOLDERS = 3;
    private static final int TAB_PLAYLISTS = 4;
    private static final String[] TAB_LABELS = {"歌曲", "专辑", "歌手", "文件夹", "歌单"};
    private static final String[] SORT_LABELS = {"排序：曲名", "排序：歌手", "排序：专辑", "排序：年份", "排序：时长", "排序：曲目号"};

    private static final Set<String> GENERIC_COVERS = new HashSet<>(
            java.util.Arrays.asList("cover", "folder", "front", "album", "albumart", "专辑封面"));

    private static String stripExt(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private LocalMusicStore store;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<LocalMusicTrack> allTracks = new ArrayList<>();
    private final Map<String, LocalMusicTrack> tracksByUri = new HashMap<>();
    private final List<LocalMusicTrack> visibleTracks = new ArrayList<>();
    private final List<GroupBucket> visibleGroups = new ArrayList<>();
    private final List<LocalMusicStore.Playlist> allPlaylists = new ArrayList<>();
    private final List<LocalMusicStore.Playlist> visiblePlaylists = new ArrayList<>();
    private final List<String> activePlaylistUris = new ArrayList<>();

    private TextView statusView;
    private EditText searchInput;
    private Button sortBtn;
    private Button importBtn;
    private Button backGroupBtn;
    private Button playlistActionBtn;
    private final Button[] tabButtons = new Button[5];
    private TrackAdapter adapter;
    private int activeTab = TAB_SONGS;
    private String activeGroupKey = null;
    private long activePlaylistId = -1L;
    private String activePlaylistName = null;
    private int sortMode = 0; // 0=曲名, 1=歌手, 2=专辑, 3=年份, 4=时长, 5=曲目号
    private volatile boolean scanning;

    private static final class GroupBucket {
        final String name;
        final List<LocalMusicTrack> tracks = new ArrayList<>();
        String secondaryArtist = "";
        int year = 0;
        final Set<String> albums = new HashSet<>();

        GroupBucket(String name) { this.name = name; }

        void add(LocalMusicTrack t) {
            tracks.add(t);
            if (secondaryArtist.isEmpty() && !t.albumArtist.isEmpty()) {
                secondaryArtist = t.albumArtist;
            }
            if (t.year > year) year = t.year;
            if (!t.album.isEmpty()) albums.add(t.album);
        }
    }

    private static final class DirNode {
        final String docId;
        final String folderLabel;

        DirNode(String docId, String folderLabel) {
            this.docId = docId;
            this.folderLabel = folderLabel == null ? "" : folderLabel;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new LocalMusicStore(this);
        buildUi();
        reloadLibrary();
        if (getIntent().getBooleanExtra(EXTRA_PICK_IMPORT_FOLDER_ON_START, false)) {
            getIntent().removeExtra(EXTRA_PICK_IMPORT_FOLDER_ON_START);
            main.post(this::pickImportFolder);
        }
    }

    @Override
    protected void onDestroy() {
        scanning = false;
        worker.shutdownNow();
        if (store != null) store.close();
        super.onDestroy();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout header = Ui.column(this);
        header.setBackgroundColor(Ui.color(this, UiTokens.Role.SURFACE));
        Ui.pad(header, 14);

        LinearLayout topBar = Ui.row(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(Ui.secondaryToken(this, "←", this::finish, "返回"));
        Ui.hgap(topBar, 10);
        TextView title = Ui.title(this, "本地音乐库", 19);
        topBar.addView(title, Ui.weight());
        importBtn = Ui.primaryToken(this, "批量导入目录", this::pickImportFolder, "选择文件夹批量导入音频与 CUE");
        topBar.addView(importBtn);
        header.addView(topBar);
        Ui.gap(header, 10);

        LinearLayout searchRow = Ui.row(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("搜索曲名 / 歌手 / 专辑 / 年份 / 目录");
        searchInput.setTextSize(14);
        searchInput.setTextColor(Ui.color(this, UiTokens.Role.PRIMARY));
        searchInput.setHintTextColor(Ui.color(this, UiTokens.Role.SECONDARY));
        android.graphics.drawable.GradientDrawable bg = Ui.shape(Ui.color(this, UiTokens.Role.SURFACE), 22, this);
        bg.setStroke(Ui.dp(this, 1), Ui.color(this, UiTokens.Role.DIVIDER));
        searchInput.setBackground(bg);
        searchInput.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9));
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { applyFilterAndSort(); }
            public void afterTextChanged(Editable s) {}
        });
        searchRow.addView(searchInput, Ui.weight());
        Ui.hgap(searchRow, 8);
        sortBtn = Ui.secondaryToken(this, SORT_LABELS[0], () -> {
            sortMode = (sortMode + 1) % SORT_LABELS.length;
            sortBtn.setText(SORT_LABELS[sortMode]);
            applyFilterAndSort();
        }, "切换排序方式");
        searchRow.addView(sortBtn);
        header.addView(searchRow);
        Ui.gap(header, 8);

        LinearLayout tabRow = Ui.row(this);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final int tabIndex = i;
            tabButtons[i] = Ui.secondaryToken(this, TAB_LABELS[i], () -> {
                activeTab = tabIndex;
                activeGroupKey = null;
                activePlaylistId = -1L;
                activePlaylistName = null;
                activePlaylistUris.clear();
                updateTabStyles();
                applyFilterAndSort();
            }, "切换音乐库视图-" + TAB_LABELS[i]);
            tabButtons[i].setSingleLine(true);
            tabButtons[i].setTextSize(12);
            tabButtons[i].setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
            if (i > 0) Ui.hgap(tabRow, 4);
            tabRow.addView(tabButtons[i], Ui.weight());
        }
        header.addView(tabRow);
        Ui.gap(header, 8);

        backGroupBtn = Ui.secondaryToken(this, "", () -> {
            activeGroupKey = null;
            activePlaylistId = -1L;
            activePlaylistName = null;
            activePlaylistUris.clear();
            applyFilterAndSort();
        }, "返回分组列表");
        backGroupBtn.setVisibility(View.GONE);
        header.addView(backGroupBtn, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actionRow = Ui.row(this);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        actionRow.addView(Ui.secondaryToken(this, "全部播放", () -> playTracks(visibleTracks, 0), "全部加入队列并播放"), Ui.weight());
        Ui.hgap(actionRow, 6);
        playlistActionBtn = Ui.secondaryToken(this, "新建歌单", this::showCreatePlaylistDialog, "新建本地歌单");
        actionRow.addView(playlistActionBtn, Ui.weight());
        Ui.hgap(actionRow, 6);
        actionRow.addView(Ui.secondaryToken(this, "播放器", () -> startActivity(new Intent(this, AudioPlayerActivity.class)), "打开音频播放器"));
        Ui.hgap(actionRow, 6);
        actionRow.addView(Ui.secondaryToken(this, "清空", this::confirmClear, "清空本地音乐库"));
        header.addView(actionRow);
        Ui.gap(header, 6);

        statusView = Ui.text(this, "支持多维曲库与无损整轨 .cue 自动分轨；点击右上角「批量导入目录」开始扫描。", 12, Ui.color(this, UiTokens.Role.SECONDARY));
        header.addView(statusView);
        root.addView(header);

        ListView list = new ListView(this);
        list.setDividerHeight(Ui.dp(this, 1));
        adapter = new TrackAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            if (isShowingPlaylists()) {
                if (pos >= 0 && pos < visiblePlaylists.size()) {
                    openPlaylist(visiblePlaylists.get(pos));
                }
            } else if (isShowingGroups()) {
                if (pos >= 0 && pos < visibleGroups.size()) {
                    activeGroupKey = visibleGroups.get(pos).name;
                    applyFilterAndSort();
                }
            } else if (pos >= 0 && pos < visibleTracks.size()) {
                playTracks(visibleTracks, pos);
            }
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            if (isShowingPlaylists()) {
                if (pos >= 0 && pos < visiblePlaylists.size()) {
                    showPlaylistMenu(visiblePlaylists.get(pos));
                    return true;
                }
            } else if (isShowingGroups()) {
                if (pos >= 0 && pos < visibleGroups.size()) {
                    showGroupMenu(visibleGroups.get(pos));
                    return true;
                }
            } else if (pos >= 0 && pos < visibleTracks.size()) {
                showTrackMenu(visibleTracks.get(pos));
                return true;
            }
            return false;
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        updateTabStyles();
        Ui.mount(this, root);
    }

    private boolean isShowingPlaylists() {
        return activeTab == TAB_PLAYLISTS && activePlaylistId <= 0;
    }

    private boolean isShowingGroups() {
        return (activeTab == TAB_ALBUMS || activeTab == TAB_ARTISTS || activeTab == TAB_FOLDERS)
                && activeGroupKey == null;
    }

    private String groupKeyOf(LocalMusicTrack t) {
        if (activeTab == TAB_ALBUMS) return t.album;
        if (activeTab == TAB_ARTISTS) return t.albumArtist;
        if (activeTab == TAB_FOLDERS) return t.folderName();
        return "";
    }

    private void updateTabStyles() {
        for (int i = 0; i < tabButtons.length; i++) {
            if (tabButtons[i] == null) continue;
            boolean sel = i == activeTab;
            tabButtons[i].setText((sel ? "●" : "") + TAB_LABELS[i]);
            tabButtons[i].setAlpha(sel ? 1.0f : 0.72f);
        }
    }

    private void pickImportFolder() {
        if (scanning) {
            Toast.makeText(this, "正在扫描导入中，请稍候…", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_IMPORT_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开系统目录选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT_FOLDER && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri treeUri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            importTreeBatch(treeUri);
        }
    }

    private static String rootFolderLabel(String treeDocId) {
        if (treeDocId == null || treeDocId.isEmpty()) return "根目录";
        int slash = treeDocId.lastIndexOf('/');
        int colon = treeDocId.lastIndexOf(':');
        int pos = Math.max(slash, colon);
        String tail = pos >= 0 && pos + 1 < treeDocId.length() ? treeDocId.substring(pos + 1).trim() : treeDocId.trim();
        return tail.isEmpty() ? "根目录" : tail;
    }

    private void importTreeBatch(Uri treeUri) {
        scanning = true;
        importBtn.setEnabled(false);
        statusView.setText("正在递归扫描音频与 .cue 分轨并读取元数据…");
        worker.execute(() -> {
            List<LocalMusicTrack> batch = new ArrayList<>();
            ArrayDeque<DirNode> dirs = new ArrayDeque<>();
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            dirs.add(new DirNode(rootId, rootFolderLabel(rootId)));
            int scannedFiles = 0;
            int cueTracksFound = 0;
            try {
                while (!dirs.isEmpty() && scanning && batch.size() < MAX_BATCH_TRACKS) {
                    DirNode dir = dirs.poll();
                    Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dir.docId);
                    try (Cursor c = getContentResolver().query(children, new String[]{
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE
                    }, null, null, null)) {
                        if (c == null) continue;
                        List<String[]> docs = new ArrayList<>();
                        while (c.moveToNext() && scanning) {
                            String id = c.getString(0);
                            String name = c.getString(1);
                            String mime = c.getString(2);
                            long size = c.isNull(3) ? 0L : c.getLong(3);
                            if (id == null) continue;
                            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                                String childLabel = (name == null || name.trim().isEmpty()) ? dir.folderLabel : name.trim();
                                dirs.add(new DirNode(id, childLabel));
                                continue;
                            }
                            scannedFiles++;
                            docs.add(new String[]{id, name == null ? "" : name, mime == null ? "" : mime, String.valueOf(size)});
                        }
                        // 1. 收集同目录封面图片、音频文件与 .cue 文件
                        Map<String, Uri> images = new HashMap<>();
                        Uri genericCover = null;
                        Map<String, String[]> audioByName = new LinkedHashMap<>();
                        List<String[]> cueDocs = new ArrayList<>();
                        for (String[] d : docs) {
                            if (d[2].startsWith("image/")) {
                                Uri imgUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, d[0]);
                                String base = stripExt(d[1]);
                                images.put(base, imgUri);
                                if (genericCover == null && GENERIC_COVERS.contains(base)) genericCover = imgUri;
                            } else if (CueSheetParser.isCueFile(d[1])) {
                                cueDocs.add(d);
                            } else if (LocalMusicTrack.isSupportedAudio(d[1], d[2])) {
                                audioByName.put(d[1], d);
                            }
                        }

                        // 2. 先解析 .cue 分轨：成功匹配的整轨音频生成虚拟分轨并标记已消费，避免整轨+分轨重复入库
                        Set<String> consumedAudioNames = new HashSet<>();
                        Map<String, LocalMusicStore.AudioProbe> probeCache = new HashMap<>();
                        for (String[] cueDoc : cueDocs) {
                            if (batch.size() >= MAX_BATCH_TRACKS || !scanning) break;
                            Uri cueUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cueDoc[0]);
                            byte[] rawCue = readBoundedUri(cueUri, MAX_CUE_BYTES);
                            if (rawCue == null || rawCue.length == 0) continue;
                            String cueText = CueSheetParser.decodeBytes(rawCue);
                            CueSheetParser.Sheet prelim = CueSheetParser.parse(cueText, 0L);
                            if (prelim.isEmpty()) continue;

                            // 找出本 CUE 引用的音频文件（常见单文件整轨，也兼容多文件 CUE）
                            Map<String, String> resolvedFiles = new HashMap<>();
                            for (CueSheetParser.Track tr : prelim.tracks) {
                                String ref = tr.fileName;
                                if (!resolvedFiles.containsKey(ref)) {
                                    String matched = CueSheetParser.resolveReferencedAudio(ref, audioByName.keySet());
                                    if (matched != null) resolvedFiles.put(ref, matched);
                                }
                            }
                            if (resolvedFiles.isEmpty()) continue;

                            // 对首个匹配整轨探测总时长与封面，补齐尾曲时长
                            long primaryTotalMs = 0L;
                            String firstMatched = resolvedFiles.values().iterator().next();
                            String[] firstAudioDoc = audioByName.get(firstMatched);
                            if (firstAudioDoc != null) {
                                Uri firstAudioUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, firstAudioDoc[0]);
                                Uri sibImg = images.get(stripExt(firstMatched));
                                if (sibImg == null) sibImg = genericCover;
                                LocalMusicStore.AudioProbe probe = probeCache.get(firstMatched);
                                if (probe == null) {
                                    probe = LocalMusicStore.probeDurationAndCover(this, firstAudioUri, sibImg);
                                    probeCache.put(firstMatched, probe);
                                }
                                primaryTotalMs = probe.durationMs;
                            }

                            CueSheetParser.Sheet sheet = CueSheetParser.parse(cueText, primaryTotalMs);
                            String fallbackAlbum = LocalMusicTrack.fallbackTitle(cueDoc[1]);
                            String albumName = sheet.album.isEmpty() ? fallbackAlbum : sheet.album;
                            String albumArtist = sheet.albumArtist;
                            long now = System.currentTimeMillis();

                            for (CueSheetParser.Track tr : sheet.tracks) {
                                if (batch.size() >= MAX_BATCH_TRACKS) break;
                                String matchedName = resolvedFiles.get(tr.fileName);
                                if (matchedName == null) continue;
                                String[] audioDoc = audioByName.get(matchedName);
                                if (audioDoc == null) continue;
                                Uri audioUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, audioDoc[0]);
                                Uri sibImg = images.get(stripExt(matchedName));
                                if (sibImg == null) sibImg = genericCover;
                                LocalMusicStore.AudioProbe probe = probeCache.get(matchedName);
                                if (probe == null) {
                                    probe = LocalMusicStore.probeDurationAndCover(this, audioUri, sibImg);
                                    probeCache.put(matchedName, probe);
                                }
                                long endMs = tr.endMs > tr.startMs ? tr.endMs
                                        : (probe.durationMs > tr.startMs ? probe.durationMs : -1L);
                                long durMs = endMs > tr.startMs ? (endMs - tr.startMs) : tr.durationMs;
                                String clipUri = CueSheetParser.buildClipUri(audioUri.toString(), tr.trackNumber, tr.startMs, endMs);
                                String performer = tr.performer.isEmpty() ? albumArtist : tr.performer;
                                long sizeBytes = 0L;
                                try { sizeBytes = Long.parseLong(audioDoc[3]); } catch (NumberFormatException ignored) {}
                                batch.add(new LocalMusicTrack(
                                        clipUri,
                                        tr.title,
                                        performer,
                                        albumName,
                                        durMs,
                                        matchedName,
                                        sizeBytes,
                                        now + tr.trackNumber,
                                        probe.coverName,
                                        albumArtist,
                                        sheet.year,
                                        tr.trackNumber,
                                        dir.folderLabel));
                                consumedAudioNames.add(matchedName);
                                cueTracksFound++;
                            }
                        }

                        // 3. 处理未被 CUE 消费的常规音频文件
                        for (Map.Entry<String, String[]> entry : audioByName.entrySet()) {
                            if (batch.size() >= MAX_BATCH_TRACKS || !scanning) break;
                            if (consumedAudioNames.contains(entry.getKey())) continue;
                            String[] d = entry.getValue();
                            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, d[0]);
                            Uri sibling = images.get(stripExt(d[1]));
                            if (sibling == null) sibling = genericCover;
                            long sizeBytes = 0L;
                            try { sizeBytes = Long.parseLong(d[3]); } catch (NumberFormatException ignored) {}
                            batch.add(LocalMusicStore.extractMetadata(this, docUri, d[1], sizeBytes, sibling, dir.folderLabel));
                            if (batch.size() % 15 == 0) {
                                final int found = batch.size(), seen = scannedFiles, cues = cueTracksFound;
                                main.post(() -> statusView.setText("正在导入并解析元数据：已发现 " + found
                                        + " 首" + (cues > 0 ? "（含 " + cues + " 首 CUE 分轨）" : "")
                                        + "，已扫 " + seen + " 个文件…"));
                            }
                        }
                    } catch (Exception ignored) {}
                }
                int written = store.upsertAll(batch);
                List<LocalMusicTrack> refreshed = store.listAll();
                List<LocalMusicStore.Playlist> playlists = store.listPlaylists();
                final int finalCueCount = cueTracksFound;
                main.post(() -> {
                    scanning = false;
                    importBtn.setEnabled(true);
                    replaceLibraryData(refreshed, playlists);
                    applyFilterAndSort();
                    String msg = "批量导入完成：新增/更新 " + written + " 首音频"
                            + (finalCueCount > 0 ? "（含 " + finalCueCount + " 首 CUE 分轨）" : "");
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                main.post(() -> {
                    scanning = false;
                    importBtn.setEnabled(true);
                    statusView.setText("导入失败：" + e.getMessage());
                });
            }
        });
    }

    private void reloadLibrary() {
        worker.execute(() -> {
            List<LocalMusicTrack> list = store.listAll();
            List<LocalMusicStore.Playlist> playlists = store.listPlaylists();
            List<String> plUris = activePlaylistId > 0
                    ? store.listPlaylistTrackUris(activePlaylistId)
                    : Collections.emptyList();
            main.post(() -> {
                replaceLibraryData(list, playlists);
                if (activePlaylistId > 0) {
                    activePlaylistUris.clear();
                    activePlaylistUris.addAll(plUris);
                }
                applyFilterAndSort();
            });
        });
    }

    private void replaceLibraryData(List<LocalMusicTrack> tracks, List<LocalMusicStore.Playlist> playlists) {
        allTracks.clear();
        allTracks.addAll(tracks);
        tracksByUri.clear();
        for (LocalMusicTrack t : tracks) tracksByUri.put(t.uri, t);
        allPlaylists.clear();
        allPlaylists.addAll(playlists);
    }

    private void openPlaylist(LocalMusicStore.Playlist playlist) {
        if (playlist == null) return;
        activePlaylistId = playlist.id;
        activePlaylistName = playlist.name;
        worker.execute(() -> {
            List<String> uris = store.listPlaylistTrackUris(playlist.id);
            main.post(() -> {
                if (activePlaylistId != playlist.id) return;
                activePlaylistUris.clear();
                activePlaylistUris.addAll(uris);
                applyFilterAndSort();
            });
        });
    }

    private void applyFilterAndSort() {
        String q = searchInput == null ? "" : searchInput.getText().toString();
        String qLower = q.trim().toLowerCase(Locale.ROOT);
        visibleTracks.clear();
        visibleGroups.clear();
        visiblePlaylists.clear();

        if (activeTab == TAB_PLAYLISTS) {
            if (activePlaylistId <= 0) {
                for (LocalMusicStore.Playlist p : allPlaylists) {
                    if (qLower.isEmpty() || p.name.toLowerCase(Locale.ROOT).contains(qLower)) {
                        visiblePlaylists.add(p);
                    }
                }
            } else {
                for (String uri : activePlaylistUris) {
                    LocalMusicTrack t = tracksByUri.get(uri);
                    if (t != null && t.matches(q)) {
                        visibleTracks.add(t);
                    }
                }
            }
        } else {
            for (LocalMusicTrack t : allTracks) {
                if (!t.matches(q)) continue;
                if (activeGroupKey != null && !activeGroupKey.equals(groupKeyOf(t))) continue;
                visibleTracks.add(t);
            }
            Collections.sort(visibleTracks, (a, b) -> {
                if (activeTab == TAB_ALBUMS && activeGroupKey != null && sortMode == 0) {
                    int tc = compareTrackNumber(a, b);
                    if (tc != 0) return tc;
                }
                if (sortMode == 1) {
                    int c = a.artist.compareToIgnoreCase(b.artist);
                    if (c != 0) return c;
                } else if (sortMode == 2) {
                    int c = a.album.compareToIgnoreCase(b.album);
                    if (c != 0) return c;
                    int tc = compareTrackNumber(a, b);
                    if (tc != 0) return tc;
                } else if (sortMode == 3) {
                    int c = Integer.compare(b.year, a.year);
                    if (c != 0) return c;
                    int ac = a.album.compareToIgnoreCase(b.album);
                    if (ac != 0) return ac;
                } else if (sortMode == 4) {
                    int c = Long.compare(b.durationMs, a.durationMs);
                    if (c != 0) return c;
                } else if (sortMode == 5) {
                    int tc = compareTrackNumber(a, b);
                    if (tc != 0) return tc;
                }
                return a.title.compareToIgnoreCase(b.title);
            });
            if (isShowingGroups()) {
                LinkedHashMap<String, GroupBucket> map = new LinkedHashMap<>();
                for (LocalMusicTrack t : visibleTracks) {
                    String k = groupKeyOf(t);
                    GroupBucket b = map.get(k);
                    if (b == null) {
                        b = new GroupBucket(k);
                        map.put(k, b);
                    }
                    b.add(t);
                }
                visibleGroups.addAll(map.values());
                Collections.sort(visibleGroups, (a, b) -> {
                    if (activeTab == TAB_ALBUMS && sortMode == 3) {
                        int yc = Integer.compare(b.year, a.year);
                        if (yc != 0) return yc;
                    }
                    int c = Integer.compare(b.tracks.size(), a.tracks.size());
                    return c != 0 ? c : a.name.compareToIgnoreCase(b.name);
                });
            }
        }

        if (backGroupBtn != null) {
            if (activeTab == TAB_PLAYLISTS && activePlaylistId > 0) {
                backGroupBtn.setText("← 返回歌单 · 当前：" + activePlaylistName + "（" + visibleTracks.size() + " 首）");
                backGroupBtn.setVisibility(View.VISIBLE);
            } else if (activeGroupKey != null) {
                backGroupBtn.setText("← 返回分组 · 当前：" + activeGroupKey + "（" + visibleTracks.size() + " 首）");
                backGroupBtn.setVisibility(View.VISIBLE);
            } else {
                backGroupBtn.setVisibility(View.GONE);
            }
        }
        adapter.notifyDataSetChanged();
        if (!scanning) {
            if (isShowingPlaylists()) {
                statusView.setText("共 " + visiblePlaylists.size() + " 个本地歌单 · 点击查看，长按管理；长按曲目可加入歌单");
            } else if (activeTab == TAB_PLAYLISTS && activePlaylistId > 0) {
                statusView.setText("歌单「" + activePlaylistName + "」共 " + visibleTracks.size() + " 首 · 点击播放，长按可移出歌单");
            } else if (allTracks.isEmpty()) {
                statusView.setText("曲库为空 · 点击右上角「批量导入目录」递归扫描音频与 .cue 分轨");
            } else if (isShowingGroups()) {
                String label = activeTab == TAB_ALBUMS ? "张专辑" : activeTab == TAB_ARTISTS ? "位歌手" : "个文件夹";
                statusView.setText("共 " + visibleGroups.size() + " " + label + "（" + visibleTracks.size() + " 首）· 点击进入，长按整组操作");
            } else {
                statusView.setText("共 " + allTracks.size() + " 首（当前显示 " + visibleTracks.size() + " 首）· 点击播放，长按查看菜单");
            }
        }
    }

    private static int compareTrackNumber(LocalMusicTrack a, LocalMusicTrack b) {
        int na = a.trackNumber > 0 ? a.trackNumber : Integer.MAX_VALUE;
        int nb = b.trackNumber > 0 ? b.trackNumber : Integer.MAX_VALUE;
        return Integer.compare(na, nb);
    }

    private void playTracks(List<LocalMusicTrack> list, int index) {
        if (list == null || list.isEmpty()) {
            Toast.makeText(this, "当前列表为空，请先导入音频目录或添加曲目", Toast.LENGTH_SHORT).show();
            return;
        }
        int limit = Math.min(list.size(), 2000);
        ArrayList<String> uris = new ArrayList<>(limit);
        ArrayList<String> titles = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            LocalMusicTrack t = list.get(i);
            uris.add(t.uri);
            titles.add(t.title);
        }
        Intent intent = new Intent(this, AudioPlayerActivity.class);
        intent.putStringArrayListExtra(AudioPlayerActivity.EXTRA_PLAY_URIS, uris);
        intent.putStringArrayListExtra(AudioPlayerActivity.EXTRA_PLAY_TITLES, titles);
        intent.putExtra(AudioPlayerActivity.EXTRA_PLAY_INDEX, Math.max(0, Math.min(index, uris.size() - 1)));
        startActivity(intent);
    }

    private void showGroupMenu(GroupBucket group) {
        String[] items = {"播放整组（" + group.tracks.size() + " 首）", "整组加入歌单"};
        new AlertDialog.Builder(this)
                .setTitle(group.name)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        playTracks(group.tracks, 0);
                    } else if (which == 1) {
                        List<String> uris = new ArrayList<>(group.tracks.size());
                        for (LocalMusicTrack t : group.tracks) uris.add(t.uri);
                        showAddToPlaylistDialog(uris, group.name);
                    }
                })
                .show();
    }

    private void showTrackMenu(LocalMusicTrack track) {
        StringBuilder meta = new StringBuilder();
        meta.append("曲名：").append(track.title)
                .append("\n歌手：").append(track.artist)
                .append("\n专辑艺术家：").append(track.albumArtist)
                .append("\n专辑：").append(track.album);
        if (track.year > 0) meta.append(" (").append(track.year).append(")");
        if (track.trackNumber > 0) meta.append("\n曲目号：#").append(track.trackNumber);
        meta.append("\n时长：").append(LocalMusicTrack.formatDuration(track.durationMs))
                .append("\n目录：").append(track.folderName())
                .append("\n文件：").append(track.fileName);
        if (track.isCueTrack()) meta.append("\n类型：CUE 无损虚拟分轨");

        List<String> actions = new ArrayList<>();
        actions.add("立即播放");
        actions.add("加入歌单");
        actions.add("编辑元数据");
        if (activeTab == TAB_PLAYLISTS && activePlaylistId > 0) {
            actions.add("从当前歌单移出");
        }
        actions.add("从曲库移除");

        new AlertDialog.Builder(this)
                .setTitle(track.title)
                .setItems(actions.toArray(new String[0]), (d, which) -> {
                    String act = actions.get(which);
                    if ("立即播放".equals(act)) {
                        playTracks(Collections.singletonList(track), 0);
                    } else if ("加入歌单".equals(act)) {
                        showAddToPlaylistDialog(Collections.singletonList(track.uri), track.title);
                    } else if ("编辑元数据".equals(act)) {
                        showEditMetadataDialog(track);
                    } else if ("从当前歌单移出".equals(act)) {
                        final long plId = activePlaylistId;
                        worker.execute(() -> {
                            store.removeTrackFromPlaylist(plId, track.uri);
                            reloadLibrary();
                        });
                    } else if ("从曲库移除".equals(act)) {
                        worker.execute(() -> {
                            store.remove(track.uri);
                            reloadLibrary();
                        });
                    }
                })
                .setNeutralButton("查看详情", (d, w) -> new AlertDialog.Builder(this)
                        .setTitle("音频元数据")
                        .setMessage(meta.toString())
                        .setPositiveButton("确定", null)
                        .show())
                .show();
    }

    // ==================== 本地歌单对话框 ====================

    private void showCreatePlaylistDialog() {
        showCreatePlaylistDialog(null);
    }

    private void showCreatePlaylistDialog(List<String> initialTrackUris) {
        EditText input = new EditText(this);
        input.setHint("输入歌单名称，例如：深夜无损");
        input.setSingleLine(true);
        int pad = Ui.dp(this, 16);
        LinearLayout box = Ui.column(this);
        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle("新建本地歌单")
                .setView(box)
                .setPositiveButton("创建", (d, w) -> {
                    String name = input.getText() == null ? "" : input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "歌单名称不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    worker.execute(() -> {
                        long id = store.createPlaylist(name);
                        if (id <= 0) {
                            main.post(() -> Toast.makeText(this, "创建失败：歌单名已存在", Toast.LENGTH_SHORT).show());
                            return;
                        }
                        int added = initialTrackUris == null ? 0 : store.addTracksToPlaylist(id, initialTrackUris);
                        main.post(() -> Toast.makeText(this,
                                added > 0 ? "已创建歌单「" + name + "」并加入 " + added + " 首" : "已创建歌单「" + name + "」",
                                Toast.LENGTH_SHORT).show());
                        reloadLibrary();
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showAddToPlaylistDialog(List<String> trackUris, String label) {
        if (trackUris == null || trackUris.isEmpty()) return;
        if (allPlaylists.isEmpty()) {
            showCreatePlaylistDialog(trackUris);
            return;
        }
        String[] names = new String[allPlaylists.size() + 1];
        names[0] = "＋ 新建歌单并加入";
        for (int i = 0; i < allPlaylists.size(); i++) {
            LocalMusicStore.Playlist p = allPlaylists.get(i);
            names[i + 1] = p.name + "（" + p.trackCount + " 首）";
        }
        new AlertDialog.Builder(this)
                .setTitle("加入歌单 · " + label)
                .setItems(names, (d, which) -> {
                    if (which == 0) {
                        showCreatePlaylistDialog(trackUris);
                    } else {
                        LocalMusicStore.Playlist target = allPlaylists.get(which - 1);
                        worker.execute(() -> {
                            int added = store.addTracksToPlaylist(target.id, trackUris);
                            main.post(() -> Toast.makeText(this,
                                    "已加入「" + target.name + "」（新增 " + added + " 首）",
                                    Toast.LENGTH_SHORT).show());
                            reloadLibrary();
                        });
                    }
                })
                .show();
    }

    private void showPlaylistMenu(LocalMusicStore.Playlist playlist) {
        String[] items = {"播放歌单", "重命名", "删除歌单"};
        new AlertDialog.Builder(this)
                .setTitle(playlist.name)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        worker.execute(() -> {
                            List<String> uris = store.listPlaylistTrackUris(playlist.id);
                            List<LocalMusicTrack> resolved = new ArrayList<>();
                            for (String u : uris) {
                                LocalMusicTrack t = tracksByUri.get(u);
                                if (t != null) resolved.add(t);
                            }
                            main.post(() -> playTracks(resolved, 0));
                        });
                    } else if (which == 1) {
                        EditText input = new EditText(this);
                        input.setText(playlist.name);
                        input.setSingleLine(true);
                        LinearLayout box = Ui.column(this);
                        int pad = Ui.dp(this, 16);
                        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
                        box.addView(input);
                        new AlertDialog.Builder(this)
                                .setTitle("重命名歌单")
                                .setView(box)
                                .setPositiveButton("保存", (dd, ww) -> {
                                    String next = input.getText() == null ? "" : input.getText().toString().trim();
                                    if (next.isEmpty()) return;
                                    worker.execute(() -> {
                                        boolean ok = store.renamePlaylist(playlist.id, next);
                                        main.post(() -> Toast.makeText(this, ok ? "已重命名" : "重命名失败（可能重名）", Toast.LENGTH_SHORT).show());
                                        reloadLibrary();
                                    });
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    } else if (which == 2) {
                        new AlertDialog.Builder(this)
                                .setTitle("删除歌单")
                                .setMessage("仅删除歌单「" + playlist.name + "」，不会删除曲库或原始音频文件。")
                                .setPositiveButton("删除", (dd, ww) -> worker.execute(() -> {
                                    store.deletePlaylist(playlist.id);
                                    reloadLibrary();
                                }))
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .show();
    }

    // ==================== 元数据编辑 ====================

    private void showEditMetadataDialog(LocalMusicTrack track) {
        LinearLayout form = Ui.column(this);
        int pad = Ui.dp(this, 16);
        form.setPadding(pad, Ui.dp(this, 10), pad, Ui.dp(this, 4));

        EditText etTitle = new EditText(this);
        etTitle.setHint("曲名");
        etTitle.setText(track.title);
        etTitle.setSingleLine(true);

        EditText etArtist = new EditText(this);
        etArtist.setHint("歌手");
        etArtist.setText(track.artist);
        etArtist.setSingleLine(true);

        EditText etAlbum = new EditText(this);
        etAlbum.setHint("专辑");
        etAlbum.setText(track.album);
        etAlbum.setSingleLine(true);

        EditText etLyrics = new EditText(this);
        etLyrics.setHint("内嵌歌词（支持 LRC 时间轴或纯文本）");
        etLyrics.setMinLines(3);
        etLyrics.setMaxLines(6);
        etLyrics.setGravity(Gravity.TOP | Gravity.START);

        form.addView(Ui.text(this, "曲名", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        form.addView(etTitle);
        form.addView(Ui.text(this, "歌手", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        form.addView(etArtist);
        form.addView(Ui.text(this, "专辑", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        form.addView(etAlbum);
        form.addView(Ui.text(this, track.isCueTrack()
                ? "CUE 虚拟分轨仅更新本地曲库索引（不改写整轨音频文件）"
                : "内嵌歌词（MP3/FLAC 可回写文件，其他格式更新曲库）", 12, Ui.color(this, UiTokens.Role.SECONDARY)));
        if (!track.isCueTrack()) {
            form.addView(etLyrics);
        }

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(form);

        if (!track.isCueTrack()) {
            worker.execute(() -> {
                byte[] raw = readAudioBytes(Uri.parse(track.uri));
                if (raw != null) {
                    org.openleaf.reader.core.AudioTagEditor.TagData td =
                            org.openleaf.reader.core.AudioTagEditor.readTags(raw, track.fileName);
                    if (td.hasLyrics()) {
                        main.post(() -> {
                            if (etLyrics.getText() == null || etLyrics.getText().length() == 0) {
                                etLyrics.setText(td.lyrics);
                            }
                        });
                    }
                }
            });
        }

        new AlertDialog.Builder(this)
                .setTitle("编辑音频元数据")
                .setView(sv)
                .setPositiveButton("保存", (d, w) -> {
                    String newTitle = etTitle.getText() == null ? "" : etTitle.getText().toString().trim();
                    String newArtist = etArtist.getText() == null ? "" : etArtist.getText().toString().trim();
                    String newAlbum = etAlbum.getText() == null ? "" : etAlbum.getText().toString().trim();
                    String newLyrics = etLyrics.getText() == null ? "" : etLyrics.getText().toString().trim();
                    saveTrackMetadata(track, newTitle, newArtist, newAlbum, newLyrics);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveTrackMetadata(LocalMusicTrack track, String title, String artist, String album, String lyrics) {
        worker.execute(() -> {
            String toastMsg = "已更新本地音乐库元数据";
            if (!track.isCueTrack()) {
                Uri uri = Uri.parse(track.uri);
                byte[] raw = readAudioBytes(uri);
                if (raw != null) {
                    org.openleaf.reader.core.AudioTagEditor.TagData td =
                            new org.openleaf.reader.core.AudioTagEditor.TagData(title, artist, album, lyrics);
                    org.openleaf.reader.core.AudioTagEditor.WriteResult res =
                            org.openleaf.reader.core.AudioTagEditor.writeTags(raw, track.fileName, td);
                    if (res.ok && res.bytes != null) {
                        if (writeAudioBytes(uri, res.bytes)) {
                            toastMsg = res.message + "，并同步更新曲库";
                        } else {
                            toastMsg = "文件为只读或无写入权限，已仅更新曲库索引";
                        }
                    } else {
                        toastMsg = res.message;
                    }
                }
            }
            LocalMusicTrack updated = track.withEditedMetadata(
                    title.isEmpty() ? track.title : title,
                    artist.isEmpty() ? track.artist : artist,
                    album.isEmpty() ? track.album : album);
            store.upsertAll(Collections.singletonList(updated));
            final String finalMsg = toastMsg;
            main.post(() -> Toast.makeText(this, finalMsg, Toast.LENGTH_LONG).show());
            reloadLibrary();
        });
    }

    private byte[] readBoundedUri(Uri uri, int maxBytes) {
        if (uri == null) return null;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            return in == null ? null : readAllBounded(in, maxBytes);
        } catch (Exception ignored) {
            return null;
        }
    }

    private byte[] readAudioBytes(Uri uri) {
        if (uri == null) return null;
        final int maxBytes = 64 * 1024 * 1024;
        try {
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                String p = uri.getPath();
                if (p == null) return null;
                java.io.File f = new java.io.File(p);
                if (!f.isFile() || f.length() <= 0 || f.length() > maxBytes) return null;
                try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                    return readAllBounded(in, maxBytes);
                }
            }
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                return in == null ? null : readAllBounded(in, maxBytes);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean writeAudioBytes(Uri uri, byte[] bytes) {
        if (uri == null || bytes == null) return false;
        try {
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                String p = uri.getPath();
                if (p == null) return false;
                try (java.io.OutputStream out = new java.io.FileOutputStream(p, false)) {
                    out.write(bytes);
                    out.flush();
                    return true;
                }
            }
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) return false;
                out.write(bytes);
                out.flush();
                return true;
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private static byte[] readAllBounded(java.io.InputStream in, int maxBytes) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > maxBytes) return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private void confirmClear() {
        if (allTracks.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("清空本地音乐库")
                .setMessage("仅清除音乐库索引记录，不会删除手机上的原始音频文件。")
                .setPositiveButton("清空", (d, w) -> worker.execute(() -> {
                    store.clear();
                    reloadLibrary();
                }))
                .setNegativeButton("取消", null)
                .show();
    }

    private final class TrackAdapter extends BaseAdapter {
        public int getCount() {
            if (isShowingPlaylists()) return visiblePlaylists.size();
            if (isShowingGroups()) return visibleGroups.size();
            return visibleTracks.size();
        }

        public Object getItem(int pos) {
            if (isShowingPlaylists()) return visiblePlaylists.get(pos);
            if (isShowingGroups()) return visibleGroups.get(pos);
            return visibleTracks.get(pos);
        }

        public long getItemId(int pos) { return pos; }

        public View getView(int pos, View convertView, ViewGroup parent) {
            LinearLayout row = (convertView instanceof LinearLayout) ? (LinearLayout) convertView : Ui.column(LocalMusicLibraryActivity.this);
            row.removeAllViews();
            row.setPadding(Ui.dp(LocalMusicLibraryActivity.this, 16), Ui.dp(LocalMusicLibraryActivity.this, 12),
                    Ui.dp(LocalMusicLibraryActivity.this, 16), Ui.dp(LocalMusicLibraryActivity.this, 12));
            if (isShowingPlaylists()) {
                LocalMusicStore.Playlist pl = visiblePlaylists.get(pos);
                TextView tvTitle = Ui.text(LocalMusicLibraryActivity.this, "☰ " + pl.name, 15, Ui.color(LocalMusicLibraryActivity.this, UiTokens.Role.PRIMARY));
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                TextView tvSub = Ui.text(LocalMusicLibraryActivity.this, pl.trackCount + " 首曲目 · 点击打开，长按管理", 12, Ui.color(LocalMusicLibraryActivity.this, UiTokens.Role.SECONDARY));
                row.addView(tvTitle);
                Ui.gap(row, 2);
                row.addView(tvSub);
                return row;
            }
            if (isShowingGroups()) {
                GroupBucket g = visibleGroups.get(pos);
                String prefix = activeTab == TAB_ALBUMS ? "◎ " : activeTab == TAB_ARTISTS ? "♪ " : "▸ ";
                TextView tvTitle = Ui.text(LocalMusicLibraryActivity.this, prefix + g.name, 15, Ui.color(LocalMusicLibraryActivity.this, UiTokens.Role.PRIMARY));
                tvTitle.setSingleLine(true);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                String subText;
                if (activeTab == TAB_ALBUMS) {
                    StringBuilder sb = new StringBuilder();
                    if (!g.secondaryArtist.isEmpty()) sb.append(g.secondaryArtist).append(" · ");
                    if (g.year > 0) sb.append(g.year).append(" · ");
                    sb.append(g.tracks.size()).append(" 首");
                    subText = sb.toString();
                } else if (activeTab == TAB_ARTISTS) {
                    subText = g.tracks.size() + " 首曲目 · " + g.albums.size() + " 张专辑";
                } else {
                    subText = g.tracks.size() + " 首曲目 · 点击进入文件夹";
                }
                TextView tvSub = Ui.text(LocalMusicLibraryActivity.this, subText, 12, Ui.color(LocalMusicLibraryActivity.this, UiTokens.Role.SECONDARY));
                tvSub.setSingleLine(true);
                tvSub.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tvTitle);
                Ui.gap(row, 2);
                row.addView(tvSub);
                return row;
            }
            LocalMusicTrack t = visibleTracks.get(pos);
            String titlePrefix = (activeTab == TAB_ALBUMS && activeGroupKey != null && t.trackNumber > 0)
                    ? String.format(Locale.US, "%02d. ", t.trackNumber)
                    : "";
            TextView tvTitle = Ui.text(LocalMusicLibraryActivity.this, titlePrefix + t.title, 15, Ui.color(LocalMusicLibraryActivity.this, UiTokens.Role.PRIMARY));
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            TextView tvSub = Ui.text(LocalMusicLibraryActivity.this, t.subtitle(), 12, Ui.color(LocalMusicLibraryActivity.this, UiTokens.Role.SECONDARY));
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tvTitle);
            Ui.gap(row, 2);
            row.addView(tvSub);
            return row;
        }
    }
}
