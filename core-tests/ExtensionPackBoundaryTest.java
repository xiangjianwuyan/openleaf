package org.openleaf.reader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JVM 真值表断言：B2-T01 ExtensionPackBoundary。
 * 证明「真实访问边界」是代码事实（可单测），而非文档承诺。
 */
public final class ExtensionPackBoundaryTest {
    private static int passed;

    public static void main(String[] args) {
        whitelist();
        constants();
        threshold();
        failureKinds();
        classifyMapping();
        texts();
        samplesHaveNoPermissionFields();
        System.out.println("PASS: " + passed + " ExtensionPackBoundary truth-table checks");
    }

    /** 1. 白名单恰好 2 个；第三能力、空串、null、权限字段名均不命中。 */
    private static void whitelist() {
        check(ExtensionPackBoundary.supported("txt-report"), "whitelist: txt-report");
        check(ExtensionPackBoundary.supported("paragraph-inspect"), "whitelist: paragraph-inspect");
        check(!ExtensionPackBoundary.supported("word-frequency"), "whitelist rejects third capability");
        check(!ExtensionPackBoundary.supported(""), "whitelist rejects empty string");
        check(!ExtensionPackBoundary.supported(null), "whitelist rejects null");
        check(!ExtensionPackBoundary.supported("permissions"), "whitelist rejects permissions field name");
        check(!ExtensionPackBoundary.supported("TXT-REPORT"), "whitelist is case-sensitive, no placeholders");
        check(!ExtensionPackBoundary.supported(" txt-report"), "whitelist rejects padded capability");
        for (String capability : new String[]{"book-source", "comic-source", "audio-source",
                "video-source", "download", "local-model", "translate", "summarize", "mind-map"}) {
            check(!ExtensionPackBoundary.supported(capability), "L0 rejects optional capability: " + capability);
        }
    }

    /** 2. 数值常量与既有类逐项相等，防止两套真源漂移。 */
    private static void constants() {
        // ExtensionPackManifest/ExtensionPackStore 不在 runner 的 helpers 编译集（runner 只允许新增 ExtensionPackBoundary 一项），
        // 故直接读取其源码字面量做漂移断言；ExtensionPackTextReport/ParagraphInspection 在编译集内，直接取常量。
        check(ExtensionPackBoundary.MANIFEST_MAX_BYTES
                == sourceInt("app/src/main/java/org/openleaf/reader/ExtensionPackManifest.java", "MAX_BYTES"),
                "MANIFEST_MAX_BYTES == ExtensionPackManifest.MAX_BYTES (source truth)");
        check(ExtensionPackBoundary.TEXT_MAX_BYTES == ExtensionPackTextReport.MAX_TEXT_BYTES, "TEXT_MAX_BYTES == ExtensionPackTextReport.MAX_TEXT_BYTES");
        check(ExtensionPackBoundary.MAX_EXTENSION_PACKS
                == sourceInt("app/src/main/java/org/openleaf/reader/ExtensionPackStore.java", "MAX_EXTENSION_PACKS"),
                "MAX_EXTENSION_PACKS == ExtensionPackStore.MAX_EXTENSION_PACKS (source truth)");
        check(ExtensionPackBoundary.MAX_EXAMPLES == ExtensionPackTextReport.MAX_EXAMPLES, "MAX_EXAMPLES == ExtensionPackTextReport.MAX_EXAMPLES");
        check(ExtensionPackBoundary.THRESHOLD_DEFAULT == ParagraphInspection.LONG_PARAGRAPH_POINTS,
                "THRESHOLD_DEFAULT == ParagraphInspection.LONG_PARAGRAPH_POINTS");
        // ExtensionPackManifest 未抽取 MAX_PREFIXES 常量，8 是 ExtensionPackManifest.java:67 的硬上限字面量。
        check(ExtensionPackBoundary.MAX_PREFIXES == 8, "MAX_PREFIXES == ExtensionPackManifest.java:67 literal 8");
        check(sourceContains("app/src/main/java/org/openleaf/reader/ExtensionPackManifest.java", "prefixes.size() == 8"),
                "MAX_PREFIXES still backed by ExtensionPackManifest.java:67 literal");
        check(ExtensionPackBoundary.MANIFEST_MAX_BYTES == 16 * 1024, "MANIFEST_MAX_BYTES literal 16 KiB");
        check(ExtensionPackBoundary.TEXT_MAX_BYTES == 1024 * 1024, "TEXT_MAX_BYTES literal 1 MiB");
        check(ExtensionPackBoundary.MAX_EXTENSION_PACKS == 20, "MAX_EXTENSION_PACKS literal 20");
        check(ExtensionPackBoundary.MAX_EXAMPLES == 20, "MAX_EXAMPLES literal 20");
        check(ExtensionPackBoundary.THRESHOLD_MIN == 100, "THRESHOLD_MIN literal 100");
        check(ExtensionPackBoundary.THRESHOLD_MAX == 2000, "THRESHOLD_MAX literal 2000");
        check(ExtensionPackBoundary.THRESHOLD_DEFAULT == 500, "THRESHOLD_DEFAULT literal 500");
        check(ExtensionPackBoundary.SOFT_TIMEOUT_MS == 5_000L, "SOFT_TIMEOUT_MS literal 5000");
    }

    /** 3. resolveThreshold：null→500、边界值生效、越界抛 INVALID_PARAMS。 */
    private static void threshold() {
        check(ExtensionPackBoundary.resolveThreshold(null) == 500, "null threshold defaults to 500");
        check(ExtensionPackBoundary.resolveThreshold(100) == 100, "threshold 100 accepted");
        check(ExtensionPackBoundary.resolveThreshold(2000) == 2000, "threshold 2000 accepted");
        check(ExtensionPackBoundary.resolveThreshold(500) == 500, "threshold 500 accepted");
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
        ExtensionPackBoundary.FailureKind[] kinds = ExtensionPackBoundary.FailureKind.values();
        check(kinds.length == 8, "exactly 8 FailureKind values");
        check(kinds[0] == ExtensionPackBoundary.FailureKind.CANCELLED, "kind[0] CANCELLED");
        check(kinds[1] == ExtensionPackBoundary.FailureKind.INPUT_TOO_LARGE, "kind[1] INPUT_TOO_LARGE");
        check(kinds[2] == ExtensionPackBoundary.FailureKind.DECODE_ERROR, "kind[2] DECODE_ERROR");
        check(kinds[3] == ExtensionPackBoundary.FailureKind.BINARY_CONTENT, "kind[3] BINARY_CONTENT");
        check(kinds[4] == ExtensionPackBoundary.FailureKind.INVALID_PARAMS, "kind[4] INVALID_PARAMS");
        check(kinds[5] == ExtensionPackBoundary.FailureKind.CAPABILITY_UNSUPPORTED, "kind[5] CAPABILITY_UNSUPPORTED");
        check(kinds[6] == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR, "kind[6] RUNTIME_ERROR");
        check(kinds[7] == ExtensionPackBoundary.FailureKind.PROVIDER_UNRESPONSIVE, "kind[7] PROVIDER_UNRESPONSIVE");

        ExtensionPackBoundary.BoundaryFailure explicit = ExtensionPackBoundary.failure(ExtensionPackBoundary.FailureKind.INVALID_PARAMS, "自定义");
        check(explicit.kind() == ExtensionPackBoundary.FailureKind.INVALID_PARAMS, "failure() keeps kind");
        check("自定义".equals(explicit.message()), "failure() keeps message (record accessor)");
        check(ExtensionPackBoundary.inputTooLarge(1024 * 1024).kind() == ExtensionPackBoundary.FailureKind.INPUT_TOO_LARGE, "inputTooLarge factory");
        check(ExtensionPackBoundary.decodeError().kind() == ExtensionPackBoundary.FailureKind.DECODE_ERROR, "decodeError factory");
        check(ExtensionPackBoundary.binaryContent().kind() == ExtensionPackBoundary.FailureKind.BINARY_CONTENT, "binaryContent factory");
        check(ExtensionPackBoundary.invalidParams().kind() == ExtensionPackBoundary.FailureKind.INVALID_PARAMS, "invalidParams factory");
        check(ExtensionPackBoundary.capabilityUnsupported("x").kind() == ExtensionPackBoundary.FailureKind.CAPABILITY_UNSUPPORTED, "capabilityUnsupported factory");
        check(ExtensionPackBoundary.cancelled().kind() == ExtensionPackBoundary.FailureKind.CANCELLED, "cancelled factory");
        check(ExtensionPackBoundary.providerUnresponsive().kind() == ExtensionPackBoundary.FailureKind.PROVIDER_UNRESPONSIVE, "providerUnresponsive factory");
        check(ExtensionPackBoundary.runtimeError().kind() == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR, "runtimeError factory");
    }

    /** 5. classify 保守映射：不靠中文 message 反推 DECODE_ERROR/BINARY_CONTENT。 */
    private static void classifyMapping() {
        for (ExtensionPackBoundary.FailureKind kind : ExtensionPackBoundary.FailureKind.values()) {
            ExtensionPackBoundary.BoundaryFailure original = ExtensionPackBoundary.failure(kind, "任意中文说明");
            check(ExtensionPackBoundary.classify(original) == original, "classify(BoundaryFailure) returns same instance: " + kind);
        }
        check(ExtensionPackBoundary.classify(new InterruptedException()).kind() == ExtensionPackBoundary.FailureKind.CANCELLED,
                "InterruptedException → CANCELLED");
        check(ExtensionPackBoundary.classify(new RuntimeException("坏 UTF-8 解码错误")).kind() == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR,
                "message containing 解码错误 does NOT become DECODE_ERROR");
        check(ExtensionPackBoundary.classify(new RuntimeException("二进制控制字符 BINARY_CONTENT")).kind() == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR,
                "message containing 二进制 does NOT become BINARY_CONTENT");
        check(ExtensionPackBoundary.classify(new IllegalStateException()).kind() == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR,
                "unknown RuntimeException → RUNTIME_ERROR");
        check(ExtensionPackBoundary.classify(new IOException("io")).kind() == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR,
                "checked Throwable → RUNTIME_ERROR");
        check(ExtensionPackBoundary.classify(null).kind() == ExtensionPackBoundary.FailureKind.RUNTIME_ERROR,
                "null Throwable → RUNTIME_ERROR");
    }

    /** 6. L4 文案逐字一致（T02/T03 以别名引用，改字即破坏一致性）。 */
    private static void texts() {
        check(ExtensionPackBoundary.ACCESS_SCOPE.equals(
                "只读你主动选择的 UTF-8 TXT / MD（最多 1 MiB）。不保留文件授权、不写入、不上传。"),
                "ACCESS_SCOPE byte-for-byte from 0.65.0");
        check(ExtensionPackBoundary.DEFAULT_DISABLED.equals("安装默认禁用，需手动启用后才能运行。"),
                "DEFAULT_DISABLED byte-for-byte");
        String expectedCapacity =
                "清单 ≤16 KiB · 最多 20 个 · schema 1 / schema 2（txt-report / paragraph-inspect）"
                + " · txt-report：标题前缀 1–8、标题候选 ≤20"
                + " · paragraph-inspect：长段落阈值 100–2000（默认 500）、每类示例 ≤12"
                + " · 文本 ≤1 MiB（UTF-8 TXT / MD）";
        check(ExtensionPackBoundary.CAPACITY_BOUNDARY.equals(expectedCapacity), "CAPACITY_BOUNDARY byte-for-byte from design §3.1");
        check(ExtensionPackBoundary.CAPACITY_BOUNDARY.contains("schema 2"), "CAPACITY_BOUNDARY mentions schema 2");
        check(ExtensionPackBoundary.CAPACITY_BOUNDARY.contains("paragraph-inspect"), "CAPACITY_BOUNDARY mentions paragraph-inspect");
        check(ExtensionPackBoundary.CAPACITY_BOUNDARY.contains("≤16 KiB"), "CAPACITY_BOUNDARY mentions ≤16 KiB");
        check(ExtensionPackBoundary.CAPACITY_BOUNDARY.contains("≤1 MiB"), "CAPACITY_BOUNDARY mentions ≤1 MiB");
        check(ExtensionPackBoundary.capabilityNote("txt-report").equals(
                "仅按字面前缀匹配，不会改动正文或阅读器目录。结果仅显示在此面板。"),
                "capabilityNote(txt-report) byte-for-byte from ExtensionPackActivity.java:354");
        check(ExtensionPackBoundary.capabilityNote("paragraph-inspect").equals(
                "仅按段落结构做只读体检，示例只显示在此面板；不会改动正文、目录或阅读位置。"),
                "capabilityNote(paragraph-inspect) byte-for-byte");
        check(ExtensionPackBoundary.capabilityNote("paragraph-inspect").contains("只读体检"), "paragraph note: 只读体检");
        check(ExtensionPackBoundary.capabilityNote("paragraph-inspect").contains("不会改动正文"), "paragraph note: 不改动正文");
        check(ExtensionPackBoundary.capabilityNote("paragraph-inspect").contains("显示在此面板"), "paragraph note: 结果仅显示此面板");
        check(!ExtensionPackBoundary.capabilityNote("txt-report").contains("权限"), "txt note has no permission semantics");
        check(!ExtensionPackBoundary.capabilityNote("paragraph-inspect").contains("授权"), "paragraph note has no grant semantics");
    }

    /** 7. 两能力样例清单与文案均不含权限/脚本字段。 */
    private static void samplesHaveNoPermissionFields() {
        // 与 ExtensionPackManifest.BUILTIN 逐字同构（schema1 + txt-report），不依赖未编译进 runner 的类。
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
        check(ExtensionPackBoundary.supported("paragraph-inspect") && ExtensionPackBoundary.supported("txt-report"),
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
            ExtensionPackBoundary.resolveThreshold(raw);
        } catch (ExtensionPackBoundary.BoundaryFailure expected) {
            check(expected.kind() == ExtensionPackBoundary.FailureKind.INVALID_PARAMS, name + " → INVALID_PARAMS");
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
