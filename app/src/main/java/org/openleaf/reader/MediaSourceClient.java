package org.openleaf.reader;

import android.os.CancellationSignal;
import org.json.JSONArray;
import org.json.JSONObject;
import org.openleaf.reader.core.ExplorePaging;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Data-only source adapter. All remotely supplied URLs pass the same HTTPS policy. */
final class MediaSourceClient {
    static final int MAX_JSON=2*1024*1024, MAX_ITEMS=500, MAX_PAGES=2000;
    static final class ExploreTab {
        final String title, url;
        ExploreTab(String title, String url) { this.title = title; this.url = url; }
    }
    static final class Source {
        final String id,name,kind,base,search,detail,pages,stream;
        final List<ExploreTab> explore;
        Source(JSONObject json)throws Exception {
            id=required(json,"id",100);name=required(json,"name",100);kind=required(json,"kind",20);
            if(!kind.equals("music")&&!kind.equals("comics")&&!kind.equals("video"))throw new IOException("kind 必须为 music、comics 或 video");
            base=CatalogClient.checkedUrl(required(json,"baseUrl",4096));
            search=endpoint(json,"search",true);detail=endpoint(json,"detail",kind.equals("comics"));
            pages=endpoint(json,"pages",kind.equals("comics"));stream=endpoint(json,"stream",!kind.equals("comics"));
            for(String template:new String[]{search,detail,pages,stream})if(!template.isEmpty())url(template,"test","1",1);
            ArrayList<ExploreTab> tabs=new ArrayList<>();
            JSONArray rawTabs=json.optJSONArray("explore");
            if(rawTabs!=null){
                for(int i=0;i<rawTabs.length()&&tabs.size()<64;i++){
                    JSONObject t=rawTabs.optJSONObject(i);if(t==null)continue;
                    String title=t.optString("title","").trim();
                    String template=t.optString("url","").trim();
                    if(title.isEmpty()||template.isEmpty())continue;
                    String normalized=template.replace("{{page}}","{page}");
                    if(normalized.length()>4096||normalized.replace("{page}","").contains("{"))throw new IOException("explore 接口模板无效："+title);
                    url(normalized,"","1",1);
                    tabs.add(new ExploreTab(title,normalized));
                }
            }
            explore=Collections.unmodifiableList(tabs);
        }
        boolean opensVideo(String url){return kind.equals("video")||directVideoExtension(url)!=null;}
        String url(String template,String query,String id,int page)throws Exception {
            String path=template.replace("{{page}}","{page}").replace("{query}",encode(query)).replace("{id}",encode(id)).replace("{page}",String.valueOf(page));
            String resolved=CatalogClient.checkedUrl(new URI(base).resolve(path).toString());
            URI origin=new URI(base),target=new URI(resolved);
            if(!origin.getHost().equalsIgnoreCase(target.getHost())||port(origin)!=port(target))throw new IOException("接口地址必须与 baseUrl 同源");
            return resolved;
        }
        JSONObject json()throws Exception{
            JSONObject out=new JSONObject().put("id",id).put("name",name).put("kind",kind).put("baseUrl",base).put("search",search).put("detail",detail).put("pages",pages).put("stream",stream);
            if(!explore.isEmpty()){
                JSONArray tabs=new JSONArray();
                for(ExploreTab t:explore)tabs.put(new JSONObject().put("title",t.title).put("url",t.url));
                out.put("explore",tabs);
            }
            return out;
        }
        private static String endpoint(JSONObject j,String key,boolean mandatory)throws Exception {String s=j.optString(key,"").trim();if(mandatory&&s.isEmpty())throw new IOException("缺少接口 "+key);if(s.length()>4096||s.replace("{{page}}","{page}").replace("{query}","").replace("{id}","").replace("{page}","").contains("{"))throw new IOException("接口模板无效："+key);return s;}
    }
    static final class Item {
        final String id,title,subtitle,cover,description;
        Item(JSONObject j)throws Exception{
            id=required(j,"id",1000);title=required(j,"title",500);
            subtitle=j.optString("artist",j.optString("author",""));
            cover=j.optString("cover","").trim();
            description=j.optString("description",j.optString("intro","")).trim();
        }
    }
    static final class Chapter {
        final String id,title,group;
        Chapter(JSONObject j)throws Exception{id=required(j,"id",1000);title=required(j,"title",500);group=j.optString("group", "");}
    }
    static final class Detail {
        final String workId,title,description,cover;final List<Chapter> chapters;
        Detail(JSONObject j, String endpoint, String workId)throws Exception {this.workId=workId;cover=optionalCover(j,endpoint);title=required(j,"title",500);description=j.optString("description","");JSONArray a=j.getJSONArray("chapters");if(a.length()>MAX_PAGES)throw new IOException("章节超过2000项");chapters=new ArrayList<>();for(int i=0;i<a.length();i++)chapters.add(new Chapter(a.getJSONObject(i)));}
    }
    interface Transport {byte[] get(String url,int limit,CancellationSignal signal)throws Exception;}
    private final Transport transport;
    MediaSourceClient(){this(MediaSourceClient::download);}
    MediaSourceClient(Transport transport){this.transport=transport;}
    JSONObject request(String url,CancellationSignal signal)throws Exception {byte[] bytes=transport.get(url,MAX_JSON,signal);if(bytes.length>MAX_JSON)throw new IOException("响应超过2 MiB");return new JSONObject(new String(bytes,StandardCharsets.UTF_8));}
    static final class SearchPage {
        final List<Item> items;
        final String next;

        SearchPage(List<Item> items, String next) {
            this.items = items;
            this.next = next;
        }

        /** Only used when manually probing a source that did not report its next page. */
        boolean endsUnknownProbe(List<Item> previous) {
            if (items.isEmpty()) return true;
            return ids(items).equals(ids(previous));
        }

        private static Set<String> ids(List<Item> items) {
            Set<String> ids = new HashSet<>();
            for (Item item : items) ids.add(item.id);
            return ids;
        }
    }

    SearchPage searchPage(Source source, String query, int page, CancellationSignal signal) throws Exception {
        boolean pageable = source.search.contains("{page}"); // Also matches {{page}}.
        ExplorePaging.checkPage(page, pageable);
        JSONObject data = request(source.url(source.search, query, "", page), signal);
        Object flag = data.opt("hasMore");
        Boolean more = null;
        if (flag instanceof Boolean) more = (Boolean) flag;
        else if (flag instanceof String) {
            if ("true".equalsIgnoreCase((String) flag)) more = true;
            else if ("false".equalsIgnoreCase((String) flag)) more = false;
        }
        return new SearchPage(items(data), ExplorePaging.next(page, pageable, more));
    }

    List<Item> search(Source source, String query, int page, CancellationSignal signal) throws Exception {
        return searchPage(source, query, page, signal).items;
    }
    List<Item> explore(Source source,String template,int page,CancellationSignal signal)throws Exception{return items(request(source.url(template,"","",page),signal));}
    Detail detail(Source source,String id,CancellationSignal signal)throws Exception {
        String url=source.url(source.detail,"",id,1);
        return new Detail(request(url,signal),url,id);
    }
    private static String optionalCover(JSONObject j,String endpoint){
        Object raw=j.opt("cover");
        if(!(raw instanceof String))return null;
        String cover=((String)raw).trim();
        if(cover.isEmpty()||cover.length()>8192)return null;
        try{return CatalogClient.checkedUrl(new URI(endpoint).resolve(cover).toString());}
        catch(Exception invalid){return null;}
    }
    byte[] image(String url,int limit,CancellationSignal signal)throws Exception {
        byte[] bytes=transport.get(CatalogClient.checkedUrl(url),limit,signal);
        if(bytes.length==0||bytes.length>limit)throw new IOException("图片为空或超过大小上限");
        return bytes;
    }
    List<String> pages(Source source,String id,CancellationSignal signal)throws Exception {String url=source.url(source.pages,"",id,1);return pageUrls(request(url,signal),url);}
    String stream(Source source,String id,CancellationSignal signal)throws Exception {JSONObject j=request(source.url(source.stream,"",id,1),signal);return CatalogClient.checkedUrl(required(j,"url",8192));}
    static List<Item> items(JSONObject j)throws Exception {JSONArray a=j.getJSONArray("items");if(a.length()>MAX_ITEMS)throw new IOException("搜索结果超过500项，请使用分页接口");ArrayList<Item> items=new ArrayList<>();for(int i=0;i<a.length();i++)items.add(new Item(a.getJSONObject(i)));return items;}
    static List<String> pageUrls(JSONObject j,String base)throws Exception {JSONArray a=j.getJSONArray("pages");if(a.length()==0||a.length()>MAX_PAGES)throw new IOException("图片页数须在1–2000之间");ArrayList<String> urls=new ArrayList<>();for(int i=0;i<a.length();i++){Object raw=a.get(i);String value=raw instanceof JSONObject?((JSONObject)raw).getString("url"):a.getString(i);urls.add(CatalogClient.checkedUrl(new URI(base).resolve(value).toString()));}return urls;}
    static List<Source> parsePack(String text)throws Exception {if(text.getBytes(StandardCharsets.UTF_8).length>256*1024)throw new IOException("源包超过256 KiB");JSONObject j=new JSONObject(text);if(j.getInt("schemaVersion")!=1||!"openleaf-media-sources".equals(j.getString("format")))throw new IOException("请选择 OpenLeaf 媒体 JSON 源包；Venera/XY 的 JS 源需适配服务转换");JSONArray a=j.getJSONArray("sources");if(a.length()>100)throw new IOException("源包超过100项");ArrayList<Source> result=new ArrayList<>();HashSet<String> ids=new HashSet<>();for(int i=0;i<a.length();i++){Source s=new Source(a.getJSONObject(i));if(!ids.add(s.id))throw new IOException("源包 id 重复："+s.id);result.add(s);}return result;}
    static String pack(List<Source> sources)throws Exception {JSONArray a=new JSONArray();for(Source s:sources)a.put(s.json());return new JSONObject().put("format","openleaf-media-sources").put("schemaVersion",1).put("sources",a).toString(2);}
    static byte[] download(String raw,int limit,CancellationSignal signal)throws Exception {
        String url=CatalogClient.checkedUrl(raw);
        for(int redirect=0;redirect<=5;redirect++){
            if(signal!=null)signal.throwIfCanceled();HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection();
            connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(15000);connection.setReadTimeout(20000);connection.setRequestProperty("User-Agent","OpenLeaf/1.0 SourceAdapter");
            if(signal!=null)signal.setOnCancelListener(connection::disconnect);
            try {int code=connection.getResponseCode();if(code==301||code==302||code==303||code==307||code==308){String next=connection.getHeaderField("Location");if(next==null)throw new IOException("重定向缺少地址");url=CatalogClient.checkedUrl(new URI(url).resolve(next).toString());continue;}
                if(code<200||code>=300)throw new IOException("HTTP "+code);if(connection.getContentLengthLong()>limit)throw new IOException("响应超过大小上限");
                try(InputStream input=connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){byte[] buffer=new byte[16384];int n;while((n=input.read(buffer))!=-1){if(signal!=null)signal.throwIfCanceled();if(bytes.size()+n>limit)throw new IOException("响应超过大小上限");bytes.write(buffer,0,n);}return bytes.toByteArray();}
            }finally{if(signal!=null)signal.setOnCancelListener(null);connection.disconnect();}
        }throw new IOException("重定向次数过多");
    }
    static String directVideoExtension(String url){
        if(url==null)return null;
        try {
            String path=new URI(url).getPath();
            if(path==null)return null;
            String lower=path.toLowerCase(Locale.ROOT);
            for(String ext:new String[]{".mp4",".mkv",".webm",".m4v",".mov",".avi",".ts"})if(lower.endsWith(ext))return ext;
        }catch(URISyntaxException ignored){return null;}
        return null;
    }
    private static int port(URI u){return u.getPort()==-1?443:u.getPort();}
    private static String encode(String s)throws Exception{return URLEncoder.encode(s,"UTF-8").replace("+","%20");}
    private static String required(JSONObject j,String key,int max)throws Exception {Object raw=j.get(key);if(!(raw instanceof String))throw new IOException(key+" 必须是字符串");String v=((String)raw).trim();if(v.isEmpty()||v.length()>max)throw new IOException(key+" 为空或过长");return v;}
}
