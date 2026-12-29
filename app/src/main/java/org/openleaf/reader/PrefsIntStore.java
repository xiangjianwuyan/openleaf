package org.openleaf.reader;

import android.content.SharedPreferences;
import org.openleaf.reader.core.TypographyIntent;

/** Thin Android adapter for {@link TypographyIntent.IntStore}; no business logic here. */
final class PrefsIntStore implements TypographyIntent.IntStore {
    private final SharedPreferences prefs;
    private final SharedPreferences.Editor editor;

    /** Read-only view: put() is a no-op, used only by callers that never migrate. */
    PrefsIntStore(SharedPreferences prefs) { this(prefs, null); }

    PrefsIntStore(SharedPreferences prefs, SharedPreferences.Editor editor) {
        this.prefs = prefs;
        this.editor = editor;
    }

    @Override
    public int get(String key, int fallback) { return prefs.getInt(key, fallback); }

    @Override
    public void put(String key, int value) {
        if (editor != null) editor.putInt(key, value);
    }

    @Override
    public void flush() {
        if (editor != null) editor.apply();
    }
}
