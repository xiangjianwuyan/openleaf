package org.openleaf.reader.core;

import java.util.List;

/**
 * L3 AI 轨道路由器（纯 JVM 可测）：
 * 优先 LOCAL（本地模型就绪且启用）→ CLOUD（云端已启用 + 有 key + 本次已同意发送）→ RULE（离线保底）。
 * 上游失败时自动降级到 RULE 并携带非空 degradedReason，不把失败伪装为空成功。
 */
public final class AiRouter {
    public static final class Availability {
        public final boolean localReady;
        public final boolean localActive;
        public final boolean cloudEnabled;
        public final boolean hasCloudKey;
        public final boolean userConsented;

        public Availability(boolean localReady, boolean localActive,
                            boolean cloudEnabled, boolean hasCloudKey, boolean userConsented) {
            this.localReady = localReady;
            this.localActive = localActive;
            this.cloudEnabled = cloudEnabled;
            this.hasCloudKey = hasCloudKey;
            this.userConsented = userConsented;
        }

        public static Availability offlineOnly() {
            return new Availability(false, false, false, false, false);
        }
    }

    private AiRouter() {}

    public static AiService.Mode selectMode(Availability a) {
        if (a == null) return AiService.Mode.RULE;
        if (a.localReady && a.localActive) return AiService.Mode.LOCAL;
        if (a.cloudEnabled && a.hasCloudKey && a.userConsented) return AiService.Mode.CLOUD;
        return AiService.Mode.RULE;
    }

    public static AiService.Result route(AiService.Request req, Availability a,
                                         AiService localBackend, AiService cloudBackend) {
        if (req == null) {
            return AiService.Result.fail(AiService.Mode.RULE, AiService.FailureKind.INVALID_INPUT, "请求为空");
        }
        AiService.Mode target = selectMode(a);
        if (target == AiService.Mode.LOCAL && localBackend != null) {
            AiService.Result res = safeRun(localBackend, req, AiService.Mode.LOCAL);
            if (res.ok) return res;
            return fallbackRule(req, "本地模型失败（" + res.failure + "），已降级为离线模式", res.failure);
        }
        if (target == AiService.Mode.CLOUD && cloudBackend != null) {
            AiService.Result res = safeRun(cloudBackend, req, AiService.Mode.CLOUD);
            if (res.ok) return res;
            return fallbackRule(req, "云端接口失败（" + res.failure + "），已降级为离线模式", res.failure);
        }
        return fallbackRule(req, "未配置本地模型或云端密钥，当前使用离线模式", AiService.FailureKind.CAPABILITY_UNSUPPORTED);
    }

    private static AiService.Result safeRun(AiService backend, AiService.Request req, AiService.Mode mode) {
        try {
            AiService.Result r = backend.run(req);
            if (r == null) {
                return AiService.Result.fail(mode, AiService.FailureKind.RUNTIME_ERROR, "空响应");
            }
            return r;
        } catch (Throwable t) {
            return AiService.Result.fail(mode, AiService.FailureKind.RUNTIME_ERROR,
                    t.getMessage() == null ? "执行异常" : t.getMessage());
        }
    }

    private static AiService.Result fallbackRule(AiService.Request req, String reason,
                                                 AiService.FailureKind upstreamFailure) {
        if (req.capability == AiService.Capability.OUTLINE) {
            List<String> lines = LocalChapterExcerpt.extract(req.title, req.text);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines.get(i));
            }
            return AiService.Result.success(AiService.Mode.RULE, sb.toString(), "", reason);
        }
        return AiService.Result.fail(AiService.Mode.RULE, upstreamFailure, reason);
    }

    /** 脱敏展示 API Key（不把完整明文写日志或界面）。 */
    public static String maskApiKey(String key) {
        if (key == null) return "";
        String s = key.trim();
        if (s.isEmpty()) return "";
        if (s.length() <= 6) return "****";
        int prefix = s.startsWith("sk-") ? 3 : 2;
        return s.substring(0, prefix) + "****" + s.substring(s.length() - 4);
    }
}
