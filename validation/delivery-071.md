# OpenLeaf 0.71.0 交付与验证记录

日期：2026-12-04。版本：0.71.0，versionCode 83。最低 Android 8.0（API 26）。

## 本轮完成

- 音频页面的周期 UI 更新受页面可见性和实际播放状态控制：可见频谱每 100ms，普通播放每 1000ms；离开页面后停止 UI 回调与频谱采样，原播放器继续播放。
- 频谱默认不活跃，同时受用户开关、实际播放和页面可见性门控。暂停、seek、切歌、配置、flush/reset 或离开页面后旧样本失效；样本时间达到 250ms 返回零，UI 刷新不会续期。
- 音频线程使用预分配暂存区和有界块发布；FFT 在消费者线程执行。重置代次拒绝旧块，不引入逐样本锁、逐样本分配或音频线程 FFT。
- 听音统计与 UI 更新分离，隐藏播放继续累计，暂停与缓冲区间排除；统计绑定原曲路径，切歌前结算，单条超过 300 秒时分块提交并保留余数。
- 分钟睡眠截止独立于页面可见性及暂停状态；到点取消播放意图，迟到的准备完成回调不会重新播放。
- 暂停意图统一用于媒体控制、永久失焦和耳机拔出；准备中或缓冲时也能取消播放。临时失焦只在原播放意图仍有效时恢复；同一 Activity 内快速重播使用单调递增的统计段标记。

研究依据、三种方案和后续优先级见 [优化方案](optimization-plan-071.md)。本轮参考固定版本 XY-Music-Mobile 的可见性订阅及数据有效期机制，自行编写 Java 实现，没有复制其代码或素材，没有新增播放器依赖或录音权限。

## 已执行验证

| 范围 | 实际结果 |
|---|---|
| 音频 JVM 回放入口 | `bash validation/run-audio-tests.sh` 两轮通过；每轮 AudioSpectrum 10、AudioDsp 9、AudioEq 6 项，共 50 项检查 |
| PCM 基线对照 | 临时 JVM Android/Media3 桩环境中，128 个 PCM16/float 配置、1920 个输入块输出逐字节一致；不代替设备解码测试 |
| 小米 74e7d510 实际解码 | 自建 90 秒 WAV，实际处理 70560 帧；AudioLifecycleInstrumentation 通过 |
| 隐藏与返回 | 最终回归隐藏 1801ms，播放和听音累计继续，UI 回调和采样不增加；三次真实 stop/start 保持同一播放器且仅一条回调链 |
| 暂停与 seek | 暂停 1800ms 不计入听音时长；seek 清除旧频谱并重新采样 |
| 统计归属与长区间 | 注入 361234ms 标记后旧曲计入 361 秒，新曲实际计入 3 秒；未写 reading_time；长区间使用注入标记，未实际等待 361 秒 |
| 睡眠边界 | 隐藏且暂停、焦点恢复抑制、缓冲播放意图取消、迟到 READY 抑制通过；测试加速截止时间 |
| 准备与缓冲边界 | 五组受控真实 BUFFERING/首次 READY 场景通过；媒体暂停使用 framework MediaController，焦点与拔耳机通过既有回调模拟；手动取消后 GAIN 不恢复，有效临时失焦可恢复 |
| 同 URI 快速重播 | 同一 Activity 内三次真实播放器重建，实际统计库增加 9 秒和 3 条事件；测试注入未来水位及 3234ms 计时标记，避免同毫秒统计段碰撞 |
| 普通 APK | 最终修复后的离线普通构建通过；包名 org.openleaf.reader，0.71.0 / 83，APK Signature Scheme v2 验签通过 |
| 独立审查 | 两项 P2 已修复并静态复核关闭：快速同 URI 重播的段标记碰撞，以及准备/缓冲时暂停不能取消播放意图；随后最终真机回归通过 |
| 源码独立构建 | 698 个成员（608 个基线成员与 90 个新增成员）通过 CRC、精确文件名、安全检查及源码/归档/解压三方 SHA-256 核对；干净解压目录离线构建 exit 0，BUILD SUCCESSFUL in 45s，37 个任务全部执行。96 个遗漏候选逐内容确认为 CFI 测试生成物，不属于构建输入 |

设备测试使用独立包名 `org.openleaf.reader.localreaderqa`，恢复原偏好，只清理自建文件、活动与数据库键。普通包名为 `org.openleaf.reader`。旧 0.70 阅读验收见 [0.70 记录](delivery-070.md)，本轮没有重新运行全部历史格式测试。

## 构建与回放

- 源码根目录使用 JDK 17、Android SDK 36 与 Gradle 8.13；本地 JAR 依赖随源码提供。普通构建：`gradle :app:assembleDebug -Pandroid.overridePathCheck=true`；QA 构建另加 `-PlocalReaderQa`。
- 音频核心回放：`bash validation/run-audio-tests.sh`。
- QA 安装后执行：`adb shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.AudioLifecycleInstrumentation`。
- 普通 APK 属于 debug 构建。签名一致性只能证明与本地已核对版本的证书一致，不能保证覆盖其他来源或签名的既有安装。

## 产物与边界

- 普通 APK SHA-256：`e5852acf4223525ff22ab51314d82bbb094ce2578cd55e41a8c690c15db460ea`（8,227,879 字节）。
- 最终 QA APK SHA-256：`6a769d2fee6685775b99d4090a2f4ef8b606372e54b07cf267e27b5746ad3fd5`（8,227,883 字节，独立包名）。
- 签名证书 SHA-256：`a8fabc3217fb80105381d671c3c9e970769704d223f5b1dd3b35e2089bd00aac`（Android Debug，与此前本地 0.70 已核对证书一致）。
- 最终音频真机回归日志 SHA-256：`94387bdad27944128ecf32909963cc23a7c88bd69f64cbf00a5b0f0e2644bff7`。
- 独立源码构建产出的 APK 为 `org.openleaf.reader` / 0.71.0 / 83，8,227,879 字节，SHA-256 `0d0f608bca9fdd23cafde885f84764d7f3be45b22d26bcc35789a0537b7bcf1f`。它与交付 APK 的哈希不同，已定位到 classes4.dex 中 D8 的类校验元数据及相关偏移；本次证明源码可独立构建，不宣称 APK 可逐字节重现或仅凭哈希差异分析证明语义相同。
- 最终封存只更新本记录与变更台账；其余归档成员必须与独立构建所用成员清单逐字节一致。
- 未测量整机电量、长期 CPU 占用或 Android 帧率，不把工作计数停止换算成省电百分比。
- EPUB 迟到资源布局、本地音频旁路能力说明和播放会话整理属于后续路线。本轮没有以未复现的条件性缺口为由修改 EPUB。
