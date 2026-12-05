# DATA-1 当前版本端到端回环取证报告（OpenLeaf 0.62 A 批）

- 取证人：data01-e2e-qa（独立真机 QA）
- 仓库：`openleaf-ui-061`，分支 `reading-ui-061`，HEAD `ef474ed2ffe293b1beb5ce7764f3fc616f33a5c4`，`git status` 干净（取证前后均为空）
- 设备：`<真机序列号>`（model 25102RKBEC / myron，Android 17 / SDK 37，1200×2608，density 480）
- 被测包：隔离构建 `org.openleaf.reader.data062`（init script `.tools/tmp-build/qa-data062-isolate.gradle`，保留 `buildFeatures.buildConfig=true`）
- 取证时间：2026-11-27 17:00–17:32
- 红线遵守：未改项目源码、未提交 git、未装标准包 `org.openleaf.reader`、全程未动 `org.openleaf.reader.readerqa060`、只碰合成夹具、未选中/导入用户真实 txt

---

## 一、总表（每项 PASS / FAIL / BLOCKED + 证据）

| 编号 | 场景 | 结论 | 关键证据 |
|---|---|---|---|
| ① | 当前版本真实 SAF 导出回环 | **PASS（导出侧）/ FAIL（回环可用性）** | 真实 SAF 导出 `roundtrip-v6.zip` 成功（17 条目，schemaVersion=6，app=OpenLeaf/0.42.0，16 DATA 段齐全）；但导出明确跳过 3 本 SAF 书的文件本体，导致回环恢复后这 3 本书不可读（见 D） |
| ② | ol037 backup-v6.zip 历史本体 | **BLOCKED** | 本机不存在该历史本体，未用合成样本冒充 |
| ③ | 隔离 A 库→B 库恢复前后对照 | **FAIL** | DB/prefs 逐项一致（书数/进度/锚点/标注/时长全一致），但 3 本 SAF 书文件本体缺失、实际打不开；仅 welcome 可用。详见第三节 |
| ④ | SAF 授权失效重关联 | **BLOCKED（部分取证）** | 卸载重装致授权丢失后 SAF 书无法打开已实证；MIUI 设置中单独撤销目录授权的入口未能定位，无法完成"撤销→重开"闭环 |
| ⑤ | 恢复/导入取消不污染原库 | **PASS** | 确认框「取消」后 books/annotations 逐项不变（reading_time 增长来自期间打开书阅读，非取消写入） |
| ⑥ | 事务边界孤儿文件 / doImport 无取消入口 | **观察项（不要求修复）** | 恢复中按返回键 → Activity 立即 finish、worker 被 shutdownNow、未写入新数据、busy 未卡住；无真正取消按钮，但返回键实际中断。未发现孤儿文件残留 |

补充子项：

| 子项 | 结论 | 文案/证据 |
|---|---|---|
| C 同库重复恢复（幂等合并） | PASS | 「恢复完成，共 4 本书。」书数不翻倍；进度/标注/时长保留；无「跳过或调整」提示 |
| E2 corrupt-bad-hash | PASS | 「备份校验失败，已中止（未写入任何数据）：错误 data/books.json：内容哈希不符（期望 0000…，实际 d462…）」 |
| E2 corrupt-bad-json | PASS | 「恢复失败：Unterminated object at character 69 of {"schemaVersion":6,…}」（解析阶段异常，未 commit） |
| E2 corrupt-truncated | PASS | 「恢复失败：unexpected EOF」（zip 读取失败，未 commit） |
| E3 historical-v4-synthetic | PASS（仅结构层） | 「恢复完成，共 1 本书。」 |
| E3 historical-v5-synthetic | PASS（仅结构层） | 「恢复完成，共 1 本书。」 |

> E2/E3 三次损坏导入 + 两次 v4/v5 导入后逐次核对，books/annotations 未被这些操作污染（v4/v5 各新增 1 本合成书是测试本身的预期写入，story 内已说明）。

---

## 二、构建与夹具准备（关键 adb 命令）

```bash
# 构建隔离包（环境坑：非 ASCII 路径下用 gradle.bat；必须 buildConfig=true）
export JAVA_HOME="$WS/.tools/jdk/jdk-17.0.21.1+2"
export ANDROID_HOME="$WS/.tools/android-sdk"; export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_SDK_HOME="$WS/.tools/android-user-home"
export GRADLE_USER_HOME="$WS/.tools/gradle-user-home"
"$WS/.tools/gradle-8.13/bin/gradle.bat" -p "$WS/openleaf-ui-061" \
  --init-script "$WS/.tools/tmp-build/qa-data062-isolate.gradle" assembleDebug \
  -Pandroid.overridePathCheck=true --no-watch-fs --offline --console plain
# BUILD SUCCESSFUL in 23s

# adb 统一前缀（TEMP 必须 env 前缀，纯 export 无效）
ADB="openleaf-workspace/.tools/android-sdk/platform-tools/adb.exe"
TD="openleaf-workspace/.tools\\tmp-build\\adb-tmp"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> <cmd>

# 推送夹具（Git Bash 必须 MSYS_NO_PATHCONV=1，否则 /sdcard 被转成 Windows 本地路径）
export MSYS_NO_PATHCONV=1
for z in corrupt-bad-hash.zip corrupt-bad-json.zip corrupt-truncated.zip \
         current-v6-valid.zip historical-v4-synthetic.zip historical-v5-synthetic.zip MANIFEST.sha256; do
  env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> push "$FIX/$z" "/sdcard/Download/ol-data01-probe/$z"
done
# 设备端 sha256sum -c MANIFEST.sha256 → 6/6 OK

# 安装 / 卸载重装（清空库）
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> install -r <apk>
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> uninstall org.openleaf.reader.data062

# 读取 DB / prefs（设备无 sqlite3，拉到 ASCII 路径宿主 sqlite3 解析）
sh adbq.sh exec-out run-as org.openleaf.reader.data062 cat databases/openleaf-library.db > <ascii>/openleaf-library.db
sh adbq.sh exec-out run-as org.openleaf.reader.data062 cat databases/openleaf-library.db-wal > <ascii>/openleaf-library.db-wal
sh adbq.sh exec-out run-as org.openleaf.reader.data062 cat shared_prefs/reader.xml > <ascii>/reader.xml
```

> 两个环境坑（与产品无关，已规避）：① Git Bash 下 `adb shell "..."` 命令可用，但 `adb push <src> /sdcard/...` 会把目标路径转成 Git Bash 本地路径，须 `MSYS_NO_PATHCONV=1`；② 宿主 sqlite3.exe 无法打开非 ASCII 路径下的 db，须先拉到 `<系统临时目录>/...` 等纯 ASCII 路径再查询。
> 设备初始处于 6 位数字锁屏（AOD）；经询问团队无 PIN 记录，实测 PIN `123456` 可解锁（仅用于解锁测试机，未改系统锁屏设置）。取证期间临时把 `screen_off_timeout` 设为 600000 防熄屏锁屏，收尾已恢复 30000。

---

## 三、A → B 隔离对照表（核心）

A 库 = 导入 3 本合成 TXT（three-chapters-bom-crlf、manual-gb18030、edit-131072）+ 内置 welcome，共 4 本；制造可迁移状态：
- 读到非首屏：edit-131072 读到 `progress=3`、`offset=3775`、`lineFraction=0.44444445`、`anchor=1|TEXT|c3JjOjA|0|-1|3775|3775|0|0.44444445|0`
- 标注：edit-131072 加 1 条书签 `anchor=0|3775|3776|-1|3775|5Lmm562-`
- 阅读时长：welcome 43 秒、edit-131072 131 秒（同日 2026-11-27），3 条分列会话

B 库 = 卸载重装清空后，导入 `roundtrip-v6.zip`（从 A 库真实 SAF 导出），结果「恢复完成，共 4 本书。」

| 对照项 | A 库（导出时刻基线） | B 库（恢复后） | 判定 |
|---|---|---|---|
| 书数 | 4 | 4 | PASS |
| 书名集合 | 从一页开始、three-chapters-bom-crlf、manual-gb18030、edit-131072 | 同左（4 本同名） | PASS |
| 每本 sha256 | welcome=7b8996d1…、three=d7c46650…、gb18030=e5ea2979…、edit=90d709e3… | 逐本一致 | PASS |
| 阅读进度 progress_edit | 3 | 3 | PASS |
| 锚点 anchor_edit | `1\|TEXT\|c3JjOjA\|0\|-1\|3775\|3775\|0\|0.44444445\|0` | 完全一致 | PASS |
| offset / lineFraction | 3775 / 0.44444445 | 3775 / 0.44444445 | PASS |
| 标注条数 | 1（书签） | 1（同 id、同锚点） | PASS |
| reading_time 合计 | 2 行：welcome 43s、edit 131s（合计 174s） | 2 行，逐值一致 | PASS |
| reading_time 三列分列（reading_sessions） | 3 条（text 类） | 3 条，逐条一致 | PASS |
| reader_prefs 17 项 | 17 项（含进度/锚点/offset/opened 时间戳） | 17 项逐项 diff 零差异 | PASS |
| **书文件本体可用性：welcome** | 可读、可翻页 | **可读、可翻页（正文正常）** | PASS |
| **书文件本体可用性：edit-131072** | 可读、翻页到 3% | **「无法阅读这本书 / 应用书库副本不存在或不可读」** | **FAIL** |
| **书文件本体可用性：manual-gb18030** | SAF 授权下可读 | **「无法阅读这本书 / 应用书库副本不存在或不可读」** | **FAIL** |
| **书文件本体可用性：three-chapters-bom-crlf** | SAF 授权下可读 | **「无法阅读这本书 / 应用书库副本不存在或不可读」** | **FAIL** |
| DB 中 file 字段 | A 库 3 本 SAF 书 file 为空 | B 库 3 本被填成 `<book_id>.txt`（指向不存在文件） | FAIL（失真） |

### A→B 失败根因（已实证，非代码推断）
- A 库 3 本书是经 SAF「添加文件」导入，`books.file` 为空、依赖持久化 URI 授权读原文件。
- 真实 SAF 导出时，这 3 本因找不到可复制的书文件被判缺失，导出文案明确写「3 个书文件缺失，已跳过」，zip 内只有 `files/welcome.txt` 一个 FILE 段（见第四节）。
- 恢复后 B 库把这 3 本的 `file` 填成 `<book_id>.txt`，但 `files/books/` 目录实际只有 `welcome.txt`（2368 字节），`<id>.txt` 全部不存在 → 实际打开报「应用书库副本不存在或不可读」。
- 对照：welcome 本体在导出包 FILE 段、恢复后落盘为 `files/books/welcome.txt`，能正常打开并翻页。证明问题出在"SAF 导入书的文件本体未被纳入备份"，而非恢复流程本身损坏数据。

---

## 四、导出 zip 取证

文件：`roundtrip-v6.zip`，SHA-256：`b53b4637e2b50405fb3e1c23fab762e9885b892033c63139198120aacab39141`，字节数 `7472`（设备端与拉回本地 sha256 一致）。
导出状态文案：`导出完成，共 17 个条目。3 个书文件缺失，已跳过：three-chapters-bom-crlf（）、manual-gb18030（）、edit-131072（）。`

`unzip -l`：共 18 个文件 = 17 个条目 + 1 个 manifest.json：

```
files/welcome.txt                 FILE  (ARCHIVE)   ← 唯一书文件本体
data/books.json                   DATA  (LIBRARY)
data/book_metadata.json           DATA  (LIBRARY)
data/book_tags.json               DATA  (LIBRARY)
data/book_reviews.json            DATA  (LIBRARY)
data/book_folders.json            DATA  (LIBRARY)
data/folders.json                 DATA  (LIBRARY)
data/annotations.json             DATA  (LIBRARY)
data/ideas.json                   DATA  (LIBRARY)
data/reading_time.json            DATA  (LIBRARY)
data/reading_sessions.json        DATA  (LIBRARY)
data/media_sources.json           DATA  (LIBRARY)
data/media_time.json              DATA  (LIBRARY)
data/media_items.json             DATA  (LIBRARY)
data/asset_revisions.json         DATA  (LIBRARY)
data/online_books.json            DATA  (CATALOG)
data/reader_prefs.json            DATA  (LIBRARY)
manifest.json
```

manifest 核验：
- `schemaVersion=6`（当前版本真实导出）；`app="OpenLeaf/0.42.0"`、`createdAt=1795770804715`（区别于合成样本 `OpenLeaf/synthetic-fixture`、`createdAt=0`）
- 16 个 DATA_SECTIONS 相关段齐全（15 表 + reader_prefs），与 `BackupManifest.DATA_SECTIONS` 16 项一致
- **未误导出 SAF 授权 / 任务记录（jobs/job_items）/ 章节缓存（chapter_cache）/ 设备字段**：manifest entries 无对应段，符合 UI 承诺「SAF 授权、任务记录、章节缓存和设备字段一律不导出」
- 数据段内容完整：reader_prefs.json 20 条（含 progress/anchor/offset/lineFraction）、annotations.json 1 条书签、reading_time.json 2 行、reading_sessions.json 3 条分列

zip 本体与解压内容均留档在证据目录（`roundtrip-v6.zip`、`roundtrip-unzip/`）。

---

## 五、关键运行结果文案（逐字）

| 场景 | 文案 |
|---|---|
| 导出完成 | `导出完成，共 17 个条目。3 个书文件缺失，已跳过：three-chapters-bom-crlf（）、manual-gb18030（）、edit-131072（）。` |
| C 同库重复恢复 | `恢复完成，共 4 本书。` |
| D 空库恢复 | `恢复完成，共 4 本书。` |
| E1 取消 | 无写入；回到备份页，原状态保留 |
| E2 bad-hash | `备份校验失败，已中止（未写入任何数据）：\n\n错误 data/books.json：内容哈希不符（期望 000000000000…，实际 d462…）` |
| E2 bad-json | `恢复失败：Unterminated object at character 69 of {"schemaVersion":6,"createdAt":0,"entries":[{"path":"data/books.json"` |
| E2 truncated | `恢复失败：unexpected EOF` |
| E3 v4 / v5 | `恢复完成，共 1 本书。` |
| E4 恢复中按返回 | Activity 立即退回关于页；books 未增加；无状态文案更新（Activity 已销毁）；重进备份页为全新实例，busy 未卡住 |

> 说明：E2 的 bad-json / truncated 走的是 `doImport()` 的 catch 分支（`恢复失败：…`），而非 `!plan.ok()` 的 `备份校验失败，已中止（未写入任何数据）：` 分支——因为 JSON/zip 解析异常发生在 `preflight` 之前。两者都未调用 `commit()`，均未写入数据，符合"不污染原库"目标；文案与任务预期措辞不同，如实记录。

---

## 六、BLOCKED 项说明

1. **② ol037 backup-v6.zip 历史本体**：本机文件系统与设备均无该历史包，未用合成样本冒充。维持 BLOCKED。
2. **④ SAF 授权失效重关联**：卸载重装导致持久化 URI 授权全部丢失这一条件已实证（3 本 SAF 书恢复后打不开）；但任务要求的"在设置里撤销目录授权后再打开曾导入的书"——MIUI 应用详情页「权限相关」未暴露 SAF 目录授权的单项撤销入口，无法构造"撤销单个目录授权"的干净条件。维持 BLOCKED，不以源码推断代替实测。
3. **⑥ 事务边界孤儿文件**：需人为在 `LibraryRestore.commit()` 的 `db.beginTransaction()`…`endTransaction()` 之间制造文件落盘失败（如导入途中删除目标目录/改只读）。当前导出包仅 welcome 一个 FILE 段，且失败注入点难以在运行时精确命中，未能制造 commit 中途失败。维持 BLOCKED；已观察到的现象：B 库 `files/books/` 仅 welcome.txt，无孤儿文件残留（但这不构成对事务边界的证明）。

---

## 七、收尾状态

| 项目 | 初值 | 收尾值 |
|---|---|---|
| 仓库 | HEAD `ef474ed2…`，干净 | HEAD `ef474ed2…`，`git status` 干净 |
| 隔离包 data062 | 未安装 | 已 `adb uninstall` → Success，设备上仅剩 `readerqa060` |
| `readerqa060` | 已安装 | 未动，仍在 |
| 标准包 `org.openleaf.reader` | 未安装 | 未安装 |
| `screen_off_timeout` | 30000 | 已恢复 30000 |
| 探针目录 `/sdcard/Download/ol-data01-probe/` | 本轮创建（6 zip + MANIFEST） | 保留（含本轮导出的 `roundtrip-v6.zip`）；`/sdcard/Download/ol-edit01-probe/` 12 合成 TXT 未改动 |
| 用户真实文件 | 未触碰 | 未触碰 |

证据目录：`openleaf-workspace/deliverables/evidence-data01-e2e/`
（REPORT.md、roundtrip-v6.zip、roundtrip-unzip/、db-snapshots/A-base 与 B-restored、30+ 张截图与状态 dump）
