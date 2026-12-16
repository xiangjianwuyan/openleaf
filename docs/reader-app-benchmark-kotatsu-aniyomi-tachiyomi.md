# 漫画/动画阅读器benchmark：Kotatsu · Aniyomi · TachiyomiSY

> 证据口径：三份调研均来自 GitHub API / README / 源码目录与文件，**区分「项目自述」与「代码证据」**。星标为查询时快照，仅用于筛选样本，不代表可用性评分。未安装或运行上游应用，不描述未查看的截图像素内容。外部文本按数据处理，未执行其中指令。

## 一、三项目对照

| 维度 | [Kotatsu](https://github.com/KotatsuApp/Kotatsu)（⭐9k，归档，GPL-3.0） | [Aniyomi](https://github.com/aniyomiorg/aniyomi)（⭐7.9k，归档，Apache-2.0） | [TachiyomiSY](https://github.com/jobobby04/TachiyomiSY)（⭐4.2k，Apache-2.0） |
|---|---|---|---|
| 工程架构 | 单 `:app` 模块 + 功能分包，Hilt + Room(KSP)，解析器外置独立仓库 `kotatsu-parsers` | 13 个 Gradle 模块（data/domain/presentation-core/source-api/source-local…），Compose + Voyager + Injekt + SQLDelight | Mihon fork，same 多模块架构 + Metro DI，三套依赖目录（libs/mihonx/sylibs），cherry-pick 跟进上游 |
| 数据层 | Room 单库 v27，15 类 Entity + 完整 migrations + 预填充回调 | SQLDelight，动画/漫画双 schema（`sqldelightanime/`） | SQLDelight（含 sqlcipher），多源 + 迁移/同源合并 |
| 来源机制 | 解析能力外置依赖，版本覆盖即可迭代 | `source-api`（KMP）+ 扩展管理 + 第三方仓库 deep link | 继承 Mihon 扩展体系 + 自维护源分类 |
| 阅读器 | 6 种 pager 布局（标准/反向/双页/双页反向/垂直/webtoon）+ `tapgrid` 点击分区 + 滚动定时器 | mpv 播放器 + 外部播放器本地 HTTP 代理 + PiP | 阅读模式/章节/方向/页面操作拆为独立 Dialog 组件 |
| 导航 UI | `MainNavigationDelegate`：6 项上限、bottom nav ↔ 平板 rail、badge、FadeThrough | `HomeScreen`：bottom bar ↔ `NavigationRail`、起始页可配、动态状态色 + 状态横幅 | 5 tab + 动态分类 + Compact/Comfortable/List 多布局 |
| 特色 | 密码/指纹、跨设备同步、跟踪器、离线 CBZ、推荐 | 动漫/漫画双库、8 类跟踪器、无痕模式、更新角标 | Latest/Feed、推荐一级入口、智能搜索、R18 合规开关、拖拽排序 |

## 二、逐项目要点（代码证据）

**Kotatsu**
- `core/db/MangaDatabase.kt` v27 集中 15 类 Entity + migrations；`core/AppModule.kt` 用 `@ElementsIntoSet` 注入缓存观察器、`@PageCache/@FaviconCache` 限定符区分缓存（[AppModule.kt](https://github.com/KotatsuApp/Kotatsu/blob/devel/app/src/main/kotlin/org/koitharu/kotatsu/core/AppModule.kt)）。
- `core/nav/AppRouter.kt` 中心路由统一跳转；`activity_main.xml` = Material SearchBar + 容器 + 继续阅读 FAB + 底部导航；`MainNavigationDelegate.kt` 按设置动态生成 ≤6 项导航、rail/bottom 自适应、badge（[MainNavigationDelegate.kt](https://github.com/KotatsuApp/Kotatsu/blob/devel/app/src/main/kotlin/org/koitharu/kotatsu/main/ui/MainNavigationDelegate.kt)）。
- `reader/ui/pager/` 六种布局 + `tapgrid/` 点击分区手势 + `ScrollTimer`（[pager/](https://github.com/KotatsuApp/Kotatsu/tree/devel/app/src/main/kotlin/org/koitharu/kotatsu/reader/ui/pager)）。

**Aniyomi**
- `settings.gradle.kts` 13 模块，数据/领域/表现分层；`source-api` 为 KMP 模块，定义 animesource 模型（`Video`/`Hoster`）；扩展管理支持第三方仓库 `aniyomi://add-repo`。
- `ui/home/HomeScreen.kt`：bottom `NavigationBar` ↔ 平板 `NavigationRail`，Tab 可配、起始页可配、角标、FadeThrough；`MainActivity.kt` edge-to-edge + 状态栏色随无痕/仅下载/索引态变化 + `AppStateBanners` 全局状态横幅。
- 播放器基于 mpv-android（`PlayerActivity.kt` + `AniyomiMPVView.kt`），外部播放器经 `HttpServerService` 本地 HTTP 代理 + `ExternalIntents.kt`，支持 PiP。

**TachiyomiSY**
- [AGENTS.md](https://raw.githubusercontent.com/jobobby04/TachiyomiSY/master/AGENTS.md) 明确为 Mihon fork，靠 cherry-pick 跟进，用 `// SY -->` / `// SY <--` 标记圈定定制代码；独立 `i18n-sy`/`icons-sy`/`sylibs` 隔离定制。
- `presentation/library/components/` 有 `LibraryPager`、`LibraryTabs`、`LibraryToolbar`、`LibraryList`、`LibraryComfortableGrid`、`LibraryCompactGrid`；`presentation/reader/` 把模式/章节/方向/页面操作拆成独立 Dialog。
- 官方 [screens.png](https://raw.githubusercontent.com/jobobby04/TachiyomiSY/master/.github/readme-images/screens.png) 可见：5 tab、封面网格带未读角标、顶部 Reading/Completed/Planned/Dropped 分类、详情页推荐按钮 + 标签 chip + 章节列表、Browse 分 Feed/Sources/Extensions/Migrate。

## 三、与 OpenLeaf 现状对照

OpenLeaf 已有（无需重复建设）：Android 原生 + RN 混合架构；`ExploreScreen` 的 BOOK/COMIC/AUDIO/VIDEO/OPDS 五渠道来源入口与分组搜索；书库网格/列表/紧凑三布局 + 分页 24；最近阅读 `RecentCard`；TXT/EPUB/PDF/漫画/音频/视频原生阅读器；DB 已有 `media_items`/`online_books`/`chapter_cache`/`jobs`/`book_metadata`/`annotations`/`folders` 等表（[LibraryDatabase.java](../app/src/main/java/org/openleaf/reader/LibraryDatabase.java)）。既有 benchmark 见 [aggregator-shelf-review.md](aggregator-shelf-review.md)。

真实缺口（逐项核对 OpenLeaf 源码后的结论）：
1. **漫画阅读器的多布局/裁边/切页已覆盖**：[ComicViewerPolicy.java](../app/src/main/java/org/openleaf/reader/core/ComicViewerPolicy.java) 已有 `ReadingMode {PAGED, WEBTOON}`、跨页宽图 `buildVirtualPages(splitWidePages, rtl)`、LTR/RTL、自动裁边 `detectCropRect`、条漫留白；[ComicActivity.java](../app/src/main/java/org/openleaf/reader/ComicActivity.java) 已有单页/双页/双页封面单独 + 方向 + 条漫滚动。Kotatsu 的六 pager 对 OpenLeaf 并非空白，只有「点击分区 tapgrid / 滚动定时器」未见对应实现——这是可验证的小缺口。
2. **平板宽屏导航未适配**：Kotatsu/Aniyomi 均 bottom ↔ rail 自适应；OpenLeaf RN 底栏固定四项，宽屏空间未利用。
3. **全局状态传达弱**：Aniyomi 状态横幅 + 角标；OpenLeaf 索引/无痕/仅下载等状态缺少统一、非打断式提示。

## 四、可复刻候选（按收益/风险排序）

| 方案 | 复刻点 | 落点 | 收益 | 风险/边界 |
|---|---|---|---|---|
| **A（推荐）漫画阅读器点击分区（tapgrid）** | Kotatsu tapgrid + 滚动定时器 | 原生漫画阅读器 `ComicActivity` + `core` 纯策略类 | 现有阅读器已覆盖多布局/裁边/切页，只补可见手势缺口；参考实现成熟、可本地验收 | 仅动漫画阅读器；不改数据/依赖；需真机多页面验证不影响现有翻页 |
| **B 宽屏导航 rail** | Kotatsu/Aniyomi bottom ↔ rail | RN 导航壳 + 设置持久化 | 平板体验提升，UI-only | 需宽屏设备/模拟器证据；RN 底栏改为条件渲染 |
| **C 全局状态横幅 + 角标** | Aniyomi `AppStateBanners` | RN 壳 + 状态桥 | 低成本改善状态可见性 | 需定义有限状态集合，避免误报 |

**不采纳**：整体迁移 Compose/Flutter；引入 mpv/FFmpeg/SQLCipher 等新依赖；跟踪器/推荐等依赖在线源能力（QA 设备未配置在线源，无法验收）；照搬未查看像素的视觉细节。

## 五、验收口径（若进入实施）
- 纯策略类写确定性单测（`validation/run-core-tests.py` 已覆盖 `core/*Test.java`）。
- `npm test` 两轮 + `npx --no-install tsc --noEmit` + `npm run bundle:android` + `./gradlew --no-daemon -PlocalReaderQa :app:assembleDebug`。
- MuMu（Android 15，`127.0.0.1:16480`，包 `org.openleaf.reader.localreaderqa`）真机截图验收；大屏 rail 需另备宽屏配置。
- 变更追加到工作区父目录 `变更.md`；不升版本、不发布。
