# W01：重启后复读系统授权文件

仅在独立 `org.openleaf.reader.localreaderqa` 上执行，使用同一构建的应用和测试 APK。用 32 位小写十六进制随机 token 在设备 `Documents` 下新建 `openleaf-recovery-<token>.txt`，内容为 token 本身，无换行。仅使用新建的文件，不使用真实书籍。

1. 启动 `org.openleaf.reader.localreaderqa.test/org.openleaf.reader.PendingWriteReliabilityInstrumentation`，传入 `-e systemPicker true -e pickerToken <token> -e keepGrant true`。须获得 `passed=5`、`failed=0`、`INSTRUMENTATION_CODE: -1` 和 `PICKER_PROCESS_PID`，记录 PID。该阶段通过 Google DocumentsUI 选择上述夹具并核对保存恢复结果。
2. 用 `adb -s <serial> shell am force-stop org.openleaf.reader.localreaderqa` 停掉隔离 QA 应用；确认该包没有活动 PID。不清空应用数据，不删除夹具。
3. 运行同一 instrumentation，传入 `-e verifyAfterRestart true -e pickerToken <token> -e previousPid <PID>`。须获得 `passed=1`、`failed=0` 和 `INSTRUMENTATION_CODE: -1`。第二阶段不再启动文件选择器，核对新进程、系统登记的持久读权限和文件 SHA-256，随后释放这个测试授权。
4. 移除确切的临时文件。若第一阶段发出了 PID 标记但其他断言失败，仍应运行第二阶段清理其授权；不要清除应用数据替代清理。

范围：验证应用进程重启，不覆盖整机重启或 OEM 选择器。

## 目录树单独验收

在 `Documents` 下新建 `openleaf-recovery-<token>` 目录，里面新建 `openleaf-recovery-<token>.txt`，内容为同一 token，无换行。使用同一测试入口，传入 `-e systemPicker tree -e pickerToken <token>`，不传入 `keepGrant`。真实 Google DocumentsUI 选择并确认该独立目录；测试核对权限根是目录、恢复行指向子文档、子文档摘要一致，结束后立即释放测试授权。要求 `passed=5`、`failed=0`、`INSTRUMENTATION_CODE: -1`。仅清理已知测试文件和空文件夹。

如需验证目录授权跨进程持续有效，两阶段都传 `-e systemPicker tree`，第一阶段另传 `-e keepGrant true`；其余判据同上。第二阶段核对新进程及目录根权限，读取同一子文件的 SHA-256；释放目录授权后，子文件必须再次不可读。
