# 构建与验证

本文件承接 [README](../README.md#运行与构建) 中的完整环境说明、构建步骤与排障。设备验收的边界与命令见 [TESTING.md](../TESTING.md)，开发流程与变更分类见 [DEVELOPMENT_WORKFLOW.md](../DEVELOPMENT_WORKFLOW.md)。

## 环境要求

应用支持 Android 8.0（API 26）及以上，`compileSdk 37`、`targetSdk 35`。版本号与 SDK 以 [app/build.gradle](../app/build.gradle) 为准。

| 组件 | 版本 |
| --- | --- |
| JDK | 17 |
| Android SDK Platform | 37.0 |
| Build Tools | 37.0.0 |
| NDK | 27.0.12077973 |
| CMake | 3.22.1 |
| Gradle Wrapper | 9.4.1 |
| Android Gradle Plugin | 9.2.1（使用内置 Kotlin 支持） |
| Node.js / npm | 22.13.0 及以上（22.x；React Native 0.88.2 另声明 `^24.3.0 \|\| >=26.0.0`） |
| React Native / React | 0.88.2 / 19.3.0 |
| Python | 3.12（核心回归与验证脚本） |

首次同步需要访问 Google Maven 和 Maven Central。`local.properties` 可配置本机 `sdk.dir`，不要提交该文件。`gradle.properties` 中已设置 `android.overridePathCheck=true`，仅跳过 Windows 路径预检查。

## 首次准备

```sh
sdkmanager "platforms;android-37.0" "build-tools;37.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
npm ci
```

Android 宿主通过 `ReactHost` 加载打包进 APK 的 `app/src/main/assets/index.android.bundle`。项目直接使用 React Native 与 Hermes 的预编译 AAR，Gradle 不会自动打包 JavaScript。首次构建或锁文件变化后运行 `npm ci`；每次修改 `rn-shell/` 代码或依赖后，都要在构建 APK 前运行：

```sh
npm run bundle:android
```

Gradle 使用 AAR 提供的头文件和共享库编译 [RN 启动入口](../app/src/main/cpp/rn/OnLoad.cpp)，生成 `libappmodules.so`，使 `DeviceInfo` 等核心模块可供 JS 调用；业务桥接由 `OpenLeafNativePackage` 注册。升级 React Native 时，请同时核对 `app/build.gradle` 的 RN 与 Hermes 坐标；`npm test` 会将它们与安装包中的版本比较。

依赖版本以 `app/build.gradle` 为准：jsoup 1.24.1、RE2/J 1.8、Media3 1.11.1、junrar 7.5.3、OkHttp 4.12.0。原生漫画与 MOBI 相关 JNI 库位于 `app/src/main/jniLibs` 与 `app/src/main/cpp`。

## Android Studio

1. 用 Android Studio 打开本目录（含 `settings.gradle`）。
2. 将 Gradle JDK 设为 17，并通过 SDK Manager 安装上表的 SDK、Build Tools、NDK 与 CMake。
3. 在项目根目录执行 `npm ci` 与 `npm run bundle:android`，完成 Gradle Sync 后构建 `app`。

首次 Gradle 同步需要网络访问 Google Maven 和 Maven Central。Windows 中文用户目录可能触发 Prefab 的 `CXX1429`，见下文「Windows 路径问题」。

## 命令行

先设置 `JAVA_HOME` 和 `ANDROID_HOME`，并将对应工具加入当前终端 PATH。在仓库根目录运行；Windows PowerShell 下将 `./gradlew` 换成 `.\gradlew.bat`。

```sh
python validation/run-core-tests.py
npm test
npm run typecheck
python -B validation/check_rn_bundle.py
npm run bundle:android
./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
python validation/check-rn-apk.py
```

- **纯 JVM 核心回归**：`python validation/run-core-tests.py` 自动发现 `core-tests/*Test.java`，独立编译 `core/` 后运行，结果见 `build/core-baseline/results.json`。默认排除依赖 Android runtime 与 `org.json` 的 `CatalogProtocolTest`；`DigestExportTest` 需要通过 `ANDROID_HOME` 或 `ANDROID_JAR` 找到 `android.jar`。
- **RN 检查**：`npm test` 运行 `rn-shell/__tests__/*.test.cjs`，`npm run typecheck` 执行 TypeScript 检查。
- **bundle 一致性**：`python -B validation/check_rn_bundle.py` 在 `build/` 的独立空目录重打包并比较 SHA-256，保留原始输入。若不一致，先核实 Node 版本与锁文件安装，再执行 `npm run bundle:android` 并检查差异；不要在检查前自动覆盖原文件。
- **APK 核对**：`python validation/check-rn-apk.py` 按当轮 `output-metadata.json` 检查包内 JS bundle 与各 ABI 的 RN 启动库。
- **Gradle 构建**：Debug APK 输出到 `app/build/outputs/apk/debug/`。`lint { abortOnError = true }`，Lint 错误会阻断构建。

需要同时编译插桩测试源码时，追加 `:app:compileDebugAndroidTestJavaWithJavac`。

## 隔离 QA 包与设备验收

Debug 默认按 ABI 拆包；设备验收使用 `-PlocalReaderQa` 构建独立包，避免与日常安装互相覆盖数据：

```sh
./gradlew --no-daemon -PlocalReaderQa :app:assembleDebug --console=plain
python validation/check-rn-apk.py
```

| 构建方式 | 应用 ID | APK 产物 |
| --- | --- | --- |
| 默认 Debug | `org.openleaf.reader.w05comparenew` | 每个 ABI 一份 `app-<abi>-debug.apk` |
| 隔离 QA（`-PlocalReaderQa`） | `org.openleaf.reader.localreaderqa` | 单 ABI 合包 `app-debug.apk` |

QA 构建只打包目标 ABI，避免把四套原生库塞进单个 APK：默认 `x86_64`（模拟器），真机传 `-PtargetAbi=arm64-v8a`。正式 release 与非 QA 构建保持原有分包行为。MOBI 的 `libopenleafmobi.so` 预编译库只随两个 ARM 目录提供；x86_64 模拟器做 MOBI 验收时，需要按 [TESTING.md](../TESTING.md) 用 `-RequireMobi` 补编目标 ABI 的库，缺库或空库会直接拒绝，不能以「降级为不可用」冒充通过。

**调试版隔离回归测试**：调试 APK 包含可选的原生 Instrumentation 测试与受系统权限保护的合成 DocumentsProvider，不随 release 版本编译。测试使用独立 Context 与缓存路径。按 [TESTING.md](../TESTING.md) 核对隔离 QA 包、设备和序列号后执行：

```sh
adb -s <serial> shell am instrument -w org.openleaf.reader.localreaderqa/org.openleaf.reader.BulkImportInstrumentation
```

覆盖嵌套目录、文档 ID 环与去重、坏子目录、扫描取消、深度与候选上限、1050 个候选、1050 本真实入库、旧 JSON / 备份迁移、坏索引拒绝、内容去重、取消清理，以及目录层级、多目录共用书籍与进度、同名不同来源隔离、SQLite 升级、非法相对路径拒绝、删除与取消后的关联一致性等归档回归。是否已在设备实际通过，以当轮验证记录为准；单测与构建结果不能替代设备验收。

所有 ADB 操作都必须显式指定 `adb -s <serial>`；不要复用历史文档中的设备端口、APK 路径或版本号。

## Windows 路径问题

若 Windows 用户目录含中文，Prefab 可能在 `configureCMakeDebug` 报 `CXX1429` 并打印截断的命令。可选方案：

- `python validation/build-android-windows.py`：执行上述默认 Gradle 检查；加 `--qa` 构建隔离包，加 `--android-test` 同时构建隔离 QA 应用和 instrumentation APK。脚本先检查项目根目录以及 JDK、Android SDK、Gradle 缓存、Android 用户目录和临时目录：均为 ASCII 时直接运行 Gradle；发现非 ASCII 路径时才尝试用 `subst` 映射当前用户目录。非 ASCII 路径位于用户目录之外时，盘符映射无法改写该路径，需先将工具或工作树放到 ASCII 路径下。
- `.\validation\build-current-ascii-android.ps1 -TargetAbi x86_64`：用 `git worktree` 把当前工作树（含未提交修改与未跟踪源文件）快照到新的 ASCII 暂存目录（如 `D:\qa\openleaf-ascii-qa-<时间戳>`），`node_modules` 以联接共享主工作区，不复制 `.tools` / `.superpowers` / `.gradle*`；按目标 ABI 构建并检查 QA 与 instrumentation APK，不覆盖已有暂存目录。可加 `-RequireMobi` 强制校验 MOBI 库。

两种构建共用 `app/build/outputs/apk/debug/`。需要保留两套产物时，先将第一套复制到独立目录。

## 持续集成

[`.github/workflows/android.yml`](../.github/workflows/android.yml) 在 push、pull request、手动触发与定时任务时运行，包含：

- **Classify changed files**：按变更路径决定要跑的核心测试、RN 检查与 Android 检查；
- **JVM core tests**：运行纯 JVM 核心回归；
- **React Native and Android checks**：安装锁定依赖、校验源码与 bundle、运行 RN 测试 / 类型检查、Android Debug 构建、单元测试与 Lint，并检查 APK；
- **Required checks**：汇总前序任务结果。

无法可靠分类或缺少比较基线时运行全量检查。仅 Android 的任务会跳过 RN 单测与类型检查，所有生成 APK 的任务都会检查源码与 bundle。CI 配置存在或本地通过都不等于远端流水线已通过，实际以仓库 Actions 运行记录为准；`Required checks` 与分支保护以仓库设置为准。

## 项目可视化与验证记录

```sh
npm run visualize
```

该命令执行 `python validation/visualize_workflow.py`，把验证证据生成离线状态页。入口与说明见 [docs/visual-workflow.md](visual-workflow.md)。验证记录入口见 [VALIDATION.md](../VALIDATION.md)，历史验证原文与旧版发布说明归档在 [docs/archive/](archive/)。

## 常见问题

- **`npm run bundle:android` 后 APK 仍是旧界面**：确认构建前已重新打包，并运行 `python -B validation/check_rn_bundle.py` 与 `python validation/check-rn-apk.py`。
- **核心测试缺少 `android.jar`**：设置 `ANDROID_HOME` 到含 SDK Platform 的目录，或用 `ANDROID_JAR` 指定 `android.jar`。
- **Gradle 找不到 JDK 17**：检查 `JAVA_HOME` 与 Android Studio 的 Gradle JDK 设置。
- **CMake / NDK 报错**：确认 NDK 27.0.12077973、CMake 3.22.1 已安装，且路径无中文（或使用上述脚本）。
- **Windows `-D` 参数被截断**：在 PowerShell 中给 `-D` 参数加引号，例如 `'-Djava.io.tmpdir=...'`。
