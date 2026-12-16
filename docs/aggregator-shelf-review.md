# OpenLeaf 聚合入口对照与书库首屏

GitHub 公开接口采样，星标为查询时快照。依据项目说明和页面源码，不代表安装过三个上游应用。星标用于筛选样本，不代表可用性评分。

|项目|功能架构与页面设计|OpenLeaf 取舍|
|---|---|---|
|[Readest](https://github.com/readest/readest/blob/main/apps/readest-app/src/app/library/components/LibraryHeader.tsx) · 27,255|书库头部通过回调接入文件、目录、文本和网页；区分书目搜索和正文搜索，多选模式切换操作。|同一套导入回调给菜单与空书库共用，避免两套入口启动参数不同。现有书目搜索不宣称能搜全文。|
|[Mihon](https://github.com/mihonapp/mihon/blob/main/app/src/main/java/eu/kanade/presentation/library/LibrarySettingsDialog.kt) · 26,125|分类下配置排序，筛选、排序、显示分三页；封面、紧凑网格、舒适网格、列表分开。|空书库隐藏无对象的工具；有内容时保留分组、筛选、视图切换。后续可让管理面板按这三类任务组织，避免每项常驻。|
|[NewPipe](https://github.com/TeamNewPipe/NewPipe/blob/dev/app/src/main/java/org/schabi/newpipe/fragments/MainFragment.java) · 41,356|[来源解析](https://github.com/TeamNewPipe/NewPipeExtractor)与页面分离，主页面从配置读取标签并监听变更。|保留书库、探索、媒体、我的四个位置。新增来源不必加底栏；媒体页适合优先呈现最近播放，来源维护放在二级。|

## NexHub：仅采纳可验证的模块组织与来源扩展思路

用户给出的 [GitHub Store 链接](https://github-store.org/app?repo=nexhub-app/NexHub)无法作为项目源码入口；实际仓库为 [nexhub-app/NexHub](https://github.com/nexhub-app/NexHub)。官方[项目主页](https://nexhub-app.github.io/website/)自述其 Flutter 客户端定位为媒体引擎，解析能力由可导入来源提供；该描述是项目自述，不视为独立运行验证。

GitHub 仓库目录结构可验证为 `lib/core`（领域/支持能力）与 `lib/features`（浏览、下载、媒体、播放器、来源等功能模块）分层；[媒体展示目录](https://github.com/nexhub-app/NexHub/tree/main/lib/features/media/presentation)包含媒体主页、在线列表、详情、季详情与系列详情等屏幕，[首页展示目录](https://github.com/nexhub-app/NexHub/tree/main/lib/features/home/presentation)含本地/网络浏览、导入及本地媒体查看等页面。当前只核实了仓库路径/文件名，没有逐个审阅源文件实现，故不据此宣称模块运行时质量或页面交互细节。

**本项目采纳：**继续保留 Android 原生 + RN 的既有架构，把视频文件夹入口作为 RN 路由、原生 SAF 浏览器、`core/VideoFolderPolicy` 纯分类逻辑三层协作；来源访问与本地授权保持分离。**不采纳：**整体迁移 Flutter、引入新依赖或照搬未实际观察的 NexHub 视觉细节。公开主页/源码浏览未获得可核实的应用界面截图，UI 视觉仍以用户提供的 MX Player 文件夹列表为参考，由 MuMu 真机验收 OpenLeaf 的实际页面。

## 三个方向
1. 首屏按状态切换（已实施）：空书库直接选来源；有书时回到搜索、最近阅读和藏书。到粘贴面板从两次点击减为一次，不改变导入确认。读取失败仍显示重试，加载中不误报空书库。
2. 独立聚合首页（未实施）：适合跨媒体续播，需要解决阅读与播放时间、失效文件和多条历史的去重，且会增加导航层级。
3. 全局搜索（未实施）：探索区可先将结果按来源分组，展示各组加载、空结果与失败重试；本地查询不能自动发给外部来源。需先统一取消、超时和来源标识。

## 验收
`npx --no-install tsc --noEmit`，`npm test` 两轮各 19/19，`npm run bundle:android`，`./gradlew -PlocalReaderQa :app:assembleDebug`。MuMu Android 15 横屏 1920×1080：空书库两组各三项，粘贴生成 1 本书，搜索 LeafTrial 命中，进入原生阅读器，返回保留搜索，清空搜索出现最近阅读及进度。未逐项测试远端服务、窄屏和深色模式，短文本不能证明跨章定位。

## Hentai-Park：发现页结构借鉴

目标仓库为 [`twobirdsfly/Hentai-Park`](https://github.com/twobirdsfly/Hentai-Park)，公开页面源码 [`clients/web/apps/web/src/pages/discover-page.tsx`](https://github.com/twobirdsfly/Hentai-Park/blob/main/clients/web/apps/web/src/pages/discover-page.tsx) 导出 `DiscoverPage`。实际 JSX/状态包含：维度和媒体类型筛选、分类导航、搜索、最近阅读横向条、按来源分组的 HomeSource / WorkCard 卡片、来源顺序与首屏展开/隐藏偏好、每组分类/榜单，以及空态与可恢复错误。此为 Web React 页面，不是 Android 原生 UI；上述结论由源码支持，并非对运行产品的截图/实机验证。

**OpenLeaf 对应适配（复核已存在实现）：** `rn-shell/src/screens/ExploreScreen.tsx` 将双筛选映射为来源范围/媒体频道；加入聚合搜索摘要、横向六频道入口、频道域标题与来源管理；源卡提供首字母标记、显隐并暂停自动加载、进入搜索；保留源分类 chips、网格/列表与封面结果、加载/失败重试及未配置来源 CTA。适配边界是 OpenLeaf 的外置 Legado/Venera/OPDS/媒体源，不照搬 Hentai-Park 的二次元成人内容领域、Web 路由、服务端偏好 API 或像素样式；不引入依赖或重构 Native+RN 架构。UI 使用 OpenLeaf 配色/组件，避免对上游 CSS/资源做复制。

验证快照：当前 RN 测试 `npm test` 两轮各 32/32、TypeScript、Android bundle 与 QA APK 构建均通过。MuMu Android 15 的 Explore 屏显示双筛选、搜索、全部频道、域入口与“尚未导入来源”提示；本 QA 环境没有配置在线源，所以真实来源分组/封面交互与远端分页尚未实机验证。
