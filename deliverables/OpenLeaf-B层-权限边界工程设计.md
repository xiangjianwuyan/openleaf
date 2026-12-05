# OpenLeaf B 层 · 先决条件 ②「权限真实可执行边界」工程设计

> 文档性质：**已定稿（2026-11-28），进入实现阶段**。用户拍板「定稿②，派工程师实现 B2-T01 到 T04」。4 个待明确项（§8）按默认推进：Q1 capability+阈值不算权限声明；Q2 TXT/MD 不改扩展名门禁；Q3 接受 CAPACITY_BOUNDARY 扩充文案；Q4 PROVIDER_UNRESPONSIVE 保留为独立类。本文只做只读源码核对 + 设计输出，**未改源码、未提交、未构建、未碰设备**。
>
> **定稿边界**：② 定稿不解锁 P2-B 生命周期 UI（仍缺 ③⑤）；「权限授予 UI」永不进 APK（宿主无法真实执行 finer 限制，不是等 ③⑤ 能解锁的功能）。
>
> 编制：高见远（Gao）·架构师。基线：`main@eb8ec05`，`versionName 0.65.0 / versionCode 77`，工作树干净（已实测）。
>
> 输入：① 定稿（`OpenLeaf-B层-宿主执行契约草案.md` §4.2/§4.6/§5/§6，Q1=`paragraph-inspect`、Q2 白名单 2 个、Q3 5s、Q4 schema2 并存、Q5 不引脚本运行时、Q6 仅 `longParagraphPoints`、Q7 不影响 I2）；v4 架构 §5.2/§6（五项先决条件 AND 关系）。
>
> 默认决策（team-lead 按 ① §3.2/§7 建议推进）：**「capability + 阈值参数」不视为权限声明**，仍是宿主固定边界；UI 只显示真实大边界，**不做精细勾选**。此为默认值，可回退；§8 写清回退影响。

---

## 0. ② 的核心命题与判定结论（先给答案）

规格 §5.2 ② 原文：**宿主能按声明限制数据范围；做不到逐项限制时显示真实更大边界，不用精细勾选制造假控制。**

**判定：当前架构下，宿主能限制的只有「一次、一个、用户主动选择的、UTF-8 可解码的小文本」这一固定大边界；清单无法声明 finer-grained 数据域，宿主也没有能力授予 finer-grained 数据域。因此 ② 的正确交付不是「建一个权限模型」，而是「把真实边界逐段钉死为代码可审计的真值表，并证明不存在越界通道」。**

三条理由：

1. **插件从不接触数据句柄**。清单是纯数据（`PluginManifest.java:18`），唯一的「执行」是宿主调用自己的纯 JVM 函数（`PluginActivity.java:163`）。插件收到的是**已在宿主内存里解码好的 `String`**，不是 Uri、不是 ContentResolver、不是文件句柄。**没有可授权的对象，就没有可勾选的权限。**
2. **加权限模型会制造假控制**。若 UI 出现「本次选中文字」「只读某字段」「连接指定来源」勾选项，宿主必须真的能按勾选限制数据域——当前代码没有任何 selection 句柄、来源注册表或字段投影机制。勾选了也不能生效，正是规格明令禁止的「假控制」。对齐 ① Q5（不引脚本运行时）与零新依赖：**不引入权限模型，只做边界的实现 + 证明 + 呈现。**
3. **② 是「否定式证明」而非「正向功能」**。交付物是一张真值表（§5）+ 一份纯 JVM 断言集（§7.1）+ 一组真机可观察点（§7.2），证明「不存在比文案更宽的实际访问面」。

---

## 1. ② 实现方案

### 1.1 落地方式：固定边界 + 单真源分层 + 不勾选

| 层 | 内容 | 归属 | 是否可变 |
|---|---|---|---|
| **L1 固定边界**（全体 capability 共用） | 来源=SAF 用户单次选择；读模式 `"r"`；清单 ≤16 KiB / 文本 ≤1 MiB；严格 UTF-8（允许 BOM）；无二进制控制符；单文档；不保留授权；不写不传不联网；结果不落盘 | 宿主代码强制 | **不可由清单改变** |
| **L2 能力白名单** | 恰好 2 个：`txt-report` / `paragraph-inspect`（① Q2） | `PluginBoundary.supported()` 封闭枚举 | 只能通过 ① 契约变更增补 |
| **L3 运行参数** | `prefixes`（txt-report）/ `longParagraphPoints`（paragraph-inspect） | 纯 JVM 校验，只影响计算，不影响 L1 | 清单可声明，但断言不越界 |
| **L4 文案分层** | 固定边界文案（`ACCESS_SCOPE`/`CAPACITY_BOUNDARY`，全体共用，单一真源）+ 能力专属说明（`capabilityNote(cap)`，按能力查表，仍单一真源） | `PluginBoundary` 持有字符串 → `PluginScreen` 只负责包成 View | 新增能力时只加一条查表项 |

**关键取舍**：不设 L5「权限层」。清单里不允许出现 `permissions` 字段（延续 `PluginManifest.java:18` 无执行/无权限字段契约、`:75` 未知字段拒绝），因此**清单无法提权**。

### 1.2 为什么不引入权限模型（对齐 ① Q5、零新依赖）

- 权限模型的前提是「宿主能把数据域切成可独立授予的片」。当前插件路径的输入只有一个 SAF Uri → 一个解码后的 `String`；**可切的最小片就是整个文档**，而整个文档正是 L1 已固定的边界。再切一片没有代码载体。
- 引入权限模型必须新增：权限键枚举、授予/撤销存储、UI 勾选组件、越权拒绝路径、失败分类扩展。前三项都是新依赖/新存储语义，直接违反「零新依赖、不动 DB/备份、不动 0.65.0 已发布代码」。
- ① Q5 已定稿「不引脚本运行时」。权限模型是脚本运行时的伴生物（脚本能做什么才需要授什么权）；没有脚本运行时，权限模型就是空壳。

### 1.3 与 ① 的失败分类对齐

② 不新增第 9 类失败。① §4.3 的 8 类即为边界失败全集：`CANCELLED`、`INPUT_TOO_LARGE`、`DECODE_ERROR`、`BINARY_CONTENT`、`INVALID_PARAMS`、`CAPABILITY_UNSUPPORTED`、`RUNTIME_ERROR`、`PROVIDER_UNRESPONSIVE`。② 的职责是**保证每个真实强制点都能产出其中一个确定分类**，而不是让异常裸奔成 `RuntimeException` 或空结果。

### 1.4 0.65.0 语义保护

- 所有改动在 B 层独立分支/新版本进行，**不回改 0.65.0 已发布标签**；
- `PluginStore` 存储格式与 key `installed_v1` 不动（改 key 属 ③）；
- `PluginManifest` schema 1 解析行为不动（schema 2 属 ① 实现）；
- `PluginTextReport`/`ParagraphInspection` 算法与常量不动；
- `ACCESS_SCOPE` 文本**不变**；`CAPACITY_BOUNDARY` 仅因新增 schema2/第二能力而**扩充**（属事实更新，见 §3.2）。

---

## 2. 文件列表（精确路径 + 职责 + 为什么）

> 实测路径更正：任务描述写的 `core/PluginManifest.java`、`core/PluginTextReport.java` 实际在 **`app/src/main/java/org/openleaf/reader/`（根包）**；`ParagraphInspection.java` 在 `core/` 目录但 `package org.openleaf.reader`。派工按本节路径。

### 2.1 ② 本身要做（新增 / 修改）

| 文件 | 动作 | 职责 | 为什么 |
|---|---|---|---|
| `app/src/main/java/org/openleaf/reader/PluginBoundary.java` | **新增**（纯 JVM，仅 `java.*`） | 边界事实单一真源：`FailureKind` 8 类枚举；L1 数值常量（16KiB/1MiB/20/8/20/100–2000/500/5s）；封闭白名单 `supported(capability)`；`resolveThreshold(raw)`；失败工厂 `inputTooLarge()/decodeError()/binaryContent()/invalidParams()/capabilityUnsupported()/cancelled()/providerUnresponsive()/runtimeError()` 与 `classify(Throwable)`；`ACCESS_SCOPE`/`CAPACITY_BOUNDARY`/`DEFAULT_DISABLED`/`capabilityNote(cap)` 字符串单一真源 | ② 的核心交付：让"真实边界"从散落文案变成可单测的机器事实；纯 JVM 使真值表可在 core 门禁中断言 |
| `core-tests/PluginBoundaryTest.java` | **新增**（纯 JVM） | 真值表断言：白名单恰好 2；数值常量与既有类逐项相等；阈值 100/2000 生效、99/2001/非整数拒绝；8 类 `classify` 映射；清单样例不含 `permissions` 字段；`capabilityNote` 两分支文案 | 证明"边界是代码事实"而非文档承诺；runner 按 `*Test.java` 自动纳入 |
| `validation/run-coretests.ps1` | **修改**（1 行） | 在 `:67` 的 `$helpers` 数组加入 `app\src\main\java\org\openleaf\reader\PluginBoundary.java` | `PluginBoundary` 在 app 根包、不在 `core/`，不加则 core 门禁编译不到（现状 `PluginTextReport.java` 正是靠此机制纳入） |
| `app/src/main/java/org/openleaf/reader/PluginScreen.java` | **修改**（小） | `ACCESS_SCOPE`/`CAPACITY_BOUNDARY`/`DEFAULT_DISABLED` 改为引用 `PluginBoundary.*`（**别名，调用方零改动**）；`CAPACITY_BOUNDARY` 扩充 schema2 与两能力边界；新增 `capabilityNoteView(cap)` 用 `PluginBoundary.capabilityNote(cap)` 构造 TextView | 保持文案单一真源并扩展为 L4 分层；`accessCard()`/`boundaryCard()` 实现不变，现有 3 个调用点（`PluginActivity.java:251`、`ExtensionScreen.java:98,100`）零改动 |
| `app/src/main/java/org/openleaf/reader/PluginActivity.java` | **修改**（小） | 安装确认页与结果页改用 `PluginScreen.capabilityNoteView(entry.manifest.capability)`；把 `:145-148`/`:151`/`:158-160`/`:174`/`:176` 等显式失败点接到 `PluginBoundary` 失败工厂；**不新增任何权限 UI/勾选** | 让 8 类失败真实可判别；替换 `:354` 硬编码的 txt-report 专属句，使两能力文案由查表产生 |
| `core-tests/PluginSchemaAndQA.md` | **修改**（补节） | 增加「权限边界真值表」与 ② 真机步骤；保留原 1–5 步不改 | 让 QA 有可复跑的边界取证脚本，与 ① 验收口径衔接 |

### 2.2 ② 只提供约束，留给后续任务做（本设计**不改**）

| 事项 | 归属 | ② 提供的约束 |
|---|---|---|
| schema 2 解析与 `params` 落地 | ① 实现任务 | 禁 `permissions` 字段；参数只走 `PluginBoundary.resolveThreshold`；能力必须命中白名单 |
| `paragraph-inspect` 分派与结果渲染 | ① 实现任务 | 输入必须经 L1 全链路；失败必须落 8 类；结果文案走 `capabilityNote` |
| `installed_v1` → `installed_v2`、更新事务、失败保旧版 | **③** | ② 不碰存储 key；③ 不得借「更新新增权限」引入权限声明 |
| 市场发现、七类入口、固定快捷位 | **P1-B**（需 ②④⑤） | 不得展示可点权限勾选；只显示 `ACCESS_SCOPE` 真实大边界 |
| 更新增量、停用/异常/安全模式/卸载后果可点 UI | **P2-B**（需 ②③⑤） | 不得写「沙箱/隔离已具备」；不得假「拒绝授权」状态 |
| 30 插件压力、插件数据范围备份 | **P3-B**（需 ①③④⑤） | 边界与插件数量无关，压力夹具不得暗示更宽访问面 |

### 2.3 明确不新增 / 不修改

- **不新增**：权限枚举（`permissions` 字段）、授予/撤销存储、权限确认页、勾选组件、`PermissionGrant` 类。
- **不修改**：`PluginStore.java`、`PluginStore.KEY`、`PluginManifest.java` schema 1 行为、`PluginTextReport.java`、`ParagraphInspection.java`、`ReaderActivity`/书库/正文参数、DB/备份、`AndroidManifest.xml`。
- **不触碰**：P1-B/P2-B/P3-B UI（`ACCESS_SCOPE` 之外的任何可点权限控件一律不渲染）。

---

## 3. 数据结构与接口（工程师可直接照此实现）

### 3.1 `PluginBoundary`（纯 JVM，单一真源）

```java
package org.openleaf.reader;

/** B 层②：真实访问边界的机器可读单一真源。纯 JVM，无 Android import、无新依赖。 */
public final class PluginBoundary {
    private PluginBoundary() { }

    /** 与① §4.3 八类失败逐字对齐，不新增第 9 类。 */
    public enum FailureKind {
        CANCELLED, INPUT_TOO_LARGE, DECODE_ERROR, BINARY_CONTENT,
        INVALID_PARAMS, CAPABILITY_UNSUPPORTED, RUNTIME_ERROR, PROVIDER_UNRESPONSIVE
    }

    // L1 固定边界数值（断言与既有类逐项相等，见 §7.1）
    public static final int MANIFEST_MAX_BYTES = 16 * 1024;   // PluginManifest.MAX_BYTES
    public static final int TEXT_MAX_BYTES     = 1024 * 1024; // PluginTextReport.MAX_TEXT_BYTES
    public static final int MAX_PLUGINS        = 20;          // PluginStore.MAX_PLUGINS
    public static final int MAX_PREFIXES       = 8;           // PluginManifest 上限
    public static final int MAX_EXAMPLES       = 20;          // PluginTextReport.MAX_EXAMPLES
    public static final int THRESHOLD_MIN      = 100;
    public static final int THRESHOLD_MAX      = 2000;
    public static final int THRESHOLD_DEFAULT  = 500;         // ParagraphInspection.LONG_PARAGRAPH_POINTS
    public static final long SOFT_TIMEOUT_MS   = 5_000L;      // ① Q3

    /** 与① Q2 对齐的封闭白名单；不设占位值。 */
    public static boolean supported(String capability) {
        return "txt-report".equals(capability) || "paragraph-inspect".equals(capability);
    }

    /** 参数校验：null→默认；越界/非整数由调用方在解析层拦下，这里再断言一次。 */
    public static int resolveThreshold(Integer raw) {
        if (raw == null) return THRESHOLD_DEFAULT;
        if (raw < THRESHOLD_MIN || raw > THRESHOLD_MAX) throw failure(INVALID_PARAMS, "长段落阈值须在 100–2000");
        return raw;
    }

    /** 失败值对象：成功/失败互斥可判别（① §4.4）。 */
    public record BoundaryFailure(FailureKind kind, String message) { }

    public static BoundaryFailure failure(FailureKind kind, String message) { ... }
    public static BoundaryFailure inputTooLarge(long limitBytes) { ... }   // INPUT_TOO_LARGE
    public static BoundaryFailure decodeError() { ... }                     // DECODE_ERROR
    public static BoundaryFailure binaryContent() { ... }                   // BINARY_CONTENT
    public static BoundaryFailure capabilityUnsupported(String cap) { ... } // CAPABILITY_UNSUPPORTED
    public static BoundaryFailure cancelled() { ... }                       // CANCELLED
    public static BoundaryFailure providerUnresponsive() { ... }            // PROVIDER_UNRESPONSIVE

    /** 保守映射：BoundaryFailure→自身 kind；InterruptedException→CANCELLED；其余→RUNTIME_ERROR。
     *  注意：不靠中文 message 反推 DECODE_ERROR/BINARY_CONTENT，那些必须由强制点显式产出。 */
    public static BoundaryFailure classify(Throwable t) { ... }

    // L4 文案单一真源（PluginScreen 以别名引用，调用方零改动）
    public static final String ACCESS_SCOPE =
            "只读你主动选择的 UTF-8 TXT / MD（最多 1 MiB）。不保留文件授权、不写入、不上传。";
    public static final String DEFAULT_DISABLED = "安装默认禁用，需手动启用后才能运行。";
    public static final String CAPACITY_BOUNDARY =
            "清单 ≤16 KiB · 最多 20 个 · schema 1 / schema 2（txt-report / paragraph-inspect）"
            + " · txt-report：标题前缀 1–8、标题候选 ≤20"
            + " · paragraph-inspect：长段落阈值 100–2000（默认 500）、每类示例 ≤12"
            + " · 文本 ≤1 MiB（UTF-8 TXT / MD）";

    /** 能力专属说明：按能力查表，仍单一真源；不得包含任何权限勾选语义。 */
    public static String capabilityNote(String capability) {
        if ("paragraph-inspect".equals(capability))
            return "仅按段落结构做只读体检，示例只显示在此面板；不会改动正文、目录或阅读位置。";
        return "仅按字面前缀匹配，不会改动正文或阅读器目录。结果仅显示在此面板。"; // txt-report，沿用 0.65.0 :354 原文
    }
}
```

### 3.2 `PluginScreen` 别名化（保持单真源，调用方零改动）

```java
static final String ACCESS_SCOPE       = PluginBoundary.ACCESS_SCOPE;        // 文本不变
static final String DEFAULT_DISABLED   = PluginBoundary.DEFAULT_DISABLED;
static final String CAPACITY_BOUNDARY  = PluginBoundary.CAPACITY_BOUNDARY;   // 内容扩充（schema2/第二能力）

/** 能力专属说明 View，供安装确认与结果页共用。 */
static TextView capabilityNoteView(Context c, String capability) {
    return text(c, PluginBoundary.capabilityNote(capability), 13, MUTED);
}
```

`accessCard()` / `boundaryCard()` 实现保持原样（`:47-64`），仍由 `PluginActivity.java:251` 与 `ExtensionScreen.java:98,100` 共用。

### 3.3 失败分类与 ① 8 类的映射（不新增分类）

| ① `FailureKind` | ② 真实触发点（源码锚点） | 产出方式 |
|---|---|---|
| `CANCELLED` | `PluginTextReport.java:25,51` 与 `ParagraphInspection.java:95-99` 的合作取消；`PluginActivity.java:223-236` 用户取消 | `classify(InterruptedException)`→CANCELLED；UI 取消显式 `cancelled()` |
| `INPUT_TOO_LARGE` | `PluginActivity.java:174` `getDeclaredLength() > limit`；`PluginTextReport.java:26-30` 流式计数 | 两处显式 `inputTooLarge(limit)` |
| `DECODE_ERROR` | `PluginTextReport.java:36-41` `CodingErrorAction.REPORT` | 显式 `decodeError()` |
| `BINARY_CONTENT` | `PluginTextReport.java:56` 控制字符拒绝；`ParagraphInspection` 同口径 | 显式 `binaryContent()` |
| `INVALID_PARAMS` | `PluginBoundary.resolveThreshold`；`PluginManifest` 字段/未知字段 | 显式 `invalidParams()` |
| `CAPABILITY_UNSUPPORTED` | `PluginBoundary.supported(...)` 白名单外 | 显式 `capabilityUnsupported(cap)` |
| `RUNTIME_ERROR` | `PluginActivity.java:207-209` `catch (IOException \| RuntimeException)` 兜底 | `classify(t)` 默认 |
| `PROVIDER_UNRESPONSIVE` | `PluginActivity.java:229-231` 远程提供者忽略取消 | 超时/取消后仍收到陈旧结果时显式 `providerUnresponsive()` |

> 设计纪律：**DECODE_ERROR / BINARY_CONTENT 不得靠 message 字符串反推**（`error()` 现在直接显示 `getMessage()`，`:368-372`），必须由强制点显式构造 `BoundaryFailure`——否则文案一改分类就失效。

---

## 4. 时序 / 流程：schema2 `paragraph-inspect` 从安装确认到运行

```mermaid
sequenceDiagram
    actor U as 用户
    participant A as PluginActivity
    participant B as PluginBoundary(纯JVM)
    participant S as PluginScreen
    participant ST as PluginStore
    participant SAF as SAF提供者
    participant W as worker
    participant F as ParagraphInspection(纯JVM)

    rect rgb(238,245,238)
    Note over U,S: ① 安装确认 —— 显示真实大边界，无权限勾选
    U->>A: 插件源 → 本地 JSON / 内置目录
    A->>SAF: ACTION_OPEN_DOCUMENT + CATEGORY_OPENABLE + FLAG_GRANT_READ_URI_PERMISSION (仅 :128-129)
    SAF-->>A: content Uri (单次，非持久授权)
    A->>A: read(uri, MANIFEST_MAX_BYTES=16KiB, signal) (:151,:171-179)
    A->>B: supported(capability) / resolveThreshold(params)
    B-->>A: 命中白名单 + 阈值合法 (或 CAPABILITY_UNSUPPORTED / INVALID_PARAMS)
    A->>S: accessCard() → ACCESS_SCOPE (L1 固定边界，单真源)
    A->>S: capabilityNoteView("paragraph-inspect") (L4 能力专属，单真源)
    A->>S: boundaryCard() → CAPACITY_BOUNDARY (扩充含 schema2)
    A-->>U: 确认安装弹框：【无权限勾选项】+「安装（默认禁用）」
    U->>A: 确认
    A->>ST: install(...) → enabled=false (:73)
    end

    rect rgb(240,243,248)
    Note over U,ST: ② 启用 —— 不产生任何数据授权
    U->>A: 启用
    A->>ST: setEnabled(id,true)
    Note over A,ST: 启用只改安装记录，不授予 Uri/授权；访问面与未启用时相同定义
    end

    rect rgb(248,244,236)
    Note over U,F: ③ 运行 —— L1 逐段强制
    U->>A: 运行 → 选文档
    A->>SAF: ACTION_OPEN_DOCUMENT（再次单选）
    SAF-->>A: content Uri
    A->>A: scheme 必须 SCHEME_CONTENT (:144-148)；data.getData() 单 Uri (非 getClipData)
    A->>ST: get(runId) + enabled 复查 (:157-161)
    A->>A: openAssetFileDescriptor(uri,"r",signal) — 只读模式 (:172)
    A->>A: getDeclaredLength() > 1MiB → INPUT_TOO_LARGE (:174)
    A->>A: readUtf8(stream, 1MiB) 流式计数 + 严格 UTF-8 + BOM (:20-42)
    A->>A: 二进制控制字符 → BINARY_CONTENT；坏 UTF-8 → DECODE_ERROR (:36-41,:56)
    A->>W: worker.submit；5s 软超时 + CancellationSignal
    W->>F: inspect(text, cancelled, threshold)
    F->>F: 周期性检查中断；不返回部分结果 (:95-99)
    F-->>W: Report(counts, examples≤12/类, 偏移只读)
    W->>A: runOnUiThread(finishRead)
    A->>A: signal==current 防陈旧结果 (:214)
    A->>S: capabilityNoteView("paragraph-inspect") + 结果 dialog
    S-->>U: 明确「只读、不改正文/目录/位置、结果不落盘」
    end

    rect rgb(248,238,238)
    Note over U,B: ④ 失败 —— 真实分类，不虚报、不假权限态
    A->>B: failure(kind, message) / classify(Throwable)
    B-->>A: BoundaryFailure ∈ 8 类
    A-->>U: error(title, message) 真实文案 (:368-372)
    Note over A: 不出现「权限被拒绝/已授权/沙箱已启用」等无实现支撑的状态
    end
```

**每一步的「强制 vs 呈现」**：强制发生在 A/B/F（代码）；S 只呈现由 B 提供的字符串；清单不参与强制，只参与选择/参数化。

---

## 5. 真值表（② 的核心交付物）

### 5.1 能力 × 输入来源

| capability | 允许的输入来源 | 是否经 SAF | 是否可声明额外来源 | 依据 |
|---|---|---|---|---|
| `txt-report` | 用户经 SAF 单次选择的单一 `content` Uri → UTF-8 文本 | 是 | 否 | `PluginActivity.java:127-136,144-148`；`PluginManifest.java:18,75` |
| `paragraph-inspect` | 同上（完全相同） | 是 | 否 | ① Q1/Q6；`ACCESS_SCOPE` 单真源不变 |
| 内置 `openleaf.text-audit` | 内置目录清单（安装不需 SAF），**运行仍需 SAF 选文档** | 运行时是 | 否 | `PluginActivity.java:103-108,155-167`；`PluginStore.java:68-69` |

### 5.2 边界项 × 代码强制 × 文案（覆盖两能力）

| # | 边界项 | 真实限制 | 代码强制？ | 代码锚点 | 对应文案 / 失败分类 |
|---|---|---|---|---|---|
| 1 | 用户主动选择 | 只能来自 `ACTION_OPEN_DOCUMENT` 的 `RESULT_OK` 结果 | ✅ 代码 | `PluginActivity.java:127-136,143` | `ACCESS_SCOPE`「你主动选择的」 |
| 2 | 来源 scheme | 仅 `content://`；`file://`/其他拒绝 | ✅ 代码 | `:145-148` | 失败「必须从系统选择一个文档」 |
| 3 | 单次授权、不保留 | 仅 `FLAG_GRANT_READ_URI_PERMISSION`，无 persistable；无 `takePersistableUriPermission`；Uri 不写 SP/DB | ✅ 代码 | `:129`；全仓检索无 persist | `ACCESS_SCOPE`「不保留文件授权」 |
| 4 | 单文档 | `data.getData()` 单 Uri，非 `getClipData()` | ✅ 代码 | `:144` | `ACCESS_SCOPE` 单数语义 |
| 5 | 只读 | `openAssetFileDescriptor(uri,"r",signal)` | ✅ 代码 | `:172` | `ACCESS_SCOPE`「不写入」 |
| 6a | 清单大小 | ≤16 KiB（`getDeclaredLength` 预检 + 流式计数） | ✅ 代码 | `:151,174`；`PluginManifest.java:20,38` | `CAPACITY_BOUNDARY`「清单 ≤16 KiB」/ `INPUT_TOO_LARGE` |
| 6b | 文本大小 | ≤1 MiB（预检 + `limit - buffer.size()` 流式计数，**后者才是权威**，因 provider 的 declaredLength 可能为 -1） | ✅ 代码 | `:164,174`；`PluginTextReport.java:16,26-30` | `CAPACITY_BOUNDARY`「文本 ≤1 MiB」/ `INPUT_TOO_LARGE` |
| 7 | 编码 | 严格 UTF-8（允许 BOM），`CodingErrorAction.REPORT` | ✅ 代码 | `PluginTextReport.java:34-41` | `ACCESS_SCOPE`「UTF-8」/ `DECODE_ERROR` |
| 8 | 非二进制 | 控制字符（除 `\t`）拒绝；结果预览剥离双向/控制符 | ✅ 代码 | `PluginTextReport.java:56,82-87` | `BINARY_CONTENT`；预览安全 |
| 9 | **文件类型 TXT/MD** | **无扩展名/MIME 门禁**：`setType("*/*")`，实际判据是「可 UTF-8 解码且无二进制控制符」 | ⚠️ **仅文案/约定** | `:129`；`:130` 注释明确「SAF providers may label JSON / Markdown as generic text or binary. Trust the bounded parser, not MIME.」 | `ACCESS_SCOPE`「TXT / MD」=用户意图约定，非代码强制 |
| 10 | 禁用/移除后不运行 | 运行前复查 `store.get(runId)` + `enabled` | ✅ 代码 | `:157-161` | `DEFAULT_DISABLED`；失败「插件已禁用或移除，未读取任何文件」 |
| 11 | 安装默认禁用 | `enabled=false` | ✅ 代码 | `PluginStore.java:73` | `DEFAULT_DISABLED` |
| 12 | 陈旧结果丢弃 | `signal==current`；`Future.cancel(true)` + `signal.cancel()` | ✅ 代码 | `:214,223-236` | `CANCELLED` / `PROVIDER_UNRESPONSIVE` |
| 13 | 不写源文件/书库/正文 | 纯 JVM 函数仅收 `String`、返回 record；plugin 路径无 FileOutputStream / ContentResolver.insert | ✅ 结构性（无通道） | `PluginTextReport.java`、`ParagraphInspection.java` imports 仅 `java.*` | `capabilityNote()`「不会改动正文/目录/阅读位置」 |
| 14 | 不联网 | plugin 路径无 Http/URL/Socket；清单禁 `url` 字段 | ✅ 结构性 + 清单门禁 | `PluginManifest.java:18,75`；全仓检索无网络调用 | `ACCESS_SCOPE`「不上传」 |
| 15 | 结果不落盘/不分享 | 仅 dialog 呈现；`PluginStore.save()` 只写安装记录 | ✅ 代码 | `:328-357`；`PluginStore.java:100-110` | `capabilityNote()`「结果仅显示在此面板」 |
| 16 | 清单不能提权 | 无 `permissions` 字段；未知字段拒绝 | ✅ 代码 | `PluginManifest.java:18,75` | 无（UI 不呈现权限项） |
| 17 | 文案单一真源 | 3 处调用共享同一常量；能力专属说明按表查 | ✅ 代码 | `PluginScreen.java:31-36,47-64`；`PluginActivity.java:251`；`ExtensionScreen.java:98,100` | L1 + L4 分层 |

> **最诚实的边界项**：#9。文案写「TXT / MD」是给用户看的意图约定；代码实际接受「任意 ≤1 MiB 的可解码 UTF-8 文档」。② 必须把这点写进真值表，**不得把文案说成代码强制**——这正是规格「显示真实边界」的要求。若要改成扩展名门禁，见 §8 待明确 Q2（默认不改，理由：`PluginActivity.java:130` 已说明 SAF provider 常把 Markdown 标成通用文本/binary，按 MIME 过滤会误拒）。

### 5.3 做不到、因此不得出现在 UI 的细粒度权限（判定准则）

**判定准则**（供后续能力增补复用）——一项细粒度权限只有同时满足 5 条才允许进入契约与 UI：

1. **可命名的数据域**：宿主能用代码精确定义边界（不是"某段文字"这种模糊描述）；
2. **可强制的句柄**：宿主能将该域作为受限对象传入函数，而非把整个文档/全库交出去；
3. **可证伪的拒绝**：越界时有可观测、可单测的拒绝路径，且命中 ① 8 类之一；
4. **无旁路**：不存在 Uri 缓存、全局状态、网络等绕过通道；
5. **文案与实现同源**：UI 权限文字由同一份代码常量生成。

| 候选细粒度权限 | 不满足哪几条 | 结论 |
|---|---|---|
| 「读取本次选中的文字」 | 1/2/3 — 插件路径只有 SAF Uri→全文 `String`，无 selection 句柄；`ReaderActivity` 的选区是临时 UI 状态，未暴露给插件函数 | ❌ 不得出现 |
| 「只读某一字段 / 某几行」 | 1/2 — 输入是无结构纯文本；`Report` 由宿主定义，插件不能声明输出投影 | ❌ 不得出现 |
| 「连接指定来源 / 指定网站」 | 2/4 — 插件路径无网络 API、无来源注册表，清单禁 `url` | ❌ 不得出现 |
| 「写入标注 / 想法 / 书库」 | 2/3 — 无写通道；且违反 ① §4.6 第 4 条 | ❌ 不得出现 |
| 「后台持续读取」 | 2/4 — 每次运行一个 worker task，`onDestroy` 即 `shutdownNow`（`:90-95`） | ❌ 不得出现 |
| 「沙箱已启用 / 进程隔离已具备」 | 5 — 纯 JVM 同进程函数调用，无进程隔离实现 | ❌ 不得出现（连文案都禁止） |

---

## 6. 任务分解（有序、可派工程师）

| 任务号 | 目标文件 | 内容 | 验收 ID | 依赖 | 体量 | 可测性 | 回退边界 |
|---|---|---|---|---|---|---|---|
| **B2-T01** | `PluginBoundary.java`（新）、`PluginBoundaryTest.java`（新）、`run-coretests.ps1`（改） | 8 类枚举 + L1 常量 + 封闭白名单 + `resolveThreshold` + 失败工厂/classify + L4 文案单一真源；补 `$helpers`；真值表纯 JVM 断言 | `PERM-TRUE`、`CORE-00` | 无（基于 ① 定稿） | 中 | **纯 JVM 全测** | 仅新增文件 + 1 行 runner；移除即回到 0.65.0 行为 |
| **B2-T02** | `PluginScreen.java`（改） | 三类常量别名化到 `PluginBoundary`；`CAPACITY_BOUNDARY` 扩充 schema2/两能力；新增 `capabilityNoteView`。`accessCard`/`boundaryCard` 与 3 个调用点零改动 | `PROTO-BOUND`、`PERM-TRUE` | B2-T01 | 小 | 真机呈现 + 常量别名单测 | 文案层独立回退；`ACCESS_SCOPE` 文本不变保证旧断言不破 |
| **B2-T03** | `PluginActivity.java`（改） | 安装确认/结果页接入 `capabilityNoteView`；`:145-174` 各强制点接失败工厂；替换 `:354` 硬编码句。**不新增任何权限 UI** | `PROTO-BOUND`、`PERM-NOMORE` | B2-T01、B2-T02 | 小–中 | 失败分类纯 JVM 测 + 真机失败路径 | 只改文案来源与异常分类，不改读取/分析语义 |
| **B2-T04** | `PluginSchemaAndQA.md`（改） | 补「权限边界真值表」章节与 ② 真机步骤（§7.2）；保留原步骤 1–5 | `PERM-TRUE`、`PROTO-BOUND` | B2-T01..T03 | 小 | 文档 + 真机取证 | 纯文档，独立回退 |

**依赖图**：

```mermaid
graph LR
    ONE[① 定稿契约] --> B2T01[B2-T01 PluginBoundary 纯JVM真值表]
    B2T01 --> B2T02[B2-T02 文案单真源分层]
    B2T01 --> B2T03[B2-T03 强制点接失败分类]
    B2T02 --> B2T03
    B2T01 --> B2T04[B2-T04 QA 真值表与真机步骤]
    B2T02 --> B2T04
    B2T03 --> B2T04
    B2T04 --> DONE[② 定稿]
    DONE -.仍缺 ③⑤.-> P2B[P2-B 生命周期 UI 阻塞]
    classDef block fill:#fdecea,stroke:#c62828;
    class P2B block;
```

> 全部任务**不触碰 P1-B/P2-B/P3-B UI**，不新增权限勾选；B2-T01 可立即开工，B2-T02/T03 可并行于对方之外的 ① 实现任务。

---

## 7. 验收口径

### 7.1 纯 JVM 断言点（`run-coretests.ps1` 全绿）

| 断言 | 落点 |
|---|---|
| `supported()` 对 `txt-report`/`paragraph-inspect` 返回 true；其余（含 `""`/`null`/`permissions`）返回 false | `PluginBoundaryTest` |
| 数值常量与既有类逐项相等：`MANIFEST_MAX_BYTES==PluginManifest.MAX_BYTES`、`TEXT_MAX_BYTES==PluginTextReport.MAX_TEXT_BYTES`、`MAX_PLUGINS==PluginStore.MAX_PLUGINS`、`THRESHOLD_DEFAULT==ParagraphInspection.LONG_PARAGRAPH_POINTS`、`MAX_EXAMPLES==PluginTextReport.MAX_EXAMPLES` | `PluginBoundaryTest`（防止两套真源漂移） |
| `resolveThreshold(null)=500`、100/2000 通过、99/2001/负数拒绝 | `PluginBoundaryTest` |
| 8 类 `FailureKind` 齐备且 `classify()` 映射：`InterruptedException→CANCELLED`、未知 `RuntimeException→RUNTIME_ERROR`、`BoundaryFailure→自身 kind` | `PluginBoundaryTest` |
| `CAPACITY_BOUNDARY` 同时包含 `schema 2`、`paragraph-inspect`、`≤16 KiB`、`≤1 MiB`；`ACCESS_SCOPE` 与 0.65.0 逐字一致 | `PluginBoundaryTest` |
| `capabilityNote("txt-report")` 与 `PluginActivity.java:354` 原文逐字一致；`capabilityNote("paragraph-inspect")` 含「只读体检/不改动正文/仅显示此面板」 | `PluginBoundaryTest` |
| 两能力样例清单字符串不含 `permissions`/`script`/`url`/`command` 字段 | `PluginBoundaryTest` |
| 全量既有 94 个 `*Test.java` 不回归（含 `PluginTextReportTest`、`ParagraphInspectionTest`） | `run-coretests.ps1` |

### 7.2 真机可观察点

**设备默认：MuMu 模拟器 `emulator-5554`（用户明确偏好）；真实设备 `<真机序列号>` 仅在模拟器无法覆盖时使用**（如需要真实 SAF provider 行为差异时才上真机，并记录为何模拟器不足）。

1. 导入 schema2 `paragraph-inspect` 清单：安装确认页显示 `ACCESS_SCOPE` + `CAPACITY_BOUNDARY` + `capabilityNote`，**页面上不存在任何勾选框/授权开关**。
2. 取消安装 → 仍空；确认安装 → 「已禁用」，无运行入口；启用后重启仍启用（不产生任何"授权"态）。
3. 运行并选择 1 MiB+1 字节文档 → 真实 `INPUT_TOO_LARGE` 文案；坏 UTF-8 → `DECODE_ERROR`；含二进制控制符 → `BINARY_CONTENT`；取消 → `CANCELLED`，**均不虚报成功**。
4. 二次确认 **#9 文案约定**：选一个 UTF-8 的 `.log` 文档仍可分析（证明"TXT/MD"是用户意图约定而非代码门禁），并在真值表/QA 文档如实记录。
5. 权限撤回场景：通过 SAF 选择后立即撤销该文件访问（若模拟器可模拟）→ 后续运行再次要求用户选择，**不出现"已授权"残留态**。
6. 运行期间旋转屏幕/切后台 → 不重建多余会话；`signal==current` 丢弃旧结果；不出现"沙箱/隔离已具备"字样。
7. 移除插件 → 安装记录删除、源文件不变；核心阅读/书库导入/文本体检仍可用（CORE-00）。
8. 旧 schema1 `openleaf.text-audit` 全流程回归：安装/启用/运行/结果文案与 0.65.0 一致（`capabilityNote("txt-report")` 逐字沿用）。

### 7.3 解锁 / 不解锁

| 项 | 状态 |
|---|---|
| P1-A 壳层（`EXT-MIGRATE`） | 不受影响；本设计复用其 `ExtensionScreen` 调用点 |
| P2-B「权限呈现 UI」 | **不解锁**：静态边界文案属 A 层已实现；可点生命周期 UI 仍受 ③⑤ 阻塞（见结尾判断） |
| P1-B / P3-B | 不受影响；仍分别缺 ④⑤ / ①③④⑤ |
| ② 自身（`PERM-TRUE`/`PERM-NOMORE`） | 由 B2-T01..T04 交付后可验收 |

---

## 8. 待明确（只列真正需拍板；默认值已给）

| # | 问题 | 默认值（可回退） | 回退/改动影响 |
|---|---|---|---|
| **Q1** | 「capability + `longParagraphPoints` 阈值」是否视为权限声明？ | **默认：否，属运行参数**，不扩大访问面（§0、§1.1） | 若改为「是权限声明」：① `PluginManifest` 需加 `permissions` 字段，破坏 `PluginManifest.java:18` 无权限字段契约与 `:75` 未知字段拒绝；② 文案需按权限拆分，`ACCESS_SCOPE` 单真源裂开；③ 8 类失败要加 `PERMISSION_DENIED` 第 9 类，① §4.3/§4.4 协议要改；④ UI 必须渲染 grant/deny，但宿主**无法真实执行 finer 限制** → 直接踩规格「假控制」红线；⑤ 关联 ③ 的「更新新增权限」事务。**强烈建议保持默认** |
| **Q2** | 「TXT / MD」是否要改成代码强制的扩展名/MIME 门禁？ | **默认：不改**，保留文案约定，真实判据是 UTF-8 + 无二进制控制符（§5.2 #9） | 若改为强制：与 `PluginActivity.java:130` 的既定判断冲突（SAF provider 常把 Markdown 标为通用文本/binary，按 MIME 过滤会误拒合法文档）；且改变 0.65.0 行为，需要重新取证；② 的 `DECODE_ERROR`/`BINARY_CONTENT` 分类不变但会新增 `UNSUPPORTED_TYPE`，突破 ① 8 类 |
| **Q3** | 扩充后的 `CAPACITY_BOUNDARY` 文案是否接受（特别是把 schema2、两能力、阈值 100–2000 都写出来）？ | **默认接受** §3.1 的文案；长文本在 `boundaryCard` 内自然换行，不新增长文案组件 | 若要求精简：可只写「schema 1/2 · 两能力 · 文本 ≤1 MiB」，具体阈值移入 `capabilityNote`；仍保持单真源 |
| **Q4** | `PROVIDER_UNRESPONSIVE` 是否保留为独立失败类（而非并入 `CANCELLED`）？ | **默认保留独立**，文案「提供方未响应取消，已丢弃结果」 | 并入则 ① 8 类变 7 类，需改 ① 契约；保留则 QA 需一条"忽略取消的 provider"夹具（模拟器难以覆盖时用真机 `<真机序列号>`） |

> 设备选择（MuMu `emulator-5554` 优先、真机 `<真机序列号>` 兜底）为用户已明确指令，已写入 §7.2，不作为待明确项。

---

## 9. 共享知识（工程师必须遵守）

1. **清单永不持句柄**：插件只拿到宿主内存里的 `String`；不得新增把 Uri/ContentResolver/DB/SP 传给插件函数的接口。
2. **L1 边界不可由清单改变**：任何清单字段试图改来源/大小/编码/单次性/授权持久化 → 安装期拒绝（`PluginManifest.java:75` 未知字段拒绝是既有防线）。
3. **失败必须分类**：每个强制点显式产出 ① 8 类之一；不得靠中文 message 反推分类；不得把失败当空成功结果渲染。
4. **文案单一真源**：`ACCESS_SCOPE`/`CAPACITY_BOUNDARY`/`DEFAULT_DISABLED`/`capabilityNote()` 全在 `PluginBoundary`；`PluginScreen` 只做别名与 View 构造；**禁止在 Activity/ExtensionScreen 复制任何边界文案**。
5. **不做精细勾选**：不渲染 grant/deny 开关、权限列表、"沙箱已启用"字样；UI 只显示真实大边界。
6. **真值表即文档**：§5 的每一行都必须有代码锚点；新增能力时必须先更新真值表与判定准则（§5.3 五条），再写 UI。
7. **AND 关系不放宽**：② 定稿 ≠ P2-B 解封；③⑤ 未交付前不得发布可点生命周期 UI（规格 §5.2）。
8. **0.65.0 语义保护**：不改 `PluginStore` 格式/key、不改 schema1 行为、不改 `ACCESS_SCOPE` 文本、不动 DB/备份/正文参数。

---

## 10. 结尾判断

**② 定稿后，P2-B「权限呈现 UI」是否可解封？——不可解封，仍缺 ③⑤。**

分三层说清：

1. **静态边界文案不需要 P2-B**：`ACCESS_SCOPE`/`CAPACITY_BOUNDARY`/`capabilityNote` 属 A 层呈现（`PluginScreen` + `ExtensionScreen`），B2-T02/T03 即可交付，**不必等 P2-B**。
2. **"权限授予 UI" 永远不该解封**：② 已证明宿主无法真实执行 finer 数据域限制，grant/deny 勾选必然是假控制（规格 §5.2 明禁）。这不是"等 ③⑤ 就能做"的功能，而是**永不进入 APK** 的形态。
3. **P2-B 的可点生命周期 UI 仍被 ③⑤ 阻塞**：规格 §5.2 依赖关系为 `②③⑤ → P2-B`，② 只是其中之一。缺 ③（安装/更新原子性、更新失败保旧版、迁移失败停启 + 可导出副本）就无法呈现「更新新增权限/保留当前版本/下次启动生效」；缺 ⑤（进程模型、故障超时、诊断脱敏、安全模式启停与逐个恢复）就无法呈现「运行异常/连续异常/安全模式/故障不影响核心」。**②③ 齐了也不够，⑤ 仍是硬门槛。**

> 本设计只读核对 `main@eb8ec05` 源码与 ① 定稿/v4 架构后编写；未改源码、未提交、未构建、未碰设备。所有验收口径均为**待执行**规格，不是已通过记录。B2-T01..T04 为待派工任务，不是已完成记录。
