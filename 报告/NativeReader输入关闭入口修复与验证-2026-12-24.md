# NativeReaderInput 关闭入口修复与验证（2026-12-24）

## 结论

已修复 `NativeReaderInputInstrumentation` 在分组阅读工具收尾阶段的根因：测试原先点击不存在的可见文本“关闭”，当前自定义“更多阅读操作”抽屉的真实关闭按钮只有无障碍描述“关闭更多阅读操作面板”。修复改为复用该真实入口。

## 证据

- 原始失败：[`build/continue-20261224/native-reader-input-final.txt`](../build/continue-20261224/native-reader-input-final.txt)。前面的阅读记录和章节抽屉场景已通过，失败仅发生在 `clickAnyWindowText("关闭")`。
- 生产入口：[`ReaderActivity.java`](../app/src/main/java/org/openleaf/reader/ReaderActivity.java) 1160–1164 创建关闭按钮并设置 `contentDescription`。
- 改动文件：[`NativeReaderInputInstrumentation.java`](../app/src/debug/java/org/openleaf/reader/NativeReaderInputInstrumentation.java)。
- 构建：`python validation/build-android-windows.py --android-test`，`BUILD SUCCESSFUL`，76 项任务。
- APK SHA-256：QA `939FFB6E32080CB5731D1C4B175F73E0AC96C9657C07FBF1B7994A58A958547F`；AndroidTest `47012FD582FA035AE3449B9A2C20EE6878221F2830438CF8AF989BCAED635F39`。
- 机器台账：[`validation/evidence/native-reader-input-close-2026-12-24.json`](../validation/evidence/native-reader-input-close-2026-12-24.json)。

## 当前状态

源码根因修复、APK 编译和同一设备 `39e2e16f` 的原用例重跑均为 `PASS`。用户在 `Y:` PowerShell 提供的最新输出包含 15 项通过结果，覆盖阅读手势、分组阅读工具与内联字号面板、排版设置、墨水屏、替换文本、翻页和滚动等场景；没有 `FAIL`。末尾 `INSTRUMENTATION_CODE: -1` 与测试入口成功路径的 `finish(-1, result)` 一致。详细机器证据见 [`validation/evidence/native-reader-input-close-2026-12-24.json`](../validation/evidence/native-reader-input-close-2026-12-24.json)。

## 22:00 补充复核

- 再次执行 `python validation/build-android-windows.py --android-test`，构建成功（12 秒，76 项任务；8 项执行、68 项为最新）。QA APK SHA-256 仍为 `939FFB6E32080CB5731D1C4B175F73E0AC96C9657C07FBF1B7994A58A958547F`。
- 分别检查 WorkBuddy 与 Android SDK 自带的 ADB；两者都卡在 5037 daemon 启动/握手阶段，没有返回设备列表。5037 和 5038 均没有监听进程。
- 没有停止或重启共享 ADB 服务，也没有触碰设备或应用数据。因此设备回归继续标为 `BLOCKED`；恢复 USB/ADB transport 后仍应使用原 serial 和 instrumentation 命令重跑。
- 机器证据已同步更新：[`validation/evidence/native-reader-input-close-2026-12-24.json`](../validation/evidence/native-reader-input-close-2026-12-24.json)。

## 设备回归通过

- 用户随后在设备 `39e2e16f` 上重新构建、安装并运行原 instrumentation；输出报告 15 项 `PASS`，无 `FAIL`。
- `INSTRUMENTATION_CODE: -1` 是当前测试成功路径显式传给 `finish()` 的结果码；失败路径传入 `1`。
- 输出由用户提供，本机未独立连接设备复跑。

版本仍为 `0.72.0` / versionCode `84`；schema、权限、依赖、签名和发布状态未改变，未发布。
