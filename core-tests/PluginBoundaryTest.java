package org.openleaf.reader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JVM 真值表断言：B2-T01 PluginBoundary。
 * 证明「真实访问边界」是代码事实（可单测），而非文档承诺。
 */
public final class PluginBoundaryTest {
    private static int passed;

    public static void main(String[] args) {
        whitelist();
        constants();
        threshold();
        failureKinds();
        classifyMapping();
        texts();
        samplesHaveNoPermissionFields();
        System.out.println("PASS: " + passed + " PluginBoundary truth-table checks");
    }

    /** 1. 白名单恰好 2 个；第三能力、空串、null、权限字段名均不命中。 */
    private static void whitelist() {
        check(PluginBoundary.supported("txt-report"), "whitelist: txt-report");
        check(PluginBoundary.supported("paragraph-inspect"), "whitelist: paragraph-inspect");
        check(!PluginBoundary.supported("word-frequency"), "whitelist rejects third capability");
        check(!PluginBoundary.supported(""), "whitelist rejects empty string");
        check(!PluginBoundary.supported(null), "whitelist rejects null");
        check(!PluginBoundary.supported("permissions"), "whitelist rejects permissions field name");
        check(!PluginBoundary.supported("TXT-REPORT"), "whitelist is case-sensitive, no placeholders");
        check(!PluginBoundary.supported(" txt-report"), "whitelist rejects padded capability");
    }

    /** 2. 数值常量与既有类逐项相等，防止两套真源漂移。 */
    private static void constants() {
        // PluginManifest/PluginStore 不在 runner 的 helpers 编译集（runner 只允许新增 PluginBoundary 一项），
        // 故直接读取其源码字面量做漂移断言；PluginTextReport/ParagraphInspection 在编译集内，直接取常量。
        check(PluginBoundary.MANIFEST_MAX_BYTES
                == sourceInt("app/src/main/java/org/openleaf/reader/PluginManifest.java", "MAX_BYTES"),
                "MANIFEST_MAX_BYTES == PluginManifest.MAX_BYTES (source truth)");
        check(PluginBoundary.TEXT_MAX_BYTES == PluginTextReport.MAX_TEXT_BYTES, "TEXT_MAX_BYTES == PluginTextReport.MAX_TEXT_BYTES");
        check(PluginBoundary.MAX_PLUGINS
                == sourceInt("app/src/main/java/org/openleaf/reader/PluginStore.java", "MAX_PLUGINS"),
                "MAX_PLUGINS == PluginStore.MAX_PLUGINS (source truth)");
        check(PluginBoundary.MAX_EXAMPLES == PluginTextReport.MAX_EXAMPLES, "MAX_EXAMPLES == PluginTextReport.MAX_EXAMPLES");
        check(PluginBoundary.THRESHOLD_DEFAULT == ParagraphInspection.LONG_PARAGRAPH_POINTS,
                "THRESHOLD_DEFAULT == ParagraphInspection.LONG_PARAGRAPH_POINTS");
        // PluginManifest 未抽取 MAX_PREFIXES 常量，8 是 PluginManifest.java:67 的硬上限字面量。
        check(PluginBoundary.MAX_PREFIXES == 8, "MAX_PREFIXES == PluginManifest.java:67 literal 8");
        check(sourceContains("app/src/main/java/org/openleaf/reader/PluginManifest.java", "prefixes.size() == 8"),
                "MAX_PREFIXES still backed by PluginManifest.java:67 literal");
        check(PluginBoundary.MANIFEST_MAX_BYTES == 16 * 1024, "MANIFEST_MAX_BYTES literal 16 KiB");
        check(PluginBoundary.TEXT_MAX_BYTES == 1024 * 1024, "TEXT_MAX_BYTES literal 1 MiB");
        check(PluginBoundary.MAX_PLUGINS == 20, "MAX_PLUGINS literal 20");
        check(PluginBoundary.MAX_EXAMPLES == 20, "MAX_EXAMPLES literal 20");
        check(PluginBoundary.THRESHOLD_MIN == 100, "THRESHOLD_MIN literal 100");
        check(PluginBoundary.THRESHOLD_MAX == 2000, "THRESHOLD_MAX literal 2000");
        check(PluginBoundary.THRESHOLD_DEFAULT == 500, "THRESHOLD_DEFAULT literal 500");
        check(PluginBoundary.SOFT_TIMEOUT_MS == 5_000L, "SOFT_TIMEOUT_MS literal 5000");
    }

    /** 3. resolveThreshold：null→500、边界值生效、越界抛 INVALID_PARAMS。 */
    private static void threshold() {
        check(PluginBoundary.resolveThreshold(null) == 500, "null threshold defaults to 500");
        check(PluginBoundary.resolveThreshold(100) == 100, "threshold 100 accepted");
        check(PluginBoundary.resolveThreshold(2000) == 2000, "threshold 2000 accepted");
        check(PluginBoundary.resolveThreshold(500) == 500, "threshold 500 accepted");
        rejectsThreshold(99, "threshold 99 rejected");
        rejectsThreshold(2001, "threshold 2001 rejected");
        rejectsThreshold(-1, "negative threshold rejected");
        rejectsThreshold(Integer.MIN_VALUE, "Integer.MIN_VALUE rejected");
        rejectsThreshold(Integer.MAX_VALUE, "Integer.MAX_VALUE rejected");
        // 非整数（如 JSON 500.5）由解析层在装箱为 Integer 之前拦下；resolveThreshold 入参为 Integer，
        // 因此此处只能断言越界整数路径，解析层门禁属 schema2 实现（①）范围。
    }

    /** 4. 8 类 FailureKind 齐备，所有工厂产出确定分类。 */
    private static void failureKinds() {
        PluginBoundary.FailureKind[] kinds = PluginBoundary.FailureKind.values();
        check(kinds.length == 8, "exactly 8 FailureKind values");
        check(kinds[0] == PluginBoundary.FailureKind.CANCELLED, "kind[0] CANCELLED");
        check(kinds[1] == PluginBoundary.FailureKind.INPUT_TOO_LARGE, "kind[1] INPUT_TOO_LARGE");
        check(kinds[2] == PluginBoundary.FailureKind.DECODE_ERROR, "kind[2] DECODE_ERROR");
        check(kinds[3] == PluginBoundary.FailureKind.BINARY_CONTENT, "kind[3] BINARY_CONTENT");
        check(kinds[4] == PluginBoundary.FailureKind.INVALID_PARAMS, "kind[4] INVALID_PARAMS");
        check(kinds[5] == PluginBoundary.FailureKind.CAPABILITY_UNSUPPORTED, "kind[5] CAPABILITY_UNSUPPORTED");
        check(kinds[6] == PluginBoundary.FailureKind.RUNTIME_ERROR, "kind[6] RUNTIME_ERROR");
        check(kinds[7] == PluginBoundary.FailureKind.PROVIDER_UNRESPONSIVE, "kind[7] PROVIDER_UNRESPONSIVE");

        PluginBoundary.BoundaryFailure explicit = PluginBoundary.failure(PluginBoundary.FailureKind.INVALID_PARAMS, "自定义");
        check(explicit.kind() == PluginBoundary.FailureKind.INVALID_PARAMS, "failure() keeps kind");
        check("自定义".equals(explicit.message()), "failure() keeps message (record accessor)");
        check(PluginBoundary.inputTooLarge(1024 * 1024).kind() == PluginBoundary.FailureKind.INPUT_TOO_LARGE, "inputTooLarge factory");
        check(PluginBoundary.decodeError().kind() == PluginBoundary.FailureKind.DECODE_ERROR, "decodeError factory");
        check(PluginBoundary.binaryContent().kind() == PluginBoundary.FailureKind.BINARY_CONTENT, "binaryContent factory");
        check(PluginBoundary.invalidParams().kind() == PluginBoundary.FailureKind.INVALID_PARAMS, "invalidParams factory");
        check(PluginBoundary.capabilityUnsupported("x").kind() == PluginBoundary.FailureKind.CAPABILITY_UNSUPPORTED, "capabilityUnsupported factory");
        check(PluginBoundary.cancelled().kind() == PluginBoundary.FailureKind.CANCELLED, "cancelled factory");
        check(PluginBoundary.providerUnresponsive().kind() == PluginBoundary.FailureKind.PROVIDER_UNRESPONSIVE, "providerUnresponsive factory");
        check(PluginBoundary.runtimeError().kind() == PluginBoundary.FailureKind.RUNTIME_ERROR, "runtimeError factory");
    }

    /** 5. classify 保守映射：不靠中文 message 反推 DECODE_ERROR/BINARY_CONTENT。 */
    private static void classifyMapping() {
        for (PluginBoundary.FailureKind kind : PluginBoundary.FailureKind.values()) {
            PluginBoundary.BoundaryFailure original = PluginBoundary.failure(kind, "任意中文说明");
            check(PluginBoundary.classify(original) == original, "classify(BoundaryFailure) returns same instance: " + kind);
        }
        check(PluginBoundary.classify(new InterruptedException()).kind() == PluginBoundary.FailureKind.CANCELLED,
                "InterruptedException → CANCELLED");
        check(PluginBoundary.classify(new RuntimeException("坏 UTF-8 解码错误")).kind() == PluginBoundary.FailureKind.RUNTIME_ERROR,
                "message containing 解码错误 does NOT become DECODE_ERROR");
        check(PluginBoundary.classify(new RuntimeException("二进制控制字符 BINARY_CONTENT")).kind() == PluginBoundary.FailureKind.RUNTIME_ERROR,
                "message containing 二进制 does NOT become BINARY_CONTENT");
        check(PluginBoundary.classify(new IllegalStateException()).kind() == PluginBoundary.FailureKind.RUNTIME_ERROR,
                "unknown RuntimeException → RUNTIME_ERROR");
        check(PluginBoundary.classify(new IOException("io")).kind() == PluginBoundary.FailureKind.RUNTIME_ERROR,
                "checked Throwable → RUNTIME_ERROR");
        check(PluginBoundary.classify(null).kind() == PluginBoundary.FailureKind.RUNTIME_ERROR,
                "null Throwable → RUNTIME_ERROR");
    }

    /** 6. L4 文案逐字一致（T02/T03 以别名引用，改字即破坏一致性）。 */
    private static void texts() {
        check(PluginBoundary.ACCESS_SCOPE.equals(
                "只读你主动选择的 UTF-8 TXT / MD（最多 1 MiB）。不保留文件授权、不写入、不上传。"),
                "ACCESS_SCOPE byte-for-byte from 0.65.0");
        check(PluginBoundary.DEFAULT_DISABLED.equals("安装默认禁用，需手动启用后才能运行。"),
                "DEFAULT_DISABLED byte-for-byte");
        String expectedCapacity =
                "清单 ≤16 KiB · 最多 20 个 · schema 1 / schema 2（txt-report / paragraph-inspect）"
                + " · txt-report：标题前缀 1–8、标题候选 ≤20"
                + " · paragraph-inspect：长段落阈值 100–2000（默认 500）、每类示例 ≤12"
                + " · 文本 ≤1 MiB（UTF-8 TXT / MD）";
        check(PluginBoundary.CAPACITY_BOUNDARY.equals(expectedCapacity), "CAPACITY_BOUNDARY byte-for-byte from design §3.1");
        check(PluginBoundary.CAPACITY_BOUNDARY.contains("schema 2"), "CAPACITY_BOUNDARY mentions schema 2");
        check(PluginBoundary.CAPACITY_BOUNDARY.contains("paragraph-inspect"), "CAPACITY_BOUNDARY mentions paragraph-inspect");
        check(PluginBoundary.CAPACITY_BOUNDARY.contains("≤16 KiB"), "CAPACITY_BOUNDARY mentions ≤16 KiB");
        check(PluginBoundary.CAPACITY_BOUNDARY.contains("≤1 MiB"), "CAPACITY_BOUNDARY mentions ≤1 MiB");
        check(PluginBoundary.capabilityNote("txt-report").equals(
                "仅按字面前缀匹配，不会改动正文或阅读器目录。结果仅显示在此面板。"),
                "capabilityNote(txt-report) byte-for-byte from PluginActivity.java:354");
        check(PluginBoundary.capabilityNote("paragraph-inspect").equals(
                "仅按段落结构做只读体检，示例只显示在此面板；不会改动正文、目录或阅读位置。"),
                "capabilityNote(paragraph-inspect) byte-for-byte");
        check(PluginBoundary.capabilityNote("paragraph-inspect").contains("只读体检"), "paragraph note: 只读体检");
        check(PluginBoundary.capabilityNote("paragraph-inspect").contains("不会改动正文"), "paragraph note: 不改动正文");
        check(PluginBoundary.capabilityNote("paragraph-inspect").contains("显示在此面板"), "paragraph note: 结果仅显示此面板");
        check(!PluginBoundary.capabilityNote("txt-report").contains("权限"), "txt note has no permission semantics");
        check(!PluginBoundary.capabilityNote("paragraph-inspect").contains("授权"), "paragraph note has no grant semantics");
    }

    /** 7. 两能力样例清单与文案均不含权限/脚本字段。 */
    private static void samplesHaveNoPermissionFields() {
        // 与 PluginManifest.BUILTIN 逐字同构（schema1 + txt-report），不依赖未编译进 runner 的类。
        String sampleTxtReport = "{\"schema\":1,\"id\":\"openleaf.text-audit\",\"name\":\"文本体检\","
                + "\"description\":\"统计所选文档的行数、空行与字符数，按常见章标题开头列出示例。\","
                + "\"capability\":\"txt-report\",\"prefixes\":[\"# \",\"## \",\"第\",\"Chapter \"]}";
        String sampleParagraphInspect = "{\"schema\":2,\"id\":\"local.paragraph-audit\","
                + "\"name\":\"段落体检\",\"description\":\"只读统计段落结构。\","
                + "\"capability\":\"paragraph-inspect\",\"params\":{\"longParagraphPoints\":500}}";
        for (String sample : new String[]{sampleTxtReport, sampleParagraphInspect}) {
            // 必须匹配带引号的 JSON 字段名；裸 contains("script") 会误命中 "description"。
            check(!sample.contains("\"permissions\""), "sample manifest has no permissions field");
            check(!sample.contains("\"script\""), "sample manifest has no script field");
            check(!sample.contains("\"url\""), "sample manifest has no url field");
            check(!sample.contains("\"command\""), "sample manifest has no command field");
        }
        check(PluginBoundary.supported("paragraph-inspect") && PluginBoundary.supported("txt-report"),
                "both sample capabilities are whitelisted");
    }

    /** 读取源码中 static final int 字面量（支持 a * b），用于 runner 未纳入编译的类。 */
    private static int sourceInt(String path, String field) {
        int value = 1;
        Matcher m = Pattern.compile("static\\s+final\\s+int\\s+" + field + "\\s*=\\s*([0-9]+(?:\\s*\\*\\s*[0-9]+)*)\\s*;")
                .matcher(sourceText(path));
        if (!m.find()) throw new AssertionError("source literal not found: " + field + " in " + path);
        for (String part : m.group(1).split("\\*")) value *= Integer.parseInt(part.trim());
        return value;
    }

    private static boolean sourceContains(String path, String needle) {
        return sourceText(path).contains(needle);
    }

    private static String sourceText(String path) {
        try {
            return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("cannot read " + path, e);
        }
    }

    private static void rejectsThreshold(int raw, String name) {
        try {
            PluginBoundary.resolveThreshold(raw);
        } catch (PluginBoundary.BoundaryFailure expected) {
            check(expected.kind() == PluginBoundary.FailureKind.INVALID_PARAMS, name + " → INVALID_PARAMS");
            check(expected.message().contains("100–2000"), name + " message carries allowed range");
            return;
        }
        throw new AssertionError(name);
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
        passed++;
    }
}
