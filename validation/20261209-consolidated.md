# OpenLeaf 统一验收记录 · 2026-12-09

## 书库、阅读和媒体

- B1–B4：首页顶部保留搜索和「管理」。批量选择、列表／网格切换和书库操作由管理弹层提供。移除标语，提高藏书计数对比度。读取中显示独立说明卡，成功读到空库后显示导入引导，读取失败可重试。
- vivo V2185A（Android API 32）的隔离验收包通过管理菜单、列表切换和延迟读取验证。测试短暂占用生产书库工作线程，确认引导卡出现，释放后消失。非致命原生异常和队列满载分别返回错误。保存的 RN 活动状态为 2,176 字节。
- USB 真机的原故障日志指向应用退到后台时的 TransactionTooLargeException。修复后，同一注入用例的状态从 1,052,452 降至 2,228 字节，三次前后台切换均正常。Android 重建界面时会重新渲染，临时输入和滚动位置可能重置。
- EPUB 捕获进度时使用可见字符和偏移。EPUB 与书库原生共 6 项回归通过，覆盖下一页进度、重开和按书隔离。批量导入 52 项通过。
- 本地媒体以两首 WAV 验证目录导入、同目录封面、标题编辑和队列定位高亮。素笺、暖笺、护眼青、墨夜四套主题通过设备截图背景像素区分验证。

## 导入对照

在同一 V2185A 上按旧、新、新、旧顺序交错运行。每版 12 次，每次从包含 64 本未存 SHA-256 的新建测试书库开始。旧书是约 60.4 MB 的合成 UTF-8 TXT。计时覆盖准备旧库和首次添加文件，新增 TXT 的文件长度与旧书不同。旧版中位数 213.901 ms（204.591–251.142 ms），新版 6.383 ms（5.026–15.057 ms）。该数据只代表此夹具及这条导入路径。相同长度候选的内容去重由独立回归覆盖。

## 音频播放控制区

`AudioPlayerActivity.buildUi()` 将随机与循环移到主播控上方，使用 72dp 实心播放按钮与 48dp 上一首／下一首触控区，把歌词、队列、音效排成图标工具行。`updateModeLabels()` 按当前模式刷新主题色与无障碍状态，随机图标原生绘制以适配缺少对应字形的设备。`updateQueueButtonLabel()` 更新队列数量并刷新原播放状态。八个控件继续绑定原动作，睡眠和添加音频各有一个入口位于播放器的更多菜单。设备播放生命周期回归通过。已保存的播控截图为横屏，未作为约 500dp 竖屏无溢出的验收依据。

关键代码节选：

```java
// buildUi()
shuffleView = controlIcon("", "随机播放", this::toggleShuffle);
repeatView = controlIcon("↻", "循环播放", this::toggleRepeat);
previousButton = controlIcon("⏮", "上一首", this::previous);
playButton = iconButton("▶", "播放", this::togglePlay);
nextButton = controlIcon("⏭", "下一首", this::next);
addTool(quickRow, "♩", "歌词", this::openLyricsPanel);
queueLabel = addTool(quickRow, "≡", "队列", this::openQueuePanel);
addTool(quickRow, "≋", "音效", this::openSoundPanel);

// updateModeLabels()
int inactive = Ui.color(this, UiTokens.Role.SECONDARY);
int active = Ui.color(this, UiTokens.Role.ACCENT);
boolean repeating = repeat != Repeat.NONE;
shuffleView.setForeground(new ShuffleIcon(Ui.dp(this, 22), shuffled ? active : inactive));
shuffleView.setContentDescription("随机播放：" + (shuffled ? "开" : "关"));
repeatView.setText(repeat == Repeat.ONE ? "↻¹" : "↻");
repeatView.setTextColor(repeating ? active : inactive);
repeatView.setContentDescription("循环播放：" + (repeat == Repeat.ONE ? "单曲" : repeating ? "全部" : "关"));

// updateQueueButtonLabel()
if (queueLabel != null) queueLabel.setText("队列 · " + queue.size());
updatePlaybackStatus();
```

| 旧标签或描述 | 新标签或描述 |
| --- | --- |
| 随机：关／开（可见文字） | 随机图标；无障碍描述为「随机播放：关／开」 |
| 循环：关／单曲／全部（可见文字） | 循环图标，单曲附上标 1；无障碍描述为「循环播放：关／单曲／全部」 |
| 队列 · 数量（按钮文字），描述「队列」 | 队列 · 数量（图标下方），描述「队列」 |
| 歌词、音效 | 图标下方仍为「歌词」「音效」，保留对应描述 |
| 上一首、播放／暂停／重试播放、下一首 | 图标按钮保留原描述 |
| 主区「＋ 添加音频」，描述「添加本地音频文件」 | 更多菜单原有「添加音频 / 下一首播放」，描述「添加音频文件」 |
| 主区「睡眠：关」或剩余时间 | 更多菜单原有「睡眠定时」状态，描述「切换睡眠定时」 |
| 播放进度、实时频谱 | 原描述保留 |

## 构建与归档

- 主源码和交付文档指定的源码副本运行同一 Gradle 命令 `./gradlew :app:compileDebugJavaWithJavac :app:compileDebugAndroidTestJavaWithJavac -PlocalReaderQa --no-daemon --console=plain`。应用与仪器测试两项均成功，两个目录的整体结果分别为 `BUILD SUCCESSFUL in 11s` 和 `BUILD SUCCESSFUL in 17s`。两份 `AudioPlayerActivity.java` 字节一致。
- RN 测试 11/11，TypeScript 检查通过。隔离验收 APK 的 RN bundle 与主源码生成物一致，APK SHA-256 与设备上安装的包一致。包名为 `org.openleaf.reader.localreaderqa`，版本为 0.71.0（83），与正式应用数据隔离。
- 交付 `openleaf-consolidated-source-20261209.zip` 和 `openleaf-consolidated-qa-20261209.apk`，摘要见 `openleaf-consolidated-20261209.sha256`。较早的来源 ZIP 保留。
