# 设备测试

本文件规定可复用的设备验收边界；每轮具体设备、授权 serial、包名和夹具以当前任务交接单为准。不要复用历史文档中的设备端口、MuMu 索引、APK 路径或版本号。

所有 ADB 操作都必须显式指定目标：`adb -s <serial> ...`。执行前核对设备、已安装包身份、版本和前台界面。优先使用 `-PlocalReaderQa` 构建的隔离 QA 包和 `qa-fixtures/` 中的合成素材。不得清除用户数据、触碰个人书库或删除用户文件。

## 通用冒烟闸门

**任何版本先过闸，再排细项验证。** 此闸门源于 0.30.0 的一次 P0：core 58/58 全绿、lint 0 error，但打开 TXT/MD/MOBI 书仍崩溃。纯 JVM 门禁与 Lint 覆盖不到 Activity 生命周期时序，必须用设备验收。

```text
装包 → 开 TXT → 开 MOBI → 开 EPUB → 返回再开 → 检查 crash log
```

判定：六个动作全部不崩，并检查同一设备的 crash log：

```powershell
adb -s <serial> logcat -b crash -d
```

保留实际输出。结果需结合日志内容和设备状态判定；源码检查、core 测试和 Lint 都不能替代生命周期检查。

## 安装隔离 QA 包示例

验证 MOBI 前先检查 `adb -s <serial> shell getprop ro.product.cpu.abilist`。当前 [MOBI 构建配置](app/src/main/cpp/Application.mk) 仅提供 ARM64 和 ARMv7 组件。若模拟器首选 x86_64 且列表中有 `arm64-v8a`，将下方应用安装命令改为 `adb -s <serial> install -r --abi arm64-v8a app\build\outputs\apk\debug\app-debug.apk`，再查 `dumpsys package org.openleaf.reader.localreaderqa` 的 `primaryCpuAbi`。单独记录默认架构下的结果。仅支持 x86 的环境无法覆盖 MOBI 阅读。

```powershell
.\gradlew.bat --no-daemon -PlocalReaderQa :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
adb devices -l
adb -s <serial> install -r app\build\outputs\apk\debug\app-debug.apk
adb -s <serial> install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb -s <serial> shell am instrument -w -r org.openleaf.reader.localreaderqa.test/org.openleaf.reader.EpubOptimizationInstrumentation
```

Instrumentation 类名、包名和 runner 必须按当前构建配置与目标测试类核对，不要盲目复制示例。安装后再次读取包版本并核对 APK SHA-256，确保实际被测包就是本轮构建产物。

## 体验迁移门禁

入口、面板、布局、动画、导航或播放器控制区改动必须改前采集基线，并在同一设备、同一夹具、同一起始状态对照：

1. 高频动作的点按次数；
2. 显隐操作对正文、漫画页或播放位置的影响；
3. 既有能力的逐项可达性。

基线采不到标记 `BLOCKED` 并说明补证条件；不得用源码、旧截图或其他设备结果替代。

## 历史设备记录

以下记录仅证明当时指定环境和版本的结果，不是当前默认设备配置。历史结果不得复制为本轮验收结果。

2026-11-20 的 MuMu 记录：安装并冷启动后，34 项隔离回归通过，覆盖千本入库、去重、数据库升级、目录归档、自主整理和删除保护。首页控件层级检查确认书架入口存在，应用进程保持运行。记录指出 `uiautomator dump` 曾生成有效 XML 但返回非零；不能只凭工具退出码判断应用闪退。该记录没有声称完成所有图形渲染、长时间稳定性或所有系统版本验收。
