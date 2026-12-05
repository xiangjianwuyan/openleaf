# 0.63 ID 映射修复真机回环复验报告

- 取证人：data01-e2e-qa（独立真机 QA）
- 设备：`<真机序列号>`（25102RKBEC / myron，Android 17 / SDK 37，1200×2608，density 480）
- 被测 HEAD：`4d26bb3bce06b4b0c90c019a2e279af686f4bdfc`，分支 `backup-restore-tests-063`，commit `OpenLeaf 0.63: fix restore id mapping column arguments`，`git status` 干净
- 隔离包：`org.openleaf.reader.backup063fix`（init script `.tools/tmp-build/qa-backup063fix-isolate.gradle`，含 `buildFeatures.buildConfig=true`），BUILD SUCCESSFUL
- 修复点：`LibraryRestore.preflight()` 的 `planIdMap(...,"books"/"folders")` 第三参改为 `"id"`，恢复时按 sha256 复用目标书 id、否则生成新 UUID，进度/锚点/标注/阅读时长/会话按映射迁移
- 红线：未改源码、未提交、未动 `readerqa060`、不装标准包、只用合成夹具、不碰用户真实文件

（增量落盘，后续步骤持续补充）

---

## 一、A 库基线（旧 id）

| 书名 | 旧 id | file | sha256 | 状态 |
|---|---|---|---|---|
| edit-131072 | `44692e4c-397f-490e-ba7b-1afcdccc141e` | 空（SAF 引用） | `90d709e3…aeb8` | progress=3、offset=3772、lineFraction=0.11904762、anchor=`1\|TEXT\|c3JjOjA\|0\|-1\|3772\|3772\|0\|0.11904762\|0`、1 条书签、reading_time 16s |
| manual-gb18030 | `163abbfe-53ef-4c53-ba9b-16ade760aa74` | 空（SAF 引用） | `e5ea2979…9454` | — |
| three-chapters-bom-crlf | `015b187e-6fa1-4147-ace6-030112a2e74a` | 空（SAF 引用） | `d7c46650…9f49` | — |
| 从一页开始（welcome） | `welcome` | welcome.txt | `7b8996d1…ec575` | 内置本地书 |

状态表：books=4、annotations=1、reading_time=1、reading_sessions=1、book_references=3（SAF content:// URI，设备字段）、media_items=4。
快照：`db-snapshots/A-base/`。

## 二、真实 SAF 导出 zip

文件：`roundtrip-063fix.zip`，12592 字节，SHA-256 `0687b28d30f50d688c1137fa69f4d95a7f2c40e6db274f9705d141213d964a6a`（设备/本地一致）。
导出文案：`导出完成，共 20 个条目。`（**无「书文件缺失，已跳过」**）。
FILE 段 4 条（均以旧 id 命名，id 重映射发生在恢复侧）：

| 条目 | 字节 | SHA（zip 内 = manifest = 设备原夹具，三方一致） |
|---|---|---|
| files/welcome.txt | 2368 | `7b8996d1…ec575` |
| files/015b187e-…74a.txt（three-chapters） | 93791 | `d7c46650…9f49` |
| files/163abbfe-…a74.txt（manual-gb18030） | 82 | `e5ea2979…9454` |
| files/44692e4c-…41e.txt（edit-131072） | 131072 | `90d709e3…aeb8` |

16 DATA 段齐全、manifest schemaVersion=6。zip 本体与解压内容留档 `roundtrip-063fix.zip` / `roundtrip-unzip/`。

## 三、空库 B 恢复

卸载重装隔离包得空库（1 本 welcome），导入 `roundtrip-063fix.zip` → 确认框「开始校验并恢复」→ 文案「恢复完成，共 4 本书。」。
B 库 `files/books/` 落盘 4 个文件（按新 id 命名），无「无法阅读」。快照 `db-snapshots/B-restored/`。

## 四、A→B id 映射表（本轮核心）

backup id 均以旧 id 命名；恢复侧按 sha256 命中目标复用、否则生成新 UUID。空库 B 中 3 本 SAF 书生成新 id，welcome 因 sha256 命中内置 welcome 复用原 id。

| 书名 | A 旧 id | B 新 id | 复用/新建 |
|---|---|---|---|
| edit-131072 | `44692e4c-397f-490e-ba7b-1afcdccc141e` | `02a06a9a-d022-442a-99b0-fdd9f0e38390` | 新建 UUID |
| manual-gb18030 | `163abbfe-53ef-4c53-ba9b-16ade760aa74` | `41e41db0-fce7-4fee-a171-d0454cad5b24` | 新建 UUID |
| three-chapters-bom-crlf | `015b187e-6fa1-4147-ace6-030112a2e74a` | `dbb9a7d5-130c-45ba-a758-d04684ac968e` | 新建 UUID |
| 从一页开始 | `welcome` | `welcome` | sha256 命中，复用 |

## 五、数据按新 id 迁移对照（不能用旧 id 直接比）

以 edit-131072 为例（A 库制造了完整状态），核对 B 库按**新 id** `02a06a9a…8390` 的数据：

| 数据项 | A 库（旧 id `44692e4c…141e`） | B 库（新 id `02a06a9a…8390`） | 判定 |
|---|---|---|---|
| 书签 id | `53e0a3f1-d998-411a-9d1e-b6e740c0f4d6` | 同 id，book_id 换成新 id | PASS |
| 书签 anchor | `0\|3772\|3773\|-1\|3772\|5Lmm562-` | 逐字一致 | PASS |
| progress | 3 | 3（键换成新 id） | PASS |
| offset | 3772 | 3772 | PASS |
| lineFraction | 0.11904762 | 0.11904762 | PASS |
| reader_prefs.anchor | `1\|TEXT\|c3JjOjA\|0\|-1\|3772\|3772\|0\|0.11904762\|0` | 逐字一致（键换成新 id） | PASS |
| reading_time | 16s（A 基线，导出时刻涨至 72s） | 72s（备份值，created_at 与 A 一致） | PASS |

17 项 reader_prefs 的关键项（progress/anchor/offset/lineFraction）全部按新 id 正确迁移；annotations 1 条书签 book_id 由旧 id 换成新 id、内容一致；reading_sessions 按新 id 迁移。book_references A=3 → B=0（设备 URI 字段未导出/恢复，正确）。

## 六、4 本书逐本打开与翻页

| # | 书名 | 打开结果 | 翻页 | 截图 |
|---|---|---|---|---|
| 1 | edit-131072 | `1/7`、`全书 3%`、正文 `[MARK-128X]…`（进度按新 id 恢复） | swipe 剩余 16284→15581 | `B-open-1.jpg` |
| 2 | manual-gb18030 | `1/1`、`全书 100%`、正文「手动编码样书…」 | 单章 82B 短文，正文完整 | `B-open-2.jpg` |
| 3 | three-chapters-bom-crlf | `1/5`、正文 `[BOOK] 合成三章长文本…` | 下一章 → `第1章 序章 2/5` | `B-open-3.jpg` |
| 4 | welcome | `1/4`、`全书 1%`、正文 | 下一章 → `第一章 安静的一页 2/4` | `B-open-4.jpg` |

**4/4 全部可读可翻页，无「无法阅读」报错。**

## 七、直接回归

| 回归项 | 结果与文案 | 判定 |
|---|---|---|
| 同库重复恢复 | 「恢复完成，共 4 本书。」书数 4→4 不翻倍；reading_time 由打开书累计的 4 行恢复为备份值 1 行 72s（覆盖而非叠加），未叠加 | PASS |
| corrupt-bad-hash.zip | 「备份校验失败，已中止（未写入任何数据）：…哈希不符」书数 4→4 未污染 | PASS |

## 八、总表

| 项 | 结论 |
|---|---|
| 导出无缺失提示 | PASS（「导出完成，共 20 个条目。」无缺失） |
| zip FILE 段 4 条 + 三方 SHA | PASS |
| 空库恢复 4 本 | PASS |
| id 重映射（3 新 UUID + welcome 复用） | PASS |
| 数据按新 id 迁移（进度/锚点/书签/时长/prefs） | PASS |
| 4 本书可读可翻页 | PASS（4/4） |
| 同库重复恢复幂等 | PASS |
| corrupt-bad-hash 中止未写入 | PASS |

## 九、收尾

| 项目 | 收尾值 |
|---|---|
| screen_off_timeout | 30000（本轮初值 2147483647 超长值，已还原为原始基线 30000） |
| 隔离包 backup063fix | 已 `adb uninstall` → Success |
| 设备包列表 | `readerqa060` + 并发队友的 `focusqa062`（非本轮安装，未触碰）；标准包 `org.openleaf.reader` 未装 |
| 仓库 | HEAD `4d26bb3bce06b4b0c90c019a2e279af686f4bdfc`，`git status` 干净，源码零改动（仅新增证据目录） |
| 夹具 | ol-data01-probe（含 roundtrip-063fix.zip）与 ol-edit01-probe 保留，用户真实文件未碰（选择器滚动时曾经过用户真实 zip 列表，但从未选中/导入） |

证据目录：`deliverables/evidence-backup-063-device/`（REPORT.md、roundtrip-063fix.zip、roundtrip-unzip/、db-snapshots/A-base 与 B-restored、B-restore-result.png、A-state.png、B-open-1..4.jpg）。
