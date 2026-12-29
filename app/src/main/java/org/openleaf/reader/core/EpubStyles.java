package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Conservative, dependency-free EPUB CSS reader. Unsupported syntax is discarded.
 * The caller must HTML-escape declarations used in an attribute. Stylesheet output
 * is safe in a style element, and selectors are confined to #epub-content.
 */
public final class EpubStyles {
    public interface Resources {
        /** Resolve an archive-relative URI, preserving its case; null means unavailable. */
        String resolve(String reference, boolean font);
    }

    private static final int SHEET_LIMIT = 512 * 1024;
    private static final int DECL_LIMIT = 16 * 1024;
    private static final int DECL_OUTPUT_LIMIT = 4096;
    private static final int OUTPUT_LIMIT = 1024 * 1024;
    private static final int RULE_LIMIT = 2000;
    private static final String COLORS = " aliceblue antiquewhite aqua aquamarine azure beige bisque black blanchedalmond blue blueviolet brown burlywood cadetblue chartreuse chocolate coral cornflowerblue cornsilk crimson cyan darkblue darkcyan darkgoldenrod darkgray darkgrey darkgreen darkkhaki darkmagenta darkolivegreen darkorange darkorchid darkred darksalmon darkseagreen darkslateblue darkslategray darkslategrey darkturquoise darkviolet deeppink deepskyblue dimgray dimgrey dodgerblue firebrick floralwhite forestgreen fuchsia gainsboro ghostwhite gold goldenrod gray grey green greenyellow honeydew hotpink indianred indigo ivory khaki lavender lavenderblush lawngreen lemonchiffon lightblue lightcoral lightcyan lightgoldenrodyellow lightgray lightgrey lightgreen lightpink lightsalmon lightseagreen lightskyblue lightslategray lightslategrey lightsteelblue lightyellow lime limegreen linen magenta maroon mediumaquamarine mediumblue mediumorchid mediumpurple mediumseagreen mediumslateblue mediumspringgreen mediumturquoise mediumvioletred midnightblue mintcream mistyrose moccasin navajowhite navy oldlace olive olivedrab orange orangered orchid palegoldenrod palegreen paleturquoise palevioletred papayawhip peachpuff peru pink plum powderblue purple rebeccapurple red rosybrown royalblue saddlebrown salmon sandybrown seagreen seashell sienna silver skyblue slateblue slategray slategrey snow springgreen steelblue tan teal thistle tomato turquoise violet wheat white whitesmoke yellow yellowgreen transparent currentcolor ";

    private EpubStyles() { }

    /** At most 512 KiB input, 2000 rules and 1 MiB output; no partial rules emitted. */
    public static String stylesheet(String input, Resources resources) {
        return stylesheet(input, resources, false);
    }

    /** Enable CJK serif fallback for this call only; the legacy entry point leaves it off. */
    public static String stylesheet(String input, Resources resources, boolean cjkSerifFallback) {
        String css = clean(input, SHEET_LIMIT);
        if (css == null) return "";
        Sheet parser = new Sheet(resources, cjkSerifFallback);
        return parser.rules(css, 0, css.length(), 0);
    }

    /**
     * Sanitize a stylesheet and preserve its source media condition. Unsupported non-empty
     * media expressions drop the optional stylesheet instead of applying it unconditionally.
     */
    public static String stylesheetForMedia(String input, Resources resources, String mediaType) {
        return stylesheetForMedia(input, resources, mediaType, false);
    }

    public static String stylesheetForMedia(String input, Resources resources, String mediaType, boolean cjkSerifFallback) {
        if (mediaType == null || mediaType.trim().isEmpty()) return stylesheet(input, resources, cjkSerifFallback);
        String condition = media(mediaType.trim());
        if (condition == null) return "";
        String clean = stylesheet(input, resources, cjkSerifFallback);
        if (clean.isEmpty() || clean.length() + condition.length() + 9 > OUTPUT_LIMIT) return "";
        return "@media " + condition + "{" + clean + "}";
    }


    /** At most 16 KiB input and 4096 characters output. Null resources drops URLs. */
    public static String declarations(String input, Resources resources) {
        return declarations(input, resources, false);
    }

    public static String declarations(String input, Resources resources, boolean cjkSerifFallback) {
        String css = clean(input, DECL_LIMIT);
        return css == null ? "" : declarationsClean(css, resources, false, cjkSerifFallback);
    }

    private static String lower(String s) { return s.toLowerCase(Locale.ROOT); }
    private static boolean oneOf(String value, String options) {
        if (value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) if (space(value.charAt(i))) return false;
        return options.contains(" " + lower(value) + " ");
    }
    private static boolean space(char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n'; }
    private static boolean identStart(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || c >= 128 && Character.isLetter(c); }
    private static boolean identChar(char c) { return identStart(c) || c >= '0' && c <= '9' || c == '-'; }

    /* Comments are replaced by whitespace, never removed across token boundaries. */
    private static String clean(String input, int limit) {
        if (input != null && !input.isEmpty() && input.charAt(0) == '\uFEFF') input = input.substring(1);
        if (input == null || input.length() > limit) return null;
        StringBuilder out = new StringBuilder(input.length());
        char quote = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\\' || c == 127 || c < 32 && !space(c) || c >= 128 && Character.isISOControl(c)) return null;
            if (quote != 0) {
                if (c == quote) quote = 0;
                if (c == '\n' || c == '\r') return null;
                out.append(c);
            } else if (c == '\'' || c == '"') {
                quote = c;
                out.append(c);
            } else if (c == '/' && i + 1 < input.length() && input.charAt(i + 1) == '*') {
                int end = input.indexOf("*/", i + 2);
                if (end < 0) return null;
                out.append(' ');
                i = end + 1;
            } else out.append(c);
        }
        return quote == 0 ? out.toString() : null;
    }

    /** Delimiter at depth zero, with bounded nesting. -1 includes malformed syntax. */
    private static int delimiter(String s, int start, int end, String wanted) {
        char quote = 0;
        int parentheses = 0;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (quote != 0) { if (c == quote) quote = 0; continue; }
            if (c == '\'' || c == '"') { quote = c; continue; }
            if (c == '(') { if (++parentheses > 16) return -1; }
            else if (c == ')') { if (--parentheses < 0) return -1; }
            else if (parentheses == 0 && wanted.indexOf(c) >= 0) return i;
        }
        return parentheses == 0 && quote == 0 ? end : -1;
    }

    private static int closeBlock(String s, int start, int end) {
        int depth = 1;
        char quote = 0;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (quote != 0) { if (c == quote) quote = 0; continue; }
            if (c == '\'' || c == '"') quote = c;
            else if (c == '{') { if (++depth > 32) return -1; }
            else if (c == '}' && --depth == 0) return i;
        }
        return -1;
    }

    private static final class Sheet {
        final Resources resources;
        final boolean cjkSerifFallback;
        int count;
        int emitted;
        Sheet(Resources resources, boolean cjkSerifFallback) {
            this.resources = resources;
            this.cjkSerifFallback = cjkSerifFallback;
        }

        String rules(String css, int start, int end, int depth) {
            StringBuilder out = new StringBuilder();
            int pos = start;
            while (pos < end && count < RULE_LIMIT && emitted < OUTPUT_LIMIT) {
                while (pos < end && space(css.charAt(pos))) pos++;
                if (pos >= end) break;
                int stop = delimiter(css, pos, end, "{;}");
                if (stop < 0 || stop == end || css.charAt(stop) == '}') break;
                String header = css.substring(pos, stop).trim();
                count++;
                if (css.charAt(stop) == ';') { pos = stop + 1; continue; }
                int close = closeBlock(css, stop + 1, end);
                if (close < 0) break;
                String rule = "";
                String h = lower(header);
                if (h.startsWith("@media ") && depth < 4) {
                    String media = media(header.substring(7).trim());
                    if (media != null) {
                        String body = rules(css, stop + 1, close, depth + 1);
                        if (!body.isEmpty()) rule = "@media " + media + "{" + body + "}";
                    }
                } else if (h.equals("@font-face")) {
                    String body = declarationsClean(css.substring(stop + 1, close), resources, true, cjkSerifFallback);
                    if (body.contains("src:") && body.contains("font-family:")) rule = "@font-face{" + body + "}";
                } else if (!h.startsWith("@")) {
                    String selector = selectors(header);
                    if (selector != null) {
                        String body = declarationsClean(css.substring(stop + 1, close), resources, false, cjkSerifFallback);
                        if (!body.isEmpty()) rule = selector + "{" + body + "}";
                    }
                }
                // Nested children have already paid their own output budget.
                int cost = h.startsWith("@media ") ? (rule.isEmpty() ? 0 : rule.indexOf('{') + 2) : rule.length();
                if (!rule.isEmpty() && out.length() + rule.length() <= OUTPUT_LIMIT && emitted + cost <= OUTPUT_LIMIT) {
                    out.append(rule);
                    emitted += cost;
                }
                pos = close + 1;
            }
            return out.toString();
        }
    }

    private static String media(String input) {
        if (input.length() > 512) return null;
        String[] alternatives = lower(input).split(",", -1);
        if (alternatives.length > 8) return null;
        List<String> result = new ArrayList<String>();
        for (String alternative : alternatives) {
            String s = alternative.trim();
            int pos = 0;
            StringBuilder out = new StringBuilder();
            if (s.startsWith("screen") && (s.length() == 6 || space(s.charAt(6)))) { out.append("screen"); pos = 6; }
            else if (s.startsWith("all") && (s.length() == 3 || space(s.charAt(3)))) { out.append("all"); pos = 3; }
            else if (s.startsWith("print") && (s.length() == 5 || space(s.charAt(5)))) { out.append("print"); pos = 5; }
            while (pos < s.length()) {
                while (pos < s.length() && space(s.charAt(pos))) pos++;
                if (pos == s.length()) break;
                if (out.length() > 0) {
                    if (!s.startsWith("and", pos)) return null;
                    pos += 3;
                    while (pos < s.length() && space(s.charAt(pos))) pos++;
                }
                if (pos >= s.length() || s.charAt(pos) != '(') return null;
                int close = s.indexOf(')', pos + 1);
                if (close < 0) return null;
                String condition = s.substring(pos + 1, close).trim();
                int colon = condition.indexOf(':');
                if (colon < 0) return null;
                String name = condition.substring(0, colon).trim();
                String value = condition.substring(colon + 1).trim();
                if (!oneOf(name, " min-width max-width ") || !length(value, false, false, false)) return null;
                if (out.length() > 0) out.append(" and ");
                out.append('(').append(name).append(':').append(value).append(')');
                pos = close + 1;
            }
            if (out.length() == 0) return null;
            result.add(out.toString());
        }
        return join(result, ",");
    }

    private static String selectors(String input) {
        if (input.length() > 2048) return null;
        List<String> out = new ArrayList<String>();
        int pos = 0;
        while (pos < input.length()) {
            int comma = delimiter(input, pos, input.length(), ",");
            if (comma < 0) return null;
            String selector = selector(input.substring(pos, comma).trim());
            if (selector == null || out.size() >= 32) return null;
            out.add("#epub-content " + selector);
            pos = comma + 1;
        }
        return out.isEmpty() || input.endsWith(",") ? null : join(out, ",");
    }

    // The host represents html and body with one content-root element. Collapse only
    // a leading, unqualified html ancestor/parent of body; root qualifiers stay distinct.
    private static int contentRootStart(String s) {
        if (s.length() <= 4 || !s.regionMatches(true, 0, "html", 0, 4)) return 0;
        int pos = 4;
        while (pos < s.length() && space(s.charAt(pos))) pos++;
        boolean descendant = pos > 4;
        if (pos < s.length() && s.charAt(pos) == '>') {
            pos++;
            while (pos < s.length() && space(s.charAt(pos))) pos++;
        } else if (!descendant) return 0;
        int end = pos + 4;
        if (end > s.length() || !s.regionMatches(true, pos, "body", 0, 4)) return 0;
        return end == s.length() || !identChar(s.charAt(end)) ? pos : 0;
    }

    private static String selector(String s) {
        if (s.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        int pos = contentRootStart(s);
        boolean needCompound = true;
        while (pos < s.length()) {
            int start = pos;
            while (pos < s.length() && space(s.charAt(pos))) pos++;
            if (pos == s.length()) break;
            char c = s.charAt(pos);
            if (!needCompound) {
                if (c == '>' || c == '+' || c == '~') { out.append(c); pos++; }
                else if (pos > start) out.append(' ');
                else return null;
                needCompound = true;
                continue;
            }
            if (c == '*') { out.append(c); pos++; }
            else if (identStart(c)) {
                int end = pos + 1;
                while (end < s.length() && identChar(s.charAt(end))) end++;
                String tag = s.substring(pos, end);
                out.append(oneOf(tag, " html body ") ? ".epub-body" : tag);
                pos = end;
            }
            boolean any = pos > start && out.length() > 0 && !space(s.charAt(pos - 1));
            // A compound can begin with a class, id or permitted pseudo.
            int suffixStart = pos;
            while (pos < s.length()) {
                c = s.charAt(pos);
                if (c == '.' || c == '#') {
                    int end = identifierEnd(s, pos + 1);
                    if (end < 0) return null;
                    out.append(s, pos, end); pos = end;
                } else if (c == ':') {
                    int begin = pos++;
                    boolean twice = pos < s.length() && s.charAt(pos) == ':';
                    if (twice) pos++;
                    int end = identifierEnd(s, pos);
                    if (end < 0) return null;
                    String name = lower(s.substring(pos, end));
                    pos = end;
                    if (twice) {
                        if (!oneOf(name, " before after first-letter first-line ")) return null;
                    } else if (oneOf(name, " nth-child nth-last-child nth-of-type ")) {
                        if (pos >= s.length() || s.charAt(pos) != '(') return null;
                        int close = s.indexOf(')', pos + 1);
                        if (close < 0) return null;
                        String nth = lower(s.substring(pos + 1, close)).replace(" ", "");
                        if (nth.length() > 32 || !nth.matches("(?:odd|even|[+-]?[0-9]{1,4}|[+-]?[0-9]{0,4}n(?:[+-][0-9]{1,4})?)")) return null;
                        out.append(':').append(name).append('(').append(nth).append(')');
                        pos = close + 1; continue;
                    } else if (name.equals("not")) {
                        if (pos >= s.length() || s.charAt(pos) != '(') return null;
                        int close = s.indexOf(')', pos + 1);
                        if (close < 0) return null;
                        String argument = s.substring(pos + 1, close).trim();
                        // Only one compound; no nested pseudo, lists, or combinators.
                        if (!argument.matches("(?:[\\p{L}_][\\p{L}\\p{N}_-]*|\\*)?(?:[.#][\\p{L}_-][\\p{L}\\p{N}_-]*)*" ) || argument.isEmpty()) return null;
                        String scopedArgument = selector(argument);
                        if (scopedArgument == null) return null;
                        out.append(":not(").append(scopedArgument).append(')');
                        pos = close + 1; continue;
                    } else if (!oneOf(name, " first-child last-child only-child first-of-type last-of-type only-of-type empty before after first-letter first-line ")) return null;
                    out.append(s, begin, end);
                } else break;
            }
            if (!any && suffixStart == pos) return null;
            needCompound = false;
        }
        return needCompound ? null : out.toString();
    }

    private static int identifierEnd(String s, int pos) {
        if (pos >= s.length() || !(identStart(s.charAt(pos)) || s.charAt(pos) == '-')) return -1;
        int end = pos + 1;
        while (end < s.length() && identChar(s.charAt(end))) end++;
        return end;
    }

    private static String declarationsClean(String css, Resources resources, boolean fontFace, boolean cjkSerifFallback) {
        if (css.length() > DECL_LIMIT) return "";
        StringBuilder out = new StringBuilder();
        int pos = 0;
        while (pos < css.length()) {
            int end = delimiter(css, pos, css.length(), ";");
            if (end < 0) break;
            String declaration = css.substring(pos, end).trim();
            int colon = declaration.indexOf(':');
            if (colon > 0 && declaration.length() <= DECL_OUTPUT_LIMIT) {
                String property = lower(declaration.substring(0, colon).trim());
                if (property.equals("duokan-text-indent")) property = "text-indent";
                String value = declaration.substring(colon + 1).trim();
                int important = lower(value).lastIndexOf('!');
                if (important >= 0 && lower(value.substring(important)).matches("!\\s*important")) value = value.substring(0, important).trim();
                if (property.matches("[a-z-]{1,40}") && safeValueChars(value)) {
                    String safe = value(property, value, resources, fontFace, cjkSerifFallback);
                    if (safe != null && !safe.isEmpty() && out.length() + property.length() + safe.length() + 2 <= DECL_OUTPUT_LIMIT) {
                        out.append(property).append(':').append(safe).append(';');
                    }
                }
            }
            pos = end + 1;
        }
        return out.toString();
    }

    private static boolean safeValueChars(String value) {
        if (value.isEmpty() || value.length() > DECL_OUTPUT_LIMIT) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '<' || c == '>' || c == '\\' || c == '{' || c == '}' || c == '!' || c == '@' || c == '&' || c == 127 || c < 32 && !space(c)) return false;
        }
        return true;
    }

    /* Tokens retain quoted family names and function bodies; only known functions
       are accepted by the property-specific grammars below. */
    private static List<String> tokens(String s) {
        List<String> result = new ArrayList<String>();
        int pos = 0;
        while (pos < s.length()) {
            if (result.size() >= 128) return null;
            char c = s.charAt(pos);
            if (space(c)) { pos++; continue; }
            int start = pos;
            if (c == ',' || c == '/') { result.add(String.valueOf(c)); pos++; continue; }
            if (c == '\'' || c == '"') {
                int end = s.indexOf(c, pos + 1);
                if (end < 0) return null;
                pos = end + 1;
            } else {
                while (pos < s.length() && !space(s.charAt(pos)) && s.charAt(pos) != ',' && s.charAt(pos) != '/' && s.charAt(pos) != '(') pos++;
                if (pos < s.length() && s.charAt(pos) == '(') {
                    int end = functionEnd(s, pos + 1);
                    if (end < 0) return null;
                    pos = end + 1;
                }
                if (pos == start) return null;
            }
            result.add(s.substring(start, pos));
        }
        return result;
    }

    private static int functionEnd(String s, int start) {
        char quote = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) { if (c == quote) quote = 0; }
            else if (c == '\'' || c == '"') quote = c;
            else if (c == '(') return -1; // No supported value grammar needs nested functions.
            else if (c == ')') return i;
        }
        return -1;
    }

    private static String value(String property, String value, Resources resources, boolean fontFace, boolean cjkSerifFallback) {
        String v = lower(value);
        if (fontFace) {
            if (property.equals("src")) return fontSources(value, resources);
            if (!oneOf(property, " font-family font-weight font-style font-display ")) return null;
        }
        List<String> t = tokens(value);
        if (t == null || t.isEmpty()) return null;
        if (property.equals("font-family")) {
            if (!family(value)) return null;
            return cjkSerifFallback && !fontFace ? cjkSerifFamily(value) : value;
        }
        if (property.equals("font-weight")) return oneOf(v, " normal bold bolder lighter 100 200 300 400 500 600 700 800 900 ") ? v : null;
        if (property.equals("font-style")) return oneOf(v, " normal italic oblique ") ? v : null;
        if (property.equals("font-display") && fontFace) return oneOf(v, " auto block swap fallback optional ") ? v : null;
        if (fontFace) return null;
        if (oneOf(property, " color background-color ")) return color(value) ? value : null;
        if (property.equals("background") || property.equals("background-image")) return background(t, resources, property.equals("background-image"));
        if (oneOf(property, " background-repeat ")) return allWords(t, " repeat repeat-x repeat-y no-repeat space round ", 2) ? v : null;
        if (oneOf(property, " background-position background-position-x background-position-y ")) return positions(t, 4) ? v : null;
        if (property.equals("background-size")) return oneOf(v, " cover contain ") || lengths(t, 1, 2, false, true, true) ? v : null;
        if (oneOf(property, " background-origin background-clip box-sizing ")) return oneOf(v, " border-box padding-box content-box ") ? v : null;
        if (property.equals("background-attachment")) return oneOf(v, " scroll fixed ") ? v : null;
        if (property.equals("position")) return oneOf(v, " static relative absolute ") ? v : null;
        if (property.equals("display")) return oneOf(v, " block inline inline-block none flex inline-flex table table-row table-cell list-item ") ? v : null;
        if (property.equals("z-index")) return v.equals("auto") || integer(v, -1000, 1000) ? v : null;
        if (property.equals("opacity")) return number(v, 0, 1) ? v : null;
        if (oneOf(property, " width height min-width min-height max-width max-height ")) return length(v, false, true, true) || v.equals("none") && property.startsWith("max-") ? v : null;
        if (oneOf(property, " top right bottom left ")) return length(v, true, true, true) ? v : null;
        if (property.equals("margin")) return lengths(t, 1, 4, true, true, true) ? v : null;
        if (property.equals("padding")) return lengths(t, 1, 4, false, false, true) ? v : null;
        if (oneOf(property, " margin-top margin-right margin-bottom margin-left text-indent ")) return length(v, true, !property.equals("text-indent"), true) ? v : null;
        if (oneOf(property, " padding-top padding-right padding-bottom padding-left ")) return length(v, false, false, true) ? v : null;
        if (property.equals("font-size")) return length(v, false, false, false) || oneOf(v, " xx-small x-small small medium large x-large xx-large smaller larger ") ? v : null;
        if (property.equals("line-height")) return v.equals("normal") || number(v, 0, 20) || length(v, false, false, false) ? v : null;
        if (oneOf(property, " letter-spacing word-spacing ")) return v.equals("normal") || length(v, true, false, false) ? v : null;
        if (property.equals("text-align")) return oneOf(v, " left right center justify start end ") ? v : null;
        if (property.equals("vertical-align")) return length(v, true, false, false) || oneOf(v, " baseline sub super top text-top middle bottom text-bottom ") ? v : null;
        if (property.equals("text-decoration") || property.equals("text-decoration-line")) return allWords(t, " none underline overline line-through ", 3) ? v : null;
        if (property.equals("text-decoration-color")) return color(value) ? value : null;
        if (property.equals("text-decoration-style")) return oneOf(v, " solid double dotted dashed wavy ") ? v : null;
        if (property.equals("text-transform")) return oneOf(v, " none capitalize uppercase lowercase ") ? v : null;
        if (property.equals("white-space")) return oneOf(v, " normal nowrap pre pre-wrap pre-line break-spaces ") ? v : null;
        if (property.equals("float")) return oneOf(v, " none left right ") ? v : null;
        if (property.equals("clear")) return oneOf(v, " none left right both ") ? v : null;
        if (oneOf(property, " page-break-inside break-inside ")) return oneOf(v, " auto avoid avoid-page avoid-column ") ? v : null;
        if (oneOf(property, " page-break-before page-break-after break-before break-after ")) return oneOf(v, " auto avoid always left right page column avoid-page ") ? v : null;
        if (property.equals("overflow") || property.equals("overflow-x") || property.equals("overflow-y")) return oneOf(v, " visible hidden clip auto ") ? v : null;
        if (property.equals("object-fit")) return oneOf(v, " fill contain cover none scale-down ") ? v : null;
        if (property.equals("object-position")) return positions(t, 4) ? v : null;
        if (property.equals("content")) return oneOf(v, " none normal ") || t.size() == 1 && quoted(value) && safeString(value, 128) ? value : null;
        if (property.equals("border-image")) return borderImage(t, resources);
        if (property.equals("border-image-source")) return t.size() != 1 ? null : v.equals("none") ? v : resource(t.get(0), resources, false);
        if (property.equals("border-image-slice")) return borderImageSlice(t) ? v : null;
        if (property.equals("border-image-width")) return borderImageWidths(t, false) ? v : null;
        if (property.equals("border-image-outset")) return borderImageWidths(t, true) ? v : null;
        if (property.equals("border-image-repeat")) return allWords(t, " stretch repeat round space ", 2) ? v : null;
        if (property.equals("border-radius") || property.matches("border-(?:top|bottom)-(?:left|right)-radius")) return radii(t) ? v : null;
        if (property.equals("border") || property.matches("border-(?:top|right|bottom|left)")) {
            if (t.size() > 3) return null;
            boolean width = false, style = false, color = false;
            for (String token : t) {
                if (!width && borderWidth(token)) width = true;
                else if (!style && borderStyle(token)) style = true;
                else if (!color && color(token)) color = true;
                else return null;
            }
            return value;
        }
        if (property.matches("border(?:-(?:top|right|bottom|left))?-(?:width|style|color)")) {
            if (t.size() > (property.startsWith("border-width") || property.startsWith("border-style") || property.startsWith("border-color") ? 4 : 1)) return null;
            for (String token : t) if (!(property.endsWith("width") ? borderWidth(token) : property.endsWith("style") ? borderStyle(token) : color(token))) return null;
            return value;
        }
        if (property.equals("border-collapse")) return oneOf(v, " collapse separate ") ? v : null;
        if (property.equals("border-spacing")) return lengths(t, 1, 2, false, false, false) ? v : null;
        if (property.equals("box-shadow") || property.equals("text-shadow")) return shadow(t, property.equals("box-shadow")) ? value : null;
        if (property.equals("flex-direction")) return oneOf(v, " row row-reverse column column-reverse ") ? v : null;
        if (property.equals("flex-wrap")) return oneOf(v, " nowrap wrap wrap-reverse ") ? v : null;
        if (property.equals("justify-content")) return oneOf(v, " normal start end center flex-start flex-end space-between space-around space-evenly ") ? v : null;
        if (property.equals("align-items") || property.equals("align-self")) return oneOf(v, " auto normal stretch start end center flex-start flex-end baseline ") ? v : null;
        if (property.equals("gap") || property.equals("row-gap") || property.equals("column-gap")) return lengths(t, 1, 2, false, false, true) ? v : null;
        if (property.equals("flex-grow") || property.equals("flex-shrink")) return number(v, 0, 100) ? v : null;
        return null;
    }

    private static boolean quoted(String s) { return s.length() >= 2 && (s.charAt(0) == '\'' || s.charAt(0) == '"') && s.charAt(s.length() - 1) == s.charAt(0); }
    private static boolean safeString(String s, int max) {
        if (s.length() > max || !quoted(s)) return false;
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (!(Character.isLetterOrDigit(c) || space(c) || " .,_-".indexOf(c) >= 0)) return false;
        }
        return true;
    }
    private static boolean family(String value) {
        if (value.length() > 512) return false;
        List<String> t = tokens(value);
        if (t == null) return false;
        boolean needName = true;
        boolean quotedFamily = false;
        for (String token : t) {
            if (token.equals(",")) {
                if (needName) return false;
                needName = true; quotedFamily = false;
            } else {
                if (quotedFamily) return false;
                if (quoted(token)) {
                    if (!needName || !safeString(token, 256)) return false;
                    quotedFamily = true;
                } else if (!token.matches("[\\p{L}_-][\\p{L}\\p{N}_-]{0,127}")) return false;
                needName = false;
            }
        }
        return !needName;
    }
    /* Inspect whole, validated families; tokenizing on spaces loses multiword font intent. */
    private static String cjkSerifFamily(String value) {
        boolean serif = false;
        int start = 0;
        while (start < value.length()) {
            int end = delimiter(value, start, value.length(), ",");
            if (end < 0) return value;
            String family = value.substring(start, end).trim();
            if (end == value.length()) {
                if (!serif || !family.equalsIgnoreCase("sans-serif")) return value;
                int nameStart = start;
                while (nameStart < end && space(value.charAt(nameStart))) nameStart++;
                return value.substring(0, nameStart) + "serif";
            }
            boolean named = quoted(family);
            String name = lower(named ? family.substring(1, family.length() - 1) : family).trim().replaceAll("\\s+", " ");
            if (name.contains("黑") || name.contains("苹方") || name.contains("蘋方")
                    || name.contains("等线") || name.contains("等線")
                    || name.startsWith("microsoft yahei") || name.startsWith("microsoft ya hei")
                    || name.startsWith("microsoft jhenghei") || name.startsWith("noto sans")
                    || name.startsWith("source han sans")
                    || oneOf(name, " simhei stheiti heiti pingfang dengxian xihei microsoftyahei dk-heiti dk-xiheiti ")
                    || !named && name.equals("sans-serif")) return value;
            if (name.contains("宋") || name.contains("明体") || name.contains("明體") || name.contains("楷")
                    || oneOf(name, " simsun nsimsun simsun-extb fangsong fangsong_gb2312 stfangsong stsong kaiti kaiti_gb2312 stkaiti mingliu pmingliu songti dk-songti dk-fangsong dk-kaiti llgt 明朝 ")
                    || name.startsWith("noto serif cjk") || name.startsWith("source han serif")) serif = true;
            start = end + 1;
        }
        return value;
    }
    private static boolean number(String s, double min, double max) {
        if (s.length() > 18 || !s.matches("[+-]?(?:[0-9]{1,7}(?:\\.[0-9]{1,6})?|\\.[0-9]{1,6})")) return false;
        try { double n = Double.parseDouble(s); return n >= min && n <= max; }
        catch (NumberFormatException ex) { return false; }
    }
    private static boolean integer(String s, int min, int max) { return s.matches("-?[0-9]{1,5}") && number(s, min, max); }
    private static boolean length(String raw, boolean negative, boolean auto, boolean viewport) {
        String s = lower(raw);
        if (auto && s.equals("auto")) return true;
        int unit = s.length();
        while (unit > 0 && (s.charAt(unit - 1) >= 'a' && s.charAt(unit - 1) <= 'z' || s.charAt(unit - 1) == '%')) unit--;
        String suffix = s.substring(unit);
        String amount = s.substring(0, unit);
        if (suffix.isEmpty()) return number(amount, 0, 0);
        if (!oneOf(suffix, " px pt em rem % ") && !(viewport && oneOf(suffix, " vw vh vmin vmax "))) return false;
        double max = oneOf(suffix, " px pt ") ? 10000 : 1000;
        return number(amount, negative ? -max : 0, max);
    }
    private static boolean lengths(List<String> t, int min, int max, boolean negative, boolean auto, boolean viewport) {
        if (t.size() < min || t.size() > max) return false;
        for (String token : t) if (!length(token, negative, auto, viewport)) return false;
        return true;
    }
    private static boolean allWords(List<String> t, String words, int max) {
        if (t.isEmpty() || t.size() > max) return false;
        for (String token : t) if (!oneOf(token, words)) return false;
        return true;
    }
    private static boolean positions(List<String> t, int max) {
        if (t.isEmpty() || t.size() > max) return false;
        for (String token : t) if (!oneOf(token, " left right top bottom center ") && !length(token, true, false, true)) return false;
        return true;
    }
    private static String borderImage(List<String> tokens, Resources resources) {
        List<String> out = new ArrayList<String>();
        List<String> geometry = new ArrayList<String>();
        boolean source = false;
        int repeats = 0;
        for (String token : tokens) {
            String v = lower(token);
            if (v.equals("none") || v.startsWith("url(")) {
                if (source) return null;
                String image = v.equals("none") ? v : resource(token, resources, false);
                if (image == null) return null;
                source = true;
                out.add(image);
            } else if (oneOf(v, " stretch repeat round space ")) {
                if (++repeats > 2) return null;
                out.add(v);
            } else {
                geometry.add(v);
                out.add(v);
            }
        }
        if (!geometry.isEmpty()) {
            int first = geometry.indexOf("/");
            if (first < 0) {
                if (!borderImageSlice(geometry)) return null;
            } else {
                if (!borderImageSlice(geometry.subList(0, first))) return null;
                List<String> rest = geometry.subList(first + 1, geometry.size());
                int second = rest.indexOf("/");
                if (second < 0) {
                    if (!borderImageWidths(rest, false)) return null;
                } else {
                    if (second > 0 && !borderImageWidths(rest.subList(0, second), false)) return null;
                    if (!borderImageWidths(rest.subList(second + 1, rest.size()), true)) return null;
                }
            }
        }
        return source || repeats > 0 || !geometry.isEmpty() ? join(out, " ") : null;
    }
    private static boolean borderImageSlice(List<String> tokens) {
        int values = 0;
        boolean fill = false;
        for (String token : tokens) {
            if (token.equals("fill")) {
                if (fill) return false;
                fill = true;
            } else {
                boolean percent = token.endsWith("%");
                String amount = percent ? token.substring(0, token.length() - 1) : token;
                if (!number(amount, 0, percent ? 100 : 10000) || ++values > 4) return false;
            }
        }
        return values > 0;
    }
    private static boolean borderImageWidths(List<String> tokens, boolean outset) {
        if (tokens.isEmpty() || tokens.size() > 4) return false;
        for (String token : tokens) {
            if (number(token, 0, 10000)) continue;
            if (!length(token, false, !outset, true) || outset && token.endsWith("%")) return false;
        }
        return true;
    }
    private static boolean borderWidth(String s) { return oneOf(s, " thin medium thick ") || length(s, false, false, false) && !s.endsWith("%"); }
    private static boolean borderStyle(String s) { return oneOf(s, " none hidden dotted dashed solid double groove ridge inset outset "); }
    private static boolean radii(List<String> t) {
        int before = 0, after = 0;
        boolean slash = false;
        for (String token : t) {
            if (token.equals("/")) { if (slash || before == 0) return false; slash = true; }
            else { if (!length(token, false, false, false)) return false; if (slash) after++; else before++; }
        }
        return before > 0 && before <= 4 && (!slash || after > 0 && after <= 4);
    }
    private static boolean color(String s) {
        String v = lower(s);
        if (oneOf(v, COLORS) || v.matches("#(?:[0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})")) return true;
        int open = v.indexOf('(');
        if (open < 0 || !v.endsWith(")")) return false;
        String function = v.substring(0, open);
        if (!oneOf(function, " rgb rgba hsl hsla ")) return false;
        String body = v.substring(open + 1, v.length() - 1).trim();
        if (body.length() > 128) return false;
        String[] parts = body.contains(",") ? body.split("\\s*,\\s*", -1) : body.replace("/", " / ").split("\\s+");
        boolean alpha = function.endsWith("a");
        int values = 0;
        for (String part : parts) {
            if (part.equals("/")) { if (values != 3) return false; alpha = true; continue; }
            boolean percent = part.endsWith("%");
            String n = percent ? part.substring(0, part.length() - 1) : part;
            if (n.endsWith("deg") && function.startsWith("hsl") && values == 0) n = n.substring(0, n.length() - 3);
            double max = percent ? 100 : values == 3 ? 1 : function.startsWith("rgb") ? 255 : values == 0 ? 360 : 100;
            if (!number(n, 0, max)) return false;
            if (function.startsWith("hsl") && values > 0 && values < 3 && !percent) return false;
            values++;
        }
        return values == (alpha ? 4 : 3);
    }
    private static String background(List<String> t, Resources resources, boolean imageOnly) {
        List<String> out = new ArrayList<String>();
        for (String token : t) {
            String v = lower(token);
            if (v.startsWith("url(")) {
                String resolved = resource(token, resources, false);
                if (resolved == null) return null;
                out.add(resolved);
            } else if (imageOnly) {
                if (!v.equals("none") && !v.equals(",")) return null;
                out.add(v);
            } else {
                if (!(color(token) || length(token, true, false, true) || oneOf(v, " none repeat repeat-x repeat-y no-repeat space round left right top bottom center cover contain auto scroll border-box padding-box content-box / , "))) return null;
                out.add(token);
            }
        }
        return join(out, " ");
    }
    private static String resource(String token, Resources resources, boolean font) {
        if (resources == null || !lower(token).startsWith("url(") || !token.endsWith(")")) return null;
        String ref = token.substring(4, token.length() - 1).trim();
        if (quoted(ref)) ref = ref.substring(1, ref.length() - 1);
        else for (int i = 0; i < ref.length(); i++) if (space(ref.charAt(i)) || "\"'()".indexOf(ref.charAt(i)) >= 0) return null;
        if (ref.isEmpty() || ref.length() > 2048 || ref.startsWith("/") || ref.indexOf(':') >= 0 || ref.indexOf('?') >= 0 || ref.indexOf('#') >= 0) return null;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c < 32 || c == 127 || "<>\\\"'(){};".indexOf(c) >= 0) return null;
        }
        final String result;
        try { result = resources.resolve(ref, font); }
        catch (RuntimeException ex) { return null; }
        String prefix = font ? "font/" : "image/";
        if (result == null || !result.matches(prefix + "[0-9]{1,8}")) return null;
        return "url(\"" + result + "\")";
    }
    private static String fontSources(String value, Resources resources) {
        List<String> t = tokens(value);
        if (t == null) return null;
        List<String> out = new ArrayList<String>();
        boolean expectUrl = true;
        boolean format = false;
        for (String token : t) {
            if (expectUrl) {
                String uri = resource(token, resources, true);
                if (uri == null) return null;
                out.add(uri); expectUrl = false; format = false;
            } else if (token.equals(",")) { out.add(","); expectUrl = true; }
            else if (!format && fontFormat(token)) { out.add(token); format = true; }
            else return null;
        }
        return expectUrl ? null : join(out, " ");
    }
    private static boolean fontFormat(String token) {
        String s = lower(token);
        if (!s.startsWith("format(") || !s.endsWith(")")) return false;
        String argument = s.substring(7, s.length() - 1).trim();
        return quoted(argument) && oneOf(argument.substring(1, argument.length() - 1), " truetype opentype woff woff2 ");
    }
    private static boolean shadow(List<String> tokens, boolean box) {
        if (tokens.size() == 1 && lower(tokens.get(0)).equals("none")) return true;
        int lengths = 0, colors = 0;
        boolean inset = false;
        for (String token : tokens) {
            if (token.equals(",")) { if (lengths < 2) return false; lengths = 0; colors = 0; inset = false; }
            else if (length(token, true, false, false) && !token.endsWith("%")) { if (++lengths > (box ? 4 : 3)) return false; }
            else if (color(token)) { if (++colors > 1) return false; }
            else if (box && lower(token).equals("inset") && !inset) inset = true;
            else return false;
        }
        return lengths >= 2;
    }
    private static String join(List<String> parts, String separator) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) { if (out.length() > 0) out.append(separator); out.append(part); }
        return out.toString();
    }
}
