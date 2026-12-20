# 五个阅读器项目本地阅读功能：合规借鉴与 OpenLeaf 复刻报告

分析日期：2026-11-22
分析方式：GitHub 归档下载到工作区 `reader-research/`，逐文件代码级核对（未编译运行上游项目）
对照基线：OpenLeaf（青简）0.10.2 工作副本 `openleaf-0.10.2-fixed/`，Android 原生 Java

---

## 一、合规红线（先于功能）

| 项目 | 技术栈 | 可参考的方向 |
|---|---|---|
| Anx Reader | Flutter/Dart + foliate-js | 阅读样式、数据模型与简繁单字表 |
| Koodo Reader | Electron/React/TS + kookit 压缩库 | 交互设计与算法思路 |
| KOReader | Lua + C (crengine) | 阅读器交互与统计设计 |
| LightRead 轻阅 | Vue3/TS + foliate-js/MuPDF | 阅读统计与阅读时长处理 |
| 阅读 Archive (legado 分支) | Kotlin Android | 功能概念与数据关系 |

**执行的合规原则**：
1. 全部功能用 OpenLeaf 自己的 Java 代码从零实现，只采纳"功能是什么、字段有哪些、算法原理"。
2. 不复制上述参考项目的源码、常量表原文、CSS 片段、二进制资源。
3. 唯一复用的外部数据是**简繁单字映射表**（1275 字）：来自 Anx Reader 依赖的 foliate-js（`src/book.js`），且简繁对应关系属事实性数据；来源见 README。
4. 参数档位（如行距 1.2/1.5/1.8、翻页 6 种）属事实性设计参数，自行实现。

---

## 二、五项目功能共识矩阵

| 功能 | Koodo | KOReader | LightRead | Anx | legado | OpenLeaf 现状 |
|---|:---:|:---:|:---:|:---:|:---:|---|
| 排版细调（行距/段距/字距/边距/对齐/缩进） | ✅ | ✅ | ✅ | ✅ | ✅ | 仅字号+3主题 |
| 多色多样式标注 + 排序筛选 | ✅ | ✅ | ✅ | ✅ | ✅ | 单色高亮+书签 |
| 阅读统计（时长/连续天数/热力图） | ✅ | ✅ | ✅ | ✅ | ✅ | 无 |
| 自动翻页 / 音量键翻页 | ✅ | ✅ | ✅ | — | ✅ | 无 |
| 简繁一键转换 | ✅ | — | — | ✅ | — | 无 |
| 导出笔记多格式（MD/TXT/CSV） | ✅ | ✅ | — | ✅ | ✅ | 仅 JSON |
| TTS 听书 | ✅ | ✅ | ✅ | ✅ | ✅ | 无 |
| 书架进度筛选/排序 | — | ✅ | ✅ | ✅ | ✅ | 部分（三种排序） |
| 页面模板 / RED 高亮规则 / 点睛阅读 / WebDAV 同步 | 部分 | — | ✅ | ✅ | ✅ | 无 |

**结论**：前六项是五个项目的最大公约数，且都能用纯 Java 落地、在模拟器验证，定为本次复刻范围。后三项（TTS、模板/规则、WebDAV/点睛）工程量大或强依赖网络/第三方引擎，列为后续建议。

---

## 三、本次实现范围（6 项）

1. **排版设置体系**：行距、段距、字距、页边距、对齐、首行缩进，档位化 + 即时重排 + 持久化。
   - 借鉴：Anx `BookStyle` 14 字段模型、KOReader"档位+微调"、legado `ReadBookConfig` 统一配置对象。
2. **多色多样式标注**：高亮/下划线/删除线三样式 + 5 色 + 按章/按时间排序 + 颜色筛选。
   - 借鉴：Anx `note_annotations` 5 色 2 样式、Koodo 四样式、KOReader 统一 annotation 模型。OpenLeaf `annotations` 表已有 `type/color` 字段，扩展即可。
3. **阅读统计**：时长记录（有操作才计时、单页封顶）+ 今日/累计/连续天数 + 7 日柱状 + 12 周热力图。
   - 借鉴：KOReader `statistics.koplugin` 的 min/max 截断思想、LightRead `readingStats` 的 streak/heatmap 算法、Anx `reading_time` 累加模型。
4. **简繁一键转换**：原/简→繁/繁→简三态，正文显示层转换，不改底层锚点偏移。
   - 借鉴：Anx/foliate-js 单字查表算法。
5. **自动翻页 + 音量键翻页**：多档间隔、任意触摸重置计时、onPause 取消；音量键仅阅读页生效。
   - 借鉴：KOReader `autoturn`、LightRead `MainActivity.kt` 的 `dispatchKeyEvent` 拦截。
6. **笔记导出多格式**：在 JSON 之外增加 Markdown / TXT / CSV（GBK 兼容 Excel）。
   - 借鉴：Anx `export_notes`、Koodo `export.ts`。

---

## 四、明确不照搬（本次不实现）

- **TTS 听书**：Android 原生 `TextToSpeech` 可做，但模拟器无语音数据、无法完整验证；前台服务 + Cue 跟随工作量较大 → 建议独立迭代。
- **点睛阅读/重点词**：需 6.6 万词表 + 分词 DAG + 新词发现，是独立大工程 → 建议后续。
- **页面模板 / RED 高亮规则 / 竖排**：强依赖 WebView CSS 或 上游核心算法 → 不照搬；若做只做原生占位符字段模板。
- **WebDAV 整库同步**：五步安全下载流程是高质量工程范本，但属独立大功能 → 建议后续。

---

## 五、证据索引（关键文件）

- Anx：`lib/models/book_style.dart:3-34`、`lib/constants/note_annotations.dart:14-31`、`lib/dao/reading_time.dart:14-51,128-217`、`assets/foliate-js/src/book.js:754-778`
- Koodo：`src/constants/dropdownList.tsx:271-338`、`src/models/Note.ts:1-45`、`src/utils/file/export.ts:36,349-523`、`src/pages/stats/component.tsx:111-172`
- KOReader：`frontend/apps/reader/modules/readerfont.lua:161-195`、`plugins/autoturn.koplugin/main.lua:25-49,109-124`、`plugins/statistics.koplugin/main.lua:2560-2649`、`readerannotation.lua:16-85`
- LightRead：`src/services/readingStats.ts:26,60-83,119-138`、`src/services/readingClock.ts:8-73`、`src-tauri/android/MainActivity.kt:247-263`
- legado：`ReadBookConfig.kt:923-986`、`constant/PageAnim.kt:6-31`、`ReadAloudCue.kt:1-40`、`EncodingDetect.kt:12-97`

完整逐文件分析见各 Agent 报告（本会话内）。
