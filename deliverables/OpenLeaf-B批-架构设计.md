# OpenLeaf B 批（阅读闭环）— 增量架构设计 + 有序任务分解

| 项 | 内容 |
|---|---|
| 文档类型 | **增量架构设计**（在 0.63.0 / A 批已交付能力之上追加 B 批三卡；非重构、非从零） |
| 作者 | bcd-arch-dev（架构） |
| 日期 | 2026-11-28 |
| 直接输入 | `OpenLeaf-BCD批-增量PRD与任务卡.md` §1（P0-1..P0-7 / P1-1..P1-5 / §1.5 现状 / §1.8 七问）；`OpenLeaf-后续功能落地与优化执行方案.md` §2 INDEX-1/LIB-1/UI-2（仅取意图，旧行号已弃用） |
| 风格参照 | `OpenLeaf-0.28.0-P1-架构设计.md`（0.28.0 P1 那份） |
| 基线版本 | OpenLeaf 0.63.0 / versionCode 75；main HEAD `39d25a86f792f07ce7ec590a76d43c6fc279030b`；工作树 clean |
| 源码工作副本 | `openleaf-workspace/openleaf-qa-c0b6e3`（本文所有 `文件:行号` 均来自对该树逐行实读；无法确认处写"待核对"，不编造） |
| 本轮范围 | **INDEX-1** 统一文本索引身份（搜索/阅读/听书三入口）· **LIB-1** 书库层级与封面/性能增量 · **UI-2** 读者面板层级与即时/草稿语义收敛 |
| 红线 | 不改 A 批读写合同、锚点格式、备份/恢复；不重做 0.55 导入反馈 / 0.49 清筛选保留关键词 / 0.56 排版草稿 / 0.57 按书规则 / A11Y 基础；零新依赖（Android 原生 Java 17）；不换阅读引擎/分页器/TTS 引擎；不恢复任意复杂正则；不改 build.gradle、不 bump 版本 |

> **设计总原则**：B 批的本质是"抽口径、不重做"。INDEX-1 把阅读页已有的按书规则/编码口径抽成 `TextIndexSpec`，让搜索与听书**派生同一份规范**；LIB-1 只做层级统一、封面四格上限与 1000 本门禁；UI-2 只做入口收敛与"取消"语义拆分。所有新类默认态与 0.63.0 逐字一致，所有新写均"只增不改"或落在内存/会话内。
>
> **一处关键源码事实（决定 Q1/Q2）**：A 批已在 `ReaderActivity.java:1188-1208` 明确 `TextChapterIndexer.sourceStart` **不是**累加值（注释举例：第 5 章 sourceStart=7397，真实累加起点=14608），并固化了"作品级源偏移 = 之前各章 `charCount` 累加 + 章内偏移"（`anchorSourceOffset()`，`ReaderActivity.java:1205-1208`），且注明"对同一份解码文本跨编码、跨分章规则都不变"（`:1191`）。这是本设计 Q1/Q2 的唯一权威口径，禁止另起炉灶。

---

## 1. 实现方案与关键决策（含 PRD §1.8 七问定稿）

### 1.1 三卡技术路线与"改最小面"策略

| 卡 | 核心难点 | 技术路线（注入点） | 改最小面 / 绝不动 |
|---|---|---|---|
| **INDEX-1** | 三套索引口径并存（PRD §1.5：搜索 `:161`、TTS `:349` 直接开默认索引；阅读页 `currentRule()`/`currentEncodingIndex()` 才是真源） | 新建纯 JVM `TextIndexSpec`（作品 ID + 内容 SHA 版本指纹 + 有效编码 + 有效规则）与 `SourceOffset`（作品级偏移换算）；Android 层 `TextIndexRegistry` 从同组 `reader` prefs + `books.sha256` **派生** spec；搜索/听书开书时按 spec 注入 `ChapterRule`/`Charset override`；`BookSearch.Hit` 增带作品级 `sourceStart/sourceEnd`；结果/会话携带 `specId` 供过期判定 | **不动** `ReaderActivity.currentRule()`/`globalRule()`/`hasBookRuleOverride()`/`persistBookRule()`/`clearBookRule()`/`currentEncodingIndex()`/`openEncodingSettings()`（`:1508-1625`）——它们是 spec 的唯一真源；**不动** `reopenTextIndex()` 的 worker + generation + 锚点恢复骨架（`:1834-1912`）；**不动** `TtsPlaybackService.writePosition()` 写入键集（`:564-592`）；**不动** `TextChapterIndexer.index/open` 既有重载（`:73-121`）、`LazyChapterBook.open` 既有重载（`:64-90`） |
| **LIB-1** | 层级混乱 + 逐格封面解码无上限 + 1000 本 P95 未知 | `buildShelfUi` 把搜索/范围/筛选显式分组并上提可视/控制；新建 `CoverCache`（LRU ≤8）限制每页 ≤4 次 `preview()`；perf 采样走既有 `libraryRequest` + `worker` | **不动** `clearFiltersKeepKeyword()`（`MainActivity.java:888-900`）、`clearForScopeChange()`（`:520`）、`addContinueCard()`（`:803`）、`FolderImportActivity` 0.55 全套（`:103/106-113/277-341/167-196/482-512`）；**不动** `CoverFiles.preview()` 本体（`:70-77`）；不改去重/排序口径 |
| **UI-2** | 字号/主题深埋三级；草稿"取消"与即时项"取消"混用 | 「更多」面板加字号/主题一级即时按钮 + 可视/控制直接入口；`applyTextStyle()` 整本重建经核对为**否** → P1-3 改纯断言 | **不动** `StyleDraft`（`StyleDraft.java:1-164`）、`openStyleSettings()` 草稿机制（`:2456-2582`）、`applyStyleDraft()`/`clearStyleDraft()`（`:2588-2617`）、`changeTextOrTheme()`（`:670-684`）、`openColorPicker()`（`:693-726`）、A11Y 稳定 id/desc（`:398-405/483-487`） |

### 1.2 全局策略：core / Android 边界

- **core 纯 JVM**（`org.openleaf.reader.core`，禁 `import android.*`，可被 `javac -encoding UTF-8 --release 17` 与现有 core 一起编译）：`TextIndexSpec`、`SourceOffset`；修改 `BookSearch`（仅给 `Hit` 加字段 + `Chapters` 加默认方法，不改匹配算法）。沿用 `SourceRuleVersion.java:34-62`（长度前缀 + 排序 + `ContentContracts.hashHex`）与 `ChapterRule`（纯 JVM）范式。
- **Android/集成层**（`org.openleaf.reader`）：`TextIndexRegistry`（读 prefs + `books.sha256` → 构造 core spec）、`CoverCache`（LRU 位图）；修改 `BookSearchActivity`、`TtsPlaybackService`、`TtsActivity`、`ReaderActivity`、`MainActivity`。
- **共享内核不改**：`TextChapterIndexer`、`LazyChapterBook`、`ChapterRule`、`TextEncoding`、`ReadingAnchor`、`ProgressModel`、`BookParser`、`ParagraphReflow`、`StyleDraft` 逐字不动（只对 `BookSearch.Hit` 做兼容扩展）。

---

### 1.3 PRD §1.8 七问 — 定稿（决定 + 理由 + 对测试的影响）

#### Q1 `TextIndexSpec` 版本指纹取值 → **文件 SHA-256（books.sha256，编辑后由 A 批 `RevisionStore.register` 更新）**

- **决定**：`version = contentSha` = 作品正文的 SHA-256。优先取 `books.sha256`（`BookStore` DB 列，A 批 EDIT-1 保存后经 `RevisionStore.register()`，`RevisionStore.java:24-45`，把 `books.sha256` 更新为新哈希）；该列为 null 的旧书在 worker 线程用 `ContentContracts.hashHex(File)` 现算一次（不回写 DB，避免新增写入面）。整份 spec 的单一身份 `specId = ContentContracts.hashHex(canonical(bookId|contentSha|encoding|ruleMode|ruleCustom))`，用 `SourceRuleVersion` 同款"长度前缀 + 排序"规范化（`SourceRuleVersion.java:34-55`），保证与拼接顺序无关、无分隔符歧义。
- **否决项**：
  - 否决 `PositionSync.newRevision()`：它是 `UUID.randomUUID()`（`PositionSync.java:23-25`），且 `TtsPlaybackService.writePosition()` **每念一句就调用一次**（`:586-587`）。用它当索引指纹会让结果在播放第一句后立即过期，语义完全错位——它只是"位置外部写入"信号。
  - 否决"长度 + mtime"：复制/备份恢复/权限刷新会改 mtime 而内容不变 → 误报"请重新查找"；等长编辑又漏报。SHA 是 A 批已维护的权威内容身份，零新增维护成本。
- **对测试的影响**：core 新增断言 ①同字节不同 prefs 命名 → `specId` 只随 encoding/rule 变；②模拟 EDIT-1 改 SHA → `specId` 变化；③`PositionSync.newRevision()` 连续变化但 `specId` **不变**（防回归到错误指纹）；④`canonical` 对字段顺序无关、长度前缀消歧。

#### Q2 源偏移基准与跨编码换算口径 → **作品级 UTF-16 字符偏移 = Σ前序章 charCount + 章内偏移；跨编码不换算、按 spec 判过期**

- **决定**：
  - **基准**：作品级源偏移 `sourceOffset = cumulativeSourceOffset(chapter) + inChapterOffset`，其中 `cumulativeSourceOffset(i) = Σ_{k<i} charCount(k)`。这与 A 批 `ReaderActivity.anchorSourceOffset()`（`:1205-1208`）及 `resolveAnchor()`（`:1215-1279`）完全同口径，且源码注释（`:1191`）已确认该口径"对同一份解码文本跨编码、跨分章规则都不变"。禁止使用 `TextChapterIndexer.sourceStart`（A 批注释 `:1188-1190` 明确指出它不是累加值，直接拿来定位会 resolve 到靠前的章）。
  - **跨编码换算**：**不做任何字节↔字符换算**。编码变了 → 解码出的字符序列本身就变了 → spec 变了 → 旧结果判过期、提示"索引已变化，请重新查找"，**不猜跳**。理由：不同编码解码得到不同字符序列，任何换算都会制造"看似正确实则错位"的跳转，正是 PRD 要消灭的现象；spec 指纹已能精确判过期，无需换算。
  - `BookSearch.Hit` 增 `long sourceStart/sourceEnd`（作品级），由 `makeHit()` 经扩展的 `Chapters.sourceStart(index)` 填充；旧构造器保留、默认 `-1`（未知），兼容既有测试。
- **对测试的影响**：core 新增断言 ①同一 spec 下 `sourceOffset` 单调、`sourceStart(ch+1)=sourceEnd(ch)` 边界相接；②`SourceOffset.resolve(sourceOffset)` 与 `ReaderActivity.anchorSourceOffset/resolveAnchor` 对同一本书结果一致（金标对比）；③spec 不同 → `stale=true` 且解析返回"请重新查找"，**不返回章号**；④跨编码用 `manual-gb18030.txt` 与 `three-chapters-bom-crlf.txt` 验证旧结果被拒。

#### Q3 三入口规则存放位置 → **沿用 P1-3 按书覆盖键；spec 是派生值，不新建存储**

- **决定**：唯一真源 = 阅读页现有 prefs：`chapter_rule_override_<id>`（存在性标记，`:1570-1572`）、`chapter_rule_mode_<id>` / `chapter_rule_custom_<id>`（`:1598-1607`）、全局 `chapter_rule_mode`/`chapter_rule_custom`（`:1575-1579`）、`text_encoding_<id>`（`:1508-1510`）。`TextIndexRegistry.current(ctx, bookId)` 读取同组键 + `books.sha256`，构造 core `TextIndexSpec`。**不新建 spec 记录表/DB 列/新 prefs 键**（避免双写与迁移）。
- **旧书无 spec 降级**：这不是错误——`chapter_rule_override_<id>` 不存在 → 用全局 `chapter_rule_mode`/`chapter_rule_custom`（即现有 `currentRule()` 语义，`:1582-1585`）；`text_encoding_<id>` 不存在 → `0`（AUTO，`:1509-1510`）。因为这是阅读页**已交付的权威默认**，不是"猜默认值"，所以 spec 可正常构造。相反，**若一个搜索结果 / TTS intent 声称携带 spec 但字段缺失或 `specId` 与当前不符 → 明确拒绝（过期提示），绝不回退到猜测**。
- **对测试的影响**：断言同一本书三入口构造出的 `specId` 完全相等；旧书（无 override）降级 spec == 用 globalRule + AUTO 构造的 spec；切规则/编码后旧 `specId` 失配且结果被丢弃。

#### Q4 UI-2「频用项」清单 → **字号 A−/A＋、主题；上提到「更多」一级，可视/控制同步上提**

- **决定**：
  - 频用项 = **字号 A−/A＋、主题**（阅读中即时生效、使用频率最高）。在 `openMoreMenu()`（`:584-603`）面板顶部新增「字号 A−」「字号 A＋」「主题」一级按钮，直接复用 `changeTextOrTheme()`（`:670-684`）既有即时路径，不新写 prefs、不新开渲染路径。
  - 把「可视选项」「控制选项」从 `settings()`（二级 `:2806-2815`）**上提为「更多」菜单的一级项**，直接调 `visualSettings()`（`:2817`）/ `controlSettings()`（`:2850`）——正文→更多→可视/控制，比原"更多→阅读设置→可视"少一层。`settings()` 方法保留（"文本与网络"等低频仍走它），避免删功能。
  - **不上提**到顶栏：顶栏已有 返回/标题/排版/编辑/听书/更多（`ReaderActivity.java:398-405`），且存在按屏宽门控 `showDirectListen()`（`:574-576`）；再加按钮会挤压触控目标，违反 A11Y-1 48dp 红线。目录（`:483`）与排版（`:398`）已一级，保留。
- **对测试的影响**：3 条设备操作含"正文→更多→字号/主题"，断言即时生效且原字符仍可见；TalkBack 顺序按新面板核对；原可视选项里的字号/主题仍在（不删功能，回归不破坏）。

#### Q5 封面四格预览作用域与缺图占位 → **当前可视页前 4 张；滚动按 libraryRequest 重算；占位沿用现有色板**

- **决定**：
  - 作用域 = **当前页（`bookPage` 的 `ITEMS_PER_PAGE=40` 项，`MainActivity.java:44`）中前 4 张有 `coverName` 的卡片**；每次 `populateShelf` 重置计数，滚动/翻页后按同一 `libraryRequest` 作废机制（`:1053` 的 `request==libraryRequest`）重算——即"当前可视 4 格"而非"首屏前 4 固定"。配合 `CoverCache`（`LinkedHashMap` LRU，上限 8）避免重复解码；每页最多 4 次 `CoverFiles.preview()` 调用。
  - 缺图占位：`preview()` 返回 null 或 `coverName` 为空 → 沿用现有色板 `Ui.PANEL`（`0xFFF2F1EE`，`Ui.java:19`）底 + `Ui.MUTED`（`0xFF706A65`）文字"无封面"，**不新增颜色常量**；绑定时始终先清旧图再设占位/新图，防 View 复用残留。
- **对测试的影响**：debug 断言"每页 `preview()` 调用 ≤4"；真机断言缺图格显示占位且滚动后不残留旧图；1000 本夹具下首屏解码次数与耗时可采样。

#### Q6 1000 本夹具基线数值与设备 → **QA 提供数值；本设计只定度量口径与记录要求，不伪造**

- **决定**：
  - 度量口径：从 `renderShelf()` 发起（`libraryRequest++`，`MainActivity.java:648`）到 `populateShelf()` 首屏卡片渲染完成的墙钟时间；**冷启动首开**与**热打开**各 20 次，分别记**中位数**与 **P95**；候选 P95 ≤ 基线 P95 × 1.10。任一超标 → 先 dump 主线程 I/O 栈（确认 `store.all()`/`allTags()`/`cards()` 仍在 worker，`:661-662`）再决定放行，不突破"首屏不做同步电子书解析"红线。
  - 设备：Android 12 MuMu 与 Android 17 真机各采一次基线，登记分辨率/字体倍率/动画开关；基线数值由 QA 写入 `validation/fixtures/library-1000/README.md` 并附 `MANIFEST.sha256`。**若 QA 未给出基线数值 → 该门禁项标 BLOCKED，不自行填数。**
  - 夹具：`validation/fixtures/library-1000/` 用生成器造 1000 条纯元数据条目 + 复用现有合成 TXT/MD 文件（`:validation/fixtures/txt/*`），**不碰用户真实文件**；记录 SHA 清单。
- **对测试的影响**：T07 产出 `perf-1000.md`（20×2 次、中位/P95、设备、哈希）；门禁"候选 P95 ≤ 基线×1.10"是硬断言；基线缺失时如实标 BLOCKED。

#### Q7 `applyTextStyle()` 是否触发整本重建 → **否；P1-3 改纯断言固化，不改代码**

- **核对结果**（逐行实读）：`applyTextStyle()`（`ReaderActivity.java:2162-2185`）只做 `setLineSpacing`/`setLetterSpacing`/`setGravity` + 外部 CSS + `updateStatusVisibility()` + `applyBodyFont()`（`:2188-2222`），**无** `LazyChapterBook.open` / `TextChapterIndexer.index`；`changeTextOrTheme()`（`:670-684`）= `save()` → 改值 → 写 prefs → `text.setTextSize()` → `applyTextStyle()` → `colors()` → `restore()`；`afterFontChange()`（`:2231-2241`）同理；草稿小样 `refreshStylePreview()`（`:2683-2710`）只改静态小样属性、不重载真实章节。
- **决定**：字号/主题/颜色切换**均不重建整本**。因此 P1-3 由"改造"降级为**纯断言固化**：新增 debug check 断言这些路径后 `book.size()`、章节缓存文件数量、锚点原字符均不变；若断言失败才回退改代码。
- **对测试的影响**：T05 不写生产代码、只加断言 + 真机取证（3 条路径前后字符对比）；core/debug 断言"字号试调零重建"通过即可宣告 P1-3 交付。

---

## 2. 文件列表（相对 `openleaf-qa-c0b6e3/`）

| # | 文件 | 新增/修改 | 层次 | 职责 |
|---|---|---|---|---|
| 1 | `app/src/main/java/org/openleaf/reader/core/TextIndexSpec.java` | **新增** | core 纯 JVM | 文本索引身份值对象：`bookId/contentSha/encoding/ruleMode/ruleCustom`；`fingerprint()/specId()`、`matches()`、`stale()`；规范的 `canonical()` 长度前缀编码。无 Android 依赖 |
| 2 | `app/src/main/java/org/openleaf/reader/core/SourceOffset.java` | **新增** | core 纯 JVM | 作品级偏移纯函数：`cumulative(book,chapter)`、`of(book,chapter,inChapter)`、`resolve(book,sourceOffset)` → `{chapter,inChapter}`；与 `ReaderActivity.anchorSourceOffset/resolveAnchor` 同口径 |
| 3 | `app/src/main/java/org/openleaf/reader/core/BookSearch.java` | **修改** | core 纯 JVM | `Hit` 增 `long sourceStart/sourceEnd`（作品级，旧构造器默认 -1）；`Chapters` 接口加 `long sourceStart(int index)`；两个匿名 `Chapters`（`:71-85`）实现之；`makeHit()`（`:238-246`）填充作品级偏移；匹配算法逐字不动 |
| 4 | `app/src/main/java/org/openleaf/reader/TextIndexRegistry.java` | **新增** | Android/集成 | 从 `reader` prefs + `books.sha256` 派生 `TextIndexSpec`：`current(Context,bookId)`、`claimedFrom(Intent)`、`stillValid()`、`staleMessage()`；意图序列化 `putInto(Intent,spec)`（字符串 extra，免 Parcelable） |
| 5 | `app/src/main/java/org/openleaf/reader/BookStore.java` | **修改** | Android/DB | 加包级 `String sha256(String bookId)` 读取 `books.sha256` 列（仅读，不改写入合同）；为 null 时由 registry 在 worker 现算 |
| 6 | `app/src/main/java/org/openleaf/reader/BookSearchActivity.java` | **修改** | UI/集成 | `onCreate` 读/恢复 spec extras（`:74-89`）；`loadBook()` 按 spec 开书（`:156-166`）；`performSearch()` 用带 spec 的 Hit（`:179-203`）；列表点击做过期判定（`:149-153`）；`returnHit()` 带 `sourceStart/sourceEnd/specId`（`:227-233`）；`onSaveInstanceState` 保存 spec（`:274-279`） |
| 7 | `app/src/main/java/org/openleaf/reader/TtsPlaybackService.java` | **修改** | Android/服务 | `playBook` 增带 spec 重载（`:141-146`）；`Snapshot` 增 `specId`（`:90-115`）；`openBook()` 按 spec 开书并存 `sessionSpec`（`:331-387`）；`loadChapter()` 加"会话快照不换索引"注释与守卫（`:486-507`）；`stopPlayback()` 清 `sessionSpec`（`:760-770`）。`writePosition()` 一字不改 |
| 8 | `app/src/main/java/org/openleaf/reader/TtsActivity.java` | **修改** | UI/集成 | `dispatch()`（`:51-62`）把 spec extras 转发给 `playBook` 重载 |
| 9 | `app/src/main/java/org/openleaf/reader/ReaderActivity.java` | **修改** | UI/集成 | 搜索 launch 带 spec（`:972-975`）；`onActivityResult` 先校验 claimed spec，过期则提示"请重新查找"且不跳（`:1012-1024`）；听书入口带 spec（`:578-582`）；`openMoreMenu()` 加字号/主题一级按钮 + 可视/控制直接入口（`:584-603`）。规则/编码/草稿/渲染方法零改动 |
| 10 | `app/src/main/java/org/openleaf/reader/MainActivity.java` | **修改** | UI/集成 | `buildShelfUi` 搜索/范围/筛选显式分组（`:404-472`，保留 `clearFiltersKeepKeyword`/`clearForScopeChange` 行为）；封面绑定改走 `CoverCache` + 每页 ≤4 + 占位（`:1051-1054`）；暴露 perf 采样计时钩子 |
| 11 | `app/src/main/java/org/openleaf/reader/CoverCache.java` | **新增** | Android/集成 | 位图 LRU（上限 8）：`preview(Context,name,maxSide)` 命中即返、未命中委托 `CoverFiles.preview()`，null 安全；每页计数由 MainActivity 控制 |
| 12 | `app/src/debug/java/org/openleaf/reader/IndexCrossEntryInstrumentation.java` | **新增** | debug 插桩 | 三入口 spec 一致、作品级偏移单调、过期结果不跳、TTS 会话快照冻结、草稿零写入、封面 ≤4、字号零重建、perf 采样等 `check()` |
| 13 | `app/src/debug/AndroidManifest.xml` | **修改** | debug | 注册 `IndexCrossEntryInstrumentation`（仿 `:10-17` 既有 instrumentation 注册） |
| 14 | `core-tests/TextIndexSpecTest.java` | **新增** | core 测试 | Q1 四类断言（见 §1.3） |
| 15 | `core-tests/SourceOffsetTest.java` | **新增** | core 测试 | Q2 四类断言 + 与 A 批锚点金标对比 |
| 16 | `core-tests/BookSearchSourceOffsetTest.java` | **新增** | core 测试 | Hit 作品级偏移填充、单调/边界相接、旧构造器兼容 |
| 17 | `core-tests/README.md` | **修改** | 文档 | 追加 3 个测试类的编译运行命令（仿 `:3-8/58-90`） |
| 18 | `validation/fixtures/library-1000/*` | **新增** | 夹具 | 1000 条纯元数据生成器 + `README.md`（含 QA 基线）+ `MANIFEST.sha256`；复用现有 `txt/*` 合成文件 |
| 19 | `validation/fixtures/README.md` | **修改** | 文档 | 追加 library-1000 夹具说明与重建命令 |

> **不新增** layout XML（复用 `AlertDialog` 自定义 View，与 `openMoreMenu`/`openStyleSettings` 一致）；**不新增**字符串资源（文案内联，沿用现状）；**不改** `build.gradle`/manifest(production)/`LibraryDatabase`/`BackupManifest`/备份清单/`libopenleafmobi.so`。**零新依赖**（`java.security.MessageDigest`、`android.util.LruCache` 均为现成）。

---

## 3. 数据结构与类图

### 3.1 类图（Mermaid）

```mermaid
classDiagram
    class TextIndexSpec {
        <<pure JVM>>
        +String bookId
        +String contentSha
        +int encoding
        +int ruleMode
        +String ruleCustom
        +String fingerprint()$
        +String specId()$
        +boolean matches(TextIndexSpec other)
        +boolean stale(TextIndexSpec current)
        +String canonical(...)$
    }
    class SourceOffset {
        <<pure JVM>>
        +long cumulative(LazyChapterBook book, int chapter)$
        +long of(LazyChapterBook book, int chapter, int inChapter)$
        +int[] resolve(LazyChapterBook book, long sourceOffset)$
    }
    class BookSearch {
        <<pure JVM, 改>>
        +Hit 增 sourceStart/sourceEnd
        +Chapters 增 sourceStart(int)$
    }
    class Hit {
        <<pure JVM, 改>>
        +int chapter
        +int start
        +int end
        +long sourceStart
        +long sourceEnd
        +int[] matchStarts/matchEnds
    }
    class TextEncoding {
        <<pure JVM, 不改>>
        +Mode fromIndex(int)$
        +Charset charsetOf(Mode)$
    }
    class ChapterRule {
        <<pure JVM, 不改>>
        +Mode CONSERVATIVE/STANDARD/LOOSE/CUSTOM
        +of(Mode, String)$
        +mode() / customRegex()
    }
    class TextIndexRegistry {
        <<Android, 新增>>
        +TextIndexSpec current(Context c, String bookId)$
        +TextIndexSpec claimedFrom(Intent i)$
        +void putInto(Intent i, TextIndexSpec spec)$
        +boolean stillValid(Context c, TextIndexSpec claimed)$
        +String staleMessage()$
    }
    class BookStore {
        <<Android, 改>>
        +String sha256(String bookId)
    }
    class BookSearchActivity {
        <<Android, 改>>
        -TextIndexSpec entrySpec
        -BookSearch.Result result
        -void loadBook()
        -void returnHit(int index)
    }
    class TtsPlaybackService {
        <<Android, 改>>
        +playBook(Context, String, int, TextIndexSpec)$
        -TextIndexSpec sessionSpec
        -Snapshot snapshot
        -void openBook(String, int, TextIndexSpec)
        -void loadChapter(int, int)
        +class Snapshot { +String specId }
    }
    class TtsActivity {
        <<Android, 改>>
        -void dispatch(Intent)
    }
    class ReaderActivity {
        <<Android, 改>>
        -void onActivityResult(...)
        -void listenFromCurrentChapter()
        -void openMoreMenu()
        -long anchorSourceOffset(int, int)  // 不改,金标
        -int resolveAnchor(ReadingAnchor, int[])  // 不改,金标
        -void changeTextOrTheme(...)  // 不改,P1-3断言
    }
    class MainActivity {
        <<Android, 改>>
        -void buildShelfUi()
        -void renderShelf()
        -void populateShelf()
    }
    class CoverCache {
        <<Android, 新增>>
        +Bitmap preview(Context, String, int)
    }
    class CoverFiles {
        <<Android, 不改>>
        +Bitmap preview(Context, String, int)$
    }
    class StyleDraft {
        <<不改>>
        +from(...) / copyInto(...) / equals(...)
    }

    TextIndexRegistry --> TextIndexSpec : 构造(派生)
    TextIndexRegistry --> BookStore : 读 books.sha256
    TextIndexRegistry --> ChapterRule : 读 prefs 档位
    TextIndexRegistry --> TextEncoding : 读 prefs 编码
    TextIndexSpec *-- ContentContracts : hashHex 规范化
    SourceOffset ..> LazyChapterBook : 读 meta.charCount
    BookSearch *-- Hit : 输出(改)
    BookSearchActivity --> TextIndexRegistry : 派生/校验 spec
    BookSearchActivity --> BookSearch : 搜索(带作品级偏移)
    BookSearchActivity ..> SourceOffset : 结果回传偏移
    TtsActivity --> TtsPlaybackService : 转发 spec
    TtsPlaybackService --> TextIndexRegistry : 派生 sessionSpec
    TtsPlaybackService --> LazyChapterBook : 按 spec 开书
    ReaderActivity --> TextIndexRegistry : launch/result 校验
    ReaderActivity ..> SourceOffset : 与 anchorSourceOffset 同口径
    ReaderActivity ..> StyleDraft : 草稿(不改)
    MainActivity --> CoverCache : 封面 LRU
    CoverCache --> CoverFiles : 未命中委托
```

### 3.2 关键方法签名（设计级，不含实现）

| 类 | 方法 | 签名 / 语义契约 |
|---|---|---|
| TextIndexSpec | 构造 | `static TextIndexSpec of(String bookId, String contentSha, int encoding, int ruleMode, String ruleCustom)` — 全字段 final；非法 encoding/ruleMode clamp 到 0；`ruleCustom` 为 null → `""` |
| TextIndexSpec | 指纹 | `String fingerprint()` — 对 `canonical(bookId,contentSha,encoding,ruleMode,ruleCustom)` 取 `ContentContracts.hashHex`；字段用"长度:值;"前缀拼接（消歧、顺序无关） |
| TextIndexSpec | 匹配 | `boolean matches(TextIndexSpec other)` — null 安全；比较全字段（等价于 specId 相等） |
| TextIndexSpec | 过期 | `boolean stale(TextIndexSpec current)` — `current==null || !matches(current)` |
| SourceOffset | 累加 | `static long cumulative(LazyChapterBook book, int chapter)` — `Σ_{k<chapter} max(0,meta(k).charCount)`；越界返回 -1 |
| SourceOffset | 作品级偏移 | `static long of(LazyChapterBook book,int chapter,int inChapter)` — `cumulative + max(0,inChapter)`；cumulative<0 → -1 |
| SourceOffset | 反解 | `static int[] resolve(LazyChapterBook book,long sourceOffset)` — 返回 `{chapter,inChapter}`；落在章边界取后一章 0 偏移；无法定位返回 `{-1,-1}`（调用方据此提示"请重新查找"） |
| BookSearch.Hit | 新字段契约 | `sourceStart/sourceEnd` = `chapters.sourceStart(chapter) + start/end`；旧构造器填充 -1；与 `matchStarts/matchEnds`（章内）并存、不互相覆盖 |
| TextIndexRegistry | 派生 spec | `static TextIndexSpec current(Context c,String bookId)` — 读 `reader` prefs：`text_encoding_<id>`（clamp 0..4）、`chapter_rule_override_<id>` 存在性 → 按书/全局 `chapter_rule_mode[_id]`/`chapter_rule_custom[_id]`；contentSha 取 `BookStore.sha256(bookId)`，为空则现算（worker） |
| TextIndexRegistry | 意图序列化 | `static void putInto(Intent i,TextIndexSpec spec)` / `static TextIndexSpec claimedFrom(Intent i)` — 字符串 extra：`spec_bookId/spec_sha/spec_encoding/spec_ruleMode/spec_ruleCustom/spec_id`；缺字段 → `claimedFrom` 返回 null → 判过期 |
| TextIndexRegistry | 过期文案 | `static String staleMessage()` — "索引已变化（编码/分章规则/正文已改），请重新查找" |
| TtsPlaybackService | 带 spec 起播 | `static void playBook(Context c,String bookId,int chapter,TextIndexSpec spec)` — 原 3 参重载保留，内部用 `TextIndexRegistry.current()` 委托新重载（零回归） |
| CoverCache | 封面 LRU | `Bitmap preview(Context c,String name,int maxSide)` — `LinkedHashMap`(accessOrder=true, 上限 8) 命中返缓存；未命中 `CoverFiles.preview()`；null/异常 → 返回 null |

---

## 4. 程序调用流程（Mermaid 时序图）

### 4.1 INDEX-1：搜索点结果 → 校验 spec → 作品级定位

```mermaid
sequenceDiagram
    actor U as 用户
    participant RA as ReaderActivity
    participant RG as TextIndexRegistry
    participant BSA as BookSearchActivity
    participant BS as BookSearch(core)
    participant LB as LazyChapterBook
    participant SO as SourceOffset(core)

    U->>RA: 更多→查找(输入词)
    RA->>RG: current(ctx,id) → spec(cur)
    RA->>BSA: launch + putInto(spec(cur)) + chapter/query/scope/mode/window
    BSA->>RG: claimedFrom(intent) → entrySpec
    BSA->>LB: open(file,fmt,cache, ruleOf(entrySpec), charsetOf(entrySpec)) [worker]
    Note over BSA,LB: 与阅读页同 spec 开索引,不再开默认索引(:161)
    BSA->>BS: find(book,query,...,mode,window) [worker]
    BS->>BS: makeHit 填 sourceStart=ΣcharCount+start
    BS-->>BSA: Result(hits 含作品级偏移)
    U->>BSA: 点结果
    BSA->>RG: stillValid(ctx,entrySpec)
    alt spec 过期
        BSA-->>U: Toast「索引已变化，请重新查找」; 不返回任何章号
    else spec 有效
        BSA->>RA: setResult(chapter,start,end,sourceStart,sourceEnd,spec 字段)
        RA->>RG: claimedFrom(data) → claimed
        RA->>RG: stillValid(ctx,claimed)
        alt claimed stale
            RA-->>U: Toast「请重新查找」; 不清/不跳
        else fresh
            RA->>SO: resolve(book, sourceStart) → {ch,off}
            RA->>RA: computeSearch(true) 在原 book 重搜并按 sourceOffset 定位
            RA-->>U: 跳到同一原文字符; 高亮命中
        end
    end
    Note over RA,BS: 旧结果(specId 缺失/不符)一律丢弃,绝不猜跳; <br/>A 批锚点/写入格式不变
```

### 4.2 INDEX-1：TTS 起播 / 外部改规则 / 新会话

```mermaid
sequenceDiagram
    actor U as 用户
    participant RA as ReaderActivity
    participant TA as TtsActivity
    participant SVC as TtsPlaybackService
    participant RG as TextIndexRegistry
    participant LB as LazyChapterBook

    RA->>RG: current(ctx,id) → spec(s1)
    RA->>TA: listenFromCurrentChapter + putInto(spec(s1))
    TA->>SVC: playBook(bookId,chapter,spec(s1))
    SVC->>SVC: openBook: sessionSpec = spec(s1) [会话快照绑定点]
    SVC->>LB: open(file,fmt,cache, ruleOf(s1), charsetOf(s1)) [worker, :349]
    SVC-->>U: Snapshot(specId=s1) 开始朗读
    Note over U,SVC: 播放中 U 在 ReaderActivity 切章节规则/编码 → prefs 变为 spec(s2)
    SVC->>SVC: loadChapter(:486) 仍用当前 source.load(target)
    Note over SVC: source/book 是 openBook 时按 s1 打开的,<br/>不重读 prefs、不重开索引 → 当前会话不换章、不打断
    U->>SVC: ACTION_STOP → stopPlayback(:760) 清 sessionSpec
    U->>RA: 再次点听书
    RA->>RG: current(ctx,id) → spec(s2)
    RA->>TA: putInto(spec(s2))
    TA->>SVC: playBook(...,spec(s2))
    SVC->>SVC: openBook: sessionSpec = spec(s2),按新索引开书
    SVC-->>U: Snapshot(specId=s2) 新会话用新 spec
    Note over SVC: writePosition(:564-592) 一字不改;<br/>PositionSync.newRevision 仍只作位置信号,不进 spec
```

### 4.3 LIB-1：书库打开 / 筛选 / 性能采样

```mermaid
sequenceDiagram
    actor U as 用户
    participant MA as MainActivity
    participant SP as reader prefs
    participant W as worker(单线程)
    participant ST as BookStore
    participant CC as CoverCache
    participant CF as CoverFiles
    participant QA as QA 夹具/门禁

    U->>MA: 打开书库
    MA->>MA: renderShelf: libraryRequest++ (:648) / t0=now
    MA->>W: execute 全量读+排序 (:661-717)
    W->>ST: all()/allTags()/cards()
    Note over W,ST: 仍在 worker,首屏不做同步电子书解析(红线)
    MA-->>U: populateShelf 首屏 40 项 (:718-728)
    loop 每项(最多前4张有封面)
        MA->>CC: preview(name,420)
        alt 命中 LRU
            CC-->>MA: 缓存 Bitmap
        else 未命中
            CC->>CF: preview(name,420)
            CF-->>CC: Bitmap/null
            CC-->>MA: Bitmap/null
        end
        alt null/空 coverName
            MA-->>U: 占位(Ui.PANEL 底 + MUTED「无封面」)
        else
            MA-->>U: 封面图
        end
    end
    U->>MA: 输入搜索词 / 切范围 / 筛选
    MA->>SP: 防抖 + clearForScopeChange(:520) / clearFiltersKeepKeyword(:888)
    Note over MA,SP: 搜索与清筛选互不覆盖(0.49 已交付,不重做)
    MA->>QA: perf-1000: 冷/热各 20 次中位+P95,候选≤基线×1.10
    Note over QA: 基线由 QA 提供;缺失则 BLOCKED,不伪造
```

### 4.4 UI-2：面板开合 / 草稿取消 / 即时项

```mermaid
sequenceDiagram
    actor U as 用户
    participant RA as ReaderActivity
    participant SD as StyleDraft
    participant SP as reader prefs
    participant TV as TextView(text)

    U->>RA: 更多→可视选项(一级新入口) / 更多→字号 A＋、主题(一级)
    RA->>RA: changeTextOrTheme(:670) = save→改值→写SP→setTextSize→applyTextStyle→colors→restore
    RA->>TV: 仅刷当前 TextView,原位恢复
    Note over RA,TV: applyTextStyle(:2162-2185) 不调用 open/index;<br/>P1-3 断言: book.size()/缓存文件/锚点原字符不变
    U->>RA: 更多→阅读设置→可视选项→排版设置
    RA->>SD: styleDraft = StyleDraft.from(...) (:2458)
    U->>RA: 字号 −/＋、档位、简繁 → 只刷静态小样 (:2484-2510, :2683-2710)
    U->>RA: 点「取消」/关闭/点外侧
    RA->>SD: clearStyleDraft() (:2617) 只清引用,零 SP 写入
    Note over RA,SD: 草稿「取消」与即时项「取消」不再混用:<br/>即时项点选即写(自带取消仅关闭对话框),草稿取消零写入
    U->>RA: 再进入排版→点「应用」
    RA->>SD: applyStyleDraft(:2588) 一次落盘 + 一次重排 + dismiss
    RA->>TV: 原字符仍可见
```

---

## 5. 零回归契约表

> 逐条列出 A 批锚点/写入/备份恢复能力、0.55/0.49/0.56/0.57 已交付行为；"保证方式"说明设计如何不破坏。

| # | 已交付能力（基线 0.63.0 / A 批） | 源码锚点 | 本设计保证方式 |
|---|---|---|---|
| A1 | 锚点格式 `ReadingAnchor`（VERSION=1，text/epub，`sourceCharOffset/chapterCharOffset/chapterKey`） | `ReadingAnchor.java:8-83` | `SourceOffset` 只读 `charCount`、不写锚点；`BookSearch.Hit` 新字段不入锚点；`writePosition()` 一字不改（`:564-592`） |
| A2 | 作品级源偏移 = ΣcharCount + 章内偏移（跨编码/分章规则稳定） | `ReaderActivity.java:1188-1208` | Q2 直接复用同口径，`SourceOffset.resolve` 与 `anchorSourceOffset/resolveAnchor` 金标对比；禁用 `sourceStart` |
| A3 | 按书规则覆盖（标记最后写，避免半事务）+ 跟随全局删除键 | `ReaderActivity.java:1570-1625` | `TextIndexRegistry` 只读这些键；不写、不迁、不新建 spec 存储；`persistBookRule/clearBookRule` 零改动 |
| A4 | 编码按书覆盖 + 重开原位恢复（worker+generation+锚点） | `ReaderActivity.java:1508-1567, 1834-1912` | 搜索/听书开书按 spec 注入 override，复用 `LazyChapterBook.open(...,rule,override)` 既有重载（`:79-90`）；不改 `reopenTextIndex` 骨架 |
| A5 | 编辑覆盖内容版本（SHA-256 写回 `books.sha256`） | `RevisionStore.java:24-45`；`ContentContracts.java:175-186` | Q1 以 `books.sha256` 为版本指纹，复用而非另造；编辑后 spec 自然过期 |
| A6 | 备份/恢复（清单 schema、ID 映射、SAF 回环） | `LibraryBackup.java` / `LibraryRestore.java` / `BackupManifest.java`；`validation/fixtures/backup/*` | B 批不碰 DB schema/清单/授权；`library-1000` 为独立合成夹具，不读用户文件；备份相关代码零改动 |
| A7 | 听书进度写回与阅读页同键（`chapter_/offset_/anchor_/progress_`） + 外部位置修订号 | `TtsPlaybackService.java:547-592`；`PositionSync.java:18-25` | `writePosition()` 一字不改；`PositionSync.newRevision()` 仍只作位置信号，**不作为 spec 指纹**（Q1 否决项） |
| A8 | 听书会话跨章按 `source.load()` 不重开索引 | `TtsPlaybackService.java:486-507` | 会话快照只存 `sessionSpec`（内存）；`loadChapter` 仅加守卫/注释，不改 `current.load()` 调用 |
| 0.55 | 导入反馈（结果对话框/失败明细/复制/另存；取消不写"导入完成"） | `FolderImportActivity.java:103,106-113,277-341` | 不修改该文件，仅 T07 回归跑一遍 |
| 0.49 | 清筛选保留纯文字关键词、范围切换清批量选择 | `MainActivity.java:597-599, 887-902, 520-526` | `buildShelfUi` 只改分组呈现，保留这三个方法行为；T06 断言关键词不被覆盖 |
| 0.56 | 排版草稿零写入取消 / 一次落盘一次重排 / 静态小样 | `ReaderActivity.java:2456-2617, 2683-2710`；`StyleDraft.java:1-164` | `StyleDraft` 与草稿面板零改动；UI-2 只加"更多"一级入口，不碰草稿路径 |
| 0.57 | 按书章节规则 + 编码覆盖 + 原位恢复 | `ReaderActivity.java:1508-1625, 1829-1912` | 作为 spec 唯一真源；不重写、不迁键；旧书降级 = 现有 `currentRule()` 语义 |
| A11Y-1 | 顶栏/底栏稳定 resource-id 与 contentDescription | `ReaderActivity.java:398-405, 483-487` | 新增按钮一律带 `contentDescription`；不删改既有按钮；读屏困难则回退原生控件（P2-2） |
| READ/EDIT/DATA | 阅读页锚点/原件保护/备份回环全绿 | A 批交付结论 | 本设计不改读写合同、不 bump 版本、`ol037` 阻塞不列为 B 批待办 |

---

## 6. 有序任务表 T01..T08

> 分解原则：core 纯逻辑底座 → Android 接线 → 搜索/听书/UI 顺序合并（三者都改 `ReaderActivity`/`TtsPlaybackService`，必须串行避免冲突）→ LIB-1 并行 → debug 插桩/夹具 → 全量回归 + 门禁。每项含依赖、改动文件、验收断言、回退点。

| ID | 任务名 | 类型 | 改动文件 | 依赖 | 验收断言 | 回退点 |
|---|---|---|---|---|---|---|
| **T01** | core 索引身份底座：`TextIndexSpec` + `SourceOffset` + `BookSearch.Hit` 扩展 | 纯逻辑 | `TextIndexSpec.java`(新)、`SourceOffset.java`(新)、`BookSearch.java`(改)、`TextIndexSpecTest.java`/`SourceOffsetTest.java`/`BookSearchSourceOffsetTest.java`(新)、`core-tests/README.md`(改) | — | `javac --release 17` 通过；Q1 四类断言 + Q2 四类断言（含与 A 批锚点金标对比）；Hit 旧构造器兼容、作品级偏移单调/边界相接；既存 `BookSearchTest` 零回归 | 撤 3 个新类 + `BookSearch.java` 改动；core 回到 0.63.0 逐字 |
| **T02** | Android 接线：`TextIndexRegistry` + `BookStore.sha256` + 三入口 spec 派生/传递 | 集成 | `TextIndexRegistry.java`(新)、`BookStore.java`(改)、`BookSearchActivity.java`/`TtsPlaybackService.java`/`TtsActivity.java`/`ReaderActivity.java`(改) | T01 | 同一本书三入口 `specId` 相等；旧书降级 spec == globalRule+AUTO；intent 序列化往返无损、缺字段→判过期；搜索开书按 spec 注入 rule/charset；`writePosition()` 字节不变 | 逐文件 revert；保留 T01 core（无 Android 调用时为空转） |
| **T03** | 搜索结果过期判定 + 作品级定位 | UI/集成 | `BookSearchActivity.java`(改，列表点击/`returnHit`/`onSave`)、`ReaderActivity.java`(改，`onActivityResult`/搜索 launch) | T01,T02 | spec 过期→提示"请重新查找"且不跳；fresh→按 `sourceOffset` 定位到同一原文字符；切规则/编码后旧结果被丢弃；A/B 双书隔离；contentDescription 可定位 | 撤 T03 的 Activity 改动（回退到章号跳转），spec 传递保留但只做提示 |
| **T04** | TTS 会话快照 + 新会话用新 spec | 服务/集成 | `TtsPlaybackService.java`(改，`Snapshot`/`openBook`/`loadChapter`/`stopPlayback`)、`TtsActivity.java`(改) | T01,T02 | 播放中外部改规则→当前会话按 s1 继续、不换章；停止重开→用 s2；`snapshot.specId` 正确；`writePosition()` 零改动 | 撤 T04 增量，回到原 3 参 `playBook` + 默认索引开书 |
| **T05** | UI-2 层级收敛 + P1-3 纯断言 + 3 条设备取证准备 | UI/验证 | `ReaderActivity.java`(改，`openMoreMenu`)、`IndexCrossEntryInstrumentation.java`(新，字号零重建 check 片) | T03（顺序合并 ReaderActivity） | 更多面板有字号/主题/可视/控制一级项；路径比原少一层；字号/主题即时生效且原字符可见；P1-3 断言 `book.size()`/缓存文件/锚点不变；3 条操作文案含前置/动作/预期/截图位 | 撤 `openMoreMenu` 新增按钮；断言失败才改 `changeTextOrTheme`（默认不改） |
| **T06** | LIB-1 层级统一 + 封面四格 + 占位 | UI/集成 | `MainActivity.java`(改，`buildShelfUi`/封面绑定)、`CoverCache.java`(新) | —（可与 T01..T05 并行，仅改 MainActivity 族） | 搜索/范围/筛选分组清晰；清筛选保留关键词（0.49）；每页 `preview()` ≤4；缺图占位沿用色板、滚动无残留；导入反馈（0.55）回归绿 | 逐项 revert；封面绑定回退到逐格 `CoverFiles.preview()` |
| **T07** | debug 插桩 + 1000 本夹具 + 性能采样 | 验证/夹具 | `IndexCrossEntryInstrumentation.java`(补完)、`app/src/debug/AndroidManifest.xml`(改)、`validation/fixtures/library-1000/*`(新)、`validation/fixtures/README.md`(改) | T01,T05,T06 | 插桩 `check()` 覆盖三入口 spec 一致/偏移单调/过期不跳/会话冻结/草稿零写入/封面≤4/字号零重建；夹具 SHA 清单可复现；perf-1000 冷/热各 20 次中位+P95（基线由 QA 提供，缺失标 BLOCKED） | 撤插桩注册与夹具目录；不影响生产代码 |
| **T08** | core 全量回归 + 构建门禁 + 设备验证清单 + 放行/回退 | 验证/门禁 | `core-tests/README.md`(补)、回归报告、`validation/` 记录（产出物） | T05,T07 | 新增 3 类 + 既存 84 类 core 全绿；`DATABASE_VERSION`/`SCHEMA_VERSION`/manifest/原生库 md5 与基线一致；0 FATAL/ANR/OOM；三卡门禁全绿才发候选；任一失败按卡回退、不 bump 版本 | 停单卡或撤该批次；不在失败状态下发包 |

### 6.1 任务依赖图（Mermaid）

```mermaid
graph LR
    T01[T01 core 身份底座<br/>纯逻辑] --> T02[T02 Android 接线<br/>三入口 spec]
    T02 --> T03[T03 搜索过期判定<br/>作品级定位]
    T03 --> T04[T04 TTS 会话快照]
    T04 --> T05[T05 UI-2 收敛<br/>P1-3 断言]
    T06[T06 LIB-1 层级+封面<br/>并行] --> T07[T07 插桩+1000夹具+perf]
    T01 --> T07
    T05 --> T07
    T07 --> T08[T08 全量回归+门禁<br/>放行/回退]
    style T01 fill:#e8f4ff,stroke:#3b82f6
    style T02 fill:#e8f4ff,stroke:#3b82f6
    style T03 fill:#fff4e5,stroke:#f59e0b
    style T04 fill:#fff4e5,stroke:#f59e0b
    style T05 fill:#fff4e5,stroke:#f59e0b
    style T06 fill:#eef7e8,stroke:#22a06b
    style T07 fill:#eef7e8,stroke:#22a06b
    style T08 fill:#fdeaea,stroke:#ef4444
```

> **顺序理由**：T03/T04/T05 都改 `ReaderActivity` 或 `TtsPlaybackService`，按方案执行清单**必须顺序合并**（INDEX-1 与 UI-2 同改 ReaderActivity）；T06 只改 MainActivity 族可与 core/接线并行，但门禁与 T08 一起过；T07 需 T01/T05/T06 就绪；T08 收口。

---

## 7. 测试策略

### 7.1 core 新增断言（纯 JVM，`javac --release 17`）

| 测试类 | 断言 |
|---|---|
| `TextIndexSpecTest` | ①同字节不同 prefs 命名 → specId 只随 encoding/rule 变；②模拟 EDIT-1 改 SHA → specId 变；③`PositionSync.newRevision()` 连变但 specId 不变（防错误指纹回归）；④`canonical` 顺序无关 + 长度前缀消歧；⑤非法 encoding/ruleMode clamp；⑥`matches/stale` null 安全 |
| `SourceOffsetTest` | ①`cumulative` 单调、越界 -1；②`of` 与 `ReaderActivity.anchorSourceOffset` 金标一致（用 `three-chapters-bom-crlf.txt` 的 `charCount` 复算）；③`resolve` 边界相接、无法定位返 `{-1,-1}`；④跨编码夹具（GB18030 vs UTF-8）旧 spec 判 stale、不返回章号 |
| `BookSearchSourceOffsetTest` | ①Hit 作品级偏移填充 = `sourceStart(ch)+start`；②`sourceStart(ch+1)=sourceEnd(ch)` 边界相接；③旧构造器 `sourceStart=-1` 兼容；④既存命中/大小写/模式/正则口径零回归 |

### 7.2 debug instrumentation 新增 check（`IndexCrossEntryInstrumentation`）

仿 `PlaybackInstrumentation.java:46-54,264` 的 `check(name,body)` 范式，注册见 `app/src/debug/AndroidManifest.xml:10-17`：

1. `spec derived identically across search/tts/reader` — 同书三入口 `specId` 相等。
2. `stale hit returns no chapter` — 改规则后旧结果被拒、无章号返回。
3. `source offset monotonic & boundary-joined` — 作品级偏移单调、边界相接。
4. `tts session snapshot frozen on external rule change` — 播放中改规则，`snapshot.specId` 不变、不换章。
5. `new tts session adopts new spec` — 停播重开后 `snapshot.specId` 更新。
6. `style draft cancel writes zero prefs` — 草稿取消/关闭/点外侧 prefs 字节比对为零写入（复用 `StyleDraftProbe` 口径）。
7. `font-size tweak does not rebuild book` — P1-3 断言：`book.size()`/缓存文件数/锚点原字符不变。
8. `cover previews bounded to four per page` — 每页 `CoverFiles.preview()` 调用 ≤4。
9. `library performance sample recorded` — 冷/热各 20 次中位/P95 写入日志；基线缺失标 BLOCKED。

### 7.3 真机夹具与设备步骤

- **夹具复用**（`validation/fixtures/`，不碰用户真实文件）：
  - `txt/three-chapters-bom-crlf.txt`（`[MARK-1-A]/[MARK-2-B]/[MARK-3-C]` 唯一行标记）— 搜索→定位、锚点金标对比。
  - `txt/manual-gb18030.txt` / `txt/manual-big5.txt` / `txt/utf16-bom.txt` — 跨编码过期判定（Q2）。
  - `markdown/fenced-sample.md` — 规则切换后旧结果废弃。
  - `collision/a/same-name.txt` 与 `collision/b/same-name.txt` — A/B 双书隔离（同内容不同授权）。
  - `validation/fixtures/library-1000/`（新增）— 1000 本性能。
- **设备步骤**（Android 12 MuMu + Android 17 真机；固定设备用明确 ADB 序列号，禁止清理标准包数据；字体倍率 1.0/1.3/2.0 各验一次）：
  1. 隔离包装合成书（三章 + GB18030 + Big5 + A/B 双书），采基线。
  2. 搜索"唯一行标记"→点结果→核对落点与 spec；改编码/规则→点旧结果→应提示"请重新查找"、不跳。
  3. 听书起播→播放中改规则→当前句继续；停止重开→用新 spec；锁屏/退出后会话状态一致。
  4. 书库首屏→搜索词/筛选/清筛选→关键词保留；缺图卡显示占位、滚动无残留；批量导入 0.55 回归。
  5. 1000 本夹具连续打开 20×2 次→记录中位/P95，候选 ≤ 基线×1.10；超标先查主线程 I/O。
  6. UI-2 三条操作（目录关闭回原字符 / 更多→字号主题即时 / 排版草稿取消零写入 + 应用一次）各留前后截图；TalkBack 顺序、启停读出、关闭后焦点回触发项；读屏困难则回退原生控件。
  7. 恢复设备原设置；所有取证用合成文件，备份回环仅用 `validation/fixtures/backup/*`。

---

## 8. 共享知识（跨文件约定）

1. **spec 键名 / extra 名**：`spec_bookId`、`spec_sha`、`spec_encoding`、`spec_ruleMode`、`spec_ruleCustom`、`spec_id`（Intent extra，字符串）；prefs 沿用 `text_encoding_<id>`、`chapter_rule_override_<id>`、`chapter_rule_mode[_<id>]`、`chapter_rule_custom[_<id>]`——**只增不改、不新建 spec 存储键**。
2. **偏移口径（唯一）**：作品级源偏移 = `Σ前序章 charCount + 章内偏移`（UTF-16 字符，非字节、非 `sourceStart`）；章内偏移 `start/end/matchStarts` 保留不动；跨编码不换算、按 spec 判过期；无法定位返回 `{-1,-1}` → 提示而非猜跳。
3. **spec 生命周期**：`TextIndexSpec` 是**派生值**（从 prefs + sha 现算），非持久化记录；搜索在 `entrySpec`、听书在 `sessionSpec`（内存、会话级）；`Snapshot.specId` 对外暴露供插桩；`stopPlayback`/`onDestroy` 清会话 spec。
4. **snapshot 生命周期（TTS）**：绑定点 = `openBook()` 成功载入后；失效点 = `ACTION_STOP`/`stopPlayback()`/`onDestroy()`；播放中外部改规则**不**触及会话 spec；新会话重新派生。`writePosition()` 与 `PositionSync.newRevision()` 一字不改。
5. **默认即零回归**：旧书无 override → globalRule + AUTO（现有 `currentRule()` 语义）；Hit 旧构造器 `sourceStart=-1`；`playBook` 3 参重载委托新重载（内部 `current()` 派生）；`applyTextStyle()` 无重建 → P1-3 纯断言；封面缺图占位沿用 `Ui.PANEL`/`Ui.MUTED`。
6. **generation / worker 纪律**：搜索作废复用 `generation`（`BookSearchActivity.java:168-181`）与 `libraryRequest`（`MainActivity.java:648`）；开书/重开复用单线程 `worker` + `runOnUiThread` + `isDestroyed/generation` 校验（`ReaderActivity.java:1834-1912`、`TtsPlaybackService.openBook:338-386`）；不新建线程池。
7. **错误文案（统一）**：spec 过期 = "索引已变化（编码/分章规则/正文已改），请重新查找"；spec 缺失/旧结果 = "请重新查找"；无封面 = "无封面"；空词 = "输入关键词，查找本书正文。不会搜索其他书籍。"（沿用 `BookSearchActivity.java:173`）。
8. **core / Android 边界**：`TextIndexSpec`/`SourceOffset`/`BookSearch` 在 core，禁 `import android.*`，必须能被 `javac --release 17` 与既存 core 一起编译；prefs、Dialog、Intent、LruCache、位图全部留在 Android 层。
9. **证据锚点（均为实读，供工程师复核）**：
   - 搜索：`BookSearchActivity.java:44,74-89,149-153,156-166,168-203,227-233,274-280`；`BookSearch.java:15-45,56-86,238-246`。
   - 听书：`TtsPlaybackService.java:90-115,141-146,331-387,486-507,547-592,747-770`；`TtsActivity.java:51-62`；`ReaderActivity.java:578-582`。
   - 规则/编码/锚点：`ReaderActivity.java:1188-1208,1215-1279,1281-1310,1508-1625,1829-1912,2162-2241`；`PositionSync.java:18-25`；`RevisionStore.java:24-45`；`TextEncoding.java:22-54`；`ChapterRule.java:24-29,142-166`。
   - 索引：`LazyChapterBook.java:64-90,134-150`；`TextChapterIndexer.java:36-121,158-181,259-321`；`ReadingAnchor.java:8-83`；`ProgressModel.java:9-79`。
   - 书库/封面：`MainActivity.java:44,404-472,520-526,643-744,803-826,887-902,1051-1054`；`CoverFiles.java:70-77`；`Ui.java:16-19`；`FolderImportActivity.java:103,106-113,277-341`。
   - UI-2：`ReaderActivity.java:398-405,483-492,584-603,669-726,2453-2617,2683-2724,2806-2847`；`StyleDraft.java:1-164`。
   - 插桩/夹具：`app/src/debug/AndroidManifest.xml:10-17`；`PlaybackInstrumentation.java:46-54,264`；`core-tests/README.md:3-8,58-90`；`validation/fixtures/README.md`；`validation/fixtures/MANIFEST.sha256`。

---

## 9. 待明确事项（仅列真正需要主理人/QA 输入的项，均给默认值，不阻塞工程师）

| # | 待明确 | 默认值（不阻塞实现） | 影响面 / 谁输入 |
|---|---|---|---|
| **U1** | 1000 本夹具基线数值与设备（PRD §1.8-6） | **默认：QA 提供基线前，T07 门禁标 BLOCKED，不填数、不发包**。本设计已给度量口径（冷/热各 20 次中位+P95，候选 ≤ 基线×1.10）与设备登记要求 | QA（数值 + Android 12 MuMu / Android 17 真机）；T07/T08 |
| **U2** | `books.sha256` 为 null 的旧书是否回写现算 SHA | **默认不回写**：registry 在 worker 现算 SHA 仅放入内存 spec，不写 DB（避免新增写入面、不动 A 批写入合同） | 主理人（若要回写需单开迁移提交）；T02 |
| **U3** | 「更多」一级入口是否同时移除可视选项内的字号/主题（避免双入口） | **默认保留**（不删功能，只在新入口标注"即时生效"），理由：0.56 草稿面板与可视选项既有项不动，回归风险最低 | 主理人/PM；T05 |
| **U4** | 封面 LRU 上限与每页上限的精确数值 | **默认 LRU=8、每页 ≤4**（PRD 明确"最多四格"；LRU 略大仅为 View 复用缓冲，不改变每页解码上限） | T06/T07；QA 性能门禁若超标可下调 LRU（不改每页 4） |
| **U5** | 搜索结果跨页作废是否沿用 `generation` 还是引入新 request | **默认沿用现有 `generation`**（`BookSearchActivity.java:168-181`），不新增计数器 | T02/T03 |
| **U6** | spec extra 序列化用字符串还是 Parcelable | **默认字符串 extra**（免 Parcelable、免新类、跨进程/通知安全）；`claimedFrom` 缺字段 → null → 判过期 | T02 |

> 以上默认决策均按"务实、零回归、MuMu 可验证、以源码为准"确定，工程师可直接按默认实现；U1 需 QA 回填数值才能放行门禁，其余不阻塞。

---

（OpenLeaf B 批增量架构设计完）
