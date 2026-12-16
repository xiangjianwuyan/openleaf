# 青简 OpenLeaf 未来优化与演进方案（本地优先 · 按需扩展）

> **基线版本**：`v0.71.0`（`versionCode 83`，`openleaf-readest-20261210`）  
> **制定日期**：2026-12-11  
> **核心定位**：**本地优先、按需扩展**（离线开箱即用、零账号/零追踪、严控第三方依赖、算法下沉纯 JVM 核心层、外部能力默认关闭并走白名单边界）

---

## 一、现状盘点与五大垂类对标差距

基于当前 `v0.71.0` 代码库实测，OpenLeaf 五大模块的成熟度存在明显梯度：**小说阅读器**最深（仅核心阅读页即超 9,200 行），**漫画与音乐**处于中游可用阶段，**文件管理器**偏向轻量辅助（345 行），**视频播放器**尚未独立（寄生在媒体源页面子视图中）。

| 模块 | 当前代码基线与已有能力 | 对比主流标杆的核心差距 |
| --- | --- | --- |
| **小说阅读器** | `ReaderActivity.java`（5,516 行）、`EpubActivity.java`（2,670 行）、`BookIndexCache.java`、`ReadestReaderChrome.java`、`ReaderReplacementRules.java`、`TtsPlaybackService.java`；支持 TXT/EPUB/MOBI/PDF、持久化索引、净化替换、简繁转换、想法与批注、墨水屏、Legado 书源与 OPDS（开放出版物分发系统）、系统 TTS（文字转语音） | 1. 缺少内置无感 WebDAV（网络分布式创作与版本控制协议）跨端增量同步<br>2. 缺少离线词典（StarDict）与 EPUB 脚注原位弹窗、双语对照<br>3. 听书依赖系统 TTS，缺少自定义 HTTP TTS 与阅读页逐句高亮跟随<br>4. 缺少竖排阅读（`writing-mode: vertical-rl`）；核心 Activity 体量过大，亟需拆解协调器 |
| **漫画阅读器** | `ComicActivity.java`（1,330 行）、`RarArchive.java`、`ChapterCache.java`；支持 ZIP/CBZ 与 RAR/CBR、单页/双页/去封面、LTR/RTL、跨章连读、墨水屏、弹窗放大、Venera 漫画源 | 1. 缺少无缝条漫模式（Webtoon 连续垂直滚动）与超长图分片采样（防 OOM）及页内直接双指缩放<br>2. 缺少自动裁白边（目前仅 `PdfActivity.java` 有裁边）与横版跨页大图智能切分<br>3. 缺少本地纯图片文件夹直接作为漫画本入库 |
| **音乐播放器** | `AudioPlayerActivity.java`（2,024 行）、`LocalMusicLibraryActivity.java`（640 行）、`AudioProcessorChain.java`、`AudioTagEditor.java`；基于 Media3 ExoPlayer 实现 5 段均衡器 + 限幅器 + 频谱、LRC/增强 LRC 歌词、倍速、睡眠定时、标签编辑、M3U 歌单 | 1. 缺少独立系统级后台服务（`MediaSessionService`），媒体源音频离开页面即停播，播控与页面生命周期耦合偏紧<br>2. 缺少 ReplayGain（响度均衡）与真正的 Gapless（无缝切歌）<br>3. 曲库偏扁平列表，缺少歌手/专辑/文件夹多维浏览与无损整轨 `FLAC + CUE` 分轨 |
| **视频播放器** | **无独立 `VideoPlayerActivity`**，寄生在 `MediaSourceActivity.java` 子视图内，仅挂载基础 `PlayerView` 与音轨/字幕选择面板 | 1. 缺少独立全屏播放页与标准手势（左亮/右音/横滑进度/长按 2x 倍速/捏合画面比例/锁屏防误触）<br>2. 缺少画中画（PiP）、后台纯音频播放、断点续播记忆、A-B 循环<br>3. 缺少可选软解兜底（ASS/SSA 特效字幕、DTS/AC3 音轨）与本地视频聚合 |
| **文件管理器** | `LocalFilesActivity.java`（345 行）、`LocalTextEditorActivity.java`（570 行）；提供 SAF（存储访问框架）目录浏览、筛选、排序、新建目录、重命名、单文件删除、内置文本编辑与音视频直开 | 1. 缺少多选批量操作与复制/剪切/粘贴剪贴板（带后台任务进度与冲突策略）<br>2. 缺少网格缩略图视图、面包屑路径与常用目录书签<br>3. 缺少压缩包透明浏览（把 ZIP/CBZ/RAR 当普通文件夹浏览与局部解压）与正则批量重命名 |

---

## 二、GitHub 高星开源标杆借鉴矩阵

坚持“只取事实性架构与交互范式，不引入重型三方框架全家桶”的原则：

| 垂类 | GitHub 高星标杆 | 最值得 OpenLeaf 借鉴的架构/设计 | 明确不照搬的部分 |
| --- | --- | --- | --- |
| **小说阅读器** | `readest/readest`<br>`gedoor/legado`<br>`koreader/koreader` | Readest 的脚注原位弹窗、双栏/逐段对照；Legado 的自定义 HTTP TTS 与 WebDAV 增量同步；KOReader 的 StarDict 离线词典与可定制状态栏 | 不引入重型前端框架重写阅读页；不内置脚本抓取引擎或社区书城 |
| **漫画阅读器** | `mihonapp/mihon`<br>`KotatsuApp/Kotatsu`<br>`wgh136/venera` | Mihon 的 Webtoon 条漫、跨页大图智能切分、自动裁白边、预加载队列；Kotatsu 的页内捏合缩放与本地图片目录成书 | 不内置在线图源商店；不引入重量级第三方图片加载全家桶 |
| **音乐播放器** | `OxygenCobalt/Auxio`<br>`AkaneTan/Gramophone`<br>`RetroMusicPlayer/RetroMusicPlayer` | Auxio 的纯本地 Media3 + `MediaSessionService` 架构、ReplayGain、Gapless、多维本地曲库索引；Gramophone 的逐字歌词动效 | 不做在线音乐聚合平台或账号云歌单 |
| **视频播放器** | `anilbeesetti/nextplayer`<br>`mpv-android/mpv-android`<br>`nova-video-player/aos-AVP` | Next Player 的纯 Media3 原生手势、画中画（PiP）、断点续播与外挂字幕样式；mpv-android 的可选软解兜底思路 | 不在默认主包强捆绑几十 MB 的全量 FFmpeg/libmpv 原生库 |
| **文件管理器** | `zhanghai/MaterialFiles`<br>`TeamAmaze/AmazeFileManager`<br>`FossifyOrg/File-Manager` | Material Files 的虚拟文件系统抽象（统一本地、SAF、压缩包、WebDAV/SMB 与后台任务队列）；Fossify 的离线极简多选与正则批量重命名 | 不做 Root 系统分区管理、APK 反编译等极客重工具 |

---

## 三、顶层架构：三层边界与四套共享底座

### 3.1 三层边界

1. **核心本地层（Core Local，永远离线、零新增强依赖）**  
   本地文件、TXT/EPUB/MOBI/PDF、CBZ/CBR 漫画、本地音频/视频播放、纯 JVM 算法（`org.openleaf.reader.core.*`）与 `core-tests/` 确定性单元测试。
2. **统一公共底座层（Shared Foundations，跨五模块复用）**  
   解决“五个孤立半成品维护成本乘数级上升”的核心手段，一次建设、五端受益。
3. **按需扩展层（On-Demand Extensions，默认禁用、显式声明边界）**  
   延续 `ExtensionPackBoundary.java` 的「封闭白名单 + 默认禁用 + 显式失败枚举 + 无静默降级（配合 `DegradationReporter`）」契约，将 WebDAV、SMB（局域网共享协议）、自定义 HTTP TTS、在线书源/漫画源、可选软解引擎全部作为独立开关接入，关闭时零后台网络、零内存常驻。

### 3.2 四套共享底座

| 共享底座 | 核心职责与复用路径 | 跨模块复利价值 |
| --- | --- | --- |
| **1. 统一存储与虚拟文件系统层（`StorageProvider`）** | 抽象 `list / stat / openInputStream / openRandomAccess / mkdir / rename / delete`；依次实现 `SafStorageProvider`（本地）、`ArchiveVirtualProvider`（ZIP/CBZ/RAR）、`WebDavStorageProvider`（按需） | 文件管理器挂载一次网盘或打开一个压缩包，小说、漫画、音乐、视频全部直接可读可流播，同时承载阅读进度云同步 |
| **2. 统一媒体播放服务层（`OpenLeafMediaService`）** | 复用已在 `app/build.gradle` 引入的 `media3-session:1.11.1`，封装统一 `MediaSessionService`、音频焦点、蓝牙/通知栏控制、`AudioProcessorChain` 与 `SpeechText.SleepTimer` | 音乐播放、媒体源音频流、视频后台纯音频共用一套保活与控播底座，彻底消除“离开页面即断播” |
| **3. 统一后台任务与可淘汰缓存中心** | 扩展现有 `JobsActivity`、`DownloadUseCase` 与 `CacheCleanupUseCase`（`EvictableCachePolicy` 白名单） | 统一承接漫画预加载、大文件复制/解压、批量导入、视频下载与 WebDAV 流播缓存，避免各模块重复造线程池与缓存泄漏 |
| **4. 统一轻量批注与书签模型** | 延续 `media_items` 统一媒体库（ADR-001）并扩展 `AnnotationStore.java` | 小说划线、漫画分镜收藏、音视频时间戳书签（含 A-B 区间）共用标签、全局检索与 Markdown 导出，形成跨媒介个人知识库 |

---

## 四、分阶段可执行路线图

### 阶段 0：地基解耦（前置重构，建议 1–2 个小版本）

> **动因**：`ReaderActivity.java`（5,516 行）与 `EpubActivity.java`（2,670 行）体量过大，直接叠加功能极易引发锚点、主题与状态回归。

1. **拆分阅读器协调器（零行为变更重构）**
   - **代码落点**：从 `ReaderActivity.java` 拆出 `ReaderPaginationController`（翻页/滚动/锚点）、`ReaderAnnotationController`（划词/批注/书签）、`ReaderMenuCoordinator`（复用 `ReadestReaderChrome.java`）。
   - **约束**：DB / 备份清单 / Manifest / `.so` / 依赖块均不变。
   - **验收**：`core-tests` 全绿 + 阅读页锚点与编码切换回归通过。
2. **完成统一媒体库 `media_items` 收口（ADR-001 延续）**
   - **代码落点**：`LibraryDatabase.java` 将本地音乐与本地视频条目纳入 `media_items` 统一索引，保留旧表只读回退。
   - **验收**：备份清单版本递增，导出→恢复往返测试全绿。

---

### 阶段 1（P0）：补齐三大最明显短板（建议 3 个小版本，零新增第三方依赖）

#### 1.1 `v0.72.0` 独立本地视频播放器（对标 `nextplayer`）
- **核心问题**：视频播放寄生在 `MediaSourceActivity.java`，无手势、无画中画、无断点续播。
- **纯 JVM 核心层（`core/`）**：
  - 新增 `VideoGesturePolicy.java`：确定性手势状态机（区分左屏亮度、右屏音量、横向进度拖动、边缘防误触死区阈值、长按倍速触发判定与比例换算）。
  - 新增 `VideoResumePolicy.java`：基于文件稳定指纹计算断点保存/清除策略（如前 3 秒不记、完播 ≥95% 自动归零）。
- **Android UI 层**：
  - 新增 `VideoPlayerActivity.java`，复用 `OpenLeafPlayer` + `PlayerView`，接管 `LocalFilesActivity`、`MediaSourceActivity` 本地/已下载视频与 `RnShell` 媒体入口。
  - 交互清单：左滑亮度、右滑音量、横滑精准定位（带时间预览浮层）、长按屏幕 2x 倍速、双指捏合切换画面比例（完整/填满/拉伸）、屏幕锁定防误触、横竖屏方向切换、画中画（PiP，`PictureInPictureParams`）、后台纯音频播放开关、音轨与外挂字幕选择。
- **依赖 / Manifest / DB 变更**：零新增第三方依赖；`AndroidManifest.xml` 新增 `VideoPlayerActivity` 并声明 `android:supportsPictureInPicture="true"` 与 `configChanges="screenSize|smallestScreenSize|screenLayout|orientation"`；断点存储先落轻量 `SharedPreferences`（零 DB 变更）。
- **验收门禁**：`VideoGesturePolicyTest`、`VideoResumePolicyTest` 加入 CI（`.github/workflows/android.yml`）全绿；MuMu 模拟器实测 MP4/MKV 手势调节、PiP 切换、冷启断点恢复。

#### 1.2 `v0.73.0` 系统级统一音频后台服务（对标 `Auxio`）
- **核心问题**：音乐与媒体源音频与 Activity 生命周期绑定，切后台易停播，缺少响度均衡与无缝切歌。
- **纯 JVM 核心层（`core/`）**：
  - 新增 `ReplayGainPolicy.java`：解析 `REPLAYGAIN_TRACK_GAIN` / `REPLAYGAIN_ALBUM_GAIN` / `PEAK` 标签，计算线性增益倍数并结合防削波上限保护；无标签时严格返回 `1.0f`（0 dB 位透明，守住既有音效链契约）。
- **Android 服务与播放层**：
  - 基于已有 `media3-session:1.11.1` 新建 `OpenLeafMediaService.java`（继承 `MediaSessionService`），统一接管 `AudioPlayerActivity`、`MediaSourceActivity` 音频与 `VideoPlayerActivity` 后台纯音频。
  - 在 `OpenLeafPlayer.java` 改用 Media3 原生播放列表预缓冲实现 **Gapless（无缝切歌）**，取代逐首重建播放器。
  - 在 `AudioProcessorChain.java` 接入 ReplayGain 增益节点；处理 `ACTION_AUDIO_BECOMING_NOISY`（耳机拔出自动暂停）、音频焦点鸭化（Ducking）与锁屏/通知栏/蓝牙媒体键。
- **依赖 / Manifest / DB 变更**：零新增依赖；`AndroidManifest.xml` 注册 `OpenLeafMediaService`（`foregroundServiceType="mediaPlayback"`）；零 DB 变更。
- **验收门禁**：`ReplayGainPolicyTest` 全绿（含 0 dB 位透明与峰值限幅断言）；模拟器/真机验证 Home 键、锁屏、通知栏切歌与后台保活。

#### 1.3 `v0.74.0` 漫画条漫模式与智能图像预处理（对标 `Mihon`）
- **核心问题**：缺少韩漫/国漫刚需的连续条漫滚动、自动裁白边与横版双页智能切分。
- **纯 JVM 核心层（`core/`）**：
  - 新增 `ComicImageTransform.java`：
    1. **自动裁白边（Auto-Crop）**：复用 `PdfActivity.java` 已验证的采样网格算法，仅当节省面积 ≥8% 时裁剪，防止误裁满版跨页。
    2. **跨页大图智能切分**：宽高比 `width / height > 1.25` 时，在竖屏单页模式下按 LTR/RTL 阅读方向自动逻辑拆分为两页（仅计算裁剪矩形，不改原图）。
- **Android UI 层**：
  - 在 `ComicActivity.java` 新增 **Webtoon 连续垂直条漫模式**（垂直 `RecyclerView` + 超长图 `BitmapRegionDecoder` 分片解码防 OOM + 页内直接双指捏合缩放）。
  - 支持 SAF 本地纯图片文件夹直接识别为漫画本入库，免手动打包 ZIP。
- **依赖 / Manifest / DB 变更**：零新增依赖，零 DB 变更。
- **验收门禁**：`ComicImageTransformTest` 全绿（覆盖裁边 8% 阈值、RTL/LTR 跨页切分顺序）；超长条漫连续滚动无 OOM。

---

### 阶段 2（P1）：本地效率跃迁与统一虚拟文件系统（建议 3 个小版本）

#### 2.1 文件管理器升级与 `StorageProvider` 底座（对标 `MaterialFiles` + `Fossify`）
- **底座抽象**：在 `core/` 定义 `StorageProvider` 最小接口与路径安全守卫（防 Zip Slip `../` 路径穿越），实现 `SafStorageProvider` 与 `ArchiveVirtualProvider`（复用 JDK `ZipFile` 与已有 `junrar:7.5.3`，透明浏览 ZIP/CBZ/RAR 及单文件提取）。
- **高频效率补齐**：
  - `LocalFilesActivity.java` 支持多选（全选/反选/区间选）+ 复制/移动剪贴板（接入 `JobsActivity` 后台队列，支持覆盖/跳过/自动重命名冲突策略）。
  - 列表/网格缩略图视图切换、面包屑路径导航、常用目录书签。
  - **正则批量重命名**：在 `core/` 新增 `BatchRenamePolicy.java`（复用已有 `re2j-1.8.jar` 线性时间正则，实时预览并拦截重名/非法文件名）。
  - 选中项一键“导入书架 / 加入音乐队列 / 作为漫画打开”。
- **验收门禁**：`BatchRenamePolicyTest`、`ArchiveVirtualProviderTest` 全绿。

#### 2.2 小说阅读器深度补强（对标 `Readest` + `KOReader` + `Legado`）
- **EPUB 脚注原位弹窗**：拦截 `epub:type="noteref"` 与页内注释锚点，底部轻量卡片原位展示，不打断阅读流。
- **离线词典按需挂载**：零内置词库，纯 Java 解析用户自行放入本地目录的 `StarDict`（`.ifo/.idx/.dict.dz`），划词 ActionMode 直接查词；无词典时入口自动隐藏。
- **自定义 HTTP TTS 与逐句高亮**：在 `TtsPlaybackService.java` 增加默认关闭的自定义 HTTP TTS 通道（复用 `okhttp:4.12.0`），网络异常/超时经 `DegradationReporter` 显式回退系统 TTS 并提示；阅读页同步高亮当前朗读句。
- **排版完善**：EPUB 竖排模式（`writing-mode: vertical-rl`）、阅读页脚信息槽位自由定制。

#### 2.3 本地音乐曲库多维组织与 CUE 分轨（对标 `Auxio`）
- 扩展 `LocalMusicStore.java` 索引维度（专辑、歌手、专辑艺术家、年份、文件夹），在 `LocalMusicLibraryActivity.java` 提供「歌曲 / 专辑 / 歌手 / 文件夹 / 歌单」多视图切换。
- 在 `core/` 新增纯 JVM `CueSheetParser.java`，解析本地 `FLAC/APE + .cue` 整轨为虚拟分轨条目，直接通过 Media3 `ClippingConfiguration` 播放，零新增解码库。

---

### 阶段 3（P2）：按需扩展生态与差异化护城河

> **原则**：阶段 3 全部能力**默认关闭**，在「扩展与同步」页面由用户显式开启，严格受 `ExtensionPackBoundary` 与 `DegradationReporter` 管控。

1. **WebDAV 统一扩展模块（一处配置，五端复用）**
   - 基于已有 `okhttp:4.12.0` 实现轻量 WebDAV 客户端（`PROPFIND / GET / PUT / MKCOL / DELETE`），挂载为 `WebDavStorageProvider`：
     - **文件管理器**：直接浏览、上传、下载远程目录。
     - **跨端增量同步**：复用 `LibraryBackup.java` 清单与 SHA-256 校验，仅同步轻量阅读进度、书签、笔记、替换规则与歌单；冲突时保留本地并按现有「想法区」非覆盖策略提示合并。
     - **音视频/漫画按需流播**：HTTP Range 流式读取 NAS/网盘媒体，临时缓存纳入 `EvictableCachePolicy` 白名单。
2. **局域网传输（Wi-Fi 传书 / 传漫）**
   - 仅在用户主动打开页面时启动纯 Java `ServerSocket` 极简 HTTP 服务，局域网浏览器批量上传文件至指定目录，离开页面立即关闭端口。
3. **可选解码/格式扩展包（防主包膨胀）**
   - `7z`/`CB7` 与视频软解（FFmpeg 音频扩展 / ASS 特效字幕）不塞入默认精简包，采用独立构建变体（如 `full` flavor）或显式外置播放器协议提供。
4. **跨媒介统一批注与书签**
   - 扩展 `AnnotationStore.java`，统一收敛小说划线、漫画分镜收藏、音视频时间戳书签（含 A-B 区间），提供统一标签、全局搜索与 Markdown 导出。

---

## 五、工程纪律与反膨胀红线

1. **依赖红线**：坚持原生 Java/Kotlin + Media3 + 极简依赖（`okhttp` / `re2j` / `jsoup` / `junrar`），不引入 Glide/Coil/Room/全量 FFmpeg 等重型全家桶，防止编译劣化与 APK 体积暴涨。
2. **定位红线**：所有联网与扩展能力（书源、漫画源、媒体源、WebDAV、HTTP TTS、AI 辅助）严格保持「用户自带配置、默认关闭、离线无感降级」，不做内容聚合站。
3. **测试红线（先纯 JVM，后 UI）**：所有新策略与解析算法必须先落 `app/src/main/java/org/openleaf/reader/core/` 并配 `core-tests/` 单测纳入 `.github/workflows/android.yml`，再对接 Activity。
4. **发版与可信度红线**：每个小版本明确声明 DB / 备份清单 / Manifest / `.so` / 依赖变更范围；任何异常或能力降级均通过 `DegradationReporter` 显式告知，禁止静默吞错或伪造成功状态。

---

## 六、首轮迭代排期总览（可直接启动）

| 版本 | 阶段 | 主题 | 核心产出 | 依赖 / DB 变更 | 核心验证门禁 |
| --- | --- | --- | --- | --- | --- |
| **v0.72.0** | P0 | 独立视频播放器 | `VideoPlayerActivity` + `VideoGesturePolicy` + `VideoResumePolicy` + PiP/手势/倍速/断点 | 零新依赖；仅 Manifest 加 PiP；零 DB 变更 | `VideoGesturePolicyTest` + `VideoResumePolicyTest` + MuMu 实测 |
| **v0.73.0** | P0 | 统一音频后台服务 | `OpenLeafMediaService`（`MediaSessionService`）+ Gapless + `ReplayGainPolicy` | 零新依赖（复用 `media3-session`）；零 DB 变更 | `ReplayGainPolicyTest` + 锁屏/通知栏/焦点实测 |
| **v0.74.0** | P0 | 漫画条漫与智能裁切 | Webtoon 垂直分片渲染 + `ComicImageTransform`（裁白边/跨页切分）+ 图片文件夹直读 | 零新依赖；零 DB 变更 | `ComicImageTransformTest` + 长条漫/双页扫描漫实测 |
| **v0.75.0** | 阶段 0 | 阅读器解耦与媒体库收口 | `ReaderActivity` 拆三协调器 + `media_items` 音视频收口 | 零新依赖；DB/备份清单按需递增 | 阅读锚点回归 + 备份导出恢复往返测试 |
| **v0.76.0** | P1 | 文件管理器与虚拟文件系统 | `StorageProvider` + 压缩包透明浏览 + 多选剪贴板 + `BatchRenamePolicy` | 零新依赖（复用 `re2j`/`junrar`）；零 DB 变更 | `BatchRenamePolicyTest` + `ArchiveVirtualProviderTest` |
