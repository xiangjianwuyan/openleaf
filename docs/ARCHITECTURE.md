# 架构与代码地图

本文件帮助第一次接触项目的人快速建立心智模型。项目定位、功能与构建见 [README](../README.md) 与 [docs/BUILD.md](BUILD.md)；开发流程与验收门禁见 [DEVELOPMENT_WORKFLOW.md](../DEVELOPMENT_WORKFLOW.md)。

## 分层总览

```mermaid
flowchart TB
    Launch["桌面启动"] --> Host["RnShellActivity<br/>React Native 宿主"]
    subgraph RN["rn-shell/ · React Native 四屏"]
        Shelf["ShelfScreen 书库"]
        Explore["ExploreScreen 探索"]
        Media["MediaScreen 媒体"]
        Mine["MineScreen 我的"]
        Logic["library.ts · libraryReader.ts · shelfGrid.ts · exploreLogic.ts 等"]
    end
    Host --> RN
    External["外部打开 / 分享"] --> Main["MainActivity"]
    RN -->|"TurboModule 契约与 Kotlin 桥接"| Bridge["OpenLeafNativeModule"]
    Bridge --> Native["Android 原生页面与服务"]
    Main --> Native
    Native --> Core["core/ 纯 JVM 规则"]
    Native --> Platform["系统能力：Media3 · TTS · WebView · PdfRenderer · SAF"]
    Native --> Store[("SQLite · SharedPreferences · 应用私有缓存 · SAF 引用的原文件")]
```

- **主屏在 React Native**：书库、探索、媒体、我的四个页面由 `rn-shell/` 实现，负责页面组合、交互与轻量展示逻辑。
- **内容消费在原生层**：阅读页、漫画页、音频 / 视频播放器、TTS 服务、导入与备份页面均为 Java/Kotlin Activity 或 Service。进入阅读后，翻页、解码、排版与播放不经过 JS 桥。
- **业务规则在 `core/`**：章节索引、解析、搜索、锚点、排版意图、备份校验、媒体策略等为纯 Java，不依赖 Android UI，可直接在 JVM 上测试。
- **两个入口到同一套能力**：桌面启动走 `RnShellActivity` → RN 四屏 → 原生桥；系统「打开方式 / 分享」走 `MainActivity` → 原生页面。新增或修改入口时要同时检查两边。

## 入口与主路径

1. **桌面启动**：`AndroidManifest.xml` 的 LAUNCHER 指向 `RnShellActivity` → 加载 `ReactHost` → `rn-shell/src/App.tsx` 按标签挂载四个屏幕之一 → 用户操作经 `rn-shell/src/native.ts` / `rn-shell/src/specs/OpenLeafNativeModule.ts` 调用 `OpenLeafNativeModule.kt` → 启动对应原生 Activity / Service。
2. **外部打开 / 分享**：`MainActivity` 接收 `VIEW` / `SEND` 意图，按格式路由到原生阅读器或导入流程。
3. **RN 与原生通信**：`ReactPackage` 手动注册 `ReactContextBaseJavaModule`，约 44 个 `@ReactMethod`，其中少量为同步方法（例如打开阅读器）；TypeScript 侧的 Spec 是手写契约，不依赖 Codegen。`rn-shell/__tests__/nativeModuleContract.test.cjs` 校验名称、参数与返回形状，但不能替代真实线程与嵌套语义测试。
4. **原生页返回**：原生页面通过 `startActivityForResult` / 事件通知把结果交回 RN；书架在前台与数据变更时重新订阅读取。

## 目录与职责

```text
app/src/main/
  java/org/openleaf/reader/
    application/          应用装配与依赖
    core/                 纯 JVM 规则（解析、索引、锚点、排版、媒体策略、备份校验等）
    RnShellActivity.kt    React Native 主屏宿主
    OpenLeafApplication.kt  ReactHost 初始化与原生包注册
    OpenLeafNativeModule.kt / OpenLeafNativePackage.kt  RN 与原生桥接
    MainActivity.java     外部打开 / 分享入口与旧原生页面
    BookStore.java        原文件引用、内容哈希、来源记录、归档与安全删除
    LibraryDatabase.java  SQLite 表结构与迁移
    PickerImport.java / DirectoryScanner.java / FolderImportActivity.java
                          文件选择、目录扫描、批量导入与去重
    OrganizeBooksActivity.java / DeleteBookActivity.java / BookDetailActivity.java
                          书架整理、删除范围、详情与元数据
    TaggedBookPackage.java / BookMetadataStore.java / CoverFiles.java
                          .olbook 书包、标签与书评、封面
    ReaderActivity.java   TXT / MD / EPUB 文字阅读、标注、查找与阅读设置
    EpubActivity.java     EPUB 图文版（WebView）、目录、CFI 标注与搜索
    BookSearchActivity.java  书内搜索结果列表
    PdfActivity.java      PDF 逐页渲染、缩放、裁边与页码
    ComicActivity.java / ComicZipImport.java / VeneraComicsImport.java / EhViewerImport.java
                          漫画阅读、CBZ / ZIP / RAR 章节、Venera / EhViewer 导入
    LocalMusicLibraryActivity.java / AudioPlayerActivity.java / TtsActivity.java
                          本地音乐库、音频播放器、朗读界面
    OpenLeafMediaService.java / TtsPlaybackService.java / AudioProcessorChain.java
                          后台媒体播放与 TTS 前台服务、音效处理链
    VideoPlayerActivity.java / VideoPlayback.java  视频播放、画中画与字幕
    MediaSourceActivity.java / MediaSourceClient.java / LegadoActivity.java / CatalogActivity.java
                          媒体源、Legado 书源、OPDS 目录
    WebActivity.java      受限 HTTPS 网页阅读
    ExtensionPackActivity.java / ExtensionPackStore.java / ExtensionScreen.java
                          扩展包（本地 JSON 声明式清单）与 AI 设置
    AiClient.java / AiHttpTransport.java / AiSendConfirmation.java
                          AI 请求、传输与发送前确认
    BackupActivity.java / LibraryBackup.java / LibraryRestore.java
                          书库备份与恢复
    JobsActivity.java / SqliteJobRepository.java / DownloadJobRunner.java
                          任务中心、任务持久化与下载
    LocalFilesActivity.java / LocalTextEditorActivity.java / TextCleanerActivity.java
                          本地文件管理、文本编辑、文本清洁
    StatsActivity.java / ReadingStatsStore.java / AnnotationStore.java / IdeaStore.java
                          阅读统计、标注与想法
    Validation 相关脚本与测试位于 validation/、core-tests/、rn-shell/__tests__/
  assets/index.android.bundle  RN 打包产物（构建前由 npm run bundle:android 刷新）
  assets/welcome.txt           内置原创示例内容
  cpp/                         libmobi 桥接、Venera 预编译 JNI、RN 启动入口
rn-shell/
  src/App.tsx                  四屏路由与共享 Provider
  src/screens/                 ShelfScreen / ExploreScreen / MediaScreen / MineScreen
  src/components/              Chrome、BookCover、Icon、MiniPlayer 等通用组件
  src/library*.ts             书库订阅、批量读取、超时与缓存
  src/exploreLogic.ts          探索页筛选与分页规则
  src/native.ts / specs/       RN 原生接口契约与调用适配
  __tests__/                   RN 逻辑与契约测试
core-tests/                   纯 JVM 核心回归（main() + 断言，自动发现）
validation/                   回归脚本、APK/bundle 校验、设备取证与报告脚本
docs/                         使用、构建、架构文档与 ADR
skills/                       项目级重复流程 Skills
.github/workflows/            持续集成
```

部分文件职责集中且体积较大（`ReaderActivity`、`MainActivity`、`EpubActivity`、`OpenLeafNativeModule` 等），改动前先读对应流程文档与调用点；每次只抽取一个完整流程，避免大范围重构与功能改动混在一起。

## 数据与存储

| 数据 | 位置 | 说明 |
| --- | --- | --- |
| 书架、来源、归档、标签、元数据、标注、统计、任务 | SQLite（`LibraryDatabase`） | 事务写入；升级通过版本迁移完成，旧数据尽量保留 |
| 阅读设置、位置、收藏、播放偏好 | SharedPreferences | 按模块划分键空间；旧键兼容由迁移逻辑处理 |
| 原文件 | 用户选择的存储位置（SAF URI） | 默认直接引用，不复制进应用；授权失效需重新关联 |
| 应用副本 | 应用私有目录 | 漫画合集、转换结果、`.olbook`、旧版本遗留副本 |
| 缓存 | 应用私有缓存目录 | 章节、封面、漫画页、临时解码等，可重建，可清理 |
| 备份 | 用户选择的导出位置 | ZIP 含清单、书库数据与书文件本体；恢复前校验 SHA-256 |

## 关键约束与决策

- **core 不依赖 Android**：新增规则优先放进 `core/` 并补纯 JVM 测试；需要在 Android 层使用时再接线。
- **不随意新增依赖**：新增依赖需说明用途与版本，并同步 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) 与相关许可说明。
- **RN 源码与 bundle 必须一致**：修改 `rn-shell/` 后执行 `npm run bundle:android`；CI 与 `validation/check_rn_bundle.py` 会在独立目录重打并比对 SHA-256。
- **旧入口与旧数据兼容**：`MainActivity`、旧书架副本、旧备份、旧书包与旧偏好键仍有读取路径，清理前先确认无引用与迁移责任。
- **入口对称检查**：同一能力常有 RN、原生、外部打开多个入口；改动一处时全仓核对其他入口与返回值处理。
- **发布门禁**：入口、面板、布局、动画类改动必须做改前基线、同一设备对照与三条硬门禁；详见 [ADR-003](adr/ADR-003-release-gates-and-baseline-first.md) 与 [DEVELOPMENT_WORKFLOW.md](../DEVELOPMENT_WORKFLOW.md)。

架构决策记录：

- [ADR-001 统一媒体库](adr/ADR-001-unified-media-library.md)
- [ADR-002 语义色按主题分档](adr/ADR-002-semantic-colors-per-theme.md)
- [ADR-003 发布门禁与基线先行](adr/ADR-003-release-gates-and-baseline-first.md)
