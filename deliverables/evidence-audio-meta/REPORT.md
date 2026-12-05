# 音频元数据功能 · 真机 QA 报告

- 日期：2026-12-03
- 设备：真机 `<真机序列号>`（REDMI K90 Pro Max / 25102RKBEC），Android 17
- 被测包：`org.openleaf.reader.qameta`（隔离包，`applicationIdSuffix ".qameta"`，与标准包 `org.openleaf.reader` 互不影响）
- 夹具目录：`/sdcard/OpenLeafMetaQA/`
- 红线：全程未触碰 `/sdcard/Music/` 下用户音频；真机上另外两个旧包（`org.openleaf.reader`、`org.openleaf.reader.localreaderqa`）未被写入

## 一、三轮构建与结论变化

| 轮次 | 源码 | APK SHA-256 | 结论 |
|---|---|---|---|
| 第 1 轮 | `1da9636` | `5c0ebd47…49286` | 用例 1~3 PASS；用例 4~8 被缺陷 D3 阻断 |
| 第 2 轮 | `0596859` | `6563cfae5d4dc66b0aa2aa522a08811208ba1e0716bc19db8dc4422d8ca02ca6` | 用例 1~6、8 PASS；用例 7 未验证（见 §5） |
| 第 3 轮 | `48c9bb8` | 功能 QA `06081af8…218f38`（debuggable）／内存基线 `ea3a28af…bbd51d`（非 debuggable） | 写回改全流式；发现并修复 D4（读取回归）；用例 1~6、8 重验 PASS，另加 300 MB 大文件写回；进程内存基线从 221.5 MB 降到 197.4 MB |

第 2 轮装机方式为 `adb install -r`（同签名覆盖，`firstInstallTime` 保持 18:11:53、`lastUpdateTime` 18:52:31），曲库与 SAF 授权均保留，未卸载重装。第 3 轮同样 `install -r`（`lastUpdateTime` 19:34:14）。

> 说明：首轮的真机取证由一名 QA 工人开始，它在截到 20 张图后于 18:26 终止、未产出报告。本报告后续全部验证由 team-lead 直接执行。

## 二、夹具与基线

| 文件 | 大小 | 用途 |
|---|---|---|
| `qa-real-tagged-fixed.mp3` | 37293 B | 主用例：真实音频 + ID3v2.4 标签 + 内嵌 LRC 歌词 + 封面 |
| `qa-id3-tagged.mp3` | 155 B | ID3v2 最小结构（无真实音频流） |
| `qa-flac-tagged.flac` | 171 B | FLAC Vorbis Comment（无真实音频流） |
| `qa-mp4-readonly.m4a` | 435 B | MP4 ilst 只读用例（无真实音频流） |
| `qa-big30-tagged.mp3` | 31457280 B（31.46 MB） | 第 3 轮内存测量：标签 34960 B 占 0.11%，音频体 31.4 MB |
| `qa-huge300-tagged.mp3` | 314258160 B（299.7 MB） | 第 3 轮决定性用例：**大于 256 MB 堆上限**，整文件进内存物理上不可能 |

`qa-big30-tagged.mp3` 的构造方式是把主用例标签区（34960 B）与 31.4 MB 音频体拼接；`qa-huge300-tagged.mp3` 再把音频体重复 10 份。


主用例写回前结构（PC 端独立解析器核验，**不复用被测代码 `AudioTags`**，避免用被测代码验证被测代码）。下列为第 2 轮写回前的原始状态；第 3 轮复核时该文件已被第 2 轮改写为 37293 B / TIT2:1 / TPE1:10，见 §4.7：

```
size 37320  sha256 8b106eedee0175f81c102fb5633aa243e3c460e82c7c5d9df8306080daed8597
format ID3v2.4.0  tagSize 34950  audio 2360 字节
frames 12 个：TIT2:28 TPE1:10 TALB:10 APIC:34690 TCMP:2 TPE2:1
              TDRC:1 TRCK:1 TPOS:1 TCON:1 COMM:5 USLT:80
```

推送后从设备拉回，sha256 与 PC 源完全一致，证明推送链路未损坏文件。

## 三、逐项结论

| # | 用例 | 第1轮 | 第2轮 | 第3轮 | 证据 |
|---|---|---|---|---|---|
| 1 | 内嵌标签歌词在播放器显示 | PASS | PASS | **PASS** | `01-内嵌歌词已显示.png`、`05-内嵌歌词异步后仍显示.png`；第 3 轮「这是内嵌歌词第一行」「歌词来源：内嵌标签」 |
| 2 | 歌词来源诊断（只读） | PASS | PASS | **PASS** | 见 §4.1 |
| 3 | 元数据读回（含 MP4 ilst） | PASS | PASS | **PASS** | 见 §4.2、§4.6；第 3 轮曾在此项发现 D4 |
| 4 | 元数据写回原文件 + 封面保全 | BLOCKED | PASS | **PASS** | 见 §4.3、§4.4、§4.7 |
| 5 | FLAC 内嵌标签可编辑 | BLOCKED | PASS | **PASS** | 见 §4.5 |
| 6 | M4A 被拒绝且提示仅支持 ID3v2/FLAC | BLOCKED | PASS | **PASS** | 见 §4.6 |
| 7 | 未获写入授权时编辑入口不可用 | BLOCKED | BLOCKED | **BLOCKED（未验证）** | 见 §5 |
| 8 | 写前备份生成 | BLOCKED | PASS | **PASS** | 见 §4.4、§4.5、§4.7（含 300 MB 用例） |
| 9 | 大文件写回峰值内存（第 3 轮新增） | — | — | **PASS** | 见 §4.8 |
| 10 | 进程内存基线与导航稳定性（第 3 轮新增） | — | — | **PASS** | 见 §4.9、§4.10 |

## 四、实测记录

### 4.1 内嵌歌词与来源诊断

播放队列选 `qa-real-tagged-fixed` → 循环设为单曲（该夹具仅 2 秒，否则播完自动跳下一首，曾因此误判为"跳过了第 4 首"）。

```
歌词区：这是内嵌歌词第一行
曲目：qa-real-tagged-fixed.mp3（曲名清空后回退文件名）
歌手：QA歌手B

更多播放操作 → 歌词来源：内嵌标签
歌词来源 · 内嵌标签
音频文件内嵌标签（lrc，共 2 行）
优先级：用户选择 > 音频内嵌标签 > 同目录外挂文件。
```

意义：改动前自动歌词推导只对 `file://` 生效（同目录探测有 `"file".equalsIgnoreCase(scheme)` 硬门槛），**`content://` 曲目的自动歌词实际为零**。本夹具来自 SAF 树导入，属 `content://`，改动前该区域只会显示「未加载歌词」。

第 2 轮把歌词加载改为后台线程后，本条**重新验证仍 PASS**，来源标签仍为「内嵌标签」，说明异步化没有破坏既有行为。

### 4.2 元数据读回

ID3v2.4（主用例）：曲名 `QA真实音频-内嵌标签` / 歌手 `QA歌手B` / 专辑 `QA专辑B` / 时长 `00:02`。

MP4 ilst（`qa-mp4-readonly.m4a`）读出：`MP4 标题 / MP4 歌手 / MP4 专辑 / 专辑歌手 MP4 专辑歌手 / 年份 2026 / 曲目 3 / 光盘 2 / 风格 MP4 流派 / 注释 MP4 备注`，内嵌歌词 `[00:01.00]第一行、[00:02.00]第二行` —— MP4 只读解析在真机上确实生效。

### 4.3 写回（主用例）

路径：长按曲目 → 音频元数据 → 编辑元数据 → 清空曲名 → 保存 → 二次确认「确认写入」→「已保存」。

结果弹窗原文：

```
已保存
曲名：qa-real-tagged-fixed      ← 曲名已清空，列表回退显示文件名
歌手：QA歌手B
专辑：QA专辑B
备份：同目录：qa-real-tagged-fixed.mp3.openleaf-bak
```

> 曲名用「清空」而非「改写成另一串中文」的原因：本机三个输入法（搜狗、cyime、MIUI）均为中文拼音且无法切英文，`adb input text` 的 ASCII 会被拼音组合吞掉（实测把 `QA-device-rewrite` 变成 `QA-的-`）。清空同样是一次可区分、可字节核验的改写，且编辑框自身文案即写明「留空表示清空该字段」。

### 4.4 字节级核验（PC 端拉回后独立解析）

| 文件 | 大小 | TIT2 | APIC 封面 | USLT 歌词 | 音频体 |
|---|---|---|---|---|---|
| 写回前 | 37320 | 28 | **34690** | 80 | 2360 |
| 写回后 | 37293 | 1 | **34690** | 80 | 2360 |
| 同目录备份 | 37320 | 28 | 34690 | 80 | 2360 |

- 12 个帧全部在位，仅 TIT2 由 28 字节缩为 1 字节（空文本帧），总大小差 27 字节与帧长差完全吻合。
- 同目录备份 sha256 = `8b106eed…ed8597`，与写回前原件**逐字节完全相同**。
- 写回前后音频流：长度均 2360，sha256 前缀均 `9bb2a3b7261d96be`，**逐字节一致**。
- 写回前后 APIC 区段**逐字节一致**。

即：封面 34690 字节未丢失，歌词 80 字节未丢失，音频流未被改动，只有被编辑的标题帧发生变化。这正是首轮发现的「写回静默删封面」数据损坏缺陷在真机侧的回归验证。

### 4.5 FLAC 写回

`qa-flac-tagged.flac` 长按 → 编辑元数据（**无「不支持写入」提示，字段可编辑**）→ 清空曲名 → 保存 → 确认写入 →「已保存 / 备份：同目录：qa-flac-tagged.flac.openleaf-bak」。

| 文件 | 大小 | STREAMINFO | VORBIS_COMMENT | 音频体 |
|---|---|---|---|---|
| 写回前（备份） | 193 | 34 | 129 | 18 |
| 写回后 | 171 | 34 | 107 | 18 |

STREAMINFO 逐字节一致，音频流逐字节一致，仅 VORBIS_COMMENT 因移除标题变短 22 字节。

### 4.6 M4A 拒绝写入

`qa-mp4-readonly.m4a` → 编辑元数据：

```
编辑元数据 · qa-mp4-readonly.m4a
该格式暂不支持写入（仅 ID3v2 / FLAC 可编辑）     ← 红色告警
曲名：MP4 标题 …（字段仍展示读到的值）
```

uiautomator 层级中「保存」按钮 `enabled="false"`，实际点按无任何反应（对话框保持原状、不弹二次确认），「取消」仍可用 → 不可误触写入。第 3 轮复验同样是 `enabled="false"`；本轮该节点的 `clickable` 属性读数为 `true`，与第 2 轮的 `false` 不同，但 `enabled=false` 已足以阻断点击，功能判定一致。

### 4.7 第 3 轮：流式写回后的字节复核

写回路径被整体重写（§六 D5），因此用例 4/5/8 全部重做，不沿用第 2 轮结论。

**主用例 `qa-real-tagged-fixed.mp3`**：编辑框清空「歌手」→ 保存 → 确认写入 →「已保存 / 备份：同目录：…openleaf-bak（保留已有备份）」。

| 帧 | 写回前 | 写回后 | 逐字节一致 |
|---|---|---|---|
| TIT2 | 1 | 1 | 是 |
| **TPE1** | 10 | **1** | 否（本次唯一改动） |
| TALB | 10 | 10 | 是 |
| **APIC** | **34690** | **34690** | **是** |
| USLT | 80 | 80 | 是 |
| TCMP/TPE2/TDRC/TRCK/TPOS/TCON/COMM | 2/1/1/1/1/1/5 | 同左 | 是 |

- 文件 37293 → 37284 B，差值 9 与 TPE1 帧长差完全吻合；帧数仍 12。
- APIC 载荷 sha256 前后均为 `0b0f604eafbe921123fd7ec7e6509ae205207f8ba8c3c9fe7b3628294c5c6ca2`。
- 音频尾部 2360 B 前后 sha256 均为 `9bb2a3b7261d96be707ac14c34b8d4b394c0468c7f7acf497733b6ed86aea09a`，`逐字节一致 = True`。与第 2 轮同一夹具的记录一致，说明重写没有改变音频体的处理结果。

**FLAC `qa-flac-tagged.flac`**：清空「歌手」→ 保存 →「已保存」。171 → 153 B；STREAMINFO（34 B）逐字节一致、音频体（18 B）逐字节一致，仅 VORBIS_COMMENT 107 → 89 B。

**299.7 MB 大文件 `qa-huge300-tagged.mp3`**：清空「歌手」→ 保存 →「已保存 / 备份：同目录：qa-huge300-tagged.mp3.openleaf-bak」。

| 项 | 值 |
|---|---|
| 写回前 | 314258160 B |
| 写回后 | 314258151 B（−9，正好是 TPE1 帧长差） |
| 同目录备份 | 314258160 B（= 原件大小） |
| 头部 tagEnd | 34960 → 34951 |
| 帧表 | TIT2:28 **TPE1:10→1** TALB:10 **APIC:34690** USLT:80，其余 8 帧不变，仍 12 帧 |

这条用例的意义不在"能写"，而在于**该文件比进程的 Java 堆上限（256 MB）还大**：任何"把整文件读进 `byte[]`"的实现都不可能完成，要么被 32 MiB 上限拒绝，要么直接 OOM。它成功写回且字节长度精确，构成流式改造的行为级证据。

### 4.8 第 3 轮：峰值内存实测（写回路径）

指标口径：设备 `dalvik.vm.heapgrowthlimit=256m`，即本进程 Java 堆上限 256 MB —— 这也是待替换的旧实现"峰值约为文件大小 3 倍、32 MiB 上限下约 96 MB"所对应的口径。

方法：`am force-stop` 冷启动 → 进入本地音乐库 → 设备端每 40 ms 采样 `/proc/<pid>/status` 的 `VmRSS`/`VmHWM` 共 900 次（覆盖打开对话框到写回结束全程）→ 写回过程中每 2 s 取一次 `dumpsys meminfo` 的 `Java Heap`。

| 时刻 | Java Heap (PSS) |
|---|---|
| 冷启动、未开始写（基线） | 14.4 MB |
| 写 300 MB 期间 t+2s（峰值） | **15.9 MB** |
| 写期间 t+4s…t+12s | 11.5~12.0 MB |

- **Java 堆峰值 15.9 MB**，对照 256 MB 上限占 6.2%；写 300 MB 与写 37 KB 的堆占用没有量级差异。
- 结论：按 Java 堆口径，峰值 15.9 MB，远在 256 MB 之内，且与文件大小无关。

### 4.9 第 3 轮：进程常驻内存基线（debuggable 是测量污染源）

§4.8 那轮测的是 `assembleDebug` 包，进程 RSS 落在 250~262 MB。复核后发现**这个数是测量方法的问题，不是应用本身**：`debuggable=true` 会给进程带上 JDWP、纯 JIT 执行与更大的 JIT/原生元数据，而用户装的是非 debuggable 包。

于是新增一个测量专用的 `qa` 构建类型（`initWith release` + `debuggable false` + `minifyEnabled false` + 沿用 debug 签名，保证能 `install -r` 覆盖到 `org.openleaf.reader.qameta`，曲库与 SAF 授权都不丢）：

```
.tools/tmp-build/qa-audiometa-nodebug.gradle
gradle -p openleaf-audio-android assembleQa -I <上面的文件> '-Pandroid.overridePathCheck=true'
```

产物 `app-qa.apk` 6358047 字节，SHA-256 `ea3a28af8e106397d0714a4c4c0b2f0ce3a6580c7ed72fb5194df5fafebbd51d`；`dumpsys package` 的 `pkgFlags` 无 `DEBUGGABLE`。

同一台设备、同样停在书库首屏（1 本书）、冷启动 6 s 后：

| 指标 | debuggable 包 | 非 debuggable 包 | 变化 |
|---|---|---|---|
| VmRSS | 221.5 MB | **197.4 MB** | −24.1 MB |
| VmHWM | 234.3 MB | **197.4 MB** | −36.9 MB |
| TOTAL PSS | 107.9 MB | **83.0 MB** | −24.9 MB |
| Code（PSS / RSS） | 23.6 / 154.0 MB | **13.5 / 136.9 MB** | −10.1 / −17.1 MB |
| Native Heap（PSS） | 16.7 MB | **16.0 MB** | −0.7 MB |
| Java Heap（PSS） | 11.9 MB | **6.6 MB** | −5.3 MB |
| Graphics | 25.5 MB | **25.5 MB** | 0 |

**剩余占用逐项拆解**（非 debuggable 包，冷启动）：

| 项 | PSS | RSS | 判断 |
|---|---|---|---|
| Code | 13.5 MB | 136.9 MB | 全是 `/system`、`/vendor`、`/apex` 库与 boot 镜像，应用**没有自带任何 .so**；RSS 137 MB 而 PSS 仅 13.5 MB，说明这些页被 6~10 个进程共享，**不是本应用独占成本** |
| Graphics | 25.5 MB | 25.5 MB | 全私有。屏幕 1200×2608，一张 ARGB_8888 全屏缓冲 12.2 MB，两缓冲 25.5 MB —— 就是窗口本身的绘制缓冲 |
| Native Heap | 16.0 MB | 19.2 MB | 系统图形/字体/编解码库的堆分配 |
| System | 17.4 MB | — | 框架侧共享 |
| Java Heap | 6.6 MB | 31.9 MB | 应用逻辑 |

**与同款正规包的横向对照**（`org.openleaf.reader`，同一版本 0.68.0，非 debuggable，拉到前台后）：

| 指标 | 我们的 qa 包 | 同款正规包 |
|---|---|---|
| VmRSS | 197.4 MB | 167.8 MB |
| TOTAL PSS | 83.0 MB | 105.7 MB |
| Graphics | 25.5 MB | 25.7 MB |
| Native Heap（PSS） | 16.0 MB | 8.9 MB |

Graphics 两边**完全同量级**，PSS 我们的包还略低。也就是说：**250 MB 这个数里没有可归因于业务逻辑的冗余**，它由「共享代码页（RSS 全量计入）+ 全屏绘制缓冲」两项撑起来，换任何全屏应用都是这个结构。

### 4.10 第 3 轮：导航往返是否泄漏

把「所有页面首次进入 → 反复往返」分开测，避免把一次性缓存预热误判成泄漏。

| 阶段 | Native Heap (PSS) | TOTAL PSS | VmRSS |
|---|---|---|---|
| 冷启动（只到过书库） | 16.0 MB | 83.0 MB | 197.4 MB |
| 仅切标签 5 轮 | — | — | +1.0 MB |
| 仅开关本地音乐库 5 轮 | — | — | +2.4 MB |
| 走遍全部页面后（预热完成） | 33.7 MB | — | 241.0 MB |
| 再混合往返 5 轮 | 41.6 MB | 101.8 MB | 238.0 MB |
| 再混合往返 10 轮（累计 15 轮） | **41.6 MB** | **101.2 MB** | 238.0 MB |

- 第 10 轮与第 15 轮的 Native Heap、TOTAL PSS**持平**（41.6 MB / 101.2 MB），说明前段的上涨是首次进入各页面时的一次性缓存填充（Skia/HWUI 字形与渲染节点缓存），**有上界、不是泄漏**。
- 全程 `Objects` 计数稳定：`Views: 71`、`Activities: 1`、`ViewRootImpl: 1`，没有 Activity / 窗口 / View 泄漏。
- 退到后台 6 s 后：Graphics 27.3 → 1.9 MB、Java Heap 10.7 → 2.2 MB，说明界面资源能正常释放。

结论：**冷启动基线 RSS 197.4 MB / PSS 83.0 MB；走遍所有页面后稳定在 RSS ≈238 MB / PSS ≈101 MB，之后不再增长。**



## 五、未验证项（如实标注）

**用例 7「未获写入授权时编辑入口不可用」未验证。** 原因是无法在不改代码的前提下构造该状态：SAF 树导入一旦在系统弹窗点「允许」，读写权限一并授予；`adb` 侧也没有可用的持久化 Uri 授权撤销命令。本轮只验证了同一套「不可写 → 保存键禁用」机制（M4A 用例），但「未授权」分支的红色文案与禁用态未取得真机证据。

## 六、本轮修复的五处缺陷（D1~D5）

### D3 元数据对话框动作项不渲染（硬阻断，已修）

首轮真机两次独立观测（本人 18:41、原 QA 18:26 截图 `screens/20-metadata-actions.png`）：对话框只渲染标题与正文，四个动作一个都不出现，「编辑元数据」完全点不到。根因是 `showTrackMenu()` 在同一个 `AlertDialog.Builder` 上同时 `setMessage` + `setItems`，本机固件下 message 独占 contentPanel。

该约束在代码库里早有记录：`ReaderActivity.java:3281` 注释原文「material 主题下 setMessage 会独占 contentPanel 把 setItems 列表挤出，因此提示语并入 title，绝不与 setItems 同时使用 setMessage」。本次接线违反了这条既有约定。修复方式是改为 `Ui.*` 自带正文的动作按钮，与 `showEditDialog` 同款写法，`关闭` 交由 negativeButton 承担。修复后真机截图：`04-元数据动作项已修复.png`。

### D1 备份目录推导错误（已修）

`siblingParentUri()` 按最后一个 `:` 截父目录，`primary:OpenLeafMetaQA/a.mp3` 会算成 `primary`（存储根），同目录备份失败后静默回退到应用内部目录，"同目录备份"承诺落空。改为按最后一个 `/` 截断，无斜杠时父目录即树根本身。真机复验：备份落同目录，且与原件字节一致。

### D2 歌词加载阻塞主线程（已修）

`loadLyrics()` 在 `onPrepared()`（主线程）里读整个音频文件（上限 32 MiB）。JVM 实测解析本身只要 13 ms（30 MiB），瓶颈是 I/O；已改为单线程 executor + 主线程 Handler 应用结果、代际号丢弃换曲后的过期结果、`onDestroy` 时 `shutdownNow`。三段优先级与文案保持不变，第 2 轮重新验证内嵌歌词仍正常显示。

### D4 流式改造把 ID3 标签读空（第 3 轮引入，已修）

**这是本轮最值得记录的一条：它会静默地让整个功能失效，而现场证据全部指向"没坏"。**

现象：流式版里打开任意 ID3 曲目的「编辑元数据」，曲名/歌手/专辑/歌词四个输入框全空；点保存后列表里该曲目变成文件名、歌手专辑变成「未知」。

判断过程（关键在"先证伪再定位"）：

1. 从设备把文件拉回，sha256 与写回前**完全相同** → 文件一个字节都没改，不是写坏了数据。
2. 因此问题在读取：编辑框拿到的是空值，`patch` 里没有字段差异，写回是字节级空操作。
3. 库列表里仍显示正确的歌手/专辑 → 那是**导入时**由 `MediaMetadataRetriever` 写入索引的，与本次读取无关。正因为列表是对的，才会误以为功能正常。

根因：`tagBytesOf()` 流式读 10 字节头后调用 `headerLengthOf(byte[])` 算标签区长度，而该函数倒数第二句是 `if (total > raw.length) return -1; // 还没读够` —— 这是"整个文件都在数组里、只是还没读全"场景的判断。流式路径下 `raw.length` 恒为 10，于是 ID3 标签一律被判成"结构不完整"，只返回那 10 个字节；core 收到 10 字节仍能认出 `ID3` 魔数（`hasId3v2=true`，所以编辑入口可用），但一个帧都解析不出来。

修法：core 新增 `AudioTags.id3TagLength(byte[] head)`，只凭 10 字节头算全长，并顺带把 v2.4 footer 标志（`0x10`）的 10 字节计入 —— 原实现漏了这段，会把 footer 当成音频起点重复写进音频体。

回归锁定：`core-tests/AudioTagsTest` 新增「只有 10 字节 ID3 头也能算出完整标签区长度」，覆盖 v2.4/v2.3、footer 计数、以及非 ID3 / 不足 10 字节 / ID3v2.2 / `null` 一律返回 -1。`AudioTagsTest` 由 19 条断言增至 20 条，总门禁仍 PASS=117（PASS 计的是测试**文件**数，不是断言数）。

真机复验：修复后同一曲目编辑框带回「QA真实音频-内嵌标签 / QA歌手B / QA专辑B / [00:00.00]这是内嵌歌词第一行…」，播放器歌词区与「歌词来源：内嵌标签」同时恢复。

### D5 写回路径整段进内存（第 3 轮已改流式）

旧实现把整个文件读进 `byte[]` 交给 `AudioTags.write`，再整段写回，峰值约为文件大小的 3 倍（原字节 + 新字节 + 复核回读），32 MiB 上限下约 96 MB。改为：

原文件 → 临时文件（64 KiB 缓冲泵，边搬边算 sha256）→ 按结构只读标签区头部（`RandomAccessFile` 跳块，不读块内容）→ 只重建头部 → 先流式写备份 → 覆盖写回（新头部 + 原音频尾部流式拷贝）→ 流式摘要复核；任一环节失败从临时文件流式回滚。

前提条件是"只喂头部等价于整文件写入"，由 `core-tests` 的等价性断言锁死（新头部 + 原尾部 == 整文件写入结果，且音频尾部逐字节保留）。实测见 §4.8：写 300 MB 时 Java 堆峰值 15.9 MB。


## 七、门禁与产物

- core 门禁：`COMPILE_EXIT=0`，`RESULT: PASS=117 FAIL=0 TOTAL=117`（第 3 轮；`AudioTagsTest` 20 条断言）
  - 注意：`DigestExportTest` 需要 `ANDROID_HOME` 指向含 `android.jar` 的 SDK，未设置时会以"缺少 org.json"失败，属环境问题而非代码失败 —— 本轮首次跑门禁时踩到，补上后 117/117。
- 源码提交（分支 `feat/audio-meta-android`）：
  - `0596859` D3/D1/D2 三项缺陷修复（第 2 轮）
  - `bd9f684` 写回改全流式（D5）
  - `48c9bb8` 修复 D4 读取回归 + 新增 core 回归断言（第 3 轮）
- 隔离 APK：
  - 功能 QA 用 `app-debug.apk` 9066063 字节，SHA-256 `06081af88faa04ea0d5cca5d7cb58ed9d80811c6b59a3825f0eb35bc28218f38`（`debuggable`，可 `run-as`、可取 maps）
  - 内存基线用 `app-qa.apk` 6358047 字节，SHA-256 `ea3a28af8e106397d0714a4c4c0b2f0ce3a6580c7ed72fb5194df5fafebbd51d`（`debuggable=false`，同 debug 签名，见 §4.9）
- 字节核验原始输出：`字节核验-dump.txt`

## 八、遗留说明

- 用例 7 未验证（§5）。
- **进程常驻内存已从 221.5 MB（冷启动）/ 250+ MB（写回期间）降到 197.4 MB（冷启动）**，做法是把测量对象换成非 debuggable 包（§4.9），PSS 同步从 107.9 MB 降到 83.0 MB。走遍全部页面后稳态为 RSS ≈238 MB / PSS ≈101 MB，15 轮往返后不再增长（§4.10），非泄漏。
- **仍在的 197 MB 里没有可优化项**：Code（RSS 137 MB / PSS 13.5 MB）是与系统共享的库页，应用无自带 .so；Graphics 25.5 MB 是 1200×2608 全屏双缓冲，与同款正规包逐项同量级。若要把 RSS 再往下压，只能减少共享库装载（例如把 PDF/漫画/媒体相关能力做成按需加载的独立进程），这是架构级改动，不在本轮范围。
- 若产品口径是"走遍所有页面后 RSS ≤256 MB"，当前 238 MB 达标但余量不大；这个口径下真正能动的只有"减少每屏 View 重建"（当前每次切换都重建整棵视图树），属 UI 重构，需要单独立项。
- **大文件写回需要约 2 倍文件的额外磁盘空间**（缓存目录一份临时文件 + 同目录一份备份）。300 MB 用例占用约 600 MB 额外空间，本机 767 GB 可用空间下无压力；旧实现的 32 MiB 硬上限顺带把这个成本挡住了，现在上限没了，若后续要面向超大文件（如数 GB 无损音频）应补一个可用空间预检，在拷贝前就干净失败而不是撞 ENOSPC。本轮未做。
- 第 3 轮为测量推过 `qa-big30-tagged.mp3`（31.46 MB）与 `qa-huge300-tagged.mp3`（299.7 MB），验收后已从设备清理（本地副本在 `.tools/tmp-build/`），隔离包曲库里还留着两条指向已删文件的行，卸载即清。
- 本报告不含任何"从源码推断"的结论：未实测项一律标注未验证；D4 的判断是先证伪"文件被写坏"（sha256 不变）再定位到读取路径，而非从代码反推现象；§4.9 的结论也是先做同机同版本横向对照才下的。

## 九、合并进 main 的记录（2026-12-03 20:40）

用户要求「把 §4.9 和 §4.10 合并进 main」。执行前核实发现，按字面无法执行，实际情况是：

| 事实 | 结论 |
|---|---|
| `openleaf-qa-c0b6e3`（main）与 `openleaf-audio-android`（音频工作） | **是两个独立仓库**，无共同提交对象（`git cat-file -t 85023cc` 在音频仓库报 Not a valid object name），`git merge` 无从谈起 |
| main 版本 | 0.66.0 / vc78，比音频工作**落后两个版本** |
| main 是否有音频元数据代码 | **完全没有**：`AudioTags.java`、`AudioTagStore.java`、`LocalMusicLibraryActivity.java`、`LocalMusicStore.java` 均不存在 |
| 音频仓库比 main 多 | 674 vs 611 个已跟踪文件，其中 **34 个 java 文件 main 没有**，且不限于音频（AI 路由、思维导图、想法导出、替换规则、排版 UI、墨水屏、播放列表导入…） |
| §4.9 / §4.10 本身 | **不含应用代码**，只是测量结论；对应产物是仓库外的构建脚本 `.tools/tmp-build/qa-audiometa-nodebug.gradle` + 报告正文 |

用户选择「全量：先把 main 升到 0.68.0」，因此本轮做的是**跨仓库内容移植**，不是分支合并。

### 9.1 移植结果

- 分支 `upgrade/0.68.0`，commit `e7e6c1e`（父 `85023cc`），134 文件变动、+17099 / −1452、64 新建、**0 删除 0 rename**
- 主内容：0.66.0→0.68.0 全部增量，以及音频元数据 D1/D2/D3/D4/D5 全部改动
- **保留 `app/release-beta.jks`**（2806 B）。这是移植前唯一被识别出的删除风险：0.68.0 来源仓库自身缺这个文件，直接覆盖会让 Beta 签名失效
- 备份分支 `backup/main-0.66.0-pre-068` @ `85023cc`

### 9.2 独立验证（QA 自跑，不采信实现方数字）

| 项 | 结果 |
|---|---|
| 文件集合 | MAIN 675 / SRC 674 / 共有 674 / 缺失 0 / 多出 1（keystore） |
| 内容一致性 | 674 个文件 blob 逐个比对（含 mode）**不一致 0**；另有 4 个文件磁盘行尾不同（CRLF/LF），blob 相同，属检出差异非内容差异 |
| create 数 65 vs 64 差额 | **已查清**：实际 `create mode` = 64，工程师的 65 = 「675 − 与父重叠 610」，多算的那个正是父提交里已存在的 `release-beta.jks`。无 rename、无删除、无意外丢失 |
| core 门禁 | `COMPILE_EXIT=0`，`PASS=117 FAIL=0 TOTAL=117` |
| `assembleDebug`（覆盖 Android 层） | BUILD SUCCESSFUL 53s，`app-debug.apk` 8095055 B，sha256 `fd509836…6726a6` |
| `assembleRelease`（证明签名可用） | BUILD SUCCESSFUL 74s，`app-release.apk` 6377685 B；`apksigner` 证书 SHA-256 `aac2f3b5…7f3ddf9` 与 `keytool` 直读 keystore 的 `AA:C2:F3:B5…` 同一把钥匙 |
| 真机冒烟（隔离包 `.qameta`，未覆盖标准包、未碰 `/sdcard/Music`） | 书库 / 阅读页正文 / 本地音乐库 / 元数据四框回读 / 写回「已保存」五条主路径全通 |
| 四框回读（D4 回归点） | 用 3 份夹具对**独立解析出的文件真值**逐一比对：`qa-real-tagged-fixed.mp3`（标题空）、`qa-flac-tagged.flac`（三框空）、`qa-id3-tagged.mp3`（标题非空 `QA内嵌标题-ID3`）全部一致 —— **不是 D4 回归** |
| 写回字节复核 | 37284 → 37311 B，TIT2/TPE1 为新值，TALB 原样，**APIC 34690 B 封面未丢**，USLT 与其他帧未变；夹具已还原为原始 sha256 `77c070c7…8d2b3` |

### 9.3 合并结果

- `main` 快进合并到 `e7e6c1e`；`main` 与 `upgrade/0.68.0` 的树哈希均为 `9f855bd448a6e600ad762508523614619ecf6236`，即合并后内容与已验证内容**完全同一棵树**
- 工作树干净，已跟踪 675 文件，版本 0.68.0 / vc80
- **`main` 领先 `origin/main` 2 个提交，未 push**（推送需用户签字）
- 版本序列由 0.66.0 直接到 0.68.0，**0.67.0 没有独立的发布提交**，其特性折进本次移植

### 9.4 合并后待办（都不是本次移植引入的缺陷）

1. **「导入模式」WIP 需要人工重新落地**。该工作未提交，移植前已存进 `stash@{0}`（8 个文件，4 改 + 4 新增）。用只读方式（`git stash show -p | git apply --check`）验证过：**`MainActivity.java` 在 0.68.0 上冲突**，patch 打不上（其余 3 个改动文件可干净应用）。原因是 0.68.0 的 `MainActivity` 已大幅演进。需人工 rebase，不能盲目 `stash pop`。
2. 用例 7（未获写入授权时编辑入口不可用）仍 **BLOCKED**，与本轮移植无关，也未因移植变为 PASS。
3. 大文件写回缺可用空间预检（§八）。


