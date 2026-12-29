# W03：文件已发布但 SQLite 未记账的进程重启验收

仅对授权设备上的 `org.openleaf.reader.localreaderqa` 隔离调试包运行。此用例强制停止该 QA 应用，不清空应用数据，不操作正式应用。测试准备阶段用固定内容替代 HTTP 响应，文件发布、凭据、SQLite、进程重启、任务中心按钮和书库导入均为实际实现。不是 HTTPS 传输中断或真实暂停验收。

1. 执行 `./gradlew -PlocalReaderQa assembleDebug assembleDebugAndroidTest`；确认两个 APK 的应用 ID 分别为 `org.openleaf.reader.localreaderqa` 和 `org.openleaf.reader.localreaderqa.test` 后安装。用 `adb devices -l` 核对授权的序列号。以下 `<serial>` 和 `<token>` 需各自替换，token 取全新的 32 位小写十六进制字串。
2. 启动 `adb -s <serial> shell am instrument -w -r -e token <token> -e phase seed org.openleaf.reader.localreaderqa.test/org.openleaf.reader.OpdsRestartInstrumentation`。在另一终端用 `adb -s <serial> shell run-as org.openleaf.reader.localreaderqa cat files/qa-opds-<token>.ready` 等待标记出现（第一行为 PID，第二行为已发布路径）。与 `adb -s <serial> shell pidof org.openleaf.reader.localreaderqa` 核对 PID，25 秒内执行 `adb -s <serial> shell am force-stop org.openleaf.reader.localreaderqa`。标记未出现时不要强停；种子进程被强停不是测试通过。
3. 执行 `adb -s <serial> shell am instrument -w -r -e token <token> -e phase resume org.openleaf.reader.localreaderqa.test/org.openleaf.reader.OpdsRestartInstrumentation`。仅在新进程、同一 SQLite 条目和发布路径、文件内容一致、仅一份入库且清理通过时返回 `failed=0`、`INSTRUMENTATION_CODE: -1`。本用例会调用实际「继续下载」按钮的点击监听器。

成功时删除本用例生成的书、任务和记录；失败时保留本次 token 的数据用于诊断。诊断完成后，可用同一 runner、同一 token 和 `-e phase cleanup` 定向清理；它要求任务已闲置并核对标记、路径、任务条目和内容。不要以清空 QA 应用数据作为重试步骤。

## 任务中心暂停（独立用例）

使用新的 token，执行 `adb -s <serial> shell am instrument -w -r -e token <token> -e phase pause org.openleaf.reader.localreaderqa.test/org.openleaf.reader.OpdsRestartInstrumentation`，不需要 seed 或强停。用例写入一段已知数据并阻塞下一次读取，点击任务中心实际「暂停下载」；要求传输收到断开调用、SQLite 为 PAUSED/PENDING、没有发布路径和完成通知、暂存字节与原前缀完全一致。随后在同一进程中重新创建 SQLite 仓库和下载执行器，从原任务恢复计划，要求仅一次请求且带正确的 Range/If-Range；注入 206 尾段，验证原条目完成、输出逐字节一致且旧断点被移除。只有暂停经实际按钮，续传阶段直接调用执行器。此用例用可控响应替代网络连接，不测真实 HTTPS 对端断开、重连或传输中强停。只清理本次任务及其文件。

## 真实 TLS 响应体中强停（独立用例）

安装匹配的隔离 QA 应用和测试包后，在具备 Python `cryptography` 的主机执行 `python validation/run-w03-tls-restart.py --adb <adb> --serial <serial> --logs <日志目录>`。主机使用临时证书和 ADB 反向转发，设备以实际 HTTPS 连接接收前半段。确认当前 QA PID 已写入检查点后只强停该包；服务器观察旧连接关闭，新进程从原 SQLite 条目续跑，服务器核对 Range 和 If-Range 后才返回尾段，设备对比完整文件并清理本次样本。追加 `--changed-source` 则在强停后更换 ETag 和已落盘前缀中的字节，但保持总长度；服务器先返回 HTTP 200，再要求客户端发起不带 Range／If-Range 的全量请求。该用例刻意不配置预期哈希，设备独立比较最终文件字节，以确认没有混入旧前缀。证书只在测试连接受信且保留主机名校验；不修改系统或正式应用信任配置。新进程实际点击任务中心「继续下载」，走同一任务的生产续跑与入库路径，核对下载文件已移交、书库中只存在一份逐字节一致的本地副本。专用连接由测试在当前任务中心实例内注入，沿用生产 HTTPS 地址格式校验和默认主机名验证，不支持通过 Intent 或设置替换。用例不包含远端生产站点或直链视频恢复。

## 真实 TLS 主动暂停和继续

同一命令追加 `--pause`（与 `--changed-source` 互斥）。服务器只发送半段正文，等待客户端关闭而不主动补发尾段。设备实际点击任务中心的「暂停下载」，要求 7 秒内原条目回到待处理、任务显示已暂停、无已发布路径、无成功或失败计数，且前缀字节不变。随后不重启进程，实际点击「继续下载」，服务器核对新连接的 Range 和 If-Range，设备验证最终只入库一份逐字节相同的副本。上述默认模式不测公网或不同 Android 版本。

## 直链视频

追加 `--video` 改用持久化直链视频任务，点击「继续下载视频」，核对原任务、成品字节和「已下载视频」索引。可与 `--pause` 合用以测试真实连接暂停，不重启进程；也可与 `--changed-source` 合用以测试强停后源变化。服务器返回确定性合成字节，仅验证传输、暂停和索引；不验证视频解码、真实公网媒体源或签名过期。
