package org.openleaf.reader;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

public class ExploreSourceProtocolTest {

    private static final String HTML_SOURCE_JSON = "{\n"
            + "  \"bookSourceName\": \"静态HTML书库\",\n"
            + "  \"bookSourceUrl\": \"https://books.example.org\",\n"
            + "  \"bookSourceType\": 0,\n"
            + "  \"enabled\": true,\n"
            + "  \"enabledExplore\": true,\n"
            + "  \"searchUrl\": \"https://books.example.org/search?q={{key}}&page={{page}}\",\n"
            + "  \"exploreUrl\": \"玄幻小说::/cat/xuanhuan/p/{{page}}\\n修真小说::/cat/xiuzhen/p/{{page}}&&热门榜单::/rank/hot/p/{{page}}\",\n"
            + "  \"ruleSearch\": {\n"
            + "    \"bookList\": \"div.search-list li\",\n"
            + "    \"name\": \"a.title@text\",\n"
            + "    \"author\": \"span.author@text\",\n"
            + "    \"bookUrl\": \"a.title@href\",\n"
            + "    \"coverUrl\": \"img.cover@src\",\n"
            + "    \"intro\": \"p.intro@text\"\n"
            + "  },\n"
            + "  \"ruleExplore\": {\n"
            + "    \"bookList\": \"div.explore-list li.item\",\n"
            + "    \"name\": \"a.book-title@text\",\n"
            + "    \"author\": \"span.book-author@text\",\n"
            + "    \"bookUrl\": \"a.book-title@href\",\n"
            + "    \"coverUrl\": \"img.book-cover@src\",\n"
            + "    \"intro\": \"p.book-intro@text\"\n"
            + "  },\n"
            + "  \"ruleToc\": { \"chapterList\": \"ul li a\", \"chapterName\": \"text\", \"chapterUrl\": \"href\" },\n"
            + "  \"ruleContent\": { \"content\": \"div.content@textNodes\" }\n"
            + "}";

    private static final String JSON_FALLBACK_SOURCE_JSON = "{\n"
            + "  \"bookSourceName\": \"JSON回退书库\",\n"
            + "  \"bookSourceUrl\": \"https://api-books.example.org\",\n"
            + "  \"bookSourceType\": 0,\n"
            + "  \"enabled\": true,\n"
            + "  \"enabledExplore\": true,\n"
            + "  \"searchUrl\": \"https://api-books.example.org/api/search?q={{key}}&page={{page}}\",\n"
            + "  \"exploreUrl\": \"[{\\\"title\\\":\\\"综合热门\\\",\\\"url\\\":\\\"/api/hot?page={{page}}\\\"},{\\\"title\\\":\\\"最新上架\\\",\\\"url\\\":\\\"/api/new?page={{page}}\\\"}]\",\n"
            + "  \"ruleSearch\": {\n"
            + "    \"bookList\": \"$.data.items[*]\",\n"
            + "    \"name\": \"$.title\",\n"
            + "    \"author\": \"$.author\",\n"
            + "    \"bookUrl\": \"$.detailUrl\",\n"
            + "    \"coverUrl\": \"$.cover\",\n"
            + "    \"intro\": \"$.intro\"\n"
            + "  },\n"
            + "  \"ruleToc\": { \"chapterList\": \"$.chapters[*]\", \"chapterName\": \"$.title\", \"chapterUrl\": \"$.url\" },\n"
            + "  \"ruleContent\": { \"content\": \"$.content\" }\n"
            + "}";

    @Test
    public void legadoParsesExploreTabsAndSubstitutesPage() throws Exception {
        List<LegadoClient.Source> list = LegadoClient.parseSources(HTML_SOURCE_JSON);
        assertEquals(1, list.size());
        LegadoClient.Source src = list.get(0);
        assertTrue(src.enabled);
        assertTrue(src.enabledExplore);
        assertEquals(3, src.exploreTabs.size());
        assertEquals("玄幻小说", src.exploreTabs.get(0).title);
        assertEquals("修真小说", src.exploreTabs.get(1).title);
        assertEquals("热门榜单", src.exploreTabs.get(2).title);

        List<String> requested = new ArrayList<>();
        String html = "<div class='explore-list'>"
                + "<li class='item'><a class='book-title' href='/book/101'>万古第一神</a>"
                + "<span class='book-author'>风青阳</span>"
                + "<img class='book-cover' src='/img/101.jpg'/>"
                + "<p class='book-intro'>少年逆天而行。</p></li>"
                + "</div>";
        LegadoClient client = new LegadoClient((url, signal) -> {
            requested.add(url);
            return html;
        });

        List<LegadoClient.Book> books = client.explore(src, src.exploreTabs.get(0).url, 3, null);
        assertEquals(1, requested.size());
        assertEquals("https://books.example.org/cat/xuanhuan/p/3", requested.get(0));
        assertEquals(1, books.size());
        assertEquals("万古第一神", books.get(0).title);
        assertEquals("风青阳", books.get(0).author);
        assertEquals("https://books.example.org/book/101", books.get(0).url);
        assertEquals("https://books.example.org/img/101.jpg", books.get(0).cover);
        assertEquals("少年逆天而行。", books.get(0).intro);
    }

    @Test
    public void legadoExploreFallsBackToRuleSearchWhenRuleExploreMissing() throws Exception {
        List<LegadoClient.Source> list = LegadoClient.parseSources(JSON_FALLBACK_SOURCE_JSON);
        LegadoClient.Source src = list.get(0);
        assertEquals(2, src.exploreTabs.size());
        assertEquals("综合热门", src.exploreTabs.get(0).title);

        List<String> requested = new ArrayList<>();
        String body = "{\"data\":{\"items\":[{\"title\":\"仙工开物\",\"author\":\"蛊真人\","
                + "\"detailUrl\":\"/book/202\",\"cover\":\"https://img.example.org/202.jpg\",\"intro\":\"机关仙宫。\"}]}}";
        LegadoClient client = new LegadoClient((url, signal) -> {
            requested.add(url);
            return body;
        });

        List<LegadoClient.Book> books = client.explore(src, src.exploreTabs.get(1).url, 2, null);
        assertEquals("https://api-books.example.org/api/new?page=2", requested.get(0));
        assertEquals(1, books.size());
        assertEquals("仙工开物", books.get(0).title);
        assertEquals("蛊真人", books.get(0).author);
        assertEquals("https://api-books.example.org/book/202", books.get(0).url);
        assertEquals("https://img.example.org/202.jpg", books.get(0).cover);
        assertEquals("机关仙宫。", books.get(0).intro);
    }

    @Test
    public void legadoRespectsEnabledExploreFalseAndRejectsDynamicOrHeader() throws Exception {
        String disabled = HTML_SOURCE_JSON.replace("\"enabledExplore\": true", "\"enabledExplore\": false");
        LegadoClient.Source src = LegadoClient.parseSources(disabled).get(0);
        assertFalse(src.enabledExplore);
        assertTrue(src.exploreTabs.isEmpty());

        String withJs = HTML_SOURCE_JSON.replace("/cat/xuanhuan/p/{{page}}", "@js:return '/x'");
        try {
            LegadoClient.parseSources(withJs);
            fail("Expected @js: in exploreUrl to be rejected");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("JavaScript"));
        }

        String withHeader = HTML_SOURCE_JSON.replace("\"enabled\": true,", "\"enabled\": true, \"header\": \"{}\",");
        try {
            LegadoClient.parseSources(withHeader);
            fail("Expected header field to be rejected");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("header"));
        }
    }

    private static MediaSourceClient.Source musicSource(String template) throws Exception {
        return new MediaSourceClient.Source(new JSONObject().put("id", "music-B").put("kind", "music")
                .put("name", "B").put("baseUrl", "https://music.example.org/")
                .put("search", template).put("stream", "stream?id={id}"));
    }

    @Test
    public void mediaSearchRejectsUnreachablePagesBeforeAnyRequest() throws Exception {
        MediaSourceClient client = new MediaSourceClient((url, limit, signal) -> {
            fail("unexpected request: " + url);
            return null;
        });
        MediaSourceClient.Source paged = musicSource("search?q={query}&page={page}");
        MediaSourceClient.Source fixed = musicSource("search?q={query}");
        assertThrows(IllegalArgumentException.class, () -> client.search(paged, "归途", 0, null));
        assertThrows(IllegalArgumentException.class, () -> client.search(paged, "归途", 1001, null));
        assertThrows(IllegalArgumentException.class, () -> client.search(fixed, "归途", 2, null));
    }

    @Test
    public void mediaSearchRetainsPageMetadataWithoutAnotherRequest() throws Exception {
        List<String> requested = new ArrayList<>();
        MediaSourceClient client = new MediaSourceClient((url, limit, signal) -> {
            requested.add(url);
            String response = url.endsWith("page=1")
                    ? "{\"items\":[{\"id\":\"b/7\",\"title\":\"归途\"}],\"hasMore\":true}"
                    : "{\"items\":[{\"id\":\"b/8\",\"title\":\"归途·续\"}],\"hasMore\":false}";
            return response.getBytes(StandardCharsets.UTF_8);
        });
        MediaSourceClient.Source src = musicSource("search?q={query}&page={{page}}");
        MediaSourceClient.SearchPage first = client.searchPage(src, "归途", 1, null);
        MediaSourceClient.SearchPage last = client.searchPage(src, "归途", 2, null);
        assertEquals("yes", first.next);
        assertEquals("no", last.next);
        assertEquals("b/7", first.items.get(0).id);
        assertEquals("b/8", last.items.get(0).id);
        assertFalse(last.endsUnknownProbe(first.items));
        assertEquals(2, requested.size());
        assertTrue(requested.get(0).endsWith("page=1"));
        assertTrue(requested.get(1).endsWith("page=2"));
    }

    @Test
    public void mediaSearchDistinguishesUnknownFromFalseAndRejectsStaticNext() throws Exception {
        JSONObject response = new JSONObject("{\"items\":[]}");
        MediaSourceClient client = new MediaSourceClient((url, limit, signal) ->
                response.toString().getBytes(StandardCharsets.UTF_8));
        MediaSourceClient.Source src = musicSource("search?q={query}&page={page}");
        assertEquals("unknown", client.searchPage(src, "x", 1, null).next);
        for (Object flag : new Object[] {JSONObject.NULL, "bad", 1}) {
            response.put("hasMore", flag);
            assertEquals("unknown", client.searchPage(src, "x", 1, null).next);
        }
        response.put("hasMore", "FaLsE");
        assertEquals("no", client.searchPage(src, "x", 1, null).next);
        response.put("hasMore", "TRUE");
        assertEquals("yes", client.searchPage(src, "x", 1, null).next);
        assertEquals("no", client.searchPage(src, "x", 1000, null).next);
        assertEquals("no", client.searchPage(musicSource("search?q={query}"), "x", 1, null).next);
    }

    @Test
    public void unknownProbeComparesRawIdsWithoutTitlesOrderOrDuplicates() throws Exception {
        MediaSourceClient.Item a = new MediaSourceClient.Item(new JSONObject().put("id", "a").put("title", "A"));
        MediaSourceClient.Item b = new MediaSourceClient.Item(new JSONObject().put("id", "b").put("title", "B"));
        MediaSourceClient.Item changed = new MediaSourceClient.Item(new JSONObject().put("id", "a").put("title", "new"));
        MediaSourceClient.Item other = new MediaSourceClient.Item(new JSONObject().put("id", "A").put("title", "A"));
        List<MediaSourceClient.Item> previous = List.of(a, b);
        assertTrue(new MediaSourceClient.SearchPage(List.of(), "unknown").endsUnknownProbe(previous));
        assertTrue(new MediaSourceClient.SearchPage(List.of(b, changed, a), "unknown").endsUnknownProbe(previous));
        assertFalse(new MediaSourceClient.SearchPage(List.of(b, other), "unknown").endsUnknownProbe(previous));
        assertFalse(new MediaSourceClient.SearchPage(List.of(b), "unknown").endsUnknownProbe(previous));
    }

    @Test
    public void legadoUsesSearchTemplateRatherThanExploreTabsForPaging() throws Exception {
        LegadoClient.Source paged = LegadoClient.parseSources(HTML_SOURCE_JSON).get(0);
        LegadoClient.Source fixed = LegadoClient.parseSources(HTML_SOURCE_JSON.replace("&page={{page}}", "")).get(0);
        assertEquals("unknown", ExploreComics.legadoNext(paged, 1));
        assertEquals("no", ExploreComics.legadoNext(paged, 1000));
        assertEquals("no", ExploreComics.legadoNext(fixed, 1));
        assertThrows(IllegalArgumentException.class, () -> ExploreComics.legadoNext(fixed, 2));
    }

    @Test
    public void mediaSourcePackParsesExploreRoundTripsAndFetchesItems() throws Exception {
        String packJson = "{\n"
                + "  \"format\": \"openleaf-media-sources\",\n"
                + "  \"schemaVersion\": 1,\n"
                + "  \"sources\": [{\n"
                + "    \"id\": \"m1\",\n"
                + "    \"name\": \"公开音源\",\n"
                + "    \"kind\": \"music\",\n"
                + "    \"baseUrl\": \"https://music.example.org\",\n"
                + "    \"search\": \"/api/search?q={query}&page={page}\",\n"
                + "    \"stream\": \"/api/stream?id={id}\",\n"
                + "    \"explore\": [\n"
                + "      {\"title\": \"飙升榜\", \"url\": \"/api/rank/soaring?page={{page}}\"},\n"
                + "      {\"title\": \"热歌榜\", \"url\": \"/api/rank/hot?page={page}\"}\n"
                + "    ]\n"
                + "  }]\n"
                + "}";
        List<MediaSourceClient.Source> parsed = MediaSourceClient.parsePack(packJson);
        assertEquals(1, parsed.size());
        MediaSourceClient.Source src = parsed.get(0);
        assertEquals(2, src.explore.size());
        assertEquals("飙升榜", src.explore.get(0).title);

        // Round-trip via pack() must keep explore tabs intact
        String exported = MediaSourceClient.pack(parsed);
        List<MediaSourceClient.Source> reparsed = MediaSourceClient.parsePack(exported);
        assertEquals(2, reparsed.get(0).explore.size());

        List<String> requested = new ArrayList<>();
        MediaSourceClient client = new MediaSourceClient((url, limit, signal) -> {
            requested.add(url);
            String resp = "{\"items\":[{\"id\":\"s1\",\"title\":\"远航星的告别\",\"artist\":\"HOYO-MiX\","
                    + "\"cover\":\"https://music.example.org/c/1.jpg\",\"description\":\"精选曲目\"}]}";
            return resp.getBytes(StandardCharsets.UTF_8);
        });

        List<MediaSourceClient.Item> items = client.explore(src, src.explore.get(0).url, 4, null);
        assertEquals("https://music.example.org/api/rank/soaring?page=4", requested.get(0));
        assertEquals(1, items.size());
        assertEquals("远航星的告别", items.get(0).title);
        assertEquals("HOYO-MiX", items.get(0).subtitle);
        assertEquals("https://music.example.org/c/1.jpg", items.get(0).cover);
        assertEquals("精选曲目", items.get(0).description);
    }

    @Test
    public void deliverablesSourceTemplatesAreValidAndImportable() throws Exception {
        Path legadoFile = Paths.get("..", "deliverables", "sources", "openleaf-legado-books-template.json");
        if (Files.isRegularFile(legadoFile)) {
            String content = new String(Files.readAllBytes(legadoFile), StandardCharsets.UTF_8);
            List<LegadoClient.Source> sources = LegadoClient.parseSources(content);
            assertEquals(2, sources.size());
            assertTrue(sources.get(0).exploreTabs.size() >= 3);
            assertTrue(sources.get(1).exploreTabs.size() >= 2);
        }
        Path mediaFile = Paths.get("..", "deliverables", "sources", "openleaf-media-sources-template.json");
        if (Files.isRegularFile(mediaFile)) {
            String content = new String(Files.readAllBytes(mediaFile), StandardCharsets.UTF_8);
            List<MediaSourceClient.Source> sources = MediaSourceClient.parsePack(content);
            assertEquals(3, sources.size());
            for (MediaSourceClient.Source s : sources) {
                assertFalse("explore tabs missing for " + s.id, s.explore.isEmpty());
            }
        }
    }
}
