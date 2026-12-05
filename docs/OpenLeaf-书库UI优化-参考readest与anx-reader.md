# OpenLeaf 书库 UI 优化 · 参考 readest 与 anx-reader

> **文档性质**：纯 UI/交互设计交付。未改源码、未提交、未构建、未碰设备、未动工作树。所有验收口径均为**待执行规格**，不是已通过记录。
>
> **基线**：`OpenLeaf-UI优化方案-基于借鉴项目.md`（374 行）§2/§3.1 的书库结论；仓库 `openleaf-qa-c0b6e3`，`main@85023cc`（0.66.0/vc78）。四导航恒定、三方向令牌不变。
>
> **输入口径**：readest / anx-reader 的能力级别沿用已交付的 `GitHub-可学习借鉴项目清单.md` 与 `OpenLeaf-借鉴项目本地功能可复现程度评估.md`（及 `evidence-repro/小说类-本地可复现评估.md`），**不重新判定**。本轮 WebFetch 只用于补"书架页真实设计"的取证。

---

## 1. 取证结论（先取证，再动笔）

### 1.1 取证动作与真实 URL

| 项目 | 抓取的 URL | 抓取日期 | 结果 |
|---|---|---|---|
| readest | `https://github.com/readest/readest` | 2026-12-02 | 仓库首页只返回文件树与提交说明，**无 README 正文** |
| readest | `https://raw.githubusercontent.com/readest/readest/main/README.md` | 2026-12-02 | 取得 README 全文，特征表可读 |
| anx-reader | `https://github.com/Anxcye/anx-reader` | 2026-12-02 | 只返回标题与平台下载链接 |
| anx-reader | `https://raw.githubusercontent.com/Anxcye/anx-reader/main/README.md` | 2026-12-02 | 取得 README 全文，特征表与截图链接可读 |

### 1.2 readest 取证到的原文（书架相关）

README 原文可核对的三条：

> `Library Management` — "Organize, sort, and manage your entire ebook library."

> `Full-Text Search` — "Search inside a book or across the current library shelf to find relevant sections."

> `OPDS/Calibre Integration` — "Integrate OPDS/Calibre to access online libraries and catalogs."

另在 GitHub 首页**提交说明**（非 README）中出现两条书架线索：

> "fix(library): read file sizes and identifiers left to right in an RTL UI" — Book details 展示文件大小（如 `404.63 kB`）与标识符（`urn:uuid:61125464-194...`），标识符单元格 `dir=ltr` 右对齐。

> "With `<html dir=rtl>` the books grid fills right to left, so the first book sits on the right..." — 书籍网格随 RTL 镜像。

**取证深度不足处（必须如实标注）**：
- README **没有** book cards / covers / filtering / empty state 的界面描述——**无法据此确认其书卡形态、封面占位、空态文案**；
- README **没有** chapter streaming、structure anchors、byte-weighted progress 的原文；
- README **没有** cover/XML error fallback 的原文。清单把"封面/XML 容错回退"记为可深化方向，但该结论**来自本地既有对标报告，本轮公开 README 无法核对**。
- 因此：本方案的封面容错设计以 OpenLeaf 自身 `CoverInfer`/`CoverCache`（A 级源码锚点）为落地底座，借的是清单记载的"容错回退"**设计意图**，不声称复刻了 readest 的公开界面细节。

### 1.3 anx-reader 取证到的原文（书架/书库相关）

README 原文可核对的特征表条目：

> `AI Assistant` — "Organizes shelves by progress and tone / Generates mind maps for deeper understanding / On-demand AI dictionary and translation / Delivers perspective analysis and summaries."

> `Custom Reading Experience` — "Tune letter, line, paragraph, and margin spacing / Adjust font size, style, and weight / Customize themes, backgrounds, alignment, and styles."

> `Notes Workspace` — "Multiple color/style presets / Sort by time or chapter with color filters / Export to TXT/Markdown/CSV / Create shareable, well-designed cards."

> `Reading Insights` — "Track reading time / View daily/weekly/monthly/yearly stats / Visual heatmap reveals reading habits."

> `Advanced Extras` — "...One-tap simplified/traditional Chinese conversion / Store books in the cloud and download on demand..."

> License — "Starting from version 1.1.4... changed from MIT to GPLv3. After version 1.2.6... changed from GPL-3.0 License to the MIT License."（当前 MIT，与清单一致）

**取证深度不足处**：
- README 有截图链接（`docs/images/main.jpg`、`wide1–wide8.png`、`mobile1–mobile9.png`），但 WebFetch 为文本抓取，**无法读取图片内容**——不据此编造书卡布局、封面比例或筛选面板形态；
- README 的"Organizes shelves by progress and tone"是 **AI 能力**，属于需模型/云端的 D/E 方向，只作边界说明，不落地为可点入口；
- README 没有 book cards / covers / empty state 的文字描述。

### 1.4 取证总判断

**两个项目的强项都是阅读器能力，不是书库**。公开资料可核对的书库信息只有：readest 的排序/整理、全文搜索范围口径、RTL 下的书详情与书籍网格；anx-reader 的 AI 按进度/色调整理书架（不可抄）、阅读统计热力图、笔记按时间/章节排序与颜色筛选。其余具体界面细节（书卡、封面占位、空态）**公开文本未取证到，本方案一律以 OpenLeaf 已有信息与层级为准，不虚构**。

---

## 2. 三类映射表

> 级别按已交付评估：(a)/(b) 中绝大多数为 **A 已具备**，本方案只做"正确呈现 / 前置入口 / 接线验证"，**复用不重做**；真正新增的可点入口只有 B 级；D/E 只做条件说明。

### (a) 可直接落到书库页的借鉴点

| # | 借鉴点（项目 / URL / 原文依据） | 书库落地形态 | 级别 | 处置 |
|---|---|---|---|---|
| A1 | readest `封面/XML 容错回退` — 清单记载可深化（公开 README 未证实，见 §1.2） | 封面墙三态降级呈现：损坏封面 / 无封面 / 非标准编码 | **A**（底层 `CoverInfer`/`CoverCache` 已具备） | 复用底层，**新增的是呈现规则不是功能**；详见 §4 |
| A2 | readest `字节加权进度` — 清单记载（公开 README 未证实）；结构锚点 `EpubChapterIndexer` | 续读卡只显示可靠进度口径，不伪造 0% | **A**（`core/ProgressModel.java:21/32/46`） | 复用不重做，只统一书库口径 |
| A3 | readest `Library Management` — "Organize, sort, and manage your entire ebook library."（README 原文） | 书库排序入口显式化：最近打开 / 书名 / 导入时间 | **A**（`MainActivity:399,993-1014` opened_ 最近阅读、`BookDetailActivity:571-572,595`） | 复用不重做，只把已有排序从"隐式默认"提到可见控件 |
| A4 | readest `Full-Text Search` — "Search inside a book or across the current library shelf"（README 原文） | 搜索框范围明示"本地书库"，不联网 | **A**（`core/FuzzySearch.java:84/228/205`、`MainActivity:932-959`） | 复用不重做，只补范围口径文案 |
| A5 | anx-reader `Reading Insights` — "Visual heatmap reveals reading habits / daily/weekly/monthly/yearly stats"（README 原文） | 书库"阅读洞察"前置入口，点按进统计页热力图 | **A**（`StatsActivity.java:208/240`、`core/ReadingLedger.java:44/51`、`ReadingHabit.java:68/119/132`） | 复用不重做，书库只加一个真入口 |
| A6 | anx-reader `Notes Workspace` — "Sort by time or chapter with color filters / Export to TXT/Markdown/CSV"（README 原文） | 书库"笔记/标注"真入口（进已有 IdeasPane/NotePackage） | **A**（`AnnotationStore`、`NotePackage.java`、`IdeasBookPane.java`） | 复用不重做，书库侧不重建标注 UI |

### (b) 属于阅读器能力、书库侧只能做"入口衔接"的点

| # | 借鉴点（项目 / URL / 原文依据） | 书库侧允许做什么 | 级别 | 处置 |
|---|---|---|---|---|
| B1 | anx-reader `Custom Reading Experience` — "Tune letter, line, paragraph, and margin spacing..."（README 原文） | 作品详情提供"进入阅读器调整排版"次级入口，排版面板留在 `ReaderActivity` | **A**（`ReaderStyle.java`/`StyleDraft.java`/`core/ReaderPresets.java:32/43`） | 复用不重做；书库不复制排版档位 |
| B2 | anx-reader `Notes Workspace` — "Multiple color/style presets"（README 原文） | 书库只做入口衔接，不在书卡上放颜色筛选器 | **A**（`AnnotationStore.java:24/30/74`） | 复用不重做 |
| B3 | anx-reader "One-tap simplified/traditional Chinese conversion"（README 原文） | 书库不设独立开关；在作品详情注明"阅读时可用简繁转换" | **A**（`ChineseConverter.java:28`、`ChineseTable.java` 1275 字映射，已署名） | 复用不重做，唯一复用外部数据不重复引入 |
| B4 | readest `逐章流式读取 / 结构锚点`（清单记载，README 未证实） | 书库只呈现结果：续读位置、是否可读到章节锚点；不在书库重做逐章缓存 | **A**（`core/LazyChapterBook.java`、`core/ChapterCache.java:26/40`、`core/EpubChapterIndexer.java`） | 复用不重做 |
| B5 | anx-reader `AI Assistant` — "Organizes shelves by progress and tone"（README 原文） | 书库**不渲染**"AI 整理书架"按钮；只在扩展 AI 分区给条件说明 | **D**（需模型/云端，四期） | 条件说明，不渲染可点假入口 |

### (c) 它们有但我们不该抄的

| # | 项目 / 内容 | 级别 | 不抄的原因 |
|---|---|---|---|
| C1 | readest AGPL-3.0 源码、`Send-to-Readest` 云书库、`/send` 网页入库、OS 分享入库、`OPDS/Calibre` 在线目录（README 原文可核对） | **D/E** | AGPL 网络著佐权 + 云同步破本地优先与零新依赖；只保留"本地 SAF 导入"通道（现有 A） |
| C2 | anx-reader `Cross-Platform Sync via WebDAV`、`Store books in the cloud and download on demand`、AI mind map / dictionary / translation（README 原文可核对） | **D/E** | 云同步/模型/API 均破本地优先；OpenLeaf 对应能力是本地提纲（`ChapterOutline` A）与系统 TTS（A） |
| C3 | anx-reader 许可历史（MIT→GPLv3→MIT）、foliate（GPL）选区高亮灵感、截图资源 `main.jpg`/`wide*`/`mobile*` | **—** | 当前 MIT 但只借形态；GPL 来源与截图资源零接触；截图文本不可读，不据此仿制界面 |
| C4 | readest RTL 网格镜像、角落进度读数等 Web 端实现细节 | **E**（Web 栈不适用） | Android 原生 View 体系不引入 Web 栈；RTL 仅借"信息不因方向错乱"的口径（OpenLeaf 无 RTL 书库需求则保持现状） |

---

## 3. 书库页具体优化

> 信息层级基线沿用 v4 书库首屏 `搜索 → 单一续读 → 范围/筛选 → 书籍`，本轮只做前置与口径统一，**不重排四导航、不新增第五 tab**。
> 行号来源：下列锚点取自已交付评估文档记录的 HEAD 源码事实（实施前须在目标分支复核），本轮未重新打开源码、未改源码。

### 3.1 信息层级与筛选区

| 改动 | 借鉴来源（项目 + URL + 借的形态） | 级别 | 源码锚点 | 处置 |
|---|---|---|---|---|
| 搜索框加一行范围口径"仅搜索本地书库"，清除筛选不清空关键词 | readest `Full-Text Search`（README 原文 "across the current library shelf"） | A | `MainActivity:932-959`（`#tag`+关键词+FuzzySearch）、`core/FuzzySearch.java:84/228/205` | 复用不重做，只加文案与既有筛选的可见摘要 |
| 筛选区保留"全部／合集／珍藏"范围 + "漫画／听书／音频"内容筛选 + 格式筛选，三者分离；新增"标签"维度并按三域分组 | TMSU / TagSpaces（上一份方案 §3.1 已设计） | **B**（新增入口） | `MainActivity:932-959`；`LibraryDatabase.java:255-256`（`book_tags` 无 namespace） | **本次新增真入口**：标签命名空间筛选面板（唯一两处 B 之一） |
| 排序入口显式化：最近打开 / 书名 / 导入时间（只用已有可靠字段） | readest `Library Management` "Organize, sort"（README 原文） | A | `MainActivity:399,993-1014`、`BookDetailActivity:571-572,595` | 复用不重做；不引入 readest 的 AI 按色调排序（D） |
| 导入面板内置项"扫描大文件" | Simple File Manager / czkawka（上一份方案 §3.1 已设计） | **B**（新增入口） | `MainActivity:686`（扫描文件夹）、`core/DirectoryScanner.java:74-101`（已取 `COLUMN_SIZE`） | **本次新增真入口**：大文件扫描（唯一两处 B 之二） |
| 三态空态与详情标签回流 | v4 §6.1 已定稿 | A | `MainActivity` 空态分支、`BookDetailActivity:115-121` | 保持现状，不重复设计 |

### 3.2 卡片与封面墙

- 卡片形态沿用 v4 书库既有网格/列表（封面或同等列表行），**不照搬 readest/anx-reader 截图**（§1.3 无法读取图片，§2 C3 不抄资源）。
- 封面墙新增的是**降级呈现规则**（§4），不是新卡片样式；固定封面宽高比，降级时不产生布局跳动。
- 每卡保留"格式标识 + 真实页码/进度（可靠才有）"，不伪造百分比（A2 口径）。
- 卡片点按进作品详情，详情属性区展示 `source_uri`/大小/导入时间（A，`BookDetailActivity:115-121`），保持"原件零改动"说明。

### 3.3 续读卡

- 只突出**一个**最近项目（v4 §6.1 已定稿）；无可靠 `opened_` 记录时**省略整卡**，不放空白卡。
- 进度口径统一为字节加权进度（`core/ProgressModel.java:21/32/46`，A）：只在可可靠解析时显示百分比或"本章剩约 M 字 · 预计 K 分钟"（`core/ReadingPace.java:32`，A）；无数值不显示，**不伪造 0%**。
- 借鉴来源：readest 字节加权进度 / 结构锚点（清单记载，README 未证实）——借的是"进度有可靠口径"的意图，实现全部复用 OpenLeaf 已有 A 级能力。
- 点"继续阅读"进已支持格式的阅读器（格式分发 A：`MainActivity:1654-1656`、续读映射 `:1139-1143`），不新增阅读器实例。

### 3.4 空状态与排序

- 三态空态（真正空库 / 搜索无结果 / 筛选无结果）沿用 v4 §6.1 已定稿口径，**保持现状**。readest/anx-reader README 均无空态原文，无可借鉴细节，不硬凑。
- 排序维度只用已有字段（最近打开、书名、导入时间），默认最近打开（A）；不显示"按色调/AI 整理"等需模型的维度。

### 3.5 与阅读器 / 统计的入口衔接

| 衔接 | 借鉴来源 | 级别 | 锚点 | 处置 |
|---|---|---|---|---|
| 书库 → 阅读洞察（热力图、日/周/月/年统计） | anx-reader `Reading Insights`（README 原文） | A | `StatsActivity.java:208/240`、`core/ReadingLedger.java:44/51`、`ReadingHabit.java:68/119/132` | **A 级前置入口**：书库加一个真入口进已有统计页，不重建热力图 |
| 书库 → 笔记/标注 | anx-reader `Notes Workspace`（README 原文） | A | `AnnotationStore.java`、`NotePackage.java`、`IdeasBookPane.java` | **A 级前置入口**：只做跳转衔接 |
| 书库 → 排版 | anx-reader `Custom Reading Experience`（README 原文） | A | `ReaderActivity.openStyleSettings`、`core/ReaderPresets.java:32/43` | 详情→阅读器二级衔接，书库不复制档位 |
| 书库 → 简繁转换 | anx-reader "One-tap simplified/traditional"（README 原文） | A | `ChineseConverter.java:28`、`ChineseTable.java` | 详情注明"阅读时可用"，书库无开关 |
| 书库 → AI 整理书架 | anx-reader `AI Assistant` "Organizes shelves by progress and tone"（README 原文） | D | 扩展 AI 分区条件说明 | **不渲染可点入口**（见 §2 B5） |

---

## 4. 封面容错设计（清单唯一"可深化"点，重点）

**取证声明**：readest 公开 README **无** cover/XML fallback 原文（§1.2）。本节借的是清单记载的"容错回退"**设计意图**，落地完全基于 OpenLeaf 已有的 `core/CoverInfer.java:37,63,79` 与 `CoverCache.java:14-15,20-31`（A 级源码锚点），**不是对 readest 界面的复刻**。

### 4.1 降级链（复用 A 级底座，新增的是呈现顺序）

```
内嵌封面 → 文件名推断 → 首行标题推断 → 格式信息占位 → 纯色/纹理占位
  CoverInfer        :37 fromFileName   :63 fromFirstLine   无封面标识     SURFACE/SOFT
  （A）             :79 pdfInfoValue    （A）                （A 底座）      （令牌呈现）
```

- 任一级成功即停，**不继续消耗解码资源**；全部失败才落到纯色/纹理占位。
- 严禁出现系统"碎图"图标（broken-image），错误信息只在详情/调试说明里给真实原因，不在卡片上暴露技术异常。
- `CoverCache`（8 张 LRU，A）继续承担解码缓存，不新增缓存层。

### 4.2 三类样本的降级呈现

| 样本类型 | 触发条件 | 呈现形态 | 级别 | 锚点 |
|---|---|---|---|---|
| **损坏封面** | 内嵌图片数据存在但解码失败 / XML 中 cover 引用失效 | 不走碎图；按降级链取"文件名推断 → 首行标题"，仍失败则格式信息占位；卡片固定比例不变 | A（呈现层深化） | `core/CoverInfer.java:37/63`、`CoverCache.java:14-15,20-31` |
| **无封面** | EPUB 无 cover 元数据 / 无内嵌图片 | 用书名首字或首行标题生成文字占位（衬线字 + `SURFACE` 底 + `PRIMARY` 字），不使用外部占位图资源 | A（呈现层深化） | `core/CoverInfer.java:63 fromFirstLine()` |
| **非标准编码** | XML 声明编码与实际不符、文件名/元数据编码异常 | 先走 `CoverInfer` 的容忍读取；仍失败则显示格式标识（EPUB/PDF/TXT）而非乱码字符串；不写回原文件 | A（呈现层深化） | `core/CoverInfer.java:37/63/79`；"原件零改动"见 `BookDetailActivity:121` |

### 4.3 约束

- 不引入新图像库、不引入新占位图资源；占位完全由现有 Role + 文字生成。
- 降级呈现与"文件级去重"（A，`BookStore.java:589/778/868/911/940-951`）无关，不因封面失败影响去重或入库。
- 封面失败不阻断打开阅读：书卡可点、详情可达、阅读器照常打开（CORE-00）。

---

## 5. UI 令牌与无障碍

- 沿用 v4 **三方向令牌 12 角色**（A 安静书房 / B 效率工具 / C 内容画廊），新增控件一律通过 `Ui.color(direction, Role)` / `UiTokens` / `ThemePalette` 取色，**禁止硬编码 ARGB**。
- 映射：
  - 封面降级占位：底 `SURFACE` 或 `SOFT`，文字 `PRIMARY`，格式标识 `SECONDARY`（B 方向 `ACCENT_SOFT` 上不得放 `SECONDARY`，走 `canPlaceSecondaryOn` 分支）；
  - 书库范围口径 / 排序摘要：`SECONDARY` 辅助文字 + `DIVIDER` 分隔；
  - 标签三域徽标（B 新增）：底 `ACCENT_SOFT`、字 `PRIMARY`，选中另有勾选/边界，不靠色差；
  - 统计/笔记前置入口按钮：`Ui.primary` 语义（`ACCENT` + `ON_ACCENT`），每工具状态至多一个强调操作。
- 无障碍：新增控件触控目标 ≥48×48dp；TalkBack desc 齐备；徽标有文字标签；焦点回退到打开按钮（0.64 结论）；字号放大后入口仍可达。
- 对比度口径：普通文字 ≥4.5:1，关键图标与控件边界 ≥3:1；用 `UiTokens.contrastOk(direction, fg, bg)` / `ThemePalette.ratio()` 逐组验算，三方向各验一遍，AMOLED 第 4 档正文页单独验算（正文纯黑，UI chrome 仍走令牌，不全局纯黑）。

---

## 6. 验收清单（可观察判据，真机取证优先 MuMu `emulator-5554`）

| # | 判据 | 怎么观察 / 怎么测 |
|---|---|---|
| V1 | **可达性 ≤2 次点按** | 从四导航出发用 uiautomator 记录：书库→搜索范围、书库→排序入口、书库→标签筛选(B)、书库→大文件扫描(B)、书库→阅读洞察、书库→笔记，均 ≤2 次；每次落点有真实内容或真实说明 |
| V2 | **四导航恒 4** | `NavRouter.destinations()` 恒 4 项；本方案未在书库新增一级 tab；书库→统计/笔记/排版均为二级衔接，返回先关面板再回原列表 |
| V3 | **A/B 入口有真实功能** | A 级前置入口逐项验证：排序按已有字段真实改变顺序、统计页热力图真实显示、笔记跳转可达、续读卡进度来自 `ProgressModel`/`ReadingPace` 且无数值时不显示；B 级两入口落盘可核对：标签三域写入 DB、大文件扫描列出真实文件 |
| V4 | **D/E 不可点** | 书库不出现"AI 整理书架"按钮；扩展 AI/来源分区只显示条件说明；uiautomator dump 中无对应 clickable 节点；断网/无模型场景下书库照常用（CORE-00） |
| V5 | **封面容错三类样本真机呈现** | 构造损坏封面 / 无封面 / 非标准编码三类样本各若干，MuMu 取证：三态均按 §4.2 降级链呈现；无碎图、无乱码、无布局跳动；卡片可点、详情可达、阅读器照常打开；封面失败不影响去重与入库 |
| V6 | **令牌与对比度** | 三方向各截书库页一组 + AMOLED 正文页一组；逐组验算文字 ≥4.5:1、边界 ≥3:1；B 方向 `ACCENT_SOFT` 上无 `SECONDARY` 文字；新增控件 ≥48dp、TalkBack desc 齐备 |
| V7 | **不重复造轮子** | 书库页未新增阅读器能力面板（排版/标注/简繁转换均在阅读器内）；未复制 readest/anx-reader 源码、字符串、图标、截图资源；未改 `build.gradle`；core 门禁零回归 |

**取证纪律**：MuMu 模拟器 `emulator-5554` 优先，真机仅兜底并记录原因。设计值、静态检查、WebFetch 文本、APK 运行验收分别记录，不互相替代；未取证项标"待验证"，不写"已验证"。

---

## 附录：交付统计

- **新增 B 级入口数**：**2** — 标签命名空间筛选面板、大文件扫描入口（沿用上一份方案，本深化未新增第三类可复现入口，不硬凑）。
- **A 级复用数**：**17** — 容错搜索、组合筛选、最近阅读排序、详情 `source_uri`/大小/导入时间、文件级 SHA-256 去重、字节加权进度、页脚剩余时间、封面容错推断、封面 LRU 缓存、统计热力图、阅读目标/streak、5 色 3 样式标注、笔记/想法面板、排版五档、简繁转换、逐章缓存/结构锚点、本地提纲（均"复用不重做"或"前置入口/呈现层深化"）。
- **D 级条件说明**：1（AI 整理书架）；**C 不抄**：4 类（AGPL/云同步、WebDAV/云存储/AI、许可历史与截图资源、Web 栈细节）。
- **取证深度结论**：readest 与 anx-reader 的公开 README 均以阅读器能力为主，**书架页 UI 细节取证不足**；可核对的书库线索仅 6 条（readest 3 条 README + 2 条提交说明，anx-reader 1 条 AI 整理书架原文），封面容错无公开原文。本方案据此只做"有原文依据的形态借鉴 + OpenLeaf 自有 A 级底座落地"，不虚构界面细节。

> **交付纪律声明**：本文为设计交付，未改源码、未提交、未构建、未碰设备、未动工作树；不含任何"已验证/已通过"结论。所有借鉴零复制源码、字符串、图标、配色数值；截图资源零接触。
