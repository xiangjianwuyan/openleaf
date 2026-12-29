package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 能力与统计降级汇总器（纯 JVM，无 Android 依赖）。
 *
 * <p>按 {@link DegradationKind} 去重收集单次请求中的降级事件，
 * 输出面向日志与 UI 的结构化状态，避免 silent catch 吞异常后误导用户。</p>
 */
public final class DegradationReporter {
    public static final class Event {
        public final DegradationKind kind;
        public final String message;
        public final String detail;

        public Event(DegradationKind kind, String message, String detail) {
            this.kind = kind;
            this.message = message == null ? "" : message;
            this.detail = detail == null ? "" : detail;
        }
    }

    private final Map<DegradationKind, Event> recorded = new LinkedHashMap<>();

    public void record(DegradationKind kind, Throwable cause) {
        if (kind == null) return;
        String detail = cause == null ? "" : (cause.getClass().getSimpleName()
                + (cause.getMessage() != null ? ": " + cause.getMessage() : ""));
        recorded.putIfAbsent(kind, new Event(kind, kind.defaultMessage(), detail));
    }

    public void record(DegradationKind kind, String message, String detail) {
        if (kind == null) return;
        String effectiveMessage = (message == null || message.isEmpty()) ? kind.defaultMessage() : message;
        recorded.putIfAbsent(kind, new Event(kind, effectiveMessage, detail));
    }

    public void recordIfDegraded(DegradationPolicy policy, String detail) {
        if (policy == null || !policy.isDegraded()) return;
        record(policy.kind(), policy.userMessage(), detail);
    }

    public boolean hasDegradations() {
        return !recorded.isEmpty();
    }

    public int count() {
        return recorded.size();
    }

    public List<String> codes() {
        if (recorded.isEmpty()) return Collections.emptyList();
        List<String> out = new ArrayList<>(recorded.size());
        for (DegradationKind kind : recorded.keySet()) {
            out.add(kind.code());
        }
        return Collections.unmodifiableList(out);
    }

    public List<Event> events() {
        if (recorded.isEmpty()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(recorded.values()));
    }

    public String summaryMessage() {
        int n = recorded.size();
        if (n == 0) return "";
        if (n == 1) {
            Event only = recorded.values().iterator().next();
            return only.message.isEmpty() ? only.kind.defaultMessage() : only.message;
        }
        return "有 " + n + " 项本机统计读取降级，当前数值可能不完整，不影响本地书籍与阅读进度。";
    }
}
