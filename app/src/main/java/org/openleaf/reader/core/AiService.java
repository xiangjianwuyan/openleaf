package org.openleaf.reader.core;

import java.util.Collections;
import java.util.Map;

/**
 * L3 AI 双轨与离线降级统一契约（纯 JVM，调用方不感知本地模型或云端轨道）。
 * 对应《新定位技术架构演进方案》§4.2。
 */
public interface AiService {
    enum Capability { TRANSLATE, SUMMARIZE, OUTLINE }

    enum Mode { RULE, LOCAL, CLOUD }

    enum FailureKind {
        NONE,
        CAPABILITY_UNSUPPORTED,
        INVALID_INPUT,
        INPUT_TOO_LARGE,
        DECODE_ERROR,
        RUNTIME_ERROR,
        TIMEOUT,
        CANCELLED
    }

    final class Request {
        public final Capability capability;
        public final String bookId;
        public final String title;
        public final String anchor;
        public final String text;
        public final String sourceLang;
        public final String targetLang;
        public final Map<String, String> options;

        public Request(Capability capability, String bookId, String title, String anchor, String text,
                       String sourceLang, String targetLang, Map<String, String> options) {
            if (capability == null) throw new IllegalArgumentException("capability");
            this.capability = capability;
            this.bookId = bookId == null ? "" : bookId;
            this.title = title == null ? "" : title;
            this.anchor = anchor == null ? "" : anchor;
            this.text = text == null ? "" : text;
            this.sourceLang = sourceLang == null ? "" : sourceLang;
            this.targetLang = targetLang == null ? "" : targetLang;
            this.options = options == null ? Collections.emptyMap() : Collections.unmodifiableMap(options);
        }
    }

    final class Result {
        public final boolean ok;
        public final Mode mode;
        public final String text;
        public final String outlineJson;
        public final String degradedReason;
        public final FailureKind failure;

        private Result(boolean ok, Mode mode, String text, String outlineJson,
                       String degradedReason, FailureKind failure) {
            this.ok = ok;
            this.mode = mode == null ? Mode.RULE : mode;
            this.text = text == null ? "" : text;
            this.outlineJson = outlineJson == null ? "" : outlineJson;
            this.degradedReason = degradedReason == null ? "" : degradedReason;
            this.failure = failure == null ? FailureKind.NONE : failure;
        }

        public static Result success(Mode mode, String text, String outlineJson, String degradedReason) {
            return new Result(true, mode, text, outlineJson, degradedReason, FailureKind.NONE);
        }

        public static Result fail(Mode mode, FailureKind failure, String degradedReason) {
            FailureKind kind = (failure == null || failure == FailureKind.NONE)
                    ? FailureKind.RUNTIME_ERROR : failure;
            return new Result(false, mode, "", "", degradedReason, kind);
        }
    }

    Result run(Request req);
}
