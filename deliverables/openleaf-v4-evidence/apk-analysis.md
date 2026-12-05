# OpenLeaf v4 设计用 APK 证据报告

分析日期：2026-11-28（Asia/Shanghai）。对象为用户指定的本地项目构建物；用途为现有能力盘点和 UI v4 设计。**本轮仅做静态、本地、只读分析，没有安装、启动或修改 APK，没有操作设备，也没有更改源码或现有数据。唯一新写入文件为本文。**

## 1. 结论与证据边界

1. 指定包确为 **青简 / org.openleaf.reader / 0.64.0 / versionCode 76 / release**，文件 SHA-256 与本地发行草稿和历史 UI 完整版设备报告一致。
2. APK 有 **23 个自有 Activity**，不是仅有小说阅读页的应用。v4 必须覆盖书库、导入、各阅读器、搜索/编辑/标注、来源、漫画、音频、TTS、内嵌视频、想法/记录、任务、插件、备份等既有能力。
3. **插件已不是空入口。** 已有受限的声明式本地文本工具：内置样例或本地 JSON → 确认 → 默认禁用 → 启用 → 主动选择文件 → 原生文本报告 → 移除。当前唯一能力为 `txt-report`，不是通用脚本、下载市场或任意 UI 插件框架。
4. v3 文档中若干“尚未实现”判断已落后于该 APK：**续读卡、排版草稿小样与应用/取消、按书章节规则**均有打包方法、文案及相关调用证据。v4 应沿用其真实语义，再重新设计层级。
5. UI 主要是 **Java / Android 原生 View / Activity + Ui 工厂**。三份 DEX 的类表中没有 Compose、`UiTokens` 或 `ReaderVisualStyle` 类；包内确有播放器/通知布局资源，不能概括为“APK 完全没有 XML”。
6. 本轮没有实机体验证据。存在与该 SHA 相同的历史设备报告，可作为**历史记录**引用，不等于本轮重验。

### 证据分级

- **观察 O**：本轮从指定 APK 的 ZIP、二进制 Manifest、资源表或 DEX 指令中直接读取；只证明静态存在及可恢复的分支/调用。
- **历史 H**：本轮读取的既有文档。其设备、通过项和截图描述由原报告作者记录，不作为本轮执行结果。
- **推断 I**：由 O/H 推导的设计要求，明确不等于运行结果。
- **未核实 U**：本轮没有足够证据，如真实布局观感、系统字体放大、播放/网络/权限具体行为。

下文 E01–E12 为本文自定义本地证据编号，**不是 REA Evidence ID**。

## 2. 目标身份与可复现定位

| 字段 | 本轮观察 O（E01/E02） |
|---|---|
| 文件 | [openleaf-0.64.0-ui-complete.apk](../openleaf-0.64.0-ui-complete.apk) |
| 绝对路径 | `openleaf-workspace/deliverables/openleaf-0.64.0-ui-complete.apk` |
| 文件长度 | 6,069,988 bytes |
| SHA-256 | `9e1c2bf23ddc6960fdf051447d3214cbe20403775d9e148d2fecacaff630df0d` |
| 包名 / 应用名 | `org.openleaf.reader` / 青简 |
| versionName / versionCode | `0.64.0` / `76` |
| BuildConfig | `BUILD_TYPE="release"`, `DEBUG=false`, `APPLICATION_ID="org.openleaf.reader"` |
| SDK | min 26 / target 35 / compile 36 |
| ZIP / DEX | 211 ZIP 成员；`classes.dex`, `classes2.dex`, `classes3.dex`；共 11,483 个类定义，其中 `org.openleaf` 前缀 1,409 个（含大量合成类） |
| 主入口 | `org.openleaf.reader.MainActivity`；Manifest MAIN + LAUNCHER，exported=true |
| 自有组件 | 23 Activity + `org.openleaf.reader.TtsPlaybackService` |
| 服务 | TTS 服务 `exported=false`，foregroundServiceType 为 mediaPlayback |
| 原生库 | `lib/arm64-v8a/libopenleafmobi.so`、`lib/armeabi-v7a/libopenleafmobi.so` |

Manifest 声明 INTERNET、ACCESS_NETWORK_STATE、FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PLAYBACK、POST_NOTIFICATIONS、WAKE_LOCK；另有 AndroidX 动态广播签名权限。应用 `allowBackup=false`、`usesCleartextTraffic=false`、`supportsRtl=true`。这些是**声明**，不证明所有代码路径都严格离线或已通过网络安全验证。

### 构建来源必须分层解释

- **O / E02**：包内 `META-INF/version-control-info.textproto` 记录 `revision: "c561406c95a70e1989e3f44e01478d517887e842"`；`META-INF/com/android/build/gradle/app-metadata.properties` 记录 Android Gradle Plugin 8.13.2。
- **H / E10**：[发行草稿](../GitHub-Release-Draft-v0.64.0.md#L3) 的 release target 为 `9952e616a53cdf9ea7b0bed64fbaac673743f8d4`，但同段 APK 文件长度和 SHA 与本轮一致。
- **H / E11**：[历史 UI 完整版设备报告](../evidence-b064-device/UI-COMPLETE-SMOKE.md#L5) 记录同一 SHA，HEAD 为 `c561406`，与 APK 内元数据一致。
- **I**：发行目标提交与编译时记录提交不是同一字段，不能据此认定损坏，也不能把 `main@9952e61` 的任意源码行当成本 APK 的精确反编译结果。本文优先使用 DEX 中实际打包的类与方法。

## 3. 工具路径与只读范围

已首先加载 `reverse-engineer-anything` 技能。REA Android/open_binary/binary_session 能力发现返回无匹配；PATH 检查未找到 `rea`、`aapt`、`aapt2`、`apkanalyzer`、`jadx`、`adb`。常见用户 SDK 目录 `<用户主目录>/AppData/Local/Android/Sdk` 不存在；**这不证明机器其他目录绝无这些工具**。未安装任何软件，未执行 npx acquisition 或 REA setup。

实际使用现有 Python 3.13 + **Androguard 4.1.4** + 标准库 `zipfile/hashlib` + 已有 `lxml`。在内存中解析 Manifest、ARSC、DEX，未创建解包/反编译目录、缓存数据库或临时脚本。DEX 证据以方法清单、`const-string`、`invoke-*`、常量及分支指令为主，未将其称为原始源码或完整高层反编译。

源码交叉检查受限且有意收窄：

- `git -C openleaf worktree list --porcelain` 返回 `fatal: not a git repository`，未继续扫描历史工作树。
- 单点检查 [openleaf-epub-fix 的构建配置](../../openleaf-epub-fix/app/build.gradle#L28) 为同包名、vc76，但 versionName 为 **0.63.1**，与 APK 不一致；因此不采用该目录的源码行为作为本 APK 的证据。
- 未安装/启动 APK，未连接或改变模拟器应用状态，未执行 adb 操作。

## 4. 页面和入口盘点（E03–E06）

下表类名省略共同前缀 `org.openleaf.reader.`。除明确标注的历史路径外，入口和功能为静态观察，**不声称全部路径已在设备点击验证**。

| 页面族 | Manifest / DEX 精确位置 | 已观察能力与 v4 必留内容 |
|---|---|---|
| 主壳与书库 | `MainActivity.navigation/library/populateShelf/addContinueCard/addShelfEmptyState` | 五主入口：书库/发现/想法/记录/关于；书名/标签搜索，珍藏、来源文件夹、排序、网格/列表、封面墙、批量选择、续读、分页、空态与导入结果 |
| 文件导入与整理 | `FolderImportActivity`, `OrganizeBooksActivity`, `DeleteBookActivity`; `MainActivity.pickFiles/renderPickerImport/selectionTools` | SAF 文件与扫描文件夹；导入过程中当前文件/停止、结果计数；跨页选择及范围变更清空选择的提示；归档/移动/移出文件夹；删除必须保留语义分层 |
| 书详情 | `BookDetailActivity`; `MainActivity.showBookMenu` | 详情与书评、珍藏、标签、检查在线更新等既有入口 |
| 文本阅读 | `ReaderActivity.build/openMoreMenu/contents/settings` | TXT/MD 与 EPUB 纯文路径；目录、查找、编辑、从当前章听书、图文切换、标注管理、字号、主题、可视/控制/文本网络设置 |
| 全书查找 | `BookSearchActivity.performSearch/returnHit`; `TextIndexRegistry`; `core.TextIndexSpec` | 搜索结果与正文跳转，不把过期索引结果视为可无条件跳转；跨入口一致性在历史 B 批报告中有记录，当前运行正确性未重验 |
| 本地编辑 | `LocalTextEditorActivity`; `ReaderActivity.launchEditor/showDirectEdit` | 本地文本编辑及其保存/失败反馈；不能因视觉精简抹掉写入风险语义 |
| 图文 EPUB | `EpubActivity.build/contents/settings/captureCfi/restoreByCfi/externalCssMenu/openPreview` | 图文与纯文切换、目录/翻页、样式、CFI 位置恢复、图片预览；正文纸色与外壳不得混为同一设置 |
| PDF | `PdfActivity` | 独立 PDF 页面。应用关于文案声明逐页/跳页/进度保存，不支持密码文件/搜索/批注；声明不等于本轮功能验收 |
| 漫画 | `ComicActivity.showReadingMethodDialog/showPageJumpDialog/openZoom/showSubChapterDialog/persistProgress`; `ZoomImageView` | 方向/单双页、跳页、图像缩放、分章与位置保存；不能沿用旧资料“没有大图缩放”的泛化结论 |
| TTS 听书 | `TtsActivity.buildUi/render/dispatch`; `TtsPlaybackService`; `core.TtsPlaybackPlan` | 听书与停止/位置状态；TTS 后台能力不能推导成本地音频后台能力 |
| 本地音频 | `AudioPlayerActivity.buildUi/openLyricsPanel/openQueuePanel/openSoundPanel/openMoreMenu` | 播放/暂停、上一首/下一首、进度、歌词、队列、均衡器五段、softClip、频谱、倍速/睡眠、添加音频/下一首播放/停止退出 |
| 本地文件 | `LocalFilesActivity` | 授权目录、目录层级和本地文件入口；需保留授权失效、空目录和类型不可用状态 |
| 在线来源 | `LegadoActivity`, `CatalogActivity`, `MediaSourceActivity`; `MainActivity.network` | Legado 书源、OPDS、漫画/音乐 JSON 源、搜索/结果/下载等；应用说明限定静态 HTTPS、不执行脚本、不支持登录/DRM |
| 视频 | `MediaSourceActivity.startVideo/showVideoTracksPanel/loadVideoSubtitle/showDownloads/pickLocalVideo`; `OpenLeafPlayer` | 内嵌视频页，并非独立 VideoActivity；来源与播放设置、**单一“音轨与字幕”入口**、本地字幕、已下载视频与本地视频 |
| 网页 | `WebActivity.onCreate/bookmark/block`; `MainActivity.openUrl/network` | HTTPS 网址阅读及网页收藏；不把静态网页能力设计成完整支持脚本登录的浏览器 |
| 想法与笔记 | `IdeasActivity`, `IdeasPane`, `IdeasBookPane`, `IdeasTagsPane`, `IdeaStore`, `MindMapView`, `MindMapStore` | 想法/书籍与标签视图，以及已有思维导图类；具体交互细节未逐项追踪 |
| 阅读记录 | `StatsActivity`, `ReadingStatsStore`, `core.ReadingLedger` | 记录/热力图；应用说明区分文本、漫画、听书时长及估算口径 |
| 任务中心 | `JobsActivity`, `JobRetryRunner`, `SqliteJobRepository`; `MainActivity.promptResumableJobsIfNeeded` | 未完成/暂停任务、失败项与重试，不能只留一个无状态“下载完成”提示 |
| 插件 | `PluginActivity`, `PluginManifest`, `PluginStore`, `PluginScreen`, `PluginTextReport` | 见 §5，已有真实受限流程 |
| 备份恢复 | `BackupActivity`, `LibraryBackup`, `LibraryRestore`, `core.BackupManifest/BackupRestoreGuard` | 版本清单、校验/预检、选择与结果状态；关于文案声明不导出 SAF 授权、任务、缓存、设备字段 |

### 4.1 五个当前主导航的精确归属

以下为 DEX 指令观察 O，不是建议的新导航，也没有把“发现”虚构成独立 DiscoveryActivity：

| 当前标签 | 当前承载与静态调用 |
|---|---|
| 书库 | `MainActivity` 内部页；`show()` 判断 `tab==0` 调用 `library()` |
| 发现 | `MainActivity` 内部页；`show()` 判断 `tab==1` 调用 `network()` |
| 想法 | `MainActivity.lambda$navigation$6` 构造 Intent 并 `startActivity(IdeasActivity)`；侧栏 `lambda$navigation$12` 同样指向 IdeasActivity |
| 记录 | `MainActivity.lambda$navigation$7` 构造 Intent 并 `startActivity(StatsActivity)`；侧栏 `lambda$navigation$13` 同样指向 StatsActivity |
| 关于 | `MainActivity` 内部页；`show()` 在前述内部页分支之外调用 `about()`；about 内插件入口由 `lambda$about$82` 指向 PluginActivity |

`lambda$navigation$8(int)` 写入 tab 后调用 `show()`；想法/记录是外开 Activity，不能把五个标签都理解成五个持久驻留的 Fragment 页面。

Manifest 自有 Activity 精确全集为：MainActivity、ReaderActivity、BookSearchActivity、BookDetailActivity、PdfActivity、WebActivity、FolderImportActivity、DeleteBookActivity、OrganizeBooksActivity、EpubActivity、LocalFilesActivity、LocalTextEditorActivity、MediaSourceActivity、LegadoActivity、CatalogActivity、IdeasActivity、StatsActivity、AudioPlayerActivity、TtsActivity、JobsActivity、PluginActivity、BackupActivity、ComicActivity。另有 Media3 `androidx.media3.session.BluetoothValidationActivity`，不计为自有产品页面。

## 5. 插件：已实现、边界与尚未实现（E07）

### 5.1 已打包实现的流程

- `MainActivity.lambda$about$82` 有 `const-class Lorg/openleaf/reader/PluginActivity;`；关于页按钮文案“应用插件”。
- `PluginActivity.onCreate` 标题“应用插件”，副标题“本地文本工具”，说明“插件仅在你主动运行并选择文档后读取文件，不会修改原件或书库”。
- `chooseSource` 提供“内置目录”和“本地 JSON”。内置样例 ID 为 `openleaf.text-audit`，显示名“文本体检”。
- `confirmInstall` 显示用途、ID、标题前缀、来源和访问范围；明确“安装默认禁用”。
- `PluginStore.install` 实际以 `new Installed(manifest, source, false)`（DEX 中布尔寄存器为 0）写入，不只是文案承诺。相同 ID 不能覆盖，需先移除旧清单。
- `refresh/showEntry` 有安装数/启用数、空态、已启用/已禁用、运行、启用/禁用、移除确认。
- `pick` 使用 `android.intent.action.OPEN_DOCUMENT` + OPENABLE；`onActivityResult` 检查 content URI 和当前已启用/未移除状态，异步读取并可取消。
- `lambda$onActivityResult$5` 调用 `PluginTextReport.analyze(String,List)`，后经 `showReport` 呈现原生文本统计及标题候选；不是把第三方代码装载执行。
- `PluginStore` 使用 SharedPreferences `openleaf_plugins` / `installed_v1`，保存 `manifest/source/enabled`。

### 5.2 精确限制

| 限制 | 静态位置 / 数值 |
|---|---|
| 清单版本 | `PluginManifest.parse` 只接受 `schema=1` |
| 唯一能力 | 只接受 `capability="txt-report"`；其他值抛出“不支持此插件能力” |
| 字段 | `schema/id/name/description/capability/prefixes`；未知字段、重复字段、缺字段/类型错误被拒绝 |
| 大小 | `PluginManifest.MAX_BYTES=16384`（16 KiB） |
| ID | 小写点分标识；本地导入不得用保留的 `openleaf.*`；内置仅允许 `openleaf.text-audit` |
| 安装数量 | `PluginStore.install` 上限 20 |
| 可配置内容 | `prefixes` 最少 1、最多 8 个，不允许重复；用于字面前缀匹配 |
| 输入 | `PluginTextReport.MAX_TEXT_BYTES=1048576`（1 MiB）；UTF-8，二进制控制字符/无效编码拒绝 |
| 输出 | 行数、空行、字符数、标题候选；`MAX_EXAMPLES=20` |
| 数据处理说明 | 不保留授权、不写入、不上传；只在所选文档读取后于当前面板显示结果。此为对应代码路径与文案观察，未做网络抓包审计 |

### 5.3 当前不具备的通用插件能力

**可直接由封闭清单和执行路径判定的缺口 O/I：**

- 没有清单级版本、作者、图标、兼容范围、更新 URL、签名/校验字段；因此不能把“升级、市场发布者已验证、依赖管理”画成现成闭环。
- 没有插件自定义页面、布局、菜单插槽、阅读器扩展栏、任意结果卡 schema；现有 `PluginScreen` 是宿主原生组件，结果固定由 `showReport` 画出。
- 没有脚本/DEX/本地库入口字段；本次限定插件执行路径未观察到任意代码入口。此结论不是对整个应用所有反射/动态加载做安全证明。
- 没有远端市场检索/在线安装的清单与页面证据。`chooseSource` 的“插件源”目前仅是内置或本地文件来源选择，不能等同插件商店。
- 没有后台定时、全书库扫描、编辑原文、上传、网络工具等能力声明；当前不能把这些表现为已可授权的开关。

**v4 设计推断 I：**保留现有“插件/本地文本工具”可用页，提供安装数、启用状态、来源、用途、访问范围、运行与移除；把“扩展市场、更多能力、自定义界面”等标为未来能力。预留能力分区、贡献点、权限说明和结果容器，但以类型/状态区分预留与已可用，不能把未来页装成已安装可运行工具。

## 6. UI 实现与视觉重做的工程边界（E08/E09）

- `MainActivity`、各阅读/媒体 Activity 继承 `android.app.Activity`。`Ui.column/row/text/title/button/primary/mount/shape/outline` 返回 LinearLayout、TextView、Button、GradientDrawable 等。
- `Ui.mount` 直接调用 `Activity.setContentView(View)`，处理系统栏与 window insets；`Ui.button` 创建原生 Button、13sp、sans-serif-medium、最小宽高 **48dp**、圆角 9dp + RippleDrawable。`Ui.primary` 在该基础上改变前景/底色。
- 对应指令常量：Ui.mount 的底色 -328967（`0xFFFAFAF9`）；Ui.button 文字 -14211286（`0xFF27272A`），普通按钮底 -855570（`0xFFF2F1EE`）。读取 DEX 字段编码值时部分高位可能需符号扩展，本文色值以调用指令中的有符号常量换算为准。
- `PluginScreen` 已单独封装按钮、card、heading、state、dialogBody 等，并叠加宿主样式：按钮 14sp、至少48dp、12dp 圆角及禁用态；mount 背景 -657937（`0xFFF5F5EF`）。**这说明插件页已有独立 UI 工厂，也意味着新设计若只改 Ui 基类，可能漏掉插件样式覆盖。**
- `core.ThemePalette` 有 PRESET_COUNT=4、resolve/presetPaper/presetInk/accent/surface/ratio 等。正文纸墨与应用外壳不是同一语义；不能把界面字号当成阅读正文字号。
- 三个 DEX 全类表中没有 `androidx.compose.*`、`ReaderVisualStyle`、`UiTokens`。这是当前包的有界类表检查，不是在要求未来禁止新增类。
- `resources.arsc` 的 layout 表有 34 项：`exo_player_view` (`0x7f090006`)、`exo_player_control_view` (`0x7f090005`)、`exo_track_selection_dialog` (`0x7f09000a`) 以及 media3/notification/custom_dialog 等。未看到自有 `activity_main`、`activity_reader` 等命名布局；不能据此把第三方布局也删去。
- 资源表字体 `roboto_medium_numbers` (`0x7f060000`) 属播放器数字字体线索；不等于已提供可供 v4 全域使用的阅读字体。
- `ReaderReturnFocus.restore(View)` 已打包；面板重做应保留关闭回到触发项的焦点语义。具体 TalkBack 行为只在历史报告中有验证，本轮未重验。

## 7. 与 v3 的主要差异及不能再沿用的断言（E09–E12）

这里比较的是**当前 APK 与 v3 设计文档中的基线/目标**，不是拿第二个 APK 做二进制版本差分，也不据此认定某项首次出现于哪次提交。

| v3 文档/目标 | 本 APK 证据 | v4 应采取的判断 |
|---|---|---|
| [v3 架构 §0.2](../OpenLeaf-v3全域UI-架构设计.md#L28) 写“无续读主卡” | `MainActivity.addContinueCard` 有“上次阅读/继续阅读”，且 `populateShelf` 实际 invoke 该方法；历史同 SHA 报告第66行记载重开续读卡 | 已有能力，优化主次层级，不能再描述为从零新增 |
| [全域规格 §3.4](../OpenLeaf-全域UI重新设计-规格.md#L174) 称本轮不新增草稿能力 | `ReaderActivity.openStyleSettings` 有“小样只反映草稿，点应用才会写入配置并重排正文”“取消排版”“应用排版”；有 `StyleDraft/applyStyleDraft/clearStyleDraft` | 保留草稿/应用/取消的真实事务语义；勿回退为所有控件即时写入 |
| [全域规格 §3.5](../OpenLeaf-全域UI重新设计-规格.md#L181) 提示按书覆盖不是已交付能力 | `openChapterRuleSettings` 明确“范围：仅本书 默认来自：全局规则”“应用并重建目录”“恢复跟随全局”；有 `persistBookRule/hasBookRuleOverride/scheduleRulePreview` | 按书与全局作用域须明确展示；重建目录是有成本和位置风险的操作 |
| 插件在 v3 管理页仅列为次级入口 | 当前已有完整受限插件安装/运行/结果流程及独立 PluginScreen | v4 应补齐插件页面族和状态，而非只增加一个灰色占位入口 |
| 原型演示书库/媒体/管理三段主导航 | APK `navigation` 为书库/发现/想法/记录/关于五项 | 三段迁移仍属新的 IA 决策；迁移时必须给旧功能可达性映射 |
| 原型新色板/层级/令牌 API | 当前仍是 Ui 工厂加局部 PluginScreen/播放器覆盖；无 UiTokens/ReaderVisualStyle | 新视觉系统仍需真实工程落地，不能把 HTML 截图等同当前 APK |
| 旧资料对视频、漫画缩放覆盖不足 | MediaSourceActivity 有内嵌视频/本地/已下载/音轨字幕；ComicActivity.openZoom 与 ZoomImageView 已打包 | 不再画“仅下载视频”或“漫画没有缩放”的过时边界；运行质量仍须另验 |

## 8. v4 不可丢失的核心能力

这是基于静态证据提出的设计验收清单 I，不表示本轮已逐项运行通过。

1. **内容与数据身份**：本地优先、SAF 原文件授权、编码/章节规则切换、统一文本索引、搜索定位、阅读/TTS 位置，导入/移动/移除/删除的明确区别。
2. **阅读闭环**：续读、全书搜索、目录与规则、编码、编辑、标注/想法、字体与四档正文主题、排版草稿应用/取消、EPUB 纯文/图文及位置、PDF、漫画方向/双页/缩放。
3. **媒体闭环**：TTS 与本地音频分开；播放状态、歌词/队列/音效/睡眠、停止与暂停的区别；视频来源、本地与下载入口、音轨/字幕和授权失败状态。
4. **管理与恢复**：批量选择与当前范围、任务失败/重试、备份预检/恢复、来源导入、插件启用状态、记录统计口径，均不能被纯装饰卡片替代。
5. **无障碍与反馈**：48dp 触区、明确读屏名、面板关闭回焦、禁用原因、权限/解析/网络/空态分开；不能用颜色作为唯一状态。
6. **可选能力的诚实呈现**：AI 单章摘要是既有实验性第三方联网能力（`ReaderActivity.openAiPanel` 明示 API key 和发送单章文本）；不能把它默认打开或掩去联网说明。插件仍是有限本地能力，不能扩写成通用执行平台。

## 9. 历史设备与截图材料

[UI-COMPLETE-SMOKE.md](../evidence-b064-device/UI-COMPLETE-SMOKE.md) 第5行与本 APK 的 SHA 完全一致，报告记录真机 `<真机序列号>`；第27–38行记录焦点回退，第44–55行记录真实入口下视频/字幕，第61–66行记录启动、搜索/TTS、EPUB、release 段落体检隐藏、书库和续读。

这些是 **H 历史证据**，其中视频单/多音轨语义因夹具无音轨未验证，字幕加载重绑导致进度归零为已知限制。v4 不能把报告总表 PASS 扩大为这些未验子项通过。

已确认存在的历史截图路径：

- [C-05-shelf.png](../evidence-b064-device/ui-complete/C-05-shelf.png)
- [C-06-restart.png](../evidence-b064-device/ui-complete/C-06-restart.png)
- [B-01-video-page.png](../evidence-b064-device/ui-complete/B-01-video-page.png)
- [A-01-focus-return-final.png](../evidence-b064-device/ui-complete/A-01-focus-return-final.png)

本轮尝试读取 C-05 图片时，图像工具报告“.png 扩展名与实际字节格式不同”，因此**未将其作为已目视检查截图**；遵守只写本文的范围，没有重命名或转换原图。本文对其画面内容仅引用历史报告文字，不提出新的像素或布局结论。

## 10. 命令、方法与证据索引

所有命令以工作区 `openleaf-workspace` 为当前目录执行。以下为本轮实际使用的等价可复现短命令/选择器，不需要提取 APK 到磁盘。`logger.remove()` 仅关闭 Androguard 日志噪声。

### E01：包身份、大小、摘要、Manifest

```bash
python -c 'import sys,hashlib,os; sys.stdout.reconfigure(encoding="utf-8"); from loguru import logger; logger.remove(); from androguard.core.apk import APK; p="deliverables/openleaf-0.64.0-ui-complete.apk"; a=APK(p); print(os.path.getsize(p),hashlib.sha256(open(p,"rb").read()).hexdigest()); print(a.get_package(),a.get_app_name(),a.get_androidversion_name(),a.get_androidversion_code(),a.get_min_sdk_version(),a.get_target_sdk_version()); print(a.get_activities()); print(a.get_services())'
```

### E02：APK 内构建来源

```bash
python -c 'import zipfile; z=zipfile.ZipFile("deliverables/openleaf-0.64.0-ui-complete.apk"); print(z.read("META-INF/version-control-info.textproto").decode()); print(z.read("META-INF/com/android/build/gradle/app-metadata.properties").decode())'
```

### E03–E08：DEX 类、方法、字符串、精确调用

```bash
python -c 'import sys,zipfile; sys.stdout.reconfigure(encoding="utf-8"); from loguru import logger; logger.remove(); from androguard.core.dex import DEX; d=DEX(zipfile.ZipFile("deliverables/openleaf-0.64.0-ui-complete.apk").read("classes3.dex")); c=d.get_class("Lorg/openleaf/reader/PluginManifest;"); print("\n".join(m.get_name()+m.get_descriptor()+"\n"+"\n".join(i.get_name()+" "+i.get_output() for i in m.get_instructions()) for m in c.get_methods() if m.get_name()=="parse"))'
```

同一命令更换类描述符和方法名即可复核以下精确锚点（均位于 `classes3.dex`）：

| 编号 | 类 / 方法选择器 | 本文用途 |
|---|---|---|
| E03 | `Lorg/openleaf/reader/MainActivity;->navigation`, `library`, `populateShelf`, `addContinueCard`, `lambda$about$82` | 主导航、现有续读及插件入口 |
| E04 | `Lorg/openleaf/reader/ReaderActivity;->openMoreMenu`, `settings`, `visualSettings`, `controlSettings`, `textSettings`, `openStyleSettings`, `openChapterRuleSettings`, `openEncodingSettings`, `openAiPanel` | 阅读功能、事务/作用域、可选联网能力 |
| E05 | `Lorg/openleaf/reader/EpubActivity;`, `ComicActivity;`, `BookSearchActivity;` 方法清单 | 专用阅读器、缩放和检索证据 |
| E06 | `Lorg/openleaf/reader/MediaSourceActivity;->startVideo`, `showVideoTracksPanel`, `loadVideoSubtitle`; `AudioPlayerActivity;->buildUi`, `openMoreMenu`, `openSoundPanel` | 影音页及状态文案 |
| E07 | `Lorg/openleaf/reader/PluginManifest;->parse`; `PluginStore;->install/list`; `PluginActivity;->chooseSource/confirmInstall/showEntry/showReport/lambda$onActivityResult$5`; `PluginTextReport;->analyze/readUtf8` | 插件有界能力、限制、执行与结果路径 |
| E08 | `Lorg/openleaf/reader/Ui;->button/mount/primary`; `PluginScreen;->button/mount`; `BuildConfig;` 字段；`core/ThemePalette;` | 原生 UI、触区、颜色与构建类型 |

### E09：资源表与跨 DEX 类表

```bash
python -c 'from loguru import logger; logger.remove(); from androguard.core.apk import APK; from lxml import etree; a=APK("deliverables/openleaf-0.64.0-ui-complete.apk"); r=etree.fromstring(a.get_android_resources().get_public_resources("org.openleaf.reader")); print([e.attrib for e in r if e.attrib.get("type") in ("layout","font")])'
```

三份 DEX 逐一 `DEX(z.read(name)).get_classes()`，筛查完整类名中 `androidx/compose/`、`ReaderVisualStyle`、`UiTokens`，本轮均为空。类表负向结果不扩展为网络、反射或运行时安全结论。

### E10–E12：文档交叉证据

- E10：[发行草稿](../GitHub-Release-Draft-v0.64.0.md#L3)，第3–5行：同 SHA/长度、release target；第11–16行：本版内容；第29–35行：已知限制。
- E11：[同 SHA 历史设备报告](../evidence-b064-device/UI-COMPLETE-SMOKE.md#L5)，第5、27–38、44–55、61–66行；本轮只读，未复跑。
- E12：[v3 架构设计](../OpenLeaf-v3全域UI-架构设计.md#L23) 第23–33行及 [v3 全域规格](../OpenLeaf-全域UI重新设计-规格.md#L149) 第149–225行：对照旧基线和设计目标。

## 11. 完成状态与剩余未知

| 任务问题 | 状态 |
|---|---|
| 包身份/版本/摘要 | 已回答 O |
| 主要页面、入口与能力 | 已回答主要静态范围 O；23 Activity 全集已盘点 |
| 插件已实现与未实现边界 | 已回答指定 schema 和执行路径 O/I；非全应用安全审计 |
| UI 技术层 | 已回答 O；主壳/插件工厂/播放器资源有精确位置 |
| v3 主要差异 | 已回答文档基线差异 O/H/I；非双 APK diff |
| 当前源码是否精确匹配 APK | 未证明；明确排除已检查的0.63.1候选，未扩大历史副本扫描 |
| 本轮实机/模拟器体验 | 未执行；用户限定只读且无需改变应用状态，未用静态分析替代实机声明 |
| 每屏布局、手势、字体倍率、焦点、播放和权限结果 | U；需另一个明确的运行验收任务产生新证据，本文不提前给 PASS |

本文只提供 v4 设计输入及证据边界，没有提出修改 APK、源代码或既有数据的实施动作。
