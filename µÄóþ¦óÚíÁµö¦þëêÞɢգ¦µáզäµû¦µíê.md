# 探索页改版落地映射方案

状态：规划中，等待用户确认后实施
原型基准：`D:\download\探索页改版原型.html`
源码根目录：`C:\Users\欧阳\Documents\deepseek-harness\default-workspace\deliverables\openleaf-source-work-20261209`

## 1. 现状快照

### 入口与现有页面

- `rn-shell/src/App.tsx:13-49` 负责四个底部 Tab，探索页由 `ExploreScreen` 挂载；`MiniPlayer` 是全局播放条，已经覆盖所有页面。
- `rn-shell/src/screens/ExploreScreen.tsx:14-32` 目前定义图书、漫画、音频、视频、OPDS、网页频道。漫画在 RN 内展示来源与搜索，其余频道主要跳原生来源/目录页。
- `rn-shell/src/screens/ExploreScreen.tsx:63-77` 通过 `getOverview()` 读取来源数量；`216-263` 对未配置频道显示真实空态与来源管理入口。
- `rn-shell/src/screens/ExploreScreen.tsx:370-510` 的 `ComicExplorer` 负责漫画来源列表、Venera 目录导入和来源管理；`513-587` 的 `ComicSearch` 支持单来源搜索、分页、去重、详情入口。
- `rn-shell/src/components/MiniPlayer.tsx:15-71` 已实现朗读/音频续播、播放暂停、下一句、停止和返回原生播放器，不需要为探索页另造播放条。
- `rn-shell/src/components/BookCover.tsx` 是现有封面组件；`rn-shell/src/components/Chrome.tsx` 提供 `PageHeader`、`Notice`、`Sheet` 等壳层组件；主题由 `rn-shell/src/theme.tsx` 的 `useSettings()` 提供。

### 真实数据与原生桥

- `rn-shell/src/specs/OpenLeafNativeModule.ts:95-108` 目前只有通用的 `ExploreSource`、`ExploreResult`（id/title/subtitle/cover）以及漫画/Venera API。
- `OpenLeafNativeModule.kt:372-410` 暴露 `listExploreSources`、`searchExploreSource`、漫画详情/章节和 Venera 管理；线程、取消和 60 秒来源超时已由 `explore()` 统一处理。
- `LegadoClient.java:17-100` 已有真实文字书源解析和 `search(Source, keyword, page, signal)`，结果含标题、作者、封面、简介、详情/目录地址；当前通过原生 `LegadoActivity` 使用，尚未桥接到 RN 探索结果模型。
- `MediaSourceClient.java:11-73` 已有真实 music/comics/video 数据源、分页搜索、详情、封面页和视频流协议，结果目前由 `MediaSourceActivity` 消费。
- `CatalogClient.java:26-100` 已有真实 OPDS 目录读取与分页/获取链接能力，当前由 `CatalogActivity` 消费。
- `rn-shell/src/library.ts` 与 `MiniPlayer` 已有播放状态上下文，探索页只需复用，不应复制播放状态。

### 与原型的核心差距

原型的布局和交互可以迁移，但其 `D:\download\探索页改版原型.html` 的脚本部分使用 `SRCS`、seeded `BOOKS` 和模拟池，分页、推荐、榜单及刷新均为演示数据/Toast。项目当前没有统一的跨频道“发现项”协议，也没有真实推荐、收藏榜、最新上架、来源聚合搜索或订阅源 API。因此不能只改 RN 样式后把演示数据带入生产。

## 2. 原型到项目的映射

| 原型区域/交互 | 现有复用 | 需要新增或调整 | 数据真实性边界 |
|---|---|---|---|
| 五频道胶囊 | `ExploreScreen` 的 `CHANNELS`、`PageHeader`、主题色 | 将频道收敛为图书/漫画/音频/视频/订阅；OPDS/网页作为来源类型或独立入口，不伪装成第五频道 | 频道来源数来自 `getOverview`/来源列表 |
| 频道下来源横向 Tab | 漫画 `listExploreSources('comics')` | 统一 `ExploreSourceTab`，为 book/music/video/comic/opds 分别加载真实来源；订阅需定义协议 | 未配置时沿用真实空态和“管理来源”入口 |
| 随机/最新/排行/书库浏览分段 | 现有 `Pressable`、`ScrollView`、主题组件 | 新增 `ExploreModeBar` 和模式状态机；每个模式必须有对应原生接口或明确不可用态 | 不能用 seeded 随机；随机需来源端支持或本地已加载结果集洗牌并标明范围 |
| 最新上架分页 | 漫画 `ComicSearch` 的 page/去重/结束判定可借鉴 | 统一分页状态、页码、请求序列、列表回顶；建议使用 `FlatList`/`onContentSizeChange` + `scrollToOffset` | 只有来源适配器返回分页结果时启用；否则显示“该来源不支持最新” |
| 封面/标题/简介/元信息标签 | `BookCover`、现有 `ExploreResult` | 扩展统一 `ExploreItem`（作者、字数/页数、来源、分类、状态、收藏数、更新时间、kind）和 `ExploreCard` | 缺字段时隐藏标签，不填演示值 |
| “猜你想读”子 Tab与换一批 | 现有卡片、`Icon`、`Pressable`、主题 | 新增 `RecommendationPanel`；新增真实推荐接口或先显示“来源未提供推荐” | 不能以本地随机书籍冒充线上推荐；“每日20篇”需服务端/来源协议定义 |
| 热门榜横向 TOP1-9 | 横向 `ScrollView` 模式可复用 | 新增 `RankingRail`/`RankingCard` | 必须有收藏/热度字段和时间窗口；无真实榜单接口则不渲染榜单区 |
| 独立搜索页/浮层 | `ExploreSheet`、`TextInput`、`ComicSearch` 的请求锁和错误态 | 新增 `ExploreSearchSheet`：来源多选、聚合开关、排序、热门词、结果/空态 | 聚合搜索只能调用已选来源并按稳定 key 去重；排序字段缺失时不可伪造 |
| 书库浏览 | `OpenLeafNativeModule.getShelf/getLibrary`、`ShelfBook`/`LibraryBook`、`BookCover` | 新增 `ExploreLibraryBrowser`；来源下拉、A-Z、搜索、筛选字段映射 | 仅显示本机库数据；标签必须来自真实字段；不把在线结果写入书库 |
| 书库筛选 | `ShelfBook`/数据库已有读书状态、标签、文件夹边界 | 先补齐原生返回的 `source/status/completion/access/length` 字段或定义可用字段白名单 | “高订”等原型标签若当前模型没有来源，必须先补数据契约，否则隐藏 |
| 迷你播放条 | `App.tsx` 中的 `MiniPlayer` 与 `PlaybackProvider` | 无新增；检查探索列表底部 padding，避免被全局条遮挡 | 仅有真实可续播媒体时显示，当前实现已满足 |
| FAB 刷新 | `Pressable`、`Icon`、请求版本号模式 | 新增 `ExploreRefreshFab`，只在随机发现/书库浏览显示，绑定真实 reload；动画用 RN `Animated` | 刷新失败必须保留旧数据并给 Notice/Toast，不得清空成假空态 |
| 按压反馈/隐藏滚动条/无横溢 | 项目已有 `Pressable` 和 horizontal ScrollView | 统一 `showsHorizontalScrollIndicator={false}`、`android_ripple`/opacity、卡片宽度约束 | 需要 Android 真机或 MuMu 做触控与窄屏回归 |

## 3. 推荐的数据契约

### RN 统一模型

建议新增 `rn-shell/src/explore/types.ts`：

```ts
export type ExploreChannel = 'book' | 'comic' | 'audio' | 'video' | 'subscription';
export type ExploreMode = 'random' | 'latest' | 'ranking' | 'library';
export type ExploreSort = 'relevance' | 'latest' | 'favorites' | 'title';

export type ExploreItem = {
  id: string;
  title: string;
  author?: string;
  description?: string;
  cover?: string;
  sourceId: string;
  sourceName: string;
  category?: string;
  lengthLabel?: string;
  status?: 'ongoing' | 'completed' | 'unknown';
  favoriteCount?: number;
  updatedAt?: string;
  kind: ExploreChannel;
};

export type ExplorePage = {
  items: ExploreItem[];
  page: number;
  totalPages?: number;
  hasNext: boolean;
};
```

该模型只描述展示契约，不允许 RN 自行补造数据。原生适配器负责将 Legado、MediaSource、OPDS/Venera 结果归一化。

### 原生桥建议

在 `OpenLeafNativeModule.ts` 与 `OpenLeafNativeModule.kt` 增加成对 API，名称可按现有命名风格确定：

- `listExploreSources(kind)` 扩展为所有真实 kind，返回能力字段：`supportsSearch/latest/ranking/random/library`。
- `searchExploreSources(request)`：sourceIds、query、page、sort、aggregate，返回 `ExplorePage`。
- `browseExploreSource(request)`：mode、sourceId、page、filters，返回 `ExplorePage`。
- `getExploreRecommendations(request)`：tab、sourceId、limit、cursor，返回 `ExplorePage`。
- `getExploreRanking(request)`：sourceId、kind、window、limit，返回 `ExplorePage`。

Kotlin 侧建议新增 `ExploreContentAdapter`/`ExploreRepository`，分别适配 `LegadoClient`、`MediaSourceClient`、`CatalogClient` 和现有 `ExploreComics`；不要让 `ExploreScreen.kt` 或 RN 直接拼接 URL。每个请求沿用 `CancellationSignal`、HTTPS 校验、响应大小上限和 `EXPLORE` 有界线程池。

## 4. 建议实施分期

### Phase 0：接口与能力盘点（必须先做）

文件：

- `rn-shell/src/specs/OpenLeafNativeModule.ts`
- `app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt`
- 新增 `app/src/main/java/org/openleaf/reader/ExploreContentAdapter.java`
- 新增 `app/src/main/java/org/openleaf/reader/ExploreRepository.java`
- 新增/扩展对应 instrumentation 与 RN smoke tests

验收：每个频道/来源明确支持的模式；接口失败、取消、无能力均有可展示状态。若某后端没有推荐/排行数据，能力字段为 false，RN 隐藏对应区块而不是造数据。

### Phase 1：RN 壳层与真实漫画/图书搜索

文件：

- `rn-shell/src/screens/ExploreScreen.tsx`（拆分为容器，避免继续扩大单文件）
- 新增 `rn-shell/src/screens/explore/ExploreHeader.tsx`
- 新增 `rn-shell/src/screens/explore/ExploreSourceTabs.tsx`
- 新增 `rn-shell/src/screens/explore/ExploreModeBar.tsx`
- 新增 `rn-shell/src/screens/explore/ExploreSearchSheet.tsx`
- 新增 `rn-shell/src/screens/explore/ExploreItemCard.tsx`
- 新增 `rn-shell/src/screens/explore/ExploreLibraryBrowser.tsx`
- 新增 `rn-shell/src/explore/types.ts`、`selectors.ts`

先交付来源 Tab、空态、单来源搜索、真实分页、书库浏览与 A-Z；这些可以用现有漫画桥和 `getShelf/getLibrary` 验收。

### Phase 2：音频/视频/OPDS 接入

复用 `MediaSourceClient` 与 `CatalogClient` 的真实协议，补齐详情/打开/下载动作。媒体播放仍走 `MiniPlayer`/原生播放器，不把远程媒体写成本地书。

### Phase 3：推荐、排行榜、随机发现、聚合搜索

只有 Phase 0 的能力字段和后端数据契约落地后实施。聚合搜索在原生层并发请求已勾选来源、按 `kind + sourceId + id` 去重、保留来源标签与单源错误；排序在字段存在时执行。

### Phase 4：视觉与交互收口

接入项目主题而非硬编码原型色；补窄屏/横向滚动/按压/刷新动画/列表回顶/底部播放条避让，并在真机与 MuMu 做完整验收。

## 5. 文件改动清单（确认后执行）

### 必改

- `rn-shell/src/screens/ExploreScreen.tsx`：改为新容器，保持现有导入与漫画详情语义。
- `rn-shell/src/specs/OpenLeafNativeModule.ts`：增加统一探索请求/分页/能力类型。
- `app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt`：桥接新 repository，保留取消、超时、忙拒绝。
- `rn-shell/__tests__/smoke.test.cjs`：结构和语义回归。

### 建议新增

- `rn-shell/src/explore/types.ts`
- `rn-shell/src/explore/selectors.ts`
- `rn-shell/src/screens/explore/ExploreHeader.tsx`
- `rn-shell/src/screens/explore/ExploreSourceTabs.tsx`
- `rn-shell/src/screens/explore/ExploreModeBar.tsx`
- `rn-shell/src/screens/explore/ExploreItemCard.tsx`
- `rn-shell/src/screens/explore/ExploreSearchSheet.tsx`
- `rn-shell/src/screens/explore/ExploreLibraryBrowser.tsx`
- `rn-shell/src/screens/explore/RecommendationPanel.tsx`
- `rn-shell/src/screens/explore/RankingRail.tsx`
- `rn-shell/src/screens/explore/ExploreRefreshFab.tsx`
- `app/src/main/java/org/openleaf/reader/ExploreContentAdapter.java`
- `app/src/main/java/org/openleaf/reader/ExploreRepository.java`
- `app/src/androidTest/java/org/openleaf/reader/ExploreContractInstrumentation.java`

### 按能力扩展

- `app/src/main/java/org/openleaf/reader/LegadoClient.java`：仅在需要返回完整元数据/分页能力时扩展。
- `app/src/main/java/org/openleaf/reader/MediaSourceClient.java`：映射作者、分类、更新、收藏等字段时扩展 JSON 契约。
- `app/src/main/java/org/openleaf/reader/CatalogClient.java`：若要在 RN 内展示 OPDS 列表，增加分页游标/来源标识映射。
- `rn-shell/src/components/BookCover.tsx`：只有新卡片需要非破坏性尺寸/占位能力时才改。
- `rn-shell/src/App.tsx`、`rn-shell/src/components/MiniPlayer.tsx`：原则上不改，仅验证全局播放条和底部安全间距。

## 6. 验收清单

实施后逐项验证：

1. 五频道切换；来源 Tab、无来源空态、管理来源入口。
2. 随机/最新/排行/书库模式；不支持的能力显示明确反馈而非空白。
3. 最新分页：前进/后退、页码、内容替换、回到列表顶部。
4. 搜索页：来源多选、聚合开关、去重、综合/最新/收藏/A-Z 排序、热门词和空结果引导。
5. 书库模式：来源切换、搜索、A-Z、真实字段筛选。
6. 推荐与榜单：仅在接口返回真实数据时显示，换一批有 loading/失败反馈。
7. MiniPlayer：朗读/音频续播不被遮挡，点击可返回播放器。
8. FAB 刷新：仅在指定模式显示，旋转状态和失败保留旧结果。
9. Android 真机/MuMu：窄屏、横向滚动、按压反馈、无横向溢出、旋转与返回。
10. `npm test`、TypeScript、Android debug/QA assemble；原生 instrumentation 覆盖取消、超时、聚合部分失败和能力为空。

## 7. 未覆盖与需要确认的产品决策

- 当前项目没有真实“订阅”来源协议；需要确认订阅是 RSS/OPDS feed、站点订阅还是第三方服务。未确认前只保留频道与空态，不实现假数据。
- “热门榜/收藏数/每日20篇”需要数据提供方和时间窗口；当前适配器没有统一字段，不能凭本地书库推断在线热榜。
- “高订/免费/短篇集”等筛选标签不是现有 `ExploreResult` 字段；需要后端字段或明确删减/改名。
- “随机发现”需要来源端随机接口或明确允许在已加载真实结果中洗牌；二者体验和请求成本不同。
- 用户确认后建议先批准 Phase 0+Phase 1，完成真实搜索/书库闭环，再决定是否进入 Phase 2/3；否则一次性改造会在没有数据协议时产生不可验收的 UI。

## 8. 当前结论

推荐采用“API/能力契约优先，先做真实漫画/图书搜索与书库浏览，再接媒体与推荐榜单”的分期方案。这样能完整复用现有来源安全边界和播放基础设施，同时保证原型中的结构落地，但不把演示数据误当成线上内容。等待确认实施范围，当前未修改探索页业务代码。
