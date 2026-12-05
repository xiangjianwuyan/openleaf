# READ-1 阻塞项 C 真机取证报告（重排锚点漂移）

- 取证日期：2026-11-27
- 设备：`25102RKBEC` / Android 17 / API 37 / 1200×2608 / 序列号 `<真机序列号>`（USB）
- 项目：`openleaf-ui-061`，分支 `reading-ui-061`，HEAD `ef474ed`（A 批全量静态改动已入），版本 0.61.0 / vc73
- 取证性质：**只读诊断**，未修改任何项目源码，未安装/覆盖标准包 `org.openleaf.reader`

## 0. 构建 / 装包结果

| 项 | 结果 |
|---|---|
| 隔离包 | `org.openleaf.reader.readerqa062`（vc73 / 0.61.0），由 HEAD `ef474ed` 全新构建 |
| 构建方式 | Gradle 8.13 + JDK17 + `-Pandroid.overridePathCheck=true --no-watch-fs --offline`，init script 注入 `applicationIdSuffix='.readerqa062'` |
| 首次构建失败 | 清理态下 `BulkFixtureProvider.java` 找不到 `BuildConfig`：AGP 8.13 清理构建默认不生成 BuildConfig。非源码缺陷 |
| 修复 | 在**构建 init script**（非项目源码）加 `android.buildFeatures.buildConfig = true` 后 BUILD SUCCESSFUL |
| 装包 | `adb install -r` 成功；设备原有 `readerqa060` 未改动，标准包始终未装 |
| 夹具 | `three-chapters-bom-crlf.txt`（UTF-8 BOM + CRLF + 三章 + MARK 标记）已推入 `/sdcard/Download/ol-reflow-probe/` 并导入 |

前置障碍：设备处于数字 PIN 锁屏，`adb` 无 root、`locksettings` 拒绝关锁。经确认由机主手动解锁后继续；并把 `screen_off_timeout` 临时调到最大以便取证（见"收尾"）。

## 1. 三步骤可视化对照

### 步骤 2 — 基线 reflow-before（reflow 开启，`paragraph_reflow=true`）
- 截图：`reflow-before.png`
- 章号：`第2章 长章与共享锚点 · 3 / 5`
- 可见首行：`第2章 长章与共享锚点[MARK-2-B] 唯一行标记：第2章起点`
- 可见末行：`[MARK-2-SPLIT-3] src:1 共享 key，切分页三。`
- 页脚：`全书 23% · 22 号字 · 本章已读完`
- prefs：`chapter=2, offset=0, anchor.source=8217, chapterCharOffset=189, atEnd=1, bottom=true, encoding=0`

### 场景 A — after-encoding（切 UTF-16）
- 截图：`after-encoding.png`
- 章号：`openleaf-source-… · 1 / 1`
- 可见文字：**全部乱码**（UTF-8 文件被按 UTF-16 解码），如 `䉛住嵋…`，无 MARK 标记
- 页脚：`全书 100% · 22 号字 · 本章已读完`
- prefs：`chapter=0, offset=46665, anchor.source=46895, atEnd=1, progress=100, text_encoding_=3`
- 判定：位置**未**回到 MARK-2-B，漂到 1/1 与 100%。但见第 3 节对照——**与 reflow 无关**。

### 场景 B — after-rule-rebuild（目录规则 保守→宽松，命中 2→129 行，重建为 1153 章）
- 截图：`after-rule-rebuild.png`
- 章号：`[MARK-2-SPLIT-3] src:1 共享 key，切分页三。 · 269 / 1153`
- 可见文字：`[MARK-2-SPLIT-3] src:1 共享 key，切分页三。`
- 页脚：`全书 23% · 22 号字 · 本章已读完`
- prefs：`chapter=268, offset=0, anchor.source=8217（未变）, chapterCharOffset=36, atEnd=1, rule_mode=2, override=true`
- 判定：`source` 原文偏移**保持 8217**、进度保持 23%；章号 3/5→269/1153 是分章数变化所致，标记段从 MARK-2-B 落到紧邻的 MARK-2-SPLIT-3。见第 3 节对照——**与 reflow 无关**。

## 2. prefs 关键值时序（完整表见 prefs-key-values.md）

| 步骤 | reflow | chapter_ | offset_ | progress | bottom | anchor.source | cco | atEnd | enc | rule |
|---|---|---|---|---|---|---|---|---|---|---|
| 基线 MARK-2-B | true | 2 | 0 | 23 | true | 8217 | 189 | 1 | 0 | - |
| A UTF-16 | true | 0 | 46665 | 100 | true | 46895 | 46895 | 1 | 3 | - |
| B 宽松重建 | true | 268 | 0 | 23 | true | **8217** | 36 | 1 | 0 | 2 |
| 中段基线（重开前） | true | 1 | 202 | 1 | false | 248 | 202 | 0 | 0 | - |
| 中段重开后 | true | 1 | 202 | 1 | false | 248 | 202 | 0 | 0 | - |
| 中段宽松重建后 | true | 8 | 0 | 1 | true | 250 | 29 | 1 | 0 | 2 |
| **对照：reflow OFF 中段基线** | false | 1 | 192 | 1 | false | 238 | 192 | 0 | 0 | - |
| **对照：reflow OFF 中段重建后** | false | 8 | 0 | 1 | true | **250** | 29 | 1 | 0 | 2 |

关键补充：每个场景前都已把位置重置回同一 MARK-2-B 段（A 重置见 `prefs-05-before-rule-rebuild.xml`，B 重置见同名基线）。

## 3. 判定依据（对照实验，决定性）

为区分"C（reflow 显示偏移当源偏移）"与普通分章/编码副作用，做了 reflow **关闭**的对照，从**同一位置**执行同一操作：

1. **编码切换对照**：reflow ON 与 OFF 切 UTF-16，结果逐字段完全相同——均为 `chapter=0, offset=46665, source=46895, progress=100, atEnd=1, lineFraction=0.35384616`。→ 该漂移由"UTF-8 文件按 UTF-16 重解码后整本变乱码/单章"引起，与 reflow 无关。
2. **规则重建对照（中段 `bottom=false`，即 C 的理论触发点）**：
   - reflow ON：基线 `offset=202(显示)/source=248` → 重建后 `chapter=8, source=250`，可见 `第1章 第6行 … 9/1153`
   - reflow OFF：基线 `offset=192(源)/source=238` → 重建后 `chapter=8, source=250`，可见 `第1章 第6行 … 9/1153`
   - 两者**收敛到同一原文位置 source≈250 与同一可见文字**。→ 重建后的章号/标记变化来自"分章数 5→1153、边界重切"，与 reflow 无关。
3. **单纯重开**：`offset=202/source=248` 重开后原样恢复（`prefs-08/09`）——印证"显示偏移全链路自洽，单纯重开不漂"。
4. **离线探针复算**：用真实 `ParagraphReflow.java` 跑夹具，`srcLen=36501 → displayLen=36487`（仅合并 **14** 字符）。夹具正文每行以句号 `。` 结尾，`canMerge()` 因句末标点返回 false，硬换行几乎不被合并，故显示偏移≈源偏移（`map[202]=206`，仅差 4）。因此该夹具**无法制造 C 理论机制所需的大幅显示/源偏移发散**。

## 4. 明确结论

**C 不成立（真机未观察到 reflow 特有的锚点漂移）——可降级为观察项。**

- 三项取证与两项对照均为真实设备数据（非源码推断）。
- 切编码/重建规则后出现的"位置变化"，在 reflow 开启与关闭下**表现一致**，因此不能归因于 `save()` 把显示偏移当源偏移这一 C 机制。
- 重建规则下 `anchor.source` 原文偏移保持一致（8217→8217；中段 248/238→250），锚点仍指向同一原文段落；章号变化是分章规则变更的必然结果。

置信边界：本夹具的重排合并率极低（14/36501），只覆盖到"显示偏移≈源偏移"的退化情形；对"大量无句末标点的硬换行段落"这一 C 真正危险场景未做真机覆盖。如需彻底关闭 C，建议补一个每行无句末标点、可被大量合并的专用夹具再测一轮（属新增观察项，非本次阻塞项）。

## 5. 新发现的相邻问题（与 C 区分）

1. **切编码违背对话承诺（非 C）**：对话框写"切换后回到原阅读位置"。选 UTF-16（对 UTF-8 文件是错误编码）后位置从 23% 漂到 100% 且正文乱码；reflow 开/关均如此。建议：错误编码组合应有检测/提示，或恢复时保留章内相对进度而非依赖 atEnd 源偏移落到整章末。
2. **重建规则后章号剧变**：1153 章下章号从 3/5 变 269/1153，虽原文位置未变，但用户可见"章号/标记段变了"易被误判为漂移。属体验问题。

## 6. 收尾

- 已卸载本次新装的隔离包 `org.openleaf.reader.readerqa062`。
- 设备原有 `org.openleaf.reader.readerqa060` 自始至终未改动；标准包 `org.openleaf.reader` 未安装、未触碰。
- 遗留在设备共享存储：`/sdcard/Download/ol-reflow-probe/three-chapters-bom-crlf.txt`（夹具，无害，可按需删除）。
- `screen_off_timeout` 因取证被临时设为最大（2147483647）；原值未记录，建议机主在 设置→显示→休眠 自行恢复习惯值。
- 项目源码零改动（`git status` 干净）。
