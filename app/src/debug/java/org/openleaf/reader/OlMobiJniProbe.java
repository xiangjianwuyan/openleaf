package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.File;
import java.lang.reflect.Method;

public final class OlMobiJniProbe extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            result.putString("stream", "\n" + check(new File(getTargetContext().getCacheDir(), "qa-mobi-jni")));
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError | LinkageError failure) {
            result.putString("stream", "\n" + android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private static Method method(String name, Class<?>... parameters) throws Exception {
        Method m = MobiNative.class.getDeclaredMethod(name, parameters);
        m.setAccessible(true);
        return m;
    }

    private static String check(File directory) throws Exception {
        if (!MobiNative.loaded()) throw new AssertionError("packaged native library did not load");
        StringBuilder results = new StringBuilder();
        Method open = method("nativeOpen", String.class);
        Method close = method("nativeClose", long.class);
        Method body = method("nativeChapterText", long.class, int.class);
        Method toc = method("nativeToc", long.class);
        MobiNative.TocEntry[] zero = (MobiNative.TocEntry[]) toc.invoke(null, 0L);
        if (zero == null || zero.length != 0) throw new AssertionError("zero handle must return empty toc");
        String[] names = {"ncx", "cp1252", "unicode-uncompressed", "textread"};
        int[][] offsets = {{2, 34, 67, 101}, {0, 726}, {24, 856}, {}};
        String[] ncxLabels = {"Test chapter 1", "Test chapter 2", "Test subchapter 2-1", "Test subchapter 2-2"};
        for (int i = 0; i < names.length; i++) {
            long handle = (Long) open.invoke(null, new File(directory, "sample-" + names[i] + ".mobi").getAbsolutePath());
            if (handle == 0) throw new AssertionError("open failed: " + names[i]);
            try {
                String text = (String) body.invoke(null, handle, 0);
                MobiNative.TocEntry[] entries = (MobiNative.TocEntry[]) toc.invoke(null, handle);
                if (text.isEmpty() || entries.length != offsets[i].length || !text.equals(body.invoke(null, handle, 0))) {
                    throw new AssertionError("body or count changed: " + names[i]);
                }
                for (int j = 0; j < entries.length; j++) {
                    MobiNative.TocEntry entry = entries[j];
                    if (entry.utf16Offset != offsets[i][j] || entry.utf16Offset >= text.length() || entry.label.isEmpty()) {
                        throw new AssertionError("incorrect offset or empty title: " + names[i] + " / " + j);
                    }
                    int pos = entry.utf16Offset;
                    while (pos < text.length()) {
                        char c = text.charAt(pos);
                        if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++; else break;
                    }
                    if (i == 0 && (entry.depth != j / 2 || !ncxLabels[j].equals(entry.label) || !text.startsWith(entry.label, pos))) {
                        throw new AssertionError("incorrect title or level: " + j + " / " + entry.label + " / depth=" + entry.depth);
                    }
                }
                results.append("PASS ").append(names[i]).append(" entries=").append(entries.length)
                        .append(" text=").append(text.length()).append('\n');
            } finally {
                close.invoke(null, handle);
            }
        }
        return results.toString();
    }
}
