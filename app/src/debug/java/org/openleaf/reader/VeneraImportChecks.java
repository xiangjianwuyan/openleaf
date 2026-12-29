/**
 * 文件名：VeneraImportChecks.java
 * 所属模块：Android debug / 批量导入验收
 * 文件职责：通过合成文档和独立 SQLite 库验证多本入库、重试和引用边界。
 */
package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.ContentContracts.ItemState;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 只向 debug 提供器的固定合成文档写入测试素材，书库由调用者隔离。 */
final class VeneraImportChecks {
    private static final String FIRST = "{\"id\":\"a_b\",\"comicType\":-7,\"title\":\"甲\",\"hasImages\":true}";
    private static final String SECOND = FIRST.replace("a_b", "b").replace("甲", "乙");

    static void run(Context isolated, Context provider, Instrumentation reader) throws Exception {
        require(isolated != provider && !isolated.getFilesDir().equals(provider.getFilesDir()), "必须使用隔离库");
        byte[] page = image(0xff1362aa);
        byte[] cover = image(0xffc66234);
        byte[] personal = image(0xff20ce36);
        String nextMeta = "{\"title\":\"平铺合集\",\"author\":\"画师\",\"tags\":[\"Ａ\",\"a\",null],\"chapters\":["
                + "{\"title\":\"上篇\",\"start\":1,\"end\":1},{\"title\":\"下篇\",\"start\":2,\"end\":2}]}";
        byte[] first = archive("metadata.json", nextMeta, "cover.png", cover, "0002.png", cover, "0001.png", page);
        byte[] second = archive("1.jpg", cover);
        stage(provider, "backup.venera_comics", coverPackage(page, cover, personal));
        stage(provider, "books.zip", archive("合集/坏.cbz", "broken", "合集/好.cbz", first));
        stage(provider, "single.cbz", archive("包装/metadata.json", nextMeta.replace("平铺合集", "单层目录"),
                "包装/cover.png", cover, "包装/10.png", cover, "包装/2.png", page, "__MACOSX/._2.png", page));
        for (String name : new String[]{"cover.png", "10.png", "2.png"}) stage(provider, "pages/" + name, name.startsWith("cover") ? cover : page);
        String albumMeta = nextMeta.replace("平铺合集", "清单图册");
        String albumXml = "<ComicInfo><Writer>原画</Writer><Summary>图册简介</Summary></ComicInfo>";
        stage(provider, "pages/metadata.json", albumMeta.getBytes(StandardCharsets.UTF_8));
        stage(provider, "pages/ComicInfo.xml", albumXml.getBytes(StandardCharsets.UTF_8));
        Uri tree = DocumentsContract.buildTreeDocumentUri(BulkFixtureProvider.AUTHORITY, "venera-qa");
        Map<String, DirectoryScanner.Candidate> found = new HashMap<>();
        DirectoryScanner.Result scan = DirectoryScanner.scan(provider.getContentResolver(), tree, null, null);
        for (DirectoryScanner.Candidate c : scan.candidates) found.put(c.name, c);
        require(found.size() == 4, "扫描结果：" + found.keySet() + scan.errors);
        BookStore store = new BookStore(isolated);
        CancellationSignal stop = new CancellationSignal();
        Uri backup = found.get("backup.venera_comics").uri;
        BookStore.ImportBatch partial = store.importSelection(backup, null, stop, null,
                (name, phase, done, total) -> { if ("乙".equals(name)) stop.cancel(); }, null, null);
        require(partial.stopped && partial.added == 1 && partial.failures.isEmpty() && store.all().size() == 1,
                "第二本取消应保留第一本：" + partial.failures);
        BookMetadataStore.Info info = new BookMetadataStore(isolated).get(partial.firstBookId);
        require(info.book.added == 1700000000123L, "甲的原始添加时间丢失");
        require("甲 & 漫画".equals(info.book.title) && "作者".equals(info.author) && !info.coverName.isEmpty(), "书名/作者/封面错误");
        verifyCoverColor(isolated, info, 0xff20ce36);
        verifyIndex(isolated, info.book.id, "cover.png");
        require(store.sources(info.book.id).isEmpty(), "合集不能成为单本可删除来源");
        verifyPages(store.file(info.book), "第2章/2.png", "第10章/1.png");
        // 只替换外层的自选图片，重试必须复用甲的书库行，乙的坏图则回退到蓝色正文。
        stage(provider, "backup.venera_comics", coverPackage(page, cover, page));
        BookStore.ImportBatch resumed = store.importSelection(backup, null, null, null, null, null, null);
        require(resumed.added == 1 && resumed.duplicates == 1 && store.all().size() == 2, "重复导入不幂等");
        for (BookStore.Book book : store.all()) {
            require(book.added == (book.id.equals(info.book.id) ? 1700000000123L : 1710000000456L),
                    "重导覆盖了添加时间，或第二本沿用了第一本的时间");
            verifyCoverColor(isolated, new BookMetadataStore(isolated).get(book.id),
                    book.id.equals(info.book.id) ? 0xff20ce36 : 0xff1362aa);
        }

        DirectoryScanner.Candidate books = found.get("books.zip");
        BookStore.ImportBatch mixed = select(store, tree, books);
        require(mixed.state() == ItemState.FAILED && mixed.added == 1 && mixed.failures.size() == 1
                && mixed.failures.get(0).contains("坏.cbz"), "损坏单本未隔离：" + mixed.failures);
        BookMetadataStore.Info next = new BookMetadataStore(isolated).get(mixed.firstBookId);
        require("平铺合集".equals(next.book.title) && "画师".equals(next.author), "Next 元数据未生效");
        require(store.tags(mixed.firstBookId).equals(Collections.singletonList("A")), "合集标签没有规范化");
        store.removeTag(mixed.firstBookId, "A");
        SqliteJobRepository jobs = new SqliteJobRepository(isolated);
        ContentContracts.JobItem item = new ContentContracts.JobItem(0, books.uri.toString(), "子目录/" + books.name, books.format, books.size);
        item.state = mixed.state();
        jobs.create("retry-comics", SqliteJobRepository.FLAT_FOLDER, tree.toString(), Collections.singletonList(item));
        stage(provider, "books.zip", archive("合集/坏.cbz", second, "合集/好.cbz", first));
        require(JobRetryRunner.start(isolated, "retry-comics") == 1, "无法重试");
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (JobRetryRunner.isRunning("retry-comics") && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25);
        ContentContracts.JobItem retried = jobs.items("retry-comics").get(0);
        require(retried.state == ItemState.DONE && store.all().size() == 4, "补齐坏书后重试失败：" + retried.error);
        require(store.tags(mixed.firstBookId).isEmpty(), "重试不能写回已删除的标签");
        require(store.allFolders().size() == 1 && store.allFolders().get(0).bookCount == 2,
                "平铺重试不应创建子目录，已成功的书也应归入原分组");
        BookStore.ImportBatch folder = select(store, tree, found.get("图册"));
        BookMetadataStore.Info album = new BookMetadataStore(isolated).get(folder.firstBookId);
        require("清单图册".equals(album.book.title) && "原画".equals(album.author)
                && "图册简介".equals(album.description), "目录书目未按 XML 优先、JSON 补齐合并");
        require(store.tags(folder.firstBookId).equals(Collections.singletonList("A")), "图片目录标签丢失");
        verifyPages(store.file(album.book), "2.png", "10.png");
        require("原画".equals(readMarker(store.file(album.book)).getString("author")),
                "副本清单与书库显示的合并作者不符");
        require(select(store, tree, found.get("图册")).duplicates == 1, "图片目录重复");
        require(store.sources(folder.firstBookId).isEmpty(), "图片目录不能作为可删除原文件");
        // 刻意让两种来源的条目枚举次序不同。第一本必须命中目录副本，坏书不能阻止第三本入库。
        stage(provider, "folders.zip", archive("书库/2/2.png", page, "书库/2/ComicInfo.xml", albumXml,
                "书库/2/metadata.json", albumMeta, "书库/2/10.png", page, "书库/2/cover.png", cover,
                "书库/3/1.png", "坏图", "书库/10/metadata.json", nextMeta.replace("平铺合集", "压缩图册"),
                "书库/10/10.png", cover, "书库/10/2.png", page, "书库/10/cover.png", personal));
        Uri folders = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/folders.zip");
        BookStore.ImportBatch split = store.importImageCollection(folders, null, null);
        require(split.duplicates == 1 && split.added == 1 && split.failures.size() == 1
                && split.failures.get(0).startsWith("3："), "目录和 ZIP 指纹不同或未隔离坏图：" + split.failures);
        BookStore.Book extracted = store.all().stream().filter(book -> "压缩图册".equals(book.title)).findFirst().get();
        require(store.sources(extracted.id).isEmpty() && store.sourceUri(extracted) == null, "不能把外层 ZIP 关联为单本来源");
        verifyPages(store.file(extracted), "2.png", "10.png");
        verifyIndex(isolated, extracted.id, "cover.png");
        require(store.importImageCollection(folders, null, null).duplicates == 2, "重新分册不应重复添加成功的书");
        // 清单损坏后仍可按普通图片目录导入；长度未知且实际超限的清单也应得到相同副本。
        stage(provider, "pages/metadata.json", new byte[]{'{'});
        BookStore.ImportBatch plain = select(store, tree, found.get("图册"));
        require(plain.added == 1 && "图册".equals(store.find(plain.firstBookId).title), "坏清单没有回退到目录名");
        verifyPages(store.file(store.find(plain.firstBookId)), "2.png", "10.png");
        stage(provider, "pages/metadata.json", new byte[1024 * 1024 + 1]);
        require(select(store, tree, found.get("图册")).duplicates == 1, "超限清单不能改变正文或副本指纹");
        // 缺 JSON 时在真实文档树中只靠 XML 恢复书目；相同的图片 ZIP 应复用该副本。
        String xmlOnly = "<ComicInfo><Title>星图</Title><Writer>绘者</Writer><Genre>科幻</Genre>"
                + "<PageCount>2</PageCount><Notes>Chapters: 初: 1-1; 末: 2-2</Notes></ComicInfo>";
        stage(provider, "pages/ComicInfo.xml", xmlOnly.getBytes(StandardCharsets.UTF_8));
        BookStore.ImportBatch recovered = select(store, tree, found.get("图册"));
        require(recovered.added == 1 && recovered.failures.isEmpty(), "XML 图册入库失败：" + recovered.failures);
        BookStore.Book recoveredBook = store.find(recovered.firstBookId);
        org.json.JSONObject marker = readMarker(store.file(recoveredBook));
        require("星图".equals(marker.getString("title")) && "绘者".equals(marker.getString("author"))
                && "科幻".equals(marker.getJSONArray("tags").getString(0))
                && "末".equals(marker.getJSONArray("chapters").getJSONObject(1).getString("title")),
                "XML 书目未写入 Next 清单");
        stage(provider, "folders.zip", archive(".\\图册\\2.png", page, "图册//10.png", page,
                "图册\\cover.png", cover, "./图册/ComicInfo.xml", xmlOnly));
        require(store.importImageCollection(folders, null, null).duplicates == 1, "不同路径写法导致图册重复入库");
        DirectoryScanner.Candidate single = found.get("single.cbz");
        BookStore.ImportBatch singleBook = select(store, tree, single);
        require(single.uri.equals(store.sourceUri(store.find(singleBook.firstBookId))), "普通 CBZ 未原位引用");
        require("单层目录".equals(store.find(singleBook.firstBookId).title)
                && store.tags(singleBook.firstBookId).equals(Collections.singletonList("A")), "引用 CBZ 的内层书目丢失");
        verifyIndex(isolated, singleBook.firstBookId, "包装/cover.png");
        stage(provider, "ordinary.zip", archive("1.png", page, "附件.cbz", second));
        Uri ordinary = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/ordinary.zip");
        BookStore.ImportBatch zip = store.importSelection(ordinary, tree, null, null, null, null, null);
        require(zip.added == 1 && ordinary.equals(store.sourceUri(store.find(zip.firstBookId))),
                "含正文图片的 ZIP 不能误拆");
        // 用同一批子书验证两种后缀的去重一致，混合归档里的 CBZ 附件不能触发拆书。
        Uri collection = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/books.CBZ");
        stage(provider, "books.CBZ", archive("合集/2.cbz", second, "合集/1.cbz", first));
        BookStore.ImportBatch nested = store.importSelection(collection, tree, null, null, null, "books.CBZ", "comic");
        require(nested.duplicates == 2 && nested.failures.isEmpty() && store.sources(mixed.firstBookId).isEmpty(),
                "CBZ 合集不应成为可删除来源或改变成员指纹");
        stage(provider, "mixed.cbz", archive("2.png", page, "附件.cbz", second));
        Uri attachment = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/mixed.cbz");
        BookStore.ImportBatch one = store.importSelection(attachment, tree, null, null, null, null, null);
        require(one.added == 1 && attachment.equals(store.sourceUri(store.find(one.firstBookId))),
                "含正文图片的 CBZ 必须保留原位引用");
        // 通过与系统选择器相同的双来源回传路径，再核对后台执行器按书而非文件统计。
        PickerImport picker = verifyPickerResult(isolated, backup, books.uri);
        require(picker.total == 2 && picker.duplicates == 4 && picker.added == 0 && picker.failed == 0,
                "多选导入统计错误：" + picker.errors);
        Intent receipt = picker.receipt();
        require(receipt.getFlags() == 0 && receipt.getData() == null && receipt.getClipData() == null
                && "已添加 0 本，跳过重复 4 本，失败 0 本".equals(PickerImport.summary(receipt)),
                "回执必须按书统计，不能转授选择器的文档");
        verifyCopyWithoutPersistedGrant(provider, store, coverPackage(page, cover, page), first);
        // 章节目录的自然序和下载顺序都与清单相反，以区分真正还原和按 ID 排序。
        // 封面引用和图片实际条目使用不同的路径写法，折叠章节后必须仍指向第二页。
        String ordered = FIRST.replace("}", ",\"cover\":\".\\\\a//./1.png\",\"subtitle\":\"主笔\",\"description\":\"卷首语\","
                + "\"tags\":[\"分卷\",\"artist:合作画师\"],"
                + "\"chapters\":{\"卷二\":{\"z:9\":\"开篇\",\"b\":\"未下载\"},"
                + "\"卷一\":{\"a\":\"尾声\"}},\"downloadedChapters\":[\"a\",\"z:9\"]}");
        stage(provider, "backup.venera_comics", archive("manifest.json",
                "{\"version\":1,\"exportedAt\":1,\"comics\":[" + FIRST + "]}",
                "comics/a_b_-7/meta.json", ordered,
                "comics/a_b_-7/a/1.png", cover, "comics/a_b_-7/z_9/1.png", page));
        BookStore.ImportBatch grouped = store.importSelection(backup, null, null, null, null, null, null);
        require(grouped.added == 1 && grouped.failures.isEmpty(), "分卷离线包导入失败：" + grouped.failures);
        Uri groupedUri = store.comicUri(store.find(grouped.firstBookId));
        verifyPages(store.file(store.find(grouped.firstBookId)), "1.png", "2.png");
        verifyIndex(isolated, grouped.firstBookId, "2.png");
        // 书库用 XML 的合并作者，Next 清单保留原作者。重复系列名不能污染简介。
        BookMetadataStore.Info details = new BookMetadataStore(isolated).get(grouped.firstBookId);
        require("主笔, 合作画师".equals(details.author) && "卷首语".equals(details.description)
                && store.tags(grouped.firstBookId).containsAll(Arrays.asList("分卷", "artist:合作画师")),
                "X 合并作者、简介或标签丢失：" + details.author + " / " + details.description);
        org.json.JSONObject groupedMarker = readMarker(store.file(details.book));
        require("主笔".equals(groupedMarker.getString("author")) && groupedMarker.getJSONArray("tags").length() == 2
                && "开篇".equals(groupedMarker.getJSONArray("chapters").getJSONObject(0).getString("title")),
                "已入库 CBZ 清单未保留原作者、标签和章表");
        Uri legacyUri = verifyLegacyArchive(isolated, provider, store, tree, page, cover);
        Uri chapterUri = verifyChapterCovers(isolated, provider, store, tree, page, cover);
        Uri xmlUri = verifyXmlFallback(isolated, provider, store, tree, page, cover);
        Uri epubUri = verifyEpubComic(isolated, provider, store, tree, page, cover);
        verifyPdfComic(isolated, provider, store, tree);
        // 完整批量回归仍可无界面运行；漫画专项才在隔离 QA 包打开刚才入库的副本。
        if (reader != null) {
            ReaderDeviceTestSupport.foreground(reader);
            verifyStoppedReceipt(reader, partial);
            verifyReader(reader, epubUri, "1.png", "2.png", "起点", false);
            verifyReader(reader, epubUri, "1.png", "2.png", "起点", true);
            verifyReader(reader, legacyUri, "第2章/彩图.jpe", "第10章/尾页.png", "第2章", false);
            verifyReader(reader, store.comicUri(extracted), "2.png", "10.png", "上篇", false);
            verifyReader(reader, legacyUri, "第2章/彩图.jpe", "第10章/尾页.png", "第2章", true);
            verifyReader(reader, chapterUri, "卷/第2章 Part A/1.png", "卷/第10章/1.png", "第2章 Part A", false);
            verifyReader(reader, chapterUri, "卷/第2章 Part A/1.png", "卷/第10章/1.png", "第2章 Part A", true);
            verifyReader(reader, xmlUri, "01.png", "1.png", "上: 出发", false);
            verifyReader(reader, xmlUri, "01.png", "1.png", "上: 出发", true);
            verifyReader(reader, store.comicUri(recoveredBook), "2.png", "10.png", "初", false);
            verifyReader(reader, store.comicUri(info.book), "第2章/2.png", "第10章/1.png", "第2章", false);
            verifyReader(reader, store.comicUri(next.book), "0001.png", "0002.png", "上篇", false);
            // 固定文档地址跨轮复用，为本轮打开分配独立缓存键，避免上一次验收的章位置干扰首开。
            Uri wrappedUri = single.uri.buildUpon().appendQueryParameter("fixture", singleBook.firstBookId).build();
            verifyReader(reader, wrappedUri, "包装/2.png", "包装/10.png", "上篇", false);
            File groupedCache = verifyReader(reader, groupedUri, "1.png", "2.png", "开篇", false);
            require(store.importSelection(backup, null, null, null, null, null, null).duplicates == 1,
                    "分卷离线包重导未复用已有书籍");
            require(groupedCache.isDirectory(), "重导后应仍可命中缓存");
            verifyReader(reader, groupedUri, "1.png", "2.png", "开篇", true);
            // 打开另一册触发正常缓存淘汰，再打开原书，覆盖重新解压时的章节恢复。
            verifyReader(reader, store.comicUri(album.book), "2.png", "10.png", "上篇", false);
            require(!groupedCache.exists(), "未触发跨书缓存淘汰");
            verifyReader(reader, groupedUri, "1.png", "2.png", "开篇", true);
        }
    }

    /** 使用真实提供器验证停止清理、失败隔离、临时授权、副本去重和书架封面。 */
    private static Uri verifyEpubComic(Context isolated, Context provider, BookStore store, Uri tree,
                                       byte[] page, byte[] cover) throws Exception {
        String opf = "<package><metadata><title>图片漫画</title><creator>绘者</creator></metadata><manifest>"
                + "<item id='a' href='10.png' media-type='image/png'/>"
                + "<item id='b' href='2.png' media-type='image/png' properties='cover-image'/>"
                + "<item id='nav' href='nav.xhtml' media-type='application/xhtml+xml' properties='nav'/>"
                + "</manifest><spine><itemref idref='a'/><itemref idref='b'/></spine></package>";
        stage(provider, "pages.EPUB", archive("META-INF/container.xml", "<container><rootfile full-path='b.opf'/></container>",
                "b.opf", opf, "2.png", cover, "10.png", page, "nav.xhtml",
                "<html><body><nav><a href='10.png'>起点</a><a href='2.png'>终点</a></nav></body></html>"));
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/pages.EPUB");
        Uri bad = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/text.epub");
        stage(provider, "text.epub", archive("META-INF/container.xml", "<container><rootfile full-path='b.opf'/></container>",
                "b.opf", "<package><manifest><item id='a' href='a.xhtml' media-type='application/xhtml+xml'/>"
                        + "</manifest><spine><itemref idref='a'/></spine></package>",
                "a.xhtml", "<html><body>纯文字内容</body></html>"));
        int before = store.all().size();
        CancellationSignal stop = new CancellationSignal();
        try {
            store.importEpubComic(uri, stop, (name, phase, done, total) -> {
                if (phase == BookStore.ImportPhase.COMIC_PAGES && done == 1 && total == 2) stop.cancel();
            });
            throw new AssertionError("第一页停止仍然入库");
        } catch (android.os.OperationCanceledException expected) {
            String[] rest = isolated.getCacheDir().list((dir, name) -> name.startsWith("openleaf-epub-comic-"));
            require(rest != null && rest.length == 0 && before == store.all().size(), "停止后残留暂存或书库行");
        }
        PickerImport batch = runPicker(isolated, Arrays.asList(bad, uri), PickerImport.Mode.EPUB_COMIC);
        require(batch.failed == 1 && batch.added == 1 && batch.errors.contains("text.epub")
                && store.all().size() == before + 1, "纯文字失败不能影响下一本：" + batch.errors);
        BookStore.ImportBatch again = store.importEpubComic(uri, null, null);
        require(again.duplicates == 1 && store.all().size() == before + 1, "漫画 EPUB 重导不幂等");
        BookMetadataStore.Info info = new BookMetadataStore(isolated).get(again.firstBookId);
        require("图片漫画".equals(info.book.title) && "绘者".equals(info.author)
                && store.sources(info.book.id).isEmpty(), "副本书目或来源错误");
        verifyCoverColor(isolated, info, 0xffc66234);
        verifyPages(store.file(info.book), "1.png", "2.png");
        return store.comicUri(info.book);
    }

    /** 真实 PDF 的首张满版色页和次张空白页，分别验证首图兼封面和透明底转白色。 */
    private static void verifyPdfComic(Context isolated, Context provider, BookStore store, Uri tree) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        android.graphics.pdf.PdfDocument document = new android.graphics.pdf.PdfDocument();
        try {
            for (int i = 1; i <= 2; i++) {
                android.graphics.pdf.PdfDocument.Page page = document.startPage(
                        new android.graphics.pdf.PdfDocument.PageInfo.Builder(120, 200, i).create());
                if (i == 1) page.getCanvas().drawColor(0xff1362aa);
                document.finishPage(page);
            }
            document.writeTo(bytes);
        } finally {
            document.close();
        }
        stage(provider, "插画.PDF", bytes.toByteArray());
        stage(provider, "改名.pdf", bytes.toByteArray());
        stage(provider, "损坏.pdf", "%PDF-1.7\nbroken".getBytes(StandardCharsets.US_ASCII));
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/插画.PDF");
        Uri renamed = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/改名.pdf");
        Uri bad = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/损坏.pdf");
        int before = store.all().size();
        CancellationSignal stop = new CancellationSignal();
        try {
            store.importPdfComic(uri, stop, (name, phase, done, total) -> {
                if (phase == BookStore.ImportPhase.COMIC_PAGES && done == 1 && total == 2) stop.cancel();
            });
            throw new AssertionError("取消后仍保存了 PDF 漫画");
        } catch (android.os.OperationCanceledException expected) {
            String[] left = isolated.getCacheDir().list((dir, name) -> name.startsWith("openleaf-pdf-comic-"));
            require(left != null && left.length == 0 && before == store.all().size(), "PDF 取消后有残留");
        }
        PickerImport batch = runPicker(isolated, Arrays.asList(bad, uri), PickerImport.Mode.PDF_COMIC);
        require(batch.failed == 1 && batch.added == 1 && batch.errors.contains("损坏.pdf"),
                "损坏 PDF 影响后续导入：" + batch.errors);
        BookStore.ImportBatch again = store.importPdfComic(renamed, null, null);
        require(again.duplicates == 1 && before + 1 == store.all().size(), "改名后重复入库");
        BookMetadataStore.Info info = new BookMetadataStore(isolated).get(again.firstBookId);
        require("插画".equals(info.book.title) && store.sources(info.book.id).isEmpty(), "PDF 书名或副本来源错误");
        verifyIndex(isolated, info.book.id, "1.jpg");
        verifyCoverColor(isolated, info, 0xff1362aa);
        File file = store.file(info.book);
        verifyPages(file, "1.jpg", "2.jpg");
        try (ZipFile zip = new ZipFile(file);
             java.io.InputStream page = zip.getInputStream(zip.getEntry("2.jpg"))) {
            Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(page);
            require(bitmap != null, "第二页无法解码");
            try {
                require(bitmap.getWidth() == 360 && bitmap.getHeight() == 600
                        && bitmap.getPixel(10, 10) == android.graphics.Color.WHITE, "页面尺寸或白底错误");
            } finally {
                bitmap.recycle();
            }
        }
    }

    /** 只读实际入库副本的 JSON，避免阅读器从 XML 回退掩盖清单丢失。 */
    private static org.json.JSONObject readMarker(File file) throws Exception {
        try (ZipFile copy = new ZipFile(file);
             java.io.InputStream input = copy.getInputStream(copy.getEntry("metadata.json"))) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ComicZipImport.transfer(input, bytes, new byte[4096], 1024 * 1024, null, () -> {});
            return VeneraComicMetadata.parse(bytes.toByteArray());
        }
    }

    /** 反向打包等值页名，核对 XML 章表、标签和书架首图；重导不能把用户移除的标签重新加回。 */
    private static Uri verifyXmlFallback(Context isolated, Context provider, BookStore store, Uri tree,
                                         byte[] page, byte[] cover) throws Exception {
        String xml = "<ComicInfo><Title>归档章表</Title><Genre>科幻</Genre><Tags>科幻, 星海</Tags>"
                + "<PageCount>2</PageCount><Notes>Chapters: 上: 出发: 1-1; 下: 2-2</Notes></ComicInfo>";
        byte[] book = archive("1.png", cover, "ComicInfo.xml", xml, "01.png", page);
        stage(provider, "xml-chapters.zip", archive("目录.cbz", book));
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/xml-chapters.zip");
        BookStore.ImportBatch result = store.importSelection(uri, tree, null, null, null, null, null);
        require(result.added == 1 && result.failures.isEmpty(), "未能导入 XML 章表：" + result.failures);
        String id = result.firstBookId;
        BookMetadataStore.Info info = new BookMetadataStore(isolated).get(id);
        require("归档章表".equals(info.book.title) && store.tags(id).size() == 2
                && store.tags(id).containsAll(Arrays.asList("科幻", "星海")), "XML 书名或标签丢失");
        verifyIndex(isolated, id, "01.png");
        verifyCoverColor(isolated, info, 0xff1362aa);
        store.removeTag(id, "科幻");
        require(store.importSelection(uri, tree, null, null, null, null, null).duplicates == 1
                && store.tags(id).equals(Collections.singletonList("星海")), "XML 重导覆盖了已编辑标签");
        return store.comicUri(info.book);
    }

    /** 首个有正文的章决定书架封面。仅含封面的另一册必须失败，不能让好书多一章或多一页。 */
    private static Uri verifyChapterCovers(Context isolated, Context provider, BookStore store, Uri tree,
                                           byte[] page, byte[] cover) throws Exception {
        // 外层和子书混用 Windows、POSIX 分隔符，测试按原名取封面、按逻辑名生成阅读缓存。
        byte[] chapters = archive(".\\卷\\metadata.json", "{\"title\":\"分章封面\"}", "卷/第1章/cover.png", page,
                "卷/第10章/cover.png", page, "卷//第10章/1.png", page,
                "卷\\第2章 Part A\\COVER.png", cover, "./卷/第2章 Part A/./1.png", page);
        byte[] empty = archive("metadata.json", "{}", "cover.png", cover, "第1章/cover.png", page);
        stage(provider, "chapter-covers.zip", archive("合集/空册.cbz", empty, ".\\合集\\分章.cbz", chapters));
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/chapter-covers.zip");
        BookStore.ImportBatch result = store.importSelection(uri, tree, null, null, null, null, null);
        require(result.added == 1 && result.failures.size() == 1 && result.failures.get(0).contains("空册.cbz"),
                "仅封面的子书未隔离：" + result.failures);
        BookMetadataStore.Info book = new BookMetadataStore(isolated).get(result.firstBookId);
        verifyIndex(isolated, book.book.id, "卷/第2章 Part A/COVER.png");
        verifyCoverColor(isolated, book, 0xffc66234);
        require(Arrays.equals(chapters, java.nio.file.Files.readAllBytes(store.file(book.book).toPath())),
                "分章封面不能改变入库原件");
        return store.comicUri(book.book);
    }

    /** 外层与内层分别使用 GBK 名称。坏子书须隔离，未重写的好书在缓存淘汰后仍能跨章续读。 */
    private static Uri verifyLegacyArchive(Context isolated, Context provider, BookStore store, Uri tree,
                                           byte[] page, byte[] cover) throws Exception {
        Charset gbk = Charset.forName("GBK");
        byte[] comic = archiveWithNames(gbk, "第10章/尾页.png", cover, "第2章/彩图.jpe", page);
        byte[] conflict = archive("a/1.png", page, "A", "file");
        stage(provider, "legacy.zip", archiveWithNames(gbk, "合集/坏册.cbz", conflict, "合集/旧书.cbz", comic));
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, "venera-qa/legacy.zip");
        BookStore.ImportBatch result = store.importSelection(uri, tree, null, null, null, null, null);
        require(result.added == 1 && result.failures.size() == 1 && result.failures.get(0).contains("坏册.cbz")
                && result.failures.get(0).contains("冲突"), "中文合集未按册隔离：" + result.failures);
        BookStore.Book saved = store.find(result.firstBookId);
        require("旧书".equals(saved.title) && Arrays.equals(comic, java.nio.file.Files.readAllBytes(store.file(saved).toPath())),
                "GBK 子书原件或书名发生改变：" + saved.title);
        verifyIndex(isolated, saved.id, "第2章/彩图.jpe");
        require(store.importSelection(uri, tree, null, null, null, null, null).duplicates == 1, "GBK 合集重导未去重");
        return store.comicUri(saved);
    }

    /** 两本书分别含可解码和损坏的个人封面；甲另有橙色原封面，乙只有正文。 */
    private static byte[] coverPackage(byte[] page, byte[] cover, byte[] personal) throws Exception {
        String custom = ",\"coverSourceKey\":\"Unknown:-7\",\"customCover\":\"collection://a.png\"}";
        // 第二次导入同时更换甲的时间和自选封面，不能把用户已有的记录改掉。
        String firstTime = personal == page ? "1720000000000" : "1700000000123";
        return archive("manifest.json", "{\"version\":1,\"exportedAt\":1,\"comics\":[" + FIRST + "," + SECOND + "]}",
                "comics/a_b_-7/meta.json", FIRST.replace("\"甲\"", "\"甲 & 漫画\",\"subtitle\":\"作者\"")
                        .replace("}", ",\"createdAt\":" + firstTime + custom),
                "comics/a_b_-7/cover.png", cover, "comics/a_b_-7/第2章/2.png", page,
                "comics/a_b_-7/第10章/1.png", page, "comics/b_-7/meta.json",
                SECOND.replace("}", ",\"createdAt\":1710000000456" + custom.replace("a.png", "b.png")),
                "comics/b_-7/1.png", page, "collection_covers/a.png", personal, "collection_covers/b.png", "broken");
    }

    /**
     * 用应用自有 FileProvider 模拟当前可读、没有持久授权的地址。它不享受 debugfixtures 的
     * 测试豁免；同一份单本 CBZ 既作为合集成员又作为图片 ZIP 时，只有前者能用本地副本。
     */
    private static void verifyCopyWithoutPersistedGrant(Context context, BookStore store, byte[] backup, byte[] cbz)
            throws Exception {
        File folder = new File(context.getCacheDir(), "epub-video");
        require(folder.isDirectory() || folder.mkdirs(), "无法创建临时文档目录");
        byte[] collection = archive("first.cbz", cbz);
        byte[][] samples = {backup, collection, collection, cbz, cbz};
        String[] extensions = {".venera_comics", ".zip", ".CBZ", ".zip", ".cbz"};
        for (int i = 0; i < samples.length; i++) {
            File file = File.createTempFile("qa-venera-", extensions[i], folder);
            try {
                try (FileOutputStream out = new FileOutputStream(file)) { out.write(samples[i]); }
                Uri uri = androidx.core.content.FileProvider.getUriForFile(context,
                        context.getPackageName() + ".epubvideo.fileprovider", file);
                try {
                    BookStore.ImportBatch batch = store.importSelection(uri, null, null, null, null, null, null);
                    require(i < 3 && batch.duplicates == (i == 0 ? 2 : 1) && batch.failures.isEmpty(),
                            "只读合集应匹配已入库副本，普通 ZIP/CBZ 不得留下失效引用");
                } catch (java.io.IOException error) {
                    if (i < 3 || !error.getMessage().contains("未获得原文件的持久读取授权")) throw error;
                }
            } finally {
                file.delete();
            }
        }
    }

    /** 从实际后台导入任务读取回执，让上限验证覆盖读取、去重和结果统计。 */
    private static PickerImport runPicker(Context isolated, List<Uri> selection) throws Exception {
        return runPicker(isolated, selection, PickerImport.Mode.BOOKS);
    }

    private static PickerImport runPicker(Context isolated, List<Uri> selection, PickerImport.Mode mode) throws Exception {
        java.util.concurrent.CompletableFuture<PickerImport> completed = new java.util.concurrent.CompletableFuture<>();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            PickerImport task = new PickerImport(isolated, selection, mode);
            task.listener = () -> { if (task.done) completed.complete(task); };
        });
        return completed.get(15, java.util.concurrent.TimeUnit.SECONDS);
    }

    /** 模拟下载提供器返回读写标志、重复首项和混杂的非文档项，验证书架只收到本批文档。 */
    private static PickerImport verifyPickerResult(Context isolated, Uri backup, Uri collection) throws Exception {
        Intent picked = new Intent().setData(backup).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        require(PickerImport.selectedUris(picked).equals(Collections.singletonList(backup)), "单选文件丢失");
        ClipData clips = ClipData.newPlainText("说明", "不是文件");
        clips.addItem(new ClipData.Item(Uri.parse("file:///ignored.cbz")));
        picked.setClipData(clips);
        require(PickerImport.selectedUris(picked).equals(Collections.singletonList(backup)), "非文档项遮蔽单选文件");
        clips.addItem(new ClipData.Item(backup));
        clips.addItem(new ClipData.Item(backup));
        clips.addItem(new ClipData.Item(collection));
        List<Uri> selected = PickerImport.selectedUris(picked);
        require(selected.equals(Arrays.asList(backup, collection)), "多选丢失文件或重复处理首项");
        // 前 20 个不同地址各含两本已有漫画。第 21 个指向坏文件，若越界读取会改变失败数。
        for (int i = 3; i <= 20; i++)
            clips.addItem(new ClipData.Item(collection.buildUpon().appendQueryParameter("copy", "" + i).build()));
        Uri excess = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, "venera-qa/unreadable.zip");
        clips.addItem(new ClipData.Item(excess));
        clips.addItem(new ClipData.Item(excess));
        PickerImport limited = runPicker(isolated, PickerImport.selectedUris(picked));
        require(limited.total == 20 && limited.duplicates == 40 && limited.failed == 0 && limited.added == 0
                        && PickerImport.summary(limited.receipt()).contains("另有 1 个未处理"),
                "超限文件应单独提示，不能静默漏选或计入失败书籍：" + PickerImport.summary(limited.receipt()));
        return runPicker(isolated, selected);
    }

    /** 从书架实际保存的 JPEG 读回颜色，允许压缩产生少量偏差。 */
    private static void verifyCoverColor(Context context, BookMetadataStore.Info info, int expected) throws Exception {
        Bitmap thumbnail = CoverFiles.preview(context, info.coverName, 32);
        require(thumbnail != null, "书架封面不能解码");
        try {
            int actual = thumbnail.getPixel(0, 0);
            for (int shift : new int[]{0, 8, 16}) {
                require(Math.abs(((actual >>> shift) & 255) - ((expected >>> shift) & 255)) < 8,
                        "书架封面不符：" + info.book.title + " / " + Integer.toHexString(actual));
            }
        } finally {
            thumbnail.recycle();
        }
    }

    /** 同一张图片既可以是封面也可以是正文，直接核对入库页数和封面指向。 */
    private static void verifyIndex(Context isolated, String id, String expectedCover) {
        try (android.database.Cursor row = LibraryDatabase.get(isolated).getReadableDatabase().rawQuery(
                "SELECT page_count,cover_entry FROM books WHERE id=?", new String[]{id})) {
            require(row.moveToFirst() && row.getInt(0) == 2 && expectedCover.equals(row.getString(1)),
                    "正文页数或封面条目不符：" + expectedCover);
        }
    }

    /** 用首包取消时的真实统计重现返回导入页的场景，来源仍待重试，但回执必须可见。 */
    private static void verifyStoppedReceipt(Instrumentation owner, BookStore.ImportBatch partial) throws Exception {
        FolderImportActivity screen = (FolderImportActivity) ReaderDeviceTestSupport.start(owner,
                new Intent(owner.getTargetContext(), FolderImportActivity.class));
        try {
            Object task = field(FolderImportActivity.class, "task").get(null);
            java.lang.reflect.Method offer = FolderImportActivity.class.getDeclaredMethod("offerPendingResult");
            offer.setAccessible(true);
            owner.runOnMainSync(() -> {
                try {
                    field(task.getClass(), "total").setInt(task, 1);
                    field(task.getClass(), "added").setInt(task, partial.added);
                    field(task.getClass(), "cancelled").setBoolean(task, partial.stopped);
                    offer.invoke(screen);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
            });
            owner.waitForIdleSync();
            android.app.AlertDialog dialog = (android.app.AlertDialog) field(FolderImportActivity.class, "resultDialog").get(screen);
            require(dialog != null && dialog.isShowing(), "首个合集停止后遗漏已提交书籍的回执");
            owner.runOnMainSync(dialog::dismiss);
        } finally {
            owner.runOnMainSync(screen::finish);
            owner.waitForIdleSync();
        }
    }

    /** 从真实阅读器检查章名和页图，通过“下一章”按钮切换并在重开时核对落点。 */
    private static File verifyReader(Instrumentation owner, Uri uri, String first, String second,
                                     String firstTitle, boolean reopen) throws Exception {
        ComicActivity activity = (ComicActivity) ReaderDeviceTestSupport.start(owner,
                new Intent(owner.getTargetContext(), ComicActivity.class).setData(uri));
        try {
            java.lang.reflect.Field chapters = field(ComicActivity.class, "subChapters");
            java.lang.reflect.Field pages = field(ComicActivity.class, "pageNames");
            java.lang.reflect.Field image = field(ComicActivity.class, "imageView");
            java.lang.reflect.Field status = field(ComicActivity.class, "comicStatus");
            long deadline = SystemClock.elapsedRealtime() + 12000;
            while (SystemClock.elapsedRealtime() < deadline) {
                owner.waitForIdleSync();
                List<?> items = (List<?>) chapters.get(activity);
                if (items.size() == 2 && ((android.widget.ImageView) image.get(activity)).getDrawable() != null) {
                    java.lang.reflect.Field names = field(items.get(1).getClass(), "pageNames");
                    java.lang.reflect.Field title = field(items.get(0).getClass(), "title");
                    require(firstTitle.equals(title.get(items.get(0))), "第一章标题错误：" + title.get(items.get(0)));
                    require(Collections.singletonList(first).equals(names.get(items.get(0))), "第一章页序错误");
                    require(Collections.singletonList(second).equals(names.get(items.get(1))), "第二章页序错误");
                    require(Collections.singletonList(reopen ? second : first).equals(pages.get(activity)),
                            "章节打开位置错误，重开=" + reopen + "，当前页 " + pages.get(activity));
                    if (!reopen) {
                        android.widget.Button next = (android.widget.Button) field(ComicActivity.class, "nextPageButton").get(activity);
                        owner.runOnMainSync(next::performClick);
                        owner.waitForIdleSync();
                        require(Collections.singletonList(second).equals(pages.get(activity)), "未切换到第二章");
                    }
                    return (File) field(ComicActivity.class, "comicCacheDir").get(activity);
                }
                SystemClock.sleep(50);
            }
            throw new AssertionError("阅读器未加载 " + first + "：" + ((android.widget.TextView) status.get(activity)).getText()
                    + "，当前页 " + pages.get(activity));
        } finally {
            owner.runOnMainSync(activity::finish);
            owner.waitForIdleSync();
        }
    }

    private static java.lang.reflect.Field field(Class<?> type, String name) throws NoSuchFieldException {
        java.lang.reflect.Field result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static BookStore.ImportBatch select(BookStore store, Uri tree, DirectoryScanner.Candidate c) throws Exception {
        return store.importSelection(c.uri, tree, new CancellationSignal(), null, null, c.name, c.format);
    }

    private static void verifyPages(File file, String... expected) throws Exception {
        try (ZipFile zip = new ZipFile(file)) {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (ZipEntry entry : Collections.list(zip.entries())) names.add(entry.getName());
            require(ComicFlow.imagePages(names).equals(Arrays.asList(expected)), "封面或页序错误：" + names);
        }
    }

    private static byte[] image(int color) {
        Bitmap bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        bitmap.recycle();
        return bytes.toByteArray();
    }

    private static byte[] archive(Object... pairs) throws Exception {
        return archiveWithNames(StandardCharsets.UTF_8, pairs);
    }

    /** 只切换 ZIP 条目名的编码；正文图片、XML 和 JSON 保留原始字节。 */
    private static byte[] archiveWithNames(Charset charset, Object... pairs) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, charset)) {
            for (int i = 0; i < pairs.length; i += 2) {
                ZipEntry entry = new ZipEntry((String) pairs[i]);
                entry.setTime(0L);
                zip.putNextEntry(entry);
                Object data = pairs[i + 1];
                zip.write(data instanceof byte[] ? (byte[]) data : data.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void stage(Context provider, String name, byte[] data) throws Exception {
        File file = BulkFixtureProvider.fixtureFile(provider, "venera-qa/" + name);
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(data); }
    }

    private static void require(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
}
