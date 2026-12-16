# OpenLeaf 0.70.0：本地 APK 静态研究与独立实现记录

日期：2026-12-04。本文整理已有本地研究，没有重新研究或联网。OpenLeaf 当前源码为 **0.70.0 / versionCode 82**，包名 `org.openleaf.reader`，见 [应用版本配置](../app/build.gradle#L41)。所有本地链接均指向交付源码内文件，不依赖研究者工作区。

## 1. 方法与边界

两份目标 APK 研究均为**静态读取**：Android 身份、ZIP 成员、包内短文本，以及必要的 DEX 声明/调用和 ELF 导出。没有安装、启动或操作目标 APK，没有目标运行截图、性能测试或界面可达性验证。下列事实取自既有 Cmbok 与多看本地报告；文件名、包名、标签不能单独证明官方发行来源或未被第三方修改。

OpenLeaf 的独立实现、设备验收和桌面性能分别记录。没有把目标 APK 的专有代码、CSS、图片、字体、背景、图标或其他资产移入项目。本文不附带目标 APK、私有书籍、书名清单或私有样本 manifest。

## 2. 实际本地 APK 身份

| 项目 | Cmbok | 阅读 / 多看 |
|---|---|---|
| 本地输入文件名 | `Cmbok_2.0.12.APK` | `阅读_6.3.4.1.apk` |
| 文件大小 | 39,174,933 字节 | 28,839,692 字节 |
| SHA-256 | `66058eca481a2c645a78453c6372b211aad979b72d4574dcb39694dd130ba47f` | `c3c866e5d1fb8e8ab404e1eebcfd2ebfaafd1a798df8232663d73ec68901631f` |
| 包名 | `com.example.cmbok_app` | `com.duokan.r` |
| 显示名 | Cmbok | 默认“阅读”，英文 Reader，繁体“多看閱讀” |
| 版本 | 2.0.12 / 4012 | 6.3.4.1 / 999999999 |
| SDK | min 24，target / compile 36 | min 19，target / compile 29 |
| 技术证据 | Flutter AOT；arm64-v8a；含 `libapp.so`、`libflutter.so`、Flutter AssetManifest | DEX 有 `com.duokan.kernel.epublib` 接口；arm64 `libdkkernel.so` 有对应已定义导出 |

身份来自本地 aapt 和散列读取。多看异常高的 versionCode 仅按原值记录，没有在线身份核定；静态研究没有执行包内代码或原生库。

## 3. Cmbok 的交互证据与取舍

最高价值材料是包内功能手册 `assets/flutter_assets/assets/books/hidden_features_manual.epub`（9,855 字节），另以解压后的 `lib/arm64-v8a/libapp.so` 中 UTF-16LE 短字符串交叉核查。手册证明发行物宣称的设计，字符串证明词汇存在，均不等于运行通过。

| 主题 | 具体静态证据 | OpenLeaf 状态 |
|---|---|---|
| 目录快拖 | 手册 `OEBPS/ch04.xhtml`：右缘拖动显示浮动标题，只滚目录，点击才进正文；搜索时禁用。 | 本轮已独立实现共享快拖组件，拖动与阅读导航分离。 |
| 阅读计时 | 同章说明开始/暂停/继续、轮数和休息时长；“番茄钟”字符串在 `0x7d6c4`、`0x84d72`、`0x7458d7`、`0x7a01b9`。 | 后续独立扩展，不列为本轮实现。 |
| 九宫格点击区 | 同章说明上一页/菜单/下一页/无操作及至少一格菜单；`0x6d010` 有保存失败文字。按书覆盖仅有手册证据。 | 后续设计，先处理选字、插图、滑动冲突；未声称已有编辑器。 |
| 其他范围 | 手册有最近阅读、书架分类/文件夹、笔记、听书、漫画手势和底栏排序；库有同步备份与格式导入文案。 | 不重复立项 OpenLeaf 已有能力；字符串不能证明对方格式兼容性。 |

以上偏移均为解压后库文件内字节位置。Flutter AOT 的 Android XML 不能当作业务 UI 布局；没有恢复 Widget 树或完整路由，也没有验证目标的视觉、动效或性能。

OpenLeaf 的 [TocFastScroller](../app/src/main/java/org/openleaf/reader/TocFastScroller.java#L62) 拖动仅定位列表并显示标题，不调用条目点击或阅读跳转；包含指针取消与无障碍进度操作。[TXT 阅读器](../app/src/main/java/org/openleaf/reader/ReaderActivity.java) 和 [EPUB 阅读器](../app/src/main/java/org/openleaf/reader/EpubActivity.java) 分别保留目录行映射、搜索/本章提纲禁用及点击跳章。快拖已从建议转为实现和设备回归项。

## 4. 多看的引擎与原书样式证据

| 层次 | 实际证据 | 结论边界 |
|---|---|---|
| 结构/指令 | `DkeBook.open`、`parseContent`、`calcChapterPages`、`DkePage.render`、`getImages` 有 DEX native 声明和已定义 ELF 导出；`DkNative.<clinit>` 实际调用 `System.loadLibrary("dkkernel")`。 | 有打开、排版、分页、渲染和图片接口；没有执行，不能声称 EPUB 完整符合性。 |
| 设置调用 | 资源 `0x7f1008a5` 为“原版排版”；`classes2.dex` 的 `Lcom/duokan/reader/domain/document/epub/q;->a(Z)V` 在 `code_offset=0x42fa34`、指令单元 2 调用 `DkEpubLib.setUseBookStyle(Z)V`；ELF 对应导出地址 `0x25bdf4`。 | 真实接口和调用存在；未追通按钮链、默认值、持久化和书籍特例。原书样式与固定布局分别处理。 |
| CSS/字体 | 有字体注册、默认/备用字体和段落偏好原生接口；库含背景、边框、浮动、定位、z-index 词汇。资源 `0x7f0f0004` 指向 `res/raw/raw__epub_style.css`（12,519 字节）。 | 包内有机制/词汇/样式，未验证所有属性取值、字体格式或截图调用路径；未复制 CSS。 |
| 私有词汇 | `META-INF/duokan-extension.xml`、`duokan-image-relative`、`duokan-image-title-overlap`、`duokan-border-length-*`、`duokan-polygon-left/right`、`duokan-bleed` 等。 | 语义未恢复，不据名称猜语法、单位、继承或分页，也不直接转换为绝对定位；不列为已兼容。 |

原生成员 SHA-256：`672fb999a39ef260aae8605e2863f1e3ddeec2596ddf085ed3c533760b797aed`；包内 CSS SHA-256：`495abf5af2c890de1689b5388eff503ba1c038c90fc3aacaba7546a4e26d6c4e`。这些值只标识本次静态证据对象。

用户参考图的原 EPUB 未提供。暖纸底、棕红边框、大标题、对齐段落和透明装饰叠图可用标准 XHTML/CSS/图片独立构造，但单张图无法确定原书用了浮动、定位、负边距还是私有标记。OpenLeaf 使用原创、可公开的可比图文 fixture 验证机制，**不声称像素级复现用户原书原页**。

## 5. OpenLeaf 0.70.0 的独立实现

| 范围 | 当前源码与行为 | 限制 |
|---|---|---|
| 原书样式/资源 | [EpubStyles](../app/src/main/java/org/openleaf/reader/core/EpubStyles.java#L145) 处理受支持的字体、颜色、背景、定位；[BookParser](../app/src/main/java/org/openleaf/reader/core/BookParser.java#L1053) 按资源来源基准解析并改写为本地令牌 URL。 | 保留资源/脚本/格式限制；不代表所有 EPUB/CSS/私有扩展支持。 |
| 排版往返/位置 | [EpubPageLayout](../app/src/main/java/org/openleaf/reader/EpubPageLayout.java#L57) 核查捕获位置可见性并按内容路径/文字偏移恢复；[EpubActivity](../app/src/main/java/org/openleaf/reader/EpubActivity.java#L1244) 保留重排前原始锚点，恢复后不反复把页首近似位置覆盖为阅读意图，实际翻页后再更新。 | 页面身份、代次和回调约束仍保留；页码变化不能代替内容位置断言。 |
| 字体就绪 | [字体等待](../app/src/main/java/org/openleaf/reader/EpubActivity.java#L342) 等待实际 `document.fonts.ready`，有超时/失败降级及当前页面核对。 | 不能据超时降级声称未来不会重排；迟到资源和更多布局仍需矩阵。 |
| 目录快拖 | 共享组件只滚目录；TXT/EPUB 真实入口分别验收。 | 计时和九宫格不混入完成项。 |
| 图片/字体 LRU | [缓存实现](../app/src/main/java/org/openleaf/reader/core/BookParser.java#L908)：每本打开的书共享 **4MiB 保留 payload、单项 ≤1MiB 准入**；访问更新 LRU，关闭清零，仅存校验成功资源；冷读存私有副本，命中返回新副本。 | 预算不含对象头、Map/路径元数据、临时缓冲、调用方数组；每书独立预算。超阈值仍走原读取，不放宽 ZIP/字体限制。 |

缓存 **41 项契约 PASS**，覆盖边界、访问顺序淘汰、调用方改写隔离、跨书同名隔离、关闭、无效资源及 I/O 失败，见 [缓存契约测试](../core-tests/EpubResourceCacheTest.java) 和 [完整基准方法及限制](resource-cache-benchmark-070.md)。

桌面 JVM 五轮相同工作负载中，每轮一组冷读后重复 300 组图片+字体读取，重复部分 ZIP 展开 **600 → 0**，中位耗时 **545.455 → 19.389ms**，即 **28.13×**。这是桌面资源运输微基准，**不是 Android FPS、帧时间、整书冷启动、排版或电池结果**。首次读取仍展开，完整 ZIP 预检仍保留，不能把热读收益外推到初次打开。

## 6. 集成者提供的本轮验收快照

文档整理没有重跑 Gradle、adb 或设备测试。按本轮集成者已完成记录，手机 **74e7d510 的最终 8 项 instrumentation 全部 PASS**：

| instrumentation | 最终记录 | 验收源码 |
|---|---|---|
| 原书样式 | 页索引 11 / 总页数 28 时切换原书样式仍保持 11/28；真实翻至页索引 12 后样式往返保持 12；末页索引 27 的失败翻页及样式往返保持锚点和页索引 27 | [EpubOriginalStyleInstrumentation](../app/src/debug/java/org/openleaf/reader/EpubOriginalStyleInstrumentation.java) |
| 目录组件 | 4 项 PASS | [TocFastScrollInstrumentation](../app/src/debug/java/org/openleaf/reader/TocFastScrollInstrumentation.java) |
| 实际目录入口 | TXT 220 + EPUB 24 PASS | [TocFastScrollIntegrationInstrumentation](../app/src/debug/java/org/openleaf/reader/TocFastScrollIntegrationInstrumentation.java) |
| EPUB 阅读器 | 14 项 PASS | [EpubReaderInstrumentation](../app/src/debug/java/org/openleaf/reader/EpubReaderInstrumentation.java) |
| 阅读视口 | 18 项 PASS | [ReaderViewportInstrumentation](../app/src/debug/java/org/openleaf/reader/ReaderViewportInstrumentation.java) |
| 原生输入 | PASS | [NativeReaderInputInstrumentation](../app/src/debug/java/org/openleaf/reader/NativeReaderInputInstrumentation.java) |
| 导入导航 | PASS | [ImportNavigationInstrumentation](../app/src/debug/java/org/openleaf/reader/ImportNavigationInstrumentation.java) |
| 批量导入 | 52 项 PASS | [BulkImportInstrumentation](../app/src/debug/java/org/openleaf/reader/BulkImportInstrumentation.java) |

相关 **18 个 JVM 核心测试套件 PASS**；代码见 [核心测试目录](../core-tests/)。这是本轮相关套件的记录，不代表全部历史测试或所有设备矩阵已执行。**模拟器验证仍在进行，没有模拟器通过结论。**

实际私有样本 **20 本：19 本接受，1 本拒绝**；被拒文件缺失 **6 个真实章节**。拒绝来自内容缺失，未降低完整性检查把它计为接受。仅保留汇总数字，不交付私有书籍、书名、路径或 manifest；不外推为所有 EPUB/加密形式/DRM 均兼容。

## 7. 后续与冻结

[渐进优化方案](optimization-plan-070.md) 保留三种选项、固定版本的 GitHub 源码链接。推荐方案 A 的首批位置稳定性和图片/字体缓存已实施；后续补迟到资源、视口、布局/样式矩阵和端到端 Android 性能。方案 B 的会话职责抽取与方案 C 的引擎替换仍为有条件未来路线。计时、点击区、未知私有扩展不标为本轮实现。

本文冻结于上述版本和验收快照。目标 APK 静态研究、OpenLeaf 手机验收、JVM 契约、桌面基准与进行中的模拟器检查互不替代。随源码保留独立实现、原创测试和证据摘要，不携带目标专有实现或私有阅读内容。
