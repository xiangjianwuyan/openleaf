package org.openleaf.reader.core;

/**
 * 下载策略：纯 JVM 的校验、配额、Range 与命名安全判定。
 * Android 层只负责执行 HTTP 与文件 I/O，策略在此可独立测试。
 */
public final class DownloadPolicy {
    private DownloadPolicy() { }

    public static final long UNKNOWN_LENGTH = -1L;

    /** 配额判定：任一维度超限都拒绝；usableSpace<0 表示未知，不据此拒绝。 */
    public static boolean quotaAllows(long usedBytes, long incoming, long budget, long usableSpace) {
        if (usedBytes < 0 || incoming < 0 || budget < 0) return false;
        if (incoming > budget - Math.max(0, usedBytes)) return false;
        return usableSpace < 0 || incoming <= usableSpace;
    }

    private static final java.util.regex.Pattern TAIL_RANGE = java.util.regex.Pattern.compile(
            "bytes ([0-9]+)-([0-9]+)/([0-9]+)", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** 单次续传直接提交整文件，因此只接受总长明确、起点吻合的完整尾段。 */
    public static RangeDecision rangeDecision(int statusCode, String contentRange,
                                              long localBytes, long contentLength) {
        if (statusCode == 200)
            return new RangeDecision(0, false, "服务端未确认 Range，从头下载");
        if (statusCode != 206 || contentRange == null) return noRange("无有效 206/Content-Range，从头下载");
        java.util.regex.Matcher match = TAIL_RANGE.matcher(contentRange.trim());
        if (!match.matches()) return noRange("Content-Range 格式错误或总长度未知");
        try {
            long start = Long.parseLong(match.group(1));
            long end = Long.parseLong(match.group(2));
            long total = Long.parseLong(match.group(3));
            if (start <= 0 || start != localBytes || end < start || total <= end || end != total - 1)
                return noRange("Content-Range 不是与本地匹配的完整尾段");
            if (contentLength != UNKNOWN_LENGTH && contentLength != total - start)
                return noRange("Content-Length 与尾段字节数不一致");
            return new RangeDecision(start, true, "确认续传自 " + start, total);
        } catch (NumberFormatException invalid) {
            return new RangeDecision(0, false, "Content-Range 数字非法，从头下载");
        }
    }

    /** 无需续传的判定结果（供跨包调用方使用）。 */
    public static RangeDecision noRange(String reason) { return new RangeDecision(0, false, reason); }

    public static final class RangeDecision {
        public final long from;
        public final boolean resume;
        public final String reason;
        public final long total;
        RangeDecision(long from, boolean resume, String reason) {
            this(from, resume, reason, UNKNOWN_LENGTH);
        }
        RangeDecision(long from, boolean resume, String reason, long total) {
            this.total = total;
            this.from = from;
            this.resume = resume;
            this.reason = reason;
        }
    }

    /**
     * 资源标识一致性：仅当本地记录的标识与当前响应标识一致时才允许续传。
     * 任一侧缺失即视为"不可验证"，拒绝续传（宁可重下，不可拼接不同版本的内容）。
     */
    public static boolean identityMatches(String recordedEtag, String responseEtag,
                                          String recordedLastModified, String responseLastModified) {
        if (recordedEtag != null && !recordedEtag.trim().isEmpty()
                && responseEtag != null && !responseEtag.trim().isEmpty())
            return recordedEtag.trim().equals(responseEtag.trim());
        if (recordedLastModified != null && !recordedLastModified.trim().isEmpty()
                && responseLastModified != null && !responseLastModified.trim().isEmpty())
            return recordedLastModified.trim().equals(responseLastModified.trim());
        return false; // 无可验证标识，拒绝续传
    }

    /** 断点元数据是否可用于续传：本地字节数为正且不超预算，且资源标识存在。 */
    public static boolean resumeEligible(long localBytes, long budget,
                                         String recordedEtag, String recordedLastModified) {
        if (localBytes <= 0 || budget <= 0 || localBytes > budget) return false;
        boolean hasIdentity = (recordedEtag != null && !recordedEtag.trim().isEmpty())
                || (recordedLastModified != null && !recordedLastModified.trim().isEmpty());
        return hasIdentity;
    }

    /** 文件名安全化：去控制字符/路径分隔符，限制长度，避免路径穿越。 */
    public static String safeFileName(String raw, int maxLength) {
        if (raw == null) return "download";
        String name = raw.replace('\\', '_').replace('/', '_');
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|')
                out.append('_');
            else out.append(c);
        }
        String result = out.toString().trim();
        if (result.isEmpty() || result.equals(".") || result.equals("..")) result = "download";
        int limit = maxLength <= 0 ? 80 : maxLength;
        return result.length() > limit ? result.substring(0, limit) : result;
    }

    /** 校验实际下载字节的指纹是否与预期一致。 */
    public static boolean hashMatches(String expectedHex, byte[] bytes) {
        if (expectedHex == null || !expectedHex.matches("(?i)[0-9a-f]{64}")) return false;
        return expectedHex.equalsIgnoreCase(ContentContracts.hashHex(bytes));
    }
}
