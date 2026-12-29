# OpenLeaf 0.71.0 优化方案与实施记录

更新：2026-12-04。版本：0.71.0 / versionCode 83。本轮在已经完成的 0.70 阅读与 EPUB 能力之上，落实音频页面生命周期和频谱数据有效期；继续使用现有播放器与 DSP 链。

## 选择依据

固定版本研究的完整上下文见 [0.70 优化研究](optimization-plan-070.md) 和 [APK 研究](apk-study-070.md)。本轮核查了 XY-Music-Mobile 固定提交 `52d9662aae8ad03a49eb15b2cf074ebdbe66e46e`：

- [player_ui_activity.dart](https://raw.githubusercontent.com/kaishui-server/XY-Music-Mobile/52d9662aae8ad03a49eb15b2cf074ebdbe66e46e/lib/src/player/player_ui_activity.dart) 提供可见状态的 acquire/release；该文件的刷新频率注释不单独证明消费者实际行为。
- [visualizer_source.dart](https://raw.githubusercontent.com/kaishui-server/XY-Music-Mobile/52d9662aae8ad03a49eb15b2cf074ebdbe66e46e/lib/src/player/visualizer_source.dart) 展示订阅启停、陈旧数据清零及 attack/release 平滑机制。
- 本轮只参考机制，自行编写 Java 实现，没有复制其源代码或素材，没有引入该项目依赖或录音权限。

对 OpenLeaf 的源码核查发现两个实际问题：音频页面隐藏后原有 1 秒 UI 回调仍循环；频谱采样不受页面可见性约束，停止输入后还可能显示旧数据。相较于替换音频引擎或重构整个播放服务，这两个问题边界清楚，可以保持现有播放行为并直接验收。

## 三种方案

| 方案 | 收益和影响 | 决定 |
|---|---|---|
| A：在现有链路中明确可见性、实际播放和数据有效期 | 停止隐藏页面的 UI/采样工作，保留后台播放、统计和睡眠截止；改动可用实际 PCM 与 Activity 生命周期验证 | 本轮实施 |
| B：先迁移为独立播放服务与统一会话 | 为通知控制、长期后台播放和多入口提供更清楚的职责；同时需要重新验证音频焦点、队列、存量状态和视频调用方 | 后续按实际需求单独立项 |
| C：替换播放器或引入双实例、跨曲混音 | 可拓展高级转场；增加解码、资源、焦点及设备兼容成本，无法直接解决当前页面刷新问题 | 当前不采用 |

## 已实施的契约

实现：[AudioPlayerActivity.java](../app/src/main/java/org/openleaf/reader/AudioPlayerActivity.java)、[OpenLeafPlayer.java](../app/src/main/java/org/openleaf/reader/OpenLeafPlayer.java)、[AudioProcessorChain.java](../app/src/main/java/org/openleaf/reader/AudioProcessorChain.java)、[AudioSpectrum.java](../app/src/main/java/org/openleaf/reader/core/AudioSpectrum.java)。

1. UI 回调仅在页面可见且实际播放时运行；开启可见频谱时为 100ms，否则为 1000ms。反复进入页面只有一条回调链。隐藏页面停止刷新与采样，播放器实例和播放位置继续前进。
2. 频谱默认不活跃，同时受用户开关、实际播放和页面可见性约束。暂停、seek、配置/flush/reset、切歌或离开页面使旧数据失效；样本时间达到 250ms 后返回零。刷新 UI 不会续期旧样本。
3. 音频线程使用预分配 2048 样本暂存区，每块进行有界发布；FFT 在消费者线程执行。代次检查拒绝失效块，避免重置后旧块重新出现。没有每样本锁、分配或音频线程 FFT。
4. 听音时长与 UI 回调分离，仅累计实际播放时间，隐藏时继续，暂停与缓冲区间排除。统计绑定播放器对应的原路径，切歌前结算；超过单条 300 秒时分块提交并保留余数，不写入阅读文字时长。
5. 睡眠截止独立于页面可见性和暂停状态。到点后取消播放意图，迟到的准备完成回调不会重新启动播放。
6. 播放意图与实际 isPlaying 分开保存。媒体暂停、永久失焦和耳机拔出在准备或缓冲时也取消意图；临时失焦仅恢复仍有效的原意图。首次 READY 不越过用户取消。统计段水位在同一 Activity 的播放器重建之间保持单调，避免同 URI 快速重播时事件键碰撞。

## 实际验收

- 核心测试两轮：每轮 AudioSpectrum 10、AudioDsp 9、AudioEq 6 项全部通过。回放：[run-audio-tests.sh](run-audio-tests.sh)。
- 基线 PCM 对照：独立临时 JVM Android/Media3 桩环境中，128 个 PCM16/float 配置、1920 个输入块输出逐字节一致；该结论不代替设备解码测试。
- 小米 74e7d510 的 [AudioLifecycleInstrumentation.java](../app/src/debug/java/org/openleaf/reader/AudioLifecycleInstrumentation.java) 通过。自建 90 秒 WAV 实际解码 70560 帧；隐藏 1800ms 播放继续且 UI 回调和采样均不增加；暂停 1800ms 没计入听音时长；seek 后重新采样、三次真实 stop/start 与单回调链通过。
- 实际统计库核对：注入 361234ms 延迟标记后旧曲增加 361 秒，新曲实际增加 3 秒，未写 reading_time。长时间等待的边界通过注入时钟标记测试，不声称实际等待了 361 秒。
- 隐藏且暂停时的分钟睡眠截止、音频焦点恢复抑制、缓冲播放意图取消和迟到 READY 抑制通过；截止时间在测试中加速。测试恢复原偏好，只清理自建文件、活动与数据库键。

- 独立审查发现的两项 P2（同 URI 快速重播段标记碰撞、准备/缓冲时暂停意图失效）已修复并复核关闭。最终真机回归另通过五组受控真实 BUFFERING/首次 READY 场景，媒体暂停走 framework MediaController，焦点和拔耳机走模拟回调；同一 Activity 内三次同 URI 重建在实际统计库增加 9 秒、3 条事件。计时标记与水位采用注入，不声称跨进程或重启后的全局唯一性。

以上验证没有测量整机电量、长期 CPU 占用或 Android 帧率，不将工作计数停止直接换算成省电百分比。旧 0.70 的阅读验收保持其原记录，本轮未把整套历史格式测试重新运行。

## 后续优先级

| 优先级 | 项目 | 先证明什么，再决定实现 |
|---|---|---|
| P1 | EPUB 迟到字体与图片的布局验收 | 用受控延迟字体证明完成时间超过 4 秒且晚于 pageReady，比较同一 CFI、正文与页脚页数；当前审查只发现条件性缺口，没有已复现故障。若不复现，不增加持续布局监听器。 |
| P1 | 音频旁路能力说明 | 用设备实际解码/处理路径核对“频谱可用”和“可听 DSP 生效”，确认具体反例后统一文案与状态。 |
| P2 | 播放会话职责整理 | 出现通知/多入口/长期后台需求后，再把焦点、队列、睡眠和统计从 Activity 迁移为独立会话，保留现有状态兼容。 |
| P2 | 阅读位置模型演进 | 基于既有 CFI 增加资源路径、定位版本和短文本上下文；使用真实失效样本，不先迁移数据库。 |
| P3 | 新引擎、固定版式与私有 EPUB 扩展 | 先建立不能局部解决的标准兼容样本；未知 duokan 私有属性不按名称猜测实现。 |

不增加长期 ResizeObserver 自动恢复旧 CFI，以免资源变化时抢走用户已经翻到的位置；若后续确需完成收尾，必须受页面代次与用户导航序号保护。
