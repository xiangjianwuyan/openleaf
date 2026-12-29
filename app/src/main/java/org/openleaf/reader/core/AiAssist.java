package org.openleaf.reader.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 阶段 3-A AI 云端旁路（T1=A'）的纯 JVM 逻辑：输入裁剪、请求/响应封装、结果清洗与降级判定。
 *
 * <p>网络 IO 由 Android 层完成；本类不碰网络、不碰 Android API，可单测。
 * 隐私口径：阅读工具按操作裁剪，清洁单独限制文件全文；预览和发送共用同一份文本。
 * 安全口径：服务端返回的文本必须经 {@link #sanitize(String)} 去除控制字符与超长截断。</p>
 */
public final class AiAssist {
    private AiAssist() { }

    /** Endpoints are validated by the caller; an empty endpoint can never accept a key. */
    public static String keyForEndpoint(String previousEndpoint, String previousKey,
                                        String endpoint, String enteredKey) {
        if (endpoint == null || endpoint.isEmpty()) return "";
        String saved = previousKey == null ? "" : previousKey;
        String entered = enteredKey == null ? "" : enteredKey.trim();
        if (endpoint.equals(previousEndpoint)) return entered.isEmpty() ? saved : entered;
        return entered.equals(saved) ? "" : entered;
    }

    /** 单次请求最多发送的字符数（按码点），远小于整本书。 */
    public static final int MAX_INPUT_CHARS = 2000;
    /** 翻译与导图沿用原有 UTF-16 单元预算，截断位置遇到代理对时向前退一位。 */
    public static final int TRANSLATION_UNITS = 1500;
    public static final int MIND_MAP_UNITS = 3000;
    /** 单次返回最多接受的字符数。 */
    public static final int MAX_OUTPUT_CHARS = 2000;
    /** Text cleaning is opt-in and bounded separately from short summaries. */
    public static final int MAX_CLEAN_INPUT_CHARS = 12000;
    public static final int MAX_CLEAN_OUTPUT_CHARS = 16000;
    /** 超时上限（毫秒），Android 层据此设置 connect/read timeout。 */
    public static final int TIMEOUT_MS = 15000;

    /** 默认指令：只做摘要，不改写原文。 */
    public static final String DEFAULT_PROMPT = "请用中文简洁总结以下内容，不超过150字，不要编造原文没有的信息：\n";

    /**
     * 把单章开头裁到 MAX_INPUT_CHARS 码点，绝不切开代理对；
     * null/空返回空串（调用方应跳过该章，不发起请求）。
     */
    public static String clipInput(String chapterHead) {
        if (chapterHead == null || chapterHead.isEmpty()) return "";
        String s = chapterHead.trim();
        if (s.isEmpty()) return "";
        int count = s.codePointCount(0, s.length());
        if (count <= MAX_INPUT_CHARS) return s;
        return s.substring(0, s.offsetByCodePoints(0, MAX_INPUT_CHARS));
    }

    /** 统一选段与导图正文的预览、发送范围，避免二次裁剪改变尾部空格。 */
    public static String clipExcerpt(String source, int units) {
        String text = source == null ? "" : source.trim();
        int end = Math.max(0, Math.min(units, text.length()));
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }

    /** 章节标题也会传给模型，单独列出，不能只预览正文。 */
    public static String mindMapInput(String title, String text) {
        String body = clipExcerpt(text, MIND_MAP_UNITS);
        if (body.isEmpty()) return "";
        String chapter = title == null || title.trim().isEmpty() ? "当前章节" : title.trim();
        return "章节：" + chapter + "\n\n" + body;
    }

    /** 组装完整 prompt；输入为空返回 null（不发送空请求）。 */
    public static String buildPrompt(String chapterHead) {
        String clipped = clipInput(chapterHead);
        return clipped.isEmpty() ? null : DEFAULT_PROMPT + clipped;
    }

    /** Prompt for conservative text repair: preserve all content except clearly corrupted fragments. */
    public static String buildCleaningPrompt(String text) {
        String clipped = clipCleaningInput(text);
        if (clipped.isEmpty()) return null;
        return "请清洁下面的小说文本。只修复明显的 OCR、编码或异常符号损坏，"
                + "保留人物名、标点、换行和原有叙事，不要删掉正常内容，不要总结、解释或添加文本。"
                + "只输出清洁后的原文：\n\n" + clipped;
    }

    public static String clipCleaningInput(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        String value = text;
        int count = value.codePointCount(0, value.length());
        if (count <= MAX_CLEAN_INPUT_CHARS) return value;
        return value.substring(0, value.offsetByCodePoints(0, MAX_CLEAN_INPUT_CHARS));
    }

    /**
     * 清洗模型输出：去掉控制字符（保留换行）、压缩连续空行、按码点截断到 MAX_OUTPUT_CHARS。
     * 空/全空白返回 null（调用方降级到规则式结果）。
     */
    public static String sanitize(String raw) {
        return sanitize(raw, MAX_OUTPUT_CHARS);
    }

    /** Sanitize model output with a caller-specific bound. */
    public static String sanitize(String raw, int maxChars) {
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder();
        boolean lastNewline = false;
        for (int i = 0; i < raw.length();) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n' || cp == '\r') {
                if (!lastNewline && sb.length() > 0) { sb.append('\n'); lastNewline = true; }
            } else if (cp >= 0x20 || cp >= 0x4e00 && cp <= 0x9fff) {
                sb.appendCodePoint(cp);
                lastNewline = false;
            }
        }
        String out = sb.toString().trim();
        if (out.isEmpty()) return null;
        int limit = Math.max(1, maxChars);
        if (out.codePointCount(0, out.length()) > limit)
            out = out.substring(0, out.offsetByCodePoints(0, limit));
        return out;
    }

    public static String sanitizeCleaningOutput(String raw) {
        return sanitize(raw, MAX_CLEAN_OUTPUT_CHARS);
    }

    /** 从简化的 OpenAI 兼容 JSON 响应中提取 content；不依赖 org.json（纯 JVM 可测）。 */
    public static String parseContent(String json) {
        return parseContent(json, MAX_OUTPUT_CHARS);
    }

    public static String parseContent(String json, int maxChars) {
        if (json == null || json.isEmpty()) return null;
        int idx = json.indexOf("\"content\"");
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx + 9);
        if (colon < 0) return null;
        int q = json.indexOf('"', colon + 1);
        if (q < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = q + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') break;
            if (c == '\\' && i + 1 < json.length()) {
                char n = json.charAt(++i);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    default: sb.append(n);
                }
            } else sb.append(c);
        }
        return sanitize(sb.toString(), maxChars);
    }

    /** 是否应发起请求：默认关、无 key、无输入 任一成立则不发。 */
    public static boolean shouldRequest(boolean enabled, String apiKey, String chapterHead) {
        if (!enabled) return false;
        if (apiKey == null || apiKey.trim().isEmpty()) return false;
        return clipInput(chapterHead).length() > 0;
    }

    /** 降级结果：AI 失败时用规则式首句，保持输出结构一致。 */
    public static String fallback(String ruleBasedLead) {
        return sanitize(ruleBasedLead);
    }

    /** 隐私告知文案（UI 必须原样展示，不能含糊）。 */
    public static final String PRIVACY_NOTICE =
            "启用后，翻译可发送选段，摘要可发送本章开头，导图还会发送章节标题，文本清洁可发送所选文件全文。"
                    + "每次确认后才会发送到你配置的第三方服务，需要联网并提供 API key。关闭后仍可用本地提纲和规则清洁。";

    /** 生成请求体（OpenAI chat/completions 兼容格式），用字符串拼接不引入 JSON 库。 */
    public static String requestBody(String prompt) {
        return requestBody(prompt, 300);
    }

    public static String requestBody(String prompt, int maxTokens) {
        String safe = escapeJson(prompt == null ? "" : prompt);
        return "{\"model\":\"gpt-4o-mini\",\"messages\":[{\"role\":\"user\",\"content\":\"" + safe + "\"}],"
                + "\"max_tokens\":" + Math.max(32, maxTokens) + ",\"temperature\":0.3}";
    }

    private static String escapeJson(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.toString();
    }
}
