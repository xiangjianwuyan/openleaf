# V1「视频页整理」可执行实现规格（只读研究）

- 研究员：v1-video-research
- 目标仓库：`openleaf-workspace/openleaf-qa-c0b6e3`，分支 `reading-batch-064`，HEAD `9be81d4`（`OpenLeaf beta: release signing and 0.64.0 version bump`），工作树干净（已用 `git status --short --branch` 复核）。
- 设计规格：`OpenLeaf-UI优化设计方案-v2-GitHub对标.md` §3.5 / §4 / §5。
- 红线遵守：只读源码 + 写本文件；未改任何源码、未构建、未装包、未碰设备。
- 主源码：`app/src/main/java/org/openleaf/reader/MediaSourceActivity.java`（下称 MSA，共 482 行）；辅助类 `OpenLeafPlayer.java`（OLP）、`Ui.java`。

---

## 1. 现状全链路（逐行复核）

### 1.1 三个视频来源的实际入口与切换

所有视频播放都收敛到**同一个方法** `startVideo(Uri,title,VideoOrigin,VideoCtx)`（MSA:270-325），有三个调用点：

| 来源 | 入口控件 | 入口方法 | 调用链 | `startVideo` 调用点 |
|---|---|---|---|---|
| **本地 SAF** | `onCreate` MSA:92 `Ui.button(this,TX_PICK_VIDEO,this::pickLocalVideo)`；视频页 MSA:301「选择其他本地视频」 | `pickLocalVideo()` MSA:261-265 | `ACTION_OPEN_DOCUMENT` + `CATEGORY_OPENABLE` + `type=video/*` + `FLAG_GRANT_READ_URI_PERMISSION` + `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`，request=8303 → `onActivityResult` MSA:471-475 → `takePersistableUriPermission`（MSA:474，`SecurityException` 被吞）→ | MSA:475：`startVideo(uri, TX_PICK_VIDEO, VideoOrigin.LOCAL, null)` |
| **已下载** | `onCreate` MSA:93「已下载视频」；视频页 MSA:299「打开其他已下载视频」 | `showDownloads()` MSA:432-469 | 读 `MediaDownloads.PREFS` → 过滤 `safeRelative`/`inside`/`file.isFile()` → AlertDialog 列表；条目「播放」按钮 MSA:447-451（带 desc「播放已下载视频 X」）→ | MSA:450：`startVideo(Uri.fromFile(file), title, VideoOrigin.DOWNLOADED, null)` |
| **媒体源** | `onCreate` MSA:95-97「选择接口来源」+ 搜索框；`submitSearch()` MSA:174-183 → `search(1)` MSA:184-199 → `showSourceResults()` MSA:200-228 | 结果项按钮 MSA:218-221 → `resolveTrack()` MSA:233-247 | `client.stream()` → `looksVideo(url)` MSA:266-269（仅按扩展名 `.mp4/.mkv/.webm/.m4v/.mov/.avi/.ts` 判定）→ 是视频则 | MSA:238：`startVideo(Uri.parse(url), item.title, VideoOrigin.SOURCE, new VideoCtx(...))`；否则走 `startAudio()` MSA:239 |

**关键分叉（容易漏）**：MSA:219 只有 `source.kind.equals("music")` 的结果项才走 `resolveTrack`，`kind=comics` 的结果项走 `details()`（漫画详情链，永远进不了视频）。即**媒体源视频只能来自「音乐接口」类型的源**，且流地址扩展名不在白名单时会被当音频处理。

**来源标记与切换/退出：**
- `videoOrigin` 字段 MSA:56，取值枚举 `VideoOrigin{SOURCE,LOCAL,DOWNLOADED}` MSA:55。
- `onBackPressed()` MSA:168：`videoOrigin!=null` → `leaveVideo()`，否则 `super.onBackPressed()`。
- `leaveVideo()` MSA:334-338 → `returnToSources()` MSA:167（`cancel()` + `stopAudio()` + `stopVideo()` + `showSourceResults()`）；若来自 `DOWNLOADED` 再 `showDownloads()`。
- 统一退出视频态：`stopVideo()` MSA:366-373 —— `videoGeneration++`、`currentVideo=null`、`videoStatusOverride=null`、`releaseVideoPlayer()`、置空 `videoCtx/videoDownload/downloadStatus/videoStatus/videoTracks`、恢复 `browseControls` 可见与「媒体来源/返回」文案。
- `stopVideo()` 的调用点：MSA:157（`task()` 每次加载前）、MSA:167（`returnToSources`）、MSA:271（`startVideo` 入口）、MSA:479（`onDestroy`）。`startAudio()` MSA:248 也先 `stopAudio();stopVideo();`。
- Manifest 已确认**没有** `VideoPlayerActivity`：全部 Activity 声明在 `app/src/main/AndroidManifest.xml:13-40`，视频相关仅 `MediaSourceActivity`（第 30 行）。

### 1.2 `PlayerView` 的创建 / 挂载 / 销毁

- **容器**：`startVideo()` MSA:276-279 创建黑底 `FrameLayout surface`，高度 `Math.min(320, Math.max(144,(widthDp-44)*9/16))` dp —— **有界画面**，不拉伸。
- **创建**：MSA:305 `videoView=new PlayerView(this); videoView.setUseController(true);` —— 单一实例、单一套 Media3 控制器。
- **挂载**：MSA:306 `surface.addView(videoView, new FrameLayout.LayoutParams(-1,-1))`（match parent）；MSA:307 `new OpenLeafPlayer(this)` → `videoPlayer`；MSA:308 `videoView.setPlayer(candidate.underlying())`（`OLP.underlying()` 返回 ExoPlayer，OLP:121）；MSA:309-320 设 `Listener`；MSA:321 `candidate.setMediaItem(uri,null)` → `OLP.setMediaItem`（OLP:146-161）内部 `player.prepare()`。
- **不拉伸**：未显式设置 `resizeMode`，Media3 `PlayerView` 默认 FIT；容器 match parent → 已满足「按容器空间自适应且不拉伸」。
- **视频页没有第二套播控**：`seek`/`play` 两个字段只在 `startAudio()` MSA:248 创建，视频页不创建 SeekBar/播放按钮 → **没有第二条进度条**。
- **销毁**：`releaseVideoPlayer()` MSA:362-365：`videoView.setPlayer(null); videoView=null; videoPlayer.release(); videoPlayer=null;`。调用点：MSA:323（构造异常 catch）、MSA:368（`stopVideo`）。
- **前后台**：`onStart()` MSA:477 只 `foreground=true`；`onStop()` MSA:478 `foreground=false`，若 `videoPlayer.isPlaying()` 则 `pause()` 并把状态写成 `TX_LEFT`（MSA:63），**不 release**；回前台不自动播放（只有 `onPrepared` MSA:314 `if(foreground)candidate.play()`）。
- **防串台**：`videoGeneration` token（MSA:54/303/326）+ `currentVideoPlayer()` MSA:326 校验 `!isDestroyed() && token==videoGeneration && videoPlayer==candidate`。

### 1.3 音轨选择入口与调用链

- 数据层：`OLP.trackLabels()` OLP:190-204 —— 遍历 `player.getCurrentTracks().getGroups()`，只取 `C.TRACK_TYPE_AUDIO`，label 缺省用 language，再缺省用「音轨 N」；`OLP.selectTrack(int)` OLP:206-222 用 `TrackSelectionOverride` 覆盖。
- UI：MSA:288 `videoTracks=Ui.button(this,"音轨",this::showVideoTracks)`，**初始 `setEnabled(false)`**。
- 启用时机：`onPrepared` MSA:311 → `updateVideoTracks(candidate.trackLabels())`；`onTracksChanged` MSA:319 同样调用。
- `updateVideoTracks()` MSA:327-333：`labels.size()>1` 才 `setEnabled(true)`；文案为当前选中 label + 条数（`TX_TRACKS`，MSA:60），否则「未检测到音轨」/「音轨 · X」。
- 点击：`showVideoTracks()` MSA:353-361 —— `AlertDialog.Builder.setSingleChoiceItems(labels, selectedVideoTrack, ...)`，选中后 `candidate.selectTrack(which)` + `updateVideoTracks()`；保留 generation token（MSA:356/358）；「取消」仅关闭对话框。

### 1.4 字幕选择入口与调用链

- UI：MSA:289 `Button subtitles=Ui.button(this,TX_PICK_SUBTITLE,()->openSubtitlePicker(8304))`，**初始 disabled**；`onPrepared` MSA:311 `subtitles.setEnabled(true)`（无条件，仅表示 prepared）。
- `openSubtitlePicker(int)` MSA:339-343：`ACTION_OPEN_DOCUMENT` + `type=*/*` + persistable read permission，request=8304；先把 `subtitleGeneration=videoGeneration`（MSA:342）；无组件时写 `TX_NO_COMPONENT`。
- `onActivityResult()` MSA:471-475：req=8304 时先校验 `subtitleGeneration==videoGeneration && videoPlayer!=null`（MSA:473）否则丢弃 → `takePersistableUriPermission` → `loadVideoSubtitle(uri)`（MSA:475）。**取消/无 data → MSA:472 early return，不触及播放状态，回到同一视频。**
- `loadVideoSubtitle()` MSA:344-352：`subtitle.getLastPathSegment()` 取名（MSA:346）→ `videoPlayer.setSubtitle(subtitle, getContentResolver().getType(subtitle))`（MSA:348）→ `OLP.setSubtitle` OLP:128-143 构造 `MediaItem.SubtitleConfiguration`（mime 猜测 .vtt/.srt、language "zh"、`SELECTION_FLAG_DEFAULT`）→ 设 `videoStatusOverride=TX_SUBTITLE_OK`（MSA:349）→ **`videoPlayer.setMediaItem(currentVideo,null)`（MSA:350）重绑媒体** → 再次 `onPrepared` MSA:310-314 消费 override，就地显示「已加载字幕：X」。RuntimeException → `TX_SUBTITLE_FAIL`（MSA:351/59）。
- **重绑基线**：MSA:350 的 `setMediaItem` 会把播放位置重置；§3.5 已明确这是历史基线，`先记录、不在 UI 任务里承诺修复续播位置`。

### 1.5 当前「音轨/字幕」是否已在两次点按内可达

以**已经进入视频播放页**为起点（这是 §5「视频最多两次进入已有音轨或字幕操作」最合理的口径；若把「进入视频页」也算进去，媒体源路径本身要 2~3 次，再叠加必然超 2 次，需 PM 明确口径）：

| 操作 | 点按数 | 现状 |
|---|---|---|
| 音轨 | 1 次：`音轨` 按钮 → `showVideoTracks()` 单选对话框 | **受限**：`labels.size()<=1` 时按钮 disabled（MSA:328），点不到；且未说明为何不可切。 |
| 字幕 | 2 次：`选择字幕` 按钮 → SAF 选择器 → 选文件 → `loadVideoSubtitle()` | **受限**：`onPrepared` 前按钮 disabled（MSA:289/311）；SAF 选文件是系统步骤，不计入应用内点按。 |

**结论**：从视频页起算，两者在应用内确实 ≤2 次点按可达；**差距不在深度，而在形态**：
1. 是两个平级按钮（MSA:287-290），不是 §3.5 要求的「**同一入口打开分组面板**」；
2. 可达性受 enabled 门控，且单音轨时没有「为何不可切换」的说明，违反 §3.5「没有可切换音轨时说明原因」。

---

## 2. 实现规格（按 §3.5 逐条 give hunk）

### 2.1 已满足、无需改（红线：工程师不要动这些）

| §3.5 条目 | 现状证据 |
|---|---|
| 保留原 `PlayerView` 实例、有且仅有一套播放控制 | MSA:305 单实例 + `setUseController(true)`；视频页无自绘 SeekBar/play（`seek`/`play` 仅在 MSA:248 音频页创建）。 |
| 顶部简化为「返回/标题」 | MSA:88-89 `topBack`/`screenTitle`；MSA:272 改为「返回来源」/「视频播放」。 |
| 有界画面、不拉伸 | MSA:276-279 黑底 FrameLayout 高度 `min(320,max(144,...))` dp；PlayerView 默认 FIT + match parent。 |
| 优先用 PlayerView 自带播放/暂停与时间条 | 已用 Media3 controller，无第二套。 |
| 宽屏/横屏不强制切横屏、不自动加全屏 | 无 orientation 强制代码；actions 面板 MSA:283-302 一直在下方。 |
| 不重写 Media3 播态逻辑 | 未改动。 |
| 显示当前音轨（能可靠读到即展示） | `updateVideoTracks()` MSA:331 用 `labels.get(selectedVideoTrack)`。 |
| 复用原「选音轨」「选本地字幕文件」 | `showVideoTracks()` MSA:353-361、`openSubtitlePicker()` MSA:339-343 已存在。 |
| 字幕选择仍按播放器真实能力展示 | `onPrepared` MSA:311 enable 字幕按钮；OLP:128-143 + Media3 text renderer 实际支持。 |
| 取消文件选择回到同一视频 | `onActivityResult` MSA:472 early return；字幕 generation 校验 MSA:473 保留。 |
| 字幕已加载/失败就地反馈 | `videoStatusOverride` + `TX_SUBTITLE_OK`(MSA:58) / `TX_SUBTITLE_FAIL`(MSA:59)，经 `onPrepared` MSA:312-313 消费。 |
| 本地 SAF／已下载不显示下载动作 | MSA:291-302 只有 `ctx!=null`（即 SOURCE，MSA:238 传 VideoCtx）才建下载按钮；LOCAL/DOWNLOADED 传 null（MSA:450/475）。 |
| 媒体源仅在有可下载上下文时显示下载 | 同上，`ctx!=null` 仅 SOURCE。 |
| 缓冲/解码失败/无组件分开呈现 | MSA:280「正在准备视频…」；MSA:316-318 `TX_VIDEO_FAIL`(MSA:61)；MSA:322-324 `TX_NO_COMPONENT`(MSA:62)。 |
| 只在已有安全路径展示重试/重新选文件 | `TX_VIDEO_FAIL` 文案 + topBack + MSA:297/299/301 三个返回入口均在；媒体源失败入口在 MSA:242-245。 |
| 不把下载状态复用为播放状态 | `downloadStatus`(MSA:76) 与 `videoStatus`(MSA:53) 独立字段。 |
| §3.5 全部「不做」项 | 无 `VideoPlayerActivity`（manifest 第 30 行仅 MediaSourceActivity）；无倍速/锁/PiP/新手势/在线字幕/投屏/续播历史/解码器变更。（`OLP.setPlaybackSpeed` OLP:170-171 存在但视频页不调用，属其他页能力，不碰。） |

### 2.2 低风险 UI 重排 hunk（V1 要做，全部在 `MediaSourceActivity.java` 内）

**Hunk V1-A —— 合并音轨/字幕为「同一入口分组面板」（核心改动）**

- 文件/位置：`MediaSourceActivity.java`，`startVideo()` 的 MSA:287-290（`tracks` 行）。
- 改法：
  - MSA:288 改为：`videoTracks=Ui.button(this,"音轨与字幕",this::showVideoTracksPanel); videoTracks.setEnabled(false); tracks.addView(videoTracks,Ui.weight());`
  - **删除** MSA:289 的独立 `subtitles` 按钮（改为面板内一项，复用 `TX_PICK_SUBTITLE`）。
  - MSA:311 `subtitles.setEnabled(true)` 改为 `videoTracks.setEnabled(true)`（prepared 即可点开面板，不再受音轨条数门控）。
  - MSA:317 `onError` 分支保留 `videoTracks.setEnabled(false)`，并同步 `videoPrepared=false`。
  - `updateVideoTracks()` MSA:327-333 **去掉** `videoTracks.setEnabled(labels.size()>1)`（MSA:328），只保留文案更新与 `selectedVideoTrack` clamp（MSA:330）不变。
- 新增字段（在 MSA:54 附近）：`private boolean videoPrepared; private String currentSubtitleName;`
  - `startVideo()` MSA:303 附近与 `stopVideo()` MSA:369 一并清空 `videoPrepared=false; currentSubtitleName=null;`。
  - `loadVideoSubtitle()` MSA:349 附近成功时设 `currentSubtitleName=name;`（用于面板显示当前字幕）。
- 新增方法 `showVideoTracksPanel()`（建议放在原 `showVideoTracks()` MSA:353-361 位置并**替换**它，因为 grep 确认 `showVideoTracks` 仅被 MSA:288 引用；不要留死代码）：
  - `LinearLayout panel=Ui.column(this); Ui.pad(panel,16);`
  - 音轨区：`Ui.title(this,"音轨",15)`；`List<String> labels=videoPlayer==null?Collections.emptyList():videoPlayer.trackLabels();`
    - `labels.size()>1`：用 `Ui.button` 逐条列出（或 `RadioGroup`），选中项文字带「✓」（不只换颜色），点击回调里校验 `currentVideoPlayer(token,candidate)` → `selectedVideoTrack=i; candidate.selectTrack(i); updateVideoTracks(...); dialog.dismiss();`（复用 MSA:356-359 的 token 与选择逻辑）。
    - `labels.size()==1`：`Ui.text(this,"仅 1 条音轨（"+labels.get(0)+"），无需切换。",13,Ui.MUTED)` —— 满足 §3.5「没有可切换音轨时说明原因」。
    - `labels.isEmpty()`：`Ui.text(this,"未检测到音轨",13,Ui.MUTED)`。
  - 字幕区：`Ui.gap(panel,12); Ui.title(this,"字幕",15);`
    - `Ui.button(this,TX_PICK_SUBTITLE, ()->{dialog.dismiss(); openSubtitlePicker(8304);}, "选择本地字幕文件")` —— 用 `Ui.button(c,label,onClick,desc)` 重载（`Ui.java:34`）补无障碍描述。
    - 当前字幕：`currentSubtitleName==null ? Ui.text(this,"未加载字幕",13,Ui.MUTED) : Ui.text(this,"已加载字幕："+currentSubtitleName,13,Ui.MUTED)`。
  - `new AlertDialog.Builder(this).setTitle("音轨与字幕").setView(panel).setNegativeButton("关闭",null).show();`
  - 点按深度：视频页 1 次开面板 → 面板内 1 次选音轨 / 1 次点「选择字幕」，SAF 选文件为系统步骤 → 满足 §5「最多两次进入已有音轨或字幕操作」。
  - 无障碍：面板内每个音轨项、字幕按钮都要 `setContentDescription`；触控目标由 `Ui.button`（`Ui.java:29-30`，min 48dp）保证。
  - 返回键：AlertDialog 默认先收面板，不会触发 `onBackPressed()` 的 `leaveVideo()`；不要给 Dialog 设误调 `leaveVideo()` 的 `OnCancelListener`。

**Hunk V1-B —— 禁用态文案与状态同步（低风险，与 V1-A 同批）**

- `updateVideoTracks()` MSA:332：单音轨文案从 `"音轨 · "+labels.get(0)` 改为带原因的表述（如 `"音轨 · X（仅 1 条，无需切换）"`），与面板内文案口径一致。
- `onPrepared` MSA:310-314、`onTracksChanged` MSA:319、`onError` MSA:316-318、`stopVideo` MSA:366-373 同步 `videoPrepared`；保证二次进入视频页不残留旧启用态/字幕名。

**Hunk V1-C ——（可选，低风险）字幕授权丢失就地文案**

- `loadVideoSubtitle()` MSA:351 的 `catch(RuntimeException failure)` 内，若 `failure instanceof SecurityException` 则用 `TX_SUBTITLE_FAIL("字幕授权已失效，请重新选择字幕文件")`；其余保持原逻辑。仅文案分支，不碰播放。
- **注意**：本地 SAF **视频本体**的 URI 权限丢失需读 `PlaybackException` cause，必须改 `OLP` 的 `onError`（OLP:107-111）→ **超出 V1 边界，不做**，记为已知限制。

### 2.3 需要碰播放/生命周期（超出 V1 边界，明确不做）

- 修 `MSA:350` 字幕重绑导致的续播位置归零：需改 `OLP.setSubtitle`/`setMediaItem` 的重绑语义 → 不做，仅记录基线（§3.5 已授权）。
- 视频本体 URI 权限丢失的独立呈现：需改 `OLP.onError` 暴露 cause → 不做。
- 任何 `PlayerView.setUseController(false)` + 自绘进度条、`resizeMode` 变更、强制横屏/全屏、PiP、倍速入口、解码器/Renderer 变更、下载/授权逻辑改动、`onStart/onStop/onBackPressed/onDestroy` 顺序改动 → 全部不做。

---

## 3. 测试夹具可行性（V1 验收关键）

### 3.1 仓库现状（已核实）

- `validation/fixtures/media/` 只有两个文件：
  - `short-audio.wav` —— 合法 0.5 秒 8kHz/16bit/单声道 PCM WAV（README MSA 无关，见 `validation/fixtures/README.md:20`）。
  - `short-video.PLACEHOLDER.md` —— **明确占位，非可解码**。原文：「环境无可解码编码器，占位」「本仓库不提供声称可解码的短视频夹具：生成链路为纯 JDK 17 Java，不依赖 ffmpeg / MediaCodec，无法合法合成可解码的视频码流」「测试脚本必须先断言『非可解码占位』再跳过，或显式标记为未验」。
- `validation/fixtures/MANIFEST.sha256` 收录的是**占位文件的哈希**，不是视频。
- `validation/BASELINE-0.62.md` 把「视频可解码性」标为 **⏳ 待验**：「只有占位，后续须用外部编码器生成并记录哈希」。
- 生成器 `validation/fixtures/FixtureGenerator.java` 是纯 JDK 17 Java，无音视频编码器。
- 本机 `which ffmpeg` 无输出 → **ffmpeg 不在 PATH**。

### 3.2 设备侧测试视频

- 红线「不碰设备」，本轮未枚举设备文件系统。
- 仓库 `validation/` 下没有任何报告记录设备侧视频夹具路径（仅有 `BASELINE-0.62.md`、`fixtures/README.md` 和几份日志）；0.31.0 视频落盘实机验证、0.64.0 Beta 冒烟的产物未落到本仓库 validation 报告。
- 因此「设备上已有可解码测试视频 + 外挂字幕」**无证据，不能作为验收前提**。

### 3.3 离线生成可行性评估（不生成，只评估）

| 方案 | 可行性 | 说明 |
|---|---|---|
| 用现有纯 JDK `FixtureGenerator.java` 合成可解码视频 | **不可行** | JDK 无 H.264/H.265/VP9 编码器；手写 MJPEG-in-AVI 虽可拼容器，但 Media3 默认无 MJPEG renderer，仍不可解码。仓库占位说明已定性。 |
| 本机 ffmpeg 生成 | **当前不可行** | ffmpeg 不在 PATH；若有其他机器/用户安装则可，见下方命令方案。 |
| Android 侧 `MediaCodec`+`MediaMuxer` 在 instrumentation 测试里合成 H.264 MP4 | **技术可行，但属设备侧工程** | 纯平台 API、零新依赖；需 QA 执行并推到设备，不是 V1 UI 任务范围，且本轮不碰设备。 |
| 外部提供可解码 MP4+SRT 并提交 SHA-256 | **可行，需用户决定来源** | 与 `BASELINE-0.62.md`「外部编码器生成并记录哈希」口径一致。 |

### 3.4 ffmpeg 命令方案（仅方案，未执行）

```bash
# 1) 3 秒 1280x720 H.264 测试图；30fps；1.0-1.3s 处固定红色色块作为定点标记
ffmpeg -f lavfi -i "testsrc2=size=1280x720:rate=30:duration=3" \
  -vf "drawbox=x=80:y=80:w=320:h=180:color=red:t=fill:enable='between(t,1.0,1.3)'" \
  -c:v libx264 -preset ultrafast -pix_fmt yuv420p -g 30 -movflags +faststart \
  -y ol-v1-720p-3s.mp4

# 2) 外挂 SRT：ol-v1.srt（固定时间轴，字幕位于底部安全区）
#   1
#   00:00:01,000 --> 00:00:02,500
#   OpenLeaf V1 字幕安全区样例

# 3) 多音轨样例（覆盖「单/多音轨」场景；若嫌复杂可标为未覆盖，不要伪称覆盖）
#   ffmpeg -i ol-v1-720p-3s.mp4 -i a1.m4a -i a2.m4a \
#     -map 0:v -map 1:a -map 2:a -c:v copy -c:a aac -shortest -y ol-v1-2audio.mp4

# 4) 坏文件（解码失败态）：cp 后截断前若干字节/改扩展名，不需要编码器

# 5) 参考静帧（固定时间戳 t=1.15s）
ffmpeg -ss 1.15 -i ol-v1-720p-3s.mp4 -frames:v 1 -y still@1.15s.png

# 6) 登记哈希：新增独立清单，不覆盖 QA-1 的 MANIFEST.sha256
sha256sum ol-v1-720p-3s.mp4 ol-v1.srt > validation/fixtures/media/MANIFEST.v1-video.sha256
```

验收取帧口径：QA 在设备同一时间戳（如 1.15s）抓静帧与参考静帧比对；字幕遮挡区按白名单豁免，其余内容区 `differingPixels=0`；同时校验可视范围、有无裁切、字幕安全区。设备侧若不便跑 ffmpeg，参考帧可由 PC 侧生成后交给 QA。

### 3.5 夹具结论

**§5 视频像素门禁当前 BLOCKED**：缺可解码视频 + 外挂字幕 + 固定时间戳参考帧；仓库只有占位，本机无 ffmpeg，设备侧无证据。任务可达性、来源与错误呈现、无障碍、工程门禁可以先做/先验，但「相同时间戳静帧 + 字幕安全区 + 有无裁切」必须等夹具到位。

---

## 4. 风险与不做清单

### 4.1 实现时最容易踩的坑

1. **PlayerView controller 与自绘播控冲突**：视频页当前**没有**自绘 SeekBar/play（`seek`/`play` 只在 MSA:248 音频页创建）。V1 绝不能新增进度条或把 `setUseController(true)`（MSA:305）改掉，否则出现两条进度条。
2. **新字段残留**：统一面板改了 `videoTracks` 语义并新增 `videoPrepared`/`currentSubtitleName`，必须在 `stopVideo()` MSA:369 与 `startVideo()` MSA:303 一并清空；否则二次进入视频页残留旧字幕名/启用态。
3. **音轨索引与串台**：`updateVideoTracks()` MSA:330 的 `selectedVideoTrack` clamp 必须保留；面板内选轨后同步 `selectedVideoTrack` 再 `updateVideoTracks`；generation token（MSA:356/358 的逻辑）必须搬进新面板。
4. **字幕重绑媒体**：MSA:350 `setMediaItem` 会重置播放进度 —— 已记录基线，V1 不改、不承诺续播位置；测试需对该项标「已知基线」而非当回归 bug 误报。
5. **双 generation token**：面板 dismiss 后再开 SAF，`openSubtitlePicker()` MSA:342 的 `subtitleGeneration=videoGeneration` 不能漏；否则切视频后旧字幕结果串台。
6. **模式切换生命周期**：`task()` MSA:157、`returnToSources()` MSA:167、`startVideo()` MSA:271、`startAudio()` MSA:248 都先 `stopVideo()`；`onStop()` MSA:478 只 pause 不 release，`onStart()` MSA:477 不自动 play。V1 不改这些顺序，否则出现双播放器实例或回前台重复播。
7. **返回键语义**：`onBackPressed()` MSA:168 依赖 `videoOrigin!=null`；`stopVideo()` MSA:371 清空并恢复 UI。AlertDialog 优先收面板，符合 §2「面板打开时返回键先收面板」；不要给 Dialog 加误调 `leaveVideo()` 的取消监听。
8. **禁用态可达性**：单音轨时原按钮 disabled（MSA:328）。统一面板必须改成「prepared 即可点开、面板内解释单音轨原因」，否则违反 §3.5「没有可切换音轨时说明原因」。
9. **无障碍**：新按钮用 `Ui.button(c,label,onClick,desc)` 重载（`Ui.java:34`）补 desc；音轨/字幕项选中态用「✓」/文字而非纯颜色；触控目标 ≥48dp 由 `Ui.button`（`Ui.java:29-30`）保证；视频亮暗画面控制层依赖 PlayerView 自带遮罩，不要依赖画面配色。
10. **零新依赖**：用既有 `Ui.outline`/`Ui.dp`/`Ui.button` helper，不改主题色、不引库、不动 manifest/.so/DB/备份 schema。

### 4.2 明确不做（§3.5 + §4）

- 不新建 `VideoPlayerActivity`、不改 manifest（`AndroidManifest.xml:30` 仅 MediaSourceActivity）。
- 不改 `OpenLeafPlayer` 接口（`setMediaItem/play/pause/seekTo/trackLabels/selectTrack/setSubtitle/underlying` 全保持）、不改解码/Renderer/MediaCodec/AudioSink。
- 不改下载/授权逻辑：`downloadCurrentVideo()` MSA:382-431、`showDownloads()` MSA:432-469、`MediaDownloads` 均不碰。
- 不改前后台生命周期：`onStart/onStop/onBackPressed/onDestroy` 现有顺序保持（onStop 只 pause）。
- 不做倍速（虽 `OLP.setPlaybackSpeed` OLP:170-171 存在但视频页不调用）、防误触锁、新亮度/音量手势、在线字幕、投屏、画中画、长期续播历史、解码器变更。
- 不加强制横屏/全屏；不改 PlayerView `resizeMode`/`useController`。
- 不把下载状态写进 `videoStatus`（`downloadStatus` 与 `videoStatus` 保持分离）。
- 不改 DB/备份 schema、manifest、native `.so`、依赖块（零新依赖）。

---

## 5. 最终判断

**V1 能实现：能。** 全部 V1 hunk 都是 `MediaSourceActivity.java` 内的 UI 重排、文案与 UI 状态微调；不开新 Activity、不动 `OpenLeafPlayer` 接口、不碰解码/下载/生命周期。目标分支源码现状已逐行核实，边界清晰。

**V1 当前不能完整验收（部分 BLOCKED）。** 任务可达性、来源与错误呈现、无障碍、工程门禁可以先做/先验；但 §5 要求的「视频改容器比例，用相同时间戳的静帧、字幕安全区和有无裁切验收」缺三项硬前提：可解码视频、外挂字幕、固定时间戳参考帧。仓库只有明确标注的占位，本机无 ffmpeg，设备侧无夹具证据。

**需要用户做决定（三选一）：**
- (a) 提供/授权一个外部生成的可解码 MP4 + SRT，纳入 `validation/fixtures/media/` 并记录 SHA-256（按 §3.4 命令方案），之后按完整像素门禁验收；
- (b) 允许 QA 用设备侧 `MediaCodec`+`MediaMuxer` 合成夹具并推到设备，接受这是设备侧工程、不计入 V1 UI 改动；
- (c) 把视频像素门禁降级为「入口/状态门禁」（不抓静帧比对），接受验收范围缩小并显式标注「像素未验」。

在此之前，建议先落地 Hunk V1-A/B/C 的工程改动，但**不要对外声称 V1 已完成验收**。
