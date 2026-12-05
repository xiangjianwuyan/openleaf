# DATA-1 修复针对性真机复验报告

- 取证人：data01-e2e-qa（独立真机 QA）
- 设备：`<真机序列号>`（25102RKBEC / myron，Android 17 / SDK 37，1200×2608，density 480）
- 被测 HEAD：`2ef87ba1b915d2f41d1085930794983e1881015e`（commit `OpenLeaf DATA-1: include SAF-referenced book bytes in portable backup`），`git status` 干净
- 隔离包：`org.openleaf.reader.data062fix`（init script `.tools/tmp-build/qa-data062fix-isolate.gradle`，含 `buildFeatures.buildConfig=true`），BUILD SUCCESSFUL
- 取证时间：2026-11-27 17:43–19:32
- 红线：未改源码、未提交、未装标准包、未动 `readerqa060`、只用合成夹具、未碰用户真实 txt
- 说明：本轮中途两次 502 网络中断（传输层故障），按 team-lead 要求从断点续做、未重做已完成部分

---

## 一、总表

| 项 | 结论 | 关键证据 |
|---|---|---|
| SAF 导出无缺失提示 | **PASS** | 文案「导出完成，共 20 个条目。」**无「书文件缺失，已跳过」**（上次 FAIL 为 17 条目 + 3 缺失） |
| 导出 zip FILE 段 | **PASS** | 4 个 FILE 条目（welcome + 3 本 SAF 书），三方 SHA 一致 |
| 空库恢复 | **PASS** | 「恢复完成，共 4 本书。」；B 库 files/books/ 落盘 4 个文件 |
| 4 本书逐本打开翻页 | **PASS** | 4/4 可读可翻页，含上次 FAIL 的 3 本；见第三节 |
| A→B DB/prefs 对照 | **PASS** | books id/title/sha256、progress、锚点、offset、lineFraction、书签零差异 |
| SAF 设备字段未导出 | **PASS** | DATA 段无 book_references；B 库 book_references=0 |
| 原 FAIL 判定 | **改判 PASS** | 导出无缺失 + 4 本全可读，满足改判口径 |

---

## 二、导出 zip 取证（修复点）

文件：`roundtrip-v6fix.zip`，SHA-256 `cd23825351506c3566683775102dabd7764c3e625d2bc1625b27db71832f97c6`，12595 字节（设备端与本地拉回 SHA 一致）。
导出文案：`导出完成，共 20 个条目。`（**无缺失提示**）。

FILE 段 4 个条目（| path | 字节 | zip内SHA = manifest SHA = 设备原夹具 SHA |）：
| files/welcome.txt | 2368 | `7b8996d1fec77e06881cfd8cedbefc095c663df4ac25d6396bedba1fe28ec575` |
| files/238b9dba-f802-4927-a23a-d8752b6a0bae.txt（three-chapters） | 93791 | `d7c46650f441604323f49d1f1670ec1d7766e1ca8816b16882382f3e36fa9f49` |
| files/e306cb53-958a-4d4b-a72c-3056a35f4548.txt（manual-gb18030） | 82 | `e5ea29793a022d5867dbcc2c7055e37a5d1a8f33bea54465d900637a0f209454` |
| files/07e0163c-77ef-4a1b-88f1-d568d63596c1.txt（edit-131072） | 131072 | `90d709e3803ccbf993ddbd459987faf6f53157bf311f0cd0678a9106c5b3aeb8` |

16 个 DATA 段齐全、manifest `schemaVersion=6`/`app=OpenLeaf/0.42.0`；无 `book_references` 段；`asset_revisions.json` 只含 `source_uri` 列名、rows 为空（既有静态结构，非本次泄漏）。

---

## 三、4 本书逐本打开结果（核心）

B 库空库恢复后（`恢复完成，共 4 本书。`），`files/books/` 落盘 4 个文件（上次仅 welcome.txt 1 个）。逐本实际打开并翻页：

| # | 书名 | 打开结果 | 翻页验证 | 截图 |
|---|---|---|---|---|
| 1 | edit-131072（上次 FAIL） | 可读：`edit-131072 · 1/7`、`全书 3%`、正文 `[MARK-128X]…` | swipe 剩余字数 16200→15471；正文滚动 | `B-open-1.jpg` |
| 2 | manual-gb18030（上次 FAIL） | 可读：`manual-gb18030 · 1/1`、`全书 100%`、正文「手动编码样书：GB1803X…」 | 单章短文（82B），正文完整显示 | `B-open-2.jpg` |
| 3 | three-chapters-bom-crlf（上次 FAIL） | 可读：`three-chapters-bom-crlf · 1/5`、正文 `[BOOK] 合成三章长文本…` | 点下一章 → `第1章 序章 · 2/5`、剩余约 7982 字 | `B-open-3.jpg` |
| 4 | 从一页开始（welcome，本地书对照） | 可读：`从一页开始 · 1/4`、`全书 1%`、正文 | 点下一章 → `第一章 安静的一页 · 2/4`、剩余约 293 字 | `B-open-4.jpg` |

**4/4 全部可读可翻页，无一本报「无法阅读这本书 / 应用书库副本不存在或不可读」。**

> 取证中焦点曾被设备上并发的 `org.openleaf.reader.a11y062` / 系统「个人热点」页短暂抢走，均通过 `am start` 重新拉回 data062fix 后完成验证，不影响结论。

---

## 四、A→B 逐项对照

A 库基线：导入 3 本 SAF 引用书 + 内置 welcome（4 本）；edit-131072 读到 3%、offset 3856、加 1 条书签、产生阅读时长。

| 项 | A 库 | B 库（恢复后） | 判定 |
|---|---|---|---|
| 书数 | 4 | 4 | PASS |
| 4 本 id/title/sha256 | 逐本 | 逐本一致（diff 零差异） | PASS |
| progress_edit | 3 | 3 | PASS |
| offset_edit | 3856 | 3856 | PASS |
| lineFraction_edit | 0.8095238 | 0.8095238 | PASS |
| anchor_edit | `1\|TEXT\|c3JjOjA\|0\|-1\|3856\|3856\|0\|0.8095238\|0` | 逐字一致 | PASS |
| 标注 | 1 条书签（同 id/锚点） | 1 条，diff 零差异 | PASS |
| reading_time | edit 185s（A 基线） | 336s | 注：+151s 来自验证时反复打开书，非恢复差异 |
| reading_sessions | 1 | 2 | 注：验证时打开书新增会话 |
| book_references | 3（设备 URI 字段） | 0 | PASS（未导出/恢复设备字段） |
| file 字段（3 本 SAF 书） | 空 | `<id>.txt`（文件真实存在） | PASS（恢复侧按 FILE 条目回填） |

> reading_time/sessions 的增长是本轮"逐本打开翻页"验证动作本身产生的正常时长累计；恢复写入的基线值（185s/1 条会话，created_at 与 A 一致）完整保留，增量部分叠加其上。

---

## 五、证据清单

- `roundtrip-v6fix.zip`、`roundtrip-unzip/`（zip 本体与解包）
- `db-snapshots/A-base/`（A 库基线：books/reading_time/reading_sessions/annotations/prefs/book_references）
- `db-snapshots/B-restored/`（B 库恢复后快照）
- `B-restore-result.png`、`B-open-1.jpg` ~ `B-open-4.jpg`（恢复文案与 4 本书打开截图）
- `A-open-edit.png`（A 库制造状态截图）

## 五-补、直接回归

| 回归项 | 文案/结果 | 判定 |
|---|---|---|
| 同库重复恢复 | 「恢复完成，共 4 本书。」书数 4→4，未翻倍 | PASS |
| corrupt-bad-hash.zip | 「备份校验失败，已中止（未写入任何数据）：错误 data/books.json：内容哈希不符（期望 0000…，实际 d462…）」书数 4→4 未污染 | PASS |

## 六、收尾

| 项目 | 收尾值 |
|---|---|
| screen_off_timeout | 30000（本轮初值 2147483647 超长常亮值，已还原为原始基线 30000） |
| 隔离包 data062fix | 已 `adb uninstall` → Success |
| 设备包列表 | 仅 `org.openleaf.reader.readerqa060` 与并发队友的 `org.openleaf.reader.a11y062`（非本轮安装，未触碰）；标准包 `org.openleaf.reader` 未装 |
| 仓库 | HEAD `2ef87ba1b915d2f41d1085930794983e1881015e`，`git status` 干净（仅新增证据目录，源码零改动） |
| 夹具 | ol-data01-probe（含 roundtrip-v6fix.zip）与 ol-edit01-probe 均保留，用户真实文件未碰 |

说明：设备初始超时实测为 2147483647（非 team-lead 所说的 30000），且取证期间焦点曾被并发的 a11y062 包与系统设置页短暂抢走，均已如实记录并通过重新 `am start` 拉回完成验证，不影响结论。
