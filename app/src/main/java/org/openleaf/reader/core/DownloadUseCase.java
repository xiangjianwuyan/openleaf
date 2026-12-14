package org.openleaf.reader.core;

import java.io.IOException;

/**
 * 下载编排：走同一 Job/JobItem 任务模型，但业务规则与导入不同。
 * 纯 JVM；HTTP 与文件写入由 Android 层注入。
 */
public final class DownloadUseCase {
    private static final String PLAN_V1 = "download-v1:";
    private static final java.util.Set<String> ACTIVE_JOBS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private DownloadUseCase() { }

    /** Persist a distinct pending job before dispatch; replay must reuse that id. */
    public static String enqueue(ContentContracts.JobRepository jobs, String source,
                                 java.util.List<Request> requests) {
        if (requests.isEmpty()) throw new IllegalArgumentException("下载任务没有条目");
        String id = "download-" + java.util.UUID.randomUUID();
        jobs.create(id, "download", source, toJobItems(requests));
        return id;
    }

    /** 一个下载项：URL + 目标文件名 + 预期校验值。 */
    public static final class Request {
        public final String url;
        public final String fileName;
        public final String expectedSha256;
        public final long expectedBytes;
        public final String stagingKey;

        public Request(String url, String fileName, String expectedSha256, long expectedBytes) {
            this(url, fileName, expectedSha256, expectedBytes, "");
        }

        private Request(String url, String fileName, String expectedSha256, long expectedBytes, String stagingKey) {
            this.url = url == null ? "" : url;
            this.fileName = fileName == null ? "download" : fileName;
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256;
            this.expectedBytes = expectedBytes;
            this.stagingKey = stagingKey;
        }
    }

    public static final class Result {
        public final boolean success;
        public final String localPath;
        public final String sha256;
        public final String error;

        Result(boolean success, String localPath, String sha256, String error) {
            this.success = success; this.localPath = localPath; this.sha256 = sha256; this.error = error;
        }
        public static Result ok(String path, String sha) { return new Result(true, path, sha, null); }
        public static Result fail(String error) { return new Result(false, null, null, error); }
    }

    /** 下载执行器：实现方负责 HTTPS 策略、临时文件、校验后原子提交。 */
    public interface Fetcher {
        Result fetch(Request request) throws IOException;
    }

    public interface Progress {
        void onItemDone(int processed, int total, Result result);
        boolean cancelled();
    }

    /**
     * 逐项下载并写检查点；已 DONE 的项跳过（幂等），失败项可重试。
     * 与 ImportUseCase.run 共用 JobRepository，但这里没有 duplicates 概念。
     */
    public static Summary run(java.util.List<Request> requests, ContentContracts.JobRepository jobs,
                              String jobId, Fetcher fetcher, Progress progress) {
        if (!ACTIVE_JOBS.add(jobId)) throw new IllegalStateException("该下载任务正在执行");
        try {
            return runOwned(requests, jobs, jobId, fetcher, progress);
        } finally {
            ACTIVE_JOBS.remove(jobId);
        }
    }

    private static Summary runOwned(java.util.List<Request> requests, ContentContracts.JobRepository jobs,
                                    String jobId, Fetcher fetcher, Progress progress) {
        java.util.Map<Integer, ContentContracts.JobItem> finished = new java.util.HashMap<>();
        for (ContentContracts.JobItem item : jobs.items(jobId))
            if (item.state == ContentContracts.ItemState.DONE) finished.put(item.seq, item);
        String jobKey = ContentContracts.hashHex(jobId.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        int processed = 0, succeeded = 0, failed = 0;
        boolean started = false;
        for (int i = 0; i < requests.size(); i++) {
            Request request = requests.get(i);
            ContentContracts.JobItem completed = finished.get(i);
            if (completed != null && request.url.equals(completed.uri)
                    && request.fileName.equals(completed.relativePath) && request.expectedBytes == completed.size
                    && (completed.format.equals(PLAN_V1 + request.expectedSha256)
                        || (request.expectedSha256.isEmpty() && completed.format.equals(extensionOf(request.fileName))))) {
                succeeded++;
                processed++;
                continue;
            }
            if (progress != null && progress.cancelled()) {
                jobs.updateState(jobId, ContentContracts.JobState.PAUSED, processed, succeeded, 0, failed);
                return new Summary(processed, succeeded, failed, true);
            }
            if (!started) {
                jobs.updateState(jobId, ContentContracts.JobState.RUNNING, processed, succeeded, 0, failed);
                started = true;
            }
            Result result;
            try {
                result = fetcher.fetch(new Request(request.url, request.fileName, request.expectedSha256,
                        request.expectedBytes, jobKey + "-" + i));
            }
            catch (IOException | RuntimeException error) {
                result = Result.fail(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            }
            // A committed result wins a late cancellation, but a cancelled transfer is not a failed item.
            if (!result.success && progress != null && progress.cancelled()) {
                jobs.checkpoint(jobId, i, ContentContracts.ItemState.PENDING, null, null,
                        ContentContracts.JobState.PAUSED, processed, succeeded, 0, failed);
                return new Summary(processed, succeeded, failed, true);
            }
            if (result.success) succeeded++; else failed++;
            processed++;
            jobs.checkpoint(jobId, i, result.success ? ContentContracts.ItemState.DONE : ContentContracts.ItemState.FAILED,
                    result.localPath, result.error, ContentContracts.JobState.RUNNING, processed, succeeded, 0, failed);
            if (progress != null) progress.onItemDone(processed, requests.size(), result);
        }
        jobs.updateState(jobId, ContentContracts.JobState.DONE, processed, succeeded, 0, failed);
        return new Summary(processed, succeeded, failed, false);
    }

    public static final class Summary {
        public final int processed, succeeded, failed;
        public final boolean paused;
        Summary(int processed, int succeeded, int failed, boolean paused) {
            this.processed = processed; this.succeeded = succeeded; this.failed = failed; this.paused = paused;
        }
    }

    public static java.util.List<ContentContracts.JobItem> toJobItems(java.util.List<Request> requests) {
        java.util.List<ContentContracts.JobItem> result = new java.util.ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            Request r = requests.get(i);
            result.add(new ContentContracts.JobItem(i, r.url, r.fileName,
                    PLAN_V1 + r.expectedSha256, r.expectedBytes));
        }
        return java.util.Collections.unmodifiableList(result);
    }

    /** Reconstruct a complete plan without renumbering items or dropping a checksum. Legacy rows fail closed. */
    public static java.util.List<Request> restorePlan(java.util.List<ContentContracts.JobItem> items) {
        java.util.List<ContentContracts.JobItem> ordered = new java.util.ArrayList<>(items);
        ordered.sort(java.util.Comparator.comparingInt(item -> item.seq));
        if (ordered.isEmpty()) throw new IllegalArgumentException("下载任务没有条目");
        java.util.List<Request> result = new java.util.ArrayList<>(ordered.size());
        for (ContentContracts.JobItem item : ordered) {
            if (item.seq != result.size() || !item.format.startsWith(PLAN_V1)
                    || item.uri.trim().isEmpty() || item.relativePath.trim().isEmpty())
                throw new IllegalArgumentException("下载任务记录不完整或版本不支持");
            String sha = item.format.substring(PLAN_V1.length());
            if (!sha.isEmpty() && !sha.matches("(?i)[0-9a-f]{64}"))
                throw new IllegalArgumentException("下载任务校验值无效");
            result.add(new Request(item.uri, item.relativePath, sha, item.size));
        }
        return java.util.Collections.unmodifiableList(result);
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 ? name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
    }
}
