# M1 模拟器验收：音频焦点、AI 取消与 EPUB 回归

这里只涵盖 W04 的 Android 用例和 EPUB 回归，不是整个 M1 的放行记录。需要 Python 3.11+、Android SDK（`ANDROID_HOME` 或 `ANDROID_SDK_ROOT`），以及已完成启动的 API 29+ Android Emulator。请使用专用 QA AVD，不要用生产配置或真机。

在项目根目录构建对应的测试与应用 APK：

```bash
./gradlew -PlocalReaderQa assembleDebug assembleDebugAndroidTest lintDebug :app:testDebugUnitTest
```

Windows/JDK 21 如在含中文的路径下遇到 `ClassNotFoundException: worker.org.gradle.process.internal.worker.GradleWorkerMain`，给当次 Gradle 命令加 `-Dorg.gradle.jvmargs=-Dfile.encoding=COMPAT`，不必修改全局编码或删除缓存。

确认 `adb devices -l` 中该模拟器为 `device`，且 `adb -s emulator-5554 shell getprop sys.boot_completed` 输出 `1` 后运行。替换示例 serial、AVD 名、ADB 和书籍路径使其指向本地环境；`--logs` 必须是新目录。

```bash
python validation/run-m1-emulator.py --serial emulator-5554 --avd-name OpenLeaf_QA_35 --adb adb --epub "D:/download/龙战士传说 系列.epub" --logs qa-m1-run
```

- 只跑 W04 可用 `--suite AudioFocusReliabilityInstrumentation --suite AiReaderCancellationInstrumentation`；这时不需要原书。也可用 `--app-apk` 和 `--test-apk` 同时指定已经构建的 QA 包。工具验证 APK ID，拒绝生产包、真机和未启动完成的模拟器。
- AI 用例锁住后台队列以避免发送外部请求，操作真实对话框的切换语言、关闭、取消和返回桌面，验证旧任务取消与过期结果失效。网络连接取消与总时限另由 `AiHttpTransportTest` 在本地回环验证；两者不能互相替代。
- 音频用例播放自建 PCM 文件，覆盖焦点授权后的播放、暂失恢复、手动暂停优先、模拟未获焦点时保持暂停，以及旧回调不得影响新会话。失去与重获焦点通过测试注入回调，不替代系统来电、耳机或媒体键验收。
- 实书用例对照用户指定 EPUB 的 SHA-256；文件不随源码或 APK 发出。只记录首屏耗时，不以桌面解析耗时替代 Android 指标。
- 每个 runner 单独产出日志。`adb` 命令退出为 0 不等于测试通过，必须同时满足 instrumentation 成功码、明确 `failed=0`、无中止报告。
