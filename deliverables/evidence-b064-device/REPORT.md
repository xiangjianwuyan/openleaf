# B 批（reading-batch-064）真机取证报告

- 取证人：data01-e2e-qa（独立真机 QA）
- 任务：UI-2 / LIB-1 五条真机路径 + 1000 本性能基线
- 取证时间：2026-11-28 00:5x
- 红线：不改源码、不提交、不动其他包（paragraphprobe062/focusqa062/paragraphqa062）、不装标准包、只用合成夹具、不碰用户真实文件

## 一、环境与前置核实（已完成）

| 项 | 实测值 |
|---|---|
| 设备 | <真机序列号>（25102RKBEC / myron，Android 17 / SDK 37，1200×2608，density 480） |
| 隔离包 b064 | 已安装（team-lead 预装），另有 paragraphprobe062/readerqa060/focusqa062/paragraphqa062（并发队友遗留，未动） |
| screen_off_timeout 初值 | **2147483647（异常超长）→ 已按 team-lead 要求还原为 30000 并记录** |
| 仓库 HEAD | e5b38d65d3a9fb5666b0726473e1f0deccca992a（backup-restore-tests-063 分支），**非** team-lead 描述的 d7b2538/reading-batch-064；但本任务用已装 b064 包取证、不构建，不依赖源码分支 |
| 插桩日志 | `deliverables/evidence-b064-instrumentation/instrumentation.log`：5 INDEX-1/LIB-1 checks PASS（字号/主题不改书结构、三入口 specId 一致、offset 单调、过期 spec 拒绝、封面每页≤4） |
| 取证清单 | `deliverables/OpenLeaf-B批-UI2-设备取证清单.md`（含 5 条路径的前置/动作/预期/截图位） |
| 1000 夹具 | **不在** `validation/fixtures/library-1000/`（该路径不存在）；实际在 `openleaf-qa-c0b6e3/validation/fixtures/library-1000/`（books.json 176452B + MANIFEST + README + GenerateLibrary1000.java） |

## 二、阻塞：设备物理离线（UI 取证与 perf 采样均受影响）

- 启动 b064 后设备出现 `NotificationShade` 焦点；执行解锁流程时 adb 报 `device '<真机序列号>' not found`。
- `adb devices -l` → `List of devices attached`（空）；`adb reconnect` → `no devices/emulators found`；连续 3 次重试均为空。
- Windows 设备管理器（PnP USB）查无 Android/ADB/myron 设备 —— **设备已物理断连**（USB 线松脱或设备关机），非 adb 服务问题。
- 因此：**5 条 UI 真机路径尚未执行，1000 本性能采样未开始**。按 team-lead 口径，不编造任何结果/数值，全部标 BLOCKED（设备不可达），待设备恢复后继续。

## 三、1000 本性能基线的口径风险（即便设备恢复也需先解决）

README 明确：
- 生产代码**未加任何计时钩子**，"采样依赖外部录屏/日志打点"；计时区间是 `renderShelf()`→`populateShelf()` 首屏完成——这是应用内部方法边界，无钩子时无法用外部工具精确对齐。
- 夹具是**纯元数据 books.json**，不构成 1000 本真实文件导入；要进书库需先包装成可恢复的备份或找到导入路径，且这会影响"冷启动"定义。
- 门禁状态本身写死 **BLOCKED**（基线数值由 QA 提供，未解冻前不填数、不发包、不判 PASS）。
- 需要先登记设备/分辨率/字体倍率/动画开关；冷 20 + 热 20 原始 40 个数值随报告附上。

结论：即使设备恢复，若无计时钩子或可靠外部打点，1000 本采样应如实标 BLOCKED 并写尝试路径，不编数值。

**源码核实（只读，未改）**：`app/src/main/java/org/openleaf/reader/MainActivity.java` 中 `renderShelf()`（643 行）、`populateShelf()`（746 行）之间仅有 `libraryRequest`（648 行）用于丢弃过期请求，**无任何 SystemClock/elapsed/计时日志输出**；全局搜 `PERF|TIMING|DEBUG_LOG` 无相关开关。证实 README 所述"生产代码未加计时钩子"，外部工具无法精确对齐该内部方法边界的计时区间。

## 四、设备恢复与超时

- 设备物理断连后由 team-lead 恢复，`<真机序列号> device` 再次在线、b064 已装。
- 本轮取证期间超时：开始 600000（上轮遗留），取证中保持 600000 防熄屏；**收尾还原 30000**（见第七节）。

## 五、UI-2 / LIB-1 五条真机路径结果

前置：用内置 welcome（4 章 TXT）与合成夹具 edit-131072.txt（ASCII，993 章，导入自 ol-edit01-probe）。输入中文受 adb `input text` NPE 限制，临时把 IME 从第三方 `cyime` 切到系统 `com.xiaomi.type` 后 ASCII 输入正常（收尾还原 IME，见第七节）。

| # | 路径 | 结果 | 截图 |
|---|---|---|---|
| 1 | 正文→更多→字号增大→关闭 | **PASS**：字号 22→24（+2），章节 2/4 不变，原字符「欢迎来到青简」仍在视区，正文即时重排；「更多」新增 5 项（字号减小 A−/增大 A＋/主题/可视选项/控制选项）全部可见 | `ui2-01-before.png`、`ui2-01-menu.png`、`ui2-01-after.png` |
| 2 | 正文→更多→主题→关闭 | **PASS**：主题「纸白」→「暖纸」，配色即时变化、原字符仍在，再开「更多」主题项显示「主题：暖纸（点击切换）」 | `ui2-02-before.png`、`ui2-02-menu.png`、`ui2-02-after.png`、`ui2-02-menu-after.png` |
| 3 | 正文→更多→可视选项→返回 | **PASS**：可视选项二级直达（无需再进阅读设置）、面板含字号/主题按钮（零回归），返回后章节 2/4、原字符「欢迎来到青简」与字号 24 均不变 | `ui2-03-menu.png`、`ui2-03-panel.png`、`ui2-03-after.png` |
| 4 | 书库浏览与筛选/0.49 清筛选/缺图占位 | **PASS**：「浏览与筛选」小标题可见；搜索词 "test" 在点「★ 珍藏」筛选后**仍保留**（「在珍藏中搜索 · 找到 0 本」），0.49 回归通过；「无封面」占位随滚动正确贴合书卡、无残留 | `lib1-browse-title-nocover.png`、`lib1-search-before-filter.png`、`lib1-filter-keeps-keyword.png`、`lib1-clear-filter-keeps-keyword.png`、`lib1-scroll-nocover.png` |
| 5 | 搜索过期提示（改编码/规则后点旧结果） | **BLOCKED（部分）**：已成功启动书内搜索 "MARK"（`找到 1 处 · 1 章 · 点击结果跳到正文`，结果片段 [MARK-128X] 可见）；但**无法在 UI 中造出索引 spec 变化**——「文本与网络→文本编码」选 UTF-8/GB18030 均未能切换（面板持续显示「自动检测」），按书章节规则入口未定位。**故未验证「点旧结果→提示『索引已变化…请重新查找』且不跳转」**。插桩 PASS 4（stale spec rejected）只覆盖判定层，不替代 UI 实测 | `expired-search-results.png`、`expired-01-encoding-dialog.png`、`expired-02-encoding-changed.png` |

> 操作 5 尝试路径（供复现）：edit-131072 正文含 MARK → 更多→查找→输入 "MARK"→搜索得到 1 处 → 返回阅读 → 更多→阅读设置→文本与网络→文本编码（试 UTF-8/GB18030）→再点旧结果。编码切换 UI 未生效（点选项后面板仍「自动检测」），可能该包对 ASCII 书禁切编码或输入面板吞点击；章节规则入口在书详情/排版面板均未找到。

## 六、1000 本性能基线：BLOCKED（按 team-lead 确认）

- team-lead 本轮明确：生产代码无计时钩子、夹具纯元数据，**保持 BLOCKED，只写尝试路径，不填数、不发包**。
- 尝试路径与依据见第三节：README 门禁写死 BLOCKED，`renderShelf()`→`populateShelf()` 内部方法边界无钩子，外部工具无法精确对齐；夹具非真实 1000 本导入；未登记字体倍率/动画开关（无意义，因不采样）。
- **未采任何数值、未声称通过。**

## 七、总表与收尾

| 项 | 结论 |
|---|---|
| UI-1 字号增大 | PASS |
| UI-2 主题 | PASS |
| UI-3 可视选项返回锚点 | PASS |
| LIB-1 标题/0.49/缺图占位 | PASS |
| 过期提示 UI | BLOCKED（部分：搜索可启动，索引变化造不出） |
| 1000 本 perf | BLOCKED（无钩子+纯元数据，按 team-lead 确认不采样） |

收尾：
- 超时：开始 600000 → **还原 30000**；IME：系统 `com.xiaomi.type` → **还原第三方 `cyime`**（记录的原值）。
- 隔离包 b064 保持 team-lead 预装状态（本任务未卸载/重装）；其他包未动；标准包未装。
- 仓库 HEAD `e5b38d6`，`git status` 干净（本轮初值的工作树污染 ` M app/build.gradle` + `?? .gradle-cache/` 已由 team-lead 按其承诺还原，非我所为）；源码零改动。
- 设备包：收尾时另有 `org.openleaf.reader.epubfix0631`（并发队友新装），非本轮安装、未触碰；b064 保持 team-lead 预装状态。
- 合成夹具：仅导入 edit-131072.txt 到 b064；用户真实文件未碰。

---

## 八、T09 重试（a1e396c 修复后）

- 前置：b064 已由 team-lead 用 T09 修复重建重装；插桩 `instrumentation-after-t09.log` 5/5 PASS（判定层，不替代 UI 实测）。设备恢复在线、超时 30000→临时 600000 防熄屏。
- 目标：搜 `MARK` 留 `searchHits` 在 ReaderActivity 内存 → 改文本编码触发 `reopenTextIndex()` 重建 → 验证 spec 变化时旧命中被清空、不再按旧章号跳。

### 实测步骤与结果（PASS）

| 步骤 | 观察 | 截图 |
|---|---|---|
| 1. 打开 edit-131072 → 更多→查找→搜 `MARK` → 点结果跳正文 | 顶栏显示「全书 · "MARK" · 1 / 1」，搜索导航模式激活、searchHits 在内存 | `expired-t09-01-search.jpg`、`expired-t09-02-jumped.jpg` |
| 2. 开编码对话框（更多→阅读设置→文本与网络→文本编码） | 当前选中 **GB18030**（证明上轮编码切换其实已生效，只是主面板文字缓存滞后误导为上轮 BLOCKED）；对话框**只有「取消」、无「确定」**，选项点即切换 | `expired-t09-03-encoding-dialog.jpg` |
| 3. **对照实验**：只开关面板不改编码（编码对话框点「取消」） | 导航「全书 · "MARK" · 1/1」**仍在** → 证明面板开关本身不清空 searchHits | `expired-t09-06-dialog-before-switch.jpg` |
| 4. 切编码 GB18030→UTF-8 触发索引重建，回正文 | 顶栏**不再显示**「全书 · "MARK" · 1/1」，变回普通章节导航「上一章/下一章」；旧 searchHits 被清空、导航不可点/无命中，不再按旧章号跳 | `expired-t09-04-after-switch.jpg`、`expired-t09-05-after-rebuild.jpg`、`expired-t09-07-nav-cleared.jpg` |

**T09 结论：PASS**。严格对照排除了"面板开关导致状态丢失"的干扰：不改编码导航保留，改编码导航清空——实测符合 T09「spec 变化→索引重建成功→清掉旧搜索命中」与 `moveMatch().stillValid()` 双保险。未发现仍按旧章号跳转或错误提示。

### 关于「点旧结果提示『索引已变化…请重新查找』且不跳转」（T03 判定层）

- 界面流程限制：改编码必须离开 BookSearchActivity 回阅读页设置，离开后该搜索结果页即销毁，无法在"同一批旧结果"上点击验证提示。因此本项无法独立 UI 实测；T03 的"结果回传时过期不跳"由插桩 PASS 4（stale spec rejected）覆盖判定层，本报告**不把插桩当 UI 实测**。
- T09 核心语义（spec 变化清空旧命中）已由上表 PASS 证明，故本重试整体判定 PASS。

## 九、T09 重试后最终总表

| 项 | 结论 |
|---|---|
| UI-1 字号 / UI-2 主题 / UI-3 可视选项 | PASS（上轮，未重做） |
| LIB-1 标题/0.49/缺图占位 | PASS（上轮，未重做） |
| 过期提示 UI（T09 重试） | **PASS**（spec 变化→旧命中清空，严格对照证明） |
| 1000 本 perf | BLOCKED（无钩子+纯元数据，按 team-lead 确认不采样） |

T09 重试收尾：设备在线，超时还原 30000（下条命令执行）；b064 保持 team-lead 重装状态；其他包未动；仓库 HEAD e5b38d6、源码零改动。

---

## 十、perf-1000 采样（本轮）

结论：**FAIL（冷启动 P95 超阈值）**，热启动 PASS。完整报告 `perf-1000.md`，原始逐条日志 `perf-raw/`（80 行）。

| 模式 | 基线 median/P95 | 候选 median/P95 | 比值 | 阈值 | 判定 |
|---|---|---|---|---|---|
| 冷 | 153.0 / 179 | 157.0 / 198 | **1.1061** | 196.9 | **FAIL**（超标 1.1ms） |
| 热 | 55.5 / 62 | 61.0 / 67 | 1.0806 | 68.2 | PASS |

- 数值全部来自真机 logcat `PERF_SHELF` 真实样本，冷/热各 20 次×2 包，未估算/未挑样本/未复用旧值。
- 两包 SHA、夹具 SHA、设备环境（font_scale 1.1、动画全 1、1200×2608/480）见 perf-1000.md。
- 披露：基线冷用无重试脚本、候选冷因 2 个 logcat 抓取 NA 改用带重试脚本重采（5 次重试），存在方法差异；冷 P95 仅超 0.56%，属边界结果，建议 team-lead 决定是否统一脚本重采。
- 边界：夹具纯元数据不覆盖封面解码（T06 每页≤4 由插桩 PASS 5 覆盖判定层）。
- 收尾：超时 2147483647→600000→还原 30000；IME cyime→临时 xiaomi.type→还原 cyime；perfbase 已卸载、perf064 保留、标准包与其他包未碰。

### 十-B 统一脚本重采轮（最终判定）

- 按 team-lead 要求，两包统一用 `perf-sample2.sh` 重采冷/热各 20，原始落 `perf-raw2/`（80 行，零 NA）；`perf-raw/` 首轮数据保留为"方法差异，非最终"。
- 环境修复：诊断出 64 KiB logcat 缓冲会在 2.5s 内滚动冲掉 PERF_SHELF（NA 根因），两包统一 `logcat -G 4M` 后重采，80 样本全有效。
- **最终数值**：冷 基线 P95=170 / 候选 P95=188，比值 **1.1059 > 1.10**（阈值 187.0）→ **FAIL**（超标 1.0ms）；热 基线 65 / 候选 67，比值 1.0308 → PASS。
- 与首轮（冷 1.1061 FAIL / 热 1.0806 PASS）结论一致，方法差异消除后未翻转，FAIL 稳健。
- 最终判定：**FAIL（冷启动 P95 超门禁阈值）**，不重采第三轮。完整见 perf-1000.md「统一脚本重采轮」章节与 perf-raw2/SUMMARY.txt。
- 收尾：超时还原 30000、IME 还原 cyime、perf064 保留供复查、perfbase 已卸载；标准包/其他包/用户真实文件未碰；未改源码、未提交。

### 十-C T11 修复验证轮（候选单包）

- T11 修复（4112ed6，无封面占位 TextView 只在有封面分支创建）后新候选 APK SHA `f6fe4515…`；基线固定沿用统一轮（冷 170 / 热 65），只重采候选，原始落 `perf-raw3/`。
- 口径同统一轮（perf-sample2.sh + 4MiB logcat + 冷/热各 20 + 最近秩法）。
- 环境事件：热采样首轮因 16KB 兼容性弹窗遮挡 tab 点击致 18/20 NA（诊断后关弹窗重采，20/20 有效）；期间 1 次设备瞬时断连 + 队友包 paragraphui062 短暂抢占前台（未触碰，已用 am start 切回本包）。
- **结果**：冷 P95=203，比值 **1.1941 > 1.10**（阈值 187）→ **FAIL**；热 P95=64，比值 0.9846 → PASS。冷比 T11 前（188）不降反升，与并发干扰窗口吻合，含 203/216 两个高位值；如实记录、不剔样本。
- 完整见 perf-1000.md「T11 修复验证轮」章节与 perf-raw3/SUMMARY.txt。
- 收尾：超时还原 30000、IME 还原 cyime；perf064 保留供复查、perfbase 已卸载；标准包/其他包/用户真实文件未碰；未改源码、未提交。

---

## 十一、Beta 0.64.0 真机冒烟

- Beta APK `deliverables/openleaf-0.64.0-beta.apk` SHA `bb11c086…`，package `org.openleaf.reader`、versionCode 76 / versionName 0.64.0，正式签名；真机 <真机序列号> 原无标准包，安装无签名冲突。源码 HEAD 9be81d4。
- **6 项冒烟全 PASS，无崩溃/异常**：①安装启动 PASS；②B批三路径（搜索跳正文落点正确、听书起播/后台通知留存/停止、索引过期改编码后旧命中清空不猜跳）PASS；③EPUB 合并（合成 EPUB 打开、左右翻页、底部栏不遮正文、纯文字滚动不截断）PASS；④段落体检 UI 在 release 更多/阅读设置均**不显示**（debugParagraphTools()=false）PASS；⑤书库「浏览与筛选」标题 + 0.49 清筛选保留关键词 + 缺图占位正常 PASS；⑥连续翻页/切主题/切字号无崩溃、杀进程重开位置保留 PASS。
- 证据 `BETA-SMOKE.md`（42 行）+ `beta-smoke/` 截图 15 张。
- 注：听书 media_session state=PAUSED 因合成书是 ASCII 标记文本无实际语音（素材限制非功能缺陷）；后台通知与服务留存已验证。
- MuMu emulator-5554 全程未碰（其上有签名不同的标准包）；paragraphui062/perf064 未动；用户真实文件未碰。
- 收尾：超时 600000→还原 30000；IME 临时切 xiaomi.type→还原 cyime；未改源码、未提交。**结论：Beta 可分发。**

---

## 十二、UI 完整版验收（0.64.0 / HEAD c561406）

- APK `openleaf-0.64.0-ui-complete.apk` SHA `9e1c2bf2…`，覆盖 Beta 未清数据、vc76/0.64.0；设备 <真机序列号>（MuMu 未碰）。
- 完整报告 `UI-COMPLETE-SMOKE.md`（71 行）+ `ui-complete/` 截图 14 张。

| 组 | 项 | 结论 |
|---|---|---|
| A | TalkBack 焦点回退（9 步表 + 三嵌套子面板 + 段落体检 release 隐藏） | **PASS**（每步 dump focused 节点 desc 均回打开它的按钮；以 dump 为准、无 TTS 语音结论） |
| B | V1 视频页 + 像素/字幕 | **PASS**（req8303 用户路径起播、单一「音轨与字幕」入口、srt 加载与 A/B 字幕段显示、静帧视觉对齐）；音轨语义子项 **BLOCKED**（夹具无音轨，显示「未检测到音轨」） |
| C | Beta 冒烟 6 项回归 | **PASS**（完整版无退化，更多菜单/设置面板正常） |

- B 组：req8303 SAF 选合成 mp4 正常起播；字幕重绑进度归零为已知限制（v2 §3.5）不计 FAIL；静帧以固定时间戳视觉标记（数字/背景色/进度条）+字幕文本比对，播放器控件遮挡使像素 MAE 不可行，如实说明。
- 收尾：push 的 mp4/srt 与抓帧临时目录已清理；超时 30000、IME cyime、TalkBack 原值已还原；未改源码、未提交。**结论：UI 完整版可替换 Beta 分发**（B 组音轨语义待带音轨素材再验）。
