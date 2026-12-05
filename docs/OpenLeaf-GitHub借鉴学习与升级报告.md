# OpenLeaf GitHub 同类项目借鉴学习与升级报告

> 本报告基于 GitHub 开源生态调研，覆盖**小说阅读器、漫画阅读器、音视频播放器、文件管理**四大核心模块，提炼其高价值功能、交互逻辑与 UI 设计规范，并记录已落地到 OpenLeaf `0.67.0` 的具体升级。

---

## 一、四大领域 GitHub 参考项目清单

### 1. 小说 / 电子书阅读器
| 项目 | Star | 核心技术/亮点 | 可借鉴到 OpenLeaf 的点 |
| --- | --- | --- | --- |
| [koreader/koreader](https://github.com/koreader/koreader) | ⭐31.5k | 极致本地多格式（EPUB/PDF/DjVu/FB2）、墨水屏深度适配、页脚状态栏自定义、手势/亮度调节 | 已落地：全局墨水屏模式、页脚剩余时间、共享亮度调节；后续可借鉴自定义手势热区 |
| [koodo-reader/koodo-reader](https://github.com/koodo-reader/koodo-reader) | ⭐29.1k | 现代多端阅读器、划词翻译/笔记/摘要、卡片式书架与标签筛选 | 已落地：选段 AI 对照翻译、统一阅读记录（批注/书评/想法）与 Markdown 导出 |
| [smuyyh/BookReader](https://github.com/smuyyh/BookReader) | ⭐7.0k | 中文小说阅读器经典交互：仿真翻页、章节缓存、顶底栏快捷入口 | 已落地：TXT/MD 仿真翻页、经典两行五槽底栏（目录/亮度/排版/听书/更多） |

### 2. 漫画阅读器
| 项目 | Star | 核心技术/亮点 | 可借鉴到 OpenLeaf 的点 |
| --- | --- | --- | --- |
| [mihonapp/mihon](https://github.com/mihonapp/mihon) | ⭐25.9k | Android 开源漫画标杆：左右/右左/条漫阅读模式、页码滑块即时预览、双击/双指缩放、扩展隔离 | 已落地：页码滑块即时预览与确认跳转、大图缩放工具栏（页码/适屏/关闭）、灰度墨水屏模式 |
| [KotatsuApp/Kotatsu](https://github.com/KotatsuApp/Kotatsu) | ⭐9.0k | Material 3 卡片式漫画书库、清爽阅读器控制栏与本地 CBZ/ZIP 浏览 | 已落地：单行紧凑漫画底栏（6dp 间距）、失败状态显式提示 |
| [komikku-app/komikku](https://github.com/komikku-app/komikku) | ⭐5.1k | Mihon 分支，强调双页拼合与阅读器细节打磨 | 后续可借鉴：双页自动裁边与长条漫预加载 |

### 3. 音视频播放器
| 项目 | Star | 核心技术/亮点 | 可借鉴到 OpenLeaf 的点 |
| --- | --- | --- | --- |
| [anilbeesetti/nextplayer](https://github.com/anilbeesetti/nextplayer) | ⭐4.9k | 纯原生 ExoPlayer 视频播放器、Material 3、倍速/音轨/字幕/画面比例/亮度调节 | **本次落地**：视频播放页新增 **倍速循环切换（1.0×/1.25×/1.5×/2.0×/0.75×）** 与 **`☀ 亮度` 快捷入口**，与画面比例、音轨/字幕同排 |
| [moneytoo/Player](https://github.com/moneytoo/Player) | ⭐2.8k | 轻量极简 ExoPlayer 播放器，零冗余界面、外挂字幕无缝重载 | 已落地：外挂字幕重载保持当前进度与暂停态 |
| [CarGuo/GSYVideoPlayer](https://github.com/CarGuo/GSYVideoPlayer) | ⭐21.5k | 16 KB 页对齐、多内核适配、外挂字幕、亮度/音量控制 | 已落地：16 KB ELF 页对齐兼容与本地/在线双源播放 |

### 4. 本地文件管理
| 项目 | Star | 核心技术/亮点 | 可借鉴到 OpenLeaf 的点 |
| --- | --- | --- | --- |
| [1hakr/AnExplorer](https://github.com/1hakr/AnExplorer) | ⭐2.1k | Material 全设备文件管理器，支持分类视图、排序切换、存储分析 | **本次落地**：本地文件管理页新增 **排序切换按钮（按名称 / 按大小 / 按类型）**，紧邻搜索胶囊框，快速定位大文件与音视频 |
| [Local1stDotApp/XFiles](https://github.com/Local1stDotApp/XFiles) | ⭐103 | 离线优先、零网络零遥测、Material 3 文件管理 | 与 OpenLeaf 本地优先/SAF 目录授权原则高度一致 |
| [aiyu-ayaan/Findex](https://github.com/aiyu-ayaan/Findex) | ⭐15 | 存储分析、重复文件查找、隐私优先 | 已落地：书库导入页「存储分析」按体积降序排行 |

---

## 二、本次落地升级明细（OpenLeaf `0.67.0`）

1. **视频播放器控制区升级**（`MediaSourceActivity.java`）：
   - 借鉴 `nextplayer` / `moneytoo/Player`，在「来源与播放设置」卡片顶部整合为紧凑三钮快捷排：**`画面：完整/填满`** · **`倍速：1.0×`（循环切换 1.0×/1.25×/1.5×/2.0×/0.75×）** · **`☀ 亮度`**（复用全局 `ReaderBrightness`）。
2. **本地文件管理排序升级**（`LocalFilesActivity.java`）：
   - 借鉴 `AnExplorer` / `XFiles`，在搜索框右侧新增 **`排序：名称` / `大小` / `类型`** 一键切换按钮，目录始终置顶，文件按当前模式实时重排，便于快速找到大体积 PDF/漫画/视频文件。
