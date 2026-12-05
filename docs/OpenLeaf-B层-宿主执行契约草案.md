# OpenLeaf B 层 · 宿主执行契约（先决条件 ① · 首个受控能力）

> 文档性质：**已定稿（2026-11-28）**。用户拍板：Q1 选 A `paragraph-inspect` 段落体检；Q2–Q7 全部按默认值采纳。本文由可评审草案转为 B 层先决条件 ① 的定稿契约，作为后续 ②③④⑤ 与 P1-B/P2-B/P3-B 的设计输入。本文只做只读源码核对 + 设计输出，**未改源码、未提交、未构建、未碰设备**。
>
> 编制：高见远（Gao）·架构师。基线：`main@eb8ec05`，`versionName 0.65.0 / versionCode 77`，工作树干净（已实测）。
>
> 项目约束：MIT / Android 原生 Java / 本地优先 / **零新依赖** / 离线可用。契约必须在此约束内落地——**不引入脚本引擎、新运行时或沙箱方案**。
>
> **定稿口径（Q1–Q7）**：
> - Q1 首个受控能力 = `paragraph-inspect` 段落体检（复用 `ParagraphInspection`，零新增 core 类、零新权限面）；
> - Q2 首批白名单恰好 2 个（`txt-report` + `paragraph-inspect`，不设占位）；
> - Q3 软超时 5 秒（可调 3–10s）；
> - Q4 schema2 并存双解析 + 兼容读 v1，不原地改 schema1；
> - Q5 接受先扩 schema，不引脚本运行时；
> - Q6 仅开放 1 个数值阈值 `longParagraphPoints`（100–2000，默认 500），不开放正则/任意文本；
> - Q7 默认 500 与现有实现逐字一致，不影响 I2 试用 UI。
>
> **定稿边界**：① 定稿不解锁任何 B 层 UI（规格 §5.2 为 AND 关系）。② 工程设计可开工但需用户另行指令；P1-B/P2-B/P3-B 仍受 ②③④⑤ 约束，不得提前渲染可点假 UI。

---

## 0. 一句话地基（决定整份草案的形状）

**当前所谓「插件」根本不执行代码。** 它是一份 *纯数据清单*：用 `capability` 字段**选择**一个「宿主已实现的纯 JVM 函数」，用有界字面参数**配置**它，宿主在受控 I/O 管道里调用该函数并原生呈现结果。

证据：`PluginManifest.java:18` 类注释逐字写明 *"Strict, data-only contract: no generic actions, URLs, regular expressions or display markup"*；`:75` 对未知字段（如 `script`/`url`/`command`）一律拒绝；唯一的「执行」是 `PluginActivity.java:163` 调用宿主自己的 `PluginTextReport.analyze(...)`。

**因此「宿主执行契约」的准确含义是**：*数据清单如何选择 + 参数化 + 边界约束一个宿主原生能力，以及宿主如何在超时/中止/失败时保持真实边界*。这不是"给插件设计一个运行环境"，而是"给宿主的函数分派设计一个可审计的数据协议"。**这就是为什么 ① 可以在零新依赖下先行落地，也是后面"是否接受先扩 schema 而非引入脚本运行时"拍板项的技术根据。**

### 0.1 源码路径更正（供派工时避免找错文件）

任务描述写的是 `core/PluginManifest.java` 等，实测五个插件类均在 **`app/src/main/java/org/openleaf/reader/`（根包）**，不在 `core/`：

| 类 | 实际路径 | 包声明 | 是否纯 JVM |
|---|---|---|---|
| `PluginManifest` | `org/openleaf/reader/PluginManifest.java` | `org.openleaf.reader` | ✗ 用 `android.util.JsonReader`（须真机验证） |
| `PluginStore` | `org/openleaf/reader/PluginStore.java` | `org.openleaf.reader` | ✗ `SharedPreferences` |
| `PluginTextReport` | `org/openleaf/reader/PluginTextReport.java` | `org.openleaf.reader` | ✓ 仅 `java.*` |
| `PluginActivity` / `PluginScreen` | `org/openleaf/reader/*.java` | `org.openleaf.reader` | ✗ Android UI |

补充：`run-coretests.ps1:67` 用显式 `$helpers` 数组把 `PluginTextReport.java`（以及 `LocalTextDocument.java`、`ReaderPaging.java`）纳入纯 JVM 编译集；`:64` glob `core-tests/*Test.java`。**新增 app 层纯 JVM 能力类时，必须同步加入 `$helpers`**，否则 core 门禁编译不到。

---

## 1. 现有 txt-report 机制解剖（推导新能力的地基）

### 1.1 schema 1 清单字段与校验（逐行核对）

| 字段 | 类型 | 约束 | 源码锚点 |
|---|---|---|---|
| `schema` | JSON 数字 | 必须 `1`（`nextString()` 比较 `"1"`，故 `"1"` 字符串也被拒） | `PluginManifest.java:49-51` |
| `id` | 字符串 | 2–4 段小写点分；段首字母、含小写字母/数字/`-`；每段 ≤32、整体 ≤80；`openleaf.*` 保留内置 | `:52-57`、`PluginStore.java:68-69` |
| `name` | 字符串 | 1–48 码点、非空白、trim | `:58`、`:99-105` |
| `description` | 字符串 | 1–180 码点、纯文本 | `:59` |
| `capability` | 字符串 | **仅 `txt-report`** | `:21`、`:60-62` |
| `prefixes` | 字符串数组 | 1–8 个、互不相同、每个 1–20 码点、不以空白开头、字面匹配 | `:63-74` |

**结构级门禁**：清单 UTF-8 ≤16 KiB（`MAX_BYTES=16*1024`，`:20`、`:38`）；严格 JSON（`setLenient(false)`，`:40`）；6 字段全部必填、禁止重复/额外字段/后续文档（`:47`、`:75`、`:79`）；禁止控制符、双向显示控制符、未成对代理项（`:103-104`）；`encode()` 回写恒为 schema 1（`:88-92`）。

### 1.2 运行时边界常量（单一真源）

| 边界 | 值 | 源码锚点 | 呈现文案锚点 |
|---|---|---|---|
| 已安装上限 | `MAX_PLUGINS = 20` | `PluginStore.java:16,72` | `PluginScreen.java:36` |
| 安装态 | 默认禁用 `enabled=false` | `PluginStore.java:73` | `PluginScreen.java:33-34` |
| 清单大小 | ≤16 KiB | `PluginManifest.java:20` | `PluginScreen.java:36` |
| 输入文本 | `MAX_TEXT_BYTES = 1 MiB`，严格 UTF-8（允许 BOM） | `PluginTextReport.java:16,20-42` | `PluginScreen.java:31-32` |
| 结果示例 | `MAX_EXAMPLES = 20`，每条 ≤80 字符 | `PluginTextReport.java:17,67-71` | `PluginActivity.java:346` |
| 匹配规则 | 字面前缀、大小写敏感、忽略行首空白、每行最多计一次 | `PluginTextReport.java:64-75` | `PluginActivity.java:354` |
| 存储隔离 | SP `openleaf_plugins` / key `installed_v1`；不进书库备份 | `PluginStore.java:17,38` | `PluginSchemaAndQA.md` |

### 1.3 一个插件从安装到出结果的真实链路（时序图）

```mermaid
sequenceDiagram
    actor U as 用户
    participant A as PluginActivity
    participant M as PluginManifest
    participant ST as PluginStore
    participant SAF as Android SAF
    participant W as worker线程(单线程)
    participant R as PluginTextReport(纯JVM)
    participant S as PluginScreen

    rect rgb(238,245,238)
    Note over U,ST: ① 安装（默认禁用）
    U->>A: 插件源 → 内置目录 / 本地 JSON
    A->>SAF: ACTION_OPEN_DOCUMENT (仅本地 JSON 路径)
    SAF-->>A: content Uri (FLAG_GRANT_READ_URI_PERMISSION，非持久)
    A->>A: executeRead → read(uri, MAX_BYTES=16KiB, CancellationSignal)
    A->>M: parse(data) 严格校验 6 字段/capability=txt-report
    M-->>A: manifest(或真实 IOException)
    A->>S: accessCard() + CAPACITY_BOUNDARY 文案单一真源
    A-->>U: 确认安装弹框（默认禁用）
    U->>A: 确认安装
    A->>ST: install(manifest, source) → enabled=false
    end

    rect rgb(240,243,248)
    Note over U,ST: ② 启用（持久化，重启保留）
    U->>A: 启用
    A->>ST: setEnabled(id, true) → save() 写 installed_v1
    A->>A: refresh() 显示「运行：选择 TXT / MD」
    end

    rect rgb(248,244,236)
    Note over U,R: ③ 运行（用户主动选择 + 有界读取 + 合作取消）
    U->>A: 运行 → 选择 TXT/MD
    A->>SAF: ACTION_OPEN_DOCUMENT 单文档
    SAF-->>A: content Uri
    A->>A: 二次校验 store.get(runId) 仍存在且 enabled（:156-161）
    A->>A: executeRead → CancellationSignal + Future<?> + 进度面板/取消按钮
    A->>W: worker.submit(operation.read(current))
    W->>SAF: openAssetFileDescriptor(uri,"r",signal)
    W->>W: declaredLength > 1MiB 拒绝；readUtf8(严格 UTF-8 + BOM)
    W->>R: analyze(text, entry.manifest.prefixes)
    R->>R: 逐行检查 Thread.interrupted()；字面匹配；示例 ≤20
    R-->>W: Report(lines,blankLines,codePoints,headings,examples)
    W->>A: runOnUiThread(finishRead)
    A->>A: signal==current 校验 → 丢弃过期结果（:214）
    A->>S: showReport() 原生 dialog（仅展示，不落盘/不分享）
    S-->>U: 统计 + 标题示例 + 「仅按字面前缀匹配…」真实边界
    end

    rect rgb(248,238,238)
    Note over U,A: ④ 失败/中止（真实原因，不虚报）
    U->>A: 取消 / 超限 / 坏 UTF-8 / 二进制字符
    A->>A: Future.cancel(true) + signal.cancel()（远程提供者可忽略）
    A->>A: 丢弃旧结果；error(title, IOException) 显示真实 message
    end
```

### 1.4 从解剖中提炼的「契约不变量」（新能力必须原样继承）

1. **清单是数据，不是代码**：无脚本/URL/正则/命令/标记；未知字段一律拒绝。
2. **用户主动 + 单次授权**：每次运行必须由用户经 SAF 明确选择单一文档；不保存 URI、不保存持久授权。
3. **边界在宿主侧强制**：大小/编码/控制符/上限全部由宿主代码检查，不信任清单或提供者自述。
4. **计算是宿主纯 JVM 函数**：结果由宿主原生渲染，不回写正文、目录、书库或源文件。
5. **合作式取消 + 丢弃过期结果**：`CancellationSignal` + `Future.cancel(true)` + 函数内 `Thread.interrupted()`；`signal==current` 防止陈旧结果落地。
6. **真实失败文案**：`IOException.getMessage()` 直接呈现，不包装成成功。
7. **单一真源文案**：`ACCESS_SCOPE` / `CAPACITY_BOUNDARY` 在 `PluginScreen.java:31-36` 集中，安装确认与详情共用。

---

## 2. 候选受控能力（4 个，均贴合已验证的真实能力）

> 评估维度统一：用户价值 / 架构契合度（能否复用 core、扩展哪些字段）/ 实现成本（新增 core 类与方法数量级）/ 权限与输入边界 / 对 ②③④⑤ 的依赖影响 / 风险。

### 候选 A · `paragraph-inspect` 段落体检

- **用户价值**：导入或阅读前发现「硬换行被误当段落」「连续空行」「超长段落」——这是本项目真实存在的排版痛点，且 I2 已在「更多」里有「段落体检试用 UI」（`ParagraphPreview.java`/`ReflowUi.java`），不是凭空造需求。
- **架构契合度：极高**。`ParagraphInspection.java` 虽在 `core/` 目录，但包声明是 **`package org.openleaf.reader;`**（实测第 1 行），与 `PluginActivity` **同包**，包级可见——**零可见性改动、零新增 core 类**。它已是纯 JVM、只读、有界（`MAX_INPUT_UNITS=256*1024`，`:10`）、合作取消（`BooleanSupplier` + `Thread.interrupted()`，`:41,95-99`）、结果有界（每类 `MAX_EXAMPLES_PER_KIND=12`，`:11`）；`Report(lines,longParagraphs,consecutiveBlankRuns,suspectedHardWraps,examples)` 是 record，天然可做宿主原生结果（`:29-32`）。
- **实现成本：低**。新增 core 类 **0**；给 `ParagraphInspection` 加 1 个「带阈值」重载（默认 500 与现有逐字一致，`:12`）；manifest 加 1 个可选参数 `longParagraphPoints`（100–2000）；app 层加 1 个分派方法 + 1 个结果渲染方法。core tests 已有 `ParagraphInspectionTest.java`（在 `core/`，已被 runner 编译）。
- **权限与输入边界**：**完全复用 txt-report 管道**——同一 SAF 单次选择、UTF-8 TXT/MD ≤1 MiB、`readUtf8()`、不保留授权、不写不传。`ACCESS_SCOPE` 文案无需改。唯一新增是清单里的一个数值阈值。
- **对 ②③④⑤ 的影响**：② 访问面不变（无新权限）；③ 只需把 capability 纳入版本清单校验，阈值是「每次运行参数」非持久配置 → 数据迁移对它为空集；④ 输入 ≤256K code units、结果每类 ≤12，比 txt-report 更紧，不放大 20→30 预算；⑤ 纯函数无进程/状态，故障隔离退化为「一次 try/catch + 丢弃结果」，安全模式可延后。
- **风险**：低。要点是（a）默认阈值 500 必须与 I2 试用 UI 逐字一致，避免两套口径；（b）`Finding` 含源偏移，展示时只读、不得误当可跳转阅读锚点。

### 候选 B · `encoding-check` 编码体检

- **用户价值**：GB18030 / UTF-16 / BOM 是导入环节真实痛点；用户可在导入前确认「检测到的编码 + 是否可解码 + 字符数」。
- **架构契合度：中**。`BookParser` 已有检测逻辑，但全部**私有且耦合 `File`**（`decodeTextForValidation` `:353`、`streamTextChapters` `:421`、`decode` 内联 `:608-621`），需新建 1 个纯 JVM 公开 helper 抽取或对齐检测口径；新增 core 类 **1** + 测试 **1**。
- **实现成本：中–高**。还需**新输入路径**：读原始字节 `readBytes()` 而非 `readUtf8()`，扩大宿主 I/O 面。
- **权限与输入边界**：读原始字节 + 支持非 UTF-8 编码，**超出当前 `ACCESS_SCOPE`「UTF-8 TXT/MD」文案** → 必须改文案与访问范围声明 → **直接牵动 ②**。
- **对 ②③④⑤ 的影响**：② 立刻变成需拍板的真问题（是否允许读非 UTF-8、是否允许原始字节、如何显示更大边界）；③ 需把解码规则纳入版本记录；④ 需限制原始字节缓冲；⑤ 解码异常分类复杂。
- **风险**：中。检测口径必须与 `BookParser` 逐字一致，否则出现「体检通过但导入失败」的信任崩塌。

### 候选 C · `chapter-outline` 章节目录体检

- **用户价值**：导入前预览会识别出多少章、标题候选列表，避免目录识别错误。
- **架构契合度：中**。`TextChapterHeadings.isHeading(line, isolated)` 是 `public static` 纯 JVM（`:44`），可直接复用；但完整 `TextChapterIndexer` 需要 `bookId`/`TextIndexSpec`/版本上下文（`:40-61`），耦合书库状态与 ③。
- **实现成本：中**。若只用 `TextChapterHeadings` 做逐行判定清单，新增 app 层 1 方法 + core 结果类 1；若接 indexer 则显著更高。
- **权限与输入边界**：可复用 SAF 单文档 UTF-8；但 manifest 须新增「规则模式」字段（**枚举，禁止正则**，以守住 `PluginManifest.java:18` 的无正则契约）。
- **对 ②③④⑤ 的影响**：② 若只读预览则不新增权限；③ 只读预览不落库则不变，接 indexer 则牵动版本事务；④ 结果需 cap（对齐 `BookParser.MAX_CHAPTERS=5000`，`:52`）；⑤ 纯函数可隔离。
- **风险**：中。（a）与阅读器真实目录口径不一致会误导用户；（b）manifest 不能带正则，规则表达力受限，可能被误认为「支持自定义章节规则」。

### 候选 D · `word-frequency` 词频/字数分布（列出以示取舍，不推荐）

- **用户价值**：一般；不是当前最高痛点的真实能力。
- **架构契合度：低**。无现成纯 JVM 中文分词 core（`FuzzySearch` 是模糊搜索索引，不是分词）；新增算法 + 停用词表，要么自行携带词表增大 APK，要么质量差，**触碰「零新依赖 / 离线可用」边界**。
- **实现成本：高**。新增 core 类 ≥1、测试 ≥1，且结果结构大、展示成本高。
- **权限与输入边界**：可复用文本输入，但结果体积需额外 cap。
- **对 ②③④⑤ 的影响**：② 不变；③ 需新版本记录；④ 结果 cap 设计量大；⑤ 纯函数但计算更重，超时阈值更敏感。
- **风险**：高，价值/成本比最差。**不建议作为首个受控能力。**

### 2.5 候选对比一览

| 维度 | A 段落体检 | B 编码体检 | C 目录体检 | D 词频 |
|---|---|---|---|---|
| 复用现有纯 JVM core | ✅ 零新增类、同包可见 | ⚠ 需抽私有检测 | ⚠ 部分复用 | ❌ 基本新建 |
| 新增 core 类数量级 | 0 | 1 | 0–1 | ≥1 |
|  Runner 改动 | 0（已在 core/） | +`$helpers` 1 | 0 | +`$helpers` 1 |
| 访问范围/文案变更 | 无 | **必须改** | 无/小 | 无 |
| 牵动 ② 权限边界 | 否 | **是** | 否/小 | 否 |
| 牵动 ③ 版本事务 | 轻（清单校验） | 中（解码规则） | 中（若接 indexer） | 轻 |
| 输出有界性 | 已有（每类 12） | 需设计 | 需设计（≤5000） | 需设计 |
| 风险 | **低** | 中 | 中 | 高 |

---

## 3. 推荐：`paragraph-inspect` 段落体检（候选 A）

### 3.1 为什么是它

1. **最低风险、零新依赖**：复用 `ParagraphInspection` 这个已验证的纯 JVM、只读、有界、合作取消的 core 类；同包可见 → 零可见性改动；已在 `core/` → 零 runner 改动；同一 SAF/UTF-8/1MiB 管道 → 零新权限面。全程宿主原生 Java，无脚本引擎、无新运行时、无沙箱——草案能直接落地，不是空想。
2. **最能验证契约模型**：它同时证明契约的两个关键命题——（a）`capability` 能把**同一输入管道**导向**不同宿主函数**；（b）清单声明的参数能**真实改变结果**（改 `longParagraphPoints` → 超长段落计数变化）。这正是 `PluginSchemaAndQA.md` 验收步骤 3 对 txt-report 已验证的「声明实际改变工具行为，不只是设置展示」的复刻。**只有证明这两点，① 的协议设计才站得住。**
3. **用户价值真实且已有载体**：I2 已有段落体检试用 UI，能力不是虚构；清单只是把同一能力变成可声明、可分发的插件形态。
4. **为后续能力铺路**：它把「能力白名单 + 有界参数 + 统一结果协议 + 失败分类」这套骨架跑通，B/C 候选后续可低风险增补。

### 3.2 如果选它，②③④⑤ 各自变成什么具体问题

| 先决条件 | 变成的具体问题（可立即开工） |
|---|---|
| **② 权限真实可执行边界** | 收敛为一个确认题：两个 capability **共用同一固定访问边界**（SAF 单次选择、UTF-8 TXT/MD ≤1 MiB、不保留授权、不写不传、不上传）。无需任何精细权限勾选；UI 只显示真实大边界。`ACCESS_SCOPE` 单真源不变。**② 可立即开工，范围明确。** |
| **③ 版本事务** | 只需把 `capability` 字符串 + schema 版本纳入安装记录兼容清单；段落体检的阈值是「每次运行参数」，不是持久配置 → 对它而言「数据迁移失败停启」是空集。③ 的主要工作量仍留给未来的市场/更新，不被本能力放大。 |
| **④ 容量与运行预算** | 输入 ≤256K code units（比 1 MiB 更紧）、结果每类 ≤12；20→30 只影响 `PluginStore` 记录条数，与单次运行成本无关。压力夹具可复用同一份 UTF-8 文本。 |
| **⑤ 隔离与安全模式** | 纯函数 + 一次 try/catch + `signal==current` 丢弃结果，无进程/状态；「连续异常→安全模式」可先定义为**跨 capability 的统一异常计数器**，⑤ 的具体问题收敛为「计数阈值与逐个恢复流程」，可延后且不阻塞 ①。 |

> 规格 §5.2 把 ① 列为 **P3-B** 的硬依赖；P1-B/P2-B 的硬依赖分别是 ②④⑤ / ②③⑤。但 ① 决定「市场里到底能列什么」，是 P1-B/P2-B 的**语义前提**——没有白名单，市场只能显示假目录。

---

## 4. 宿主执行契约草案（基于推荐能力 `paragraph-inspect`）

### 4.1 能力类型白名单（首批，封闭集合）

| capability | 状态 | 宿主函数 | 参数 | 输入 |
|---|---|---|---|---|
| `txt-report` | 现状，向后兼容 | `PluginTextReport.analyze(text, prefixes)` | `prefixes`（1–8 字面前缀） | SAF 单文档 UTF-8 TXT/MD ≤1 MiB |
| `paragraph-inspect` | 新增（首个受控能力） | `ParagraphInspection.inspect(text, cancelled)` + 阈值重载 | `longParagraphPoints`（可选，100–2000，默认 500） | 同上 |

- **封闭白名单**：`PluginManifest.parse()` 对 `capability` 做枚举校验，任何未列入值在安装期拒绝（延续 `:60-62` 的严格模式）。
- **不设占位值**：不预置「未来能力」枚举，避免 UI 出现灰色死入口。
- **能力专属参数隔离**：`txt-report` 的参数只在 `prefixes`；`paragraph-inspect` 不接受 `prefixes`。capability 与参数不匹配 → 安装期拒绝。

### 4.2 调用协议（宿主如何调用、参数边界、输入来源）

- **清单 schema 2 字段**：`schema=2`、`id`、`name`、`description`、`capability`∈白名单、`params`（可选对象，键由 capability 决定）。
  - `params.longParagraphPoints`：整数，100–2000，缺省 500；越界/非整数/额外键 → 拒绝。
  - 沿用 schema 1 的全部文本门禁（ID 格式、码点长度、控制符、重复键、严格 JSON、≤16 KiB）。
- **输入来源**：宿主 `PluginActivity` 的 SAF `ACTION_OPEN_DOCUMENT` 单次选择**单一** `content` Uri；`AssetFileDescriptor` 声明长度 ≤1 MiB；`readUtf8()` 严格 UTF-8（允许 BOM）；不保留 URI、不请求持久授权。
- **分派**：宿主在单线程 worker 上按 `capability` 查封闭分派表调用函数；函数**不得**访问 Android API、网络、文件系统、书库或 SharedPreferences（纯 JVM 契约）。
- **前置校验**：运行前再次 `store.get(runId)` 确认插件仍存在且 `enabled`（延续 `PluginActivity.java:156-161`），避免禁用后残留运行。
- **无正则**：清单不接受任何正则/脚本/命令字段；`paragraph-inspect` 的阈值是数值，不引入表达力面。

### 4.3 超时 / 中止机制

- **阈值**：单次「读取 + 计算」统一 **5 秒软超时**（可按 3–10 s 拍板）。1 MiB / 256K code units 的纯 JVM 计算实测远低于此，超时是保险丝而非常态。
- **调用方中止**：UI「取消」按钮 → `Future.cancel(true)` + `CancellationSignal.cancel()`；按 `PluginActivity.java:223-236` 做法，远程提供者可忽略取消，宿主仍丢弃陈旧结果。
- **函数侧合作**：core 函数周期性检查 `Thread.interrupted()` / `BooleanSupplier cancelled`；`ParagraphInspection.java:95-99` 已实现且不清除中断状态、不返回部分结果；`PluginTextReport.java:25,51` 同理。
- **失败分类**（固定枚举，供结果协议使用）：`CANCELLED`（用户/超时）、`INPUT_TOO_LARGE`、`DECODE_ERROR`、`BINARY_CONTENT`、`INVALID_PARAMS`、`CAPABILITY_UNSUPPORTED`、`RUNTIME_ERROR`、`PROVIDER_UNRESPONSIVE`。
  - 前 7 类由宿主/函数显式抛出；`PROVIDER_UNRESPONSIVE` 指 SAF 提供者忽略取消，宿主丢弃结果并提示真实边界。
  - 每类对应固定真实文案，沿用 `error(title, IOException)` 直接显示 `getMessage()`（`:368-372`），**不虚报成功**。

### 4.4 结果回传协议

- **成功态**：宿主原生 record。
  - `txt-report`：`Report(lines, blankLines, codePoints, headings, examples)`（现状）。
  - `paragraph-inspect`：`Report(lines, longParagraphs, consecutiveBlankRuns, suspectedHardWraps, examples)`，examples 每项含 `kind`（枚举）、1-based 行区间、0-based UTF-16 `[start,end)` 偏移、`magnitude`（**只读展示，不作可跳转锚点**）。
- **失败态**：统一 `PluginResult.Failure(kind, message)`；成功/失败互斥且类型可判别（record + kind 枚举），调用方不得把失败当空结果渲染。
- **大小上限**：每类示例 ≤12（段落体检）/ ≤20（txt-report）；每条示例文本 ≤80 字符（代理边界安全截断，沿用 `PluginTextReport.java:67-71`）；结果**不持久化、不分享、不上传**。
- **呈现**：宿主原生 dialog（`PluginScreen.showReport` 同类），明示「只读展示，不改正文/目录/书库」。

### 4.5 与 schema 1 的兼容关系（建议：并列扩展到 schema 2）

| 方案 | 做法 | 评价 |
|---|---|---|
| **推荐：schema 2 并存** | `PluginManifest.parse()` 保留 `schema==1` 分支原样运行；新增 `schema==2` 分支支持 `capability` 白名单 + `params`。`PluginStore` key 由 `installed_v1` → `installed_v2`，读取时兼容 v1 记录（迁移失败停启 + 可导出副本，属 ③）。 | 旧插件零回归；升级/回退边界清晰；符合 ③ 的事务目标。 |
| 不推荐：原地改 schema 1 | 把 `capability` 从单值改白名单、`params` 塞进可选字段。 | 破坏 v1「严格 6 字段 + capability 仅 txt-report」已验断言（`PluginSchemaAndQA.md` 步骤 4），旧插件与新校验混在一起，回退困难。 |
| 明确不做：引入脚本运行时 | 清单带脚本/正则/命令，宿主提供执行环境。 | 同时引爆 ②③④⑤，违反零新依赖/离线/本地优先；本草案明确不承诺。 |

### 4.6 当前引擎做不到、因而契约**不承诺**的项（禁止假能力）

1. 任意脚本 / JS / 正则 / 命令执行；清单携带可执行代码。
2. 网络请求、在线市场、榜单/评分、自动更新、签名与发布者认证。
3. 细粒度权限勾选（「本次选中文字」「连接指定来源」等）；沙箱 / 进程隔离的能力证明。
4. 写入源文件、修改书库、改正文排版或真实章节目录；跨能力/跨插件数据共享、插件间通信。
5. 30 个已安装插件真实运行（0/5/30 仅为目录密度模拟）；后台常驻插件。
6. 「更新失败保旧版」「插件故障不影响核心」的**成功文案**——运行架构未证实时界面写实际限制（规格 §5.3）。

---

## 5. 拍板记录（2026-11-28 已全部确认）

> 以下原为「需要用户拍板的问题」，现已全部拍板：Q1 选 A（用户明确）；Q2–Q7 按默认值采纳（用户明确「定稿 ①」）。默认值即为定稿值，表格保留作为决策依据与追溯。

| # | 问题 | 默认值 | 理由 |
|---|---|---|---|
| **Q1** | 首个受控能力选哪个？ | **A `paragraph-inspect` 段落体检** | 零新增 core 类、同包可见、零 runner 改动、零新权限面；同时验证「能力分派」与「参数真实改变行为」两个契约命题（§3.1）。 |
| **Q2** | 能力白名单首批范围？ | **恰好 2 个**：`txt-report` + `paragraph-inspect`，不设占位 | 与 v1 严格风格一致，避免灰色死入口；B/C 候选后续增补再评估。 |
| **Q3** | 超时阈值？ | **5 秒软超时**（可调 3–10 s） | 1 MiB/256K 纯 JVM 计算远低于 5 s，属保险丝；过短会误伤慢速 SAF 提供者，过长则取消体验差。 |
| **Q4** | schema 1→2 兼容策略？ | **并存双解析 + `installed_v2` 兼容读 v1**，不原地改 schema 1 | 旧插件零回归、回退边界清晰，且对齐 ③ 的版本事务目标（§4.5）。 |
| **Q5** | 是否接受「先扩 schema 而非引入脚本运行时」？ | **接受** | 这是本契约的地基：当前引擎本就是「数据清单选择宿主原生函数」。引入脚本运行时会同时引爆 ②③④⑤ 并违反零新依赖/离线/本地优先。 |
| **Q6** | 参数化粒度？ | **仅开放 1 个数值阈值** `longParagraphPoints`（100–2000），不开放正则/任意文本 | 守住 `PluginManifest.java:18` 的无正则、无执行字段契约；参数面越小，② 权限边界越稳。 |
| **Q7** | 阈值是否影响 I2 现有「段落体检试用」UI？ | **不影响**：默认 500 与 `ParagraphInspection.java:12` 逐字一致，试用 UI 不读 manifest | 避免两套口径与 I2 回归；清单参数只作用于插件运行路径。 |

---

## 6. 验收口径（若草案定稿，如何证明 ① 已交付）

### 6.1 纯 JVM 单测点（`run-coretests.ps1` 全绿，当前 94 个 *Test.java）

| 断言 | 落点 |
|---|---|
| 既有 `PluginTextReportTest` 10 项继续通过 | `core-tests/PluginTextReportTest.java`（由 `$helpers` 纳入编译） |
| `ParagraphInspection` 阈值重载：默认 500 与现有行为逐字一致 | `core-tests/ParagraphInspectionTest.java` 增断言 |
| 阈值边界 100 / 2000 生效、越界（99/2001/非整数）拒绝 | 同上 |
| 取消不返回部分结果、不清除中断状态 | 同上（已有合作取消断言可扩展） |
| 封闭分派表：白名单内 2 个 capability 正确命中；白名单外 / capability 与 params 不匹配 → 拒绝 | 新增纯 JVM dispatcher 测试；若新 helper 在 app 层，须加入 `run-coretests.ps1:67` 的 `$helpers` |
| schema 2 字段校验（枚举/越界/额外键/重复键） | 纯 JVM 校验函数；`PluginManifest` 本身用 `android.util.JsonReader`，schema 结构仍按真机 UI 验证（`PluginSchemaAndQA.md` 步骤 4） |

### 6.2 真机可观察点

1. 安装 schema 2 `paragraph-inspect` 清单：预览显示来源、ID、用途、真实访问范围（与 `ACCESS_SCOPE` 单真源一致）；取消后仍空；确认安装后「已禁用」，无运行入口。
2. 启用 → 运行同一文档，统计与 I2 试用 UI 一致；结果 dialog 明示只读、不改正文/目录。
3. **声明 `longParagraphPoints=100` 后同一文档的超长段落计数增加**——证明参数真实改变行为（复刻 v1 QA 步骤 3）。
4. 失败路径：取消、1 MiB+1 字节、坏 UTF-8、二进制控制字符 → 各自真实失败文案，不虚报成功，源文件不变。
5. 兼容性：旧 schema 1 插件继续安装/启用/运行；禁用或移除后运行入口消失；重启后启用态保留。
6. 关闭/移除后：核心阅读、书库导入、文本体检仍可用（CORE-00）。

### 6.3 解锁 / 不解锁哪些 UI

| 契约状态 | P1-A（壳层，A 层） | P1-B（发现/市场） | P2-B（权限/生命周期） | P3-B（30 插件/恢复） |
|---|---|---|---|---|
| 仅本草案定稿（① 完成） | 不受影响，继续可用（真实 text-audit） | **不解锁**（仍需 ②④⑤） | **不解锁**（仍需 ②③⑤） | **不解锁**（仍需 ①③④⑤，此时 ① 已满足，剩 ③④⑤） |
| ① + ② 权限边界确认 | 不变 | 仍缺 ④⑤ | 仍缺 ③⑤ | 仍缺 ③④⑤ |
| ① 定稿 + ②③④⑤ 全部交付 | 不变 | 可解封 | 可解封 | 可解封 |

> 关键：① 单独定稿**不直接解封任何 B 层 UI**；它的价值是让 ② 的权限边界有确定对象、让 ③ 的版本清单有确定能力集合、让 P1-B 的市场有真实能力可列。

---

## 7. 结尾判断（回应 team-lead 的收尾问题）

**这份草案定稿后，② 权限边界能否立即开工？——能，且不缺其他硬输入。**

理由：一旦 Q1 选 A，两个 capability 共用**完全相同且固定**的访问边界（SAF 单次选择、UTF-8 TXT/MD ≤1 MiB、不保留授权、不写不传、不上传、不联网），`ACCESS_SCOPE` 单真源无需改。② 需要拍板的只剩一个明确且已给默认值的问题：**是否把「capability + 阈值参数」视为权限声明的一部分**（建议：不视为新权限，仍是宿主固定边界，UI 只显示真实大边界，不做精细勾选项）。因此 ② 可立即独立开工。

但需诚实区分两件事：**② 的工程设计可开工** ≠ **P1-B/P2-B UI 可发布**。按规格 §5.2，P1-B 仍需 ④ 容量与 ⑤ 隔离、P2-B 仍需 ③ 版本事务与 ⑤ 隔离；这些是 AND 关系，不能因为 ①② 完成就提前渲染可点假 UI。

> 本草案只读核对 `main@eb8ec05` 源码与 v4 规格/架构后编写；未改源码、未提交、未构建、未碰设备。所有验收口径均为**待执行**规格，不是已通过记录。候选与推荐均待用户拍板，不是定稿。
