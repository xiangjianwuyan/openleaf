package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadUseCase;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.concurrent.FutureTask;

/** Device-only reproduction of a process exit after publish and before the SQLite checkpoint. */
public final class OpdsRestartInstrumentation extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); args = arguments; start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context app = getTargetContext().getApplicationContext();
            require(BuildConfig.DEBUG && "org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "isolated QA required");
            String token = args.getString("token", "");
            require(token.matches("[a-f0-9]{32}"), "unique fixture token required");
            String id = "qa-opds-" + token;
            byte[] text = ("第一章 QA\n\nOpenLeaf restart fixture " + token + "\n").getBytes(StandardCharsets.UTF_8);
            SqliteJobRepository jobs = new SqliteJobRepository(app);
            File marker = new File(app.getFilesDir(), id + ".ready");
            File downloads = new File(app.getFilesDir(), "downloads");
            if ("seed".equals(args.getString("phase"))) seed(jobs, id, text, marker, downloads);
            else if ("resume".equals(args.getString("phase"))) resume(app, jobs, id, text, marker, downloads);
            else if ("cleanup".equals(args.getString("phase"))) cleanup(app, jobs, id, text, marker, downloads);
            else if ("pause".equals(args.getString("phase"))) pause(app, jobs, id, text, downloads);
            else if ("video-index".equals(args.getString("phase"))) videoIndex(app, jobs, id, text, downloads);
            else if ("tls-seed".equals(args.getString("phase")) || "tls-resume".equals(args.getString("phase"))
                    || "tls-pause".equals(args.getString("phase")))
                tlsRestart(app, jobs, id, text, marker, downloads);
            else throw new IllegalArgumentException("missing phase");
            result.putInt("failed", 0);
            result.putString("stream", "cleanup".equals(args.getString("phase")) ? "PASS: owned fixture cleaned"
                    : "pause".equals(args.getString("phase")) ? "PASS: task-center pause and byte-exact same-task range resume"
                    : "video-index".equals(args.getString("phase")) ? "PASS: task-center video registration from completed SQLite item"
                    : "tls-pause".equals(args.getString("phase")) ? ("true".equals(args.getString("video"))
                        ? "PASS: task-center HTTPS video pause and exact bytes indexed"
                        : "PASS: task-center HTTPS pause and exact bytes imported once")
                    : "tls-resume".equals(args.getString("phase")) ? ("true".equals(args.getString("video"))
                        ? "PASS: task-center HTTPS video restart and exact bytes indexed"
                        : "PASS: task-center HTTPS restart and exact bytes imported once")
                    : "PASS: process restart, task-center click, original path and one verified import");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putInt("failed", 1);
            result.putString("stream", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void tlsRestart(Context app, SqliteJobRepository jobs, String id, byte[] text, File marker, File downloads) throws Exception {
        boolean seed = "tls-seed".equals(args.getString("phase"));
        boolean pause = "tls-pause".equals(args.getString("phase"));
        int port = Integer.parseInt(args.getString("port", "0"));
        require(port > 0 && port <= 65535, "loopback fixture port");
        var certificate = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(android.util.Base64.decode(args.getString("cert", ""), android.util.Base64.DEFAULT)));
        var trust = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType());
        trust.load(null, null);
        trust.setCertificateEntry("qa-loopback", certificate);
        var managers = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var tls = javax.net.ssl.SSLContext.getInstance("TLS");
        tls.init(null, managers.getTrustManagers(), null);
        boolean video = "true".equals(args.getString("video"));
        String videoKey = org.openleaf.reader.core.MediaDownloads.key("qa-tls-video", id);
        var index = app.getSharedPreferences(org.openleaf.reader.core.MediaDownloads.PREFS, 0);
        String name = id + (video ? ".mp4" : ".txt");
        String endpoint = "https://127.0.0.1:" + port + "/" + (video ? name : id);
        var control = new AssetDownloader.TransferControl();
        // Limit the custom trust store to the one fixture connection. Keep hostname verification enabled.
        java.util.function.Function<AssetDownloader.TransferControl, AssetDownloader> fixtureDownloader =
                owner -> new AssetDownloader(downloads, 4096, CatalogClient::checkedUrl, owner, url -> {
            require(endpoint.equals(url.toExternalForm()), "only the loopback fixture URL is allowed");
            var connection = (javax.net.ssl.HttpsURLConnection) url.openConnection(java.net.Proxy.NO_PROXY);
            connection.setSSLSocketFactory(tls.getSocketFactory());
            return connection;
        });
        String key = ContentContracts.hashHex(id.getBytes(StandardCharsets.UTF_8)) + "-0";
        File staging = new File(downloads, ".staging");
        File partial = new File(staging, key + ".part");
        byte[] prefix = java.util.Arrays.copyOf(text, text.length / 2);
        boolean changed = "true".equals(args.getString("changed"));
        byte[] expected = changed ? new String(text, StandardCharsets.UTF_8).replace(" QA\n", " QB\n")
                .getBytes(StandardCharsets.UTF_8) : text;
        require(!changed || (expected.length == text.length && !java.util.Arrays.equals(prefix,
                java.util.Arrays.copyOf(expected, prefix.length))), "replacement changes the saved prefix at the same length");
        if (seed || pause) {
            require(!marker.exists() && !partial.exists() && jobs.items(id).isEmpty(), "unused fixture token");
            var plan = Collections.singletonList(new DownloadUseCase.Request(endpoint, name, changed ? "" : ContentContracts.hashHex(text), text.length));
            jobs.create(id, "download", video ? org.openleaf.reader.core.MediaDownloads.jobSource(videoKey) : "opds", DownloadUseCase.toJobItems(plan));
            var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                var transfer = worker.submit(() -> DownloadJobRunner.run(plan, jobs, id, control, fixtureDownloader.apply(control), null));
                long deadline = SystemClock.elapsedRealtime() + 10000;
                while (partial.length() != prefix.length && !transfer.isDone() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20);
                require(!transfer.isDone() && java.util.Arrays.equals(prefix, Files.readAllBytes(partial.toPath())), "prefix received over TLS while body is incomplete");
                require(jobs.items(id).get(0).state == ContentContracts.ItemState.PENDING, "SQLite item still pending");
                Files.write(marker.toPath(), Integer.toString(android.os.Process.myPid()).getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
                if (!pause) throw new AssertionError("host did not force-stop during response body: " + transfer.get(15, java.util.concurrent.TimeUnit.SECONDS));
                ReaderDeviceTestSupport.foreground(this);
                Activity screen = ReaderDeviceTestSupport.start(this, new Intent(app, JobsActivity.class));
                try {
                    require(id.equals(jobs.listJobs().get(0).id), "fixture is first task card");
                    FutureTask<Boolean> click = new FutureTask<>(() -> clickFirstTask(screen, "暂停下载"));
                    runOnMainSync(click);
                    require(click.get(), "pause button accepted during HTTPS body");
                    var summary = transfer.get(7, java.util.concurrent.TimeUnit.SECONDS);
                    var item = jobs.items(id).get(0);
                    require(summary.paused && summary.succeeded == 0 && summary.failed == 0
                            && "PAUSED".equals(jobs.listJobs().get(0).state)
                            && item.state == ContentContracts.ItemState.PENDING && item.bookId == null,
                            "paused live transfer neither published nor reported failure");
                } finally { runOnMainSync(screen::finish); }
            } finally { control.cancel(); worker.shutdownNow(); }
        }
        require(pause || Integer.parseInt(new String(Files.readAllBytes(marker.toPath()), StandardCharsets.US_ASCII)) != android.os.Process.myPid(), "new process required for restart");
        var items = jobs.items(id);
        require(items.size() == 1 && items.get(0).state == ContentContracts.ItemState.PENDING && java.util.Arrays.equals(prefix, Files.readAllBytes(partial.toPath())), "same persisted partial item");
        File published = null;
        JobsActivity activity = null;
        BookStore store = new BookStore(app);
        require(video ? !index.contains(videoKey) : matchingBooks(store, expected).isEmpty(), "fixture not yet registered");
        try {
            ReaderDeviceTestSupport.foreground(this);
            activity = (JobsActivity) ReaderDeviceTestSupport.start(this, new Intent(app, JobsActivity.class));
            JobsActivity screen = activity;
            require(id.equals(jobs.listJobs().get(0).id), "fixture is first task card");
            FutureTask<Boolean> click = new FutureTask<>(() -> {
                screen.replayDownloader = fixtureDownloader;
                var field = JobsActivity.class.getDeclaredField("list");
                field.setAccessible(true);
                ViewGroup cards = (ViewGroup) field.get(screen);
                for (int i = 0; i < cards.getChildCount(); i++) {
                    View card = cards.getChildAt(i);
                    if (!(card instanceof ViewGroup)) continue;
                    View button = find(card, video ? "继续下载视频" : "继续下载（1）");
                    return button != null && button.isEnabled() && button.performClick();
                }
                return false;
            });
            runOnMainSync(click);
            require(click.get(), "task center accepted continue on original task");
            long deadline = SystemClock.elapsedRealtime() + 18000;
            while (DownloadJobRunner.isRunning(id) && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(40);
            require(!DownloadJobRunner.isRunning(id), "download and import finalized");
            var item = jobs.items(id).get(0);
            require(item.state == ContentContracts.ItemState.DONE && item.bookId != null, "original item completed: " + item.error);
            File candidate = new File(item.bookId).getCanonicalFile();
            require(downloads.getCanonicalFile().equals(candidate.getParentFile()) && candidate.getName().endsWith("-" + name), "owned output");
            published = candidate;
            if (video) {
                var entry = org.openleaf.reader.core.MediaDownloads.decode(index.getString(videoKey, null));
                require(!partial.exists() && entry != null && entry.relPath.equals("downloads/" + published.getName())
                        && entry.bytes == expected.length && java.util.Arrays.equals(expected, Files.readAllBytes(published.toPath())),
                        "exact HTTPS video fixture indexed from original task");
                verifyVideoShadowLifecycle(app, videoKey, entry, published, expected.length);
            } else require(!partial.exists() && !published.exists() && matchingBooks(store, expected).size() == 1,
                    "exact HTTPS bytes imported once without mixing versions");
        } finally {
            if (activity != null) runOnMainSync(activity::finish);
            if (!DownloadJobRunner.isRunning(id)) {
                if (published != null) Files.deleteIfExists(published.toPath());
                if (video) {
                    LibraryDatabase.deleteMediaShadows(LibraryDatabase.get(app).getWritableDatabase(),
                            org.openleaf.reader.core.MediaShadowPolicy.videoPath(videoKey));
                    require(index.edit().remove(videoKey).commit(), "removed owned fixture index key");
                }
                else for (BookStore.Book fixture : matchingBooks(store, expected)) store.remove(fixture);
                for (String suffix : new String[]{".part", ".part.meta", ".published"}) Files.deleteIfExists(new File(staging, key + suffix).toPath());
                Files.delete(marker.toPath());
                jobs.delete(id);
            }
        }
    }

    private void verifyVideoShadowLifecycle(Context app, String key,
            org.openleaf.reader.core.MediaDownloads.Entry entry, File output, int expectedBytes) throws Exception {
        var index = app.getSharedPreferences(org.openleaf.reader.core.MediaDownloads.PREFS, 0);
        String path = org.openleaf.reader.core.MediaShadowPolicy.videoPath(key);
        var db = LibraryDatabase.get(app).getReadableDatabase();
        try (var row = db.query("media_items", new String[]{"kind", "size"}, "path=?",
                new String[]{path}, null, null, null)) {
            require(row.moveToFirst() && "video".equals(row.getString(0))
                    && row.getLong(1) == expectedBytes && !row.moveToNext(), "one matching video shadow");
        }
        Activity screen = ReaderDeviceTestSupport.start(this, MediaSourceActivity.downloadedVideosIntent(app));
        try {
            clickVideoDialog("删除已下载视频 " + entry.title, true);
            clickVideoDialog("删除", false);
            waitForIdleSync();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while ((output.exists() || index.contains(key)) && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50);
            }
            require(!output.exists() && !index.contains(key), "UI removed fixture file and download index");
            try (var row = db.query("media_items", new String[]{"path"}, "path=?",
                    new String[]{path}, null, null, null)) {
                require(!row.moveToFirst(), "UI removed matching video shadow");
            }
            android.util.Log.i("OpenLeafVideoShadowQA", "PASS: shadow rows 1 -> 0, file and download index removed");
        } finally {
            runOnMainSync(screen::finish);
        }
    }

    private void clickVideoDialog(String label, boolean description) {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        do {
            var root = getUiAutomation().getRootInActiveWindow();
            if (root != null && (description || !root.findAccessibilityNodeInfosByText("删除已下载视频？").isEmpty())
                    && clickDialogNode(root, label, description)) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("dialog button not found: " + label);
    }

    private static boolean clickDialogNode(android.view.accessibility.AccessibilityNodeInfo node,
            String label, boolean description) {
        CharSequence value = description ? node.getContentDescription() : node.getText();
        if (value != null && label.contentEquals(value) && node.isClickable()) {
            return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            var child = node.getChild(i);
            if (child != null && clickDialogNode(child, label, description)) return true;
        }
        return false;
    }

    private void videoIndex(Context app, SqliteJobRepository jobs, String id, byte[] fixture, File downloads) throws Exception {
        String key = org.openleaf.reader.core.MediaDownloads.key("qa-video", id);
        var index = app.getSharedPreferences(org.openleaf.reader.core.MediaDownloads.PREFS, 0);
        File output = new File(downloads, id + ".mp4");
        require(!index.contains(key) && !output.exists() && jobs.items(id).isEmpty(), "fresh test identity");
        Files.createDirectories(downloads.toPath());
        Files.write(output.toPath(), fixture, StandardOpenOption.CREATE_NEW);
        Activity screen = null;
        try {
            var plan = Collections.singletonList(new DownloadUseCase.Request("https://video-index.invalid/fixture.mp4", output.getName(), "", fixture.length));
            jobs.create(id, "download", org.openleaf.reader.core.MediaDownloads.jobSource(key), DownloadUseCase.toJobItems(plan));
            jobs.checkpoint(id, 0, ContentContracts.ItemState.DONE, output.getAbsolutePath(), null,
                    ContentContracts.JobState.DONE, 1, 1, 0, 0);
            ReaderDeviceTestSupport.foreground(this);
            screen = ReaderDeviceTestSupport.start(this, new Intent(app, JobsActivity.class));
            Activity activity = screen;
            require(id.equals(jobs.listJobs().get(0).id), "fixture is first task card");
            FutureTask<Boolean> click = new FutureTask<>(() -> clickFirstTask(activity, "补登记视频"));
            runOnMainSync(click);
            require(click.get(), "clicked real registration action");
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (DownloadJobRunner.isRunning(id) && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25);
            require(!DownloadJobRunner.isRunning(id), "registration completed");
            var entry = org.openleaf.reader.core.MediaDownloads.decode(index.getString(key, null));
            require(entry != null && entry.relPath.equals("downloads/" + output.getName())
                    && entry.bytes == fixture.length && java.util.Arrays.equals(fixture, Files.readAllBytes(output.toPath())),
                    "same output indexed without rewriting bytes");
            require(jobs.items(id).get(0).state == ContentContracts.ItemState.DONE, "original item still complete");
        } finally {
            if (screen != null) runOnMainSync(screen::finish);
            if (!DownloadJobRunner.isRunning(id)) {
                require(index.edit().remove(key).commit(), "removed only the test index key");
                LibraryDatabase.deleteMediaShadows(LibraryDatabase.get(app).getWritableDatabase(),
                        org.openleaf.reader.core.MediaShadowPolicy.videoPath(key));
                jobs.delete(id);
                Files.delete(output.toPath());
            }
        }
    }

    private static boolean clickFirstTask(Activity screen, String label) throws Exception {
        var field = JobsActivity.class.getDeclaredField("list");
        field.setAccessible(true);
        ViewGroup cards = (ViewGroup) field.get(screen);
        for (int i = 0; i < cards.getChildCount(); i++) {
            View card = cards.getChildAt(i);
            if (!(card instanceof ViewGroup)) continue;
            View button = find(card, label);
            return button != null && button.isEnabled() && button.performClick();
        }
        return false;
    }

    private void pause(Context app, SqliteJobRepository jobs, String id, byte[] text, File downloads) throws Exception {
        int prefix = text.length / 2;
        String key = ContentContracts.hashHex(id.getBytes(StandardCharsets.UTF_8)) + "-0";
        File staging = new File(downloads, ".staging");
        File partial = new File(staging, key + ".part");
        var waiting = new java.util.concurrent.CountDownLatch(1);
        var disconnected = new java.util.concurrent.CountDownLatch(1);
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        var plan = Collections.singletonList(new DownloadUseCase.Request("https://opds-pause.invalid/fixture",
                id + ".txt", ContentContracts.hashHex(text), text.length));
        require(jobs.items(id).isEmpty() && !partial.exists(), "unused fixture token");
        jobs.create(id, "download", "opds", DownloadUseCase.toJobItems(plan));
        Activity activity = null;
        File published = null;
        try {
            var transfer = new AssetDownloader.TransferControl();
            var downloader = new AssetDownloader(downloads, 4096, CatalogClient::checkedUrl, transfer,
                    url -> new HttpURLConnection(url) {
                        @Override public void connect() { }
                        @Override public void disconnect() { disconnected.countDown(); }
                        @Override public boolean usingProxy() { return false; }
                        @Override public int getResponseCode() { return 200; }
                        @Override public long getContentLengthLong() { return text.length; }
                        @Override public String getHeaderField(String name) { return "ETag".equalsIgnoreCase(name) ? "\"qa\"" : null; }
                        @Override public java.io.InputStream getInputStream() {
                            return new java.io.InputStream() {
                                private boolean sent;
                                @Override public int read() { throw new AssertionError("expected bulk read"); }
                                @Override public int read(byte[] buffer, int offset, int length) throws java.io.IOException {
                                    if (!sent) {
                                        sent = true;
                                        System.arraycopy(text, 0, buffer, offset, prefix);
                                        return prefix;
                                    }
                                    waiting.countDown();
                                    try {
                                        if (!disconnected.await(15, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("fixture deadline");
                                    } catch (InterruptedException stop) {
                                        Thread.currentThread().interrupt();
                                    }
                                    throw new java.io.IOException("fixture disconnected");
                                }
                            };
                        }
                    });
            var future = worker.submit(() -> DownloadJobRunner.run(plan, jobs, id, transfer, downloader,
                    (processed, total, result) -> { throw new AssertionError("paused item reported completion"); }));
            require(waiting.await(5, java.util.concurrent.TimeUnit.SECONDS) && partial.length() == prefix,
                    "known prefix written before pause");
            ReaderDeviceTestSupport.foreground(this);
            activity = ReaderDeviceTestSupport.start(this, new Intent(app, JobsActivity.class));
            require(id.equals(jobs.listJobs().get(0).id), "fixture is the first task card");
            Activity screen = activity;
            FutureTask<Boolean> click = new FutureTask<>(() -> {
                java.lang.reflect.Field field = JobsActivity.class.getDeclaredField("list");
                field.setAccessible(true);
                ViewGroup list = (ViewGroup) field.get(screen);
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    if (!(child instanceof ViewGroup)) continue;
                    View button = find(child, "暂停下载");
                    return button != null && button.isEnabled() && button.performClick();
                }
                return false;
            });
            runOnMainSync(click);
            require(click.get(), "task center accepted pause action");
            require(disconnected.await(5, java.util.concurrent.TimeUnit.SECONDS), "pause invokes disconnect on active transport");
            var summary = future.get(5, java.util.concurrent.TimeUnit.SECONDS);
            require(summary.paused && summary.succeeded == 0 && summary.failed == 0, "pause is neither success nor failure");
            var item = jobs.items(id).get(0);
            require("PAUSED".equals(jobs.listJobs().get(0).state) && item.state == ContentContracts.ItemState.PENDING
                    && item.bookId == null, "SQLite retains original task and no published path");
            require(java.util.Arrays.equals(java.util.Arrays.copyOf(text, prefix), Files.readAllBytes(partial.toPath())), "exact prefix retained");

            // Use a new runner and repository; only the persisted row and staged bytes are shared.
            var restored = new SqliteJobRepository(app);
            var retryControl = new AssetDownloader.TransferControl();
            var connections = new java.util.concurrent.atomic.AtomicInteger();
            var retry = new AssetDownloader(downloads, 4096, CatalogClient::checkedUrl, retryControl, url -> {
                require(connections.incrementAndGet() == 1, "no full redownload or second connection");
                return new HttpURLConnection(url) {
                    @Override public void connect() { }
                    @Override public void disconnect() { }
                    @Override public boolean usingProxy() { return false; }
                    @Override public int getResponseCode() {
                        require(("bytes=" + prefix + "-").equals(getRequestProperty("Range")), "persisted offset sent");
                        require("\"qa\"".equals(getRequestProperty("If-Range")), "persisted validator sent");
                        return 206;
                    }
                    @Override public long getContentLengthLong() { return text.length - prefix; }
                    @Override public String getHeaderField(String name) {
                        if ("ETag".equalsIgnoreCase(name)) return "\"qa\"";
                        if ("Content-Range".equalsIgnoreCase(name)) return "bytes " + prefix + "-" + (text.length - 1) + "/" + text.length;
                        return null;
                    }
                    @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(text, prefix, text.length - prefix); }
                };
            });
            var resumed = DownloadJobRunner.run(DownloadUseCase.restorePlan(restored.items(id)), restored, id, retryControl, retry, null);
            var done = restored.items(id).get(0);
            require(done.state == ContentContracts.ItemState.DONE && done.bookId != null, "original SQLite item completed: " + done.error);
            File output = new File(done.bookId).getCanonicalFile();
            require(downloads.getCanonicalFile().equals(output.getParentFile()) && output.getName().endsWith("-" + id + ".txt"), "owned output path");
            published = output;
            require(resumed.succeeded == 1 && resumed.failed == 0 && connections.get() == 1 && !partial.exists()
                    && java.util.Arrays.equals(text, Files.readAllBytes(output.toPath())), "byte-exact result from one range request");
        } finally {
            disconnected.countDown();
            worker.shutdownNow();
            require(worker.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS), "fixture worker stopped");
            if (activity != null) runOnMainSync(activity::finish);
            if (published != null) Files.deleteIfExists(published.toPath());
            for (String suffix : new String[]{".part", ".part.meta", ".published"}) Files.deleteIfExists(new File(staging, key + suffix).toPath());
            jobs.delete(id);
        }
    }

    private void seed(SqliteJobRepository jobs, String id, byte[] text, File marker, File downloads) throws Exception {
        require(!marker.exists() && jobs.items(id).isEmpty(), "fixture already exists");
        var plan = Collections.singletonList(new DownloadUseCase.Request("https://opds-restart.invalid/fixture",
                id + ".txt", ContentContracts.hashHex(text), text.length));
        jobs.create(id, "download", "opds", DownloadUseCase.toJobItems(plan));
        AssetDownloader downloader = new AssetDownloader(downloads, 4096, CatalogClient::checkedUrl,
                new AssetDownloader.TransferControl(), url -> new HttpURLConnection(url) {
                    @Override public void connect() { }
                    @Override public void disconnect() { }
                    @Override public boolean usingProxy() { return false; }
                    @Override public int getResponseCode() { return 200; }
                    @Override public long getContentLengthLong() { return text.length; }
                    @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(text); }
                });
        DownloadUseCase.run(plan, jobs, id, request -> {
            DownloadUseCase.Result fetched = downloader.fetch(request);
            require(fetched.success && ContentContracts.hashHex(text).equals(fetched.sha256), "publish fixture: " + fetched.error);
            require(jobs.items(id).get(0).state == ContentContracts.ItemState.PENDING, "not yet checkpointed");
            Files.write(marker.toPath(), (android.os.Process.myPid() + "\n" + fetched.localPath + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            // The host must force-stop this QA process before returning from fetch().
            SystemClock.sleep(25000);
            throw new AssertionError("host did not stop process before checkpoint");
        }, null);
        throw new AssertionError("seed phase unexpectedly returned");
    }

    private void resume(Context app, SqliteJobRepository jobs, String id, byte[] text, File marker, File downloads) throws Exception {
        var state = Files.readAllLines(marker.toPath(), StandardCharsets.UTF_8);
        require(state.size() == 2 && android.os.Process.myPid() != Integer.parseInt(state.get(0)), "test requires a new app process");
        File published = new File(state.get(1)).getCanonicalFile();
        require(downloads.getCanonicalFile().equals(published.getParentFile()) && published.getName().endsWith("-" + id + ".txt")
                && java.util.Arrays.equals(text, Files.readAllBytes(published.toPath())), "same QA file before restart click");
        require(jobs.items(id).size() == 1 && jobs.items(id).get(0).state == ContentContracts.ItemState.PENDING, "original SQLite item still pending");
        BookStore store = new BookStore(app);
        require(matchingBooks(store, text).isEmpty(), "fixture not yet imported");
        ReaderDeviceTestSupport.foreground(this);
        Activity activity = ReaderDeviceTestSupport.start(this, new Intent(app, JobsActivity.class));
        try {
            var sorted = jobs.listJobs();
            require(!sorted.isEmpty() && id.equals(sorted.get(0).id), "fixture is the first task card");
            FutureTask<Boolean> click = new FutureTask<>(() -> {
                java.lang.reflect.Field field = JobsActivity.class.getDeclaredField("list");
                field.setAccessible(true);
                ViewGroup list = (ViewGroup) field.get(activity);
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    if (!(child instanceof ViewGroup)) continue; // Separators precede each card.
                    View button = find(child, "继续下载（1）");
                    return button != null && button.isEnabled() && button.performClick();
                }
                return false;
            });
            runOnMainSync(click);
            require(click.get(), "task center exposed and accepted original continue action");
            long until = SystemClock.elapsedRealtime() + 12000;
            while (SystemClock.elapsedRealtime() < until && (published.exists() || DownloadJobRunner.isRunning(id))) SystemClock.sleep(50);
            var item = jobs.items(id).get(0);
            require(item.state == ContentContracts.ItemState.DONE && item.bookId != null
                    && published.equals(new File(item.bookId).getCanonicalFile()),
                    "original item and path are DONE, state=" + item.state + ", error=" + item.error);
            require(!published.exists() && !DownloadJobRunner.isRunning(id), "import consumed published file");
            var imported = matchingBooks(store, text);
            require(imported.size() == 1, "exactly one copy imported");
            Files.write(published.toPath(), text, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            require(store.importDownloadedBook(published, null).duplicate, "valid local duplicate is recognized");
            File libraryFile = store.file(imported.get(0));
            byte[] damaged = text.clone();
            damaged[0] ^= 1;
            Files.write(libraryFile.toPath(), damaged);
            try {
                try {
                    store.importDownloadedBook(published, null);
                    throw new AssertionError("damaged local duplicate must not be acknowledged");
                } catch (java.io.IOException expected) {
                    require(expected.getMessage().contains("没有可验证的本地副本"), "specific duplicate failure");
                    require(java.util.Arrays.equals(text, Files.readAllBytes(published.toPath())), "good download retained");
                }
            } finally {
                Files.write(libraryFile.toPath(), text);
            }
            cleanup(app, jobs, id, text, marker, downloads);
        } finally {
            runOnMainSync(activity::finish);
        }
    }

    private static void cleanup(Context app, SqliteJobRepository jobs, String id, byte[] text,
                                File marker, File downloads) throws Exception {
        require(!DownloadJobRunner.isRunning(id), "test job is idle before cleanup");
        var state = Files.readAllLines(marker.toPath(), StandardCharsets.UTF_8);
        require(state.size() == 2, "owned marker required");
        File output = new File(state.get(1)).getCanonicalFile();
        require(downloads.getCanonicalFile().equals(output.getParentFile()) && output.getName().endsWith("-" + id + ".txt"), "owned output path required");
        var items = jobs.items(id);
        require(items.size() == 1 && (id + ".txt").equals(items.get(0).relativePath), "owned task required");
        if (output.exists()) {
            require(output.length() == text.length && java.util.Arrays.equals(text, Files.readAllBytes(output.toPath())), "owned output bytes required");
            Files.delete(output.toPath());
        }
        BookStore store = new BookStore(app);
        var imported = matchingBooks(store, text);
        require(imported.size() <= 1, "cleanup cannot disambiguate duplicate rows");
        if (!imported.isEmpty()) store.remove(imported.get(0));
        jobs.delete(id);
        String key = ContentContracts.hashHex(id.getBytes(StandardCharsets.UTF_8)) + "-0";
        Files.deleteIfExists(new File(downloads, ".staging/" + key + ".published").toPath());
        Files.delete(marker.toPath());
    }

    private static java.util.List<BookStore.Book> matchingBooks(BookStore store, byte[] bytes) throws Exception {
        var matches = new java.util.ArrayList<BookStore.Book>();
        for (BookStore.Book book : store.all()) {
            if (!"txt".equals(book.format) || store.isReferenced(book)) continue;
            File file = store.file(book);
            if (file.length() == bytes.length && java.util.Arrays.equals(bytes, Files.readAllBytes(file.toPath()))) matches.add(book);
        }
        return matches;
    }

    private static View find(View view, String label) {
        if (view instanceof TextView && view.isClickable() && label.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
