package org.openleaf.reader.core;

import com.google.re2j.Matcher;
import com.google.re2j.Pattern;
import java.util.List;

/** Ordered display transformations and their original chapter UTF-16 intervals. */
public final class DisplayReplacements {
    public static final int MAX_RULES = 32;
    public static final int MAX_FIELD = 512;
    public static final int MAX_INPUT = 512 * 1024;
    private static final int MAX_WORK = 8 * 1024 * 1024;

    private DisplayReplacements() {}

    public static final class Rule {
        public final String find, replace;
        public final boolean regex;
        private final Pattern pattern;

        public Rule(String find, String replace, boolean regex) {
            if (find.isEmpty() || find.length() > MAX_FIELD || replace.length() > MAX_FIELD)
                throw new IllegalArgumentException("查找不能为空，每项最多 " + MAX_FIELD + " 个字符");
            this.find = find;
            this.replace = replace;
            this.regex = regex;
            if (regex) {
                boundCountedRepetitions(find);
                // RE2/J 的语法错误抛 PatternSyntaxException（RuntimeException），
                // 但面板只按 IllegalArgumentException 提示，这里统一成一种可捕获类型。
                try {
                    pattern = Pattern.compile(find);
                } catch (RuntimeException error) {
                    throw new IllegalArgumentException("正则表达式无效：" + error.getMessage(), error);
                }
            } else {
                pattern = null;
            }
        }
    }

    // Bound RE2/J's counted-repeat expansion before compilation, conservatively
    // counting products even across unrelated branches (including quoted braces).
    private static void boundCountedRepetitions(String expression) {
        int product = 1;
        for (int i = 0; i < expression.length(); i++) {
            char ch = expression.charAt(i);
            if (ch == '\\') { i++; continue; }
            if (ch != '{') continue;
            int maximum = 0;
            boolean digits = false;
            int j = i + 1;
            for (; j < expression.length(); j++) {
                char next = expression.charAt(j);
                if (next >= '0' && next <= '9') {
                    digits = true;
                    maximum = Math.min(1025, maximum * 10 + next - '0');
                } else if (next == ',' && digits) {
                    if (j + 1 < expression.length() && expression.charAt(j + 1) != '}') maximum = 0;
                } else break;
            }
            if (digits && j < expression.length() && expression.charAt(j) == '}') {
                product *= Math.max(1, maximum);
                if (product > 256) throw new IllegalArgumentException("正则表达式的定量重复过大");
                i = j;
            }
        }
    }

    /** map, when supplied, associates each visible UTF-16 char with a source char. */
    public static Result apply(String text, int[] map, int sourceLength, List<Rule> rules) {
        Result current = new Result(text, map, null, sourceLength, false);
        if (rules.isEmpty()) return current;
        if (text.length() > MAX_INPUT) return current.withLimited();
        int work = 0;
        for (Rule rule : rules) {
            work += current.text.length();
            if (work > MAX_WORK) return current.withLimited();
            current = applyOne(current, rule);
        }
        return current;
    }

    private static Result applyOne(Result input, Rule rule) {
        Matcher matcher = rule.pattern == null ? null : rule.pattern.matcher(input.text);
        Buffer out = null;
        int from = 0;
        while (from < input.text.length()) {
            int start, end;
            if (matcher == null) {
                start = input.text.indexOf(rule.find, from);
                if (start < 0) break;
                end = start + rule.find.length();
            } else {
                if (!matcher.find()) break;
                start = matcher.start();
                end = matcher.end();
                if (start == end) continue;
            }
            if (out == null) out = new Buffer(input.text.length());
            if (out.text.length() + start - from + rule.replace.length() > MAX_INPUT)
                return input.withLimited();
            out.copy(input, from, start);
            out.append(rule.replace, input.startAt(start), input.endAt(end - 1));
            from = end;
        }
        if (out == null) return input;
        if (out.text.length() + input.text.length() - from > MAX_INPUT) return input.withLimited();
        out.copy(input, from, input.text.length());
        return new Result(out.text.toString(), out.starts, out.ends, input.sourceLength, input.limited);
    }

    private static final class Buffer {
        final StringBuilder text;
        int[] starts, ends;
        Buffer(int capacity) {
            text = new StringBuilder(capacity);
            starts = new int[capacity];
            ends = new int[capacity];
        }
        void reserve(int count) {
            int size = text.length() + count;
            if (size <= starts.length) return;
            int capacity = Math.min(MAX_INPUT, Math.max(size, starts.length * 2));
            starts = java.util.Arrays.copyOf(starts, capacity);
            ends = java.util.Arrays.copyOf(ends, capacity);
        }
        void copy(Result input, int from, int to) {
            reserve(to - from);
            int index = text.length();
            text.append(input.text, from, to);
            for (int i = from; i < to; i++, index++) {
                starts[index] = input.startAt(i);
                ends[index] = input.endAt(i);
            }
        }
        void append(String replacement, int start, int end) {
            reserve(replacement.length());
            int index = text.length();
            text.append(replacement);
            java.util.Arrays.fill(starts, index, text.length(), start);
            java.util.Arrays.fill(ends, index, text.length(), end);
        }
    }

    public static final class Result {
        public final String text;
        public final boolean limited;
        private final int[] starts, ends;
        private final int sourceLength;

        private Result(String text, int[] starts, int[] ends, int sourceLength, boolean limited) {
            this.text = text;
            this.starts = starts;
            this.ends = ends;
            this.sourceLength = sourceLength;
            this.limited = limited;
        }
        private Result withLimited() { return new Result(text, starts, ends, sourceLength, true); }
        private int startAt(int display) { return starts == null ? display : starts[display]; }
        private int endAt(int display) { return ends == null ? startAt(display) + 1 : ends[display]; }

        public int sourceOffset(int display) {
            if (text.isEmpty()) return 0;
            return display >= text.length() ? sourceLength : startAt(Math.max(0, display));
        }

        public int displayOffset(int source) {
            int low = 0, high = text.length();
            while (low < high) {
                int mid = low + (high - low) / 2;
                if (endAt(mid) <= source) low = mid + 1;
                else high = mid;
            }
            return low;
        }

        /**
         * 会话回放时，一处原文可能替换成跨越多行的文字。仅当旧显示位置仍映射到
         * 同一原文字符时才保留它；规则变更或没有提示（-1）时重新按原文定位。
         */
        public int displayOffset(int source, int preferredDisplay) {
            if (preferredDisplay >= 0 && preferredDisplay < text.length()
                    && sourceOffset(preferredDisplay) == source) return preferredDisplay;
            return displayOffset(source);
        }

        public int[] sourceSpan(int start, int end) {
            int low = sourceOffset(start);
            int last = Math.min(end, text.length()) - 1;
            return new int[]{low, start > last || last < 0 ? low : endAt(last)};
        }

        public int[] displaySpan(int start, int end) {
            int first = displayOffset(start);
            if (end <= start) return new int[]{first, first};
            int low = first, high = text.length();
            while (low < high) {
                int mid = low + (high - low) / 2;
                if (startAt(mid) < end) low = mid + 1;
                else high = mid;
            }
            return new int[]{first, low};
        }
    }
}
