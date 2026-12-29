package org.openleaf.reader.core;

/**
 * 章节规则组合模型（纯 JVM，无 Android 依赖）。
 *
 * <p>把 {@link ChapterRule} 中六条内置正则升级为「可逐条勾选的命名预设 + 一条自定义正则」。
 * 本类只负责配置（元数据、位操作、prefs 编解码）与判定委托；真正的归一化、排除词、
 * 白名单与回溯预算全部在 {@link ChapterRule#combo(int, String)} 内复用，绝不复制引擎。
 *
 * <p>持久化沿用 reader prefs 既有键，仅新增 {@code chapter_rule_presets} 一个整数键：
 * mode=4 表示组合档，presets 为位掩码，custom 复用原 {@code chapter_rule_custom}。
 * 旧 0-3 档不写入 presets 键，读取时按固定组合无损还原，老用户零回归。
 */
public final class ChapterRuleSet {

    /** 一条命名预设：稳定的位、显示名、示例与适用说明，供 UI 逐条勾选渲染。 */
    public static final class Preset {
        public final int bit;
        public final String name;
        public final String example;
        public final String hint;

        Preset(int bit, String name, String example, String hint) {
            this.bit = bit;
            this.name = name;
            this.example = example;
            this.hint = hint;
        }
    }

    /** 六条内置预设，顺序与位序一致（UI 按此数组渲染）。 */
    public static final Preset[] PRESETS = {
            new Preset(ChapterRule.PRESET_NUMBERED, "数字编号", "1. 起航 / 第三章：归来", "带分隔符的数字或中文数字标题"),
            new Preset(ChapterRule.PRESET_COMPACT_CJK, "中文紧凑编号", "第42章星海", "无分隔符的「第N章/回/卷」"),
            new Preset(ChapterRule.PRESET_COMPACT_EN, "英文编号", "Chapter 12 Awakening", "Chapter/Vol/Part 加数字"),
            new Preset(ChapterRule.PRESET_BRACKET, "方括号标题", "[5] 暗流 / 【尾声】", "方括号或书名号包裹的短标题"),
            new Preset(ChapterRule.PRESET_VOLUME, "卷集话期", "卷九 长夜 / 话12", "卷/集/话/期/部/篇 标记"),
            new Preset(ChapterRule.PRESET_DIGIT_ONLY, "纯数字行", "12 / 007", "独立成行的纯数字编号")
    };

    private final int mask;
    private final String customRegex;
    private final ChapterRule rule;

    private ChapterRuleSet(int mask, String customRegex) {
        this.mask = mask & ChapterRule.PRESETS_ALL;
        this.customRegex = customRegex == null ? "" : customRegex;
        this.rule = ChapterRule.combo(this.mask, this.customRegex);
    }

    /** 按位掩码与自定义正则构造组合规则；越界位被截断，null 正则按空串处理。 */
    public static ChapterRuleSet of(int mask, String customRegex) {
        return new ChapterRuleSet(mask, customRegex);
    }

    /** 空组合：不启用任何内置预设、无自定义正则，判定退化为仅保守地基。 */
    public static ChapterRuleSet empty() {
        return new ChapterRuleSet(0, "");
    }

    /**
     * 从既有 prefs 三元组无损还原。mode 0-3 是旧档位，按固定组合映射；
     * mode 4 读取新增的 presets 掩码。非法 mode 落保守档。
     */
    public static ChapterRuleSet fromStored(int mode, int presetsMask, String customRegex) {
        String regex = customRegex == null ? "" : customRegex;
        switch (mode) {
            case 0: // 保守
                return empty();
            case 1: // 标准 = 数字编号 + 中文紧凑 + 英文编号
                return new ChapterRuleSet(ChapterRule.PRESETS_STANDARD, "");
            case 2: // 宽松 = 全部内置
                return new ChapterRuleSet(ChapterRule.PRESETS_LOOSE, "");
            case 3: // 自定义正则（无内置预设）
                return new ChapterRuleSet(0, regex);
            case 4: // 组合档
                return new ChapterRuleSet(presetsMask, regex);
            default:
                return empty();
        }
    }

    public int mask() { return mask; }
    public String customRegex() { return customRegex; }
    public ChapterRule.Mode mode() { return ChapterRule.Mode.COMBO; }
    /** 交给索引器/预览的唯一判定入口。 */
    public ChapterRule rule() { return rule; }

    public boolean isEnabled(int bit) { return (mask & bit) != 0; }
    public boolean hasCustom() { return !customRegex.isEmpty(); }

    /** 返回切换某个预设后的新实例（不可变模型）。 */
    public ChapterRuleSet withToggled(int bit) {
        return new ChapterRuleSet(mask ^ (bit & ChapterRule.PRESETS_ALL), customRegex);
    }

    /** 返回替换自定义正则后的新实例。 */
    public ChapterRuleSet withCustom(String regex) {
        return new ChapterRuleSet(mask, regex);
    }

    /** 校验自定义正则，null 表示合法（空串视为「不启用」，返回 null）。 */
    public String validateCustom(String regex) {
        if (regex == null || regex.trim().isEmpty()) return null;
        return rule.validateRegex(regex);
    }

    /** 是否保存了一条在当前平台不可用的自定义正则。 */
    public boolean hasUnavailableCustom() {
        return rule.hasUnavailableCustomPattern();
    }

    /** 判定委托：默认预算，口径与 ChapterRule.isHeading(String, boolean) 一致。 */
    public boolean isHeading(String line, boolean isolated) {
        return rule.isHeading(line, isolated);
    }

    /** 判定委托：保留与 ChapterRule 完全一致的预算口径。 */
    public boolean isHeading(String line, boolean isolated, long budgetMs) {
        return rule.isHeading(line, isolated, budgetMs);
    }

    /** 预览委托：保守基线/新增区分与示例收集均由 ChapterRule 统一产出。 */
    public ChapterRule.Preview preview(String sampleText, int maxLines, int maxExamples) {
        return rule.preview(sampleText, maxLines, maxExamples);
    }
}

