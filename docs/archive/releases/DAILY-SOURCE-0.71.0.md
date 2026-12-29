# OpenLeaf 0.71.0 日用候选源码

来自此前构建日用候选的留存工程。留存 APK 与真机验收包的 SHA-256 一致：`66bce24f0ded51e8004869d1ec4881c842e6e2c07c4b725456ef365b6069562d`。源码包含独立调试包配置、基础应用源码、Gradle Wrapper、测试及第三方组件说明。源码包不含 APK、构建缓存、个人资料、签名私钥或本机 SDK 路径。调试资源中的环回证书为公开证书，只用于此前受控样本验证，不能重建当时的测试服务私钥。

请配置 JDK 21 和 Android SDK（见 app/build.gradle 的版本），在包内项目根运行 `./gradlew :app:assembleDebug :app:testDebugUnitTest`；Windows 可运行 `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`。首次构建需要获取依赖。本机调试签名不同可能产生不同的 APK 摘要；不保证跨机器逐字节重建原安装包。独立调试包不作为正式升级包。


## 2026-12-07 全 patch 合并版说明

本包在 0.71.0 日用候选基线之上，按依赖顺序串行合入了当日 3 个工作区产出的 11 个正式 patch（拖拽菜单入口、EPUB 图文查找对齐、计数文案统一、排版统一 A、前台增量刷新、Open With 文件关联、EPUB 选区标注、引用书去重、护眼提醒与命名配色方案、目录规则预设集含 MainActivity 编译修复、插件改扩展包）。已排除 3 个中间产物（moonA-review.diff、目录规则预设集单独版、MainActivity251 单独修复，后两者已被合并版取代）。

合并处理：统一 LF 行尾（测试 fixture 保留原始 BOM/CRLF 语义）；手工补齐 5 处因前置 patch 上下文漂移失败的 hunk；修正 core-tests/DigestExportTest 测试桩以匹配已合入的 EPUB 选区标注 API（该桩在选中标注 patch 时未同步更新）；p11 中针对 patched 基线独有的「词典与翻译插件槽」设置卡片 hunk 因本基线无此 UI 段落而跳过，主入口与 CSS 扩展包入口均已正确指向 ExtensionPackActivity。

验证：core 纯 JVM 测试 126/126 PASS（原始基线负对照 125/125）；全部 228 个 main Java 源文件符号编译 0 真实错误（仅 Gradle 生成的 R/BuildConfig 类在脱离 Gradle 直编时缺失，属预期）；Gradle assembleDebug 仍卡历史同型 AAPT stableIds.txt 环境问题（原始基线同样失败，负对照确认非本包引入）。真机场景未验。


## 2026-12-07 构建闸门专项补充（同日二次修正）

上一节写的「Gradle assembleDebug 卡历史同型 AAPT stableIds.txt 错误」结论只停留在表层。按 build-troubleshoot 流程穿透后发现：

1. **闸门本质**：AGP 8.13.2 从 Maven 缓存取用的 AAPT2（2.20-14304508）在本机执行 --emit-ids 时创建 stableIds.txt 失败（错误码 13 = ERROR_INVALID_DATA）。SDK build-tools 36 的 AAPT2（2.20-13193326）无此问题。解法为 android.aapt2FromMavenOverride 指向可用 aapt2.exe。
2. **闸门掩盖了真实源码错误**：闸门通过后，编译推进到 :app:compileDebugJavaWithJavac，暴露出 EpubActivity.java:1056 的编译错误——排版统一 A（p04）把 html 重新赋值后仍在 runOnUiThread lambda 中引用，违反 effectively final。已修复：在 lambda 前加 final String readyHtml = html，lambda 内改用 readyHtml。
3. **验证工具盲区**：symbol_check.py 用 UTF-8 解码 javac 的 GBK 中文输出，正则匹配不到「错误」二字，导致此前「0 真实错误」为误判。已改为 -J-Duser.language=en 强制英文输出。

修正后验收：core 测试 126/126 PASS；Gradle assembleDebug BUILD SUCCESSFUL；app-debug.apk 8,984,828 字节。符号编译残留 17 项均为 R/BuildConfig（Gradle 生成类，预期）。
