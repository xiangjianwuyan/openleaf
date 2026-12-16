# OpenLeaf 0.70.0 渐进优化方案（实现与后续路线）

更新日期：2026-12-04。当前源码版本为 **0.70.0 / versionCode 82**，见 [版本配置](../app/build.gradle#L41)。**推荐方案 A 的首批已实施：内容定位与排版往返稳定性修复，以及本地图片/字体有界会话 LRU；继续保留现有 WebView 与 EPUB 解析链路。** 本文记录实际机制、已有验收和未来路线；文档整理没有重新运行 Gradle、adb、设备操作或网络研究。目标 APK 静态身份、独立实现与本轮验收汇总见 [可携带研究记录](apk-study-070.md)。

## 1. 当前实现与剩余边界

以下为当前源码及集成者验收快照；源码存在、手机通过、JVM 契约和桌面微基准分别说明，不将其中一种外推为全部设备/格式覆盖。

| 范围 | 当前实现与证据 | 后续边界 |
|---|---|---|
| 内容定位 | [EpubPageLayout.java](../app/src/main/java/org/openleaf/reader/EpubPageLayout.java#L57) 捕获时排除屏外多栏容器，恢复时使用内容路径/文字偏移；[EpubActivity.java](../app/src/main/java/org/openleaf/reader/EpubActivity.java#L1244) 保留样式重排原始锚点，恢复后不反复用页首近似位置覆盖阅读意图，实际翻页后再更新。 | 不重复立项“增加 CFI”。手机已有严格样式往返与翻页回归；更多视口、迟到资源和布局类型仍按样本扩展。 |
| 版式加载 | [字体与视觉就绪](../app/src/main/java/org/openleaf/reader/EpubActivity.java#L275) 检查页面身份/代次，等待真实字体承诺、视觉回调后分页恢复；[字体等待](../app/src/main/java/org/openleaf/reader/EpubActivity.java#L342) 有超时降级。 | 视觉回调不证明未来资源尺寸不再变化；迟到字体/图片造成的二次布局需单独补证。 |
| 图片与字体 | [BookParser.java](../app/src/main/java/org/openleaf/reader/core/BookParser.java#L908) 已有每书共享图片/字体字节 LRU：4MiB 保留 payload、单项 ≤1MiB 准入，访问刷新顺序；只存验证成功资源，返回防御副本，关闭清空。 | 41 项缓存契约 PASS；桌面热读改善不等于 Android FPS 或整书冷启动改善。详见 [基准与限制](resource-cache-benchmark-070.md)。 |
| 导入与显示 | [BookParser.java](../app/src/main/java/org/openleaf/reader/core/BookParser.java#L1663) 显示重读不重复消耗累计导入预算；ZIP 全条目预检与安全限制保留。 | 缓存不放宽签名、字体和路径校验；关闭后仍拒绝读取。实际 20 本私有样本为 19 接受、1 因缺 6 个真实章节而拒绝，仅保留汇总。 |
| 原书样式 | [EpubStyles.java](../app/src/main/java/org/openleaf/reader/core/EpubStyles.java#L145) 与 [资源基准解析](../app/src/main/java/org/openleaf/reader/core/BookParser.java#L1053) 已处理支持范围内的字体、颜色、背景、定位与本地资源。 | 旧研究“颜色/背景/定位被忽略”的前提已过时。原创可比 fixture 已用于设备验收；用户原图的书籍未提供，不声称像素级复现或 EPUB/CSS 完整符合性。 |
| 目录 | [TocFastScroller.java](../app/src/main/java/org/openleaf/reader/TocFastScroller.java#L62) 已实现只滚目录的快拖、预览、指针取消与无障碍进度操作，TXT/EPUB 入口分别回归。 | 快拖不再列作未来首批功能；阅读计时与九宫格留作后续，未知多看私有属性不猜测映射。 |
| 音频 | [AudioProcessorChain.java](../app/src/main/java/org/openleaf/reader/AudioProcessorChain.java#L14) 已有 PCM 处理链；[AudioPlayerActivity.java](../app/src/main/java/org/openleaf/reader/AudioPlayerActivity.java) 有能力区分与生命周期释放路径。 | 后续检查不可见时刷新、停止后归零和旁路说明；不据此宣称完整后台音频架构或本轮新增音频验收。 |

## 2. 固定版本源码证据与可借鉴机制

以下保留原研究阶段已读取的固定版本源码证据。原研究中 GitHub 专用工具未提供，`gh --version` 返回 `gh: command not found`；曾使用公开 API、raw 源码及只读 `git ls-remote`，遇限流后按明确路径读取源码。本次文档收尾未重复网络请求。版本只是核查基线，不宣称最新；未运行对方项目，也未审计其全部历史、最近 30 天 PR 或三个月缺陷。

### 2.1 Readium Kotlin Toolkit / Navigator：位置模型与加载分层

固定版本 **3.1.2**（标签接口可取）。实际读取：

- [Locator.kt 源码](https://raw.githubusercontent.com/readium/kotlin-toolkit/3.1.2/readium/shared/src/main/java/org/readium/r2/shared/publication/Locator.kt)：位置对象包含资源 `href`、片段、资源内进度、全书进度、文字前后文。说明持久位置不等价于屏幕页码，也能为书签、搜索和高亮共用。
- [R2EpubPageFragment.kt 源码](https://raw.githubusercontent.com/readium/kotlin-toolkit/3.1.2/readium/navigator/src/main/java/org/readium/r2/navigator/pager/R2EpubPageFragment.kt)：`pendingLocator` 延后到页面可用时消费；`onPageFinished` 后再等 `postVisualStateCallback`；`loadLocator` 先文字定位，再 HTML ID，最后进度回退。旧 WebView 分支仍有延迟兜底，不能据此认为任意设备都能精确判断加载完成。
- [EpubNavigatorFragment.kt 源码](https://raw.githubusercontent.com/readium/kotlin-toolkit/3.1.2/readium/navigator/src/main/java/org/readium/r2/navigator/epub/EpubNavigatorFragment.kt)：Navigator 与资源页面分工，并提供首个可见元素定位接口。本次没有核查其每个资源服务与缓存类，不把它称为 OpenLeaf 缓存实现依据。

**应用到 OpenLeaf：** 保留已有 CFI，建立“持久内容位置”和“当前布局页码”的明确语义；只有用户实际导航后更新持久意图。重排、重绘和恢复不应逐轮将旧锚点替换成新页顶部。未来可增加资源路径、定位格式版本及短文本上下文作为结构变化的恢复辅助，但不是这轮缓存所需数据库迁移。

### 2.2 KOReader：用户意图锚点与重排缓存失效

固定版本 **v2025.10**，实际读取 [readerrolling.lua](https://raw.githubusercontent.com/koreader/koreader/v2025.10/frontend/apps/reader/modules/readerrolling.lua)。模块开头明确指出页码/百分比在横竖屏和阅读模式切换中无法保存真实位置，**保存内部 xpointer，仅在显式翻页时改变，非翻页重绘使用保存值**；`onReadSettings` 读取 `last_xpointer`，旧百分比仅兼容回退；部分重排路径调用 `resetCallCache()` 清理无效布局信息。

**应用到 OpenLeaf：** 这是反复切换字号/模式后逐次漂移的直接同类机制依据。不能搬用 KOReader/CREngine 的 xpointer 或缓存对象；OpenLeaf 仍用自己的 DOM 路径/偏移，单独标明用户翻页、目录跳转与系统重排事件。缓存资源字节与缓存分页结果要区分，字体/视口变化只使后者失效。

### 2.3 LibreraReader：提示性工作不能长时间阻塞界面

固定提交 **8f15e300d708a0b25a852ec6876bec4651f18d21**。实际读取 [TempHolder.java](https://raw.githubusercontent.com/foobnix/LibreraReader/8f15e300d708a0b25a852ec6876bec4651f18d21/app/src/main/java/com/foobnix/sys/TempHolder.java)：`lockForHint()` 在后台可等待文档锁，在主线程只尝试 **200ms**，失败则放弃位置提示文本，避免重页面绘制导致提示功能冻结界面。

**应用到 OpenLeaf：** 只借鉴“可选提示与核心阅读分级”。目录预览、状态统计、非关键资源诊断不能扩大持有 `archiveLock` 的范围，也不能为了填充预览而在界面线程解析整章。此文件不是 EPUB 分页实现，本研究不将该 200ms 值直接搬入 OpenLeaf。

### 2.4 VeneraX：缓存需要显式预算，也需要反例审查

固定提交 **97aa13c68c0de5dbef3fc6efb8a384d410e880a8**，通过远程 HEAD 解析并以提交地址获取 [lib/network/cache.dart](https://raw.githubusercontent.com/Kyosee/VeneraX/97aa13c68c0de5dbef3fc6efb8a384d410e880a8/lib/network/cache.dart)。实现使用内存 Map、约 **10MiB** 总预算、单项小于 **1MiB**、时间与请求/响应头检查，并能显式清除。

**不能照搬的细节：** `setCache` 在加新项前按旧 `size` 淘汰，可能插入后短暂超预算；读取不刷新顺序，不能称为严格 LRU（最近最少使用淘汰）；头比较还忽略授权类字段。OpenLeaf 本地书籍不需要 HTTP 时效/HEAD 校验，应采用每本打开会话独立、规范路径键、插入前按“旧总量−替换项+新项”判断的字节 LRU。此反例使“有预算”落实成可断言的上限，而不是复制看似相似的网络缓存。

### 2.5 XY-Music-Mobile：能力降级与生命周期要显式

固定提交 **52d9662aae8ad03a49eb15b2cf074ebdbe66e46e**，通过远程 HEAD 解析并以提交地址实际读取：

- [song_transition.dart](https://raw.githubusercontent.com/kaishui-server/XY-Music-Mobile/52d9662aae8ad03a49eb15b2cf074ebdbe66e46e/lib/src/player/song_transition.dart)：增益曲线为纯函数，`auxTransitionExitReason` 集中列出暂停、加载、重建、DSP/视频接管、目标越界、音源变化等退出条件。只证明规则存在，本次没有追通大型播放器文件中每个调用点。
- [player_ui_activity.dart](https://raw.githubusercontent.com/kaishui-server/XY-Music-Mobile/52d9662aae8ad03a49eb15b2cf074ebdbe66e46e/lib/src/player/player_ui_activity.dart)：通过 `acquire/release` 提供播放页可见状态；注释说明消费者用其选择刷新档位，本文件本身不证明消费者实际按注释频率工作。
- [visualizer_source.dart](https://raw.githubusercontent.com/kaishui-server/XY-Music-Mobile/52d9662aae8ad03a49eb15b2cf074ebdbe66e46e/lib/src/player/visualizer_source.dart)：有启动/停止状态、订阅清理、数据陈旧后归零、FFT 失效时波形降级；波形降级还含时间造型，不能称为同等精确频谱。

**应用到 OpenLeaf：** 音频已有处理链，未来只检查不可见时是否停止高频 UI 刷新、停止/切源后频谱是否归零、旁路时能力说明是否准确。首批不引入麦克风权限、混音会话采集或双实例播放。本方案不复制源码、私有样式或素材。

## 3. 结合既有学习报告的取舍

- [Cmbok 与多看静态研究摘要](apk-study-070.md) 保留两个实际本地 APK 的身份、散列与证据层次；没有目标运行验证。Cmbok 的“拖动只滚目录、点击才跳转、搜索禁用”已独立实现；番茄钟和九宫格仍为功能扩展，不排入本轮完成项。
- 多看的 native 接口、原书样式调用与 CSS 词汇分别记录为结构/指令事实和词汇事实；未知 `duokan-*` 语义未恢复，不按字面转换。当前 OpenLeaf 已落实标准样式/资源链路并用原创 fixture 验收，不能照旧研究前提重新声称颜色/背景/定位仍被忽略。
- 用户参考图原书未提供，原创可比 fixture 验证相同机制，不作像素级复现承诺。“原书样式”与“固定布局”是两个维度；CSS 多栏重排不等于完整标准固定布局。更换引擎也不会自动解决旧进度迁移、样式优先级与生命周期竞态。

## 4. 三种方案的成本收益对比

以下为单名熟悉项目工程师的设计估算，含代码与针对性回归，不含等待设备、样本补齐或发布流程；不是本次已投入工时，也不是性能实测。

| 方案 | 范围与收益 | 成本估算 | 二阶影响与风险 | 结论 |
|---|---|---|---|---|
| A：现有链路渐进加固 | 首批定位幂等性修复 + 图片/字体会话缓存已实施；下一阶段补迟到资源重排验收。直接改善反复排版与重复资源读取。 | 原首批设计估算约 2–4 人日；后续估算 2–4 人日，不作为实际投入记录 | 少量明确状态和缓存预算；不新增引擎依赖。边界是仍受当前净化器和 WebView 多栏能力约束。 | **推荐；首批已实施并有相关手机/JVM验收。** 后续继续按样本扩展，可分别回归、回退。 |
| B：先重构阅读会话 | 将资源供应、位置持久化、布局协调抽成独立会话与版本化模型，再做缓存/重排。长期降低 Activity 认知成本，方便不同入口复用。 | 约 8–15 人日 | 迁移异步回调与存量书签易产生新竞态；若先抽象再证明缺口，短期读者收益延后。 | 作为 A 稳定后的定向演进，禁止先做大拆分再修已知漂移。 |
| C：接入 Readium 等替换 EPUB 导航 | 获得成熟出版物/导航抽象，更适合未来标准布局、复杂选择与辅助功能需求。 | 原型约 3–6 周，完整旧进度/书签/样式迁移另算 | 需要依赖、UI/手势、净化与资源政策、存储迁移、WebView差异重新验收；不能保证多看私有扩展。 | 当前不采用。只有 A 的样本矩阵证明存在不可局部解决的标准兼容性瓶颈，再独立立项。 |

反对 A 的最强理由是“小补丁可能继续把状态堆进 Activity”。应对方法是给首批限定两条可验证契约，而不是继续堆布尔变量：资源缓存是书籍会话资源；位置恢复区分用户意图和当前布局。若补丁无法清楚表达此边界，局部抽取相关状态即可，不顺带迁移全阅读器。

## 5. 推荐首批的具体机制与数据约束

### 5.1 已实施：图片/字体有界会话 LRU

实现见 [BookParser.java](../app/src/main/java/org/openleaf/reader/core/BookParser.java#L908)，测试见 [EpubResourceCacheTest.java](../core-tests/EpubResourceCacheTest.java)，实测方法见 [资源缓存报告](resource-cache-benchmark-070.md)。原建议的 16MiB/2MiB 已由实际实现的 **每书 4MiB / 单项 1MiB** 取代。

- 层次：同一打开的 `IllustratedBook` 共用图片/字体 payload 缓存，以令牌解析得到的规范 ZIP 路径为键。书籍实例隔离同名资源，只存通过 MIME/签名/大小检查的成功结果；无效或失败读取不缓存。命中仍保留 MIME/签名验证。
- 预算：保留字节数组 payload 总计不超过 **4,194,304 字节**；单项 **≤1,048,576 字节** 才准入。大项仍按原有有界路径读取返回，不缓存且不逐出有用小项；原有 8MiB 字体上限和 ZIP 安全限制保持。4MiB 不含 Map/路径/数组对象头、冷读临时缓冲及调用方活跃数组；每个同时打开的书籍各有预算。
- 淘汰和所有权：access-order `LinkedHashMap` 的命中刷新最近使用顺序；插入前淘汰至新 payload 总量不超上限，已有键不重复插入计数。冷读将 clone 存入私有缓存，命中返回 fresh clone；公开数组属于调用方，改写不能污染缓存。没有把共享返回数组假定为只读。
- 并发与失效：现有 synchronized 公共方法串行访问；不引入无界预取、Bitmap 或 WebView 缓存。关闭先清空计数与条目，再关 archive，即使 archive 关闭异常也不保留缓存；所有读取先检查会话仍打开。字号/主题/视口不使原始字节失效，书籍打开期间假定归档稳定，文件变更需重新打开校验。没有磁盘缓存或数据库变更。
- 验证：**41 项契约 PASS**，包含精确上限和准入边界、LRU、调用方改写、跨书隔离、关闭和失败恢复。桌面五轮每轮 300 组重复图片+字体请求，实际 ZIP 展开 **600→0**；重复块中位 **545.455→19.389ms，28.13×**。冷读仍需首次展开且增加防御副本，独特/大项/超预算扫描可能无收益。没有 Android FPS、GC、总堆、整书冷启动或电池收益结论。

### 5.2 已实施：排版往返与定位意图保护

- 内容位置仍为章节、DOM 路径和文字偏移；页码/滚动是布局回退，不重复增加另一套 CFI。捕获过程核对元素真正可见，避免多栏绘制偏移使屏外 wrapper 获胜，见 [EpubPageLayout.java](../app/src/main/java/org/openleaf/reader/EpubPageLayout.java#L57)。
- 样式重排前保留原始锚点，恢复后在同一页面/坐标保持该意图；连续重排复用它，保存不立刻用新页首近似锚点覆盖。成功实际翻页释放该恢复状态，后续用户导航可推进阅读意图，见 [EpubActivity.java](../app/src/main/java/org/openleaf/reader/EpubActivity.java#L1244)。
- 读取、JavaScript、字体承诺、视觉回调仍核对页面身份和代次；保存 CFI 与其页码关联，避免旧页锚点压过新页码或旧章回调污染新章。字体等待和视觉回调后才分页/恢复；失败保留可靠位置，不能用缓存收益抵消位置回归。
- 手机最终原书样式验收记录为：**页索引 11 / 总页数 28 时切换原书样式仍保持 11/28；真实翻至页索引 12 后样式往返保持 12；末页索引 27 的失败翻页及样式往返保持锚点和页索引 27**。11、12、27 是页索引，28 是总页数，不是断言或操作次数；相关手机和 JVM 验收见下节。这里说明已实现机制和已通过样本，不扩大为任意布局与设备都稳定。

### 5.3 后续设计：小型布局完成协调

在现有字体等待基础上，按真实样本需要引入“字体已决 + 相关图片尺寸已决 + 视口稳定 → 分页 → 恢复 → 核对”的单次完成流程；超时记录明确降级结果。迟到资源只在确实改变布局时触发有限重排，继续使用同一用户意图，不每次累积新锚点。先测量图片是否已经在页面完成前稳定，避免无证据再加一套固定延时或无限观察器。

```mermaid
flowchart LR
    A[打开书籍会话] --> B[校验路径与资源]
    B --> C{会话字节缓存命中}
    C -->|是| D[返回调用方资源副本]
    C -->|否| E[有界读取并校验]
    E --> F[按预算缓存或直接返回]
    F --> D
    D --> G[现有字体与视觉就绪流程]
    G --> H[分页并恢复原内容位置]
    H --> I[核对当前代次与实际位置]
```

## 6. 分阶段验收与退出条件

| 阶段 | 必须留存的证据 / 通过条件 | 不通过时的处理 |
|---|---|---|
| P0：首批资源缓存 | 同资源连续读字节一致，命中不再展开 ZIP；替换与淘汰后的计数正确；总占用从不超过最终预算；超大单项可读但不缓存；损坏/未知 token 不缓存；两书同名资源隔离；关闭后释放且读取失败；重复章节/背景/字体和预览不影响原安全拒绝行为。记录底层读取次数与缓存字节，不能只凭计时判断命中。 | 单独撤回缓存路径，保留原校验读取；不改 EPUB 安全阈值迁就测试。 |
| P0：分页根因回归 | 对同一内容位置连续“捕获→恢复→捕获”至少 20 次不逐次退页；字号 A→B→A、分页↔滚动、横竖屏、章末跨章与书签返回后，原文字位置仍处于目标页可见区域；只有用户操作才推进阅读意图；旧章回调不能改新章存档。页数因排版变化允许改变，不能以页码相等代替文字位置断言。 | 保留可靠位置，先修捕获/恢复幂等性；缓存性能提升不能抵消进度回归。由主线程执行设备验收。 |
| P1：布局与样式矩阵 | 合法自制 EPUB 覆盖外链/内嵌/行内样式、相对 CSS 背景与字体、透明叠图、跨页长段、空白页、慢/坏字体、无字体、迟到图片。核对资源成功路径、布局矩形、可见锚点与截图，完成一次无资源泄漏的切书/销毁。 | 先限定具体不兼容属性/样本，记录标准重排和固定布局区别；无证据不做多看私有属性映射。 |
| P2：性能与职责收敛 | 同设备、同书、同 WebView 版本至少 30 次冷/热操作，分别报告解析耗时、等待耗时、首个可阅读时刻和缓存占用的中位数/95分位。资源读取次数下降是缓存机制门槛；体验收益依据端到端结果决定。只抽取反复出现的状态职责。 | 冷启动若由全书预检/标题扫描主导，明确缓存主要改善热读，不以热读数字宣称冷启动优化；再单独评估元数据策略。 |
| P3：音频与远期选型 | 核对页面不可见后的刷新次数、停止后频谱归零、非 PCM 旁路说明、暂停/跳转/切源/重建后的资源释放。只有真实兼容性样本证明现有导航无法满足目标时，才比较替换引擎的独立原型。 | 不把另一项目的频谱降级或后台声明等同于 OpenLeaf 已实现；不为视觉效果新增权限或双引擎。 |

首批未新增数据库表、网络接口、账号权限或后台权限。存量偏好键和 CFI 格式保持兼容；将来真正需要持久格式升级时再做版本字段、旧值读取与失败回退。上表 P0 是已实施机制必须保持的契约，P1/P2/P3 是后续扩展矩阵与退出条件，不把整张路线图写成本轮全部通过。

### 本轮已完成的验收与仍在进行的检查

- 手机 **74e7d510：最终 8 项 instrumentation 全部 PASS**。原书样式在页索引 11/总页数 28 时切换后仍为 11/28，真实翻到页索引 12 后样式往返仍为 12，末页索引 27 失败翻页与样式往返仍保持 27；目录组件 4；真实 TXT 220 + EPUB 24；EpubReader 14；ReaderViewport 18；NativeInput PASS；ImportNavigation PASS；BulkImport 52。完整项目与源码链接见 [本轮验收快照](apk-study-070.md#6-集成者提供的本轮验收快照)。
- 相关 **18 个 JVM 核心测试套件 PASS**；资源缓存独立 **41 项契约 PASS**。实际 **20 本私有样本：19 接受，1 因缺失 6 个真实章节而拒绝**；不分发书籍、标题、路径或私有 manifest。
- 桌面热读实际 ZIP 展开 **600→0**，中位 **545.455→19.389ms，28.13×**，只解释相同桌面资源读取工作负载，不作为 Android FPS、冷启动或端到端收益。
- **模拟器验证仍在进行，没有模拟器通过结论。** 原书截图对应 EPUB 未提供，使用原创可比 fixture，未作像素级复现。以上为集成者提供的最终手机/JVM记录及已读取的缓存基准，文档整理未重跑构建或设备命令。

## 7. 本报告完成边界

保留此前实际核查的五个公开仓库固定版本/提交源码与许可，不重新联网或重复研究。OpenLeaf 已实施首批位置稳定性、原书样式/资源链路、目录快拖与 4MiB/1MiB 资源 LRU；后续保留迟到资源、布局矩阵、Android 性能和职责抽取路线。没有复制目标 APK 的专有代码或素材，没有声称全仓审计、目标 APK 运行验证、全部标准兼容或模拟器通过。本文与 [APK 研究记录](apk-study-070.md) 在当前 0.70.0/code82 快照冻结，所有本地链接留在交付源码内。
