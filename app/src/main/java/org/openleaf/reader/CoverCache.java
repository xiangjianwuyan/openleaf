package org.openleaf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import android.util.LruCache;

/** Byte-bounded, size-aware thumbnails shared by books and group mosaics. */
public final class CoverCache {
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };
    private CoverCache() { }
    public static Bitmap preview(Context context, String name, int maxSide) {
        if (context == null || name == null || name.isEmpty() || maxSide < 1) return null;
        String key = name + ":" + maxSide;
        Bitmap cached = CACHE.get(key);
        if (cached != null) return cached;
        try {
            Bitmap decoded = CoverFiles.preview(context.getApplicationContext(), name, maxSide);
            if (decoded != null) CACHE.put(key, decoded);
            return decoded;
        } catch (Exception unavailable) {
            Log.w("OpenLeaf", "Unable to load cached cover thumbnail", unavailable);
            return null;
        }
    }
}
