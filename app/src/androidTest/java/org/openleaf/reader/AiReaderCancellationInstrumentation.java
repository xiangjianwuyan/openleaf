package org.openleaf.reader;

import android.accessibilityservice.AccessibilityService;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.Button;
import android.widget.TextView;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Runs the real ReaderActivity dialogs with AI work held in a local executor queue. */
@TargetApi(29)
public final class AiReaderCancellationInstrumentation extends Instrumentation {
    private static final String QA = "org.openleaf.reader.localreaderqa";
    private ReaderActivity reader;
    private BookStore store;
    private BookStore.Book book;
    private File fixture;
    private SharedPreferences prefs;
    private Map<String, ?> prior;
    private ExecutorService aiWorker;
    private final CountDownLatch gate = new CountDownLatch(1);
    private int passed;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Throwable failure = null;
        try {
            Context target = getTargetContext();
            require(BuildConfig.DEBUG && QA.equals(target.getPackageName()), "isolated QA package required");
            require(Build.VERSION.SDK_INT >= 29, "API 29+ required to inspect dialog windows");
            prefs = target.getSharedPreferences("ai_settings", Context.MODE_PRIVATE);
            prior = prefs.getAll();
            ReaderDeviceTestSupport.foreground(this);
            provision(target);
            translation();
            mindMap();
            summary();
            background();
        } catch (Throwable error) {
            failure = error;
        } finally {
            try { cleanup(); }
            catch (Throwable error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
        }
        Bundle result = new Bundle();
        result.putInt("passed", passed);
        result.putInt("failed", failure == null ? 0 : 1);
        result.putString("stream", failure == null ? "\nPASS: four ReaderActivity AI UI cancellation cases\n"
                : "\nFAIL: " + android.util.Log.getStackTraceString(failure) + "\n");
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void provision(Context target) throws Exception {
        String marker = "OpenLeaf AI cancellation fixture " + UUID.randomUUID();
        String documentId = "ai-reader-cancel-" + UUID.randomUUID() + "/fixture.txt";
        File candidate = BulkFixtureProvider.fixtureFile(target, documentId);
        File parent = candidate.getParentFile();
        require((parent.isDirectory() || parent.mkdirs()) && !candidate.exists(), "fresh fixture in provider directory");
        fixture = candidate;
        StringBuilder content = new StringBuilder("第一章 本地测试\n");
        for (int i = 0; i < 80; i++) content.append(marker).append('\n');
        Files.write(fixture.toPath(), content.toString().getBytes(StandardCharsets.UTF_8));
        store = new BookStore(target);
        Uri uri = DocumentsContract.buildDocumentUri(QA + ".debugfixtures", documentId);
        book = store.importUri(uri);
        require(book != null, "fixture import");
        Intent intent = new Intent(target, ReaderActivity.class).putExtra("bookId", book.id).putExtra("title", book.title);
        reader = (ReaderActivity) ReaderDeviceTestSupport.start(this, intent);
        await("reader shows the exact fixture", () -> main(() -> {
            TextView text = (TextView) field("text");
            return text != null && text.getText().toString().contains(marker);
        }));
        aiWorker = (ExecutorService) field("aiWorker");
        CountDownLatch occupying = new CountDownLatch(1);
        aiWorker.execute(() -> {
            occupying.countDown();
            try { gate.await(); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        });
        require(occupying.await(5, TimeUnit.SECONDS), "AI executor occupied before enabling fixture credentials");
        require(AiClient.save(target, true, "local-fixture-key-" + UUID.randomUUID(), "https://reader-cancel.invalid/v1/chat/completions"), "fixture configuration");
        require(AiClient.ready(target), "valid fixture configuration");
    }

    private void translation() throws Exception {
        main(() -> { invoke("translateSelection", new Class<?>[]{String.class}, "翻译选段，本地取消用例。"); return null; });
        Pending first = pending();
        click("译为英文");
        Pending latest = pending();
        require(first.request != latest.request && first.request.isCancelled() && first.future.isCancelled(), "language switch cancels prior request and task");
        main(() -> {
            require(Boolean.FALSE.equals(invoke("finishAiRequest", new Class<?>[]{AiClient.Request.class}, first.request)),
                    "late result is rejected");
            require(field("activeAiRequest") == latest.request && findText("正在翻译为English…", false) != null,
                    "stale reply does not claim latest request or disturb its waiting UI");
            return null;
        });
        click("关闭");
        awaitCancelled(latest, "translation dialog close");
        passed++;
    }

    private void mindMap() throws Exception {
        main(() -> { invoke("showChapterMindMap", new Class<?>[0]); return null; });
        click("AI 深度提炼导图");
        Pending request = pending();
        click("关闭");
        awaitCancelled(request, "mind map close");
        passed++;
    }

    private void summary() throws Exception {
        main(() -> { invoke("summarizeCurrentChapter", new Class<?>[0]); return null; });
        Pending request = pending();
        click("取消请求");
        awaitCancelled(request, "summary cancel button");
        await("summary progress disappears", () -> main(() -> findText("正在请求 AI 摘要…", false) == null));
        main(() -> {
            require(Boolean.FALSE.equals(invoke("finishAiRequest", new Class<?>[]{AiClient.Request.class}, request.request)),
                    "late summary cannot reopen result or fallback");
            return null;
        });
        passed++;
    }

    private void background() throws Exception {
        main(() -> { invoke("summarizeCurrentChapter", new Class<?>[0]); return null; });
        Pending request = pending();
        require(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME), "background activity via Home");
        awaitCancelled(request, "background pause");
        passed++;
    }

    private Pending pending() throws Exception {
        return main(() -> {
            AiClient.Request request = (AiClient.Request) field("activeAiRequest");
            Future<?> future = (Future<?>) field("aiFuture");
            require(request != null && !request.isCancelled() && future != null && !future.isDone(), "new request owns a queued future");
            return new Pending(request, future);
        });
    }

    private void awaitCancelled(Pending pending, String label) throws Exception {
        await(label, () -> main(() -> pending.request.isCancelled() && pending.future.isCancelled()
                && field("activeAiRequest") == null && field("aiFuture") == null));
    }

    private void click(String label) throws Exception {
        await("visible button " + label, () -> main(() -> {
            View button = findText(label, true);
            return button != null && button.performClick();
        }));
    }

    private static View findText(String exact, boolean button) {
        for (View window : WindowInspector.getGlobalWindowViews()) {
            View found = findText(window, exact, button);
            if (found != null) return found;
        }
        return null;
    }

    private static View findText(View view, String exact, boolean button) {
        if (!view.isShown()) return null;
        if (view instanceof TextView && (!button || view instanceof Button && view.isEnabled())
                && exact.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), exact, button);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void cleanup() throws Exception {
        try {
            // Drain no fixture jobs: shutdown while the gate is still closed, even on assertion failure.
            if (aiWorker != null) aiWorker.shutdownNow();
            if (reader != null) {
                main(() -> { reader.finish(); return null; });
                await("reader destroyed", () -> main(reader::isDestroyed));
                require(((ExecutorService) field("worker")).awaitTermination(10, TimeUnit.SECONDS), "reader worker closed");
            }
        } finally {
            gate.countDown();
            if (prior != null) {
                SharedPreferences.Editor edit = prefs.edit();
                for (String key : new String[]{"ai_enabled", "ai_api_key", "ai_endpoint"}) {
                    Object previous = prior.get(key);
                    if (previous instanceof Boolean) edit.putBoolean(key, (Boolean) previous);
                    else if (previous instanceof String) edit.putString(key, (String) previous);
                    else edit.remove(key);
                }
                edit.apply();
            }
            try { if (book != null) store.remove(book); }
            finally {
                if (fixture != null) {
                    Files.deleteIfExists(fixture.toPath());
                }
            }
        }
    }

    private Object field(String name) throws Exception {
        Field field = ReaderActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(reader);
    }

    private Object invoke(String name, Class<?>[] types, Object... args) throws Exception {
        Method method = ReaderActivity.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(reader, args);
    }

    private <T> T main(Callable<T> operation) throws Exception {
        AtomicReference<T> value = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try { value.set(operation.call()); }
            catch (Throwable failure) { error.set(failure); }
        });
        if (error.get() != null) throw new AssertionError("reader main thread", error.get());
        return value.get();
    }

    private static void await(String label, Callable<Boolean> check) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 8_000;
        do {
            if (check.call()) return;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Timed out: " + label);
    }

    private static void require(boolean satisfied, String label) {
        if (!satisfied) throw new AssertionError(label);
    }

    private static final class Pending {
        final AiClient.Request request;
        final Future<?> future;
        Pending(AiClient.Request request, Future<?> future) { this.request = request; this.future = future; }
    }
}
