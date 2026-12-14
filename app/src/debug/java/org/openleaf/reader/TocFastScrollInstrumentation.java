package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** On-device contract tests for the shared directory rail; isolated QA application only. */
public final class TocFastScrollInstrumentation extends Instrumentation {
    private Activity activity;
    private AlertDialog dialog;
    private RecordingListView list;
    private TocFastScroller scroller;
    private EditText search;
    private View rail;
    private int navigations;
    private final StringBuilder report = new StringBuilder();
    private int passed;
    private interface Query<T> { T run() throws Exception; }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Throwable failure = null;
        try {
            ReaderDeviceTestSupport.foreground(this);
            activity = ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
            ui(() -> { openFixture(); return null; });
            waitForIdleSync();
            ui(() -> {
                require(rail.getHeight() > 0 && scroller.getWidth() > 0, "rail was not laid out");
                touch(MotionEvent.ACTION_DOWN, 0);
                touch(MotionEvent.ACTION_MOVE, -100);
                require(list.lastSelection == 0, "drag above top must clamp to first row");
                require(previewContains("1 / 10000  真实标题 0"), "first title preview missing or displays integer adapter item");
                touch(MotionEvent.ACTION_MOVE, rail.getHeight() + 100);
                require(list.lastSelection == 9999, "drag below bottom must clamp to last row");
                require(previewContains("10000 / 10000  真实标题 9999"), "last title preview missing");
                touch(MotionEvent.ACTION_MOVE, (rail.getHeight() - 1) / 2f);
                require(list.lastSelection == 5000, "10k midpoint mapping must round to row 5000");
                touch(MotionEvent.ACTION_UP, (rail.getHeight() - 1) / 2f);
                require(!previewContains("真实标题"), "preview remained visible after release");
                require(navigations == 0 && dialog.isShowing(), "drag navigated or dismissed directory");
                return null;
            });
            ok("10000 integer rows: first/middle/last bounds, actual titles, drag never navigates");
            ui(() -> {
                // Start on the lane, then activate search before the finger releases.
                touch(MotionEvent.ACTION_DOWN, rail.getHeight() / 4f);
                search.setText("标题");
                int selected = list.lastSelection;
                require(rail.getVisibility() == View.GONE, "nonempty search must hide rail");
                require(!rail.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null),
                        "disabled rail accepted accessibility scroll");
                touch(MotionEvent.ACTION_MOVE, rail.getHeight());
                touch(MotionEvent.ACTION_UP, rail.getHeight());
                require(list.lastSelection == selected && navigations == 0,
                        "search disable allowed in-flight drag/navigation");
                search.setText("");
                require(rail.getVisibility() == View.VISIBLE, "clearing search must restore rail");
                search.setText(" ");
                require(rail.getVisibility() == View.GONE, "nonempty whitespace search must also hide rail");
                search.setText("");
                return null;
            });
            ok("search disables touch/accessibility mid-drag and restores after clear");
            ui(() -> {
                Bundle progress = new Bundle();
                progress.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 10000);
                require(rail.performAccessibilityAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), progress), "range action rejected");
                require(list.lastSelection == 9999, "range action did not reach last row");
                require(rail.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null), "scroll action rejected");
                require(list.lastSelection < 9999 && navigations == 0, "accessibility action navigated");
                progress.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, -Float.MAX_VALUE);
                rail.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), progress);
                require(list.lastSelection == 0, "out-of-range accessibility value did not clamp before conversion");
                progress.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN);
                require(!rail.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), progress),
                        "NaN accessibility progress must be rejected");
                scroller.setAvailable(false); // The same switch used by the local chapter-outline branch.
                require(rail.getVisibility() == View.GONE, "outline disable did not hide rail");
                scroller.setAvailable(true);
                list.performItemClick(null, 7, 7);
                require(navigations == 1, "normal row selection listener was lost");
                return null;
            });
            ok("accessible range/scroll actions only move list; outline disable and row tap preserved");
            ui(() -> {
                dialog.dismiss();
                list = new RecordingListView(activity);
                list.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1,
                        new String[]{"章节识别规则…", "第一章", "第二章"}));
                navigations = 0;
                list.setOnItemClickListener((parent, view, position, id) -> navigations++);
                scroller = new TocFastScroller(list, 1, null);
                scroller.setAvailable(true);
                dialog = new AlertDialog.Builder(activity).setView(scroller).create();
                dialog.show();
                scroller.getLayoutParams().height = Ui.dp(activity, 200);
                scroller.requestLayout();
                rail = findRail(scroller);
                return null;
            });
            waitForIdleSync();
            ui(() -> {
                touch(MotionEvent.ACTION_DOWN, 0);
                require(list.lastSelection == 1 && previewContains("1 / 2  第一章"),
                        "settings row counted as chapter or first chapter skipped");
                touch(MotionEvent.ACTION_CANCEL, 0);
                require(navigations == 0 && !previewContains("1 / 2  第一章"), "cancel navigated or retained preview");
                return null;
            });
            ok("nonchapter header excluded from ordinal and drag range; cancellation is inert");
        } catch (Throwable error) {
            failure = error;
            report.append("FAIL ").append(android.util.Log.getStackTraceString(error));
        } finally {
            try { ui(() -> { if (dialog != null) dialog.dismiss(); if (activity != null) activity.finish(); return null; }); }
            catch (Exception cleanup) { if (failure == null) failure = cleanup; report.append("FAIL cleanup ").append(cleanup); }
        }
        result.putString("stream", report + "PASS " + passed + " / FAIL " + (failure == null ? 0 : 1) + "\n");
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private static final class RecordingListView extends ListView {
        int lastSelection = -1;
        RecordingListView(Activity context) { super(context); }
        @Override public void setSelection(int position) { lastSelection = position; super.setSelection(position); }
    }

    private void openFixture() {
        LinearLayout panel = Ui.column(activity);
        search = new EditText(activity);
        panel.addView(search);
        list = new RecordingListView(activity);
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < 10000; i++) indexes.add(i);
        list.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, indexes));
        list.setOnItemClickListener((parent, view, position, id) -> navigations++);
        scroller = new TocFastScroller(list, 0, position -> "真实标题 " + list.getAdapter().getItem(position));
        panel.addView(scroller, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 260)));
        scroller.setAvailable(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { scroller.setAvailable(s.length() == 0); }
            @Override public void afterTextChanged(Editable s) { }
        });
        dialog = new AlertDialog.Builder(activity).setTitle("目录快拖回归").setView(panel).create();
        dialog.show();
        rail = findRail(scroller);
    }

    private void touch(int action, float y) {
        // Dispatch at the wrapper so touch routing, capture and list isolation are exercised too.
        int[] lane = new int[2]; rail.getLocationOnScreen(lane);
        int[] root = new int[2]; scroller.getLocationOnScreen(root);
        MotionEvent event = MotionEvent.obtain(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), action,
                lane[0] - root[0] + rail.getWidth() / 2f, lane[1] - root[1] + y, 0);
        try { scroller.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private boolean previewContains(String text) { return containsVisible(scroller, text); }
    private static boolean containsVisible(View view, String text) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) return true;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            if (containsVisible(((ViewGroup) view).getChildAt(i), text)) return true;
        return false;
    }
    private static View findRail(View view) {
        if (String.valueOf(view.getContentDescription()).startsWith("目录快速滚动")) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View found = findRail(((ViewGroup) view).getChildAt(i)); if (found != null) return found;
        }
        return null;
    }
    private void ok(String label) { passed++; report.append("PASS ").append(label).append('\n'); }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private <T> T ui(Query<T> query) throws Exception {
        AtomicReference<T> result = new AtomicReference<>(); AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> { try { result.set(query.run()); } catch (Throwable error) { failure.set(error); } });
        if (failure.get() != null) throw new Exception("UI assertion failed", failure.get());
        return result.get();
    }
}
