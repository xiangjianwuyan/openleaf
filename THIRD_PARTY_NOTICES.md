# 第三方组件说明

本文件仅记录随附组件及原有的版权声明；早期归档的原始声明保存在 `THIRD_PARTY_LICENSES/OpenLeaf-prior-copyright.txt`。

自 0.14.0 起，应用打包以下第三方组件。Android 系统提供 SDK API、PdfRenderer、WebView 和系统字体。

### libmobi（MOBI / PRC / AZW / AZW3 解析）

- **许可证**：LGPL-3.0-or-later
- **版本**：v0.12，固定 commit `85dcfe803fc2a21020ddcf15c3eb66b93d388add`
- **来源**：https://github.com/bfabiszewski/libmobi
- **形态**：上游 C 源码原样随包（位于 `app/src/main/cpp/libmobi/`，零补丁），由 NDK `ndk-build` 编成独立动态库 `libopenleafmobi.so`，应用通过 `System.loadLibrary` **动态链接**加载。
- **许可证原文**：`THIRD_PARTY_LICENSES/libmobi-LGPL-3.0.txt`
- **源码 / 重建 / 替换 so 说明**：`THIRD_PARTY_LICENSES/libmobi-SOURCE-OFFER.md`（含固定 SHA、NDK 版本、ABI 与逐步重建命令）
- **DRM 边界**：libmobi 上游自带的加密文档 / Kindle eInk 加密能力**未被启用**；加密文档在解析前被硬拒绝，绝不调用解密接口。

### AndroidX Media3（播放器内核 / UI / 媒体会话）

- **许可证**：Apache-2.0
- **版本**：1.11.1（Q6 拍板的稳定版）
- **来源**：https://github.com/androidx/media
- **形态**：Gradle AAR，由 `google()` 仓库自动解析（传递依赖含 media3-common / exoplayer / ui / session / decoder / datasource / container / extractor / database / annotation / exifinterface 等，均为 Apache-2.0）
- **许可证原文**：`THIRD_PARTY_LICENSES/media3-APACHE-2.0.txt`
- **用途**：0.14.0 起本地音频、本地文件试听、媒体源音频流三处由 Media3 ExoPlayer 承载；`TtsActivity` 仍使用系统 TextToSpeech，不受影响。
- **DRM 边界**：仅播放设备与 Media3 支持的明文格式；不实现在线 DRM / 登录付费，不引入自适应流协议层。

### Junrar（CBR / RAR 漫画解压，0.34.0 起）

- **许可证**：Apache-2.0
- **版本**：7.5.3
- **来源**：https://github.com/junrar/junrar
- **形态**：Gradle JAR（`implementation 'com.github.junrar:junrar:7.5.3'`），传递依赖 `org.slf4j:slf4j-api:1.7.36`（MIT License）。
- **许可证原文**：`THIRD_PARTY_LICENSES/junrar-APACHE-2.0.txt`（slf4j 为 MIT，原文同目录 `slf4j-MIT.txt`）
- **用途**：阶段 2-B（Q3 采纳）漫画阅读器解压 CBR/RAR 归档；解压只列图片条目并逐页写出到私有缓存，复用 `ComicFlow.safeEntry` 路径白名单与 64MB/512MB 字节预算，防路径穿越与解压炸弹。
- **体积影响**：引入后 debug APK 由约 7.39MB 增至约 7.51MB（+0.11MB）；7z/CB7 未引入（后置），故未打包 commons-compress 等更重依赖。
- **能力边界**：junrar 7.5.3 **仅支持 RAR4**；RAR5（含明文）明确拒绝并提示转为 RAR4/CBZ/ZIP，不实现任何 DRM 绕过。

### OkHttp / Okio（可选云端 AI 请求）

- **许可证**：Apache-2.0。完整条款见 `THIRD_PARTY_LICENSES/media3-APACHE-2.0.txt` 中的 Apache-2.0 通用许可文本。
- **版本与来源**：OkHttp 4.12.0（https://github.com/square/okhttp），传递依赖 Okio 3.6.0（https://github.com/square/okio）。Gradle 通过 Maven Central 解析。
- **用途**：仅用于用户发起的翻译、摘要、导图网络请求，提供单次调用总时限和在途取消。不替换书库下载等其它网络入口。
- **测试依赖**：JUnit 4.13.2（EPL-1.0，https://github.com/junit-team/junit4），传递依赖 Hamcrest Core 1.3（BSD-3-Clause，https://github.com/hamcrest/JavaHamcrest）；这些测试依赖不打入应用 APK。


构建使用 Android Gradle Plugin、Gradle 和 JDK，各自保留其原始许可。下载的 SDK 和本地工具不属于本项目原创源代码，也不随源码归档分发。后续引入任何库、字体、图标或书籍内容，应先评估许可证，并在此处补充名称、版本、来源与所需声明。

界面图标使用 lucide 图标字体（lucide-static 1.89.0，ISC 许可，https://lucide.dev）。字体文件位于 `app/src/main/assets/fonts/lucide.ttf`，许可全文见 `THIRD_PARTY_LICENSES/lucide-ISC.txt`。示例短文为本项目原创文本。
