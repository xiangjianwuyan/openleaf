# W02b 朗读跨日回归

使用 `-PlocalReaderQa` 构建 debug APK。仅在专用测试设备安装后执行：

```sh
adb -s <serial> shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.PlaybackInstrumentation
```

要求同时出现 `passed=9`、`PASS: 9 playback path checks` 和 `INSTRUMENTATION_CODE: -1`。测试打开真实朗读页、加载唯一生成的书籍、切章并退出服务；使用合成的跨日计时窗调用实际暂停逻辑，再次暂停不得重复记账。查询 SQLite 确认前一天 1 秒、次日至少 3 秒，且仅有两条分片。该测试不更改系统日期，不断言声音输出、不验证语音引擎的实际开始回调或独立音频播放器。
