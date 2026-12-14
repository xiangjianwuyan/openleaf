package org.openleaf.reader.core;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 命名配色方案的单键持久化（纯 JVM，无 Android 依赖）。
 *
 * <p>一条方案 = 名称 + 10 个 {@link TypographyIntent} 档位值 + 主题档 + 自定义背景/字色。
 * 序列化用控制字符分隔、名称用 URL 转义，坏记录一律跳过且不抛异常；旧版本没有该键时
 * 解码结果为空列表，排版行为逐字沿用原路径。写入端最多保留 8 条，超出由调用方提示。</p>
 */
public final class ThemeSchemeStore {
    public static final String KEY = "theme_schemes_v1";
    public static final int MAX_SCHEMES = 8;
    public static final int VALUE_COUNT = 10;
    public static final int MAX_NAME_CHARS = 24;

    private static final char FIELD = '\u001F';
    private static final char RECORD = '\u001E';
    private static final int FIELD_COUNT = 1 + VALUE_COUNT + 3;

    private ThemeSchemeStore() { }

    public static final class Scheme {
        public final String name;
        public final int[] values;
        public final int theme;
        public final int bg;
        public final int ink;

        public Scheme(String name, int[] values, int theme, int bg, int ink) {
            this.name = name;
            this.values = values;
            this.theme = theme;
            this.bg = bg;
            this.ink = ink;
        }
    }

    /** 名称归一化：去掉首尾空白与控制字符，最长 24 字；空名返回 null。 */
    public static String cleanName(String raw) {
        if (raw == null) return null;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length() && out.length() < MAX_NAME_CHARS; i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7f || c == FIELD || c == RECORD) continue;
            out.append(c);
        }
        String name = out.toString().trim();
        return name.isEmpty() ? null : name;
    }

    public static Scheme create(String rawName, int[] values, int theme, int bg, int ink) {
        String name = cleanName(rawName);
        if (name == null || values == null || values.length < VALUE_COUNT) return null;
        int[] copy = new int[VALUE_COUNT];
        System.arraycopy(values, 0, copy, 0, VALUE_COUNT);
        return new Scheme(name, copy, theme, bg, ink);
    }

    public static String encode(List<Scheme> schemes) {
        if (schemes == null || schemes.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int count = Math.min(MAX_SCHEMES, schemes.size());
        for (int i = 0; i < count; i++) {
            Scheme scheme = schemes.get(i);
            if (scheme == null || scheme.name == null || scheme.values == null
                    || scheme.values.length < VALUE_COUNT) continue;
            if (out.length() > 0) out.append(RECORD);
            out.append(escape(scheme.name)).append(FIELD);
            for (int value : scheme.values) out.append(value).append(FIELD);
            out.append(scheme.theme).append(FIELD);
            out.append(Integer.toUnsignedString(scheme.bg)).append(FIELD);
            out.append(Integer.toUnsignedString(scheme.ink));
        }
        return out.toString();
    }

    /** 解码永不抛异常；字段数/数值不对的记录整条跳过，避免部分写入污染方案列表。 */
    public static List<Scheme> decode(String raw) {
        List<Scheme> result = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return result;
        String[] records = raw.split(String.valueOf(RECORD), -1);
        for (String record : records) {
            if (record.isEmpty()) continue;
            String[] parts = record.split(String.valueOf(FIELD), -1);
            if (parts.length != FIELD_COUNT) continue;
            String name = unescape(parts[0]);
            if (name == null) continue;
            int[] values = new int[VALUE_COUNT];
            boolean valid = true;
            for (int i = 0; i < VALUE_COUNT; i++) {
                int parsed = parse(parts[i + 1]);
                if (parsed == Integer.MIN_VALUE) { valid = false; break; }
                values[i] = parsed;
            }
            if (!valid) continue;
            int theme = parse(parts[VALUE_COUNT + 1]);
            long bg = parseLong(parts[VALUE_COUNT + 2]);
            long ink = parseLong(parts[VALUE_COUNT + 3]);
            if (theme == Integer.MIN_VALUE || bg < 0 || bg > 0xFFFFFFFFL
                    || ink < 0 || ink > 0xFFFFFFFFL) continue;
            result.add(new Scheme(name, values, theme, (int) bg, (int) ink));
            if (result.size() >= MAX_SCHEMES) break;
        }
        return Collections.unmodifiableList(result);
    }

    /** 同名覆盖，否则追加；超过上限时原样返回（调用方据此提示用户）。 */
    public static List<Scheme> upsert(String raw, Scheme scheme) {
        List<Scheme> current = new ArrayList<>(decode(raw));
        if (scheme == null || scheme.name == null) return Collections.unmodifiableList(current);
        for (int i = 0; i < current.size(); i++) {
            if (scheme.name.equals(current.get(i).name)) {
                current.set(i, scheme);
                return Collections.unmodifiableList(current);
            }
        }
        if (current.size() >= MAX_SCHEMES) return Collections.unmodifiableList(current);
        current.add(scheme);
        return Collections.unmodifiableList(current);
    }

    public static List<Scheme> remove(String raw, String name) {
        List<Scheme> current = new ArrayList<>(decode(raw));
        if (name != null) {
            for (int i = current.size() - 1; i >= 0; i--) {
                if (name.equals(current.get(i).name)) current.remove(i);
            }
        }
        return Collections.unmodifiableList(current);
    }

    public static Scheme find(String raw, String name) {
        for (Scheme scheme : decode(raw)) {
            if (scheme.name.equals(name)) return scheme;
        }
        return null;
    }

    private static String escape(String name) {
        try { return URLEncoder.encode(name, StandardCharsets.UTF_8.name()); }
        catch (UnsupportedEncodingException impossible) { return name.replace(FIELD, '_').replace(RECORD, '_'); }
    }

    private static String unescape(String encoded) {
        try {
            String name = URLDecoder.decode(encoded, StandardCharsets.UTF_8.name());
            return cleanName(name);
        } catch (Exception invalid) { return null; }
    }

    private static int parse(String text) {
        try {
            long value = Long.parseLong(text);
            return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (int) value : Integer.MIN_VALUE;
        } catch (NumberFormatException invalid) { return Integer.MIN_VALUE; }
    }

    private static long parseLong(String text) {
        try { return Long.parseLong(text); }
        catch (NumberFormatException invalid) { return -1L; }
    }
}
