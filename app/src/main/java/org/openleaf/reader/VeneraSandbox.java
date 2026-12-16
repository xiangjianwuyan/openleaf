package org.openleaf.reader;

import android.os.CancellationSignal;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Per-operation isolate. Only the supplied host can perform networking or persist plugin data. */
final class VeneraSandbox {
    interface Host { Object invoke(JSONObject message) throws Exception; }

    private static final Pattern SOURCE = Pattern.compile("\\bclass\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s+extends\\s+ComicSource\\b");
    private static final Pattern SAFE_PSEUDO = Pattern.compile(":(?:nth-child|nth-last-child|first-child|last-child|only-child|empty|not|has|contains|containsOwn|root)(?![A-Za-z0-9_-])");
    private static final Pattern REGEX_ATTRIBUTE = Pattern.compile("~\\s*=");
    private static final Set<String> OPERATIONS = new HashSet<>(Arrays.asList("describe", "search", "detail", "pages", "imageConfig", "thumbnailConfig", "exploreList", "explore"));
    private static final Set<String> HOST_METHODS = new HashSet<>(Arrays.asList("http", "cookie", "load_data", "save_data", "delete_data", "load_setting", "isLogged"));
    private static final int MAX_SCRIPT = 512 * 1024;
    private static final int MAX_HTML = 2 * 1024 * 1024;
    private static final int MAX_NODES = 18000;
    private static final int MAX_REPLY = 4 * 1024 * 1024;

    private VeneraSandbox() { }

    private static final class Native {
        static { System.loadLibrary("openleafvenera"); }
        static void ensureLoaded() { }
    }

    private static native byte[] execute(byte[] script, Bridge bridge) throws IOException;

    static JSONObject call(String script, String operation, JSONArray args, Host host,
            CancellationSignal signal) throws Exception {
        if (signal != null) signal.throwIfCanceled();
        if (!OPERATIONS.contains(operation)) throw new IOException("不支持的 Venera 操作");
        if (script == null || script.length() > MAX_SCRIPT || script.getBytes(StandardCharsets.UTF_8).length > MAX_SCRIPT)
            throw new IOException("Venera 脚本超过 512 KiB");
        Matcher match = SOURCE.matcher(script);
        if (!match.find()) throw new IOException("未找到继承 ComicSource 的 Venera 来源类");
        String input = args == null ? "[]" : args.toString();
        if (input.length() > 64 * 1024) throw new IOException("Venera 操作参数过长");
        String source = BOOTSTRAP + "\n;__olRun(async () => {\n" + script + "\n;return new " + match.group(1)
                + "();\n}," + JSONObject.quote(operation) + "," + input + ");";
        Native.ensureLoaded();
        byte[] output;
        try {
            output = execute(source.getBytes(StandardCharsets.UTF_8), new Bridge(host, signal));
        } finally {
            if (signal != null) signal.throwIfCanceled();
        }
        if (output == null) throw new IOException("Venera 引擎没有返回结果");
        JSONObject envelope = new JSONObject(new String(output, StandardCharsets.UTF_8));
        if (envelope.has("error")) throw new IOException(envelope.getString("error"));
        return envelope.getJSONObject("result");
    }

    private static final class Bridge {
        final Host host;
        final CancellationSignal signal;
        final ArrayList<Node> html = new ArrayList<>();
        final IdentityHashMap<Node, Integer> handles = new IdentityHashMap<>();
        long parsedChars;

        Bridge(Host host, CancellationSignal signal) { this.host = host; this.signal = signal; }
        @SuppressWarnings("unused") // JNI
        public boolean cancelled() { return signal != null && signal.isCanceled(); }
        @SuppressWarnings("unused") // JNI
        public byte[] dispatch(byte[] request) {
            try {
                JSONObject message = new JSONObject(new String(request, StandardCharsets.UTF_8));
                String method = message.getString("method");
                Object value;
                if ("html".equals(method)) value = html(message);
                else if ("convert".equals(method)) value = convert(message);
                else if (HOST_METHODS.contains(method) && host != null) value = host.invoke(message);
                else throw new IOException("Venera 不支持宿主操作：" + method);
                byte[] encoded = new JSONObject().put("value", value == null ? JSONObject.NULL : value)
                        .toString().getBytes(StandardCharsets.UTF_8);
                if (encoded.length > MAX_REPLY) throw new IOException("Venera 宿主响应过大");
                return encoded;
            } catch (Exception error) {
                String text = error.getMessage();
                if (text == null || text.isEmpty()) text = error.getClass().getSimpleName();
                return ("{\"error\":" + JSONObject.quote(text.substring(0, Math.min(1500, text.length()))) + "}")
                        .getBytes(StandardCharsets.UTF_8);
            }
        }

        private Object handle(Node node) throws IOException {
            if (node == null) return JSONObject.NULL;
            Integer existing = handles.get(node);
            if (existing != null) return existing;
            if (html.size() >= MAX_NODES) throw new IOException("Venera HTML 节点上限");
            int id = html.size();
            html.add(node);
            handles.put(node, id);
            return id;
        }

        private JSONArray handles(Iterable<? extends Node> nodes) throws IOException {
            JSONArray out = new JSONArray();
            for (Node node : nodes) out.put(handle(node));
            return out;
        }

        private Object html(JSONObject message) throws Exception {
            String method = message.getString("function");
            if ("parse".equals(method)) {
                String text = message.getString("data");
                parsedChars += text.length();
                if (parsedChars > MAX_HTML) throw new IOException("Venera HTML 超过解析预算");
                return handle(Jsoup.parse(text));
            }
            int id = message.getInt("key");
            if (id < 0 || id >= html.size()) throw new IOException("无效的 Venera HTML 节点");
            Node node = html.get(id);
            Element elem = node instanceof Element ? (Element) node : null;
            String query = message.optString("query", "");
            // jsoup supports Java regex selectors: don't let them bypass the JS deadline.
            // CSS escapes can express selector names indirectly, so exclude them too.
            if (query.length() > 256 || query.indexOf('\\') >= 0
                    || SAFE_PSEUDO.matcher(query).replaceAll("").indexOf(':') >= 0
                    || REGEX_ATTRIBUTE.matcher(query).find()) {
                throw new IOException("Venera CSS 选择器超出安全子集");
            }
            switch (method) {
                case "querySelector": return elem != null ? handle(elem.selectFirst(query)) : JSONObject.NULL;
                case "querySelectorAll": return elem != null ? handles(elem.select(query)) : new JSONArray();
                case "getElementById": return elem != null ? handle(elem.getElementById(message.getString("id"))) : JSONObject.NULL;
                case "getText": return elem != null ? elem.text() : node instanceof TextNode ? ((TextNode) node).getWholeText() : "";
                case "getAttributes": {
                    JSONObject out = new JSONObject();
                    for (org.jsoup.nodes.Attribute entry : node.attributes()) out.put(entry.getKey(), entry.getValue());
                    return out;
                }
                case "getChildren": return elem != null ? handles(elem.children()) : new JSONArray();
                case "getNodes": return handles(node.childNodes());
                case "getInnerHTML": return elem != null ? elem.html() : "";
                case "getParent": return handle(node.parent());
                case "getClassNames": return elem != null ? new JSONArray(elem.classNames()) : new JSONArray();
                case "getId": return elem != null ? elem.id() : "";
                case "getLocalName": return node.nodeName();
                case "getPreviousSibling": return elem != null ? handle(elem.previousElementSibling()) : JSONObject.NULL;
                case "getNextSibling": return elem != null ? handle(elem.nextElementSibling()) : JSONObject.NULL;
                case "node_type": return elem != null ? ("#document".equals(node.nodeName()) ? "document" : "element")
                        : node instanceof TextNode ? "text" : "#comment".equals(node.nodeName()) ? "comment" : "unknown";
                case "node_toElement": return elem != null ? id : JSONObject.NULL;
                default: throw new IOException("Venera 不支持 HTML 操作：" + method);
            }
        }
    }

    private static byte[] bytes(Object value) throws Exception {
        if (!(value instanceof JSONObject)) throw new IOException("Venera 转换需要字节数组");
        JSONObject obj = (JSONObject) value;
        if (obj.has("__olBase64")) return Base64.decode(obj.getString("__olBase64"), Base64.DEFAULT);
        JSONArray a = obj.getJSONArray("__olBytes");
        if (a.length() > 1024 * 1024) throw new IOException("Venera 字节数组过大");
        byte[] out = new byte[a.length()];
        for (int i = 0; i < out.length; i++) out[i] = (byte) a.getInt(i);
        return out;
    }

    private static Object binary(byte[] data) throws Exception {
        return new JSONObject().put("__olBase64", Base64.encodeToString(data, Base64.NO_WRAP));
    }

    private static String digestName(String value) throws IOException {
        switch (value.toLowerCase(Locale.ROOT)) {
            case "md5": return "MD5";
            case "sha1": return "SHA-1";
            case "sha256": return "SHA-256";
            case "sha512": return "SHA-512";
            default: throw new IOException("Venera 不支持的哈希类型");
        }
    }

    private static Object convert(JSONObject msg) throws Exception {
        String type = msg.getString("type");
        Object value = msg.get("value");
        boolean encode = msg.optBoolean("isEncode");
        switch (type) {
            case "utf8": case "gbk": {
                Charset cs = "utf8".equals(type) ? StandardCharsets.UTF_8 : Charset.forName("GBK");
                return encode ? binary(msg.getString("value").getBytes(cs)) : new String(bytes(value), cs);
            }
            case "base64": return encode ? Base64.encodeToString(bytes(value), Base64.NO_WRAP)
                    : binary(Base64.decode(msg.getString("value"), Base64.DEFAULT));
            case "md5": case "sha1": case "sha256": case "sha512":
                return binary(MessageDigest.getInstance(digestName(type)).digest(bytes(value)));
            case "hmac": {
                String algorithm = "Hmac" + digestName(msg.getString("hash")).replace("-", "");
                Mac mac = Mac.getInstance(algorithm);
                mac.init(new SecretKeySpec(bytes(msg.get("key")), algorithm));
                byte[] out = mac.doFinal(bytes(value));
                if (!msg.optBoolean("isString")) return binary(out);
                StringBuilder hex = new StringBuilder(out.length * 2);
                for (byte b : out) hex.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
                return hex.toString();
            }
            case "aes-ecb": case "aes-cbc": {
                String mode = type.endsWith("ecb") ? "ECB" : "CBC";
                Cipher cipher = Cipher.getInstance("AES/" + mode + "/NoPadding");
                SecretKeySpec key = new SecretKeySpec(bytes(msg.get("key")), "AES");
                if ("ECB".equals(mode)) cipher.init(Cipher.DECRYPT_MODE, key);
                else cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(bytes(msg.get("iv"))));
                return binary(cipher.doFinal(bytes(value)));
            }
            default: throw new IOException("Venera 不支持转换操作：" + type);
        }
    }

    // Compatibility subset implemented from the source API's data contract, not the upstream runtime.
    private static final String BOOTSTRAP = """
        'use strict';
        const __olRun = (() => {
          const call = globalThis.__olHost;
          delete globalThis.__olHost;
          const stringify = JSON.stringify.bind(JSON), parse = JSON.parse.bind(JSON);
          const binary = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
          function unpack(s) {
            s = s.replace(/=+$/, '');
            const out = new Uint8Array(Math.floor(s.length * 6 / 8));
            let acc = 0, bits = 0, i = 0;
            for (const c of s) {
              const n = binary.indexOf(c);
              if (n < 0) throw new Error('Invalid base64');
              acc = (acc << 6) | n; bits += 6;
              if (bits >= 8) { bits -= 8; out[i++] = (acc >>> bits) & 255; }
            }
            return out.buffer;
          }
          function pack(v) {
            const data = v instanceof ArrayBuffer ? new Uint8Array(v) : new Uint8Array(v.buffer, v.byteOffset, v.byteLength);
            let s = '';
            for (let i = 0; i < data.length; i += 3) {
              const n = (data[i] << 16) | ((data[i+1] || 0) << 8) | (data[i+2] || 0);
              s += binary[n >>> 18] + binary[(n >>> 12) & 63] + (i+1 < data.length ? binary[(n >>> 6) & 63] : '=') + (i+2 < data.length ? binary[n & 63] : '=');
            }
            return s;
          }
          function host(message) {
            const reply = parse(call(stringify(message, (_, v) => v instanceof ArrayBuffer || ArrayBuffer.isView(v) ? {__olBase64:pack(v)} : v)),
              (_, v) => v && typeof v.__olBase64 === 'string' ? unpack(v.__olBase64)
                : v && Array.isArray(v.__olBytes) ? Uint8Array.from(v.__olBytes).buffer : v);
            if (reply.error != null) throw new Error(String(reply.error));
            return reply.value;
          }
          const request = async (http_method,url,headers,data,bytes=false,responseType) => {
            const r = host({method:'http',http_method,url,headers,data,bytes,responseType});
            if (!r || r.error) throw new Error(r?.error || 'Network returned no response');
            if (bytes && r.base64 === true) r.body = unpack(r.body);
            return r;
          };
          const network = {sendRequest:request, fetchBytes:(m,u,h,d)=>request(m,u,h,d,true)};
          for (const m of ['get','post','put','patch','delete','head']) network[m] = (u,h,d)=>request(m.toUpperCase(),u,h,d);
          for (const [name,fn] of Object.entries({setCookies:'set',getCookies:'get',deleteCookies:'delete'}))
            network[name] = (url,cookies)=>host({method:'cookie',function:fn,url,cookies});
          const source = class ComicSource {
            loadData(data_key) { return host({method:'load_data',key:this.key,data_key}); }
            saveData(data_key,data) { return host({method:'save_data',key:this.key,data_key,data}); }
            deleteData(data_key) { return host({method:'delete_data',key:this.key,data_key}); }
            loadSetting(setting_key) { return host({method:'load_setting',key:this.key,setting_key}) ?? this.settings?.[setting_key]?.default; }
            get isLogged() { return host({method:'isLogged',key:this.key}) === true; }
            translate(key) { return this.translation?.[APP.locale]?.[key] ?? key; }
          };
          source.sources = {};
          class HtmlNode {
            constructor(key) { this.key = key; }
            _send(fn,args={}) { return host({method:'html',function:fn,key:this.key,...args}); }
            get text() { return this._send('getText'); }
            get type() { return this._send('node_type'); }
            toElement() { return element(this._send('node_toElement')); }
          }
          const element = key => key == null ? null : new HtmlElement(key);
          class HtmlElement extends HtmlNode {
            get attributes() { return this._send('getAttributes'); }
            get children() { return this._send('getChildren').map(element); }
            get nodes() { return this._send('getNodes').map(k=>new HtmlNode(k)); }
            get innerHTML() { return this._send('getInnerHTML'); }
            get parent() { return element(this._send('getParent')); }
            get classNames() { return this._send('getClassNames'); }
            get id() { return this._send('getId'); }
            get localName() { return this._send('getLocalName'); }
            get previousSibling() { return element(this._send('getPreviousSibling')); }
            get nextSibling() { return element(this._send('getNextSibling')); }
            querySelector(query) { return element(this._send('querySelector',{query})); }
            querySelectorAll(query) { return this._send('querySelectorAll',{query}).map(element); }
          }
          class HtmlDocument extends HtmlElement {
            constructor(data) { super(host({method:'html',function:'parse',data})); }
            getElementById(id) { return element(this._send('getElementById',{id})); }
            dispose() { /* Handles are scoped exclusively to this operation. */ }
          }
          function convert(type,value,isEncode,rest={}) { return host({method:'convert',type,value,isEncode,...rest}); }
          const Convert = {
            encodeUtf8:v=>convert('utf8',v,true),decodeUtf8:v=>convert('utf8',v,false),
            encodeGbk:v=>convert('gbk',v,true),decodeGbk:v=>convert('gbk',v,false),
            encodeBase64:v=>convert('base64',v,true),decodeBase64:v=>convert('base64',v,false),
            md5:v=>convert('md5',v,true), sha1:v=>convert('sha1',v,true),
            sha256:v=>convert('sha256',v,true), sha512:v=>convert('sha512',v,true),
            hmac:(key,value,hash)=>convert('hmac',value,true,{key,hash}),
            hmacString:(key,value,hash)=>convert('hmac',value,true,{key,hash,isString:true}),
            decryptAesEcb:(value,key)=>convert('aes-ecb',value,false,{key}),
            decryptAesCbc:(value,key,iv)=>convert('aes-cbc',value,false,{key,iv})
          };
          // The browser-shaped surface still uses the same bounded native HTTP host.
          async function fetchSource(url, options = {}) {
            if (typeof url !== 'string' || url.length > 8192 || !url) throw new TypeError('Invalid fetch URL');
            if (!options || typeof options !== 'object') throw new TypeError('Invalid fetch options');
            const method = String(options.method ?? 'GET').toUpperCase();
            const body = options.body;
            if (body != null && ((method === 'GET' || method === 'HEAD') ||
                (typeof body !== 'string' && !(body instanceof ArrayBuffer) && !ArrayBuffer.isView(body)))) {
              throw new TypeError('Unsupported fetch request body');
            }
            const fields = Object.create(null);
            const headers = options.headers;
            if (headers != null) {
              if (typeof headers !== 'object') throw new TypeError('Invalid fetch headers');
              const entries = Array.isArray(headers) ? headers : Object.entries(headers);
              if (entries.length > 48) throw new TypeError('Too many fetch headers');
              for (const entry of entries) {
                if (!Array.isArray(entry) || entry.length !== 2) throw new TypeError('Invalid fetch header');
                const k = String(entry[0]), v = String(entry[1]);
                if (k.length > 128 || v.length > 4096) throw new TypeError('Fetch header is too large');
                fields[k] = v;
              }
            }
            // A browser would escape spaces in a URL (MangaDex builds titles this way).
            // Preserve existing percent escapes and leave origin validation to native HTTP.
            const response = await request(method, url.replace(/ /g, '%20'), fields, body, true, 'fetch');
            const status = Number(response.status);
            if (!(response.body instanceof ArrayBuffer)) throw new TypeError('Fetch host returned no bytes');
            const responseFields = Object.create(null);
            for (const [key,value] of Object.entries(response.headers ?? {})) responseFields[key.toLowerCase()] = String(value);
            const data = response.body;
            let used = false;
            function consume() {
              if (used) throw new TypeError('Response body already consumed');
              used = true;
              return data;
            }
            const text = async () => Convert.decodeUtf8(consume()).replace(/^\\uFEFF/, '');
            return Object.freeze({status, ok: status >= 200 && status < 300,
              get bodyUsed() { return used; },
              headers: Object.freeze({get:(key)=>responseFields[String(key).toLowerCase()] ?? null,
                has:(key)=>Object.hasOwn(responseFields,String(key).toLowerCase()),
                entries:()=>Object.entries(responseFields)[Symbol.iterator](),
                [Symbol.iterator]:()=>Object.entries(responseFields)[Symbol.iterator]()}),
              text, json:async()=>parse(await text()), arrayBuffer:async()=>consume()
            });
          }
          function record(fields) { Object.assign(this, fields); }
          const APP = Object.freeze({version:'1.4.0',locale:'zh_CN',platform:'android'});
          Object.assign(globalThis, {
            ComicSource:source, Comic:record, ComicDetails:record, Comment:record, ImageLoadingConfig:record,
            Network:network, fetch:fetchSource, Cookie:record, HtmlDocument,HtmlElement,HtmlNode,Convert,APP,appVersion:APP.version,
            console:Object.freeze({log(){},info(){},warn(){},error(){},debug(){}}),
            randomInt:(a,b)=>Math.floor(a+Math.random()*(b-a)),randomDouble:(a,b)=>a+Math.random()*(b-a),
            createUuid:()=> 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g,c=>((Math.random()*16|0)&(c==='x'?15:3)|(c==='x'?0:8)).toString(16)),
            compute:async (f,...args)=>f(...args)
          });
          const str = (v, n=4096) => v == null ? '' : String(v).slice(0,n);
          const item = v => {
            const o = {id:str(v.id,1000),title:str(v.title,500),subtitle:str(v.subtitle??v.subTitle,500),cover:str(v.cover)};
            // Optional display fields: only forwarded when the source actually supplies them.
            const author = v.author ?? v.artist;
            if (author != null) o.author = str(author,200);
            const desc = v.description ?? v.desc;
            if (desc != null) o.description = str(desc,2000);
            const words = v.words ?? v.wordCount ?? v.chapterCount;
            if (words != null) o.words = str(words,40);
            const tags = v.tags ?? v.categories ?? v.category;
            if (Array.isArray(tags)) o.tags = tags.slice(0,12).map(t=>str(typeof t==='string'?t:t?.title??t?.name,40)).filter(Boolean);
            else if (typeof tags === 'string' && tags) o.tags = [str(tags,40)];
            return o;
          };
          const chapters = (value, title) => {
            const out = [];
            function visit(links, group='', depth=0) {
              if (!links || typeof links !== 'object' || depth > 1) return;
              // Venera sources use both object dictionaries and Maps (including nested Maps).
              // Map entries are chapter data; own properties can carry unrelated update metadata.
              const entries = links instanceof Map ? links.entries() : Object.entries(links);
              for (const [id,v] of entries) {
                if (out.length >= 2000) throw new Error('章节超过上限');
                if (v && typeof v === 'object') {
                  if (typeof v.title === 'string' && v.id != null) out.push({id:str(v.id,1000),title:str(v.title,500),group});
                  else visit(v,str(id,500),depth+1);
                } else if (v != null) out.push({id:str(id,1000),title:str(v,500),group});
              }
            }
            visit(value);
            if (!out.length) out.push({id:'@whole',title,group:''});
            return out;
          };
          const defaults = conf => (Array.isArray(conf?.optionList) ? conf.optionList : []).map(o=>{
            const first = o.options?.[0];
            return o.default ?? first?.value ?? (typeof first==='string' ? first.split('-')[0] : '');
          });
          const finish = async (src,op,a) => {
            if (!(src instanceof source) || !src.key || !src.name) throw new Error('漫画来源缺少名称或标识');
            if (op === 'describe') return {name:str(src.name,100),key:str(src.key,100),version:str(src.version,40),url:str(src.url),hasSearch:typeof src.search?.load==='function',hasExplore:Array.isArray(src.explore)&&src.explore.length>0};
            source.sources[src.key] = src;
            if (typeof src.init === 'function') await src.init();
            if (op === 'exploreList') {
              const list = Array.isArray(src.explore) ? src.explore : [];
              const parts = [];
              for (let i = 0; i < list.length && parts.length < 64; i++) {
                const part = list[i];
                if (!part || typeof part.load !== 'function') continue;
                parts.push({index:i, title:str(part.title ?? part.name ?? ('分区 ' + (i + 1)),100), type:str(part.type ?? '',40)});
              }
              return {parts};
            }
            if (op === 'explore') {
              const list = Array.isArray(src.explore) ? src.explore : [];
              const part = list[a[0]];
              if (!part || typeof part.load !== 'function') throw new Error('该来源没有这个分区');
              const page = Math.max(1, Number(a[1]) || 1);
              // Single-page partitions declare load() with no parameters and ignore the page argument.
              const r = part.load.length === 0 ? await part.load() : await part.load(page);
              const entries = Array.isArray(r) ? r : r?.comics ?? r?.items;
              if (!Array.isArray(entries)) throw new Error('来源未返回漫画列表');
              return {items:entries.slice(0,500).filter(Boolean).map(item).filter(i=>i.title&&i.id),maxPage:Math.max(1,Math.min(10000,Number(r?.maxPage)||1))};
            }
            if (op === 'search') {
              if (typeof src.search?.load !== 'function') throw new Error('该来源不支持关键词搜索');
              const r = await src.search.load(a[0],Array.isArray(a[2])?a[2]:defaults(src.search),a[1]??1);
              const entries = Array.isArray(r) ? r : r?.comics ?? r?.items;
              if (!Array.isArray(entries)) throw new Error('来源未返回漫画列表');
              const result = {items:entries.slice(0,500).filter(Boolean).map(item).filter(i=>i.title&&i.id)};
              const maxPage = typeof r.maxPage === 'string' ? Number(r.maxPage) : r.maxPage;
              if (Number.isSafeInteger(maxPage) && maxPage > 0) result.maxPage = Math.min(10000,maxPage);
              return result;
            }
            if (op === 'detail') {
              if (typeof src.comic?.loadInfo !== 'function') throw new Error('该来源不支持漫画详情');
              const r = await src.comic.loadInfo(a[0]);
              if (!r?.title) throw new Error('来源未返回漫画详情');
              const title = str(r.title,500);
              return {title,description:str(r.description,16000),cover:str(r.cover),chapters:chapters(r.chapters,title)};
            }
            if (op === 'pages') {
              const load = src.comic?.loadEp;
              if (typeof load !== 'function') throw new Error('该来源不支持章节图片');
              const r = await load.call(src.comic,a[0],a[1] === '@whole' ? null : a[1]);
              const images = Array.isArray(r) ? r : r?.images ?? r?.pages;
              if (!Array.isArray(images) || !images.length || images.length > 2000) throw new Error('章节图片数量无效');
              const pages = images.map(i=>str(typeof i==='string' ? i : i?.url));
              if (pages.some(i=>!i)) throw new Error('章节含无效图片地址');
              return {pages};
            }
            const loader = op === 'thumbnailConfig' ? src.comic?.onThumbnailLoad : src.comic?.onImageLoad;
            const params = op === 'imageConfig' && a[2] === '@whole' ? [a[0],a[1],null] : a;
            const r = typeof loader === 'function' ? await loader.apply(src.comic,params) : null;
            if (r?.onResponse || r?.modifyImage || r?.onLoadFailed) throw new Error('该来源要求暂不支持的图片处理回调');
            const url = typeof r === 'string' ? r : r?.url;
            const headers = {};
            if (r?.headers && typeof r.headers === 'object')
              for (const [k,v] of Object.entries(r.headers).slice(0,48)) if (k!=='__proto__') headers[str(k,128)] = str(v,4096);
            return {url:str(url || a[0]),method:str(r?.method || 'GET',20),headers,data:r?.data ?? null};
          };
          return async (make,op,a) => {
            try { globalThis.__olResult = stringify({result:await finish(await make(),op,a)}); }
            catch (e) { globalThis.__olResult = stringify({error:str(e?.message ?? e,1500)}); }
          };
        })();
        """;
}
