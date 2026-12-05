# OpenLeaf 新定位技术架构演进方案

> 文档性质：**纯设计文档**（只读核对 + 设计输出）。未改源码、未提交、未构建、未碰设备、未动工作树。
>
> 编制：newpos-arch（架构师）。基线：`main@85023cc`，`versionName 0.66.0 / versionCode 78`；工作树有并发 WIP，**全程未触碰**。
>
> 与产品侧分工：本文只回答「怎么做 / 技术选型 / 边界 / 迁移」，不定义「做什么 / 什么顺序 / 怎么验收」——后三者由产品经理的产出负责。本文的「迁移路径」仅指技术分支与回退域，不是功能排期。
>
> 输入纪律：用户新要求把「零新依赖 / 单栈原生 Java」改为「**按需引入技术栈，先功能后精简**」；但这**不等于推翻既有契约**。全文所有「已核实」均为本次只读源码核对的事实；所有「建议 / 待执行」均为设计值，**不是已通过记录**。借鉴项目只取架构思想，零复制源码。

---

## 0. 一句话地基：分层演进，而不是推翻旧契约

**B1/B2 的封闭白名单不是被新要求作废，而是被降格为「L0 本地受控能力层」继续存在；源插件（L2）与 AI（L3）是架在它之上的独立契约层，各自有独立的清单解析入口、存储域、执行边界和网络开关，只**复用** `PluginBoundary.FailureKind` 的 8 类作为统一失败词汇，不新增第 9 类、不修改 `PluginBoundary.ACCESS_SCOPE`、不扩大 `PluginBoundary.supported()` 的 2 项白名单。**

这条结论决定整份文档的形状，理由有三：

1. **已验收资产必须保住**：`run-coretests.ps1` 的 94 项纯 JVM 门禁、`PluginBoundary.java` 的 8 类真值表、`PluginScreen` 文案单真源、B2 真机取证结论，全部建立在「清单是数据、函数纯 JVM、无网络、无文件系统」之上。把它们改掉等于让既有测试与验收失效。
2. **新要求需要的网络/模型/脚本表达力，L0 本来就不承诺**：B1 §4.6 明列「不承诺网络请求、不承诺脚本/正则/命令、不承诺市场」。这些是**L0 的边界声明**，不是整个应用的边界声明。在同一应用里新增 L2/L3 并明确标注其边界，不构成对 L0 契约的背离。
3. **用户改的是约束优先级，不是事实**：「不必严控体积，满足功能前提下才精简」改变的是采纳门槛（先功能后精简），不改变 L0 已证的工程事实。体积/依赖的「够了」必须量化（§7.1），不能靠感觉。

**新旧约束对照**：

| 维度 | 旧约束（B1/B2 已定稿） | 新要求 | 本文处理 |
|---|---|---|---|
| 依赖 | 零新依赖 | 可引入其他技术栈 | 分阶段按需采纳（§2），L0 仍零新依赖 |
| 网络 | 禁止 | 源下载 + API | 仅 L2/L3 可联网，且默认关闭、显式启用 |
| 清单表达力 | 数据、无正则/脚本 | 源规则需规则表达力 | L2 用独立 `SourceManifest`（可含规则），**不进** `PluginManifest.parse()` |
| 失败分类 | 8 类封闭 | 新增联网/推理失败 | 8 类复用为词汇表，细节进 `message`/`phase`，无第 9 类 |
| 体积 | 严控 | 先功能后精简 | 每 PR 记录资源增量，按预算判定「够了」（§7.1） |

---

## 1. 架构分层总图

### 1.1 Mermaid 分层图

```mermaid
graph TB
    subgraph UI["UI 层 · Ui.* 代码构造 · 四导航固定不增第五项"]
        U1["MainActivity.navigation()/show()<br/>NavRouter 四目的地"]
        U2["ExtensionScreen + PluginScreen<br/>发现 / 已安装 / AI 入口"]
        U3["ReaderActivity.openMoreMenu()<br/>固定主栏 + 更多扩展区"]
        U4["PickerImport 来源面板"]
        U5["SlotCatalog + ContributionRegistry<br/>可插拔卡片位 / 二级分区 / 动态入口"]
    end

    subgraph L3["L3 AI 双轨 · 新增 · 默认离线"]
        A1["AiService 统一门面<br/>translate / summarize / outline"]
        A2["AiRouter<br/>RULE → LOCAL → CLOUD 选择"]
        A3["本地轨 ModelRegistry<br/>DownloadUseCase + AssetDownloader"]
        A4["本地推理引擎<br/>规则式 / ONNX / llama.cpp"]
        A5["云端轨 AiClient<br/>HTTPS + 自带 key + 脱敏"]
        A6["离线保底 ChapterOutline<br/>+ MindMapLayout + MindMapStore"]
    end

    subgraph L2["L2 源插件层 · 新增 · 默认关闭"]
        S1["SourceManifest 独立解析<br/>书 / 漫画 / 音 / 视频 统一外壳"]
        S2["SourceRegistry + SourceBoundary<br/>启用门 / 单真源文案"]
        S3["SourceFetcher 执行器<br/>HTTPS + 断点续传 + SHA-256"]
        S4["落盘目录 downloads / models<br/>jobs 检查点 + source_assets 清单"]
    end

    subgraph L1["L1 本地功能复现 · 现有 · 核心保底"]
        F1["BookParser / TextChapterIndexer<br/>LibraryDatabase / book_references"]
        F2["Media3 ExoPlayer / ComicFlow<br/>Annotations / ChapterOutline"]
        F3["LibraryBackup + manifest<br/>SAF 单文档导入"]
    end

    subgraph L0["L0 本地受控底座 · 已定稿 · 不改"]
        B1["PluginManifest schema 1/2<br/>封闭白名单 txt-report / paragraph-inspect"]
        B2["PluginBoundary 纯 JVM<br/>FailureKind 8 类 / 单真源文案"]
        B3["PluginTextReport / ParagraphInspection<br/>纯函数 / 有界 / 合作取消"]
        B4["run-coretests.ps1 94 项纯 JVM 门禁"]
    end

    U1 --> U5
    U2 --> U5
    U3 --> U5
    U4 --> U5
    U5 --> L3
    U5 --> L2
    U5 --> L1
    U5 --> L0
    A1 --> A2
    A2 --> A6
    A2 --> A3
    A3 --> A4
    A2 --> A5
    A6 --> F2
    A3 --> S3
    S1 --> S2
    S2 --> S3
    S3 --> S4
    S4 --> F1
    A1 -.复用 8 类词汇.-> B2
    S2 -.复用 8 类词汇.-> B2
    L2 -.隔离：独立清单/SP/表.-> L0
    L3 -.隔离：独立门面/SP.-> L0
    L1 --> L0
```

### 1.2 各层边界表

| 层 | 职责 | 网络 | 可用依赖 | 线程/进程 | 门禁归属 |
|---|---|---|---|---|---|
| **L0 本地受控底座** | 数据清单选择宿主纯 JVM 函数；8 类失败；文案单真源 | **禁止** | 仅 `java.*` | 单 worker，同进程 | `run-coretests.ps1` 全量（94 项） |
| **L1 本地功能复现** | 导入/解析/阅读/媒体/标注/提纲/备份；核心保底 | 禁止（现有） | 现有 jsoup / Media3 / junrar / libmobi `.so` | Activity + Media3 会话 | 现有 core 测试 + 真机 |
| **L2 源插件** | 书/漫画/音/视频来源声明、启用、抓取、下载、校验、落盘 | **允许但默认关** | 现有 `HttpURLConnection` + `DownloadUseCase`；新增仅按需 | 专用 IO 线程池（不占 UI） | 新纯 JVM 契约测试 + 真机 |
| **L3 AI 双轨** | 本地模型 / 云 API / 规则式提纲，统一门面 | 本地轨禁止；云轨允许但默认关 | 规则式零依赖；ONNX / llama.cpp 按阶段 opt-in | 推理线程单独；网络异步 | 新纯 JVM 契约测试 + 真机 |
| **UI 层** | 四导航固定；可插拔卡片位/二级分区/动态入口 | 无 | `Ui.*` + `UiTokens` 令牌；不引 XML/Compose | UI 线程 | A11Y / 门禁矩阵 |

**依赖方向铁律**（后续实现不得违反）：

1. **L0 不依赖任何上层**，不 import Android、不开网络、不碰文件/DB/SP。`PluginBoundary.supported()` 永远只有 2 项。
2. L2/L3 **只复用 L0 的失败枚举作为词汇**，不复用 `PluginManifest.parse()`、不进 `PluginStore`、不改 `ACCESS_SCOPE`。
3. UI 只呈现各层**已真实实现**的能力；`ContributionRegistry` 没有注册的 slot 不渲染任何可点控件（§5.3）。
4. L1 核心保底不依赖 L2/L3：无源、无模型、无 key、无网时，导入/阅读/播放/提纲/备份全部可用（对应既有 `CORE-00`）。

---

## 2. 技术栈引入决策矩阵

### 2.1 先厘清现状：已有依赖不是「零」

只读核对 `app/build.gradle:3-11` 与 `sourceSets` 后的事实：现仓库**已含** `jsoup-1.24.1.jar`、Media3 1.11.1（exoplayer/ui/session）、`junrar:7.5.3`，以及通过 `jniLibs` 打包的预编译 `libopenleafmobi.so`（NDK 27 pinned）。因此「零新依赖」在历史上已是「零**新增**依赖」而非零依赖。新要求把它改为「按需新增」，工程上要守的是：**每新增一项都要写明解决什么问题、体积代价、许可、以及进了哪个门禁域**，而不是无限制堆栈。

### 2.2 候选矩阵

| 候选 | 解决什么问题 | 引入代价 | 体积影响 | 与 core 门禁冲突 | 替代方案 | 阶段建议 |
|---|---|---|---|---|---|---|
| **保持原生 Java + `Ui.*` 构造** | 现有全部 UI 与 core | 零 | 零 | 无；门禁已适配 | — | **全程保持**（UI 不换栈） |
| **Kotlin** | 协程/空安全可简化 L2/L3 异步 | Gradle 插件 + stdlib；与现有 Java 混编 | +stdlib 约数 MB（需实测） | core 门禁用 `javac --release 17` 编译纯 JVM 类；Kotlin 文件**不能**进 `$helpers`，但可只放 Android 层 | Java + `ExecutorService` + `CancellationSignal`（现有 `PluginActivity` 已证） | **不采纳**（收益不抵双栈成本） |
| **Compose** | 声明式 UI、动态列表 | 大改 `Ui.*` 全部手工 View；与令牌工厂体系重写 | 显著（compiler + runtime + material3） | 不进 core 门禁，但会分裂 UI 真源（令牌/文案/A11Y 两套） | `Ui.sectionTitle/groupCard/groupRow` + `SlotCatalog`（§5） | **不采纳**（现有 UI 架构刚完成 v4 迁移） |
| **Rust 通过 JNI** | 高性能解析/推理/安全边界 | NDK 构建链 + `.so` 多 ABI + JNI 胶水 | 每 ABI 数 MB～数十 MB | 纯 JVM 门禁无法编译 `.so` 逻辑；只能测 Java 侧契约 | 已有 `libopenleafmobi.so` 先例，仅在**强收益**时复用该模式 | **阶段 3 条件采纳**：仅 `llama.cpp` 推理内核 opt-in |
| **Python 模型推理** | 训练/脚本灵活 | Android 上无原生运行时；需打包解释器或只在 PC 侧预处理 | 极大 | 完全无法进 core 门禁；离线包体失控 | 模型离线转 ONNX/GGUF，PC 侧完成 | **不采纳进 APK**；仅作构建期工具 |
| **ONNX Runtime Android** | 本地翻译/摘要（小型 seq2seq、embedding） | 1 个 AAR + native `.so`，Java API 稳定 | 运行库约十几 MB + 模型几十～几百 MB（**必须实测**） | 原生逻辑仍留 core 纯 JVM；推理封装在 Android 层，core 只测契约/输入裁剪/结果清洗 | 阶段 1 用规则式提纲先满足离线 | **阶段 2 采纳（opt-in 下载）**：`translate`/`summarize` 首选 |
| **llama.cpp 类（GGUF 量化）** | 通用摘要/思维导图生成 | JNI + NDK + 模型体积大 + 内存峰值高 | 运行库 + 模型可达数百 MB | 同 Rust JNI；core 只测门面契约 | ONNX 小模型优先 | **阶段 3 条件采纳**：用户显式下载且设备通过内存探测才启用 |
| **JS 引擎（QuickJS / Rhino）** | 源规则脚本化、跨端复用 legado 规则 | 沙箱/超时/内存边界全部要自建；与 B1「不引脚本运行时」正面冲突 | 中～大 | 脚本逻辑不可进 core 门禁；且 B2 真值表 §5.3 的「可强制句柄/无旁路」难以证明 | **声明式规则 + 白名单执行器**（L2 用 JSON 声明 + 宿主固定执行器） | **不采纳**（用声明式规则替代脚本） |
| **WorkManager** | 后台下载/断点续传/约束（充电/WiFi） | androidx.work 依赖；后台执行语义与本地优先边界需重新说明 | 小～中 | 不进 core 门禁；但引入后要重写 `jobs` 检查点语义 | 现有 `JobRetryRunner` + `SqliteJobRepository` + `AssetDownloader` 已证 | **阶段 4 条件采纳**：仅在需要真后台续传时；当前复用现有 jobs |

### 2.3 分阶段采纳路线（不是一刀切全引或全拒）

| 阶段 | 采纳 | 明确拒绝 | 判定原则 |
|---|---|---|---|
| **阶段 0（地基）** | 原生 Java、`Ui.*`、现有 core 门禁、现有依赖原样 | 一切新栈 | 不改已验收资产 |
| **阶段 1（离线保底）** | 纯 JVM 规则式：`ChapterOutline`/`MindMapLayout`/`AiAssist` 统一为 `AiService` | 模型、API、新依赖 | 先让「无模型无 API 也能用」成立 |
| **阶段 2（能力先行 ①）** | ONNX Runtime（可选下载）、`HttpURLConnection` 云 API 统一门面 | Kotlin/Compose/JS 引擎 | 只引「直接解决翻译/总结」的栈，且可整体回退 |
| **阶段 3（能力先行 ②）** | 条件采纳 JNI/llama.cpp 与 WorkManager | Python 进 APK | 只在阶段 2 能力验收通过且资源预算允许时 |
| **阶段 4（精简回收）** | 按 §7.1 实测数据裁撤低收益依赖/模型档位 | — | 「够了」由量化判据决定，不由口味决定 |

> **诚实提示**：上表所有体积数字均为「需实测」的方向性估计，本文**不编造具体 MB 数**。任何 PR 引入依赖时必须附 `apk/aab` 前后大小、dex/native `.so` 清单、冷启动与内存峰值采样，作为是否「够了」的证据。

---

## 3. L2 源插件体系

### 3.1 统一抽象 vs 分开：结论与理由

**结论：统一外壳（统一安装/启用/下载/校验/落盘/失败分类）+ 分类型能力子契约（书源/漫画源/音源/视频源各自的抓取与解析接口）。不做四份完全独立的插件体系。**

理由：

1. **生命周期完全同构**：四类源都要「声明 → 默认禁用 → 用户显式启用 → 可选联网下载 → 校验 → 落盘 → 停用/移除」。拆四套会复制四份状态机、四份配额、四份失败映射，直接制造 B2 最忌讳的「真源漂移」。
2. **信任与隐私语义同构**：四类的版权/ToS 风险、key 处理、默认关闭策略一致，适合一个 `SourceBoundary` 单真源。
3. **差异只在「怎么取内容、怎么解析」**：书源取章节文本，漫画源取图片页，音/视频源取媒体流与元数据。差异收敛到 4 个窄接口即可，不需要分裂外壳。
4. **复用现有资产**：仓库已有 `SourceStore`/`LegadoClient.Source`/`SourceRuleVersion`（书源）与 `OnlineBookStore`（`source_id`+`remote_key`+`rule_version`），它们就是「统一外壳 + 类型子契约」的现成雏形，L2 是**泛化**而不是另起炉灶。

### 3.2 源声明数据结构与 `PluginManifest` 的隔离策略

**统一外壳（建议 `SourceManifest`，schema 1，独立文件、独立解析器）：**

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `schema` | int | 必须 `1` | 与 `PluginManifest` 的 schema **无版本号关联** |
| `id` | string | 2–4 段小写点分，≤80；`openleaf.*` 保留 | 稳定标识，用于启用态与落盘目录 |
| `name` / `description` | string | 1–48 / 1–180 码点，纯文本 | 详情呈现 |
| `kind` | enum | `BOOK` / `COMIC` / `AUDIO` / `VIDEO` | 决定使用哪份子契约 |
| `publisher` / `license` / `tosNote` | string | 纯文本、有界；**不允许 URL 字段执行** | 可信度与版权声明，仅呈现 |
| `endpoints` | object | 1–8 个 HTTPS 域名字面量（`CatalogClient.checkedUrl` 校验） | 可联网的目标域，UI 明示 |
| `rules` | object | 结构由 `kind` 决定，见下表；**仅 L2 可含规则/正则** | 宿主固定执行器解释，不执行任意代码 |
| `caps` | string[] | 枚举子集：`SEARCH`/`DETAIL`/`CHAPTERS`/`DOWNLOAD`/`METADATA` | 决定贡献到哪个 slot（§5） |
| `trust` | enum | `BUILTIN_REVIEWED` / `USER_IMPORTED_UNVERIFIED` | 默认 `USER_IMPORTED_UNVERIFIED` |

**分类型子契约（`rules` 内）**：

| kind | 必需字段（纯数据） | 复用现有落点 |
|---|---|---|
| `BOOK` | `searchUrl`、`search`、`info`、`toc`、`content` | `LegadoClient.Source` 的 5 字段白名单 + `SourceStore.ruleVersion()` |
| `COMIC` | `searchUrl`、`info`、`chapters`、`pages`、`pageHeaders` | `ComicChapters` / `ComicFlow` 的分章与页序口径 |
| `AUDIO` | `searchUrl`、`info`、`tracks`、`lyrics`（可选） | `MediaLibraryScan` / `Lyrics` 的匹配回退 |
| `VIDEO` | `searchUrl`、`info`、`playUrl`、`subtitles`（可选） | `CatalogClient.checkedUrl` + 现有视频落盘栈 |

**隔离策略（关键，防止破坏 B1/B2）**：

| 维度 | L0 `PluginManifest` | L2 `SourceManifest` | 隔离保证 |
|---|---|---|---|
| 解析器 | `PluginManifest.parse()`（`android.util.JsonReader`） | 新增 `SourceManifest.parse()`（**独立类**） | `PluginManifest.parse()` 一字不改；L2 清单永远不会传给 L0 解析器 |
| 存储 | `PluginStore` SP `openleaf_plugins` / `installed_v1|v2` | `SourceRegistry`（新 SP `openleaf_sources_v2`）+ `source_assets` 表 | 互不读写；`LibraryBackup` 白名单不纳入 L2 凭据 |
| 白名单 | `PluginBoundary.supported()` 恰好 2 项 | `SourceRegistry.supportedKind()` 恰好 4 项 | 两个枚举互不引用，`supported()` 返回值永不变 |
| 正则/脚本 | **禁止**（`PluginManifest.java:18,75`） | 规则字段允许，但只由宿主固定执行器解释 | B1 §4.6 的「不承诺」只约束 L0；L2 文档明示不同边界 |
| 失败枚举 | `FailureKind` 8 类（定义处） | **复用同一枚举**，不新增第 9 类 | 见 §3.4 |
| 单真源文案 | `ACCESS_SCOPE` 等（不可改） | `SourceBoundary.ACCESS_SCOPE`（独立常量） | 两个常量各自单真源，UI 分卡呈现，不混用 |

> **派工红线**：工程师不得把 `SourceManifest` 的字段塞进 `PluginManifest` schema 2；不得让 `PluginStore.list()` 返回源条目；不得在任何 L0 纯 JVM 函数里 import L2 类。

### 3.3 下载到本地的落盘模型

**不新建「下载内容主表」，分层复用现有表；只新增一张最小清单表。**

| 数据 | 落点（已核实） | 用法 |
|---|---|---|
| 原件身份 | `book_references(book_id, source_uri)`（`LibraryDatabase.java:239`） | 已导入内容继续指向原文件/原始 Uri，**不改语义**（TMSU「原件零改动」印证） |
| 来源归属 | `book_sources(book_id, source_key, source_uri, name)`（`:261`） | 记录「这本书来自哪个源」，一个 book 可多来源引用 |
| 远端绑定 | `online_books(book_id, source_id, remote_key, rule_version, remote_meta, updated_at)`（`OnlineBookStore`） | 规则版本失配时提示重新解析，沿用现有机制 |
| 内容版本与校验 | `asset_revisions(id, book_id, asset_key, sha256, size, source_uri, reason, created_at)`（`:207-211`） | 下载产物校验后登记 SHA-256；同一资产多版本 |
| 下载检查点 | `jobs` / `job_items`（`SqliteJobRepository`） | staging、断点、失败重试由现有 `DownloadUseCase`/`AssetDownloader` 承担 |
| **新增（最小）** | `source_assets(asset_key, source_id, remote_key, kind, local_path, sha256, size, trust, downloaded_at)` | 仅登记「已落盘且校验通过」的产物；入库前的产品没有 `book_id`，故不能塞进 `asset_revisions` |

**目录与校验**：

- 复用 `AssetDownloader`：落 `filesDir/downloads/`（现有）、`filesDir/models/`（L3 用），临时 `.part` + `.part.meta`，`CatalogClient.checkedUrl` 强制 HTTPS、重定向上限 5、`DownloadPolicy.safeFileName` + `quotaAllows`、`SHA-256` 校验后原子提交（均为现有实现）。
- `source_assets.local_path` 只存应用私有目录相对路径；不存可持久授权Uri。
- **备份边界**：`source_assets` 清单可作为「扩展配置」用户可选导出；下载的媒体文件与模型默认**不进** zip（体积），凭据（key/token）默认排除，恢复时按用户确认重新下载。与 v4 §6.5 表格一致。

### 3.4 授权与隐私边界：沿用单真源，新增「源」文案不破坏

**核心做法：新增 `SourceBoundary` 作为 L2 的文案与开关单一真源，`PluginBoundary` 一个字都不改。**

```java
// app/src/main/java/org/openleaf/reader/SourceBoundary.java（建议，Android 边界薄类）
final class SourceBoundary {
    // L2 固定边界文案（独立常量，不复用/不修改 PluginBoundary.ACCESS_SCOPE）
    static final String ACCESS_SCOPE =
        "内容来源在你显式启用前不会联网；启用后只访问该来源声明的 HTTPS 域名，"
        + "下载内容存到应用私有目录，不读取你的本地书籍，不上传你的本地文件。";
    static final String TRUST_NOTICE =
        "本地导入的来源未经核验。请自行确认版权与服务条款；应用不代为判断。";
    // 开关：enabled=false ⇒ SourceFetcher 入口直接拒绝，零网络调用
    static boolean mayFetch(SourceRegistry.Source s) { return s.enabled && s.networkEnabled; }
}
```

**为什么这不是「假控制」（对齐 B2 §5.3 五条判定准则）**：

| 准则 | L2 的满足方式 |
|---|---|
| 1 可命名的数据域 | 域名白名单 `endpoints`（字面 HTTPS 域名，`checkedUrl` 校验） |
| 2 可强制的句柄 | `SourceFetcher.fetch()` 入口第一句 `if (!SourceBoundary.mayFetch(s)) return failure(CAPABILITY_UNSUPPORTED, ...)`；无旁路 |
| 3 可证伪的拒绝 | `enabled/networkEnabled` 任一为 false 时 **零网络调用**，可用抓包/日志钩子观察（真机/模拟器可验） |
| 4 无旁路 | 全仓唯一网络出口经 `SourceFetcher`；L0 无网络 API；云 API 走独立 `AiClient` 且需独立开关 |
| 5 文案与实现同源 | `SourceScreen` 引用 `SourceBoundary.*`；Activity 不复制任何边界文案 |

**UI 呈现**：`ExtensionScreen` 分两张明确卡——「本地文本插件（只读本地文件）」引用 `PluginBoundary.ACCESS_SCOPE`，「内容来源（联网下载，默认关闭）」引用 `SourceBoundary.ACCESS_SCOPE`。二者各自单真源，**不得合并成一句泛化文案**（那会破坏 B2 逐字断言）。

### 3.5 失败分类：复用 8 类，不新增第 9 类

**约束**：`PluginBoundary.FailureKind` 8 类原样保留；L2 新增 `SourceFailure(FailureKind kind, String message, Phase phase, String sourceId)` 作为**值对象**，`phase` 是元数据（DISCOVER/FETCH/PARSE/DOWNLOAD/VERIFY），**不是新分类**。网络专属细节写进真实 `message`，不靠 message 反推 kind（B2 §3.3 纪律）。

| FailureKind | L2 真实触发点 | 产出方式（显式，不反推） |
|---|---|---|
| `CANCELLED` | 用户取消下载 / 停用源 / 退出页面 | `SourceFetcher` 检查 `CancellationSignal`，显式 `cancelled()` |
| `INPUT_TOO_LARGE` | 单页/单章/清单超 cap；`DownloadPolicy.quotaAllows` 拒绝 | 流式计数 + 配额检查处显式 `inputTooLarge(limit)` |
| `DECODE_ERROR` | 响应 UTF-8 解码失败 / JSON 规则解析失败 | `CodingErrorAction.REPORT` 与解析器 catch 处显式 `decodeError()` |
| `BINARY_CONTENT` | 期望文本却收到二进制（图片/流混入） | 控制字符检查处显式 `binaryContent()` |
| `INVALID_PARAMS` | `SourceManifest` 字段越界、非法域名、规则缺字段 | `SourceManifest.parse()` 显式 `invalidParams()` |
| `CAPABILITY_UNSUPPORTED` | `kind`/`caps` 不在白名单；源被禁用（§3.4 的 gate） | `SourceRegistry.supportedKind()` 与 `mayFetch()` 显式产出 |
| `RUNTIME_ERROR` | DNS/超时/4xx/5xx/Socket/磁盘写失败 | 兜底 `classify(Throwable)`，message 保留真实原因 |
| `PROVIDER_UNRESPONSIVE` | 源流不返回数据、忽略取消、长时间无进度 | 看门狗超时后显式 `providerUnresponsive()`，丢弃陈旧结果 |

> 注意：`PROVIDER_UNRESPONSIVE` 在 L0 指 SAF 提供方、在 L2 指远端源提供方，语义同构（「对方不响应取消」），因此复用是诚实而非牵强。

### 3.6 可信度与版权：架构层的「默认关闭、显式启用」

1. **双层开关**：安装后 `enabled=false`（沿用 `PluginStore.java:73` 的既定形态）；首次联网还需 `networkEnabled=true`，由用户在详情里单独打开。两层都是**宿主可真实强制**的粗粒度开关，不是细粒度勾选。
2. **无自动行为**：禁止自动更新规则、禁止后台搜索、禁止进首页推荐。安装/启用/首次联网各是一次独立显式动作。
3. **信任标注**：`trust=BUILTIN_REVIEWED` 仅用于经过人工评审的内置目录；`USER_IMPORTED_UNVERIFIED` 必须显示 `TRUST_NOTICE`，且不出现在「发现」推荐区。
4. **版权/ToS 边界**：架构只能**呈现声明 + 要求用户确认**，不能替用户判断合法性。`license`/`tosNote` 有界纯文本；不内置任何已知侵权源；用户自行承担使用风险。Kotatsu 因法律威胁关停是「在线聚合不可碰」的实证（见借鉴清单）。
5. **规则表达力限制在 L2**：`rules` 由宿主固定执行器解释，字段白名单拒绝未知键；**不引入 JS 引擎**（§2 已拒），避免 B2 §5.3「无旁路」无法证明。

---

## 4. L3 AI 双轨

### 4.1 本地模型：下载 / 校验 / 存储 / 推理生命周期

**引擎候选（3 个，按阶段采纳）**：

| 候选 | 适用能力 | 理由 | 代价 | 建议 |
|---|---|---|---|---|
| **A. 纯 JVM 规则式（零依赖）** | 本地提纲、摘要降级、翻译降级提示 | `ChapterOutline`+`MindMapLayout`+`AiAssist.fallback` 已存在；离线 100% 可用；core 可全测 | 质量上限低，不能做真正翻译 | **阶段 1 必做，永久保底** |
| **B. ONNX Runtime Android（MIT）** | 翻译、短摘要（小型 seq2seq / embedding） | 成熟 AAR、Java API 稳定、可 NNAPI 加速；模型可量化；与现有 core 门禁兼容（推理封装在 Android 层） | 运行库 + 模型体积需实测；低端机内存 | **阶段 2 opt-in 采纳（首选本地引擎）** |
| **C. llama.cpp 类 GGUF / JNI** | 长文总结、思维导图结构生成 | 通用能力强；已有 `libopenleafmobi.so` 的 JNI 先例可复用构建经验 | NDK 多 ABI、模型数百 MB、内存峰值高 | **阶段 3 条件采纳**：仅用户显式下载 + 设备内存探测通过 |

**模型生命周期状态机**（`ModelLifecycle` 纯 JVM 决策 + Android 侧 IO）：

```text
ABSENT →(用户显式下载) DOWNLOADING →(字节收齐) STAGED →(SHA-256 + size + magic 校验) VERIFYING
       → READY →(用户启用) ACTIVE →(用户停用) READY →(删除) REMOVED
       校验失败 → QUARANTINED（文件保留但不加载，真实文案，不虚报成功）
```

- **下载**：复用 `DownloadUseCase.Request(url, fileName, expectedSha256, expectedBytes)` + `AssetDownloader`（断点续传、`.part`、配额、SHA-256）。模型 URL 来自用户显式配置或内置目录的**数据声明**，不自动拉取。
- **校验**：SHA-256 + 字节数 + 格式魔数（ONNX `.onnx` / GGUF magic）；任一不符 → `QUARANTINED`，失败分类落 `DECODE_ERROR` 或 `INPUT_TOO_LARGE`。
- **存储**：`filesDir/models/<modelId>/<sha256前16>/`，只读加载；`ModelRegistry`（SP `openleaf_models`）记录 id/format/sha/size/state/license/createdAt；不进备份，凭据无关。
- **推理**：独立单线程池；每次调用带输入上限（复用 `AiAssist.MAX_INPUT_CHARS=2000` 思路，模型侧另定 cap）；`CancellationSignal` 合作取消；OOM 时降级到规则式，不崩溃。

### 4.2 离线降级到「本地提纲」的接口设计

**现有资产已具备离线提纲的全部要素**：`core/ChapterOutline.java`（`build`/`visible`）、`core/MindMapLayout.java`、`MindMapStore.java`（SP `mindmap`，JSON ≤64KiB，LRU 50，`fingerprint(bookId, chapterCount)`）、`MindMapView.java`、`annotations` 表。**L3 只需给它们一个统一门面**，不重写。

```java
// core/AiService.java（建议，纯 JVM 契约，调用方不感知轨道）
public interface AiService {
    enum Capability { TRANSLATE, SUMMARIZE, OUTLINE }
    enum Mode { RULE, LOCAL, CLOUD }   // RULE = 本地提纲/规则式保底
    final class Request {
        final Capability capability;
        final String bookId;
        final String anchor;       // 复用 annotations.anchor / 章节序号
        final String text;         // 已按 cap 裁剪
        final String sourceLang, targetLang;
        final java.util.Map<String,String> options;  // 纯数据，无代码
    }
    final class Result {
        final boolean ok;
        final Mode mode;           // 失败时 mode=RULE 且 degradedReason 非空
        final String text;         // 主输出（摘要/译文）
        final String outlineJson;  // 思维导图输出，形状兼容 MindMapStore
        final String degradedReason;
        final PluginBoundary.FailureKind failure; // 复用 8 类，失败互斥
    }
    Result run(Request req);
}
```

**`AiRouter` 选择顺序（可单测的纯函数）**：`RULE`（永远可用）→ 若本地模型 `READY+ACTIVE` 则 `LOCAL` → 若云端 `enabled+key` 且用户本次同意发送则 `CLOUD`。任一上游失败 → 降级到 `RULE` 并填 `degradedReason`，**不把失败当空成功渲染**。无模型无 key 时，`OUTLINE` 能力直接由 `ChapterOutline`+`MindMapLayout` 产出，UI 标「本地提纲（离线）」。

### 4.3 云端 API：key 存储与脱敏、请求边界、失败分类

- **key 存储**：沿用 `AiClient.java:23-49` 的 `ai_settings` 独立 SP（**验证事实**：不在 `LibraryBackup` 的 `reader_prefs` 白名单，不进备份、不写日志）。增强项：`ApiKeyStore` 封装 `put/get/has/clear` + `masked()` 只返回 `sk-****abcd`；后续可用 `android.security.keystore` 对 key 加密（零新依赖，仅 Android API），但**不把解密后明文写日志或备份**。
- **请求边界**：用户显式开启 + 每次能力调用前提示「将发送单章文本到你配置的端点」（沿用 `AiAssist.PRIVACY_NOTICE`）；`CatalogClient.checkedUrl` 强制 HTTPS；输入经 `AiAssist.clipInput` 裁剪（2000 码点）；响应上限 256KiB；超时 15s；无自动重试；`CancellationSignal` 可取消。
- **失败统一门面**：云轨所有异常经 `AiRouter` 映射为 §3.5 同一张 8 类表（网络异常→`RUNTIME_ERROR`、响应超大→`INPUT_TOO_LARGE`、坏 JSON→`DECODE_ERROR`、用户取消→`CANCELLED`、无 key/未同意→`CAPABILITY_UNSUPPORTED`）。调用方只看 `Result.failure`，不感知来自本地还是云端。

### 4.4 三个能力的输入输出契约草案

| 能力 | 输入（能落地现有数据） | 输出（能落地现有存储） | 降级 |
|---|---|---|---|
| **翻译** | `{bookId, anchor: annotations.anchor 或章节序号, text: 选中文字/单章裁剪, sourceLang, targetLang}` | `{translatedText, segments[], mode, engine}`；写入新表 `ai_results(book_id, kind='translate', anchor, payload_json, engine, created_at)`，或就地显示不落盘（用户可选） | `RULE`：原文 +「未配置翻译引擎/模型」真实文案，**不伪造译文** |
| **总结** | `{bookId, scope=chapter\|book, text: AiAssist.clipInput(单章) 或章节标题序列, maxChars}` | `{summary, keyPoints[], mode, engine}`；复用 `AiAssist.sanitize` 清洗，写 `ai_results` | `RULE`：现有 `AiAssist.fallback(ruleBasedLead)` 规则式首句 |
| **思维导图** | `{bookId, chapterTitles[] 或 ChapterOutline.Node[], fingerprint: MindMapStore.fingerprint(bookId, chapterCount)}` | `{nodes[{id,parentId,title,weight}], fingerprint, mode}`；**JSON 形状兼容 `MindMapStore.save`**，由现有 `MindMapView` 渲染，UI 零改 | `RULE`：`ChapterOutline.build` + `MindMapLayout` 现算，离线可用 |

> 三能力共用 §4.2 的 `AiService.Request/Result`；新增能力只加 `Capability` 枚举项 + 一个纯 JVM 实现，**不改 UI 调用点**。

---

## 5. UI 可扩展性设计

### 5.1 机制：可插拔卡片位 / 二级分区 / 动态入口（不加第五导航）

**三个纯数据/纯函数构件**（放 `core/`，进 core 门禁）：

1. `core/SlotCatalog.java`：把 v4 §9.1 的 7 类允许入口钉成封闭枚举，附 `maxItems` 与 `renderPolicy`。**不含任何 View**。
   `EXTENSION_ENTRIES / IMPORT_SOURCE / BOOK_MORE / READER_MORE / TEXT_SELECTION / MEDIA_SOURCE / SETTINGS`。
2. `core/ContributionRegistry.java`：纯函数汇集器。`contributionsFor(slotId, ContextFacts)` 返回 `List<UiContribution>`；排序规则：内置项恒定在前，扩展项按 `providerId + label` 稳定排序，**安装顺序不改变内置主项**；`precondition` 不满足直接过滤（格式/选区/启用/安全模式）。
3. `UiContribution`（record）：`slotId, providerId, label, iconRole, actionKey, precondition, stableKey`。**只有键和文案，没有 Runnable/View**——Runnable 由 Android 层按 `actionKey` 分派，避免纯 JVM 侧持有 Android 对象。

**二级分区**：`SectionSpec(title, rows, emptyText, boundaryText)`；`ExtensionScreen` 按 `SectionSpec` 列表逐段 `body.addView`，新增能力只需注册一个 `SectionSpec`，不新增一级页面。

### 5.2 具体改造点（已核对的方法/行号）

| 文件 | 方法 / 行号（已核实） | 改造内容 |
|---|---|---|
| `MainActivity.java` | `navigation():348`、`show():430`、`about():2121` | **不改四目的地数量**；`NavRouter.destinations()` 保持 4 项。`show()` 内 `tab==EXTENSIONS` 分支（`:467-470`）改为调用 `SectionSpec` 列表渲染器；`about():2158` 的插件入口保持兼容跳转 |
| `ExtensionScreen.java` | `render():28`、`showInstalled():59`、`showDiscoverBoundary():44` | `render()` 末尾两段固定调用改为遍历 `ContributionRegistry.sectionsFor(EXTENSION_ENTRIES)`；两张边界卡分别引用 `PluginBoundary.ACCESS_SCOPE` 与 `SourceBoundary.ACCESS_SCOPE`（§3.4）；`showInstalled()` 复用 `PluginScreen` 真卡片不变 |
| `ReaderActivity.java` | `openMoreMenu():593-625` | 现为 `labels`/`actions` 两个 `ArrayList`（`:598-599`）。在内置项追加后（`:620` 之后、`:621` 弹框之前）插入 `ContributionRegistry.contributionsFor(READER_MORE, facts)` 的标签；`actions` 保持一一对应。**不新增主栏第五按钮**（`:417`/`:520` 不动） |
| `PickerImport.java` | `sourceItems():131`、`sourceNote():135`、`extensionBoundaryText():141` | 内置两项保持置顶；把 `sourceItems()` 改为从 `ContributionRegistry.contributionsFor(IMPORT_SOURCE)` 取，仍过滤 `enabled` 源；`extensionBoundaryText()` 在无真实来源扩展时保留现有真实文案，**不改成假市场** |
| `Ui.java` | `sectionTitle():135`、`groupCard():230`、`groupRow():236`、`notice():264` | 不改签名；新增 `Ui.section(Context, SectionSpec)` 薄封装，内部仍走 `UiTokens` 令牌；A11Y 48dp/desc 不变 |
| `core/NavRouter.java` / `NavDestination.java` | `destinations()` | 加纯 JVM 断言：返回集合恒为 4；任何 slot 注册都不得新增目的地（门禁 §6.1） |

### 5.3 「未来功能预留」的占位策略（不是假 UI）

**原则：预留结构，不预留像素。** 具体三条：

1. **slot ID 先存在，组件不渲染**：`SlotCatalog` 枚举可包含已规划但未实现的 slot ID（如 `MEDIA_SOURCE`），但 `ContributionRegistry.contributionsFor()` 对无注册者的 slot 返回空列表；UI 层遇到空列表直接不 addView（现有 `ReaderActivity:601-602`「为空不渲染分组」的做法已验证）。**不可点、不占高度、不显示成功态**。
2. **发现页用只读说明代替灰色卡**：`ExtensionScreen.showDiscoverBoundary()` 保持现有「当前只有内置目录与本地 JSON」的真实文案；未来能力只能以「了解方向」的纯文本出现，**不渲染可点安装/启用按钮**（对齐 v4 §5.2「未安装功能不以灰色卡片占位」）。
3. **测试钉死**：`SlotCatalogTest` 断言「每个 slot 有唯一稳定 ID」；A11Y 门禁断言「无 `Contribution` 的 slot 在 View 树中不存在」「任何预留卡片没有 `OnClickListener`」。这样「预留」是可观察的代码事实，不是演示截图。

---

## 6. 门禁与迁移路径

### 6.1 纯 JVM 可测 vs 只能真机

| 类别 | 内容 | 门禁方式 |
|---|---|---|
| **纯 JVM 可测（必须进 `run-coretests.ps1`）** | `SourceManifest` 字段/枚举/越界校验；`SourceBoundary` 失败映射 8 类；`ModelLifecycle` 状态转移；`AiAssist` 输入裁剪/清洗/响应解析（已有 `AiAssistTest`）；`AiRouter` 轨道选择与降级；`SlotCatalog`/`ContributionRegistry` 排序与过滤；`NavRouter.destinations()` 恒 4；DB 迁移的纯函数契约 | `javac --release 17` + `*Test.java`，新增类**必须**加入 `$helpers` |
| **只能真机/模拟器** | HTTP 实际请求与 HTTPS 拒绝；SAF 授权与撤销；Media3 播放；模型推理的实际延迟/内存/OOM；ONNX/GGUF `.so` 加载；网络取消是否真的零请求；A11Y 触控/读屏/返回栈 | MuMu `emulator-5554` 优先；真机仅兜底并记录理由 |

**`run-coretests.ps1` 的 `$helpers` 扩展纪律**（已核对 `:67` 当前含 4 个 app 层纯 JVM 类：`LocalTextDocument`、`PluginTextReport`、`ReaderPaging`、`PluginBoundary`）：

- 新增的 app 根包纯 JVM 类**逐个加入** `$helpers` 数组；**只加纯 JVM**（import 仅 `java.*` / `org.openleaf.reader.core.*`）。
- 任何 import Android 的类（如 `SourceFetcher`、`AiClient`、`AssetDownloader`）**绝不进** `$helpers`；其逻辑下沉为纯 JVM 契约后再测。
- 既有 94 项（按 `*Test.java` glob）零回归；新增测试用新文件名，不改名既有 `PluginBoundaryTest`/`AiAssistTest`。
- 回退：移除新增 helper 行 + 测试文件即回到原门禁状态。

### 6.2 技术分支与回退域（不是产品排期）

从 `0.66.0 main` 起，按**技术依赖**切分；每个 PR 独立提交、独立回退，不碰工作树 WIP：

| PR | 分支建议 | 技术交付 | 依赖 | 回退边界 |
|---|---|---|---|---|
| **P0** | `arch/newpos-layering` | 本文定稿 + `SlotCatalog`/`SourceBoundary` 契约冻结（纯 JVM 测试） | 无 | 纯文档/新增测试文件，删除即回退 |
| **P1** | `feat/l3-outline-facade` | `AiService`/`AiRouter` + 规则式提纲统一门面（零新依赖） | P0 | 新门面类 + 测试；UI 不改即回退 |
| **P2** | `feat/l2-source-contract` | `SourceManifest`/`SourceRegistry`/`source_assets` 迁移 + 8 类映射测试 | P0 | DB 迁移版本单独回滚；不写旧表 |
| **P3** | `feat/l2-source-runtime` | 先书源/漫画源，再音/视频源；复用 `AssetDownloader` | P2、P1（能力复用） | 按 kind 逐类回退；启用开关关闭即零网络 |
| **P4** | `feat/l3-local-model` | ONNX opt-in；模型生命周期 + `ModelRegistry` | P1 | 删除模型目录 + 关闭开关；核心不依赖 |
| **P5** | `feat/ui-slots` | `ContributionRegistry` 接入 §5.2 四个改造点 | P1–P3 真实能力就位 | UI 按方法回退；四导航不变 |
| **P6** | `feat/l3-api-unify` | 云 API 并入 `AiService` 统一门面 + key 脱敏强化 | P1 | `ai_settings` SP 格式不变；关开关即离线 |
| **P7（条件）** | `feat/l3-jni` / `feat/background-jobs` | llama.cpp / WorkManager | P4 验收通过 + 预算允许 | 整体回退；`libopenleafmobi.so` 先例可参照 |

**AND 关系不放宽**（继承 B2 §9）：P5 的 UI 只有在对应能力**真实可运行**后才渲染可点入口；任一上游能力未就绪时，UI 只显示真实边界。这与 v4 §5.2「插件可增强只描述未来方向」一致。

---

## 7. 风险清单

### 7.1 体积反转的管理策略：先功能后精简，如何量化「够了」

用户要求「不必严控体积，满足功能前提下才精简」——这**不是取消度量**，而是把度量从「事前禁令」变成「事后判据」。建议每个 PR 记录下列**可观察**数据，由 team-lead/QA 约定阈值，本文不预设具体数字：

| 指标 | 采集方式 | 「够了」的判据（待 team-lead 定阈值） |
|---|---|---|
| APK/AAB 体积增量 | 构建产物前后对比（本设计阶段不构建） | 新增依赖带来的增量 ≤ 约定预算；否则裁撤低收益档位 |
| dex 方法数 / native `.so` 数量与 ABI | 构建产物清单 | 每 ABI 的 `.so` 有明确用途说明；无「顺带打进来」的库 |
| 冷启动耗时 / 内存峰值 | MuMu `emulator-5554` 采样；真机兜底 | 核心 `CORE-00` 路径无回归；低端配置可运行 |
| 模型文件体积与下载成功率 | `DownloadUseCase` 检查点 + 真机 | 默认不自动下载；用户可取消；失败保真实文案 |
| 依赖数量与许可 | `build.gradle` + `THIRD_PARTY_LICENSES` | 每项有许可与引入理由；无 GPL/AGPL 源码复制 |

**精简动作只在「能力验收全绿 + 资源增量超预算」时触发**：优先裁撤重复能力（例如 ONNX 与 llama.cpp 同时存在时只留一个默认档），而不是裁撤已验收功能。

### 7.2 其余风险

| 风险 | 触发条件 | 架构层缓解 | 可观察判据 |
|---|---|---|---|
| **依赖安全/许可** | 引入 ONNX/llama.cpp/WorkManager | 只选 MIT/Apache-2.0；只借形态不复制 GPL/AGPL 源码（借鉴清单红线）；每项写 `THIRD_PARTY_LICENSES` | 许可清单齐备；无 AGPL 代码进入 APK |
| **模型版权** | 下载第三方模型权重 | `ModelRegistry` 记录 `license` 字段；内置目录只列明确许可的模型；用户自带模型标「未核验」 | 详情可见 license；无内置侵权权重 |
| **API key 泄露** | key 写日志/备份/诊断 | `ai_settings` 独立 SP（已核实不在备份白名单）；`masked()` 脱敏；诊断剔除正文/路径/凭据（v4 §8.4） | 抓包/日志/备份 zip 中无明文 key |
| **在线源 ToS / 版权** | 启用用户导入源 | 默认关闭双层开关；`TRUST_NOTICE`；无自动更新/后台；`$tosNote` 呈现；不内置已知侵权源 | 关闭开关时零网络调用（可抓包观察） |
| **进程内存** | 本地模型推理/大图下载 | 输入 cap、流式读取、独立线程池、OOM 降级规则式；`DownloadPolicy.quotaAllows` | 低端模拟器不崩；失败有真实文案 |
| **L0 门禁被误伤** | 把 L2/L3 类塞进 `$helpers` 或改 `PluginBoundary` | §6.1 纪律；`supported()` 恒 2 项；`ACCESS_SCOPE` 逐字断言 | 94 项全绿；`PluginBoundaryTest` 不改名 |
| **模拟器可验证范围** | 需要真实 SAF/网络/推理行为 | MuMu `emulator-5554` 默认；真机仅兜底并记录「模拟器不足」的具体原因 | 每条真机记录含设备/版本/哈希/夹具/预期/实际/证据 |
| **假 UI 复活** | 为「预留」渲染灰色可点卡 | §5.3 结构预留；A11Y 门禁断言无空 slot  View | View 树中无可点占位；产品侧 `PROTO-BOUND` 口径一致 |

---

## 8. 结论与交付声明

1. **分层总图要点**：L0 已定稿底座继续纯 JVM、无网络、94 项门禁不动；L1 本地功能（含离线提纲）是核心保底；L2 源插件与 L3 AI 是独立契约层，默认关闭、显式启用，只复用 8 类失败词汇；UI 通过 `SlotCatalog`/`ContributionRegistry` 做可插拔分区，四导航恒定。依赖方向单向向下，L0 不依赖任何上层。
2. **我认为最关键的 3 个技术决策点**：
   - **① 独立清单、独立存储、复用失败词汇**：`SourceManifest` 绝不进 `PluginManifest.parse()`；`PluginBoundary.supported()` 恒 2 项、`ACCESS_SCOPE` 逐字不动；L2/L3 只复用 `FailureKind` 8 类，无第 9 类。这是「不破坏已验收 B2」的唯一安全路径。
   - **② 复用现有下载/提纲资产，不重写内核**：`DownloadUseCase`+`AssetDownloader`（SHA-256/断点/配额）直接服务源下载与模型下载；`ChapterOutline`+`MindMapLayout`+`MindMapStore` 就是 L3 的离线保底，先统一门面再谈模型。
   - **③ 先声明式规则，拒绝 JS 引擎；先 ONNX，后 JNI**：声明式 `SourceManifest` 能让 B2 §5.3「可强制句柄/无旁路」成立；JS 引擎会让这条证明失效。本地模型按「规则式→ONNX→llama.cpp」三级 opt-in，每级可独立回退，体积由实测判据决定。
3. **纪律声明**：本文是设计交付，不含任何「已验证/已通过」结论；所有验收口径均为**待执行**规格。未改源码、未提交、未构建、未碰设备、未动工作树。借鉴项目只取架构思想，零复制源码。
