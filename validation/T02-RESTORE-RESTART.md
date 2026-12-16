# T02：备份恢复提交后、偏好写入前的进程中断

在专用 QA 设备安装同一 `-PlocalReaderQa` 构建的应用与测试 APK。以下命令会**终止隔离 QA 进程**；不要在该包中进行其他调试时运行。用一个新的 32 位小写十六进制测试 token 替换 `<token>`，两步使用相同值。

```sh
adb -s <serial> shell am instrument -w -r -e t02Phase kill-before-prefs -e t02Token <token> org.openleaf.reader.localreaderqa.test/org.openleaf.reader.BackupReadbackInstrumentation
adb -s <serial> shell am instrument -w -r -e t02Phase retry-after-kill -e t02Token <token> org.openleaf.reader.localreaderqa.test/org.openleaf.reader.BackupReadbackInstrumentation
```

第一步预期报告进程退出，不是普通测试成功。第二步必须同时出现 `passed=1`、`failed=0`、`INSTRUMENTATION_CODE: -1` 及 `T02 PASS new process`。仅进程退出不能代表命中中断点；第二步检查持久标记、不同 PID、提交后的 SQLite 行和精确文件、缺失的进度偏好，再用同一个合成备份重新预检并提交，确认沿用原 ID、只保留一份书籍、恢复缺失的进度。成功后清理本次独有目录和偏好文件；失败则保留本次夹具以便诊断。测试标记不是应用功能，不证明可自动发现或恢复中断，更不证明其他阶段或全量备份均可安全重放。

## 文件写完、数据库提交前中断

用新的独立 token，在上述两条命令中分别把阶段换为 `kill-before-commit`、`inspect-before-commit`。第一步确认事务仍活跃、书籍文件与未提交行均已写入后终止隔离进程。第二步确认新进程内 SQLite 已回滚，文件仍留在磁盘；手动重试后须沿用原书籍编号、只保留原路径上唯一一份逐字节一致的文件，并写入阅读进度。第二步预期 `T02 PASS precommit new process` 及相同的成功计数。仅清理本次独有合成夹具。此场景不自动清理旧版本遗留文件。

## 书籍文件写入中途的进程中断

用新的独立 token，阶段改为 `kill-during-write` 和 `inspect-during-write`。第一阶段检查确切前缀已写入恢复专用暂存文件、成品路径未出现，再终止进程。第二阶段必须是新 PID，验证 SQLite 无书目、暂存前缀仍正确、成品仍不存在；重新选择同一备份后，验证只剩一份完整书籍、单条书目和恢复的进度。通过标记为 `T02 PASS partial write`，同时检查成功计数和成功码。本场景不代表设备断电、自动批次恢复或写偏好时中断已验。

## 两次阅读偏好写入之间中断

使用新 token，阶段改为 `kill-between-prefs` 和 `retry-split-prefs`。第一阶段在归档章节偏好提交成功、旧偏移尚未迁移时终止进程；第二阶段确认 PID 不同、归档章节仍在磁盘、目标偏移仍缺失。写入较新的章节后重试同一备份，确认保留较新章节、补齐偏移，并保持一条书目和一份相同文件。预期 `T02 PASS split preferences`，同时检查 `passed=1`、`failed=0` 和成功码。本用例不是在单次偏好文件写入内部终止。

探针还检查新进程能读到未确认批次；成功重试仅清除本批次，其他批次记录保持不变。正式入口在备份页显示待确认批次数，不保存来源地址、不在后台自动重放。恢复结果已写入而标记尚未清除时，提示的含义仍是“未确认完成”，不是已回滚。
