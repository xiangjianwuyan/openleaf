package org.openleaf.reader;

import android.content.Context;

import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadPolicy;
import org.openleaf.reader.core.DownloadUseCase;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * 网络资源落盘执行器：HTTPS 策略复用 CatalogClient.checkedUrl，临时文件 + 校验后提交。
 * 实现 DownloadUseCase.Fetcher，由 JobRepository 记录检查点。
 *
 * 断点续传：仅在"本地 .part 有字节 + 资源标识可验证 + 服务端确认 206 且起点匹配"时续写；
 * 否则删除 part 从头下载。最终对完整文件重新计算 SHA-256，杜绝拼接不同版本内容。
 */
final class AssetDownloader implements DownloadUseCase.Fetcher {
    private static final long DEFAULT_MAX = org.openleaf.reader.core.BookParser.MAX_IMPORT_BYTES;
    private static final int MAX_REDIRECTS = 5;
    private static final java.util.Set<String> ACTIVE = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.regex.Pattern STRONG_ETAG = java.util.regex.Pattern.compile("\"[!#-~\\u0080-\\u00ff]*\"");
    private static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(AssetDownloader.class.getName());
    private final File dir;
    private final UrlPolicy urlPolicy;
    private final long budget;
    private final TransferControl control;

    interface UrlPolicy { String check(String url) throws IOException; }
    interface ConnectionFactory { HttpURLConnection open(URL url) throws IOException; }
    private final ConnectionFactory connections;

    AssetDownloader(Context context) {
        this(context, new TransferControl());
    }

    AssetDownloader(Context context, TransferControl control) {
        this(new File(context.getApplicationContext().getFilesDir(), "downloads"), DEFAULT_MAX, CatalogClient::checkedUrl, control);
    }

    AssetDownloader(File dir, long budget, UrlPolicy urlPolicy) {
        this(dir, budget, urlPolicy, new TransferControl());
    }

    AssetDownloader(File dir, long budget, UrlPolicy urlPolicy, TransferControl control) {
        this(dir, budget, urlPolicy, control, url -> (HttpURLConnection) url.openConnection());
    }

    AssetDownloader(File dir, long budget, UrlPolicy urlPolicy, TransferControl control, ConnectionFactory connections) {
        this.control = control;
        this.connections = connections;
        this.dir = dir;
        this.budget = budget;
        this.urlPolicy = urlPolicy;
    }

    static final class TransferControl {
        private HttpURLConnection current;
        private volatile boolean cancelled;

        void cancel() {
            HttpURLConnection connection;
            synchronized (this) {
                if (cancelled) return;
                cancelled = true;
                connection = current;
            }
            if (connection != null) {
                // Closing a response may block; never disconnect on the UI thread.
                Thread disconnect = new Thread(() -> disconnectSafely(connection), "openleaf-download-stop");
                disconnect.setDaemon(true);
                disconnect.start();
            }
        }

        boolean cancelled() { return cancelled; }
        void check() throws IOException {
            if (cancelled) throw new IOException("下载已取消");
        }

        synchronized void attach(HttpURLConnection connection) throws IOException {
            check();
            current = connection;
        }

        synchronized void detach(HttpURLConnection connection) {
            if (current == connection) current = null;
        }

        synchronized void publish(File staged, File target) throws IOException {
            check();
            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
    }

    @Override public DownloadUseCase.Result fetch(DownloadUseCase.Request request) throws IOException {
        String key = request.stagingKey.isEmpty() ? java.util.UUID.randomUUID().toString() : request.stagingKey;
        if (!ACTIVE.add(key)) return DownloadUseCase.Result.fail("该下载条目正在执行");
        try { return fetchLocked(request, key); }
        finally { ACTIVE.remove(key); }
    }

    private DownloadUseCase.Result fetchLocked(DownloadUseCase.Request request, String key) throws IOException {
        String name = DownloadPolicy.safeFileName(request.fileName, 80);
        // Keep unpublished data out of the directory scanned by the catalog importer.
        File staging = new File(dir, ".staging");
        if (!staging.isDirectory() && !staging.mkdirs() && !staging.isDirectory())
            return DownloadUseCase.Result.fail("无法创建下载暂存目录");
        File target = new File(dir, java.util.UUID.randomUUID() + "-" + name);
        File staged = new File(staging, key + ".part");
        File meta = new File(staging, key + ".part.meta");
        File receipt = request.stagingKey.isEmpty() ? null : new File(staging, key + ".published");
        long limit = request.expectedBytes > 0 ? request.expectedBytes : budget;
        try {
            control.check();
            if (limit > budget) return DownloadUseCase.Result.fail("下载超出本地配额");
            String url = urlPolicy.check(request.url);
            String identity = receipt == null ? "" : ContentContracts.hashHex((url + "\n" + name + "\n"
                    + request.expectedBytes + "\n" + request.expectedSha256).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (receipt != null && receipt.isFile()) {
                DownloadUseCase.Result recovered = recoverPublished(receipt, identity, name, limit);
                if (recovered != null) return recovered;
            }

            // 读取本地断点元数据；仅当 URL 一致且标识可验证时才考虑续传
            Breakpoint bp = readBreakpoint(meta);
            long localBytes = staged.isFile() ? staged.length() : 0;
            boolean canTryResume = bp != null && url.equals(bp.url)
                    && localBytes > 0 && localBytes < bp.total && bp.total <= limit
                    && (request.expectedBytes <= 0 || request.expectedBytes == bp.total)
                    && STRONG_ETAG.matcher(bp.etag).matches();
            if (!canTryResume) {
                if (staged.exists() && !staged.delete()) return DownloadUseCase.Result.fail("无法清理旧下载断点");
                localBytes = 0;
                deleteBreakpoint(meta);
            }

            HttpURLConnection connection = null;
            try {
                connection = openConnection(url, localBytes, canTryResume ? bp : null);
                long declared = connection.getContentLengthLong();

                // Range 判定：206 且起点匹配 + 资源标识一致才续；否则丢弃 part 从头下
                DownloadPolicy.RangeDecision decision = canTryResume
                        ? DownloadPolicy.rangeDecision(connection.getResponseCode(),
                                connection.getHeaderField("Content-Range"), localBytes, declared)
                        : DownloadPolicy.noRange("无本地断点");
                boolean resume = decision.resume && identityEncoding(connection) && decision.total == bp.total
                        && bp.effectiveUrl.equals(connection.getURL().toExternalForm())
                        && bp.etag.equals(connection.getHeaderField("ETag"));
                if (!resume && canTryResume) {
                    int resumeStatus = connection.getResponseCode();
                    if (resumeStatus != 200 && resumeStatus != 206 && resumeStatus != 416)
                        return DownloadUseCase.Result.fail("HTTP " + resumeStatus + "，已保留下载断点");
                    closeConnection(connection); connection = null;
                    if (staged.exists() && !staged.delete()) return DownloadUseCase.Result.fail("无法清理旧下载断点");
                    localBytes = 0;
                    deleteBreakpoint(meta);
                    connection = openConnection(url, 0, null);
                    declared = connection.getContentLengthLong();
                }
                int status = connection.getResponseCode();
                if (!resume && status != HttpURLConnection.HTTP_OK)
                    return DownloadUseCase.Result.fail("全量下载要求 HTTP 200，实际 HTTP " + status);
                if (!identityEncoding(connection)) return DownloadUseCase.Result.fail("下载响应未使用原始字节编码");
                long startAt = resume ? localBytes : 0;
                long responseTotal = resume ? decision.total : declared;
                if (responseTotal > limit) return DownloadUseCase.Result.fail("资源超过大小上限");
                long expectedBody = responseTotal == DownloadPolicy.UNKNOWN_LENGTH
                        ? DownloadPolicy.UNKNOWN_LENGTH : responseTotal - startAt;

                long incoming = expectedBody == DownloadPolicy.UNKNOWN_LENGTH ? limit - startAt : expectedBody;
                if (!DownloadPolicy.quotaAllows(startAt, incoming, limit, usableSpace(dir)))
                    return DownloadUseCase.Result.fail("下载超出本地配额或空间不足");
                String responseEtag = connection.getHeaderField("ETag");
                // Persist the response identity before the first byte; process death never reaches catch.
                if (!resume && !request.stagingKey.isEmpty() && responseTotal > 0 && responseEtag != null
                        && STRONG_ETAG.matcher(responseEtag).matches()) {
                    saveBreakpoint(meta, new Breakpoint(url, connection.getURL().toExternalForm(), responseEtag, responseTotal));
                }
                long written = writeBody(connection, staged, startAt, incoming);
                if (expectedBody != DownloadPolicy.UNKNOWN_LENGTH && written != expectedBody)
                    throw new IOException("下载响应体长度与声明不符");

                // 完整文件重新计算哈希（续传时对全部字节摘要，不信任分段的旧摘要）
                control.check();
                String sha = hashFile(staged);
                if (written == 0 && startAt == 0) return DownloadUseCase.Result.fail("下载内容为空");
                long total = startAt + written;
                if (request.expectedBytes > 0 && total != request.expectedBytes)
                    return DownloadUseCase.Result.fail("下载长度与预期不符");
                if (request.expectedSha256 != null && !request.expectedSha256.isEmpty()
                        && !request.expectedSha256.equalsIgnoreCase(sha))
                    return DownloadUseCase.Result.fail("下载内容校验失败");
                // Persist proof before rename. The target itself distinguishes prepared from published.
                if (receipt != null) {
                    Properties proof = new Properties();
                    proof.setProperty("identity", identity);
                    proof.setProperty("file", target.getName());
                    proof.setProperty("bytes", Long.toString(total));
                    proof.setProperty("sha256", sha);
                    saveProperties(receipt, proof);
                }
                control.publish(staged, target);
                try { deleteBreakpoint(meta); }
                catch (IOException cleanup) { LOG.warning("Committed download checkpoint cleanup failed"); }
                return DownloadUseCase.Result.ok(target.getAbsolutePath(), sha);
            } finally {
                if (connection != null) closeConnection(connection);
            }
        } catch (Exception error) {
            // Keep only bytes paired with a persisted checkpoint. No metadata is created on failure.
            if (!meta.isFile() && staged.exists() && !staged.delete())
                LOG.warning("Unverified partial download could not be removed");
            return DownloadUseCase.Result.fail(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        }
    }

    /** 打开连接（含重定向），可选 Range 头。 */
    private HttpURLConnection openConnection(String startUrl, long from, Breakpoint checkpoint) throws Exception {
        String url = startUrl;
        HttpURLConnection connection = null;
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            connection = connections.open(new URL(url));
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("User-Agent", "OpenLeaf/1.0 DownloadAdapter");
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (checkpoint != null && checkpoint.effectiveUrl.equals(connection.getURL().toExternalForm())) {
                connection.setRequestProperty("Range", "bytes=" + from + "-");
                connection.setRequestProperty("If-Range", checkpoint.etag);
            }
            int code;
            try {
                control.attach(connection);
                code = connection.getResponseCode();
                control.check();
            } catch (IOException | RuntimeException failure) { closeConnection(connection); throw failure; }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String next = connection.getHeaderField("Location");
                closeConnection(connection); connection = null;
                if (next == null) throw new IOException("重定向缺少地址");
                url = urlPolicy.check(new URI(url).resolve(next).toString());
                continue;
            }
            break;
        }
        if (connection == null) throw new IOException("重定向次数过多");
        return connection;
    }

    private void closeConnection(HttpURLConnection connection) {
        control.detach(connection);
        disconnectSafely(connection);
    }

    private static void disconnectSafely(HttpURLConnection connection) {
        try { connection.disconnect(); }
        catch (RuntimeException cleanup) {
            // Cleanup must not replace a transfer outcome. Do not log URLs or exception messages.
            LOG.warning("Download connection cleanup failed: " + cleanup.getClass().getSimpleName());
        }
    }

    private static boolean identityEncoding(HttpURLConnection connection) {
        String encoding = connection.getHeaderField("Content-Encoding");
        return encoding == null || "identity".equalsIgnoreCase(encoding.trim());
    }

    /** 写入响应体；startAt>0 时以 raf 追加模式续写。返回本次写入字节数。 */
    private long writeBody(HttpURLConnection connection, File staged, long startAt, long budget) throws IOException {
        long written = 0;
        control.check();
        try (InputStream in = connection.getInputStream()) {
            if (startAt > 0) {
                try (RandomAccessFile raf = new RandomAccessFile(staged, "rw")) {
                    raf.seek(startAt);
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        written += n;
                        if (written > budget) throw new IOException("下载超过大小上限");
                        control.check();
                        raf.write(buffer, 0, n);
                    }
                    raf.getFD().sync();
                }
            } else {
                try (FileOutputStream out = new FileOutputStream(staged)) {
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        written += n;
                        if (written > budget) throw new IOException("下载超过大小上限");
                        control.check();
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
            }
        }
        return written;
    }

    /** 对整份文件计算 SHA-256。 */
    private static String hashFile(File file) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file)) {
            return ContentContracts.hashHex(in);
        }
    }

    // ---------- 断点元数据 sidecar（纯文本 Properties，避免引入依赖） ----------
    private static final class Breakpoint {
        final String url, effectiveUrl, etag;
        final long total;
        Breakpoint(String url, String effectiveUrl, String etag, long total) {
            this.url = url; this.effectiveUrl = effectiveUrl; this.etag = etag; this.total = total;
        }
    }

    private Breakpoint readBreakpoint(File meta) {
        if (!meta.isFile()) return null;
        try (InputStream in = new java.io.FileInputStream(meta)) {
            Properties p = new Properties();
            p.load(in);
            return new Breakpoint(p.getProperty("url", ""), p.getProperty("effectiveUrl", ""),
                    p.getProperty("etag", ""), Long.parseLong(p.getProperty("total", "0")));
        } catch (IOException | IllegalArgumentException invalid) {
            LOG.warning("Invalid download checkpoint; restarting download");
            return null;
        }
    }

    private DownloadUseCase.Result recoverPublished(File receipt, String identity, String name, long limit) throws IOException {
        Properties proof = new Properties();
        try (InputStream in = new java.io.FileInputStream(receipt)) { proof.load(in); }
        if (!identity.equals(proof.getProperty("identity")))
            throw new IOException("已提交记录与下载请求不一致");
        String fileName = proof.getProperty("file", "");
        if (!fileName.matches("[0-9a-f-]{36}-" + java.util.regex.Pattern.quote(name)))
            throw new IOException("已提交记录的文件名无效");
        File published = new File(dir, fileName);
        if (Files.isSymbolicLink(published.toPath())) throw new IOException("已提交文件路径无效");
        if (!published.exists()) return null; // e.g. the process stopped before the atomic rename.
        long bytes = Long.parseLong(proof.getProperty("bytes", "0"));
        String sha = proof.getProperty("sha256", "");
        if (!published.isFile() || bytes <= 0 || bytes > limit || published.length() != bytes
                || !sha.matches("[0-9a-f]{64}") || !sha.equals(hashFile(published)))
            throw new IOException("已提交文件与校验记录不一致");
        control.check();
        return DownloadUseCase.Result.ok(published.getAbsolutePath(), sha);
    }

    private void saveBreakpoint(File meta, Breakpoint checkpoint) throws IOException {
        Properties p = new Properties();
        p.setProperty("url", checkpoint.url);
        p.setProperty("effectiveUrl", checkpoint.effectiveUrl);
        p.setProperty("etag", checkpoint.etag);
        p.setProperty("total", Long.toString(checkpoint.total));
        saveProperties(meta, p);
    }

    private void saveProperties(File meta, Properties p) throws IOException {
        File pending = new File(meta.getPath() + ".new");
        try {
            try (FileOutputStream out = new FileOutputStream(pending)) {
                p.store(out, "OpenLeaf download metadata");
                out.getFD().sync();
            }
            Files.move(pending.toPath(), meta.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            if (pending.exists() && !pending.delete())
                LOG.warning("Temporary checkpoint could not be removed");
        }
    }

    private void deleteBreakpoint(File meta) throws IOException { Files.deleteIfExists(meta.toPath()); }

    private static long usableSpace(File dir) {
        try { return dir.getUsableSpace(); }
        catch (RuntimeException unknown) { return DownloadPolicy.UNKNOWN_LENGTH; }
    }
}
