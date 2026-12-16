# W05 / T17：TXT 四档阅读主题

仅在隔离包 `org.openleaf.reader.localreaderqa` 上执行；不得安装到正式应用，也不需要修改系统设置。构建测试包：`bash gradlew -Pandroid.overridePathCheck=true -PlocalReaderQa -Dorg.gradle.jvmargs=-Dfile.encoding=GBK :app:assembleDebugAndroidTest --offline --no-daemon --rerun-tasks`（GBK 参数用于当前 Windows 构建环境）。用相同签名的隔离 QA 应用与配套测试 APK，然后执行两次：

```sh
adb -s SERIAL shell am force-stop org.openleaf.reader.localreaderqa
adb -s SERIAL shell am instrument -w -r org.openleaf.reader.localreaderqa.test/org.openleaf.reader.TxtTypographyInstrumentation
```

每次须出现 `passed=4`、`failed=0`、`INSTRUMENTATION_CODE: -1`；按顺序输出主题 0、1、2、3、3、0。测试走 TXT 阅读页「更多阅读操作」的真实列表回调，检查根视图底色、正文文字颜色、保存档位；销毁并重开同一书确认纯黑保持，再切回纸白。只证明同进程 Activity 重开，不证明切换主题之后立即杀进程的持久化，不覆盖 EPUB、截图色值或 200% 字体。
