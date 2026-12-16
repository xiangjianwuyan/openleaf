package org.openleaf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.CancellationSignal;
import java.io.*;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.openleaf.reader.core.ExplorePaging;

/** Common RN contract for Legado books, data-only media JSON sources, and Venera comic sources. */
final class ExploreComics {
    private static final String LEGADO_PREFIX = "legado:";
    private static final int PREVIEW_LIMIT = 12 * 1024 * 1024;
    private static final Object PREVIEW_LOCK = new Object();
    private final Context context;
    private final VeneraSources sources;
    private final CancellationSignal signal;
    private final MediaSourceClient json = new MediaSourceClient();
    private final LegadoClient legado = new LegadoClient();

    ExploreComics(Context context, CancellationSignal signal) {
        this.context = context.getApplicationContext();
        this.sources = new VeneraSources(context);
        this.signal = signal;
    }

    JSONArray list(String kind) throws Exception {
        if ("books".equals(kind)) {
            JSONArray out = new JSONArray();
            for (LegadoClient.Source source : new SourceStore(context).load().values()) {
                if (!source.enabled) continue;
                out.put(new JSONObject()
                        .put("id", LEGADO_PREFIX + source.url)
                        .put("name", source.name)
                        .put("engine", "legado")
                        .put("url", source.url));
            }
            return out;
        }
        JSONArray result = "comics".equals(kind) ? sources.list() : new JSONArray();
        for (MediaSourceClient.Source source : jsonSources()) {
            if (!source.kind.equals(kind)) continue;
            String catalog = VeneraHttp.catalogUrl(source.base);
            JSONObject entry = new JSONObject().put("id", source.id).put("name", source.name)
                    .put("engine", catalog == null ? "json" : "venera-index");
            if (catalog != null) entry.put("url", catalog);
            result.put(entry);
        }
        return result;
    }

    JSONObject search(String id, String query, int page) throws Exception {
        if (query == null || query.trim().isEmpty() || query.length() > 250)
            throw new IOException("请输入有效的搜索词");
        JSONArray out = new JSONArray();
        String next;
        if (isLegado(id)) {
            LegadoClient.Source source = legadoSource(id);
            next = legadoNext(source, page);
            for (LegadoClient.Book book : legado.search(source, query.trim(), page, signal))
                out.put(legadoResult(book));
        } else if (venera(id)) {
            ExplorePaging.checkPage(page, true);
            JSONObject data = sources.session(id, signal).call("search", query.trim(), page);
            JSONArray raw = data.getJSONArray("items");
            if (raw.length() > MediaSourceClient.MAX_ITEMS) throw new IOException("单页搜索结果过多");
            for (int i = 0; i < raw.length(); i++) out.put(resultOf(raw.getJSONObject(i)));
            int maxPage = data.optInt("maxPage", 0);
            next = ExplorePaging.next(page, true, maxPage > 0 ? page < maxPage : null);
        } else {
            MediaSourceClient.SearchPage result = json.searchPage(jsonSource(id), query.trim(), page, signal);
            for (MediaSourceClient.Item item : result.items) out.put(mediaResult(item));
            next = result.next;
        }
        return new JSONObject().put("items", out).put("page", page).put("next", next);
    }

    static String legadoNext(LegadoClient.Source source, int page) {
        boolean pageable = source.searchUrl.contains("{{page}}");
        ExplorePaging.checkPage(page, pageable);
        return ExplorePaging.next(page, pageable, null);
    }

    /** 来源自带的分区/分类列表（支持 Legado exploreUrl、Venera explore、JSON 源包 explore）。 */
    JSONArray parts(String id) throws Exception {
        JSONArray out = new JSONArray();
        if (isLegado(id)) {
            LegadoClient.Source source = legadoSource(id);
            List<LegadoClient.ExploreTab> tabs = source.exploreTabs;
            for (int i = 0; i < tabs.size(); i++) {
                out.put(new JSONObject().put("index", i)
                        .put("title", clip(tabs.get(i).title, 100))
                        .put("type", "legado"));
            }
            return out;
        }
        if (venera(id)) {
            JSONArray raw = sources.session(id, signal).call("exploreList").getJSONArray("parts");
            for (int i = 0; i < raw.length(); i++) {
                JSONObject part = raw.getJSONObject(i);
                out.put(new JSONObject().put("index", part.getInt("index"))
                        .put("title", clip(part.optString("title"), 100))
                        .put("type", clip(part.optString("type"), 40)));
            }
            return out;
        }
        MediaSourceClient.Source source = jsonSource(id);
        for (int i = 0; i < source.explore.size(); i++) {
            out.put(new JSONObject().put("index", i)
                    .put("title", clip(source.explore.get(i).title, 100))
                    .put("type", source.kind));
        }
        return out;
    }

    /** 读取某个分区的一页；maxPage 供分页条使用。 */
    JSONObject explore(String id, int index, int page) throws Exception {
        if (index < 0 || index > 63 || page < 1 || page > 1000) throw new IOException("分区或页码无效");
        if (isLegado(id)) {
            LegadoClient.Source source = legadoSource(id);
            if (index >= source.exploreTabs.size()) throw new IOException("分类索引超出范围");
            LegadoClient.ExploreTab tab = source.exploreTabs.get(index);
            List<LegadoClient.Book> books = legado.explore(source, tab.url, page, signal);
            JSONArray out = new JSONArray();
            for (LegadoClient.Book book : books) out.put(legadoResult(book));
            boolean paged = tab.url.contains("{{page}}");
            int maxPage = !paged ? 1 : (books.isEmpty() ? page : page + 1);
            return new JSONObject().put("items", out).put("maxPage", maxPage);
        }
        if (venera(id)) {
            JSONObject data = sources.session(id, signal).call("explore", index, page);
            JSONArray raw = data.getJSONArray("items");
            if (raw.length() > MediaSourceClient.MAX_ITEMS) throw new IOException("单页结果过多");
            JSONArray out = new JSONArray();
            for (int i = 0; i < raw.length(); i++) out.put(resultOf(raw.getJSONObject(i)));
            return new JSONObject().put("items", out).put("maxPage", data.optInt("maxPage", 1));
        }
        MediaSourceClient.Source source = jsonSource(id);
        if (index >= source.explore.size()) return new JSONObject().put("items", new JSONArray()).put("maxPage", 1);
        MediaSourceClient.ExploreTab tab = source.explore.get(index);
        List<MediaSourceClient.Item> list = json.explore(source, tab.url, page, signal);
        JSONArray out = new JSONArray();
        for (MediaSourceClient.Item item : list) out.put(mediaResult(item));
        boolean paged = tab.url.contains("{page}");
        int maxPage = !paged ? 1 : (list.isEmpty() ? page : page + 1);
        return new JSONObject().put("items", out).put("maxPage", maxPage);
    }

    JSONObject detail(String source, String work) throws Exception {
        if (isLegado(source)) {
            LegadoClient.Source src = legadoSource(source);
            LegadoClient.Book seed = new LegadoClient.Book("", "", CatalogClient.checkedUrl(work), "", "", work);
            LegadoClient.Book info = legado.detail(src, seed, signal);
            List<LegadoClient.Chapter> toc = legado.toc(src, info, signal);
            JSONArray chapters = new JSONArray();
            for (LegadoClient.Chapter c : toc)
                chapters.put(new JSONObject().put("id", c.url).put("title", clip(c.title, 200)));
            JSONObject out = new JSONObject()
                    .put("title", info.title)
                    .put("description", clip(info.intro == null ? "" : info.intro, 8000))
                    .put("chapters", chapters);
            if (info.cover != null && !info.cover.isEmpty()) out.put("cover", info.cover);
            return out;
        }
        MediaSourceClient.Detail detail = open(source, work).detail;
        JSONArray chapters = new JSONArray();
        for (MediaSourceClient.Chapter chapter : detail.chapters)
            chapters.put(new JSONObject().put("id", chapter.id).put("title", chapter.group.isEmpty()
                    ? chapter.title : clip(chapter.group, 100) + " · " + chapter.title));
        JSONObject out = new JSONObject().put("title", detail.title).put("description", clip(detail.description, 8000)).put("chapters", chapters);
        if (detail.cover != null && !detail.cover.isEmpty()) out.put("cover", detail.cover);
        return out;
    }

    String save(String source, String work, String chapterId) throws Exception {
        if (isLegado(source)) {
            LegadoClient.Source src = legadoSource(source);
            LegadoClient.Book seed = new LegadoClient.Book("", "", CatalogClient.checkedUrl(work), "", "", work);
            LegadoClient.Book info = legado.detail(src, seed, signal);
            List<LegadoClient.Chapter> toc = legado.toc(src, info, signal);
            if (toc.isEmpty()) throw new IOException("目录为空，无法加入书架");
            List<org.openleaf.reader.core.OnlineChapter.Entry> entries = new ArrayList<>();
            for (LegadoClient.Chapter c : toc)
                entries.add(new org.openleaf.reader.core.OnlineChapter.Entry(entries.size(), c.title, c.url));
            String skeleton = org.openleaf.reader.core.OnlineChapter.skeletonText(entries);
            String title = info.title == null || info.title.trim().isEmpty() ? "在线书籍" : info.title.trim();
            BookStore store = new BookStore(context);
            BookStore.ImportResult result = store.importOnlineText(title, skeleton, info.url);
            String sourceJson = src.json().toString();
            String manifest = new OnlineChapterStore(context).manifest(sourceJson, entries);
            String remoteKey = org.openleaf.reader.core.OnlineLibrary.remoteKey(src.url, null, info.url);
            new OnlineBookStore(context).bind(result.book.id, src.url, remoteKey, SourceStore.ruleVersion(src), manifest);
            return result.book.id;
        }
        Work item = open(source, work);
        MediaSourceClient.Chapter chapter = chapter(item.detail, chapterId);
        if (item.session == null) return SourceComicCache.save(context, json, item.adapter, item.detail, chapter, signal, null).book.id;
        SourceComicIndex.Key key = new SourceComicIndex.Key(source, item.detail.workId, chapter.id);
        return SourceComicCache.save(context, key, item.detail, chapter, signal, null, false,
                () -> item.pages(chapter.id),
                (url, cover, limit) -> item.image(url, cover ? null : chapter.id, limit)).book.id;
    }

    String preview(String source, String work, String chapterId) throws Exception {
        Work item = open(source, work);
        MediaSourceClient.Chapter chapter = chapter(item.detail, chapterId);
        byte[] image = item.image(item.pages(chapter.id).get(0), chapter.id, PREVIEW_LIMIT);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, options);
        if (options.outWidth < 1 || options.outHeight < 1 || options.outWidth > 60000 || options.outHeight > 60000)
            throw new IOException("无法预览：来源未返回有效图片");
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (options.outWidth / options.inSampleSize > 1400 || options.outHeight / options.inSampleSize > 1800)
            options.inSampleSize *= 2;
        Bitmap bitmap = BitmapFactory.decodeByteArray(image, 0, image.length, options);
        if (bitmap == null) throw new IOException("无法解码章节预览");
        try {
            synchronized (PREVIEW_LOCK) {
                File directory = new File(context.getCacheDir(), "explore-previews");
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建预览目录");
                File[] previous = directory.listFiles((dir, name) -> name.startsWith("comic-") && name.endsWith(".jpg"));
                if (previous != null) {
                    Arrays.sort(previous, Comparator.comparingLong(File::lastModified));
                    for (int i = 0; i <= previous.length - 12; i++) {
                        if (!previous[i].delete()) throw new IOException("无法清理旧预览");
                    }
                }
                File file = File.createTempFile("comic-", ".jpg", directory);
                boolean complete = false;
                try (FileOutputStream out = new FileOutputStream(file)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) throw new IOException("无法保存章节预览");
                    out.flush();
                    complete = true;
                } finally { if (!complete) file.delete(); }
                return Uri.fromFile(file).toString();
            }
        } finally { bitmap.recycle(); }
    }

    private Work open(String source, String work) throws Exception {
        if (work == null || work.isEmpty() || work.length() > 1000) throw new IOException("作品编号无效");
        if (venera(source)) {
            VeneraSources.Session session = sources.session(source, signal);
            JSONObject data = session.call("detail", work);
            // Some sources have no chapter list and expect null in loadEp.
            JSONArray chapters = data.optJSONArray("chapters");
            if (chapters == null || chapters.length() == 0) {
                chapters = new JSONArray().put(new JSONObject().put("id", "@whole").put("title", data.getString("title")));
                data.put("chapters", chapters);
            }
            return new Work(new MediaSourceClient.Detail(data, "https://invalid.invalid/", work), null, session);
        }
        MediaSourceClient.Source adapter = jsonSource(source);
        if (!"comics".equals(adapter.kind)) throw new IOException("请选择漫画来源");
        return new Work(json.detail(adapter, work, signal), adapter, null);
    }

    private final class Work {
        final MediaSourceClient.Detail detail;
        final MediaSourceClient.Source adapter;
        final VeneraSources.Session session;
        Work(MediaSourceClient.Detail detail, MediaSourceClient.Source adapter, VeneraSources.Session session) {
            this.detail = detail; this.adapter = adapter; this.session = session;
        }
        List<String> pages(String chapter) throws Exception {
            if (session == null) return json.pages(adapter, chapter, signal);
            JSONArray a = session.call("pages", detail.workId, chapterArg(chapter)).getJSONArray("pages");
            if (a.length() < 1 || a.length() > MediaSourceClient.MAX_PAGES) throw new IOException("章节页数须在 1–2000 之间");
            List<String> urls = new ArrayList<>(a.length());
            for (int i = 0; i < a.length(); i++) urls.add(VeneraHttp.checked(a.getString(i)).toString());
            return urls;
        }
        byte[] image(String url, String chapter, int limit) throws Exception {
            return session == null ? json.image(url, limit, signal) : session.image(url, detail.workId, chapter, limit);
        }
    }

    private List<MediaSourceClient.Source> jsonSources() throws Exception {
        String pack = context.getSharedPreferences("media_sources", 0).getString("pack", null);
        return pack == null || pack.isEmpty() ? Collections.emptyList() : MediaSourceClient.parsePack(pack);
    }

    private MediaSourceClient.Source jsonSource(String id) throws Exception {
        for (MediaSourceClient.Source source : jsonSources()) {
            if (!source.id.equals(id)) continue;
            if (VeneraHttp.catalogUrl(source.base) != null)
                throw new IOException("这是 Venera 脚本目录，不是搜索接口。请在管理来源中打开该目录并安装其中一个漫画来源。");
            return source;
        }
        throw new IOException("来源不存在，请重新选择");
    }

    private static MediaSourceClient.Chapter chapter(MediaSourceClient.Detail detail, String id) throws IOException {
        for (MediaSourceClient.Chapter c : detail.chapters) if (c.id.equals(id)) return c;
        throw new IOException("该章节已不存在，请重新打开作品详情");
    }

    private static boolean isLegado(String id) { return id != null && id.startsWith(LEGADO_PREFIX); }
    private LegadoClient.Source legadoSource(String id) throws IOException {
        String url = id.substring(LEGADO_PREFIX.length());
        LegadoClient.Source found = new SourceStore(context).find(url);
        if (found == null) throw new IOException("书源不存在或已被移除，请刷新来源列表");
        return found;
    }
    private static JSONObject legadoResult(LegadoClient.Book book) throws Exception {
        JSONObject out = result(book.url, book.title, book.author == null ? "" : book.author);
        if (book.author != null && !book.author.isEmpty()) out.put("author", clip(book.author, 200));
        if (book.cover != null && !book.cover.isEmpty()) out.put("cover", clip(book.cover, 8192));
        if (book.intro != null && !book.intro.isEmpty()) out.put("description", clip(book.intro, 2000));
        return out;
    }
    private static JSONObject mediaResult(MediaSourceClient.Item item) throws Exception {
        JSONObject out = result(item.id, item.title, item.subtitle);
        if (item.subtitle != null && !item.subtitle.isEmpty()) out.put("author", clip(item.subtitle, 200));
        if (item.cover != null && !item.cover.isEmpty()) out.put("cover", clip(item.cover, 8192));
        if (item.description != null && !item.description.isEmpty()) out.put("description", clip(item.description, 2000));
        return out;
    }

    private static boolean venera(String id) { return id != null && id.matches("venera-[0-9a-f]{32}"); }
    private static Object chapterArg(String id) { return "@whole".equals(id) ? JSONObject.NULL : id; }
    private static String clip(String text, int limit) { return text.length() <= limit ? text : text.substring(0, limit); }
    private static JSONObject result(String id, String title, String subtitle) throws Exception {
        return new JSONObject().put("id", id).put("title", title).put("subtitle", clip(subtitle, 500));
    }

    /** 保留来源真正给出的展示字段；来源没给的一律不补，避免把演示数据带进产品。 */
    private static JSONObject resultOf(JSONObject item) throws Exception {
        JSONObject out = result(VeneraSources.field(item, "id", 1000), VeneraSources.field(item, "title", 500), item.optString("subtitle"));
        copyText(item, out, "cover", 8192);
        copyText(item, out, "author", 200);
        copyText(item, out, "description", 2000);
        copyText(item, out, "words", 40);
        JSONArray tags = item.optJSONArray("tags");
        if (tags != null && tags.length() > 0) out.put("tags", tags);
        return out;
    }

    private static void copyText(JSONObject from, JSONObject to, String key, int max) throws Exception {
        Object value = from.opt(key);
        if (!(value instanceof String)) return;
        String text = ((String) value).trim();
        if (!text.isEmpty() && text.length() <= max) to.put(key, text);
    }
}
