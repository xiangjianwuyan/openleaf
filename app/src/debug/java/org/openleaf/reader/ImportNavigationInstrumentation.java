package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.animation.Transformation;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Isolated real-device acceptance for import details and secondary/tertiary Activity motion. */
public final class ImportNavigationInstrumentation extends Instrumentation {
    private Activity folder, tertiary;
    private final StringBuilder report = new StringBuilder();
    private interface Query<T> { T run() throws Exception; }
    private interface Check { boolean run() throws Exception; }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        Throwable failed = null;
        Object task = null;
        List<String> errors = null, savedErrors = null;
        try {
            ReaderDeviceTestSupport.foreground(this);
            Context context = getTargetContext();
            folder = ReaderDeviceTestSupport.start(this, new Intent(context, FolderImportActivity.class));
            await("folder focus", () -> folder.hasWindowFocus());
            motion(folder);
            tertiary = ReaderDeviceTestSupport.start(this, new Intent(context, LocalFilesActivity.class));
            await("tertiary focus", () -> tertiary.hasWindowFocus());
            motion(tertiary);
            ui(() -> { tertiary.finish(); return null; });
            await("return from tertiary", () -> folder.hasWindowFocus());
            report.append("PASS secondary and tertiary edge transitions, 220ms; return restores parent Activity\n");
            Field taskField = FolderImportActivity.class.getDeclaredField("task");
            taskField.setAccessible(true);
            task = taskField.get(null);
            Field errorsField = task.getClass().getDeclaredField("errorList");
            errorsField.setAccessible(true);
            @SuppressWarnings("unchecked") List<String> target = (List<String>) errorsField.get(task);
            errors = target;
            synchronized (errors) {
                savedErrors = new ArrayList<>(errors);
                errors.clear();
                for (int i = 1; i <= 20; i++) errors.add("回归错误" + i + "/书籍文件.epub：「格式或解析」路径或章节信息需要检查；"
                        + "用于检验很长的导入明细仍能完整滚动查看，复制详情与关闭按钮始终可见。".repeat(3));
            }
            Method show = FolderImportActivity.class.getDeclaredMethod("showImportProblems");
            show.setAccessible(true);
            ui(() -> { show.invoke(folder); return null; });
            await("details dialog", () -> node("扫描与导入详情") != null && node("知道了") != null);
            AccessibilityNodeInfo scroll = findScroll(getUiAutomation().getRootInActiveWindow());
            require(scroll != null, "details ScrollView missing");
            Rect scrollBounds = new Rect(), buttonBounds = new Rect();
            scroll.getBoundsInScreen(scrollBounds);
            node("知道了").getBoundsInScreen(buttonBounds);
            require(scrollBounds.bottom <= buttonBounds.top, "details cover close button");
            require(node("复制详情") != null, "copy control missing");
            capture("import-details-top.png");
            int moves = 0;
            for (; moves < 60; moves++) {
                AccessibilityNodeInfo current = findScroll(getUiAutomation().getRootInActiveWindow());
                if (current == null || !current.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break;
                SystemClock.sleep(120);
            }
            require(moves > 0 && moves < 60, "details did not reach the bottom");
            require(node("回归错误20") != null, "last error missing");
            capture("import-details-bottom.png");
            click("复制详情");
            await("copy closes dialog", () -> folder.hasWindowFocus());
            String copied = ui(() -> {
                ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                return clipboard != null && clipboard.hasPrimaryClip()
                        ? clipboard.getPrimaryClip().getItemAt(0).coerceToText(context).toString() : "";
            });
            require(copied.contains("回归错误1/") && copied.contains("回归错误20/"), "copy omitted errors");
            ui(() -> { show.invoke(folder); return null; });
            await("reopened details", () -> node("知道了") != null);
            click("知道了");
            await("dialog dismissed", () -> folder.hasWindowFocus());
            report.append("PASS 20 long errors: bounded scroll, last entry, visible controls, complete copy and close\n");
            result.putString("stream", report + "PASS ImportNavigationInstrumentation\n");
        } catch (Throwable failure) {
            failed = failure;
            result.putString("stream", report + "FAIL " + android.util.Log.getStackTraceString(failure));
        } finally {
            if (errors != null && savedErrors != null) synchronized (errors) { errors.clear(); errors.addAll(savedErrors); }
            try { ui(() -> { if (tertiary != null) tertiary.finish(); if (folder != null) folder.finish(); return null; }); }
            catch (Exception ignored) { }
        }
        finish(failed == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }
    private void motion(Activity activity) throws Exception {
        ui(() -> {
            TypedValue style = new TypedValue();
            require(activity.getTheme().resolveAttribute(android.R.attr.windowAnimationStyle, style, true), "animation style missing");
            TypedArray values = activity.obtainStyledAttributes(style.resourceId, new int[]{
                    android.R.attr.activityOpenEnterAnimation, android.R.attr.activityOpenExitAnimation,
                    android.R.attr.activityCloseEnterAnimation, android.R.attr.activityCloseExitAnimation});
            try {
                int enter = values.getResourceId(0, 0), hold = values.getResourceId(1, 0);
                int returnHold = values.getResourceId(2, 0), exit = values.getResourceId(3, 0);
                require(enter == R.anim.activity_edge_enter && exit == R.anim.activity_edge_exit
                        && hold == R.anim.activity_edge_hold && returnHold == hold, "Activity animation resources differ");
                Animation animation = AnimationUtils.loadAnimation(activity, enter);
                require(animation.getDuration() == 220, "enter duration changed");
                animation.initialize(100, 100, 100, 100);
                animation.setStartTime(0);
                Transformation first = new Transformation(), last = new Transformation();
                animation.getTransformation(0, first); animation.getTransformation(220, last);
                float[] start = new float[9], end = new float[9];
                first.getMatrix().getValues(start); last.getMatrix().getValues(end);
                require(start[2] >= 99 && Math.abs(end[2]) < 1, "entry did not slide in from right");
                Animation back = AnimationUtils.loadAnimation(activity, exit);
                back.initialize(100, 100, 100, 100); back.setStartTime(0);
                first.clear(); last.clear(); back.getTransformation(0, first); back.getTransformation(220, last);
                first.getMatrix().getValues(start); last.getMatrix().getValues(end);
                require(Math.abs(start[2]) < 1 && end[2] >= 99, "return did not slide out to right");
            } finally { values.recycle(); }
            return null;
        });
    }
    private AccessibilityNodeInfo node(String text) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(text);
        for (AccessibilityNodeInfo value : nodes) {
            if (value.isVisibleToUser() && text.contentEquals(value.getText() == null ? "" : value.getText())) return value;
        }
        for (AccessibilityNodeInfo value : nodes) if (value.isVisibleToUser()) return value;
        return null;
    }
    private AccessibilityNodeInfo findScroll(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if ("android.widget.ScrollView".contentEquals(node.getClassName())) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findScroll(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }
    private void click(String text) {
        AccessibilityNodeInfo value = node(text);
        require(value != null, "control not found: " + text);
        require(value.performAction(AccessibilityNodeInfo.ACTION_CLICK), "click failed: " + text);
    }
    private void capture(String name) throws Exception {
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "screenshot failed");
        File output = new File(getTargetContext().getExternalFilesDir(null), "viewport-qa");
        if (!output.isDirectory() && !output.mkdirs()) throw new IllegalStateException("cannot create captures");
        try (FileOutputStream stream = new FileOutputStream(new File(output, name))) {
            require(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream), "capture encode failed");
        } finally { screenshot.recycle(); }
    }
    private <T> T ui(Query<T> query) throws Exception {
        AtomicReference<T> value = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> { try { value.set(query.run()); } catch (Throwable problem) { error.set(problem); } });
        if (error.get() != null) throw new Exception(error.get());
        return value.get();
    }
    private void await(String name, Check check) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 12000;
        do { if (check.run()) return; SystemClock.sleep(80); } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("timeout: " + name);
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
