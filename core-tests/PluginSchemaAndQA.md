# 青简 / OpenLeaf 声明式插件 v1

此处只涉及 OpenLeaf Android 应用。入口：「关于 → 应用插件 → 插件源」。插件不共享读者、编辑器、书源或操作系统插件权限。

## 清单契约

UTF-8（允许 BOM），最大 16 KiB。根为一个 JSON 对象，以下 6 字段均必填，禁止重复、额外字段与后续 JSON 文档。字段值类型严格检查：

| 字段 | 类型 | 约束 |
|---|---|---|
| `schema` | JSON 数字 | `1` |
| `id` | 字符串 | 2–4 段小写点分 ID；段以字母开始，包含小写字母、数字、`-`；每段最多 32 字符，整体最多 80；`openleaf.*` 保留给应用内置来源 |
| `name` | 字符串 | 1–48 Unicode 码点，非空白 |
| `description` | 字符串 | 1–180 码点，纯文本 |
| `capability` | 字符串 | 仅 `txt-report` |
| `prefixes` | 字符串数组 | 1–8 个不同字面前缀；每个 1–20 码点，不允许空白开头，不移除尾空格 |

不接受控制字符、双向显示控制符、未成对代理项或隐式执行字段（例如 `script`、`url`、`permissions`、`command`）。文本作为原生纯文字显示，不解析链接或标记。`txt-report` 只能读用户通过 Android 系统选择器本次明确选中的单一 UTF-8 文档（最多 1 MiB）。读取不保存 URI 或 SAF 持久授权；报告不保存、不分享、不上传。报告展示总行数、空行、非换行 Unicode 码点和标题候选计数；首尾换行不制造额外空行，空文档是 0 行。匹配大小写敏感、忽略行首空白、每行最多计一次，报告最多显示每行 80 字符、20 条示例。插件不会改源文件、书库、正文排版或实际章节目录。

外部 JSON 没有签名或代码执行权，来源「本地 JSON」表示用户从 SAF 选择，非认证发布者。内置样例来自应用内部，不读取外部站点；未实现 HTTPS 源或自动更新。文档提供者由系统选择器决定，可自己联网；OpenLeaf 不为插件发送请求。后台读取时会限制结果大小并向提供者请求取消，但无法强制不响应的提供者立即返回。取消后丢弃旧结果，不安装或运行。插件设置独立保存在本机，不在本轮书库备份范围。

## 样例和验收

导入样例：[PluginExample.json](<PluginExample.json>)。合成 UTF-8 文档内容：

```text
# Heading

prose
## Heading
```

1. 进入插件管理。插件源 → 内置目录 → 添加官方样例，检查弹框列出来源、ID、用途和边界；取消后仍空。再次确认安装，出现「已禁用」，不能运行。
2. 点击启用、重启应用，仍启用；点击「运行：选择 TXT / MD」，选上述文档。预期 4 行、1 空行、2 个标题候选（第 1/4 行）。取消选文件不运行。
3. 插件源 → 本地 JSON，选择本样例；预览标记为「本地 JSON」，安装默认禁用。启用并选择同一文档，预期仅第 4 行一个候选。由此确认声明实际改变工具行为，不只是设置展示。
4. 测试重复 `id`、保留 `openleaf.*`、未知字段 `url`、`schema: "1"`、重复字段、空 `prefixes`、大于 16 KiB、坏 UTF-8；均不得安装、不覆盖旧配置。可用 `prefixes:[".*"]` 验证元字符只按字面匹配。
5. 返回管理页依次禁用、重启确认不出现运行入口、移除、重启确认不存在；测试源文件本身不应变化。另用 1 MiB + 1 字节的 UTF-8 文档验证读取拒绝。

核心工具测试可独立以 JDK 17 运行：

```sh
javac --release 17 -encoding UTF-8 -d core-tests/plugin-build app/src/main/java/org/openleaf/reader/PluginTextReport.java core-tests/PluginTextReportTest.java
java -cp core-tests/plugin-build org.openleaf.reader.PluginTextReportTest
```

---

## ② 权限边界真值表（B2-T04 新增）

> **性质：待执行取证规格，不是已通过记录。** 本文只把设计 §5 的机器事实搬入 QA 脚本；所有真机结论均待取证后据实填写，不得写「已验证 / PASS」。
> 来源：《OpenLeaf B 层 · 先决条件②「权限真实可执行边界」工程设计》（定稿 2026-11-28）§5。
> 代码锚点沿用设计文档基线行号（`main@eb8ec05`）；B2-T01..T03 落地后行号可能位移，取证以方法名 / 符号名为准。当前源码事实以本分支 HEAD `0e924ce` 为准。

### 5.1 能力 × 输入来源

| capability | 允许的输入来源 | 是否经 SAF | 是否可声明额外来源 | 依据 |
|---|---|---|---|---|
| `txt-report` | 用户经 SAF 单次选择的单一 `content` Uri → UTF-8 文本 | 是 | 否 | `PluginActivity.java:127-136,144-148`；`PluginManifest.java:18,75` |
| `paragraph-inspect` | 同上（完全相同） | 是 | 否 | ① Q1/Q6；`ACCESS_SCOPE` 单真源不变 |
| 内置 `openleaf.text-audit` | 内置目录清单（安装不需 SAF），**运行仍需 SAF 选文档** | 运行时是 | 否 | `PluginActivity.java:103-108,155-167`；`PluginStore.java:68-69` |

> **本分支现状**：schema2 / `paragraph-inspect` 清单解析属 ① 未落地，`PluginManifest` 无实例 `capability` 字段；当前单一真源为静态 `PluginManifest.CAPABILITY = "txt-report"`（`PluginManifest.java:21`）。上表 `paragraph-inspect` 行是设计事实，待 ① 落地后补验。

### 5.2 边界项 × 代码强制 × 文案（设计 §5.2，17 项；#6 拆为 6a/6b 共 18 行）

| # | 边界项 | 真实限制 | 代码强制？ | 代码锚点 | 对应文案 / 失败分类 |
|---|---|---|---|---|---|
| 1 | 用户主动选择 | 只能来自 `ACTION_OPEN_DOCUMENT` 的 `RESULT_OK` 结果 | ✅ 代码 | `PluginActivity.java:127-136,143` | `ACCESS_SCOPE`「你主动选择的」 |
| 2 | 来源 scheme | 仅 `content://`；`file://`/其他拒绝 | ✅ 代码 | `:145-148` | 失败「必须从系统选择一个文档」/ `INVALID_PARAMS` |
| 3 | 单次授权、不保留 | 仅 `FLAG_GRANT_READ_URI_PERMISSION`，无 persistable；无 `takePersistableUriPermission`；Uri 不写 SP/DB | ✅ 代码 | `:129`；全仓检索无 persist | `ACCESS_SCOPE`「不保留文件授权」 |
| 4 | 单文档 | `data.getData()` 单 Uri，非 `getClipData()` | ✅ 代码 | `:144` | `ACCESS_SCOPE` 单数语义 |
| 5 | 只读 | `openAssetFileDescriptor(uri,"r",signal)` | ✅ 代码 | `:172` | `ACCESS_SCOPE`「不写入」 |
| 6a | 清单大小 | ≤16 KiB（`getDeclaredLength` 预检 + 流式计数） | ✅ 代码 | `:151,174`；`PluginManifest.java:20,38` | `CAPACITY_BOUNDARY`「清单 ≤16 KiB」/ `INPUT_TOO_LARGE` |
| 6b | 文本大小 | ≤1 MiB（预检 + `limit - buffer.size()` 流式计数，**后者才是权威**，因 provider 的 declaredLength 可能为 -1） | ✅ 代码 | `:164,174`；`PluginTextReport.java:16,26-30` | `CAPACITY_BOUNDARY`「文本 ≤1 MiB」/ `INPUT_TOO_LARGE` |
| 7 | 编码 | 严格 UTF-8（允许 BOM），`CodingErrorAction.REPORT` | ✅ 代码 | `PluginTextReport.java:34-41` | `ACCESS_SCOPE`「UTF-8」/ `DECODE_ERROR`（设计目标；本分支实际落 `RUNTIME_ERROR`，见 §5.3） |
| 8 | 非二进制 | 控制字符（除 `\t`）拒绝；结果预览剥离双向/控制符 | ✅ 代码 | `PluginTextReport.java:56,82-87` | `BINARY_CONTENT`（设计目标；本分支实际落 `RUNTIME_ERROR`，见 §5.3）；预览安全 |
| 9 | **文件类型 TXT/MD** | **无扩展名/MIME 门禁**：`setType("*/*")`，实际判据是「可 UTF-8 解码且无二进制控制符」 | ⚠️ **仅文案/约定** | `:129`；`:130` 注释明确「SAF providers may label JSON / Markdown as generic text or binary. Trust the bounded parser, not MIME.」 | `ACCESS_SCOPE`「TXT / MD」= 用户意图约定，**非代码强制** |
| 10 | 禁用/移除后不运行 | 运行前复查 `store.get(runId)` + `enabled` | ✅ 代码 | `:157-161` | `DEFAULT_DISABLED`；失败「插件已禁用或移除，未读取任何文件」/ `RUNTIME_ERROR` |
| 11 | 安装默认禁用 | `enabled=false` | ✅ 代码 | `PluginStore.java:73` | `DEFAULT_DISABLED` |
| 12 | 陈旧结果丢弃 | `signal==current`；`Future.cancel(true)` + `signal.cancel()` | ✅ 代码 | `:214,223-236` | `CANCELLED` / `PROVIDER_UNRESPONSIVE` |
| 13 | 不写源文件/书库/正文 | 纯 JVM 函数仅收 `String`、返回 record；plugin 路径无 FileOutputStream / ContentResolver.insert | ✅ 结构性（无通道） | `PluginTextReport.java`、`ParagraphInspection.java` imports 仅 `java.*` | `capabilityNote()`「不会改动正文/目录/阅读位置」 |
| 14 | 不联网 | plugin 路径无 Http/URL/Socket；清单禁 `url` 字段 | ✅ 结构性 + 清单门禁 | `PluginManifest.java:18,75`；全仓检索无网络调用 | `ACCESS_SCOPE`「不上传」 |
| 15 | 结果不落盘/不分享 | 仅 dialog 呈现；`PluginStore.save()` 只写安装记录 | ✅ 代码 | `:328-357`；`PluginStore.java:100-110` | `capabilityNote()`「结果仅显示在此面板」 |
| 16 | 清单不能提权 | 无 `permissions` 字段；未知字段拒绝 | ✅ 代码 | `PluginManifest.java:18,75` | 无（UI 不呈现权限项） |
| 17 | 文案单一真源 | 3 处调用共享同一常量；能力专属说明按表查 | ✅ 代码 | `PluginScreen.java:31-36,47-64`；`PluginActivity.java:251`；`ExtensionScreen.java:98,100` | L1 + L4 分层 |

> **#9 特别标注（最诚实的边界项）**：文案写「TXT / MD」是给用户看的**用户意图约定**；代码实际接受「任意 ≤1 MiB 的可解码 UTF-8 文档」。SAF Intent 是 `setType("*/*")`（`PluginActivity.java:130-131`），**无扩展名 / MIME 门禁**，真实判据只有「UTF-8 可解码 + 无二进制控制符」。QA 取证时**不得把文案说成代码强制**——这正是规格「显示真实边界」的要求。按设计 §8 Q2 默认不改扩展名门禁（SAF provider 常把 Markdown 标成通用文本 / binary，按 MIME 过滤会误拒合法文档）。取证方法见下方「② 真机取证步骤」第 4 步。

### 5.3 本分支实现与设计目标的差异（如实标注，非缺陷隐瞒）

| 设计项 | 设计目标 | 本分支实际（HEAD `0e924ce`） | 原因 / 后续 |
|---|---|---|---|
| #7 编码 | `DECODE_ERROR` | **当前落 `RUNTIME_ERROR`**：`PluginTextReport.readUtf8()` 坏 UTF-8 抛 `IOException`（`PluginTextReport.java:40`），经 `PluginActivity.executeRead` catch → `classify(e)` 默认落 `RUNTIME_ERROR` | T03 禁改 `PluginTextReport.java`；`PluginBoundary.decodeError()` 工厂已就位，待后续把强制点接上 |
| #8 非二进制 | `BINARY_CONTENT` | **当前落 `RUNTIME_ERROR`**：`PluginTextReport.analyze()` 控制字符抛 `IOException`（`:56`），同上经 `classify` 默认 | 同上；`PluginBoundary.binaryContent()` 工厂已就位 |
| #2 来源 scheme | 失败「必须从系统选择一个文档」 | 显式 `INVALID_PARAMS`，标题 `INVALID_PARAMS`、正文「必须从系统选择一个文档」（`PluginActivity.java:147-150`） | T03 已把 scheme 强制点显式接到 `PluginBoundary.failure(INVALID_PARAMS, ...)` |
| #6a/#6b 大小 | `INPUT_TOO_LARGE` | 显式 `INPUT_TOO_LARGE`，标题 `INPUT_TOO_LARGE`（`PluginActivity.java:179` → `inputTooLarge(limit)`） | T03 已接失败工厂 |
| #10 禁用/移除 | 失败「插件已禁用或移除，未读取任何文件」 | 显式 `RUNTIME_ERROR`（`PluginActivity.java:161-165`） | T03 接 `RUNTIME_ERROR` 工厂（设计 §3.3 兜底类） |
| #12 陈旧结果 | `CANCELLED` / `PROVIDER_UNRESPONSIVE` | 取消显式 `CANCELLED`（静默无弹框，`PluginActivity.java:250`）；取消后成功结果显式 `PROVIDER_UNRESPONSIVE`（`:229`） | T03 已接 |
| L4 能力文案 | 按实例 `capability` 查表 | `capabilityNoteView` 使用静态 `PluginManifest.CAPABILITY`（`PluginActivity.java:275,378`）；`paragraph-inspect` 分支文案在 `PluginBoundary.capabilityNote()` 已就位，但本分支无实例触发 | schema2 属 ①，未落地 |

> 失败对话框标题规则：`PluginActivity.error(BoundaryFailure)` 用 `failure.kind().name()` 作标题（`PluginActivity.java:394`），正文用 `PluginBoundary` 单真源文案；**不靠中文 message 反推分类**。
> 注意：坏 UTF-8 / 二进制控制符经 `classify()` 归为 `runtimeError()`，弹框正文为通用「运行失败」，原始 `IOException` 的详细 message 在该路径被丢弃——这是范围限制的真实表现，取证时如实记录。

### 5.4 做不到、因此不得出现在 UI 的细粒度权限（设计 §5.3 判定准则）

**判定准则**（供后续能力增补复用）——一项细粒度权限只有同时满足 5 条才允许进入契约与 UI：

1. **可命名的数据域**：宿主能用代码精确定义边界（不是「某段文字」这种模糊描述）；
2. **可强制的句柄**：宿主能将该域作为受限对象传入函数，而非把整个文档 / 全库交出去；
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

## ② 真机取证步骤（B2-T04 新增；待执行）

**设备默认**：MuMu 模拟器 `emulator-5554`（用户明确偏好）；真实设备 `74e7d510` **仅在模拟器无法覆盖时使用**（例如需要真实 SAF provider 行为差异时，须记录为何模拟器不足）。

**收尾还原（每次取证结束必须执行）**：先读原值、后还原，并在取证记录中写明「原值 → 还原值」——
- `settings put system screen_off_timeout 30000`（超时还原 30000）；
- `ime set` 还原输入法 `cyime`；
- `font_scale` 还原设备初值（先读后写）；
- TalkBack 还原原值（先记录开关状态再恢复）。

> 以下 8 步均为**待执行规格**；尚未取证，不得写「已验证 / PASS」，结果留待取证后据实填写。

1. 导入 schema2 `paragraph-inspect` 清单：安装确认页显示 `ACCESS_SCOPE` + `CAPACITY_BOUNDARY` + `capabilityNote`，**页面上不存在任何勾选框 / 授权开关**。
   - 本分支替代取证：因 `paragraph-inspect` 清单解析属 ① 未落地，改用内置样例 `openleaf.text-audit` 走同一安装确认页，核对三项文案齐备且**无任何权限勾选项**，并记录「schema2 实例待 ① 落地后补验」。
2. 取消安装 → 仍空；确认安装 → 「已禁用」，无运行入口；启用后重启仍启用（不产生任何「授权」态）。
3. 运行并选文档，核对**失败分类**（弹框**标题即 `kind()`**）：
   - 1 MiB + 1 字节 UTF-8 文档 → 标题 `INPUT_TOO_LARGE`；
   - scheme 非 `content://`（如 `file://`）→ 标题 `INVALID_PARAMS`，正文「必须从系统选择一个文档」；
   - 用户点「取消」→ **静默、无弹框、无授权残留**（`cancelKind = CANCELLED`）；
   - 取消后仍收到陈旧结果（忽略取消的 provider）→ 标题 `PROVIDER_UNRESPONSIVE`；模拟器难覆盖时用真机 `74e7d510` 并说明原因；
   - 坏 UTF-8 / 含二进制控制符 → **当前标题为 `RUNTIME_ERROR`**（范围限制，见 §5.3），**不要写成 `DECODE_ERROR` / `BINARY_CONTENT`**；如实记录「设计目标 DECODE_ERROR / BINARY_CONTENT，本分支因 T03 禁改 `PluginTextReport` 暂落 RUNTIME_ERROR」；
   - 已禁用 / 移除后再运行 → 标题 `RUNTIME_ERROR`，正文「插件已禁用或移除，未读取任何文件」；
   - 全部失败**不虚报成功**。
4. 二次确认 **#9 文案约定**：UI 显示「UTF-8 TXT / MD」（`ACCESS_SCOPE` 与运行按钮「运行：选择 TXT / MD」），但 SAF Intent 是 `setType("*/*")`；选一个 UTF-8 的 `.log` 文档仍可分析，证明「TXT/MD」是**用户意图约定而非代码门禁**；在真值表 / QA 文档如实记录，**不得把文案说成扩展名 / MIME 代码强制**。
5. 权限撤回场景：通过 SAF 选择后立即撤销该文件访问（若模拟器可模拟）→ 后续运行再次要求用户选择，**不出现「已授权」残留态**；同时确认全程**无假勾选 / 假授予态**（`ACCESS_SCOPE` 只有真实大边界文案，无 grant/deny 开关）。
6. 运行期间旋转屏幕 / 切后台 → 不重建多余会话；`signal==current` 丢弃旧结果；不出现「沙箱 / 隔离已具备」字样。
7. 移除插件 → 安装记录删除、源文件不变；核心阅读 / 书库导入 / 文本体检仍可用（CORE-00）。
8. 旧 schema1 `openleaf.text-audit` 全流程回归：安装 / 启用 / 运行 / 结果文案与 0.65.0 一致（`capabilityNote("txt-report")` 逐字沿用，见 `PluginBoundary.java:110`）。

### 失败分类路径速查（本分支实际落点，供取证时逐条对照）

| 触发 | 代码强制点 | 弹框标题（`kind()`） | 正文文案来源 |
|---|---|---|---|
| 1 MiB+1 文档 | `PluginActivity.java:179` `inputTooLarge(limit)` | `INPUT_TOO_LARGE` | `PluginBoundary.inputTooLarge()` |
| scheme 非 content | `PluginActivity.java:147-150` 显式 `INVALID_PARAMS` | `INVALID_PARAMS` | 「必须从系统选择一个文档」 |
| 用户取消 | `PluginActivity.java:250` `cancelled()` | 无（静默） | 无弹框；`cancelKind = CANCELLED` |
| 取消后成功结果 | `PluginActivity.java:229` `providerUnresponsive()` | `PROVIDER_UNRESPONSIVE` | 「提供方未响应取消，已丢弃结果」 |
| 已禁用 / 移除后运行 | `PluginActivity.java:161-165` 显式 `RUNTIME_ERROR` | `RUNTIME_ERROR` | 「插件已禁用或移除，未读取任何文件」 |
| 坏 UTF-8 / 二进制控制符 | `PluginTextReport.java:40,56` 抛 `IOException` → `PluginActivity.java:215` `classify()` | `RUNTIME_ERROR`（范围限制） | 「运行失败」（原始 IOException message 经 classify 丢弃） |
| 其他未知异常 | `PluginActivity.java:215` `classify()` 默认 | `RUNTIME_ERROR` | 「运行失败」 |

### 验收 ID 对齐（与设计 §6 任务表逐项对齐）

| 验收 ID | 来源任务 | B2-T04 文档中的取证 / 核对项 |
|---|---|---|
| `PERM-TRUE` | B2-T01 / T02 / T04 | §5.1–5.2 真值表 17 项齐全、代码锚点齐全；§5.3 差异如实标注；真机第 1、4、5 步确认真实大边界、无假勾选 |
| `PROTO-BOUND` | B2-T02 / T03 / T04 | §5.2 #9 TXT/MD 文案约定标注；真机第 1、4 步确认 UI 显示真实边界且 `CAPACITY_BOUNDARY` / `ACCESS_SCOPE` / `capabilityNote` 单真源呈现 |
| `PERM-NOMORE` | B2-T03 | 真机第 1、5 步确认无 grant/deny 勾选、无「已授权 / 沙箱已启用」残留态；§5.4 细粒度权限判定准则 5 条 + 6 项禁用清单 |
| `CORE-00` | B2-T01 / T04 | 真机第 7 步确认移除插件后核心阅读 / 书库导入 / 文本体检仍可用；原步骤 1–5 保留为既有回归脚本 |
