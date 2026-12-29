package org.openleaf.reader;

import android.app.*;
import android.os.*;
import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.widget.*;
import android.view.*;
import androidx.media3.common.util.UnstableApi;
import org.json.JSONObject;
import org.openleaf.reader.application.ServiceRegistry;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadPolicy;
import org.openleaf.reader.core.DownloadUseCase;
import org.openleaf.reader.core.MediaDownloads;
import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Search, chapter browsing and foreground playback for user-configured JSON adapters. */
// 仅页面内部使用 Media3，供书库和 RN 调用的 Intent 工厂不暴露实验接口。
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class MediaSourceActivity extends Activity {
    static final String ACTION_PLAY_LOCAL_VIDEO="org.openleaf.reader.action.PLAY_LOCAL_VIDEO";
    private static final String ACTION_BROWSE_SOURCES="org.openleaf.reader.action.BROWSE_MEDIA_SOURCES";
    private static final String ACTION_PICK_VIDEO="org.openleaf.reader.action.PICK_LOCAL_VIDEO";
    private static final String ACTION_SHOW_DOWNLOADS="org.openleaf.reader.action.SHOW_DOWNLOADED_VIDEOS";
    private static final String ACTION_BROWSE_VIDEO_FOLDERS="org.openleaf.reader.action.BROWSE_VIDEO_FOLDERS";
    private static final String VIDEO_FOLDER_PREFS="video_folders";
    private static final String VIDEO_TREE_URI="tree_uri";
    private static final int PICK_VIDEO_FOLDER=8305;
    private boolean openedFromFiles, localVideoOnly, onlineSourcesOnly, folderBrowser;
    private Uri videoTreeUri;
    private final ArrayList<String> videoFolderStack=new ArrayList<>();
    private final ArrayList<String> videoFolderNames=new ArrayList<>();
    private String sourceKind="";

    static Intent onlineSourcesIntent(android.content.Context context,String kind,String query){
        return SourceSearchIntent.withQuery(new Intent(context,MediaSourceActivity.class)
                .setAction(ACTION_BROWSE_SOURCES).putExtra(SourceSearchIntent.FILTER_KIND,kind),query);
    }
    static Intent onlineItemIntent(Context context,String kind,String sourceId,String itemId,String title){
        return onlineSourcesIntent(context,kind,"")
                .putExtra(SourceSearchIntent.OPEN_ITEM,true)
                .putExtra(SourceSearchIntent.SOURCE_ID,sourceId)
                .putExtra(SourceSearchIntent.ITEM_ID,itemId)
                .putExtra(Intent.EXTRA_TITLE,title);
    }
    static Intent localVideoIntent(android.content.Context context){
        return new Intent(context,MediaSourceActivity.class).setAction(ACTION_PICK_VIDEO);
    }
    static Intent downloadedVideosIntent(android.content.Context context){
        return new Intent(context,MediaSourceActivity.class).setAction(ACTION_SHOW_DOWNLOADS);
    }
    static Intent videoFoldersIntent(android.content.Context context){
        return new Intent(context,MediaSourceActivity.class).setAction(ACTION_BROWSE_VIDEO_FOLDERS);
    }
    private static final int IMPORT=8301,EXPORT=8302;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final MediaSourceClient client=new MediaSourceClient();
    private final ArrayList<MediaSourceClient.Source> sources=new ArrayList<>();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private LinearLayout root,body,browseControls;private TextView status,screenTitle;private EditText query;private Button sourcePicker,topBack;
    private CancellationSignal signal;private int generation;private String lastQuery="";
    private MediaSourceClient.Source selectedSource;
    private MediaSourceClient.Item selectedItem;
    private boolean itemUnavailable;
    // Keep the displayed page until the next request for this source succeeds.
    private final Map<String,SearchResult> searchResults=new HashMap<>();
    private SearchResult pendingSearch;
    static final class SearchResult {
        int page,requestedPage;
        List<MediaSourceClient.Item> items;
        String next="no";
        boolean cancelled,exhausted;
        String error;
        void begin(int target){
            requestedPage=target;
            error=null;
            cancelled=false;
            exhausted=false;
        }
        void accept(MediaSourceClient.SearchPage response){
            if(requestedPage==page+1 && "unknown".equals(next) && response.endsUnknownProbe(items)){
                exhausted=true;
                next="no";
                return;
            }
            page=requestedPage;
            items=response.items;
            next=response.next;
        }
        String summary(){
            if(cancelled)return "第 "+requestedPage+" 页已取消";
            if(error!=null)return "第 "+requestedPage+" 页加载失败";
            if(exhausted)return "没有新结果";
            if(items==null)return "搜索中…";
            return items.isEmpty()?"本页无结果":items.size()+" 项结果";
        }
    }
    private OpenLeafPlayer player;private boolean prepared,foreground;private SeekBar seek;private TextView time;private Button play;
    // 内嵌页交给全屏时先保留精确快照，再释放解码器。返回必须同时匹配会话与片源。
    private static final int FULL_VIDEO = 8306;
    private ScrollView scroll;
    private TextView videoStatus;
    private VideoControlsView videoControls;
    private LinearLayout videoQuickActions;
    VideoPlayback videoSession;
    private VideoPlaybackSnapshot waiting;
    // 只代表本次全屏读取预检。不能借用搜索任务的 signal，搜索取消会连同播放器一起清理。
    private CancellationSignal handoffCheck;
    // 云端提供器不一定响应取消。允许一次被卡住的旧请求与新请求并行，既不挤占目录和下载
    // 的串行队列，也不为每次重试无限创建线程或积压早已失效的全屏操作。
    private static final Executor HANDOFF_IO = new ThreadPoolExecutor(0, 2, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> new Thread(task, "OpenLeaf-video-check"));
    private static final long HANDOFF_TIMEOUT_MS = 8000;
    private final Runnable handoffTimeout = () -> {
        cancelHandoffCheck();
        videoStatus.setText("读取视频超时，仍可在这里播放，请稍后重试全屏。");
    };
    /**
     * 全屏返回时的兼容兜底快照。
     *
     * <p>Android 通常先回调 {@code onActivityResult} 再恢复父页，但不同 ROM
     * 可能先让父页获得焦点。父页先恢复时只暂停展示该快照，同时保留
     * 会话副本；迟到的结果仍可按 session 精确覆盖，不会把旧位置误当成新结果。</p>
     */
    private VideoPlaybackSnapshot fullscreenFallback;
    private String pickingSession;
    // 系统向前台页面投递旧小窗结果时也会短暂暂停它。仅在这对暂停/恢复之间记住被打断的新片。
    private String playingBeforeResult;
    private boolean resumed;
    private enum VideoOrigin { SOURCE, LOCAL, DOWNLOADED }
    private VideoOrigin videoOrigin;
    private static final String TX_VIDEO_READY="视频已就绪 · 共 %d 条音轨";
    private static final String TX_VIDEO_ENDED="播放结束 · 可在播放器内重播";
    private static final String TX_NO_COMPONENT="播放组件未就绪，请检查应用安装是否完整。";
    private static final String TX_PICK_VIDEO="本地视频";
    // 1B 视频落盘
    private static final String TX_DL_TO_LOCAL="下载到本地";
    private static final String TX_DL_SAVED="已下载";
    private static final String TX_DL_DOWNLOADING="正在下载 %s …";
    private static final String TX_DL_DONE="已保存到本地，可在「已下载」中打开。";
    private static final String TX_DL_FAIL="下载失败：%s。不自动重试，可到任务中心查看或在播放页重试。";
    private static final String TX_DL_EXISTS="这条视频已下载，可在「已下载」中打开。";
    private static final String TX_DL_MANAGE="已下载";
    private static final String TX_DL_EMPTY="还没有已下载的视频。播放支持下载的在线视频时才会显示「下载到本地」；仅在线播放的地址不会显示该按钮。";
    private static final String TX_DL_LIMIT="仅前台下载（离开页面或杀进程会中断）；单文件上限 512 MiB；失败不自动重试。";
    private VideoCtx videoCtx;private Button videoDownload;private TextView downloadStatus;
    private final Set<String> downloadingVideos=new HashSet<>();
    private static final class VideoCtx {
        final String sourceId,sourceName,itemId,title,streamUrl;
        VideoCtx(String sourceId,String sourceName,String itemId,String title,String streamUrl){
            this.sourceId=sourceId;this.sourceName=sourceName;this.itemId=itemId;this.title=title;this.streamUrl=streamUrl;
        }
    }
    private List<String> pages=Collections.emptyList();private int imagePage;private Bitmap bitmap;private String pageTitle="";
    private final Runnable ticker=new Runnable(){public void run(){if(player!=null&&prepared){try{long duration=player.duration(),position=player.position();seek.setProgress(duration==0?0:(int)(1000L*position/duration));time.setText(clock((int)position)+" / "+clock((int)duration));}catch(IllegalStateException ignored){}}handler.postDelayed(this,500);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        Intent intent=getIntent();
        String action=intent.getAction();
        openedFromFiles=ACTION_PLAY_LOCAL_VIDEO.equals(action);
        localVideoOnly=ACTION_PICK_VIDEO.equals(action)||ACTION_SHOW_DOWNLOADS.equals(action)||ACTION_BROWSE_VIDEO_FOLDERS.equals(action);
        folderBrowser=ACTION_BROWSE_VIDEO_FOLDERS.equals(action);
        onlineSourcesOnly=ACTION_BROWSE_SOURCES.equals(action);
        String kind=intent.getStringExtra(SourceSearchIntent.FILTER_KIND);
        if("comics".equalsIgnoreCase(kind)||"music".equalsIgnoreCase(kind)||"video".equalsIgnoreCase(kind))
            sourceKind=kind.toLowerCase(Locale.ROOT);
        root=Ui.column(this);Ui.mount(this,root);
        LinearLayout top=Ui.row(this);
        top.setPadding(Ui.dp(this,8),Ui.dp(this,8),Ui.dp(this,12),Ui.dp(this,6));
        topBack=Ui.linkButton(this,"←",this::onBackPressed,"返回");top.addView(topBack);
        screenTitle=Ui.title(this,browseTitle(),20);screenTitle.setPadding(Ui.dp(this,6),0,Ui.dp(this,8),0);top.addView(screenTitle,Ui.weight());
        if (android.os.Build.VERSION.SDK_INT >= 28) screenTitle.setAccessibilityHeading(true);
        root.addView(top);
        browseControls=Ui.column(this);browseControls.setPadding(Ui.dp(this,14),Ui.dp(this,4),Ui.dp(this,14),Ui.dp(this,4));root.addView(browseControls);

        // The historical combined entry remains supported; explicit Explore and local routes do not duplicate it.
        if (!onlineSourcesOnly && !localVideoOnly && !openedFromFiles) addLegacyLocalShortcuts();
        sourcePicker=Ui.linkButton(this,"接口来源",this::showSourceChooser,"管理接口来源");
        if (!localVideoOnly && !openedFromFiles) browseControls.addView(sourcePicker);
        LinearLayout search=Ui.row(this);query=new EditText(this);query.setSingleLine(true);query.setHint("搜索所选接口来源");
        query.setContentDescription("所选接口来源的搜索关键词");
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((v,actionId,event)->{
            if(actionId!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            submitSearch();return true;
        });
        query.setMinHeight(Ui.dp(this,48));
        query.setTextColor(Ui.color(this,org.openleaf.reader.core.UiTokens.Role.PRIMARY));
        query.setHintTextColor(Ui.color(this,org.openleaf.reader.core.UiTokens.Role.SECONDARY));
        query.setPadding(Ui.dp(this,16),Ui.dp(this,10),Ui.dp(this,16),Ui.dp(this,10));
        android.graphics.drawable.GradientDrawable qBg=new android.graphics.drawable.GradientDrawable();
        qBg.setColor(Ui.color(this,org.openleaf.reader.core.UiTokens.Role.SOFT));qBg.setCornerRadius(Ui.dp(this,22));
        query.setBackground(qBg);
        search.addView(query,Ui.weight());Ui.hgap(search,8);search.addView(Ui.primary(this,"搜索",this::submitSearch));
        if (!localVideoOnly && !openedFromFiles) browseControls.addView(search);
        status=Ui.text(this,"",12,Ui.MUTED);status.setPadding(Ui.dp(this,4),Ui.dp(this,10),Ui.dp(this,4),Ui.dp(this,2));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        browseControls.addView(status);
        scroll=new ScrollView(this);body=Ui.column(this);Ui.pad(body,12);scroll.addView(body);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->updateViewport());
        if (state != null && restoreVideo(state)) return;
        Uri local=intent.getData();
        if(openedFromFiles){
            if(local==null||!"content".equals(local.getScheme())){finish();return;}
            startVideo(local,intent.getStringExtra(Intent.EXTRA_TITLE),VideoOrigin.LOCAL,null);
            return;
        }
        if(localVideoOnly){
            if(folderBrowser){
                showVideoFolderHome();
                if(videoTreeUri==null)restoreVideoTree();
            }else{
                showLocalVideoHome();
                if(state==null){
                    if(ACTION_PICK_VIDEO.equals(action))pickLocalVideo();
                    else showDownloads();
                }
            }
            return;
        }
        String initialQuery=state==null?SourceSearchIntent.readQuery(intent):state.getString("source_query_draft", "");
        query.setText(initialQuery);
        boolean openItem=onlineSourcesOnly && (state==null
                ? intent.getBooleanExtra(SourceSearchIntent.OPEN_ITEM,false)
                : state.getBoolean(SourceSearchIntent.OPEN_ITEM));
        itemUnavailable=state!=null && state.getBoolean("item_unavailable");
        try{
            sources.addAll(MediaSourceClient.parsePack(getSharedPreferences("media_sources",0).getString("pack","{\"format\":\"openleaf-media-sources\",\"schemaVersion\":1,\"sources\":[]}")));
            if(openItem || itemUnavailable){
                if(openItem && ("music".equals(sourceKind)||"video".equals(sourceKind))){
                    String sourceId=intent.getStringExtra(SourceSearchIntent.SOURCE_ID);
                    for(MediaSourceClient.Source source:sources){
                        if(source.id.equals(sourceId) && source.kind.equals(sourceKind)){
                            selectedItem=new MediaSourceClient.Item(new JSONObject()
                                    .put("id",intent.getStringExtra(SourceSearchIntent.ITEM_ID))
                                    .put("title",intent.getStringExtra(Intent.EXTRA_TITLE)));
                            selectedSource=source;
                            showSourceResults();
                            return;
                        }
                    }
                }
                showUnavailableItem();
                return;
            }
            String restoredId=state==null?null:state.getString("selected_source_id");
            if(restoredId!=null){
                for(MediaSourceClient.Source source:sources){
                    if(restoredId.equals(source.id)&&matchesKind(source)){selectedSource=source;break;}
                }
            }
            if(selectedSource==null&&!sourceKind.isEmpty()){
                for(MediaSourceClient.Source source:sources){
                    if(sourceKind.equals(source.kind)){selectedSource=source;break;}
                }
            }
            refreshSources();
            if(state==null&&!initialQuery.isEmpty()&&selectedSource!=null)submitSearch();
        }catch(Exception e){
            if(openItem || itemUnavailable){showUnavailableItem();return;}
            refreshSources();status.setText("配置读取失败："+message(e));
        }
    }
    private void showUnavailableItem(){
        selectedSource=null;
        selectedItem=null;
        itemUnavailable=true;
        showSourceResults();
    }
    private String browseTitle(){return localVideoOnly ? "本地视频" : onlineSourcesOnly ? "在线接口来源" : "媒体管理器";}
    private void showVideoFolderHome(){
        screenTitle.setText("本地文件夹");topBack.setText("返回");topBack.setOnClickListener(v->finish());
        clearBody();status.setText("仅显示你在系统目录选择器中授权的内容。");
        LinearLayout card=Ui.groupCard(this);
        card.addView(Ui.groupRow(this,"▤","选择或更换目录","授权一个目录及其子目录",this::showVideoFolderBrowser,"选择视频目录"));
        card.addView(Ui.groupRow(this,"▷","选择视频文件","使用系统文件选择器打开单个视频",this::pickLocalVideo,"选择本地视频"));
        card.addView(Ui.groupRow(this,"↓","已下载视频","打开或管理已保存的视频",this::showDownloads,"打开已下载视频"));
        body.addView(card);
    }
    private void showVideoFolderBrowser(){
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try{startActivityForResult(picker,PICK_VIDEO_FOLDER);}
        catch(ActivityNotFoundException absent){status.setText("系统目录选择器不可用");}
    }
    private void restoreVideoTree(){
        String saved=getSharedPreferences(VIDEO_FOLDER_PREFS,MODE_PRIVATE).getString(VIDEO_TREE_URI,null);
        if(saved==null){showVideoFolderHome();return;}
        Uri candidate=Uri.parse(saved);
        boolean granted=false;
        for(android.content.UriPermission permission:getContentResolver().getPersistedUriPermissions()){
            if(permission.isReadPermission()&&candidate.equals(permission.getUri())){granted=true;break;}
        }
        if(!granted){
            getSharedPreferences(VIDEO_FOLDER_PREFS,MODE_PRIVATE).edit().remove(VIDEO_TREE_URI).apply();
            try{getContentResolver().releasePersistableUriPermission(candidate,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            showVideoFolderHome();status.setText("目录授权已失效，请重新选择文件夹。");return;
        }
        useVideoTree(candidate);
    }
    private void useVideoTree(Uri tree){
        videoTreeUri=tree;videoFolderStack.clear();videoFolderNames.clear();
        String rootId=DocumentsContract.getTreeDocumentId(tree);videoFolderStack.add(rootId);
        final String tokenName="已授权文件夹";
        videoFolderNames.add(tokenName);loadVideoFolder();
    }
    private void clearVideoTreeState(){
        generation++;if(signal!=null)signal.cancel();signal=null;
        Uri stale=videoTreeUri;videoTreeUri=null;videoFolderStack.clear();videoFolderNames.clear();
        getSharedPreferences(VIDEO_FOLDER_PREFS,MODE_PRIVATE).edit().remove(VIDEO_TREE_URI).apply();
        if(stale!=null)try{getContentResolver().releasePersistableUriPermission(stale,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
    }
    private void loadVideoFolder(){
        if(videoTreeUri==null||videoFolderStack.isEmpty()){showVideoFolderHome();return;}
        final String currentId=videoFolderStack.get(videoFolderStack.size()-1);
        task("正在读取授权目录…",(token,active)->{
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(videoTreeUri,currentId);
            ArrayList<VideoFolderEntry> entries=new ArrayList<>();
            int videoCount=0,total=0;
            String displayName=videoFolderNames.isEmpty()?"已授权文件夹":videoFolderNames.get(videoFolderNames.size()-1);
            if(videoFolderStack.size()==1){
                try(Cursor doc=getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(videoTreeUri,currentId),new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null,active)){
                    if(doc!=null&&doc.moveToFirst()){
                        String name=doc.getString(0);
                        if(name!=null&&!name.isBlank())displayName=name;
                    }
                }catch(SecurityException denied){throw denied;}
            }
            String[] projection={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE};
            try(Cursor cursor=getContentResolver().query(children,projection,null,null,null,active)){
                if(cursor==null)throw new IOException("目录提供方未返回内容");
                int idCol=cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                int nameCol=cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                int mimeCol=cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE);
                while(cursor.moveToNext()){
                    active.throwIfCanceled();
                    if(++total>2000)break;
                    String id=cursor.getString(idCol),name=cursor.getString(nameCol),mime=cursor.getString(mimeCol);
                    boolean directory=org.openleaf.reader.core.VideoFolderPolicy.isDirectory(mime);
                    boolean video=org.openleaf.reader.core.VideoFolderPolicy.isVideo(mime,name);
                    if(directory||video){entries.add(new VideoFolderEntry(id,name,directory));if(video)videoCount++;}
                }
            }
            final int count=videoCount,scanned=total,folderIndex=videoFolderNames.size()-1;
            final String resolvedName=displayName;
            entries.sort((a,b)->org.openleaf.reader.core.VideoFolderPolicy.compare(a.directory,a.name,b.directory,b.name));
            runOnUiThread(()->{
                if(!valid(token))return;
                if(folderIndex>=0)videoFolderNames.set(folderIndex,resolvedName);
                renderVideoFolder(currentId,entries,count,scanned>2000);
            });
        },error->{
            showVideoFolderHome();
            String message=error instanceof SecurityException||error instanceof FileNotFoundException
                    ?"目录授权已失效，请重新选择文件夹。":"无法读取此目录："+message(error);
            if(error instanceof SecurityException||error instanceof FileNotFoundException)clearVideoTreeState();
            status.setText(message);
        },()->{if(folderBrowser)clearVideoTreeState();showVideoFolderHome();});
    }
    private static final class VideoFolderEntry{
        final String id,name;final boolean directory;
        VideoFolderEntry(String id,String name,boolean directory){this.id=id;this.name=name==null||name.isBlank()?"未命名":name;this.directory=directory;}
    }
    private void renderVideoFolder(String currentId,List<VideoFolderEntry> entries,int videoCount,boolean truncated){
        clearBody();String folderName=videoFolderNames.isEmpty()?"已授权文件夹":videoFolderNames.get(videoFolderNames.size()-1);
        screenTitle.setText("本地文件夹");topBack.setText(videoFolderStack.size()>1?"←":"返回");
        topBack.setOnClickListener(v->{if(videoFolderStack.size()>1){videoFolderStack.remove(videoFolderStack.size()-1);videoFolderNames.remove(videoFolderNames.size()-1);loadVideoFolder();}else finish();});
        status.setText(folderName+" · "+videoCount+" 个视频"+(truncated?" · 仅显示前 2000 项":""));
        body.addView(Ui.button(this,"更换授权目录",this::showVideoFolderBrowser));
        if(entries.isEmpty())body.addView(Ui.text(this,"此文件夹没有视频或子文件夹。",14,Ui.MUTED));
        for(VideoFolderEntry entry:entries){
            String detail=entry.directory?"文件夹 · 打开查看":"视频文件 · 点击播放";
            Runnable open=entry.directory?()->{videoFolderStack.add(entry.id);videoFolderNames.add(entry.name);loadVideoFolder();}:
                    ()->startVideo(DocumentsContract.buildDocumentUriUsingTree(videoTreeUri,entry.id),entry.name,VideoOrigin.LOCAL,null);
            body.addView(Ui.groupRow(this,entry.directory?"📁":"▷",entry.name,detail,open,entry.directory?"打开文件夹 "+entry.name:"播放视频 "+entry.name));
        }
    }
    private void showLocalVideoHome(){
        clearBody();status.setText("选择本机视频、浏览已授权文件夹，或打开已下载视频。");
        LinearLayout card=Ui.groupCard(this);
        card.addView(Ui.groupRow(this,"▷","选择本地视频","使用系统文件选择器打开",this::pickLocalVideo,"选择本地视频"));
        card.addView(Ui.groupRow(this,"▤","本地文件夹","选择或更换一个授权目录",this::showVideoFolderBrowser,"浏览本地视频文件夹"));
        card.addView(Ui.groupRow(this,"↓","已下载视频","打开或管理已保存的视频",this::showDownloads,"打开已下载视频"));
        body.addView(card);
    }

    private void addLegacyLocalShortcuts(){
        LinearLayout storageCard=Ui.groupCard(this);Ui.pad(storageCard,14);
        LinearLayout stHeader=Ui.row(this);
        stHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView stTitle=Ui.text(this,"设备存储",15,Ui.color(this,org.openleaf.reader.core.UiTokens.Role.PRIMARY));
        stTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        stHeader.addView(stTitle,Ui.weight());
        android.os.StatFs stat=new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        long totalBytes=stat.getTotalBytes();
        long usedBytes=Math.max(0L,totalBytes-stat.getAvailableBytes());
        String stUsage=String.format(Locale.US,"已使用 %.1f GB / %.1f GB",usedBytes/1073741824.0,totalBytes/1073741824.0);
        stHeader.addView(Ui.text(this,stUsage,12,Ui.color(this,org.openleaf.reader.core.UiTokens.Role.SECONDARY)));
        storageCard.addView(stHeader);
        Ui.gap(storageCard,8);
        ProgressBar stBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        stBar.setMax(1000);
        stBar.setProgress(totalBytes>0?(int)(1000L*usedBytes/totalBytes):0);
        stBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.color(this,org.openleaf.reader.core.UiTokens.Role.ACCENT)));
        stBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.color(this,org.openleaf.reader.core.UiTokens.Role.SOFT)));
        storageCard.addView(stBar,new LinearLayout.LayoutParams(-1,Ui.dp(this,6)));
        Ui.gap(storageCard,12);
        LinearLayout stTri=Ui.row(this);
        stTri.addView(mediaMetricTile("▶","视频","本地播放",this::pickLocalVideo),Ui.weight());
        stTri.addView(mediaMetricTile("♫","音乐","本地乐库",()->startActivity(new Intent(this,LocalMusicLibraryActivity.class))),Ui.weight());
        stTri.addView(mediaMetricTile("📁","文件夹","浏览目录",()->startActivity(new Intent(this,LocalFilesActivity.class))),Ui.weight());
        storageCard.addView(stTri);
        browseControls.addView(storageCard);
        Ui.gap(browseControls,10);

        LinearLayout quickGrid=Ui.row(this);
        quickGrid.addView(mediaQuickCard("▶","选择视频",this::pickLocalVideo),Ui.weight());
        Ui.hgap(quickGrid,8);
        quickGrid.addView(mediaQuickCard("↓","已下载",this::showDownloads),Ui.weight());
        Ui.hgap(quickGrid,8);
        quickGrid.addView(mediaQuickCard("📁","本地目录",()->startActivity(new Intent(this,LocalFilesActivity.class))),Ui.weight());
        browseControls.addView(quickGrid);
        Ui.gap(browseControls,12);

    }
    private LinearLayout mediaMetricTile(String icon, String label, String sub, Runnable onClick) {
        LinearLayout box = Ui.row(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        TextView badge = Ui.text(this, icon, 14, Ui.color(this, org.openleaf.reader.core.UiTokens.Role.ACCENT));
        badge.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Ui.color(this, org.openleaf.reader.core.UiTokens.Role.ACCENT_SOFT));
        bg.setCornerRadius(Ui.dp(this, 8));
        badge.setBackground(bg);
        box.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)));
        Ui.hgap(box, 8);
        LinearLayout txt = Ui.column(this);
        txt.addView(Ui.text(this, label, 13, Ui.color(this, org.openleaf.reader.core.UiTokens.Role.PRIMARY)));
        txt.addView(Ui.text(this, sub, 11, Ui.color(this, org.openleaf.reader.core.UiTokens.Role.SECONDARY)));
        box.addView(txt);
        box.setOnClickListener(v -> onClick.run());
        return box;
    }

    private LinearLayout mediaQuickCard(String icon, String label, Runnable onClick) {
        LinearLayout card = Ui.groupCard(this);
        card.setGravity(Gravity.CENTER);
        card.setPadding(Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14));
        TextView badge = Ui.text(this, icon, 16, Ui.color(this, org.openleaf.reader.core.UiTokens.Role.ACCENT));
        badge.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Ui.color(this, org.openleaf.reader.core.UiTokens.Role.ACCENT_SOFT));
        bg.setCornerRadius(Ui.dp(this, 12));
        badge.setBackground(bg);
        card.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        Ui.gap(card, 8);
        TextView tv = Ui.text(this, label, 13, Ui.color(this, org.openleaf.reader.core.UiTokens.Role.PRIMARY));
        tv.setGravity(Gravity.CENTER);
        card.addView(tv);
        card.setOnClickListener(v -> onClick.run());
        return card;
    }

    private void refreshSources(){
        if(itemUnavailable){showSourceResults();return;}
        if(!sources.contains(selectedSource)||!matchesKind(selectedSource)){
            if(selectedItem!=null){showUnavailableItem();return;}
            selectedSource=null;
            for(MediaSourceClient.Source source:sources){if(matchesKind(source)){selectedSource=source;break;}}
        }
        showSourceResults();
    }
    private boolean matchesKind(MediaSourceClient.Source source){
        return source!=null&&(!onlineSourcesOnly||sourceKind.isEmpty()||sourceKind.equals(source.kind));
    }
    private String sourceLabel(MediaSourceClient.Source source){return (source.kind.equals("video")?"视频 · ":source.kind.equals("music")?"音乐 · ":"漫画 · ")+source.name;}
    private void updateSourcePicker(){
        String label=selectedSource==null?"管理接口来源":"来源："+sourceLabel(selectedSource);
        sourcePicker.setText(label);
        sourcePicker.setContentDescription(label+"，点击打开接口来源管理");
    }
    private void showSourceChooser(){
        LinearLayout list=Ui.column(this);Ui.pad(list,12);
        ScrollView scroll=new ScrollView(this);scroll.addView(list);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("接口来源").setView(scroll).setNegativeButton("关闭",null).create();
        LinearLayout tools=Ui.row(this);
        tools.addView(Ui.button(this,"添加源",()->{dialog.dismiss();addSource();}),Ui.weight());
        tools.addView(Ui.button(this,"导入",()->{dialog.dismiss();document(false);}),Ui.weight());
        tools.addView(Ui.button(this,"导出",()->{dialog.dismiss();document(true);}),Ui.weight());
        list.addView(tools);Ui.gap(list,8);
        if(itemUnavailable)list.addView(Ui.text(this,"所选作品或来源已失效，可选择其他来源重新搜索。",14,Ui.MUTED));
        else if(selectedSource==null)list.addView(Ui.text(this,"当前分类尚未配置接口来源。",14,Ui.MUTED));
        else if(!lastQuery.isEmpty())list.addView(Ui.text(this,"搜索记录："+lastQuery,13,Ui.MUTED));
        for(MediaSourceClient.Source source:sources){
            if(!matchesKind(source))continue;
            SearchResult result=searchResults.get(source.id);
            Button entry=Ui.button(this,(source==selectedSource?"当前 · ":"")+sourceLabel(source)+"\n"+(result==null?"尚未搜索":result.summary()),()->{
                dialog.dismiss();
                if(source==selectedSource)return;
                cancel();stopAudio();stopVideo();selectedItem=null;itemUnavailable=false;
                selectedSource=source;showSourceResults();
            });
            entry.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);list.addView(entry);Ui.gap(list,6);
        }
        if(selectedSource!=null){
            MediaSourceClient.Source source=selectedSource;
            list.addView(Ui.button(this,"移除当前源",()->{
                dialog.dismiss();new AlertDialog.Builder(this).setTitle("移除 "+source.name+"？").setNegativeButton("取消",null)
                    .setPositiveButton("移除",(d,w)->{cancel();stopAudio();stopVideo();sources.remove(source);searchResults.remove(source.id);save();refreshSources();}).show();
            }));
        }
        dialog.show();
    }
    private void save(){try{getSharedPreferences("media_sources",0).edit().putString("pack",MediaSourceClient.pack(sources)).apply();}catch(Exception e){status.setText(message(e));}}
    private void addSource(){LinearLayout form=Ui.column(this);Ui.pad(form,16);EditText name=new EditText(this),url=new EditText(this);name.setHint("源名称");url.setHint("https://your-adapter.example/api/");url.setSingleLine(true);form.addView(name);form.addView(url);Spinner kind=new Spinner(this);kind.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"音乐接口","漫画接口","视频接口"}));kind.setSelection("comics".equals(sourceKind)?1:"video".equals(sourceKind)?2:0);form.addView(kind);TextView help=Ui.text(this,"默认接口：search?q={query}&page={page}、detail?id={id}、pages?id={id}、stream?id={id}。自定义路径可用源包导入。",12,Ui.MUTED);form.addView(help);AlertDialog dialog=new AlertDialog.Builder(this).setTitle("添加媒体源").setView(form).setNegativeButton("取消",null).setPositiveButton("保存",null).create();dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{try{if(sources.size()>=100)throw new IOException("最多100个源");String base=url.getText().toString().trim();if(!base.endsWith("/"))base+="/";JSONObject j=new JSONObject().put("id",UUID.randomUUID().toString()).put("name",name.getText().toString()).put("kind",new String[]{"music","comics","video"}[kind.getSelectedItemPosition()]).put("baseUrl",base).put("search","search?q={query}&page={page}").put("detail","detail?id={id}").put("pages","pages?id={id}").put("stream","stream?id={id}");sources.add(new MediaSourceClient.Source(j));save();refreshSources();dialog.dismiss();}catch(Exception e){url.setError(message(e));}}));dialog.show();}
    private interface Work {void run(int token,CancellationSignal signal)throws Exception;}
    private interface Failure {void show(Exception error);}
    private void task(String label,Work work){
        task(label,work,error->{
            status.setText("加载失败："+message(error));clearBody();
            body.addView(Ui.button(this,"返回搜索结果",this::showSourceResults));
        },()->{
            status.setText("加载已取消");
            body.addView(Ui.button(this,"返回搜索结果",this::showSourceResults));
        });
    }
    private void task(String label,Work work,Failure failure,Runnable cancelled){
        cancel();stopAudio();stopVideo();int token=generation;CancellationSignal active=new CancellationSignal();signal=active;
        status.setText(label);clearBody();
        body.addView(Ui.button(this,"停止加载",()->{cancel();clearBody();cancelled.run();}));
        worker.execute(()->{try{work.run(token,active);}catch(Exception error){runOnUiThread(()->{if(valid(token))failure.show(error);});}});
    }
    private void clearBody(){
        body.removeAllViews();
        if(body.getParent() instanceof ScrollView)((ScrollView)body.getParent()).scrollTo(0,0);
        if(bitmap!=null){bitmap.recycle();bitmap=null;}
    }
    private void returnToSources(){cancel();stopAudio();stopVideo();showSourceResults();}
    @Override public void onBackPressed(){
        if(videoOrigin!=null){leaveVideo();return;}
        if(folderBrowser){
            if(videoTreeUri!=null&&videoFolderStack.size()>1){videoFolderStack.remove(videoFolderStack.size()-1);videoFolderNames.remove(videoFolderNames.size()-1);loadVideoFolder();}
            else finish();
            return;
        }
        super.onBackPressed();
    }
    private boolean valid(int token){return !isDestroyed()&&token==generation;}
    private void cancel(){
        generation++;if(signal!=null)signal.cancel();signal=null;
        if(pendingSearch!=null){pendingSearch.cancelled=true;pendingSearch=null;}
    }
    private void submitSearch(){
        if(itemUnavailable){showUnavailableItem();return;}
        if(selectedSource==null){status.setText("请先添加或导入接口来源");return;}
        String term=query.getText().toString().trim();
        if(term.isEmpty()){status.setText("请输入搜索关键词");return;}
        if(pendingSearch!=null && term.equals(lastQuery))return;
        ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(query.getWindowToken(),0);
        query.clearFocus();
        selectedItem=null;
        if(!term.equals(lastQuery)){searchResults.clear();lastQuery=term;}
        search(1);
    }
    private void search(int page){
        MediaSourceClient.Source source=selectedSource;
        if(source==null||lastQuery.isEmpty())return;
        String term=lastQuery;
        SearchResult result=searchResults.computeIfAbsent(source.id,id->new SearchResult());
        task("正在搜索 · "+source.name,(token,active)->{
            MediaSourceClient.SearchPage response=client.searchPage(source,term,page,active);
            runOnUiThread(()->{
                if(!valid(token) || selectedSource!=source || !term.equals(lastQuery) || result.requestedPage!=page)return;
                pendingSearch=null;result.accept(response);showSourceResults();
            });
        },error->{pendingSearch=null;result.error=message(error);showSourceResults();},this::showSourceResults);
        // task() cancels the previous request first, including retries of this same source.
        result.begin(page);pendingSearch=result;
    }
    private void showSourceResults(){
        clearBody();updateSourcePicker();
        MediaSourceClient.Source source=selectedSource;
        if(itemUnavailable){
            status.setText("所选作品或来源已失效，请返回探索重新选择");
            body.addView(Ui.button(this,"返回探索",this::finish));
            return;
        }
        if(source==null){
            status.setText("当前分类尚未配置接口来源");
            LinearLayout card=Ui.groupCard(this);Ui.pad(card,16);
            card.addView(Ui.title(this,"连接你的媒体源",16));
            Ui.gap(card,6);
            card.addView(Ui.text(this,"添加接口地址或导入 OpenLeaf JSON 源包，然后选择来源搜索。",14,Ui.MUTED));
            Ui.gap(card,14);
            LinearLayout emptyActions=Ui.row(this);
            emptyActions.addView(Ui.primary(this,"添加接口来源",this::addSource),Ui.weight());
            Ui.hgap(emptyActions,8);
            emptyActions.addView(Ui.button(this,"导入源包",()->document(false)),Ui.weight());
            card.addView(emptyActions);
            body.addView(card);
            return;
        }
        if(selectedItem!=null){
            MediaSourceClient.Item item=selectedItem;
            status.setText(sourceLabel(source));
            body.addView(Ui.title(this,item.title,20));
            body.addView(Ui.primary(this,"播放",()->resolveTrack(source,item)));
            return;
        }
        SearchResult result=searchResults.get(source.id);
        if(result==null){status.setText("仅搜索所选接口来源");return;}
        String current=result.page>0?" · 当前第 "+result.page+" 页":"";
        status.setText(sourceLabel(source)+" · "+result.summary()+current);
        if(result.error!=null||result.cancelled){
            if(result.error!=null)body.addView(Ui.text(this,"加载失败："+result.error,14,Ui.MUTED));
            body.addView(Ui.button(this,"重试当前来源",()->search(result.requestedPage)));
        }
        if(result.items==null)return;
        if(result.items.isEmpty())body.addView(Ui.text(this,"所选来源本页没有结果。可以更换关键词或来源。",14,Ui.MUTED));
        for(MediaSourceClient.Item item:result.items){
            Button button=Ui.button(this,item.title+(item.subtitle.isEmpty()?"":"\n"+item.subtitle),()->{
                if(source.kind.equals("comics"))details(source,item);else resolveTrack(source,item);
            });
            button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);body.addView(button);Ui.gap(body,6);
        }
        boolean hasNext=!"no".equals(result.next);
        if(result.page>1||hasNext){
            LinearLayout nav=Ui.row(this);
            String nextLabel="unknown".equals(result.next)?"试下一页":"下一页";
            Button prev=Ui.button(this,"上一页",()->search(result.page-1)),next=Ui.button(this,nextLabel,()->search(result.page+1));
            prev.setEnabled(result.page>1);next.setEnabled(hasNext);nav.addView(prev,Ui.weight());nav.addView(next,Ui.weight());body.addView(nav);
        }
    }
    private void details(MediaSourceClient.Source source, MediaSourceClient.Item item) {
        task("正在加载漫画详情…", (token, active) -> {
            MediaSourceClient.Detail detail = client.detail(source, item.id, active);
            var cached = new BookStore(this).sourceComicChapters(source.id, detail.workId);
            runOnUiThread(() -> { if (valid(token)) showComicDetail(source, detail, cached); });
        });
    }

    private void showComicDetail(MediaSourceClient.Source source, MediaSourceClient.Detail detail,
                                 java.util.Map<String, Boolean> cached) {
        clearBody();
        status.setText(detail.title + " · " + detail.chapters.size() + " 章");
        body.addView(Ui.button(this, "返回搜索", this::returnToSources));
        if (!detail.description.isEmpty()) body.addView(Ui.text(this, detail.description, 14, Ui.MUTED));
        for (MediaSourceClient.Chapter chapter : detail.chapters) {
            LinearLayout row = Ui.row(this);
            Boolean found = cached.get(chapter.id);
            boolean ready = Boolean.TRUE.equals(found);
            row.addView(Ui.button(this, chapter.title + (ready ? " · 已缓存" : ""), () -> {
                if (found != null) openCachedChapter(source, detail, chapter, cached);
                else loadPages(source, chapter, () -> showComicDetail(source, detail, cached));
            }), Ui.weight());
            String action = ready ? "刷新缓存" : found != null ? "重新缓存" : "缓存到书架";
            Button cache = Ui.button(this, action, () -> cacheChapter(source, detail, chapter, cached, ready));
            cache.setContentDescription(action + "：" + chapter.title);
            row.addView(cache);
            body.addView(row);
        }
    }

    private void openCachedChapter(MediaSourceClient.Source source, MediaSourceClient.Detail detail,
                                   MediaSourceClient.Chapter chapter, java.util.Map<String, Boolean> cached) {
        task("正在检查本地缓存…", (token, active) -> {
            var entry = new BookStore(this).sourceComic(SourceComicCache.key(source, detail, chapter), active);
            runOnUiThread(() -> {
                if (!valid(token)) return;
                cached.put(chapter.id, entry.usable);
                showComicDetail(source, detail, cached);
                if (entry.usable) openComicBook(entry.book);
                else status.setText("本地缓存缺失或损坏，可点击「重新缓存」");
            });
        }, error -> {
            showComicDetail(source, detail, cached);
            status.setText("无法检查缓存：" + message(error));
        }, () -> showComicDetail(source, detail, cached));
    }

    private void openComicBook(BookStore.Book book) {
        startActivity(new Intent(this, ComicActivity.class).putExtra("bookId", book.id)
                .putExtra("title", book.title).putExtra("format", book.format));
    }

    private void cacheChapter(MediaSourceClient.Source source, MediaSourceClient.Detail detail,
                              MediaSourceClient.Chapter chapter, java.util.Map<String, Boolean> cached,
                              boolean refresh) {
        task("正在准备缓存 · " + chapter.title, (token, active) -> {
            BookStore.ImportResult stored = SourceComicCache.save(getApplicationContext(), client, source,
                    detail, chapter, active, (done, total) -> runOnUiThread(() -> {
                        if (valid(token)) status.setText(done == total ? "正在校验并保存到书架…"
                                : "正在缓存 · " + done + " / " + total + " 页");
                    }), refresh);
            runOnUiThread(() -> {
                if (!valid(token)) return;
                cached.put(chapter.id, true);
                showComicDetail(source, detail, cached);
                status.setText(stored.duplicate ? "已在书架，可离线阅读" : refresh ? "缓存已刷新" : "已缓存到书架，可离线阅读");
                body.addView(Ui.button(this, "打开已缓存的章节", () -> openComicBook(stored.book)), 1);
            });
        }, error -> {
            showComicDetail(source, detail, cached);
            status.setText((refresh ? "刷新失败，未替换原缓存：" : "缓存失败：") + message(error));
        }, () -> {
            showComicDetail(source, detail, cached);
            status.setText(refresh ? "已停止等待刷新" : "已停止等待缓存");
        });
    }

    private Runnable chapterBack;
    private void loadPages(MediaSourceClient.Source s,MediaSourceClient.Chapter chapter,Runnable back){task("正在加载章节…",(token,active)->{List<String> loaded=client.pages(s,chapter.id,active);runOnUiThread(()->{if(!valid(token))return;pages=loaded;imagePage=0;pageTitle=chapter.title;chapterBack=back;showImage();});});}
    private void showImage(){String address=pages.get(imagePage);task("正在读取图片…",(token,active)->{byte[] bytes=MediaSourceClient.download(address,12*1024*1024,active);BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth>60000||bounds.outHeight>60000)throw new IOException("图片格式或尺寸无效");BitmapFactory.Options options=new BitmapFactory.Options();int sample=1;while(bounds.outWidth/sample>1800||bounds.outHeight/sample>3600)sample*=2;options.inSampleSize=sample;Bitmap result=BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);if(result==null)throw new IOException("无法解码图片");runOnUiThread(()->{if(!valid(token)){result.recycle();return;}body.removeAllViews();if(bitmap!=null)bitmap.recycle();bitmap=result;status.setText(pageTitle+" · "+(imagePage+1)+" / "+pages.size());LinearLayout nav=Ui.row(this);Button prev=Ui.button(this,"上一页",()->{imagePage--;showImage();}),next=Ui.button(this,"下一页",()->{imagePage++;showImage();});prev.setEnabled(imagePage>0);next.setEnabled(imagePage+1<pages.size());nav.addView(prev,Ui.weight());nav.addView(Ui.button(this,"章节",()->{pages=Collections.emptyList();chapterBack.run();}),Ui.weight());nav.addView(next,Ui.weight());body.addView(nav);ImageView image=new ImageView(this);image.setContentDescription("图片内容");image.setAdjustViewBounds(true);image.setImageBitmap(result);body.addView(image,new LinearLayout.LayoutParams(-1,-2));});});}
    private void resolveTrack(MediaSourceClient.Source source,MediaSourceClient.Item item){
        task("正在获取播放地址 · "+source.name,(token,active)->{
            String url=client.stream(source,item.id,active);
            runOnUiThread(()->{
                if(!valid(token))return;
                if(source.opensVideo(url))startVideo(Uri.parse(url),item.title,VideoOrigin.SOURCE,new VideoCtx(source.id,source.name,item.id,item.title,url));
                else startAudio(item.title,url);
            });
        },error->{
            status.setText(source.name+" · 获取播放地址失败");clearBody();
            body.addView(Ui.text(this,"加载失败："+message(error),14,Ui.MUTED));
            body.addView(Ui.button(this,"重试获取地址",()->resolveTrack(source,item)));
            body.addView(Ui.button(this,"返回搜索结果",this::showSourceResults));
        },this::showSourceResults);
    }
    private void startAudio(String title,String url){stopAudio();stopVideo();body.removeAllViews();status.setText(title+" · 缓冲中");body.addView(Ui.button(this,"返回搜索",this::returnToSources));body.addView(Ui.title(this,title,22));seek=new SeekBar(this);seek.setMax(1000);seek.setEnabled(false);body.addView(seek);time=Ui.text(this,"00:00 / 00:00",13,Ui.MUTED);body.addView(time);LinearLayout controls=Ui.row(this);play=Ui.button(this,"播放",()->{if(player==null||!prepared)return;if(player.isPlaying()){player.pause();play.setText("播放");}else{player.play();play.setText("暂停");}});play.setEnabled(false);controls.addView(play,Ui.weight());controls.addView(Ui.button(this,"停止",()->{stopAudio();status.setText("已停止");}),Ui.weight());body.addView(controls);body.addView(Ui.text(this,"仅前台播放，离开本页暂停。",12,Ui.MUTED));
        OpenLeafPlayer active=new OpenLeafPlayer(this);player=active;
        active.setListener(new OpenLeafPlayer.Listener(){
            public void onPrepared(){if(player!=active||isDestroyed())return;prepared=true;seek.setEnabled(true);play.setEnabled(true);status.setText(title);if(foreground){active.play();play.setText("暂停");}handler.post(ticker);}
            public void onCompletion(){if(player==active)play.setText("重新播放");}
            public void onError(String reason){if(player==active){stopAudio();status.setText("播放失败，可重新搜索获取地址。");}}
            public void onTracksChanged(){}
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){}public void onProgressChanged(SeekBar b,int value,boolean user){if(user&&player!=null&&prepared)player.seekTo((long)(player.duration()*value/1000L));}public void onStopTrackingTouch(SeekBar b){}});
        active.setMediaItem(android.net.Uri.parse(url),null);}
    private void stopAudio(){handler.removeCallbacks(ticker);prepared=false;if(player!=null){player.release();player=null;}if(play!=null)play.setEnabled(false);if(seek!=null)seek.setEnabled(false);}

    // ---------------- T03 视频模式 ----------------
    private void pickLocalVideo(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(intent,8303);}catch(ActivityNotFoundException absent){(videoStatus!=null?videoStatus:status).setText("系统视频文件选择器不可用");}
    }
    private void startVideo(Uri uri,String title,VideoOrigin origin,VideoCtx ctx){
        // 只有确认打开新片才交还旧小窗的播放权。取消选片、父页重建和全屏返回均不走这里。
        if (waiting != null) VideoPlayerActivity.finishReplacedPip(waiting);
        String source = ctx != null ? "接口来源 · " + ctx.sourceName
                : origin == VideoOrigin.DOWNLOADED ? "来源 · 已下载视频" : "来源 · 本地文件";
        startVideo(new VideoPlaybackSnapshot(this, uri, title == null ? "视频" : title, source, -1), origin, ctx, false);
    }

    private void updateViewport() {
        if (videoControls != null) videoControls.viewport(scroll.getHeight() - body.getPaddingTop() - body.getPaddingBottom());
    }

    private void startVideo(VideoPlaybackSnapshot state, VideoOrigin origin, VideoCtx ctx, boolean awaitResult) {
        cancel(); stopAudio(); stopVideo(); clearBody();
        videoOrigin = origin;
        videoCtx = ctx;
        browseControls.setVisibility(View.GONE);
        screenTitle.setText(state.title);
        screenTitle.setSingleLine(true);
        screenTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        topBack.setText("←");
        topBack.setOnClickListener(v -> onBackPressed());
        videoControls = new VideoControlsView(this, false, this::enterFullscreen, this::openSubtitlePicker);
        body.addView(videoControls, new LinearLayout.LayoutParams(-1, -2));
        updateViewport();
        videoStatus = Ui.text(this, "正在准备视频…", 13, Ui.INK);
        Ui.gap(body, 8);
        body.addView(videoStatus);
        Ui.gap(body, 12);
        LinearLayout actions = Ui.column(this);
        actions.setBackground(Ui.outline(this, Ui.BG, 12));
        Ui.pad(actions, 12);
        body.addView(actions);
        actions.addView(Ui.text(this, state.source, 14, Ui.MUTED));
        Ui.gap(actions, 8);
        LinearLayout quick = Ui.row(this);
        videoQuickActions = quick;
        quick.addView(Ui.button(this, "亮度", () -> ReaderBrightness.showDialog(this, null)), Ui.weight());
        Ui.hgap(quick, 6);
        quick.addView(Ui.button(this, "更多", videoControls::more), Ui.weight());
        actions.addView(quick);
        Ui.gap(actions, 6);
        if(ctx!=null){
            String key=MediaDownloads.key(ctx.sourceId,ctx.itemId);
            boolean saved=getSharedPreferences(MediaDownloads.PREFS,0).contains(key),downloading=downloadingVideos.contains(key);
            videoDownload=Ui.button(this,saved?TX_DL_SAVED:TX_DL_TO_LOCAL,this::downloadCurrentVideo);
            videoDownload.setVisibility(MediaSourceClient.directVideoExtension(ctx.streamUrl)!=null||saved?View.VISIBLE:View.GONE);videoDownload.setEnabled(!downloading);actions.addView(videoDownload);
            Ui.gap(actions,6);downloadStatus=Ui.text(this,saved?TX_DL_EXISTS:downloading?"正在下载…":MediaSourceClient.directVideoExtension(ctx.streamUrl)!=null?TX_DL_LIMIT:"此地址仅支持在线播放。",12,Ui.MUTED);actions.addView(downloadStatus);
            actions.addView(Ui.button(this,"返回搜索结果",this::returnToSources));
        }else if(origin==VideoOrigin.DOWNLOADED){
            actions.addView(Ui.button(this,"打开其他已下载视频",this::showDownloads));
        }else{
            actions.addView(Ui.button(this,"选择其他本地视频",this::pickLocalVideo));
        }
        if (awaitResult) waiting = state;
        else mountVideo(state);
    }

    private void mountVideo(VideoPlaybackSnapshot state) {
        videoControls.setVisibility(View.VISIBLE);
        videoQuickActions.setVisibility(View.VISIBLE);
        videoStatus.setText("正在准备视频…");
        try {
            if (videoSession != null) {
                videoSession.release(false);
                videoSession = null;
            }
            videoSession = new VideoPlayback(this, videoControls, state, () -> {
                if (videoSession == null) return;
                var player = videoSession.player;
                if (state.ended) videoStatus.setText(TX_VIDEO_ENDED);
                else if (player.underlying().getPlayerError() != null) videoStatus.setText("播放失败，可重试或返回列表");
                else if (player.underlying().getPlaybackState() == androidx.media3.common.Player.STATE_READY)
                    videoStatus.setText(String.format(Locale.ROOT, TX_VIDEO_READY, player.audioTracks().size()));
            });
            videoSession.start(resumed);
        } catch (LinkageError | RuntimeException e) {
            if (videoSession != null) videoSession.release(false);
            videoSession = null;
            videoStatus.setText(TX_NO_COMPONENT);
        }
    }

    private void enterFullscreen() {
        VideoPlayback current = videoSession;
        if (current == null || waiting != null || handoffCheck != null || !resumed || isFinishing()) return;
        Uri uri = current.state.uri;
        if (!"content".equalsIgnoreCase(uri.getScheme())) {
            launchFullscreen();
            return;
        }
        // 云端文档即使只打开描述符也可能等待下载。预检期间继续使用原播放器，
        // 同一请求只排队一次；换片、离页或打开其他窗口时让迟到结果失效。
        CancellationSignal check = new CancellationSignal();
        handoffCheck = check;
        current.view.rotate.setEnabled(false);
        handler.postDelayed(handoffTimeout, HANDOFF_TIMEOUT_MS);
        // 阻塞的读取只能持有应用级 resolver，不能连同原页面和解码器一起滞留。
        var resolver = getApplicationContext().getContentResolver();
        var owner = new WeakReference<>(this);
        var session = new WeakReference<>(current);
        Handler main = handler;
        try {
            HANDOFF_IO.execute(() -> {
                boolean readable = canReadForHandoff(resolver, uri, check);
                main.post(() -> {
                    var page = owner.get();
                    if (page != null) page.finishHandoffCheck(check, session.get(), readable);
                });
            });
        } catch (RejectedExecutionException busy) {
            cancelHandoffCheck();
            videoStatus.setText("文件服务繁忙，请稍后重试全屏。");
        }
    }

    /** 仅当前检查有权恢复按钮和打开全屏，迟到的结果不能撤销新请求的超时保护。 */
    private void finishHandoffCheck(CancellationSignal check, VideoPlayback current, boolean readable) {
        if (handoffCheck != check) return;
        handler.removeCallbacks(handoffTimeout);
        handoffCheck = null;
        videoControls.rotate.setEnabled(true);
        if (current == null || videoSession != current || !resumed || isFinishing() || isDestroyed()) return;
        if (!readable) {
            videoStatus.setText("当前视频无法读取，请重新选择文件后再进入全屏。");
            return;
        }
        launchFullscreen();
    }

    private void cancelHandoffCheck() {
        CancellationSignal check = handoffCheck;
        if (check == null) return;
        handler.removeCallbacks(handoffTimeout);
        handoffCheck = null;
        videoControls.rotate.setEnabled(true);
        check.cancel();
    }

    /** 只在交出解码器的瞬间取快照，包含等待期间的走时、暂停、拖动与倍速调整。 */
    private void launchFullscreen() {
        // 新一轮全屏交接开始前，旧的延迟结果已经不能再覆盖当前会话。
        fullscreenFallback = null;
        waiting = videoSession.snapshot();
        videoSession.release(false);
        videoSession = null;
        try {
            startActivityForResult(VideoPlayerActivity.handoff(this, waiting), FULL_VIDEO);
        } catch (ActivityNotFoundException | SecurityException e) {
            // 全屏启动被系统拒绝时，恢复暂停的内嵌会话，保留重新选片入口。
            returnFromFullscreen(null);
            if (videoStatus != null) videoStatus.setText("无法打开全屏视频，请重新选择文件。");
        }
    }

    /** 在工作线程打开并立即归还描述符；部分提供器不响应取消，因此主线程还会核对请求身份。 */
    private static boolean canReadForHandoff(ContentResolver resolver, Uri uri, CancellationSignal check) {
        if (check.isCanceled()) return false;
        try (android.content.res.AssetFileDescriptor ignored =
                     resolver.openAssetFileDescriptor(uri, "r", check)) {
            return ignored != null;
        } catch (IOException | RuntimeException denied) {
            return false;
        }
    }

    private void returnFromFullscreen(VideoPlaybackSnapshot result) {
        VideoPlaybackSnapshot base = waiting;
        if (base == null) {
            base = fullscreenFallback;
            if (base == null) {
                // 换片已经完成。旧小窗结果不携带新片的进度或意图；只撤销系统为投递
                // 结果而触发的暂停。真正离页、用户已暂停或中途再次换片时均不恢复。
                if (result != null && videoSession != null && videoSession.state.session.equals(playingBeforeResult)
                        && !result.session.equals(playingBeforeResult)) videoSession.state.play = true;
                return;
            }
        }
        if (result != null && !base.matches(result)) return;
        waiting = null;
        fullscreenFallback = null;
        if (result == null) {
            // 系统关闭小窗时可能只返回取消。复制最近一次快照，避免反向修改仍在退出的窗口。
            result = VideoPlaybackSnapshot.read(base.bundle());
            result.play = false;
        }
        mountVideo(result);
    }

    /** 先恢复来源与目录，再重建控件；全屏仍在栈顶时不能抢占解码器。 */
    private boolean restoreVideo(Bundle saved) {
        var state = VideoPlaybackSnapshot.read(saved.getBundle(VideoPlaybackSnapshot.EXTRA));
        if (state == null) return false;
        VideoOrigin origin = VideoOrigin.valueOf(saved.getString("videoOrigin"));
        VideoCtx ctx = null;
        if (origin == VideoOrigin.SOURCE) {
            ctx = new VideoCtx(saved.getString("sourceId"), saved.getString("sourceName"),
                    saved.getString("itemId"), state.title, state.uri.toString());
            query.setText(saved.getString("source_query_draft", ""));
            try {
                sources.addAll(MediaSourceClient.parsePack(getSharedPreferences("media_sources", 0).getString("pack", "")));
                for (var source : sources) if (source.id.equals(ctx.sourceId)) selectedSource = source;
                if (saved.getBoolean(SourceSearchIntent.OPEN_ITEM)) selectedItem = new MediaSourceClient.Item(
                        new JSONObject().put("id", ctx.itemId).put("title", state.title));
            } catch (Exception ignored) { /* 源可能已被移除，仍允许恢复现有视频。 */ }
        }
        if (saved.containsKey("tree")) {
            videoTreeUri = Uri.parse(saved.getString("tree"));
            videoFolderStack.addAll(saved.getStringArrayList("folderStack"));
            videoFolderNames.addAll(saved.getStringArrayList("folderNames"));
        }
        // 全屏仍在播放时，系统可能先重建被覆盖的媒体页。保留等待态，避免提前占用
        // 解码器或丢弃稍后送达的新位置；没有结果时等窗口获得焦点再暂停恢复。
        startVideo(state, origin, ctx, saved.getBoolean("awaitResult"));
        pickingSession = saved.getString("pickingSession");
        scroll.post(() -> scroll.scrollTo(0, saved.getInt("videoScroll")));
        return true;
    }
    private void leaveVideo(){
        if(openedFromFiles){stopVideo();finish();return;}
        boolean wasDownload=videoOrigin==VideoOrigin.DOWNLOADED;
        if(localVideoOnly){stopVideo();if(folderBrowser&&videoTreeUri!=null)loadVideoFolder();else showLocalVideoHome();if(wasDownload)showDownloads();return;}
        returnToSources();
        if(wasDownload)showDownloads();
    }
    private void openSubtitlePicker() {
        if (videoSession == null) return;
        pickingSession = videoSession.state.session;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, 8304); }
        catch (ActivityNotFoundException e) { pickingSession = null; videoStatus.setText("系统文件选择器不可用"); }
    }

    private void stopVideo() {
        cancelHandoffCheck();
        if (videoSession != null) videoSession.release(!isChangingConfigurations());
        videoSession = null;
        waiting = null;
        fullscreenFallback = null;
        pickingSession = null;
        videoControls = null;
        videoQuickActions = null;
        videoCtx = null; videoDownload = null; downloadStatus = null; videoStatus = null;
        if(videoOrigin!=null){
            videoOrigin=null;browseControls.setVisibility(View.VISIBLE);screenTitle.setText(browseTitle());topBack.setText("返回");
        }
    }

    // ---------------- 1B 视频落盘：复用 DownloadUseCase + AssetDownloader + jobs ----------------
    private void downloadCurrentVideo(){
        final VideoCtx ctx=videoCtx;
        if(ctx==null)return;
        final String key=MediaDownloads.key(ctx.sourceId,ctx.itemId);
        final android.content.SharedPreferences store=getSharedPreferences(MediaDownloads.PREFS,0);
        if(store.contains(key)){showDownloads();return;}
        if(MediaSourceClient.directVideoExtension(ctx.streamUrl)==null||!downloadingVideos.add(key))return;
        final String fileName=DownloadPolicy.safeFileName(ctx.title,60)+MediaSourceClient.directVideoExtension(ctx.streamUrl);
        final java.util.List<DownloadUseCase.Request> requests=
                java.util.Collections.singletonList(new DownloadUseCase.Request(ctx.streamUrl,fileName,"",DownloadPolicy.UNKNOWN_LENGTH));
        final ContentContracts.JobRepository jobs=ServiceRegistry.of(this).jobs();
        final String jobId=DownloadUseCase.enqueue(jobs,MediaDownloads.jobSource(key),requests);
        downloadStatus.setText(String.format(Locale.ROOT,TX_DL_DOWNLOADING,fileName));
        if(videoDownload!=null)videoDownload.setEnabled(false);
        worker.execute(()->{
            final DownloadUseCase.Summary summary=DownloadJobRunner.run(this,requests,jobs,jobId,
                    new AssetDownloader.TransferControl(),null);
            // Persist independently of the Activity lifecycle, before posting any UI update.
            String indexError = null;
            if (summary.succeeded > 0) {
                try {
                    if (!VideoDownloadIndex.register(getApplicationContext(), key, jobs.items(jobId), ctx.title))
                        indexError = "文件已下载，但未能登记到已下载视频";
                } catch (IOException invalidPath) {
                    indexError = "无法核验已下载视频的位置";
                }
            }
            final String failure = indexError;
            runOnUiThread(()->{
                downloadingVideos.remove(key);
                if(isDestroyed())return;
                boolean isCurrent=videoCtx!=null&&key.equals(MediaDownloads.key(videoCtx.sourceId,videoCtx.itemId));
                if(summary.succeeded>0 && failure==null){
                    if(isCurrent&&videoDownload!=null){downloadStatus.setText(TX_DL_DONE);videoDownload.setText(TX_DL_SAVED);videoDownload.setEnabled(true);}
                    return;
                }
                if (summary.paused) {
                    if(isCurrent&&videoDownload!=null){downloadStatus.setText("下载已暂停");videoDownload.setEnabled(true);}
                    return;
                }
                String why=failure!=null?failure:summary.failed>0?"失败 "+summary.failed+" 项":"未取得本地文件";
                if(isCurrent){downloadStatus.setText(String.format(Locale.ROOT,TX_DL_FAIL,why));videoDownload.setEnabled(true);}
            });
        });
    }
    private void forgetDownload(android.content.SharedPreferences store, String key) {
        VideoDownloadIndex.unregister(getApplicationContext(), key);
        store.edit().remove(key).apply();
    }
    private void showDownloads(){
        final android.content.SharedPreferences store=getSharedPreferences(MediaDownloads.PREFS,0);
        final java.io.File root=getFilesDir();
        LinearLayout list=Ui.column(this);Ui.pad(list,12);
        final AlertDialog[] holder=new AlertDialog[1];
        int count=0;
        for(java.util.Map.Entry<String,?> item:new java.util.HashMap<>(store.getAll()).entrySet()){
            final String key=item.getKey();
            MediaDownloads.Entry entry=MediaDownloads.decode(item.getValue() instanceof String?(String)item.getValue():null);
            if(entry==null||!MediaDownloads.safeRelative(entry.relPath)){forgetDownload(store,key);continue;}
            final java.io.File file=new java.io.File(root,entry.relPath);
            if(!MediaDownloads.inside(root,file)||!file.isFile()){forgetDownload(store,key);continue;}
            count++;
            final String title=entry.title.isEmpty()?file.getName():entry.title;
            LinearLayout row=Ui.row(this);
            Button play=Ui.button(this,title+" · "+(entry.bytes/1048576)+" MB",
                    ()->{if(!isDestroyed()){
                        if(holder[0]!=null)holder[0].dismiss();
                        startVideo(Uri.fromFile(file),title,VideoOrigin.DOWNLOADED,null);
                    }},"播放已下载视频 "+title);
            row.addView(play,Ui.weight());
            row.addView(Ui.button(this,"删除",()->new AlertDialog.Builder(this).setTitle("删除已下载视频？")
                    .setMessage(title+"\n删除后需要重新下载。")
                    .setNegativeButton("取消",null)
                    .setPositiveButton("删除",(d,w)->{
                        if (!file.delete() && file.exists()) {
                            Toast.makeText(this, "无法删除视频，请重试", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        forgetDownload(store, key);
                        if(holder[0]!=null)holder[0].dismiss();
                        showDownloads();
                    }).show(),"删除已下载视频 "+title));
            list.addView(row);
        }
        if(count==0)list.addView(Ui.text(this,TX_DL_EMPTY,14,Ui.MUTED));
        else list.addView(Ui.text(this,TX_DL_LIMIT,12,Ui.MUTED));
        ScrollView scroller=new ScrollView(this);scroller.addView(list);
        holder[0]=new AlertDialog.Builder(this).setTitle(TX_DL_MANAGE+"（"+count+"）").setView(scroller)
                .setNegativeButton("关闭",null).show();
    }
    private void document(boolean export){if(export&&sources.isEmpty()){status.setText("没有可导出的源");return;}try{Intent i=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");if(export)i.putExtra(Intent.EXTRA_TITLE,"openleaf-media-sources.json");startActivityForResult(i,export?EXPORT:IMPORT);}catch(ActivityNotFoundException e){status.setText("系统文件选择器不可用");}}
    @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);
        // 全屏结果没有 data URI；取消字幕选择也需要先清掉待选状态。
        if (req == FULL_VIDEO) {
            returnFromFullscreen(result == RESULT_OK && data != null
                    ? VideoPlaybackSnapshot.read(data.getBundleExtra(VideoPlaybackSnapshot.EXTRA)) : null);
            return;
        }
        if (req == 8304) {
            boolean current = videoSession != null && videoSession.state.session.equals(pickingSession);
            pickingSession = null;
            if (!current || result != RESULT_OK || data == null || data.getData() == null) return;
            Uri caption = data.getData();
            try { getContentResolver().takePersistableUriPermission(caption, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { /* 临时授权可用于当前播放。 */ }
            videoSession.attach(caption, false);
            return;
        }
        if(req==PICK_VIDEO_FOLDER){
            if(result!=RESULT_OK||data==null||data.getData()==null){
                if(videoTreeUri!=null)loadVideoFolder();else showVideoFolderHome();
                status.setText("未更改已授权文件夹。");return;
            }
            Uri selected=data.getData();int granted=data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION;
            if(granted==0){showVideoFolderHome();status.setText("系统未授予目录读取权限，请重新选择。");return;}
            try{
                getContentResolver().takePersistableUriPermission(selected,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                String previous=getSharedPreferences(VIDEO_FOLDER_PREFS,MODE_PRIVATE).getString(VIDEO_TREE_URI,null);
                if(!getSharedPreferences(VIDEO_FOLDER_PREFS,MODE_PRIVATE).edit().putString(VIDEO_TREE_URI,selected.toString()).commit())
                    throw new IOException("无法保存目录授权状态");
                if(previous!=null&&!previous.equals(selected.toString()))try{getContentResolver().releasePersistableUriPermission(Uri.parse(previous),Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                useVideoTree(selected);
            }catch(SecurityException denied){
                try{getContentResolver().releasePersistableUriPermission(selected,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                showVideoFolderHome();status.setText("无法保留此目录授权，请重新选择。");
            }
            catch(IOException failure){
                try{getContentResolver().releasePersistableUriPermission(selected,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                showVideoFolderHome();status.setText("无法保存目录授权状态："+message(failure));
            }
            return;
        }
        if(result!=RESULT_OK||data==null||data.getData()==null)return;android.net.Uri uri=data.getData();
        if(req==8303){
            try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            startVideo(uri,TX_PICK_VIDEO,VideoOrigin.LOCAL,null);return;}
        if(req==EXPORT){try(OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException("不能写入");out.write(MediaSourceClient.pack(sources).getBytes(StandardCharsets.UTF_8));status.setText("源包已导出");}catch(Exception e){status.setText(message(e));}}else if(req==IMPORT){task("正在读取源包…",(token,active)->{byte[] bytes;try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){if(in==null)throw new IOException("不能读取源包");byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){active.throwIfCanceled();if(out.size()+n>256*1024)throw new IOException("源包超过256 KiB");out.write(b,0,n);}bytes=out.toByteArray();}List<MediaSourceClient.Source> parsed=MediaSourceClient.parsePack(new String(bytes,StandardCharsets.UTF_8));runOnUiThread(()->{if(!valid(token))return;new AlertDialog.Builder(this).setTitle("导入 "+parsed.size()+" 个媒体源？").setMessage("同 id 的现有源保留。配置仅在搜索或播放时访问接口。").setNegativeButton("取消",(d,w)->refreshSources()).setPositiveButton("导入",(d,w)->{HashSet<String> known=new HashSet<>();for(MediaSourceClient.Source s:sources)known.add(s.id);ArrayList<MediaSourceClient.Source> added=new ArrayList<>();for(MediaSourceClient.Source s:parsed)if(known.add(s.id))added.add(s);if(sources.size()+added.size()>100){status.setText("合并后超过100个源，本次未导入");return;}sources.addAll(added);save();refreshSources();}).show();});});}}
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        VideoPlaybackSnapshot state = waiting != null ? waiting : videoSession == null ? null : videoSession.snapshot();
        if (state != null) {
            out.putBundle(VideoPlaybackSnapshot.EXTRA, state.bundle());
            out.putBoolean("awaitResult", waiting != null);
            out.putString("videoOrigin", videoOrigin.name());
            out.putInt("videoScroll", scroll.getScrollY());
            out.putString("pickingSession", pickingSession);
            if (videoCtx != null) {
                out.putString("sourceId", videoCtx.sourceId);
                out.putString("sourceName", videoCtx.sourceName);
                out.putString("itemId", videoCtx.itemId);
            }
            if (videoTreeUri != null) {
                out.putString("tree", videoTreeUri.toString());
                out.putStringArrayList("folderStack", videoFolderStack);
                out.putStringArrayList("folderNames", videoFolderNames);
            }
        }
        out.putBoolean(SourceSearchIntent.OPEN_ITEM,selectedItem!=null);
        out.putBoolean("item_unavailable",itemUnavailable);
        if(query!=null)out.putString("source_query_draft",query.getText().toString());
        if(selectedSource!=null)out.putString("selected_source_id",selectedSource.id);
    }
    @Override protected void onStart(){super.onStart();foreground=true;}
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        playingBeforeResult = null;
        if (hasWindowFocus()) recoverMissingResult();
        if (videoSession != null) videoSession.foreground(true, false);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        // 通知栏、对话框等可能只夺走窗口焦点，不触发 onPause。先撤销当前拖动，
        // 避免重新获焦后迟到的抬手提交预览位置；只给已挂载的播放器恢复隐藏计时。
        if (!focused) {
            cancelHandoffCheck();
            if (videoSession != null) videoSession.view.interrupt();
        } else if (resumed) {
            recoverMissingResult();
            if (videoSession != null) videoSession.view.schedule();
        }
    }

    /** 被全屏覆盖的 Activity 重建也会短暂收到 onResume，但不会获得窗口焦点。
     * 仅在两者均成立且还没有返回结果时挂载暂停预览，保留迟到结果的匹配依据。 */
    private void recoverMissingResult() {
        if (waiting == null) return;
        // 系统允许媒体页与小窗同时可见。小窗仍拥有本会话，不能用旧的入场位置
        // 再创建一个暂停播放器，也不能让下方的“更多”操作已经解绑的控件。
        var pip = VideoPlayerActivity.pipSession(waiting);
        if (pip != null) {
            waiting = pip;
            videoControls.setVisibility(View.GONE);
            videoQuickActions.setVisibility(View.GONE);
            videoStatus.setText("视频已进入画中画，可在小窗中操作");
            return;
        }
        fullscreenFallback = waiting;
        waiting = null;
        fullscreenFallback.play = false;
        mountVideo(fullscreenFallback);
    }
    @Override protected void onPause() {
        resumed = false;
        cancelHandoffCheck();
        playingBeforeResult = videoSession != null && videoSession.playingIntent() ? videoSession.state.session : null;
        if (videoSession != null) videoSession.foreground(false, pickingSession != null || isChangingConfigurations());
        super.onPause();
    }
    @Override protected void onStop(){
        foreground=false;
        playingBeforeResult = null;
        if(player!=null){player.pause();if(play!=null)play.setText("播放");}
        super.onStop();
    }
    @Override protected void onDestroy(){cancel();stopAudio();stopVideo();worker.shutdownNow();if(bitmap!=null){body.removeAllViews();bitmap.recycle();bitmap=null;}super.onDestroy();}
    private static String message(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private static String clock(int ms){return String.format(Locale.ROOT,"%02d:%02d",ms/60000,(ms/1000)%60);}
}
