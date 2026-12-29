# NeriPlayer 本地媒体库自动刷新借鉴报告

日期：2026-12-19  
范围：只读研究；未修改 OpenLeaf 产品源码、未构建、未操作设备

## 本轮结论

本轮聚焦 NeriPlayer 的本地音乐扫描和自动刷新，与 OpenLeaf 已有媒体库扫描能力作初步对照。最值得借鉴的是它对扫描状态、用户选择和歌单状态的分离，以及扫描不完整时如何避免误删或重复导入。现有工作区已经有 `MediaLibraryScan`、`MediaLibraryDedup`、`MediaLibraryIdentity` 和媒体库数据库测试等相关实现，因此应先做源码级差异核对；目前证据不足以支持新增第二套扫描状态或直接移植实现。

## 上游版本与证据范围

- GitHub `master` 当前读取到的提交为 `9948ea76422ec1df52d088ffb128cd2785651ccc`，提交时间为 2026-12-18 17:18 UTC，修复共享转场中歌词译文收起时遮挡下一行的问题。
- 最新稳定版为 `NeriPlayer-29bc2168b.12181817`，发布于 2026-12-18 10:34 UTC。Release 汇总 2026-12-06 至 2026-12-18 的 113 个 PR，其中 #975 调整了本地导入与下载曲目的媒体库分工。
- 本报告的主要依据是 `modules/local/.../refresh/LocalLibraryAutoRefresh.kt`、`LocalLibraryRefresher.kt`、`LocalLibraryDiff.kt`、`LocalLibraryRefreshStore.kt`、`LocalLibraryRemover.kt`，以及同目录的 `LocalLibraryAutoRefreshTest`、`LocalLibraryDiffTest`、`LocalLibraryRefresherTest`、`LocalLibraryRefreshStoreTest`。还检查了 `MovedLocalSongsNotice.kt`、`NeteaseLibraryCopies.kt`、`docs/implementation.md` 和 #975 的提交说明。
- `master` 比最新稳定版更新；本轮本地媒体库结论对应 #975 所交付的行为及 `master` 上仍维护的实现。最新提交 #1032 的歌词修复与本地媒体库无关，不应混入本轮借鉴范围。

## 值得借鉴的设计

### 1. 扫描基线记录“看见过什么”，歌单记录“用户保留什么”

NeriPlayer 为每个已授权扫描来源保存文件键及修改时间。手动导入时，先把用户没有勾选的文件写入扫描基线；只有成功写入歌单的选中项才进入完整基线。后续自动扫描只把基线之后出现的新文件加入歌单。这样用户跳过或手动移除的文件不会因为下次全盘扫描而复现。

这条规则比“扫描结果直接覆盖本地歌单”更重要。OpenLeaf 后续核对时，应确认 `MediaLibraryScan` / `MediaLibraryDedup` 是否明确区分“来源中存在”“用户已选择”“已入库”三种状态，以及取消导入、扫描失败和重启后能否保留这条区分。

### 2. 来源、文件身份和删除是一个状态机

刷新记录区分全盘扫描与 SAF 文件夹来源，并保存各来源的文件清单、已见过的存储卷和用户移除过的目录。来源重叠时，任一来源见过的文件都可作为“不是新文件”的证据；不同来源的修改时间仍各自维护。用户移除文件夹后，即使全盘扫描继续看见该目录里的新文件，也不会把它们重新加回；撤销移除或重新添加文件夹后，只恢复对应范围。

删除采用保守判定：来源仍可读、扫描完整、文件状态确认缺失后才移出本地库；目录未挂载、权限不足、Provider 报错或扫描未完成时保留旧记录。对刚消失的文件还会延迟复查，降低标签编辑器临时替换文件造成的误删风险。

### 3. 身份比较不能只靠路径或媒体库编号

NeriPlayer 的扫描差异会结合路径、内容引用、MediaStore 身份和修改时间处理重命名、移动、编号重用及元数据变化。移动文件更新既有条目时保留用户自定义标题、艺人、封面、歌词偏移和手动匹配结果；文件内歌词优先于较早的在线匹配。

可迁移的不是它的具体歌曲字段，而是身份规则的边界测试：同名异目录必须区分；同一文件改名后应保留用户编辑；系统重建媒体索引或重用编号时不能把新文件误认成旧文件。

### 4. 扫描记录与导入结果必须一起考虑取消和失败

手动扫描记录、歌单导入和后台刷新由不同锁协调。导入前先落下“未选中项”的基线；扫描记录写失败时不执行导入，避免未选中项随后被自动导入。选中项若已导入但最后一步记录失败，下轮刷新会依据现有歌单补齐状态。后台变更提交时重新读取当前歌单，避免扫描期间用户的导入或删除被旧快照覆盖。

这不是把多个存储合并成单一数据库事务，而是通过明确提交顺序和可重试记录处理跨存储一致性。OpenLeaf 若已有数据库事务或可恢复导入机制，应优先复用既有机制。

### 5. 迁移时保留旧数据身份，并向用户解释变化

NeriPlayer 将旧“本地文件”入口改为“已下载歌曲”，将手动导入曲目转到文件夹浏览；内部歌单标识和同步/备份命名保持兼容，并在升级后仅针对升级前已有数据提示一次。新安装或迁移后新增的曲目不会误触发迁移通知。已识别出平台来源身份的导入文件，可以在界面和批量下载策略中表现为已有下载，但下载目录里的歌词、封面等附属文件仍按下载管理自己的索引处理。

借鉴前要先确认 OpenLeaf 是否有同类“导入文件 / 应用管理文件”语义冲突；若没有，迁移提示和下载归类不构成当前需求。

## 对 OpenLeaf 的初步映射

初始代码库查询发现以下可复用入口和证据位置：

- 规则与身份：`OpenLeaf/app/src/main/java/org/openleaf/reader/core/MediaLibraryScan.java`、`MediaLibraryDedup.java`、`MediaSessionIdentity.java`、`MediaShadowPolicy.java`。
- 接入：`OpenLeaf/app/src/main/java/org/openleaf/reader/PickerImport.java`、`MainActivity.java`。
- 规则回归覆盖：`OpenLeaf/core-tests/MediaLibraryScanTest.java`、`MediaLibraryDedupTest.java`、`MediaSessionIdentityTest.java`。本轮文件清单检索未找到 `MediaLibraryDatabase.java`、`MediaLibraryIdentity.java` 或 `MediaLibraryDatabaseInstrumentation.java`，所以不把它们列作当前源码落点。
- 项目决策背景：`OpenLeaf/docs/adr/ADR-001-unified-media-library.md`、`OpenLeaf/docs/adr/ADR-003-release-gates-and-baseline-first.md`、`OpenLeaf/DEVELOPMENT_WORKFLOW.md`。

以上是根据文件清单和初始代码库梳理得到的落点，不代表已确认 OpenLeaf 缺少 NeriPlayer 的具体规则。本轮本机正文检索命令多次因 `CreateProcessWithLogonW error 3` 未能启动，因而没有对这些本地实现逐行核对，也不能断言此前报告正文没有提过 NeriPlayer。

## 反证与不应照搬的部分

NeriPlayer 的目标是音乐播放和下载管理，系统媒体库、歌曲标签、在线曲目身份、下载目录、歌词与封面 sidecar 都会影响它的判断。OpenLeaf 的内容类型、文件身份和导入生命周期可能不同。直接复制其“把手动导入从下载列表分离”的交互会改变用户已有的目录认知；直接采用媒体库编号或修改时间也不能保证 SAF、外置卷或内容 URI 的身份语义一致。

因此，优先学习其不变量和失败策略，不照搬 Kotlin/Compose 结构，不以“功能在 NeriPlayer 已实现”作为 OpenLeaf 需要新增功能的证据。

## 下一步三种推进方式

| 方式 | 收益 | 成本与风险 | 适用条件 |
| --- | --- | --- | --- |
| A. 完成 OpenLeaf 源码与测试的逐项差异表 | 找出已具备的规则，避免重复实现；不改变产品行为 | 需要成功读取本地源码和 ADR；无运行风险 | 当前推荐，先建立可信基线 |
| B. 只补一个已证实缺口的 core 回归用例 | 用最小测试把明确的身份或扫描不变量固定下来 | 需要先证明缺口和预期行为；误选场景会固化错误规则 | A 发现明确差异且该行为符合 OpenLeaf 需求时 |
| C. 整体引入来源记录、自动刷新和文件夹移除语义 | 覆盖面更完整，可支持更复杂的本地库生命周期 | 数据迁移、来源授权、删除语义、界面入口及设备验证成本最高 | 产品明确需要这些音乐库式能力时 |

推荐 A。若后续比较发现具体缺口，再按 OpenLeaf 的 core-first 和证据门禁进入 B；只有明确提出相应产品行为后，才评估 C。

## 后续核对清单

1. 对照 `MediaLibraryScan` 与 NeriPlayer `LocalLibraryDiff`：扫描基线是否记录未选中项，是否区分路径、来源身份和修改时间。
2. 对照 `MediaLibraryDedup` 与数据库测试：全盘扫描和文件夹扫描重叠、重名不同路径、移动/重命名、媒体库编号变化时是否满足预期。
3. 对照数据库与 Activity 导入路径：扫描取消、Provider 中断、权限撤销、存储卷卸载时是否保留已有数据；是否存在“半次导入后下轮重复加入”窗口。
4. 若 OpenLeaf 提供用户移除来源或单文件功能，验证更大范围扫描不会把用户明确移除的内容再次加入。
5. 只有在纯逻辑核对通过后，才针对真实 Provider 或生命周期差异安排设备验证；设备测试不得使用个人媒体库。

本轮状态：上游实现和测试已完成只读研究；OpenLeaf 行为映射待本地源码读取恢复后完成；未提出产品代码改动。
