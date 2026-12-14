package org.openleaf.reader;

import android.os.CancellationSignal;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs under Android app_process so both JNI and Java host shims are exercised. */
public final class SandboxSmoke {
    private static final String FIXTURE = """
        class Fixture extends ComicSource {
          name='配套测试 🎉'; key='fixture'; version='1.0';
          settings={language:{default:'中文'}};
          search={load:async (query, options, page)=>{
            const response=await Network.get('https://example.org');
            const parsed=new HtmlDocument(response.body);
            const decoded=Convert.decodeUtf8(Convert.encodeUtf8(query));
            const bytes=await Network.fetchBytes('GET','https://example.org/binary');
            const resp=await fetch('https://example.org/fetch?q=有 空格', {method:'post', headers:[['X-Foo','bar']],body:Convert.encodeUtf8(query)});
            if (!resp.ok || resp.status!==201 || resp.headers.get('CONTENT-TYPE')!=='application/json' || resp.bodyUsed)
              throw new Error('bad fetch response metadata');
            if ((await resp.json()).data!=='测试' || !resp.bodyUsed) throw new Error('bad fetch JSON');
            let reused=false;try{await resp.text();}catch{reused=true;}
            if (!reused) throw new Error('fetch can reuse body');
            const bad=await fetch('https://example.org/missing');
            if (bad.ok || bad.status!==404 || await bad.text()!=='缺失') throw new Error('bad fetch status/text');
            const bin=await fetch('https://example.org/binary');
            if (new Uint8Array(await bin.arrayBuffer())[1]!==255) throw new Error('bad fetch bytes');
            return {comics:[new Comic({id:'1',title:parsed.querySelector('ul > li:nth-child(2)').text + decoded,
              subTitle:this.loadSetting('language') + new Uint8Array(bytes.body)[1] + ':' + options[0]})],maxPage:page+1};
          }};
          comic={loadInfo:async ()=>new ComicDetails({title:'详情',chapters:null}),
               loadEp:async (_,id)=>({images:id===null?['https://example.org/page.png']:[]}),
               onImageLoad:(url,id,chapter)=>new ImageLoadingConfig({url,headers:{Referer:chapter===null?'https://example.org':'bad'}})};
        }
        """;

    private static JSONObject call(String op, Object... args) throws Exception {
        return VeneraSandbox.call(FIXTURE, op, new JSONArray(java.util.Arrays.asList(args)), request -> {
            if (request.getString("method").equals("load_setting")) return JSONObject.NULL;
            String url = request.getString("url");
            if (url.contains("/fetch")) {
                check(url.endsWith("有%20空格") && request.getString("http_method").equals("POST")
                        && request.getJSONObject("headers").getString("X-Foo").equals("bar")
                        && request.getJSONObject("data").has("__olBase64") && request.getString("responseType").equals("fetch"));
                return binaryResponse(201,"\ufeff{\"data\":\"测试\"}");
            }
            if (url.endsWith("/missing")) return binaryResponse(404,"缺失");
            if (request.getBoolean("bytes")) return new JSONObject().put("status",200).put("body","AP8=").put("base64",true);
            return new JSONObject().put("status",200).put("body","<ul><li>一</li><li>二</li></ul>");
        }, null);
    }

    private static JSONObject binaryResponse(int status, String body) throws Exception {
        return new JSONObject().put("status",status).put("body",android.util.Base64.encodeToString(
                body.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.NO_WRAP)).put("base64",true)
                .put("headers",new JSONObject().put("content-type","application/json"));
    }

    private static void check(boolean expected) {
        if (!expected) throw new AssertionError("Sandbox result mismatch");
    }

    private static void mustFail(String script, CancellationSignal signal) throws Exception {
        long begin = System.nanoTime();
        try {
            VeneraSandbox.call(script, "search", new JSONArray().put("q").put(1), req -> null, signal);
            throw new AssertionError("Expected interrupted script");
        } catch (java.io.IOException | android.os.OperationCanceledException expected) {
            check((System.nanoTime() - begin) / 1_000_000 < 22_000);
            System.out.println("PASS interruption: " + expected.getClass().getSimpleName() + " " + expected.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        check(call("describe").getString("name").equals("配套测试 🎉"));
        JSONObject result = call("search", "你好", 2, new JSONArray().put("option"));
        JSONObject item = result.getJSONArray("items").getJSONObject(0);
        check(item.getString("title").equals("二你好") && item.getString("subtitle").equals("中文255:option")
                && result.getInt("maxPage") == 3);
        check(call("detail", "1").getJSONArray("chapters").getJSONObject(0).getString("id").equals("@whole"));
        check(call("pages", "1", "@whole").getJSONArray("pages").length() == 1);
        check(call("imageConfig", "https://example.org/page.png", "1", "@whole")
                .getJSONObject("headers").getString("Referer").equals("https://example.org"));
        check(call("thumbnailConfig", "https://example.org/cover.png").getString("method").equals("GET"));
        System.out.println("PASS operations, Unicode, HTML, settings, HTTP bytes and fetch response methods");
        if (args.length == 1) {
            String script = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[0])),
                    java.nio.charset.StandardCharsets.UTF_8);
            JSONObject hit = VeneraSandbox.call(script, "search", new JSONArray().put("One Piece").put(1), msg -> {
                check(msg.getString("method").equals("http") && msg.getString("http_method").equals("GET"));
                check(msg.getString("url").startsWith("https://api.mangadex.org/manga?")
                        && msg.getString("url").endsWith("&title=One%20Piece"));
                return binaryResponse(200,"{\"total\":1,\"data\":[{\"id\":\"test\",\"attributes\":{\"title\":{\"en\":\"One Piece\"},\"altTitles\":[],\"tags\":[]},\"relationships\":[]}]}");
            }, null).getJSONArray("items").getJSONObject(0);
            check(hit.getString("id").equals("test") && hit.getString("title").equals("One Piece"));
            String comic = "{\"id\":\"test\",\"attributes\":{\"title\":{\"en\":\"One Piece\"},\"altTitles\":[],\"tags\":[]},\"relationships\":[]}";
            String uuid = "bc1b264f-b4cb-4ab8-8f25-2c065bae92e7";
            VeneraSandbox.Host manga = msg -> {
                if (msg.getString("method").equals("load_setting")) return JSONObject.NULL;
                String url = msg.getString("url");
                if (url.contains("/feed?")) return binaryResponse(200,"{\"total\":1,\"data\":[{\"id\":\"" + uuid
                        + "\",\"attributes\":{\"chapter\":\"12\",\"title\":\"Not a marker\",\"volume\":\"2\",\"translatedLanguage\":\"ru\",\"publishedAt\":\"2026-12-08T00:00:00Z\"}}]}");
                if (url.contains("/statistics/")) return binaryResponse(200,"{}");
                if (url.contains("/at-home/")) {
                    check(url.endsWith("/" + uuid));
                    return binaryResponse(200,"{\"baseUrl\":\"https://example.org\",\"chapter\":{\"hash\":\"h\",\"data\":[\"1.jpg\"],\"dataSaver\":[\"s.jpg\"]}}");
                }
                check(url.contains("/manga/test?"));
                return binaryResponse(200,"{\"data\":" + comic + "}");
            };
            JSONArray listed = VeneraSandbox.call(script, "detail", new JSONArray().put("test"), manga, null).getJSONArray("chapters");
            JSONObject chapter = listed.getJSONObject(0);
            check(listed.length() == 1 && chapter.getString("id").equals(uuid) && chapter.getString("title").equals("12: Not a marker")
                    && chapter.getString("group").equals("Volume 2 - RU"));
            String page = VeneraSandbox.call(script, "pages", new JSONArray().put("test").put(chapter.getString("id")), manga, null)
                    .getJSONArray("pages").getString(0);
            check(page.equals("https://example.org/data/h/1.jpg"));
            System.out.println("PASS latest MangaDex search, nested Map chapters and selected UUID to pages");
        }
        String intro = "class Fixture extends ComicSource { name='F'; key='f'; search={load:async()=>{";
        String outro = "}};}";
        String env = "if (typeof os!=='undefined'||typeof std!=='undefined'||typeof Java!=='undefined') throw new Error('unexpected capability');"
                + "let blocked=false;try{await import('os');}catch{blocked=true;}if(!blocked)throw new Error('module readable');return {comics:[]};";
        check(VeneraSandbox.call(intro + env + outro, "search", new JSONArray(), null, null)
                .getJSONArray("items").length() == 0);
        System.out.println("PASS no std/os/Java and dynamic import denied");
        mustFail(intro + "for(;;){}" + outro, null);
        mustFail(intro + "const again=()=>Promise.resolve().then(again);await again();" + outro, null);
        CancellationSignal signal = new CancellationSignal();
        Thread t = new Thread(() -> { try { Thread.sleep(100); } catch (InterruptedException e) { return; } signal.cancel(); });
        t.start();
        mustFail(intro + "for(;;){}" + outro, signal);
        t.join();
        check(call("describe").getBoolean("hasSearch"));
        System.out.println("PASS all Venera JNI smoke checks");
    }
}
