package org.openleaf.reader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadUseCase;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

public final class AssetDownloaderResumeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void resumedRunRequestsOnlyTail() throws Exception { exercise(false, false); }
    @Test public void changedEtagRestartsWithoutMixingBytes() throws Exception { exercise(true, false); }
    @Test public void transientFailurePreservesCheckpoint() throws Exception { exercise(false, true); }

    @Test public void disconnectFailureDoesNotReversePublishedResult() throws Exception {
        File dir = tmp.newFolder();
        byte[] bytes = {1, 2, 3, 4};
        String sha = ContentContracts.hashHex(bytes);
        AtomicBoolean disconnected = new AtomicBoolean();
        AssetDownloader downloader = new AssetDownloader(dir, 1000, url -> url,
                new AssetDownloader.TransferControl(), url -> new java.net.HttpURLConnection(url) {
            @Override public int getResponseCode() { return HTTP_OK; }
            @Override public long getContentLengthLong() { return bytes.length; }
            @Override public java.io.InputStream getInputStream() { return new java.io.ByteArrayInputStream(bytes); }
            @Override public void connect() { }
            @Override public boolean usingProxy() { return false; }
            @Override public void disconnect() {
                disconnected.set(true);
                throw new IllegalStateException("injected disconnect failure");
            }
        });
        DownloadUseCase.Result result = downloader.fetch(new DownloadUseCase.Request(
                "https://download.invalid/test", "sample.txt", sha, bytes.length));
        assertTrue("disconnect was exercised", disconnected.get());
        assertTrue("published file must remain a success: " + result.error, result.success);
        assertEquals(sha, result.sha256);
        assertArrayEquals(bytes, Files.readAllBytes(new File(result.localPath).toPath()));
    }

    private void exercise(boolean changed, boolean transientFailure) throws Exception {
        File dir = tmp.newFolder();
        byte[] first = new byte[1000], replacement = new byte[1000];
        java.util.Arrays.fill(first, (byte) 3);
        java.util.Arrays.fill(replacement, (byte) 7);
        String key = ContentContracts.hashHex("job".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "-0";
        Path staging = dir.toPath().resolve(".staging");
        Path checkpoint = staging.resolve(key + ".part.meta");
        Path partial = staging.resolve(key + ".part");
        List<String> requests = new CopyOnWriteArrayList<>();
        AtomicBoolean checkpointBeforeBody = new AtomicBoolean();
        try (ServerSocket server = new ServerSocket()) {
        server.bind(new InetSocketAddress("127.0.0.1", 0));
        server.setSoTimeout(8000);
        FutureTask<Void> task = new FutureTask<>(() -> {
            for (int i = 0; i < 2 + (changed || transientFailure ? 1 : 0); i++) try (Socket socket = server.accept()) {
                socket.setSoTimeout(5000);
                BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                assertEquals("GET /file HTTP/1.1", input.readLine());
                HashMap<String, String> headers = new HashMap<>();
                for (String line; (line = input.readLine()) != null && !line.isEmpty();) {
                    int colon = line.indexOf(':');
                    if (colon > 0) headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                }
                String range = headers.get("range");
                requests.add(range + "|" + headers.get("if-range"));
                OutputStream out = socket.getOutputStream();
                if (i == 0) {
                    response(out, "200 OK", "first", 1000, "");
                    long deadline = System.nanoTime() + 3_000_000_000L;
                    while (!Files.isRegularFile(checkpoint) && System.nanoTime() < deadline) {
                        try { Thread.sleep(5); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                    }
                    checkpointBeforeBody.set(Files.isRegularFile(checkpoint));
                    out.write(first, 0, 400);
                } else if (i == 1 && transientFailure) {
                    response(out, "503 Service Unavailable", "first", 0, "");
                } else if (range != null) {
                    response(out, "206 Partial Content", changed ? "second" : "first", 600,
                            "Content-Range: bytes 400-999/1000\r\n");
                    out.write(changed ? replacement : first, 400, 600);
                } else {
                    response(out, "200 OK", "second", 1000, "");
                    out.write(replacement);
                }
                out.flush();
            }
            return null;
        });
        Thread worker = new Thread(task, "download-loopback-fixture");
        worker.setDaemon(true);
        worker.start();
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/file";
            AssetDownloader.UrlPolicy fixturePolicy = candidate -> {
                if (!url.equals(candidate)) throw new IOException("unexpected fixture URL");
                return candidate;
            };
            String expectedHash = ContentContracts.hashHex(changed ? replacement : first);
            List<DownloadUseCase.Request> plan = List.of(new DownloadUseCase.Request(url, "book.txt", expectedHash, 1000));
            ContentContracts.JobRepository jobs = new ContentContracts.InMemoryJobRepository();
            jobs.create("job", "download", "fixture", DownloadUseCase.toJobItems(plan));
            DownloadUseCase.Summary interrupted = DownloadUseCase.run(plan, jobs, "job",
                    new AssetDownloader(dir, 4096, fixturePolicy), null);
            assertEquals(1, interrupted.failed);
            assertTrue("checkpoint must precede body", checkpointBeforeBody.get());
            assertEquals(400, Files.size(partial));
            assertTrue(Files.isRegularFile(checkpoint));

            if (transientFailure) {
                DownloadUseCase.Summary unavailable = DownloadUseCase.run(plan, jobs, "job",
                        new AssetDownloader(dir, 4096, fixturePolicy), null);
                assertEquals(1, unavailable.failed);
                assertEquals(400, Files.size(partial));
                assertTrue(Files.isRegularFile(checkpoint));
            }
            List<DownloadUseCase.Request> restored = DownloadUseCase.restorePlan(jobs.items("job"));
            assertEquals(expectedHash, restored.get(0).expectedSha256);
            DownloadUseCase.Summary resumed = DownloadUseCase.run(restored, jobs, "job",
                    new AssetDownloader(dir, 4096, fixturePolicy), null);
            assertEquals(1, resumed.succeeded);
            String tail = "bytes=400-|\"first\"";
            assertEquals(changed ? List.of("null|null", tail, "null|null")
                    : transientFailure ? List.of("null|null", tail, tail) : List.of("null|null", tail), requests);
            ContentContracts.JobItem item = jobs.items("job").get(0);
            assertEquals(ContentContracts.ItemState.DONE, item.state);
            assertArrayEquals(changed ? replacement : first, Files.readAllBytes(new File(item.bookId).toPath()));
            assertFalse(Files.exists(partial));
            assertFalse(Files.exists(checkpoint));
            task.get(5, TimeUnit.SECONDS);
            if (!changed && !transientFailure) {
                // Recreate a pending journal to model process exit after file publication, before DONE.
                ContentContracts.JobRepository replay = new ContentContracts.InMemoryJobRepository();
                replay.create("job", "download", "fixture", DownloadUseCase.toJobItems(plan));
                AssetDownloader withoutNetwork = new AssetDownloader(dir, 4096, fixturePolicy,
                        new AssetDownloader.TransferControl(), ignored -> { throw new AssertionError("replay opened a connection"); });
                assertEquals(1, DownloadUseCase.run(plan, replay, "job", withoutNetwork, null).succeeded);
                assertEquals(item.bookId, replay.items("job").get(0).bookId);

                // Same size but different bytes: do not report success or overwrite existing output.
                byte[] damaged = first.clone();
                damaged[0] ^= 1;
                Files.write(new File(item.bookId).toPath(), damaged);
                ContentContracts.JobRepository corrupt = new ContentContracts.InMemoryJobRepository();
                corrupt.create("job", "download", "fixture", DownloadUseCase.toJobItems(plan));
                assertEquals(1, DownloadUseCase.run(plan, corrupt, "job", withoutNetwork, null).failed);
                assertEquals("已提交文件与校验记录不一致", corrupt.items("job").get(0).error);
                assertArrayEquals(damaged, Files.readAllBytes(new File(item.bookId).toPath()));
            }
        }
    }

    @Test public void restoreRejectsLegacyMalformedAndMissingSequence() {
        for (ContentContracts.JobItem row : List.of(
                new ContentContracts.JobItem(0, "https://example.invalid/book", "book.txt", "txt", -1),
                new ContentContracts.JobItem(0, "https://example.invalid/book", "book.txt", "download-v1:no", -1),
                new ContentContracts.JobItem(1, "https://example.invalid/book", "book.txt", "download-v1:", -1))) {
            org.junit.Assert.assertThrows(IllegalArgumentException.class,
                    () -> DownloadUseCase.restorePlan(List.of(row)));
        }
    }

    @Test public void cancelBeforePublishDoesNotProduceAFile() throws Exception {
        File dir = tmp.newFolder();
        AssetDownloader.TransferControl control = new AssetDownloader.TransferControl();
        String key = ContentContracts.hashHex("cancel".getBytes(StandardCharsets.UTF_8)) + "-0";
        Path partial = dir.toPath().resolve(".staging").resolve(key + ".part");
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            server.setSoTimeout(5000);
            FutureTask<Void> fixture = new FutureTask<>(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5000);
                    BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    for (String line; (line = input.readLine()) != null && !line.isEmpty();) { /* drain headers */ }
                    OutputStream out = socket.getOutputStream();
                    response(out, "200 OK", "first", 1000, "");
                    out.write(new byte[400]);
                    out.flush();
                    assertTrue(release.await(8, TimeUnit.SECONDS));
                    // A transport may close immediately or return the remaining bytes after cancel.
                    try { out.write(new byte[600]); out.flush(); }
                    catch (IOException disconnected) { /* expected when the peer closed first */ }
                }
                return null;
            });
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/file";
            List<DownloadUseCase.Request> plan = List.of(new DownloadUseCase.Request(url, "book.txt", "", 1000));
            ContentContracts.JobRepository jobs = new ContentContracts.InMemoryJobRepository();
            jobs.create("cancel", "download", "fixture", DownloadUseCase.toJobItems(plan));
            FutureTask<DownloadUseCase.Summary> download = new FutureTask<>(() -> DownloadUseCase.run(plan, jobs, "cancel",
                    new AssetDownloader(dir, 4096, candidate -> {
                        if (!url.equals(candidate)) throw new IOException("unexpected fixture URL");
                        return candidate;
                    }, control), new DownloadUseCase.Progress() {
                        public boolean cancelled() { return control.cancelled(); }
                        public void onItemDone(int processed, int total, DownloadUseCase.Result result) {
                            fail("cancelled item must not publish a result");
                        }
                    }));
            for (Runnable work : List.of(fixture, download)) {
                Thread worker = new Thread(work, "download-cancel-fixture");
                worker.setDaemon(true);
                worker.start();
            }
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (partial.toFile().length() != 400 && System.nanoTime() < deadline) Thread.sleep(5);
                assertEquals(400, Files.size(partial));
                control.cancel();
                release.countDown();
                DownloadUseCase.Summary stopped = download.get(5, TimeUnit.SECONDS);
                fixture.get(5, TimeUnit.SECONDS);
                assertTrue(stopped.paused);
                assertEquals(0, stopped.succeeded + stopped.failed + stopped.processed);
                assertEquals(ContentContracts.ItemState.PENDING, jobs.items("cancel").get(0).state);
                assertEquals(400, Files.size(partial));
                assertEquals(0, dir.listFiles(File::isFile).length);
            } finally { release.countDown(); }
        }
    }

    private static void response(OutputStream out, String status, String etag, int length, String extra) throws IOException {
        String headers = "HTTP/1.1 " + status + "\r\nConnection: close\r\nETag: \"" + etag
                + "\"\r\nContent-Length: " + length + "\r\n" + extra + "\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }
}
