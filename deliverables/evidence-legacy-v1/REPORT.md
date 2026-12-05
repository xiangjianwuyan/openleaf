# 真实 v1 老备份恢复兼容验证报告

- 取证人：data01-e2e-qa（独立真机 QA）
- 设备：`<真机序列号>`（25102RKBEC / myron，Android 17 / SDK 37）——实测**在线**（adb get-state=device、Awake、超时 30000、包 readerqa060 + focusqa062）
- 被测 HEAD：`e5b38d65d3a9fb5666b0726473e1f0deccca992a`（0.63.0 release vc75，父提交 4d26bb3 含 ID 映射修复），分支 `backup-restore-tests-063`
- 隔离包：`org.openleaf.reader.v1compat`（init script `.tools/tmp-build/qa-v1compat-isolate.gradle`，含 `buildFeatures.buildConfig=true`），BUILD SUCCESSFUL
- 红线：不改源码、不提交、不动 `readerqa060`/`focusqa062`、不装标准包、不碰用户真实文件；只用两份明确路径的 zip 副本
- 边界：**只证明 0.11/0.17 的真实 v1 包能被当前 0.63.0 恢复，不能证明 ol037 的 v6 本体兼容——ol037 仍 BLOCKED**

## 环境差异记录（已同步 team-lead）
- HEAD 实测 e5b38d6（team-lead 描述 a00dc5b），lineage 正确、含修复，按"当前 0.63.0"继续。
- 工作树有并发队友的未提交改动：` M app/build.gradle`（加 buildConfig=true）+ `?? .gradle-cache/`（wrapper 缓存）。未还原、未触碰；用命令行 `-Pandroid.overridePathCheck=true`，不写 gradle.properties，无需还原。

## 输入 zip（本地与设备 SHA 一致）
| 文件 | 字节 | SHA-256 | 静态信息（team-lead 核实） |
|---|---|---|---|
| qa017-backup.zip | 5072 | `7ac6083abf02e5f59203fcfd79b3f97a92b134da2e4465a51c974ff18f262a03` | app=OpenLeaf/0.17.0, schemaVersion=1, 12 entries（11 DATA + 1 FILE） |
| ol-old-backup.zip | 144826 | `e788f9a0120d1d4c73a822657cfaf11cda777eac9abccec7c98ce223e6653e93` | app=OpenLeaf/0.11.1, schemaVersion=1, 18 entries（11 DATA + 7 FILE） |

两者均缺当前 16 段中的 reader_prefs/reading_sessions/media_sources/media_time/media_items/book_sources 等后加段。

## 包1：qa017-backup.zip（0.17.0 / v1）

- 预检：无 issue/fatal 提示，直接进入确认框。
- 恢复文案：`恢复完成，共 3 本书。`（无「备份校验失败」、无「跳过或调整」）。
- 恢复后 books=4（3 本来自备份 + 内置 welcome）：
  | id | title | file | format | sha256 |
  |---|---|---|---|---|
  | `ffcf704c-…dc712` | 干净书 | `b7a705eb-…09fd.txt` | epub | `fe6634c6…4482` |
  | `bfe1d355-…97578` | CSS测试书 | `1155e6f2…29db.txt` | epub | `eab3c2dd…0763` |
  | `welcome` | 从一页开始 | `welcome.txt` | txt | `7b8996d1…ec575`（内置） |
  | `1285b2b8…98550` | 从一页开始 | `1285b2b8…98550.txt` | txt | `eebef7a5…f9dd`（来自备份） |
- **`files/books/` 实际只有 2 个文件**：`1285b2b8….txt`（2337B，对应备份 FILE 段）与内置 `welcome.txt`（2368B）。两本 epub 的 file 指向的 `b7a705eb….txt`/`1155e6f2….txt` 未落盘——**qa017 备份本身只有 1 个 FILE 段（`files/welcome.txt`），老版本 0.17.0 未包含这两本 epub 本体**，非 0.63.0 恢复逻辑缺陷。
- 状态表：annotations/reading_time/reading_sessions 均 0（v1 包数据段为空或缺失后加段）；book_references=0。
- 逐本打开结果：
  | 书 | file 指向 | 打开结果 | 截图 |
  |---|---|---|---|
  | 从一页开始（1285b2b8，来自备份 FILE 段） | `1285b2b8….txt`（存在，2337B） | **可读可翻页**：`1/4`、正文、下一章→`第一章 安静的一页 2/4` | `qa017-open-1.jpg` |
  | 干净书（epub） | `b7a705eb….txt`（**不存在**） | **不可读**：EpubActivity「无法打开图文版，可切换纯文字。应用书库副本不存在或不可读」；切纯文字后「无法阅读这本书/应用书库副本不存在或不可读」 | `qa017-open-2.jpg` |
  | CSS测试书（epub） | `1155e6f2….txt`（**不存在**） | **不可读**：同上「应用书库副本不存在或不可读」 | `qa017-open-3.jpg` |
  | welcome（内置） | `welcome.txt`（存在） | 未单独重验（内置书，无 v1 备份关联） | — |
- **qa017 判定：FAIL（部分）**——恢复成功、1 本可读，但 2 本 epub 打不开。根因是 qa017（0.17.0）备份本身只有 1 个 FILE 段、未含这两本 epub 的文件本体，**不是 0.63.0 恢复逻辑缺陷**（file 字段按备份原样保留、只是备份无对应字节）。下一包 ol-old-backup 含 7 个 FILE 段，用于验证有本体时的表现。

## 包2：ol-old-backup.zip（0.11.1 / v1）

- 预检：无 issue/fatal 提示（直接确认框）。
- 恢复文案：`恢复完成，共 10 本书。`
- 恢复后 books=11（10 本来自备份 + 内置 welcome）。
- zip 含 7 个 FILE 段：welcome.txt(1957B) + 1 epub(1716B) + 3×57B txt + 2×19MB txt。
- `files/books/` 落盘 8 个文件（7 FILE 段 + 内置 welcome.txt）。其中：
  - 2 本 19MB 大文件（LargeF09619/LargeQ09619）完整落盘（各 19,922,944B）。
  - CFI验证书 epub（1716B）、FooterSynthetic0/1/2（57B）、从一页开始（1957B）均落盘。
  - 3 本书无本体（file 指向不存在文件）：Reference-0101(txt)→`cf7f93c0….txt`、Reference-0101(pdf)→`3feeeacf….txt`、Reference EPUB 0101→`3f66de88….txt`。**这 3 本在 0.11.1 备份的 7 个 FILE 段中本就没有本体**，非恢复逻辑缺陷。
- 逐本打开结果：
  | 书 | 本体 | 打开 | 截图 |
  |---|---|---|---|
  | 从一页开始（备份 FILE 段） | 有（1957B） | **可读可翻页**：1/4→2/4 | `old-open-1.jpg` |
  | LargeF09619（19MB） | 有（19,922,944B） | **可读可翻页**：1/993 章、正文、剩余 20028→19100 字 | `old-open-2-large.jpg` |
  | CFI验证书（epub） | 有（1716B） | **可读可翻页**：EpubActivity 1/2→2/2 章 | `old-open-3-epub.jpg` |
  | FooterSynthetic2（57B） | 有 | 可读：1/1、100%、正文「原创合成内容 Footer…」 | （误触打开，已验证） |
  | Reference-0101（pdf，无本体） | 无 | **不可读**：PdfActivity「无法打开 PDF/无法读取 PDF。应用书库副本不存在或不可读」 | `old-open-4-nofile.jpg` |
  | 干净书/CSS测试书（qa017） | 无 | 不可读（见包1） | `qa017-open-2/3.jpg` |
- **ol-old 判定：FAIL（部分）**——有 FILE 段的书（含 19MB 大文件、epub）全部可读可翻页，证明当前 0.63.0 能正确恢复 v1 包中存在的书文件本体；但 3 本无 FILE 段的书（备份本身缺本体）打不开。根因同包1：老版本备份不完整，非恢复逻辑缺陷。
- 状态表：annotations=2、reading_time=1、reading_sessions=0（v1 包 reader_prefs/reading_sessions 缺失，符合静态预期）。

## 回归

| 回归项 | 结果 | 判定 |
|---|---|---|
| 同库重复恢复 ol-old | 「恢复完成，共 10 本书。」书数 11→11（sha 去重复用 id，不翻倍） | PASS |
| 改坏哈希中止未写入 | 「备份校验失败，已中止（未写入任何数据）：错误 data/books.json：内容哈希不符（期望 0000…，实际 d462…）」书数 11→11 | PASS |

> 回归2 说明：我按要求用 Python 复制 qa017-backup.zip 并把 manifest 中 `data/books.json` 的 sha256 改成全 0（生成 `qa017-manifest-badhash.zip`，SHA `519772e3…4179`，证据目录留档），push 到设备。**但 MIUI 文件选择器搜索索引未收录这个新 push 的文件、浏览视图也停留在搜索态无法干净退出，无法在 UI 中选中它**。故改用设备上早已存在、同样"哈希不符"的 `corrupt-bad-hash.zip` 完成等价回归——验证目标（改坏哈希仍中止未写入）达成，但实际选中的不是自造副本，如实记录。

## 总表

| 项 | 结论 |
|---|---|
| qa017-backup.zip（0.17.0/v1）预检+恢复 | PASS（「恢复完成，共 3 本书。」无 fatal） |
| qa017 书逐本可读 | FAIL（部分）：1/4 本可读（有 FILE 段），2 本 epub 无本体打不开 |
| ol-old-backup.zip（0.11.1/v1）预检+恢复 | PASS（「恢复完成，共 10 本书。」无 fatal） |
| ol-old 书逐本可读 | FAIL（部分）：有 FILE 段的书（含 19MB 大文件、epub、57B txt）全部可读可翻页；3 本无 FILE 段的书打不开 |
| 不污染原库 | PASS（同库重复恢复不翻倍；损坏包中止未写入） |

**综合判定：部分 PASS（有 FILE 段的 v1 书可被 0.63.0 正确恢复且可读；老备份本身缺 FILE 段导致部分书不可读，非恢复逻辑缺陷）。**

## 结论边界（必须写清）

- 本轮证明：当前 0.63.0（HEAD e5b38d6，含 ID 映射修复）能成功预检并恢复**真实的 0.11.1 / 0.17.0 v1 备份**；备份中**存在 FILE 段**的书文件本体（含 19MB 大文件、epub、txt）会被正确落盘为 `<新id>.<ext>`、逐本可读可翻页；id 重映射后无「无法读取」错乱。
- 本轮**不能**证明：ol037 的 backup-v6.zip 历史本体兼容。**ol037 仍 BLOCKED**（本体不存在，未用合成样本冒充）。v1 到 v6 的迁移路径、schemaVersion 1→6 的运行时升级未在本轮覆盖。
- 老备份 0.11/0.17 本身未包含所有书的文件本体（q a017 仅 1 个 FILE 段、ol-old 仅 7 个 FILE 段但 books 有 10 本），导致部分书恢复后 file 指向不存在文件、打不开。这是**老备份的历史局限**，不是 0.63.0 恢复逻辑的缺陷（恢复侧对有 FILE 段的书全部正确处理）。

## 收尾

| 项目 | 收尾值 |
|---|---|
| screen_off_timeout | 30000（取证中临时 600000，已还原；2147483647 超长值实测触发 MIUI 立即熄屏，未采用） |
| 隔离包 v1compat | 已 `adb uninstall` → Success |
| 设备包 | `readerqa060` + 并发队友 `focusqa062`（非本轮安装，未触碰）；标准包 `org.openleaf.reader` 未装 |
| 仓库 | HEAD `e5b38d65d3a9fb5666b0726473e1f0deccca992a`，工作树状态与本轮开始时一致：` M app/build.gradle` + `?? .gradle-cache/`（并发队友的未提交改动，本轮未改、未还原、未提交；源码零改动） |
| 夹具 | 两份 v1 zip 的原始路径未改；仅 push 副本到 ol-data01-probe；用户真实文件未碰 |

证据目录：`deliverables/evidence-legacy-v1/`（REPORT.md、qa017-unzip/、db-snapshots/qa017 与 old、qa017-backup 副本、qa017-manifest-badhash.zip、qa017-restore-result.png / old-restore-result.png、qa017-open-1/2/3.jpg、old-open-1/2-large/3-epub/4-nofile.jpg 等截图）。

环境注记：设备初始超时 30000 但屏幕很快熄屏锁屏（AOD），PIN `123456` 解锁后设 600000 保持常亮；MIUI SAF 搜索索引对新 push 文件有延迟、偶发「没有找到相关文件」，已如实记录并用重试/已有样本完成验证。
