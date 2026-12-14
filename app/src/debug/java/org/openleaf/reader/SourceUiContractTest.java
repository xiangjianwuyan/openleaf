package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.util.concurrent.FutureTask;
import org.json.JSONArray;
import org.json.JSONObject;

/** Device fixture for the Explore-to-source handoff. Runs only in the isolated QA package. */
public final class SourceUiContractTest {
    private SourceUiContractTest() {}

    public static void verify(Instrumentation owner, Activity foreground) throws Exception {
        var app = owner.getTargetContext();
        require("org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "isolated QA only");
        String chinese = "山海 · 中文";
        Intent both = SourceSearchIntent.withQuery(new Intent(), "  " + chinese + "  ")
                .putExtra(SourceSearchIntent.LEGACY_QUERY, "旧值");
        require(chinese.equals(SourceSearchIntent.readQuery(both)), "new argument precedence and Chinese text");
        both.putExtra(SourceSearchIntent.INITIAL_QUERY, "  ");
        require("旧值".equals(SourceSearchIntent.readQuery(both)), "blank new argument falls back to legacy");

        // Deliberately provide only an unrelated kind: the video page must not make a request to it.
        SharedPreferences prefs = app.getSharedPreferences("media_sources", 0);
        String previous = prefs.getString("pack", null);
        String pack = new JSONObject().put("format", "openleaf-media-sources").put("schemaVersion", 1)
                .put("sources", new JSONArray().put(new JSONObject().put("id", "qa_music_only")
                        .put("name", "QA Music").put("kind", "music").put("baseUrl", "https://example.invalid/api/")
                        .put("search", "search?q={query}&page={page}").put("detail", "detail?id={id}")
                        .put("pages", "pages?id={id}").put("stream", "stream?id={id}"))).toString();
        require(prefs.edit().putString("pack", pack).commit(), "set isolated demo source pack");
        Activity activity = null;
        try {
            Intent video = MediaSourceActivity.onlineSourcesIntent(app, "video", "");
            video.putExtra(SourceSearchIntent.LEGACY_QUERY, "  " + chinese + " ");
            activity = start(owner, foreground, video);
            View content = activity.findViewById(android.R.id.content);
            assertOnMain(owner, () -> {
                require(findExact(content, chinese, EditText.class) != null, "Chinese legacy input reaches source page");
                require(findExact(content, "当前分类尚未配置接口来源", TextView.class) != null, "missing kind reports empty");
                View add = findExact(content, "添加接口来源", TextView.class);
                require(add != null && add.isClickable(), "missing kind can add source");
                require(findExact(content, "QA Music", TextView.class) == null, "unrelated music source must not be offered as video");
                View search = findExact(content, "搜索", android.widget.Button.class);
                require(search != null && search.performClick(), "submit source query");
                require(findExact(content, "请先添加或导入接口来源", TextView.class) != null,
                        "submit without matching source reports configuration requirement");
                return null;
            });
        } finally {
            if (activity != null) owner.runOnMainSync(activity::finish);
            SharedPreferences.Editor restore = prefs.edit();
            if (previous == null) restore.remove("pack"); else restore.putString("pack", previous);
            require(restore.commit(), "restore original QA source pack");
        }
        activity = null;
        owner.waitForIdleSync();
        IntentFilter document = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        document.addCategory(Intent.CATEGORY_OPENABLE);
        document.addDataType("video/*");
        var cancelPicker = owner.addMonitor(document, new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true);
        try {
            activity = start(owner, foreground, MediaSourceActivity.localVideoIntent(app));
            require(cancelPicker.getHits() == 1, "local video route launches exactly one document chooser");
            View content = activity.findViewById(android.R.id.content);
            assertOnMain(owner, () -> {
                require(findExact(content, "选择本地视频", TextView.class) != null, "cancel leaves local video actions available");
                require(findExact(content, "已下载视频", TextView.class) != null, "download entry remains available");
                require(findExact(content, "管理接口来源", TextView.class) == null, "local route omits online source management");
                return null;
            });
        } finally {
            owner.removeMonitor(cancelPicker);
            if (activity != null) owner.runOnMainSync(activity::finish);
        }
        activity = null;
        owner.waitForIdleSync();
        IntentFilter treePicker = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT_TREE);
        var cancelTreePicker = owner.addMonitor(treePicker,
                new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true);
        try {
            activity = start(owner, foreground, MediaSourceActivity.videoFoldersIntent(app));
            require(cancelTreePicker.getHits() == 1, "video folders opens exactly one SAF tree chooser");
            View content = activity.findViewById(android.R.id.content);
            assertOnMain(owner, () -> {
                require(findExact(content, "选择或更换目录", TextView.class) != null,
                        "cancel leaves folder authorization action available");
                require(findExact(content, "选择本地视频", TextView.class) != null,
                        "folder route retains single-file picker");
                require(findExact(content, "已下载视频", TextView.class) != null,
                        "folder route retains downloaded videos");
                require(findExact(content, "管理接口来源", TextView.class) == null,
                        "folder route omits unrelated online sources");
                return null;
            });
        } finally {
            owner.removeMonitor(cancelTreePicker);
            if (activity != null) owner.runOnMainSync(activity::finish);
        }
    }

    private static Activity start(Instrumentation owner, Activity foreground, Intent intent) {
        var monitor = owner.addMonitor(MediaSourceActivity.class.getName(), null, false);
        try {
            owner.runOnMainSync(() -> foreground.startActivity(intent));
            Activity started = owner.waitForMonitorWithTimeout(monitor, 8000);
            require(started != null, "native media Activity not observed");
            owner.waitForIdleSync();
            return started;
        } finally { owner.removeMonitor(monitor); }
    }

    private static void assertOnMain(Instrumentation owner, java.util.concurrent.Callable<Void> assertions) throws Exception {
        var check = new FutureTask<>(assertions);
        owner.runOnMainSync(check);
        check.get();
    }

    private static View findExact(View root, String label, Class<?> type) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (type.isInstance(root) && root instanceof TextView
                && label.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findExact(group.getChildAt(i), label, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
