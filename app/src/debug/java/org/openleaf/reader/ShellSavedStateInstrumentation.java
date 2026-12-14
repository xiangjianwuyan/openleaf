package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class ShellSavedStateInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Activity activity = null;
        CountDownLatch releaseReads = new CountDownLatch(1);
        try {
            if (!getTargetContext().getPackageName().equals("org.openleaf.reader.localreaderqa")) {
                throw new IllegalStateException("Requires the isolated QA package");
            }
            var field = OpenLeafNativeModule.class.getDeclaredField("LIBRARY_READS");
            field.setAccessible(true);
            ThreadPoolExecutor library = (ThreadPoolExecutor) field.get(null);
            CountDownLatch readersBusy = new CountDownLatch(library.getCorePoolSize());
            for (int i = 0; i < library.getCorePoolSize(); i++) {
                library.execute(() -> {
                    readersBusy.countDown();
                    try {
                        releaseReads.await(12, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            if (!readersBusy.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Could not delay library reads");
            }
            activity = startActivitySync(new Intent(getTargetContext(), RnShellActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            awaitText("首次读取可能需要一些时间", true);
            releaseReads.countDown();
            awaitText("首次读取可能需要一些时间", false);
            Activity shell = activity;
            Bundle state = new Bundle();
            runOnMainSync(() -> {
                ViewGroup content = shell.findViewById(android.R.id.content);
                ViewGroup reactRoot = (ViewGroup) content.getChildAt(0);
                TextView fixture = new TextView(shell);
                fixture.setId(View.generateViewId());
                fixture.setFreezesText(true);
                fixture.setText("A".repeat(1_050_000));
                reactRoot.addView(fixture);
                try {
                    callActivityOnSaveInstanceState(shell, state);
                } finally {
                    reactRoot.removeView(fixture);
                }
            });
            Parcel parcel = Parcel.obtain();
            int bytes;
            try {
                parcel.writeBundle(state);
                bytes = parcel.dataSize();
            } finally {
                parcel.recycle();
            }
            if (bytes >= 64 * 1024) throw new AssertionError("RN shell saved state: " + bytes + " bytes");
            result.putString("stream", "\nPASS RN shelf guidance appears during the read and clears after it\n"
                    + "PASS RN shell saved state: " + bytes + " bytes\n");
        } catch (Throwable failure) {
            result.putString("stream", "\nFAIL " + android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
            return;
        } finally {
            releaseReads.countDown();
            if (activity != null) runOnMainSync(activity::finish);
        }
        finish(Activity.RESULT_OK, result);
    }

    private void awaitText(String text, boolean visible) {
        long deadline = SystemClock.uptimeMillis() + 9_000;
        do {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null && getTargetContext().getPackageName().contentEquals(root.getPackageName())) {
                boolean shown = !root.findAccessibilityNodeInfosByText(text).isEmpty();
                if (shown == visible) return;
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Expected shelf guidance to be " + (visible ? "shown" : "cleared"));
    }
}
