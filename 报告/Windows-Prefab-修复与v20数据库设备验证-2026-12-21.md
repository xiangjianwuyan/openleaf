# Windows Prefab 构建修复与 v20 数据库设备验证

日期：2026-12-21  
结果：隔离 instrumentation APK 构建通过；目标数据库 instrumentation 在授权 QA 设备通过。

## 定位与处理

此前直接从中文 Windows 用户目录执行 `assembleDebugAndroidTest` 时，`configureCMakeDebug[arm64-v8a]` 中 React Native Prefab 的 Windows 子进程参数被错误拆分，错误涉及 `--enable-native-access ALL-UNNAMED`。这次用项目现有的 `subst` 工作区映射脚本复跑同一构建，所有 Gradle、JDK、Android SDK、缓存及临时目录路径都映射到临时 ASCII 盘符。Prefab/CMake 和 APK 打包随即完成；无需改 React Native、Prefab 或 CMake 的命令行参数。

为让此绕过方式可以直接用于 instrumentation，新增 `python -B validation/build-android-windows.py --android-test`，它在映射路径下构建 QA 应用和 AndroidTest APK。README 已列出该入口。

源码/文档文件作用：

- `validation/build-android-windows.py`：新增隔离 AndroidTest APK 构建选项，并复用现有路径映射。
- `README.md`：说明中文 Windows 路径下构建隔离 instrumentation 包的命令。

## 构建和设备结果

- **PASS — APK 构建：** `python -B validation/build-android-windows.py --android-test`。Gradle `:app:assembleDebugAndroidTest` 和 `:app:assembleDebug` 完成，Prefab/CMake 配置了 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`。
- **PASS — QA 包安装：** 两个 APK 安装到 serial `39e2e16f`。设备为 `24117RK2CC`，Android API 37，主应用版本 `0.72.0 (84)`，ABI `arm64-v8a`。
- **PASS — 数据库测试：** `adb -s 39e2e16f shell am instrument -w -r org.openleaf.reader.localreaderqa.test/org.openleaf.reader.MediaLibraryDatabaseInstrumentation`，结果 `passed=2, failed=0`。输出确认覆盖 v20 新库创建、真实 v19 形状升级、重复迁移及 legacy 行保留。

测试只操作 instrumentation 内存 SQLite；未清除、升级或读取 QA 应用的持久数据库，也未使用个人书库。

构建产物 SHA-256：

- QA 应用 `app/build/outputs/apk/debug/app-debug.apk`：`FD0ADA25127B93D31FB1E0DBF7025328B75173EA8096867322BA06E691D6EE4D`
- instrumentation `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`：`786A8849E96005C422F21210B64427E12F144D5B377A681CAD389ED8D705C891`

机器记录见 [`media-v20-migration-device-2026-12-21.json`](../validation/evidence/media-v20-migration-device-2026-12-21.json)，设备原始 instrumentation 输出见 `build/media-v20-migration-device.log`。本轮没有改应用版本、数据库 schema、权限或依赖，也未发布。
