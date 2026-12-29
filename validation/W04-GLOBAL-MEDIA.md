# W04：Android 全局媒体键路由

仅在专用 QA 真机/模拟器上用同一构建的 `-PlocalReaderQa` 调试包运行（API 29+），勿同时使用其他播放器。测试以本地合成 WAV 建立真实播放会话；每次全局派发前读取系统选中的媒体键会话，非隔离 QA 包立即停止。查询和派发是两个系统调用，因此专用且无其他活动播放器是前置条件。

```sh
adb -s <serial> shell am instrument -w -r -e globalMediaKeys true org.openleaf.reader.localreaderqa/org.openleaf.reader.AudioLifecycleInstrumentation
```

必须同时看到 `PASS Android global media routing: pause/play/pause on isolated QA session` 和 `INSTRUMENTATION_CODE: -1`。暂停须清除播放意图和释放焦点，播放须在原播放器实例重获焦点。此验证通过 Android framework 全局派发，不代表蓝牙、有线耳机或物理按键事件已验证。默认不执行全局派发。
