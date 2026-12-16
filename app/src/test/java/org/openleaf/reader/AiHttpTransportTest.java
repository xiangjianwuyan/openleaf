package org.openleaf.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import org.junit.Test;

/** Exercises the production transport against local sockets only; no service credentials. */
public final class AiHttpTransportTest {
    private static final int LIMIT = 256 * 1024;
    private static final String KEY = "local-test-key";
    private static final String BODY = "{}";

    @Test(timeout = 12_000)
    public void ongoingReadsCannotExtendWholeCallDeadline() throws Exception {
        AtomicInteger flushed = new AtomicInteger();
        try (Fixture server = new Fixture((in, out) -> {
            write(out, "HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\n");
            try {
                for (int i = 0; i < 100; i++) {
                    out.write('a');
                    out.flush();
                    flushed.incrementAndGet();
                    Thread.sleep(100);
                }
            } catch (IOException closedByDeadline) {
                // Expected: client closes a response which has not finished streaming.
            }
        })) {
            AiHttpTransport transport = new AiHttpTransport(1_500);
            Call call = transport.newCall(server.url(), KEY, BODY);
            long start = System.nanoTime();
            assertThrows(IOException.class, () -> transport.execute(call));
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue("response was actively streaming", flushed.get() >= 2);
            assertTrue("unexpected deadline duration: " + elapsedMillis, elapsedMillis >= 1_000 && elapsedMillis < 5_000);
        }
    }

    @Test(timeout = 12_000)
    public void cancelInFlightClosesConnectionAndUnblocksReader() throws Exception {
        CountDownLatch responseStarted = new CountDownLatch(1);
        CountDownLatch clientClosed = new CountDownLatch(1);
        ExecutorService client = Executors.newSingleThreadExecutor();
        try (Fixture server = new Fixture((in, out) -> {
            write(out, "HTTP/1.1 200 OK\r\nContent-Length: 64\r\nConnection: close\r\n\r\na");
            out.flush();
            responseStarted.countDown();
            try {
                if (in.read() == -1) clientClosed.countDown();
            } catch (java.net.SocketException peerReset) {
                // Depending on whether the first byte was consumed, cancellation can send RST instead of FIN.
                clientClosed.countDown();
            }
        })) {
            AiHttpTransport transport = new AiHttpTransport(10_000);
            Call call = transport.newCall(server.url(), KEY, BODY);
            Future<String> result = client.submit(() -> transport.execute(call));
            try {
                assertTrue("response started before cancellation", responseStarted.await(4, TimeUnit.SECONDS));
                assertFalse("response must still be in flight", result.isDone());
                call.cancel();
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> result.get(3, TimeUnit.SECONDS));
                assertTrue(failure.getCause() instanceof IOException);
                assertTrue("server saw the connection close", clientClosed.await(3, TimeUnit.SECONDS));
            } finally {
                call.cancel();
            }
        } finally {
            client.shutdownNow();
        }
    }

    @Test(timeout = 8_000)
    public void cancelBeforeExecuteDoesNotConnect() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(500);
            AiHttpTransport transport = new AiHttpTransport(3_000);
            String url = "http://127.0.0.1:" + listener.getLocalPort() + "/chat";
            Call call = transport.newCall(url, KEY, BODY);
            call.cancel();
            assertThrows(IOException.class, () -> transport.execute(call));
            assertThrows(java.net.SocketTimeoutException.class, () -> {
                try (Socket unexpected = listener.accept()) {
                    // A connection queued before execute() returned must fail this test.
                }
            });
        }
    }

    @Test(timeout = 8_000)
    public void responseLimitAppliesToChunkedBodiesWithoutContentLength() throws Exception {
        AiHttpTransport transport = new AiHttpTransport(3_000);
        for (int size : new int[]{LIMIT, LIMIT + 1}) {
            try (Fixture server = new Fixture((in, out) -> {
                write(out, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
                write(out, Integer.toHexString(size) + "\r\n");
                out.write(new byte[size]);
                write(out, "\r\n0\r\n\r\n");
            })) {
                String result = transport.execute(transport.newCall(server.url(), KEY, BODY));
                if (size == LIMIT) assertEquals(size, result.length());
                else assertNull(result);
            }
        }
    }

    @Test(timeout = 8_000)
    public void redirectDoesNotReachSecondOrigin() throws Exception {
        AtomicInteger redirected = new AtomicInteger();
        try (Fixture target = new Fixture((in, out) -> {
            redirected.incrementAndGet();
            write(out, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok");
        }); Fixture redirect = new Fixture((in, out) -> {
            write(out, "HTTP/1.1 302 Found\r\nLocation: " + target.url()
                    + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        })) {
            AiHttpTransport transport = new AiHttpTransport(3_000);
            assertNull(transport.execute(transport.newCall(redirect.url(), KEY, BODY)));
            assertEquals(0, redirected.get());
        }
    }

    private interface ResponseScript {
        void serve(BufferedInputStream in, OutputStream out) throws Exception;
    }

    private static final class Fixture implements AutoCloseable {
        private final ServerSocket listener;
        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private final Future<?> task;

        Fixture(ResponseScript script) throws IOException {
            listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            task = worker.submit(() -> {
                try (Socket socket = listener.accept()) {
                    socket.setSoTimeout(6_000);
                    BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                    consumeRequest(in);
                    script.serve(in, socket.getOutputStream());
                } catch (java.net.SocketException closed) {
                    if (!listener.isClosed()) throw closed;
                }
                return null;
            });
        }

        String url() { return "http://127.0.0.1:" + listener.getLocalPort() + "/chat"; }

        @Override public void close() throws Exception {
            listener.close();
            try {
                task.get(6, TimeUnit.SECONDS);
            } finally {
                worker.shutdownNow();
            }
        }
    }

    private static void consumeRequest(BufferedInputStream in) throws IOException {
        int length = 0;
        for (int count = 0; count < 64; count++) {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int next;
            while ((next = in.read()) != '\n') {
                if (next == -1 || line.size() >= 4096) throw new IOException("truncated request line");
                line.write(next);
            }
            String text = new String(line.toByteArray(), StandardCharsets.US_ASCII).trim();
            if (text.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                length = Integer.parseInt(text.substring(15).trim());
            }
            if (text.isEmpty()) {
                if (length < 0 || length > 4096) throw new IOException("invalid request length");
                for (int i = 0; i < length; i++) {
                    if (in.read() == -1) throw new IOException("truncated request body");
                }
                return;
            }
        }
        throw new IOException("too many request headers");
    }

    private static void write(OutputStream out, String data) throws IOException {
        out.write(data.getBytes(StandardCharsets.US_ASCII));
    }
}
