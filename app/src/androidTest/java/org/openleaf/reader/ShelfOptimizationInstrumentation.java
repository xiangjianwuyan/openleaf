package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** SDK-only checks for the isolated debug QA target; never builds or installs packages. */
public final class ShelfOptimizationInstrumentation extends Instrumentation {
    private final StringBuilder output = new StringBuilder();
    private final List<BookStore.Book> books = new ArrayList<>();
    private final List<String> folders = new ArrayList<>();
    private final List<File> sourceFiles = new ArrayList<>();
    private final Map<String, Map<String, ?>> snapshots = new HashMap<>();
    private Context target;
    private BookStore store;
    private MainActivity activity;
    private String coverName;
    private String triggerName;
    private SQLiteDatabase database;
    private int passed, failed;
    private final String prefix = "ShelfQA" + UUID.randomUUID().toString().substring(0, 8);

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        try {
            target = getTargetContext();
            require("org.openleaf.reader.localreaderqa".equals(target.getPackageName()), "isolated QA target required");
            ReaderDeviceTestSupport.foreground(this);
            waitForIdleSync();
            for (String name : new String[]{"shelf", "reader"})
                snapshots.put(name, new HashMap<>(target.getSharedPreferences(name, 0).getAll()));
            target.getSharedPreferences("shelf", 0).edit().putBoolean("grid", true)
                    .putBoolean("hideBookTitles", false).putBoolean("favoritesOnly", false).commit();
            store = new BookStore(target);
            for (int i = 0; i < 6; i++) books.add(fixture(i));
            check("group transaction, duplicate rejection and additive membership", this::groups);
            check("180/420 thumbnail cache and jacket rendering", this::covers);
            check("real shelf columns, titles, management and cover interactions", this::shelf);
        } catch (Throwable error) { failure("setup", error); }
        finally {
            try { cleanup(); } catch (Throwable error) { failure("cleanup", error); }
            log("RESULT passed=" + passed + " failed=" + failed);
            log("MANUAL: visual drag/drop animation quality, physical finger feel and OEM accessibility gestures.");
            Bundle result = new Bundle(); result.putString("stream", output.toString());
            result.putInt("passed", passed); result.putInt("failed", failed);
            finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private BookStore.Book fixture(int index) throws Exception {
        String id = "shelf-" + UUID.randomUUID() + "/" + prefix + "-" + index + "-用于两行截断的较长测试书名.txt";
        File file = BulkFixtureProvider.fixtureFile(target, id);
        require(file.getParentFile().isDirectory() || file.getParentFile().mkdirs(), "provider cache directory");
        require(!file.exists(), "new fixture file"); sourceFiles.add(file);
        try (FileOutputStream stream = new FileOutputStream(file)) {
            stream.write(("第一章 " + prefix + " " + index + "\n\n测试正文 " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
        }
        return store.importUri(DocumentsContract.buildDocumentUri(target.getPackageName() + ".debugfixtures", id));
    }

    private void groups() throws Exception {
        String parent = store.createFolder(null, prefix + "-事务"); folders.add(parent);
        String old = store.createFolder(parent, "已有归属"); folders.add(old);
        List<String> pair = Arrays.asList(books.get(0).id, books.get(1).id);
        store.organizeBooks(pair, old, null, false);
        int originalCount = store.shelf(parent).folders.size();
        rejected(() -> store.groupBooks(parent, "重复书", Arrays.asList(pair.get(0), pair.get(0))));
        require(store.shelf(parent).folders.size() == originalCount, "duplicate-only input creates no group");
        rejected(() -> store.groupBooks(parent, "失效书", Arrays.asList(pair.get(0), "missing:" + UUID.randomUUID())));
        require(store.shelf(parent).folders.size() == originalCount, "invalid book creates no empty group");
        database = ((SQLiteOpenHelper) field(store, "helper")).getWritableDatabase();
        triggerName = "shelfqa_" + UUID.randomUUID().toString().replace("-", "");
        // Fail the second actual membership insert after the folder and first membership were written.
        database.execSQL("CREATE TEMP TRIGGER " + triggerName + " BEFORE INSERT ON book_folders WHEN NEW.book_id='"
                + pair.get(1).replace("'", "''") + "' BEGIN SELECT RAISE(ABORT,'shelfqa forced second membership failure'); END");
        try { rejected(() -> store.groupBooks(parent, "中途失败", pair)); }
        finally { database.execSQL("DROP TRIGGER IF EXISTS " + triggerName); triggerName = null; }
        require(store.shelf(parent).folders.size() == originalCount, "mid-transaction failure rolls back inserted folder");
        String grouped = store.groupBooks(parent, "新分组", pair); folders.add(grouped);
        require(has(store.shelf(grouped).books, pair.get(0)) && has(store.shelf(grouped).books, pair.get(1)), "new group contains both books");
        require(has(store.shelf(old).books, pair.get(0)) && has(store.shelf(old).books, pair.get(1)), "additive grouping preserves old memberships");
        store.deleteFolder(grouped); folders.remove(grouped);
        require(store.find(pair.get(0)) != null && store.find(pair.get(1)) != null, "deleting group retains books");
        require(has(store.shelf(old).books, pair.get(0)) && has(store.shelf(old).books, pair.get(1)), "deleting new group retains old memberships");
        for (File file : sourceFiles) require(file.exists(), "every fixture source file remains after group deletion");
    }

    private void covers() throws Exception {
        Bitmap original = Bitmap.createBitmap(840, 1260, Bitmap.Config.ARGB_8888);
        original.eraseColor(0xff884433);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        require(original.compress(Bitmap.CompressFormat.JPEG, 90, bytes), "encode fixture cover"); original.recycle();
        coverName = CoverFiles.importBytes(target, bytes.toByteArray());
        Bitmap small = CoverCache.preview(target, coverName, 180);
        Bitmap large = CoverCache.preview(target, coverName, 420);
        require(small != null && large != null && small != large, "different sizes have distinct cached bitmaps");
        require(Math.max(small.getWidth(), small.getHeight()) <= 180, "180 thumbnail bounded");
        require(Math.max(large.getWidth(), large.getHeight()) <= 420 && large.getHeight() > small.getHeight(), "420 thumbnail is larger and bounded");
        require(small == CoverCache.preview(target, coverName, 180), "180 cache identity retained after 420 decode");
        require(large == CoverCache.preview(target, coverName, 420), "420 cache identity retained after 180 lookup");
        main(() -> {
            Bitmap rendered = Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888);
            ShelfJacketDrawable jacket = new ShelfJacketDrawable(0xff884433);
            jacket.setBounds(0, 0, 120, 180); jacket.draw(new Canvas(rendered));
            require(rendered.getPixel(60, 60) != 0, "jacket paints opaque paper");
            require(rendered.getPixel(1, 30) != rendered.getPixel(60, 30), "jacket includes spine shading");
            rendered.recycle(); return null;
        });
    }

    private void shelf() throws Exception {
        activity = (MainActivity) ReaderDeviceTestSupport.start(this,
                new Intent(target, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        main(() -> {
            set(activity, "tab", 0); set(activity, "gridMode", true); set(activity, "hideBookTitles", false);
            set(activity, "query", prefix); set(activity, "favoritesOnly", false);
            set(activity, "statusFilter", 0); set(activity, "formatFilter", 0);
            set(activity, "selectedShelfTag", ""); set(activity, "bookPage", 0);
            invoke(activity, "show", new Class<?>[]{}); return null;
        });
        awaitTiles();
        ViewGroup tile = main(() -> tile(books.get(0).title));
        main(() -> {
            ViewGroup row = (ViewGroup) tile.getParent();
            int width = activity.getResources().getConfiguration().screenWidthDp;
            int expected = width >= 720 ? Math.max(2, (width - 264) / 150) : width - 32 >= 308 ? 3 : 2;
            require(row.getChildCount() == expected, "real shelf column count " + expected);
            if (width >= 340 && width < 720) require(expected == 3, "ordinary phone shelf has three columns");
            TextView title = outsideTitle(tile, books.get(0).title);
            require(title != null && title.getLineCount() == 1, "single-line book title");
            require(title.getEllipsize() == android.text.TextUtils.TruncateAt.END
                    && title.getLayout().getEllipsisCount(0) > 0, "long title truncates at end");
            View more = description(tile, "管理书籍 " + books.get(0).title);
            require(more instanceof TextView && "⋯".contentEquals(((TextView) more).getText()), "explicit management ellipsis");
            LinearLayout statusRow = (LinearLayout) more.getParent();
            TextView status = (TextView) statusRow.getChildAt(0);
            require(statusRow.getParent() == tile && "未读".contentEquals(status.getText()), "progress and menu share one row");
            require(status.getRight() <= more.getLeft() && more.getWidth() >= Ui.dp(activity, 48)
                    && more.getHeight() >= Ui.dp(activity, 48), "menu has its own 48 dp target");
            FrameLayout cover = (FrameLayout) tile.getChildAt(0);
            require(cover.getBackground() instanceof ShelfJacketDrawable, "real cover has woven jacket drawable");
            require(cover.hasOnClickListeners() && cover.isLongClickable(), "cover click and long press both registered");
            return null;
        });
        waitForIdleSync();
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "capture real shelf screenshot");
        try (FileOutputStream stream = new FileOutputStream(new File(target.getFilesDir(), "qa-shelf.png"))) {
            require(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream), "save qa-shelf.png");
        } finally { screenshot.recycle(); }
        log("SCREENSHOT files/qa-shelf.png");
        ActivityMonitor launches = addMonitor(ReaderActivity.class.getName(), new ActivityResult(Activity.RESULT_OK, null), true);
        ActivityMonitor detailLaunches = addMonitor(BookDetailActivity.class.getName(),
                new ActivityResult(Activity.RESULT_OK, null), true);
        try {
            main(() -> { ((ViewGroup) tile).getChildAt(0).performClick(); return null; });
            waitFor("cover routes to reader", () -> launches.getHits() >= 1);
            int before = launches.getHits();
            main(() -> {
                View cover = tile.getChildAt(0);
                require(cover.performLongClick(), "cover long press consumed by drag handler");
                cover.cancelDragAndDrop(); return null;
            });
            waitForIdleSync();
            require(launches.getHits() == before, "cover drag does not launch reader");
            require(!managementMenuShowing(), "cover drag does not invoke management menu");
        } finally { removeMonitor(launches); }
        main(() -> {
            // Ending an Android drag may cause renderShelf() to replace the tile view.
            // Reacquire the live tile instead of clicking a detached pre-drag reference.
            ViewGroup currentTile = tile(books.get(0).title);
            require(currentTile != null, "shelf tile remains attached after cover drag");
            View management = description(currentTile, "管理书籍 " + books.get(0).title);
            require(management != null && management.performClick(), "management entry click");
            return null;
        });
        waitFor("management menu", this::managementMenuShowing);
        int beforeFirstDetails = detailLaunches.getHits();
        selectEditMenuItem();
        waitFor("management menu edit action routes to book details", () -> detailLaunches.getHits() > beforeFirstDetails);
        waitFor("management menu dismissed after selection", () -> !managementMenuShowing());
        main(() -> {
            set(activity, "hideBookTitles", true);
            invoke(activity, "renderShelf", new Class<?>[]{LinearLayout.class, boolean.class}, field(activity, "shelfList"), false);
            return null;
        });
        waitFor("cover wall management entry", () -> main(() -> {
            ViewGroup wall = tile(books.get(0).title);
            return wall != null && outsideTitle(wall, books.get(0).title) == null
                    && description(wall, "管理书籍 " + books.get(0).title) != null;
        }));
        main(() -> {
            ViewGroup wall = tile(books.get(0).title);
            require(description(wall, "管理书籍 " + books.get(0).title).performClick(), "hidden-title management entry remains usable");
            return null;
        });
        waitFor("hidden-title management menu", this::managementMenuShowing);
        int beforeSecondDetails = detailLaunches.getHits();
        selectEditMenuItem();
        waitFor("hidden-title edit action routes to book details", () -> detailLaunches.getHits() > beforeSecondDetails);
        waitFor("hidden-title management menu dismissed after selection", () -> !managementMenuShowing());
        removeMonitor(detailLaunches);
        main(() -> {
            set(activity, "hideBookTitles", false);
            invoke(activity, "renderShelf", new Class<?>[]{LinearLayout.class, boolean.class}, field(activity, "shelfList"), false);
            return null;
        });
        waitFor("normal titles restored before real drag", () -> main(() -> {
            ViewGroup normal = tile(books.get(0).title);
            return normal != null && outsideTitle(normal, books.get(0).title) != null;
        }));
        realDragAndDrop();
    }

    private void realDragAndDrop() throws Exception {
        List<BookStore.Book> onScreen = main(() -> {
            List<BookStore.Book> visible = new ArrayList<>();
            for (BookStore.Book book : books) {
                ViewGroup card = tile(book.title);
                android.graphics.Rect bounds = new android.graphics.Rect();
                if (card != null && card.getChildAt(0).getGlobalVisibleRect(bounds)
                        && bounds.height() > 40 && bounds.width() > 40) visible.add(book);
            }
            visible.sort((a, b) -> {
                try {
                    int[] first = new int[2], second = new int[2];
                    tile(a.title).getChildAt(0).getLocationOnScreen(first);
                    tile(b.title).getChildAt(0).getLocationOnScreen(second);
                    int y = Integer.compare(first[1], second[1]);
                    return y != 0 ? y : Integer.compare(first[0], second[0]);
                } catch (Exception error) { throw new IllegalStateException(error); }
            });
            return visible;
        });
        require(onScreen.size() >= 2, "two actual visible covers for pointer drag");
        BookStore.Book first = onScreen.get(0), second = onScreen.get(1);
        int[] source = main(() -> center(first)), destination = main(() -> center(second));
        require(Math.abs(source[1] - destination[1]) < 20, "drag endpoints occupy the same first visible row");
        List<String> pair = Arrays.asList(first.id, second.id);
        String previous = store.createFolder(null, prefix + "-拖拽前归属"); folders.add(previous);
        store.organizeBooks(pair, previous, null, false);
        Set<String> before = rootFolderIds();
        injectDrag(first, second);
        waitFor("real pointer drop opens group dialog", this::groupDialogShowing);
        main(() -> {
            AlertDialog dialog = (AlertDialog) field(activity, "shelfGroupDialog");
            require(dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(), "cancel group dialog");
            return null;
        });
        waitFor("cancel closes group dialog", () -> !groupDialogShowing());
        require(rootFolderIds().equals(before), "cancel actual drag creates no group");
        injectDrag(first, second);
        waitFor("second actual pointer drop opens group dialog", this::groupDialogShowing);
        String name = prefix + "-真实拖拽";
        main(() -> {
            AlertDialog dialog = (AlertDialog) field(activity, "shelfGroupDialog");
            View input = findViewClass(dialog.getWindow().getDecorView(), "android.widget.EditText");
            require(input instanceof android.widget.EditText, "actual group-name editor");
            ((android.widget.EditText) input).setText(name);
            require(dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(), "create group from actual dialog");
            return null;
        });
        waitFor("real drop transaction completes", () -> {
            for (BookStore.Folder folder : store.shelf(null).folders)
                if (name.equals(folder.name)) return true;
            return false;
        });
        String created = null;
        for (BookStore.Folder folder : store.shelf(null).folders) if (name.equals(folder.name)) created = folder.id;
        require(created != null, "created drag group located"); folders.add(created);
        require(has(store.shelf(created).books, first.id) && has(store.shelf(created).books, second.id), "real drag group contains both books");
        require(has(store.shelf(previous).books, first.id) && has(store.shelf(previous).books, second.id), "real drag preserves old group membership");
        log("PASS real pointer down/long-press/move/up: cancel rollback and create additive group");
    }

    private int[] center(BookStore.Book book) throws Exception {
        View cover = tile(book.title).getChildAt(0);
        int[] location = new int[2]; cover.getLocationOnScreen(location);
        android.graphics.Rect visible = new android.graphics.Rect();
        require(cover.getGlobalVisibleRect(visible), "drag cover is visible");
        int x = location[0] + cover.getWidth() / 2, y = location[1] + cover.getHeight() / 2;
        require(visible.contains(x, y), "drag uses actual visible cover center");
        return new int[]{x, y};
    }

    private void injectDrag(BookStore.Book first, BookStore.Book second) throws Exception {
        int[] from = main(() -> center(first)), to = main(() -> center(second));
        long down = SystemClock.uptimeMillis();
        pointer(down, android.view.MotionEvent.ACTION_DOWN, from[0], from[1]);
        SystemClock.sleep(Math.max(650, android.view.ViewConfiguration.getLongPressTimeout() + 150));
        for (int i = 1; i <= 16; i++) {
            pointer(down, android.view.MotionEvent.ACTION_MOVE,
                    from[0] + (to[0] - from[0]) * i / 16f, from[1] + (to[1] - from[1]) * i / 16f);
            SystemClock.sleep(35);
        }
        SystemClock.sleep(150);
        pointer(down, android.view.MotionEvent.ACTION_UP, to[0], to[1]);
        waitForIdleSync();
    }

    private void pointer(long down, int action, float x, float y) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try {
            // Android routes MOVE and UP through the system drag window after long press.
            require(getUiAutomation().injectInputEvent(event, true), "system drag input accepted");
        } finally { event.recycle(); }
    }

    private Set<String> rootFolderIds() throws Exception {
        Set<String> ids = new HashSet<>(); for (BookStore.Folder folder : store.shelf(null).folders) ids.add(folder.id); return ids;
    }

    private static View findViewClass(View node, String type) {
        if (node == null) return null;
        if (type.contentEquals(node.getClass().getName())) return node;
        if (node instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) node).getChildCount(); i++) {
            View found = findViewClass(((ViewGroup) node).getChildAt(i), type);
            if (found != null) return found;
        }
        return null;
    }

    private void awaitTiles() throws Exception {
        waitFor("fixture shelf rendered", () -> main(() -> tile(books.get(0).title) != null && tile(books.get(5).title) != null));
    }
    private ViewGroup tile(String title) throws Exception {
        View root = (View) field(activity, "shelfList");
        return findTile(root, "打开 " + title);
    }
    private static ViewGroup findTile(View root, String name) {
        if (root instanceof LinearLayout && name.equals(String.valueOf(root.getContentDescription()))) return (ViewGroup) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            ViewGroup found = findTile(((ViewGroup) root).getChildAt(i), name); if (found != null) return found;
        }
        return null;
    }
    private static TextView outsideTitle(ViewGroup tile, String title) {
        for (int i = 1; i < tile.getChildCount(); i++) {
            View view = tile.getChildAt(i);
            if (view instanceof TextView && title.contentEquals(((TextView) view).getText())) return (TextView) view;
        }
        return null;
    }
    private static View description(View view, String name) {
        if (name.equals(String.valueOf(view.getContentDescription()))) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View found = description(((ViewGroup) view).getChildAt(i), name); if (found != null) return found;
        }
        return null;
    }
    private boolean managementMenuShowing() throws Exception {
        return main(() -> {
            AlertDialog dialog = (AlertDialog) field(activity, "shelfBookMenuDialog");
            if (dialog == null || !dialog.isShowing() || dialog.getListView() == null) return false;
            android.widget.ListAdapter items = dialog.getListView().getAdapter();
            if (items == null || dialog.getListView().getChildCount() == 0) return false;
            for (int i = 0; i < items.getCount(); i++)
                if ("编辑书籍详情".equals(String.valueOf(items.getItem(i)))) return true;
            return false;
        });
    }
    private void selectEditMenuItem() throws Exception {
        main(() -> {
            AlertDialog dialog = (AlertDialog) field(activity, "shelfBookMenuDialog");
            require(dialog != null && dialog.isShowing(), "visible management menu before selecting edit");
            android.widget.ListView list = dialog.getListView();
            require(list != null && list.getAdapter() != null && list.getAdapter().getCount() > 0,
                    "management menu has edit action");
            View first = list.getChildAt(0);
            require(first != null && list.performItemClick(first, 0, list.getAdapter().getItemId(0)),
                    "select edit book details action");
            return null;
        });
    }
    private boolean groupDialogShowing() throws Exception {
        return main(() -> {
            AlertDialog dialog = (AlertDialog) field(activity, "shelfGroupDialog");
            return dialog != null && dialog.isShowing()
                    && findViewClass(dialog.getWindow().getDecorView(), "android.widget.EditText") != null;
        });
    }
    private static boolean has(List<BookStore.Book> values, String id) { for (BookStore.Book book : values) if (id.equals(book.id)) return true; return false; }
    private static void rejected(Throwing action) throws Exception {
        boolean rejected = false;
        try { action.run(); } catch (Exception expected) { rejected = true; }
        require(rejected, "invalid group operation must fail");
    }
    private void cleanup() throws Exception {
        if (triggerName != null && database != null) cleanupStep("drop owned failure trigger", () -> database.execSQL("DROP TRIGGER IF EXISTS " + triggerName));
        if (activity != null) cleanupStep("close shelf activity", () -> {
            main(() -> { activity.finish(); return null; });
            waitFor("shelf activity destroyed", () -> main(activity::isDestroyed));
            require(((ExecutorService) field(activity, "worker")).awaitTermination(10, TimeUnit.SECONDS), "shelf worker stops before cleanup");
        });
        if (store != null) {
            for (int i = folders.size() - 1; i >= 0; i--) {
                String id = folders.get(i); cleanupStep("remove owned group", () -> store.deleteFolder(id));
            }
            for (BookStore.Book book : books) cleanupStep("remove owned fixture book", () -> store.remove(book));
        }
        if (coverName != null) CoverFiles.discard(target, coverName);
        for (File file : sourceFiles) cleanupStep("remove owned fixture source", () -> require(!file.exists() || file.delete(), "remove only owned provider fixture"));
        for (Map.Entry<String, Map<String, ?>> snapshot : snapshots.entrySet()) {
            SharedPreferences.Editor edit = target.getSharedPreferences(snapshot.getKey(), 0).edit().clear();
            for (Map.Entry<String, ?> entry : snapshot.getValue().entrySet()) {
                String key = entry.getKey(); Object value = entry.getValue();
                if (value instanceof String) edit.putString(key, (String) value);
                else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                else if (value instanceof Long) edit.putLong(key, (Long) value);
                else if (value instanceof Float) edit.putFloat(key, (Float) value);
                else if (value instanceof Set<?>) { Set<String> copy = new HashSet<>(); for (Object item : (Set<?>) value) copy.add((String) item); edit.putStringSet(key, copy); }
            }
            require(edit.commit(), "restore " + snapshot.getKey() + " preferences");
        }
    }
    private void cleanupStep(String name, Throwing action) { try { action.run(); } catch (Throwable error) { failure("cleanup: " + name, error); } }
    private <T> T main(Callable<T> task) throws Exception {
        AtomicReference<T> result = new AtomicReference<>(); AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> { try { result.set(task.call()); } catch (Throwable failure) { error.set(failure); } });
        if (error.get() instanceof Exception) throw (Exception) error.get();
        if (error.get() != null) throw new AssertionError("main-thread check", error.get());
        return result.get();
    }
    private static Field member(Object owner, String name) throws Exception { Field value = owner.getClass().getDeclaredField(name); value.setAccessible(true); return value; }
    private static Object field(Object owner, String name) throws Exception { return member(owner, name).get(owner); }
    private static void set(Object owner, String name, Object value) throws Exception { member(owner, name).set(owner, value); }
    private static Object invoke(Object owner, String name, Class<?>[] types, Object... values) throws Exception {
        Method method = owner.getClass().getDeclaredMethod(name, types); method.setAccessible(true); return method.invoke(owner, values);
    }
    private void waitFor(String name, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 25000;
        while (SystemClock.uptimeMillis() < deadline) { if (condition.call()) return; SystemClock.sleep(100); }
        throw new AssertionError("timeout: " + name);
    }
    private void check(String name, Throwing task) { try { task.run(); passed++; log("PASS " + name); } catch (Throwable error) { failure(name, error); } }
    private void failure(String name, Throwable error) { failed++; log("FAIL " + name + "\n" + android.util.Log.getStackTraceString(error)); }
    private void log(String value) { output.append(value).append('\n'); Bundle status = new Bundle(); status.putString("stream", value + "\n"); sendStatus(0, status); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private interface Throwing { void run() throws Exception; }
}
