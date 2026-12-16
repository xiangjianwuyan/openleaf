# Local-First Media Library Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为小说、漫画、视频和音乐建立可离线使用的本地索引、统一导入、目录扫描、虚拟分类与元数据搜索，同时保留各类型现有阅读和播放实现。

**Architecture:** 新增统一本地索引，将逻辑媒体条目、物理文件位置、条目与文件的多对多关系、虚拟分类和授权目录策略分开；现有 `books`、音乐库和视频播放/下载实现继续作为各类型消费能力。现有 `media_items(path PRIMARY KEY, ...)` 保留为兼容影子表，旧数据迁移和新写入都通过索引协调器完成；物理文件位置只存一份，因此 CUE 虚拟分轨可共享同一文件记录。SAF URI、授权、位置指纹和设备路径只保存在本机，备份只携带可迁移的媒体元数据、分类和不含设备位置字段的关联占位记录。

**Tech Stack:** Android Java 17 / Kotlin、SQLiteOpenHelper、Storage Access Framework、AndroidX WorkManager、React Native 0.88.2 / TypeScript 6、纯 JVM core tests、Android SDK-only instrumentation。

**Spec:** [`docs/superpowers/specs/2026-12-16-local-first-media-library-design.md`](../specs/2026-12-16-local-first-media-library-design.md)

## Global Constraints

- 计划建议数据库从 v19 升到 v20、备份清单从 v6 升到 v7；这是本地实现的迁移方案，不调整应用版本号，也不改变规格中的产品承诺。
- 当前 `minSdk` 为 26、`targetSdk` 为 35；本计划不调整 Android 版本、应用版本或 ABI。
- 第一阶段只做本地索引、导入、目录扫描、分类、元数据搜索和本地文件位置管理；不做网页、在线来源、全文搜索或任意插件执行。
- 小说、漫画、视频、音乐继续分别呈现在各类型库中；共用导入和全局元数据搜索。
- 阅读/播放进度继续由现有消费器保存；canonical 多位置条目不在首阶段合并不同消费器的进度，同字节重复内容复用现有消费器时自然共用进度。
- 默认只改索引中的分类关系；移动、重命名、删除必须由用户明确针对单个文件位置执行。
- 文件内容编辑沿用现有本地文本编辑路径；第一阶段不增加音频/视频嵌入标签写入器，成功编辑后刷新文件快照与内容指纹。
- 删除文件前显示明确确认；提供方拒绝、授权失效或校验失败时不得报告成功。
- 重复候选不得仅凭文件名自动合并；合并会保留多个位置，分别保留会建立独立条目。
- 原始 SAF URI、持久授权、设备绝对路径和后台任务状态不得写入可迁移备份。
- 备份恢复必须继续读取当前 v4/v5/v6 清单；任何新备份格式升级须保持旧备份可恢复。
- 文件格式沿用当前各类型处理器实际支持的范围；不得把扩展名识别等同于可解码或可播放。
- 授权目录扫描尽力而为并显示最后结果；提供前台手动刷新，不承诺实时发现或精确后台运行时间。
- 所有新增源码文件使用中文文件头注释；每项实质源码变更在交付清单中注明文件及职责。
- 工作区没有 Git 元数据；执行时不写 `git commit` 步骤，不假定 `git diff` 或 Git 回滚可用。日志、夹具和测试输出放入 `build/`；RN bundle 按现有脚本生成到应用配置资源路径，并记录生成前后哈希。

## 方案取舍记录

### 授权目录扫描调度

当前 `AutoImportRunner` 只在应用回到前台时扫描，且已有代码注释明确不承诺真后台监视；产品规格要求在 Android 系统允许范围内尽力扫描，同时保留手动刷新。三个可行实现如下：

| 方案 | 收益 | 成本 | 风险 | 适用条件 |
|---|---|---|---|---|
| A. 仅前台回前台扫描 + 手动刷新 | 不加依赖、耗电最低、行为最容易解释 | 应用长期不打开时不会主动扫描 | 不满足“后台尽力扫描”的产品预期 | 用户明确接受只在打开应用时扫描 |
| **B. WorkManager 周期任务 + 前台/手动共用扫描器** | 系统管理进程恢复与调度；可唯一登记任务；保留手动即时刷新 | 新增依赖、任务状态和互斥逻辑 | 系统可能延后执行；SAF 提供方离线或授权撤回仍会失败 | **符合当前已批准的尽力扫描要求，推荐** |
| C. 精确闹钟或常驻服务 | 可尝试更快触发 | 权限、常驻电量和系统限制成本高 | 不适合非实时媒体索引，且容易形成错误准时预期 | 只有确有精确时效且用户主动启用时 |

按方案 B 实施：WorkManager 的 24 小时周期只是本计划建议的请求间隔，必须唯一登记、无网络约束；Android 可能延后执行。产品界面只展示最后一次扫描状态，不展示承诺时间。首次授权和手动刷新立即走前台扫描器。

### 疑似重复候选判定

| 方案 | 收益 | 成本 | 风险 | 适用条件 |
|---|---|---|---|---|
| A. 文件名/元数据相似即列候选 | 不必读取完整文件 | 规则简单 | 同名不同内容、元数据缺失或错误会产生大量误报 | 数据量小且用户愿意频繁判断 |
| B. 只用完整 SHA-256 相同才列候选 | 相同字节证据强，不会把重编码版本误认为相同文件 | 大视频/音频需要完整读取并耗时耗电 | 漏掉重新编码但语义相同的副本 | 文件内容小且性能成本可忽略 |
| **C. 多信号列候选、用户最终决定** | 文件名/类型/大小/已提取元数据用于缩小候选；可用时以 SHA-256 标示字节完全相同；始终由用户决定合并或分开 | 需要呈现候选证据和取消/待处理状态 | 仍可能出现误报；用户判断负担高于自动处理 | **符合规格“疑似项交由用户选择”，推荐** |

按方案 C 实施：文件名不得单独触发自动合并。候选由媒体类型相同且至少另一项证据相符（文件大小、规范化标题/作者/专辑或已知 SHA-256）产生；列表展示命中的证据。完整哈希只在已有导入校验能复用时计算，或用户主动要求比较时计算，不在后台扫描中无条件读取大型媒体。合并始终是明确用户操作；无候选时直接创建条目，取消则不写入。

### 多位置条目的阅读/播放进度

| 方案 | 收益 | 成本 | 风险 | 适用条件 |
|---|---|---|---|---|
| **A. 进度留在现有消费器记录** | 沿用书籍、音乐和视频现有进度存储，改动和迁移风险最低 | 不同消费器合并到一个逻辑条目时，进度可能不同 | 用户切换文件位置时可能看到不同进度 | **首阶段采用；规格要求本地进度继续工作，但未要求跨消费器合并** |
| B. 进度迁到统一本地条目 | 一个逻辑条目只有一个进度，跨位置切换一致 | 需设计跨类型进度格式，并改动各阅读器/播放器写入路径 | 迁移失败可能丢书签/进度，且现有消费器的粒度不一致 | 未来明确要求跨设备/跨格式统一续播时 |
| C. 双写统一进度与现有消费器 | 旧入口暂时兼容，同时逐步统一 | 需要冲突解决、双写恢复和额外迁移状态 | 两个真源可能分歧，长期维护成本最高 | 只有明确的渐进迁移期限和回退窗口时 |

首阶段按方案 A：同一内容因现有哈希去重而复用同一个消费器记录时自然共享进度；用户把不同消费器记录合并到一个 canonical 条目时，各自进度保留在原消费器记录中，切换位置不自动同步进度。

### 可迁移的架构经验与边界

索引修复借鉴同步客户端的“期望状态 + 幂等 reconcile + 操作日志”做法：书库、音乐库、视频索引和 SAF 不是一个事务，因此新索引由它们逐步重建，文件操作在重启后按 journal 收敛。这个类比不意味着 SAF 提供事件流或事务；每次修复仍必须重新检查授权和真实文件状态。

条目与物理文件分表借鉴数据库规范化：一个原文件可服务多个逻辑曲目，一个逻辑媒体可保留多个位置，避免把 CUE 片段误当作多份物理文件。这个模型不能判断“重新编码后的同一作品”是否应合并；因此该决定保留给用户，并将匹配证据显示出来。

---

## Implementation Map

| File | Responsibility in this plan |
|---|---|
| `app/src/main/java/org/openleaf/reader/LibraryDatabase.java` | 在 v20 一次性创建并迁移统一本地索引和目录策略表；保留旧影子表供兼容调用。 |
| `app/src/main/java/org/openleaf/reader/core/MediaLibraryIdentity.java` | 纯 JVM 稳定条目身份与文件位置键规则。 |
| `app/src/main/java/org/openleaf/reader/core/MediaDirectoryPolicy.java` | 纯 JVM 目录策略、扫描状态和候选处理规则。 |
| `app/src/main/java/org/openleaf/reader/core/MediaDuplicatePolicy.java` | 纯 JVM 疑似重复候选分组与用户选择规则；不改变旧 `MediaLibraryDedup` 的影子表一致性校验职责。 |
| `app/src/main/java/org/openleaf/reader/MediaLibraryRepository.java` | 本地索引、位置、分类和元数据查询的 SQLite 单一入口。 |
| `app/src/main/java/org/openleaf/reader/MediaLibraryIndexer.java` | 从书库、音乐库和视频下载索引幂等建立/修复统一本地索引。 |
| `app/src/main/java/org/openleaf/reader/MediaImportCoordinator.java` | 按现有类型处理器预检、呈现重复候选并提交手动导入或扫描发现项。 |
| `app/src/main/java/org/openleaf/reader/DirectoryScanner.java` | 扩展现有递归 SAF 扫描器，返回各类型受支持候选及扫描错误。 |
| `app/src/main/java/org/openleaf/reader/MediaDirectoryWorker.java` | WorkManager 后台尽力扫描；使用与前台刷新相同的扫描与索引协调器。 |
| `app/src/main/java/org/openleaf/reader/MediaLocationOperations.java` | 通过 SAF 执行选中文件位置的重命名、移动、复制校验和删除，并对齐索引状态。 |
| `app/src/main/java/org/openleaf/reader/MediaLocationOperationJournal.java` | 在 SAF 文件操作前记录意图、操作中记录阶段，并在重启后幂等修复索引和播放器引用。 |
| `app/src/main/java/org/openleaf/reader/LocalTextEditorActivity.java` | 保留既有本地文本编辑流程，并在保存成功后刷新 canonical 文件指纹。 |
| `validation/fixtures/media-import/generate-fixtures.py` | 生成确定性哈希性能夹具；大体积二进制只写入 `build/`。 |
| `app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt` | 提供目录、索引查询、打开条目和文件操作的 RN 桥接入口。 |
| `rn-shell/src/specs/OpenLeafNativeModule.ts` | 声明桥接方法及跨类型搜索结果契约。 |
| `rn-shell/src/screens/ShelfScreen.tsx`、`rn-shell/src/screens/MediaScreen.tsx` | 接入统一导入、类型库入口和全局元数据搜索，不合并各类型消费界面。 |
| `app/src/main/java/org/openleaf/reader/core/BackupManifest.java`、`LibraryBackup.java`、`LibraryRestore.java` | 新媒体元数据段的导出、设备字段剥离、恢复兼容和失效位置提示。 |
| `core-tests/`、`app/src/androidTest/`、`rn-shell/__tests__/` | 覆盖纯规则、数据库/SAF 设备行为和 RN 桥接契约。 |

新表名及职责（七张表均在数据库 v20 的 `onCreate()` 与 v19→v20 `onUpgrade()` 中创建，避免分阶段安装落在同一 schema 版本却缺表）：

- `library_media_items`：每个逻辑内容条目一行，`id` 与文件路径分离；保存类型、展示元数据、内容指纹和 `ACTIVE` / `PENDING_REVIEW` / `DUPLICATE_REVIEW` 生命周期状态。书/漫画可保存 `source_book_id REFERENCES books(id) ON DELETE SET NULL`，与现有阅读条目关联并随备份按 `books.id` 重映射；移除阅读书架记录不会删除仍可访问的 canonical 文件位置或虚拟分类。
- `library_media_files`：每个物理文件位置一行；保存本机 URI、目录相对位置、文件快照、可访问状态及仅本机使用的位置键。URI、位置键和目录相对位置均属设备字段。
- `library_media_item_files`：逻辑条目与物理位置的多对多关系；保存 `CONTENT` / `COVER` / `SUBTITLE` / `LYRICS` / `CUE_SHEET` / `ARCHIVE_ATTACHMENT` 角色及仅本机使用的现有消费器类型/ID。一个 CUE 音轨文件或 CUE 表可关联多个虚拟曲目；文件操作针对唯一物理位置，并显示所有受影响条目。
- `library_media_categories` 与 `library_media_item_categories`：虚拟分类及条目关系，不触碰原始目录。
- `library_media_directories`：用户授权目录、目录级格式过滤、自动入库/待整理策略和最后扫描状态；树 URI 属于设备字段。
- `library_media_operations`：SAF 文件操作的本机恢复日志，保存来源/目标 URI 和阶段状态；整表不得进入备份。

表结构字段与约束：

```text
library_media_items(
  id TEXT PRIMARY KEY, kind TEXT CHECK(book|comic|audio|video),
  source_book_id TEXT REFERENCES books(id) ON DELETE SET NULL,
  title TEXT, creator TEXT, collection TEXT, sha256 TEXT,
  duration_ms INTEGER, cover TEXT, search_key TEXT,
  state TEXT CHECK(ACTIVE|PENDING_REVIEW|DUPLICATE_REVIEW),
  created_at INTEGER, updated_at INTEGER
)
library_media_files(
  id TEXT PRIMARY KEY, uri TEXT NULL, location_key TEXT NULL,
  display_name TEXT, relative_path TEXT NULL, mtime INTEGER,
  size_bytes INTEGER, search_key TEXT,
  state TEXT CHECK(AVAILABLE|NEEDS_RELINK|UNAVAILABLE)
)
library_media_item_files(
  item_id TEXT REFERENCES library_media_items(id) ON DELETE CASCADE,
  file_id TEXT REFERENCES library_media_files(id) ON DELETE RESTRICT,
  role TEXT CHECK(CONTENT|COVER|SUBTITLE|LYRICS|CUE_SHEET|ARCHIVE_ATTACHMENT),
  consumer_kind TEXT NULL, consumer_id TEXT NULL,
  PRIMARY KEY(item_id, file_id, role)
)
library_media_categories(id TEXT PRIMARY KEY, name TEXT, search_key TEXT, created_at INTEGER)
library_media_item_categories(
  item_id TEXT REFERENCES library_media_items(id) ON DELETE CASCADE,
  category_id TEXT REFERENCES library_media_categories(id) ON DELETE CASCADE,
  PRIMARY KEY(item_id, category_id)
)
library_media_directories(
  id TEXT PRIMARY KEY, tree_uri TEXT, strategy TEXT, formats_json TEXT,
  scan_state TEXT, started_at INTEGER, completed_at INTEGER, last_error TEXT
)
library_media_operations(
  id TEXT PRIMARY KEY, location_id TEXT, operation_type TEXT,
  source_uri TEXT, destination_tree_uri TEXT, destination_uri TEXT,
  phase TEXT, error TEXT, created_at INTEGER, updated_at INTEGER
)
```

每张表的实际 DDL 对应上面字段，所有文本非空字段设置 `NOT NULL` 和明确默认值；未知大小存 `-1`，未知修改时间存 `0`。增加 `library_media_items(source_book_id)` 的非空部分唯一索引、`library_media_files(location_key)` 的非空部分唯一索引，以及条目类型、文件/关系反向查找和分类关系索引。`library_media_items.search_key`、`library_media_files.search_key` 和分类 `search_key` 由 repository 使用同一 NFKC + 小写规则写入；查询用转义后的参数化 substring `LIKE`，不宣称 B-tree 能加速前缀通配符搜索。恢复时重新生成这些派生键，不放进备份。目录树 URI、文件 URI/位置键/相对路径、消费器绑定和 operation journal 全部按设备字段处理。

索引条目 ID 使用类型命名空间及不含原文 URI 的消费器稳定键；音频和视频消费器键使用现有不可逆影子键，原始 URI 只用于本机 `location_key` 与设备字段。物理文件行使用随机本机 ID，不将位置指纹作为条目 ID、文件 ID 或可迁移字段。书/漫画条目另保存便携的 `source_book_id`，恢复后先按备份的 book ID 映射更新，再由 indexer 绑定消费器。恢复后位置占位行保留自己的随机 ID，但 URI/位置键为空且状态为 `NEEDS_RELINK`。音乐关系关联现有曲目消费器键（CUE 片段 URI 仅留在设备上，物理文件键先剥离片段）；已下载视频关系关联 `VideoDownloadIndex` 项；普通视频位置由本地索引直接保存，播放仍调用现有 `MediaSourceActivity`。不同数据库无法组成同一 SQLite 事务；索引器和操作 journal 必须幂等，应用启动、扫描恢复和操作恢复时可修复部分完成的双写。

## Task 0: 固定执行基线与工作副本身份

**Files:**

- Read: `DEVELOPMENT_WORKFLOW.md`
- Read: `skills/openleaf-change-intake/SKILL.md`
- Read: `skills/openleaf-core-regression/SKILL.md`
- Read: `skills/openleaf-build-pipeline/SKILL.md`
- Create: `build/local-first-baseline/` outputs only

**Interfaces:**

- 基线登记当前源码文件清单及 SHA-256；该工作副本没有 Git 元数据时不以 Git diff 推断改动。
- 基线结果记录 core、RN、TypeScript 与 Android 构建/单测/Lint 的原始状态，后续只将新增失败与此基线比较。

- [ ] **Step 1: 确认工作副本和执行环境**

检查 `git -C . rev-parse --show-toplevel`；若失败，记录“无 Git 元数据”。记录 `java -version`、`.\gradlew.bat --version`、`node --version` 和 `npm --version`。不安装依赖、不清理现有构建目录、不连接生产包。

在实施调度依赖前，从 AndroidX WorkManager 官方 release notes 核实执行当天最新稳定版及其 `minSdk` 要求，记录确切版本；Gradle 中必须固定该版本，不使用动态范围。

- [ ] **Step 2: 保存输入哈希与基线文件清单**

使用 PowerShell `Get-ChildItem` 只枚举 `app/src/main/java`、`app/src/androidTest`、`core-tests`、`rn-shell`、`validation`、`app/build.gradle`、`gradle.properties` 和锁文件；对源码与配置文件计算 SHA-256，JSON/清单仅写入 `build/local-first-baseline/`。

- [ ] **Step 3: 运行并保存当前自动化基线**

运行 `python validation/run-core-tests.py --output-dir build/local-first-baseline/core`、`npm test`、`npm run typecheck`、`npm run bundle:android`、`.\gradlew.bat :app:assembleDebug -PlocalReaderQa :app:testDebugUnitTest :app:lintDebug`；保留各原始日志和退出码。任何已有失败先分类记录，不在本任务里改产品代码。

## Task 1: 建立索引数据模型与数据库 v20 迁移

**Files:**

- Modify: `app/src/main/java/org/openleaf/reader/LibraryDatabase.java`
- Create: `app/src/main/java/org/openleaf/reader/core/MediaLibraryIdentity.java`
- Create: `core-tests/MediaLibraryIdentityTest.java`
- Create: `app/src/androidTest/java/org/openleaf/reader/MediaLibraryDatabaseInstrumentation.java`
- Modify: `app/src/androidTest/AndroidManifest.xml`

**Interfaces:**

- `MediaLibraryIdentity.itemId(String kind, String consumerId)` 返回带类型命名空间的稳定媒体条目 ID；空值或未知类型不得生成相互碰撞的 ID。
- `MediaLibraryIdentity.locationKey(String canonicalUri)` 返回不含原文 URI 的本机稳定物理位置键；先移除 CUE 虚拟片段，因此多个 CUE 轨可复用同一物理文件行。物理文件行的 `id` 用随机 UUID 生成，恢复时也不依赖 URI。
- `MediaLibraryIdentity.normalizeSearchText(String value)` 返回 NFKC + `Locale.ROOT` 小写的纯 JVM 搜索键，供所有元数据搜索字段共用。
- `LibraryDatabase` 升至 v20；新库创建和旧库升级都创建相同的七张新表及必要索引。`library_media_files.uri` 与 `location_key` 可空，以便恢复后留下待重新关联占位位置。
- 升级只建立新表并保留 `media_items` 旧结构；Task 2 的可重入 indexer 从 `books`、旧影子表、音乐库和视频索引映射已有记录，不在数据库升级事务中打开外部文件或另一个数据库。

- [ ] **Step 1: 为稳定条目 ID 和物理位置键写纯 JVM 失败测试**

在 `MediaLibraryIdentityTest.java` 中覆盖：同一类型和消费器 ID 可重复生成同一条目 ID；不同类型的相同原始 ID 不碰撞；`locationKey` 不包含 URI 原文；同一物理 URI 与其不同 CUE 片段得到同一文件键；空 URI 被拒绝或映射到明确的无效结果；搜索键执行 NFKC 与区域无关小写。条目到文件的两条不同关系由数据库测试验证，不把关系角色混入物理文件键。

- [ ] **Step 2: 运行定向 core 测试确认失败**

Run: `python validation/run-core-tests.py --output-dir build/local-first-core`

Expected: 编译因 `MediaLibraryIdentity` 尚不存在而失败；不要把现有基线失败改记为本任务失败。

- [ ] **Step 3: 实现纯 JVM 身份规则和 v20 表结构**

在 `LibraryDatabase.onCreate()` 与 `onUpgrade()` 共用 `createMediaLibraryTables(db)`；将数据库版本从 19 改为 20。保留旧 `media_items` 表定义与现有旧读写路径，一次创建 `library_media_items`、`library_media_files`、`library_media_item_files`、`library_media_categories`、`library_media_item_categories`、`library_media_directories`、`library_media_operations`。`library_media_files.location_key` 用非空时唯一的本机索引；重建文件 URI、扫描器进度、目录树授权、消费器关联和操作 journal 均为设备字段。关系表的 `consumer_kind` / `consumer_id` 也是设备字段，备份还原后由 indexer 重新绑定。明确外键和级联策略：移除条目只删关系，不删物理文件；物理文件仅在提供方操作成功后标为不可访问或移除。

- [ ] **Step 4: 验证新库和 v19 升级结构**

`MediaLibraryDatabaseInstrumentation` 使用 `SQLiteDatabase.create(null)` 建立内存数据库；分别直接调用真实 helper 的 `onCreate()` 和 `onUpgrade(db, 19, 20)`，对照七张新表及索引的结构，并在升级库预置的旧 `media_items` 行仍存在。该方式不写入 QA 应用或用户数据库。来源数据映射在 Task 2 的 indexer 中验证；在 `app/src/androidTest/AndroidManifest.xml` 注册隔离 instrumentation。

Run: `.\gradlew.bat :app:assembleDebug -PlocalReaderQa :app:testDebugUnitTest`

Expected: Android 编译与单元测试通过；仪器测试类可以被 QA APK 装载。只有显式指定 QA serial 后才执行设备命令。

## Task 2: 建立媒体来源适配器与索引修复路径

**Files:**

- Create: `app/src/main/java/org/openleaf/reader/MediaLibraryRepository.java`
- Create: `app/src/main/java/org/openleaf/reader/MediaLibraryIndexer.java`
- Modify: `app/src/main/java/org/openleaf/reader/BookStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/DeleteBookActivity.java`
- Modify: `app/src/main/java/org/openleaf/reader/LocalMusicStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/VideoDownloadIndex.java`
- Modify: `app/src/main/java/org/openleaf/reader/core/MediaShadowPolicy.java`
- Modify: `core-tests/MediaLibraryIdentityTest.java`
- Modify: `app/src/androidTest/java/org/openleaf/reader/MediaLibraryDatabaseInstrumentation.java`

**Interfaces:**

- `MediaLibraryRepository.upsertItem(String id, String kind, String sourceBookId, String title, String creator, String collection, String sha256, long durationMs, String cover, String state)` 创建或更新逻辑媒体条目；`sourceBookId` 仅供书/漫画使用；`sha256 == null` 表示内容指纹未知，不得据此确认重复。
- `MediaLibraryRepository.upsertFile(Uri uri, String displayName, String relativePath, long mtime, long size, String state)` 幂等创建/更新一个物理文件位置并返回本机 `locationId`；`linkItemFile(String itemId, String locationId, String role, String consumerKind, String consumerId)` 建立条目关系；`setLocationStatus(String locationId, String state)` 只更新该物理位置。
- `MediaLibraryIndexer.ReconcileResult reconcile(Context app)` 幂等对照 `books`、`LocalMusicStore` 和 `VideoDownloadIndex`，补齐缺失的统一本地索引关系；不扫描未授权位置。
- `MediaLibraryIndexer` 输出的消费器类型为 `book`、`comic`、`audio` 或 `video`；打开动作仍通过现有阅读器/播放器完成。
- 现有 `LibraryDatabase.writeMediaItemShadow(...)` 与 `upsertMediaShadow(...)` 作为旧影子表写入口保留，但统一调用或触发新的索引 upsert，不允许各调用方各自构造不同的新表身份。
- CUE 虚拟分轨使用独立条目 ID，并通过两条 `library_media_item_files` 关系引用同一条物理文件记录；更新一个分轨的分类或消费器状态不能改动另一分轨。重命名、移动或删除该共享物理文件时，界面须展示受影响的全部分轨。

- [ ] **Step 1: 为来源映射和重建幂等性补测试**

扩展 `MediaLibraryIdentityTest`，用合成书籍、音轨、下载视频和两个不同位置的同一条目证明：来源 ID 稳定；CUE 分轨可关联同一物理文件；同一条目可有多个物理位置。数据库 reconcile 的幂等性和多对多关系在本任务 Step 4 的 Android instrumentation 中验证。

- [ ] **Step 2: 实现 repository 并迁移已有记录**

从旧 `media_items`、`books`、`LocalMusicStore.listAll()` 和视频下载索引构建 canonical 条目、物理文件和条目/文件关系。书/漫画优先按 `source_book_id` 查找已恢复条目，其次按已存在的物理位置关系查找；均未命中再用 `MediaLibraryIdentity.itemId(kind, consumerId)` 生成 ID。这样从阅读书架移除后再次导入同一原文件会恢复绑定和旧分类，而不会新建重复 canonical item。CUE clip URI 先剥离虚拟片段以归并同一物理文件，再将具体 clip consumer ID 保存在关系行。对于找不到现存授权或实际文件的旧位置，状态记为 `NEEDS_RELINK`；不得猜造可访问路径。跨库写入失败时记录待修复状态并保留来源库内容。

- [ ] **Step 3: 接通原有写入点**

在 `BookStore` 导入/标题写入时更新 canonical 条目和 `source_book_id`。`BookStore.remove()` 若只移除阅读书架记录，不删除仍可访问的外部原文件及 canonical 文件位置；它清空旧消费器绑定并保留条目元数据/分类。之后从 canonical 条目打开该文件时，通过 `MediaImportCoordinator` 重新建立阅读器条目并绑定到原 canonical item。对 `LocalMusicStore.remove/clear` 做同样区分：移除播放列表/曲目消费器绑定不能删除仍存在的原文件位置。`VideoDownloadIndex.unregister` 若对应应用私有下载文件已删除，将位置标为不可访问并保留条目状态。文件路径和 URI 不写入日志或备份数据段。

- [ ] **Step 4: 验证迁移和修复的重入**

用隔离 instrumentation 建立含书籍、音频影子和视频影子的 v19 夹具，运行升级和两次 `reconcile`，断言条目/物理文件/关系数量稳定、书籍原阅读 ID 未变、同一 CUE 文件只有一条物理文件记录、旧影子表字段仍兼容。通过后运行 core runner 和 `:app:testDebugUnitTest`。

## Task 3: 统一手动导入并加入用户控制的重复决策

**Files:**

- Create: `app/src/main/java/org/openleaf/reader/MediaImportCoordinator.java`
- Create: `app/src/main/java/org/openleaf/reader/core/MediaImportPolicy.java`
- Create: `core-tests/MediaImportPolicyTest.java`
- Create: `app/src/main/java/org/openleaf/reader/core/MediaDuplicatePolicy.java`
- Create: `core-tests/MediaDuplicatePolicyTest.java`
- Create: `validation/fixtures/media-import/generate-fixtures.py`
- Create: `validation/fixtures/media-import/README.md`
- Modify: `app/src/main/java/org/openleaf/reader/PickerImport.java`
- Modify: `app/src/main/java/org/openleaf/reader/FolderImportActivity.java`
- Modify: `app/src/main/java/org/openleaf/reader/BookStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/LocalMusicStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/MediaSourceActivity.java`

**Interfaces:**

- `MediaImportPolicy.Kind kindFor(String displayName, String mimeType)` 返回 `BOOK`、`COMIC`、`AUDIO`、`VIDEO` 或 `UNSUPPORTED`。
- `MediaDuplicatePolicy.findCandidates(Incoming incoming, List<Existing> existing)` 按已批准的多信号规则返回候选及命中理由；该纯 JVM 层不执行合并。`Incoming` / `Existing` 字段为 `kind`、`displayName`、`sizeBytes`、`title`、`creator`、`collection`、`sha256` 和本机 `locationKey`；`Existing` 另有 `itemId`。`Candidate` 返回 `itemId` 与 `Set<MatchReason>`，理由为 `SAME_SIZE`、`SIMILAR_METADATA`、`EXACT_SHA256`；同一 `locationKey` 由调用方判为 `ALREADY_INDEXED`，不再提示为重复项。
- `MediaImportCoordinator.Preview preview(Context app, Uri uri, CancellationSignal signal)` 返回 `id`、`kind`、`format`、`displayName`、已知 `sha256`、文件快照及带匹配理由的 `List<DuplicateCandidate>`，不提交最终分类。
- `MediaImportCoordinator.Result commit(Context app, Preview preview, String selectedItemId, DuplicateChoice choice, CancellationSignal signal)` 的 `DuplicateChoice` 为 `CREATE_NEW`、`MERGE_LOCATION`、`KEEP_SEPARATE`、`CANCEL`；合并必须传入用户选中的候选条目 ID。`Preview`、`DuplicateCandidate` 和 `Result` 均为 coordinator 中带明确字段的静态值类型。
- 书籍底层导入增加显式重复处理参数；未经用户选择不得把哈希相同视为“已处理”并静默丢弃位置。

- [ ] **Step 1: 测试格式分流和重复决策**

`MediaImportPolicyTest` 覆盖现有 TXT/MD、EPUB、PDF、MOBI 系列、CBZ/ZIP/CBR/RAR、音乐及视频处理器明确支持的格式；覆盖不支持后缀和 MIME 与后缀冲突。`MediaDuplicatePolicyTest` 覆盖同名不同内容、元数据/大小候选、精确哈希候选、仅名字相同不得自动合并，以及同物理位置重复扫描的幂等规则。

- [ ] **Step 2: 实现预检与重复候选，不修改原导入行为**

复用 `BookStore.importUri` 的持久读取授权、校验和已有哈希流；复用 `LocalMusicLibraryActivity` 的实际音频/CUE 处理和 `LocalMusicStore.extractMetadata`；视频复用 `VideoFolderPolicy.isVideo`、SAF 内容 URI 和现有播放器。保持现有 `.cue` 虚拟分轨与同目录封面关联行为。运行 `python validation/fixtures/media-import/generate-fixtures.py --output build/media-import-fixtures`，使用确定性生成的 1 MiB、64 MiB、512 MiB 样本，在隔离设备记录读取耗时和读取字节数；后台扫描不无条件读取大型文件。按上面的方案 C 展示命中的证据；即使不是精确哈希，用户仍可在明确查看候选后选择合并，系统不得替用户自动合并。

- [ ] **Step 3: 提交显式重复选择**

文件选择和文件夹扫描均经 `MediaImportCoordinator`；对候选弹出来源位置、标题、类型、大小及匹配理由，明确提供“合并到所选条目”“分别保留”和“取消”。合并只新增条目/文件关联；分别保留时对书籍调用绕过去重的显式新条目写入；取消导入不改已有媒体条目。

- [ ] **Step 4: 验证重复选择结果**

core runner 分别验证格式分流和 `MediaDuplicatePolicy`；`MediaLibraryDatabaseInstrumentation` 用两个合成 URI 验证合并后一个条目关联两个物理文件、同一 CUE 文件可被两个条目共享、保留后两个条目各自关联文件、取消无写入。原有 `MediaLibraryDedup` 继续仅验证 `books` 与 `media_items` 的兼容一致性。运行 `:app:testDebugUnitTest` 和 RN 契约测试。

## Task 4: 授权目录策略、增量扫描与系统调度

**Files:**

- Create: `app/src/main/java/org/openleaf/reader/core/MediaDirectoryPolicy.java`
- Create: `core-tests/MediaDirectoryPolicyTest.java`
- Create: `app/src/main/java/org/openleaf/reader/MediaDirectoryWorker.java`
- Modify: `app/build.gradle`
- Modify: `app/src/main/java/org/openleaf/reader/DirectoryScanner.java`
- Modify: `app/src/main/java/org/openleaf/reader/AutoImportRunner.java`
- Modify: `app/src/main/java/org/openleaf/reader/FolderImportActivity.java`
- Modify: `app/src/androidTest/AndroidManifest.xml`
- Modify: `app/src/androidTest/java/org/openleaf/reader/MediaLibraryDatabaseInstrumentation.java`

**Interfaces:**

- `MediaDirectoryPolicy.Action nextAction(MediaDirectoryPolicy.Strategy strategy, MediaDirectoryPolicy.CandidateState candidateState)` 决定 `AUTO_IMPORT`、`PENDING_REVIEW`、`DUPLICATE_REVIEW` 或 `SKIP`；策略为 `AUTO_IMPORT` / `PENDING_REVIEW`，候选状态为 `NEW` / `DUPLICATE` / `ALREADY_INDEXED` / `UNSUPPORTED` / `ERROR`。
- 每个 `library_media_directories` 记录一条持久 SAF 树授权、目录级导入策略、支持格式过滤、上次开始/完成时间和最后错误摘要。
- `MediaLibraryRepository.upsertDirectory(String id, Uri treeUri, Strategy strategy, List<String> formats)` 保存一条授权目录配置；`listDirectories()` 与 `updateDirectoryScanStatus(String id, String state, long startedAt, long completedAt, String error)` 负责读取配置和更新扫描结果。
- `DirectoryScanner.scan(...)` 继续提供取消信号、进度、错误上限和目录深度/条目上限，另返回音频、视频和漫画等现有处理器已支持的候选。
- `MediaDirectoryWorker` 使用唯一 WorkManager periodic work 请求执行尽力扫描；默认请求间隔 24 小时，不设置网络约束；实际时间由系统调度。没有已授权目录时不排队扫描。前台手动刷新立即运行相同扫描器，不等待周期任务。

- [ ] **Step 1: 写入目录策略与状态测试**

测试目录策略：`AUTO_IMPORT + NEW` 自动提交；`PENDING_REVIEW + NEW` 持久保留待整理项；两种策略遇到 `DUPLICATE` 都进入 `DUPLICATE_REVIEW`；`ALREADY_INDEXED`、`UNSUPPORTED` 和 `ERROR` 分别跳过、跳过和保留错误状态；授权撤回或扫描中断不删除已有条目。目录扫描还应把可确认的同目录封面、字幕、歌词、CUE 表和压缩附件作为 `library_media_item_files` 的非播放关系关联到父条目；无法明确父项的附件进入待整理，不因文件名相似自动附加。

- [ ] **Step 2: 增加每目录配置和增量扫描候选**

把当前 `folder_import` 单目录偏好迁入 `library_media_directories`，首次迁移保留原授权与格式设置，并允许后续单独添加目录策略。扩展 `DirectoryScanner` 查询 `COLUMN_LAST_MODIFIED`（provider 未提供时存未知值），识别各类型既有格式；音乐、视频和漫画候选交给既有适配器，不扩展未实现的解码格式。对当前目录扫描到的封面、外挂字幕、歌词、CUE 表和压缩附件，只在已有媒体处理器能可靠判定关系时建立对应的 `library_media_item_files.role` 关系；否则保留为待整理附件。扫描结果只增改候选；本轮不完整时不得据“未发现”删除索引。

- [ ] **Step 3: 加入 WorkManager 与前台刷新共用流程**

在 `app/build.gradle` 增加带 Task 0 已核实固定版本的 `androidx.work:work-runtime`。按唯一任务名登记每日周期扫描；每次启动先确认持久 URI 读取授权，使用 `MediaDirectoryWorker` 调用同一 `MediaImportCoordinator`。保留 `MainActivity`/`RnShellActivity` 回前台刷新和用户可点的手动刷新；两路共享进程互斥与数据库扫描状态，避免重复并行导入。再次执行任务注册必须更新同名请求而不创建重复任务，删除最后一个目录授权时取消周期任务。

- [ ] **Step 4: 将自动入库与待整理接入现有导入页**

`FolderImportActivity` 展示目录级策略、上次扫描状态、手动刷新和可恢复的待整理/重复候选；用户确认后才提交待整理项。授权失效时保留索引并显示重新授权入口；用户删除目录配置时只释放该目录授权，不删除媒体文件。

- [ ] **Step 5: 验证断续扫描和重启恢复**

core runner 验证所有策略组合；隔离 instrumentation 验证持久 URI、Worker 唯一登记、扫描取消后保留已发现候选、授权撤回后状态可见、重新授权后手动刷新恢复。QA 验收记录系统实际运行时间，不能以一次手动刷新代替后台调度证据。

## Task 5: 虚拟分类和单位置 SAF 文件操作

**Files:**

- Create: `app/src/main/java/org/openleaf/reader/MediaLocationOperations.java`
- Create: `app/src/main/java/org/openleaf/reader/MediaLocationOperationJournal.java`
- Create: `app/src/main/java/org/openleaf/reader/core/MediaLocationOperationPolicy.java`
- Create: `core-tests/MediaLocationOperationPolicyTest.java`
- Modify: `app/src/main/java/org/openleaf/reader/LocalTextEditorActivity.java`
- Modify: `app/src/main/java/org/openleaf/reader/BookStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/DeleteBookActivity.java`
- Modify: `app/src/main/java/org/openleaf/reader/LocalMusicStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/VideoDownloadIndex.java`
- Modify: `app/src/main/java/org/openleaf/reader/LocalFilesActivity.java`
- Modify: `app/src/main/java/org/openleaf/reader/MediaLibraryRepository.java`
- Modify: `app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt`
- Modify: `rn-shell/src/specs/OpenLeafNativeModule.ts`
- Modify: `rn-shell/src/screens/ShelfScreen.tsx`
- Modify: `rn-shell/src/screens/MediaScreen.tsx`
- Modify: `rn-shell/__tests__/nativeModuleContract.test.cjs`

**Interfaces:**

- `MediaLocationOperations.OperationResult rename(String locationId, String newName)`、`move(String locationId, String destinationDirectoryId)`、`delete(String locationId)` 每次只针对一个物理位置；结果包含 `succeeded`、`failureCode` 和提供方错误文案。若多个条目共享该文件，确认页显示所有受影响条目。
- `MediaLocationOperations.OperationResult updateContentSnapshot(String locationId, long mtime, long size, String sha256)` 只在既有文本编辑器成功提交原文件后更新该位置快照；失败时保留之前已提交的快照。
- `MediaLocationOperationJournal.begin(...)` 先持久化操作意图，`advance(operationId, phase, newUri, error)` 记录 SAF 结果，`recoverPending(Context app)` 在启动时幂等修复提供方位置、`library_media_files` 和所有关联消费器引用。
- 复制式移动顺序固定为：登记意图 → 复制 → 读取目标并对比 SHA-256 → 把目标 URI 写入 journal → 删除源 → 更新规范索引及所有消费器引用 → 标记 journal 完成；任一前置步骤失败时保留源文件。若源删除失败，尝试删除新副本；清理也失败时保留失败 journal 并在 UI 报出两份文件位置。
- 分类操作只写 `library_media_categories` 及其关联表；它不调用 SAF，也不改变任何 URI 或文件内容。
- `MediaLibraryRepository.listCategories()`、`createCategory(String name)`、`setCategories(String itemId, List<String> categoryIds)` 和 `listMoveDestinations()` 是以上桥接方法使用的数据库入口。
- 删除确认由 RN/native UI 执行；用户取消时不调用 `MediaLocationOperations.delete`。
- Native bridge methods added in this task:

```ts
export interface MediaCategory {
  id: string;
  name: string;
  itemCount: number;
}
export interface MediaOperationResult {
  succeeded: boolean;
  failureCode: string;
  message: string;
}
listMediaCategories(): Promise<MediaCategory[]>;
createMediaCategory(name: string): Promise<string>;
setMediaItemCategories(itemId: string, categoryIds: string[]): Promise<number>;
listMediaMoveDestinations(): Promise<Array<{id: string; displayName: string}>>;
renameMediaLocation(locationId: string, newName: string): Promise<MediaOperationResult>;
moveMediaLocation(locationId: string, destinationDirectoryId: string): Promise<MediaOperationResult>;
deleteMediaLocation(locationId: string): Promise<MediaOperationResult>;
```

- [ ] **Step 1: 覆盖文件操作顺序和拒绝场景**

`MediaLocationOperationPolicyTest` 覆盖复制失败、目标校验失败、源删除失败、目标副本清理失败、提供方拒绝重命名/删除、授权撤回、确认取消、文本编辑提交失败及进程中断后 journal 重放。每种失败都断言源文件仍在或两端状态明确，不允许规范索引先于真实提供方操作标记成功；成功文本编辑则刷新指纹与文件快照。

- [ ] **Step 2: 提取并复用现有 SAF 可靠操作**

SAF 外部文档复用 `LocalFilesActivity` 已有的 `DocumentsContract.renameDocument/deleteDocument` 以及复制后 SHA-256 校验/回滚行为，将单文件位置操作封装到 `MediaLocationOperations`。应用私有下载文件走对应消费器的文件操作分支，不把 `file://` URI 误交给 `ContentResolver`；所有分支都经过 operation journal，并在真实文件操作成功后更新 `library_media_files` 及相关消费器引用。把 `DeleteBookActivity` 的“删除所选原文件”接到同一位置操作服务；“移除书架记录”保持不调用原文件删除操作。不要重写目录剪贴板、批量操作或通用文件浏览器。

保持 `LocalTextEditorActivity` 的现有写入校验和 pending-write 恢复行为；保存成功后刷新对应书籍的 canonical 内容指纹、大小和修改时间。不要让其他媒体类型走文本写入路径。

- [ ] **Step 3: 接通分类与单位置操作入口**

从已选媒体条目菜单提供“加入/移出虚拟分类、重命名、移动、删除位置”；多位置条目明确列出位置，操作确认页显示位置名称、父目录和受影响的关联条目。移动目的地只从用户已授权目录列表选择；若无可用目录，提示先授权目录。删除对话框说明删除的是原文件；失败后刷新 provider 与索引状态。

- [ ] **Step 4: 验证真实 SAF 行为**

运行 RN contract/smoke tests 和 `:app:testDebugUnitTest`。在 `MediaLibraryDatabaseInstrumentation` 使用专用 provider 夹具验证虚拟分类不移动文件、复制式移动校验前不删除源、删除取消无副作用、确认删除后只更新对应物理位置和它的消费器引用、CUE 共享文件显示全部受影响条目、journal 重启恢复；至少另测一个系统 DocumentsUI 提供方的能力差异。

## Task 6: 全局元数据搜索与现有消费器打开

**Files:**

- Modify: `app/src/main/java/org/openleaf/reader/MediaLibraryRepository.java`
- Modify: `app/src/main/java/org/openleaf/reader/MediaLibraryIndexer.java`
- Modify: `app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt`
- Modify: `app/src/main/java/org/openleaf/reader/BookStore.java`
- Modify: `app/src/main/java/org/openleaf/reader/ReaderActivity.java`
- Modify: `rn-shell/src/specs/OpenLeafNativeModule.ts`
- Modify: `rn-shell/src/screens/ShelfScreen.tsx`
- Modify: `rn-shell/src/screens/MediaScreen.tsx`
- Modify: `rn-shell/src/native.ts`
- Modify: `rn-shell/__tests__/nativeModuleContract.test.cjs`
- Modify: `rn-shell/__tests__/smoke.test.cjs`
- Modify: `app/src/androidTest/java/org/openleaf/reader/MediaLibraryDatabaseInstrumentation.java`

**Interfaces:**

- TypeScript result:

```ts
export type LocalMediaKind = 'book' | 'comic' | 'audio' | 'video';
export type LocalMediaState = 'available' | 'needsRelink' | 'pendingReview' | 'unavailable';
export interface LocalMediaResult {
  id: string;
  kind: LocalMediaKind;
  title: string;
  creator: string;
  collection: string;
  displayName: string;
  locationCount: number;
  state: LocalMediaState;
}

export interface LocalMediaPage {
  items: LocalMediaResult[];
  hasMore: boolean;
}

export type MediaOpenStatus = 'opened' | 'needsRelink' | 'notFound' | 'failed';
export interface MediaOpenResult {
  status: MediaOpenStatus;
  message: string;
}

export interface MediaCategory {
  id: string;
  name: string;
  itemCount: number;
}

export interface MediaOperationResult {
  succeeded: boolean;
  failureCode: string;
  message: string;
}
```

- Bridge:

```ts
searchLocalMedia(query: string, kind: LocalMediaKind | 'all', offset?: number, limit?: number): Promise<LocalMediaPage>;
openLocalMedia(itemId: string, locationId?: string): Promise<MediaOpenResult>;
listMediaCategories(): Promise<MediaCategory[]>;
createMediaCategory(name: string): Promise<string>;
setMediaItemCategories(itemId: string, categoryIds: string[]): Promise<number>;
listMediaMoveDestinations(): Promise<Array<{id: string; displayName: string}>>;
renameMediaLocation(locationId: string, newName: string): Promise<MediaOperationResult>;
moveMediaLocation(locationId: string, destinationDirectoryId: string): Promise<MediaOperationResult>;
deleteMediaLocation(locationId: string): Promise<MediaOperationResult>;
```

- Search fields are file/display name, title, creator/author, album/collection, and virtual category names; query is parameterized, normalized by one shared pure-JVM NFKC + `Locale.ROOT` lowercase function, filterable by kind, and contains no network call or body-text scan.
- Search also includes existing `book_tags` labels for books/comics; global virtual categories live in `library_media_categories`.
- `openLocalMedia` 在 Android 侧解析所选物理文件和对应消费器，不向 RN 返回 URI。书/漫画打开关联的 `BookStore` 记录，并可覆盖为用户选中的来源；若消费器记录此前已被移除，则先重新导入所选可访问文件，再明确绑定到既有统一本地条目。音频使用关系中的消费器键（包括 CUE 片段）调用现有播放路径；视频把选中 URI 交给 `MediaSourceActivity`。进度仍由各消费器分别保存；两个不同消费器记录即使合并到一个统一本地条目，首阶段也不合并进度。位置缺失或授权撤回时返回可见的重新关联结果，不静默切换到其他位置。
- `listMediaMoveDestinations` returns only already-authorized directory IDs and display names; SAF tree URIs remain native-only. `moveMediaLocation` accepts one returned directory ID.
- A `needsRelink` result offers the existing manual picker; `MediaImportCoordinator` attaches the selected position to the existing item only after an exact fingerprint match and explicit user choice. If no fingerprint is available, keep it unresolved until the user explicitly confirms an association.

- [ ] **Step 1: Test search filters, paging and offline-only boundaries**

Extend `MediaLibraryDatabaseInstrumentation` with a synthetic four-type fixture; assert each field is searchable, kind filtering is isolated, categories are searchable, inaccessible entries remain findable, offset pages contain no duplicate or missing rows, and no query uses online sources or file body readers. Record query time at 1,000 and 10,000 synthetic rows as a non-gating performance baseline; native query work must run off the UI thread.

- [ ] **Step 2: Add the native bridge contract**

Implement `searchLocalMedia` and `openLocalMedia` in `OpenLeafNativeModule.kt`; declare matching result types and methods in `OpenLeafNativeModule.ts`; wire `native.ts` helpers. Search returns at most 50 results per page by default, clamps caller limits to 1–100, sorts deterministically by `title COLLATE NOCASE` then item ID, and returns only portable display fields and state, never the raw SAF URI. Escape `%`, `_` and the escape character in query input before adding SQL `LIKE` wildcards. Extend `BookStore`/`ReaderActivity` so an optional native-only `locationId` resolves the source URI on the Android side; the reader keeps the existing consumer book ID and does not accept a URI from JavaScript.

- [ ] **Step 3: Connect the UI without merging type libraries**

Keep existing book/comic and media tabs. Make the current book-library search entry expose “全部 / 小说 / 漫画 / 视频 / 音乐” result filters and route selected results to current consumer pages; add “加载更多” using the returned `hasMore`/offset. Keep playback/reader lists and progress owned by their existing screens and stores.

- [ ] **Step 4: Verify bridge and real open routes**

Run:

```powershell
npm test
npm run typecheck
npm run bundle:android
```

Expected: all current and new RN tests pass, TypeScript accepts the native contract, and the Android bundle is generated at the existing configured path. Use `MediaLibraryDatabaseInstrumentation` to open a fixture per type and verify the current reader/player is reached without network access; also open two physical locations linked to one item and one CUE item to prove selected-location routing preserves the intended file/clip.

## Task 7: Portable metadata backup and old-backup restoration

**Files:**

- Modify: `app/src/main/java/org/openleaf/reader/core/BackupManifest.java`
- Modify: `app/src/main/java/org/openleaf/reader/LibraryBackup.java`
- Modify: `app/src/main/java/org/openleaf/reader/LibraryRestore.java`
- Modify: `core-tests/BackupCompatibilityTest.java`
- Modify: `validation/fixtures/backup/BackupFixtureGenerator.java`
- Modify: `validation/fixtures/backup/README.md`
- Modify: `validation/fixtures/backup/MANIFEST.sha256`
- Create: `validation/fixtures/backup/current-v7-valid.zip`
- Modify: `app/src/androidTest/java/org/openleaf/reader/BackupReadbackInstrumentation.java`

**Interfaces:**

- New backup schema is proposed as v7; v4, v5 and v6 remain accepted by `BackupManifest.validateStructure`. The five portable media tables add five DATA sections, so current v7 fixtures contain 21 DATA sections plus the manifest and any selected file entries.
- Portable sections include `ACTIVE` canonical item metadata, file-location stubs, item/file relations and virtual categories; omit pending import rows. For `library_media_files`, export only its opaque row ID, display name and non-sensitive size/mtime metadata; omit URI, local location key, relative path and device access state. For `library_media_item_files`, export only item/file IDs and role; omit device consumer bindings.
- For `library_media_items`, export type, title, creator/collection, available content fingerprint and `source_book_id`; omit `cover` if it is a device cache path/reference. Cover bytes are not copied into the canonical metadata section.
- `library_media_items.source_book_id` may be exported because it references the already-portable `books.id`; restore remaps it through the existing book ID map and adds that field to the restore remapping path. Item IDs and file IDs each get explicit preflight remap maps; `item_id` and `file_id` relation columns use those maps before insertion.
- The `role` column records whether a physical file is primary content or a supported related cover, subtitle, lyrics, CUE sheet or archive attachment; attachment bytes remain external files and are not added to the portable database backup.
- Restore of a file stub without a usable device URI writes `uri = NULL`, `location_key = NULL` and `NEEDS_RELINK`; it preserves item metadata and category relationships and emits a nonfatal user-visible issue. After commit, `MediaLibraryIndexer.reconcile(Context)` rebuilds local consumer bindings and file rows from restored books and any media already present on the device.
- `library_media_directories` and `library_media_operations` are device-only tables and never become DATA sections.
- Legacy `media_items` audio/video ephemeral rows keep their current device-owned filtering semantics; v4-v6 backups are translated through a compatibility adapter without inserting raw URI data.

- [ ] **Step 1: Add v7 synthetic backup compatibility fixtures**

Extend `BackupCompatibilityTest` fixture generation to create a v7 package with canonical metadata, categories, a linked file stub and no device URI/location key; retain the existing synthetic v4/v5/v6 samples and corruption cases. Assert all 21 declared DATA sections are present in the generated current fixture.

- [ ] **Step 2: Implement export redaction and v7 restore mapping**

Add the five portable media tables to `BackupManifest.DATA_SECTIONS` and `LibraryBackup` export order; append device-only fields and `library_media_directories` / `library_media_operations` to the appropriate exclusion lists. Restore in dependency order: items, files, categories, item/files relations, then item/categories relations. In preflight, build and validate media item/file ID maps without writing; in commit, apply those maps and the book ID map before foreign-key insertion. Preserve item/file stub rows with null URI/key and `NEEDS_RELINK`; emit a nonfatal issue for each affected item. Never reconstruct a URI from names, hashes or the local location key.

- [ ] **Step 3: Run compatibility and backup tests**

Run: `python validation/run-core-tests.py --output-dir build/local-first-core`

Expected: v4/v5/v6/v7 valid synthetic structures pass; corrupt JSON, truncation, bad hash and unknown higher versions remain rejected.

- [ ] **Step 4: Verify an isolated backup/restore round trip**

Extend `BackupReadbackInstrumentation` with synthetic media rows. Export and restore in the QA package; verify metadata, categories and source item relationships survive, external locations require relinking, URI strings and directory grants are absent from exported JSON, and pre-feature v6 remains restorable.

## Task 8: Complete regression and device acceptance

**Files:**

- Modify: `core-tests/README.md`
- Modify: `validation/` only if a new deterministic validation command is required
- Create or update: `报告/2026-12-16-本地优先媒体库实施报告.md` only for the execution evidence report; do not create a report during plan-only work.

**Interfaces:**

- The delivery gate reports each approved spec case `L-01` through `L-10` as `PASS`, `FAIL`, `BLOCKED` or `NOT RUN`, with evidence path and exact limitation.
- All device tests use the isolated `org.openleaf.reader.localreaderqa` package and an explicitly selected ADB serial; never clear or modify a personal OpenLeaf library.
- Build and test output remains below `build/`; final evidence is written under `validation/` or `报告/` according to project conventions.

- [ ] **Step 1: Run required automated checks**

```powershell
python validation/run-core-tests.py --output-dir build/local-first-core
npm test
npm run typecheck
npm run bundle:android
.\gradlew.bat :app:assembleDebug -PlocalReaderQa :app:testDebugUnitTest :app:lintDebug
```

Expected: all checks pass; failures are classified and fixed before proceeding to device checks. Preserve logs and machine results under `build/local-first-core/` and the existing build outputs.

- [ ] **Step 2: Run isolated Android file-provider checks**

With the selected QA serial recorded, run the registered SDK-only instrumentation using:

```powershell
adb -s $env:OPENLEAF_QA_SERIAL shell am instrument -w org.openleaf.reader.localreaderqa/org.openleaf.reader.MediaLibraryDatabaseInstrumentation
```

Also run the existing `LocalFilesInstrumentation` and `BackupReadbackInstrumentation` where their fixtures cover the changed path. Verify on the system file provider and one additional provider that grants the required persistable tree permission.

- [ ] **Step 3: Record each acceptance result**

Verify L-01–L-10 from the approved spec: manual import preserves source, per-directory policy and refresh, background best-effort state/revocation, merge versus separate, isolated type libraries and global offline metadata search, virtual category and explicit operations, verified copy-before-delete, deletion confirmation, offline open/search/progress, and backup restoration/relink behavior.

- [ ] **Step 4: Record evidence and limitations**

Create the implementation report under `报告/` with exact command lines, JDK/SDK/Gradle/Node versions, QA serial, APK SHA-256, fixture identifiers, test totals, evidence paths, unsupported provider behavior, background timing observed, and explicit “未发布” status. Do not describe source inspection or a build as device acceptance.

## Spec Coverage Review

| Approved requirement | Plan coverage |
|---|---|
| Unified import for book, comic, video and music, reusing existing readers/players | Tasks 2, 3 and 6 |
| Independent type libraries with shared import and metadata search | Tasks 2 and 6 |
| Multiple file locations, merge or preserve separately | Tasks 1, 2 and 3 |
| Manual import and separately configured auto-import/review directories | Tasks 3 and 4 |
| WorkManager best-effort scan, foreground refresh, revocation/error state | Task 4 |
| Virtual categories and explicit per-location move/rename/delete | Task 5 |
| Offline local search/open/progress | Tasks 2 and 6; L-09 in Task 8 |
| Manual backup/recovery and old format compatibility | Task 7 |
| Web browser, snapshots, online source aggregation as later phase | Explicitly excluded by Global Constraints |
| Safety boundary for user-created source scripts/plugins | No implementation in this first-phase plan; the design spec defers it to phase two |

## Plan Self-Review

- No SQL or bridge method introduced in a later task is missing from the implementation map or interfaces above.
- All file-operation calls target one physical `locationId`; when that physical file backs several logical items (such as CUE tracks), the UI shows every affected item before the user confirms.
- All new external location references are device-only, while portable item metadata and virtual categories are restored independently.
- The legacy path-primary-key `media_items` table remains an explicit compatibility projection, preventing the v20 migration from breaking existing title lookup and v4-v6 restore paths.
- Duplicate books cannot be silently discarded by the existing `BookStore.findByHash` path; explicit `MERGE_LOCATION` and `KEEP_SEPARATE` decisions are tested.
- No browser, source aggregation, online source execution, account, cloud sync, full-text index, or unsupported media decoder has been pulled into phase one.
- Plan-only work does not run builds or product tests. At execution time, use the project `openleaf-core-regression`, `openleaf-build-pipeline`, `openleaf-device-gate`, and `openleaf-evidence-ledger` Skills for the matching stages.
