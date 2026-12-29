# W01：系统文件选择器持久读授权

安装同一 `-PlocalReaderQa` 构建的应用与测试 APK。仅在已解锁的专用 QA 真机、没有其他 QA 操作时执行。本用例要求 Google DocumentsUI 和本地 ExternalStorageProvider；不更改默认选择器。选用 `adb -s SERIAL` 指向已确认的 QA 设备。

1. 生成 32 位小写十六进制随机串 `<token>`。创建仅包含该串（无换行）的 UTF-8 文件，通过 `adb -s SERIAL push` 放到 `/sdcard/Documents/openleaf-recovery-<token>.txt`。不要复用或覆盖既有文件。
2. 结束隔离应用 `adb -s SERIAL shell am force-stop org.openleaf.reader.localreaderqa` 后，执行：

```sh
adb -s SERIAL shell am instrument -w -r -e systemPicker true -e pickerToken <token> org.openleaf.reader.localreaderqa.test/org.openleaf.reader.PendingWriteReliabilityInstrumentation
```

3. 以 `passed=5`、`failed=0`、`INSTRUMENTATION_CODE: -1` 和 `PASS system chooser grants persisted read and recovers exact source` 为通过条件。结束后仅移除该次专用文件；运行器会释放测试取得的持久权限。

测试仅设定待恢复 URI 并启动系统选择器（为定位夹具，明确指定选择器和起始目录）；没有直接调用结果回调。断言授权前读取失败，选中后系统登记持久读取权限、生产回调核对并清除原待恢复记录、源文件 SHA-256 不变。未验证 OEM 默认选择器、目录树授权或跨进程重读。去掉两个 `-e` 选项可另跑错选保护；错选回调仍使用合成结果。
