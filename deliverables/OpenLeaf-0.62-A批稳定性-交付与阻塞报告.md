# OpenLeaf 0.62 A 批稳定性轮｜交付与阻塞报告

> 依据：[OpenLeaf 后续功能落地与优化执行方案](../OpenLeaf-后续功能落地与优化执行方案.md) §1–§3。
> 本报告记录 A 批五张卡的**静态交付 + 真机取证 + 未关闭的阻塞**。五卡当前版本均已设备放行（DATA-1 原真机 FAIL 已修复复验关闭）；但按方案 §1「读写/恢复硬门禁通过才放行」，**ol037 历史备份本体缺失导致历史兼容未闭环**，是否接受该残留风险需产品决策后再发包。

## 1. 基线与提交链

| 项 | 值 |
|---|---|
| 仓库 | `openleaf-workspace/openleaf-ui-061` |
| 分支 | `reading-ui-061` |
| 方案基线 | `12aaed2` / 0.61.0 / vc73（标准 APK SHA `0150ea20…`） |
| 当前 HEAD | `f490ab2`（A 批八提交，含 `2ef87ba` SAF 备份修复 + 版本 bump，工作区干净） |
| 版本声明 | **0.62.0 / vc74**（发布提交 `f490ab2`） |
| core 测试 | `validation/run-coretests.ps1` → **PASS=83 / FAIL=0 / TOTAL=83**（基线 78；`2ef87ba` 新增 `BackupBookFilesTest` 30 checks） |
| 标准 APK | `deliverables/openleaf-0.62.0-debug.apk`，SHA-256 `9f644d83b0fc32bcd5836c8361f6c6832a50b44382c43e0ef064350b1d1bb0ed`；`aapt` 核实 `org.openleaf.reader` / versionCode 74 / versionName 0.62.0 / minSdk 26 / targetSdk 35 |

A 批提交链（旧→新）：

| 提交 | 卡 | 内容 |
|---|---|---|
| `5bb56ed` | QA-1 | 可重复验收底座：夹具生成器 + SHA 清单、基线文档、过期断言修正、一键 runner |
| `e98a969` | READ-1 | 分页/动画：退出动画复位、系统动画关闭补强、分页 core 断言、稳定 resource-id |
| `859cb14` | EDIT-1 | 编辑契约：失败/冲突类型回传、128 KiB 字节口径统一、EditContractTest |
| `c26bddd` | A11Y-1 | 触控 44→48dp、desc 补齐/状态同步、`Ui.MUTED` 对比度修正、禁用原因入 desc |
| `28f7d50` | A11Y-1 | 修 `mode` desc 前缀重复（QA 验收发现的轻微缺陷） |
| `ef474ed` | DATA-1 | 合成备份样本 + 兼容矩阵 core 测试、authority 硬编码修复 |
| `2ef87ba` | DATA-1 | 真机 FAIL 修复：SAF 引用书文件本体纳入便携备份 + 扩展名 helper + core 测试 |
| `f490ab2` | 发布 | 版本 bump 0.61.0/vc73 → 0.62.0/vc74 |

## 2. 五卡状态总表

| 卡 | 静态交付 | 独立 QA | 阻塞/待验 | 放行判定 |
|---|---|---|---|---|
| QA-1 | 夹具 12 条、基线身份、一键 runner、断言从常量派生 | PASS | 目标设备未采；t02build/CRLF 未纳入 runner 自动化（非阻断） | **静态放行** |
| READ-1 | A/B/E/F 修复 + 2 core 测试（80/80） | FAIL→lead 裁决→真机证据关闭 | ~~C：重排锚点漂移~~ **已用真机证据证伪，降级观察项**；D：超高行底部不可读（Known Issue）；其余设备项待验 | **C 已关闭；静态放行** |
| EDIT-1 | 失败/冲突回传、字节口径统一、EditContractTest（81/81） | PASS + **真机取证完成** | **硬门槛已过**（非首屏编辑→保存→重开偏差 0）；外部改写/128KiB/BOM/CRLF/编码回读/旋转/放弃草稿均 PASS；只读 provider 与写后读回失败两项 **BLOCKED（设备造不出条件，非功能判定）** | **设备放行；两项分支未触发** |
| A11Y-1 | 48dp、desc/状态同步、对比度 4.247→4.72、禁用原因（82/82） | PASS（D1 已修）+ **真机取证完成，无 FAIL** | 三宽度/三倍率/48dp bounds/12 项 desc/对比度复核均 PASS；焦点回退**实测未实现**（观察项）；`mode` 禁用原因与插件「取消」暂态 desc 两项 BLOCKED | **设备放行；焦点回退记为观察项** |
| DATA-1 | 6 份合成备份样本 + 兼容矩阵（82/82）、authority 修复 + **SAF 书本体入备份修复**（`2ef87ba`，core 83/83） | PASS + **真机回环首轮 FAIL → 修复后复验 PASS** | 首轮 SAF 书漏打包已修并复验：20 条目、4 FILE 段、空库恢复 4/4 可读可翻页、A→B 数据零差异、SAF 授权未导出；ol037 历史本体仍 BLOCKED；事务孤儿文件 BLOCKED | **当前版本放行；历史兼容仍阻塞** |

## 3. 两个硬阻塞（方案硬门禁未关闭）

### 阻塞 1：READ-1 重排锚点显示/源偏移混用
- **现象**：`paragraph_reflow=true` 时，`ReaderActivity.save()` 把 TextView 显示偏移当作原文源码偏移写入 `ReadingAnchor`（`save()` 约 1287-1290 行）；`resolveAnchor()` 又把 `source - cum` 原样解出、`restore()` 按显示坐标解释。当前「显示偏移全链路自洽」，故单纯重开不漂；但换编码/重建分章规则后，同一显示偏移可能对应不同原文。
- **QA 探针**：原文 `AAAAA\n…`（源长 29）重排后显示长 25；`display[22]='E'`，而 `source[22]='D'`；`map[22]=26`。`ParagraphReflow.Result.map`（显示→原文）与 `mapSpan`（原文→显示）均已有现成 API。
- **分歧与裁决**：QA 判 FAIL 并给出两端修法（save 用 map 归一化 + restore 用 mapSpan 转回）；工程师指出单独改 save 会破坏 resolveAnchor 的自洽、漂移更大。team-lead 读 `resolveAnchor()` 全链裁决：完整修法需改红线 `resolveAnchor()`，且 `chapterCharOffset` 被标注/书签/TTS/详情多入口共用，口径统一未论证，风险超出 READ-1「分页/动画」批次边界。维持保守处理，**C 升级为 A 批阻塞项**。
- **关闭条件**：先取设备证据（reflow + 切编码/规则重建场景是否真漂移），再单开一轮「锚点口径统一」（届时允许改 resolveAnchor + 全入口迁移 + 老锚点兼容），不得夹在 UI 批次。
- **【2026-11-27 真机取证结论：C 已关闭，降级为观察项】**：在 `25102RKBEC`（Android 17）构建当前 HEAD 隔离包 `readerqa062`，用 QA-1 夹具做 reflow ON/OFF 对照：
  - 切 UTF-16：reflow ON 与 OFF 的 prefs 逐字段完全相同（`ch=0/off=46665/source=46895/atEnd=1`），漂移来自"UTF-8 文件按 UTF-16 解码变乱码"，**与 reflow 无关**。
  - 规则重建（保守→宽松、5→1153 章）：reflow ON `source=8217`、OFF 收敛到同一原文位置 `source=250`、可见文字一致，**与 reflow 无关**。
  - 单纯重开：`offset=202/source=248` 原样恢复，印证"显示偏移全链路自洽、重开不漂"。
  - 局限：所用夹具硬换行均以句末标点结尾，`canMerge()` 几乎不合并，只覆盖"显示偏移≈源偏移"的退化情形（`map[202]=206` 差4）；真正危险场景（大量无句末标点硬换行段落）未覆盖，列为观察项。
  - 证据：`deliverables/evidence-read01-reflow/`（FORENSIC-REPORT.md、prefs-key-values.md、三张关键截图 + 20+ 过程截图）。
  - **相邻观察（非 C）**：错误编码组合（UTF-8 文件按 UTF-16 解码）漂到 100% 且乱码，违背 dialog「切换后回到原阅读位置」承诺，reflow 开关均如此；重建后章号 3/5→269/1153 剧变但原文位置未变，属体验问题。二者建议单独立项。

### 阻塞 2：DATA-1 备份恢复端到端未验
- **缺口**：①当前版本真实 SAF 导出回环（无目标 adb 设备）；②ol037 backup-v6.zip 历史本体（本体不存在，仅文本快照 + 数值复刻）；③隔离 A 库→B 库恢复前后实体数量/锚点/可用性对照；④SAF 授权失效重关联；⑤恢复/导入取消不污染原库；⑥`LibraryRestore.commit()` 文件落盘不受 DB 事务保护（失败留孤儿文件）、`BackupActivity.doImport()` 无取消入口（运行时本批未改）。
- **静态已证**：6 份合成样本经独立解包/哈希重算属实；`validateStructure` 接受 1..6、v7 拒绝；`BackupCompatibilityTest` 106 项 PASS。
- **绝不外推**：v4/v5 样本只改了 `schemaVersion` 数字、结构同 v6，仅证明"结构层接受"，**不证明旧备份可恢复**；合成样本不是真实 SAF 导出，不是 ol037 本体。
- **关闭条件**：具备目标设备 + ol037 本体后另开端到端验收轮，并单开一轮修事务边界与取消。
- **【2026-11-27 真机回环取证：发现新的真实 FAIL（非静态推断）】**：`deliverables/evidence-data01-e2e/`（REPORT.md + `roundtrip-v6.zip` + A-base/B-restored DB/prefs 快照 + 30+ 截图）。
  - A 库 4 本（1 本本地 `welcome.txt` + 3 本 SAF「添加文件」引用书），真实 SAF 导出成功（17 条目、schemaVersion=6），但 UI 明确「3 个书文件缺失，已跳过」，zip 内 FILE 段只有 `files/welcome.txt`。
  - 卸载重装隔离包后空库恢复：DB/prefs 逐项一致（书数 4、`progress_edit=3`、锚点 `3775`/`0.44444445`、1 条书签、174s 时长、3 条 sessions、17 项 prefs 零差异），**但 3 本 SAF 书全部报「应用书库副本不存在或不可读」**，`books.file` 被填成 `<id>.txt` 而文件不存在；仅 welcome 可读可翻页。
  - 根因：`LibraryBackup.java:112` 只从 `getFilesDir()/books/<record.file>` 取本体，SAF 引用书 `file` 为空、本体在 `book_references.source_uri`；`LibraryRestore.writeRow()` 因 `books.file` 属 regenerate 字段回退成 `<id>.txt`。属导出侧漏打包，不是恢复逻辑损坏数据。
  - 同时通过：同库重复恢复幂等（「恢复完成，共 4 本书。」不翻倍）、确认框取消不污染、3 份损坏包均中止未 commit、v4/v5 合成样本仅结构层接受（不证明 ol037 可恢复）。
  - BLOCKED：ol037 本体仍缺；SAF 授权单项撤销入口在 MIUI 未定位（卸载丢授权致书打不开已实证）；事务孤儿文件注入点造不出。观察项：恢复中按返回键会中断 worker，busy 未卡住。
  - **修复与关闭**：`backup-saf-fix-dev` 在 `2ef87ba` 修复导出侧——本地文件缺失时查 `book_references.source_uri`，只接受 `content://`，用 `ContentResolver.openInputStream` 读完整字节写入 `files/<id>.<ext>`；新增纯 JVM `BackupBookFiles.extensionFor()` + 30-check 测试，core **83/83 全绿**，恢复路径与 build.gradle 零改动。
  - **【2026-11-27 真机复验：原 FAIL 改判 PASS】**：证据 `deliverables/evidence-data01-fix-verify/`（REPORT.md + roundtrip-v6fix.zip + B-open-1..4 截图 + DB/prefs 快照）。中途两次 502 传输层故障，按断点续做，未伪造结论。
    - 导出：「导出完成，共 20 个条目。」**无「书文件缺失，已跳过」**（修复前 17 条目 + 3 缺失）；zip 4 个 FILE 段（`welcome.txt` 2368B、`three-chapters` 93791B、`manual-gb18030` 82B、`edit-131072` 131072B），每个条目 zip 内 SHA = manifest 声明 = 设备原夹具 SHA，三方一致；16 DATA 段齐全、schemaVersion=6。
    - 空库恢复：「恢复完成，共 4 本书。」，`files/books/` 落盘 4 文件；**4 本逐本打开并翻页全部 PASS**（含上次 FAIL 的 3 本），无一本报「应用书库副本不存在或不可读」。
    - A→B 对照：书数 4→4、id/title/sha256 逐本一致、progress 3→3、offset 3856→3856、lineFraction 0.8095238→0.8095238、锚点逐字一致、书签零差异；`book_references` 3→0（SAF 授权属设备字段未导出，正确）；`books.file` 三本 SAF 书由空改为真实存在的 `<id>.txt`。reading_time 185s→336s / sessions 1→2 的差异来自本轮逐本打开翻页的新增时长，基线 preserved，非恢复差异。
    - 回归：同库重复恢复「恢复完成，共 4 本书。」不翻倍；`corrupt-bad-hash.zip` 仍「备份校验失败，已中止（未写入任何数据）」、书数 4→4。
  - **剩余未关闭**：ol037 历史本体（本机不存在，v4/v5 合成样本只证明结构层接受，不证明旧备份可恢复）；事务孤儿文件注入点造不出；SAF 授权失效重关联闭环未定位 MIUI 单项撤销入口。**当前版本端到端回环已关闭，历史兼容仍是发布前需决策的残留风险。**

### 附：EDIT-1 真机取证结论（2026-11-27，已放行，非阻塞）
- **性质**：独立真机 QA 在 `25102RKBEC`（Android 17 / API 37 / 1200×2608）构建 HEAD `ef474ed` 隔离包 `org.openleaf.reader.readerqa062edit`（vc73/0.61.0，applicationIdSuffix 由 init script 注入；APK SHA `d41bec6c…09ff`），全程只碰合成夹具，未改源码、未提交、`git status` 干净，取证后隔离包已卸载，`readerqa060` 未动、标准包未装。证据：`deliverables/evidence-edit01/`（REPORT.md + hashes.txt + 26 张截图 + 4 份 prefs 快照）。
- **硬门槛（非首屏编辑 → 覆盖保存 → 重开仍在原位）—— PASS，偏差 0**：
  - 编辑前：第 2 章（全书 3/5 节）、`全书 23%`、可见首行 `第2章 长章与共享锚点` + `[MARK-2-B] 唯一行标记：第2章起点`、`anchor=…|2|-1|8217|189|1|0.0|0`（src:7982）。
  - 编辑：`[MARK-2-SPLIT-2]`→`[MARK-2-SPLIT-22]`（+1 字符），点「保存并返回阅读」→ 确认覆盖 →「原文件已保存并校验」。
  - 保存后：仍 `第2章 … 3 / 5`、`全书 23%`，页面上直接可见 `[MARK-2-SPLIT-22]`；`anchor=…|8218|190|…`（src 仍 7982，节内 189→190）。
  - `am force-stop` 冷启动重开：仍 3/5、23%，prefs 未再变。文件 93790→93791 字节，BOM `efbbbf` 保留，CRLF 1153 组前后一致。
- **其余通过项**：可写 SAF 覆盖 + 另存（原件 SHA 不变）；保存前外部改写真被拒（CONFLICT，编辑器不关、草稿在、原件 SHA 不变）；128 KiB 边界（131072 整字节保存后 SHA 与本地独立计算逐字节一致；131073 打开即拒、零写入，无静默截断）；BOM/CRLF/GB18030/UTF-16 编辑回读后编码未被改写；旋转保留草稿与编码；返回放弃草稿后原件不变；哈希对照表齐全。
- **两项 BLOCKED（是"这台设备造不出条件"，不是功能判定，不得反推为 PASS）**：
  1. **只读 provider 分支从未触发**：①书架「添加文件」只请求 READ 却仍拿到写授权；②把源放到目录树之外 `/sdcard/Download/` 再导入仍能覆盖（`2a4b6c05…→11bc642c…`）；③`chmod 444` 被 FUSE 忽略。`LocalTextEditorActivity` 的「没有原文件写入授权，请另存副本」分支本轮**无设备证据**，仅有静态代码路径。
  2. **写后读回失败未命中**：设备端并发写循环会被"保存前哈希前置校验"先拦成 CONFLICT；`save()` 内写→回读间隔毫秒级，adb 无法稳定命中；本机只有 externalstorage / fileexplorer 两个 provider，无"写后内容被转换"的行为。「提供器保存后的内容不一致」分支**无设备证据**。
- **观察项**：编辑中 >32K 字符草稿被杀进程不恢复（`SaveSession` 只保 in-flight 保存，草稿走 bundle 32K 上限），属已知限制，页面已如实提示；§4 记入。

### 附：A11Y-1 真机取证结论（2026-11-27，已放行，无 FAIL）
- **性质**：独立真机 QA 在 `<真机序列号>`（Android 17 / density 480 ⇒ 1dp=3px）构建 HEAD `ef474ed` 隔离包 `org.openleaf.reader.a11y062`，55 张截图 + 109 份 `uiautomator dump` + TalkBack logcat，未改源码、未提交、`git status` 干净，取证后隔离包已卸载。证据：`deliverables/evidence-a11y01/`（REPORT.md、dumps/、baseline.txt）。
- **三宽度 / 三倍率**：320/360/412dp（`wm size` 回读 960/1080/1236×2608，density 恒 480）下按钮 `right≤屏宽`、`bottom≤2608`，无裁切/重叠/挤出，翻页/返回/滚动/面板开关均可用；倍率 1.0/1.3/2.0（原值 1.1 已还原）按钮最小高度 144/144/149px，均 ≥48dp，2.0 下排版面板上滑 4 次后 8 项全部可点。
- **48dp 实测**：工具栏、页脚三按钮、搜索四按钮、排版 8 项、控制选项、插件按钮最小高度均 144px（48dp）或以上，未见低于下限的有效按钮。
- **desc 逐项**：搜索四按钮 / 阅读方式切换后同步（**无重复前缀，`28f7d50` 修复未复发**）/ 自动翻页状态同步 / 排版项-0~7 / `motion` 与 `immersive` 禁用原因 / 面板关闭按钮 / 插件按钮（含插件名）全部 PASS。TalkBack 已安装启用并实际 DPAD 聚焦，朗读文本按 focused 节点 desc 记录（logcat 无 TTS 字幕，属系统限制）。
- **两项 BLOCKED（非产品缺陷）**：①`mode` 禁用原因：设备上无 EPUB，自建最小合法 EPUB（1948B）导入成功但 `EpubActivity` 的「阅读设置」只有 8 项、无「阅读方式」按钮，无法观察；②插件「取消」按钮 desc：该按钮只在 worker 读取期间短暂出现，合成 TXT 亚秒级读完，6 次连续 dump 均落到结果页。
- **观察项（未实现，不是通过）**：焦点回退——关闭面板/返回键退出后 dump 均无 `focused="true"` 节点，焦点未回到触发按钮；但触摸单次点击仍可打开面板，不需二次点击。代码注释明确未加 `OnDismissListener`，按体验影响登记，不写为"已通过"。
- **对比度**：320dp + 1.3 倍视觉复核通过；**非像素测量**，像素级 AA 由 `ThemePaletteTest` 锁定。

## 4. 已知问题（Known Issues，非本批修复）
- EDIT-1：只读 provider 拒绝分支与写后读回失败分支**无设备证据**（上述 BLOCKED），发布前若无法补验，应作为"静态已保证、运行时未触发"的残留风险登记，不建议改写为已验证。原文未超 32K 的草稿旋转保留已实测；>32K 丢失属设计限制。
- READ-1 D：超高行在横向分页态独占一页但底部被裁剪、不可读；修复需改分页触摸禁用逻辑，风险超批次。默认滚动模式不受影响。
- A11Y-1：焦点回退**实测未实现**——关闭面板/返回后 dump 无 `focused="true"` 节点，焦点未回到触发按钮；触摸单次点击仍可打开面板，不构成功能阻断。代码注释已说明未加 `OnDismissListener`，若要闭环需另开一轮并评估对话框按钮作为上游触发者的场景。
- DATA-1：SAF 授权失效后无重关联入口——卸载丢失授权致 SAF 书打不开已真机实证，MIUI 未找到单项撤销入口形成闭环；ol037 历史本体仍缺。事务边界孤儿文件造不出注入条件（已观察 files/books/ 无残留，但不构成事务证明）。
- QA-1：t02build 前置与 CRLF 规范化尚未纳入 runner 自动化，干净新环境非开箱即用（非阻断）。

## 5. 发布判定与下一步
- **判定**：A 批五卡**当前版本全部设备放行**。READ-1 C 证伪关闭；EDIT-1 硬门槛偏差 0；A11Y-1 无 FAIL；**DATA-1 原 FAIL 已由 `2ef87ba` 修复并经真机复验改判 PASS**（20 条目、4 FILE 段、空库恢复 4/4 可读可翻页）。**仍建议不自动发包**：ol037 历史备份本体不存在，v4/v5 只证明结构层接受，历史兼容未闭环；是否接受该残留风险需产品决策。方案 §3「读写/恢复硬门禁」在当前版本口径下已满足。
- **设备状态（2026-11-27）**：READ-1 C、EDIT-1 九项、A11Y-1 全场景、DATA-1 首轮 + 修复复验均已取证。设备已收尾（隔离包卸载、`screen_off_timeout=30000`、标准包未装）。剩余：①ol037 历史本体兼容（需提供本体）；②READ-1 无句末标点硬换行专用夹具；③EDIT-1 只读 provider / 写后读回失败两条分支；④DATA-1 事务孤儿文件与 SAF 授权失效重关联闭环；⑤A11Y-1 焦点回退（观察项）。Android 12 MuMu 目标设备仍不在线。
- **提交链**：`12aaed2 → 5bb56ed → e98a969 → 859cb14 → c26bddd → 28f7d50 → ef474ed → 2ef87ba → f490ab2`（`2ef87ba` 为 DATA-1 SAF 备份修复，`f490ab2` 为版本 bump）。
- **发布决策（用户 2026-11-27 选择方案 ①）**：接受 ol037 历史兼容残留风险，按当前版本发包。发布说明必须明写「ol037 及更早版本的备份恢复未做真实本体验证；v4/v5 合成样本仅结构层接受」，并把它列为下一版 top priority。
- **构建门禁结果**：core 83/83 PASS；`assembleDebug` BUILD SUCCESSFUL；标准包 SHA `9f644d83…1bb0ed`。构建环境说明：项目路径含非 ASCII，需要临时把 `android.overridePathCheck=true` 写入 `gradle.properties` 并用仓库外 init script 打开 `buildConfig`；**两者都已还原/未入库**，提交里只有 `app/build.gradle` 的版本号变更。
- **已推送（用户选「推新分支」）**：`reading-ui-061` → `origin/reading-ui-061`，远端 HEAD `f490ab2e11ac151fa679f60bb45513aa16b6f59c`；`main` 未动。PR 入口：`https://github.com/xiangjianwuyan/openleaf/pull/new/reading-ui-061`。
- **EDIT-1 残留风险**：只读 provider 拒绝、写后读回失败两条分支在该 ROM 上无法构造，**只有静态保证、无运行时证据**；发布说明不应宣称二者已验证。若必须闭环，需找一台能造出只读 DocumentsProvider 的设备（或用自建 provider 测试桩另开一轮）。
- **READ-1 C 观察项**：现有夹具只覆盖"显示偏移≈源偏移"退化情形；若要彻底排除"大量无句末标点硬换行段落"的漂移，需补专用夹具再测一轮。
- **后续批次**：B（INDEX-1/LIB-1/UI-2）、C（PLUG-1）、D（MEDIA-1）按方案进入条件另行排期，不因本批静态通过而提前启动。

## 6. 验收记录（方案 §3 模板）
```
任务ID | 基线/候选SHA | 设备/API/字体/方向 | 夹具SHA | 前置与动作 | 预期 | 实测 | 证据 | 结论 | 回退项
QA-1   | 12aaed2/5bb56ed | 无目标设备 | MANIFEST 212626bd… | 生成夹具×2 | SHA一致 | 12/12一致 | validation/fixtures | 静态PASS | 设备待采
READ-1 | 5bb56ed/e98a969 | 25102RKBEC/17/1200x2608 | 同上 | reflow ON/OFF 对照+重建 | 无reflow特有漂移 | ON/OFF收敛同位置 | evidence-read01-reflow | C证伪-观察项 | D超高行
EDIT-1 | e98a969/859cb14 | 25102RKBEC/17/1200x2608/竖+横 | 12/12 MANIFEST OK + 自建 6 条 | 非首屏编辑→覆盖保存→冷启动重开；外部改写；128KiB；BOM/CRLF/编码；旋转/放弃草稿 | 回原位且不丢设置 | 偏差0（3/5节、23%、src7982，节内189→190）；7项PASS | evidence-edit01 | 设备PASS | 只读provider/读回失败BLOCKED
A11Y-1 | 859cb14/28f7d50 | 25102RKBEC/17/320,360,412dp/1.0,1.3,2.0 | 同上 | 三宽度+三倍率+48dp bounds+desc+TalkBack | 无裁切、≥48dp、desc同步 | 无FAIL，按钮最小144px，desc 12项PASS，焦点回退观察项 | evidence-a11y01 | 设备PASS | 焦点回退未实现；2项BLOCKED
DATA-1 | ef474ed/2ef87ba | 25102RKBEC/17/真实SAF导出+卸载重装 | roundtrip-v6fix.zip SHA cd238253… | 首轮发现漏打包→修复后真机复验 | 书与文件本体均可用 | 20条目/4 FILE段；空库恢复4/4可读可翻页；A→B零差异；幂等/损坏包PASS | evidence-data01-e2e + evidence-data01-fix-verify | 原FAIL改判PASS | ol037本体；事务孤儿文件
```
