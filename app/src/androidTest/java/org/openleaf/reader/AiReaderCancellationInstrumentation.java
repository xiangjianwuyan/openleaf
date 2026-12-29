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
        result.putString("stream", failure == null ? "\nPASS: six confirmed payloads and four AI UI cancellation cases\n"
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
        // 使用合成收件端核对最终 HTTP 正文；之后再锁住队列检查任务取消时序。
        verifyDelivery(target, uri);
        CountDownLatch occupying = new CountDownLatch(1);
        aiWorker.execute(() -> {
            occupying.countDown();
            try { gate.await(); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        });
        require(occupying.await(5, TimeUnit.SECONDS), "AI executor occupied before enabling fixture credentials");
        require(AiClient.save(target, true, UUID.randomUUID().toString(), "https://reader-cancel.invalid/v1/chat/completions"), "fixture configuration");
        require(AiClient.ready(target), "valid fixture configuration");
    }

    private final java.util.concurrent.BlockingQueue<String> deliveries = new java.util.concurrent.LinkedBlockingQueue<>();

    /** 仅在隔离测试进程替换 HTTP 客户端，拦截真实序列化请求；不给外部服务发送任何测试数据。 */
    private void verifyDelivery(Context target, Uri uri) throws Exception {
        Field transportField = AiClient.class.getDeclaredField("TRANSPORT");
        transportField.setAccessible(true);
        Object transport = transportField.get(null);
        Field clientField = AiHttpTransport.class.getDeclaredField("client");
        clientField.setAccessible(true);
        okhttp3.OkHttpClient previous = (okhttp3.OkHttpClient) clientField.get(transport);
        clientField.set(transport, previous.newBuilder().addInterceptor(chain -> {
            okio.Buffer body = new okio.Buffer();
            chain.request().body().writeTo(body);
            deliveries.add(chain.request().url().host() + "\n" + body.readUtf8());
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK").body(okhttp3.ResponseBody.create(
                            okhttp3.MediaType.get("application/json"), "{\"content\":\"测试返回\"}")).build();
        }).build());
        try {
            AiClient.save(target, false, "", "https://preview.invalid/v1");
            main(() -> { invoke("translateSelection", new Class<?>[]{String.class}, "关闭服务"); return null; });
            click("译为中文");
            idle();
            click("关闭");
            require(AiClient.save(target, true, UUID.randomUUID().toString(), "https://preview.invalid/v1"), "fixture ready");
            main(() -> { invoke("translateSelection", new Class<?>[]{String.class}, "文".repeat(1499) + "🌱尾"); return null; });
            click("译为中文");
            verifyConfirmed("preview.invalid");
            click("关闭");
            main(() -> { invoke("showChapterMindMap", new Class<?>[0]); return null; });
            click("AI 深度提炼导图");
            verifyConfirmed("preview.invalid");
            click("关闭");
            main(() -> { invoke("summarizeCurrentChapter", new Class<?>[0]); return null; });
            verifyConfirmed("preview.invalid");
            click("关闭");
            cleaner(target, uri);
            epub(target);
            require(deliveries.isEmpty(), "unexpected duplicate delivery");
        } finally { clientField.set(transport, previous); }
    }

    /** 对照界面实际展示的整段文本和 HTTP 收件端，包含裁剪边界、换行及标题。 */
    private void verifyConfirmed(String host) throws Exception {
        await("confirmation visible", () -> main(() -> findText("确认发送", true) != null));
        String preview = main(() -> {
            View button = findText("确认发送", true);
            TextView message = button.getRootView().findViewById(android.R.id.message);
            return message.getText().toString();
        });
        int split = preview.indexOf("\n\n");
        require(split > 0 && preview.substring(0, split).contains(host), "destination visible");
        require(deliveries.isEmpty(), "delivered before permission");
        click("确认发送");
        String received = deliveries.poll(6, TimeUnit.SECONDS);
        require(received != null && received.startsWith(host + "\n"), "confirmed host");
        String prompt = new org.json.JSONObject(received.substring(host.length() + 1))
                .getJSONArray("messages").getJSONObject(0).getString("content");
        require(prompt.endsWith(preview.substring(split + 2)), "actual body must end in exact preview");
        passed++;
    }

    private static Object value(Activity page, String name) throws Exception {
        Field field = page.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(page);
    }

    /** 选文件、切换方式和勾选清洁选项不得自动发网；本地和远端各自使用已确认的地址。 */
    private void cleaner(Context target, Uri uri) throws Exception {
        SharedPreferences prefs = target.getSharedPreferences("text_cleaner", 0);
        String endpoint = prefs.getString("local_endpoint", null), key = prefs.getString("local_key", null);
        prefs.edit().putString("local_endpoint", "https://127.0.0.1:8443/v1").remove("local_key").commit();
        TextCleanerActivity page = (TextCleanerActivity) ReaderDeviceTestSupport.start(this,
                new Intent(target, TextCleanerActivity.class));
        try {
            main(() -> { ((android.widget.Spinner) value(page, "method")).setSelection(2); return null; });
            await("model mode", () -> main(() -> value(page, "modelPreview") != null));
            main(() -> { page.onActivityResult(71, Activity.RESULT_OK, new Intent().setData(uri)); return null; });
            await("model file", () -> main(() -> value(page, "modelSource") != null));
            main(() -> { ((View) value(page, "removeAds")).performClick(); return null; });
            click("预览待发送全文");
            click("取消");
            click("预览待发送全文");
            verifyConfirmed("preview.invalid");
            await("cloud settled", () -> main(() -> value(page, "activeAiRequest") == null));
            main(() -> { ((android.widget.Spinner) value(page, "method")).setSelection(3); return null; });
            await("local mode", () -> main(() -> value(page, "localEndpoint") != null));
            click("预览待发送全文");
            verifyConfirmed("127.0.0.1");
            await("local settled", () -> main(() -> value(page, "activeAiRequest") == null));
        } finally {
            main(() -> { page.finish(); return null; });
            prefs.edit().putString("local_endpoint", endpoint).putString("local_key", key).commit();
        }
        await("return from cleaner", () -> main(reader::hasWindowFocus));
    }

    private void epub(Context target) throws Exception {
        Method fixtureBytes = EpubReaderInstrumentation.class.getDeclaredMethod("epubBytes");
        fixtureBytes.setAccessible(true);
        File file = File.createTempFile("ai-fixture-", ".epub", target.getCacheDir());
        File pack = File.createTempFile("ai-fixture-", ".olbook", target.getCacheDir());
        Files.write(file.toPath(), (byte[]) fixtureBytes.invoke(null));
        try (var out = new java.io.FileOutputStream(pack)) {
            TaggedBookPackage.write(out, file, "AI EPUB", "epub", java.util.Collections.emptyList());
        }
        var imported = store.importTagged(Uri.fromFile(pack), null);
        EpubActivity page = (EpubActivity) ReaderDeviceTestSupport.start(this,
                new Intent(target, EpubActivity.class).putExtra("bookId", imported.book.id).putExtra("title", "AI EPUB"));
        try {
            await("EPUB ready", () -> main(() -> Boolean.TRUE.equals(value(page, "pageReady"))));
            Method show = EpubActivity.class.getDeclaredMethod("previewTranslation", String.class);
            show.setAccessible(true);
            main(() -> { show.invoke(page, "EPUB 选段"); return null; });
            click("译为简体中文");
            verifyConfirmed("preview.invalid");
            click("关闭");
        } finally {
            main(() -> { page.finish(); return null; });
            await("EPUB closed", () -> main(page::isDestroyed));
            if (!imported.duplicate) store.remove(imported.book);
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(pack.toPath());
        }
        await("return from EPUB", () -> main(reader::hasWindowFocus));
    }

    private void translation() throws Exception {
        main(() -> { invoke("translateSelection", new Class<?>[]{String.class}, "翻译选段，本地取消用例。"); return null; });
        // 打开、选语言、拒绝以及更换服务均不得创建任务。用阻塞队列观察确认的准确时机。
        idle();
        click("译为中文");
        idle();
        click("取消");
        idle();
        click("译为英文");
        require(AiClient.save(getTargetContext(), true, UUID.randomUUID().toString(),
                "https://second.invalid/v1"), "change fixture destination");
        click("确认发送");
        idle();
        click("译为中文");
        click("确认发送");
        Pending first = pending();
        click("译为英文");
        idle();
        click("确认发送");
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
        idle();
        click("确认发送");
        Pending request = pending();
        click("关闭");
        awaitCancelled(request, "mind map close");
        passed++;
    }

    private void summary() throws Exception {
        main(() -> { invoke("summarizeCurrentChapter", new Class<?>[0]); return null; });
        idle();
        click("确认发送");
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
        idle();
        click("确认发送");
        Pending request = pending();
        require(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME), "background activity via Home");
        awaitCancelled(request, "background pause");
        passed++;
    }

    private void idle() throws Exception {
        require(main(() -> field("activeAiRequest") == null && field("aiFuture") == null),
                "no request or queued work before confirmation");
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
