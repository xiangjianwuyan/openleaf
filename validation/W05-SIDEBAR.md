# W05：短横屏导航回归

本检查只操作隔离调试应用 `org.openleaf.reader.localreaderqa`，不修改系统旋转、字体或主题，也不清除应用数据。使用解锁的 Android 真机和较短的横屏窗口，使启动时第五个入口在侧栏视口之外（已验证窗口：869×400 dp、Android API 37）。

1. 在源码根目录运行 `./gradlew -PlocalReaderQa :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:testDebugUnitTest`。Windows 非 ASCII 路径如触发 Gradle 单测执行器的参数文件编码错误，本机的有效附加参数是 `-Pandroid.overridePathCheck=true -Dorg.gradle.jvmargs=-Dfile.encoding=GBK --no-daemon`；不同系统编码需按环境处理。
2. 用 `aapt dump badging app/build/outputs/apk/debug/app-debug.apk` 核对应用 ID 后，只安装该隔离 APK。测试脚本不安装或覆盖任何应用。
3. 从源码根目录执行 `python -X utf8 validation/run-w05-sidebar.py --serial SERIAL`。运行前手机须已静止于短横屏；脚本会重启该隔离应用。脚本用触摸滑动完整露出「我的」，点击后核对页面内容，再点击返回书库并检查导入入口。
4. 将两次重新启动并运行成功的输出分别留档。成功标记：`PASS: physical landscape device swipe revealed the fifth entry; taps opened Mine and returned to Shelf`。此检查不等同于竖屏、读屏顺序、200% 字体、不同主题或拖拽验收。
