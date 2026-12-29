# OpenLeaf 同一候选包集成验收执行清单 · Implementation Plan

> **For agentic workers** — Use `superpowers:subagent-driven-development` or `superpowers:executing-plans` to implement this plan task by task. Track steps with `- [ ]`.

**目标 Goal**　确定一份标准 QA 安装包能否连续完成导入与续读、探索选源、定位在播和备份恢复。每个结论可追溯到同一应用 APK 的 SHA-256。

**架构 Architecture**　沿用 RN 四主屏、Kotlin 桥、原生阅读器和 Media3 服务。用生产入口核对操作结果，用现有插桩定位出错层。数据库沿用 [ADR-001](../../adr/ADR-001-unified-media-library.md) 的兼容写入方式。

**技术栈 Tech Stack**　RN 0.88.2、TypeScript、Kotlin、Java 17、Gradle Wrapper、Android SDK。命令在 Windows PowerShell 中从含 `package.json` 和 `gradlew.bat` 的项目根目录执行。

**依据 Spec**　[下一步开工方案](../../../交接/下一步开工方案-2026-12-15.md) · [项目工作流](../../../DEVELOPMENT_WORKFLOW.md) · [设备测试](../../../TESTING.md) · [体验门禁 ADR-003](../../adr/ADR-003-release-gates-and-baseline-first.md)

## 全局约束

- `0.72.0 / 84`，`minSdk 26`、`targetSdk 35`、`compileSdk 37`，数据库 v19、备份清单 v6。本轮保持版本、权限和依赖，使用调试包，未发布。
- `org.openleaf.reader.localreaderqa` 是被测应用。只用专用 QA 数据和明确选择的设备。保留原有书库、应用数据和历史证据。禁止直接重放写死设备号或输出名的旧脚本。
- 用 [evidence-template.json](../../../validation/evidence-template.json) 在新建的 `build/qa-批次号/` 内建立 `checks.json`。每个 ID 初始为 `NOT RUN`，其余状态限 `PASS`、`FAIL`、`BLOCKED`。记录输入摘要、APK、设备、夹具、时间、命令、现象和原始日志路径。每项单独记结果。
- 先核对并行验收的设备和包。可复用同一 APK、夹具与条件下的完整记录。不同包可作对照。设备独占，测试资料准备可并行。若需改界面，改前录下相同设备、夹具和起点的操作。改后点按不增加，显隐不跳位置，原能力仍可达。

## 1 · 确认输入与构建产物

**输入**　[上轮清单](../../../build/status-1215/verified-inputs.json)、[本次差异](../../../build/kickoff-1215/inputs.json)、[模块配置](../../../app/build.gradle)、[构建流程](../../../skills/openleaf-build-pipeline/SKILL.md)。**产出**　本批输入清单、构建日志、四个分架构包、标准 QA 应用和测试包的 SHA-256。

- [ ] **G1** 先比对旧清单，再纳入新增文件。重点检查 `app/src/`、`app/libs/`、`app/lint.xml`、`rn-shell/`、`core-tests/`、`validation/`、Gradle、锁文件、打包配置和夹具。已有并行构建若可证明包含全部变化，连同完整日志复用。否则把当前输入复制到本批隔离目录，核对复制前后摘要。不要把旧的 `v4` 或独立 Git 副本作为最新代码。
- [ ] **G2** 在隔离副本执行下列检查。分类应为 `full`。按步保存日志并检查退出码，失败时停在该步。打包后单列 `app/src/main/assets/index.android.bundle` 及生成资源的变化。`check-rn-apk.py` 比较包内文件与磁盘 bundle，仍需核对本轮打包日志。沿用上一轮旧 bundle 也可能通过该检查。

```powershell
python -B validation/classify_change_types.py --event local --evidence build/checks/classification.json
python -B -m unittest discover -s validation -p 'test_classify_change_types.py' -v
python validation/run-core-tests.py --output-dir build/checks/core
npm.cmd ci --no-fund --no-audit
npm.cmd test
npm.cmd run typecheck
python validation/test-rn-picker-contract.py
npm.cmd run bundle:android -- --max-workers 2
python validation/build-android-windows.py
python validation/check-rn-apk.py
```

- [ ] **G3** 确认 core、RN、导入契约和 Android 单测通过，Lint 零错误并记录警告变化。保留第一次失败，尤其是 `AiHttpTransportTest.Fixture.close()` 超时。把 `app/build/outputs/apk/debug/` 连同元数据存入本批 `debug/`，再执行下列命令。标准 QA 和普通 Debug 共用输出目录。Windows 构建助手的 `--qa` 只构建应用，测试 APK 需要单独的 Gradle 任务。

```powershell
.\gradlew.bat --no-daemon -PlocalReaderQa :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
python validation/check-rn-apk.py
$qaApk = 'app/build/outputs/apk/debug/app-debug.apk'
$qaTests = 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
Get-FileHash -Algorithm SHA256 -LiteralPath $qaApk,$qaTests,'app/src/main/assets/index.android.bundle'
```

- [ ] **G4** 将应用、测试 APK、打包后清单和日志归入本批 `qa/`。标准包应使用项目原有的回环证书。[探索专项构建脚本](../../../build/explore-20261215/run_build.py)用过另一份测试证书。按[汇总脚本](../../../validation/require_checks.py)核对实际分类、自测、core、RN、Gradle 和 APK 结果。只在本地跑过的检查单列为本地结果。

## 2 · 阅读与生命周期

**入口**　[RnShellActivity](../../../app/src/main/java/org/openleaf/reader/RnShellActivity.kt)、[书库](../../../rn-shell/src/screens/ShelfScreen.tsx)、[外部打开](../../../app/src/main/java/org/openleaf/reader/MainActivity.java)、[状态插桩](../../../app/src/debug/java/org/openleaf/reader/ShellSavedStateInstrumentation.java)。**产出**　设备身份、阅读轨迹和崩溃日志。

- [ ] **R1** 用 `adb devices -l` 确认可用的专用设备。将选定序列号赋给 `$qaSerial`。核对已有安装和前台，确认该设备上的 QA 包可用且没有并行操作后，按[安装步骤](../../../TESTING.md)安装本批应用和测试包。已有同摘要包可沿用。核对版本和两个 `base.apk` 的 SHA-256，无法核实时该设备记 `BLOCKED`。

```powershell
if (-not $qaSerial) { throw '缺少本轮核对过的 QA 设备序列号' }
$qaPackage = 'org.openleaf.reader.localreaderqa'
adb -s $qaSerial shell dumpsys window | Select-String 'mCurrentFocus|mFocusedApp'
adb -s $qaSerial shell dumpsys package $qaPackage | Select-String 'versionCode=|versionName='
foreach ($packageName in @($qaPackage, "$qaPackage.test")) {
    $installedPath = adb -s $qaSerial shell pm path $packageName | Where-Object { $_ -match '/base\.apk$' }
    if (@($installedPath).Count -ne 1) { throw "包路径不唯一或未安装 $packageName" }
    adb -s $qaSerial shell sha256sum ($installedPath -replace '^package:', '')
}
```

- [ ] **R2** 取[三格式样本](../../../build/explore-20261215/smoke/assets/reader_smoke/)并与[样本摘要](../../../build/kickoff-1215/inputs.json)比对。记录测试开始时间。在书库中各打开 TXT、MOBI、EPUB，确认正文渲染，返回再开。六次都能读、能返回，同机本轮日志无相关崩溃才继续。历史 `ExploreReaderSmokeInstrumentation` 来自临时测试副本，标准测试清单没有注册它。
- [ ] **R3** 冷启动依次进入书库、探索、媒体、我的，再回书库。选合成多章 TXT 和图文 EPUB，记录章节与首段文字，旋转、前后台切换三次，重启重开，比对原文位置。以下状态插桩应出现提示并清退，保存状态小于 65,536 字节。将插桩和手动操作分开记录。

```powershell
adb -s $qaSerial shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.ShellSavedStateInstrumentation
adb -s $qaSerial logcat -b crash -d
```

- [ ] **R4** 分别从书库文件导入、文件夹导入、系统外部打开进入。用不同专用样本核对回到书库后的新增条目、重复导入和重开。按[系统授权重启用例](../../../validation/W01-PICKER-RESTART.md)单列文件与目录授权。缺 Google DocumentsUI 时标明实际提供者及相应受阻项。

## 3 · 探索页优先验两处新改动

**入口**　[ExploreScreen.tsx](../../../rn-shell/src/screens/ExploreScreen.tsx)、[exploreLogic.ts](../../../rn-shell/src/exploreLogic.ts)、[现有 RN 测试](../../../rn-shell/__tests__/exploreLogic.test.cjs)、[原生媒体测试](../../../app/src/debug/java/org/openleaf/reader/MediaSourceInstrumentation.java)。**产出**　每次操作的界面、来源 ID、作品 ID、页码及请求时间线，对照[探索页原方案](2026-12-15-openleaf-explore.md)的 M、P、Q、E 各项。

- [ ] **X1** 让 A、B 的默认分区编号不同。延迟 A 的分区或列表响应，切到 B，再放行 A。确认请求使用 B 的分区号，页面保留 B 的标题、内容和加载状态。网格与列表的同名卡片都应显示来源，读屏标签可区分 A、B。
- [ ] **X2** 从[分页对照记录](../../../build/kickoff-1215/page-probe.json)复现实例。首、次页 `next` 均为 `unknown`。首个响应原始 ID 为 `['a','A']`，次页为 `['a']` 时应进第 2 页，为 `['A','a']` 或空数组时留在第 1 页且禁用继续翻页。单独检查界面按大小写折叠后是否隐藏实际不同的作品，记录可点到的作品 ID。该问题与末页判定分别定性。
- [ ] **X3** 从分区、聚合搜索分别打开同名音频与视频。点 B 前后核对请求，手动播放才取 B 的 `b/7`。移除 B 后旧卡若仍可点，应提示失效且不请求 A。若页面已移除旧卡，记录界面行为，另用失效 ID 插桩验证。旋转、切后台及播放页返回不得自动重播。检查音乐源返回 MP4 时能进入视频播放。
- [ ] **X4** 重放 B 第 2 页 503、重试成功，A 和 B 前页在失败时保留，只重试 B，成功后点中 `b/8`。再用七个慢源核对搜索弹窗最多两个请求位，换词、换范围、关闭后旧任务不覆盖新结果。分别记录忙碌、超时、请求失败、成功为空的提示。用三轮新词提交到服务端收到请求的原始值评估等待，旧值 84 ms 只作参考。

```powershell
adb -s $qaSerial shell am instrument -w -r -e exploreProbe true org.openleaf.reader.localreaderqa/org.openleaf.reader.MediaSourceInstrumentation
```

输出需包含 `isolated selected media item, manual stream and recreation` 及成功码 `-1`。插桩内的模拟传输只核对原生路径。标准包无法访问受控 HTTPS 服务时，在线界面项记 `BLOCKED`，保留专项包的独立证据并继续本地验收。

- [ ] **X5** 按[扩展包设备记录](../../../build/explore-20261215/m2/device-checks.md)重用合法 v1 和四个反例。安装后默认禁用，启用运行显示 4 行、1 空行、9 个字符、1 个标题。非法输入拒绝后原设置不变，重启能重读。原安装列表非空时保留原列表，改用另一隔离环境。另记输入异常共用“运行失败”的文案问题。

## 4 · 音乐定位与 CUE

**入口**　[MediaScreen.locateInLibrary](../../../rn-shell/src/screens/MediaScreen.tsx)、[定位策略](../../../rn-shell/src/musicLocator.ts)、[getPlayback](../../../app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt)、[selectedUriSnapshot](../../../app/src/main/java/org/openleaf/reader/OpenLeafMediaService.java)、[歌单存储](../../../app/src/main/java/org/openleaf/reader/LocalMusicStore.java)。**产出**　每次点按前后的行边界、分轨 URI、队列顺序和媒体会话。沿用[音乐交接单](../../HANDOFF_OPENLEAF_UNFINISHED_2026-12-14.md)的判据，路径以当前项目为准。

- [ ] **L1** 建立专用长列表，首选 490 条合成条目。目标曲目先滚出屏外。分别在仅有续播记录、长音频持续播放两种状态点“定位在播”。用带“播放”和队列按钮的歌曲行识别目标。录像取点按后 1 秒与 3 秒的帧，先可见并高亮，再消退。只看见续播卡不算通过。样本规模不足时记录实际条数，490 条规模单列。
- [ ] **L2** 依次试匹配搜索、搜索隐藏、分组隐藏。能匹配时保留搜索，确实隐藏时清除不匹配条件或切回曲目行。操作前后对比完整队列 URI 与顺序。对长音频记录播放状态、速度、位置、更新时间，按实际间隔与速度核对推进情况。无活动会话时只判断续播。仅有队列长度不能证明顺序。

```powershell
adb -s $qaSerial shell dumpsys media_session
Get-FileHash -Algorithm SHA256 -Path 'qa-fixtures/OpenLeafLocatorQA/*'
```

- [ ] **L3** 用系统选择器只导入[专用 WAV 和 CUE](../../../qa-fixtures/OpenLeafLocatorQA/)。WAV 长 4 秒，第 2 秒切轨。分两次播放，分别在轨 1 和自然切到轨 2 后立即定位。以点击瞬间的分轨 URI 判定目标，录像区分自然切轨、播完和错误跳转。先录一遍不点定位的播放作对照。短样本的持续进度由 L2 另验。
- [ ] **L4** 在测试歌单 `OpenLeafCueQA` 将第一轨标题改为 `CueEditedOne`。重启后重开歌单和曲库，核对两处标题、第二轨名称、分轨 URI 及时间边界。对比设备上本次导入的 WAV 和 CUE 操作前后摘要与本地原件。若失败，先区分服务快照、筛选策略、行测量与歌单持久化，保留失败时的读数。

## 5 · 备份恢复与重启

**入口**　[BackupActivity](../../../app/src/main/java/org/openleaf/reader/BackupActivity.java)、[LibraryBackup](../../../app/src/main/java/org/openleaf/reader/LibraryBackup.java)、[LibraryRestore](../../../app/src/main/java/org/openleaf/reader/LibraryRestore.java)。**产出**　真实导出的 QA 备份、重开对照表、损坏拒绝和中断重试记录。

- [ ] **D1** 在 API 29 及以上的专用 QA 环境分别执行两套插桩。第一项注册在应用包，第二项在测试包。对照[往返测试](../../../app/src/debug/java/org/openleaf/reader/BackupRoundtripInstrumentation.java)的 7 项与[导出读回](../../../validation/W01-BACKUP-READBACK.md)的 `passed=5`、`failed=0`，两者都要有 `INSTRUMENTATION_CODE: -1`。截断读回应报错，摘要不符时预检中止，原库书籍 ID 集合不变。

```powershell
adb -s $qaSerial shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.BackupRoundtripInstrumentation
adb -s $qaSerial shell am instrument -w -r org.openleaf.reader.localreaderqa.test/org.openleaf.reader.BackupReadbackInstrumentation
```

- [ ] **D2** 在隔离源库导入一本文档授权引用书和一本持久副本，写入不同进度和标注，记下原文摘要、片段、锚点和统计。由“我的”或书库入口导出并读回。将备份交给无法访问源文件的独立 QA 目标库，核对同一 APK 摘要。预检、恢复、重启、逐本打开。对照字节、锚点、片段、标注归属与原有统计，重复恢复不得重复计数。只有一个现存库时保留它，目标库步骤单列受阻。
- [ ] **D3** 在其余操作结束后按[中断重试手册](../../../validation/T02-RESTORE-RESTART.md)分别覆盖文件写入中、事务提交前、提交后写偏好前、两次偏好写入之间。每组独立标识，两阶段共用该标识。第二阶段核对新 PID、对应成功标记、`passed=1`、`failed=0` 和成功码。手动重试后单书单文件，较新进度不被旧值覆盖。第一阶段预期退出单独记录。

[合成备份](../../../validation/fixtures/backup/README.md)只支持结构校验。历史 `ol037` 原件和用户异常 TXT、EPUB 原件缺失时，这三项兼容性单独标记 `BLOCKED`，不影响对当前合成样本的判断。

## 6 · 复核和交接

- [ ] **C1** 对每个失败先留原始证据，区分代码、环境、素材、接口和场景误判。问题稳定复现后，用最小反例验证根因，修复命中的路径，再验原场景与共享入口。同一故障连续两轮修复复验仍失败，按[项目约定](../../../AGENTS.md)交专项排查。无 Git 元数据时保留改前原件与改后摘要，只回退本批差异。
- [ ] **C2** 按 G1–G4、R1–R4、X1–X5、L1–L4、D1–D3 共 20 项逐项核对。一个 ID 内有未完成子项时列出明细，不能整项判通过。应用 APK 变更时重新登记，复查冒烟与受影响路径，旧包记录单列。若要宣称 20 项同包通过，所有项目都须有对应新包的证据。
- [ ] **C3** 将本批结果存入 `validation/evidence/`，日志留在 `build/`。列出遗留项、影响、重现步骤和解除阻塞条件。文件名含“报告”的文档放入 [报告目录](../../../报告/)，交接方案放入[交接目录](../../../交接/)。
