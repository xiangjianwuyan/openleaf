# OpenLeaf v3 全域 UI 重新设计 · 增量架构设计与有序任务分解

> 架构师：高见远（Gao）· software-company 专家团
> 设计源（唯一）：`OpenLeaf-全域UI重新设计-规格.md`（**最终 296 行**，以 v3 原型为准，含 §2.1「4 档主题映射明细」、§2.1「未来深色探索态」与 §8「覆盖与未覆盖」）、`OpenLeaf-页面设计优化-v3-交互原型.html`（971 行）、`OpenLeaf-页面设计优化方案-v3-0.54.0.md`（354 行）
> 本设计已按最终 296 行规格逐条复核并修订；规格 §8 的 6 项未覆盖/不交付条目**不进入任务表**（见 §5.2）。
> 代码基线：**`main@9952e61`（0.64.0 / vc76，已发布）**
> **只读源码 + 只写本文档；未改源码、未提交、未构建、未碰设备。**

---

## 0. 基线核对与关键工程事实（先读，影响全部任务）

### 0.1 三个必须纠正/知悉的事实

| # | 事实 | 证据 | 对设计的影响 |
|---|---|---|---|
| F1 | **当前工作树 checkout 在 `reader-style-preview@03c229c`，不是 main**。`git branch -avv` 显示 `* reader-style-preview 03c229c`；`main` 仍是 `9952e61` | `git rev-parse HEAD` = `03c229c…`；`git rev-parse main` = `9952e61…` | 本设计**一律以 main 为落点**。若工程师直接在当前工作树开干，会把预览分支的 470+ 行改动带进来 |
| F2 | **`main@9952e61` 上确实没有 `core/ReaderVisualStyle.java`**（团队负责人说法核实为正确）；该文件只在 `reader-style-preview` 分支存在 | `git ls-tree -r --name-only main -- …/ReaderVisualStyle.java` 输出为空；HEAD 上输出为该文件 | 不能"复用/改造"main 上不存在的类；本设计选择在 main **新建正式令牌类**，见 §1.3 |
| F3 | 预览分支的 `ReaderVisualStyle` 是 **3 套 chrome 样式（A 暖灰 / B 冷静 / C 极简）× 4 主题 × 8 角色**，且主题 2/3 的 chrome 是深色表（如 `#18211E`） | `core/ReaderVisualStyle.java:14-40` | 与规格 §0/§2.1「全局外壳保持浅色，4 档只改正文纸与墨」**直接冲突**。不得整类移植；其 debug 样式偏好 `debug_reader_style` 与 `Ui`/`ReaderActivity`/`MainActivity` 的重载一并排除 |

### 0.2 已逐行核对的锚点（禁止编造行号，以下均实测）

| 锚点 | main 真实位置 / 值 | 约束 |
|---|---|---|
| `Ui` 常量 | `Ui.java:18-19`：`BG=0xFFFAFAF9, INK=0xFF27272A, GREEN=0xFF44403C, MUTED=0xFF706A65`；`PANEL=0xFFF2F1EE, LINE=0xFFE7E5E4` | `MUTED`、`PANEL` 是 0.62 A11Y-1 锚点（4.72:1），**值不得改**；`BG`/`INK`/`GREEN`/`LINE` 本轮也不改值，避免未改页面连带漂移 |
| `Ui.button` | `Ui.java:27-33`：13sp medium、48dp 最小命中、`RippleDrawable + shape(PANEL,9dp)` | 保留原签名与 48dp；新主操作另走令牌工厂，**不修改原方法体** |
| 底部 tab | `MainActivity.java:332-346`：`String[] labels={"▤  书库","◎  发现","✧  想法","▦  记录","⚙  关于"}`；窄屏 `navigation.addView(item,Ui.weight())` → 等宽压缩导致双字+空格竖排 | 本轮**只修单行显示**，5 项标签、路由、contentDescription、返回栈、选中逻辑全部不动 |
| 书库页 | `MainActivity.java:400-430`：`Ui.title("书库",28)` + `Ui.primary("＋ 导入")` 同权；无续读主卡；空态在 `:868-895` | B 阶段重排为标题 24sp → 搜索 → 续读卡 → 筛选摘要 → 网格/列表 → 空态 |
| 阅读页 | `ReaderActivity.java:396-413` toolbar、`:485-510` footer；目录按钮为普通 `Ui.button`，强调色在 `:643` 附近用 `Color.rgb(55,79,63)` 散落 | C 阶段改色带 + 1dp divider，目录改 `ACCENT_SOFT 底 + ACCENT 字`，不是实心 primary |
| EPUB 页 | `EpubActivity.java:141-146, 251-259` 顶/底栏同款散落 `Ui.button` | 同款 chrome 令牌；正文纸色/状态栏不跟随（0.52 已结案） |
| 热力图 | `StatsActivity.java` `Heatmap.onDraw`：`Color.argb(alpha,0x4A,0x7A,0x5A)`，alpha `0x14/0x55/0x99/0xFF` | 改为从 `UiTokens.ACCENT` 派生 alpha 色阶（0.18/0.36/0.60/0.90），不硬编码浅绿 |
| `ThemePalette` | `PRESET_COUNT=4`；`clamp/presetPaper/presetInk/presetName/surface/accent/onAccent/selectedContainer/resolve/luminance/ratio/lowContrast/isDark/samePalette` | paper/ink **必须委托它**，禁止在 chrome 令牌里复制 4 档正文色 |
| 焦点回退 | `ReaderReturnFocus.restore(View)`（`:13-33`），窗口获焦后才 `requestFocus` + TalkBack `ACTION_ACCESSIBILITY_FOCUS` | 0.64 基线，C 阶段面板关闭一律调它，**不改此类逻辑** |
| core 门禁 | `validation/run-coretests.ps1`：纯 JVM、JDK17 `--release 17`、 glob `*Test.java` 逐类启动、以 exit code 统计 | 新测试命名必须为 `UiTokensTest.java` 才会被自动纳入 |

### 0.3 规格对比度核算已独立复算（与规格 §2.1 完全一致）

`ink/bg 11.34` · `ink/surface 12.29` · `muted/surface 4.88 PASS` · **`muted/soft 4.25 FAIL`** · `accent/surface 7.50` · `on-accent/accent 7.57` · `accent/accent-soft 6.37` · `line/surface 1.38（仅装饰）` · `paper-ink/paper 9.45`。
另核对规格 §2.1 两组纸色选择器配对（各自用**自己的**墨色，不是主 `paper-ink`）：浅白 `0xFF373A34 / 0xFFFAF9F3 = 10.96`、夜读 `0xFFD6D5C7 / 0xFF242923 = 10.03`，均 PASS。

**4 档主题映射（最终规格 §2.1 新增明细，架构必须照此实现）**：0/1/2/3 档 **chrome 全部取原型 `:root` 浅色值**，不随主题变；暖纸档的暖调**只由正文纸承载**，accent 恒为 `0xFF245E4A`、不得改成别的色相；夜间/AMOLED 的 chrome 仍是浅外壳，只有正文纸/墨走 `ThemePalette.resolve(theme, customBg, customInk)`。EPUB 状态栏跟所在栏背景，不跟 WebView 纸色（0.52 已结案）。

**未来深色探索态（规格 §2.1 独立表，仅记录、本轮不交付）**：`ink 0xFFE7EEE7`、`muted 0xFFADBBB0`、`line 0xFF3B4A40`、`accent 0xFF9DC9AD`、`accent-soft 0xFF2A4032`、`bg 0xFF1D2520`、`surface 0xFF26312A`、`soft 0xFF303E34`、`on-accent 0xFF193322`。**不得写入 `UiTokens` 的 4 档表，不得混入默认主题**；若要实现需另立产品决策并重做对比度门禁。

---

## 1. 实现方案

### 1.1 核心难点与对策

| 难点 | 对策 |
|---|---|
| **无 XML / 无 Compose**，全部 `Ui.*` 代码构造，CSS 变量无法直接映射 | 令牌必须落成**可调用的 Java 静态查表 API**（`core/UiTokens.java`），组件形态落成 `Ui.*` 工厂重载；不引入布局文件、Material 组件库或任何新依赖 |
| **4 主题不能硬编码 chrome 暗色**（AMOLED 档硬编码 ARGB 会崩） | chrome 11 角色按 `theme` 查表，入口先 `ThemePalette.clamp(theme)`；本轮 4 档返回同一组浅色值（规格 §2.1），纸/墨委托 `ThemePalette.resolve()` |
| **A11Y 不可回退**（48dp、4.72:1、焦点回退） | `Ui.MUTED`/`Ui.PANEL` 常量值与 `Ui.button` 命中区原样保留；新增主按钮 14sp 但命中仍 48dp；面板关闭统一走 `ReaderReturnFocus.restore` |
| **控件平权**是用户点名的"难看"根因 | 引入 `UiTokens.Variant{PRIMARY,SECONDARY,GHOST,DANGER}`，工厂层生成不同底色/描边/字色；每屏至多一个 PRIMARY 由验收清单与 code review 约束 |
| **原型不是 APK**（无浏览器点击回归、无 APK 实测截图） | A–E 分期 + 每期独立回退；令牌/对比度由纯 JVM 单测钉死；页面由 v3 §8 验收 ID 逐条取证，构建成功不冒充应用验收 |

### 1.2 技术选型（零新依赖）

- **Android 侧**：现有 `View`/`LinearLayout`/`TextView`/`Button`；`GradientDrawable`（色块/圆角/1dp 描边）、`RippleDrawable`（水波纹）、`VectorDrawable`（图标）、`WindowInsetsController`（SystemBars，`SystemBars.apply`）。
- **纯 JVM 侧**：`core/UiTokens.java`（无 Android import）+ `core-tests/UiTokensTest.java`（无 JUnit，`main()` 自写断言），复用 `ThemePalette.ratio()` 做对比度判定。
- **架构模式**：三层 —— **令牌单一真源（`UiTokens`）→ 组件工厂（`Ui`）→ 页面组装（各 Activity）**。不引入 MVVM/状态容器/新导航框架：页面状态继续留在 Activity，避免动返回栈与持久化语义。
- 明确不做：Compose、XML 布局、Flutter、动态调色板、M3 形变、毛玻璃、可变字体、新主题档位。

### 1.3 关键决策：令牌类放哪、与 `ThemePalette`/`Ui` 的关系

**决策：在 main 新建 `app/src/main/java/org/openleaf/reader/core/UiTokens.java`，不移植、不改名复用 `ReaderVisualStyle`。**

理由：
1. main 上无该类，无迁移负担；预览分支的 `ReaderVisualStyle` 带 3-style 语义与深色 chrome 表（F3），与规格 §0「不再提供选项」「外壳恒浅」冲突。
2. 名称 `ReaderVisualStyle` 会被误解为"阅读页三选一样式"；本轮是**全域 chrome 令牌**，`UiTokens` 语义更准。
3. 放在 `core/` 包可复用既有纯 JVM 门禁（`validation/run-coretests.ps1` 已扫描 `core/*.java`），对比度断言无需 Android SDK。
4. **与规格 §5「冻结 v3 `:root` 令牌为 `ReaderVisualStyle` 单一真源」的措辞差异**：这是**类名落地选择，不是设计变更**。规格 §5 沿用预览分支的类名；本架构按最终规格 §0「单套设计、不再提供选项」与 F2/F3 事实，将单一真源落地为 `core/UiTokens.java`。职责与取值 100% 对齐规格 §2.1：11 角色 × 4 档 chrome 恒浅 + 纸墨委托 `ThemePalette`。

三层职责边界（不得越界）：

```
UiTokens (core, 纯 JVM)   ── 只做查表与数值计算，零 Android 依赖
   ├── paper()/paperInk() ──委托──> ThemePalette.resolve()   （正文纸/墨，4 档 + 自定义）
   ├── contrastOk()       ──委托──> ThemePalette.ratio()     （对比度判定）
   └── color(theme, role) ──自身──> 11 角色 × 4 档 chrome 表（本轮 4 档同值）
Ui (app, Android)         ── 只做 View 构造；所有新色/字/圆角从 UiTokens 取；旧常量与旧签名不动
Activity                  ── 只做页面组装与状态迁移；禁止出现新的字面量 ARGB（例外见 §6.1）
```

**A11Y 锚点如何保持**：`Ui.java:18-19` 六个常量一行不改；`Ui.button(c,label,onClick[,desc])` 原方法体一行不改（仍 13sp/48dp/PANEL 底）；新 API 是**重载**而非替换。未改页面继续走旧路径，形成天然回退边界。

### 1.4 原型有但工程不能直接搬 → 逐项处理

| 原型元素 | 为什么不能直接搬 | Android 落地 |
|---|---|---|
| `:root` CSS 变量（9-24 行） | CSS 变量是浏览器作用域，Android 无 | `UiTokens` 静态 `int[][]` 查表，入口 clamp |
| 字号 27/17/14/12px | Web px ≠ Android sp；规格 §0 指定 24/18/16/14sp | `UiTokens.textSizeSp()`，遵循系统字体倍率 |
| 圆角 14/15/18/20/25px | dp ≠ px；散落字面量不可维护 | `UiTokens.radiusDp(Radius)` 语义枚举 |
| `<svg><symbol>` ×12（i-leaf…i-music） | Android 不解析 HTML symbol / `<use href>` | 12 个 `res/drawable/ic_v3_*.xml` VectorDrawable 重绘；**不复制 HTML/CSS/JS** |
| `.card/.pill/.segment/.empty/.result-note` CSS 类 | 无 DOM/CSS 选择器 | `Ui.card()/pill()/segment()/emptyState()/note()` 工厂方法 |
| JS 计数、弹层状态、示例书名 | 演示数据，不读取真实文件 | 保留真实数据源；确认弹层**在提交当下**读真实集合（§3.2） |
| `data-explore="dark"`（72 行） | 规格 §0/§6 明确本轮不做 | 仅记录为未来候选，不落地 |
| `bottom-nav` 三段式 + 迁移提示 | 规格 §3.10 明确不改导航结构 | 只修 5 项单行 |
| `.warn-box`「待实现设计」 | 演示警示 | 如实显示作用域（如规则为全局就标全局），不包装成已上线 |
| `box-shadow` / `backdrop-filter` | 规格 §2.3 低阴影、不做毛玻璃 | 1dp divider + 色阶；阴影只用于原型设备外框，不进页面 |
| `button:focus-visible` outline | Android 焦点态由系统 + `ReaderReturnFocus` 管理 | 不改焦点框架；新增可聚焦控件必须走既有回退路径 |

---

## 2. 文件列表（精确路径 + 职责 + 为什么）

### 2.1 新增文件

| 路径 | 职责 | 为什么 |
|---|---|---|
| `app/src/main/java/org/openleaf/reader/core/UiTokens.java` | **全域 chrome 令牌单一真源**：11 角色 × 4 主题、字级/圆角/间距/热力 alpha、paper/ink 委托、对比度判定 | main 无此类；必须纯 JVM 才能进 core 门禁；A11Y 常量不进此类，留在 `Ui` |
| `core-tests/UiTokensTest.java` | 对比度矩阵、clamp、取值、radius/spacing/typography、热力 alpha 单调、danger 断言 | `run-coretests.ps1` 按 `*Test.java` glob，命名即自动纳入；把"muted/soft 禁止"变成可执行门禁 |
| `app/src/main/res/drawable/ic_v3_leaf.xml` | 品牌/空态图标，24dp viewport | v3 原创 symbol 重绘；A/B 空态用 |
| `ic_v3_book.xml` / `ic_v3_grid.xml` / `ic_v3_folder.xml` / `ic_v3_search.xml` / `ic_v3_back.xml` | 书库/网格/文件夹/搜索/返回 | B 阶段书库与导入即刻需要 |
| `ic_v3_play.xml` / `ic_v3_pause.xml` / `ic_v3_prev.xml` / `ic_v3_next.xml` / `ic_v3_music.xml` | 播控与音频 | E 阶段使用；T-A 一次性建齐避免后续分散 |
| `validation/BASELINE-V3.md` | A 阶段冻结的同 APK / 同偏好 / 同夹具 / 同截图口径记录 | 规格 §5 A 的进入条件；后续每期取证都引用它 |

> 图标共 12 个，全部 24dp viewport、2dp stroke、`autoMirrored` 按语义开启，tint 由调用方按角色设置；命名规则见 §6.2。

### 2.2 修改文件（按阶段归类）

| 路径 | 阶段 | 改动范围 | 不改什么 |
|---|---|---|---|
| `app/src/main/java/org/openleaf/reader/Ui.java` | A | **追加**令牌重载：`text/title(role)`、`actionButton(variant)`、`card/pill/segment/searchBox/emptyState/note`；追加 `mount(a,root,bgColor)` | `:18-19` 六个常量、`:27-33` 原 `button`、原 `primary/mount/weight` 签名 |
| `app/src/main/java/org/openleaf/reader/MainActivity.java` | B、C | B：`library()` 重排 + 续读主卡 + 三态空态 + 筛选摘要；`:332-346` tab 单行；C：关于页三组紧凑列表 | 5 项路由、返回栈、筛选/排序持久化、封面异步/上限逻辑、`:56-57` 装饰色板 |
| `app/src/main/java/org/openleaf/reader/FolderImportActivity.java` | B | N/M/K/H 摘要、固定提交区禁用态、确认弹层提交时读选项、四类结果文案 | 扫描/解析/授权/DB/身份规则、引用导入语义 |
| `app/src/main/java/org/openleaf/reader/ReaderActivity.java` | C | toolbar/footer 色带 + 1dp divider；目录为 ACCENT_SOFT 强调工具；页脚单口径；面板关闭回焦 | 正文宽高/字号/行距/页锚/翻页动画/工具淡出计时、action ID 与处理函数 |
| `app/src/main/java/org/openleaf/reader/EpubActivity.java` | C | 同上 chrome 令牌化 | 正文纸色、状态栏前景策略（0.52 结案）、WebView 容器 |
| `app/src/main/java/org/openleaf/reader/ComicActivity.java` | C | 顶部/底部卡片、页码、阅读方式弹层视觉 | 页模型、三态配页、缩放手势、图像像素 |
| `app/src/main/java/org/openleaf/reader/StatsActivity.java` | C | 2×2 指标卡、推荐压一行、热力图 accent-alpha、"清空统计" danger | 统计口径、计时去重、数据来源 |
| `app/src/main/java/org/openleaf/reader/LegadoActivity.java` | C | 书源页状态迁移主操作、danger 移除、空态 CTA | 书源协议、网络、存储 |
| `app/src/main/java/org/openleaf/reader/LocalFilesActivity.java` | C | 选择文件夹主操作、面包屑单行 middle 省略、音频卡片 | SAF 授权、文件枚举 |
| `app/src/main/java/org/openleaf/reader/IdeasActivity.java` | C | 空态 58dp 图标底 + CTA | 想法存储与标签 |
| `app/src/main/java/org/openleaf/reader/AudioPlayerActivity.java` | E | 播控单焦点、停止/暂停语义可辨、TTS/音效状态就近说明 | 播放生命周期、后台/锁屏、EQ/频谱实现 |
| `app/src/main/java/org/openleaf/reader/TtsActivity.java` | E | 音色/语速/位置/停止的单页层级 | TTS 服务、定时器 |
| `app/src/main/java/org/openleaf/reader/MediaSourceActivity.java` | E | 一条控制 + 音轨字幕共用入口 + 遮罩可读 | 解码器、`OpenLeafPlayer`、下载/授权、返回栈 |
| `core-tests/ThemePaletteTest.java` | A | 追加 4 档委托一致性断言（不改原断言） | 原有测试用例 |
| `validation/run-coretests.ps1` | A | 仅在测试数量变化时由 runner 自动纳入，**无需改脚本** | glob 与统计逻辑 |

### 2.3 明确不新增 / 不修改

- 不新建 `ReaderVisualStyle.java`（main 不需要）；不把 `reader-style-preview` 分支合入 main。
- 不改：`ReaderReturnFocus.java`、`SystemBars.java`、`ThemePalette.java`（除测试）、`StyleDraft.java`（D 阶段条件触发）、`ReaderStyle.java`、任何 DB/备份 schema/manifest/native `.so`/build.gradle 依赖块。
- 不新建 Activity、不新增主导航 tab、不改 Manifest。

---

## 3. 数据结构与接口

### 3.1 角色枚举（11 角色：预览 8 + SOFT + DANGER/ON_DANGER）

> **对团队负责人「8→10」口径的校正**：预览类 8 角色 = BACKGROUND/SURFACE/PRIMARY/SECONDARY/ACCENT/ON_ACCENT/SELECTED_CONTAINER/DIVIDER。v3 `:root` 还有一个独立角色 `--soft`（`0xFFEEEFE8`），且规格 §2.1 明确要求「次级文字禁止放 soft 底」——若把 SOFT 折进 SURFACE，这条规则就无法在令牌层表达和单测。因此本设计是 **8 → 11**：补 `SOFT` + `DANGER` + `ON_DANGER`。此项请负责人知悉（见 §8 Q5）。

| Role（对应原型变量） | ARGB | 4 档主题映射 | A11Y 判定 / 使用边界 |
|---|---|---|---|
| `BACKGROUND` (`--bg`) | `0xFFF5F5F0` | 0/1/2/3 同值 | 页面根容器、`Ui.mount` 底色与 SystemBars 依据 |
| `SURFACE` (`--surface`) | `0xFFFFFEFA` | 同值 | 卡片/搜索框/弹层/工具色带；**次级文字放这里** |
| `SOFT` (`--soft`) | `0xFFEEEFE8` | 同值 | 次级填充（按钮底/segment 底/info-box）；**禁止承载 SECONDARY 文字**（4.25:1） |
| `PRIMARY` (`--ink`) | `0xFF27382F` | 同值 | 标题与正文，11.34/12.29 PASS |
| `SECONDARY` (`--muted`) | `0xFF65746C` | 同值 | 辅助文字/时间戳/面包屑，**只能放 SURFACE**（4.88）或 BACKGROUND |
| `ACCENT` (`--accent`) | `0xFF245E4A` | 同值 | 主操作实心、激活图标、强调标签；7.50 PASS |
| `ACCENT_SOFT` (`--accent-soft`) | `0xFFE4EEE6` | 同值 | 续读主卡底、选中 pill、选中导航项、目录强调工具；6.37 PASS |
| `ON_ACCENT` (`--on-accent`) | `0xFFFFFFFF` | 同值 | 青绿实心按钮前景；7.57 PASS |
| `DIVIDER` (`--line`) | `0xFFD6DCD4` | 同值 | 1dp 分隔线；1.38:1，**不能是控件唯一边界** |
| `DANGER` | `0xFF876020`（暂定，源自 v3 `.pill.warn` 的 `#876020`） | 同值 | danger 描边文字：对 surface 5.59 / bg 5.16 PASS；需拍板（§8 Q3） |
| `ON_DANGER` | `0xFFFFFFFF`（暂定） | 同值 | 白对 DANGER 5.64 PASS；仅在 danger 实心时出现（本轮主要是描边） |

- **不在 chrome 表内**：`--desk 0xFFEAE9E3`（原型评审台背景，Android 端不用于页面根容器）；`paper/paper-ink`（由 `ThemePalette.resolve()` 提供，4 档 + 自定义）。
- 主题 2/3 的 chrome 依旧返回上表浅色值；夜间/AMOLED 的正文纸墨来自 `ThemePalette`，**不新建固定色值**。

### 3.2 字级 / 圆角 / 间距 / 热力 alpha

| 枚举 | 成员 → Android 值 |
|---|---|
| `Typography` | `PAGE_TITLE 24sp medium` · `GROUP_TITLE 18sp medium` · `BODY 16sp` · `AUX 14sp` · `TAB_LABEL 12sp`（单行例外） |
| `Radius` | `BUTTON 14dp` · `INPUT 15dp` · `CARD 18dp` · `CONTINUE_CARD 20dp` · `SEGMENT_CONTAINER 14dp` · `SEGMENT_ITEM 11dp` · `PANEL 16dp` · `DIALOG 25dp` · `PILL 8dp` · `TAB_SELECTED 14dp` · `COVER_LEFT 6dp` · `COVER_RIGHT 12dp` |
| `Spacing` | `XS 4` · `SM 8` · `MD 12` · `LG 16` · `XL 24` · `XXL 32` · `PAGE_EDGE 16` · `GROUP_GAP 16`（窄屏）/ `24`（宽屏由调用方选） |
| 热力 alpha | 4 级 `0.18 / 0.36 / 0.60 / 0.90`，由 `ACCENT` 拆 RGB 后 `Color.argb` 合成；core 侧返回合成后 ARGB，供 `Paint.setColor` 直接用 |

### 3.3 类图（Mermaid `classDiagram`）

```mermaid
classDiagram
    class Role {
        <<enumeration>>
        BACKGROUND
        SURFACE
        SOFT
        PRIMARY
        SECONDARY
        ACCENT
        ACCENT_SOFT
        ON_ACCENT
        DIVIDER
        DANGER
        ON_DANGER
    }
    class Typography {
        <<enumeration>>
        PAGE_TITLE
        GROUP_TITLE
        BODY
        AUX
        TAB_LABEL
    }
    class Radius {
        <<enumeration>>
        BUTTON
        INPUT
        CARD
        CONTINUE_CARD
        SEGMENT_CONTAINER
        SEGMENT_ITEM
        PANEL
        DIALOG
        PILL
        TAB_SELECTED
        COVER_LEFT
        COVER_RIGHT
    }
    class Spacing {
        <<enumeration>>
        XS
        SM
        MD
        LG
        XL
        XXL
        PAGE_EDGE
        GROUP_GAP
    }
    class UiTokens {
        <<pure JVM, core>>
        +color(theme:int, role:Role) int
        +color(role:Role) int
        +paper(theme:int, customBg:int, customInk:int) int
        +paperInk(theme:int, customBg:int, customInk:int) int
        +textSizeSp(t:Typography) int
        +fontFamily(t:Typography) String
        +radiusDp(r:Radius) int
        +spacingDp(s:Spacing) int
        +heatArgb(level:int) int
        +contrastOk(fg:Role, bg:Role) boolean
        +canPlaceSecondaryOn(bg:Role) boolean
    }
    class ThemePalette {
        <<existing, pure JVM, core>>
        +int PRESET_COUNT
        +double MIN_CONTRAST
        +clamp(theme:int) int
        +resolve(theme:int, customBg:int, customInk:int) int[]
        +presetPaper(theme:int) int
        +presetInk(theme:int) int
        +ratio(fg:int, bg:int) double
        +lowContrast(fg:int, bg:int) boolean
        +isDark(color:int) boolean
    }
    class Ui {
        <<existing, Android factory>>
        +int BG
        +int INK
        +int GREEN
        +int MUTED
        +int PANEL
        +int LINE
        +text(c, text, size, color) TextView
        +title(c, text, size) TextView
        +button(c, label, onClick) Button
        +primary(c, label, onClick) Button
        +mount(a, root) void
        +shape(color, radius, c) GradientDrawable
        +weight() LayoutParams
        +tokenText(c, text, Typography, Role) TextView
        +actionButton(c, label, onClick, desc, Variant) Button
        +card(c) LinearLayout
        +pill(c, label, Variant) TextView
        +segment(c, labels, selected) LinearLayout
        +emptyState(c, title, msg, cta) LinearLayout
        +note(c, text, Variant) TextView
        +mount(a, root, bgColor) void
    }
    class Variant {
        <<enum>>
        PRIMARY
        SECONDARY
        GHOST
        DANGER
    }
    class MainActivity {
        <<Activity, 书库 + tab + 关于>>
        -library() void
        -navigation() void
        -emptyState() View
        -about() void
    }
    class FolderImportActivity {
        <<Activity, 导入>>
        -renderSummary() void
        -confirmImport() void
        -showResult() void
    }
    class ReaderActivity {
        <<Activity, TXT/MOBI>>
        -toolbar LinearLayout
        -footer LinearLayout
        -toggleTools() void
        -contents() void
    }
    class EpubActivity {
        <<Activity>>
        -footer LinearLayout
    }
    class ComicActivity {
        <<Activity>>
        -readingMethodSheet() void
    }
    class StatsActivity {
        <<Activity>>
        -Heatmap onDraw()
    }
    class AudioPlayerActivity {
        <<Activity>>
    }
    class MediaSourceActivity {
        <<Activity>>
        -tracksSheet() void
    }
    class ReaderReturnFocus {
        <<existing, untouched>>
        +restore(target:View) void
    }
    class UiTokensTest {
        <<pure JVM test>>
        +main(args) void
    }

    UiTokens ..> ThemePalette : paper/paperInk 与 ratio 委托
    UiTokens "1" o-- "11" Role : 角色表
    Ui ..> UiTokens : 所有新色/字/圆角取色
    Ui ..> Variant : 主/次/幽灵/danger 工厂
    MainActivity ..> Ui : 页面组装
    MainActivity ..> UiTokens : 背景/续读卡取色
    FolderImportActivity ..> Ui : 摘要与提交区
    ReaderActivity ..> Ui : toolbar/footer
    EpubActivity ..> Ui : toolbar/footer
    ComicActivity ..> Ui : 页码与阅读方式
    StatsActivity ..> UiTokens : heatArgb(level)
    AudioPlayerActivity ..> Ui : 播控单焦点
    MediaSourceActivity ..> Ui : 单控制 + 面板
    ReaderActivity ..> ReaderReturnFocus : 面板关闭回焦
    UiTokensTest ..> UiTokens : 对比度/取值断言
```

### 3.4 接口签名草案（工程师可直接照此实现）

```java
public final class UiTokens {
    public enum Role { BACKGROUND, SURFACE, SOFT, PRIMARY, SECONDARY, ACCENT,
                       ACCENT_SOFT, ON_ACCENT, DIVIDER, DANGER, ON_DANGER }
    public enum Typography { PAGE_TITLE, GROUP_TITLE, BODY, AUX, TAB_LABEL }
    public enum Radius { BUTTON, INPUT, CARD, CONTINUE_CARD, SEGMENT_CONTAINER,
                         SEGMENT_ITEM, PANEL, DIALOG, PILL, TAB_SELECTED, COVER_LEFT, COVER_RIGHT }
    public enum Spacing { XS, SM, MD, LG, XL, XXL, PAGE_EDGE, GROUP_GAP }

    public static int  color(int theme, Role role);              // 内部 ThemePalette.clamp(theme)
    public static int  color(Role role);                          // 等价 color(0, role)
    public static int  paper(int theme, int customBg, int customInk);
    public static int  paperInk(int theme, int customBg, int customInk);
    public static int  textSizeSp(Typography t);
    public static String fontFamily(Typography t);               // "sans-serif-medium" / "sans-serif"
    public static int  radiusDp(Radius r);
    public static int  spacingDp(Spacing s);
    public static int  heatArgb(int level);                       // level 0..3 → ACCENT 派生 alpha
    public static boolean contrastOk(Role fg, Role bg);           // 走 ThemePalette.ratio，阈值 4.5
    public static boolean canPlaceSecondaryOn(Role bg);           // SOFT → false；SURFACE/BACKGROUND → true
}
```

**主/次/幽灵/danger 的令牌表达**（避免按钮平权）：

| Variant | 底 | 字 | 描边 | 圆角/命中 | 每屏上限 |
|---|---|---|---|---|---|
| `PRIMARY` | `ACCENT` | `ON_ACCENT` | 无 | `BUTTON 14dp` / 48dp | **1** |
| `SECONDARY` | `SURFACE` | `PRIMARY` | 1dp `DIVIDER` | 同上 | 不限 |
| `GHOST` | 透明 | `PRIMARY` / `ACCENT`（强调工具） | 无 | 同上 | 不限 |
| `DANGER` | 透明（描边文字） | `DANGER` | 1dp `DANGER`（可选） | 同上 | 破坏性操作 1 |

- 目录按钮用 **GHOST + ACCENT 字 + ACCENT_SOFT 底**（`accent-tool` 形态），**不是** PRIMARY，避免与书库"继续阅读"语义冲突。
- 主操作按状态迁移：有续读 → 继续阅读 PRIMARY、导入 SECONDARY；空库 → 导入 PRIMARY；导入页未选 → 提交禁用并说明原因。

---

## 4. 时序 / 流程（Mermaid `sequenceDiagram`）

### 4.1 一次页面绘制如何通过令牌取色（含书库续读主卡 / 三态空态）

```mermaid
sequenceDiagram
    autonumber
    actor U as 用户
    participant A as MainActivity
    participant Ui as Ui 工厂
    participant T as UiTokens (core)
    participant P as ThemePalette
    participant S as BookStore / 进度源

    U->>A: 打开书库
    A->>A: onCreate: theme = ThemeResolver.resolve(...)
    A->>T: color(BACKGROUND) / color(SURFACE) / color(ACCENT_SOFT)
    T->>P: clamp(theme) 仅主题入口
    T-->>A: 浅色 chrome ARGB（4 档同值）
    A->>Ui: mount(a, root, bgColor)
    Ui->>Ui: root.setBackgroundColor(bg); SystemBars.apply(a,bg)
    A->>Ui: tokenText("书库", PAGE_TITLE, PRIMARY)
    Ui->>T: textSizeSp(PAGE_TITLE) / fontFamily / color(PRIMARY)
    Ui-->>A: 24sp medium TextView
    A->>S: 查询可靠续读记录（有记录才显示，最多 1 个）
    alt 有可靠记录
        S-->>A: 书名 / 章节 / 进度
        A->>Ui: card(CONTINUE_CARD, ACCENT_SOFT 底)
        A->>Ui: actionButton(PRIMARY, "继续阅读", onClick)
        Ui->>T: color(ACCENT) / color(ON_ACCENT) / radiusDp(BUTTON)
        A->>Ui: actionButton(SECONDARY, "＋ 导入")
    else 空库 / 搜索零 / 筛选零 / 权限失效
        S-->>A: 无可靠记录 + 失败原因
        A->>Ui: emptyState(58dp icon 底 ACCENT_SOFT, 标题 GROUP_TITLE, 说明 AUX)
        A->>Ui: actionButton(PRIMARY, "导入文件" / "修改关键词" / "清除筛选" / "重新授权")
        Note over A,Ui: 次级文字只放 SURFACE；绝不放在 SOFT 上（4.25:1 FAIL）
    end
    A->>Ui: segment / searchBox / 空态 CTA
    Ui-->>A: 组装完成
    A-->>U: 显示书库（第一眼看到"上次读到哪里"）
```

### 4.2 底部 tab 单行显示（不改导航结构）

```mermaid
sequenceDiagram
    autonumber
    participant N as MainActivity.navigation()
    participant B as Ui.button (原签名)
    participant L as LinearLayout.LayoutParams
    participant T as UiTokens
    actor U as 用户

    N->>N: labels = {"▤  书库","◎  发现","✧  想法","▦  记录","⚙  关于"}（5 项不变）
    loop 每个 tab
        N->>B: Ui.button(label, click, desc) —— 路由与 desc 原样
        B-->>N: Button（13sp / 48dp 命中不变）
        N->>N: setTextSize(textSizeSp(TAB_LABEL)=12sp)
        N->>N: setSingleLine(true); setMaxLines(1)
        N->>N: setEllipsize(END)  —— 大字号 truncates，读屏 desc 仍完整
        N->>L: LayoutParams(48dp MIN, 56dp, weight=1)
        N->>L: padding 收紧但不压字；最小宽 48dp
        alt 选中项
            N->>T: color(ACCENT) / color(ACCENT_SOFT) / radiusDp(TAB_SELECTED=14dp)
            T-->>N: accent 字 + accent-soft 14dp 圆角底
        end
        N->>N: navigation.addView(item, lp) —— 不再用 Ui.weight() 的 WRAP_CONTENT 等宽压缩
    end
    U->>N: 切到 320dp / 大字号
    N-->>U: 仍单行（END 省略），5 项路由与返回栈不变
    Note over N: 不新增图标资源、不加"媒体" tab、不删发现/想法/记录
```

> **可复用线索（只读核对）**：`reader-style-preview@03c229c` 的任务 #241 已做过一次窄屏 tab 单行修复，其做法是：窄屏标签去掉双空格（`▤书库` / `◎发现`…，宽屏保留原 `▤  书库`）、`setSingleLine(true)`、`setMinWidth/Ui.dp(this,48)`、收紧 padding；选中集合与路由未变。这套改法可**只摘取「单行 + 48dp + padding」部分**移植到 main，**不要带走**同文件的 `shelfStyle/shelfTheme/ReaderVisualStyle` 三样式接线（那部分与规格 §0 冲突）。本设计的 T-B3 在其基础上再加 `setMaxLines(1)`、`ellipsize(END)`、56dp 高与 12sp 断言，覆盖大字号倍率。

### 4.3 空态 CTA / 续读主卡 / 热力图 alpha 派生

```mermaid
sequenceDiagram
    autonumber
    participant A as Activity
    participant Ui as Ui 工厂
    participant T as UiTokens
    participant D as 真实数据源

    rect rgb(238,247,240)
    Note over A,D: 空态 CTA：三态分流（§3.1 / §3.9）
    D-->>A: emptyLibrary / searching / filtering / permissionLost
    A->>Ui: emptyState(c, icon=ic_v3_book, iconBg=color(ACCENT_SOFT))
    A->>Ui: actionButton(PRIMARY, 下一步文案, 对应入口)
    Ui->>T: color(PRIMARY) / color(ACCENT_SOFT) / spacingDp(LG)
    end

    rect rgb(238,247,240)
    Note over A,D: 续读主卡：有可靠记录才显示
    D-->>A: {title, chapter, progress}
    A->>Ui: card(radiusDp(CONTINUE_CARD)=20dp, bg=color(ACCENT_SOFT))
    A->>Ui: actionButton(PRIMARY, "继续阅读《书名》", restorePosition)
    Note over A: 进度/章节只有可靠数据才展示，不用 0% 或估算填空
    end

    rect rgb(238,247,240)
    Note over A,D: 热力图：从 accent 派生 alpha，不硬编码浅绿
    D-->>A: Map<date, seconds>
    loop 12 周 × 7 天
        A->>A: level = seconds 分档 (0 / <60 / <600 / >=600)
        A->>T: heatArgb(level)
        T->>T: 取 color(ACCENT) 的 RGB + HEAT_ALPHA_LEVELS[level]
        T-->>A: ARGB(0.18/0.36/0.60/0.90, accentRGB)
        A->>A: Paint.setColor(argb); drawRoundRect
    end
    end
```

### 4.4 面板关闭 → 焦点回退（0.64 基线，不改 `ReaderReturnFocus`）

```mermaid
sequenceDiagram
    autonumber
    actor U as 用户
    participant R as ReaderActivity
    participant D as AlertDialog / 面板
    participant F as ReaderReturnFocus
    participant V as 触发按钮 View

    U->>R: 点"排版"/"目录"打开面板
    R->>V: 保存触发项引用
    R->>D: show()
    U->>R: 返回键 / 取消
    R->>D: dismiss()
    R->>F: restore(触发项)
    alt View 已获窗口焦点
        F->>V: post(() -> apply)
    else 窗口尚未获焦
        F->>F: 注册 OnWindowFocusChangeListener + OnAttachStateChangeListener
        F->>V: onWindowFocusChanged(true) 后 post(() -> apply)
    end
    F->>V: requestFocus + TalkBack ACTION_ACCESSIBILITY_FOCUS
    Note over R,V: 正文宽高/页锚/首末行不变；只切 toolbar/footer 的 visibility/alpha
```

---

## 5. 任务分解（严格按规格 §5 的 A–E 分期）

> **5 个顶层任务**（对应团队角色卡上限），每个任务内部列 2–4 个可直接派工的工作包；每个顶层任务 ≥3 个文件；T-A 是基础设施任务，其余尽量只依赖 T-A。
> 体量：小 / 中 / 大。验收 ID 引用 v3 §8（BASE-01 / NAV-01 / LIB-01 / IMP-01/02 / SET-01 / READ-01/02 / ANCHOR-01 / TOC-01 / RULE-01 / TEXT-01 / COMIC-01 / AUDIO-01/02 / VIDEO-01 / DATA-01 / A11Y-01 / BUILD-01）。

### T-A · 阶段 A：固定基线与令牌基础设施

| 项 | 内容 |
|---|---|
| **目标文件** | 新增 `core/UiTokens.java`、`core-tests/UiTokensTest.java`、`validation/BASELINE-V3.md`、12 个 `res/drawable/ic_v3_*.xml`；修改 `Ui.java`（仅追加重载）、`core-tests/ThemePaletteTest.java`（追加断言） |
| **工作包 A1** | 新建 `UiTokens`：11 角色 × 4 主题表 + 字级/圆角/间距/热力 alpha + paper/ink 委托 `ThemePalette.resolve()` + `contrastOk/canPlaceSecondaryOn`；`theme` 入口 clamp |
| **工作包 A2** | `UiTokensTest`：复算 §2.1 全部 10 组对比度（含 muted/soft 4.25 FAIL 的反向断言）、4 档取值一致、clamp 边界、radius/spacing/typography 常量、heatArgb 单调且 RGB 恒等于 accent、danger 三组断言 |
| **工作包 A3** | `Ui` 追加令牌重载与组件工厂；`git diff` 证明 `Ui.java:18-19` 常量与 `:27-33` 原 `button` 零改动；建齐 12 个 VectorDrawable |
| **工作包 A4** | `validation/BASELINE-V3.md`：冻结同 APK（版本/包名/SHA-256）、同偏好、同夹具、同设备（MuMu 127.0.0.1:16384 / Android 17 25102RKBEC）、截图口径；登记 5 项主导航与全部入口；补"续读可靠记录"数据源判定口径（见 §8 Q2） |
| **验收标准** | BASE-01；A11Y-01（锚点常量 diff 为零、48dp 不变）；BUILD-01（core runner 全绿且 `UiTokensTest` 纳入，lint 0 error）；`muted/soft` 组合在测试中被明确判 FAIL |
| **体量** | 中 |
| **依赖** | 无（起点） |
| **可并行** | 否（全部分期依赖它） |
| **回退** | 只新增文件 + `Ui` 追加重载；删除新增文件即回到 main 行为 |

### T-B · 阶段 B：书库 + 导入反馈 + tab 单行

| 项 | 内容 |
|---|---|
| **目标文件** | `MainActivity.java`（`library()` / `navigation()` / 空态）、`FolderImportActivity.java`、`Ui.java`（如需补 `pill`/`note`）、`validation/BASELINE-V3.md`（追加取证记录） |
| **工作包 B1（书库）** | `library()` 重排：标题 24sp → 搜索 15dp → 续读主卡（有记录才显示，最多 1）→ 浏览范围 segment → 筛选摘要（可逐项移除，清除筛选不清空关键词）→ 文件夹拼图/封面网格/紧凑列表 → 三态空态；主操作按状态迁移；列表始终保留；返回保留搜索/浏览方式/滚动 |
| **工作包 B2（导入）** | `FolderImportActivity`：N/M/K/H 四计数来自真实集合；筛选只改显示不清选择；同名显示相对路径不合并；固定提交区未选禁用并解释；确认弹层在**提交当下**读已选集合与分组选项；处理中显示已处理数/当前文件；完成分四类统计；失败分权限/容量/解析，重试只作用失败项 |
| **工作包 B3（tab）** | `:332-346` 5 项标签 12sp 单行、`setSingleLine(true)`、`setMaxLines(1)`、`ellipsize(END)`、最小 48dp 宽 / 56dp 高、选中态 accent 文字 + accent-soft 14dp 圆角底；路由/desc/返回栈零改动 |
| **验收标准** | 规格 §3.1/§3.2/§3.10；LIB-01、IMP-01、IMP-02、NAV-01、A11Y-01（tab **4 主题 × 3 字号倍率 = 12 组单行断言**）、BUILD-01 |
| **体量** | 大 |
| **依赖** | T-A |
| **可并行** | B1/B2/B3 可同一分支分组并行（不同方法/文件），但**书库与导入各自独立提交** |
| **回退** | 书库、导入分别回退；tab 单独回退；不碰扫描/解析引擎、授权、DB、身份规则 |

### T-C · 阶段 C：阅读工具 + 设置外观 + 漫画 + 管理整理

| 项 | 内容 |
|---|---|
| **目标文件** | `ReaderActivity.java`、`EpubActivity.java`、`ComicActivity.java`、`StatsActivity.java`、`LegadoActivity.java`、`LocalFilesActivity.java`、`IdeasActivity.java`、`MainActivity.java`（关于页） |
| **工作包 C1（阅读）** | toolbar/footer 改 `SURFACE`/`BG` 色带 + 1dp `DIVIDER`；目录改 `ACCENT_SOFT 底 + ACCENT 字`（非实心 primary）；页脚只保留一个主口径；编码/CSS/主题调试态仅异常显示；工具显隐只切 visibility/alpha，不动正文宽高/页锚/首末行；面板关闭调 `ReaderReturnFocus.restore` |
| **工作包 C2（设置外观）** | 排版/外观/更多面板按分组 + 小样/条目分层重排；**保留四组设置结构与七项即时文案刷新**；action ID 与处理函数不变；**不出现假"应用/取消"** |
| **工作包 C3（漫画）** | 顶部/底部卡片、页码 `第 1/12 页` 或 `第 8–9/12 页`、阅读方式弹层（先方向后布局，仅双页显示封面单独显示）；沿用三态与配页规则；首末页禁用；RTL 读屏语义；图像区与缩放手势不动 |
| **工作包 C4（管理，规格 §3.9 的归属见 §8 Q1）** | 关于页三组紧凑列表（备份为组内首要/主操作）；Legado 主操作按状态迁移 + danger 移除 + 空态 CTA；本地文件页主操作 + 面包屑单行 middle 省略 + 底部音频独立卡；阅读记录 2×2 卡 + 推荐一行 + 热力图 accent-alpha + danger 清空；想法空态 58dp 图标底 + CTA |
| **验收标准** | 规格 §3.3/§3.4(外观部分)/§3.6/§3.9；SET-01、READ-01、ANCHOR-01、TOC-01（视觉层级）、COMIC-01、A11Y-01、BUILD-01；**无操作开合时正文区适用 diffPixels=0**（首末可见行 + 内容范围 + 锚点一致） |
| **体量** | 大 |
| **依赖** | T-A（主要）；T-B 的令牌/主次样板通过后才动阅读页（流程建议，非代码硬依赖） |
| **可并行** | C1/EPUB/C3/C4 四组可并行，各自独立提交与回退 |
| **回退** | 按 Reader / EPUB / Comic / 管理四组独立回退；保留原 action ID 与处理函数 |

### T-D · 阶段 D：独立交互能力（**规格 §8 未覆盖项预留卡；本轮不派工、不分解实现文件**）

| 项 | 内容 |
|---|---|
| **状态** | **占位卡，不是本轮可派工任务**。最终规格 §8 第 3 条把「排版草稿预览—应用一次、TXT 按书规则与正则 CPU 预算」列为"原型标待实现设计、归阶段 D"，即**本轮不交付**；按团队负责人指令，这些**不进本架构任务表** |
| **进入条件（未来独立立项才生效）** | 暂存与取消模型、索引事务与执行预算**各自通过**；未满足门槛不启用新入口，不得以"纯 UI"名义夹入存储或解析变化 |
| **未来候选文件（仅登记，不派工）** | `StyleDraft.java`（main 已有，纯数据暂存）、`ReaderActivity.java`（草稿面板）、`core/TextChapterIndexer.java` / `core/ChapterRule.java`（规则事务与预算）、对应 `core-tests/*Test.java`；未来另出架构后再分解 |
| **验收标准（未来立项时）** | READ-02、RULE-01、TEXT-01 |
| **体量** | 大（未来） |
| **依赖** | T-C（令牌与面板稳定） |
| **可并行** | 未来与 T-E 可并行，但必须独立立项/独立分支/独立回退 |
| **回退** | 未满足门槛不启用入口 |

### T-E · 阶段 E：音视频整理（**仅 §3.7 / §3.8；导航三段式迁移不在本任务表**）

| 项 | 内容 |
|---|---|
| **目标文件** | `AudioPlayerActivity.java`、`TtsActivity.java`、`MediaSourceActivity.java`、`res/drawable` 媒体图标（T-A 已建） |
| **工作包 E1（音频）** | 封面/标题/一条进度/时间；播放暂停为**唯一实心主操作**；停止为独立次操作且语义可辨；歌词/队列(N)/音效幽灵行；开合面板不重建播放器；音效降级就近说明 |
| **工作包 E2（视频）** | 复用 `MediaSourceActivity` + `PlayerView`/`OpenLeafPlayer`；一条进度 +「播放演示」主按钮 +「音轨与字幕」次按钮；同弹层分组；取消保持原选择与位置；本地 SAF/已下载不显示下载；亮暗画面遮罩可读 |
| **验收标准** | 规格 §3.7/§3.8；AUDIO-01、AUDIO-02、VIDEO-01、A11Y-01、BUILD-01 |
| **体量** | 中 |
| **依赖** | T-A；建议 T-C 共享组件稳定后 |
| **可并行** | E1 与 E2 可并行，各自独立提交与回退 |
| **回退** | 不混改引擎、后台服务、下载、解码、授权 |

### 5.1 任务依赖图（Mermaid `graph`）

```mermaid
graph LR
    T_A["T-A 阶段A<br/>基线+令牌基础设施"] --> T_B["T-B 阶段B<br/>书库+导入+tab"]
    T_A --> T_C["T-C 阶段C<br/>阅读工具+设置+漫画+管理"]
    T_A --> T_E["T-E 阶段E<br/>音视频整理"]
    T_B -. 样板通过（流程建议） .-> T_C
    T_C -. 共享组件稳定（流程建议） .-> T_E
    T_C -. 未来独立立项才派工 .-> T_D["T-D 阶段D<br/>草稿+规则（预留卡，不派工）"]
    style T_A fill:#E4EEE6,stroke:#245E4A
    style T_B fill:#F5F5F0,stroke:#245E4A
    style T_C fill:#F5F5F0,stroke:#245E4A
    style T_D fill:#FFF9E8,stroke:#876020
    style T_E fill:#F5F5F0,stroke:#245E4A
```

### 5.2 规格 §8「未覆盖 / 明确不交付」→ 不进本架构任务表

| 规格 §8 条目 | 本架构处理 |
|---|---|
| 1 全局深色（原型第 72 行未来探索态） | **不派工、不写文件、不建令牌分支**；仅记录 9 个候选色（§0.3），`UiTokens` 只有浅色 4 档同值表 |
| 2 主导航"书库/媒体/管理"三段式迁移 | **不派工**；T-B3 只修 5 项 tab 单行，路由/返回栈/5 项标签不变；不新增 `MainActivity` 导航结构任务 |
| 3 排版草稿、TXT 按书规则、正则 CPU 预算 | **不派工**；T-D 为预留卡，列未来进入条件与候选文件，不分解实现文件 |
| 4 EPUB 状态栏跟随 WebView 纸色（0.52 结案） | **不派工**；C 阶段只动 chrome，不改 `SystemBars`/状态栏策略 |
| 5 原型演示数据与模拟提交 | **不派工**；所有 N/M/K/H、进度、音轨/歌词等必须来自真实数据源 |
| 6 浏览器视觉与点击回归、APK 实测截图 | **不派工**；只作为验收取证要求（§7），不写成"已验证"，也不把构建成功当应用验收 |

> 另：原型 `review-nav` 八页评审说明、`pageNotes` 措辞、虚构文件名/曲目名、`OpenLeafPrototype` 只读调试挂钩均为 Web 原型专用，**不移植到 Android**。

---

## 6. 共享知识（跨文件约定，工程师必须遵守）

### 6.1 取色纪律

1. **所有新色值必须走 `UiTokens`**。Activity 中不得出现新的字面量 ARGB。
2. A11Y 锚点常量 `Ui.MUTED=0xFF706A65` / `Ui.PANEL=0xFFF2F1EE` **值不得改**；只被旧路径引用，新页面用 `SECONDARY=0xFF65746C` / `SURFACE=0xFFFFFEFA`。
3. **次级文字禁止放在 `SOFT` 底上**（4.25:1 FAIL）——只能放 `SURFACE` 或 `BACKGROUND`。`info-box` 用 soft 底时，其文字必须用 `PRIMARY`（`ink/soft` 达标）而不是 `SECONDARY`。
4. `DIVIDER` 对 surface 仅 1.38:1，**只能是装饰分隔**，不能是控件的唯一可见边界（选中态必须描边 + 底色 + 文字三并用）。
5. `paper` / `paper-ink` 只能来自 `ThemePalette.resolve(theme, customBg, customInk)`；4 档主题索引一律先 `ThemePalette.clamp`。
6. 装饰性例外（不改）：`MainActivity.covers` 封面占位色板（`:56-57`）、热力图以外的图表装饰色；新增例外必须在 code review 中登记。
7. `DANGER` 目前取 v3 `.pill.warn` 的 `#876020`（对 surface 5.59），属**待拍板暂定值**，不得散落到多个文件。

### 6.2 图标资源规则

- 命名：`ic_v3_<semantic>.xml`，semantic 取 v3 symbol 去前缀：`leaf/book/media/grid/search/back/play/pause/prev/next/folder/music`。
- 规格：24dp × 24dp viewport，2dp stroke，圆角端点；纯路径，不嵌入文字；复用 `android:tint` 由调用方按 `ACCENT`/`PRIMARY`/`SECONDARY` 着色。
- RTL：`prev`/`next`/`back` 设 `android:autoMirrored="true"`；读屏用"上一页/下一页"语义，不说左右。
- **底部 tab 不加新图标资源**（规格 §3.10）；现有 `▤/◎/✧/▦/⚙` 字形保留。
- 图标按钮必须 48×48dp 命中；v3 的 21px 图标在 Android 用 24dp。

### 6.3 无障碍与文案

- 每个图标按钮与新增 CTA 必须 `setContentDescription`；命名格式"动作 + 对象"，如"继续阅读《山间来信》"、"移除所选书源，需要确认"。
- 既有 5 项 tab 的 desc 与路由**逐字保留**（NAV-01 / 0.46 C7 基线）；大字号下 `ellipsize(END)` 只截视觉，desc 仍完整。
- 面板/弹层关闭一律 `ReaderReturnFocus.restore(触发项)`；不得自行 `requestFocus` 绕过窗口获焦判断。
- 状态用勾选/描边/文字表达，不靠颜色 alone；错误就地说明，不用 Toast 作为唯一持续状态。
- 遵循系统字体倍率；**阅读正文字号沿用用户设置**，不套界面 `BODY 16sp`。

### 6.4 状态与数据口径

- 数字（N/M/K/H、进度、章节、时长）必须来自真实集合；无可靠数据不显示 `0%`/估算值填空。
- 批量导入身份判断沿用现有实现（相对路径 + 引用语义），**不按同名合并/去重**。
- 续读卡"有可靠记录才出现"的判定需 A 阶段钉死数据源（§8 Q2）；A/B 阶段不得用演示数据占位。
- 确认弹层在**提交当下**读取已选集合与分组选项；筛选只改显示。
- 结果文案四分类：成功 / 已存在 / 失败 / 未处理；取消是批次状态，不计入解析失败。

### 6.5 回退与提交纪律

- 每阶段/每工作包独立提交；书库、导入、tab、Reader、EPUB、Comic、管理、音频、视频分别可回退。
- 不把 D 阶段能力（草稿、按书规则、CPU 预算）夹进 C 阶段的"外观整理"提交。
- 主导航迁移单独提交、单独验收，不与任何视觉批次合并。

---

## 7. 验证与门禁（证明"新设计落地且没破坏既有能力"）

### 7.1 门禁矩阵

| 门禁 | 命令 / 方法 | 通过条件 | 适用任务 |
|---|---|---|---|
| 对比度单测 | `powershell -ExecutionPolicy Bypass -File validation/run-coretests.ps1` | 全量零 FAIL；`UiTokensTest` 自动纳入并全绿；明确断言 `muted/soft < 4.5` 且 `canPlaceSecondaryOn(SOFT)==false`、`muted/surface ≥ 4.5`、`on-accent/accent ≥ 4.5`、`danger/surface ≥ 4.5` | T-A 起每期 |
| A11Y 锚点 diff | `git diff main -- app/src/main/java/org/openleaf/reader/Ui.java` | `:18-19` 常量与 `:27-33` 原 `button` 零改动；新按钮最小 48×48dp | T-A 起每期 |
| 发布前冒烟闸门 | `TESTING.md`：装包 → 开 TXT → 开 MOBI → 开 EPUB → 返回再开 → `logcat -b crash -d` | 六动作不崩且 crash 日志为空 | 每阶段出包 |
| core 全量 | 团队口径 89/89（**以 runner 当次输出为准**，新增 `UiTokensTest` 后计数变化） | 零 FAIL，新增用例全绿 | 每期 |
| tab 单行断言 | 4 主题（0/1/2/3）× 3 字号倍率（1.0/1.3/1.5）= **12 组**；`uiautomator dump` 取 5 项 tab 的 `bounds`/`lineCount`/`text` | 每项 `bounds.height ≤ 56dp` 且文本单行（END 省略可接受），5 项路由与 desc 不变 | T-B |
| 焦点回退 | MuMu / Android 17：打开排版/目录/更多 → 返回 | 焦点回到触发控件，TalkBack 下同时有 accessibility focus（0.64 基线） | T-C、T-E |
| 像素基线 | 固定设备/窗口/主题/字体/纸色/内容；对照首末可见行、内容范围、锚点 | **无操作**开合工具/目录/面板：适用正文区 `diffPixels=0`；主动应用字号/字体允许重排但仍对应同一原文锚点（v3 §6） | T-C、T-D |
| 七项即时文案 | SET-01：四组 11 项基线，循环档位与二态区分 | 实际值与标签同步，不重现"实际生效、标签仍旧" | T-C |
| 构建 / lint | `assembleDebug` + lint | 0 error；无新依赖、无 Manifest/DB/schema/native 变化 | 每期 |

### 7.2 每个验收记录的必填字段

基线/候选身份、设备或模拟器、夹具与编码、偏好、操作步骤、预期、实际、证据位置、结论；待验 / 失败 / 不适用分别记录。**原型演示与构建成功都不替代应用验收**；备份缺样本保持待验（DATA-01）。

### 7.3 本轮不做的验证声明

- 不宣称浏览器原型视觉/点击回归已完成（v3 §9 明示未建立连接）。
- 不把 0.54 报告的验收直接迁移为 0.64/v3 的验收结论。
- 不使用全局深色探索态作为验收口径。

---

## 8. 待明确事项（必须用户/负责人拍板或后续验证）

| # | 问题 | 影响 | 建议默认口径 |
|---|---|---|---|
| Q1 | **规格 §3.9「管理」未明确映射到 §5 任一阶段**（§5 B=书库+导入，C=阅读/设置/漫画，D=草稿/规则，E=音视频/导航） | 决定 T-C 是否包含管理整理 | 建议归入 T-C 作为独立工作包 C4，独立提交/回退；请确认 |
| Q2 | **"可靠续读记录"的数据源与阈值**：`BookStore` 进度 / `ReadingLedger` / `ComicProgressStore` 哪个是权威？什么条件算"可靠"（进度>0？有锚点？） | 直接决定续读主卡能否显示；无权威源则 B 阶段只能降级，违反规格 §3.1 | A 阶段盘点钉死；未定前**不得用演示数据占位** |
| Q3 | **DANGER / ON_DANGER 色值**：v3 `:root` 没有 danger 角色 | 影响 §3.9 Legado「移除所选书源」与统计「清空统计」的描边色 | 暂用 `.pill.warn` 的 `#876020`（对 surface 5.59:1、白字 5.64:1），需设计确认 |
| Q5 | **角色数 8→10 与 8→11 的口径差异** | 影响令牌表与单测断言条数 | 按 11 角色（补 SOFT）实现，否则"次级文字禁放 soft"无法在令牌层表达；请负责人确认 |

> **已由最终规格 §8 结案、不再是"待明确"的条目**（本架构按结案执行，不再请求拍板）：
> - 全局深色：**不交付**（§8-1）；只记录 9 个候选色，不写令牌分支。
> - 主导航三段式迁移：**不交付**（§8-2）；只修 5 项 tab 单行。
> - 排版草稿预览—应用一次、TXT 按书规则与正则 CPU 预算：**归阶段 D、本轮不派工**（§8-3）；T-D 为预留卡。
> - EPUB 状态栏跟随 WebView 纸色：**不做**（§8-4，0.52 已结案）。
> - 原型演示数据/模拟提交、浏览器点击回归与 APK 实测截图：**不移植、不补写为已验证**（§8-5/6）。
> - 按书规则作用域：规格 §3.5 明确"本轮只做作用域如实显示、不启用按书覆盖"；未核实前如实显示全局即可，不再是开放问题。
| Q8 | **真机验收设备与截图对照人**：MuMu 127.0.0.1:16384 / Android 17 25102RKBEC，谁做像素与视觉对照 | 决定 A+B 能否"真机验收"闭环 | 需在 A 阶段指定并记录到 `BASELINE-V3.md` |
| Q9 | **漫画/媒体源预览缩放能力核实** | 决定 C 阶段是否出现缩放入口 | 有则验收手势冲突，缺失则独立立项，不纳入本轮 |
| Q10 | **当前工作树在预览分支** | 若工程师从当前 checkout 开工，会带入 470+ 行非本轮改动 | 开工前必须切到 main@9952e61 新分支 |

---

## 9. 明确判断：第一期（阶段 A + B：书库 + 导入 + tab）能否独立实现并真机验收？

### 判断：**能独立实现；真机验收有条件成立。**

**已具备的条件（不需要外部依赖）**：

1. 令牌与工厂全部在 main 上新建，main 无 `ReaderVisualStyle`，无迁移负担；11 角色 × 4 主题为纯查表，零新依赖。
2. 书库、导入、tab 三个 work package 触及的文件互不重叠（`MainActivity` 仅方法级交叠），可按 A → B 独立提交、独立回退。
3. A11Y 锚点与 48dp 命中不改，焦点回退不碰；core 门禁已有 runner，新增测试命名即自动纳入。
4. 规格 §3.10 明确 tab 只修单行动作，5 项路由不动，是用户点名的低风险硬伤。

**要让"真机验收"成立，A 阶段必须先补这 4 样（缺任一项则第一期不能宣称验收通过）**：

| 缺口 | 缺什么 | 谁补 |
|---|---|---|
| G1 | `validation/BASELINE-V3.md`：同 APK 身份（版本/包名/SHA-256）、同偏好、同夹具、指定设备、截图口径 —— 现有 `BASELINE-0.62.md` 是 0.61/0.62 基线，**不能当 0.64/v3 基线** | T-A4 |
| G2 | **续读权威数据源与"可靠记录"判定口径**（Q2）。未定则续读主卡只能用假数据，直接违反规格 §3.1「有可靠记录才出现」 | PM / 工程在 A 阶段确认后写入 `BASELINE-V3.md` |
| G3 | **tab 4 主题 × 3 字号倍率 = 12 组单行断言脚本/取证表**（`uiautomator dump` 解析 bounds），当前工程无现成断言 | T-B3 内新建，随 B 提交 |
| G4 | **验收人与设备档期**（Q8）以及 v3 §8 的 BASE-01/NAV-01/LIB-01/IMP-01/IMP-02/A11Y-01/BUILD-01 取证模板 | team-lead 指定 |

**若负责人不接受"暂定口径"**：还需先拍板 Q1（管理归属）、Q3（danger 色）、Q5（11 角色）——这三项不阻塞编码，但阻塞"验收标准签字"。

**结论**：第一期不需要 D（草稿/规则，规格 §8-3 本轮不派工）、不需要 E（音视频；三段式导航迁移按规格 §8-2 不交付）、不需要全局深色（§8-1）、不需要新依赖，也不需要改正文参数或数据层。**在 G1–G4 落实后，可以按 T-A → T-B 派工程师，并在 MuMu 或指定 Android 17 设备上完成真机验收。** 若 G2（续读数据源）无法在 A 阶段确定，建议第一期的书库页只交付"搜索 + 三态空态 + 导入次/主迁移"，把续读主卡单独留到数据源确认后再补——这不是设计降级，而是避免用假数据伪造规格要求的"第一眼看到上次读到哪里"。

---

> 附：本设计未改源码、未提交、未构建、未碰设备；所有行号与类存在性均以 `main@9952e61` 实测为准。分层图、类图、时序图均已内嵌于本文 §3.3 与 §4，供工程师直接照图实现。
