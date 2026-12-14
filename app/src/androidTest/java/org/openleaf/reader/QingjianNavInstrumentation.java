package org.openleaf.reader;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.openleaf.reader.core.NavDestination;
import org.openleaf.reader.core.NavRouter;
import org.openleaf.reader.core.UiTokens;

/** Smoke test of the native phone navigation, including its selected palette. */
public final class QingjianNavInstrumentation extends Instrumentation {
    private boolean requestPortrait;
    private boolean largeText, landscape, narrow;
    private boolean externalForeground;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        requestPortrait = args != null && "true".equals(args.getString("requestPortrait"));
        largeText = args != null && "true".equals(args.getString("largeText"));
        externalForeground = args != null && "true".equals(args.getString("externalForeground"));
        landscape = args != null && "true".equals(args.getString("landscape"));
        narrow = args != null && "true".equals(args.getString("narrow"));
        start();
    }

    @SuppressWarnings("deprecation") // Test-only update after Android has accessed the Activity theme.
    @Override public void callActivityOnCreate(Activity activity, Bundle state) {
        if ((largeText || narrow) && BuildConfig.DEBUG
                && "org.openleaf.reader.localreaderqa".equals(activity.getPackageName())
                && (activity instanceof MainActivity || activity instanceof FolderImportActivity)) {
            var resources = activity.getResources();
            var override = new Configuration(resources.getConfiguration());
            if (largeText) override.fontScale = 2f;
            var metrics = new android.util.DisplayMetrics();
            metrics.setTo(resources.getDisplayMetrics());
            if (narrow) {
                int originalWidth = override.screenWidthDp;
                int dpi = Math.round(metrics.densityDpi * originalWidth / 320f);
                override.screenWidthDp = 320;
                override.screenHeightDp = Math.round(override.screenHeightDp * 320f / originalWidth);
                override.smallestScreenWidthDp = 320;
                override.densityDpi = dpi;
                metrics.densityDpi = dpi;
                metrics.density = dpi / 160f;
            }
            resources.updateConfiguration(override, metrics);
        }
        super.callActivityOnCreate(activity, state);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        MainActivity screen = null;
        int passed = 0;
        try {
            Context app = getTargetContext();
            require(BuildConfig.DEBUG && "org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "isolated QA only");
            ActivityMonitor monitor = addMonitor(MainActivity.class.getName(), null, false);
            try {
                if (externalForeground) {
                    Bundle ready = new Bundle();
                    ready.putString("stream", "OPENLEAF_QA_READY_FOR_LAUNCH");
                    sendStatus(1, ready);
                } else ReaderDeviceTestSupport.foreground(this);
                screen = (MainActivity) monitor.waitForActivityWithTimeout(externalForeground ? 15000 : 5000);
                require(screen != null, "QA launcher activity not observed");
            } finally { removeMonitor(monitor); }
            if (requestPortrait || landscape) screen = ensureOrientation(screen, landscape
                    ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT);
            MainActivity activity = screen;
            Configuration config = activity.getResources().getConfiguration();
            if (requestPortrait) {
                require(config.orientation == Configuration.ORIENTATION_PORTRAIT && config.screenWidthDp < 720,
                        "QA activity did not enter compact portrait");
            }
            if (landscape) require(config.orientation == Configuration.ORIENTATION_LANDSCAPE
                    && config.screenWidthDp >= 720, "QA did not enter wide landscape");
            if (narrow) {
                require(config.screenWidthDp == 320, "narrow QA override not applied");
                waitForIdleSync();
                float widthDp = activity.getWindow().getDecorView().getWidth()
                        / activity.getResources().getDisplayMetrics().density;
                require(Math.abs(widthDp - 320) <= 4, "effective decor width is not 320dp: " + widthDp);
                result.putFloat("decorWidthDp", widthDp);
            }
            if (largeText) require(config.fontScale == 2f, "QA activity did not use 200% font scale");
            result.putFloat("fontScale", config.fontScale);
            result.putString("viewport", config.screenWidthDp + "x" + config.screenHeightDp
                    + "dp orientation=" + config.orientation);
            var field = MainActivity.class.getDeclaredField("navigation");
            field.setAccessible(true);
            LinearLayout nav = (LinearLayout) field.get(activity);
            List<NavDestination> destinations = List.of(NavDestination.SHELF, NavDestination.EXPLORE,
                    NavDestination.MEDIA, NavDestination.MINE);
            // Return to the shelf after visiting all other destinations.
            for (int step = 1; step <= destinations.size(); step++) {
                int index = step % destinations.size();
                waitForIdleSync();
                FutureTask<Void> check = new FutureTask<>(() -> {
                    require(nav.getOrientation() == (landscape ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL),
                            "navigation layout mismatch");
                    int start = landscape ? 3 : 0;
                    require(landscape ? nav.getChildCount() > start + destinations.size()
                            : nav.getChildCount() == destinations.size(), "destination count or sidebar controls changed");
                    if (requestPortrait || largeText || landscape || narrow) {
                        for (int i = 0; i < destinations.size(); i++) {
                            Rect visible = new Rect();
                            LinearLayout item = (LinearLayout) nav.getChildAt(start + i);
                            require(item.getGlobalVisibleRect(visible) && visible.height() >= Ui.dp(activity, 48)
                                            && visible.width() >= Ui.dp(activity, 48),
                                    "clipped touch target: " + destinations.get(i).desc());
                            if (largeText) {
                                TextView label = (TextView) item.getChildAt(1);
                                var layout = label.getLayout();
                                require(layout != null && layout.getLineCount() == 1 && layout.getEllipsisCount(0) == 0,
                                        "clipped navigation label: " + destinations.get(i).label());
                                float unscaledPx = (landscape ? 14f : 12f) * activity.getResources().getDisplayMetrics().density;
                                require(label.getTextSize() > unscaledPx, "navigation text was not scaled");
                            }
                        }
                    }
                    require(nav.getChildAt(start + index).performClick(), "navigation click not handled");
                    for (int i = 0; i < destinations.size(); i++) {
                        LinearLayout item = (LinearLayout) nav.getChildAt(start + i);
                        require(item.isSelected() == (i == index) && item.isFocusable(), "selection or focusability changed");
                        require(destinations.get(i).desc().contentEquals(item.getContentDescription()), "destination label changed");
                        var node = item.createAccessibilityNodeInfo();
                        try {
                            require("android.widget.Button".contentEquals(node.getClassName())
                                            && node.isClickable() && node.isSelected() == (i == index)
                                            && destinations.get(i).desc().contentEquals(node.getContentDescription()),
                                    "navigation accessibility node incomplete");
                        } finally { node.recycle(); }
                        require(item.getMinimumHeight() >= Ui.dp(activity, 48), "touch target too short");
                        TextView label = (TextView) item.getChildAt(1);
                        if (i == index) {
                            require(item.getBackground() instanceof GradientDrawable, "missing selected tile");
                            require(((GradientDrawable) item.getBackground()).getColor().getDefaultColor() == Ui.color(activity, landscape ? UiTokens.Role.ACCENT_SOFT : UiTokens.Role.ACCENT), "wrong selected tile color");
                            require(label.getCurrentTextColor() == Ui.color(activity, landscape ? UiTokens.Role.ACCENT : UiTokens.Role.ON_ACCENT), "wrong selected label color");
                        } else require(item.getBackground() == null, "inactive destination has a selected tile");
                    }
                    return null;
                });
                runOnMainSync(check);
                check.get();
                passed++;
            }
            verifyShelfCommands(activity);
            passed++;
            verifyShelfHeader(activity);
            passed++;
            verifyReaderThemeCards(activity);
            passed++;
            verifyReaderTapZones(activity);
            passed++;
            verifyReaderFonts(activity);
            passed++;
            SourceUiContractTest.verify(this, activity);
            passed++;
            var speech = activity.getSharedPreferences("tts", 0);
            int previous = speech.getInt("speed_index", -1);
            require(!TtsPlaybackService.current().hasSource, "isolated QA expected no TTS session");
            try {
                TtsPlaybackService.setSpeed(activity, 2);
                require(TtsPlaybackService.preferredSpeed(activity) == 2
                        && !TtsPlaybackService.current().hasSource, "speech setting lost value or started reading");
            } finally {
                var restore = speech.edit();
                if (previous < 0) restore.remove("speed_index"); else restore.putInt("speed_index", previous);
                restore.commit();
            }
            passed++;
            result.putInt("failed", 0);
            result.putString("stream", "PASS " + (landscape ? "wide" : "compact") + " navigation, shelf header, import route and shared reader theme state");
        } catch (Throwable failure) {
            result.putInt("failed", 1);
            result.putString("stream", android.util.Log.getStackTraceString(failure));
        } finally {
            if (screen != null) runOnMainSync(screen::finish);
            result.putInt("passed", passed);
            finish(result.getInt("failed") == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private MainActivity ensureOrientation(MainActivity activity, int orientation) throws InterruptedException {
        if (activity.getResources().getConfiguration().orientation == orientation) return activity;
        Application application = activity.getApplication();
        var ready = new ArrayBlockingQueue<MainActivity>(1);
        var listener = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity candidate) {
                if (candidate instanceof MainActivity main
                        && main.getResources().getConfiguration().orientation == orientation) {
                    ready.offer(main);
                }
            }
            @Override public void onActivityCreated(Activity a, Bundle state) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle state) { }
            @Override public void onActivityDestroyed(Activity a) { }
        };
        runOnMainSync(() -> application.registerActivityLifecycleCallbacks(listener));
        try {
            runOnMainSync(() -> activity.setRequestedOrientation(orientation == Configuration.ORIENTATION_PORTRAIT
                    ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            MainActivity portrait = ready.poll(12, TimeUnit.SECONDS);
            require(portrait != null, "QA activity did not resume in the requested orientation");
            return portrait;
        } finally {
            runOnMainSync(() -> application.unregisterActivityLifecycleCallbacks(listener));
        }
    }

    private void verifyReaderFonts(MainActivity activity) throws Exception {
        final String book = "qa-global-font-" + java.util.UUID.randomUUID();
        FutureTask<Void> check = new FutureTask<>(() -> {
            ReaderFonts fonts = new ReaderFonts(activity);
            int prior = fonts.mode();
            String global = fonts.globalFontId();
            var called = new java.util.concurrent.atomic.AtomicBoolean();
            android.app.AlertDialog dialog = null;
            try {
                fonts.saveMode(ReaderFonts.MODE_SYSTEM);
                String legacy = org.openleaf.reader.core.FontLibrary.LEGACY_ID;
                fonts.setBookFont(book, legacy);
                dialog = ReaderSettingsUi.showGlobalFontChooser(activity, fonts, () -> called.set(true));
                var list = dialog.getListView();
                require(list.getCheckedItemPosition() == 0 && list.getAdapter().getCount() >= 2,
                        "the chooser did not report the persisted font mode");
                require(list.performItemClick(null, 1, list.getAdapter().getItemId(1)), "built-in mode row inactive");
                require(fonts.mode() == ReaderFonts.MODE_BUILTIN && called.get()
                                && global.equals(fonts.globalFontId()) && legacy.equals(fonts.bookFontId(book)),
                        "changing global mode did not preserve the per-book override and default font ID");
            } finally {
                if (dialog != null) dialog.dismiss();
                fonts.clearBookFont(book);
                fonts.saveMode(prior);
            }
            return null;
        });
        runOnMainSync(check);
        check.get();
    }

    private void verifyReaderTapZones(MainActivity activity) throws Exception {
        FutureTask<Void> check = new FutureTask<>(() -> {
            LinearLayout map = Ui.column(activity);
            ReaderTapZones.bind(map, false);
            require(map.getOrientation() == LinearLayout.VERTICAL && map.getChildCount() == 3
                    && map.getContentDescription().toString().contains("上方向前翻屏"), "scroll tap map mismatch");
            map.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_RTL);
            ReaderTapZones.bind(map, true);
            require(map.getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_LTR
                    && map.getOrientation() == LinearLayout.HORIZONTAL && map.getChildCount() == 3
                    && map.getContentDescription().toString().contains("左侧上一页"), "paged tap map mismatch");
            require(ReaderTapZones.direction(0.34f) == -1 && ReaderTapZones.direction(0.35f) == 0
                    && ReaderTapZones.direction(0.65f) == 0 && ReaderTapZones.direction(0.66f) == 1,
                    "tap direction boundaries changed");
            return null;
        });
        runOnMainSync(check);
        check.get();
    }

    private void verifyShelfCommands(MainActivity activity) throws Exception {
        FutureTask<Void> check = new FutureTask<>(() -> {
            var search = (android.widget.EditText) command(activity, "搜索本地书库");
            require(command(activity, "更多书库操作与工具").isClickable(), "shelf menu not available");
            search.setText("测试·中文关键词");
            require(command(activity, "清除搜索词").getVisibility() == android.view.View.VISIBLE, "clear missing");
            boolean grid = activity.getSharedPreferences("shelf", 0).getBoolean("grid", true);
            String switchLabel = grid ? "切换为列表视图" : "切换为网格视图";
            var toggle = command(activity, switchLabel);
            Rect area = new Rect();
            require(toggle.getGlobalVisibleRect(area) && area.height() >= Ui.dp(activity, 48), "view switch clipped");
            require(toggle.performClick(), "view switch not clickable");
            search = (android.widget.EditText) command(activity, "搜索本地书库");
            require("测试·中文关键词".contentEquals(search.getText()), "view switch lost the query");
            require(command(activity, "清除搜索词").performClick() && search.length() == 0, "clear action did not clear the query");
            require(command(activity, "切换批量选择模式").performClick(), "batch mode not clickable");
            require(command(activity, "退出批量选择模式").performClick(), "batch mode cannot exit");
            require(command(activity, grid ? "切换为网格视图" : "切换为列表视图").performClick(), "restore initial view mode");
            return null;
        });
        runOnMainSync(check);
        check.get();
    }

    private static android.view.View command(MainActivity activity, String description) {
        var results = new java.util.ArrayList<android.view.View>();
        activity.getWindow().getDecorView().findViewsWithText(results, description,
                android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        for (var result : results) if (description.equals(result.getContentDescription())) return result;
        throw new AssertionError("missing command: " + description);
    }

    private void verifyShelfHeader(MainActivity activity) throws Exception {
        ActivityMonitor monitor = addMonitor(FolderImportActivity.class.getName(), null, false);
        try {
            FutureTask<Void> check = new FutureTask<>(() -> {
                android.view.View root = activity.getWindow().getDecorView();
                var matches = new java.util.ArrayList<android.view.View>();
                root.findViewsWithText(matches, "导入本机书籍", android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                var imports = new java.util.ArrayList<android.view.View>();
                for (var match : matches) if ("导入本机书籍".contentEquals(match.getContentDescription())) imports.add(match);
                require(imports.size() == 1, "expected a single native import action");
                android.view.View action = imports.get(0);
                Rect visible = new Rect();
                require(action.getGlobalVisibleRect(visible) && visible.width() >= Ui.dp(activity, 48)
                                && visible.height() >= Ui.dp(activity, 48), "visible import touch area");
                LinearLayout heading = (LinearLayout) action.getParent();
                TextView title = (TextView) ((LinearLayout) heading.getChildAt(0)).getChildAt(0);
                require("书库".contentEquals(title.getText()), "missing shelf heading");
                matches.clear();
                root.findViewsWithText(matches, "搜索本地书库", android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                require(matches.stream().anyMatch(v -> v instanceof android.widget.EditText && v.isShown()), "native search must remain visible");
                require(action.performClick(), "import action not clickable");
                return null;
            });
            runOnMainSync(check);
            check.get();
            Activity importer = monitor.waitForActivityWithTimeout(5000);
            require(importer != null, "native import activity not launched");
            try {
                if (largeText) require(importer.getResources().getConfiguration().fontScale == 2f,
                        "native import activity did not use 200% font scale");
            } finally { runOnMainSync(importer::finish); }
        } finally { removeMonitor(monitor); }
    }

    private void verifyReaderThemeCards(MainActivity activity) throws Exception {
        FutureTask<Void> check = new FutureTask<>(() -> {
            var prefs = activity.getSharedPreferences(ThemeResolver.SP, 0);
            var snapshot = prefs.getAll();
            var refreshCount = new java.util.concurrent.atomic.AtomicInteger();
            String warm = org.openleaf.reader.core.ThemePalette.presetName(1);
            try {
                prefs.edit().putBoolean(ThemeResolver.KEY_FOLLOW, true).putInt("theme", 0)
                        .remove("custom_bg_color").remove("custom_ink_color")
                        .putBoolean(org.openleaf.reader.core.EinkMode.KEY, false).commit();
                LinearLayout quick = Ui.column(activity);
                ReaderSettingsUi.refreshThemeCards(activity, quick, refreshCount::incrementAndGet, null);
                int cards = 0;
                for (int i = 0; i < quick.getChildCount(); i++) {
                    if (quick.getChildAt(i).isClickable()) cards++;
                }
                require(cards == org.openleaf.reader.core.ThemePalette.PRESET_COUNT, "reader quick palette must show four swatches");
                var warmCard = themeCard(quick, warm);
                require(warmCard.performClick(), "manual theme swatch is not actionable");
                require(!prefs.getBoolean(ThemeResolver.KEY_FOLLOW, true) && prefs.getInt("theme", -1) == 1,
                        "manual theme must replace follow-system using the existing preference");
                require(refreshCount.get() == 1, "theme must notify renderer exactly once");
                LinearLayout detail = Ui.column(activity);
                ReaderSettingsUi.refreshThemeCards(activity, detail, () -> { }, null);
                require(themeCard(quick, warm).isSelected() && themeCard(detail, warm).isSelected(),
                        "reader quick panel and detail disagree on the theme");
            } finally {
                var restore = prefs.edit();
                for (String key : new String[]{"theme", ThemeResolver.KEY_FOLLOW, "custom_bg_color", "custom_ink_color",
                        org.openleaf.reader.core.EinkMode.KEY}) {
                    Object previous = snapshot.get(key);
                    if (previous instanceof Integer number) restore.putInt(key, number);
                    else if (previous instanceof Boolean enabled) restore.putBoolean(key, enabled);
                    else restore.remove(key);
                }
                restore.commit();
            }
            return null;
        });
        runOnMainSync(check);
        check.get();
    }

    private static android.view.View themeCard(LinearLayout cards, String name) {
        for (int i = 0; i < cards.getChildCount(); i++) {
            var item = cards.getChildAt(i);
            var description = item.getContentDescription();
            if (item.isClickable() && description != null && description.toString().startsWith(name + "，")) return item;
        }
        throw new AssertionError("missing theme card: " + name);
    }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
