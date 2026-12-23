package org.openleaf.reader.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Locale;

/**
 * 文件名：MediaLibraryIdentity.java
 * 所属模块：Android / reader.core / 本地统一媒体库
 * 文件职责：为媒体消费器和物理文件位置生成不暴露原始 ID/URI 的稳定标识，并统一搜索键。
 */
public final class MediaLibraryIdentity {
    private static final String ITEM_PREFIX = "://v1_";
    private static final String LOCATION_PREFIX = "location://v1_";

    private MediaLibraryIdentity() { }

    /**
     * 为既有内容消费器生成带类型命名空间的稳定媒体条目 ID。
     *
     * @param kind 允许的内容类型：book、comic、audio 或 video
     * @param consumerId 对应消费器中的稳定 ID；不能是空白值
     * @return 只含类型命名空间和 SHA-256 摘要的稳定 ID
     * @throws IllegalArgumentException 类型未知或消费器 ID 为空时抛出
     */
    public static String itemId(String kind, String consumerId) {
        String normalizedKind = normalizeKind(kind);
        String normalizedConsumerId = consumerId == null ? "" : consumerId.trim();
        if (normalizedConsumerId.isEmpty()) {
            throw new IllegalArgumentException("consumerId must not be empty");
        }
        return normalizedKind + ITEM_PREFIX + sha256(normalizedConsumerId);
    }

    /**
     * 为物理文件 URI 生成本机稳定键；CUE 虚拟片段先映射回其底层音频 URI。
     *
     * @param canonicalUri 已规范化的文件 URI，可包含 CUE 虚拟片段
     * @return 不含 URI 原文的位置键；空 URI 返回空字符串供调用方识别无效输入
     */
    public static String locationKey(String canonicalUri) {
        String raw = canonicalUri == null ? "" : canonicalUri.trim();
        if (raw.isEmpty()) return "";
        String physicalUri = CueSheetParser.stripClipFragment(raw).trim();
        if (physicalUri.isEmpty()) return "";
        return LOCATION_PREFIX + sha256(physicalUri);
    }

    /**
     * 生成用于元数据比较和检索的规范化文本。
     *
     * @param value 原始显示文本，可为空
     * @return NFKC 规范化、去除首尾空白并按 Locale.ROOT 小写的搜索键
     */
    public static String normalizeSearchText(String value) {
        if (value == null || value.trim().isEmpty()) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeKind(String kind) {
        String value = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (!"book".equals(value) && !"comic".equals(value)
                && !"audio".equals(value) && !"video".equals(value)) {
            throw new IllegalArgumentException("Unsupported media kind");
        }
        return value;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
                result.append(Character.forDigit(item & 0x0f, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            // Android 和 Java 均保证提供 SHA-256；若运行环境违约则不能生成伪稳定键。
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
