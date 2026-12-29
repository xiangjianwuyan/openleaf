package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文件名：MediaDuplicatePolicy.java
 * 所属模块：Android / reader.core / 本地统一媒体库
 * 文件职责：依据多个独立信号列出疑似重复媒体，不执行合并或静默丢弃。
 */
public final class MediaDuplicatePolicy {
    /** 每个候选保留所有命中的证据，供用户作出明确决定。 */
    public enum MatchReason { SAME_SIZE, SIMILAR_METADATA, EXACT_SHA256 }

    /** 新导入位置的已知快照和元数据；未知大小用负数，未知指纹用 null 或空值表示。 */
    public static final class Incoming {
        public final String kind;
        public final String displayName;
        public final long sizeBytes;
        public final String title;
        public final String creator;
        public final String collection;
        public final String sha256;
        public final String locationKey;

        public Incoming(String kind, String displayName, long sizeBytes, String title,
                String creator, String collection, String sha256, String locationKey) {
            this.kind = clean(kind).toLowerCase(Locale.ROOT);
            this.displayName = clean(displayName);
            this.sizeBytes = sizeBytes;
            this.title = clean(title);
            this.creator = clean(creator);
            this.collection = clean(collection);
            this.sha256 = clean(sha256);
            this.locationKey = clean(locationKey);
        }
    }

    /** 已建立的媒体条目快照；itemId 是用户最终可选择的逻辑条目标识。 */
    public static final class Existing {
        public final String itemId;
        public final String kind;
        public final String displayName;
        public final long sizeBytes;
        public final String title;
        public final String creator;
        public final String collection;
        public final String sha256;
        public final String locationKey;

        public Existing(String itemId, String kind, String displayName, long sizeBytes,
                String title, String creator, String collection, String sha256, String locationKey) {
            this.itemId = clean(itemId);
            this.kind = clean(kind).toLowerCase(Locale.ROOT);
            this.displayName = clean(displayName);
            this.sizeBytes = sizeBytes;
            this.title = clean(title);
            this.creator = clean(creator);
            this.collection = clean(collection);
            this.sha256 = clean(sha256);
            this.locationKey = clean(locationKey);
        }
    }

    /** 一个逻辑条目的候选证据；只提供选择信息，不代表自动合并建议。 */
    public static final class Candidate {
        public final String itemId;
        public final Set<MatchReason> reasons;

        private Candidate(String itemId, Set<MatchReason> reasons) {
            this.itemId = itemId;
            this.reasons = Collections.unmodifiableSet(EnumSet.copyOf(reasons));
        }
    }

    private MediaDuplicatePolicy() { }

    /**
     * 返回同类媒体中至少命中一个非文件名信号的候选，按条目 ID 稳定排序。
     * 同一 locationKey 表示该物理位置已登记，由调用方作为 ALREADY_INDEXED 处理。
     */
    public static List<Candidate> findCandidates(Incoming incoming, List<Existing> existingItems) {
        if (incoming == null || incoming.kind.isEmpty() || existingItems == null
                || existingItems.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, EnumSet<MatchReason>> matches = new LinkedHashMap<>();
        for (Existing existing : existingItems) {
            if (existing == null || existing.itemId.isEmpty()
                    || !incoming.kind.equals(existing.kind)
                    || sameNonEmpty(incoming.locationKey, existing.locationKey)) {
                continue;
            }

            EnumSet<MatchReason> reasons = EnumSet.noneOf(MatchReason.class);
            if (incoming.sizeBytes >= 0 && existing.sizeBytes >= 0
                    && incoming.sizeBytes == existing.sizeBytes) {
                reasons.add(MatchReason.SAME_SIZE);
            }
            if (hasSimilarMetadata(incoming, existing)) {
                reasons.add(MatchReason.SIMILAR_METADATA);
            }
            if (isSha256(incoming.sha256) && isSha256(existing.sha256)
                    && incoming.sha256.equalsIgnoreCase(existing.sha256)) {
                reasons.add(MatchReason.EXACT_SHA256);
            }
            if (!reasons.isEmpty()) {
                matches.computeIfAbsent(existing.itemId, ignored -> EnumSet.noneOf(MatchReason.class))
                        .addAll(reasons);
            }
        }

        List<Candidate> result = new ArrayList<>();
        for (Map.Entry<String, EnumSet<MatchReason>> entry : matches.entrySet()) {
            result.add(new Candidate(entry.getKey(), entry.getValue()));
        }
        result.sort(Comparator.comparing(candidate -> candidate.itemId));
        return Collections.unmodifiableList(result);
    }

    private static boolean hasSimilarMetadata(Incoming incoming, Existing existing) {
        return sameNormalizedNonEmpty(incoming.title, existing.title)
                || sameNormalizedNonEmpty(incoming.creator, existing.creator)
                || sameNormalizedNonEmpty(incoming.collection, existing.collection);
    }

    private static boolean sameNormalizedNonEmpty(String left, String right) {
        String a = MediaLibraryIdentity.normalizeSearchText(left);
        String b = MediaLibraryIdentity.normalizeSearchText(right);
        return !a.isEmpty() && a.equals(b);
    }

    private static boolean sameNonEmpty(String left, String right) {
        return left != null && !left.isEmpty() && left.equals(right);
    }

    private static boolean isSha256(String value) {
        if (value == null || value.length() != 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
