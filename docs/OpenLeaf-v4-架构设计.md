# OpenLeaf v4 全域 UI · 工程架构设计与任务分解

> 文档性质：把 `OpenLeaf-v4-工程实施规格.md`（下称「规格」）、`OpenLeaf-页面设计优化方案-v4-0.64.0.md`（下称「v4 设计稿」）、v4 交互原型转译为**可派工程师的工程架构**。本文只做只读核对 + 设计输出，**未改源码、未构建、未提交、未碰设备**。
>
> 编制：高见远（Gao）·架构师。基线分支：**`ui-v3-redesign@09f7312`**（T-A `UiTokens` 11 角色 + T-B 书库/导入/tab，core 91/91，工作树干净）。
>
> 用户决定：**全部做，含扩展中心 P1–P3**；本架构严格拆成可落地的 **A 层** 与必须先单独立项的 **B 层**，不把设计模拟当功能已实现。
>
> 主理人已拍板的 5 项待决（本文按此实现，工程师照此落地）：①方向切换=可保存用户偏好，A 默认、B/C 可切，保留插件/阅读位置/搜索/选中，原型重置不得搬进产品（DIR-03）；②`ON_DANGER` 按方向取值 A/B 白字、C 用 `on`；③原型 `.warn{background:#f1e8cf}` 浅底必须令牌化，C 方向 1.20:1 是可访问性缺陷；④B `muted/tint`=4.47 近失由 `canPlaceSecondaryOn(direction,role)` 按方向返回 false，不改原型色值，调用方改 PRIMARY/SURFACE；⑤B 层（插件执行机制）单独立项，UI 层不得出现假安装/假市场/假权限开关，五个虚构插件不进 APK。

---

## 0. 基线核对与关键工程事实（先读，影响全部任务）

### 0.1 已逐行核对的锚点（均实测，禁止编造行号）

| 锚点 | `ui-v3-redesign@09f7312` 真实位置 / 值 | 对 v4 的约束 |
|---|---|---|
| `UiTokens.Role` | `core/UiTokens.java:19-22`：11 角色 `BACKGROUND,SURFACE,SOFT,PRIMARY,SECONDARY,ACCENT,ACCENT_SOFT,ON_ACCENT,DIVIDER,DANGER,ON_DANGER` | **保留骨架**，扩为 12（加 `WARN`），色值/取色轴换成方向；不推倒 |
| `CHROME` 表 | `UiTokens.java:57-63`：`int[ThemePalette.PRESET_COUNT=4][11]`，4 档主题同值 | 换成 `CHROME[DIRECTION_COUNT=3][12]`；`theme` 轴只服务阅读纸，不再进 chrome |
| 取色 API | `UiTokens.java:81-89`：`color(int theme,Role)`（内部 `ThemePalette.clamp`）+ `color(Role)`（默认 theme 0） | 保留两参签名，语义由 theme → direction；`color(Role)` 默认 A/STUDY；新增方向重载族 |
| 门禁 API | `UiTokens.java:159-173`：`contrastOk(Role,Role)`、`canPlaceSecondaryOn(Role)`（SURFACE true / SOFT false / BACKGROUND 4.499 false） | 新增 `canPlaceSecondaryOn(int direction,Role)` 按方向索引，旧单参保留为 A 默认；断言按方向矩阵扩 |
| `ThemePalette` | `core/ThemePalette.java:20,22`：`PRESET_COUNT=4`、`MIN_CONTRAST=4.5`；`:24-28` 4 档纸墨；`:102-107 resolve()`；`:121-127 ratio()` | **完全不动**。阅读纸与方向正交；`paper/paperInk` 继续委托它 |
| `ThemeResolver` | `ThemeResolver.java:14-29`：`SP="reader"`、`KEY_FOLLOW="themeFollowSystem"`、`resolve(follow,uiMode,manual)`；阅读主题存 `reader` SP key `theme`（0–3，见 `ReaderActivity.java:697`、`EpubActivity.java:519`） | 方向偏好**另开 SP/key**，与 `theme`/`themeFollowSystem` 正交；不得复用 0–3 阅读主题轴 |
| `Ui` 令牌工厂 | `Ui.java:45-90`：`primaryToken/secondaryToken/tokenButton/tokenText/tokenCard/coverShape/mount`，内部全走 `UiTokens.color(Role)`（默认档） | 改造成从 `UiPrefs.direction(Context)` 取方向再取色；**保留原签名**，向调用方新增 `Ui.color(Context,Role)` 便捷入口 |
| `UiTokens.color` 调用点 | 全仓 **26 处**，仅 3 个业务文件：`MainActivity.java`、`FolderImportActivity.java`、`Ui.java`（`core/UiTokens.java` 自身除外） | 26 处由 `UiTokens.color(Role)` → `Ui.color(ctx,Role)`；面可控，不需大重构 |
| 五导航 | `MainActivity.java:332-386 navigation()`：标签 `:339` `{"▤书库","◎发现","✧想法","▦记录","⚙关于"}`；路由 `show():393-414`（`tab==0` library / `tab==1` network / 其余 about）；选中态 `:356-363` 单行/48dp/desc 为 T-B3 成果 | I3 改 5→4 时**复用**这套单行/48dp/desc/选中态实现；旧入口按 §2.3 台账逐条兼容 |
| 插件入口 | `MainActivity.java:1746`「应用插件」→ `PluginActivity`；`PluginActivity.java:238-260` 安装默认禁用、`:252` 真实访问范围文案、`:293-330` 启用/禁用/移除、`:332+` 运行结果 | P1-A 只迁入口与呈现，**不动** `PluginStore` 存储格式与文案语义 |
| 插件契约 | `PluginManifest.java:21-25`：`schema=1`、`capability=txt-report`、`BUILTIN_ID=openleaf.text-audit`；`PluginStore.java:16` `MAX_PLUGINS=20`；`PluginTextReport.java:14-15` `MAX_TEXT_BYTES=1MiB`、`MAX_EXAMPLES=20` | 五边界（schema1/txt-report/TXT·MD/16KiB/20/1MiB）**原样保留**，写进详情文案 |
| 正文像素基线 | `validation/BASELINE-V3.md:41-49`：`differingPixels=0` 仅正文区；chrome（顶/底栏、页脚、状态栏、背景、按钮、tab 选中态、弹层空态）允许且预期变化 | 方向切换只改 chrome，**正文区 `differingPixels=0` 仍成立**；主动重排不要求同像素但须回原文锚点 |
| core 门禁 runner | `validation/run-coretests.ps1`：纯 JVM、JDK17 `--release 17`、glob `*Test.java` 逐类启动、exit code 统计 | 新断言必须写进 **`UiTokensTest.java`**（名字保留才会被自动纳入）；基线 91/91 → 扩为方向矩阵 |
| 原型方向 CSS | 原型 `.html:7` `:root`=A；`:19` `[data-theme=tool]`=B（**未覆盖** `--danger/--warn`，继承 A）；`:19` `[data-theme=gallery]`=C（覆盖 danger/warn）；`:8` `.warn{color:var(--warn);background:#f1e8cf}` 硬编码浅底 | A/B 继承的 danger/warn 值确证；warn/danger 底必须令牌化；B muted/tint 4.47 已独立复算复现 |

### 0.2 三方向令牌与对比度已独立复算（与规格 §3.3 逐项一致）

用 `ThemePalette.ratio()` 同算法复算：`A ink/bg 10.76 · muted/soft 4.74 · muted/tint 4.53`；`B ink/bg 10.11 · muted/soft 4.66 · **muted/tint 4.47 FAIL**`；`C ink/bg 12.69 · muted/soft 6.27 · muted/tint 5.40`。`on/accent`：A 8.12 / B 6.78 / C 7.97。`danger/surface`：A 6.56 / B 6.51 / C 7.52。`warn/surface`：A 6.70 / B 6.65 / C 9.04。**结论**：规格 §3.3 数值全部复现，B/tint 近失属实，C 浅底 warn 1.20 / danger 1.44 属实。新增状态底建议值（本文 §3.3）已逐项验算 ≥4.5:1。

### 0.3 三个必须知悉的判断

1. **v3 是有效基础，不推倒重来**（规格 §2.3）：`UiTokens` 骨架、`ThemePalette`、`Ui` 令牌工厂、T-B 书库/导入/tab 全部保留；v4 只做「换色值 + 加方向轴 + 补 WARN/状态底 + 门禁方向化」的增量。
2. **静态入口 ≠ 可达**：`ui-v3-redesign@09f7312` 只证明 T-A/T-B 代码路径与 core 91/91；I 期真机验收前须由 QA 补 D0 运行证据（截图/返回栈/大字号/缺文件样本），否则验收结论不成立（R7）。
3. **B 层不是 UI 任务**：五个虚构插件、`tab=1` 未来市场、七类入口、细粒度权限、版本事务、安全模式、30 插件——全部不进 A 层 APK；B 层单独立项见本文 §6。

---

## 1. 实现方案

### 1.1 核心难点与对策

| 难点 | 对策 |
|---|---|
| **方向轴与阅读主题轴正交**：切 C 深 chrome 不得强制正文变深底 | `CHROME[direction][Role]` 只管 chrome；`ThemePalette.resolve()` 继续管 4 档阅读纸；两个偏好分 SP 分 key 持久化；`UiTokens.paper/paperInk` 不接 direction |
| **B 方向 muted/tint 4.47 近失** | `canPlaceSecondaryOn(direction, bg)` 按方向索引色值算 ratio；B/tint 返回 false；调用方（次级文字）改 `PRIMARY` 文字或 `SURFACE` 底；**不改原型色值**，不因 A 达标全局放行；单测钉死 |
| **原型 warn/danger 硬编码浅底在 C 不可读** | 新增 `Status{WARN,DANGER}` 状态底令牌，`STATUS_BG[direction][status]` 按方向给值；C 用深底配浅前景；`.warn` 的 `#f1e8cf` 绝不照抄；单测断言三方向 fg/bg ≥4.5 |
| **`ON_DANGER` v4 未定义** | A/B 保持白 `0xFFFFFFFF`（对 danger 6.63），C 用 `on` `0xFF283127`（对 C danger 7.65）；`color(direction, ON_DANGER)` 方向化 |
| **方向切换保留状态、不重建正文** | 切换只写偏好 + 重绘 chrome；正文色仍由 `ThemePalette` 决定；阅读位置（prefs）、书库 tab/query/selection（`onSaveInstanceState` 已有）、插件启停（`openleaf_plugins` SP）均不被动；进程内缓存 last-direction，`onResume` 检测变化用 `recreate()` + 状态包恢复 |
| **四导航 5→4 且旧入口不丢** | `NavDestination` + `NavRouter` 显式迁移表；T-B3 单行/48dp/desc/选中态直接复用；旧 `tab=1`、旧「关于→应用插件」、想法/记录外开全部给可解释跳转 |
| **扩展中心只呈现真实能力** | A 层只有「发现（真实边界文案）」+「已安装（text-audit）」；`PluginScreen` 复用真实视图；市场/七类入口/权限勾选/固定快捷位/安全模式不渲染可点控件 |
| **26 处取色调用面的方向注入** | 在 Android 边界 `UiPrefs.direction(Context)` 读偏好，`Ui.color(Context,Role)` 统一注入；core `UiTokens` 保持纯 JVM 零 Android import，单测可直测方向矩阵 |

### 1.2 技术选型（零新依赖）

- **令牌层**：纯 JVM `org.openleaf.reader.core.UiTokens`（延续 v3），新增 `Direction`、`Status` 两个 `enum`；无 Android import、无新三方库。
- **偏好存储**：Android `SharedPreferences`，新 `UiPrefs`（`SP="openleaf_ui"`, `KEY_DIRECTION="direction"`, int 0/1/2, clamp），与 `reader`/`shelf`/`openleaf_plugins` 各自独立。
- **导航**：现有 `MainActivity` 内线性布局 + `Ui.button` 令牌工厂，不引入 Navigation Component（保持零新依赖、可独立回退）；`NavDestination`/`NavRouter` 为纯数据/纯函数。
- **扩展**：复用现有 `PluginStore`/`PluginManifest`/`PluginTextReport`/`PluginScreen`，`ExtensionScreen` 为薄壳视图容器。
- **测试**：纯 JVM 断言并入 `UiTokensTest.java`；无 JUnit。
- **架构模式**：MVC 轻量（Activity=Controller/View，`core`=Model/纯函数）；令牌单一真源 + Android 边界注入，避免全局可变状态。

### 1.3 关键决策：为什么在 `UiTokens` 上扩展，不推倒 v3 T-A/T-B

1. **T-A 骨架已验证**：11 角色、`canPlaceSecondaryOn` 严格门禁、字级/圆角/间距、热力 alpha、4 档阅读纸委托——core 91/91 全绿；推倒重来会丢掉已验的对比度门禁与 0.30 开书 NPE 防线。
2. **T-B 业务已落地且计数口径敏感**：续读主卡/三态空态、导入 N/M/K/H、tab 单行与选中态都是硬验收锚点（LIB-STATE/IMP-SET/A11Y）；I1/I3 只需调层级/密度/文案/导航项数，重写会引入回归。
3. **方向是「表现层轴」不是「第二套数据模型」**（v4 §4.2）：三方向共享一套数据模型/权限/状态，最自然的落点就是给既有令牌层加一维索引，而不是复制三份 Activity。
4. **回退成本低**：保留 `CHROME[theme]` 旧实现的回退开关，方向偏好默认 A（未写入时等价 v3 行为，仅色值变），任何 I 期批次可独立回退。

### 1.4 原型有但工程不能直接搬 → 逐项处理

| 原型元素 | 工程处理 |
|---|---|
| `body[data-theme=tool\|gallery]` 方向切换**重置**页面/搜索/筛选 | 只属于 HTML 评审台（DIR-03）；产品偏好切换**保留**搜索/筛选/选中/阅读位置/插件状态 |
| `.warn{background:#f1e8cf}` 硬编码浅底 | 令牌化为 `STATUS_BG[direction][WARN]`，C 用深底；不照抄 |
| `[data-theme=tool]` 未覆盖 `--danger/--warn`（继承 A） | 工程显式给 B 的 danger/warn = A 值（`0xFF9C3F30`/`0xFF77551E`），不靠 CSS 继承 |
| 5 个虚构插件、0/5/30 目录密度、市场榜单/评分、七类入口、固定快捷位、权限勾选、安全模式 | A 层不渲染可点控件；仅作为带「虚构样例/设计压力情境」标记的文档/原型内容（红线，§5.2） |
| 宽屏侧栏、完整备份恢复、B 批量状态操作 | 规格但非本轮 A 层完整实现；侧栏按 v4 §12.1 另行实现，备份沿用真实 `LibraryBackup` 范围 |

---

## 2. 文件列表（精确路径 + 职责 + 为什么）

> 路径相对 `openleaf-qa-c0b6e3/`。**新增 3 个 / 修改 13 个 / 不改 3 类**。

### 2.1 新增文件

| 文件 | 职责 | 为什么新增 |
|---|---|---|
| `app/src/main/java/org/openleaf/reader/core/Direction.java` | 纯 JVM `enum Direction{STUDY(0),TOOL(1),GALLERY(2)}` + `fromInt(int)`（clamp 到 0..2）+ `count()=3` + `label()` | 方向轴需被 core 单测与 Android 共用；放 core 保持 `UiTokens` 零 Android import；clamp 单一真源，避免各 Activity 硬编码 0..2 |
| `app/src/main/java/org/openleaf/reader/UiPrefs.java` | 方向偏好持久化：`SP="openleaf_ui"`、`KEY_DIRECTION="direction"`、`direction(Context)`/`setDirection(Context,int)`；进程内 `sCachedDirection` 检测切换 | 与 `ThemeResolver` 的 `reader` SP/`theme` 正交；集中读写与切换检测，避免散落 SharedPreferences 造成轴混用 |
| `app/src/main/java/org/openleaf/reader/ExtensionScreen.java` | 扩展一级页薄壳视图容器：发现（真实边界文案）/已安装（复用 `PluginScreen` 构建 `PluginStore.list()` 卡片）；P1-B/B 层入口以只读说明呈现 | I3 建立「扩展」一级目的地后需要一个承载页；复用 `PluginScreen` 避免两套插件视图逻辑 |

### 2.2 修改文件（按工作包归类）

| 文件 | 修改点 | 归属 | 为什么 |
|---|---|---|---|
| `core/UiTokens.java` | `Role` 加 `WARN`（12 角色）；`CHROME[3][12]`；`color(int direction,Role)` 语义换轴 + `color(Role)` 默认 A；新增 `Status{WARN,DANGER}` + `STATUS_BG[3][2]` + `statusBackground(direction,status)`；`ON_DANGER` 方向化；`canPlaceSecondaryOn(int direction,Role)` + 旧单参保留；`contrastOk(int direction,Role,Role)` 重载 | T | 令牌单一真源的增量落点，规格 §3.4 |
| `core-tests/UiTokensTest.java` | 11→12 角色断言；三方向 ARGB 全表；方向对比度矩阵；`B/tint canPlace==false`、`A/soft==true`、`C warn/danger 底令牌化≥4.5`；`ON_DANGER` 方向化；`fromInt` clamp；旧 91 断言值按方向更新 | T | 门禁必须随方向矩阵扩，否则 A 达标掩盖 B/C 缺陷；runner 按名字自动纳入 |
| `org/openleaf/reader/Ui.java` | `primaryToken/secondaryToken/tokenText/tokenCard/coverShape` 内部改 `UiTokens.color(UiPrefs.direction(c), role)`；新增 `Ui.color(Context,Role)`；保留全部原签名与 48dp/ripple/描边行为 | T | 26 处取色统一注入方向的 Android 边界；不动 0.62 A11Y-1 锚点 |
| `org/openleaf/reader/MainActivity.java` | `navigation()` 5→4（`NavDestination` 驱动）；`show()` 4 路路由；`about()` 拆「我的」分组；旧入口兼容跳转；26 处 `UiTokens.color(Role)`→`Ui.color(this,Role)`；书库顺序/状态矩阵/导入计数文案；方向开关入口（我的→外观与阅读偏好） | T / I1 / I3 / P1-A | 一页承载书库+导航+关于，I1/I3/P1-A 都改它；按方法分批以利回退 |
| `org/openleaf/reader/FolderImportActivity.java` | 26 处中本文件的取色改 `Ui.color`；导入计数 N/M/K/H 文案与「全选当前结果」语义核对 | T / I1 | 沿用已落地解析/授权引擎，只调呈现与文案 |
| `org/openleaf/reader/PickerImport.java` | 导入来源面板：内置「选择文件/扫描文件夹」置顶；来源按需出现；「到扩展查找其他来源」指向真实扩展边界而非假市场 | I1 | 规格 §4.1/§6.2 的来源呈现；实际类名为 `PickerImport`（final class，非 Activity），已核对 |
| `org/openleaf/reader/LocalFilesActivity.java` | 导入结果四类统计（成功/已存在/失败/未处理）与取消不计失败文案 | I1 | IMP-SET 对账口径 |
| `org/openleaf/reader/ReaderActivity.java` | 主栏固定「目录/排版/听书/更多」（`:404/409/411` 附近）；排版草稿取消零写入/应用一次/回原文锚点；按书目录规则文案；「更多」承接查找/编码/编辑/段落体检；取色改 `Ui.color` | I2 | 规格 §4.2/§6.3；不动解析器 |
| `org/openleaf/reader/StyleDraft.java`、`ReaderStyle.java`、`ParagraphPreview.java`、`ReflowUi.java` | 草稿小样文案统一；段落体检试用 UI 并入「更多」真实区不新增一级入口 | I2 | 保留草稿模型，只调层级与文案 |
| `org/openleaf/reader/EpubActivity.java`、`PdfActivity.java`、`ComicActivity.java` | 各格式 chrome 取色改 `Ui.color`；固定版式不支持重排等边界文案；漫画 RTL/双页保真实页；不动正文纸色 | I2 | 正文 `differingPixels=0`，只改 chrome |
| `org/openleaf/reader/AudioPlayerActivity.java`、`OpenLeafPlayer.java`、`TtsActivity.java` | 面板开合不重建会话、暂停/停止区分、歌词无时间戳、TTS 与本地音频不同会话、定时器标对象 | I2 | MEDIA-SESSION；不动解码器/后台服务 |
| `org/openleaf/reader/PluginActivity.java` | 「已安装」真实状态呈现迁入扩展；保留安装/启用/运行/移除与 `:252` 真实文案；调试入口保留兼容跳转 | P1-A / P2-A | 只换入口与呈现，不动 `PluginStore` 格式/schema |
| `org/openleaf/reader/PluginScreen.java` | 抽出可复用视图构建（状态卡/访问范围卡/结果卡）供 `ExtensionScreen` 与 `PluginActivity` 共用 | P1-A | 避免扩展页与管理页两套插件视图 |
| `app/src/main/AndroidManifest.xml` | 仅当兼容跳转需要新增/调整 activity 别名或 intent-filter 时改（I3 台账确认后） | I3 | 兼容旧外开路径；无需要则不改 |
| `core-tests/PluginTextReportTest.java`（及插件相关 core 测试） | P1-A 迁移后补「状态机/文案/边界一致」断言，不改 schema 行为 | P1-A | CORE-00/EXT-MIGRATE 的纯 JVM 侧证据 |

### 2.3 明确不新增 / 不修改

- **不改** `core/ThemePalette.java`、`ThemeResolver.java`、`ReaderReturnFocus`（0.64 焦点回退基线）：阅读纸 4 档、主题跟随、焦点回退语义全部原样。
- **不改** `PluginStore.java` 存储格式 / `PluginManifest.java` schema 1 / `PluginTextReport.java` 边界常量（16KiB/20/1MiB/TXT·MD）。
- **不新增** 第五个 tab、任何虚构插件数据文件、假市场/假权限 UI 类、B 层执行机制类（单独立项）。

---

## 3. 数据结构与接口

### 3.1 方向枚举与状态枚举（core，纯 JVM）

```java
// core/Direction.java
public enum Direction {
    STUDY(0), TOOL(1), GALLERY(2);
    private final int value;
    Direction(int value){ this.value = value; }
    public int value(){ return value; }
    public static Direction fromInt(int v){
        return v == 1 ? TOOL : (v == 2 ? GALLERY : STUDY);   // clamp: 非法一律 STUDY
    }
    public static int count(){ return values().length; }     // 3
}
```

```java
// UiTokens 内新增
public enum Role {  // 12 角色：v3 11 + WARN
    BACKGROUND, SURFACE, SOFT, PRIMARY, SECONDARY, ACCENT,
    ACCENT_SOFT, ON_ACCENT, DIVIDER, DANGER, WARN, ON_DANGER
}
public enum Status { WARN, DANGER }   // 状态底令牌（非 Role，保持 Role=12）
```

### 3.2 令牌表（三方向逐项 ARGB，工程照此实现）

| Role（原型变量） | A STUDY `:root` | B TOOL `[data-theme=tool]` | C GALLERY `[data-theme=gallery]` |
|---|---|---|---|
| `BACKGROUND` `--bg` | `0xFFF6F5EF` | `0xFFF3F5F6` | `0xFF222923` |
| `SURFACE` `--surface` | `0xFFFFFEF8` | `0xFFFCFDFE` | `0xFF29322B` |
| `SOFT` `--soft` | `0xFFEAECE3` | `0xFFE7EDF1` | `0xFF353F35` |
| `PRIMARY` `--ink` | `0xFF243D31` | `0xFF293E50` | `0xFFF0EDDF` |
| `SECONDARY` `--muted` | `0xFF5B6B60` | `0xFF596B7B` | `0xFFC0C6B7` |
| `DIVIDER` `--line` | `0xFFCED4C9` | `0xFFCBD4DC` | `0xFF586354` |
| `ACCENT` `--accent` | `0xFF285840` | `0xFF315E80` | `0xFFDDC497` |
| `ON_ACCENT` `--on` | `0xFFFFFEF8` | `0xFFFCFDFE` | `0xFF283127` |
| `ACCENT_SOFT` `--tint` | `0xFFE0E9DB` | `0xFFDEE9F1` | `0xFF3E493B` |
| `DANGER` `--danger` | `0xFF9C3F30` | `0xFF9C3F30`（继承 A） | `0xFFF2B5A4` |
| `WARN` `--warn`（新增） | `0xFF77551E` | `0xFF77551E`（继承 A） | `0xFFEED29C` |
| `ON_DANGER`（方向化） | `0xFFFFFFFF` | `0xFFFFFFFF` | `0xFF283127`（=`on`） |
| `STATUS_BG[WARN]`（新增底） | `0xFFF1E8CF` | `0xFFF0E7D4` | `0xFF4A4030` |
| `STATUS_BG[DANGER]`（新增底） | `0xFFF6E3DE` | `0xFFF5E2DD` | `0xFF4A312B` |
| `DESK`（非产品角色） | `0xFFEAE9E2` | 同左 | 同左（**不得作页面根容器**） |

> `STATUS_BG` 建议值已逐项验算：`WARN fg / WARN_BG` A 5.54、B 5.51、C 6.93；`DANGER fg / DANGER_BG` A 5.36、B 5.31、C 6.75；`ON_DANGER / DANGER` A/B 6.63、C 7.65。若设计后续调整色值，必须重跑 §8 门禁。

### 3.3 warn/danger 底令牌化 API 与 ON_DANGER 方向化（工程师照此实现）

```java
// —— 取色（方向重载）——
public static int color(int direction, Role role);        // direction 先 clamp(Direction.fromInt)
public static int color(Role role);                        // ≡ color(Direction.STUDY.value(), role)
public static int statusBackground(int direction, Status s); // STATUS_BG[direction][s]
public static int statusForeground(int direction, Status s); // WARN→Role.WARN / DANGER→Role.DANGER
public static int onStatus(int direction);                 // ≡ color(direction, Role.ON_DANGER)（危险实心按钮前景）

// —— 门禁（方向化）——
public static boolean contrastOk(int direction, Role fg, Role bg);
public static boolean canPlaceSecondaryOn(int direction, Role bg); // B/tint=false；A/soft=true
public static boolean canPlaceSecondaryOn(Role bg);               // 保留，≡ A
public static boolean canPlaceStatusOn(int direction, Status s);  // fg/bg ≥ 4.5，三方向均 true
```

- **warn 呈现**：底 `statusBackground(d, WARN)`，字 `statusForeground(d, WARN)`；**严禁** `#f1e8cf` 硬编码。
- **danger 呈现（描边/浅底）**：底 `statusBackground(d, DANGER)`，字 `Role.DANGER`。
- **danger 呈现（实心按钮）**：底 `color(d, DANGER)`，字 `onStatus(d)`（A/B 白、C 深）。
- **次级文字**：先 `canPlaceSecondaryOn(d, bg)`，false 则改 `PRIMARY` 文字或 `SURFACE` 底（B 方向 tint 上必须走此分支）。

### 3.4 偏好 key 与导航目标模型

```java
// UiPrefs（Android）
SP = "openleaf_ui";  KEY_DIRECTION = "direction";  // int 0/1/2，默认 0(STUDY)
static int  direction(Context c);                    // 读 SP，clamp via Direction.fromInt
static void setDirection(Context c, int d);          // 写 SP + 更新 sCachedDirection
static boolean directionChanged(Context c);          // onResume 检测，供 recreate 判定

// NavDestination（Android，纯数据）
final class NavDestination {
    final int id; final String label; final String desc; final Class<?> target; // target 可为 null=MainActivity 内页
    // 四目的地：SHELF(0) / MEDIA(1) / EXTENSIONS(2) / MINE(3)
}
// NavRouter（纯函数）：旧入口 -> 新目的地 + 兼容跳转说明
static Route route(int legacyTab, String legacyEntry);
```

### 3.5 类图（Mermaid `classDiagram`）

```mermaid
classDiagram
    class Direction {
        <<enumeration>>
        STUDY
        TOOL
        GALLERY
        +fromInt(int) Direction
        +count() int
        +value() int
    }
    class Status {
        <<enumeration>>
        WARN
        DANGER
    }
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
        WARN
        ON_DANGER
    }
    class UiTokens {
        <<core, pure JVM>>
        -int[][] CHROME
        -int[][] STATUS_BG
        +color(int direction, Role) int
        +color(Role) int
        +statusBackground(int, Status) int
        +statusForeground(int, Status) int
        +onStatus(int) int
        +paper(int theme, int bg, int ink) int
        +paperInk(int theme, int bg, int ink) int
        +canPlaceSecondaryOn(int, Role) boolean
        +canPlaceSecondaryOn(Role) boolean
        +contrastOk(int, Role, Role) boolean
        +canPlaceStatusOn(int, Status) boolean
        +textSizeSp(Typography) int
        +radiusDp(Radius) int
    }
    class ThemePalette {
        <<core, unchanged>>
        +PRESET_COUNT int
        +MIN_CONTRAST double
        +resolve(int,int,int) int[]
        +ratio(int,int) double
        +clamp(int) int
    }
    class UiPrefs {
        <<Android>>
        +direction(Context) int
        +setDirection(Context,int) void
        +directionChanged(Context) boolean
    }
    class Ui {
        <<Android helpers>>
        +color(Context, Role) int
        +primaryToken(Context,String,Runnable,String) Button
        +secondaryToken(Context,String,Runnable,String) Button
        +tokenText(Context,String,Typography,Role) TextView
        +tokenCard(Context,Role,Radius) LinearLayout
    }
    class NavDestination {
        +int id
        +String label
        +String desc
        +Class target
    }
    class NavRouter {
        +route(int legacyTab, String legacyEntry) Route
        +destinations() List~NavDestination~
    }
    class MainActivity {
        -int tab
        +navigation() void
        +show() void
        +library() void
        +about() void
        +applyDirection() void
    }
    class ReaderActivity {
        +openStyleSettings() void
        +openChapterRuleSettings() void
        +openMoreMenu() void
    }
    class ExtensionScreen {
        +render() void
        +showDiscoverBoundary() void
        +showInstalled() void
    }
    class PluginActivity {
        +confirmInstall() void
        +refresh() void
        +showEntry() void
        +showReport() void
    }
    class PluginScreen {
        <<reusable view builder>>
        +stateCard() View
        +accessCard() View
        +resultCard() View
    }
    class PluginStore {
        <<unchanged format>>
        +MAX_PLUGINS int
        +list() List~Installed~
        +install(PluginManifest,Source) void
        +setEnabled(String,boolean) void
        +remove(String) void
    }
    class PluginManifest {
        <<schema 1, unchanged>>
        +CAPABILITY String
        +BUILTIN_ID String
    }

    UiTokens --> Direction : direction index
    UiTokens --> Status : status bg index
    UiTokens --> Role : color key
    UiTokens --> ThemePalette : ratio/clamp + paper delegate
    Ui --> UiTokens : color(direction,role)
    Ui --> UiPrefs : direction(Context)
    MainActivity --> Ui : token helpers
    MainActivity --> NavRouter : show()/navigation()
    NavRouter --> NavDestination : builds
    MainActivity --> ExtensionScreen : tab=2 host
    ExtensionScreen --> PluginScreen : reuse views
    ExtensionScreen --> PluginStore : list()
    PluginActivity --> PluginScreen : reuse views
    PluginActivity --> PluginStore : install/enable/remove
    PluginActivity --> PluginManifest : schema 1
    ReaderActivity --> Ui : token helpers
```

---

## 4. 时序 / 流程（Mermaid `sequenceDiagram`）

### 4.1 方向切换：只换 chrome，不动正文/位置/插件状态

```mermaid
sequenceDiagram
    actor U as 用户
    participant M as 我的页(外观与阅读偏好)
    participant P as UiPrefs
    participant C as MainActivity/ReaderActivity
    participant T as UiTokens(core)
    participant TP as ThemePalette
    U->>M: 选择方向 B(TOOL)
    M->>P: setDirection(ctx, 1)
    P->>P: 写 SP openleaf_ui/direction=1 + 更新 sCachedDirection
    Note over M,C: 只保存外观偏好；不写 reader/theme、不写阅读位置、不写 plugin 状态
    M->>C: finish() 返回上层 / onResume 检测 directionChanged
    C->>P: directionChanged(ctx)
    alt 方向变化且当前页需重绘
        C->>C: onSaveInstanceState 保存 tab/query/selection/面板态
        C->>C: recreate()
    else 无需重建
        C->>C: reapplyChrome() 原地重绘
    end
    C->>C: navigation()/library()/toolbar 重绘
    C->>T: color(direction=1, Role.ACCENT 等) via Ui.color
    T-->>C: B 方向 chrome 色
    C->>TP: paper/readInk 仍按 reader/theme 独立解析
    TP-->>C: 阅读纸色不变（C 深 chrome 也不强制正文深底）
    Note over C: 阅读位置/书库搜索/选中/插件启停全部沿用；正文区 differingPixels=0
```

### 4.2 四导航迁移：入口对照与返回栈

```mermaid
sequenceDiagram
    actor U as 用户
    participant N as MainActivity.navigation()
    participant S as show()/NavRouter
    participant X as 目标 Activity/内页
    U->>N: 点击四目的地之一
    N->>S: tab = id(0书库/1媒体/2扩展/3我的)
    S->>S: NavRouter.route(tab)
    alt tab=0 书库
        S->>S: library() 保留 tab/query/selection
    else tab=1 媒体
        S->>S: 媒体内页(音频/视频/漫画分类)；来源面板可开 MediaSource/Legado/Catalog
    else tab=2 扩展
        S->>X: ExtensionScreen(发现真实边界/已安装)
    else tab=3 我的
        S->>S: about()→阅读与记录/文件与任务/数据与设置
    end
    Note over S,X: 旧入口兼容：旧tab=1(发现)→按任务可解释跳转；想法/记录外开保留；旧“关于→应用插件”→扩展已安装同一任务
    U->>X: 系统返回 / 关闭内容页
    X-->>S: 先关面板 → 回原列表上下文；底栏仅在四目的地显示，内容页隐藏
```

**入口对照台账（I3 施工图，规格 §2.3）**：

| 旧入口（当前） | 新目的地 | 迁移规则 | 兼容跳转（必须保留） |
|---|---|---|---|
| 书库 `tab=0` | 书库 | 续读/作品身份/导入/筛选，只调层级密度 | 旧深链/历史 `tab=0` 直达书库 |
| 发现 `tab=1`→`network()` | 拆分：内容来源→导入/媒体；插件发现→扩展 | 当前「发现」≠未来「扩展发现」；`LegadoActivity`/`CatalogActivity`/`MediaSourceActivity` 保留 | `tab=1` 至少一条可解释跳转（待明确 Q1） |
| 想法 外开 `IdeasActivity` | 我的→阅读与记录 | 保留内容与编辑态 | 旧外开路径不失效 |
| 记录 外开 `StatsActivity` | 我的→阅读与记录 | 保留历史条目/目标 | 旧外开路径不失效 |
| 关于 内页 `about()` | 我的→数据与设置 | 关于文本/版本/许可证留我的 | 旧「应用插件」按钮→扩展「已安装」同一任务 |
| `openleaf.text-audit` | 扩展「已安装」 | schema1/txt-report/边界不变 | 旧插件入口→同一管理任务 |

**硬约束**：新增插件不得产生第五个 tab；音频/视频/漫画是媒体内部分类（NAV-04）。

### 4.3 扩展中心真实状态机（A 层，现有 `openleaf.text-audit` + schema 1）

```mermaid
sequenceDiagram
    actor U as 用户
    participant E as ExtensionScreen
    participant A as PluginActivity
    participant M as PluginManifest
    participant ST as PluginStore
    participant R as PluginTextReport
    U->>E: 进入扩展 → 发现 / 已安装
    E->>ST: list()
    ST-->>E: 已安装条目(默认 text-audit：未装或已装)
    alt 发现页(B 未就绪)
        E-->>U: 只读说明「暂无可发现的扩展来源；本地 JSON 可从设备导入」(无可点安装)
    else 内置目录/本地 JSON
        U->>A: 选择来源 → 解析清单
        A->>M: parse(schema=1, capability=txt-report, ≤16KiB, prefixes 1-8)
        M-->>A: manifest(或真实失败原因)
        A-->>U: 确认安装(默认禁用) + 真实访问范围文案(:252)
        U->>A: 安装(默认禁用)
        A->>ST: install() → enabled=false
        A-->>U: 已安装、尚未启用
    end
    U->>A: 启用
    A->>ST: setEnabled(id, true)
    U->>A: 运行(主动选择 UTF-8 TXT/MD ≤1MiB)
    A->>R: 读取+统计+标题候选(≤20)
    R-->>A: Report(宿主原生结果)
    A-->>U: 结果(总行数/空行/标题候选)
    U->>A: 移除
    A->>ST: remove() → 只删安装记录，不删源文件
    Note over E,A: 不出现市场/榜单/评分/七类入口/假权限勾选/固定快捷位/安全模式开关
```

**状态机**（单插件真实集合）：`未安装 →(安装,默认禁用) 已安装未启用 ⇄(启用/禁用) 已启用 →(运行) 结果 →(移除) 未安装`。每一步失败给真实原因（禁用/移除/超限/schema 不符/文件超限/取消），不虚报成功（EXT-MIGRATE/CORE-00/PROTO-BOUND）。

### 4.4 B 层未就绪时的 UI 真实边界

```mermaid
sequenceDiagram
    actor U as 用户
    participant E as ExtensionScreen
    U->>E: 查找未来能力(词典/来源/媒体插件)
    E-->>U: 「该能力依赖后续宿主执行机制；当前不可用」(只读说明)
    U->>E: 尝试固定快捷位/权限勾选/安全模式
    E-->>U: 不渲染可点控件；仅文字说明真实边界
    Note over E: 核心阅读/文本体检/本地导入仍可用(CORE-00)；无假安装/假市场/假权限开关
```

---

## 5. 任务分解（有序、含依赖、可直接派工程师）

> 按规格 §6 分期。**D0/D1 已完成，不重做**；以下 T + 6 个实施任务均标注体量/依赖/并行性/验收 ID。派工粒度对应上文文件列表。
>
> 验收 ID 取自 v4 §11.1，另含规格新增 `EXT-MIGRATE`（A 层迁移）与 `PROTO-BOUND`（原型/产品边界）。

### 5.0 已完成基线（不派工，不重做）

| 阶段 | 状态 | 验收 | 备注 |
|---|---|---|---|
| D0 固定 0.64.0 基线 | 静态部分已完成；**运行证据待 QA 补** | BASE-64 | I 期真机前补截图/返回栈/大字号/缺文件样本（R7）；非开发任务 |
| D1 设计/原型评审 | 已完成 | DIR-03 / PROTO-BOUND | 74/74 浏览器断言；原型不当 APK |

### T · 令牌增量（I 期共用前置，P0）

- **目标文件**：`core/UiTokens.java`、`core/Direction.java`（新增）、`core-tests/UiTokensTest.java`、`Ui.java`、`UiPrefs.java`（新增）。
- **内容**：§1.1/§3 全部——12 角色 + `CHROME[3][12]` + `Status` 状态底 + `ON_DANGER` 方向化 + `canPlaceSecondaryOn(direction,role)` + `Direction.fromInt` clamp + `UiPrefs` 正交持久化 + `Ui.color` 注入 + 26 处取色点改 `Ui.color` + 三方向矩阵单测。
- **验收 ID**：`DIR-03`（令牌层 + 呈现）、`THEME`、`CORE-00`（core 全绿，91→方向矩阵）。
- **体量**：中（5 文件，含 2 新增；单测约 +40 断言）。
- **依赖**：无（基于 `ui-v3-redesign@09f7312`）。**并行**：是（完成后解锁 I1/I2/I3/P1-A）。**回退**：保留 `CHROME[theme]` 旧实现开关，方向默认 A。

### I1 · 书库与导入（P0）

- **目标文件**：`MainActivity.java`（library/populateShelf/showShelfLoading/showFavorites）、`FolderImportActivity.java`、`PickerImport.java`、`LocalFilesActivity.java`、`core-tests` 导入计数相关。
- **内容**：书库首屏顺序（搜索→单一续读→范围/筛选→书籍，三者分离）；六态状态矩阵文案；导入 N/M/K/H 语义、筛选不取消选择、全选仅可见可选项、提交显示总数/目标合集/引用复制、完成四类对账、取消不计失败、重试仅失败项；来源按需出现，「到扩展查找其他来源」指向真实扩展边界。
- **验收 ID**：`LIB-STATE`、`IMP-SET`、`CORE-00`、`A11Y`、`DIR-03`、`THEME`。
- **体量**：中（4–5 文件）。**依赖**：T、D0 运行证据。**并行**：与 I2/I3 并行。**回退**：书库/导入分开回退，不改解析/授权引擎。

### I2 · 阅读与媒体层级（P0）

- **目标文件**：`ReaderActivity.java`、`StyleDraft.java`、`ReaderStyle.java`、`ParagraphPreview.java`、`ReflowUi.java`、`EpubActivity.java`、`PdfActivity.java`、`ComicActivity.java`、`AudioPlayerActivity.java`、`OpenLeafPlayer.java`、`TtsActivity.java`、draft/session 相关 core 测试。
- **内容**：主栏固定「目录/排版/听书/更多」；排版草稿进入拷贝/调整只改小样/取消零写入/应用一次/回原文锚点；按书目录规则文案；「更多」承接查找/编码/编辑/标注/段落体检（不新增一级入口）；媒体三类各自会话语义；文本选择动作仅在真实选区；「更多」扩展区为空不渲染空分组。
- **验收 ID**：`READ-DRAFT`、`READ-CTX`、`MEDIA-SESSION`、`NAV-04`、`CORE-00`、`A11Y`、`THEME`。
- **体量**：大（11+ 文件）。**依赖**：T、D0 各格式/会话基线盘点。**并行**：与 I1/I3 并行。**回退**：按阅读格式/媒体类型独立回退，不改解析器/解码器。

### I3 · 四导航迁移（P0）

- **目标文件**：`MainActivity.java`（navigation/show/about）、`NavDestination.java`（新增）、`NavRouter.java`（新增）、`IdeasActivity.java`、`StatsActivity.java`、`MediaSourceActivity.java`/`LegadoActivity.java`/`CatalogActivity.java`、`AndroidManifest.xml`（如需）、路由 core 测试。
- **内容**：5→4 复用 T-B3 单行/48dp/desc/选中态；四目的地固定；旧入口逐条兼容（§4.2 台账）；宽屏侧栏同四项不同显；内容与锚点迁移不与视觉批次绑定。
- **验收 ID**：`NAV-04`、`CORE-00`、`BASE-64`、`A11Y`、外部文件打开与返回逐条对照。
- **体量**：中（5–7 文件，含 2 新增）。**依赖**：T、§2.3 台账完善、D0。**并行**：与 I1/I2 并行。**回退**：独立恢复原 5 项外壳，不牵动书籍数据。

### P1-A · 扩展壳层 + 真实插件迁移（P1，可与 I 期并行）

- **目标文件**：`ExtensionScreen.java`（新增）、`PluginActivity.java`、`PluginScreen.java`、`MainActivity.java`（`about()` 旧入口转向、tab=2 承载）、插件相关 core 测试。
- **内容**：扩展一级页两真实分区（发现=真实边界文案；已安装=text-audit 真实状态）；详情用途/开发者/真实访问范围/兼容容量边界（schema1·txt-report·TXT·MD·16KiB·20·1MiB）；运行与结果真实路径；**不出现**市场/榜单/七类入口/固定位/更新/安全模式可点 UI；五个虚构插件不进 APK。
- **验收 ID**：`EXT-MIGRATE`（新增）、`CORE-00`、`NAV-04`、`BASE-64`、`PROTO-BOUND`。
- **体量**：中（4–5 文件，含 1 新增）。**依赖**：T、I3（扩展为一级目的地）。**并行**：I3 建立 tab=2 后可与 I1/I2 并行。**回退**：只换入口与文案，不动 `PluginStore` 格式/schema。

### P2-A · A 层真实生命周期呈现（P1）

- **目标文件**：`PluginActivity.java`、`PluginScreen.java`、`ExtensionScreen.java`。
- **内容**：只呈现现有「安装/默认禁用/启用/运行/移除」真实状态与文案；失败/禁用/移除给真实原因；**不显示假更新增量/假权限勾选/假安全模式/假「下次启动生效」**；若运行架构不能保证「更新失败保旧版/插件故障不影响核心」，界面写实际限制而非成功文案。
- **验收 ID**：`EXT-MIGRATE`、`PROTO-BOUND`、`CORE-00`。
- **体量**：小（2–3 文件，文案与状态呈现为主）。**依赖**：P1-A。**并行**：与 I1/I2 尾部并行。**回退**：文案层，独立回退。

### P3-A · 核心备份范围呈现（P2）

- **目标文件**：`ExtensionScreen.java`（扩展配置为「待确认清单」只读说明）、`BackupActivity.java`/`LibraryBackup.java` 相关（范围文案核对，不改格式）、备份 core 测试。
- **内容**：核心备份先恢复（沿用 `LibraryBackup`/`LibraryRestore` 真实范围）；备份页先说明范围再执行；扩展配置只作「待确认清单」说明，逐个确认来源/兼容/权限后重装，不自动执行；凭据默认排除说明。
- **验收 ID**：`DATA-SCOPE`（核心范围）。
- **体量**：小–中（3 文件）。**依赖**：I 期。**并行**：与 B 层立项无冲突；不宣称一键无损恢复。**回退**：文案与范围说明，独立回退。

### 5.1 B 层（阻塞，不派 UI 工，见 §6）

| 阶段 | 阻塞依赖 | 状态 |
|---|---|---|
| P1-B 发现/市场 | 先决②④⑤ | 阻塞 |
| P2-B 权限/生命周期 | 先决②③⑤ | 阻塞 |
| P3-B 30 插件压力/恢复 | 先决①③④⑤ | 阻塞 |

### 5.2 任务依赖图（Mermaid `graph`）

```mermaid
graph LR
    D0[D0/D1 已完成<br/>不重做] --> I1
    D0 --> I2
    D0 --> I3
    T[T 令牌增量] --> I1[ I1 书库与导入 ]
    T --> I2[ I2 阅读与媒体 ]
    T --> I3[ I3 四导航迁移 ]
    T --> P1A[ P1-A 扩展壳层 ]
    I3 --> P1A
    P1A --> P2A[ P2-A 真实生命周期 ]
    I1 --> P3A[ P3-A 核心备份范围 ]
    I2 --> P3A
    I3 --> P3A
    BL[B 层执行机制工程<br/>单独立项 先决①②③④⑤] -.解封.-> P1B[P1-B 发现/市场]
    BL -.解封.-> P2B[P2-B 权限/生命周期]
    BL -.解封.-> P3B[P3-B 30插件压力/恢复]
    P1A -.不得进入.-> P1B
    classDef done fill:#e8f5e9,stroke:#2e7d32;
    classDef block fill:#fdecea,stroke:#c62828;
    class D0 done;
    class BL,P1B,P2B,P3B block;
```

> 依赖链：`T → {I1,I2,I3}`；`I3 → P1-A → P2-A`；`{I1,I2,I3} → P3-A`；`{①②③④⑤} → {P1-B,P2-B,P3-B}`。I 期与 P1-A 在 I3 后就位后可并行；B 层整体依赖单独立项。

---

## 6. B 层先决条件工程（单独立项，最小输入清单）

### 6.1 五项先决条件（规格 §5.2）

| 先决条件 | 必须交付的工程能力 | 没有它「不能做什么」 |
|---|---|---|
| ① 宿主执行契约与受限运行机制 | 明确清单可声明的能力类型、调用边界、超时/中止、结果回传；至少能安全执行 `txt-report` 之外的受控能力 | 不能做七类贡献入口、不能把虚构插件变可运行、不能扩展 TXT/MD 外格式执行 |
| ② 权限真实可执行边界 | 宿主能按声明限制数据范围；做不到逐项限制时显示真实更大边界，不用精细勾选制造假控制 | 不能做「读取本次选中文字/连接指定来源」细粒度权限确认页；不能写「沙箱/隔离已具备」 |
| ③ 版本事务 | 安装/更新原子性；更新失败保旧版；数据迁移失败停启新版本并保留可导出副本 | 不能做「更新新增权限/保留当前版本/下次启动生效」可点流程 |
| ④ 容量与运行预算（20→30） | 20→更高的清单容量、存储/内存/CPU 预算、20→30 压力与性能验收 | 不能显示 30 已安装插件真实运行；0/5/30 仅为目录密度模拟 |
| ⑤ 隔离与安全模式 | 进程/线程模型、故障超时、诊断脱敏、安全模式启停与逐个恢复 | 不能做「运行异常/连续异常/安全模式/故障不影响核心」真实状态切换 |

### 6.2 为什么不能混进 I 期 UI 任务

1. **能力边界不同**：I 期是表现层增量（令牌/层级/文案/导航），B 层是宿主执行机制（契约/权限/事务/隔离）；混在一起会迫使工程师用 UI 状态模拟执行结果，直接触发「假安装/假市场/假权限开关」红线（规格 §5.2 硬约束）。
2. **验收不可达**：五项未交付时，`EXT-INSTALL/UPDATE/COMPAT/FAULT/CONFLICT`、`DATA-SCOPE`(B)、30 插件压力无任何真实后端可挂，浏览器点击不能替代真机执行；派 UI 任务等于派无法验收的活。
3. **回退域不同**：UI 批次按视觉回退；执行机制改动涉及存储格式、进程模型、数据事务，必须独立版本与独立回滚域。
4. **产品承诺风险**：规格 §5.3 明确「更新失败保留旧版/插件故障不影响核心」是必须实现并验证的产品目标；运行架构未证实时发布界面必须写实际限制，不能用 UI 提前使用成功文案。

### 6.3 「单独立项」最小输入清单（给团队负责人立 B 层工程用）

1. **宿主执行契约草案**：能力类型白名单（首个目标 = `txt-report` 之外的一个受控能力）、调用/超时/中止/结果回传协议草案。
2. **权限边界决策**：能否按声明限制数据范围；若不能，确认对外统一显示真实大边界的文案口径。
3. **版本事务规格**：安装/更新原子性定义、失败保旧版判定、迁移失败停启与可导出副本格式。
4. **容量与预算目标**：确认 20→30 是否为承诺目标；给出存储/内存/CPU 预算上限与 20→30 压力夹具来源。
5. **隔离/安全模式规格**：进程/线程模型、故障计数与阈值、诊断脱敏字段清单、安全模式启停与逐个恢复流程。
6. **验收夹具与设备**：异常/连续异常/不兼容/权限撤回/数据迁移失败样本，真机取证窗口；明确未验项写真实边界。

> 六项输入齐全后，才解封 P1-B/P2-B/P3-B；此前 UI 只显示真实边界（§4.4）。

---

## 7. 共享知识（跨文件约定，工程师必须遵守）

1. **所有新色走令牌**：不得在 `MainActivity`/`ReaderActivity`/`Ui`/各 Activity 内新写 ARGB 常量；一律 `Ui.color(ctx, Role.X)` 或 `UiTokens.color(direction, Role.X)`。旧 `Ui.java:18-20` 的 `BG/INK/GREEN/MUTED` 是 0.62 A11Y-1 锚点，**值不得改**。
2. **次级文字不进 tint（B 方向）**：放次级文字前先 `canPlaceSecondaryOn(direction, bg)`；B/tint 返回 false → 改 `PRIMARY` 文字或 `SURFACE` 底。不得因 A/soft 达标全局放行。
3. **warn/danger 底必须方向化**：用 `statusBackground(direction, Status.*)`；原型 `#f1e8cf` 禁止出现；C 方向用深底 + 浅前景；实心 danger 按钮用 `onStatus(direction)`（A/B 白、C 深）。
4. **`--line`/`surface` 仅装饰**：低于 4.5:1，承载信息必须同时有文字/勾选/边界；`ink/accent≈1.4`、`on/bg≈1.1` 属预期错配，强调底只用 `on`、正文底只用 `ink/muted`。
5. **无障碍不回退**：触控区 ≥48dp（`Ui.color` 改造不动 `tokenButton` 的 minHeight/minWidth/48dp）；次级文字达 4.5:1；读屏 desc 完整；面板关闭焦点回原触发项（`ReaderReturnFocus` 不改）；大字号单行截断不丢 desc。
6. **正文 `differingPixels=0` 适用范围**：仅正文区（EPUB/TXT/MOBI/漫画图像区）无操作开合工具/目录/面板时必须为 0；chrome（顶/底栏、页脚、状态栏/导航栏、背景、按钮/图标/圆角、tab 选中态、弹层空态）允许且预期变化；主动重排不要求同像素但须回同一原文锚点。
7. **core 门禁全绿**：`validation/run-coretests.ps1` 全过（基线 91/91 → 方向矩阵）；新测试写入 `UiTokensTest.java`；纯 JVM、`--release 17`、断言始终启用。
8. **偏好正交**：方向存 `openleaf_ui/direction`（0/1/2，默认 A）；阅读主题存 `reader/theme` + `themeFollowSystem`；两者互不读写；切 C 深 chrome 不强制正文深底（THEME）。
9. **扩展真实边界**：A 层只有 text-audit 真实插件；无假市场/假安装/假权限/假更新/假安全模式；五个虚构插件不进 APK；核心功能去插件仍可用（CORE-00）。
10. **提交与回退纪律**：按工作包独立提交/独立回退（T/I1/I2/I3/P1-A/P2-A/P3-A）；不在 UI 批次改解析/授权/存储格式/schema；不改源码以外内容（本轮架构任务红线）。

---

## 8. 验证与门禁（待执行，非已通过）

| ID | 场景 | 通过条件 | 覆盖任务 |
|---|---|---|---|
| BASE-64 | APK 身份 | 包名/版本/哈希与基线一致，不混 0.54.0 | D0/I3/P1-A |
| DIR-03 | 三方向对比 | 同任务可切方向；产品偏好保留搜索/筛选/选中/位置/插件；原型重置不进产品 | T/I1 |
| NAV-04 | 0/5/30 插件 | 始终四导航；内容页无一级底栏；无插件新增 tab | I2/I3/P1-A |
| CORE-00 | 无插件/离线/全停用 | 本地导入、阅读、播放、数据设置仍可用 | T/I1/I2/I3/P1-A/P2-A |
| LIB-STATE | 空库/无结果/读取失败 | 每态有文案+可执行下一步；不误删条件 | I1 |
| IMP-SET | 筛选/隐藏已选/取消/部分失败 | N/M/K/H 与集合一致；四类结果可对账；取消不计失败 | I1 |
| READ-DRAFT | 排版打开/改/取消/应用 | 取消零写入；应用一次；回原文语义位置（非同像素） | I2 |
| READ-CTX | 无选区/过期/PDF/权限不足 | 只显适用动作；提交前复核上下文；原因可查 | I2 |
| MEDIA-SESSION | 音频/视频面板/TTS/定时器 | 不混会话、不重建实例；取消不改位置；停止对象明确 | I2 |
| EXT-MIGRATE | A 层插件迁移 | 旧「关于→应用插件」与扩展「已安装」同一任务；text-audit 安装/启用/运行/移除逐条可达，文案与边界一致 | P1-A/P2-A |
| DATA-SCOPE | 核心备份范围 | 范围可预览；源不误删；不自动重装；凭据默认排除 | P3-A |
| A11Y | 320/360/412dp、大字号、读屏 | 触控≥48dp；焦点顺序正确；关闭面板回原触发项；信息不靠颜色 | T/I1/I2/I3 |
| THEME | 三方向 + 阅读纸 | 逐组对比度验算（含 B/tint 拦截、C warn/danger 方向底）；深色不等于护眼；正文纸独立 | T/I1/I2 |
| PROTO-BOUND | 原型/产品边界 | 虚构样例说明可见；无真实安装/网络/文件操作；权限 UI 不当沙箱证明 | P1-A/P2-A |

每条执行记录含：版本+哈希、设备/窗口、夹具、偏好、操作、预期、实际、证据、结论；设计值/静态检查/浏览器点击/APK 运行分别记录，不互相替代。

---

## 9. 待明确（只列真正需用户/主理人拍板，均给默认值，不阻塞工程师）

| # | 问题 | 建议默认（工程师先按此做） | 需谁拍板 |
|---|---|---|---|
| Q1 | 四导航迁移对旧 `tab=1`（发现/`network()`）的具体兼容取舍：跳「媒体来源面板」还是「导入来源面板」还是保留一个可解释的入口卡？ | 默认按任务分流：内容/网络来源→导入或媒体来源面板，插件发现→扩展；`tab=1` 保留一条可解释跳转，不静默丢弃；待 D0 运行证据确认真实 `network()` 内容后定案 | 产品/工程 |
| Q2 | 方向偏好入口文案与位置：「我的→外观与阅读偏好」是否为最终命名；是否提供「跟随系统深浅」联动（建议不联动，保持与阅读主题正交） | 默认放「我的→数据与设置→外观与阅读偏好」，A/B/C 单选；不与 `themeFollowSystem` 联动 | 产品 |
| Q3 | `STATUS_BG` 建议色值（§3.2）是否采纳；若设计要调 C 深底或 A/B 浅底，须重跑门禁 | 默认采纳本文已验算值（三方向 fg/bg ≥4.5）；任何改色须过 THEME 门禁 | 设计/产品 |
| Q4 | D0 运行证据的取证窗口与设备（I 期真机验收前置） | 默认由 QA 在 I 期派工前补齐截图/返回栈/大字号/缺文件样本；未补则 I 期验收结论标「未验证」 | QA/主理人 |

> 除以上 4 项，其余（ON_DANGER 取值、warn/danger 底令牌化、B/tint 门禁、方向持久化正交、B 层单独立项）主理人已拍板，本文已按拍板结论设计，无需再决。

---

## 10. 结尾判断（回应主理人三问）

1. **I1–I3 + T 包能否基于 `ui-v3-redesign` 独立实现并真机验收？—— 能。** 四者都是 T-A/T-B 之上的增量：T 给令牌加方向轴与门禁，I1 沿用书库/导入已落地结构，I2 沿用排版草稿与按书规则路径，I3 是导航信息架构迁移。依赖仅为 T 增量与 D0 运行证据，**不依赖插件执行机制**。四项可独立批次、独立回退、独立挂 §8 验收 ID 真机验收；唯一前置是 QA 先补 D0 运行证据（Q4），否则验收结论不成立。

2. **P1-A 壳层能否并行？—— 能，但只限壳层与真实插件迁移。** 在 I3 建立「扩展」一级目的地（tab=2）后，P1-A 可并行完成扩展页两真实分区、`openleaf.text-audit` 迁入「已安装」、真实状态/文案/容量边界呈现、旧入口转向；P2-A（真实生命周期文案）随其后。此时**不出现**市场、七类入口、固定快捷位、更新、安全模式的可点假 UI，五个虚构插件不进 APK（PROTO-BOUND）。

3. **B 层单独立项的最小输入是什么？—— 本文 §6.3 六项。** ①宿主执行契约草案（含首个 `txt-report` 之外受控能力）；②权限边界决策（能否按声明限制，否则统一真实大边界）；③版本事务规格（原子性/失败保旧版/迁移失败停启+可导出副本）；④容量与预算目标（20→30 是否承诺、存储/内存/CPU 上限、压力夹具）；⑤隔离/安全模式规格（进程模型/故障阈值/诊断脱敏/逐个恢复）；⑥验收夹具与真机窗口。六项齐全才解封 P1-B/P2-B/P3-B；此前 UI 只显示真实边界，不发布假安装/假市场/假权限开关。

> 本架构只读核对 `ui-v3-redesign@09f7312` 源码与 v4 规格/设计稿/原型后编写；未改源码、未提交、未构建、未碰设备。所有验收 ID 均为**待执行**规格，不是已通过记录。
