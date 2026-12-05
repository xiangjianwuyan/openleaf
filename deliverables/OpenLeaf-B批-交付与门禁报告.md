# OpenLeaf B 批（阅读闭环）交付与门禁报告

> 分支 `reading-batch-064`，从 0.63.0 / main `39d25a8` 分叉；最终 HEAD `a1e396c`。未 bump 版本、未加 tag、未推远端、未合 main。
> 本轮目标：INDEX-1（三入口索引统一）、LIB-1（书库层级与封面）、UI-2（入口层级与草稿语义）三卡；依据 `OpenLeaf-BCD批-增量PRD与任务卡.md` 与 `OpenLeaf-B批-架构设计.md`。

## 1. 提交链

| 提交 | 内容 |
|---|---|
| `d739268` | T01 core 身份底座 + T02 Android 接线：`TextIndexSpec`、`SourceOffset`、`BookSearch.Hit` 作品级偏移、`TextIndexRegistry` |
| `966e500` | T02 补：按 spec 开书注入 rule/charset（搜索与 TTS） |
| `2ade2ea` | T03：搜索结果过期判定 + 作品级偏移定位 |
| `edd1312` | T04：TTS 会话 spec 快照，`Snapshot.specId`，`writePosition()` 零改动 |
| `5c21e03` | T05：UI-2 入口收敛 + P1-3 纯断言插桩 |
| `2d7c15c` | T06：LIB-1 书库分组 + 封面每页 ≤4 + LRU≤8 + 缺图占位 |
| `d7b2538` | T07：跨入口插桩补全 + `library-1000` 夹具与 perf 采样口径 |
| `a1e396c` | T09：**真机取证暴露的真实缺口修复**——索引 spec 变化后清掉内存中的旧搜索命中，`moveMatch()` 加 `stillValid()` 双保险 |

## 2. 交付内容

- **INDEX-1**：以 `TextIndexSpec` 作为书籍内容身份（bookId + SHA-256 + 编码 + 分章规则），搜索/阅读/听书三入口共用；搜索结果携带作品级 UTF-16 偏移与 specId；过期结果拒绝猜跳；TTS 运行中锁定开书时索引，新会话用新 spec。
- **LIB-1**：书库搜索/范围/筛选增加"浏览与筛选"分组标题；0.49「清筛选保留纯文字关键词」保持；封面按当前页前 4 张解码，`CoverCache` LRU≤8，缺图/预算用尽显示"无封面"占位。
- **UI-2**：「更多」面板新增字号 A−/A＋、主题、可视选项、控制选项一级入口；`changeTextOrTheme()` 复用，草稿机制零改；P1-3 经核对无需改造，改为纯断言固化。
- **T09 补修**：`ReaderActivity` 记住产生 `searchHits` 的 spec；索引重建成功后 spec 变化则清空旧命中；`moveMatch()` 双保险；保留 searchQuery 文本，不动阅读位置。

## 3. 门禁结果

| 层 | 结果 | 证据 |
|---|---|---|
| core 全量 | **87/87 PASS**（原 84 + T01 新增 3 类） | `validation/run-coretests.ps1` |
| debug 插桩 | **5/5 PASS**（T09 前后各跑一次） | `deliverables/evidence-b064-instrumentation/instrumentation.log`、`instrumentation-after-t09.log` |
| 真机 UI 五条路径 | **4 PASS + 1 PASS（T09 重试后）** | `deliverables/evidence-b064-device/REPORT.md` |
| 1000 本性能基线 | **BLOCKED** | 同上报告第六节 + `validation/fixtures/library-1000/README.md` |

真机明细：

| 路径 | 结论 |
|---|---|
| UI-1 字号增大 | PASS（22→24，原字符不变，更多面板 5 个一级项可见） |
| UI-2 主题 | PASS（纸白→暖纸，原字符不变，主题名刷新） |
| UI-3 可视选项返回锚点 | PASS（二级直达，章节/原字符/字号不变） |
| LIB-1 标题/0.49/缺图占位 | PASS（标题可见，搜索词 `test` 点珍藏仍保留，占位随滚动无残留） |
| 过期提示 UI（T09 重试） | PASS（严格对照：不改编码导航保留；GB18030→UTF-8 触发重建后旧导航清空，无旧章号猜跳） |

## 4. T09 修复的由来（真机取证价值）

首轮真机把"过期提示 UI"标 BLOCKED，工程师按判定层插桩 PASS 看似已经够；但我读码发现 `ReaderActivity` 接收搜索结果后把 `searchHits` 留在内存，`reopenTextIndex()` 成功后不清，`moveMatch()` 仍按旧章号跳。这是 T03 的真实缺口，不是取证条件造不出。

T09 后用严格对照实验确认：面板开关/取消编码对话框不清命中；真正切编码触发 spec 变化才清命中。QA 同时发现上轮"编码切换未生效"是主面板文字缓存滞后导致的误判，对话框实心圆已显示 GB18030。

## 5. 未闭环项（必须写进发布说明）

1. **1000 本性能基线 BLOCKED**：生产代码没有内部计时钩子，外部工具无法精确对齐 `renderShelf()`→`populateShelf()`；夹具是纯元数据、非真实 1000 本导入。按架构定稿**不填数、不发包**。
2. **"结果回传时点旧结果提示"无法独立 UI 实测**：改编码必须离开 `BookSearchActivity`，离开后结果页销毁，无法在同一批结果上点击。T03 判定层由插桩 PASS 4 覆盖；T09 核心语义已真机 PASS。此项应表述为"判定层与索引变更后清理均验证"，不要宣称 UI 提示已实测。
3. 未 bump 版本、未推分支、未合 main、未发布 Release。

## 6. 环境与分析

- 设备 `<真机序列号>`，隔离包 `org.openleaf.reader.b064`；取证期间曾物理离线，恢复后从断点续做；超时还原 30000，IME 还原 cyime。
- 多个历史隔离包（`paragraphprobe062`/`focusqa062`/`paragraphqa062`/`epubfix0631` 等）为并发队友遗留，未触碰；标准包未装。
- 构建环境：仓库路径含非 ASCII，临时写 `android.overridePathCheck=true` 到 `gradle.properties` 并用仓库外 init script 打开 `buildConfig`；构建后已还原，工作树干净。

## 7. 结论与下一步

- **代码与功能门禁**：core 87/87、插桩 5/5、真机五条路径全 PASS，B 批功能实现达标。
- **性能门禁：FAIL（最终判定，不再重采）**。按 debug-only 计时钩子（T10）在真机 `<真机序列号>` 上做基线/候选对照，冷启动 P95 超标、热启动 PASS：
  - 首轮（两包脚本不同，非最终）：冷 198/179 = 1.1061 FAIL，热 67/62 = 1.0806 PASS。
  - 统一脚本轮（最终判定）：冷 **188/170 = 1.1059 > 1.10**（阈值 187.0，超标 1.0ms / 0.54%）FAIL；热 **67/65 = 1.0308 PASS**。两轮冷比值稳定 ~1.106，方法差异消除后结论未翻转，FAIL 稳健。
  - 过程中诊断出 logcat 主缓冲 64KiB 会把 `PERF_SHELF` 日志在 2.5s 后冲掉，导致 NA；统一执行 `logcat -G 4M` 后 80 样本零 NA。该修复只在设备运行态、两包一致，未改脚本/源码/配置。
  - 边界：夹具是 1000 条纯元数据，不覆盖封面解码；T06 每页 ≤4 封面预算由插桩 PASS 5 覆盖判定层。
  - 原始样本：`deliverables/evidence-b064-device/perf-raw/`（首轮）+ `perf-raw2/`（统一轮），报告 `perf-1000.md`（134 行）。
- **T11 修复验证轮（用户选"先定位修掉再发"后）**：`4112ed6` 把无封面占位 TextView 改为仅在 `hasCover && 预算内` 创建（perf 夹具 1000 本全无封面，修复后每页 40 个多余 View 消失）。重采结果：冷 **203/170 = 1.1941 FAIL**（阈值 187）、热 64/65 = 0.9846 PASS。但**中位数从 162.5 降到 159（改善）**，且本轮有明确环境干扰——16KB 兼容弹窗遮挡（热采样首轮 18/20 NA）、设备瞬时断连、并发队友包 `paragraphui062` 抢占前台；冷原始含 203/216 两个高位值，与干扰窗口吻合。QA 未剔样本、未编数。**这一轮不能当作"修复失败"的干净证据，也不能当作 PASS**——它是被污染的一轮。
- **发布决策（当前）**：按用户"先定位修掉再发"的选择 + perf 两轮干净数据均 FAIL（1.1059）+ T11 轮受污染无法定论 → **暂不 bump 0.64.0、不发包、不合并 main、不发 Release**。分支 `reading-batch-064` 本地与远端均为 HEAD `89553ab`。
- **三条线已合入同一分支**（用户两次插队要求）：
  - `b4aa993`：EPUB 0.63.1 翻页/解析/遮挡修复（13 文件，core 88/88 → 合并后 89/89；版本号未采用其 0.63.1/vc76，避免撞号）
  - `89553ab`：段落体检试用 UI 候选（4 文件，只合 UI + 最小底座，未合 `0e86dc9` 的签名重构与焦点回退；core 89/89）
  - 全量 javac 179 源文件通过；`git diff --check` 干净；ReaderActivity 无参签名全部保持。
- **集成验证缺口**：以上三条各自验证过（B 批真机、EPUB 0.63.1 真机、段落体检候选真机），但**合并后从未构建真机包跑过集成回归**。三合一隔离包已构建（`.qa064`，SHA `97dea4f7332143016df75970b6e69e274c3bd5c291d3f228b622cf7babf704e1`），装机与回归卡在设备物理离线（`adb devices` 为 offline/无 serial）。
## 8. Beta 收口（2026-11-28，用户选定"可分发给朋友测试的 Beta"）

- **版本 bump**：`9be81d4` — `0.64.0 / vc76`，新增正式自签名密钥 `app/release-beta.jks`（别名 openleaf-beta，RSA 2048，有效期 20 年，证书 SHA-256 `AA:C2:F3:B5:...:77:F3:DD:F9`），release 构建启用 v1/v2 签名。Beta 自签名**仅用于分发测试，不上架**。
- **Beta APK**：`deliverables/openleaf-0.64.0-beta.apk`，SHA-256 `bb11c086eb2b1a52f4142e574adc6c1a9fc3c05aa350e9f49d6c208ae7a903f0`，6,069,990B。apksigner verify：v2=true、1 签名者、指纹与 keystore 一致；v1 报 false 但 APK 内含 META-INF 且 minSdk 26 下 v2 已足够，不影响安装。
- **真机冒烟 6/6 PASS**（`deliverables/evidence-b064-device/BETA-SMOKE.md`，18 张截图）：安装启动、B 批搜索/听书/索引过期、EPUB 合并回归、段落体检在 release 中正确隐藏、书库分组封面、基础稳定性（切字号/主题/翻页无崩溃、force-stop 重开位置保留）。无崩溃、无异常日志。
- **远端**：`origin/reading-batch-064` = `9be81d4`，本地工作树干净。
- **结论**：Beta 可分发。perf 冷启动 +10.6% 作为已知限制写入 CHANGELOG（用户接受 Beta 残留风险）；未合并 main、未发 Release（Beta 不走正式发布流程）。

## 9. UI 完整版收口（2026-11-28，用户要求补 V1 视频页 + 焦点回退）

- **新增提交**（均在 `reading-batch-064`，已推远端 `c561406`）：
  - `c8c200f` V1 视频页：音轨/字幕两个平级按钮合并为单个「音轨与字幕」分组面板；单音轨给原因文案、字幕显示当前名、授权失效单独提示；只改 `MediaSourceActivity.java`，未碰播放器/解码/生命周期。
  - `3b80e3d` 焦点回退：新增 `ReaderReturnFocus.java`（与 `0e86dc9` 原文逐字节一致）+ `ReaderActivity` 6 处小改；**不改任何现有方法签名**，dismiss 回调只读创建 dialog 时的 final 快照，与 T05/段落体检零冲突。
  - `c561406` 设备侧合成视频/字幕/静帧夹具（`validation/fixtures/media/`，H.264 480×320/3000ms、3 帧 SHA 互异、SRT 3 段），清单 `sha256sum -c` 全 OK。
- **完整版 APK**：`deliverables/openleaf-0.64.0-ui-complete.apk`，SHA-256 `9e1c2bf23ddc6960fdf051447d3214cbe20403775d9e148d2fecacaff630df0d`，仍是 0.64.0/vc76、同 Beta 自签名，可直接覆盖 Beta 分发。
- **真机三组验收 PASS**（`deliverables/evidence-b064-device/UI-COMPLETE-SMOKE.md`，14 张截图）：
  - A TalkBack 焦点回退：9 步表每步 focused 节点都回到打开它的按钮（以 uiautomator dump 取证，未编语音结论）；段落体检在 release 12 项菜单中隐藏。
  - B V1 视频页：用户真实路径（发现页→媒体源→本地视频 req8303）起播合成 mp4；统一「音轨与字幕」面板、字幕三段正确、1000/1500ms 与静帧视觉标记一致、字幕在安全区无裁切。像素级 MAE 因播放器控件叠加不可行，已如实改为"固定时间戳视觉标记 + 字幕文本对齐"。**音轨语义子项 BLOCKED**（夹具无音轨，非 UI 缺陷）；字幕 `setMediaItem` 重绑进度归零按 v2 §3.5 已知限制不计 FAIL。
  - C Beta 冒烟 6 项回归全 PASS，焦点回退未造成菜单/面板退化。
- **最终结论**：**UI 完整版替换 Beta 作为推荐分发包**。未合并 main、未发 Release；perf 冷启动 +10.6% 残留限制仍适用。
