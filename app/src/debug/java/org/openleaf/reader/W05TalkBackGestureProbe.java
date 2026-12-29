package org.openleaf.reader;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

public final class W05TalkBackGestureProbe extends Instrumentation {
    private boolean focusControl;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        focusControl = args != null && "true".equals(args.getString("focusControl"));
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            String pkg = getTargetContext().getPackageName();
            require(pkg.equals("org.openleaf.reader.w05comparenew"), "not a disposable QA package");
            UiAutomation ui = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            shell(ui, "am start -W -n " + pkg + "/org.openleaf.reader.MainActivity");
            AccessibilityManager manager = getTargetContext().getSystemService(AccessibilityManager.class);
            ui.waitForIdle(250, 5000);
            require(manager.isTouchExplorationEnabled(), "screen reader touch exploration is off");
            String initial = focus(ui, pkg);
            if (focusControl) {
                String first = directFocus(ui, pkg, "切换到媒体", initial);
                String second = directFocus(ui, pkg, "切换到书库", first);
                report.putString("stream", "\nPASS W05 direct focus observer control: " + initial + " -> " + first + " -> " + second + "\n");
                finish(-1, report);
                return;
            }
            String first = keyboard(ui, pkg, "KEYCODE_DPAD_RIGHT", initial);
            String second = keyboard(ui, pkg, "KEYCODE_DPAD_RIGHT", first);
            String back = keyboard(ui, pkg, "KEYCODE_DPAD_LEFT", second);
            require(first.equals(back), "reverse focus differs: " + first + " / " + back);
            require(manager.isTouchExplorationEnabled(), "touch exploration stopped during gesture run");
            report.putString("stream", "\nPASS W05 TalkBack keyboard focus: " + (initial.isEmpty() ? "<none>" : initial) + " -> " + first + " -> " + second + " -> " + back + "\n");
            finish(-1, report);
        } catch (Exception e) {
            report.putString("stream", android.util.Log.getStackTraceString(e));
            finish(1, report);
        }
    }

    private static String directFocus(UiAutomation ui, String pkg, String expected, String before) throws Exception {
        require(!expected.equals(before), "observer needs a different focus target: " + expected);
        AccessibilityNodeInfo target = null;
        for (AccessibilityNodeInfo node : root(ui, pkg).findAccessibilityNodeInfosByText(expected)) {
            if (expected.equals(label(node)) && node.isVisibleToUser() && node.isClickable()) {
                target = node;
                break;
            }
        }
        require(target != null, "missing control target: " + expected);
        AccessibilityNodeInfo selected = target;
        AccessibilityEvent event = ui.executeAndWaitForEvent(() -> require(
                selected.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS),
                "control focus rejected: " + expected),
                candidate -> candidate.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                        && pkg.contentEquals(candidate.getPackageName()) && expected.equals(label(candidate.getSource())), 3500);
        try {
            require(expected.equals(focus(ui, pkg)), "current focus did not match event: " + expected);
            return expected;
        } finally { event.recycle(); }
    }

    private static String keyboard(UiAutomation ui, String pkg, String arrow, String before) throws Exception {
        root(ui, pkg);
        AccessibilityEvent event;
        try {
            event = ui.executeAndWaitForEvent(() -> {
                try { shell(ui, "input keyboard keycombination KEYCODE_ALT_LEFT " + arrow); }
                catch (Exception e) { throw new IllegalStateException(e); }
            }, candidate -> candidate.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                    && pkg.contentEquals(candidate.getPackageName()) && !label(candidate.getSource()).isEmpty()
                    && !label(candidate.getSource()).equals(before), 3500);
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new IllegalStateException("no QA keyboard focus event: " + arrow + ", before=" + before
                    + ", current=" + focus(ui, pkg));
        }
        try {
            String after = focus(ui, pkg);
            require(after.equals(label(event.getSource())) && !after.equals(before), "focus did not match event");
            return after;
        } finally { event.recycle(); }
    }

    private static String explore(UiAutomation ui, String pkg, Rect target, String expected) throws Exception {
        String before = focus(ui, pkg);
        require(!expected.equals(before), "already focused: " + expected);
        AccessibilityEvent event;
        try {
            event = ui.executeAndWaitForEvent(() -> {
                long start = SystemClock.uptimeMillis();
                int x = target.centerX();
                int y = target.centerY();
                touch(ui, start, MotionEvent.ACTION_DOWN, x, y - 8);
                try {
                    for (int i = 0; i < 4; i++) {
                        SystemClock.sleep(80);
                        touch(ui, start, MotionEvent.ACTION_MOVE, x, y - 4 + i * 3);
                    }
                    SystemClock.sleep(220);
                } finally {
                    touch(ui, start, MotionEvent.ACTION_UP, x, y + 5);
                }
            }, candidate -> candidate.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                    && pkg.contentEquals(candidate.getPackageName()) && expected.equals(label(candidate.getSource())), 4000);
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new IllegalStateException("no QA focus event for exploration: " + before + " -> " + expected
                    + ", current=" + focus(ui, pkg));
        }
        try {
            String after = focus(ui, pkg);
            require(expected.equals(after), "unexpected current focus: " + after);
            return after;
        } finally {
            event.recycle();
        }
    }

    private static void touch(UiAutomation ui, long start, int action, int x, int y) {
        MotionEvent.PointerProperties finger = new MotionEvent.PointerProperties();
        finger.id = 0;
        finger.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords point = new MotionEvent.PointerCoords();
        point.x = x;
        point.y = y;
        point.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        point.size = 1f;
        MotionEvent input = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1,
                new MotionEvent.PointerProperties[]{finger}, new MotionEvent.PointerCoords[]{point},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { require(ui.injectInputEvent(input, true), "touch injection rejected: " + action); }
        finally { input.recycle(); }
    }

    private static Rect bounds(AccessibilityNodeInfo node, String name) {
        for (AccessibilityNodeInfo hit : node.findAccessibilityNodeInfosByText(name)) {
            if (name.equals(label(hit)) && hit.isVisibleToUser() && hit.isClickable()) {
                Rect rect = new Rect();
                hit.getBoundsInScreen(rect);
                require(rect.width() > 20 && rect.height() > 20, "target too small: " + name);
                return rect;
            }
        }
        throw new IllegalStateException("QA navigation target not found: " + name);
    }

    private static AccessibilityNodeInfo root(UiAutomation ui, String pkg) {
        AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        require(root != null && pkg.contentEquals(root.getPackageName()), "QA shelf is not the active window");
        return root;
    }

    private static String focus(UiAutomation ui, String pkg) {
        return label(root(ui, pkg).findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY));
    }

    private static String label(AccessibilityNodeInfo node) {
        if (node == null) return "";
        CharSequence label = node.getContentDescription();
        if (label == null || label.length() == 0) label = node.getText();
        return label == null ? "" : label.toString();
    }

    private static void shell(UiAutomation ui, String command) throws Exception {
        try (ParcelFileDescriptor.AutoCloseInputStream out = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))) {
            byte[] buffer = new byte[1024];
            while (out.read(buffer) != -1) { /* drain until completion */ }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
