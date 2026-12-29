import org.openleaf.reader.core.ChapterRule;
import org.openleaf.reader.core.ChapterRuleSet;
import org.openleaf.reader.core.TextChapterHeadings;
import org.openleaf.reader.core.TextIndexSpec;

/** 0.72 组合档：六预设独立勾选 + 自定义正则，复用引擎且旧四档/specId 零回归。 */
public final class ChapterRuleSetTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static int passed;

    public static void main(String[] args) throws Exception {
        test("六预设各自独立命中且互不串扰", ChapterRuleSetTest::eachPresetIndependent);
        test("任意组合取并集，保守地基恒为真", ChapterRuleSetTest::unionAndBedrock);
        test("预设示例与元数据一致", ChapterRuleSetTest::presetMetadata);
        test("自定义正则与预设并存，非法正则只降级自定义部分", ChapterRuleSetTest::customCoexists);
        test("旧四档 fromStored 无损还原", ChapterRuleSetTest::legacyRoundTrip);
        test("语法校验与预算口径未变（Android 白名单属真机门禁）", ChapterRuleSetTest::securityRegression);
        test("空组合走保守短路：逐行等价且畸形输入不崩", ChapterRuleSetTest::emptyComboShortCircuit);
        test("规则组合改变 specId，旧四档 specId 逐字不变", ChapterRuleSetTest::specIdentity);
        test("不可变模型 toggle/withCustom 不改动原实例", ChapterRuleSetTest::immutableModel);
        System.out.println("PASS: " + passed + " chapter rule set checks");
    }

    /**
     * 六预设的纯增量独立性。注意：英文编号（位2）与卷集话期（位4）的部分样例本就被
     * 保守地基命中（如 Chapter 12、卷九），这是 0.26.0 既有语义，不算预设增量；
     * 因此独立性只对「地基之外」的增量样例断言，避免把地基命中误判为预设串扰。
     */
    private static void eachPresetIndependent() {
        // {行, 期望命中的预设位}；均经探测确认 base=false，属纯预设增量。
        String[] lines = {"1. 起航", "第42章星海", "[5] 暗流", "007"};
        int[] bits = {ChapterRule.PRESET_NUMBERED, ChapterRule.PRESET_COMPACT_CJK,
                ChapterRule.PRESET_BRACKET, ChapterRule.PRESET_DIGIT_ONLY};
        for (int i = 0; i < bits.length; i++) {
            check(!TextChapterHeadings.isHeading(lines[i], false), "样例须在地基之外：" + lines[i]);
            ChapterRuleSet only = ChapterRuleSet.of(bits[i], "");
            check(only.isHeading(lines[i], false), "预设位 " + bits[i] + " 应命中自身样例：" + lines[i]);
            for (int j = 0; j < bits.length; j++) {
                if (i == j) continue;
                ChapterRuleSet other = ChapterRuleSet.of(bits[j], "");
                check(!other.isHeading(lines[i], false),
                        "预设位 " + bits[j] + " 不应命中他人样例：" + lines[i]);
            }
            ChapterRuleSet none = ChapterRuleSet.of(0, "");
            check(!none.isHeading(lines[i], false), "空组合不应新增命中：" + lines[i]);
        }
        // 位2 的纯增量样例（经探测 base=false，仅英文编号正则命中）。
        ChapterRuleSet en = ChapterRuleSet.of(ChapterRule.PRESET_COMPACT_EN, "");
        ChapterRuleSet noEn = ChapterRuleSet.of(ChapterRule.PRESETS_ALL & ~ChapterRule.PRESET_COMPACT_EN, "");
        String enLine = "Episode 9x";
        check(!TextChapterHeadings.isHeading(enLine, false), "英文编号增量样例须在地基之外");
        check(en.isHeading(enLine, false), "英文编号位应命中其增量样例");
        check(!noEn.isHeading(enLine, false), "去掉英文编号位后不应命中");
    }

    private static void unionAndBedrock() {
        // 样例含 5 个标题：序章/卷九长夜由地基命中；1.起航/第42章星海/[5]暗流由预设增量命中。
        String sample = "序章\n1. 起航\n第42章星海\n[5] 暗流\n卷九 长夜\n正文一行\n";
        int all = ChapterRule.PRESETS_ALL;
        ChapterRuleSet base = ChapterRuleSet.of(0, "");
        ChapterRuleSet combined = ChapterRuleSet.of(all, "");
        ChapterRuleSet numberedOnly = ChapterRuleSet.of(ChapterRule.PRESET_NUMBERED, "");
        int baseCount = base.preview(sample, 0, 0).totalMatches;
        int numberedCount = numberedOnly.preview(sample, 0, 0).totalMatches;
        int allCount = combined.preview(sample, 0, 0).totalMatches;
        check(baseCount > 0, "样例须含地基命中以验证恒真");
        check(numberedCount > baseCount, "数字编号位须在地基之上提供增量");
        check(allCount > numberedCount, "全预设并集须严格大于单预设");
        equal(5, allCount, "全预设并集命中数");
        // 保守基线在任意组合、任意预算下恒真。
        for (int mask : new int[]{0, ChapterRule.PRESET_NUMBERED, all}) {
            ChapterRuleSet set = ChapterRuleSet.of(mask, "");
            for (long budget : new long[]{0L, 1L, 25L}) {
                check(set.isHeading("序章", true, budget), "保守地基必须在任意组合/预算下命中");
                check(set.isHeading("第一章 归来", true, budget), "保守章节命中不应受组合影响");
            }
        }
    }

    private static void presetMetadata() {
        equal(6, ChapterRuleSet.PRESETS.length, "应有 6 条内置预设");
        int union = 0;
        for (int i = 0; i < ChapterRuleSet.PRESETS.length; i++) {
            ChapterRuleSet.Preset p = ChapterRuleSet.PRESETS[i];
            equal(1 << i, p.bit, "预设位序须与数组下标一致");
            check(p.name != null && !p.name.isEmpty(), "预设须有显示名");
            check(p.example != null && !p.example.isEmpty(), "预设须有示例");
            union |= p.bit;
        }
        equal(ChapterRule.PRESETS_ALL, union, "预设元数据并集须等于 PRESETS_ALL");
    }

    private static void customCoexists() {
        ChapterRuleSet set = ChapterRuleSet.of(ChapterRule.PRESET_NUMBERED, "^CH\\d+");
        check(set.isHeading("CH07 星火", false), "自定义正则应命中");
        check(set.isHeading("1. 起航", false), "预设仍应命中（自定义不覆盖预设）");
        check(set.isHeading("序章", false), "保守兜底仍应命中");
        check(!set.isHeading("普通正文", false), "无关行不应命中");
        check(set.hasCustom(), "应报告存在自定义正则");
        ChapterRuleSet bad = ChapterRuleSet.of(ChapterRule.PRESET_NUMBERED, "([");
        check(!bad.isHeading("CH07 星火", false), "非法自定义正则不得命中");
        check(bad.isHeading("1. 起航", false), "非法正则降级后预设仍有效");
        check(bad.isHeading("序章", false), "非法正则降级后保守仍有效");
        equal(null, bad.validateCustom(null), "空正则视为不启用");
        check(bad.validateCustom("([") != null, "非法正则应给出校验提示");
    }

    private static void legacyRoundTrip() {
        // mode 0 保守、1 标准、2 宽松、3 自定义、4 组合；旧四档按固定组合无损还原。
        check(!ChapterRuleSet.fromStored(0, 0, "").isHeading("1. 起航", false), "保守档不应新增命中");
        check(ChapterRuleSet.fromStored(1, 0, "").isHeading("1. 起航", false), "标准档应含数字编号");
        check(!ChapterRuleSet.fromStored(1, 0, "").isHeading("[5] 暗流", false), "标准档不应含方括号");
        check(ChapterRuleSet.fromStored(2, 0, "").isHeading("[5] 暗流", false), "宽松档应含方括号");
        ChapterRuleSet custom = ChapterRuleSet.fromStored(3, 0, "^CH\\d+");
        check(custom.isHeading("CH07 星火", false), "旧自定义档应还原正则");
        check(!custom.isHeading("1. 起航", false), "旧自定义档不应含内置预设");
        ChapterRuleSet combo = ChapterRuleSet.fromStored(4, ChapterRule.PRESET_BRACKET, "");
        check(combo.isHeading("[5] 暗流", false), "组合档应读取预设掩码");
        check(!combo.isHeading("1. 起航", false), "组合档只启用勾选的预设");
        check(ChapterRuleSet.fromStored(99, 0, "").isHeading("序章", false), "非法 mode 落保守档");
    }

    private static void securityRegression() {
        ChapterRuleSet set = ChapterRuleSet.of(ChapterRule.PRESETS_ALL, "");
        check(!set.isHeading("广告：最新网址 www.example.com", true), "排除词仍应生效");
        check(!set.isHeading("这是一段普通的正文，讲了一段故事。", true), "普通正文不应命中");
        ChapterRule plain = ChapterRule.conservative();
        // 桌面 JVM 上 REGEX_READS_CHAR_SEQUENCE=true，白名单分支不启用（该分支仅 Android ICU 生效），
        // validateRegex 在此只做语法校验；Android 白名单拒绝危险正则由真机门禁覆盖，不在本机伪造断言。
        check(plain.validateRegex("([") != null, "语法非法正则必须被拒绝");
        check(plain.validateRegex("^第\\d+章") == null, "合法正则不应报错");
        check(plain.validateRegex("^(a+)+$") == null, "桌面 JVM 不启用白名单，仅语法校验");
        // 预算分支不误伤正常命中（灾难性回溯中断的本体验证在 ChapterRuleBudgetTest，避免重复）。
        check(set.isHeading("序章", true, 1L), "极小预算下保守基线必须命中");
        check(set.isHeading("1. 起航", false, 25L), "默认预算下内置预设必须命中");
    }

    /** 空组合与保守档逐行等价（短路路径），含畸形 UTF-16/超长行不崩。 */
    private static void emptyComboShortCircuit() {
        ChapterRule conservative = ChapterRule.conservative();
        ChapterRuleSet empty = ChapterRuleSet.empty();
        String[] lines = {"序章", "第一章 归来", "1. 起航", "[5] 暗流", "", "\ud800\uDC00 截断",
                "第123456789012345678901234章超长标题", "广告：最新网址 www.example.com"};
        for (String line : lines) {
            for (boolean isolated : new boolean[]{true, false}) {
                for (long budget : new long[]{0L, 1L, 25L}) {
                    check(conservative.isHeading(line, isolated, budget)
                                    == empty.isHeading(line, isolated, budget),
                            "空组合须与保守档逐行等价：" + line);
                }
            }
        }
    }

    private static void specIdentity() {
        // 旧四档 specId 与 5 参重载逐字一致。
        equal(TextIndexSpec.of("b", SHA, 0, 0, "").specId(),
                TextIndexSpec.of("b", SHA, 0, 0, "", 0).specId(), "presets=0 时须与旧版一致");
        equal(TextIndexSpec.of("b", SHA, 0, 2, "").specId(),
                TextIndexSpec.of("b", SHA, 0, 2, "", 999).specId(), "非组合档须忽略 presets");
        // 组合档：不同预设组合必须产生不同身份，触发搜索过期。
        String a = TextIndexSpec.of("b", SHA, 0, 4, "", ChapterRule.PRESET_NUMBERED).specId();
        String b = TextIndexSpec.of("b", SHA, 0, 4, "", ChapterRule.PRESET_BRACKET).specId();
        String c = TextIndexSpec.of("b", SHA, 0, 4, "", ChapterRule.PRESET_NUMBERED).specId();
        check(!a.equals(b), "不同预设组合必须改变 specId");
        equal(a, c, "相同组合必须得到相同 specId");
        check(!a.equals(TextIndexSpec.of("b", SHA, 0, 0, "").specId()), "组合档须区别于旧保守档");
    }

    private static void immutableModel() {
        ChapterRuleSet base = ChapterRuleSet.of(ChapterRule.PRESET_NUMBERED, "^CH\\d+");
        ChapterRuleSet toggled = base.withToggled(ChapterRule.PRESET_BRACKET);
        check(base.isEnabled(ChapterRule.PRESET_NUMBERED), "原实例预设位不得被改动");
        check(!base.isEnabled(ChapterRule.PRESET_BRACKET), "原实例不得新增预设位");
        check(toggled.isEnabled(ChapterRule.PRESET_NUMBERED) && toggled.isEnabled(ChapterRule.PRESET_BRACKET),
                "新实例应含两个预设位");
        ChapterRuleSet reCustom = base.withCustom("^第\\d+章");
        check("^CH\\d+".equals(base.customRegex()), "原实例自定义正则不得被改动");
        check("^第\\d+章".equals(reCustom.customRegex()), "新实例应替换自定义正则");
    }

    private static void test(String name, Check body) throws Exception {
        body.run(); passed++; System.out.println("PASS " + name);
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void equal(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
        }
    }
    private interface Check { void run() throws Exception; }
}

