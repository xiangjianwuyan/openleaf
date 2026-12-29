# Android 构建与 QA 门槛记录（2026-12-21）

## 结果

Windows 构建助手成功生成隔离 `localReaderQa` APK。源码 SHA-256 清单、APK 中的 RN bundle 和四 ABI 检查全部通过。实体设备 `39e2e16f`（型号 `24117RK2CC`，Android API 37）上旧的隔离 QA 包被新 APK 替换，安装后 SHA-256 与本轮产物一致；没有清除原有 QA 包数据。匹配的 AndroidTest APK 安装遭设备拒绝，返回 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`。因此 instrumentation 和 UI QA 均未启动，后续设备交互已停止。

## 校验记录

- 构建命令：设置 `GRADLE_USER_HOME=build/android-gradle-home`、`TEMP/TMP=build/android-tmp` 后运行 `python -B validation/build-android-windows.py --qa`。
- 构建结果：`BUILD SUCCESSFUL`；日志为 `build/qa-20261221/build-qa.log`。
- APK：`app/build/outputs/apk/debug/app-debug.apk`，包名 `org.openleaf.reader.localreaderqa`，版本 `0.72.0` / versionCode `84`，大小 132,889,009 字节，SHA-256 `333F0351FCFC93D4BAB8D545BAD60F120A044121C951F4C24D5CB12D5A8C7488`。
- bundle：`app/src/main/assets/index.android.bundle`，SHA-256 `9BC3701544E62B48FED4D43A8868171B1A7C5DA51BB80B47540A3505EE95B6DD`。
- `python -B validation/check-rn-apk.py` 通过，确认 APK 嵌入当前 bundle，并覆盖 arm64-v8a、armeabi-v7a、x86、x86_64；日志为 `build/qa-20261221/apk-check.log`。
- AndroidTest APK `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` 已由 Gradle 构建，包名 `org.openleaf.reader.localreaderqa.test`，SHA-256 `6F525B5335539DBB54643E32FCF8FF08D7B6228429F439C150308FCEB6A8FD04`。两份 APK 的 debug 签名证书 SHA-256 相同。常规 AndroidTest 任务重触发 CMake 编译器链接探测并失败于 Unicode SDK 用户路径；跳过四 ABI 的 CMake configure/build 任务后，Gradle 用已成功且 up-to-date 的原生输出完成 APK 打包，没有删除或编辑 CMake 缓存。
- `SOURCE-SHA256.txt` 当前包含 2,797 条；重新逐项计算得到零缺失、零重复、零哈希不匹配。

## 设备 QA 状态

设备门禁 R1 标记为 `BLOCKED`。本轮没有启动旧 APK：新 QA 应用安装后设备端 SHA-256 为 `333F0351FCFC93D4BAB8D545BAD60F120A044121C951F4C24D5CB12D5A8C7488`，与本轮构建一致。安装 AndroidTest 包时设备返回 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`，因此没有启动应用、运行 instrumentation 或继续 UI 操作。没有清理 QA 包数据，也没有访问书库。要继续本机设备 QA，需要设备允许安装这个同签名 AndroidTest APK；另一选择是启动隔离模拟器后重新核对两份 APK 的设备端摘要。

本轮机器可读证据见 [`validation/evidence/android-build-qa-gate-2026-12-21.json`](../validation/evidence/android-build-qa-gate-2026-12-21.json)。既有删除文档和未跟踪报告/验证文件均未被清理或覆盖。

## 后续数据库 instrumentation 记录（2026-12-21）

在本记录形成后，设备允许安装单独构建的匹配 AndroidTest APK。通过 Windows `subst` ASCII 路径入口构建并安装隔离 QA 与 instrumentation APK 后，实际运行了 `MediaLibraryDatabaseInstrumentation`：`passed=2`、`failed=0`，覆盖 v20 新库创建、真实 v19 形状升级、重复迁移和 legacy 行保留。该结果仅解除这项数据库 instrumentation 的设备阻塞，不代表 UI QA 或其他 instrumentation 已运行。详见 [Windows Prefab 构建修复与 v20 数据库设备验证记录](Windows-Prefab-修复与v20数据库设备验证-2026-12-21.md) 及 [设备原始输出](../build/media-v20-migration-device.log)。
