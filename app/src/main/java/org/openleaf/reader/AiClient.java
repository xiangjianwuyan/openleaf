package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;

import org.openleaf.reader.core.AiAssist;

import java.util.HashSet;
import java.util.Set;

import okhttp3.Call;

/**
 * 阶段 3-A（T1=A'）：AI 云端旁路的 Android 层 HTTP 客户端。
 *
 * <p>隐私：API key 只存独立 prefs 文件 {@code ai_settings}（**不在 LibraryBackup 的 reader_prefs 白名单内**，
 * 不进备份、不写日志）；请求只在用户显式开启且有 key 时发出；单章裁剪文本，不传整本。
 * 单次网络调用有总时限；取消会关闭活动连接。</p>
 */
final class AiClient {
    private static final String PREFS = "ai_settings";
    private static final String KEY_ENABLED = "ai_enabled";
    private static final String KEY_API_KEY = "ai_api_key";
    private static final String KEY_ENDPOINT = "ai_endpoint";
    /** 默认端点不含任何 key；用户可在设置里改为自建/兼容端点。 */
    static final String DEFAULT_ENDPOINT = "https://api.openai.com/v1/chat/completions";

    private AiClient() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static final class Settings {
        private final boolean enabled;
        private final String key, endpoint;
        private final long revision;

        private Settings(boolean enabled, String key, String endpoint, long revision) {
            this.enabled = enabled;
            this.key = key;
            this.endpoint = endpoint;
            this.revision = revision;
        }

        boolean enabled() { return enabled; }
        String endpoint() { return endpoint; }
        boolean ready() { return enabled && !key.isEmpty() && !checkedEndpoint(endpoint).isEmpty(); }
    }

    private static final AiHttpTransport TRANSPORT = new AiHttpTransport(AiAssist.TIMEOUT_MS);
    private static final Set<Call> ACTIVE_CALLS = new HashSet<>();
    private static long revision;

    /** 一个用户操作的配置和取消令牌；所有可变字段由 AiClient.class 保护。 */
    static final class Request {
        private final Settings settings;
        private Call call;
        private boolean cancelled;

        Request(Settings settings) { this.settings = settings; }

        void cancel() {
            synchronized (AiClient.class) {
                cancelled = true;
                if (call != null) call.cancel();
            }
        }

        boolean isCancelled() {
            synchronized (AiClient.class) {
                return cancelled || settings.revision != revision;
            }
        }
    }

    private static void invalidateRequests() {
        revision++;
        for (Call call : ACTIVE_CALLS) call.cancel();
    }

    static synchronized Settings snapshot(Context c) {
        java.util.Map<String, ?> values = prefs(c).getAll();
        Object key = values.get(KEY_API_KEY), endpoint = values.get(KEY_ENDPOINT);
        return new Settings(Boolean.TRUE.equals(values.get(KEY_ENABLED)), key instanceof String ? (String) key : "",
                endpoint instanceof String ? (String) endpoint : DEFAULT_ENDPOINT, revision);
    }

    static boolean ready(Context c) { return snapshot(c).ready(); }

    private static String checkedEndpoint(String endpoint) {
        try { return CatalogClient.checkedUrl(endpoint); }
        catch (java.io.IOException invalid) { return ""; }
    }

    static synchronized boolean save(Context c, boolean enabled, String key, String endpoint) {
        String next = checkedEndpoint(endpoint == null || endpoint.trim().isEmpty() ? DEFAULT_ENDPOINT : endpoint);
        if (next.isEmpty()) return false;
        Settings previous = snapshot(c);
        String boundKey = AiAssist.keyForEndpoint(checkedEndpoint(previous.endpoint), previous.key, next, key);
        if (previous.enabled == enabled && previous.key.equals(boundKey) && previous.endpoint.equals(next)) return true;
        invalidateRequests();
        prefs(c).edit().putBoolean(KEY_ENABLED, enabled).putString(KEY_API_KEY, boundKey)
                .putString(KEY_ENDPOINT, next).apply();
        return true;
    }

    /** 清除密钥，并取消使用旧配置的活动请求。 */
    static synchronized void clearKey(Context c) {
        invalidateRequests();
        prefs(c).edit().remove(KEY_API_KEY).apply();
    }

    /**
     * 请求单章摘要。返回清洗后的摘要；失败/无 key/无网时返回 null（调用方降级到规则式结果）。
     * 不抛异常到 UI 线程。
     */
    static String summarize(Request request, String chapterHead) {
        Settings settings = request.settings;
        if (!AiAssist.shouldRequest(settings.enabled, settings.key, chapterHead)) return null;
        String prompt = AiAssist.buildPrompt(chapterHead);
        if (prompt == null) return null;
        return execute(request, prompt);
    }

    /**
     * 0.67.0 选段对照翻译：仅在用户显式点击「翻译」且已配置 API Key 时调用，单次最多发送 1500 字。
     */
    static String translate(Request request, String snippet, String targetLang) {
        Settings settings = request.settings;
        if (!AiAssist.shouldRequest(settings.enabled, settings.key, snippet)) return null;
        String clipped = snippet.trim();
        if (clipped.isEmpty()) return null;
        if (clipped.length() > 1500) clipped = clipped.substring(0, 1500);
        String lang = (targetLang == null || targetLang.trim().isEmpty()) ? "简体中文" : targetLang.trim();
        String prompt = "请将以下阅读选段准确、自然地翻译为" + lang + "，只输出译文，不要附加解释：\n\n" + clipped;
        return execute(request, prompt);
    }

    /**
     * 0.67.0 章节思维导图（AI 深度提炼）：输出标准 Markdown 层级大纲（# / ## / -），单次最多发送 3000 字。
     */
    static String mindMap(Request request, String chapterTitle, String chapterText) {
        Settings settings = request.settings;
        if (!AiAssist.shouldRequest(settings.enabled, settings.key, chapterText)) return null;
        String clipped = chapterText.trim();
        if (clipped.isEmpty()) return null;
        if (clipped.length() > 3000) clipped = clipped.substring(0, 3000);
        String title = (chapterTitle == null || chapterTitle.trim().isEmpty()) ? "当前章节" : chapterTitle.trim();
        String prompt = "请将以下章节内容提炼为清晰的 Markdown 思维导图（仅使用 # 章节标题、## 分支主题、- 要点，不超过 12 条，不要附加多余解释）：\n\n章节：" + title + "\n\n" + clipped;
        return execute(request, prompt);
    }

    /**
     * Conservative text repair for the text-cleaner page. The caller still previews the
     * result and must explicitly confirm the overwrite.
     */
    static String cleanText(Request request, String source) {
        if (request == null || !request.settings.ready()) return null;
        String prompt = AiAssist.buildCleaningPrompt(source);
        if (prompt == null) return null;
        return execute(request, prompt, AiAssist.MAX_CLEAN_OUTPUT_CHARS);
    }

    /**
     * OpenAI-compatible local model endpoint. Only loopback / emulator-host addresses are
     * accepted here; remote endpoints must use the separate HTTPS API configuration.
     */
    static String cleanTextAtLocalEndpoint(String endpoint, String key, String source) {
        String url = checkedLocalEndpoint(endpoint);
        String prompt = AiAssist.buildCleaningPrompt(source);
        if (url.isEmpty() || prompt == null) return null;
        Call call = null;
        try {
            call = TRANSPORT.newCall(url, key, AiAssist.requestBody(prompt, 4096));
            String json = TRANSPORT.execute(call);
            return json == null ? null : AiAssist.parseContent(json, AiAssist.MAX_CLEAN_OUTPUT_CHARS);
        } catch (java.io.IOException | IllegalArgumentException ignored) {
            return null;
        } finally {
            if (call != null) call.cancel();
        }
    }

    private static String execute(Request request, String prompt) {
        return execute(request, prompt, AiAssist.MAX_OUTPUT_CHARS);
    }

    private static String execute(Request request, String prompt, int maxOutputChars) {
        Call call = null;
        try {
            String url = CatalogClient.checkedUrl(request.settings.endpoint);
            synchronized (AiClient.class) {
                if (request.isCancelled() || request.call != null) return null;
                int maxTokens = maxOutputChars > AiAssist.MAX_OUTPUT_CHARS ? 4096 : 300;
                call = TRANSPORT.newCall(url, request.settings.key, AiAssist.requestBody(prompt, maxTokens));
                request.call = call;
                ACTIVE_CALLS.add(call);
            }
            String json = TRANSPORT.execute(call);
            return request.isCancelled() || json == null ? null : AiAssist.parseContent(json, maxOutputChars);
        } catch (java.io.IOException | IllegalArgumentException ignored) {
            return null; // 无网/超时/无效配置 → 降级，不打断阅读
        } finally {
            if (call != null) synchronized (AiClient.class) {
                ACTIVE_CALLS.remove(call);
                request.call = null;
            }
        }
    }

    private static String checkedLocalEndpoint(String endpoint) {
        try {
            java.net.URI uri = new java.net.URI(endpoint == null ? "" : endpoint.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT);
            boolean localHost = "localhost".equals(host) || "127.0.0.1".equals(host)
                    || "::1".equals(host) || "10.0.2.2".equals(host);
            if ((! "http".equals(scheme) && ! "https".equals(scheme))
                    || !localHost || uri.getUserInfo() != null || uri.getFragment() != null) {
                return "";
            }
            return uri.toASCIIString();
        } catch (java.net.URISyntaxException invalid) {
            return "";
        }
    }
}
