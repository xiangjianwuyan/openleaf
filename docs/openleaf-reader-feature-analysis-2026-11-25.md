# 静读天下 / 多看阅读本地阅读功能对照与 OpenLeaf 落地记录

日期：2026-11-25  
基线：用户提供的 `openleaf-0.33.0-source-docs.zip` 中 `openleaf/` 源码。  
分析对象：用户提供的静读天下专业版 10.8 与阅读 6.3.4.1 APK。

## 结论

OpenLeaf 0.33.0 源码已经覆盖了本次列出的主要能力：SAF 文件/目录导入、TXT/MD/EPUB/PDF/MOBI/AZW3 阅读、章节目录筛选、用户字体、排版预设、段落重排及 TXT 自定义章节规则。本轮没有从闭源 APK 移植代码或资源；基于现有 OpenLeaf 模块做了一个针对 TXT 章节正则的安全加固：拦截常见嵌套重复、重复分支与反向引用，并新增纯 JVM 测试。

## APK 静态检查范围与证据

本次只读取 APK 包元数据及编译资源字符串（`aapt dump badging`、`aapt dump permissions`、`aapt dump strings`），没有反编译或复用程序代码、布局、图片、字体等资源，也没有在设备上逐页操作应用。因此，下表的字符串只能证明 APK 中存在相应 UI 文案/资源，不能单独证明所有版本、设备或场景下的实际行为。

| 应用 | 包元数据 | 与本地阅读相关的资源证据 | 适合借鉴的产品方向 |
|---|---|---|---|
| 静读天下专业版 10.8 | `com.flyersoft.moonreaderp`，versionName `10.8`，target SDK 36 | TXT 正则提取章节；目录/章节列表；字体名称、字体替换、字体目录；行距、段距、左右边距、首行缩进；选定目录自动导入书籍；文本编码选项。APK 资源也含 PDF 大纲相关文案。 | 将“章节识别规则”放在目录入口附近；规则有预览、用户字体可管理、排版项能组合保存；导入支持显式选择文件夹。 |
| 阅读 6.3.4.1 | `com.duokan.r`，versionName `6.3.4.1`，target SDK 29 | 资源字符串出现本地书导入、本机书籍扫描/浏览、智能导入、目录分组导入与导入确认；有 TXT/EPUB/PDF 书籍计数和阅读时打开目录等提示。静态字符串未能确认其自定义字体或 TXT 正则规则的具体实现。 | 将导入过程拆成“选择范围 → 扫描 → 核对结果/分组 → 确认”，并把本地书与在线书籍的来源区分清楚。 |

注：这两个 APK 是闭源商业产品；上表是基于资源证据归纳的功能形态，不是其内部实现说明。特别是多看阅读部分，不从资源名推断其扫描算法、章节解析算法或存储模型。

## 对照 OpenLeaf 现有实现

| 能力 | OpenLeaf 0.33.0 落地点 | 边界与设计取舍 |
|---|---|---|
| 单文件与批量导入 | `MainActivity` / `PickerImport` 使用系统文档选择器；`FolderImportActivity` / `DirectoryScanner` 扫描用户明确授权的目录；`BookStore` 做格式校验、哈希去重和来源登记。 | 当前导入优先登记原文件 URI，不复制常规书籍内容；授权失效、原文件移动或删除后需重新关联。没有使用“管理所有文件”权限。 |
| 文本与电子书格式 | `BookParser` 负责 TXT/MD、EPUB；`PdfActivity` 使用系统 `PdfRenderer`；`MobiNative` 提供无 DRM 的 MOBI/AZW/PRC/AZW3 桥接。 | PDF 是逐页查看，暂无文本层搜索/OCR；不解密 DRM。EPUB 是白名单安全子集，不执行书内脚本，也不加载外部字体/图片。 |
| 目录定位 | `TextChapterIndexer` 建立流式 TXT 章节缓存；`ReaderActivity.contents()` 构建章节列表、标题筛选与当前章定位；`ChapterOutline` / `TocFilter` 支持层次展示与过滤。 | 目录来自解析后的章节元数据；检索标题不扫描正文，不需要为每次筛选重新解析原文件。 |
| TXT 章节识别 | `ChapterRule` 提供保守/标准/宽松/自定义规则；自定义正则可预览命中数，应用后在后台重建索引，并复用章节 source offset/阅读锚点恢复位置。 | 默认为保守档；自定义规则只增量补充既有标题识别。额外章节规则只影响 TXT/MD，不改变 EPUB 的 OPF spine 顺序。 |
| 字体替换 | `ReaderFonts`、`FontLibrary`、`FontResolver` 与 `FontManagerUi` 管理 SAF 导入的 TTF/OTF 字体、收藏、预览、全局默认和按书设置。 | 字体只作用于 TXT/MD 的正文 TextView；不替换 EPUB 原书字体，不随应用下载字体。 |
| 排版与智能重排 | `ReaderStyle` / `ReaderPresets` 组合紧凑、标准、宽松、小说、漫画五种预设；支持行距、段距、字距、页边距、对齐、缩进和简繁。`ParagraphReflow` 合并硬换行、折叠多余空行并生成偏移映射。 | 段落重排默认关闭，仅对 TXT/MD；偏移映射用于尽量维持搜索高亮、标注和阅读锚点。默认预设保持旧默认值，降低升级后排版突变风险。 |

这些落地点均是 OpenLeaf 自有 Java 代码；采用的是常见阅读器交互概念，不复制 APK 的实现代码、文案、样式、字体或图像。

## 本轮实现：TXT 章节规则的回溯保护

Java `Pattern` 没有可直接设置的单次匹配超时。TXT 可能有大量行，而自定义规则会逐行运行，因此嵌套重复等模式可能让索引线程长时间回溯。本轮在 `ChapterRule.validateRegex()` 与构造自定义模式时增加保守的结构扫描：

- 拒绝常见嵌套重复，例如 `(a+)+`；
- 拒绝被重复的歧义分支，例如 `(a|aa)+`；
- 拒绝数字/命名反向引用；
- 忽略字符类及 `\Q...\E` 字面引用中的元字符；
- 对旧偏好中不安全或超过长度上限的模式采取不匹配该自定义规则的降级，仍保留保守章节识别。

这是针对常见回溯风险的结构检查，不是正则复杂度证明，也不等于所有 Java 正则都具备确定的最坏运行时间。遇到复杂需求时应优先简化规则。

新增纯 JVM 回归覆盖危险模式拒绝、常见中文标题规则、未重复分支、字符类/引用字面量以及危险旧配置降级：`ChapterRuleTest`。章节结构/缓存的索引回归仍由 `TextChapterIndexerRuleTest` 覆盖。

## 验证与下一步

- 使用 JDK 17 编译纯 Java core，并运行 `ChapterRuleTest`、`TextChapterIndexerRuleTest`、`ReaderPresetTest`、`ParagraphReflowTest`、`TocFilterTest`、`BookParserEncodingTest`、`TextChapterIndexerTest`、`BookParserTest`：**81 组检查通过**。
- Gradle 8.13 执行 `assembleDebug lintDebug`：**BUILD SUCCESSFUL**；生成 7,394,058 字节的调试 APK，APK v2 签名校验通过。Lint 没有阻止构建的错误。
- 仍需在 Android 设备/MuMu 对章节规则设置页做交互验收，尤其是错误提示、规则保存、重建目录期间取消/退出及阅读位置恢复。
- APK 资源静态检查不能替代运行时行为验证。后续如需进一步比较导入交互，应使用测试书和受控设备逐项验证，避免将竞品文本或测试个人书籍内容混入仓库。
