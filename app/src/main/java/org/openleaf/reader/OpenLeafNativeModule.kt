package org.openleaf.reader

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.CancellationSignal
import android.util.Log
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableArray
import com.facebook.react.bridge.WritableMap
import org.openleaf.reader.core.CacheCleanupUseCase
import org.openleaf.reader.core.DegradationKind
import org.openleaf.reader.core.DegradationReporter
import org.openleaf.reader.core.TypographyIntent
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * 薄桥接层：仅暴露 RN 所需的读取与异步导入，不把 BookStore 整体透传给 JS。
 * 使用真实 app-private 存储与原生的单一真源设置/进度，不引入重复数据库。
 */
class OpenLeafNativeModule(
    private val reactContext: ReactApplicationContext,
) : ReactContextBaseJavaModule(reactContext) {

    companion object {
        const val NAME = "OpenLeafNativeModule"
        private const val PREFS_READER = "reader"
        private const val KEY_THEME = "theme"
        private const val KEY_THEME_FOLLOW = "themeFollowSystem"
        // RN 设计包主题与原生阅读器主题是两套不同的轴：设计包有 3 浅 1 深，
        // 原生只有 2 浅 2 深。强行 1:1 映射会让 旧纸(浅) 落到 AMOLED(深)，
        // 打开阅读器时闪黑；所以 RN 主题单独存一个键，原生 theme 只做明度近似。
        private const val KEY_RN_THEME = "openleaf_rn_theme"
        // grip/motion 是 RN 外壳本地偏好（设计包概念，原生阅读器无对应内核开关）。
        // 真实持久化并回读，不再硬编码 true，避免"假开关"。
        private const val KEY_GRIP = "openleaf_grip"
        private const val KEY_MOTION = "openleaf_motion"
        private const val KEY_FONT_MODE = "font_mode"
        private const val DEFAULT_FONT_SIZE = 20
        private const val DEFAULT_LINE = 2

        // 设计包主题 → 原生 ThemePalette（0 纸白 / 1 暖纸 / 2 夜间 / 3 AMOLED）。
        // 只保证明度接近，不做 1:1；RN 主题本身由 KEY_RN_THEME 无损往返。
        private val RN_TO_NATIVE_THEME = mapOf(
            "paper" to 0, "cloth" to 1, "sepia" to 1, "night" to 2,
        )

        // 线程池是进程级共享的，不能在 onCatalystInstanceDestroy 里永久 shutdownNow；
        // React Native reload 会重建模块，静态池继续保持可用。
        private val IMPORTS = Executors.newFixedThreadPool(2)
        // Two bounded workers keep one slow SAF/provider read from monopolizing every shelf refresh.
        private val LIBRARY_READS = java.util.concurrent.ThreadPoolExecutor(
            2, 2, 0, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.ArrayBlockingQueue<Runnable>(2),
        )
        private val EXPLORE = java.util.concurrent.ThreadPoolExecutor(
            2, 2, 0, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.ArrayBlockingQueue<Runnable>(4),
        )
        private val EXPLORE_TIMER = java.util.concurrent.ScheduledThreadPoolExecutor(1).apply {
            removeOnCancelPolicy = true
        }
        // disconnect() 可能阻塞，不能排在待取消的搜索后面，也不能阻塞桥接或超时计时器。
        private val SEARCH_CANCEL = Executors.newFixedThreadPool(2)
    }

    private val searches = java.util.concurrent.ConcurrentHashMap<String, ExploreTask>()

    override fun getName(): String = NAME

    private fun prefs() = reactContext.getSharedPreferences(PREFS_READER, 0)

    @ReactMethod(isBlockingSynchronousMethod = true)
    fun appVersion(): String = BuildConfig.VERSION_NAME

    @ReactMethod
    fun setShellBackground(color: String) {
        val activity = reactContext.currentActivity as? RnShellActivity ?: return
        if (color.isEmpty()) return
        val background = try { Color.parseColor(color) } catch (_: IllegalArgumentException) { return }
        activity.runOnUiThread {
            if (reactContext.currentActivity === activity && !activity.isFinishing && !activity.isDestroyed) {
                SystemBars.apply(activity, background)
            }
        }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    fun shelfLayout(): String = prefs().getString("rn_shelf_layout", null) ?: "grid"

    @ReactMethod
    fun saveShelfLayout(layout: String) {
        if (layout in setOf("grid", "compact", "list", "list-compact")) {
            prefs().edit().putString("rn_shelf_layout", layout).apply()
        }
    }

    /** RN 设计主题：独立存储，保证四档无损往返，不与原生阅读器主题混淆。 */
    private fun rnTheme(): String {
        val saved = prefs().getString(KEY_RN_THEME, null) ?: return "paper"
        return if (saved in RN_TO_NATIVE_THEME) saved else "paper"
    }

    private fun metadata(): BookMetadataStore? = try {
        BookMetadataStore(reactContext)
    } catch (ignored: Exception) {
        null
    }

    private fun bookMap(book: BookStore.Book, cards: Map<String, BookMetadataStore.Card>): WritableMap {
        val map = Arguments.createMap()
        map.putString("id", book.id)
        map.putString("title", book.title)
        map.putString("author", cards[book.id]?.author ?: "")
        map.putString("format", book.format ?: "")
        map.putDouble("progress", progressOf(book))
        val coverName = cards[book.id]?.coverName
        if (coverName != null) {
            try {
                map.putString("coverPath", CoverFiles.file(reactContext, coverName).absolutePath)
            } catch (ignored: Exception) {
                // 失效的封面名：不暴露 coverPath，RN 回退为文字封面。
            }
        }
        return map
    }

    /** 0–1 reading progress from the native layer's single source of truth. */
    private fun progressOf(book: BookStore.Book): Double {
        if ("comic".equals(book.format, ignoreCase = true)) {
            val key = ComicProgressStore.sourceKeyFor(book)
            if (key != null) {
                val comicPrefs = reactContext.getSharedPreferences(ComicProgressStore.SP, 0)
                val page = comicPrefs.getInt(ComicProgressStore.KEY_PAGE + key, -1)
                val total = comicPrefs.getInt(ComicProgressStore.KEY_TOTAL + key, -1)
                if (page >= 0 && total > 0) return (page.toDouble() / total).coerceIn(0.0, 1.0)
            }
        }
        val percent = prefs().getInt("progress_${book.id}", 0)
        return (percent / 100.0).coerceIn(0.0, 1.0)
    }

    /**
     * 严重项 6：同步 @ReactMethod 会阻塞 JS 线程，不能在里面跑全量 SQLite + 封面 canonicalPath。
     * 这里用线程池执行并把结果 resolve 给 Promise；UI 侧改为异步读取。
     */
    @ReactMethod
    fun getShelf(query: String?, promise: Promise) {
        runTask(promise, Callable {
            val array = Arguments.createArray()
            val q = query?.trim()?.lowercase().orEmpty()
            val cards = metadata()?.cards() ?: emptyMap()
            for (book in BookStore(reactContext).all()) {
                val haystack = "${book.title} ${cards[book.id]?.author ?: ""} ${book.format ?: ""}".lowercase()
                if (q.isNotEmpty() && !haystack.contains(q)) continue
                array.pushMap(bookMap(book, cards))
            }
            array
        })
    }

    /**
     * 书库全量快照：书（含收藏/标签/文件夹/最近打开/加入时间）+ 文件夹列表。
     * 三次批量查询（cards / allTags / allBookFolders），不做逐本 IO；供 RN 端排序、筛选、批量选择。
     */
    @ReactMethod
    fun getLibrary(promise: Promise) {
        runTask(promise, LIBRARY_READS, Callable {
            val store = BookStore(reactContext)
            val cards = metadata()?.cards() ?: emptyMap()
            val tags = store.allTags()
            val links = store.allBookFolders()
            val p = prefs()
            val books = Arguments.createArray()
            for (book in store.all()) {
                val map = bookMap(book, cards)
                map.putBoolean("favorite", cards[book.id]?.favorite == true)
                map.putDouble("added", book.added.toDouble())
                map.putDouble("opened", p.getLong("opened_${book.id}", 0L).toDouble())
                val tagArray = Arguments.createArray()
                tags[book.id]?.forEach { tagArray.pushString(it) }
                map.putArray("tags", tagArray)
                val folderArray = Arguments.createArray()
                links[book.id]?.forEach { folderArray.pushString(it) }
                map.putArray("folderIds", folderArray)
                books.pushMap(map)
            }
            val folders = Arguments.createArray()
            for (folder in store.allFolders()) {
                val f = Arguments.createMap()
                f.putString("id", folder.id)
                f.putString("parentId", folder.parentId)
                f.putString("name", folder.name)
                f.putInt("bookCount", folder.bookCount)
                folders.pushMap(f)
            }
            val result = Arguments.createMap()
            result.putArray("books", books)
            result.putArray("folders", folders)
            result
        })
    }

    /** 收藏开关：只更新 favorite 位（BookMetadataStore.setFavorite），不触碰书名、标签与封面。 */
    @ReactMethod
    fun setFavorite(id: String?, favorite: Boolean, promise: Promise) {
        if (id.isNullOrEmpty()) { promise.reject("INVALID_ID", "书籍 ID 为空"); return }
        runTask(promise, Callable {
            val meta = metadata() ?: throw IllegalStateException("书籍元数据不可用")
            meta.setFavorite(id, favorite)
            favorite
        })
    }

    @ReactMethod
    fun addTag(id: String?, name: String?, promise: Promise) {
        if (id.isNullOrEmpty() || name.isNullOrBlank()) { promise.reject("INVALID_TAG", "书籍或标签为空"); return }
        runTask(promise, Callable { stringArray(BookStore(reactContext).addTag(id, name)) })
    }

    @ReactMethod
    fun removeTag(id: String?, name: String?, promise: Promise) {
        if (id.isNullOrEmpty() || name.isNullOrBlank()) { promise.reject("INVALID_TAG", "书籍或标签为空"); return }
        runTask(promise, Callable { stringArray(BookStore(reactContext).removeTag(id, name)) })
    }

    @ReactMethod
    fun createFolder(name: String?, promise: Promise) {
        if (name.isNullOrBlank()) { promise.reject("INVALID_NAME", "文件夹名称为空"); return }
        runTask(promise, Callable { BookStore(reactContext).createFolder(null, name.trim()) })
    }

    @ReactMethod
    fun createChildFolder(parentId: String?, name: String?, promise: Promise) {
        if (parentId.isNullOrBlank() || name.isNullOrBlank()) {
            promise.reject("INVALID_FOLDER", "父文件夹或文件夹名为空"); return
        }
        runTask(promise, Callable { BookStore(reactContext).createFolder(parentId, name.trim()) })
    }

    @ReactMethod
    fun renameFolder(folderId: String?, name: String?, promise: Promise) {
        if (folderId.isNullOrBlank() || name.isNullOrBlank()) {
            promise.reject("INVALID_FOLDER", "文件夹或新名称为空"); return
        }
        runTask(promise, Callable {
            BookStore(reactContext).renameFolder(folderId, name.trim())
            true
        })
    }

    @ReactMethod
    fun deleteFolder(folderId: String?, promise: Promise) {
        if (folderId.isNullOrBlank()) { promise.reject("INVALID_FOLDER", "文件夹 ID 为空"); return }
        runTask(promise, Callable {
            BookStore(reactContext).deleteFolder(folderId)
            true
        })
    }

    /** 批量从书架移出/删除书籍（应用内副本删除，原位 SAF 文件绝不删除）。 */
    @ReactMethod
    fun deleteBooks(ids: ReadableArray?, promise: Promise) {
        runTask(promise, Callable {
            val store = BookStore(reactContext)
            val removed = mutableListOf<String>()
            val missing = mutableListOf<String>()
            val failed = mutableListOf<String>()
            // 每本书有独立事务，保留首见顺序；单项失败不吞掉此前的回执，也不阻断后续项。
            for (bookId in idList(ids).distinct()) {
                try {
                    if (store.removeById(bookId)) removed.add(bookId) else missing.add(bookId)
                } catch (_: Exception) {
                    failed.add(bookId)
                }
            }
            Arguments.createMap().apply {
                putArray("removedIds", stringArray(removed))
                putArray("missingIds", stringArray(missing))
                putArray("failedIds", stringArray(failed))
            }
        })
    }

    /** 从粘贴的文本直接创建本地 TXT 书籍并入库，返回新书 ID。 */
    @ReactMethod
    fun importPastedText(title: String?, content: String?, promise: Promise) {
        if (content.isNullOrBlank()) { promise.reject("INVALID_TEXT", "粘贴文本不能为空"); return }
        runTask(promise, Callable {
            BookStore(reactContext).importPastedText(title, content).id
        })
    }

    /** 批量归入文件夹（move=false 为添加，保留原归属）。校验与事务全部由 BookStore 负责。 */
    @ReactMethod
    fun organizeBooks(ids: ReadableArray?, folderId: String?, move: Boolean, promise: Promise) {
        if (folderId.isNullOrEmpty()) { promise.reject("INVALID_FOLDER", "请选择目标文件夹"); return }
        runTask(promise, Callable {
            val list = idList(ids)
            BookStore(reactContext).organizeBooks(list, folderId, null, move)
            list.size
        })
    }

    /** 批量移出全部文件夹（只删归属关系，不删书）。 */
    @ReactMethod
    fun unfileBooks(ids: ReadableArray?, promise: Promise) {
        runTask(promise, Callable {
            val list = idList(ids)
            BookStore(reactContext).unfileBooks(list, null)
            list.size
        })
    }

    @ReactMethod
    fun unfileFromFolder(ids: ReadableArray?, folderId: String?, promise: Promise) {
        if (folderId.isNullOrBlank() || folderId == BookStore.UNCLASSIFIED) {
            promise.reject("INVALID_FOLDER", "请选择要移出的文件夹"); return
        }
        runTask(promise, Callable {
            val list = idList(ids)
            BookStore(reactContext).unfileBooks(list, folderId)
            list.size
        })
    }

    /**
     * 跨页迷你播放条的数据源：朗读走 TtsPlaybackService 的进程内快照（真实在播状态）；
     * 本地音频播放器生命周期绑定在 Activity 上，RN 端只能拿到持久化的续播点，用于「继续播放」。
     */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun getPlayback(): WritableMap {
        val result = Arguments.createMap()
        val s = TtsPlaybackService.current()
        val tts = Arguments.createMap()
        tts.putBoolean("active", s.hasSource)
        tts.putBoolean("playing", s.playing)
        tts.putString("title", s.title ?: "")
        tts.putString("chapter", s.chapterLabel ?: "")
        tts.putString("sentence", s.sentence ?: "")
        tts.putBoolean("sleepOn", s.sleepLabel != null && !s.sleepLabel.endsWith("关"))
        tts.putString("sleep", s.sleepLabel ?: "")
        tts.putInt("speedIndex", s.speedIndex)
        result.putMap("tts", tts)
        val audioPrefs = reactContext.getSharedPreferences("audio_player", 0)
        val saved = audioPrefs.getString("resume_uri", "").orEmpty()
        val resume = OpenLeafMediaService.getInstance()?.selectedUriSnapshot().orEmpty().ifEmpty { saved }
        val audio = Arguments.createMap()
        audio.putBoolean("resumable", resume.isNotEmpty())
        audio.putString("uri", resume)
        audio.putString("title", Uri.decode(resume).substringAfterLast('/').substringAfterLast(':').substringBeforeLast('.'))
        audio.putDouble("positionMs", if (saved == resume) audioPrefs.getLong("resume_position_ms", 0L).toDouble() else 0.0)
        result.putMap("audio", audio)
        return result
    }

    // RN interop 要求同步方法有返回值。Boolean 仅表示桥接层已转交请求，播放状态仍从快照读取。
    private inline fun dispatchTts(operation: String, request: () -> Unit): Boolean = try {
        request()
        true
    } catch (e: Exception) {
        Log.w(NAME, "$operation failed", e)
        false
    }

    /** 朗读控制：只接受白名单命令，全部转发给真实的 TtsPlaybackService。 */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun ttsCommand(command: String?): Boolean {
        val action = when (command) {
            "toggle" -> TtsPlaybackService.ACTION_TOGGLE
            "stop" -> TtsPlaybackService.ACTION_STOP
            "nextSentence" -> TtsPlaybackService.ACTION_NEXT_SENTENCE
            "prevSentence" -> TtsPlaybackService.ACTION_PREV_SENTENCE
            "nextChapter" -> TtsPlaybackService.ACTION_NEXT_CHAPTER
            "prevChapter" -> TtsPlaybackService.ACTION_PREV_CHAPTER
            else -> return false
        }
        return dispatchTts("ttsCommand: $command") { TtsPlaybackService.command(reactContext, action) }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    fun setTtsSpeed(index: Double): Boolean = dispatchTts("setTtsSpeed: $index") {
        TtsPlaybackService.setSpeed(reactContext, index.toInt())
    }

    /** minutes>0 定时；0 关闭；-1 本章结束。 */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun setTtsSleep(minutes: Double): Boolean = dispatchTts("setTtsSleep: $minutes") {
        val m = minutes.toInt()
        if (m < 0) TtsPlaybackService.setSleepChapterEnd(reactContext)
        else TtsPlaybackService.setSleep(reactContext, m)
    }

    /** 从书库开始朗读整本书（真实 TTS 服务，章节从 0 或上次位置由服务决定）。 */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun playBookTts(id: String?): Boolean {
        if (id.isNullOrEmpty()) return false
        // 从上次阅读的章节续朗读（reader/chapter_<id> 由原生阅读页维护）。
        val chapter = prefs().getInt("chapter_$id", 0).coerceAtLeast(0)
        return dispatchTts("playBookTts: $id") { TtsPlaybackService.playBook(reactContext, id, chapter) }
    }

    private fun idList(ids: ReadableArray?): List<String> {
        val out = ArrayList<String>()
        if (ids != null) for (i in 0 until ids.size()) {
            if (ids.getType(i) == com.facebook.react.bridge.ReadableType.String) ids.getString(i)?.let { out.add(it) }
        }
        return out
    }

    private fun stringArray(values: List<String>): WritableArray {
        val array = Arguments.createArray()
        values.forEach { array.pushString(it) }
        return array
    }

    @ReactMethod
    fun getBookDetail(id: String?, promise: Promise) {
        if (id.isNullOrEmpty()) {
            promise.resolve(null)
            return
        }
        runTask(promise, Callable {
            val book = BookStore(reactContext).find(id) ?: return@Callable null
            bookMap(book, metadata()?.cards() ?: emptyMap())
        })
    }

    @ReactMethod
    fun importBook(contentUri: String?, title: String?, promise: Promise) {
        if (contentUri.isNullOrEmpty()) {
            promise.reject("INVALID_URI", "内容 URI 为空")
            return
        }
        runTask(promise, Callable {
            val uri = Uri.parse(contentUri)
            if ("content" != uri.scheme) throw IllegalArgumentException("仅支持 content:// 内容 URI")
            val book = BookStore(reactContext).importOpenWithUri(uri, CancellationSignal()).book
            // 显式书名来自用户表单，仅覆盖本次导入书的 title，其它元数据原样保留。
            if (!title.isNullOrEmpty()) {
                val meta = metadata() ?: throw IllegalStateException("书籍元数据不可用")
                val info = meta.get(book.id)
                meta.save(book.id, title, info.author, info.description, info.coverText,
                    info.coverName, info.favorite, info.tags, false, null)
            }
            book.id
        })
    }

    @ReactMethod
    fun importSourceComic(params: ReadableMap?, promise: Promise) {
        if (params == null) {
            promise.reject("INVALID_PARAMS", "来源参数为空")
            return
        }
        runTask(promise, Callable {
            val sourceId = params.getString("sourceId")
            val bookId = params.getString("bookId")
            val chapterId = params.getString("chapterId")
            if (sourceId.isNullOrEmpty() || bookId.isNullOrEmpty() || chapterId.isNullOrEmpty()) {
                throw IllegalArgumentException("来源 ID、作品 ID、章节 ID 不能为空")
            }
            val pack = reactContext.getSharedPreferences("media_sources", 0).getString("pack", null)
            val source = (if (pack.isNullOrEmpty()) emptyList() else MediaSourceClient.parsePack(pack))
                .firstOrNull { it.id == sourceId }
                ?: throw IllegalArgumentException("未找到来源：$sourceId")
            val client = MediaSourceClient()
            val detail = client.detail(source, bookId, CancellationSignal())
            val chapter = detail.chapters.firstOrNull { it.id == chapterId }
                ?: throw IllegalArgumentException("未找到章节：$chapterId")
            // 警告 9：title/coverUrl 由源详情和源站点决定，不信任 JS 传入的旁路参数。
            SourceComicCache.save(
                reactContext, client, source, detail, chapter, CancellationSignal(),
                object : SourceComicCache.Progress {
                    override fun update(done: Int, total: Int) { /* 薄桥接层暂无进度通道 */ }
                },
            ).book.id
        })
    }

    @ReactMethod
    fun listExploreSources(kind: String, promise: Promise) = explore(promise) { signal ->
        jsonArray(ExploreComics(reactContext, signal).list(kind))
    }

    @ReactMethod
    fun loadVeneraIndex(url: String, promise: Promise) = explore(promise) { signal ->
        jsonArray(VeneraSources.catalog(url, signal))
    }

    @ReactMethod
    fun installVeneraSource(url: String, promise: Promise) = explore(promise) { signal ->
        jsonObject(VeneraSources(reactContext).install(url, signal))
    }

    @ReactMethod
    fun removeVeneraSource(id: String, promise: Promise) = explore(promise) {
        VeneraSources(reactContext).remove(id)
        null
    }

    @ReactMethod
    fun searchExploreSource(source: String, query: String, page: Int, requestId: String, promise: Promise) =
        explore(promise, requestId = requestId) { signal ->
            jsonObject(ExploreComics(reactContext, signal).search(source, query, page))
        }

    @ReactMethod
    fun cancelExploreSearch(requestId: String) {
        val work = searches.remove(requestId) ?: return
        if (!EXPLORE.remove(work)) SEARCH_CANCEL.execute { work.signal.cancel() }
        work.promise.reject("EXPLORE_CANCELLED", "搜索已取消")
    }

    override fun invalidate() {
        searches.keys.forEach { cancelExploreSearch(it) }
        super.invalidate()
    }

    /** 来源自带的分区列表（Venera explore）。JSON 源包无此能力，返回空数组。 */
    @ReactMethod
    fun listExploreParts(source: String, promise: Promise) = explore(promise) { signal ->
        jsonArray(ExploreComics(reactContext, signal).parts(source))
    }

    /** 读取某个分区的一页，返回 { items, maxPage }。 */
    @ReactMethod
    fun loadExplorePart(source: String, index: Int, page: Int, promise: Promise) = explore(promise) { signal ->
        jsonObject(ExploreComics(reactContext, signal).explore(source, index, page))
    }

    @ReactMethod
    fun getExploreComic(source: String, work: String, promise: Promise) = explore(promise) { signal ->
        jsonObject(ExploreComics(reactContext, signal).detail(source, work))
    }

    @ReactMethod
    fun previewExploreChapter(source: String, work: String, chapter: String, promise: Promise) = explore(promise) { signal ->
        ExploreComics(reactContext, signal).preview(source, work, chapter)
    }

    @ReactMethod
    fun saveExploreChapter(source: String, work: String, chapter: String, promise: Promise) = explore(promise, 240) { signal ->
        val savedId = ExploreComics(reactContext, signal).save(source, work, chapter)
        try {
            if (reactContext.hasActiveReactInstance()) {
                reactContext.getJSModule(com.facebook.react.modules.core.DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                    .emit("OpenLeafLibraryChanged", null)
            }
        } catch (ignored: Exception) { }
        savedId
    }

    private fun explore(
        promise: Promise, seconds: Long = 60, requestId: String? = null, task: (CancellationSignal) -> Any?,
    ) {
        val work = ExploreTask(promise, seconds, requestId, task)
        if (requestId != null && (requestId.isBlank() || searches.putIfAbsent(requestId, work) != null)) {
            promise.reject("EXPLORE_FAILED", "搜索请求编号为空或重复")
            return
        }
        try {
            EXPLORE.execute(work)
            // 取消可能恰好发生在登记和入队之间。
            if (requestId != null && searches[requestId] !== work) EXPLORE.remove(work)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (work.finish()) promise.reject("EXPLORE_BUSY", "来源操作过多，请等当前操作完成")
        }
    }

    private inner class ExploreTask(
        val promise: Promise,
        private val seconds: Long,
        private val requestId: String?,
        private val task: (CancellationSignal) -> Any?,
    ) : Runnable {
        val signal = CancellationSignal()

        // 完成、拒绝、取消中只有成功移除本次登记的一方可以结束搜索 Promise。
        fun finish() = requestId == null || searches.remove(requestId, this)

        override fun run() {
            if (requestId != null && searches[requestId] !== this) return
            val result = try {
                val expiry = EXPLORE_TIMER.schedule({ signal.cancel() }, seconds, java.util.concurrent.TimeUnit.SECONDS)
                try {
                    signal.throwIfCanceled()
                    task(signal)
                } finally {
                    expiry.cancel(false)
                }
            } catch (error: Throwable) {
                if (finish()) {
                    val message = if (signal.isCanceled) "来源操作超时，请重试或切换来源" else error.message ?: "来源操作失败"
                    promise.reject("EXPLORE_FAILED", message)
                }
                if (error is VirtualMachineError || error is ThreadDeath) throw error
                return
            }
            if (finish()) promise.resolve(result)
        }
    }

    private fun jsonArray(data: org.json.JSONArray): WritableArray = Arguments.createArray().apply {
        for (i in 0 until data.length()) when (val element = data.get(i)) {
            is org.json.JSONObject -> pushMap(jsonObject(element))
            is org.json.JSONArray -> pushArray(jsonArray(element))
            is String -> pushString(element)
            is Number -> pushDouble(element.toDouble())
            is Boolean -> pushBoolean(element)
            else -> pushNull()
        }
    }

    private fun jsonObject(data: org.json.JSONObject): WritableMap = Arguments.createMap().apply {
        for (key in data.keys()) when (val element = data.get(key)) {
            is org.json.JSONObject -> putMap(key, jsonObject(element))
            is org.json.JSONArray -> putArray(key, jsonArray(element))
            is String -> putString(key, element)
            is Number -> putDouble(key, element.toDouble())
            is Boolean -> putBoolean(key, element)
            else -> putNull(key)
        }
    }

    /** 打开原生阅读页；强制以书库中的真实 format 路由，忽略 JS 传入的 format（严重项 3）。 */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun openReader(id: String?): Boolean {
        if (id.isNullOrEmpty()) return false
        try {
            val book = BookStore(reactContext).find(id) ?: return false
            val activity = reactContext.currentActivity ?: return false
            val target = when ((book.format ?: "").lowercase()) {
                "comic" -> ComicActivity::class.java
                "pdf" -> PdfActivity::class.java
                "epub" -> EpubActivity::class.java
                else -> ReaderActivity::class.java
            }
            val intent = Intent(activity, target)
            intent.putExtra("bookId", book.id)
            intent.putExtra("format", book.format)
            intent.putExtra("title", book.title)
            prefs().edit().putLong("opened_${book.id}", System.currentTimeMillis()).apply()
            activity.startActivity(intent)
            return true
        } catch (ignored: Exception) {
            // 原生阅读页启动失败不能让 RN 外壳崩溃。
            return false
        }
    }

    /**
     * 从 RN 外壳跳转到原生功能页。只开白名单内的 Activity，不接收任意类名。
     * params 是可选 JSON 字符串（bookId/url/action/kind/query/chapter/text/storageAnalysis），
     * 只对白名单页面透传已知 extra，避免把任意键值灌进 Intent。
     */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun openNative(screen: String?, params: String?): Boolean {
        val activity = reactContext.currentActivity ?: return false
        if (screen == "settings") {
            // Settings belong to the current RN screen, never the legacy library Activity.
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    ReaderSettingsUi.showHome(activity, null) {
                        if (reactContext.hasActiveReactInstance()) {
                            reactContext.getJSModule(com.facebook.react.modules.core.DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                                .emit("OpenLeafSettingsChanged", null)
                        }
                    }
                }
            }
            return true
        }
        val target = when (screen) {
            "shelf" -> MainActivity::class.java
            "bookDetail" -> BookDetailActivity::class.java
            "bookSearch" -> BookSearchActivity::class.java
            "deleteBook" -> DeleteBookActivity::class.java
            "textEditor" -> LocalTextEditorActivity::class.java
            "textCleaner" -> TextCleanerActivity::class.java
            "folderImport" -> FolderImportActivity::class.java
            "organize" -> OrganizeBooksActivity::class.java
            "localFiles" -> LocalFilesActivity::class.java
            "backup" -> BackupActivity::class.java
            "ideas" -> IdeasActivity::class.java
            "stats" -> StatsActivity::class.java
            "jobs" -> JobsActivity::class.java
            "mediaSources" -> MediaSourceActivity::class.java
            "legado" -> LegadoActivity::class.java
            "catalog" -> CatalogActivity::class.java
            "web" -> WebActivity::class.java
            "extensionPack" -> ExtensionPackActivity::class.java
            "tts" -> TtsActivity::class.java
            "localMusic" -> LocalMusicLibraryActivity::class.java
            "audioPlayer" -> AudioPlayerActivity::class.java
            // 视频两视图靠包内 factory 携带不同 ACTION，此处只用于通过白名单。
            "video", "downloadedVideos", "videoFolders" -> MediaSourceActivity::class.java
            else -> return false
        }
        try {
            val opt = if (params.isNullOrEmpty()) org.json.JSONObject() else org.json.JSONObject(params)
            fun str(key: String) = if (opt.has(key) && !opt.isNull(key)) opt.optString(key) else null
            // 视频的两个视图靠原生 factory 携带不同 ACTION，不能用同一个 kind 区分。
            // ACTION_SHOW_DOWNLOADS 是私有的，只能走包内可见的 factory。
            val intent = when (screen) {
                "mediaSources" -> if (str("action") == "openItem") {
                    MediaSourceActivity.onlineItemIntent(
                        activity, opt.opt("kind") as? String, opt.opt("sourceId") as? String,
                        opt.opt("itemId") as? String, opt.opt("title") as? String,
                    )
                } else Intent(activity, target)
                "video" -> MediaSourceActivity.localVideoIntent(activity)
                "downloadedVideos" -> MediaSourceActivity.downloadedVideosIntent(activity)
                "videoFolders" -> MediaSourceActivity.videoFoldersIntent(activity)
                else -> Intent(activity, target)
            }
            when (screen) {
                "bookDetail", "deleteBook", "textEditor" ->
                    str("bookId")?.let { intent.putExtra("bookId", it) }
                "bookSearch" -> {
                    str("bookId")?.let { intent.putExtra("bookId", it) }
                    str("query")?.let { intent.putExtra("query", it) }
                    if (opt.has("chapter")) intent.putExtra("currentChapter", opt.optInt("chapter", 0))
                }
                "organize" -> {
                    val action = str("action") ?: "create"
                    val safe = if (action in setOf("add", "move", "unfile", "create", "rename", "delete")) action else "create"
                    intent.putExtra("action", safe)
                    // add/move/unfile 必须带 bookIds，否则 OrganizeBooksActivity 会 Toast + finish。
                    if (safe in setOf("add", "move", "unfile")) {
                        val ids = opt.optJSONArray("bookIds")
                        if (ids != null && ids.length() > 0) {
                            intent.putStringArrayListExtra("bookIds", ArrayList((0 until ids.length()).map { ids.optString(it) }))
                        } else {
                            // 没有选中书时安全降级为 create，保证入口永远有真实行为。
                            intent.putExtra("action", "create")
                        }
                    }
                }
                "folderImport" -> {
                    intent.putExtra(FolderImportActivity.EXTRA_STORAGE_ANALYSIS, opt.optBoolean("storageAnalysis", false))
                    str("startMode")?.let { intent.putExtra(FolderImportActivity.EXTRA_START_MODE, it) }
                }
                "web" -> str("url")?.let { intent.putExtra("url", it) }
                "tts" -> {
                    str("bookId")?.let { intent.putExtra(TtsPlaybackService.EXTRA_BOOK_ID, it) }
                    str("text")?.let { intent.putExtra(TtsActivity.EXTRA_SPEAK_TEXT, it) }
                    if (opt.has("chapter")) intent.putExtra(TtsPlaybackService.EXTRA_CHAPTER, opt.optInt("chapter", 0))
                }
                "mediaSources", "video" ->
                    (opt.opt("kind") as? String)?.let { intent.putExtra(SourceSearchIntent.FILTER_KIND, it) }
            }
            if (screen == "folderImport" && activity is RnShellActivity) {
                activity.openFolderImport(intent)
            } else {
                activity.startActivity(intent)
            }
            return true
        } catch (ignored: Exception) {
            // 原生页不可用不能让 RN 外壳崩溃。
            return false
        }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    fun getSettings(): WritableMap {
        val p = prefs()
        val result = Arguments.createMap()
        result.putString("theme", rnTheme())
        // 统一走 TypographyIntent（唯一真源），避免裸读 fontSize/style_line 与
        // EPUB 排版迁移后的 typo_v 值不一致（严重项 5）。
        val typography = TypographyIntent.load(PrefsIntStore(p, p.edit()))
        val fontSize = typography.fontSize()
        // 读写对称：textScale 是 fontSize/20，写入时乘以 20 再夹到 [14,40]，
        // 这里读取也夹到同一范围，避免来回写设置时数值漂移（严重项 7）。
        val scale = (fontSize.toDouble() / DEFAULT_FONT_SIZE)
            .coerceIn(TypographyIntent.FONT_MIN.toDouble() / DEFAULT_FONT_SIZE,
                TypographyIntent.FONT_MAX.toDouble() / DEFAULT_FONT_SIZE)
        result.putDouble("textScale", scale)
        val spacing = TypographyIntent.LINE_SPACING
        val lineIndex = typography.lineIndex().coerceIn(0, spacing.lastIndex)
        result.putDouble("lineHeight", spacing[lineIndex].toDouble())
        val fontMode = try { ReaderFonts(reactContext).mode() } catch (ignored: Exception) { 0 }
        // 警告 13：font_mode 三态压成布尔会破坏 MODE_USER；UI 没有用户字体入口时，
        // 只有 MODE_SYSTEM(0)/MODE_BUILTIN(1) 会被写回，MODE_USER(2) 保守视为衬线。
        result.putBoolean("serifBody", fontMode != 0)
        result.putBoolean("grip", p.getBoolean(KEY_GRIP, true))
        result.putBoolean("motion", p.getBoolean(KEY_MOTION, true))
        return result
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    fun setSettings(settings: ReadableMap?): Boolean {
        if (settings == null) return false
        val p = prefs()
        val editor = p.edit()
        var changed = false
        settings.getString("theme")?.let { name ->
            val native = RN_TO_NATIVE_THEME[name]
            if (native != null) {
                // 无损保存 RN 设计主题；原生 theme 仅同步明度，不反向覆盖 RN 主题。
                editor.putString(KEY_RN_THEME, name)
                editor.putInt(KEY_THEME, native)
                editor.putBoolean(KEY_THEME_FOLLOW, false) // 手动选择即退出跟随系统
                changed = true
            }
        }
        // 字体大小与行距都经由 TypographyIntent.writeTo 统一落盘（严重项 5/7），
        // 不在 editor 里裸写 fontSize/style_line，避免与 EPUB 排版真源互相覆盖。
        var typography: TypographyIntent? = null
        val store = PrefsIntStore(p, p.edit())
        if (settings.hasKey("serifBody")) {
            val desired = if (settings.getBoolean("serifBody")) 1 else 0
            // 不要覆盖 MODE_USER(2)：没有用户字体管理入口时保持原值。
            val current = try { ReaderFonts(reactContext).mode() } catch (ignored: Exception) { 0 }
            if (current != 2) {
                editor.putInt(KEY_FONT_MODE, desired)
                changed = true
            }
        }
        if (settings.hasKey("lineHeight")) {
            val target = settings.getDouble("lineHeight").toFloat()
            val spacing = TypographyIntent.LINE_SPACING
            var index = 0
            for (i in spacing.indices) {
                if (kotlin.math.abs(spacing[i] - target) < kotlin.math.abs(spacing[index] - target)) index = i
            }
            val intent = typography ?: TypographyIntent.load(store).also { typography = it }
            if (intent.lineIndex() != index) intent.set(TypographyIntent.LINE, index)
        }
        if (settings.hasKey("textScale")) {
            val size = (settings.getDouble("textScale") * DEFAULT_FONT_SIZE)
                .toInt().coerceIn(TypographyIntent.FONT_MIN, TypographyIntent.FONT_MAX)
            val intent = typography ?: TypographyIntent.load(store).also { typography = it }
            if (intent.fontSize() != size) intent.set(TypographyIntent.FONT, size)
        }

        if (changed) editor.apply()
        // 严重项 5：通过 TypographyIntent.writeTo 写全套排版键（typo_v、style_*、epub_layout_*），
        // 不能裸写 style_line，否则 EPUB 排版收不到，回滚也会漂移。
        typography?.writeTo(store)
        // grip/motion 是 RN 外壳本地偏好（无原生阅读内核开关），真实持久化并回读，
        // 不冒充阅读器能力，但保证用户切换在重启后保留。
        if (settings.hasKey("grip")) { editor.putBoolean(KEY_GRIP, settings.getBoolean("grip")); changed = true }
        if (settings.hasKey("motion")) { editor.putBoolean(KEY_MOTION, settings.getBoolean("motion")); changed = true }
        if (changed) editor.apply()
        return changed || typography != null
    }

    /**
     * 「我的/媒体/探索」页的真实概览：阅读时长与连续天数、想法条数、书库与缓存占用、
     * 本地音乐曲目、已配置来源数。全部来自原生存储，不造数据；单项失败记录日志并显式上报降级状态。
     */
    @ReactMethod
    fun getOverview(promise: Promise) {
        runTask(promise, EXPLORE, Callable {
            val out = Arguments.createMap()
            val reporter = DegradationReporter()
            fun <T> safeRead(kind: DegradationKind, fallback: T, block: () -> T): T = try {
                block()
            } catch (e: Exception) {
                Log.w(NAME, "getOverview degraded: ${kind.code()}", e)
                reporter.record(kind, e)
                fallback
            }
            val stats = safeRead(DegradationKind.READING_STATS_UNAVAILABLE, null) { ReadingStatsStore(reactContext) }
            out.putDouble("readSeconds", safeRead(DegradationKind.READING_STATS_UNAVAILABLE, 0L) { stats?.totalSeconds() ?: 0L }.toDouble())
            out.putDouble("todaySeconds", safeRead(DegradationKind.READING_STATS_UNAVAILABLE, 0L) { stats?.todaySeconds() ?: 0L }.toDouble())
            out.putInt("streakDays", safeRead(DegradationKind.READING_STATS_UNAVAILABLE, 0) { stats?.streakDays() ?: 0 })
            out.putInt("ideas", safeRead(DegradationKind.IDEAS_UNAVAILABLE, 0) { IdeaStore(reactContext).list().size })
            out.putDouble("libraryBytes", safeRead(DegradationKind.LIBRARY_SIZE_UNAVAILABLE, 0L) {
                val store = BookStore(reactContext)
                var sum = 0L
                for (b in store.all()) sum += try {
                    store.size(b)
                } catch (e: Exception) {
                    Log.w(NAME, "getOverview book size failed: ${b.id}", e)
                    reporter.record(DegradationKind.LIBRARY_SIZE_UNAVAILABLE, e)
                    0L
                }
                sum
            }.toDouble())
            val cacheReport = safeRead(DegradationKind.CACHE_SIZE_UNAVAILABLE, org.openleaf.reader.core.CacheReport.empty()) {
                CacheCleanupUseCase().inspect(reactContext.cacheDir)
            }
            val totalCacheBytes = safeRead(DegradationKind.CACHE_SIZE_UNAVAILABLE, cacheReport.totalBytes()) {
                dirSize(reactContext.cacheDir)
            }
            out.putDouble("cacheBytes", totalCacheBytes.toDouble())
            out.putDouble("evictableCacheBytes", cacheReport.evictableBytes.toDouble())
            val tracks = Arguments.createArray()
            var musicBytes = 0L
            try {
                val music = LocalMusicStore(reactContext)
                try {
                    for (t in music.listAll()) {
                        musicBytes += t.sizeBytes
                        val m = Arguments.createMap()
                        m.putString("uri", t.uri); m.putString("title", t.title)
                        m.putString("artist", t.artist); m.putString("album", t.album)
                        m.putDouble("durationMs", t.durationMs.toDouble())
                        m.putDouble("sizeBytes", t.sizeBytes.toDouble())
                        if (t.coverName.isNotEmpty()) {
                            try {
                                val cover = CoverFiles.file(reactContext, t.coverName)
                                if (cover.isFile) m.putString("coverPath", cover.absolutePath)
                            } catch (e: Exception) {
                                Log.w(NAME, "getOverview invalid cover cache name: ${t.coverName}", e)
                            }
                        }
                        tracks.pushMap(m)
                    }
                } finally { music.close() }
            } catch (e: Exception) {
                Log.w(NAME, "getOverview degraded: music_library", e)
                reporter.record(DegradationKind.MUSIC_LIBRARY_UNAVAILABLE, e)
            }
            out.putArray("tracks", tracks)
            out.putDouble("musicBytes", musicBytes.toDouble())
            val kinds = Arguments.createMap()
            try {
                val pack = reactContext.getSharedPreferences("media_sources", 0).getString("pack", null)
                val list = if (pack.isNullOrEmpty()) emptyList() else MediaSourceClient.parsePack(pack)
                for (k in listOf("comics", "music", "video")) kinds.putInt(k, list.count { it.kind == k })
            } catch (e: Exception) {
                Log.w(NAME, "getOverview degraded: media_sources", e)
                reporter.record(DegradationKind.SOURCES_UNAVAILABLE, e)
            }
            kinds.putInt("books", safeRead(DegradationKind.SOURCES_UNAVAILABLE, 0) { SourceStore(reactContext).load().size })
            kinds.putInt("opds", safeRead(DegradationKind.SOURCES_UNAVAILABLE, 0) {
                org.json.JSONArray(reactContext.getSharedPreferences("catalog", 0).getString("sources", "[]")).length()
            })
            out.putMap("sources", kinds)
            out.putBoolean("degraded", reporter.hasDegradations())
            out.putString("degradationMessage", reporter.summaryMessage())
            val degradedFields = Arguments.createArray()
            for (code in reporter.codes()) degradedFields.pushString(code)
            out.putArray("degradedFields", degradedFields)
            out
        })
    }

    /**
     * 安全清理可重建缓存：仅删除白名单内的索引/漫画/预览/临时缓存，
     * 跳过符号链接与非白名单条目，绝不触碰书库原件、数据库或阅读进度。
     */
    @ReactMethod
    fun clearCache(promise: Promise) {
        runTask(promise, EXPLORE, Callable {
            val report = CacheCleanupUseCase().clean(reactContext.cacheDir)
            val out = Arguments.createMap()
            out.putDouble("evictableBytes", report.evictableBytes.toDouble())
            out.putDouble("protectedBytes", report.protectedBytes.toDouble())
            out.putDouble("freedBytes", report.freedBytes.toDouble())
            out.putInt("deletedFiles", report.deletedFiles)
            out.putInt("skippedEntries", report.skippedEntries)
            out.putInt("failedDeletes", report.failedDeletes)
            out
        })
    }

    /** 播放本地音乐库中的曲目：与 LocalMusicLibraryActivity 相同，交给 AudioPlayerActivity 队列播放。 */
    @ReactMethod(isBlockingSynchronousMethod = true)
    fun playLocalMusic(uris: ReadableArray?, index: Double): Boolean {
        val activity = reactContext.currentActivity ?: return false
        val list = ArrayList<String>()
        if (uris != null) for (i in 0 until uris.size()) {
            if (uris.getType(i) == com.facebook.react.bridge.ReadableType.String) uris.getString(i)?.let { list.add(it) }
        }
        if (list.isEmpty()) return false
        try {
            val intent = Intent(activity, AudioPlayerActivity::class.java)
            intent.putStringArrayListExtra(AudioPlayerActivity.EXTRA_PLAY_URIS, list)
            intent.putExtra(AudioPlayerActivity.EXTRA_PLAY_INDEX, index.toInt().coerceIn(0, list.size - 1))
            activity.startActivity(intent)
            return true
        } catch (ignored: Exception) { return false }
    }

    private fun dirSize(dir: java.io.File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var sum = 0L
        val stack = ArrayDeque<java.io.File>(); stack.add(dir)
        var guard = 0
        while (stack.isNotEmpty() && guard++ < 20000) {
            val f = stack.removeLast()
            if (f.isDirectory) f.listFiles()?.forEach { stack.add(it) } else sum += f.length()
        }
        return sum
    }

    private fun <T> runTask(promise: Promise, task: Callable<T>) = runTask(promise, IMPORTS, task)

    private fun <T> runTask(promise: Promise, executor: java.util.concurrent.Executor, task: Callable<T>) {
        NativeTaskRunner.execute(NAME, promise, executor, task)
    }
}
