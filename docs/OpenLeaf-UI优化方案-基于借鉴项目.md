# OpenLeaf UI 优化方案 · 基于借鉴项目与本地可复现程度评估

> **文档性质**：纯 UI/交互设计交付。未改源码、未提交、未构建、未碰设备、未动工作树。所有验收口径均为**待执行规格**，不是已通过记录。
>
> **基线**：仓库 `openleaf-qa-c0b6e3`，`main@85023cc`（0.66.0/vc78）。UI 全部由 `Ui.*` 工厂代码构造，四导航固定（书库/媒体/扩展/我的），三方向令牌（A 安静书房 / B 效率工具 / C 内容画廊），`ThemePalette` 4 档主题（第 4 档 AMOLED 已落地）。
>
> **两条硬输入**：
> 1. `deliverables/GitHub-可学习借鉴项目清单.md`（49 项目，四类，含每类"最值得借鉴 3 个"）；
> 2. `deliverables/OpenLeaf-借鉴项目本地功能可复现程度评估.md` + `deliverables/evidence-repro/` 四份分类明细（232 功能点，A115 / B58 / C0 / D12 / E47）。
>
> **合规口径**：只取操作逻辑、信息层级、交互形态，**零复制**任何项目的源码、字符串、图标、配色数值。GPL/AGPL/商业项目只借形态。所有设计决策均可追溯到"借鉴项目 + 可复现级别"。

---

## 1. 设计原则

| # | 原则 | 来源项目（地址） | 为什么适合 OpenLeaf |
|---|---|---|---|
| P1 | **入口可达性 ≤2 次点按**：所有新能力从四导航出发最多两次点按到达；每次点按必须落到一个有真实功能或真实说明的页面，不为了"可达"制造空入口。 | `qier222/YesPlayMusic`（github.com/qier222/YesPlayMusic，GPL，只借层级）"Now Playing 单页承载歌词/队列但移动端分面板"；`chmouel/liseur`（github.com/chmouel/liseur，MIT）按书/全库分层设置 | 四导航恒定，新能力只能进二级分区；借鉴 YesPlayMusic 的"一页分面板"而非桌面同屏全铺，正好匹配"不新增第五导航 + ≤2 次点按"约束。 |
| P2 | **A/B 才做真入口，D/E 只做说明或结构占位**：A 已具备=复用不重做、B 本地可复现=本次可新增真入口；D 在线/模型、E 定位冲突只显示条件说明（含"为什么不可用"），不渲染灰色可点卡、不弹强制安装引导。 | `cookpete/react-player`（github.com/cookpete/react-player，MIT）`canPlay(src)` 能力门控、"先问后显"；`crmne/spotifast`（github.com/crmne/spotifast，MIT）按能力分级 DSP、不支持时旁路；评估总报告 §7 D 级离线降级 | OpenLeaf 反伪交付红线（CORE-00 / PROTO-BOUND）：按钮可点但无真实执行路径即失败。react-player 的"先问后显"是把这条红线变成可观察交互的最直接形态。 |
| P3 | **四导航恒定**：书库/媒体/扩展/我的四项永不增至第五项；新能力（来源/AI/下载/本地提纲/设置）走二级分区、上下文入口与扩展壳层。 | `mpv-player/mpv`（github.com/mpv-player/mpv，GPLv2+，只借原则）OSC"画面优先、控制层可组合、不重写播态"；`ilhamdanials/baca.`（github.com/ilhamdanials/baca.，MIT）沉浸滚动隐藏导航 | mpv 证明"控制层可以组合而不改主体"；baca. 证明导航可隐藏而非增加。两者共同支撑"能力增长但导航恒定"，且媒体内部分类不占一级导航（v4 NAV-04）。 |
| P4 | **令牌集中化**：所有新增卡片/按钮/徽标复用三方向 12 角色与 `ThemePalette` 语义映射，颜色/图标单一真源，禁止硬编码 ARGB。 | `muxinc/media-chrome`（github.com/muxinc/media-chrome，MIT）CSS 令牌化主题、集中控制器/状态下行；`pear-devs/pear-desktop`（github.com/pear-devs/pear-desktop，MIT）"外部主题文件导致颜色散落"是反例 | 0.46 C1/C2 已做单一真源；四主题 × 三方向 × 多入口，任何硬编码都会在改色时漏改。media-chrome 的令牌集中化与本项目同源，pear 的反例直接印证收益。 |
| P5 | **信息层级先于视觉样式**：先把高频、已具备的能力提到首屏/一级面板，把调试性、低频项收进"更多"二级分区；本轮不重写视觉语言。 | `chmouel/liseur`（github.com/chmouel/liseur，MIT，本类信息密度最高）页脚剩余量+预计时间、分层设置；`gotson/komga`（github.com/gotson/komga，MIT）参数密度 ScaleType 五档/封面三态 | 用户要的是"操作逻辑优化"，不是重新设计外观。liseur/Komga 证明高密度信息可以靠层级而非涂色达成，且大量对应项已是 A 级（见 §3），零增量成本。 |
| P6 | **正交拆分**：形态与方向分开成组，用户先选"方向/模式"再选"布局/适配"，一组单选只表达一个维度。 | `mihonapp/mihon`（github.com/mihonapp/mihon，Apache-2.0）viewer（单/双页）与方向（LTR/RTL）正交拆分为二级"阅读方式"面板；`Houdoku`（github.com/xgi/houdoku，MIT）`OffsetPages` 封面三态、`LongStrip` 独立档、`maxPageWidth` 独立档 | 漫画"阅读方式"现只有方向 × 单/双页三档，条漫/ScaleType/页宽都缺；Mihon+Houdoku 共同指向"正交拆分 + 独立档位"，可一次补齐五个项目共同推动的档位缺口（均为 B 级）。 |
| P7 | **原件零改动、关系存独立 DB**：标签只存本地 DB 不写回原书；UI 只呈现来源/大小/导入时间，不制造第二份条目。 | `oniony/TMSU`（github.com/oniony/TMSU，许可不明确，零代码借用）"does not alter your files in any way" + 独立 DB + key=value 组合查询；`tagspaces/tagspaces`（github.com/tagspaces/tagspaces，AGPL，只借形态）标签只存本地 DB；`restic/restic`（github.com/restic/restic，BSD-2）不可信位置校验 | 正是 OpenLeaf `book_references.source_uri` 的设计（A 级印证）。标签命名空间（B）与导入去重（A）的 UI 必须延续"只登记不改写原件"，否则会破坏用户信任与备份边界。 |

---

## 2. 现状差距表（只把 A/B 级列入可改范围）

> 列"差距"只描述**可借鉴的形态差距**，D/E 方向不在本表可改范围，统一进 §7。级别以评估明细为准（A=已具备，B=本次可新增入口）。

| 页面 | 借鉴项目怎么做（形态） | OpenLeaf 现状（HEAD 源码事实） | 差距（可改） | A/B 可落地 |
|---|---|---|---|---|
| 书库 | TMSU/TagSpaces 三域标签 + `key=value` 组合筛选；Simple File Manager / czkawka 的 Big Files 按大小排序与分组 | `#tag` + 关键词 + 格式/文件夹筛选叠加已具备（A）；`book_tags` 只有 `tag_key`/`name` 无 namespace（B）；`DirectoryScanner` 已取 `COLUMN_SIZE` 但无按大小列出（B） | 缺"用户/来源/系统"三域标签分组入口；缺从书库到达大文件扫描的真入口 | **B**：标签命名空间、大文件扫描（均一期） |
| 阅读 | liseur 页脚剩余量+预计时间、按书/全库分层、结构锚点；KOReader 全书/本章进度口径 | `ReadingPace.chapterFooterLabel()` 已接 `ReaderActivity:1386`（A）；`ChapterOutline` 已接 `:1497-1543`（A）；`ThemePalette` 第 4 档 AMOLED（A） | A 级能力"藏得深"：本地提纲未在目录首屏明确成组、页脚指标可更聚焦；统计导出未做（B） | **A 复用前置** + **B**：阅读统计 MD/CSV 导出（一期） |
| 漫画 | Komga/Houdoku/Mihon 阅读方式正交拆分 + ScaleType 五档 + 条漫独立 viewer + 重复页仅提示 | 方向 × 单/双页/封面三态已具备（A）；三个 ImageView 写死 `FIT_CENTER`（B）；无条漫档、`stripMode` 非 viewer（B）；重复检测只文件级（B） | 缺条漫第四档、ScaleType 五档、页间距/页宽档、页级重复提示 | **B**：条漫 viewer、ScaleType 五档、页间距/页宽、重复页提示 |
| 音频 | museeks/iptvnator m3u 纯文本列表；spotifast 缓存占用可见+清理；LocalPlayer 可重排队列 | 歌词/队列分面板、倍速、定时、5 段 EQ、64 段频谱、能力降级均 A；无 m3u（B）、无缓存占用 UI（B）、队列无拖拽（B） | 缺"列表文件 → 本地队列"闭环、缓存治理入口、队列手动换序 | **B**：m3u 导入导出、缓存占用与清理（一期）；队列重排（二期） |
| 视频 | VLC/mpv/iina 音轨字幕集中入口 + 屏上控制层；iina 同名字幕智能匹配；react-player `canPlay` 门控 | `MediaSourceActivity:365-395` 统一音轨/字幕面板（A，V1 已落地）；PlayerView 自带控制层（A）；字幕只能手动 SAF（B）；无前置能力门控（B） | 缺同名字幕自动关联、打开前能力提示；集中入口本身已是 A，不重做 | **A 复用** + **B**：同名字幕匹配、canPlay 前置门控（二期） |
| 扩展 | react-player 先问后显；baca./novel-sound 自带 key 的知情交互；media-chrome 令牌化 | 已安装插件/真实边界卡/最多 2 固定位已具备（A）；来源/AI 分区为空（D），下载管理槽位未注册 | 需把未来能力做成"条件说明分区"，而非灰色卡或假安装按钮 | **D 占位说明**（不做真入口）；槽位结构预留（P5） |
| 设置/我的 | Syncthing 容量上限（先时间后大小）；Nextcloud 应用内日志搜索/分享 | 阅读与记录/文件与任务/数据与设置分组已具备（A）；无容量上限策略（B）、无应用内日志 UI（B） | 缺存储上限入口与日志检索分享（后者需剔除正文/路径/凭据） | **B**：容量上限策略（二期）；日志入口为二期备选 |

**结论**：7 个页面里，书库/阅读/漫画/音频/视频/设置均有 A/B 级可改项；扩展中心本页**无 A/B 级可新增入口**，仅做 D 级条件说明与槽位结构预留，不硬凑可点功能。

---

## 3. 逐页优化方案

> 每页按"信息层级 → 控件与文案（只描述形态，不复制原文/图标）→ 借鉴来源 → 可复现级别 → 改造锚点"给出。级别口径：**A=复用不重做**、**B=本次新增真入口**、**D/E=仅说明不渲染可点**。

### 3.1 书库（含标签命名空间、大文件扫描入口）

**信息层级调整**
- 首屏顺序保持 v4：`搜索 → 单一续读 → 范围/筛选 → 书籍`。本轮只做两处前置：① 在筛选区把"标签"提升为与"格式/状态"并列的独立维度；② 在"导入"路径内新增"大文件扫描"作为内置来源之一，与"选择文件/扫描文件夹"同级。
- 调试/低频项（来源连接状态、权限细节）收进"更多/次级说明"，不占筛选行。

**具体控件与文案**
- 筛选区新增"标签"胶囊组，按三域分组显示"用户 / 来源 / 系统"三个小节标题；每节列出该域已有标签，点按叠加到现有 `#tag` 组合筛选（复用 A）。文案只写分组名与标签名，不照搬任何项目的字符串。
- 详情卡新增"命名空间"只读属性行：值来自 DB 的 namespace 列（本次 B 新增），用户不能在此编辑来源域/系统域标签。
- 导入面板新增真入口"扫描大文件"：进入后列出授权目录内按大小降序的文件（阈值分组 + 上限截断），每项显示真实大小与"导入到书库"次级动作；空结果给"未发现超过阈值的文件"。**不显示假进度、不伪造总数**。

**借鉴来源**
- 三域标签与组合筛选：`oniony/TMSU`（github.com/oniony/TMSU）key=value + AND/NOT 查询、标签存独立 DB；`tagspaces/tagspaces`（github.com/tagspaces/tagspaces，AGPL，只借形态）。
- 大文件扫描：`SimpleMobileTools/Simple-File-Manager`（github.com/SimpleMobileTools/Simple-File-Manager）Storage Analysis / Big Files；`qarmin/czkawka`（github.com/qarmin/czkawka）Big Files 分层判定（文件名→大小→hash）。

**可复现级别**
- A 复用：组合筛选（`MainActivity:932-959`）、详情 `source_uri`/大小/导入时间（`BookDetailActivity:115-121`）、文件级 SHA-256 去重（A）。
- B 新增入口：① 标签命名空间筛选面板（一期 backlog #1）；② 大文件扫描入口（一期 #3）。
- D/E：任意 SAF 文件的"最近打开"索引是 B（二期备选，本期不渲染）；云同步/P2P 是 E（见 §7）。

**改造锚点**
- `MainActivity.library()` 筛选区（现 `:932-959`）、`MainActivity` 导入入口（`:686` 扫描文件夹）；`BookDetailActivity:115-121` 详情属性区；`PickerImport.sourceItems():131` 内置来源项；复用 `core/DirectoryScanner.java:74-101` 的 `COLUMN_SIZE` 元数据，下沉纯 JVM `BigFileScan`（排序/上限/分组）进 core 门禁。

---

### 3.2 阅读器（含本地提纲、页脚剩余时间、AMOLED）

**信息层级调整**
- 固定主栏顺序保持 `目录 / 排版 / 听书 / 更多`（A，不增第五按钮）。本轮把"目录"面板内新增一组明确的**本地提纲**分区，与"全书目录"并列显示"全书 / 本章"两个口径；节点点击跳到该章开头。
- 页脚**只保留一个主要指标**：默认"本章剩约 M 字 · 预计 K 分钟"（有可靠估算才显示；无数值不显示，不伪造 0%）；全书百分比、编码/CSS/主题等调试状态收进"更多/排版"。
- "更多"分**内置区**（查找、标注管理、统计导出等）与**扩展区**（AI 槽位）；扩展区为空时不渲染分组。

**具体控件与文案**
- 本地提纲分区：两级标题（章/节）与折叠态，节点显示为可点行，点按跳章；无章节规则时显示"无法确定章节结构"而非空列表。
- 页脚指标行：形态为单条辅助文字，只描述剩余量与预计时间；工具显隐不改变正文宽高与页锚点。
- AMOLED：正文纸色用第 4 档纯黑，UI chrome 仍走三方向令牌；系统主题跟随不进 AMOLED（避免 UI 全局纯黑）。正文与 UI 令牌分离。
- 统计导出入口（B）：`更多 → 统计导出` 一次点按进入，选择 MD / CSV，写出真实文件；成功提示带文件名与路径摘要，失败给真实原因。
- AI 槽位（D）：`更多 → 扩展区 → AI` 显示只读条件说明，不渲染可点按钮。文案示例："当前使用本地提纲（离线）。AI 翻译/总结/思维导图需本地模型或自带密钥，未配置时不调用，也不会上传你的正文。"

**借鉴来源**
- 本地提纲与页脚：`chmouel/liseur`（github.com/chmouel/liseur，MIT）结构锚点+字节加权进度、页脚本章剩余量+预计时间、按书/全库分层；`KOReader`（github.com/koreader/koreader，AGPL，只借原理）全书/本章进度口径。
- AMOLED：`chmouel/liseur` OLED Black、`ilhamdanials/baca.`（github.com/ilhamdanials/baca.，MIT）AMOLED 仅用于书正文。
- 统计导出：`KOReader` statistics 热力图/分列统计、`Anxcye/anx-reader`（github.com/Anxcye/anx-reader，MIT）阅读统计。
- AI 知情交互（D 形态）：`ilhamdanials/baca.`、`ch6vip/novel-sound`（github.com/ch6vip/novel-sound，GPL，只借形态）。

**可复现级别**
- A 复用（不重做）：本地提纲 `ChapterOutline.build/visible`（`core/ChapterOutline.java:44,111` → `ReaderActivity:1497-1543`）、页脚 `ReadingPace.chapterFooterLabel()`（`core/ReadingPace.java:32` → `ReaderActivity:1386`）、AMOLED（`ThemePalette:24,28,31`）、5 色 3 样式标注、排版五档。
- B 新增入口：阅读统计 MD/CSV 导出（一期 backlog #6）。
- B 备选（二期，本期不渲染）：脚注卡片、词汇本+间隔复习、音色面板、沉浸滚动。
- D 占位说明：AI 槽位（四期），不渲染可点入口。

**改造锚点**
- `ReaderActivity.openMoreMenu():593-625`（内置区追加统计导出行；扩展区插入 `ContributionRegistry.contributionsFor(READER_MORE, facts)`，无贡献则不加 View）；目录面板 `ReaderActivity:1497-1543`（本地提纲分区）；页脚 `ReaderActivity:1386`；主栏 `:417`/`:520` 不动；`core/ReadingPace.java:32`、`core/ThemePalette.java:24/28/31`。

---

### 3.3 漫画（条漫独立 viewer 入口、ScaleType 五档、重复页提示）

**信息层级调整**
- 一级保持"返回 / 作品或章节名 / 更多" + 底部"上一页 / 页码 / 下一页 / 阅读方式"。
- 二级"阅读方式"面板改为**正交三维度**，顺序固定：① 阅读方向（从左到右 / 从右到左）；② 页面布局（单页 / 双页 / 封面单独显示 [映射原三态] / **条漫（连续流）**）；③ 显示适配（ScaleType 五档 + 页间距档 + 页宽档）。每组单选只表达一个维度，旧三态不丢。
- 重复页提示就地在打开漫画时出现，不阻断阅读，不新增主栏按钮。

**具体控件与文案**
- 条漫档：点选后进入独立连续流 viewer（复用 `FlatFlow`/`ChapterCache`，与跨章 ±1 缓存同批改）；缺章时不误报"文件损坏"，提示"本章暂不可用"。
- ScaleType 五档：原生 `ImageView.ScaleType` 枚举的一组单选；未选时维持既有 `FIT_CENTER`，不影响阅读。
- 页间距/页宽档：独立数值档（0 间距、默认 100% 页宽），只改渲染 inset/比例，不改页序。
- 重复页提示形态：一行只读说明 + "知道了"，例如"检测到 N 组重复页，已保留原页，仅提示不删除"；无自动删除动作。
- 漫画源入口（D）：来源面板只读说明"漫画源尚未启用；已下载章节照常阅读"，不渲染安装/启用按钮。

**借鉴来源**
- 条漫独立 viewer：`youniaogu/MangaReader`（github.com/youniaogu/MangaReader，MIT）翻页/条漫/平铺双页四模式且条漫应作独立 viewer；`xgi/houdoku`（MIT）`LongStrip`；`gotson/komga`（MIT）条漫；`ollm/OpenComic`（GPL，只借形态）Webtoon 与阅读方式拆分；`KotatsuApp/Kotatsu`（GPL，已关停，只借形态）standard/webtoon 两套阅读器分离。
- ScaleType 五档与页间距/页宽：`gotson/komga`（MIT）ScaleType 五档/页间距档、`xgi/houdoku`（MIT）`maxPageWidth` 10–100%。
- 封面三态 + 双页槽位（A 基线）：`gotson/komga`、`xgi/houdoku`、`mihonapp/mihon`（Apache-2.0）。
- 重复页仅提示不删：`gotson/komga`、`qarmin/czkawka`（MIT 代码部分）。

**可复现级别**
- A 复用（不重做）：封面三态 `ComicSlots.CoverMode`（`core/ComicSlots.java:21,163-205`）、双页槽位、跨章 ±1 缓存（`core/ChapterCache.java:26-34`）、大图缩放闭环（`ZoomImageView.java:61-134`，0.41 已落地）、无下一章提示（`ComicActivity:1036-1039`）。
- B 新增入口：① 条漫档（二期 #8）；② ScaleType 五档（二期 #9）；③ 页间距档、④ 页宽档（二期 #10）；⑤ 重复页检测提示（一期 #7）。
- B 备选（二期，本期不渲染）：浮动放大镜、手势共存、Guided View、高刷参数、ComicRack `.cbl` 解析。
- D 占位说明：漫画源（三期）；E 不渲染：7z/RAR5 扩展。

**改造锚点**
- `ComicActivity.showReadingMethodDialog():251-290`（加条漫档、ScaleType 组、页间距/页宽组，仍是正交单选）；`ComicActivity:143,152-153`（去掉写死 `FIT_CENTER`，改读偏好）；解压缓存后接页级 SHA-256 比对（`core/` 纯 JVM）；跨章预取与 `core/ChapterCache.java:26-34` 同批改；`ComicActivity:871-882` 大图缩放闭环不要动。

---

### 3.4 音频（歌词/队列/倍速/定时/m3u/缓存清理）

**信息层级调整**
- "正在播放"稳定承载标题/封面/单一进度/上一首-播放暂停-下一首；一次点按进 `歌词`、`队列（N）`、`音效` 三个面板（A，保持）。
- 倍速当前值、睡眠定时剩余时间常驻在状态区（A，从当前值派生单一真源，不另造 label）。
- 新增两个治理入口收进"更多"组：`播放列表（m3u）`、`缓存占用`；队列面板内新增"排序"模式（二期）。

**具体控件与文案**
- m3u 入口：一次点按进入，含"导出当前队列"与"从文件导入列表"；导出后提示真实文件名与条数，导入后进入统一导入确认（数量对账、去重、结果分类），不绕过确认流程。
- 缓存入口：显示真实占用汇总与清理候选列表（按来源/类型分组），确认后清理并回收存储；无占用时显示"暂无可清理缓存"，不显示假数字。
- 队列面板（二期）："排序"模式下长按上移/下移，或拖拽换序；退出排序不改变当前播放项。
- 在线歌词（D）条件说明："在线歌词未启用；当前使用同名本地歌词（.lrc → .srt → .txt）与旧缓存"，不渲染联网按钮。

**借鉴来源**
- m3u：`martpie/museeks`（github.com/martpie/museeks，MIT）`.m3u` 纯文本 `#EXTM3U`+`#EXTINF`+URI；`4gray/iptvnator`（github.com/4gray/iptvnator，MIT，商标保留）M3U 纯文本解析（仅文本，M3U8 在线流不做）。
- 缓存占用可见与清理：`crmne/spotifast`（github.com/crmne/spotifast，MIT）。
- 可重排队列：`cvc953/LocalPlayer`（github.com/cvc953/LocalPlayer，MIT）可拖拽重排队列 + 三态 repeat。
- 歌词/队列分面板与常驻值：`qier222/YesPlayMusic`（GPL，只借层级）、`algerkong/AlgerMusicPlayer`（github.com/algerkong/AlgerMusicPlayer，禁商声明，只借交互形态）。
- 在线歌词回退形态（D）：`crmne/spotifast` 歌词主源失败→在线回退（本方案只借"失败说明"，不引联网）。

**可复现级别**
- A 复用（不重做）：队列与 Play next（`core/PlaybackQueue.java`）、倍速（`SPEEDS` 五档 `core/PlaybackQueue.java:15`）、三态循环、睡眠定时（`AudioPlayerActivity:100-125/842-853/616-620` + `core/SpeechText.java:313-340`）、4 格式歌词回退（`core/Lyrics.java`）、5 段 EQ + 限幅、64 段频谱（`core/AudioDsp.SpectrumAnalyzer` + `SpectrumView`）、能力降级文案（`core/AudioCapability.java:25-40`）、封面读取。
- B 新增入口：① m3u 导入导出（一期 #4）；② 缓存占用与清理（一期 #5）；③ 队列重排（二期备选）。
- B 备选（二期，本期不渲染）：沉浸歌词/独立歌词窗、淡出定时、10 段 EQ/ReplayGain、无缝播放、前台服务+miniplayer、码率显示、库自动刷新。
- D 占位说明：在线歌词 LRCLIB（三期）；E 不渲染：Spotify Connect/Premium、在线音源、WakeLock 常驻。

**改造锚点**
- `AudioPlayerActivity` 更多菜单（`:585-620` 一带，倍速/定时 label 从当前值派生 `:484/585-586`）；歌词面板 `:691-716`、队列会话 `:724`（不要重建会话）；`core/` 新增纯 JVM `M3uPlaylist`（进 `run-coretests.ps1`）；缓存汇总复用 `core/MediaDownloads.java:24-34` 的 `bytes` 字段 + 目录扫描；媒体键会话 `:1159-1179` 不动。

---

### 3.5 视频（音轨字幕集中入口）

**信息层级调整**
- 保留唯一 `PlayerView` 实例与一套自带控制层（A）：顶部"返回 / 标题"，画面自适应，不叠第二条进度条、不重写 Media3 播态。
- 音轨/字幕维持**同一入口的分组面板**（A）：音轨单选 + 本地字幕 SAF 选择 + 无可切音轨的原因说明 + 字幕失败就地文案。本轮不新增第二个入口。
- 新增两处**能力提示**（二期 B）：打开视频前按扩展名/MIME 的前置可播放提示；同名本地字幕自动关联后的就地说明。二者是提示，不是新按钮。

**具体控件与文案**
- 前置门控提示（B，形态借 react-player `canPlay`）：仅当探测显示可能不支持时显示"当前格式可能无法播放，可尝试更换文件"，仍保留 Media3 事后错误路径，不把提示当保证。
- 同名字幕说明（B）：面板内增加一行"已自动关联同名字幕（.srt/.ass）"，用户可手动改选；无同名文件时保持现有"选择字幕"入口，不伪造关联。
- 视频源（D）：来源面板只读说明"视频源尚未启用；本地视频与已下载视频照常播放"，不渲染下载/安装按钮。

**借鉴来源**
- 音轨字幕集中入口：`videolan/vlc-android`（github.com/videolan/vlc-android，GPL/LGPL，只借交互）VLC 手册集中入口；`iina/iina`（github.com/iina/iina，GPL，只借原则）字幕/播放列表/章节集中；`mpv-player/mpv`（GPLv2+，只借原则）OSC 屏上控制层。
- 控件令牌化与状态下行：`muxinc/media-chrome`（MIT）集中控制器/状态下行。
- 前置能力门控：`cookpete/react-player`（MIT）`canPlay(src)` 门控+不匹配回退。
- 同名字幕匹配：`iina/iina` 本地字幕智能匹配（同名自动关联）。

**可复现级别**
- A 复用（不重做）：音轨/字幕统一分组面板（`MediaSourceActivity:365-395`，V1 已落地）、屏上控制层（`:312-330` PlayerView 自带）、音视频会话分离（`core/MediaSessionIdentity.java`）、控件令牌化。
- B 新增提示（二期）：① 同名字幕自动关联（#2）；② canPlay 前置门控提示。均为提示型 UI，不新增一级按钮。
- D 占位说明：视频源统一门面（三期）；E 不渲染：PiP、在线字幕、全格式/8K/HDR、投屏、弹幕。

**改造锚点**
- `MediaSourceActivity:365-395`（在现有分组面板内追加同名关联说明行，不新增入口）；`:348/391-393` 字幕 SAF 选择路径旁加同名匹配；`:323-325` 事后错误提示旁加前置门控（复用 `core/AudioCapability` 的"先问后显"形态，视频侧新增纯 JVM 探测）；`new PlayerView(this)` 单实例与 `:312-330` 不动。

---

### 3.6 扩展中心（来源/AI 二级分区占位 + 下载管理槽位）

> 本页**无 A/B 级可新增入口**。`.render()` 末尾改为遍历 `ContributionRegistry.sectionsFor(EXTENSION_ENTRIES)`；来源/AI 两个 `SectionSpec` 只放 `emptyText`/`boundaryText` 只读说明，不放可点控件。

**信息层级调整**
- 分区顺序固定：发现（真实边界）→ 已安装（真卡片）→ 来源（占位说明）→ AI（占位说明）。每张边界卡分别引用各自单真源文案，不合并成一句泛化说明。
- 两张卡各自独立：「本地文本插件（只读本地文件）」引用 `PluginBoundary.ACCESS_SCOPE`；「内容来源（联网下载，默认关闭）」引用 `SourceBoundary.ACCESS_SCOPE`（后者为三期契约，未就绪时只显示边界说明）。

**具体控件与文案（条件说明示例，均不可点）**
- 来源分区：`"内容来源尚未启用。当前仅使用你本地导入的内容；来源由你自行添加并自负版权责任，启用前不会联网。"`
- AI 分区：`"当前使用本地提纲（离线）。AI 翻译/总结/思维导图需本地模型或自带密钥，未配置时不调用，也不会上传你的正文。"`
- 发现页保持现有只读真实文案，不渲染可点安装/启用按钮、不弹强制安装引导。
- 下载管理槽位挂在「我的 → 文件与任务 → 下载」，只在有真实来源注册后才渲染行；未注册时显示条件说明，不制造假任务列表。

**借鉴来源**
- 先问后显/能力门控：`cookpete/react-player`（MIT）、`crmne/spotifast`（MIT）能力分级与降级文案。
- 自带 key 的知情交互形态：`ilhamdanials/baca.`（MIT）、`ch6vip/novel-sound`（GPL，只借形态）；`pear-devs/pear-desktop`（MIT）令牌集中反例印证。
- 缓存/下载治理：`crmne/spotifast`。

**可复现级别**
- A 复用：已安装插件真卡片、发现页真实边界、最多 2 个用户主动固定快捷位（全局上限）。
- D 占位说明：来源分区（三期）、AI 分区（四期）、下载管理槽位（三期）——均只显示条件说明，不渲染可点功能。
- E 不渲染：假市场/榜单/评分、假权限勾选、假安装成功、安全模式假开关、固定快捷位自动占位。

**改造锚点**
- `ExtensionScreen.render():28`（改为遍历 `SectionSpec` 列表）、`showDiscoverBoundary():44`、`showInstalled():59`（真卡片复用 `PluginScreen` 不变）；`core/SlotCatalog.java` + `core/ContributionRegistry.java`（纯 JVM，进门禁）；两张边界卡分别引用 `PluginBoundary.ACCESS_SCOPE` 与（三期）`SourceBoundary.ACCESS_SCOPE`；`Ui.sectionTitle():135`/`groupCard():230`/`groupRow():236`/`notice():264` 不改签名。

---

### 3.7 设置 / 我的（容量上限、日志、外观）

**信息层级调整**
- 「我的」保持"阅读与记录 / 文件与任务 / 数据与设置"分组列表（A），不用高卡片堆砌。
- 「文件与任务」内预留"下载管理"槽位（条件说明态）；新增"存储上限"入口（二期 B），与备份页的"备份范围说明"并列。
- 「数据与设置」新增"应用日志"入口（二期备选，需先做脱敏）：环形缓冲 + 搜索/分享出口，默认剔除正文、选区、完整路径与凭据，用户预览后再导出。
- 外观与阅读偏好沿用三方向令牌 + 四主题；墨水屏纯黑白档（B，二期）若排期则在令牌内加档，不改四导航。

**具体控件与文案**
- 存储上限入口：显示当前占用与策略说明"先按时间清理、再按大小删除最旧"，用户设定上限后由纯 JVM 规则计算清理计划，删除前二次确认。
- 日志入口：搜索框 + 分享动作；分享前预览面板列出被剔除的字段类别，不展示原文正文/凭据。
- 不显示"一键无损恢复"、假同步状态、虚构头像/会员横幅（E/反例）。

**借鉴来源**
- 容量上限策略：`syncthing/syncthing`（github.com/syncthing/syncthing，MPLv2）trashcan/versioner 有 `maxSize`、先按时间清理再按大小删最旧。
- 应用内日志搜索/分享：`nextcloud/android`（github.com/nextcloud/android，GPLv2+）应用内日志可搜索/分享（只借形态，不接服务端）。
- 墨水屏/纯黑白档：`KOReader`（AGPL，只借原理）、`ilhamdanials/baca.`（MIT）。

**可复现级别**
- A 复用：我的分组列表、备份范围与恢复校验说明、三方向/四主题偏好。
- B 新增入口：容量上限策略（二期 #11）。
- B 备选（二期）：应用内日志搜索/分享、墨水屏档、任意 SAF 文件最近打开（二期 #相关）。
- E 不渲染：云同步/服务端/细粒度假权限勾选。

**改造锚点**
- `MainActivity.about():2121`（"我的"分组渲染，`about():2158` 插件入口保持兼容跳转）；`BackupActivity.doExport:97-123`（导出后校验接线属一期 backlog #2，UI 只呈现真实结果）；容量策略下沉纯 JVM `RetentionPolicy` 进 core 门禁；`core/ThemePalette.java:24`（若加墨水屏档）。

---

## 4. UI 令牌与视觉规范

**沿用 v4 三方向令牌，不新增主题、不新增方向。** 下表只给新增角色映射，颜色一律通过现有 `Ui.color(direction, Role)` / `UiTokens` / `ThemePalette` 取，禁止硬编码 ARGB。

| 新控件 | 角色映射（使用现有 Role） | 说明 |
|---|---|---|
| 分区卡（来源/AI 占位） | 底 `SURFACE`、边 `DIVIDER`、标题 `PRIMARY`、说明 `SECONDARY`；条件说明底 `statusBackground(d, WARN)`、字 `statusForeground(d, WARN)` | 用 `Ui.section()/groupCard()/notice()`（`:135/230/264`）薄封装，内部走 `UiTokens`；WARN 底禁止写死 |
| 徽标：标签三域（用户/来源/系统） | 底 `ACCENT_SOFT`，字 `PRIMARY`；系统域只读时底 `SOFT` | 选中同时有文字/勾选/边界，不靠色差 |
| 新入口主按钮（m3u/缓存/扫描/统计导出） | 实心 `ACCENT` + `ON_ACCENT`；次按钮 `SURFACE` + `PRIMARY` + `DIVIDER` 边 | 复用 `Ui.primary` 语义；每工具状态至多一个强调操作 |
| 状态徽标：A 已具备 / B 待做 / D 未就绪 | A=`ACCENT_SOFT`；B=`statusBackground(d, WARN)`；D=`SECONDARY` | 仅用于说明文字旁的状态提示，**不用于渲染可点假入口** |
| 危险操作（删除缓存/清理上限确认） | 描边/浅底：`statusBackground(d, DANGER)` + `Role.DANGER`；实心：`DANGER` + `onStatus(d)` | `ON_DANGER` 已方向化（C 方向取深前景） |
| 条漫/ScaleType 单选组 | 选中态 `ACCENT_SOFT` + `PRIMARY` 文字 + 勾选标记；未选 `SURFACE` | 复用现有单选语义，不新造控件样式 |

**深色 / AMOLED 对比度校验口径**
- 校验入口：`UiTokens.contrastOk(direction, fg, bg)`、`canPlaceSecondaryOn(direction, bg)`、`ThemePalette.ratio()`；B 方向 `ACCENT_SOFT` 上不得放 `SECONDARY`（`canPlaceSecondaryOn` 为 false），改 `PRIMARY` 字或 `SURFACE` 底。
- 门槛：正文 ≥4.5:1，关键图标与控件边界 ≥3:1；状态底 `STATUS_BG[WARN/DANGER]` 三方向已逐组验算（见 v4 架构 §3.2），调整色值必须重跑门禁。
- AMOLED（第 4 档）：正文纸色纯黑、UI chrome 仍走三方向令牌；**正文与 UI 令牌分离**，`ThemeResolver` 系统跟随不进 AMOLED。三方向截图之外须单独截 AMOLED 正文页，逐组验算正文前景/纯黑底对比度。
- 触控/无障碍：新增控件 ≥48×48dp， TalkBack desc 齐备，面板开合焦点回到打开按钮（0.64 焦点回退结论），窄屏换行不压缩命中区。

---

## 5. 可插拔占位设计（SlotCatalog / ContributionRegistry）

**原则：预留结构，不预留像素；slot ID 可先存在，组件不渲染。** 三构件均为纯 JVM、进 core 门禁：`SlotCatalog`（封闭枚举 + `maxItems` + `renderPolicy`）、`ContributionRegistry.contributionsFor(slotId, ContextFacts)`、`UiContribution`（record，只有键/文案/`precondition`，无 Runnable/View）。

| 槽位（v4 §9.1 七类） | 现在放什么 | 未来放什么 | 未具备能力时如何显示 |
|---|---|---|---|
| `EXTENSION_ENTRIES` | 发现真实边界 + 已安装真卡片（A） | 来源分区、AI 分区（D，三/四期） | 只读 `SectionSpec(emptyText, boundaryText)` 条件说明，无安装/启用按钮 |
| `IMPORT_SOURCE` | 内置"选择文件/扫描文件夹/扫描大文件"置顶（B 新增扫描项） | 已启用的书/漫画/音/视频来源 | `extensionBoundaryText()` 保留现有真实文案，不改成假市场；无注册者不 addView |
| `BOOK_MORE` | 现有单书详情动作 + 标签命名空间属性（B） | 单书 AI 入口（D） | 条件说明"需模型/密钥，未配置不可用" |
| `READER_MORE` | 内置区 + 统计导出（B）；本地提纲在目录面板 | AI 槽位、脚注卡片、词汇本（D/B 备选） | 扩展区无贡献时**不渲染分组**（沿用 `ReaderActivity:601-602` 已验证做法） |
| `TEXT_SELECTION` | 内置复制/标注，仅在真实选区出现 | 扩展选词动作 | 取消选区立即失效，不把整书交给选词工具 |
| `MEDIA_SOURCE` | 无注册者 → 不渲染 | 视频/音源来源面板（D） | 条件说明"来源未启用；本地内容照常用" |
| `SETTINGS` | 我的分组 + 存储上限（B） | 来源设置、日志分享（B 备选） | 不复制宿主同名全局设置，不显示假同步状态 |

**两条钉死规则**
1. 空 slot 在 View 树中不存在：`contributionsFor()` 返回空列表时 UI 不 `addView`；A11Y 门禁断言"无 Contribution 的 slot 无对应 View"与"任何预留卡片无 OnClickListener"（架构 §5.3）。
2. 能力门控先于入口渲染：任一上游能力未真实可运行（D/E 或未排期 B），UI 只显示真实边界文案，不显示灰色死入口、不弹强制安装引导（`SlotCatalogTest` 断言每个 slot 唯一稳定 ID）。

**条件说明文案示例（不可点、无成功态）**
- 来源：`"内容来源尚未启用。当前仅使用你本地导入的内容；启用由你决定，启用前不会联网。"`
- AI：`"当前使用本地提纲（离线）。未配置模型或密钥时不调用 AI，也不会上传你的正文。"`
- 下载管理：`"暂无下载任务。来源启用后，下载内容会进入现有书库/媒体库，不制造第二份条目。"`
- 漫画源：`"漫画源尚未启用；已下载章节照常规阅读。"`

---

## 6. 分期落地表（新定位一~五期）

> 级别列指依赖的功能点级别；A 级为"保稳/接线验证"，不重复开发。

| 期 | 版本 | UI 改动清单 | 依赖功能点级别 | 验收口径（可达性 / 对比度 / 无假 UI） |
|---|---|---|---|---|
| 一 | 0.67.0 | ① 书库：标签三域筛选 + 大文件扫描入口；② 阅读：本地提纲前置成组、页脚单指标、AMOLED 正文分离；③ 漫画：重复页提示；④ 音频：m3u 入口 + 缓存占用/清理；⑤ 扩展：来源/AI 分区只读占位；⑥ 全部新增控件走令牌 | B #1/#2/#3/#4/#5/#6/#7（导出后校验接线）；A 复用提纲/页脚/AMOLED/去重 | 四项 L1 复现真机证据（导出/扫描/m3u/缓存）；四导航恒 4；扩展来源/AI 分区**无可点功能入口**；三方向 + AMOLED 截图对比度逐组 ≥4.5:1/≥3:1 |
| 二 | 0.68.0 | ① 漫画阅读方式正交三维度：条漫、ScaleType 五档、页间距/页宽；② 音频队列排序模式；③ 视频同名字幕关联 + canPlay 前置提示；④ 我的：存储上限入口；⑤ 阅读更多：统计导出（若一期未完）；⑥ 扩展区空不渲染 | B #8/#9/#10/#11 + 队列重排/同名字幕/canPlay/日志（备选）；A 复用封面三态/双页/缩放/音轨字幕 | 一次点按进漫画"阅读方式"、音频"歌词/队列"、视频"音轨/字幕"；切模式保持真实页/位置；条漫跨章预取有界（±1）；触控 ≥48dp、焦点回退；无第五导航 |
| 三 | 0.69.0 | ① 扩展"来源"分区由占位说明升级为真实列表（安装/启用分离、默认禁用）；② 书库/媒体来源面板按需出现；③ 我的→下载管理槽位渲染真实任务 | D（L2 源，用户自选、不内置）→ UI 只在 `mayFetch` 为真时渲染 | 源默认关闭时零网络、占位说明准确；启用后真实下载 1 本/1 章/1 曲/1 段到现有库、身份唯一；断网/停用/令牌失效给真实原因，本地内容不受影响 |
| 四 | 0.70.0 | ① 阅读器更多→AI、单书详情→AI 入口点亮；② 扩展 AI 分区管理模型/密钥/能力；③ AI 面板不遮挡首屏；④ 失败回落本地提纲的说明 | D（L3 双轨，默认关、知情可控） | 无模型/无 key/无网 → 回落本地提纲且文案准确、阅读不中断；key 不进日志/备份；面板一次点按可达 |
| 五 | 0.71.0 | 不新增入口；按实测数据收敛重复档位（如 ONNX 与 llama.cpp 二选一默认档）；全量回归 | 前四期全部 A/B/D | 四导航恒定、CORE-00（零插件+零模型+飞行模式）通过；三方向 + AMOLED 截图与基线一致性；无假 UI 复活；门禁从 94 项扩展而非替换 |

---

## 7. 不做什么（明确不渲染的入口类型）

**来源 A：49 项目"不碰方向"与评估 E 级 47 点。** 以下一律不渲染可点入口、不做假状态：

| 不渲染类型 | 代表项目 / 级别 | 原因 |
|---|---|---|
| 在线书源/漫画源/音源/视频源的**内置榜单、推荐、热门、发现** | legado 内置源（E）、Kotatsu 关停（E）、PicaComic 归档（E）、Jasmine 禁商（E） | 版权/ToS 红线；只做"用户自选源→下载到本地"通道（D，三期） |
| 云同步 / P2P / WebDAV / 服务端 DB / 多用户 / 多端状态页 | Syncthing、rclone、Nextcloud、paperless-ngx、Kopia Server（E） | 破本地优先与零新依赖；状态页不等于同步能力 |
| 全格式/8K/HDR/内核集成、PiP、投屏、在线字幕、弹幕、3D Coverflow、封面取色、MilkDrop 预设生态 | VLC/mpv/iina/mytv/iptvnator/nplayer（E） | GPL/LGPL 内核 + 新依赖 + 炫技渲染层；Media3 单内核 + 降级文案（A）已是正解 |
| reflow k2pdfopt、Readium 换栈、任意脚本执行 | KOReader/Folio/legado 脚本（E/D） | 核心换栈重写；`ParagraphReflow` 是段落合并非版式重排（评估陷阱） |
| 假权限勾选、"沙箱已具备"、假安装成功、假市场、假同步图标 | 全部 E 级 | 宿主无法真实执行，B2 已判定永不进 APK（PROTO-BOUND） |
| 复制 GPL/AGPL/商业项目源码、字符串、图标、精确色值 | 全部 GPL/AGPL 项目 | 合规红线；只借交互形态 |
| 7z/RAR5 扩展 | OpenComic 格式极广（E） | `RarArchive.java:29-38` 已明确拒绝 RAR5，新定位不扩 |
| 常驻 WakeLock / 阻止系统休眠 | museeks Sleep blocker（E） | 与省电策略冲突；用已具备的睡眠定时停止（A）代替 |

**来源 B：E 级 47 点的 UI 呈现纪律**——这些能力在页面上**完全不出现按钮/卡片/开关**；若用户主动寻找，只允许一句"该能力依赖后续宿主执行机制；当前不可用"（只读说明）。E 级不是"灰色但可点"，是"不存在于 View 树"。

---

## 8. 验收清单（可观察判据，真机取证优先 MuMu `emulator-5554`）

| # | 判据 | 怎么观察 / 怎么测 |
|---|---|---|
| V1 | **≤2 次点按** | 从四导航出发，用 uiautomator 记录点击序列：书库→标签筛选、书库→大文件扫描、阅读→目录→本地提纲、阅读→更多→统计导出、漫画→阅读方式→条漫/ScaleType、音频→更多→m3u/缓存、视频→音轨字幕，均 ≤2 次；每次落点有真实内容或真实说明 |
| V2 | **uiautomator 可点击项核对** | `uiautomator dump` 导出各页 View 树：四导航恒 4 项；扩展来源/AI 分区、下载管理未就绪时**无 clickable 节点**；空 slot 无对应 View；预留卡片无 OnClickListener（对齐架构 §5.3） |
| V3 | **A/B 入口有真实功能** | B 新增入口逐项走通并落盘可核对：标签三域写入 DB、大文件扫描列出真实文件、统计导出生成 MD/CSV 文件、m3u 导出真实文件且导入走统一确认、缓存清理后占用下降、条漫模式真实连续流、ScaleType 改变渲染、重复页提示来自页级 hash；A 项回归不退化（本地提纲跳章、页脚时间、AMOLED 正文） |
| V4 | **D/E 不可点** | D 级（来源/AI/在线歌词/漫画源/视频源/下载槽位）只显示条件说明，点击无跳转或无可点节点；E 级在 View 树中不存在；断网/拔 key/停用插件三种场景下文案准确、本地内容照常用（CORE-00） |
| V5 | **三方向截图** | 同一任务在 A/B/C 三方向各截一组（书库/阅读/漫画/音频/视频/扩展/我的），对比层级与密度；切换方向保留阅读位置、搜索与选中项；B 方向 `ACCENT_SOFT` 上无 `SECONDARY` 文字（走 `canPlaceSecondaryOn` 分支） |
| V6 | **AMOLED 对比度** | 单独截 AMOLED 第 4 档正文页；用 `ThemePalette.ratio()`/`UiTokens.contrastOk()` 逐组验算正文前景/纯黑底 ≥4.5:1、控件边界 ≥3:1；确认正文纯黑而 UI chrome 未全局纯黑、系统跟随未进 AMOLED |
| V7 | **无障碍与焦点** | TalkBack 遍历新控件，desc 齐备、触控目标 ≥48dp；面板开合后焦点回到打开按钮；字号放大后入口仍可达；不靠色差表达选中 |
| V8 | **工程红线** | `NavRouter.destinations()` 恒 4（门禁断言）；`PluginBoundary.supported()` 恒 2、`ACCESS_SCOPE` 逐字不变；未改 `build.gradle`；core 门禁 94 项零回归、新增纯 JVM 类进 `$helpers` |

**取证纪律**：MuMu 模拟器 `emulator-5554` 优先；真机仅兜底并记录"为何模拟器不足"。设计值、静态检查、浏览器点击、APK 运行验收分别记录、不互相替代；未取证项标"待验证"，不写"已验证"。本文所有验收口径均为待执行规格。

---

## 附录 A：本方案新增入口与占位统计

- **A 级前置/复用项（不重做，12 项）**：本地提纲前置成组、页脚单指标、AMOLED 正文分离、封面三态 + 双页槽位、跨章 ±1 缓存、大图缩放、无下一章提示、音轨字幕集中入口、屏上控制层、队列/Play next/倍速/三态循环、5 段 EQ + 限幅 + 64 段频谱、能力降级文案、组合筛选 + 详情 `source_uri`、已安装插件边界卡。
- **B 级新增可点入口（13 个）**：① 标签命名空间筛选面板；② 大文件扫描入口；③ 阅读统计 MD/CSV 导出；④ 条漫独立 viewer 档；⑤ ScaleType 五档；⑥ 页间距档；⑦ 页宽档；⑧ m3u 导入导出；⑨ 缓存占用与清理；⑩ 队列重排；⑪ 同名字幕自动关联；⑫ 容量上限策略；⑬ 下载管理真实槽位（三期，随来源就绪）。
- **B 级新增提示（2 项）**：漫画重复页仅提示、视频 canPlay 前置提示。
- **D/E 占位条件说明（8 处）**：阅读更多→AI、扩展→来源分区、扩展→AI 分区、音频→在线歌词回退、视频→视频源统一门面、漫画→漫画源、我的→下载管理槽位（未就绪态）、书库/导入→来源面板真实边界（复用）。

## 附录 B：设计决策追溯示例（每条决策＝借鉴项目＋级别）

| 设计决策 | 借鉴项目（地址） | 级别 | 落地页 |
|---|---|---|---|
| 阅读方式按"方向 × 布局 × 显示适配"正交三维度 | `mihonapp/mihon`（github.com/mihonapp/mihon）、`xgi/houdoku`（github.com/xgi/houdoku） | B（新增档）/ A（原正交档复用） | 漫画 |
| 页脚只保留一个"本章剩余"指标 | `chmouel/liseur`（github.com/chmouel/liseur） | A（已具备，前置） | 阅读 |
| 来源/AI 用只读条件说明而非灰色卡 | `cookpete/react-player`（github.com/cookpete/react-player） | D（占位说明） | 扩展/阅读/视频 |
| m3u 走"列表文件 → 统一导入确认"闭环 | `martpie/museeks`（github.com/martpie/museeks） | B（新增入口） | 音频 |
| 标签三域只写本地 DB、不写回原书 | `oniony/TMSU`（github.com/oniony/TMSU） | B（新增入口）/ A（印证 `source_uri`） | 书库 |
| 缓存占用可见 + 清理候选 | `crmne/spotifast`（github.com/crmne/spotifast） | B（新增入口） | 音频 |
| 音轨字幕维持单一分组入口、不新增第二个 | `videolan/vlc-android`（github.com/videolan/vlc-android）、`mpv-player/mpv`（github.com/mpv-player/mpv） | A（复用不重做） | 视频 |
| 播控/标签按钮颜色单一真源 | `muxinc/media-chrome`（github.com/muxinc/media-chrome） | A（令牌集中） | 全局 |

---

> **交付纪律声明**：本文为设计交付，未改源码、未提交、未构建、未碰设备、未动工作树；不含任何"已验证/已通过"结论。所有借鉴只取交互形态与信息层级，零复制任何项目的源码、字符串、图标与配色数值。
