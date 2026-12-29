package org.openleaf.reader;

import android.app.*;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import org.openleaf.reader.core.StorageProvider.ConflictPolicy;

public final class LocalFilesInstrumentation extends Instrumentation {
    private LocalFilesActivity screen;
    private String root, authority;
    private File dir;
    private final ArrayList<String> passed = new ArrayList<>();
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private Field field(String key) throws Exception {
        Field f = LocalFilesActivity.class.getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }
    private Object get(String key) throws Exception { return field(key).get(screen); }
    private interface Action { void run() throws Exception; }
    private void ui(Action action) throws Exception {
        Exception[] error = new Exception[1];
        runOnMainSync(() -> { try { action.run(); } catch (Exception e) { error[0] = e; } });
        if (error[0] != null) throw error[0];
    }
    private void call(String name, Object... args) throws Exception {
        ui(() -> {
            Method method = LocalFilesActivity.class.getDeclaredMethod(name,
                    args.length == 0 ? new Class<?>[0] : new Class<?>[]{args[0].getClass()});
            method.setAccessible(true);
            method.invoke(screen, args);
        });
        long end = SystemClock.elapsedRealtime() + 15000;
        boolean[] busy = {true};
        while (busy[0]) {
            ui(() -> busy[0] = (boolean)get("busy"));
            if (SystemClock.elapsedRealtime() > end) throw new AssertionError(name + " timed out");
            if (busy[0]) SystemClock.sleep(30);
        }
    }
    private File file(String path) { return new File(dir, path); }
    private void put(String path,String text) throws Exception { Files.write(file(path).toPath(),text.getBytes("UTF-8")); }
    private boolean matches(String path,String text) throws Exception {
        return file(path).isFile() && Arrays.equals(Files.readAllBytes(file(path).toPath()), text.getBytes("UTF-8"));
    }
    private void check(String label,boolean ok) {
        if (!ok) throw new AssertionError(label + " dst=" + Arrays.toString(file("dst").list()));
        passed.add(label);
    }
    @SuppressWarnings("unchecked")
    private int paste(boolean move, ConflictPolicy policy, String... paths) throws Exception {
        List<Object> clip = (List<Object>)get("clipboard");
        ui(() -> {
            clip.clear();
            field("clipboardCut").set(screen,move);
            Constructor<?> ctor = Class.forName("org.openleaf.reader.LocalFilesActivity$ClipboardItem")
                    .getDeclaredConstructor(Uri.class,String.class,String.class,boolean.class);
            ctor.setAccessible(true);
            for (String path:paths) {
                Uri tree = DocumentsContract.buildTreeDocumentUri(authority,root+"/"+path.split("/")[0]);
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree,root+"/"+path);
                clip.add(ctor.newInstance(uri,file(path).getName(),"text/plain",!path.endsWith("readonly.txt")));
            }
        });
        call("executePaste",policy);
        return clip.size();
    }
    private Object entry(String name) throws Exception {
        for (Object e:(List<?>)get("directoryEntries")) {
            Field f=e.getClass().getDeclaredField("name"); f.setAccessible(true);
            if (name.equals(f.get(e))) return e;
        }
        throw new AssertionError("missing entry " + name);
    }
    private void tests() throws Exception {
        ui(() -> {
            field("tree").set(screen,DocumentsContract.buildTreeDocumentUri(authority,root));
            field("directoryId").set(screen,root+"/dst");
            field("directoryName").set(screen,"dst");
        });
        ConflictPolicy replace=ConflictPolicy.OVERWRITE;
        put("src/x.txt","new"); put("dst/x.txt","old");
        check("skip",paste(true,ConflictPolicy.SKIP,"src/x.txt")==1 && matches("dst/x.txt","old") && matches("src/x.txt","new"));
        paste(false,ConflictPolicy.AUTO_RENAME,"src/x.txt");
        check("rename", matches("dst/x.txt","old") && matches("src/x.txt","new") &&
                (matches("dst/x (1).txt","new") || matches("dst/x (2).txt","new")));
        check("overwrite",paste(false,replace,"src/x.txt")==1 && matches("dst/x.txt","new") && matches("src/x.txt","new"));
        check("alias",paste(true,replace,"dst/x.txt")==1 && matches("dst/x.txt","new"));
        put("src/A.txt","first"); put("src/a.txt","second");
        check("case",paste(true,replace,"src/A.txt","src/a.txt")==1 && matches("dst/A.txt","first") && matches("src/a.txt","second") && !file("src/A.txt").exists());
        put("src/fail.txt","src"); put("dst/fail.txt","old");
        check("rollback",paste(true,replace,"src/fail.txt")==1 && matches("src/fail.txt","src") && matches("dst/fail.txt","old") && file("dst").list((d,n)->n.endsWith(".bak")).length==0);
        put("src/corrupt.txt","correct");
        check("hash",paste(true,replace,"src/corrupt.txt")==1 && matches("src/corrupt.txt","correct") && !file("dst/corrupt.txt").exists());
        put("src/go.txt","go"); put("src/keep.txt","keep"); put("src/readonly.txt","ro");
        check("partial",paste(true,replace,"src/go.txt","src/keep.txt","src/readonly.txt")==2 && matches("dst/go.txt","go") && !file("src/go.txt").exists() && matches("src/keep.txt","keep") && matches("dst/keep.txt","keep") && matches("src/readonly.txt","ro") && !file("dst/readonly.txt").exists());
        try (ZipOutputStream out=new ZipOutputStream(new FileOutputStream(file("dst/demo.zip")))) {
            out.putNextEntry(new ZipEntry("leaf.txt")); out.write(65); out.closeEntry();
        }
        call("refresh"); call("openZipArchive",entry("demo.zip"));
        call("extractArchiveEntry",entry("leaf.txt"));
        check("zip",matches("dst/leaf.txt","A"));
        File staged = (File)get("activeArchiveTempFile");
        call("closeArchiveSession");
        check("zipCleanup", staged != null && !staged.exists() && get("activeArchive") == null);
    }
    @Override public void onStart() {
        Bundle result=new Bundle(); int code=Activity.RESULT_CANCELED;
        try {
            String pkg=getTargetContext().getPackageName();
            if (!pkg.equals("org.openleaf.reader.localreaderqa")) throw new AssertionError(pkg);
            root="qa-"+UUID.randomUUID().toString().replace("-",""); authority=pkg+".transferqa";
            dir=new File(getTargetContext().getCacheDir(),root);
            if (!file("src").mkdirs() || !file("dst").mkdir()) throw new IOException("fixture");
            screen=(LocalFilesActivity)startActivitySync(new Intent(getTargetContext(),LocalFilesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync(); tests(); code=Activity.RESULT_OK;
        } catch (Throwable e) { result.putString("failure",android.util.Log.getStackTraceString(e)); }
        finally {
            if (screen!=null) runOnMainSync(screen::finish);
            if (dir!=null && dir.isDirectory()) {
                try (java.util.stream.Stream<java.nio.file.Path> files=Files.walk(dir.toPath())) {
                    files.sorted(Comparator.reverseOrder()).forEach(p -> { if (!p.toFile().delete()) throw new IllegalStateException(p.toString()); });
                } catch (Exception e) { result.putString("cleanup",e.toString()); code=Activity.RESULT_CANCELED; }
            }
            result.putString("checks",passed.toString()); finish(code,result);
        }
    }
}
