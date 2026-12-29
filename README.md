<div align="center">

# 青简 OpenLeaf

**本地优先的 Android 阅读器与媒体库** —— 书籍、漫画、音乐、视频与听书，同在一个书架里。

[![License](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white)](#运行与构建)
[![Version](https://img.shields.io/badge/version-0.72.0-orange.svg)](CHANGELOG.md)
[![React Native](https://img.shields.io/badge/React%20Native-0.88.2-61dafb?logo=react&logoColor=white)](package.json)
[![Java](https://img.shields.io/badge/Java-17-ea580c)](app/build.gradle)

</div>

青简（OpenLeaf）是一款开源、本地优先的 Android 阅读与媒体应用。书库、探索、媒体、我的四个主屏由 React Native 实现；阅读器、播放器、导入、备份与系统集成由 Java/Kotlin 原生层承担。无广告、无账号、无统计 SDK，书籍与阅读进度只保存在本机。

> **当前状态**：`0.72.0`（versionCode 84）内部测试版，尚未发布到应用商店。

## 功能亮点

| 模块 | 能力 |
| --- | --- |
| 书库与导入 | 单文件 / 文件夹扫描导入、系统文件选择器（SAF）原文件引用、SHA-256 内容去重；文件夹、标签、珍藏、排序、格式筛选；多选批量整理与移出；`.olbook` 书包导入导出 |
| 阅读 | TXT / Markdown / EPUB（纯文字与图文双模式）/ MOBI / AZW3 / PDF；字号、行距、页边距、字体、简繁转换、多档主题与 AMOLED、自动翻页、音量键翻页、阅读位置锚点；目录筛选与书内查找；书签、高亮、笔记、想法区；TTS 后台听书 |
| 漫画 | CBZ / ZIP / CBR / RAR / 图片文件夹；单页、双页、封面单独、条漫、LTR / RTL、跨章连读、缩放；VeneraX 离线包与合集、EhViewer 下载、图片 ZIP、EPUB / PDF 转漫画导入 |
| 音乐与视频 | 本地音乐库、CUE 分轨、M3U 播放列表、歌词（LRC / 增强 LRC / SRT / TXT）、队列与插队、倍速、睡眠定时、5 段均衡器与频谱；视频全屏、画中画、字幕、音轨、手势与续播 |
| 来源与发现 | Legado 书源（静态 HTTPS 子集）、OPDS 目录、受限网页阅读、漫画 / 音乐 / 视频 JSON 媒体源；不内置第三方内容站 |
| AI 辅助 | 默认关闭、需自备 OpenAI 兼容接口：选段对照翻译、单章摘要、章节思维导图、文本清洁；发送前确认待发内容，未配置时不影响本地阅读 |
| 数据与工具 | 整库备份与恢复（ZIP + 清单 + SHA-256 校验）、阅读统计（文本 / 漫画 / 听书分列）、标注与想法导出、任务中心、存储分析、文本清洁、本地文件管理、扩展包（声明式本地 JSON，不执行脚本） |

### 架构一览

```mermaid
flowchart TD
    Launch["桌面启动"] --> Shell["RnShellActivity<br/>React Native 四屏：书库 / 探索 / 媒体 / 我的"]
    External["外部打开 / 分享"] --> Main["MainActivity"]
    Shell --> Bridge["OpenLeafNativeModule<br/>Kotlin 桥接"]
    Bridge --> Readers["阅读器与编辑器"]
    Bridge --> Media["漫画 / 音频 / 视频 / 听书"]
    Bridge --> Library["导入 / 书库 / 备份 / 来源"]
    Main --> Readers
    Main --> Media
    Main --> Library
    Readers --> Core["core/ 纯 JVM 规则"]
    Media --> Core
    Library --> Core
    Library --> Store[("SQLite · SharedPreferences · SAF 文件")]
```

- **主屏与内容分离**：进入阅读页、播放器后全部由原生层渲染，翻页、解码、文件访问和后台播放不经过 JS 桥。
- **纯 JVM 核心**：章节索引、解析、搜索、锚点、备份校验等规则位于 `core/`，不依赖 Android，可直接在桌面跑单测。
- **两个入口**：桌面启动进入四屏主界面；外部「打开方式 / 分享」走 `MainActivity`，最终来到同一套原生能力。

## 运行与构建

应用支持 Android 8.0（API 26）及以上，`compileSdk 37`、`targetSdk 35`。完整环境说明、Android Studio 步骤与排障见 [docs/BUILD.md](docs/BUILD.md)。

需要 JDK 17、Android SDK Platform 37.0、Build Tools 37.0.0、NDK 27.0.12077973、CMake 3.22.1、Node.js 22.13+ 与 Python 3.12。

```sh
npm ci
python validation/run-core-tests.py   # 纯 JVM core 回归
npm test && npm run typecheck         # RN 测试与类型检查
npm run bundle:android                # 修改 RN 代码后必须重打 bundle
./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
python validation/check-rn-apk.py     # 核对 APK 内的 bundle 与原生库
```

Android 宿主读取 APK 内的 `app/src/main/assets/index.android.bundle`，Gradle 不会自动打包 JavaScript。设备验收使用 `-PlocalReaderQa` 构建独立 QA 包，边界与步骤见 [TESTING.md](TESTING.md)；Windows 中文路径问题见 [docs/BUILD.md](docs/BUILD.md#windows-路径问题)。单测、构建与 Lint 通过都不替代真机或模拟器验收。

## 文档索引

| 文档 | 内容 |
| --- | --- |
| [docs/USAGE.md](docs/USAGE.md) | 使用指南：四屏入口、导入与整理规则、书内查找、隐私与格式边界 |
| [docs/BUILD.md](docs/BUILD.md) | 构建环境、Android Studio、命令行、隔离 QA 包、CI 与常见问题 |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 分层职责、主路径、代码地图与数据存储 |
| [docs/archive/](docs/archive/) | 历史归档：旧版发布说明、早期验证原文与候选快照说明 |
| [LEARNING_PATH.md](LEARNING_PATH.md) | 5 步学习路径：给想读代码、借鉴工程方法的人 |
| [DEVELOPMENT_WORKFLOW.md](DEVELOPMENT_WORKFLOW.md) | 开发工作流、变更分类门禁与 Skills 路由 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 贡献方式、评审模板与禁止提交的内容 |
| [TESTING.md](TESTING.md) | 设备冒烟闸门、隔离 QA 包与体验迁移门禁 |
| [CHANGELOG.md](CHANGELOG.md) | 版本更新记录 |
| [docs/adr/](docs/adr/) | 架构决策记录：统一媒体库、语义色、发布门禁 |
| [LEGADO.md](LEGADO.md) / [SOURCES.md](SOURCES.md) | Legado 书源与媒体源协议 |
| [docs/visual-workflow.md](docs/visual-workflow.md) | 用 `npm run visualize` 生成离线验证状态页 |
| [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) | 第三方组件与许可说明 |

## 隐私与边界

- **数据留在本机**：书架与元数据存于 SQLite，设置与进度存于 SharedPreferences；已关闭系统备份，没有云同步、账号或统计 SDK。
- **文件访问克制**：导入通过系统文件选择器，不申请“管理所有文件”。普通书籍默认直接引用原文件；部分漫画合集、转换结果和 `.olbook` 才会生成本地副本。删除原文件必须逐项勾选、核对 SHA-256 并再次确认。
- **联网由用户主动触发**：仅网页阅读、书源、OPDS、媒体源与 AI 功能会联网。AI 默认关闭、需自备 API key，发送前会展示接收方与待发内容并请求确认。
- **已知边界**：不支持 DRM / 加密电子书、7z / CB7、RAR5；EPUB 不执行书内脚本、不加载外部资源；网页阅读关闭 JavaScript 与 Cookie；PDF 仅逐页渲染，不做文本搜索或 OCR；在线书源只支持声明式静态 HTTPS GET 子集。完整说明见 [docs/USAGE.md](docs/USAGE.md#格式与能力边界)。

## 参与贡献

有问题或建议请到 [GitHub Issues](https://github.com/xiangjianwuyan/openleaf/issues) 反馈：提交问题请写明应用版本、Android 版本、设备型号、复现步骤、预期与实际结果；附带的故障文件请使用可公开授权的最小样本，不要上传私人书库、签名或密钥。Pull Request 请说明改动范围、验证证据与回退方式，并先阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 致谢与许可

功能设计参考了 Koodo Reader、KOReader、LightRead、Anx Reader、Legado 等开源阅读器；简繁单字表来自 [foliate-js](https://github.com/johnfactotum/foliate-js)；离线漫画包设计参考 [VeneraX](https://github.com/Kyosee/VeneraX/releases)。各项实现与第三方许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

本项目以 **GNU Affero General Public License v3.0（AGPL-3.0）** 发布，详见 [LICENSE](LICENSE)。仓库不包含签名密钥、访问令牌、书籍原文或第三方内容站。
