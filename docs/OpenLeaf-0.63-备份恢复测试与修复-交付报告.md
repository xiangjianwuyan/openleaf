# OpenLeaf 0.63.0｜备份恢复回归测试与 ID 映射修复交付报告

> 分支 `backup-restore-tests-063`（从 0.62 发布提交 `f490ab2` 分叉），最终 HEAD `e5b38d6`，版本 0.63.0 / vc75。
> 本轮目标：把 0.62 真机发现的 SAF 备份失败模式固化成自动化回归，并修复新增测试暴露的恢复 ID 映射缺陷。

## 1. 提交链

| 提交 | 内容 |
|---|---|
| `00c3741` | 备份恢复回归测试：插桩新增 SAF 引用书往返 check；新增 `BackupLegacyShapeTest`（32 checks）；夹具 README 补真实本体核对清单 |
| `add92e5` | SAF 往返失败点加运行时诊断（books.json rows / bookIdMap keys / 按 SHA 查目标库），断言未放宽 |
| `d04812a` | debug manifest 8 个插桩改全限定名——修复 `applicationIdSuffix` 下相对名解析成不存在类的既有问题 |
| `4d26bb3` | **产品缺陷修复**：`LibraryRestore.preflight()` 的 `planIdMap` 第三参由表名改为 `"id"`（books/folders 两处）；补 folder 夹具与 `folderIdMap` 断言 |
| `e5b38d6` | 版本 bump 0.62.0/vc74 → 0.63.0/vc75 |

## 2. 新增测试

### 2.1 插桩 `BackupRoundtripInstrumentation`（第 7 个 check）
- 用 `BulkFixtureProvider.AUTHORITY` + `DocumentsContract.buildDocumentUri()` 造 `content://` SAF 文档，通过 `ContentResolver.openInputStream()` 读字节。
- 在 source 库插入 `books.file=""` + `book_references.source_uri` 的 SAF 引用书（复刻 0.62 失败模式）。
- 断言：导出含 `files/<safBookId>.txt` FILE 段、sha/size 正确、`missingFiles()` 为空、不导出 `data/book_references.json`；恢复后 `books.file` = `<mappedId>.txt`、文件字节/SHA 一致、`BookStore.open()` 实际读回、目标库 `book_references` 为 0。
- 原有 6 个 check 与断言未删未弱化。

### 2.2 core `BackupLegacyShapeTest`（32 checks，纯 JVM）
- v1..v6 结构接受、v0/v7/-1 致命；null/空 path/重复 path/路径穿越/非法 SHA/负 size/非法 part 逐项断言。
- 旧包缺 `data/reader_prefs.json` 结构层不致命。
- `book_references.source_uri` 属设备字段、`books.file` 属 regenerate 字段、`book_references` 属设备表。
- 输出明确声明：`SCOPE: structural contract only; ol037 backup-v6.zip body absent`。

## 3. 测试抓到的真实缺陷

`LibraryRestore.java:113-114` 把 `planIdMap(byte[] payload, String table, String idColumn)` 的第三参传成表名：

```java
planIdMap(buffers.get("data/books.json"), "books", "books")   // 错
planIdMap(buffers.get("data/folders.json"), "folders", "folders") // 错
```

books/folders 行没有名为 `books`/`folders` 的列 → `row.optString(idColumn)` 恒空 → **`bookIdMap` / `folderIdMap` 永远为空**。旧行为回退成"原 id 保留"，所以 0.62 真机回环 PASS 掩盖了它。修复为 `"id"`，影响：恢复时书 id 按设计重新生成（sha256 命中目标已有书则复用），进度/锚点/标注/时长/会话按映射迁移。

## 4. 验证结果

| 层 | 结果 | 证据 |
|---|---|---|
| core 全量 | **84/84 PASS**（原 83 全绿 + 新增 32 checks） | `validation/run-coretests.ps1` |
| 插桩（修复前） | 6 PASS / 第 7 项 FAIL，诊断证实 `bookIdMap.keySet()=[]` | `deliverables/evidence-backup-063/instrumentation.log` |
| 插桩（修复后） | **7/7 PASS**，`bookIdMap.keySet()=[<本地书>, saf-fixture-book]`、`folderIdMap.keySet()=[backup-fixture-folder]`、SAF 书 `<新UUID>.txt` 69B `BookStore.open()` 读回成功 | `deliverables/evidence-backup-063/instrumentation-after-fix.log` |
| 真机 A→B 回环（HEAD `4d26bb3`） | **8/8 PASS** | `deliverables/evidence-backup-063-device/REPORT.md` |

真机关键结果：导出 20 条目无缺失、4 个 FILE 段三方 SHA 一致；空库恢复 4 本、4/4 可读可翻页；id 重映射 3 本新 UUID + `welcome` 按 sha 复用；`edit-131072` 在新 id `02a06a9a…8390` 下书签 id 保持、book_id 换新、anchor 逐字一致、`progress=3`/`offset=3772`/`lineFraction=0.11904762` 全部迁移；`book_references` A=3→B=0（授权未导出）；同库重复恢复不翻倍、时长覆盖不叠加；`corrupt-bad-hash` 中止未写入。

## 5. 发布门禁

- core 84/84、插桩 7/7、真机 8/8，`assembleDebug` BUILD SUCCESSFUL。
- 标准 APK：`deliverables/openleaf-0.63.0-debug.apk`，SHA-256 `9af92f439db41b03751aeef4ee6f7fd5394b96475a8786a3f7245ed831b89ca4`；`aapt` 核实 `org.openleaf.reader` / vc75 / 0.63.0 / minSdk 26 / targetSdk 35。
- 构建环境：仓库路径含非 ASCII，临时把 `android.overridePathCheck=true` 写入 `gradle.properties` 并用仓库外 init script 打开 `buildConfig`；**两者都已还原，未入库**。

## 6. 升级注意（必须写进发布说明）

1. **恢复 ID 语义变更**：0.63 起恢复备份时书 id 会重新生成（sha256 命中目标已有书则复用），不再原样保留。进度、锚点、书签、阅读时长、会话按映射迁移；跨版本恢复后不要按旧 id 直接查库。
2. ol037 历史备份本体仍缺：v4/v5 合成样本只证明结构层接受，**不证明旧备份可恢复**。此项继承 0.62 的残留风险，继续列为下一版 top priority。
3. 本轮真机只用合成夹具，未碰用户真实文件。
4. **【补充：真实 v1 老备份兼容验证，2026-11-27】**：证据 `deliverables/evidence-legacy-v1/`。用户确认找不到 ol037 本体后，不造样本冒充，改用手头两份**真实导出**的 v1 包补证：
   - `qa017-backup.zip`（OpenLeaf/0.17.0，v1，11 DATA + 1 FILE）与 `ol-old-backup.zip`（OpenLeaf/0.11.1，v1，11 DATA + 7 FILE），静态核过 SHA 全部匹配、结构合法。
   - 真机空库恢复：qa017「恢复完成，共 3 本书。」+ 内置 welcome=4；ol-old「恢复完成，共 10 本书。」+ welcome=11；预检均无 fatal。
   - **有 FILE 段的书全部正确落盘可读**：含 19,922,944B 大文件（993 章、可翻页）、epub（EpubActivity 1/2→2/2）、57B 短文、welcome；id 重映射后无错乱。
   - **无 FILE 段的书打不开**：qa017 的 2 本 epub、ol-old 的 3 本（pdf/txt/epub）file 指向不存在文件。根因是老备份本身没打包这些书的文件本体，**不是 0.63 恢复逻辑缺陷**。
   - 回归：同库重复恢复不翻倍；损坏包仍中止未写入。
   - **边界**：只证明 0.11/0.17 的真实 v1 包能被 0.63 恢复且有 FILE 段的本体可读；**不能外推到 ol037 的 v6 本体，ol037 仍 BLOCKED**。发布说明应写"旧版备份中未打包书文件本体的书，恢复后不可读"。

## 7. 收尾

- 隔离包 `backup063` / `backup063fix` 均已卸载；设备剩 `readerqa060` 与历史遗留 `focusqa062`（非本轮安装，未动）；标准包未安装。
- `screen_off_timeout=30000`。
- 分支 `backup-restore-tests-063` 工作区干净。
- **发布说明已收口**：仓库新增 `CHANGELOG.md`、`RELEASE-0.62.0.md`、`RELEASE-0.63.0.md`，三项限制（恢复 ID 语义变更、ol037 未验证、旧备份缺本体的书恢复后不可读）全部写入正式文档。提交 `39d25a8`（`OpenLeaf release notes: 0.62.0 and 0.63.0`）已推到 `origin/main`，remote main 核实为 `39d25a86f792f07ce7ec590a76d43c6fc279030b`，工作区干净。你 22:13 在 GitHub 网页提交的 `432543b Update build.gradle`（`buildFeatures { buildConfig = true }`）被保留，我的发布说明 rebase 到它之后，两者都入库。
- **已推送（用户选「推新分支」）**：`backup-restore-tests-063` → `origin/backup-restore-tests-063`，推送返回 `* [new branch]`；PR 入口：`https://github.com/xiangjianwuyan/openleaf/pull/new/backup-restore-tests-063`。
- **远端 main 已合入 0.63.0**：GitHub main 最新提交为 `a00dc5b Merge pull request #1 from xiangjianwuyan/backup-restore-tests-063`，其历史包含 `e5b38d6`(0.63.0)、`f490ab2`(0.62.0) 及 A 批全部提交。因此本地 `main` 的重复 push 被非快进拒绝，属正确行为。本地 `main` 原停在 `e5b38d6`，后已执行 `git fetch origin main && git merge --ff-only origin/main` 成功快进到 `a00dc5b`，`main...origin/main` 无差异、工作区干净。
