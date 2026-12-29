package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文件名：TextCleaningPolicy.java
 * 所属模块：Android / reader.core
 * 文件职责：识别样本中的固定广告行，并保守地标记疑似混入乱码的正文行。
 */
public final class TextCleaningPolicy {
    private TextCleaningPolicy() { }

    /**
     * 判断原文件是否仍与生成当前预览时读取的完整字节快照一致。
     * 长度或任一字节不同都必须要求重新预览，不能把旧结果写回新内容。
     */
    public static boolean sourceSnapshotMatches(byte[] previewSnapshot, byte[] currentBytes) {
        if (previewSnapshot == null || currentBytes == null) return false;
        if (previewSnapshot.length != currentBytes.length) return false;
        for (int i = 0; i < previewSnapshot.length; i++) {
            if (previewSnapshot[i] != currentBytes[i]) return false;
        }
        return true;
    }

    /** 清洁结果保留原文换行，仅记录被规则删除的广告行和待复核正文行。 */
    public static final class Result {
        public final String text;
        public final int removedAdLines;
        public final int removedInvalidCharacters;
        public final int regexReplacements;
        public final int suspiciousLineCount;
        public final List<String> suspiciousSamples;

        private Result(String text, int removedAdLines, int removedInvalidCharacters,
                       int regexReplacements, int suspiciousLineCount,
                       List<String> suspiciousSamples) {
            this.text = text;
            this.removedAdLines = removedAdLines;
            this.removedInvalidCharacters = removedInvalidCharacters;
            this.regexReplacements = regexReplacements;
            this.suspiciousLineCount = suspiciousLineCount;
            this.suspiciousSamples = Collections.unmodifiableList(suspiciousSamples);
        }
    }

    /** User supplied single-line replacement rule. Compilation happens once so preview stays bounded. */
    public static final class RegexRule {
        public final String expression;
        public final String replacement;
        private final Pattern pattern;

        public RegexRule(String expression, String replacement) {
            String source = expression == null ? "" : expression.trim();
            if (source.isEmpty()) throw new IllegalArgumentException("正则表达式不能为空");
            if (source.length() > 512) throw new IllegalArgumentException("正则表达式不能超过 512 个字符");
            String next = replacement == null ? "" : replacement;
            if (next.length() > 512) throw new IllegalArgumentException("替换文本不能超过 512 个字符");
            try {
                this.pattern = Pattern.compile(source);
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("正则表达式无效：" + invalid.getMessage(), invalid);
            }
            this.expression = source;
            this.replacement = next;
        }

        private Applied apply(String line) {
            Matcher matcher = pattern.matcher(line);
            int count = 0;
            while (matcher.find()) {
                count++;
                if (count >= 10000) throw new IllegalArgumentException("单行正则替换次数超过 10000");
            }
            if (count == 0) return new Applied(line, 0);
            return new Applied(pattern.matcher(line).replaceAll(replacement), count);
        }
    }

    private static final class Applied {
        final String text;
        final int count;
        Applied(String text, int count) {
            this.text = text;
            this.count = count;
        }
    }

    /**
     * 只删除已知广告模板所在的整行；正文中出现相似字词但不符合模板起始结构时保留。
     * 混杂字符只作为人工复核提示，不据此自动删除正文或推断正确内容。
     */
    public static Result clean(String source, boolean removeKnownAds) {
        return clean(source, removeKnownAds, true, Collections.<RegexRule>emptyList());
    }

    /** 替换字符、孤立控制字符和文件头 BOM 可单独移除；普通换行、制表与正文混杂片段保留。 */
    public static Result clean(String source, boolean removeKnownAds, boolean removeInvalidCharacters) {
        return clean(source, removeKnownAds, removeInvalidCharacters, Collections.<RegexRule>emptyList());
    }

    /**
     * Apply user regex rules line by line before the conservative built-in cleanup.
     * Rules intentionally cannot span lines: this keeps chapter boundaries and line endings intact.
     */
    public static Result clean(String source, boolean removeKnownAds, boolean removeInvalidCharacters,
                               List<RegexRule> regexRules) {
        String input = source == null ? "" : source;
        StringBuilder output = new StringBuilder(input.length());
        List<String> samples = new ArrayList<>();
        List<RegexRule> rules = regexRules == null ? Collections.<RegexRule>emptyList() : regexRules;
        if (rules.size() > 20) throw new IllegalArgumentException("最多同时使用 20 条正则规则");
        int removed = 0;
        int invalid = 0;
        int replacements = 0;
        int suspicious = 0;
        int start = 0;
        while (start < input.length()) {
            int end = start;
            while (end < input.length() && input.charAt(end) != '\r' && input.charAt(end) != '\n') end++;
            String line = input.substring(start, end);
            boolean ad = removeKnownAds && isKnownAdLine(line);
            if (ad) {
                removed++;
            } else {
                String transformed = line;
                for (RegexRule rule : rules) {
                    Applied applied = rule.apply(transformed);
                    transformed = applied.text;
                    replacements += applied.count;
                }
                for (int i = 0; i < transformed.length(); ) {
                    int cp = transformed.codePointAt(i);
                    int width = Character.charCount(cp);
                    boolean invalidChar = cp == 0xfffd
                            || (cp < 32 && cp != '\t')
                            || (start == 0 && i == 0 && cp == 0xfeff);
                    if (removeInvalidCharacters && invalidChar) invalid++;
                    else output.appendCodePoint(cp);
                    i += width;
                }
                if (hasSuspiciousMixedText(transformed)) {
                    suspicious++;
                    if (samples.size() < 8) samples.add(shortSample(transformed));
                }
            }

            if (end < input.length()) {
                char first = input.charAt(end++);
                if (!ad) output.append(first);
                if (first == '\r' && end < input.length() && input.charAt(end) == '\n') {
                    if (!ad) output.append("\n");
                    end++;
                }
            }
            start = end;
        }
        if (input.isEmpty()) return new Result("", 0, 0, 0, 0, samples);
        return new Result(output.toString(), removed, invalid, replacements, suspicious, samples);
    }

    /** 样本广告是整行模板；精确锚点能避开普通叙述中的偶然词语。 */
    static boolean isKnownAdLine(String line) {
        String value = line == null ? "" : line.trim();
        return value.startsWith("本书由【月漪】整理")
                || value.startsWith("【月漪】提醒您：")
                || value.startsWith("【月漪免费外群")
                || value.startsWith("【月漪中转群")
                || value.startsWith("本群免费提取全网平台已购vip章节");
    }

    /**
     * 仅提示含较多汉字且混入多个拉丁字母、数字或异常符号的长行。
     * 该启发式会有误报，调用方必须展示上下文并保持正文不变。
     */
    private static boolean hasSuspiciousMixedText(String line) {
        if (line == null || line.length() < 12) return false;
        int han = 0, mixed = 0;
        for (int i = 0; i < line.length(); ) {
            int cp = line.codePointAt(i);
            i += Character.charCount(cp);
            Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                    || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                    || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B) {
                han++;
            } else if (Character.isLetterOrDigit(cp) && cp < 128) {
                mixed++;
            } else if (Character.getType(cp) == Character.OTHER_SYMBOL
                    || Character.getType(cp) == Character.PRIVATE_USE) {
                mixed++;
            }
        }
        return han >= 8 && mixed >= 4;
    }

    private static String shortSample(String line) {
        String value = line.trim();
        return value.length() <= 120 ? value : value.substring(0, 117) + "…";
    }
}
