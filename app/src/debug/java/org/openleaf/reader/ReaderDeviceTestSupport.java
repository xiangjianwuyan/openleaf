package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Debug-only activity launch support for the isolated on-device reader tests. */
final class ReaderDeviceTestSupport {
    private static final String QA_PACKAGE = "org.openleaf.reader.localreaderqa";
    private static final long START_TIMEOUT_MILLIS = 20_000L;

    private ReaderDeviceTestSupport() { }

    static void foreground(Instrumentation owner) throws Exception {
        requireQa(owner);
        String command = "am start -W -n " + QA_PACKAGE + "/org.openleaf.reader.MainActivity";
        ParcelFileDescriptor descriptor = owner.getUiAutomation().executeShellCommand(command);
        if (descriptor == null) throw new IOException("QA foreground command returned no output descriptor");
        ExecutorService reader = Executors.newSingleThreadExecutor();
        Future<String> output = null;
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
            output = reader.submit(() -> {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > 65_536) throw new IOException("QA foreground output exceeded 64 KiB");
                    bytes.write(buffer, 0, count);
                }
                return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            });
            String result;
            try {
                result = output.get(START_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                throw new IOException("QA foreground did not complete within 20 seconds: " + command, timeout);
            }
            boolean ok = false;
            for (String line : result.split("\n")) {
                if ("Status: ok".equals(line.trim())) ok = true;
            }
            if (!ok || result.contains("Error:") || result.contains("Exception") || result.contains("Permission Denial")) {
                throw new IOException("QA foreground command failed: " + result.trim());
            }
        } finally {
            if (output != null) output.cancel(true);
            reader.shutdownNow();
        }
    }

    static Activity start(Instrumentation owner, Intent intent) throws Exception {
        requireQa(owner);
        ComponentName component = intent.getComponent();
        if (component == null || !QA_PACKAGE.equals(component.getPackageName())) {
            throw new IllegalArgumentException("Reader test launch requires an explicit activity in " + QA_PACKAGE);
        }
        Intent launch = new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Instrumentation.ActivityMonitor monitor = owner.addMonitor(component.getClassName(), null, false);
        Handler main = new Handler(Looper.getMainLooper());
        AtomicReference<Throwable> launchError = new AtomicReference<>();
        CountDownLatch dispatched = new CountDownLatch(1);
        long deadline = android.os.SystemClock.uptimeMillis() + START_TIMEOUT_MILLIS;
        Runnable request = () -> {
            try {
                owner.getTargetContext().startActivity(launch);
            } catch (Throwable error) {
                launchError.set(error);
            } finally {
                dispatched.countDown();
            }
        };
        try {
            if (!main.post(request)) throw new IOException("Main looper rejected reader activity launch: " + component);
            if (!dispatched.await(START_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) {
                throw new IOException("Main thread did not dispatch reader activity launch within 20 seconds: " + component);
            }
            if (launchError.get() != null) {
                throw new IOException("Reader activity launch failed: " + component, launchError.get());
            }
            long remaining = deadline - android.os.SystemClock.uptimeMillis();
            Activity activity = remaining > 0 ? monitor.waitForActivityWithTimeout(remaining) : null;
            if (activity == null) {
                throw new IOException("Reader activity was not observed within 20 seconds: " + component
                        + "; QA MainActivity must be foreground; check system activity-start denial logs");
            }
            return activity;
        } finally {
            main.removeCallbacks(request);
            owner.removeMonitor(monitor);
        }
    }

    private static void requireQa(Instrumentation owner) {
        if (!BuildConfig.DEBUG || !QA_PACKAGE.equals(owner.getTargetContext().getPackageName())) {
            throw new IllegalStateException("Reader device tests require the isolated debug QA application: " + QA_PACKAGE);
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("Reader device test launch must run on the instrumentation thread");
        }
    }
}
