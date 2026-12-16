# OpenLeaf 未完任务交接单（供下一位 AI 继续执行）

更新时间：2026-12-14（Asia/Shanghai）  
工作目录为解压后含 `package.json` 和 `gradlew.bat` 的工程根目录。
工作区：`C:\Users\欧阳\Documents\deepseek-harness\default-workspace\openleaf-readest-20261210`  
产品版本硬约束：`0.72.0` / Android `versionCode 84`；不升版本、不发布。

## 当前目标

完成音频页“定位在播”功能的真机验收和必要修正：准确定位实际播放/续播的曲目（尤其 CUE 虚拟分轨），滚到可见列表行并短暂高亮，不把歌曲加入队列，不更改队列顺序、播放曲目或进度；完成自动回归、构建和变更台账记录。

同时收尾已有 CUE QA 留项：重新打开歌单/曲库明确确认编辑曲名持久化，复核 WAV/CUE 哈希，并记录整个 CUE QA 结果。历史已验证的 CUE 分组、歌单加入和播放切轨无需重做，除非新回归发现问题。

## 已做修改（保留，不要覆盖）

- `rn-shell/src/screens/MediaScreen.tsx`
  - 播放卡片提供一个「定位在播」按钮；原来重复的播放器入口被替换。
  - 删除每个歌曲行里会把曲目加入播放队列的眼睛/定位按钮；真正的「＋队列/已排队」成员按钮保留且单独负责队列状态。
  - 定位源是 `OpenLeafNativeModule.getPlayback()` 当前音频 URI；无活动 service 时由原生桥退回续播 URI。精确 URI 查找，避免同名项或 CUE 分轨共用源文件时错位。
  - 定位时关闭键盘；如当前分组/搜索使目标无法呈现，则切换到曲目行并仅在确实隐藏目标时清除过滤；尝试数次布局测量后滚动；高亮 2.5 秒。
- `app/src/main/java/org/openleaf/reader/OpenLeafMediaService.java`
  - 媒体项目切换时维护 `volatile selectedUri` 快照，桥接端不跨线程直接读播放器对象。
- `app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt`
  - `getPlayback()` 优先使用 service 当前 URI；当前 URI 与已保存续播 URI 不同则返回 0 续播位置，避免旧进度冒充当前曲目进度。
- `rn-shell/src/musicLocator.ts`
  - 纯状态策略 `resolveMusicLocatorState(...)`：精确 URI 判断行可见性，切换分组摘要到行视图；目标还符合搜索时保留搜索，不符合时清除搜索。
- `rn-shell/__tests__/musicLocator.test.cjs`
  - 覆盖精确 URI、CUE 分轨 URI 区分、分组摘要与搜索保留、隐藏目标时清除过滤。
- `rn-shell/__tests__/smoke.test.cjs`
  - 源级断言定位入口与队列操作分离、原生当前 URI 快照存在。

## 已完成验证

1. `npm test`：38/38 通过（包含新增定位测试）。
2. `npx --no-install tsc --noEmit`：通过。
3. `npm run bundle:android`：通过，bundle 写入 `app/src/main/assets/index.android.bundle`。
4. `./gradlew.bat --no-daemon -PlocalReaderQa :app:assembleDebug --console=plain`：`BUILD SUCCESSFUL`，39 tasks，3 executed / 36 up-to-date。
5. Android 17 真机已安装并启动 QA 包 `org.openleaf.reader.localreaderqa`，确认 0.72.0 / 84。
6. 真机 490 首曲库实测待复核。点击后仅见同名续播记录（0:11）及待播队列 (0)，媒体会话采样 state=null。不能据此认定已滚到曲库歌曲行、已高亮或播放进度未变。原始设备 XML 未随包导出。验收应匹配曲库中带「播放」无障碍标签、旁有队列按钮的目标行，并在点击后 1 秒及 3 秒分别截图。
7. 仅 QA 文件已复制到真机 `/sdcard/Download/OpenLeafLocatorQA/`：`OpenLeaf QA Album.wav` SHA-256 `8fad0ba0790f01a620cd9e9805de6a0b05247fa25ac124c8f604a7753dd5c9c5`；`OpenLeaf QA Album.cue` SHA-256 `cd271c3e966d56cfb3728464c549c17ef09d896cc9f06dcda2fcb477ad8cdfe7`。此轮尚未通过 SAF 导入该测试目录。

## 必须完成的事项

### A. 定位功能真机复核

1. 通过 `adb devices -l` 确认用户指定的已授权真机，后续用 `adb -s <设备号>` 定向操作。
2. 真机上检查当前 QA 包版本和前台界面，确认不影响现有数据；勿清除应用数据。
3. 在当前有续播记录的音乐库页检查滚动和高亮。先检查 `MediaScreen.tsx` 中 renderPlayer() 的渲染条件、行引用、measureLayout 回调与滚动容器。若测量重试耗尽仍无响应，记录失败原因并修复。
4. 若允许测试 CUE：用 SAF 导入 `/sdcard/Download/OpenLeafLocatorQA/` 中这两份独立测试夹具；在 CUE Track One 播放中/自动切到 Track Two 后分别点击定位，确认 URI 精确定位对应分轨，而不是因同一源 WAV 跳到错误项；队列计数/顺序、媒体 session、播放进度无意外变化。
5. 验证分组/搜索边界：当前分组里能显示目标则保留；目标被过滤掉时切到歌曲行并清除不匹配搜索。自动化纯策略已覆盖这些边界。
6. 保存定位前后 media session 读数及 UI Automator bounds/当前焦点；必要时在可显示截图的环境补一张截图。

### B. CUE 留项

- 旧 MuMu 记录已证明：专辑、歌手、文件夹各显示 2 首；歌单 `OpenLeafCueQA` 确有两首；轨道 1 结束后自动切到轨道 2（约 2.1 秒）；源 WAV/CUE 哈希未变。
- MuMu 重启应用后曲库仍显示 CueEditedOne。可再打开同一歌单验证标题同步并核对源文件哈希。
- `LocalMusicTrack.withEditedMetadata(...)` 和 `core-tests/LocalMusicTrackTest.java` 已有索引编辑不变更 CUE URI/时长/文件字段的纯逻辑回归；此前 core 测试 `PASS=144 FAIL=0`（执行命令见下）。这份记录没有替代本轮构建后的复测。

### C. 最终回归和台账

执行并记录实际输出：

首次解压请准备 Node.js 22、JDK 17 或 21、Python 3 和 Android SDK，配置 ANDROID_HOME，先执行 `npm ci`。若缺少 SDK 平台，按 app/build.gradle 的 compileSdk 安装。源码包去除了本机 AAPT2 路径和发布签名材料，QA 构建无需 Beta 密钥。发布签名口令仅在导出副本中改用 OPENLEAF_STORE_PASSWORD 和 OPENLEAF_KEY_PASSWORD。随包测试文件在 `qa-fixtures/OpenLeafLocatorQA/`。

```powershell
npm test
npx --no-install tsc --noEmit
npm run bundle:android
.\gradlew.bat --no-daemon -PlocalReaderQa :app:assembleDebug --console=plain
python validation/run-core-tests.py --exclude DigestExportTest.java --exclude SlotCatalogTest.java
```

完成后在工作区父目录 `变更.md` 追加 L2/L3 条目，包含方案范围、实际修改文件、自动化/构建结果、真机设备/操作/观察、CUE 哈希、限制，以及明确写“不改版本、不发布”。不要覆盖既有台账。

## 已知限制 / 风险

- UI Automator XML 可读取中文，但通过 Windows PowerShell XML DOM 解析时可能因中文或含引号字符串而格式失败；目前用 UTF-8 文本/正则提取控件坐标可行。
- 模拟器可见页面之前遇到桌面工具停止输入，本轮转到已授权真机。不要再用失效的 MuMu 窗口坐标操作代替真机。
- 历史 Android 单元测试 Gradle Test Executor 有“管道正在被关闭”失败，曾疑似非 ASCII 用户目录与 Java `@argfile` 交互但根因未证明。当前 QA `assembleDebug` 成功；不得把旧 executor 故障说成应用测试通过，也不要未经请求改 Gradle 配置。
- 用户现有真机媒体库已有约 490 首；不可清库/清应用数据。只操作专用 `OpenLeafLocatorQA` 测试夹具。
- 本项目没有可用 Git 工作树元数据/不能依赖 git diff 回滚；修改前先读文件，保留当前改动。

## 推荐下一步

从本文件「A. 定位功能真机复核」继续。真机目前安装了最新 QA APK；源代码还未提交。先检查实时 `dumpsys media_session` 和当前页面，再操作，不要重装或清数据，除非确认 APK 不是本轮构建。
