# OpenLeaf 0.71.0 EPUB 与中文排版优化

本次以用户提供的 0.71.0 源码包为基线，落实《OpenLeaf-EPUB排版-合并补丁方案》和《OpenLeaf-中文排版禁则-落地方案》，并修复图文 EPUB 首章显示前逐章解析整本正文的问题。版本号保持 0.71.0；交付 APK 为 `.localreaderqa` 调试包。

## 已实现的行为

- 分页模式为 EPUB 正文背景加入 `background-attachment:fixed!important`；CSS 清洗器允许安全的 `fixed`、`scroll` 值。
- 增加每本书独立、默认关闭的“中文衬线字体回退”。只对明确的宋体/仿宋/楷体等字体族，且没有明确黑体族、末项为未加引号的 `sans-serif` 时替换末项为 `serif`。参数随本次渲染传入，避免全局开关串书。字体实际字形仍由系统字体与书内字体决定。
- 增加每本书独立、默认关闭的“原书排版优先”。开启时启用原书 CSS 和衬线回退，行距、段距设为原样；取消普通模式对正文最大宽度、图片自动高度与 figure 边距的覆盖，保留图片不超宽等必要约束。已有全局行距/段距/页边距作为尚未单独配置书籍的默认值，后续改动写入本书。
- 将安全的 `duokan-text-indent` 规范化为 `text-indent`。
- 原生 TextView 阅读器增加三项默认关闭的高级选项：连续标点压缩、中英混排边界各四分之一 em 间距、严格禁则。使用 Span，不插入空格或零宽字符，不改变原文 UTF-16 索引。严格禁则使用真实 Android API `setLineBreakStyle`，API 33 以下保留系统默认且禁用该控件。基础避头尾由系统负责，本次不加入标点悬挂。
- 图文阅读改用 `openIllustratedForReading`：先取 OPF/目录标题和占位标题，解析实际目标章节后显示；目录缺少标题时分批补齐，渲染时复用同一次 SAX 事件收集标题。原 `openIllustrated` 保留 eager 行为，导入与其他调用方不被整体改写。

## 性能对照

同一台电脑、JDK 17、`-Xmx768m`，两本各 300 章、每章 600 段的生成样书。原版使用原始源码编译的类；优化版使用本次源码。每本运行 7 轮，下表热身后中位数取第 2–7 轮。计时覆盖打开 ZIP、实际展开校验和首章清洗完成，**不包括 Android Activity/WebView 首屏和 SAF 复制**。

| 样书 | 原版热身后中位数 | 优化版热身后中位数 | 减少 | 首轮原版 → 优化版 |
| --- | ---: | ---: | ---: | ---: |
| 无 TOC | 322.53 ms | 48.48 ms | 85.0% | 873.50 → 232.11 ms |
| 有 TOC | 337.72 ms | 48.10 ms | 85.8% | 851.77 → 219.15 ms |

优化没有删掉真实 ZIP 解压检查：条目数、规范路径和重复项检查、单项 128 MiB/总展开 512 MiB 上限、正文读取 32 MiB 上限、加密检查、XML/DTD 防护与 HTML/CSS 清洗仍执行。普通后续章节的 XML 损坏改为请求该章时报错；旧 eager 入口仍在开书时检查全部章节。大型图片包仍须完成安全校验，因此实际加速幅度随书籍构成变化。

## 验证与重跑

- 原版导入/EPUB 兼容测试 18 项通过；扩展后的回归覆盖 24 项，包括恶意 ZIP/XML、孤立加密声明、原书 CSS、资源缓存、字体选项隔离、按需打开、ParagraphReflow、选区原文映射与 CFI。
- `assembleDebug`、`assembleDebugAndroidTest`、`lintDebug` 已通过。最终 lint 为 0 Error/Fatal、227 Warning；本次没有把整个旧项目的警告清零。修复了本次构建暴露的已有 API 26 兼容问题：ProgressBar 使用 View 的 `setMinimumHeight`，已有运行时 API 29 保护的两项 debug instrumentation 补充相应注解。
- 用户连接的真机（Android API 37）三组自动检查通过：实际 WebView 字号 22→14、分页、背景 fixed、原书图片高度 120px、字体回退与 A/B 书设置隔离；并在字号变化后及显式 CFI 恢复完成后，检查原 CFI 对应字符的 DOM Range 仍与视口相交，避免只检查 CFI 非空而遗漏进度错误；实际 TextView 标点测量与间距；ReaderActivity 设置草稿取消/应用、严格禁则与 Selection/高亮/原文映射。测试仅清理自己创建的书和样本，并恢复阅读设置。
- 独立审查分别覆盖解析安全/性能、CSS、中文 Span 与 Activity 接线。已修复目录标题刷新重置滚动位置、原书开关重建设置框的生命周期问题。

在 Windows Bash 中运行 JVM 回归：

```bash
bash validation/run-import-compat-tests.sh
```

使用本地 JDK 17、Android SDK 36 和 Gradle 8.13 或项目 Gradle wrapper 构建：

```bash
gradle -PlocalReaderQa -Pandroid.overridePathCheck=true assembleDebug assembleDebugAndroidTest lintDebug
```

`android.overridePathCheck` 仅用于 Windows 非 ASCII 路径。构建环境需正确设置 SDK 路径；常规英文路径可省略此参数。设备测试安装这两个构建产物后执行：

```bash
adb shell am instrument -w -r org.openleaf.reader.localreaderqa.test/org.openleaf.reader.EpubOptimizationInstrumentation
```

性能探针在 `core-tests/EpubOpenBenchmark.java`，参数为 `generate <file> 300 true|false`、`legacy <file>`、`reading <file>`。探针分别链接原版和优化版编译产物即可重复比较；原版没有 `reading` 方法。

## 验证边界

真机自动化检查了样书的实际布局、渲染状态与选区 API。它不等于跨所有 OEM/WebView 的视觉验收，也没有模拟手指拖动选择柄。系统 `serif` 的中文外观和严格禁则效果依设备字体/排版引擎而异。中英间距的 ReplacementSpan 使用当前 Paint 度量；自定义字体缺少中文字形时的 fallback 行高仍需要相应字体样本做视觉检查。此次未发布到应用商店，未更改生产包导出权限。

## 主要源码位置

- `app/src/main/java/org/openleaf/reader/core/BookParser.java`：按需打开、标题解析、每次渲染的字体选项。
- `app/src/main/java/org/openleaf/reader/core/EpubStyles.java`：字体族匹配、背景属性与私有缩进规范化。
- `app/src/main/java/org/openleaf/reader/EpubActivity.java`、`EpubPageLayout.java`：设置、CSS、目录渐进标题与分页。
- `app/src/main/java/org/openleaf/reader/CjkTypography.java`、`core/PunctuationCompactor.java`、`ReaderActivity.java`：原生中文排版与设置。
- `app/src/androidTest/java/org/openleaf/reader/EpubOptimizationInstrumentation.java`：真机检查。
- `validation/epub-optimization/`：本次基准与设备测试记录。

原始源码压缩包保持不动，是回滚基线。本次源代码包剔除 `.git`、构建目录、Gradle 缓存、设备用户数据与本机 SDK 配置；保留源码、原项目依赖、测试和本次验证记录。
