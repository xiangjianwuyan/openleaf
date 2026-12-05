# B 批 1000 本性能门禁：可执行采样口径方案（只读研究，未采样）

- 作者：data01-e2e-qa
- 性质：**方案设计 + 取证准备**，本轮未改源码、未装/卸包、未跑真机采样、未碰用户真实文件
- 状态：门禁当前 **BLOCKED**；本文只回答"加了 debug 计时钩子之后到底怎么测"，不预填任何性能数值

## 0. 三点结论（先给 team-lead）

1. **夹具导入路径：可行（需格式转换，但无需 FILE 段、无需 1000 个真实书文件）**。夹具 `{"schema":1,"count":1000,"books":[...]}` 与备份 `{"table":"books","columns":[...],"rows":[...]}` 格式不同，需脚本转换；转换后打包成只含 `data/books.json` + `manifest.json` 的 v6 zip 走现有「从备份恢复」UI 即可。`BackupManifest.validateStructure` **不要求 16 段齐全**，`LibraryRestore.writeRow` 对无 `file` 列的书**自动填 `<sourceId>.txt`**，故 1000 条纯元数据能变成 1000 条独立书库记录。
2. **计时钩子真实行号**（`app/src/main/java/org/openleaf/reader/MainActivity.java`，HEAD e5b38d6）：
   - START = **648 行** `final long request = ++libraryRequest;` 之后（主线程）
   - END = **721 行** `populateShelf(...)` 调用返回之后（UI 线程回调内）；`populateShelf` 方法体为 746–802 行，"首屏卡片完成"即 767–779 行 addView 循环结束、方法返回
   - 跨线程（648 主线程 → worker → 721 UI 线程），必须用 `SystemClock.elapsedRealtime()` 单调时钟打点，并用 `request == libraryRequest` 过滤被丢弃的过期渲染
3. **设备环境：当前无法登记出完整的两套**。`9c35911a` 在线但实为 Android 11 / Redmi K20 Pro / 1080×2340 / 440dpi 且**装了标准包 `org.openleaf.reader`**（非 Android 12 MuMu，非指定设备，一律不碰）；Android 17 真机 `<真机序列号>` 当前**离线**。MuMu 路径与真机采样均需 team-lead 先恢复设备后登记，详见 §3。

---

## 1. 夹具进书库的可执行路径

### 1.1 格式差异（必须转换）

| | 夹具 `library-1000/books.json` | 备份 `data/books.json` |
|---|---|---|
| 顶层 | `{"schema":1,"count":1000,"books":[...]}` | `{"table":"books","columns":[...],"rows":[...]}` |
| 单行字段 | `id,title,format,sha256,size,added` | `id,title,format,file,added,sha256,order_index,media_type,page_count,cover_entry` |

转换只需把 `books` 数组改写成 `rows`：`columns` 直接复用备份样例的 10 列；`id/title/format/sha256/added` 从夹具取值；`file/order_index/media_type/page_count/cover_entry` **可全部省略**（见 1.2）。`size` 备份列里没有，忽略即可。

### 1.2 为什么不需要 1000 个真实书文件（源码依据，只读核实）

- `BackupManifest.validateStructure()`（`app/src/main/java/org/openleaf/reader/core/BackupManifest.java:111`）：只校验 `schemaVersion∈[1,6]`、路径安全/不重复、`sha256` 格式、`size>=0`、`kind` 非空、`part` 合法（`Part` 枚举含 `LIBRARY/CATALOG/ARCHIVE`）——**没有"必须含哪些表"的约束**。所以只放 `data/books.json` 一个 DATA 段即可过预检。
- `LibraryRestore.writeRow()`（`LibraryRestore.java:293-299`）：books 表若 `file` 为空且 row 未带 file 列，自动 `values.put("file", sourceId + ".txt")`；`order_index` 缺失自动赋值。故 1000 条无 file 列的行都能写入 books 表，得到 1000 条独立书库记录。
- `BookStore.all()`（`BookStore.java:201-211`）：`db.query(TABLE_BOOKS, ..., order_index ASC, added DESC, id ASC)` 全表**无 LIMIT**，1000 条全部进入 `renderShelf()` 的 `books` 列表 → 满足门禁语义。
- id 重映射：1000 个 `lib1000-0000..0999` 作为 source id，`planIdMap` 按 sha256 查目标库；空库只有内置 welcome（sha256 不同）→ 每条生成新 UUID，保留 1000 条独立条目。夹具 5 种 sha256 重复不影响条目数（按 source id 为 key）。
- **封面边界（必须写清）**：`addBookTile()`（`MainActivity.java:1042-1054`）仅在 `metadata.coverName` 非空时调 `CoverFiles.preview()`；夹具没有 `book_metadata.json`/封面图，故**这套夹具不会触发封面解码**，只覆盖"书库渲染/排序/分页/缺图占位"路径。T06 的每页 ≤4 次封面预算由插桩 PASS 5 覆盖判定层，不在本套夹具的 UI 采样范围；若门禁要求覆盖封面解码，需另造带 cover_entry + jpg + FILE 段的夹具（超出当前夹具，标 BLOCKED 子项）。

### 1.3 逐步操作（预计耗时为粗估，需实测校准）

| 步 | 操作 | 预计耗时 | 碰用户文件？ |
|---|---|---|---|
| 1 | 写转换脚本（Python/JDK 均可）：读 `library-1000/books.json` → 输出 `{"table":"books","columns":[10列],"rows":[1000条]}`，sha256/size 逐条保留 | 写 5–10 分钟，运行 <1 秒 | 否，只读夹具 |
| 2 | 打包 v6 zip：仅 `data/books.json`（转换后）+ `manifest.json`。manifest：`{"schemaVersion":6,"createdAt":<ms>,"app":"OpenLeaf/0.63.0","entries":[{"path":"data/books.json","kind":"DATA","sha256":"<转换后文件的sha256>","size":<字节数>,"part":"LIBRARY"}]}`；sha256/size 必须与实际字节一致（sha256 不符会 fatal，见之前 corrupt-bad-hash 回归） | <1 分钟 | 否 |
| 3 | 校验本地：`sha256sum` 对照 manifest；`unzip -l` 确认仅 2 条目 | <1 分钟 | 否 |
| 4 | `adb push <zip> /sdcard/Download/ol-data01-probe/perf-1000-v6.zip`（只写合成夹具目录） | 秒级 | 否 |
| 5 | UI：关于 → 从备份恢复 → 选 `perf-1000-v6.zip` → 确定 → 开始校验并恢复。预期文案「恢复完成，共 1000 本书。」；书库应显示 1001 本（含内置 welcome） | 恢复本身约几十秒（1000 行插入 + 预检），需实测 | 否 |
| 6 | 核对：DB `SELECT count(*) FROM books` 应为 1001（或空库基线 1000）；书库「全部书籍 · N 本」；随机翻页确认 25 页（ITEMS_PER_PAGE=40） | 1–2 分钟 | 否 |

**注意**：恢复前必须是空库（新装/清数据的隔离包），否则夹具的 5 种 sha256 若命中已有书会复用其 id（不影响 1000 条数，但会让"冷启动书库"混入其他书）。建议为 perf 单独装一个隔离后缀包（如 `.perfbase` / `.perf064`），与 b064 功能取证包分开。

### 1.3a 夹具准备（已本地完成，未碰设备）

| 项 | 值 |
|---|---|
| 转换脚本 | `openleaf-qa-c0b6e3/validation/fixtures/library-1000/build-restore-zip.py`（新增，留作未跟踪文件，team-lead 统一提交） |
| 生成命令 | `python build-restore-zip.py --out deliverables/evidence-b064-device/library-1000-restore.zip` |
| zip 路径 | `deliverables/evidence-b064-device/library-1000-restore.zip` |
| zip SHA-256 | `4570df7dedef8fcfc1b4513d244c724d2db3e1568e419409ed3f7ce7bf39eb02` |
| books.json SHA-256 / size | `9b7bab554f62aaa2a62907a978e7c682bdfa460e5ac76405184a1414a51c5636` / 236031B |
| 可重复性 | 连续两次生成到不同路径，zip SHA-256 完全一致 |
| 自检报告 | `deliverables/evidence-b064-device/library-1000-restore.selftest.txt` |
| 自检结论 | **PASS**：zip 恰好 2 条目、manifest sha256/size 与实际字节一致、rows=1000 且 id 唯一、字段非空、无 file 列；纯 JVM `BackupManifest.validateStructure` 校验 schemaVersion=6/1 条目/0 issue/0 fatal |
| 真机导入 | 未执行（设备 <真机序列号> 离线），待恢复后按 §1.3 步骤 4–6 实测 |

zip 内 manifest：`{"schemaVersion":6,"createdAt":1700000000000,"app":"OpenLeaf/0.63.0","entries":[{"path":"data/books.json","kind":"DATA","sha256":"9b7bab55…","size":236031,"part":"LIBRARY"}]}`

### 1.4 备选路径（当前不可行，记录备查）

- "逐条走 debug 导入钩子"：当前代码**不存在**这样的钩子；需工程师在 debug 源集新增（例如从 assets 读 books.json 批量插入）。本方案不依赖它，首选路径 1.3 的备份恢复。
- 直接用夹具 `books.json` 替换应用 DB：需 root/`run-as` 写库且要处理 WAL/迁移，风险高、不推荐。

---

## 2. 冷/热启动精确定义 + 计时钩子规格

### 2.1 源码真实行号（HEAD e5b38d6，`MainActivity.java`）

| 项 | 行号 | 代码 |
|---|---|---|
| `renderShelf` 定义 | 643 | `private void renderShelf(LinearLayout list, boolean scrollTop)` |
| **START 打点** | **648** | `final long request = ++libraryRequest;` —— 在其后记 `start=SystemClock.elapsedRealtime()` |
| worker 查库 | 657–720 | `store.all()` / 排序 / 过滤（`request != libraryRequest` 在此丢弃） |
| UI 回调 | 719–725 | `runOnUiThread(() -> { ... populateShelf(...) ... })` |
| **END 打点** | **721 之后** | `populateShelf(list, folders, books, ...)` 调用返回后立刻记 `end=SystemClock.elapsedRealtime()`（此时首屏卡片已 addView 完） |
| `populateShelf` 定义 | 746 | 方法体 746–802；addView 循环 767–779；方法返回约 802 |
| 冷启动触发链 | 97 → 396 → 445 | `onCreate(97)` → `library()(396)` → `renderShelf(list,false)(445)` |
| 热启动触发候选 | 451 / 476 / 785 / 794 | tab 切换、筛选变化、翻页后的 `renderShelf` 调用 |

### 2.2 钩子实现建议（给工程师）

- 仅 debug 源集（如 `app/src/debug/java/.../ShelfTiming.java`），生产包零影响；用 `SystemClock.elapsedRealtime()`（单调，不受系统时间调整影响）。
- START/END 必须带 `request` 号（648 行的 `libraryRequest`），只在 END 处 `request == libraryRequest` 时输出一条样本；被丢弃的过期渲染不记。
- 输出格式建议 logcat：`Log.d("PERF_SHELF", "request=" + request + " ms=" + (end-start) + " books=" + books.size() + " page=" + bookPage + " mode=" + mode)`；`mode` 由测试脚本按触发方式标注（cold/hot），或钩子内根据是否首次渲染判定。采集：`adb logcat -s PERF_SHELF -v threadtime`。
- 计时边界与 README 口径一致：从 `libraryRequest++` 到 `populateShelf()` 首屏卡片完成；**不含** `addContinueCard()` 单独计时（它在 populateShelf 内 768 行，已自然计入总区间——若 team-lead 要严格排除，需在钩子中记录其耗时并扣除，建议先不扣、保持口径单一）；不含后续滚动加载。

### 2.3 冷/热定义（可执行）

- **冷**：`adb shell am force-stop <pkg>` → 确认进程已死（`ps -A | grep <pkg>` 无结果）→ `adb shell am start -n <pkg>/org.openleaf.reader.MainActivity` → 应用从 `onCreate` 构建书库并触发 445 行 `renderShelf` → logcat 取该次 `PERF_SHELF`。每次采样前必须确认进程真的退出，否则不是冷启动。设备重启不是必需（force-stop 足够，README 定义"进程被杀后重新打开"）。
- **热**：应用已在前台、书库已渲染过一次 → 切 tab（书库 →「◎ 发现」→「▤ 书库」）或在进程内触发二次 `renderShelf`（如改筛选/翻页）→ 取新一条 `PERF_SHELF`。判定"进程未重启"：`ps` 中 PID 与冷启动相同。
- 每类 20 次，交替或分批均可，但**每次必须从 logcat 抓到对应 request 的一条样本**，缺样本不补数、不猜数。

---

## 3. 设备与环境变量登记

### 3.1 当前实况（只读核实）

| 设备 | 实况 | 结论 |
|---|---|---|
| "Android 12 MuMu 模拟器" | adb 在线的 `9c35911a` 实测 `ro.build.version.release=11`、`ro.product.model=Redmi K20 Pro`、1080×2340/440dpi、装**标准包** `org.openleaf.reader` | **不是**题述 MuMu；且装标准包（红线：不碰）。该路径 **BLOCKED**，需 team-lead 提供真正的 MuMu serial 并确认其装的是隔离包 |
| Android 17 真机 `<真机序列号>` | 本轮多次在线/离线反复；分辨率 1200×2608/480dpi；当前掉线 | 采样前需恢复在线并确认 b064/基线隔离包在位 |

### 3.2 采样前必填登记表（缺项不采样）

| 字段 | 要求 | Android 17 真机（待恢复后填） | MuMu（待接入后填） |
|---|---|---|---|
| serial | 明确 `adb -s <serial>`，禁止裸 `adb shell`（会打到错误设备） | <真机序列号> | 待定 |
| 系统版本/机型 | 记录即可 | Android 17 / 25102RKBEC | 待定 |
| 分辨率/dpi | 记录即可 | 1200×2608 / 480 | 待定 |
| 字体倍率 `font_scale` | **必须固定**（建议 1.0；若采 1.3× 需单独一组并注明） | 待测 | 9c35911a 实测 1.0（但非指定设备，仅参考） |
| 动画开关 `window/transition/animator_duration_scale` | **必须固定**（建议全部 1.0 或全部 0，两种不可混采） | 待测 | 9c35911a 实测 1.0/1.0/null（仅参考） |
| 插电状态 | **必须固定**（建议 USB/AC 插电，避免调频波动） | 待测 | 9c35911a 实测 USB powered、level 90（仅参考） |
| 屏幕常亮 | **必须固定**（`screen_off_timeout=600000` 采样期间，收尾还原初值） | 待测 | 待测 |
| 被测包 | **必须固定**（同一 debug 包、同一后缀，采样中不重装） | b064 或基线包 | 待定 |

---

## 4. 门禁判定口径（候选，不预填数值）

- 样本：冷 20 + 热 20，**原始 40 个数值全部随报告附上**（含每次的 request 号、mode、books 数、时间戳），不得以单点或均值代替。
- 统计：中位数（排序后第 10/11 个平均）；P95 用**最近秩法**——排序后取第 `ceil(0.95*20)=19` 个值（N=20 时即第 19 大）。方法需在报告写明，不可中途更换。
- 候选阈值：`P95(B批) ≤ P95(基线) × 1.10`。
- **基线来源（关键，禁止凭空填数）**：必须在**未改动的 0.63.0 基线包**上，用**同一夹具、同一设备、同一环境变量、同一钩子实现**独立采一遍：
  - 实现路径：工程师在 0.63 基线提交（如 `e5b38d6` / main `a00dc5b`，tree 相同）的 debug 源集加同样计时钩子，构建独立后缀包（如 `.perfbase`），不混入 B 批代码；
  - 若 team-lead 拟用既有数值（如历史 CI 数据）当基线，必须给出数值出处 + 设备/夹具/口径一致性证明，否则不采信；
  - 基线未产出前，门禁维持 BLOCKED，不判 PASS/FAIL。
- 异常值处理：单次 > 3×中位数时标记 outlier 并保留原始值，检查 logcat 有无 GC/ANR/后台干扰；**不擅自删除样本**，若确认环境异常则整轮重采并在报告写明原因。

---

## 5. 风险与回退

| 风险 | 处置 |
|---|---|
| 恢复 1000 条失败 / 书数不是 1000 | 停，报告 BLOCKED/FAIL 与日志；不编数；检查 manifest sha256/size、空库前提 |
| 计时钩子未产出样本 / logcat 抓不到 | 整轮标 BLOCKED，写尝试路径；不用 `am start` 墙钟时间冒充内部区间 |
| 数值异常波动 | 见 §4 outlier 处理；不删数 |
| 设备物理离线（曾发生） | 立即停，不空转、不猜；恢复后再采 |
| 误操作其他包 | 所有 adb 命令显式 `-s <serial>` 且只针对 `<pkg>`（b064 / 基线后缀包）；**不卸载、不安装任何包**；设备上的 `readerqa060/paragraphprobe062/focusqa062/paragraphqa062/epubfix0631` 及标准包 `org.openleaf.reader` 一律不碰 |
| 碰用户真实文件 | 只读 `validation/fixtures/`，只写 `ol-data01-probe/` 的合成副本；不读/改/删用户 Download 里的真实文件 |
| 仓库污染 | 不改源码、不提交；工作树状态与本轮初值一致 |

---

## 6. 附：交付清单（采样阶段，本轮未执行）

1. `perf-1000-v6.zip`（转换后的 books.json + manifest），sha256 与本地/设备一致
2. `perf-1000.md`：设备登记表、40 个原始值、中位、P95、基线出处与对比、PASS/FAIL 判定
3. logcat 原始日志（`PERF_SHELF` tag）随报告归档
4. 基线包的同口径采样记录（独立文件）
