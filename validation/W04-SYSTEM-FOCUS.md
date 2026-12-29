# W04：Android 系统音频焦点竞争

在专用 QA 设备安装 `-PlocalReaderQa` 构建的应用 APK（本测试入口位于应用的 debug 源集）。保持设备解锁，不同时操作其他播放器。

```sh
adb -s <serial> shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.AudioLifecycleInstrumentation
```

要求输出 `PASS AudioService transient loss/gain with a separate QA focus client; MediaController pause prevents resume` 与 `INSTRUMENTATION_CODE: -1`，且没有 `FAIL audio lifecycle`。不要仅凭 adb 进程退出码判断通过。

测试播放合成 WAV，并用同一个隔离 QA 应用内的独立焦点请求争抢焦点。这个分支的丢失和重获回调来自系统，不由测试直接调用。竞争请求释放后，同一播放器恢复；在竞争期间通过系统媒体会话执行暂停后，释放竞争请求不得恢复播放。竞争请求在 `finally` 中释放。

同一套测试还含注入式分支，包括永久焦点丢失、过期回调和模拟耳机断开；这些与本分支的实际系统事件分开记录。不替代有线或蓝牙设备、实际外设按键、来电或跨应用的音频路由验收。
