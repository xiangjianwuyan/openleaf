package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.CancellationSignal;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import okhttp3.Cookie;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;

/** A separately persisted, opt-in Venera source library. Imported JSON source packs are untouched. */
final class VeneraSources {
    private static final int SCRIPT_LIMIT = 512 * 1024;
    private static final int MAX_SOURCES = 32;
    private static final Object WRITE_LOCK = new Object();
    private final SharedPreferences prefs;

    VeneraSources(Context context) {
        prefs = context.getSharedPreferences("venera_sources", Context.MODE_PRIVATE);
    }

    JSONArray list() throws Exception {
        JSONArray result = new JSONArray();
        for (String id : new TreeSet<>(prefs.getStringSet("installed", Collections.emptySet()))) {
            result.put(descriptor(id, load(id)));
        }
        return result;
    }

    static JSONArray catalog(String url, CancellationSignal signal) throws Exception {
        String normalized = VeneraHttp.catalogUrl(url);
        VeneraHttp.Result downloaded = VeneraHttp.fetchArtifact(normalized == null ? url : normalized, 256 * 1024, signal);
        JSONArray raw;
        try { raw = new JSONArray(new String(downloaded.body, StandardCharsets.UTF_8)); }
        catch (org.json.JSONException error) { throw new IOException("该网址没有返回 Venera 来源目录（需要 JSON 数组）", error); }
        if (raw.length() > 300) throw new IOException("Venera 目录超过 300 项");
        JSONArray result = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject entry = raw.getJSONObject(i);
            String key = field(entry, "key", 128);
            if (!seen.add(key)) continue;
            String name = field(entry, "name", 128);
            String link = entry.optString("url").trim();
            if (link.isEmpty()) link = field(entry, "fileName", 512);
            HttpUrl script = VeneraHttp.checked(java.net.URI.create(downloaded.url).resolve(link).toString());
            if (!script.encodedPath().toLowerCase(Locale.ROOT).endsWith(".js")) continue;
            result.put(new JSONObject().put("key", key).put("name", name).put("url", script.toString()));
        }
        if (result.length() == 0) throw new IOException("Venera 目录没有可安装的 JavaScript 来源");
        return result;
    }

    JSONObject install(String raw, CancellationSignal signal) throws Exception {
        HttpUrl url = VeneraHttp.checked(raw);
        if (!url.encodedPath().toLowerCase(Locale.ROOT).endsWith(".js"))
            throw new IOException("请选择目录中的一项，或填写 HTTPS .js 脚本地址");
        VeneraHttp.Result response = VeneraHttp.fetchArtifact(url.toString(), SCRIPT_LIMIT, signal);
        String script = new String(response.body, StandardCharsets.UTF_8);
        if (script.startsWith("\ufeff")) script = script.substring(1);
        // Describe does not get network, cookies or state privileges; installation does not run source.init().
        JSONObject info = VeneraSandbox.call(script, "describe", new JSONArray(), message -> {
            throw new IOException("来源初始化前不可访问外部服务");
        }, signal);
        String key = field(info, "key", 128);
        field(info, "name", 128);
        if (!info.optBoolean("hasSearch")) throw new IOException("此脚本不提供可用的漫画搜索接口");
        String id = "venera-" + hex(MessageDigest.getInstance("SHA-256")
                .digest((url.toString() + "\n" + key).getBytes(StandardCharsets.UTF_8))).substring(0, 32);
        JSONObject saved = new JSONObject().put("name", info.getString("name")).put("key", key)
                .put("url", url.toString()).put("version", info.optString("version")).put("script", script);
        synchronized (WRITE_LOCK) {
            Set<String> all = new HashSet<>(prefs.getStringSet("installed", Collections.emptySet()));
            if (!all.contains(id) && all.size() >= MAX_SOURCES) throw new IOException("最多安装 32 个 Venera 来源");
            all.add(id);
            if (!prefs.edit().putString(id, saved.toString()).putStringSet("installed", all).commit())
                throw new IOException("无法保存来源");
        }
        return descriptor(id, saved);
    }

    void remove(String id) throws IOException {
        requireId(id);
        synchronized (WRITE_LOCK) {
            Set<String> all = new HashSet<>(prefs.getStringSet("installed", Collections.emptySet()));
            all.remove(id);
            if (!prefs.edit().remove(id).remove(id + ".data").putStringSet("installed", all).commit())
                throw new IOException("无法移除来源");
        }
    }

    Session session(String id, CancellationSignal signal) throws Exception {
        return new Session(id, load(id).getString("script"), signal);
    }

    private JSONObject load(String id) throws Exception {
        requireId(id);
        String raw = prefs.getString(id, null);
        if (raw == null) throw new IOException("来源已移除或未安装");
        return new JSONObject(raw);
    }

    private static void requireId(String id) throws IOException {
        if (id == null || !id.matches("venera-[0-9a-f]{32}")) throw new IOException("Venera 来源编号无效");
    }

    private static JSONObject descriptor(String id, JSONObject raw) throws Exception {
        return new JSONObject().put("id", id).put("name", raw.getString("name"))
                .put("engine", "venera").put("url", raw.getString("url"));
    }

    static String field(JSONObject item, String key, int max) throws IOException {
        Object value = item.opt(key);
        if (!(value instanceof String)) throw new IOException("来源字段无效：" + key);
        String text = ((String) value).trim();
        if (text.isEmpty() || text.length() > max) throw new IOException("来源字段为空或过长：" + key);
        return text;
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return out.toString();
    }

    final class Session {
        private final String id, script;
        private final CancellationSignal signal;
        private final List<Cookie> cookies = new ArrayList<>();
        private int requestCount;

        Session(String id, String script, CancellationSignal signal) {
            this.id = id; this.script = script; this.signal = signal;
        }

        JSONObject call(String op, Object... values) throws Exception {
            requestCount = 0;
            JSONArray args = new JSONArray();
            for (Object value : values) args.put(value);
            return VeneraSandbox.call(script, op, args, this::host, signal);
        }

        private Object host(JSONObject message) throws Exception {
            signal.throwIfCanceled();
            switch (message.getString("method")) {
                case "http": {
                    if (++requestCount > 12) throw new IOException("来源脚本网络请求过多");
                    boolean binary = message.optBoolean("bytes");
                    int limit = binary && !"fetch".equals(message.optString("responseType")) ? 512 * 1024 : MediaSourceClient.MAX_JSON;
                    VeneraHttp.Result result = request(field(message, "url", 8192), message.optString("http_method", "GET"),
                            message.optJSONObject("headers"), message.opt("data"), limit);
                    JSONObject h = new JSONObject();
                    for (String name : result.headers.names()) h.put(name.toLowerCase(Locale.ROOT), String.join(", ", result.headers.values(name)));
                    return new JSONObject().put("status", result.status).put("headers", h).put("base64", binary)
                            .put("body", binary ? Base64.encodeToString(result.body, Base64.NO_WRAP) : new String(result.body, StandardCharsets.UTF_8));
                }
                case "cookie": return cookieOperation(message);
                case "load_setting": return JSONObject.NULL;
                case "isLogged": return false;
                case "load_data": case "save_data": case "delete_data": return dataOperation(message);
                default: throw new IOException("当前版本不支持此来源能力：" + message.optString("method"));
            }
        }

        byte[] image(String url, String work, String chapter, int limit) throws Exception {
            JSONObject config = chapter == null ? call("thumbnailConfig", url)
                    : call("imageConfig", url, work, "@whole".equals(chapter) ? JSONObject.NULL : chapter);
            String address = config.optString("url", url), method = config.optString("method", "GET");
            VeneraHttp.Result result;
            try {
                result = request(address, method, config.optJSONObject("headers"), config.opt("data"), limit);
            } catch (java.net.SocketException | java.io.InterruptedIOException temporary) {
                signal.throwIfCanceled();
                if (!"GET".equalsIgnoreCase(method)) throw temporary;
                // A CDN connection may reset mid-page. Retry this read once, not the whole chapter.
                result = request(address, method, config.optJSONObject("headers"), config.opt("data"), limit);
            }
            if (result.status < 200 || result.status >= 300 || result.body.length == 0)
                throw new IOException("来源图片加载失败：HTTP " + result.status);
            return result.body;
        }

        private VeneraHttp.Result request(String address, String method, JSONObject supplied, Object data, int limit) throws Exception {
            HttpUrl url = VeneraHttp.checked(address);
            Headers.Builder headers = new Headers.Builder().add("User-Agent", "OpenLeaf/" + BuildConfig.VERSION_NAME);
            if (supplied != null) for (Iterator<String> keys = supplied.keys(); keys.hasNext();) {
                String key = keys.next();
                headers.set(key, supplied.getString(key));
            }
            if (headers.get("Cookie") == null) {
                List<String> parts = new ArrayList<>();
                for (Cookie c : cookies) if (c.expiresAt() > System.currentTimeMillis() && c.matches(url)) parts.add(c.name() + "=" + c.value());
                if (!parts.isEmpty()) headers.set("Cookie", String.join("; ", parts));
            }
            byte[] body = null;
            if (data instanceof JSONObject && ((JSONObject) data).has("__olBase64")) {
                String encoded = ((JSONObject) data).getString("__olBase64");
                if (encoded.length() > 700000) throw new IOException("来源请求内容过大");
                body = Base64.decode(encoded, Base64.DEFAULT);
            } else if (data instanceof JSONObject && ((JSONObject) data).has("__olBytes")) {
                JSONArray raw = ((JSONObject) data).getJSONArray("__olBytes");
                if (raw.length() > 512 * 1024) throw new IOException("来源请求内容过大");
                body = new byte[raw.length()];
                for (int i = 0; i < raw.length(); i++) body[i] = (byte) raw.getInt(i);
            } else if (data != null && data != JSONObject.NULL) body = data.toString().getBytes(StandardCharsets.UTF_8);
            VeneraHttp.Result result = VeneraHttp.fetch(url.toString(), method, headers.build(), body, limit, signal);
            for (Cookie cookie : Cookie.parseAll(VeneraHttp.checked(result.url), result.headers)) remember(cookie);
            return result;
        }

        private Object cookieOperation(JSONObject message) throws Exception {
            HttpUrl url = VeneraHttp.checked(field(message, "url", 8192));
            switch (message.getString("function")) {
                case "get": {
                    JSONArray result = new JSONArray();
                    for (Cookie c : cookies) if (c.matches(url) && c.expiresAt() > System.currentTimeMillis())
                        result.put(new JSONObject().put("name", c.name()).put("value", c.value()).put("domain", c.domain()));
                    return result;
                }
                case "delete": cookies.removeIf(c -> c.matches(url)); break;
                case "set": {
                    JSONArray supplied = message.getJSONArray("cookies");
                    if (supplied.length() > 32) throw new IOException("来源 Cookie 过多");
                    for (int i = 0; i < supplied.length(); i++) {
                        JSONObject c = supplied.getJSONObject(i);
                        String name = field(c, "name", 128), value = c.getString("value");
                        if (value.length() > 2048 || name.contains("=") || name.contains(";") || value.contains(";"))
                            throw new IOException("来源 Cookie 无效");
                        Cookie parsed = Cookie.parse(url, name + "=" + value + "; Secure; Path=/");
                        if (parsed != null) remember(parsed);
                    }
                    break;
                }
                default: throw new IOException("不支持的来源 Cookie 操作");
            }
            return JSONObject.NULL;
        }

        private void remember(Cookie cookie) {
            cookies.removeIf(c -> c.name().equals(cookie.name()) && c.domain().equals(cookie.domain()) && c.path().equals(cookie.path()));
            if (cookies.size() < 32 && cookie.toString().length() < 4096) cookies.add(cookie);
        }

        private Object dataOperation(JSONObject message) throws Exception {
            String key = field(message, "data_key", 128);
            String slot = id + ".data";
            synchronized (WRITE_LOCK) {
                if (!prefs.contains(id)) throw new IOException("来源已被移除");
                JSONObject state = new JSONObject(prefs.getString(slot, "{}"));
                switch (message.getString("method")) {
                    case "load_data": return state.opt(key);
                    case "save_data": state.put(key, message.opt("data")); break;
                    case "delete_data": state.remove(key); break;
                    default: throw new IOException("不支持的来源存储操作");
                }
                String encoded = state.toString();
                if (encoded.getBytes(StandardCharsets.UTF_8).length > 64 * 1024) throw new IOException("来源存储已达上限");
                if (!prefs.edit().putString(slot, encoded).commit()) throw new IOException("来源存储写入失败");
                return JSONObject.NULL;
            }
        }
    }
}
