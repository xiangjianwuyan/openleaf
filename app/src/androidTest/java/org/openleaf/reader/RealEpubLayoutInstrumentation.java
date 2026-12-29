package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.webkit.WebView;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Optional local-sample QA runner. The copyrighted input is never shipped in source or APK. */
public final class RealEpubLayoutInstrumentation extends Instrumentation {
    private Bundle arguments;
    private Context target;
    private EpubActivity activity;
    private BookStore store;
    private BookStore.Book book;
    private File providerFile;
    private SharedPreferences prefs;
    private Map<String, ?> saved;
    private final StringBuilder report = new StringBuilder();
    private boolean verify;
    private String mode;
    private int completedChapters;
    @Override public void onCreate(Bundle args) { super.onCreate(args); arguments = args; start(); }
    @Override public void onStart() {
        int failed = 0;
        try {
            target = getTargetContext();
            require(target.getPackageName().equals("org.openleaf.reader.localreaderqa"), "QA target required");
            mode = "before".equals(arguments.getString("mode")) ? "before" : "after";
            verify = Boolean.parseBoolean(arguments.getString("verify", "true"));
            ReaderDeviceTestSupport.foreground(this);
            prefs = target.getSharedPreferences("reader", Context.MODE_PRIVATE);
            saved = new HashMap<>(prefs.getAll());
            String inputName = arguments.getString("inputName", "epub-layout-input-20261204.epub");
            require(inputName.matches("[a-zA-Z0-9-]{1,80}\\.epub"), "QA input is a simple EPUB basename");
            File input = new File(Boolean.parseBoolean(arguments.getString("privateInput", "false"))
                    ? target.getFilesDir() : target.getExternalFilesDir(null), inputName);
            require(input.isFile(), "explicit local sample is staged");
            String inputHash = sha256(input);
            String expectedHash = arguments.getString("sha256", "");
            require(expectedHash.isEmpty() || inputHash.equals(expectedHash), "staged EPUB matches the requested file");
            store = new BookStore(target);
            BookStore.Book readingBook = findByHash(inputHash);
            if (readingBook == null) {
                String document = "real-layout-" + UUID.randomUUID() + "/sample.epub";
                providerFile = BulkFixtureProvider.fixtureFile(target, document);
                require(providerFile.getParentFile().isDirectory() || providerFile.getParentFile().mkdirs(), "provider folder");
                Files.copy(input.toPath(), providerFile.toPath());
                Set<String> old = new HashSet<>();
                for (BookStore.Book item : store.all()) old.add(item.id);
                Uri uri = DocumentsContract.buildDocumentUri(target.getPackageName() + ".debugfixtures", document);
                BookStore.Book imported = store.importUri(uri);
                require(imported != null && !old.contains(imported.id), "sample import owns a new book");
                book = readingBook = imported;
                log("INPUT fresh QA import");
            } else {
                require(Boolean.parseBoolean(arguments.getString("reuseExact", "false")),
                        "sample exists; use a clean QA library or explicitly reuse the unchanged exact book");
                try (BookAccess access = store.open(readingBook)) {
                    require(inputHash.equals(sha256(access.file)), "existing QA book bytes match supplied sample");
                }
                log("INPUT reused existing verified QA sample; no import or deletion");
            }
            String id = readingBook.id;
            require(prefs.edit().putInt("fontSize", 22).putInt("theme", 0).putBoolean("themeFollowSystem", false)
                    .putBoolean("readerEinkMode", false).putBoolean("epub_paged", true).putInt("epubPageMotion", 0)
                    .putBoolean("epubBookCss_" + id, true).putBoolean("epubOriginalLayout_" + id, false)
                    .putInt("epub_chapter_" + id, 0).putInt("epub_scroll_" + id, 0).putInt("epub_page_" + id, 0)
                    .remove("epubCfi_" + id)
                    .putInt("epub_layout_line_" + id, 1).putInt("epub_layout_paragraph_" + id, 1)
                    .putInt("epub_layout_margin_" + id, 1).commit(), "prepare QA reader preferences");
            long startedAt = SystemClock.elapsedRealtime();
            activity = (EpubActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(target, EpubActivity.class).putExtra("bookId", id).putExtra("title", readingBook.title)
                            .putExtra("qaOpenTrace", Boolean.parseBoolean(arguments.getString("openOnly", "false")))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            awaitPage();
            require(main(() -> field("pageError").get(activity) == null), "first chapter rendered without error");
            log("OPEN first-page-ready-ms=" + (SystemClock.elapsedRealtime() - startedAt));
            if (Boolean.parseBoolean(arguments.getString("openOnly", "false"))) {
                try {
                    Method stages = activity.getClass().getDeclaredMethod("qaOpenStages");
                    stages.setAccessible(true);
                    log("OPEN stages-ms=" + stages.invoke(activity));
                } catch (NoSuchMethodException baseline) { /* Original APK has no stage trace. */ }
                return;
            }
            checkChapter(0, "cover", 22);
            checkChapter(1, "credits", 22);
            checkChapter(2, "intro", 22);
            checkChapter(3, "image-cover", 22);
            checkChapter(4, "volume-before", 22);
            checkChapter(5, "volume", 22);
            checkChapter(6, "volume-after", 22);
            checkChapter(7, "title", 22);
            main(() -> { field("font").setInt(activity, 14); return null; });
            checkChapter(7, "title", 14);
            checkChapter(5, "volume", 14);
            checkChapter(2, "intro", 14);
            log("RESULT completed=" + completedChapters + " chapter-font combinations failed=0 verify=" + verify);
        } catch (Throwable error) {
            failed++; log("FAIL " + error); for (StackTraceElement frame : error.getStackTrace()) log("  " + frame);
        } finally {
            try {
                if (activity != null) {
                    main(() -> { activity.finish(); return null; });
                    long end = SystemClock.uptimeMillis() + 15000;
                    while (!main(activity::isDestroyed) && SystemClock.uptimeMillis() < end) SystemClock.sleep(60);
                    require(main(activity::isDestroyed), "reader destroyed before cleanup");
                    Object worker = field("worker").get(activity);
                    if (worker instanceof ExecutorService) require(((ExecutorService) worker).awaitTermination(20, TimeUnit.SECONDS), "reader worker stopped");
                }
            } catch (Throwable error) { failed++; log("CLEANUP ACTIVITY FAIL " + error); }
            try { if (book != null) store.remove(book); }
            catch (Throwable error) { failed++; log("CLEANUP BOOK FAIL " + error); }
            try { if (providerFile != null && providerFile.exists()) require(providerFile.delete(), "owned provider file removed"); }
            catch (Throwable error) { failed++; log("CLEANUP PROVIDER FAIL " + error); }
            try { if (saved != null) restore(); }
            catch (Throwable error) { failed++; log("CLEANUP PREFS FAIL " + error); }
            Bundle result = new Bundle(); result.putString("stream", report.toString()); result.putInt("failed", failed);
            finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }
    private BookStore.Book findByHash(String hash) throws Exception {
        java.lang.reflect.Field helper = BookStore.class.getDeclaredField("helper"); helper.setAccessible(true);
        android.database.sqlite.SQLiteDatabase db = ((android.database.sqlite.SQLiteOpenHelper) helper.get(store)).getReadableDatabase();
        Method find = BookStore.class.getDeclaredMethod("findByHash", android.database.sqlite.SQLiteDatabase.class, String.class);
        find.setAccessible(true); return (BookStore.Book) find.invoke(null, db, hash);
    }
    private static String sha256(File file) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream input = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[65536]; int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }

    private void checkChapter(int chapter, String label, int font) throws Exception {
        main(() -> { Method m = EpubActivity.class.getDeclaredMethod("load", int.class, int.class);
            m.setAccessible(true); m.invoke(activity, chapter, 0); return null; });
        awaitPage();
        measurePage(label, font);
        if (label.equals("intro") && Integer.parseInt(js("window.__openleafReader.count()")) > 1) {
            main(() -> { Method turn = EpubActivity.class.getDeclaredMethod("turnPage", int.class);
                turn.setAccessible(true); turn.invoke(activity, 1); return null; });
            awaitPage();
            measurePage(label + "-second", font);
        }
        completedChapters++;
    }
    private void measurePage(String label, int font) throws Exception {
        JSONObject metrics = new JSONObject(new org.json.JSONTokener(js("""
            (function(){
              var b=document.querySelector('#epub-content .epub-body'), c=document.getElementById('epub-content');
              if(!b)return JSON.stringify({missing:true});
              var s=getComputedStyle(b), rs=Array.from(b.getClientRects()), r=rs.find(function(x){return x.right>0&&x.left<document.documentElement.clientWidth})||rs[0]||b.getBoundingClientRect(), cr=c.getClientRects()[0]||c.getBoundingClientRect();
              var h=b.querySelector('h1,h2,h3'), hr=h?h.getBoundingClientRect():null;
              var backgrounds=Array.from(b.querySelectorAll('*')).map(function(e){return getComputedStyle(e).backgroundImage}).filter(function(x){return x!=='none'});
              var img=b.querySelector('img[data-epub-page-image]'), ir=img?img.getBoundingClientRect():null;
              return JSON.stringify({coverFits:!!(ir&&img.complete&&img.naturalWidth>0&&ir.width>0&&ir.height>0&&ir.top>=-1&&ir.left>=-1&&ir.bottom<=innerHeight+1&&ir.right<=innerWidth+1), bodyBackground:s.backgroundImage, attachment:s.backgroundAttachment, position:s.backgroundPosition, bodyHeight:r.height, vw:document.documentElement.clientWidth, vh:document.documentElement.clientHeight, left:r.left,right:r.right,width:r.width,
                scrollX:scrollX,contentLeft:cr.left,contentRight:cr.right,marginLeft:s.marginLeft,marginRight:s.marginRight,
                borderLeft:s.borderLeftWidth,borderRight:s.borderRightWidth,borderImage:s.borderImageSource,
                innerWidth:r.width-parseFloat(s.borderLeftWidth)-parseFloat(s.borderRightWidth)-parseFloat(s.paddingLeft)-parseFloat(s.paddingRight),
                headingWidth:hr?hr.width:0,headingHeight:hr?hr.height:0,backgrounds:backgrounds});
            })()
            """)).nextValue().toString());
        log(label + " font=" + font + " " + metrics);
        boolean credits = label.equals("credits");
        if (verify && credits) {
            require(!metrics.optBoolean("missing") && !"none".equals(metrics.getString("bodyBackground")),
                    "credits illustration background retained");
            verifyCreditsIllustration();
        }
        boolean volume = label.equals("volume");
        if (verify && volume && !mode.equals("before")) verifyVolumeTitle();
        if (verify && (credits || volume)) {
            CountDownLatch frame = new CountDownLatch(1);
            main(() -> {
                ((WebView) field("web").get(activity)).postVisualStateCallback(0, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long id) { frame.countDown(); }
                });
                return null;
            });
            require(frame.await(5, TimeUnit.SECONDS), "fitted credits background ready to draw");
        }
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "device screenshot");
        try (FileOutputStream out = new FileOutputStream(new File(target.getFilesDir(), "qa-layout-" + mode + "-" + label + "-" + font + ".png"))) {
            require(screenshot.compress(Bitmap.CompressFormat.PNG, 100, out), "save screenshot");
        } finally { screenshot.recycle(); }
        if (!verify) return;
        require(!metrics.optBoolean("missing"), "sanitized body present");
        if (label.equals("cover") || label.equals("image-cover")) {
            require("true".equals(js("(function(){var i=document.querySelector('img[data-epub-preview]');return !!i&&i.complete&&i.naturalWidth>0;})()")),
                    "cover image decoded");
            require(main(() -> field("imagePage").getBoolean(activity)
                    && ((android.view.View) field("topSlot").get(activity)).getVisibility() == android.view.View.GONE
                    && ((android.view.View) field("bottomSlot").get(activity)).getVisibility() == android.view.View.GONE),
                    "pure image occupies both chrome slots");
            require("true".equals(js("(function(){var i=document.querySelector('img[data-epub-preview]'),r=i.getBoundingClientRect();return Math.abs(r.width-innerWidth)<1&&Math.abs(r.height-innerHeight)<1&&getComputedStyle(i).objectFit==='cover'&&window.__openleafReader.count()===1;})()")),
                    "cover fills WebView on exactly one page");
            return;
        }
        if (volume && !mode.equals("before")) return;
        require(!main(() -> field("imagePage").getBoolean(activity)), "mixed-content chapter retains regular layout");
        if (credits) return;
        require(metrics.getDouble("innerWidth") > metrics.getDouble("vw") * .45, "usable horizontal text width");
        require(Math.abs(metrics.getDouble("left") - (metrics.getDouble("vw") - metrics.getDouble("right"))) < 4,
                "chapter body centered within viewport");
        if (label.equals("title")) {
            require(!metrics.getString("borderImage").equals("none"), "decorative border image retained");
            require(metrics.getJSONArray("backgrounds").length() > 0, "central title illustration retained");
        }
    }
    private void verifyVolumeTitle() throws Exception {
        require(main(() -> field("volumeTitlePage").getBoolean(activity)
                && ((android.view.View) field("topSlot").get(activity)).getVisibility() == android.view.View.GONE
                && ((android.view.View) field("bottomSlot").get(activity)).getVisibility() == android.view.View.GONE),
                "volume title uses immersive layout");
        JSONObject result;
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            result = new JSONObject(new org.json.JSONTokener(js("""
                (function(){
                  var b=document.querySelector('#epub-content > .epub-body.sec1'), a=b.firstElementChild, h=a.firstElementChild;
                  var r=b.getBoundingClientRect(), hr=h.getBoundingClientRect();
                  var bs=getComputedStyle(b), fg=getComputedStyle(a,'::before'), sources=[bs.backgroundImage,fg.backgroundImage];
                  var prefix='url("https://epub.openleaf.invalid/image/';
                  if(!sources.every(s=>s.startsWith(prefix)&&s.endsWith('")'))||sources[0]===sources[1])
                    return JSON.stringify({error:'missing distinct internal background layers',sources:sources});
                  if(!window.__volumeQaImages)window.__volumeQaImages=sources.map(s=>{var i=new Image();i.src=s.slice(5,-2);return i;});
                  return JSON.stringify({decoded:window.__volumeQaImages.every(i=>i.complete&&i.naturalWidth>0),
                    width:r.width,height:r.height,vw:innerWidth,vh:innerHeight,
                    fills:Math.abs(r.left)<1&&Math.abs(r.top)<1&&Math.abs(r.width-innerWidth)<1&&Math.abs(r.height-innerHeight)<1,
                    heading:h.textContent.trim(), headingY:hr.top, artHeight:parseFloat(fg.height),
                    titleFits:hr.bottom<=innerHeight&&hr.top>=0&&hr.height>0,
                    foreground:fg.backgroundSize,background:bs.backgroundSize, pages:window.__openleafReader.count()});
                })()
                """)).nextValue().toString());
            if (result.optBoolean("decoded") || result.has("error")) break;
            SystemClock.sleep(60);
        } while (SystemClock.uptimeMillis() < deadline);
        log("volume art and title geometry " + result);
        require(result.optBoolean("decoded") && result.optBoolean("fills") && result.optBoolean("titleFits")
                && result.optInt("pages") == 1 && result.optDouble("artHeight") > result.optDouble("vh") * .35
                && "神龙物语 上".equals(result.optString("heading")) && "contain".equals(result.optString("foreground"))
                && "cover".equals(result.optString("background")), "volume fills one page with both layers and intact title: " + result);
    }

    private void verifyCreditsIllustration() throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5000;
        JSONObject art;
        do {
            String result = js("""
                (function(){
                  var body=document.querySelector('#epub-content .epub-body'), style=getComputedStyle(body);
                  var prefix='url("https://epub.openleaf.invalid/image/', source=style.backgroundImage;
                  if(!source.startsWith(prefix)||!source.endsWith('")')||!/^[0-9]{1,8}$/.test(source.slice(prefix.length,-2)))
                    return JSON.stringify({error:'unexpected background image: '+source});
                  var probe=window.__creditsQaImage;
                  if(!probe){
                    probe=new Image();
                    probe.onerror=function(){probe.failed=true;};
                    probe.src=source.slice(5,-2);
                    window.__creditsQaImage=probe;
                  }
                  if(probe.failed)return JSON.stringify({error:'background image could not be decoded'});
                  var size=style.backgroundSize.split(' '), position=style.backgroundPosition.split(' ');
                  if(!probe.naturalWidth||!probe.naturalHeight||!size[0].endsWith('px'))
                    return JSON.stringify({pending:true,size:style.backgroundSize,position:style.backgroundPosition});
                  var vw=document.documentElement.clientWidth,vh=document.documentElement.clientHeight;
                  var best=null, maxArea=0;
                  for(var rect of body.getClientRects()){
                    var left=Math.max(0,rect.left),top=Math.max(0,rect.top);
                    var right=Math.min(vw,rect.right),bottom=Math.min(vh,rect.bottom);
                    if(right<=left||bottom<=top)continue;
                    var area=(right-left)*(bottom-top);
                    if(area>maxArea){maxArea=area;best={left:left,top:top,right:right,bottom:bottom};}
                  }
                  var w=parseFloat(size[0]),x=parseFloat(position[0]),y=parseFloat(position[1]);
                  var height=w*probe.naturalHeight/probe.naturalWidth;
                  return JSON.stringify({clip:best, vw:vw,vh:vh,x:x,y:y,w:w,h:height,
                    autoHeight:size.length===1||(size.length===2&&size[1]==='auto'),
                    pixelPosition:position.length===2&&position.every(function(v){return v.endsWith('px');}),
                    attachment:style.backgroundAttachment,repeat:style.backgroundRepeat});
                })()
                """);
            art = new JSONObject(new org.json.JSONTokener(result).nextValue().toString());
            if (!art.optBoolean("pending")) break;
            SystemClock.sleep(60);
        } while (SystemClock.uptimeMillis() < deadline);
        log("credits illustration geometry " + art);
        require(!art.has("error") && !art.optBoolean("pending"), "decoded and fitted credits background: " + art);
        require(art.getBoolean("autoHeight") && art.getBoolean("pixelPosition"), "credits preserve image proportions and resolve the anchor");
        require("fixed".equals(art.getString("attachment")) && "no-repeat".equals(art.getString("repeat")), "credits background painting mode retained");
        JSONObject clip = art.getJSONObject("clip");
        double x = art.getDouble("x"), y = art.getDouble("y");
        double w = art.getDouble("w"), h = art.getDouble("h");
        require(w > 0 && h > 0 && w <= art.getDouble("vw") * .55 + 1, "positive illustration size bounded by authored width");
        require(Math.abs(x - clip.getDouble("left")) < 1 && Math.abs(y + h - clip.getDouble("bottom")) < 1,
                "illustration is anchored to the visible fragment's bottom-left corner");
        require(y >= clip.getDouble("top") - 1 && x + w <= clip.getDouble("right") + 1
                && y + h <= art.getDouble("vh") + 1, "illustration fits inside the visible fragment and viewport");
    }

    private void awaitPage() throws Exception {
        long deadline = SystemClock.uptimeMillis() + 120000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (main(() -> field("pageReady").getBoolean(activity) && !field("turning").getBoolean(activity))) return;
            SystemClock.sleep(60);
        }
        throw new AssertionError("real EPUB page timeout");
    }
    private String js(String script) throws Exception {
        AtomicReference<String> value = new AtomicReference<>(); CountDownLatch done = new CountDownLatch(1);
        main(() -> { ((WebView) field("web").get(activity)).evaluateJavascript(script, result -> { value.set(result); done.countDown(); }); return null; });
        require(done.await(10, TimeUnit.SECONDS), "WebView metrics callback"); return value.get();
    }
    private Field field(String name) throws Exception { Field f = EpubActivity.class.getDeclaredField(name); f.setAccessible(true); return f; }
    private <T> T main(Callable<T> call) throws Exception {
        AtomicReference<T> value = new AtomicReference<>(); AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> { try { value.set(call.call()); } catch (Throwable error) { failure.set(error); } });
        if (failure.get() != null) throw new Exception(failure.get()); return value.get();
    }
    private void restore() {
        SharedPreferences.Editor e = prefs.edit().clear();
        for (Map.Entry<String, ?> item : saved.entrySet()) {
            String k = item.getKey(); Object v = item.getValue();
            if (v instanceof Boolean) e.putBoolean(k, (Boolean)v); else if (v instanceof Integer) e.putInt(k, (Integer)v);
            else if (v instanceof Long) e.putLong(k, (Long)v); else if (v instanceof Float) e.putFloat(k, (Float)v);
            else if (v instanceof String) e.putString(k, (String)v);
            else if (v instanceof Set<?>) { Set<String> values = new HashSet<>(); for (Object x : (Set<?>)v) values.add((String)x); e.putStringSet(k, values); }
        }
        require(e.commit(), "restore QA preferences");
    }
    private void log(String text) { report.append(text).append('\n'); Bundle b = new Bundle(); b.putString("stream", text + "\n"); sendStatus(0, b); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
