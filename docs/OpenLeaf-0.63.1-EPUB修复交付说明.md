# OpenLeaf 0.63.1｜EPUB 翻页、解析兼容与正文遮挡修复

> 基线：你提供的 `deliverables/openleaf-0.63.0-debug.apk`（0.63.0 / vc75，main 源码树）。
> 交付：`deliverables/openleaf-0.63.1-debug.apk`（0.63.1 / vc76，包名签名同 0.63.0，可直接覆盖安装）。
> 结论：三个报告问题都已修复并在真机验证；**未取得你截图里的原始 EPUB**，解析修复只对"同类问题"负责，不宣称那几本书 100% 可读。

## 1. 你报的三个问题 → 根因 → 修法

### 1.1 只能上下滚动、没有翻页

**根因**：0.63.0 的图文阅读器（`EpubActivity`）只有"上一章／下一章"，正文就是一个竖向滚动的 WebView，没有任何分页状态。

**修法**：新增 `EpubPageLayout`（受信脚本 + CSS 多列），按可视宽高把每个 spine 切成页：

- 默认 **左右分页**：左右划动、点底栏"上一页／下一页"逐页阅读；页内位置同时记录页码与文字锚点（CFI，含段内字符偏移）。
- 章节末尾继续翻页会**自动换章**；换章后往回翻，**落在上一章最后一页**（不是章首）。
- 设置里保留 **上下滚动** 模式（"样式、位置与翻页方式"里切换），两种模式都记住各自位置。
- 顶部状态改为 `1 / 2 · 3/101 页 · 第X章`，页码可见。

### 1.2 正文被底部操作栏挡住

**根因有两个，都在真机上复现并测量确认**：

1. WebView 没有启用宽视口，`window.innerHeight`（2678）和文档实际高度（669）不一致，分页高度按错的值计算，每页多排一行，最后一行正好被底栏切掉。
2. 分页内容高度没有按"底栏之上的可用高度"取整到整行。

**修法**：启用 `setUseWideViewPort/setLoadWithOverviewMode` + `width=device-width,initial-scale=1,maximum-scale=1` 视口；分页高度改用 `document.documentElement.clientHeight` 按行高取整；根布局改为单一窗口 insets 所有者（Android 15+ 边到边也留出系统栏）。

真机验证（1200×2608，Android 17）：`innerHeight=669 / 文档=669 / 内容=617`，最后一页最后一行完整可见，底栏之上留白干净（见 `evidence-epub-0631/final-page1.png`、`final-restored.png`）。

### 1.3 EPUB 解析失败（mismatched tag / 资源 URI 无效）

**根因**：

- `BookParser` 用同一个严格 SAX 解析所有 XML，正文里常见的错配／省略结束标签（`<p><b>甲</p>乙</b>`）直接判失败。
- 资源路径走 `new URI(reference)`，**文件名里带原始空格**（如 `用奴役球捕捉娘化宝可梦… 1.opf`）会抛 `URISyntaxException` → "EPUB 资源 URI 无效"。

**修法**（`BookParser`）：

- 正文新增独立入口 `parseContentXml`：先做严格预检，**只有正文 XHTML/HTML** 预检失败时才做**有界修复**（错配/缺失结束标签、可选 `<p>/<li>/<td>/<h1-6>` 结束、void 元素、带引号或不带引号的属性），再交回安全 SAX；OPF / container / NCX / encryption **仍然严格**，不修复。
- 保留全部安全边界：禁 DTD/实体/外部实体、禁外链与路径穿越、单项与总展开大小上限、嵌套深度上限；修复输出额外限 48Mi 字符。
- 资源路径只在 URI 解析前把原始空格转成 `%20`，其余（scheme、authority、query、`..`、控制字符）照旧拒绝。
- XML 报错现在附带 **ZIP 内文件名**，例如 `EPUB 资源 OEBPS/xxx.xhtml：EPUB XML 解析失败：…`，下次能直接定位是哪一本哪一项坏了。

真机验证：合成的两章 EPUB 故意包含错配标签、缺 `</p>`、中文带空格图片路径，导入并正常分页显示（`final-page1.png` 中"错配标签中文／继续正文"两段都在）。

## 2. 验证

| 层 | 结果 |
|---|---|
| 纯 JVM core 全量（含新增兼容套件） | **88/88 PASS**（`deliverables/epub-fix-coretests-final.log`） |
| 其中新增 `EpubCompatibilityTest` | 15 组：错配/可选结束/void/原始空格中文路径＋CSS/图片/封面/前缀 XHTML/脚本 raw-text/实体与声明拒绝/严格元数据/路径安全/资源错误含文件名/预算上限 |
| Android Lint | `lintDebug` 通过（无 Error） |
| 真机 Android 17（1200×2608） | 导入→分页 1/101→滑动到 2/101→目录跳第 2 章→回翻落在 101/101→杀进程重开仍在 101/101 且画面正确；**上下滚动模式**另测：内容高 59202、宽 360、scrollX=0，连续上滑到第 3/4 段，正文不被底栏截断 |
| 真机解析 | 错配标签正文正常渲染；带空格中文图片路径正常；OPF 坏仍拒绝并报文件名 |

证据目录：`deliverables/evidence-epub-0631/`
- `final-page1.png`、`final-page2.png`：分页与末行不被遮挡
- `final-restored.png`：重启后回到 101/101
- `device-prev-lastpage.png`：跨章回翻落在上一章末页
- `device-settings.png`：设置项
- `qa-save.json` 采样：`page=1 cfi=…s0/0/4/86`、`page=2 cfi=…s0/0/5/150`、`page=100 cfi=…s0/0/143/0`（页码与段内偏移一致）

## 3. 交付物

| 文件 | 说明 |
|---|---|
| `openleaf-0.63.1-debug.apk` | 修复版，0.63.1 / vc76，SHA-256 `4DD7F33ABCE387407F3ECA89D1BF019C7A5F975970097E93195CB8BFB87D4805`，签名与 0.63.0 相同（可直接覆盖安装） |
| `openleaf-0.63.1-from-0.63.0.patch` | 相对 0.63.0 源码树的完整 diff |
| `openleaf-0.63.1-epub-source-changes.zip` | 仅改动的源文件 |
| `epub-0.63.1-change-manifest.json` | 逐文件增删行数 |

## 4. 安装与限制（请务必看）

1. **覆盖安装**：签名与 0.63.0 一致，可直接安装升级，书库与进度保留。若提示签名冲突（说明你装的 0.63.0 不是本次工作区构建的包），需先卸载再装，**卸载会清空应用内书库**。
2. **解析修复的边界**：只对 **正文 XHTML/HTML** 做受控修复。OPF / container / NCX 损坏仍会拒绝（现在会告诉你文件名）。你截图里如果某本失败原因是 OPF 本身错配，本版仍不会放行——请把那几本 EPUB 发我，我按实际样本再判断。
3. **绝对未验证项**：没有你的原始书，我只能保证"同类问题已修 + 合成样本真机通过"，不能保证截图里每一本都变可读。
4. 调试包在 Android 15+ 会弹"16 KB 对齐"警告：来自预编译的 `libopenleafmobi.so`（0.63.0 已有，与本次修复无关，只影响 MOBI 原生库）。
5. 本包为 **debug 构建**，含项目原有的调试入口（`EpubQaBootstrapActivity`，仅调试包、需显式启动，用来导入样书做回归；release 构建不会包含 `src/debug`）。如果不想要，我可以出一个去掉调试入口的干净包。
6. 上下滚动模式已在真机单独验证（见上表）；两种模式共用同一重排与位置锚点路径。
