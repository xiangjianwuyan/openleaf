package org.openleaf.reader;

/** B 层②：真实访问边界的机器可读单一真源。纯 JVM，无 Android import、无新依赖。 */
public final class ExtensionPackBoundary {
    private ExtensionPackBoundary() { }

    /** 与① §4.3 八类失败逐字对齐，不新增第 9 类。 */
    public enum FailureKind {
        CANCELLED, INPUT_TOO_LARGE, DECODE_ERROR, BINARY_CONTENT,
        INVALID_PARAMS, CAPABILITY_UNSUPPORTED, RUNTIME_ERROR, PROVIDER_UNRESPONSIVE
    }

    // L1 固定边界数值（断言与既有类逐项相等，见设计 §7.1）
    public static final int MANIFEST_MAX_BYTES = 16 * 1024;   // ExtensionPackManifest.MAX_BYTES
    public static final int TEXT_MAX_BYTES     = 1024 * 1024; // ExtensionPackTextReport.MAX_TEXT_BYTES
    public static final int MAX_EXTENSION_PACKS        = 20;          // ExtensionPackStore.MAX_EXTENSION_PACKS
    public static final int MAX_PREFIXES       = 8;           // ExtensionPackManifest 上限（:67 字面量）
    public static final int MAX_EXAMPLES       = 20;          // ExtensionPackTextReport.MAX_EXAMPLES
    public static final int THRESHOLD_MIN      = 100;
    public static final int THRESHOLD_MAX      = 2000;
    public static final int THRESHOLD_DEFAULT  = 500;         // ParagraphInspection.LONG_PARAGRAPH_POINTS
    public static final long SOFT_TIMEOUT_MS   = 5_000L;      // ① Q3

    /** 仅列出可由安装器解析、并能在本地运行的能力。 */
    public static final int INSTALL_SCHEMA = 1;
    public static final String INSTALL_CAPABILITY = "txt-report";

    public static boolean supported(String capability) {
        return INSTALL_CAPABILITY.equals(capability);
    }

    /** 参数校验：null→默认；越界/非整数由调用方在解析层拦下，这里再断言一次。 */
    public static int resolveThreshold(Integer raw) {
        if (raw == null) return THRESHOLD_DEFAULT;
        if (raw < THRESHOLD_MIN || raw > THRESHOLD_MAX) throw failure(FailureKind.INVALID_PARAMS, "长段落阈值须在 100–2000");
        return raw;
    }

    /** 失败值对象：成功/失败互斥可判别（① §4.4）。
     *  设计 §3.1 写的是 record，但 Java record 无法继承 Throwable、不能被 throw；
     *  而强制点需要 throw failure(...)，故改为 final class 并保留 kind()/message() 访问器，调用方零差异。 */
    public static final class BoundaryFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final FailureKind kind;

        public BoundaryFailure(FailureKind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public FailureKind kind() { return kind; }
        public String message() { return getMessage(); }
    }

    public static BoundaryFailure failure(FailureKind kind, String message) {
        return new BoundaryFailure(kind, message);
    }

    public static BoundaryFailure inputTooLarge(long limitBytes) {
        return failure(FailureKind.INPUT_TOO_LARGE, "所选文档超过 " + limitBytes + " 字节上限");
    }

    public static BoundaryFailure decodeError() {
        return failure(FailureKind.DECODE_ERROR, "文档不是有效的 UTF-8 文本");
    }

    public static BoundaryFailure binaryContent() {
        return failure(FailureKind.BINARY_CONTENT, "文档包含二进制控制字符");
    }

    public static BoundaryFailure invalidParams() {
        return failure(FailureKind.INVALID_PARAMS, "参数不合法");
    }

    public static BoundaryFailure capabilityUnsupported(String cap) {
        return failure(FailureKind.CAPABILITY_UNSUPPORTED, "不支持此扩展包能力：" + cap);
    }

    public static BoundaryFailure cancelled() {
        return failure(FailureKind.CANCELLED, "已取消");
    }

    public static BoundaryFailure providerUnresponsive() {
        return failure(FailureKind.PROVIDER_UNRESPONSIVE, "提供方未响应取消，已丢弃结果");
    }

    public static BoundaryFailure runtimeError() {
        return failure(FailureKind.RUNTIME_ERROR, "运行失败");
    }

    /** 保守映射：BoundaryFailure→自身 kind；InterruptedException→CANCELLED；其余→RUNTIME_ERROR。
     *  注意：不靠中文 message 反推 DECODE_ERROR/BINARY_CONTENT，那些必须由强制点显式产出。 */
    public static BoundaryFailure classify(Throwable t) {
        if (t instanceof BoundaryFailure f) return f;
        if (t instanceof InterruptedException) return cancelled();
        return runtimeError();
    }

    // L4 文案单一真源（ExtensionPackScreen 以别名引用，调用方零改动）
    public static final String ACCESS_SCOPE =
            "只读你主动选择的 UTF-8 TXT / MD（最多 1 MiB）。不保留文件授权、不写入、不上传。";
    public static final String DEFAULT_DISABLED = "安装默认禁用，需手动启用后才能运行。";
    public static final String CAPACITY_BOUNDARY =
            "清单 ≤" + MANIFEST_MAX_BYTES / 1024 + " KiB · 最多 " + MAX_EXTENSION_PACKS + " 个扩展包"
            + " · schema " + INSTALL_SCHEMA + "（" + INSTALL_CAPABILITY + "）"
            + " · 标题前缀 1–" + MAX_PREFIXES + " 个、标题候选示例 ≤" + MAX_EXAMPLES + " 条"
            + " · 文本 ≤" + TEXT_MAX_BYTES / (1024 * 1024) + " MiB（UTF-8 TXT / MD）";

    /** 能力专属说明：按能力查表，仍单一真源；不得包含任何权限勾选语义。 */
    public static String capabilityNote(String capability) {
        if (!supported(capability)) return "不支持此扩展包能力。";
        return "仅按字面前缀匹配，不会改动正文或阅读器目录。结果仅显示在此面板。"; // txt-report，沿用 0.65.0 :354 原文
    }
}
