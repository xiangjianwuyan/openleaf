package org.openleaf.reader.core;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative line-based discovery for text books; never sorts or changes the source text. */
public final class TextChapterHeadings {
    private static final String GAP = "[\\p{Zs}\\t]";
    private static final String CJK_NUMBER = "[0-9零〇○一二三四五六七八九十百千万萬亿億两兩壹贰貳叁參肆伍陆陸柒捌玖拾佰仟廿卅卌]{1,20}";
    private static final String ROMAN = "[IVXLCDM]{1,15}";
    private static final String NUMBER = "(?:[0-9]{1,9}(?:\\.[0-9]{1,5}){0,4}|" + ROMAN + ")";
    private static final Pattern ATX = Pattern.compile("^#{1,6}" + GAP + "+(.+)$");
    private static final Pattern ATX_CLOSING = Pattern.compile(GAP + "+#+$");
    private static final Pattern NOT_MARKDOWN_TITLE = Pattern.compile("^#+$");
    private static final String MARKER = "[章节節回卷部篇集幕话話期折讲講课課]";
    private static final Pattern CJK_PREFIX = Pattern.compile("^(?:第" + GAP + "*" + CJK_NUMBER + GAP + "*" + MARKER
            + "|巻" + GAP + "*" + CJK_NUMBER + "|제" + GAP + "*" + CJK_NUMBER + GAP + "*[장화회권]|"
            + MARKER + GAP + "*" + CJK_NUMBER + ")");
    private static final Pattern LEADING_ORNAMENT = Pattern.compile("^[☆★◆◇●○■□※§✦✧]+" + GAP + "*(?:[、.·:：]" + GAP + "*)?");
    private static final Pattern LEADING_SECTION_TAG = Pattern.compile(
            "^(?:正文卷?|VIP卷|免费卷|免費卷|公众卷|公眾卷|作品相关|作品相關|外传卷|外傳卷|番外卷)(?:" + GAP + "+|[:：\\-—]" + GAP + "*)");
    private static final String ENGLISH_UNITS = "(?:one|two|three|four|five|six|seven|eight|nine)";
    private static final String ENGLISH_WORD_NUMBER = "(?:(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[ -]"
            + ENGLISH_UNITS + ")?|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|zero|" + ENGLISH_UNITS + ")";
    private static final Pattern ENGLISH_PREFIX = Pattern.compile("^(?:chapter|chap\\.|ch\\.|part|section|episode|book|volume|vol\\.|act|scene)"
            + "(?:" + GAP + "*" + "(?:#" + GAP + "*)?(" + NUMBER + ")|" + GAP + "+" + ENGLISH_WORD_NUMBER + ")", Pattern.CASE_INSENSITIVE);
    private static final Pattern VALID_ROMAN = Pattern.compile("M{0,4}(?:CM|CD|D?C{0,3})(?:XC|XL|L?X{0,3})(?:IX|IV|V?I{0,3})", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPACT_PROSE = Pattern.compile("^(?:中[，、: ]|里[，、: ]|中提到|中写道|的内容|的正文|讲述了|描述了|已经|仍然|读完了|看完了|将于)");
    private static final Pattern DECORATED = Pattern.compile("^(?:【([^【】]+)】|「([^「」]+)」|『([^『』]+)』)$");
    private static final Pattern NON_CHAPTER_BOX = Pattern.compile("^(?:广告|重要提示|温馨提示|免责声明|作者有话说|求收藏|求推荐|求订阅|求月票|目录|本章完|本章未完|未完待续|最新网址|笔趣阁)(?:$|[:：\\s])");
    private static final Pattern SPECIAL_CJK = Pattern.compile("^(?:序章|序言|序幕|自序|代序|总序|總序|楔子|引子|前言|引言|导言|導言|导论|導論|绪论|緒論|开篇|開篇|後記|后记|尾声|尾聲|尾记|尾記|终章|終章|"
            + "最终章|最終章|终篇|終篇|终曲|終曲|跋语|跋語|题记|題記|大结局|大結局|结语|結語|番外(?:篇)?|外传|外傳|前传|前傳|后传|後傳|特别篇|特別篇|"
            + "附录|附錄|卷首语|卷首語|上篇|中篇|下篇|内容简介|內容簡介|作品简介|作品簡介|人物表|上架感言|完本感言|完结感言|完結感言|新书感言|新書感言|感言)"
            + "(?:(" + GAP + "*" + CJK_NUMBER + ")(?=$|[\\p{Zs}\\t:：.．、,，–—·|\\-\\(（\\[【]))?");
    private static final Pattern SPECIAL_ENGLISH = Pattern.compile("^(?:prologue|epilogue|preface|foreword|afterword|interlude|appendix|acknowledg(?:e)?ments)(?:"
            + GAP + "+(?:[A-Z]|" + NUMBER + ")(?=$|[^A-Za-z0-9]))?", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGIT_OUTLINE = Pattern.compile("^(?:[0-9]{1,6}(?:\\.[0-9]{1,5}){1,4}(?:[.、:：)]|" + GAP + ")|"
            + "[0-9]{1,6}[.、:：)]|0[0-9]{2,5}" + GAP + "+|[一二三四五六七八九十百]{1,8}、)(?![0-9])" + GAP + "*(.+)$");
    private static final Pattern ROMAN_OUTLINE = Pattern.compile("^(" + ROMAN + ")[.、:：)]" + GAP + "*(.+)$");

    private TextChapterHeadings() { }

    /**
     * @param line one logical source line, not a paragraph
     * @param isolated true when surrounding lines are blank or at book boundaries
     */
    public static boolean isHeading(String line, boolean isolated) {
        if (line == null || line.length() > 512 || line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0) return false;
        String value = strip(Normalizer.normalize(line, Normalizer.Form.NFKC));
        if (value.isEmpty() || value.codePointCount(0, value.length()) > 120) return false;
        Matcher markdown = ATX.matcher(value);
        if (markdown.matches()) {
            String title = strip(ATX_CLOSING.matcher(markdown.group(1)).replaceFirst(""));
            return !title.isEmpty() && !NOT_MARKDOWN_TITLE.matcher(title).matches();
        }
        String cleaned = stripLeadingOrnament(value);
        String candidate = unwrapLeadingBracket(cleaned);
        String sectionStripped = stripLeadingSectionTag(candidate);
        if (matchesPrefix(CJK_PREFIX, candidate, isolated, true)) return true;
        if (matchesPrefix(ENGLISH_PREFIX, candidate, isolated, false)) return true;
        // Unnumbered labels are accepted alone, or with a separated subtitle on an isolated line.
        if (matchesSpecial(SPECIAL_CJK, candidate, isolated) || matchesSpecial(SPECIAL_ENGLISH, candidate, isolated)) return true;
        if (!sectionStripped.equals(candidate)) {
            String inner = unwrapLeadingBracket(sectionStripped);
            if (matchesPrefix(CJK_PREFIX, inner, isolated, true)) return true;
            if (matchesPrefix(ENGLISH_PREFIX, inner, isolated, false)) return true;
            if (matchesSpecial(SPECIAL_CJK, inner, isolated) || matchesSpecial(SPECIAL_ENGLISH, inner, isolated)) return true;
        }
        if (!isolated) return false;
        Matcher decorated = DECORATED.matcher(cleaned);
        if (decorated.matches()) {
            String inner = decorated.group(1) != null ? decorated.group(1)
                    : decorated.group(2) != null ? decorated.group(2) : decorated.group(3);
            String label = strip(inner);
            return plausibleShortTitle(label) && !NON_CHAPTER_BOX.matcher(label).find();
        }
        Matcher outline = DIGIT_OUTLINE.matcher(candidate);
        if (outline.matches()) return plausibleShortTitle(strip(outline.group(1)));
        outline = ROMAN_OUTLINE.matcher(candidate);
        return outline.matches() && VALID_ROMAN.matcher(outline.group(1)).matches()
                && plausibleShortTitle(strip(outline.group(2)));
    }

    private static final Pattern SIMPLE_NUMBERED = Pattern.compile("^([0-9]{1,6})[.、:)]" + GAP + "*([^0-9].*)$");

    /** Weak outline evidence; only the streaming indexer can promote it using chapter context. */
    static NumberedTitle numberedTitle(String line) {
        if (line.length() > 120 || line.isEmpty()) return null;
        char first = line.charAt(0);
        if (!(first >= '0' && first <= '9' || first >= '０' && first <= '９')) return null;
        Matcher match = SIMPLE_NUMBERED.matcher(strip(Normalizer.normalize(line, Normalizer.Form.NFKC)));
        if (!match.matches()) return null;
        String title = strip(match.group(2));
        if (title.isEmpty() || Character.isDigit(title.codePointAt(0)) || !plausibleShortTitle(title)
                || NON_CHAPTER_BOX.matcher(title).find()) return null;
        int number = Integer.parseInt(match.group(1));
        return number > 0 ? new NumberedTitle(number, title) : null;
    }

    private static final Pattern CHAPTER_ORNAMENT = Pattern.compile("^(?:\\p{So}\\uFE0F?[ \\u3000]*){1,3}(?=[0-9])");
    private static final Pattern TRAILING_ELLIPSIS = Pattern.compile("(?:\\.{2,}|…+)$");

    static NumberedTitle numberedChapterLine(String line) {
        if (line.length() > 120) return null;
        String normalized = Normalizer.normalize(line, Normalizer.Form.NFKC);
        normalized = CHAPTER_ORNAMENT.matcher(normalized).replaceFirst("");
        int i = 0;
        while (i < normalized.length() && normalized.charAt(i) >= '0' && normalized.charAt(i) <= '9') i++;
        if (i == 0 || i >= normalized.length() || normalized.charAt(i) != '.') return null;
        NumberedTitle numbered = numberedTitle(TRAILING_ELLIPSIS.matcher(normalized).replaceFirst(""));
        return numbered != null && Character.isLetter(numbered.title.codePointAt(0)) ? numbered : null;
    }

    /** Stable key for adjacent duplicate heading lines with different bracket/spacing styles. */
    static String canonicalHeadingKey(String heading) {
        String normalized = Normalizer.normalize(heading, Normalizer.Form.NFKC).toLowerCase(java.util.Locale.ROOT);
        StringBuilder key = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (isSpace(c) || "[]【】()（）「」『』〔〕".indexOf(c) >= 0) continue;
            key.append(c);
        }
        return key.length() == 0 ? null : key.toString();
    }

    static final class NumberedTitle {
        final int number;
        final String title;
        NumberedTitle(int number, String title) { this.number = number; this.title = title; }
    }

    private static String stripLeadingOrnament(String value) {
        Matcher m = LEADING_ORNAMENT.matcher(value);
        if (!m.find()) return value;
        String rest = strip(value.substring(m.end()));
        return rest.isEmpty() ? value : rest;
    }

    private static String stripLeadingSectionTag(String value) {
        Matcher m = LEADING_SECTION_TAG.matcher(value);
        if (!m.find()) return value;
        String rest = strip(value.substring(m.end()));
        return rest.isEmpty() ? value : rest;
    }

    private static boolean matchesPrefix(Pattern prefix, String value, boolean isolated, boolean tightCjk) {
        Matcher match = prefix.matcher(value);
        if (!match.find()) return false;
        if (prefix == ENGLISH_PREFIX) {
            String number = match.group(1);
            if (number != null && !Character.isDigit(number.charAt(0)) && !VALID_ROMAN.matcher(number).matches()) return false;
        }
        int end = match.end();
        if (end == value.length()) return true;
        int next = value.codePointAt(end);
        if (isBoundary(next)) {
            String tail = strip(value.substring(end));
            while (!tail.isEmpty() && isBoundary(tail.codePointAt(0))) {
                tail = strip(tail.substring(Character.charCount(tail.codePointAt(0))));
            }
            if (tail.isEmpty()) return ".".equals(value.substring(end));
            return hasLetterOrDigit(tail) && !endsUnfinished(tail) && !tail.endsWith(".") && !COMPACT_PROSE.matcher(tail).find();
        }
        // Compact titles like 第十二章归来 have no delimiter. Do not split an ordinary
        // paragraph beginning with a chapter reference unless the line is genuinely isolated.
        String tail = value.substring(end);
        return tightCjk && isolated && Character.isLetter(next) && plausibleShortTitle(tail)
                && !COMPACT_PROSE.matcher(tail).find();
    }

    /** Reject common prose that starts by referring to a chapter, e.g. "第一章讲述了昨天的故事。" */
    static boolean isChapterReferenceProse(String line) {
        if (line == null || line.isEmpty()) return false;
        String value = strip(Normalizer.normalize(line, Normalizer.Form.NFKC));
        Matcher prefix = CJK_PREFIX.matcher(value);
        if (!prefix.find() || prefix.end() >= value.length()) return false;
        String tail = strip(value.substring(prefix.end()));
        return COMPACT_PROSE.matcher(tail).find();
    }

    private static boolean matchesSpecial(Pattern prefix, String value, boolean isolated) {
        Matcher match = prefix.matcher(value);
        if (!match.find()) return false;
        int end = match.end();
        if (end == value.length()) return true;
        boolean numbered = prefix == SPECIAL_CJK && match.groupCount() >= 1 && match.group(1) != null;
        return (isolated || numbered) && isBoundary(value.codePointAt(end))
                && plausibleShortTitle(strip(value.substring(end)));
    }

    private static String unwrapLeadingBracket(String value) {
        char begin = value.charAt(0);
        char close = begin == '[' ? ']' : begin == '(' ? ')' : begin == '【' ? '】'
                : begin == '「' ? '」' : begin == '『' ? '』' : begin == '〔' ? '〕' : '\0';
        if (close == '\0') return value;
        int end = value.indexOf(close, 1);
        if (end < 2) return value;
        if (end == value.length() - 1) return strip(value.substring(1, end));
        int next = value.codePointAt(end + 1);
        String tail = strip(value.substring(end + 1));
        if (!isBoundary(next) && (!Character.isLetter(next) || COMPACT_PROSE.matcher(tail).find())) return value;
        return strip(value.substring(1, end)) + " " + tail;
    }

    private static boolean hasLetterOrDigit(String value) {
        for (int p = 0; p < value.length();) {
            int cp = value.codePointAt(p);
            if (Character.isLetterOrDigit(cp)) return true;
            p += Character.charCount(cp);
        }
        return false;
    }

    private static boolean plausibleShortTitle(String value) {
        int size = value.codePointCount(0, value.length());
        if (size == 0 || size > 55 || endsUnfinished(value) || value.endsWith(".")) return false;
        // Exclude numeric values/versions and link-like rows that are not chapter titles.
        if (value.contains("://")) return false;
        for (int p = 0; p < value.length();) {
            int cp = value.codePointAt(p);
            if (Character.isLetter(cp)) return true;
            p += Character.charCount(cp);
        }
        return false;
    }

    private static boolean endsUnfinished(String value) {
        return "。;；,，、:：-–—".indexOf(value.codePointBefore(value.length())) >= 0;
    }

    private static boolean isBoundary(int cp) {
        return isSpace(cp) || ":：.．、,，-–—·|([【「『〔".indexOf(cp) >= 0;
    }

    private static boolean isSpace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == '\uFEFF';
    }

    private static String strip(String value) {
        int start = 0, end = value.length();
        while (start < end && isSpace(value.codePointAt(start))) start += Character.charCount(value.codePointAt(start));
        while (end > start && isSpace(value.codePointBefore(end))) end -= Character.charCount(value.codePointBefore(end));
        return value.substring(start, end);
    }
}
