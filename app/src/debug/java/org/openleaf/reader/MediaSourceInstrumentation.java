package org.openleaf.reader;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.CancellationSignal;
import org.json.JSONObject;
import org.json.JSONArray;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Deterministic adapter round trips. No external media sites or personal data. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class MediaSourceInstrumentation extends Instrumentation {
    private int passed;
    private final StringBuilder report=new StringBuilder();
    interface Check {void run()throws Exception;}
    private void check(String name,Check test)throws Exception{test.run();passed++;report.append("PASS ").append(name).append('\n');}
    private static void require(boolean condition)throws Exception{if(!condition)throw new Exception("assertion failed");}
    private static void rejects(Check test)throws Exception{try{test.run();}catch(Exception expected){return;}throw new Exception("expected rejection");}
    private static Object field(Object target,String name)throws Exception{
        java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private void waitForVideo(OpenLeafPlayer p,long position)throws Exception{
        for(int i=0;i<100;i++){
            java.util.concurrent.atomic.AtomicBoolean ready=new java.util.concurrent.atomic.AtomicBoolean();
            runOnMainSync(()->ready.set(p.underlying().getPlaybackState()==androidx.media3.common.Player.STATE_READY
                    && Math.abs(p.position()-position)<=500 && !p.underlying().getPlayWhenReady()));
            if(ready.get())return;
            Thread.sleep(100);
        }
        throw new AssertionError("video not paused and ready at "+position+" ms");
    }
    private void videoSubtitleContinuity()throws Exception{
        android.content.Context context=getTargetContext();
        require(context.getPackageName().endsWith(".localreaderqa"));
        // 优先复用视频专项已核验的长片，避免经 shell 标准输入二次传输时截断二进制数据。
        java.io.File fixture=new java.io.File(context.getExternalFilesDir(null),"qa-fixtures/video-b/wide.mp4");
        java.io.File video=fixture.isFile()?fixture:new java.io.File(context.getCacheDir(),"qa-subtitle-continuity.mp4");
        require(video.isFile());
        java.io.File subtitle=java.io.File.createTempFile("qa-subtitle-",".vtt",context.getCacheDir());
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(subtitle)){
            out.write("WEBVTT\n\n00:00:00.000 --> 00:00:17.000\nContinuity QA\n".getBytes(StandardCharsets.UTF_8));
        }
        android.app.Activity opened=null;
        try{
            ReaderDeviceTestSupport.foreground(this);
            opened=ReaderDeviceTestSupport.start(this,new android.content.Intent(context,MediaSourceActivity.class));
            MediaSourceActivity activity=(MediaSourceActivity)opened;
            java.lang.reflect.Method result=MediaSourceActivity.class.getDeclaredMethod("onActivityResult",int.class,int.class,android.content.Intent.class);
            result.setAccessible(true);
            java.util.concurrent.atomic.AtomicReference<Exception> error=new java.util.concurrent.atomic.AtomicReference<>();
            runOnMainSync(()->{try{result.invoke(activity,8303,android.app.Activity.RESULT_OK,
                    new android.content.Intent().setData(android.net.Uri.fromFile(video)));}catch(Exception e){error.set(e);}});
            if(error.get()!=null)throw error.get();
            OpenLeafPlayer p=activity.videoSession.player;require(p!=null);
            long deadline=android.os.SystemClock.uptimeMillis()+10000;
            java.util.concurrent.atomic.AtomicBoolean prepared=new java.util.concurrent.atomic.AtomicBoolean();
            do {
                runOnMainSync(()->prepared.set(p.underlying().getPlaybackState()==androidx.media3.common.Player.STATE_READY));
                if(!prepared.get())Thread.sleep(100);
            } while(!prepared.get()&&android.os.SystemClock.uptimeMillis()<deadline);
            require(prepared.get());
            long stop=7000;
            runOnMainSync(()->{p.pause();p.seekTo(stop);});waitForVideo(p,stop);
            runOnMainSync(()->{try{
                // 对应两次真实选择：取消后再次打开，选择器应重新绑定当前会话。
                java.lang.reflect.Field generation=MediaSourceActivity.class.getDeclaredField("pickingSession");
                generation.setAccessible(true);generation.set(activity,activity.videoSession.state.session);
                result.invoke(activity,8304,android.app.Activity.RESULT_CANCELED,null);
                generation.set(activity,activity.videoSession.state.session);
            }catch(Exception e){error.set(e);}});
            if(error.get()!=null)throw error.get();
            waitForVideo(p,stop);
            runOnMainSync(()->{try{result.invoke(activity,8304,android.app.Activity.RESULT_OK,
                    new android.content.Intent().setData(android.net.Uri.fromFile(subtitle)));}catch(Exception e){error.set(e);}});
            if(error.get()!=null)throw error.get();
            waitForVideo(p,stop);Thread.sleep(300);waitForVideo(p,stop);
            require(android.net.Uri.fromFile(subtitle).equals(activity.videoSession.state.subtitle));
            report.append("Local MP4: 7000 ms before, after cancel and after WebVTT attach; playWhenReady=false\n");
        }finally{
            if(opened!=null){android.app.Activity closing=opened;runOnMainSync(closing::finish);}
            if(!subtitle.delete())throw new AssertionError("subtitle fixture cleanup failed");
        }
    }
    static JSONObject source(String kind)throws Exception{return new JSONObject().put("id",kind+"-fixture").put("name","Fixture "+kind).put("kind",kind).put("baseUrl","https://adapter.example/api/").put("search","search?q={query}&page={page}").put("detail","detail?id={id}").put("pages","pages?id={id}").put("stream","stream?id={id}");}
    private void comicCache(MediaSourceClient.Source source) throws Exception {
        android.content.Context app = getTargetContext().getApplicationContext();
        require(app.getPackageName().endsWith(".localreaderqa"));
        byte[] page = solidPng(android.graphics.Color.BLUE), cover = solidPng(android.graphics.Color.RED);
        String title = "QA comic " + UUID.randomUUID();
        CancellationSignal active = new CancellationSignal();
        MediaSourceClient adapter = new MediaSourceClient((url, limit, signal) -> {
            if (url.endsWith("page.png")) return page;
            if (url.endsWith("cover.png")) return cover;
            if (url.contains("/detail?")) return new JSONObject().put("title",title).put("cover","cover.png")
                    .put("chapters",new JSONArray().put(new JSONObject().put("id","chapter").put("title","First")))
                    .toString().getBytes(StandardCharsets.UTF_8);
            if (url.contains("/pages?")) return "{\"pages\":[\"page.png\",\"page.png\"]}".getBytes(StandardCharsets.UTF_8);
            throw new java.io.IOException("Unexpected fixture route");
        });
        MediaSourceClient.Detail detail = adapter.detail(source,"comic",active);
        MediaSourceClient.Chapter chapter = detail.chapters.get(0);
        BookStore store = new BookStore(app);
        BookStore.ImportResult first = SourceComicCache.save(app,adapter,source,detail,chapter,active,(done,total)->{});
        try {
            require(!first.duplicate && first.book.title.equals(title + " · First"));
            require(store.sourceUri(first.book) == null && "file".equals(store.comicUri(first.book).getScheme()));
            BookMetadataStore.Info info = new BookMetadataStore(app).get(first.book.id);
            android.graphics.Bitmap thumb = android.graphics.BitmapFactory.decodeFile(CoverFiles.file(app,info.coverName).getPath());
            require(thumb != null);
            try { require(android.graphics.Color.red(thumb.getPixel(0,0)) > 200); }
            finally { thumb.recycle(); }
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(store.file(first.book))) {
                List<String> names = new ArrayList<>();
                for (java.util.zip.ZipEntry entry : Collections.list(zip.entries())) names.add(entry.getName());
                require(org.openleaf.reader.core.ComicFlow.imagePages(names).equals(Arrays.asList("000001.png","000002.png")));
            }
            BookStore.ImportResult retry = SourceComicCache.save(app,adapter,source,detail,chapter,active,(done,total)->{});
            require(retry.duplicate && retry.book.id.equals(first.book.id));
            CancellationSignal stop = new CancellationSignal();
            rejects(()->SourceComicCache.save(app,adapter,source,detail,chapter,stop,(done,total)->stop.cancel(),true));
            java.io.File[] leftovers = new java.io.File(app.getFilesDir(),"downloads").listFiles((dir,name)->name.startsWith("comic-cache-"));
            require(leftovers != null && leftovers.length == 0);
        } finally { store.remove(first.book); }
    }
    private void comicIdentity(MediaSourceClient.Source source) throws Exception {
        android.content.Context app = getTargetContext().getApplicationContext();
        BookStore store = new BookStore(app);
        CancellationSignal active = new CancellationSignal();
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        int[] mode = {0};
        String workId = UUID.randomUUID().toString();
        byte[] firstPage = solidPng(android.graphics.Color.BLUE);
        byte[] replacement = solidPng(android.graphics.Color.GREEN);
        MediaSourceClient adapter = new MediaSourceClient((url, limit, signal) -> {
            requests.incrementAndGet();
            if (url.contains("/detail?")) return ("{\"title\":\"Identity fixture\",\"chapters\":["
                    + "{\"id\":\"same-chapter\",\"title\":\"First\"}]}").getBytes(StandardCharsets.UTF_8);
            if (mode[0] == 1) throw new java.io.IOException("fixture offline");
            if (url.contains("/pages?")) return (mode[0] == 0
                    ? "{\"pages\":[\"page.png\",\"page.png\"]}" : "{\"pages\":[\"page.png\"]}").getBytes(StandardCharsets.UTF_8);
            if (url.endsWith("page.png")) return mode[0] == 0 ? firstPage : replacement;
            throw new java.io.IOException("Unexpected fixture route");
        });
        var detail = adapter.detail(source, workId, active);
        var chapter = detail.chapters.get(0);
        var key = SourceComicCache.key(source, detail, chapter);
        ArrayList<String> cleanup = new ArrayList<>();
        try {
            var first = SourceComicCache.save(app, adapter, source, detail, chapter, active, null);
            cleanup.add(first.book.id);
            var archive = store.file(first.book);
            if (comicUiProbe) verifyComicReaderRecovery(store, first.book);
            String progressKey = ComicProgressStore.sourceKeyFor(store.comicUri(first.book));
            var progress = new ComicProgressStore(app);
            require(progressKey != null);
            progress.save(progressKey, 1, 2, first.book.title);
            require(Boolean.TRUE.equals(store.sourceComicChapters(source.id, workId).get(chapter.id)));
            int count = requests.get();
            mode[0] = 1;
            require(store.sourceComic(key, active).usable);
            require(SourceComicCache.save(app, adapter, source, detail, chapter, active, null).duplicate);
            require(requests.get() == count);
            rejects(() -> SourceComicCache.save(app, adapter, source, detail, chapter, active, null, true));
            require(requests.get() > count && archive.isFile() && progress.page(progressKey) == 1);
            require(store.sourceComic(key, active).book.file.equals(first.book.file));

            mode[0] = 2;
            var updated = SourceComicCache.save(app, adapter, source, detail, chapter, active, null, true);
            require(updated.book.id.equals(first.book.id) && !updated.book.file.equals(first.book.file));
            require(!archive.exists() && progressKey.equals(ComicProgressStore.sourceKeyFor(store.comicUri(updated.book))));
            require(progress.page(progressKey) == 1 && store.sourceComic(key, active).usable);
            try (var corrupt = new java.io.FileOutputStream(store.file(updated.book))) { corrupt.write(7); }
            require(!store.sourceComic(key, active).usable);
            var rebuilt = SourceComicCache.save(app, adapter, source, detail, chapter, active, null);
            require(rebuilt.book.id.equals(first.book.id) && store.sourceComic(key, active).usable);
            require(store.file(rebuilt.book).delete());
            require(Boolean.FALSE.equals(store.sourceComicChapters(source.id, workId).get(chapter.id)));
            require(SourceComicCache.save(app, adapter, source, detail, chapter, active, null).book.id.equals(first.book.id));

            var other = adapter.detail(source, workId + "-other", active);
            var otherBook = SourceComicCache.save(app, adapter, source, other, chapter, active, null);
            cleanup.add(otherBook.book.id);
            require(!otherBook.book.id.equals(first.book.id));
            var otherSource = new MediaSourceClient.Source(source("comics").put("id", "other-source"));
            var sameRemote = SourceComicCache.save(app, adapter, otherSource, detail, chapter, active, null);
            cleanup.add(sameRemote.book.id);
            require(!sameRemote.book.id.equals(first.book.id) && !sameRemote.book.id.equals(otherBook.book.id));
            store.remove(store.find(first.book.id));
            cleanup.remove(first.book.id);
            require(!store.sourceComicChapters(source.id, workId).containsKey(chapter.id));
        } finally {
            for (String id : cleanup) {
                BookStore.Book book = store.find(id);
                if (book != null) store.remove(book);
            }
        }
    }

    private android.app.Activity launchComic(android.content.Context app, String bookId) {
        var monitor = addMonitor(ComicActivity.class.getName(), null, false);
        try {
            app.startActivity(new android.content.Intent(app, ComicActivity.class)
                    .putExtra("bookId", bookId).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            var activity = monitor.waitForActivityWithTimeout(8000);
            if (activity == null) throw new AssertionError("ComicActivity did not launch within 8 seconds");
            return activity;
        } finally { removeMonitor(monitor); }
    }

    private void verifyComicReaderRecovery(BookStore store, BookStore.Book book) throws Exception {
        var app = getTargetContext();
        var uri = store.comicUri(book);
        String key = org.openleaf.reader.core.ComicChapters.stableId("cbz-v2:" + uri);
        var directory = new java.io.File(app.getCacheDir(), org.openleaf.reader.core.ChapterCache.dirName(key));
        require(directory.mkdir());
        var first = new java.io.File(directory, "000000.img");
        java.nio.file.Files.write(first.toPath(), solidPng(android.graphics.Color.RED));
        android.app.Activity reader = launchComic(app, book.id);
        try {
            long deadline = android.os.SystemClock.uptimeMillis() + 8000;
            while (!org.openleaf.reader.core.ComicCacheFiles.publishedAs(directory, false)
                    && android.os.SystemClock.uptimeMillis() < deadline) android.os.SystemClock.sleep(30);
            require(org.openleaf.reader.core.ComicCacheFiles.publishedAs(directory, false));
            require(org.openleaf.reader.core.ComicCacheFiles.completePages(directory, 2) != null);
            var image = android.graphics.BitmapFactory.decodeFile(first.getAbsolutePath());
            try { require(image != null && image.getPixel(0, 0) == android.graphics.Color.BLUE); }
            finally { if (image != null) image.recycle(); }
            waitForIdleSync();
            require(app.getSharedPreferences("reader", 0).getLong("opened_" + book.id, 0) > 0);
        } finally {
            runOnMainSync(reader::finish);
            waitForIdleSync();
        }
        var sentinel = new java.io.File(directory, "reuse-proof");
        java.nio.file.Files.write(sentinel.toPath(), new byte[]{1});
        android.app.Activity reopen = launchComic(app, book.id);
        try {
            waitForIdleSync();
            require(sentinel.isFile());
            require(org.openleaf.reader.core.ComicCacheFiles.completePages(directory, 2) != null);
        } finally {
            runOnMainSync(reopen::finish);
            waitForIdleSync();
            var children = directory.listFiles();
            if (children != null) for (var child : children) child.delete();
            directory.delete();
        }
    }

    private void comicMetadata() throws Exception {
        android.content.Context app = getTargetContext().getApplicationContext();
        require(app.getPackageName().endsWith(".localreaderqa"));
        java.io.File downloads = new java.io.File(app.getFilesDir(), "downloads");
        require(downloads.isDirectory() || downloads.mkdirs());
        BookStore store = new BookStore(app);
        BookMetadataStore metadata = new BookMetadataStore(app);
        for (boolean valid : new boolean[]{true, false}) {
            String fallback = "QA metadata " + UUID.randomUUID();
            java.io.File archive = new java.io.File(downloads, fallback + ".cbz");
            BookStore.ImportResult first = null;
            try {
                try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(archive))) {
                    putZip(zip, "10.png", solidPng(android.graphics.Color.GREEN));
                    putZip(zip, "2.png", solidPng(android.graphics.Color.BLUE));
                    if (valid) {
                        putZip(zip, "cover.png", solidPng(android.graphics.Color.RED));
                        putZip(zip, "metadata.json", "{}".getBytes(StandardCharsets.UTF_8));
                    }
                    String xml = "<ComicInfo><Title>漫画 &amp; 星</Title><Writer>作者</Writer><Series>星海</Series>"
                            + "<Volume>2</Volume><Summary>简介</Summary></ComicInfo>";
                    putZip(zip, "ComicInfo.xml", (valid ? xml : xml + "<bad>").getBytes(StandardCharsets.UTF_8));
                    putZip(zip, "fixture.txt", fallback.getBytes(StandardCharsets.UTF_8));
                }
                first = store.importDownloadedBook(archive, new CancellationSignal());
                require(!first.duplicate && first.book.title.equals(valid ? "漫画 & 星" : fallback));
                String id = first.book.id;
                BookMetadataStore.Info info = metadata.get(id);
                require(info.author.equals(valid ? "作者" : ""));
                require(info.description.equals(valid ? "系列：星海 · 卷号：2\n\n简介" : ""));
                android.graphics.Bitmap thumb = android.graphics.BitmapFactory.decodeFile(CoverFiles.file(app, info.coverName).getPath());
                require(thumb != null);
                try {
                    int pixel = thumb.getPixel(0, 0);
                    require(valid ? android.graphics.Color.red(pixel) > 200 : android.graphics.Color.blue(pixel) > 200);
                } finally { thumb.recycle(); }
                metadata.save(id, "Edited title", "Edited author", "Edited summary", "", info.coverName,
                        false, Collections.emptyList(), false, null);
                BookStore.ImportResult retry = store.importDownloadedBook(archive, new CancellationSignal());
                require(retry.duplicate && id.equals(retry.book.id) && retry.book.title.equals("Edited title"));
                require(metadata.get(id).author.equals("Edited author") && metadata.get(id).description.equals("Edited summary"));
            } finally {
                if (first != null && !first.duplicate) store.remove(first.book);
                archive.delete();
            }
        }
    }
    private static void putZip(java.util.zip.ZipOutputStream zip, String name, byte[] data) throws Exception {
        zip.putNextEntry(new java.util.zip.ZipEntry(name)); zip.write(data); zip.closeEntry();
    }
    private static byte[] solidPng(int color) throws Exception {
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(16,16,android.graphics.Bitmap.Config.ARGB_8888);
        try (java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            bitmap.eraseColor(color);
            require(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));
            return out.toByteArray();
        } finally { bitmap.recycle(); }
    }
    private static void searchPageTransitions() throws Exception {
        var requests = new ArrayList<String>();
        MediaSourceClient.Source source = new MediaSourceClient.Source(source("music"));
        MediaSourceClient fake = new MediaSourceClient((url, limit, signal) -> {
            requests.add(url);
            if (requests.size() == 2) throw new java.io.IOException("offline");
            String response = url.endsWith("page=1")
                    ? "{\"items\":[{\"id\":\"b/7\",\"title\":\"归途\"}],\"hasMore\":true}"
                    : "{\"items\":[{\"id\":\"b/8\",\"title\":\"归途·续\"}],\"hasMore\":false}";
            return response.getBytes(StandardCharsets.UTF_8);
        });
        var result = new MediaSourceActivity.SearchResult();
        result.begin(1);
        result.accept(fake.searchPage(source, "归途", result.requestedPage, null));
        require(result.page == 1 && "yes".equals(result.next) && "b/7".equals(result.items.get(0).id));
        result.begin(2);
        try {
            fake.searchPage(source, "归途", result.requestedPage, null);
            throw new AssertionError("page 2 should fail once");
        } catch (java.io.IOException error) { result.error = error.getMessage(); }
        require(result.page == 1 && result.requestedPage == 2 && "b/7".equals(result.items.get(0).id));
        result.begin(result.requestedPage);
        result.accept(fake.searchPage(source, "归途", result.requestedPage, null));
        require(requests.size() == 3 && requests.get(1).equals(requests.get(2)) && requests.get(2).endsWith("page=2"));
        require(result.page == 2 && result.error == null && "no".equals(result.next) && "b/8".equals(result.items.get(0).id));
        result.begin(1);
        result.accept(fake.searchPage(source, "归途", result.requestedPage, null));
        require(result.page == 1 && "b/7".equals(result.items.get(0).id));
    }

    private static void probeUnknownPage() throws Exception {
        var source = new MediaSourceClient.Source(source("video"));
        for (String second : new String[]{"[]", "[{\"id\":\"B\",\"title\":\"改名\"},{\"id\":\"a\",\"title\":\"改名\"}]",
                "[{\"id\":\"b\",\"title\":\"归途\"}]"}) {
            MediaSourceClient fake = new MediaSourceClient((url, limit, signal) -> {
                String items = url.endsWith("page=1") ? "[{\"id\":\"a\",\"title\":\"归途\"},{\"id\":\"B\",\"title\":\"续\"}]" : second;
                return ("{\"items\":" + items + "}").getBytes(StandardCharsets.UTF_8);
            });
            var result = new MediaSourceActivity.SearchResult();
            result.begin(1);
            result.accept(fake.searchPage(source, "归途", 1, null));
            require("unknown".equals(result.next));
            result.begin(2);
            result.accept(fake.searchPage(source, "归途", 2, null));
            if (second.contains("\"b\"")) require(result.page == 2 && "b".equals(result.items.get(0).id));
            else require(result.page == 1 && "no".equals(result.next) && result.items.size() == 2 && result.exhausted);
        }
    }
    private volatile MediaSourceClient exploreClient;
    @Override public void callActivityOnCreate(android.app.Activity screen,Bundle state){
        if(exploreClient!=null && screen instanceof MediaSourceActivity){
            try {
                var client=MediaSourceActivity.class.getDeclaredField("client");
                client.setAccessible(true);
                client.set(screen,exploreClient);
            }catch(ReflectiveOperationException e){throw new AssertionError(e);}
        }
        super.callActivityOnCreate(screen,state);
    }
    private void onMain(Check assertion)throws Exception{
        var task=new java.util.concurrent.FutureTask<Void>(()->{assertion.run();return null;});
        runOnMainSync(task);
        task.get();
    }
    private MediaSourceActivity recreate(MediaSourceActivity activity)throws Exception{
        var monitor=addMonitor(MediaSourceActivity.class.getName(),null,false);
        try{
            runOnMainSync(activity::recreate);
            var restored=(MediaSourceActivity)waitForMonitorWithTimeout(monitor,8000);
            require(restored!=null && restored!=activity);
            waitForIdleSync();
            return restored;
        }finally{removeMonitor(monitor);}
    }
    private void inspectSelection(MediaSourceActivity screen,String source,String id)throws Exception{
        onMain(()->{
            var selected=(MediaSourceClient.Source)field(screen,"selectedSource");
            var item=(MediaSourceClient.Item)field(screen,"selectedItem");
            var status=(android.widget.TextView)field(screen,"status");
            if(source==null){
                require(selected==null && item==null && status.getText().toString().contains("已失效"));
                return;
            }
            require(selected!=null && source.equals(selected.id));
            if(id==null){ require(item==null); return; }
            require(item!=null && id.equals(item.id) && "归途".equals(item.title));
            var body=(android.widget.LinearLayout)field(screen,"body");
            require(status.getText().toString().contains(source));
            require("播放".contentEquals(((android.widget.Button)body.getChildAt(1)).getText()));
        });
    }
    private void verifyItemRoute(String kind,String source,String id,boolean valid)throws Exception{
        var app=getTargetContext();
        var requests=new java.util.concurrent.LinkedBlockingQueue<String>();
        exploreClient=new MediaSourceClient((url,limit,signal)->{
            requests.add(url);
            if(url.contains("/search?")) return "{\"items\":[],\"hasMore\":false}".getBytes(StandardCharsets.UTF_8);
            throw new java.io.IOException("HTTP 404"); // Exercise retry without starting an external player.
        });
        var intent=MediaSourceActivity.onlineItemIntent(app,kind,source,id,"归途");
        MediaSourceActivity screen=(MediaSourceActivity)ReaderDeviceTestSupport.start(this,intent);
        try{
            waitForIdleSync();
            inspectSelection(screen,valid?source:null,id);
            screen=recreate(screen);
            inspectSelection(screen,valid?source:null,id);
            require(requests.isEmpty());
            if(!valid)return;
            MediaSourceActivity restored=screen;
            onMain(()->{
                var body=(android.widget.LinearLayout)field(restored,"body");
                require(body.getChildAt(1).performClick());
            });
            String stream=requests.poll(5,java.util.concurrent.TimeUnit.SECONDS);
            require(("https://adapter.example/"+source+"/stream?id="+id.replace("/","%2F")).equals(stream));
            onMain(()->{
                var query=(android.widget.EditText)field(restored,"query");
                query.setText("归途");
                query.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            });
            String search=requests.poll(5,java.util.concurrent.TimeUnit.SECONDS);
            require(search!=null && search.startsWith("https://adapter.example/"+source+"/search?"));
            screen=recreate(screen);
            inspectSelection(screen,source,null);
            require(requests.isEmpty());
        }finally{runOnMainSync(screen::finish);waitForIdleSync();}
    }
    private void exploreItemRoutes()throws Exception{
        var app=getTargetContext();
        require("org.openleaf.reader.localreaderqa".equals(app.getPackageName()));
        ReaderDeviceTestSupport.foreground(this);
        var prefs=app.getSharedPreferences("media_sources",0);
        String previous=prefs.getString("pack",null);
        var fixtures=new ArrayList<MediaSourceClient.Source>();
        for(String kind:Arrays.asList("music","video"))for(String letter:Arrays.asList("A","B")){
            String name=kind+"-"+letter;
            fixtures.add(new MediaSourceClient.Source(source(kind).put("id",name).put("name",name)
                    .put("baseUrl","https://adapter.example/"+name+"/")));
        }
        try{
            require(prefs.edit().putString("pack",MediaSourceClient.pack(fixtures)).commit());
            for(String kind:Arrays.asList("music","video")){
                verifyItemRoute(kind,kind+"-B","b/7",true);
                verifyItemRoute(kind,kind+"-B","7",true);
            }
            verifyItemRoute("music","music-missing","7",false);
            verifyItemRoute("video","music-B","7",false);
            verifyItemRoute("video","video-B",null,false);
            verifyItemRoute("music",null,"7",false);
        }finally{
            exploreClient=null;
            var restore=prefs.edit();
            if(previous==null)restore.remove("pack");else restore.putString("pack",previous);
            require(restore.commit());
        }
    }
    private boolean subtitleProbe, comicUiProbe, exploreProbe;
    @Override public void onCreate(Bundle arguments){
        super.onCreate(arguments);
        subtitleProbe=arguments!=null&&"true".equals(arguments.getString("subtitleProbe"));
        comicUiProbe=arguments!=null&&"true".equals(arguments.getString("comicUiProbe"));
        exploreProbe=arguments!=null&&"true".equals(arguments.getString("exploreProbe"));
        start();
    }
    @Override public void onStart(){Bundle result=new Bundle();try{
        check("page 2 failure keeps page 1 and retries only page 2", MediaSourceInstrumentation::searchPageTransitions);
        check("unknown page stops on empty or repeated IDs, preserving case", MediaSourceInstrumentation::probeUnknownPage);
        if(exploreProbe)check("isolated selected media item, manual stream and recreation",this::exploreItemRoutes);
        if(subtitleProbe)check("real local video keeps position and stays paused on subtitle attach",this::videoSubtitleContinuity);
        MediaSourceClient.Source comic=new MediaSourceClient.Source(source("comics"));MediaSourceClient.Source music=new MediaSourceClient.Source(source("music"));
        if (getTargetContext().getPackageName().endsWith(".localreaderqa")) {
            check("comic metadata import, cover fallback and manual edits survive duplicate import", this::comicMetadata);
            check("source chapter offline CBZ, shelf cover, duplicate and cancellation", () -> comicCache(comic));
            check("source identity: zero-request hit, isolation, safe refresh and recovery", () -> comicIdentity(comic));
        }
        ArrayList<String> requests=new ArrayList<>();
        MediaSourceClient fake=new MediaSourceClient((url,limit,signal)->{if(signal!=null)signal.throwIfCanceled();requests.add(url);String json;if(url.contains("/search?")){if(url.endsWith("page=2"))json="{\"items\":[],\"hasMore\":false}";else json="{\"items\":[{\"id\":\"comic/1\",\"title\":\"合成漫画\",\"author\":\"Fixture\"}],\"hasMore\":true}";}else if(url.contains("/detail?"))json="{\"title\":\"合成漫画\",\"description\":\"原创测试\",\"chapters\":[{\"id\":\"comic/1/chapter/2\",\"title\":\"第二章\"}]}";else if(url.contains("/pages?"))json="{\"pages\":[\"../images/page-1.png\",{\"url\":\"https://cdn.example/page-2.png\"}]}";else if(url.contains("/stream?"))json="{\"url\":\"https://media.example/test.wav\"}";else throw new java.io.IOException("Unexpected fixture route");return json.getBytes(StandardCharsets.UTF_8);});
        check("music/comic source pack roundtrip",()->{List<MediaSourceClient.Source> restored=MediaSourceClient.parsePack(MediaSourceClient.pack(Arrays.asList(comic,music)));require(restored.size()==2&&restored.get(1).kind.equals("music")&&restored.get(0).pages.equals(comic.pages));});
        check("video source pack and explicit playback routing",()->{
            JSONObject definition=source("video");definition.remove("detail");definition.remove("pages");
            MediaSourceClient.Source video=new MediaSourceClient.Source(definition);
            List<MediaSourceClient.Source> restored=MediaSourceClient.parsePack(MediaSourceClient.pack(Arrays.asList(comic,music,video)));
            require(restored.size()==3&&restored.get(2).kind.equals("video"));
            String address="https://media.example/watch?id=1";
            MediaSourceClient typed=new MediaSourceClient((u,l,s)->new JSONObject().put("url",address).toString().getBytes(StandardCharsets.UTF_8));
            require(restored.get(2).opensVideo(typed.stream(restored.get(2),"v/1",null))&&!music.opensVideo(address));
            require(music.opensVideo("https://media.example/CLIP.MP4?token=1#t=2"));
            require(MediaSourceClient.directVideoExtension(address)==null&&MediaSourceClient.directVideoExtension("https://media.example/live.m3u8")==null);
            definition.remove("stream");rejects(()->new MediaSourceClient.Source(definition));
        });
        check("search request encodes query and IDs without injection",()->{List<MediaSourceClient.Item> items=fake.search(comic,"中文 &?/#",1,new CancellationSignal());require(items.size()==1&&items.get(0).id.equals("comic/1"));require(requests.get(requests.size()-1).contains("q=%E4%B8%AD%E6%96%87%20%26%3F%2F%23&page=1"));});
        check("pagination changes HTTP request and reads empty last page",()->{require(fake.search(comic,"test",2,null).isEmpty());require(requests.get(requests.size()-1).endsWith("page=2"));});
        check("comic search to detail to chapter pages pipeline",()->{MediaSourceClient.Item item=fake.search(comic,"test",1,null).get(0);MediaSourceClient.Detail detail=fake.detail(comic,item.id,null);require(detail.chapters.size()==1);List<String> urls=fake.pages(comic,detail.chapters.get(0).id,null);require(urls.get(0).equals("https://adapter.example/images/page-1.png")&&urls.get(1).equals("https://cdn.example/page-2.png"));require(requests.get(requests.size()-1).endsWith("id=comic%2F1%2Fchapter%2F2"));});
        check("music search to stream resolution pipeline",()->{MediaSourceClient.Item item=fake.search(music,"test",1,null).get(0);require(fake.stream(music,item.id,null).equals("https://media.example/test.wav"));});
        check("cancelled request never reaches fixture service",()->{CancellationSignal cancel=new CancellationSignal();cancel.cancel();int before=requests.size();rejects(()->fake.search(comic,"test",1,cancel));require(before==requests.size());});
        check("transport errors propagate for UI retry",()->{MediaSourceClient failed=new MediaSourceClient((u,l,s)->{throw new java.io.IOException("offline");});rejects(()->failed.search(music,"x",1,null));});
        check("oversized JSON rejected even with custom transport",()->{MediaSourceClient huge=new MediaSourceClient((u,l,s)->new byte[MediaSourceClient.MAX_JSON+1]);rejects(()->huge.search(comic,"x",1,null));});
        check("API templates cannot escape configured origin",()->{rejects(()->new MediaSourceClient.Source(source("music").put("search","https://other.example/search?q={query}")));rejects(()->new MediaSourceClient.Source(source("music").put("stream","http://adapter.example/play")));});
        check("HTTP and script image URLs rejected",()->{rejects(()->MediaSourceClient.pageUrls(new JSONObject("{\"pages\":[\"http://unsafe.example/p.png\"]}"),comic.base));rejects(()->MediaSourceClient.pageUrls(new JSONObject("{\"pages\":[\"javascript:alert(1)\"]}"),comic.base));});
        check("invalid media URL rejected after stream resolution",()->{MediaSourceClient invalid=new MediaSourceClient((u,l,s)->"{\"url\":\"file:///sdcard/a.mp3\"}".getBytes(StandardCharsets.UTF_8));rejects(()->invalid.stream(music,"1",null));});
        check("unsupported scripts and duplicate IDs rejected before import",()->{rejects(()->MediaSourceClient.parsePack("class Source {}"));JSONObject pack=new JSONObject(MediaSourceClient.pack(Arrays.asList(music,music)));rejects(()->MediaSourceClient.parsePack(pack.toString()));});
        check("result and chapter limits enforced",()->{JSONArray many=new JSONArray();for(int i=0;i<501;i++)many.put(new JSONObject().put("id",""+i).put("title","x"));rejects(()->MediaSourceClient.items(new JSONObject().put("items",many)));rejects(()->MediaSourceClient.pageUrls(new JSONObject("{\"pages\":[]}"),comic.base));});
        check("player local PCM prepare/pause/seek/release",()->{java.io.File audio=new java.io.File(getTargetContext().getCacheDir(),"media-source-fixture.wav");try{writeWave(audio);android.media.MediaPlayer player=new android.media.MediaPlayer();try{player.setDataSource(audio.getAbsolutePath());player.prepare();require(player.getDuration()>0);player.start();player.pause();player.seekTo(20);player.stop();}finally{player.release();}}finally{audio.delete();}});
        check("Media3 pause clears play intent before rendering", () -> {
            var verified = new java.util.concurrent.atomic.AtomicBoolean();
            runOnMainSync(() -> {
                OpenLeafPlayer player = new OpenLeafPlayer(getTargetContext());
                try {
                    player.play();
                    boolean waiting = player.wantsPlayback() && !player.isPlaying();
                    player.pause();
                    verified.set(waiting && !player.wantsPlayback() && !player.isPlaying());
                } finally { player.release(); }
            });
            require(verified.get());
        });
        result.putString("stream","\nPASS: "+passed+" media source checks\n"+report);finish(-1,result);
    }catch(Throwable error){result.putString("stream","\nFAIL after "+passed+" checks\n"+report+android.util.Log.getStackTraceString(error));finish(0,result);}}
    private static void writeWave(java.io.File target)throws Exception{int samples=8000;java.nio.ByteBuffer b=java.nio.ByteBuffer.allocate(44+samples*2).order(java.nio.ByteOrder.LITTLE_ENDIAN);b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36+samples*2).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(16000).putShort((short)2).putShort((short)16).put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples*2);for(int i=0;i<samples;i++)b.putShort((short)0);try(java.io.FileOutputStream out=new java.io.FileOutputStream(target)){out.write(b.array());}}
}
