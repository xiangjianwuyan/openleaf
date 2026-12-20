# NeriPlayer 逐字歌词与沉浸式歌词借鉴报告

研究日期：2026-12-19  
研究范围：上游歌词数据模型、解析与播放位置同步、歌词页呈现和回归测试；映射 OpenLeaf 当前实现。  
结论性质：源码与测试结构对照；未安装上游 APK、未运行上游测试，也未对 OpenLeaf 做构建或设备验收。

## 结论

OpenLeaf 已有整句歌词、当前行高亮、点击跳转、时间偏移，以及在唱片舞台和歌词列表之间切换的交互；当前真正缺少的是逐字时间轴。`Lyrics.Line` 只存一条歌词的起始时间和文本，现有“增强 LRC”表示同一句带多个行首时间标签时复制成多个时间点，并不代表每个字有独立时间。

NeriPlayer 最值得借鉴的机制是把“歌词有多少时间信息”保存在纯数据模型里，并让逐字渲染使用独立的、与媒体时间锚定的播放位置插值。OpenLeaf 的普通播放器刷新为每秒一次，频谱可见时为每 100 毫秒一次；把逐字绘制直接挂在这个回调上，会让高亮明显滞后，或为了歌词动画而不必要地提高整个播放器的刷新频率。

沉浸式呈现方面，OpenLeaf 已有可复用的歌词列表模式，但它只替换播放器的唱片舞台。NeriPlayer 的歌词页是面向歌词阅读的页面状态，仍保留标题、进度、播控和工具栏，并根据手机、平板与可用高度调整歌词视口。值得借鉴的是这个层级和布局职责，不是直接照搬 Compose 页面代码。

## 上游版本与证据范围

- GitHub 最新稳定版为 [`NeriPlayer-29bc2168b.12181817`](https://github.com/cwuom/NeriPlayer/releases/tag/NeriPlayer-29bc2168b.12181817)，发布于 2026-12-18。报告同时核对了更新一些的默认分支提交 `9948ea76422ec1df52d088ffb128cd2785651ccc`，提交时间为 2026-12-18 17:18 UTC。
- 最新提交修复了歌词翻译收起动画覆盖下一行的问题：播放页使用共享转场的预测测量，下一行会先移到译文收起后的高度。上游移除歌词行的 `animateItem`，并在 [`SyncedLyricsTranslationTransitionTest`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/app/src/test/java/moe/ouom/neriplayer/ui/component/lyrics/SyncedLyricsTranslationTransitionTest.kt) 中逐帧检查译文和下一行不重叠。
- 主要上游证据：[`lyrics 模块说明`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/modules/lyrics/README.md)、[`LyricEntry`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/modules/model/src/main/java/moe/ouom/neriplayer/data/model/lyrics/LyricEntry.kt)、[`LyricParser`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/modules/lyrics/src/main/java/moe/ouom/neriplayer/lyrics/parser/LyricParser.kt)、[`AdvancedLyricsView`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/app/src/main/java/moe/ouom/neriplayer/ui/component/lyrics/AdvancedLyricsView.kt)、[`SyncedLyricsView`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/app/src/main/java/moe/ouom/neriplayer/ui/component/lyrics/SyncedLyricsView.kt)、[`LyricPlaybackPosition`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/app/src/main/java/moe/ouom/neriplayer/ui/component/lyrics/LyricPlaybackPosition.kt)、[`LyricsScreen`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/app/src/main/java/moe/ouom/neriplayer/ui/screen/lyrics/LyricsScreen.kt) 和 [`NowPlayingWideLyrics`](https://github.com/cwuom/NeriPlayer/blob/9948ea76422ec1df52d088ffb128cd2785651ccc/app/src/main/java/moe/ouom/neriplayer/ui/screen/nowplaying/NowPlayingWideLyrics.kt)。

## 逐字歌词：数据、解析与同步

NeriPlayer 在 `LyricEntry` 上保留整句的开始、结束时间，并可选附加 `WordTiming(startTimeMs, endTimeMs, charCount)` 列表；翻译也作为单独字段保存。`LyricParser` 能识别 LRC、内联时间标签、网易云 YRC 和 TTML。导入结果保留词级时间后，`AdvancedLyricsView` 将词段映射成卡拉 OK 渲染器使用的 syllable；没有词级信息时仍作为普通整句渲染。

它对普通 LRC 的逐字揭示是按整句时长线性估算的，而不是声学识别出的真实逐字时间。这个回退让无词时间戳的歌词仍有连续视觉反馈，但产品需要区分“歌词文件给出的词时间”和“按整句均匀估算的进度”，避免把估算包装成准确卡点。

逐字显示不是依赖播放器高频轮询。`LyricPlaybackPosition` 用媒体位置和单调时钟建立锚点，按播放速度推算绘制位置；播放位置大幅偏离时重同步，暂停或生命周期不在前台时停止插值。低功耗路径放慢帧更新。`SyncedLyricsView` 也避免让整份 LazyColumn 捕获每个播放时间 tick，并在用户手动滚动期间暂缓自动跟随。这些边界能同时减少歌词跳动、列表重组和无谓耗电。

测试覆盖了不同格式的逐字时间、末尾词缺失结束时间时的回退、零长度或越界词段、外部翻译对齐、播放位置插值、低功耗帧间隔，以及实际绘制时已唱与未唱字符的颜色边界。含代理对的 Unicode 样本也验证了切段边界；上游 `charCount` 按字符串索引长度工作，OpenLeaf 若引入自己的词段数据，需先明确索引单位，并确保至少不拆开代理对。

## 沉浸式歌词：不是只把列表铺满

NeriPlayer 的 `LyricsScreen` 在共享播放页内提供歌词焦点页面：保留歌曲信息、可滚动歌词、进度拖动、播放控制和底部操作栏；页面使用系统栏 Insets，并有从播放封面页进入或返回的转场。`NowPlayingWideLyrics` 则按全页/封面模式、可用宽高和字体设置选择歌词视口；上游 2026-12-18 发布说明还记录了折叠屏半折状态下歌词独立成栏的布局。

这里的“歌词页”不等同于隐藏系统状态栏的 Android immersive mode，也不等同于仅隐藏唱片封面。其交互还考虑手动滚动：手指浏览旧歌词时暂时保持视口，播放推进到下一句后再恢复自动跟随。页面与紧凑歌词共用解析和渲染入口，避免做出两份时序逻辑。

OpenLeaf 的 `AudioPlayerActivity` 已有 `immersiveLyricsMode`：隐藏 `discStage`、显示 `fullLyricsScroll`，两者都放在同一个 `stageContainer` 中；主播放器的进度、控制和工具栏仍在外层。歌词行可点击跳转，当前句被放大加粗并滚到舞台上方。因而它已经具备“紧凑封面/唱片模式 + 扩展歌词模式”的基础，不必先重造一整套播放器。

需要注意，OpenLeaf 当前 `renderFullLyricsStage` 在当前行变化时清空并重建整份歌词行视图，再滚到活动行。解析上限是 5000 行；静态代码显示了潜在的长歌词视图成本，但本轮没有运行性能测量，不能据此认定已发生卡顿。若后续扩展到更长或带多层译文的歌词，可以优先考虑只更新前后活动行、列表复用和“手动浏览暂缓自动滚动”。

## OpenLeaf 对照与借鉴建议

| 方面 | OpenLeaf 当前实现 | 可借鉴点 |
| --- | --- | --- |
| 数据 | `Lyrics.Line` 只有 `timeMs` 与 `text`，没有结束时间、词段或翻译字段 | 保留行级兼容，同时增加可选词级片段；无词时间戳的歌词继续走行级回退 |
| 格式 | `Lyrics.java` 支持 LRC、SRT、静态 TXT；增强 LRC 的多行首标签会展开为多条行记录 | 先为真实收到的歌词格式选一个有样本的词级语法，测试时间边界和 Unicode，再扩展 YRC/TTML |
| 时钟 | `lyricIndex` 查找当前行；播放器 UI ticker 为 1000ms，频谱可见时为 100ms | 单独建立歌词绘制时钟/插值，不提高所有 UI 回调频率；seek、暂停、倍速、切歌和页面离开时重锚或停更 |
| 页面 | 舞台内唱片与歌词 `ScrollView` 切换，整句高亮、点行跳转 | 保留现有双状态入口；按“舞台扩展”和“完整歌词阅读页”区分目标，确保进度与基本播控仍可达 |
| 测试 | `LyricsTest` 覆盖四种格式、编码、容量和异常输入；本次在 `app/src/androidTest/java`、`app/src/test/java`、`core-tests` 搜索 `fullLyrics`、`immersiveLyrics`、`renderFullLyricsStage`，没有找到对应 UI 回归测试 | 加词级模型后补纯 JVM 时间轴测试；改歌词视图时用逐帧或像素断言覆盖高亮、译文收起和滚动跟随 |

对应本地文件：[Lyrics.java](../app/src/main/java/org/openleaf/reader/core/Lyrics.java)、[LyricsTest.java](../core-tests/LyricsTest.java)、[AudioPlayerActivity.java](../app/src/main/java/org/openleaf/reader/AudioPlayerActivity.java)、[播放器刷新与生命周期契约](../validation/optimization-plan-071.md)、[音频播放控制区验收记录](../validation/20261209-consolidated.md)。

## 三种后续路线

| 路线 | 收益 | 成本与风险 | 适用条件 |
| --- | --- | --- | --- |
| A. 保持整句能力，验收并打磨现有歌词舞台 | 最小改动；沿用现有 LRC/SRT/TXT、偏移和点击跳转 | 没有真实逐字时间；全歌词视图重建和手动滚动体验仍有限 | 目标只是更易读的整句沉浸呈现 |
| B. 增加可选词级时间轴，沿用当前播放器页面（推荐） | 可按真实时间显示逐字高亮；旧歌词和现有导入路径保留回退 | 需扩展纯 JVM 模型和解析边界；绘制时钟不能复用 1 秒 UI ticker；更改歌词页后需设备验证 | 产品明确需要真逐字歌词，且先限定一种真实样本格式 |
| C. 建设 NeriPlayer 式多格式歌词页 | 可同时覆盖 YRC、TTML、翻译/音译、全页布局、窄屏/平板和复杂转场 | 影响 Activity 状态、播放生命周期、手势、歌词编辑和布局；需基线、广泛 UI 测试与设备验收 | OpenLeaf 明确要把音乐播放器升级为多源歌词阅读体验 |

建议先选 B 的数据边界，但把 UI 限制在现有播放器歌词舞台内：为旧行记录增加可选的词级时间段，按真实歌词样本确定首个解析格式；词级高亮独立使用播放位置锚点，避免触碰音频线程和播放器全局刷新频率。沉浸体验先复用现有舞台切换，只有在用户需要歌词占据整个阅读区域并同时保留播控时，再评估独立歌词页。若目前只需要视觉上突出整句，则路线 A 成本更合适，不应为了动画伪造词级时间。

## 反证、边界与验证建议

- 反对立即做真逐字：本地歌词来源可能只有普通 LRC 或无时间 TXT；线性揭示会让用户误以为每个字都准确同步。先盘点隔离样本，不要对所有普通歌词默认显示逐字动画。
- 反对直接改成全屏页面：OpenLeaf 已经有歌词列表模式，重新引入一套页面状态和返回路径会扩大生命周期与导航风险。新增 UI 前应先确认现有舞台模式不能满足的具体场景。
- 反对直接复刻上游视图代码：NeriPlayer 是 Kotlin/Compose 架构，OpenLeaf 播放页是 Android Java View；复制组件不会自动匹配 OpenLeaf 的 ticker、状态和生命周期。本轮只记录设计，不复制上游实现。若后续考虑引入上游代码或依赖，另行核对 GPL-3.0 与第三方许可边界。
- 真逐字实现的最低回归矩阵应包括：普通 LRC 无词级数据时的整句回退；两个及更多词段的精确高亮；末尾缺少词结束时间；重复、倒序、零时长和越界时间；代理对/组合字符不被切断；歌词偏移、暂停/恢复、seek 前后跳转、倍速切换和切歌重锚；暂停或离开页面后停止动画；手动滚动后按预期恢复跟随。
- 全歌词页的最低体验检查应使用固定曲目和设备，核对点行跳转、高亮行定位、手动滚动时是否被自动抢回、译文高度变化时相邻行不重叠、短屏/大字体和系统返回。纯 JVM 通过不能代替真实 Android 布局和播放时钟验收。

## 本轮状态

- 已完成：上游源码、模块说明、相关歌词测试与最新提交说明的只读核对；OpenLeaf `Lyrics.java`、`LyricsTest.java`、`AudioPlayerActivity.java`、播放器刷新契约和现有研究记录的只读对照。
- 未执行：构建、测试、安装 APK、设备验证、产品代码修改。
- 结论限制：上游测试文件存在不表示本轮运行过这些测试；OpenLeaf 中“未找到歌词 UI 测试”仅指本轮对上述三个测试目录和指定标识符进行的有界检索。
