package org.openleaf.reader;

import android.content.Intent;

/** Shared contract for launching a search at a single online source. */
final class SourceSearchIntent {
    static final String INITIAL_QUERY = "initial_query";
    static final String LEGACY_QUERY = "query";
    static final String FILTER_KIND = "filter_kind";
    static final String OPEN_ITEM = "open_item";
    static final String SOURCE_ID = "source_id";
    static final String ITEM_ID = "item_id";

    private SourceSearchIntent() {}

    static Intent withQuery(Intent intent, String query) {
        String term = trim(query);
        if (!term.isEmpty()) intent.putExtra(INITIAL_QUERY, term);
        return intent;
    }

    static String readQuery(Intent intent) {
        if (intent == null) return "";
        String term = trim(intent.getStringExtra(INITIAL_QUERY));
        return term.isEmpty() ? trim(intent.getStringExtra(LEGACY_QUERY)) : term;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
