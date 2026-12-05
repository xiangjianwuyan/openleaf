# OpenLeaf 借鉴项目 · 本地功能可复现程度评估（总）

> 编制日期：2026-12-02。基线 main@`85023cc`（0.66.0/vc78）。本文汇总 4 份分类评估，共 **49 个项目、232 个功能点**，逐点核对源码或已交付文档后定级。
>
> **四份明细**（逐项目 7 列主表 + 各类小结 + 陷阱）：`deliverables/evidence-repro/` 下
> `小说类-本地可复现评估.md`（140 行）、`漫画类-本地可复现评估.md`（117 行）、`音视频类-本地可复现评估.md`（147 行）、`文件管理类-本地可复现评估.md`（121 行）。
>
> 只读评估：未改源码、未提交、未构建、未碰设备。工作树的并发 WIP 只读观察，未计入 A 级证据。所有级别基于 HEAD 源码事实，不是"打算做"。

---

## 0. 结论先行

**232 个功能点里，115 个（49.6%）已具备、58 个（25.0%）可纯本地复现——合计 173 点（74.6%）不需要联网、不需要新依赖、不需要新栈。** 需要在线源或模型的只有 12 点（5.2%），明确不可复现/定位冲突 47 点（20.3%）。**C 级为 0**：四类都没有"必须引新依赖才能离线复现"的借鉴点——真正要重量级依赖的（Readium、k2pdfopt、IJK/VLC、云 TTS、本地大模型）都诚实落在 D/E。

这带来一个直接结论：**新定位方案里列为"待做"的一批功能，其实相当一部分已经做完了**。本评估最重要价值不是"还能学什么"，而是纠正方案与现状的偏差（见 §3）。

---

## 1. 分级口径（四类统一）

| 级别 | 含义 | 判定要点 |
|---|---|---|
| **A 已具备** | 0.66.0 已有等价/近似实现 | HEAD 源码类名/方法/行号或已交付文档可直接证明 |
| **B 本地可复现** | 纯 JVM / 原生 Android / Media3 可做，零新依赖、不联网 | 现有 core 模式可承载，可进 `run-coretests.ps1` 门禁 |
| **C 需新依赖但本地可复现** | 离线可做但必须引新库/新组件/新栈 | 需写明依赖与体积/许可代价（本轮四类均为 0） |
| **D 需在线源或模型** | 本地只能借交互形态，完整复现需网络源/模型/API | 必须写清离线降级形态 |
| **E 不可复现/定位冲突** | 版权、ToS、服务端、需复制 GPL/AGPL 代码、新定位明确不做 | 说明原因，不硬凑 |

---

## 2. 跨类对比表

| 类别 | 项目数 | 功能点 | A 已具备 | B 可复现 | C 新依赖 | D 在线/模型 | E 不做 | A+B 占比 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 小说/电子书 | 12 | 64 | **40** | 10 | 0 | 8 | 6 | **78.1%** |
| 漫画 | 11 | 56 | **28** | 14 | 0 | 2 | 12 | **75.0%** |
| 音视频 | 14 | 64 | **25** | 15 | 0 | 2 | 22 | **62.5%** |
| 文件管理 | 12 | 48 | **22** | **19** | 0 | 0 | 7 | **85.4%** |
| **合计** | **49** | **232** | **115** | **58** | **0** | **12** | **47** | **74.6%** |

**读法**：
- **文件管理类 A+B 最高（85.4%）且 D=0**——新定位最容易落地的方向，全部可由 Android 原生 API + 内置 SQLite 完成；
- **小说类 A 最多（40）**——多年积累最深，多数只需"保稳与复用"，不需重做；
- **音视频类 E 最多（22）**——大量借鉴点落在在线服务/Premium/内核/Web 栈，本地可复现的真实比例最低；
- **漫画类 B 最多之一（14）与 E 较多（12）并存**——既有明确缺口（条漫、ScaleType 五档），又有明确红线（在线源、成人源）。

---

## 3. 关键纠正：方案列"待做"，源码其实已具备

这是本评估对迭代方案最重要的修正。以下均经 HEAD 源码核实，**应从"一期新做"改为"保稳 + 接线验证"**：

| 能力 | 方案中的定位 | 源码事实 | 结论 |
|---|---|---|---|
| 本地提纲 | 一期 P0 新做 | `ChapterOutline.build/visible` 在 `ReaderActivity:1497-1543` 已接线目录面板；`ChapterSurvey`/`DigestBuilder`/`IdeasBookPane` 均存在 | **A 已具备** |
| 页脚剩余字数 + 预计时间 | 一期 L1 复现 | `ReadingPace.chapterFooterLabel` (`core/ReadingPace.java:32`) 已被 `ReaderActivity:1386` 接线 | **A 已具备** |
| AMOLED 纯黑正文主题 | 一期深化点 | `ThemePalette` 第 4 档 + C1 语义色角色已落地 | **A 已具备** |
| 声明式规则解析（书源底座） | 三期 L2 新做 | `LegadoClient` 在 0.66.0 已存在，静态规则解析是 A；完整书源链路才是 D | **拆行**：解析器 A / 联网链路 D |
| 64 段频谱 + low/mid/high | 四期新做 | `AudioDsp.SpectrumAnalyzer` + `SpectrumView` 0.44 已落地 | **A 已具备** |
| Play next / 倍速 / 三态循环 | 三期新做 | `PlaybackQueue.insertNextIndex` + `AudioPlayerActivity:808-819` 已落地 | **A 已具备** |
| 音轨/字幕集中入口 + 屏上控制层 | V1 待做 | `MediaSourceActivity:365-395` 已落地，Media3 PlayerView 自带控制层 | **A 已具备** |
| 备份 zip+manifest / 恢复前校验 / `book_references.source_uri` / 导入冲突六态 | 一二期复现 | `LibraryBackup` schema v6、preflight 零写入、导入 `ItemState` 六态均已落地 | **A 已具备** |
| TMSU"原件零改动+关系存独立 DB" | 借鉴方向 | 正是现有 `book_references.source_uri` 设计 | **A 印证**，非新增功能 |

**反向纠正（看着已具备、其实没有）**：

| 能力 | 误判风险 | 源码事实 | 结论 |
|---|---|---|---|
| 导出后校验 | `LibraryBackup.selfCheck()` 存在就以为已接 | 仅 debug 插桩调用，生产 `BackupActivity.doExport` 未接 | **B**，补一次接线 |
| 标签命名空间 | `book_tags` 有 tag 就以为支持 | 只有 tag_key/name，无 namespace 列；组合筛选本身是 A | **B** |
| 大文件扫描 / 任意 SAF Recent | 以为有"最近阅读"就等于有 | 书库内最近阅读是 A，任意文件扫描与 Recent 无实现 | **B** |
| ScaleType 五档 | 以为缩放档位已做 | 仅 `FIT_CENTER` 写死在 `ComicActivity:143,152-153` | **B** |
| 条漫独立 viewer | 以为 `AutoRead.stripMode` 就是 | 只是间隔 clamp，不是 viewer；阅读方式仅三档 | **B** |
| 重复**页**检测 | 以为 `SHA-256` 去重覆盖 | 现有重复检测全是文件级，无页级 | **B** |
| m3u 导入导出 / 缓存占用可见清理 | 以为清单列了就已做 | 全代码库无 m3u 实现；`MediaDownloads` 仅有 bytes 字段无 UI | **B** |
| ComicRack .cbl 解析 / maxPageWidth / 浮动放大镜 / 高刷参数 / 手势共存 / Guided View | 报告枚举 ≠ 实现 | 均无源码命中 | **B** |

---

## 4. 真正待做的 B 级清单（58 点中的优先 12 项）

按"零新依赖 + 用户可感知 + 可进 core 门禁"排序，这是新定位一期/二期的实际 backlog：

| # | 能力 | 类别 | 判定依据 | 建议期次 |
|---|---|---|---|---|
| 1 | 标签命名空间（用户/来源/系统隔离） | 文件管理 | 只差 namespace 列+迁移，叠加现成 `#tag` 筛选 | 一期 |
| 2 | 导出后校验接入生产导出 UI | 文件管理 | `selfCheck()` 已跑通，只差 `BackupActivity.doExport` 复用 | 一期 |
| 3 | 大文件扫描 / 存储分析 | 文件管理 | `DirectoryScanner` 已在查 `COLUMN_SIZE`，加纯 JVM 排序/上限 | 一期 |
| 4 | m3u 导入导出 | 音视频 | 纯文本 `#EXTM3U`+`#EXTINF`+URI，与 queue 持久化互转 | 一期 |
| 5 | 缓存占用可见与清理 | 音视频 | 复用 `MediaDownloads` + 目录扫描 | 一期 |
| 6 | 阅读统计 MD/CSV 导出 | 小说 | NotePackage/ReaderActivity 已有统计底座 | 一期 |
| 7 | 重复页检测（仅提示不自动删） | 漫画 | 补文件级 SHA-256 之外的页级空白 | 一期 |
| 8 | 条漫独立 viewer | 漫画 | 五项目共同指向，复用 `FlatFlow`/`ChapterCache` | 二期 |
| 9 | ScaleType 五档 | 漫画 | 原生 `ImageView.ScaleType` 枚举 + 一个偏好 | 二期 |
| 10 | 页间距/留白档、maxPageWidth 10–100% | 漫画 | 纯偏好 + 布局参数 | 二期 |
| 11 | 容量上限策略（回收站/备份版本数） | 文件管理 | 纯 JVM 规则：先按时间、再按大小删最旧 | 二期 |
| 12 | 备份 zip 写入前去重 + manifest 引用计数 | 文件管理 | 已有 SHA-256 与 ID 重映射底座 | 二期 |

> 注：A 级项目（如 64 段频谱、双页槽位、大图缩放、备份校验）**不需要"重新复现"**，列入优先的含义是保稳、复用、作为新档位的基线，不重复造轮子。

---

## 5. A 级保稳清单（115 点中最关键的 10 个）

这些是已交付资产，任何重构/新层接入都不得退化：

1. **本地提纲** `ChapterOutline` → `ReaderActivity:1497`（AI 四期的离线降级底座）
2. **页脚剩余时间** `ReadingPace:32` → `ReaderActivity:1386`
3. **5 色 3 样式标注 + 结构锚点** `AnnotationStore`（anx/KOReader/koodo 三方共识，已进 core 门禁）
4. **容错搜索 + 阅读目标/streak** `FuzzySearch`/`ReadingHabit`（借鉴 Shelf MIT 后自行实现）
5. **双页槽位 + 封面三态** `ComicSlots:21,163-205` + `ComicActivity:267,285-286`
6. **跨章 ±1 缓存 + 大图缩放** `ChapterCache:26-34` + `ZoomImageView:61-134`
7. **64 段对数频谱 + 三色** `AudioDsp.SpectrumAnalyzer` + `SpectrumView`
8. **5 段 EQ + softClip 限幅 + 能力降级文案** `AudioEq`/`AudioProcessorChain`/`AudioCapability`
9. **Play next + 倍速 + 三态循环 + 4 格式歌词回退** `PlaybackQueue`/`Lyrics`
10. **备份 zip+manifest / 恢复前零写入校验 / `source_uri` 外部引用 / 导入六态** `LibraryBackup`/`BookStore`

---

## 6. 陷阱汇总（不得标成 A/B 的 12 项）

| 陷阱 | 真实级别 | 原因 |
|---|---|---|
| KOReader reflow（k2pdfopt） | E | `ParagraphReflow` 只是 1:1 字符映射段落合并，不是版式重排 |
| Readium 引擎 | E | 等于核心换栈重写 |
| legado 完整书源链路 / 内置源 / 榜单 | D / E | 静态规则解析是 A，但联网链路需 L2 三期；内置源与 GPL 复制是红线 |
| KOReader / Kotatsu / PicaComic 在线源聚合 | E | Kotatsu 因法律威胁关停是实证；PicaComic 已归档 |
| WebView CF 校验 / 成人源登录抓取 | E | 在线风控 + 内容红线 |
| AI 图像增强 / 超分 | D（四期） | 需模型或 API；本地只有矩阵缩放与既有插值 |
| Spotify Connect / Premium | E | 需账号 + 服务端中继 + ToS |
| Web 组件栈（media-chrome/react-player/pear-desktop） | E（思想可借为 A/B） | Android 原生不适用，只借令牌集中化/状态下行 |
| IJK/VLC/FFmpeg 内核 | E | GPL/LGPL + 新依赖 + mytv 源码不开放 |
| MilkDrop / 皮肤预设生态 | E | 首次下载 10000+ 预设，破零依赖与离线 |
| 云同步 / P2P / FUSE / root / 服务端 DB | E | 破本地优先与零新依赖；需服务端栈或系统权限 |
| 7z / RAR5 扩展 | E | `RarArchive.java:29-38` 已明确拒绝 RAR5，新定位不扩 |

---

## 7. D 级（12 点）的离线降级承诺

新定位四期的 AI 与源能力，**必须能在无模型/无 key/无网时降级**，对应已有 A 级底座：

| D 级能力 | 离线降级形态 | 底座 |
|---|---|---|
| AI 翻译 / 总结 / 思维导图 | **本地提纲**：章节规则 + 标题候选生成多级提纲，节点点击跳章 | `ChapterOutline` + `DigestBuilder`（A） |
| 书源/漫画源/音源/视频源下载 | 用户本地已导入内容照常用；源不可达时明确说明，不渲染可点假入口 | 本地书库 + `source_uri`（A） |
| 在线歌词 LRCLIB 回退 | 同名 `.lrc→.srt→.txt` 自动推导 + 旧缓存保底 | `core/Lyrics` 四格式嗅探（A） |
| 云 TTS / PDF 对照翻译 | 本地 TTS + 现有正文阅读；翻译功能不可用时说明原因，不假UI | `TtsActivity`/`SpeechText`（A） |

---

## 8. 对新定位方案的行动建议

1. **方案修订**：把 §3 表中 9 项从"待做"改为"已具备，保稳/接线验证"；一期 backlog 用 §4 的 B 级清单重新填，避免团队重复造轮子。
2. **一期范围**：12 项 B 级全部零新依赖、可进 core 门禁；建议一次排完，不必等在线源或 AI。
3. **C=0 的含义**：约束反转（可引新栈）不等于必须引——本轮 232 点里没有一项"非新依赖不可"。新依赖只应在四期本地模型（ONNX）等确实需要时按架构文档 §2 决策矩阵引入。
4. **验收纪律**：A 级"已具备"仍需回归验证才能沿用，不因本次评估就免测；B 级实现后 run core 门禁 + MuMu 模拟器 `emulator-5554` 取证，真机仅兜底；D/E 级不得提前渲染可点假入口。
