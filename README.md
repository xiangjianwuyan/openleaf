# 青简 OpenLeaf

以本地电子书为中心的开源 Android 阅读器。阅读器、媒体、导入与备份由 Java/Kotlin 原生层承担，书库、发现、媒体与个人页由 React Native 实现。无广告、账号或统计 SDK。暂定中文名“青简”，可自行更换。

> 当前测试版：**0.72.0**（Android versionCode 84）。仅为本地版本更新记录，未发布到应用商店。

## 想学习这个项目

如果你是想借鉴工程方法而不是直接使用应用，从 **`LEARNING_PATH.md`（一页学习路径）** 开始：5 步读完架构、core 单测、验证方法、一次完整迭代与对标取舍。关键决策的「为什么」在 `docs/adr/`；当前开发流程见 [`DEVELOPMENT_WORKFLOW.md`](DEVELOPMENT_WORKFLOW.md)，贡献约定见 `CONTRIBUTING.md`，重复流程的项目 Skills 位于 `skills/`。本项目从 0.27 到 0.49 共 23 个版本全部经 QA 实机验证，真正的可借鉴资产是流程纪律与决策记录。

> **0.54.0 开发版（老锚点重复 key 消歧）**。T-01 回归全过后 QA 提的观察项确认为真缺陷：超长章切分后各片共享同一 `src:*` key（`TextChapterIndexer.flushChapter()` 不推进 chapterSourceStart，实测 6 万字切 9 片全为 `src:0`），老锚点的 chapterKey 回退取首个匹配会跳错章。`resolveAnchor()` 改为收集所有匹配、按与 chapterOrdinal 距离最近 → 偏移可容纳 → 较小下标三级消歧；唯一 key 与已验新锚点路径逐字不变。DB/清单/manifest/.so/依赖块不变。
>
> **0.53.0 开发版（历史，T-01 修复：编码切换/重建目录保住原文位置）**。候选包首轮三项验证发现：手动切 UTF-16 后阅读位置从第 5 章掉到第 2 章（dialog 承诺"回到原位置"）。根因是 core `TextChapterIndexer` 的 `sourceStart` 实际是"上一章长度"而非累加值（8 章实测 0/1697/4397/1117/7397…区间重叠），`ProgressModel.resolve()` 按其定位命中靠前章；切编码只是触发重开书的锚点解析。修复在 `ReaderActivity` 用 `charCount` 累加偏移替代（跨编码/跨分章规则不变），四处 resolve 全替换；老版本/听书服务的非累加锚点用 chapterKey/spineIndex 回退兼容。core 与 ReadingAnchor 序列化格式零改动，备份兼容保持。I-01（筛选提交集合）候选包已 PASS；R-01（排版预览取消）属 P1 范围、候选包不适用。DB/清单/manifest/.so/依赖块不变。
>
> **0.52.0 开发版（历史，真机补验修复：设置面板文案即时刷新）**。Android 17 真机补验发现：分组面板内点击「沉浸阅读」「跟随系统」后 pref 已生效但按钮文案仍显示旧值（v2.1 常驻分组面板新引入的回归）。给 `settingsItemButton` 加动态 label 重载，7 个状态项（音量键/调光/沉浸/主题/跟随系统/仅Wi-Fi预取/自动翻页）点击后自更新文案，onClick 行为与 Toast 逐字不动。EPUB 状态栏"不随正文纸色变明暗"经判定为产品口径（应用上下栏固定 Ui 浅色、两态均可读）结案不修。DB/清单/manifest/.so/依赖块不变。
>
> **0.51.0 开发版（历史，v2.2 播放类：入口重排）**。音频播放页按 v2 §3.4 重排：①新增 quickRow 常驻「歌词/队列 N/音效/更多」四个入口，歌词/队列/音效一次点按可达；②「更多」收进倍速（带当前值）、睡眠定时（带剩余时间）、添加文件、下一首播放、选择歌词、停止并退出；③歌词面板区分无歌词/纯文本（如实标注不伪作定位）/带时间戳（定位当前句），快照式不抢手动滚动；④队列面板只读展示「正在播放/接下来」，不改顺序不重建播放器；⑤音效面板分「均衡器」「动态与可视化」两组。播控逻辑/媒体键/焦点/插队/倍速/定时/频谱/降级文案零改动，debug 状态日志保留并新增歌词/队列面板 open/close 两条。DB/清单/manifest/.so/依赖块不变。
>
> **0.50.0 开发版（历史，v2.2 前置：debug 状态日志）**。为解除 v2.2 播放类门禁的数值类阻塞，加 debuggable-only 播放状态日志（`OL-PlaybackState` tag，运行时 `FLAG_DEBUGGABLE` 判断——本项目 AGP 8.13 默认不生成 BuildConfig，故不用编译期常量）：精确 `position`（毫秒）、播放器实例 create/release 计数、`setMediaItem` 重绑计数、面板开合事件。QA 可用 `adb logcat -s OL-PlaybackState` 采集门禁二所需的三个内部数值，替代原先不可得的 UI 采样。release 包无日志输出与字符串拼接，仅一次 boolean 字段读取；不改播放逻辑/队列/UI，URI 只打最后一段保护隐私。是 v2.2 播放类改造的基线前置版本。
>
> **0.49.0 开发版（历史，v2.1 P1 修复）**。修复 0.48 QA 门禁发现的 2 个 P1：①`showFavorites()` 施加珍藏筛选时清空了搜索关键词——改为仅 `#标签查询` 清空、纯文字关键词原样保留（清除筛选侧 0.48 已修，本次补齐施加侧）；②书卡标签 chip 从纯文本改为可点 pill（复用 `EXTRA_TAG` 标签回流，Button 自身消费点击不冒泡到开书），详情编辑页 pill 保留，两处入口并存。R-B-09「首页上一页未禁用」经漫画组读码+反证截图判定为 QA 场景误判（书库有 2 本漫画、qa043 是 series 末章确有上一兄弟章，保持 enabled 是正确行为），无代码改动。DB/清单/manifest/.so/依赖块不变。
>
> **0.48.0 开发版（历史，v2.1 阅读类：入口收敛 + 空态引导）**。按 v2 方案 + 三条发布门禁实施，改动前已在 0.47.0 采实机基线（33 证据）：①**书库空态三分支 CTA**（空库→导入、筛选无结果→清除筛选保留关键词、搜索无结果→换词聚焦选中），标签回流为新功能（详情可点标签→`EXTRA_TAG`→书库筛选，不叠加旧条件）；②**小说入口收敛**：顶部保留返回/书名/排版/听书/更多，查找/编辑/图文/标注管理/AI/阅读设置收进「更多」（标注管理命名区分"创建 vs 管理"，选中文本 ActionMode 原位不动）；页脚 cssStatus/themeStatus 改按需显示；设置面板 11 项分 4 组、按钮直绑处理函数消除 which 错配；③**漫画**：阅读方式拆成方向(LTR/RTL)+布局(单页/双页/封面单独)两级、映射原 coverMode+rtl 零新模型；首末页翻页禁用（跨章不误禁）；失败页就地提示+点页重试。DB/清单/manifest/.so/依赖块均不变。
>
> **0.47.0 开发版（历史，P1 修复：AMOLED 冷启动降级）**。修复 0.46 QA 真机发现的 P1：`ThemeResolver.clamp()` 原硬编码上界 2，未随 0.42 的 PRESET_COUNT 3→4 更新，导致 AMOLED（theme=3）会话内可选、冷启却被压回夜间档。现改为委托 `ThemePalette.clamp()` 单一真源，档位扩展不再漂移；`follow=true` 语义保持不变（跟随系统刻意不进 AMOLED）。补 `ThemeResolverTest` 5 checks + `ThemePaletteTest` 9 checks（含 theme=3 不降级断言）。DB/清单/manifest/.so/依赖块均不变。
>
> **0.46.0 开发版（历史，UI 优化第 1 批：地基）**。三项零交互变更的一致性补齐：①**语义色令牌按主题分档映射**（`ThemePalette` 新增 surface/accent/onAccent/selectedContainer 角色 API，4 档含 AMOLED 逐一对比度走查，最低 6.57:1 远超 4.5 门槛——令牌非固定 ARGB，避免 AMOLED 档不可读）②**主题档位名单一源化**（ReaderActivity 与 EpubActivity 共 3 处写死数组收敛到 `ThemePalette.presetName()`）③**无障碍 desc 全量补齐**（MainActivity 44 处、音频播放/退出按钮）。书架为固定 Ui 全局色、不随主题，其装饰色加注释归位而非强接主题映射；EPUB 边框色取主题字色、复用现成 `cssColor()` 保证 CSS 合法。DB/清单/manifest/.so/依赖块均不变。
>
> **0.45.0 开发版（历史，S 级借鉴续：本地音频睡眠定时）**。复用 TTS 的 `SpeechText.SleepTimer` 纯实例状态机（无 static 可变字段，音频侧 new 独立实例即与 TTS 天然隔离，TTS 文件零改动）；音频播放器加「睡眠 15/30 分 / 关闭」与倒计时文案，独立 ticker 不受 isPlaying 守卫影响、切后台/锁屏继续计时；抽公共 `pausePlayback()`（pause+abandonFocus+清 `pausedByFocus`）到点归一暂停，并防三个竞态：焦点恢复续播、自动切歌又响一声、ticker 守卫失效。core `AudioSleepTimerTest` 6 checks（含双实例隔离）。功能形态借鉴 Alger的「定时播放」，自有 Java 实现、零新依赖；DB/清单/manifest/.so/依赖块均不变。
>
> **0.44.0 开发版（历史，S 级借鉴续：页脚剩余时间 + 能力降级文案）**。两项纯 UI / 纯 core：①**阅读页脚「本章剩余字数 + 预计时间」**（按 `LazyChapterBook.Section.charCount` 与章内偏移估算，纯 JVM `ReadingPace` 换算，默认 400 字/分钟，复用原 progress TextView 不新增 View）②**音频能力降级明示**（音效面板常驻说明，三态 SUPPORTED/DEGRADED/BYPASSED，守住 0dB 位透明契约、非 PCM 不误报、`OL-AudioChain` 帧日志不变）。「无下一章提示」经研发核实已存在（`ReaderActivity.move()` 与 `ComicActivity.next()` 均有 Toast），判定无需改动。功能形态借鉴 liseur / spotifast 的事实性设计，自有 Java 实现，零新依赖；DB/清单/manifest/.so/依赖块均不变。
>
> **0.43.0 开发版（历史，S 级借鉴：排版三态 + 插队倍速 + 64 段频谱）**。四项源自第三批 14 项目对标：①**漫画排版三态**（单页 / 双页封面独占 / 全双页，算法下沉 `ComicSlots` 纯 JVM 并修正页码标签口径，借鉴 Komga/Houdoku 的封面偏移事实性设计）②**队列 Play next 插队**（插入到当前曲目之后，shuffle 两态均不丢）③**播放倍速**（0.75×–2× 五档，Media3 `setPlaybackSpeed`，每曲重建后重施）④**64 段对数频谱 + low/mid/high 三色**（FFT 1024→2048，采样率从硬编码 48000 改为 Media3 真实值，借鉴 spotify-player 的分带事实性设计）。功能形态只借鉴事实性设计，实现为 OpenLeaf 自有 Java，零代码复制、零新依赖；DB/清单/manifest/.so/依赖块均不变。
>
> **0.42.0 开发版（历史，阅读界面精修）**。三项纯 UI：①**AMOLED 纯黑主题档**（ThemePalette 第 4 档 #000000，liseur "OLED Black" 与 baca. "AMOLED Dark" 两批对标共同指向）②**沉浸式阅读**（下滑隐藏工具栏/底栏，上滑或停 1.2s 恢复，默认关）③**封面墙**（书架网格隐藏书名只留封面，prefs 持久化）。功能形态借鉴 liseur/baca./Folio 的事实性设计，实现为 OpenLeaf 自有 Java，零代码复制、零新依赖；DB/清单/manifest/.so/依赖均不变。
>
> **0.41.0 开发版（历史，漫画大图缩放）**。漫画阅读页点任意页进入全屏大图：双指缩放、双击 1x/2x 切换、放大后拖动平移、点击关闭还原。功能形态参考什锦铺（ch6vip/novel-sound）`comic_image_viewer` 的交互设计，**实现为 OpenLeaf 自有 Java `ZoomImageView`（Matrix + GestureDetector），零代码复制、零新依赖**。阅读主链 `showPage()` 未改，DB/清单/manifest/.so/依赖均不变。
>
> **0.40.0 开发版（历史，旧备份恢复 787 修复）**。此前 v5/v6 备份在含"书已删但统计行残留"的旧数据上恢复必报 `FOREIGN KEY constraint failed (787)`、整次回滚。根因：`reading_time.book_id` 有 `REFERENCES books(id)`，备份里 2 行 book_id 已不在 books 中。修复：恢复写入前按目标 books id（经重映射）过滤悬挂统计行，跳过并给用户非致命提示（Issue），合法统计照常恢复；core `BackupRestoreGuard` 3 checks 锁住规则。DB/清单/manifest/.so/依赖均不变。
>
> **0.39.0 开发版（历史，状态栏适配收尾）**。此前标注的"setStatusBarColor 在 targetSdk35+Android12 是 no-op"限制已修复：新增 `core/SystemBarsPolicy`（纯 JVM，按相对亮度定深色/浅色图标）+ `SystemBars.apply()`（**API 30+ 用 `WindowInsetsController.setSystemBarsAppearance`**，旧 API 保持 `SYSTEM_UI_FLAG_LIGHT_*`），三个调用点统一：`Ui.mount`（全局）/ `ReaderActivity`（按主题 paper 色）/ `PdfActivity`（CREAM，保留全屏布局标志）。背景色仍用 setStatusBarColor/NavigationBarColor，图标明暗由 WindowInsetsController 独立控制。DB/清单/manifest/.so/依赖均不变。
>
> **0.38.0 开发版（历史，阶段 3-B Y-2+Y-3）**。设计 Y 第二步：**读切换**——`LibraryDatabase.toBook` 的 title 改从 media_items 读（权威源），7 处调用全量对称传 db；media_items 无行时回退 books.title 保零回归，双读不一致写 `OL-Y2` 日志供观察期核对。**逻辑去重**——新增 core `MediaLibraryDedup` 做双表 title/kind 一致性判定（4 checks），books.title 正式标记为兼容列。**物理删列留独立评审**（books.file 仍用于打开书、sha256 不在 media_items，删列需重建表动 7 处 SQL，风险过高）。DB/清单/manifest/.so/依赖均不变。
>
> **0.37.0 开发版（历史，阶段 3-B Y-1，用户拍板设计 Y）**。统一媒体库第一步：DB v17→v18 建 `media_items` 影子表（path/mtime/size/kind/title/duration/cover），备份清单 v5→v6（v5 仍可读）；**双写**——5 处 books 插入点全部同步写 media_items（books 原字段逐字不变，零回归），core `MediaLibraryScan` 接线已就位的 `FileFingerprint/ScanDiff/diff`，目录导入页新增「增量差异」只读展示（不自动入库/删行）。设计 Y 终态（books 语义并入统一媒体库）分三阶段推进，本版为 Y-1 影子表，Y-2 读切换/Y-3 去重按验证结果后续执行。DB/清单/manifest/.so 变化仅 v18/v6，零新依赖。
>
> **0.36.0 开发版（历史，T1 拍板 = A：云端旁路）**。本版起，**应用默认仍完全离线，但新增一个默认关闭、需用户自带 API key 的「AI 单章摘要」实验性旁路**。开启后会把**当前章文本（最多 2000 字符）**发送到用户配置的第三方兼容端点；不上传整本、应用不代付、不收集内容、key 只存 `ai_settings`（不进备份、不写日志）。未开启/无 key/无网/超时都会**优雅降级到规则式 `DigestBuilder` 首句**，主流程不受影响。**注意：这是项目定位的变化——从"完全无联网"变为"离线可用 + AI 需联网并自带 key"**，设置面板首次开启时有完整隐私告知。零新依赖（HttpURLConnection + 系统 org.json），不动 DB/清单/manifest/.so。
>
> **0.35.0 开发版（历史）**。0.35.0 新增：漫画子目录分章（阶段 2-B 补遗）——含 `ch01/`、`ch02/` 等规整子目录的 CBZ 按目录分章，每章独立缓存目录（`sub-<eid>`）+ 独立进度，章末/章首自动切子章；无子目录的 CBZ 与 RAR 保持整包单章行为不变。`subchapters.json` 支持 force-stop 冷启动恢复。`ComicChapters.fromEntryNames` core 算法（0.34 已就位）本版接入 UI。DB/清单/manifest/.so/依赖均不变。
>
> **0.34.0 开发版（历史）**。0.34.0 新增：阶段 2-B 下半场——漫画跨章连读（同书库 comic 书按标题自然序成系列，翻到章末自动进下一章；缓存按稳定章节 ID 命名并保留当前±1，不再打开新章就删光旧章页；force-stop 后从缓存秒开并恢复进度）；CBR/RAR 支持（core 章节推断 `ComicChapters` + 缓存策略 `ChapterCache`，Android 层 `RarArchive` 走 junrar 7.5.3；ZIP/CBZ 路径不变，7z 仍后置）。debug APK 因 junrar 由约 7.39MB 增至约 7.51MB。DB/清单/manifest/.so 不变。
>
> **0.33.0 开发版（历史）**。0.33.0 新增：阶段 2-B 上半场——漫画成为书库一等公民（DB v16→v17：`books` 加 `media_type` 默认 `'book'` + `page_count`/`cover_entry` 可空列，文字书旧行逐字不变）；备份清单 v4→v5（v4 仍可读）；CBZ/ZIP 可走既有导入链路进书架（引用模式、SHA-256 去重、页数/封面入库、复用 folders/tags），详情页打开路由到漫画阅读器。跨章连读与 CBR/RAR（junrar）留下一版本。**Q2 采纳路线 1（books 加 media_type，漫画与文字书共用 folders/tags），Q3 采纳先支持 RAR**（本版先给明确提示，下版落地）。
>
> **0.32.0 开发版（历史）**。0.32.0 新增：阶段 2-A 音频内核——5 段 peaking EQ（core `AudioEq`，0 dB bit 透明、非法采样率退化为单位增益、NaN 不传播）+ softClip 峰值限幅 + 实时频谱（core `AudioDsp.SpectrumAnalyzer` 旁路采样，零 `RECORD_AUDIO` 权限）；`AudioProcessorChain` 继承 Media3 `BaseAudioProcessor`，注入自定义 `DefaultAudioSink` 并**显式关闭 audio offload**（否则处理器被静默绕过）；音效面板 5 段滑块/限幅/频谱开关，配置存 `audio_player` prefs，默认全关走原构造零回归。音质需真机听感验证（模拟器无音频输出）。不改 DB/清单/manifest/依赖。
>
> **0.31.0 开发版（历史）**。0.31.0 新增：媒体源视频落盘——视频播放页「下载到本地」复用现有 `DownloadUseCase` + `AssetDownloader` + `jobs` 任务中心（`kind=download`、`source_tree=media-video`），下载完成后写 `media_dl_index` prefs 轻量索引，首页「已下载视频」可跨会话播放/删除。索引 key 用 `SHA-256(sourceId|itemId)`（与可能带一次性签名的 stream URL 无关），只存相对路径并在读取时做 canonical 目录校验；文件丢失或损坏自动从索引移除。明确边界：仅前台下载、单文件 512 MiB 上限、失败不自动重试。不新增依赖、不改 DB schema。
>
> **0.30.0 开发版（历史）**。0.30.0 新增：阅读页自定义背景色 / 字色（排版面板 8 色色板 + 恢复预设，TXT/MD 正文与 EPUB WebView 同步生效；自定义组合对比度低于 WCAG AA 4.5:1 时明确提示）；无障碍基础（对比度保护 + 可点击控件 contentDescription 补漏，不引入 AccessibilityService）；OPDS 单次批量下载上限可配（10 / 20 / 50 / 不限，默认 20）；歌词多格式（LRC / 增强 LRC 一行多标签 / SRT / TXT，UTF-8 严格解码失败回退 GB18030，空/不支持格式保留当前歌词）。新配置走 `reader` prefs：`custom_bg_color` / `custom_ink_color` / `opds_batch_limit`；三套预设默认渲染与 0.29.0 逐字一致。
>
> **0.29.0 开发版（历史）**。0.29.0 新增：字体管理增强三项——多字体收藏（用户自带 TTF/OTF 内容哈希去重、最多 20 个、单文件 16 MiB、可重命名/设全局默认/删除并回落）、按书单独指定字体（`font_book_<bookId>` 覆盖全局，清除或被删后回落，跟随系统态不干预）、字体预览卡片（原创示例文本在独立预览 TextView 中渲染，损坏字体灰化禁用）。`font_library` 键不存在时逐字沿用 0.28.0 原字体路径，老用户升级零感知；legacy 单字体不移动文件、旧键保留、惰性迁移。仅对 TXT/MD 正文生效，不内置、不下载字体。
>
> **0.28.0 开发版（历史）**。0.28.0 新增：智能排版预设（紧凑 / 标准 / 宽松 / 小说 / 漫画，一键套用后仍可逐项微调，"标准"预设即 0.27.0 默认，升级零回归）；目录标题关键词实时筛选与当前章高亮；文本编码手动兜底（自动 / UTF-8 / GB18030 / UTF-16 / Big5，按书记忆，仅重解码显示、不改源文件）；段落重排（合并硬换行断段、折叠重复空行、智能首行缩进判定，默认关，仅 TXT/MD 正文，标注与搜索锚点经偏移映射保护）。四项配置均存 `reader` SharedPreferences，默认态与 0.27.0 逐字一致。
>
> **0.27.0 开发版**。0.27.0 新增：TXT/MD 正文自定义字体（SAF 选择用户自带 TTF/OTF，跟随系统 / 内置默认 / 用户字体三态，仅作用于 TextView 正文）；TXT 章节识别规则档位（保守 / 标准 / 宽松 / 自定义正则，实时命中预览并重建目录，默认保守档与 0.26.0 完全一致）。通过「导入 → 添加文件」或「扫描文件夹」选择 TXT、MD、EPUB、PDF、MOBI/AZW3（无 DRM）。0.11.1 新增：仅 Wi-Fi 预取门控（移动网络不自动预取后续章节）；带版本清单的书库备份与恢复（逐项 SHA-256 校验、哈希去重、进度与标注迁移）；EPUB 原书样式开关与 CFI 结构锚点（切换图文/样式后位置不丢）；下载可验证时的断点续传；文本/漫画/听书时长分列统计与稳定事件键去重；书源规则变化一键重新解析；音量键门控与系统大字体等无障碍改进。从 **0.10.2 起导入改为「直接引用原文件」**：书库只登记系统文件选择器授予的原文件位置与书籍元数据，不再复制内容到应用私有目录；阅读时直接访问原文件，文件移动、删除或授权失效后需在详情中重新关联相同内容的文件。系统文件提供器不支持随机读取时，应用使用有大小限制的临时缓存。旧版本已导入的副本继续可读；`.olbook` 导入仍会解包保存独立书籍副本。0.14.0 新增：MOBI/AZW3 导入（无 DRM）、本地视频播放、章节树内本地思维导图。0.15.0 新增：搜索框防抖（快速输入不反复渲染书库），漫画大包改在后台线程载入（首开不卡 UI）。0.16.0 新增：想法区提要导出 Markdown、章节树已读置灰，OPDS 下载文案纠正，搜索框无障碍描述补漏。0.17.0 新增：EPUB 打开改流式章节索引，消除大书全本建索引的内存峰值（多章大书在受限堆下可正常打开；单个超大 XHTML 条目仍有单章瞬态峰值，需内存充裕设备）。0.18.0 新增：MOBI / AZW3 打开也改流式章节索引，消除 Java 侧全本章节聚合峰值；native 单段解析瞬态仍在，超大文件建议内存充裕设备。至此 TXT / MD / EPUB / MOBI / AZW3 主流文本格式全部流式打开。0.19.0 为「信任修复」版，主题只有一条：**界面上说的事必须真的能做到**。任务中心的「重试失败项」「停止任务」此前只改数据库状态、无人执行，现在有了真正的重试执行器（可取消、可停止、进度自动刷新，仅支持文件夹导入与拖入导入，下载任务如实告知不支持）；书架备份会列出确实缺失的书文件，而不是跳过并报成功；标注导入不再把写入失败算成功，超出上限的条数如实提示；整库统计的「清空」现在真的清空（此前漏删一张表）；睡眠定时器的「本章结束」此前判在章首，会在刚念完第一句就停，现在判在章末；朗读中按停止不再弹「朗读失败」的假信号。0.20.0 是「信任修复」的收尾版，把 0.19.0 留下的两处做不到和一处不可信补掉。任务中心此前只对「有失败项」的任务给继续按钮，导入被取消后剩余未处理的书就再也捡不起来，现在只要还有未处理项就显示「继续未完成项（N）」，点下去真的从断点往下跑。书库备份此前不含阅读分列会话，跨设备恢复后「文本/漫画/听书」三列恒为 0，现在整表随备份走；恢复时同一本书同一天的时长改为覆盖而非叠加，两台设备都读过同一本书也不会出现分列合计大于总时长，且备份清单版本升到 2——旧版应用读到新备份会明确拒绝，而不是静默丢掉统计再报成功。设备插桩套件里 4 处写死的过期常量（20/80 MiB 上限、数据库版本 8、导出样本大小）与一条断言已于产品行为不符的检查项一并清理，可执行的检查从 9 项恢复到 51 项，重新能当门禁用。0.21.0 把听书从「朗读选中文本」升级成真正的后台播放：TextToSpeech 移到前台服务，锁屏与切后台都继续朗读，通知栏可播放/暂停、上一章/下一章；缺 PARTIAL_WAKE_LOCK 时锁屏后CPU 休眠会把逐句推进的回调冻在两句之间，这次一并补上。可以从阅读页「听书」或详情页按上次位置起听，按章懒加载不整本进内存，进度写回阅读页同一套 chapter_/anchor_/progress_ 键，听书时长计入 AUDIO 分列。从书架/详情进入时，退出页面不再中断朗读。设备插桩新增 6 项播放路径检查（51 → 57），补上此前播放与朗读零覆盖的盲区。0.22.0 让统计分列不再有两列结构性 0：漫画与本地音频按文件的稳定指纹归属，写独立媒体表与合计表，和书库阅读一起计入文本/漫画/听书三列；总时长查询改成书与非书两路合并，避免分列合计大于总时长。媒体 id 用确定性哈希，跨设备稳定、恢复时不重映射。数据库升到 16，备份清单升到 3，新增两张表随备份走。设备插桩再加 6 项归属回归，总数 57 → 63。0.23.0 修掉「听一段再回阅读页，旧位置把新进度覆盖回去」：听书写位置时带一个外部修订号，阅读页回前台发现修订号变化就按新锚点重定位；若是同一本书仍在后台朗读，回阅读页即停播，消除双写。顺手清理三处零引用死代码：VideoPlayerActivity、PrefetchFollow 里的 ChapterPrefetch/Follow 及其专属测试组。不改数据库结构。0.24.0 补 PDF 渲染侧：分档缩放（按钮 + 双指，按档重渲染而不是拉大位图）、页面反色、扫描版白边裁剪。白边按采样网格找内容外接矩形，只在能省下至少 8% 面积时才裁，避免把满页排版误裁。选项存入 reader prefs。目录与文本层搜索仍需引库，单独立项预研。0.25.0 补上备份恢复的端到端证据：此前 51 项插桩一项都没测过 LibraryBackup/LibraryRestore，而界面承诺 SHA-256 校验、不部分写入、ID 重映射与统计迁移。新增隔离双库的真实导出→恢复往返插桩，覆盖清单结构、书籍/进度/标注、统计与媒体表、重复恢复幂等、篡改载荷拒绝。0.26.0 让在线书追更变成真能力：「检查在线书更新」改为真抓远端目录、按章节 URL 集合比新章，不再只比书源规则版本；书架长按图书新增「检查更新」入口，发现新章显示角标并可一键重新解析（复用 OnlineBookReparser，保留进度与缓存）。书源页那句「可在书架中检查更新」不再是空承诺。
>
> 详情页支持 200–300 字书评，随 `.olbook` 与标签共同导入导出；导出可填写分享者署名。导入遇到书评冲突时，外来书评不会覆盖本地书评，而是按「分享者 — 书 — 书评」移入书架的「想法」区。在线书源见 [Legado 书源说明](LEGADO.md)，音乐和漫画源配置见 [媒体源接口说明](SOURCES.md)。下方个别段落仍描述旧版「复制到书库」行为，已在对应条目中逐条标注；以本节与代码为准。

设备验收使用隔离 QA 包和专用夹具，按当轮任务指定设备与序列号。详见[设备测试说明](TESTING.md)。

## 已实现

| 模块 | 功能 |
| --- | --- |
| 本地书架 | 自建 / 重命名 / 删除文件夹、多选批量归档 / 移动 / 移出、三种排序、来源目录、全局搜索、按「★ 珍藏」筛选，每页合计 40 项 |
| 书架删除 | 每本书的可见删除入口；仅删应用副本，或逐项勾选、核对并确认删除原文件 |
| 文件夹批量添加 | TXT / MD / EPUB / PDF、结果勾选、格式筛选、进度与取消、SHA256 内容去重；单次最多发现 10000 个候选 |
| TXT / MD | UTF-8 / GB18030 / 带 BOM 的 UTF-16，中文章节识别，长章切分 |
| EPUB | 纯文字与图文双模式：按 OPF spine 顺序，章节选择，内嵌位图、表格、注音及白名单基础 CSS；插图可点开放大查看 |
| 文字阅读 | 滚动阅读，目录，前后章，14–40 sp 字号，纸白 / 暖纸 / 夜间主题，阅读位置保存；行距 / 段距 / 字距 / 页边距 / 对齐 / 首行缩进可调，简繁一键转换；护眼提醒（关 / 30 / 45 / 60 分钟）与命名配色方案（最多 8 条）在可视选项中设置 |
| 书内查找 | TXT / EPUB / MD 的全书或当前章搜索，字面 / 正则 / 全词 / 附近词四种模式，大小写选项、章节分组折叠、上下文高亮、点击定位与前后匹配 |
| 阅读位置与标注 | 结构锚点（章节 + 源偏移）+ 按章节字节加权的全书进度；持久书签 / 高亮 / 下划线 / 删除线 / 笔记，5 色可选，按章 / 按时间排序与颜色筛选 |
| 阅读自动化 | 多档自动翻页（4 / 8 / 15 / 30 / 60 秒），可选音量键翻页；任意操作重置计时，退出暂停 |
| 阅读记录 | 本机记录每日阅读时长，今日 / 累计 / 连续天数、近 7 日柱状图、近 12 周热力图与书籍时长榜 |
| 想法区 | `.olbook` 导入遇到不同书评时，外来书评按「分享者 — 书 — 书评」保存，不覆盖本地书评；卡片式展示（分享者头像 / 时间 / 书名标签 / 书评可展开），可长按删除或清空 |
| 数据与任务 | 书籍身份 / 资产位置 / 内容版本三者分离；编辑覆盖登记新版本并同步指纹；批量导入与 OPDS 下载共用持久化任务检查点，可中断续跑不重复入库；写入中断由 pending_write 账本在冷启动时幂等收敛 |
| PDF | 系统 PdfRenderer 逐页显示，前后页，页码跳转；页码跨重启恢复，纵向位置仅在旋转等配置变更时恢复 |
| 网络阅读 | HTTPS 静态网页，返回 / 刷新 / 文字缩放，最多 200 条网址收藏，长按移除收藏 |
| 在线书源 | Legado JSON 书源搜索 / 详情 / 目录 / 单页正文（含封面缩略图），OPDS 目录浏览，音乐 / 漫画 JSON 源 |
| 本地文件 | 系统选择器授权目录下浏览、新建文件夹、重命名、删除单文件；TXT / MD 编辑与本地音频前台播放 |
| 阅读中编辑 | TXT / MD 阅读页可直接进入编辑器，支持全文替换、清理乱码、另存副本；有写入授权时可覆盖原文件并回到阅读页刷新 |
| 笔记导出与标注导入 | 阅读页「标注」菜单可导出书评 / 标签 / 标注 / 想法为 JSON / Markdown / TXT / CSV（GBK），也可从 JSON 导入标注，不覆盖已有书评 |
| 初次体验 | 内置原创示例短文，可离线直接阅读 |

网络阅读是基础浏览入口；在线书源由用户自行配置，**不内置第三方内容站，不支持自动更新、离线网页下载、脚本书源或登录**。

## 书内全文查找

打开 TXT / EPUB / MD 书籍后，点击阅读页顶部 **查找**：

1. 输入关键词，选择 **全书** 或 **当前章节**；可开启区分大小写。输入停止后自动查找，也可点击搜索。
2. 结果按章节分组，章名右侧显示命中数，点击章名展开 / 折叠；卡片显示前后文，关键词以强调颜色显示。
3. 点击具体结果，返回阅读页并定位到对应章节和文字；正文高亮全部已列出的匹配，当前匹配单独强调。
4. 阅读页可点击 **上一个 / 下一个** 在匹配间循环，或打开结果列表；**清除**取消高亮并保留当前阅读位置。

采用纯字面匹配，不使用正则、不跨章节拼接匹配，支持重叠命中。每次最多显示10000处，超过时明确提示；关键词最多256个UTF-16代码单元。原文偏移保持UTF-16身份，英文大小写匹配不通过lowercase重写文本，避免索引偏移错误。搜索解析和扫描在后台线程执行，旧关键词任务会取消并丢弃迟到结果。

当前搜索范围是已经导入的一本流式文本书籍；不是书架标题搜索（在书架搜索框），也不是「发现」页的在线书源搜书，暂不支持 PDF 文本层搜索 / OCR。搜索结果预览和取消不写阅读位置，只有明确点击结果返回正文后，正常阅读进度才随页面位置保存。

运行 `python validation/run-core-tests.py` 可执行包含 `BookSearchTest` 在内的核心回归。

## 书架自主整理

0.5.0 加入应用内书架整理，不改变手机原文件的位置：

- **新建文件夹**：在书架顶层建立自己的分类，也可在现有文件夹里新建子分类。文件夹名称不可为空、包含斜杠或与同层名称重复。
- **整理 / 多选**：进入整理模式，勾选书籍；可选择当前页、取消选择，选中项可跨分页保留。切换目录或改变搜索范围会清空选择，避免把不同位置的移动语义混在一起。
- **归档到**：把选中书籍加入目标文件夹，保留它们原来的归档位置。同一本书仍只有一个应用副本和阅读进度。
- **移动到**：在具体文件夹内操作时，只移出当前文件夹并加入目标，其他归档位置保留；在“全部书籍”、全局搜索或“未分类”中操作时，会在确认后改为只归档到目标目录。
- **移出文件夹**：撤销当前文件夹的归档关系；在全局范围则撤销所选书籍的全部归档。书籍保留，可在“全部书籍”查看；没有任何目录关联时显示在“未分类”。
- **文件夹管理**：长按文件夹可以重命名或删除。删除文件夹会同时删除下级文件夹的归档关系，但保留书籍、阅读进度和原文件；若某书没有剩余归档位置，就回到“未分类”。
- **排序**：书名、最近导入或最近阅读；排序选择会保存。最近阅读从该版本开始记录，不会伪造旧书的打开时间。

移动 / 移出均需要确认操作范围，不会调用原文件删除接口。批量操作使用单个 SQLite 事务，包含无效书籍或目标时不会只移动一部分。来源目录和自建文件夹可以同时使用；来源显示名与系统目录身份分开保存。

### 珍藏筛选
在书籍详情页勾选「珍藏」后，书架模式行的「★ 珍藏」按全部书籍范围集中显示这些书，列表 / 网格卡片以星标标识。筛选状态会保存；可与书名 / 标签搜索叠加，切换「全部书籍 / 文件夹 / 最近阅读」或按返回键即退出筛选。筛选只改变展示，不修改归档、进度或原文件。

## 从书架删除文件

每本书的卡片都有 **删除** 按钮，长按书籍也可进入同一页面：

1. **仅从书架移除（保留原文件）**：确认后删除书籍记录、阅读进度和所有文件夹归档关联；原文件不删除。旧版本遗留的应用内副本会一并删除。
2. **删除选中的原文件及书架副本**：先勾选明确的来源路径，再确认删除范围。应用重新核对原文件的 SHA256 与书架记录一致，然后通过系统文档提供器删除；所有选中项均成功后才移除书架副本。未勾选的其他来源文件保留。

原文件删除不可撤销。一个来源失败时，已成功删除的原文件不会自动恢复；书架副本与进度保留，并显示成功 / 失败详情，失败项不会自动重试。源文件已经变化或选择了其他内容时，应用拒绝删除。

0.4.0 会记录新导入及重复导入文件的来源。同一文档的 tree URI 与直接 document URI 按文档身份去重。同内容的不同源文件分别列出，需要逐项选择。SQLite v1 / v2 升级到 v3 只新增来源表，原书籍、目录及进度不变。

旧书没有记录来源，或原有授权只有读取权限时，可点 **选择或重新授权原文件**，用系统选择器选择正确原文件；系统授予的读写权限是删除的前提。应用会先核对内容，记录来源后仍需再次勾选并确认，不会因为重新授权就立即删除。若文件提供器不支持删除、授权失效或文件已不存在，会显示错误并保留书架副本。

此功能不申请管理所有文件权限，不删除目录，不扫描未授权位置。每次最多勾选 500 个来源，未勾选的原文件保持不变。测试只对应用自己创建的合成文件执行真实删除，不会删除用户书籍。

## 导入后按文件夹归档

0.3.0 起，从文件夹批量导入的书籍自动保留来源目录层级。例如选择 `Books`，其中有 `小说/科幻/一本书.epub`，书架显示为：

```text
来源文件夹
  Books
    小说
      科幻
        一本书
  未分类
```

- 书架默认进入“来源文件夹”，点击文件夹逐级浏览；使用“返回上一级”或顶部路径导航返回。目录数量标注“当前层”，不把子目录中的书籍数算作直接藏书数。
- “全部书籍”和全局书名搜索可以跨目录查找，书籍在全局只显示一次。清空搜索会回到原目录。
- 同一本书从不同目录导入，会在对应的多个归档目录下显示，但只保留一条书籍记录和同一份阅读进度。重新扫描同一个来源不会重复建立书籍或目录关联。
- 两个来源目录即使名称相同，也按系统授权 URI 分开保存，不仅凭名称合并。
- 旧版书籍和新增单文件导入的书籍先放在“未分类”。旧版没有记录来源，无法凭空恢复历史目录；重新扫描原目录并点击导入，就会通过内容去重给已有书籍补充归档，不重置进度。应选择与预期归档一致的上级总目录。
- 归档是应用数据库中的整理关系，不会移动或改名手机原文件。书架删除入口提供两种范围：仅移除应用副本保留原件；或另外勾选并确认删除对应原文件。删除书架副本会同时移除所有归档关联及进度。
- 可新建、重命名和删除书架文件夹；来源目录的重命名只改变应用显示名，重新扫描不会覆盖。删除来源归档后再扫描该来源，会重新创建来源归档。暂不提供文件夹整体拖拽移动或跟随手机原目录自动同步。

## 导入设置页

文件夹导入页提供以下设置：

- 文件夹：选择目录或扫描上次授权目录。
- 文件格式：EPUB、PDF、TXT/MD、MOBI/AZW3，可按格式取消勾选；扫描器会递归目录。
- 文件大小上限：单文件（EPUB / PDF / TXT / MD / 书包）最高 512 MiB，默认勾选阈值 512 MB；TXT/MD 超过 32 MiB 时导入校验自动切换为流式逐行校验，不保留整本解码文本，避免导入阶段 OOM。超阈值的候选不默认选中，可手动勾选尝试。
- 直接引用原文件（不复制到书库）：当前版本固定开启且不可取消。导入只登记原文件 URI、内容哈希与书籍元数据，阅读时直接访问原文件；手机原文件不会被修改。移动、删除原文件或撤销目录授权后需重新关联。SHA256 去重、阅读进度和删除前的内容校验仍基于原文件。旧版本遗留的副本继续可读。
- 自动导入此文件夹中的新书：保存该偏好作为后续能力入口；当前版本仍需要手动点击扫描，应用保持运行不代表已实现系统级后台监视。
- 从子文件夹创建分组：默认开启，作为**新导入的默认值**；关闭后，扫描到的文件默认归档到所选导入文件夹的直接层级。

筛选只改变结果列表显示，导入范围由勾选状态决定。扫描结果标题显示 `扫描结果（N）`，下方显示总数、选中数量、大小、重复和失败统计。点击 **导入选中的文件** 后先出现 **导入确认** 弹层，列出选中数量与预计大小，并可单独调整 **同时导入目录分组信息**；该确认值只作用于本次导入，并会回写为下次默认值。

1. 在书架点击 **扫描文件夹**，进入批量导入页，再点击 **选择文件夹**。
2. 在系统选择器选择书籍所在的目录，授予读取权限。扫描会包含该目录下的子文件夹。
3. 在扫描结果里按 TXT / MD / EPUB / PDF 筛选，勾选需要的文件，点击 **导入选中的文件**。
4. 等待添加完成，查看已添加、重复、失败统计；返回书架后可按书名搜索。重复内容会保留已有书籍及其进度。

`.olbook` 书包只能通过「添加文件」导入，目录扫描不识别该扩展名。书包清单为 schemaVersion 3，包含可选的分享者署名；导入时若外来书评与本地书评不同，外来书评进入「想法」区并按「分享者 — 书 — 书评」展示，本地书评与其他标签 / 归档仍正常合并，批量导入完成后自动返回书架。

“添加文件”仍保留原来的单次最多 20 个文件选择入口；**目录扫描不受 20 本限制**。默认勾选扫描结果，可手动取消不需要的文件。按 SHA256 比较内容，文件改名或出现在多个子目录中仍会去重；只同名但内容不同的文件可以分别添加。首次升级后第一次导入，会先计算旧书籍的内容哈希。

支持重新扫描上次已持久授权的目录；授权失效时需要重新选择。部分 Android 版本不允许直接授权存储根目录、Download 根目录及 Android/data 等区域，可在可授权的“Books”等子目录中存放书籍。应用不申请“管理所有文件”权限，也不绕过系统目录限制。

为避免异常目录无限遍历，单次最多扫描 100000 个条目、发现 10000 个匹配文件、递归 128 层；触及限制会显示提示，可改选更小的子目录继续导入。目录环与重复文档 ID 会跳过；子目录读取失败会显示问题，不丢弃已发现文件。

扫描和导入在后台工作线程执行，旋转屏幕保留当前会话。可以停止任务，已成功入库的书籍保留；正在进行的一次电子书解析需结束后才能响应取消。会话不是持久后台下载服务，系统杀掉进程后不会自动恢复任务，可重新扫描，已入库内容会去重。当前版本只登记原文件引用，不需要为每本书预留应用内副本空间，但原文件必须保留在授权目录内。

### 调试版隔离回归测试

调试 APK 中包含可选的原生 Instrumentation 测试与受系统权限保护的合成 DocumentsProvider，不随 release 版本编译。测试使用独立 Context 和缓存路径。按[设备测试说明](TESTING.md)核对隔离 QA 包及设备后，将 `<serial>` 替换成指定设备序列号。

```sh
adb -s <serial> shell am instrument -w org.openleaf.reader.localreaderqa/org.openleaf.reader.BulkImportInstrumentation
```

测试覆盖嵌套目录、文档 ID 环和去重、坏子目录、扫描取消、深度与候选上限、1050 个候选、1050 本真实入库、旧 JSON / 备份迁移、坏索引拒绝、内容去重和取消清理；另含六项归档回归：目录层级、多目录共用书籍与进度、同名不同来源隔离、SQLite v1→v2 升级、非法相对路径拒绝、删除与取消后的关联一致性。是否已在设备实际通过，以验证记录为准。

## 运行与构建

应用支持 Android 8.0（API 26）及以上版本，`compileSdk 37`，`targetSdk 35`。本地可使用与 [CI](.github/workflows/android.yml) 一致的环境。

- Node.js 22.13.0 及以上的 22.x 版本和 npm。React Native 0.88.2 与 Metro 声明的 Node 范围为 `^22.13.0 || ^24.3.0 || >=26.0.0`，React 固定为 19.3.0。
- JDK 17、Android SDK Platform 37.0、Build Tools 37.0.0、NDK 27.0.12077973 和 CMake 3.22.1。项目使用 Gradle Wrapper 9.4.1 与 Android Gradle Plugin 9.2.1 内置的 Kotlin 支持。
- 运行核心回归还需 Python，CI 使用 3.12。

Android 宿主通过 `ReactHost` 加载打包进 APK 的 `app/src/main/assets/index.android.bundle`。项目直接使用 React Native 和 Hermes 的预编译 AAR，Gradle 不会自动打包 JavaScript。首次构建或锁文件变化后运行 `npm ci`，每次修改 RN 代码或依赖后都要在构建 APK 前运行 `npm run bundle:android`。

Gradle 使用 AAR 提供的头文件和共享库编译 [RN 启动入口](app/src/main/cpp/rn/OnLoad.cpp)，生成 `libappmodules.so`，让 `DeviceInfo` 等核心模块可供 JS 调用。业务桥接继续由 `OpenLeafNativePackage` 注册。升级 RN 时，请同时核对 `app/build.gradle` 中的 RN 和 Hermes 坐标，`npm test` 会将它们与安装包中的版本比较。

### Android Studio

1. 用 Android Studio 打开本目录（含 `settings.gradle`）。
2. 设置 Gradle JDK 为 17，通过 SDK Manager 安装上述 SDK、Build Tools、NDK 和 CMake。
3. 在项目根目录执行 `npm ci` 和 `npm run bundle:android`，完成 Gradle Sync 后构建 `app`。

首次同步需要网络访问 Google Maven 和 Maven Central。`local.properties` 可配置本机 `sdk.dir`，不要提交该文件。项目已在 `gradle.properties` 中设置 `android.overridePathCheck=true`，仅跳过 Windows 路径预检查。

### 命令行

先设置 `JAVA_HOME` 和 `ANDROID_HOME`，将对应工具加入当前终端 PATH。在本目录运行以下命令，Windows PowerShell 下将 `./gradlew` 换成 `.\gradlew.bat`。

```sh
sdkmanager "platforms;android-37.0" "build-tools;37.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
npm ci
python validation/run-core-tests.py
npm test
npm run typecheck
npm run bundle:android
./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
python validation/check-rn-apk.py
```

Wrapper 首次运行会下载固定版本并校验 SHA-256，无需全局安装 Gradle。核心回归可单独运行，`DigestExportTest` 需要通过 `ANDROID_HOME` 或 `ANDROID_JAR` 找到 `android.jar`。结果见 `build/core-baseline/results.json`。

需要构建隔离 QA 包时，使用同一份 bundle 另行执行以下命令。

```sh
./gradlew --no-daemon -PlocalReaderQa :app:assembleDebug --console=plain
python validation/check-rn-apk.py
```

若 Windows 用户目录含中文，Prefab 可能在 `configureCMakeDebug` 报 `CXX1429` 并打印截断的命令。此时可用 `python validation/build-android-windows.py` 执行上述默认 Gradle 检查，加 `--qa` 构建隔离包，或加 `--android-test` 同时构建隔离 QA 应用和 instrumentation APK。[脚本](validation/build-android-windows.py)在构建期间用 `subst` 为当前用户目录分配临时盘符，并在退出时解除映射。目录外的项目或工具路径需自行确保可被原生工具识别。

两种构建共用 `app/build/outputs/apk/debug/`。[产物检查](validation/check-rn-apk.py)按当轮 `output-metadata.json` 逐包检查 JS bundle 内容和各 ABI 的 RN 启动库。需要保留两套产物时，先将第一套复制到独立目录。

| 构建方式 | 应用 ID | APK 文件 |
| --- | --- | --- |
| 默认 Debug | `org.openleaf.reader.w05comparenew` | 每个 ABI 一份 `app-<abi>-debug.apk` |
| 隔离 QA（`-PlocalReaderQa`） | `org.openleaf.reader.localreaderqa` | 多 ABI 合包 `app-debug.apk` |

调试签名仅适合开发。[GitHub Actions](.github/workflows/android.yml) 按[变更范围](DEVELOPMENT_WORKFLOW.md#ci-变更类型门禁)选择 core、RN 测试、类型检查、bundle、Android Debug 构建、单元测试和 Lint。无法可靠分类时运行全量检查。`Required checks` 汇总结果，实际执行情况见对应提交的工作流记录。

## 代码结构

```text
app/src/main/
  java/org/openleaf/reader/
    RnShellActivity.kt      React Native 外围界面的原生宿主
    OpenLeafApplication.kt  ReactHost 初始化与原生包注册
    OpenLeafNativeModule.kt RN 到原生页面与能力的桥接
    BookStore.java          原文件引用、内容哈希、来源记录、安全删除及兼容迁移
    BookDetailActivity.java 详情：封面、简介、标签、书评、珍藏、导出 .olbook
    BookMetadataStore.java / BookReview.java / CoverFiles.java  元数据、书评、封面
    TaggedBookPackage.java  .olbook ZIP 包的校验与导入导出
    PickerImport.java       单文件 / 多文件选择的后台导入任务
    DeleteBookActivity.java 删除范围选择、原文件授权、逐项确认及失败处理
    OrganizeBooksActivity.java 多选书籍整理、目标目录选择与文件夹管理
    LibraryDatabase.java    SQLite 书架、来源目录、书籍多目录关联、元数据与哈希索引
    DirectoryScanner.java   已授权目录的递归扫描
    FolderImportActivity.java 扫描结果选择、批量导入进度与本地文件偏好
    ReaderActivity.java     TXT/MD/EPUB 纯文字阅读、主题、位置与书内查找跳转
    EpubActivity.java / EpubImagePreview.java  EPUB 图文版与插图查看器
    PdfActivity.java        PDF 渲染与翻页
    BookSearchActivity.java 按章节分组的书内查找结果
    WebActivity.java        受限 WebView 网页入口
    LegadoActivity.java / LegadoClient.java  Legado 书源搜索、目录与正文
    CatalogActivity.java / CatalogClient.java  OPDS 目录浏览
    MediaSourceActivity.java / MediaSourceClient.java  音乐 / 漫画 JSON 源
    LocalFilesActivity.java / LocalTextEditorActivity.java / LocalTextDocument.java
                            本地文件浏览、文本编辑与音频播放
    BookAccess.java         引用文件与旧副本的统一读取入口
    Ui.java                系统控件与界面配色
    core/BookParser.java   无 Android 依赖的 TXT/MD/EPUB 解析器（纯文字与图文）
    core/BookSearch.java   字面全文匹配与原文位置锚点
    core/TextChapterHeadings.java  中英文章节标题识别
  assets/index.android.bundle  RN 打包产物
  assets/welcome.txt       原创示例内容
rn-shell/
  src/screens/             书架、发现、媒体、个人四个 RN 主屏
  src/specs/                TypeScript 原生桥接口
core-tests/               纯 Java 测试及边界说明
examples/                 媒体源 JSON 示例与本地协议测试服务
validation/               回归脚本与验证记录
.github/workflows/        持续集成配置
```

## 数据与隐私

- 导入通过系统文档选择器，无需广泛存储权限。当前版本只登记原文件引用，原文件保留在你选择的位置；只有在你选择“删除原文件”、勾选具体来源并确认后，才会通过系统文档提供器删除对应原文件。旧版本导入的副本仍位于应用私有 `files/books/`。
- 元数据保存在 SQLite；从旧版升级时事务性迁移 AtomicFile 管理的 `files/library.json`，保留原书 ID、原书文件、进度与旧索引。阅读设置、位置、收藏保存在 SharedPreferences。不可随机读取的源会使用有大小限制、随书生命周期清理的临时缓存。
- 本地阅读无须联网。网络权限用于用户主动打开网页；网站仍会收到网络请求、IP 等常规连接信息。
- WebView 关闭 JavaScript、Cookie、DOM storage、本地文件及 content URI 访问；不提供 JavaScript bridge，不忽略证书错误，不允许明文 HTTP 导航。
- 无云同步或导出，已关闭系统备份。**卸载应用会删除书籍副本、进度和收藏**，请保留原文件。
- 未对应用内书库副本额外加密，依赖 Android 应用沙箱。

## 格式边界

- 单文件最多 512 MiB（EPUB / PDF / TXT / MD / 书包）；TXT / MD 同为 512 MiB，但超过 32 MiB 时导入校验改走流式路径（有界章节窗口，不整本解码）。EPUB 全 ZIP 展开最多 512 MiB、单项最多 24 MiB、最多 30000 个 ZIP 条目和 5000 个章节 / spine 项；重复引用读取预算 512 MiB 独立计。单章文本最多 20000 个 UTF-16 代码单元。导入校验走轻量元数据路径（只解析 container/OPF 与 ZIP 安全，不构建整本章节），TXT / MD / EPUB 打开走流式章节索引，无全本建索引峰值；多章大书在受限堆下可正常打开，但单个接近 24 MiB 的超大 XHTML 条目在解析时仍有单章瞬态内存峰值，此类书建议在内存充裕的设备上阅读。MOBI / AZW3 打开走流式章节索引，Java 侧无全本章节聚合峰值；native 单段解析仍有瞬态峰值，超大文件建议在内存充裕的设备上阅读。
- EPUB 有两种呈现：**图文版**支持书内嵌 PNG / JPEG / GIF / WebP 位图、表格、注音及白名单基础 CSS，插图可放大查看；**纯文字版**只重排文字。两者都不加载外部图片 / 字体、不执行书内脚本，也不保证还原固定版式、复杂 CSS、原生 SVG、脚注跳转或音视频；不支持 MOBI / AZW 与 DRM 解密。EPUB 详情页会按多级回退自动提取内嵌封面，失败时保留文字占位。书内查找在纯文字版与图文版均可进行（共用四模式匹配内核，图文版结果按 CFI 跳回正文并高亮）。
- EPUB XHTML 必须是可解析 XML。允许简单 HTML5 doctype，并在本地剥离已识别的 W3C XHTML 标准 DTD 声明，不联网加载；自定义外部 DTD、未知命名实体或损坏 XHTML 的文件可能被拒绝。细节见 [解析器说明](core-tests/README.md)。
- TXT / MD 打开走流式章节索引；EPUB / MOBI 打开时一次性建立章节索引（此阶段仍有短暂内存峰值），随后正文写入私有缓存并按需加载，阅读与搜索阶段只保留少量章节；接近格式上限的大书仍建议在内存充足的设备上打开。
- PDF 不支持密码、文字选择、搜索、批注或手势缩放；使用系统 PdfRenderer，并未实现隔离进程渲染。纵向滚动位置只在配置变更（如旋转）时恢复，冷启动仅恢复页号。仅在受信任文档上试用原型。
- 网站依赖 JavaScript、登录或明文 HTTP 时可能不可用。在线书源仅支持静态 HTTPS GET 与声明式规则，不支持脚本、登录、DRM 或分段正文。应用不自带内容、盗版书源，也不绕过网站访问权限。
- TXT / MD / EPUB 已支持书内全文查找（四种模式）与临时搜索高亮；书籍详情勾选的「珍藏」可在书架按「★ 珍藏」集中筛选。纯文字与图文（WebView）阅读页均支持持久高亮 / 划线 / 写批注，5 色可选；两页共用同一张标注表，TXT 侧可读到 EPUB 标注。图文页长按文字选「高亮 / 划线 / 写批注」即可添加，溢出菜单「本书标注」可跳回位置、改色、改样式、编辑笔记或删除，标注按 CFI 结构锚点在翻页与改排版后重渲染。纯文字页另有书签、删除线与排序筛选；但图文阅读器顶栏溢出菜单同样提供「全书搜索」，与纯文字版共用四模式（字面/正则/全词/附近词）、大小写开关、命中上限 10000 与命中高亮/上一个下一个导航，搜索结果按 CFI 锚点跳回正文。排版参数、简繁转换、自动翻页与音量键翻页在纯文字与图文阅读页均可用（两页共享同一排版意图，切换页面后设置保留）；阅读统计是应用级入口，两页都能查看。TTS 听书（前台服务、睡眠定时）与在线书检查更新已实现；**未实现**云同步，无障碍专项适配仍待补。
- 尚需真机检查 Android 8 / 15、系统字号放大、横屏、后台回收、不同文件选择器和 PDF 大文件。

## 后续建议

1. 先在真机验证导入—阅读—退出—恢复主流程，修复兼容性问题。
2. 继续拆分 Activity 与数据层；引入分章缓存，减少大书内存占用。
3. 接入系统 TTS 听书（语速 / 音调 / 定时关闭 / 原文跟随），前台服务与断点续听。
4. 换用成熟 EPUB 排版引擎前，验证字体兼容性、重排与位置恢复。
5. 在取得内容授权的前提下，扩展 Legado 规则子集并设计可审计的网络正文适配接口。
6. 可选：离线中文重点词标注、原生占位符页面模板、WebDAV 整库同步（借鉴报告中的后续梯队）。

研究其他开源阅读器及后续改进建议见 [阅读器项目研究笔记](docs/research/reader-projects-2026-11-20.md)。Ciallo-Reader、DZMeBookRead、legado-E（阅读 Sigma）和 Anx Reader 的参考方向、已核验出处，见 [补充研究笔记](docs/research/additional-readers-2026-11-20.md)。

## 致谢

感谢 Koodo Reader、KOReader、LightRead、Anx Reader、Legado 等项目提供阅读交互与架构方面的参考。简繁单字表来自 [foliate-js](https://github.com/johnfactotum/foliate-js)，转换逻辑由 OpenLeaf 实现。

感谢 [VeneraX](https://github.com/Kyosee/VeneraX/releases) 的离线漫画缓存与 CBZ 导出设计，为 OpenLeaf 的章节缓存和封面处理提供参考。

尚未创建公共远程仓库或发布到应用商店。

贡献方式见 [CONTRIBUTING.md](CONTRIBUTING.md)。请勿提交书籍原文、密钥、签名文件或个人数据。


## 项目可视化

验证证据可用 `npm run visualize` 生成离线状态页，入口和说明见 [docs/visual-workflow.md](docs/visual-workflow.md)。

