package org.openleaf.reader;

import android.os.CancellationSignal;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

/** HTTPS-only transport for imported scripts. DNS policy applies to the actual dialed addresses. */
final class VeneraHttp {
    private static final List<String> METHODS = Arrays.asList("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE");
    private static final List<String> BLOCKED = Arrays.asList("host", "connection", "proxy-authorization",
            "proxy-connection", "content-length", "transfer-encoding", "upgrade", "te", "trailer", "accept-encoding");
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .dns(VeneraHttp::publicLookup).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(12, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS).build();

    static final class Result {
        final int status;
        final Headers headers;
        final byte[] body;
        final String url;
        Result(int status, Headers headers, byte[] body, String url) {
            this.status = status; this.headers = headers; this.body = body; this.url = url;
        }
    }

    static HttpUrl checked(String raw) throws IOException {
        if (raw == null || raw.length() > 8192) throw new IOException("来源网址为空或过长");
        HttpUrl url = HttpUrl.parse(CatalogClient.checkedUrl(raw));
        if (url == null) throw new IOException("来源网址无效");
        String host = url.host();
        if ((host.indexOf(':') >= 0 || host.matches("[0-9.]+")) && !publicAddress(InetAddress.getByName(host)))
            throw new IOException("来源不允许连接本机、局域网或保留地址");
        return url;
    }

    static String catalogUrl(String raw) {
        try {
            HttpUrl url = checked(raw);
            String path = url.encodedPath().replaceFirst("/+$", "");
            return path.toLowerCase(Locale.ROOT).contains("/venera-configs@") && path.endsWith("/index.json")
                    ? url.newBuilder().encodedPath(path).build().toString() : null;
        } catch (IOException e) { return null; }
    }

    static Result fetchArtifact(String raw, int limit, CancellationSignal signal) throws IOException {
        HttpUrl url = checked(raw);
        String host = url.host();
        Set<String> hosts = new LinkedHashSet<>();
        hosts.add(host);
        if (Arrays.asList("cdn.jsdelivr.net", "fastly.jsdelivr.net", "gcore.jsdelivr.net").contains(host)
                && url.encodedPath().startsWith("/gh/"))
            Collections.addAll(hosts, "fastly.jsdelivr.net", "gcore.jsdelivr.net", "cdn.jsdelivr.net");
        IOException failure = null;
        for (String candidate : hosts) {
            signal.throwIfCanceled();
            try {
                Result result = fetch(url.newBuilder().host(candidate).toString(), "GET", new Headers.Builder().build(), null, limit, signal,
                        url.encodedPath().toLowerCase(Locale.ROOT).endsWith(".js"));
                if (result.status >= 200 && result.status < 300) return result;
                throw new IOException("HTTP " + result.status);
            } catch (IOException e) { failure = e; }
        }
        throw new IOException("无法下载来源（" + host + "）：" + (failure == null ? "连接失败" : failure.getMessage()), failure);
    }

    static Result fetch(String raw, String method, Headers supplied, byte[] data, int limit,
                        CancellationSignal signal) throws IOException {
        return fetch(raw, method, supplied, data, limit, signal, false);
    }

    private static Result fetch(String raw, String method, Headers supplied, byte[] data, int limit,
                                CancellationSignal signal, boolean sameOriginOnly) throws IOException {
        HttpUrl url = checked(raw);
        method = method.toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) throw new IOException("不支持的来源请求方法");
        if (data != null && data.length > 512 * 1024) throw new IOException("来源请求内容过大");
        Headers.Builder filtered = new Headers.Builder();
        int bytes = 0;
        for (int i = 0; i < supplied.size(); i++) {
            String name = supplied.name(i), value = supplied.value(i);
            bytes += name.length() + value.length();
            if (bytes > 16384 || i >= 40) throw new IOException("来源请求头过大");
            if (!BLOCKED.contains(name.toLowerCase(Locale.ROOT))) filtered.add(name, value);
        }
        Headers headers = filtered.build();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        for (int hops = 0; hops < 5; hops++) {
            signal.throwIfCanceled();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new java.net.SocketTimeoutException("来源请求超时");
            RequestBody body = null;
            if (!method.equals("GET") && !method.equals("HEAD")) {
                String ct = headers.get("Content-Type");
                body = RequestBody.create(data == null ? new byte[0] : data, ct == null ? null : MediaType.parse(ct));
            }
            Call call = CLIENT.newCall(new Request.Builder().url(url).headers(headers).method(method, body).build());
            call.timeout().timeout(remaining, TimeUnit.NANOSECONDS);
            signal.setOnCancelListener(call::cancel);
            try (Response res = call.execute()) {
                int status = res.code();
                String location = res.header("Location");
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) && location != null) {
                    HttpUrl next = checked(URI.create(url.toString()).resolve(location).toString());
                    boolean sameOrigin = next.host().equals(url.host()) && next.port() == url.port();
                    if ((status == 303 && !method.equals("HEAD")) || ((status == 301 || status == 302) && method.equals("POST"))) {
                        method = "GET";
                        data = null;
                    }
                    if (!sameOrigin) {
                        if (sameOriginOnly) throw new IOException("脚本跳转到其他站点，请使用最终脚本的 HTTPS 地址并重新确认");
                        if (data != null || (!method.equals("GET") && !method.equals("HEAD")))
                            throw new IOException("不允许跨站转发来源请求内容");
                        headers = new Headers.Builder().build();
                    }
                    url = next;
                    continue;
                }
                if (res.body() == null) return new Result(status, res.headers(), new byte[0], url.toString());
                if (res.body().contentLength() > limit) throw new IOException("来源响应超过大小上限");
                try (InputStream in = res.body().byteStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) != -1;) {
                        signal.throwIfCanceled();
                        if (n > limit - out.size()) throw new IOException("来源响应超过大小上限");
                        out.write(buffer, 0, n);
                    }
                    return new Result(status, res.headers(), out.toByteArray(), url.toString());
                }
            } finally { signal.setOnCancelListener(null); }
        }
        throw new IOException("来源重定向过多");
    }

    private static List<InetAddress> publicLookup(String host) throws UnknownHostException {
        List<InetAddress> resolved = Dns.SYSTEM.lookup(host);
        for (InetAddress address : resolved) if (!publicAddress(address))
            throw new UnknownHostException("来源不允许连接本机、局域网或保留地址");
        return resolved;
    }

    static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] b = address.getAddress();
        int a = b[0] & 255, c = b[1] & 255, d = b[2] & 255;
        if (b.length == 4) return !(a == 0 || a == 10 || a == 127 || a >= 224 || (a == 100 && c >= 64 && c <= 127)
                || (a == 169 && c == 254) || (a == 172 && c >= 16 && c <= 31) || (a == 192 && (c == 168 || c == 0 && (d == 0 || d == 2)))
                || (a == 198 && (c == 18 || c == 19 || c == 51 && d == 100)) || (a == 203 && c == 0 && d == 113));
        return (a & 0xe0) == 0x20 && !(a == 0x20 && c == 2)
                && !(a == 0x20 && c == 1 && ((d & 0xfe) == 0 || d == 0x0d && (b[3] & 255) == 0xb8))
                && !(a == 0x3f && c == 0xff);
    }

    private VeneraHttp() { }
}
