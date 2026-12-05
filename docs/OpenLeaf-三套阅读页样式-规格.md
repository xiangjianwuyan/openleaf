# OpenLeaf 三套阅读页样式 · 可落地规格

> 任务性质：把《OpenLeaf-视觉改版-可选方案.md》的路线 A/B 落到"工程师可直接照抄的数值表"。
> **只读源码 + 只写本规格文档；未改源码、未提交、未构建、未碰设备。**
> 目标：同一阅读页、同一套代码结构，三个可切换样式，供 QA 真机截图给用户挑。

---

## 0. 硬约束（工程师必须遵守，逐条可验收）

1. **技术栈**：Android 原生 Java；UI 仍由 `Ui.*` 工厂方法代码构造；**无 XML、无 Compose、零新依赖**。
2. **角色令牌，禁止硬编码**：三套样式的颜色一律以"角色 → 按主题档取值"提供；不得在 Activity 里写 `0xFF...`。沿用 `ThemePalette` 的 `clamp / presetName / isDark / lowContrast / ratio` 作为工具，4 档主题为纸白(0)/暖纸(1)/夜间(2)/AMOLED 纯黑(3)。
3. **正文不动**：本轮样式只作用于**阅读页的非正文区**（工具栏、页脚、排版/目录面板、按钮、分割线、选中态）。`ReaderView` / EPUB WebView 正文纸张、字色、字号、行距、页边距、页锚、翻页与工具层淡出计时**一律不改**。因此正文像素基线仍可沿用 `differingPixels=0`，这是本轮最重要的降风险决策。
4. **无障碍不回退**：`Ui.button` 最小命中区保持 **48×48dp**；`Ui.MUTED`(0xFF706A65) 对 `Ui.PANEL`(0xFFF2F1EE) 的 **4.72:1** 基线不动（书库/音频等其他页面继续用原常量）；本规格三套样式的 secondary/surface 全部 ≥4.7:1（下表已核算）；0.64 焦点回退必须继续 PASS。
5. **范围**：只做阅读页。书库、漫画、音频、视频、DB、备份 schema、manifest、native `.so`、依赖块一律不动。
6. **debug-only 切换**：三套样式在同一页面共用一套代码路径，靠 debug 开关选样式；release 构建只保留用户最终选定的那一套，debug 选择代码编译掉。

> 说明：下表 `background`/`surface` 指**非正文容器**的底色，不是正文纸张色。正文纸张继续由 `ThemePalette.resolve(theme, customBg, customInk)` 决定。自定义纸色只影响正文；三套样式的 chrome 角色仍按 preset 主题索引取值（0/1 用亮档组，2/3 用暗档组），不随自定义色漂移。若自定义色导致正文 `lowContrast`，沿用现有提示，不自动改色。

---

## 1. 共用实现契约（三套样式共用这一份结构）

### 1.1 令牌真源

新增**纯 JVM** 类 `ReaderVisualStyle`（放 core，与 `ThemePalette` 同包），职责单一：

- 枚举 `Style { A_WARM, B_COOL, C_MINIMAL }`；
- 枚举 `Role { BACKGROUND, SURFACE, PRIMARY, SECONDARY, ACCENT, ON_ACCENT, SELECTED_CONTAINER, DIVIDER }`；
- 方法 `static int color(Style style, int presetTheme, Role role)`：内部 `ThemePalette.clamp(presetTheme)` 后查表返回 ARGB；
- 字号/圆角/间距以纯数字常量放在同一类（dp/sp 只是数值，Context 换算仍走 `Ui.dp` / `TextView.setTextSize`）。

**禁止**：在 `ReaderActivity` / `Ui.java` 里另写一份 0xFF 色值；`Ui.MUTED`、`Ui.PANEL` 两个 A11Y 锚点常量不改值。阅读页颜色单一真源 = `ReaderVisualStyle`；`ThemePalette` 只提供主题名、clamp 与对比度工具，不复制其 `PRESET_PAPER/PRESET_INK` 到样式类。

### 1.2 `Ui.*` 改造方式（最小侵入）

给现有工厂加**带样式参数的重载**，不改原签名（其他页面零影响）：

- `Ui.button(Context, String, Runnable, String desc, Style, int theme)`
- `Ui.text(Context, String, int sizeSp, int color, int weight)` / `Ui.title(..., Style, int theme)`
- `Ui.shape(int color, int radiusDp, Context)` 已支持圆角参数，直接传样式圆角即可；
- `Ui.outline(Context, int color, int radiusDp)` 已有，样式 C 用它做描边选中态（把 stroke 色作为参数或新增 `outline(ctx, color, radius, strokeColor, strokeDp)` 重载）。

所有按钮/文本/容器创建走同一条分支：`color(style, theme, role)`。**不得为三套样式复制三份布局代码**。

### 1.3 debug-only 开关

- 在 `ReaderActivity` 的「更多」面板中，**仅当 `BuildConfig.DEBUG` 为 true** 时插入一项 `样式预览：A/B/C`（13sp，48dp 命中区，有 contentDescription）。点击循环切换，写入 debug prefs key `debug_reader_style`（int 0/1/2，默认 0=A）。
- `onCreate` 读取该 key 得到当前 `Style`；release 构建中该分支以 `if (BuildConfig.DEBUG)` 编译期剔除，固定为最终选定样式。
- 切换样式只触发 `recreate()` 或重建 chrome 容器，**不重排正文、不改页码/锚点**（正文不动，recreate 后按现成进度恢复逻辑回原位）。

### 1.4 对比度验收（本规格已预先核算，工程师不必自行调色）

下表给出每套样式每档主题的四个关键比值，实施后需用 `ThemePalette.ratio()` 在单测中断言，任何一项低于阈值即判 FAIL：

| 样式 | 纸白 | 暖纸 | 夜间 | AMOLED |
|---|---|---|---|---|
| A secondary/surface | 5.03 | 5.14 | 7.09 | 9.05 |
| A accent/surface · onAccent/accent · primary/selected | 6.93 · 7.95 · 12.21 | 5.07 · 6.66 · 8.42 | 8.23 · 10.46 · 8.66 | 11.69 · 12.03 · 11.72 |
| B secondary/surface | 4.88 | 4.86 | 7.26 | 10.65 |
| B accent/surface · onAccent/accent · primary/selected | 6.14 · 6.95 · 11.87 | 5.88 · 7.30 · 10.32 | 7.89 · 10.48 · 8.34 | 11.83 · 12.27 · 11.20 |
| C secondary/surface | 4.91 | 5.07 | 10.60 | 12.89 |
| C accent/surface · onAccent/accent · primary/selected | 10.93 · 11.42 · 14.74 | 8.37 · 9.52 · 12.67 | 14.92 · 14.70 · 13.32 | 21.00 · 21.00 · 17.07 |

阈值：`secondary/surface ≥ 4.7:1`（对齐 A11Y-1 基线）；`accent/surface ≥ 3:1`（关键控件边界）；`onAccent/accent ≥ 4.5:1`；`primary/selected ≥ 4.5:1`。

---

## 2. 样式 A · 精致暖灰（保守派）

- **气质**：仍是那本暖灰纸质的阅读器，只是"收拾干净了"——色阶更分明、主次更清楚、圆角更柔和。
- **相对现状的可见变化**：工具层从一片同权重灰块，变成有明确主按钮、柔和卡片底和统一 pill 选中态；色相不变，但不再"灰得发闷"。

### 2.1 色板（4 档主题 × 8 角色）

| 主题档 | background | surface | primary text | secondary text | accent | onAccent | selected container | divider |
|---|---|---|---|---|---|---|---|---|
| 纸白(0) | `0xFFFAF9F6` | `0xFFF2EFE9` | `0xFF23241F` | `0xFF6B655C` | `0xFF575046` | `0xFFFFFFFF` | `0xFFE8E3D8` | `0xFFDEDAD1` |
| 暖纸(1) | `0xFFF3EAD6` | `0xFFEAE0C8` | `0xFF3B3224` | `0xFF655A48` | `0xFF6A5A42` | `0xFFFFFFFF` | `0xFFDFD2B8` | `0xFFD8CBB0` |
| 夜间(2) | `0xFF18211E` | `0xFF24302B` | `0xFFE4E7DF` | `0xFFB4BDB2` | `0xFFCFC8B8` | `0xFF1A1A18` | `0xFF344039` | `0xFF354039` |
| AMOLED(3) | `0xFF000000` | `0xFF121413` | `0xFFEDEAE2` | `0xFFB9B5AC` | `0xFFD4CDBE` | `0xFF101010` | `0xFF2A2C29` | `0xFF262825` |

### 2.2 字号层级

| 语义角色 | sp | 字重 / 字体 |
|---|---|---|
| 说明（页脚次级状态、提示） | 12sp | regular，`sans-serif` |
| 正文语义（工具按钮、面板条目） | 15sp | regular，`sans-serif`；按钮沿用现状 13sp medium 以稳住布局 |
| 标题（工具层标题/当前章名） | 17sp | medium，`sans-serif-medium` |

### 2.3 圆角与间距

| 项 | 值 |
|---|---|
| 按钮圆角 | 10dp |
| 卡片/面板圆角 | 14dp |
| 选中 pill 圆角 | 999dp（半高胶囊） |
| 按钮 padding（水平/垂直） | 16dp / 10dp（仍受 48dp 最小命中区约束） |
| 卡片内 gap | 8dp |
| 工具栏左右留白 | 12dp |
| 工具按钮之间 gap | 8dp |
| 面板分区间距 | 16dp |

### 2.4 选中态表达

`selected container` 填底 + `primary text` 用 **medium** 字重 + 999dp 胶囊形状；宽屏左栏用中性容器色（沿用 `ThemePalette.selectedContainer(theme, wide=true)` 思路），窄栏用强调色填充配 `onAccent`。**选中不只靠颜色**，必须同时有字重/形状变化。

---

## 3. 样式 B · 冷静现代（推荐派）

- **气质**：低饱和蓝绿 + 暖中性底，主按钮一眼可见，卡片利落，明显"变 modern 了"但不刺眼。
- **相对现状的可见变化**：暖棕强调色换成低饱和青绿，工具层底色偏冷白/冷灰，选中态改成利落的 12dp 小圆角块；气质变化一眼可辨，正文仍是原来的纸色。

### 3.1 色板（4 档主题 × 8 角色）

| 主题档 | background | surface | primary text | secondary text | accent | onAccent | selected container | divider |
|---|---|---|---|---|---|---|---|---|
| 纸白(0) | `0xFFF7F9F8` | `0xFFEDF2F0` | `0xFF1E2B2A` | `0xFF5C6C68` | `0xFF25635D` | `0xFFFFFFFF` | `0xFFDEEAE6` | `0xFFD3DEDA` |
| 暖纸(1) | `0xFFF2F0E8` | `0xFFE8E7DD` | `0xFF26302C` | `0xFF5C655F` | `0xFF2A5F58` | `0xFFFFFFFF` | `0xFFDAE2DD` | `0xFFD2D6CE` |
| 夜间(2) | `0xFF151D1C` | `0xFF22302D` | `0xFFE3EBE7` | `0xFFB0C0BA` | `0xFF8FD1C2` | `0xFF0D1716` | `0xFF30463F` | `0xFF34423E` |
| AMOLED(3) | `0xFF000000` | `0xFF101615` | `0xFFEDF3F0` | `0xFFBAC9C2` | `0xFF9ADDCB` | `0xFF0A1210` | `0xFF253730` | `0xFF26332F` |

### 3.2 字号层级

| 语义角色 | sp | 字重 / 字体 |
|---|---|---|
| 说明 | 12sp | regular，`sans-serif` |
| 正文语义 | 15sp | regular；按钮 13sp medium（不变） |
| 标题 | 16sp | medium，`sans-serif-medium`（比 A 更紧一点） |

### 3.3 圆角与间距

| 项 | 值 |
|---|---|
| 按钮圆角 | 8dp |
| 卡片/面板圆角 | 12dp |
| 选中 pill 圆角 | 12dp（利落小圆角，不做全胶囊） |
| 按钮 padding（水平/垂直） | 14dp / 8dp（仍受 48dp 最小命中区约束） |
| 卡片内 gap | 6dp |
| 工具栏左右留白 | 10dp |
| 工具按钮之间 gap | 6dp |
| 面板分区间距 | 14dp |

### 3.4 选中态表达

`selected container` 填底 + `accent` 色文字 + **medium** 字重 + 12dp 圆角块；暗档容器用低饱和蓝绿深色（非纯黑），保证选中块在 AMOLED 底上"浮"得出来但不发光。**选中不只靠颜色**，字重与块形同步变化。

---

## 4. 样式 C · 沉浸极简（激进派）

- **气质**：纸白 / 纯黑二态，大留白，工具层退化成描边与文字，尽量让内容自己说话（只借 Apple Books 类产品的信息层级，不借任何视觉资产）。
- **相对现状的可见变化**：暗档工具层直接落到纯黑、卡片几乎消失只剩 1dp 描边；留白显著变大，工具按钮不再有实心底色，看起来像"另一款极简阅读器"。

> ⚠️ **弱化工具层的实现口径**：只改颜色、填充方式与留白；**不改工具层显隐计时、动画时长、手势策略、淡出 alpha 曲线**。命中区仍 48dp，选中态仍必须可辨。

### 4.1 色板（4 档主题 × 8 角色）

| 主题档 | background | surface | primary text | secondary text | accent | onAccent | selected container | divider |
|---|---|---|---|---|---|---|---|---|
| 纸白(0) | `0xFFFFFFFF` | `0xFFFAFAF8` | `0xFF1A1A18` | `0xFF6E6E68` | `0xFF3A3A36` | `0xFFFFFFFF` | `0xFFEDECE8` | `0xFFE6E5E0` |
| 暖纸(1) | `0xFFFBF8F0` | `0xFFF4F0E6` | `0xFF23211C` | `0xFF6B655B` | `0xFF4A453B` | `0xFFFFFFFF` | `0xFFE9E4D7` | `0xFFDED9CD` |
| 夜间(2) | `0xFF000000` | `0xFF0E0E0D` | `0xFFF2F0EA` | `0xFFC2C0B8` | `0xFFE6E2D7` | `0xFF101010` | `0xFF262623` | `0xFF262523` |
| AMOLED(3) | `0xFF000000` | `0xFF000000` | `0xFFFFFFFF` | `0xFFCBCBC5` | `0xFFFFFFFF` | `0xFF000000` | `0xFF1C1C1A` | `0xFF2A2A28` |

> 夜间与 AMOLED 均为纯黑底（"二态"）；区别在夜间档保留极浅 surface 层（`#0E0E0D`）用于承载面板，AMOLED 档 surface 与背景同色、只靠 divider 描边分层，省电且更彻底。

### 4.2 字号层级

| 语义角色 | sp | 字重 / 字体 |
|---|---|---|
| 说明 | 11sp | regular（仅用于次级状态，不用于正文） |
| 正文语义 | 15sp | regular；按钮 13sp regular（比 A/B 更轻） |
| 标题 | 15sp | regular，靠留白与位置而非字重建立层级 |

### 4.3 圆角与间距

| 项 | 值 |
|---|---|
| 按钮圆角 | 4dp |
| 卡片/面板圆角 | 0dp（直角，靠留白与描边分层） |
| 选中 pill 圆角 | 999dp（仅选中态用胶囊描边，作为唯一形状焦点） |
| 按钮 padding（水平/垂直） | 16dp / 14dp（仍受 48dp 最小命中区约束） |
| 卡片内 gap | 12dp |
| 工具栏左右留白 | 16dp |
| 工具按钮之间 gap | 12dp |
| 面板分区间距 | 24dp |

### 4.4 选中态表达

**不用实心填充**：`divider`/`accent` 1dp 描边 + 文字 **medium/bold** 字重 + 999dp 胶囊轮廓；AMOLED 档尤其依赖描边+字重，不能只靠颜色。未选中按钮只在按下时出现 Ripple，常态为透明底 + 文字，避免工具层形成"一排灰块"。

---

## 5. 对照截图清单（QA 真机执行）

### 5.1 统一采集条件（必须一致，否则不可比）

同一设备、同一系统字体倍率（先按 100%）、同一 TXT 文件、同一章节、同一页锚、同一工具层显隐状态、同一系统栏状态；切样式后按现成进度恢复回同一页再截。正文区域预期与 0.64 基线 `differingPixels=0`（本轮正文不动）——若不为 0，说明工程师改了正文参数，判 FAIL。

### 5.2 必截（P0，直接给用户挑的图）

| 组 | 内容 | 数量 | 命名示例 |
|---|---|---|---|
| **主决策图** | 纸白(0) + **工具展开**，三套样式各一张，用户三图并排看 | 3 | `main_styleA_theme0_chrome_on.png` |
| 全主题矩阵 | 每套 × 4 档主题 + **工具展开**（工具栏/页脚/选中态都在） | 12 | `styleB_theme3_chrome_on.png` |
| 正文沉浸态 | 每套 × 4 档主题 + **工具收起**（证明正文没被改、观感差异是否合理） | 12 | `styleC_theme2_chrome_off.png` |

### 5.3 补充验证（P1）

| 组 | 内容 | 数量 |
|---|---|---|
| 选中态特写 | 每套 × 纸白 + AMOLED 两档，展开「排版」面板，截字号预设 pill 与主题 pill 的选中态 | 6 |
| 自定义纸色 | 每套 1 张（同一自定义纸色），验证 chrome 角色不随自定义色漂移、正文仍按自定义色渲染 | 3 |
| 字号放大 | 每套 1 张（工具展开，系统字体倍率 1.3×），验证说明文字仍可读、命中区未压缩 | 3 |
| 无障碍断言 | 每套在 AMOLED 档跑一次 TalkBack 遍历 + 面板关闭后焦点回到打开按钮 | 3 组 PASS/FAIL |

### 5.4 交付给用户的对比方式

把「主决策图」3 张按 A→B→C 顺序并排，附一句每套的气质描述（见 §2/§3/§4 开头）。其余矩阵图作为"如果你选这套，暗色下长这样"的补充，**不要让用户在 36 张图里做选择**。

---

## 6. 本轮明确不做

- 不改正文纸张/字色/字号/行距/页边距/页锚/翻页动画/工具层淡出计时；
- 不改书库、漫画、音频、视频任何页面与入口；
- 不引入 Compose / XML 布局 / 新依赖 / Palette / 动态取色 / shape morph / spring 动效；
- 不改 DB、备份 schema、manifest、native `.so`、依赖块；
- 不复制任何外部应用的源码、图标、文案、精确色值（本规格色值均为 OpenLeaf 自定，仅借事实性信息层级）；
- 不在 release 包里保留 debug 样式切换入口。

---

## 7. 明确判断（先看哪一套）

**推荐用户先看样式 B（冷静现代）。** 理由：用户已经直接说"太难看"，先给他看最接近现状的 A 很可能重演"还是老样子"的判断；C 的极简在 chrome-only 范围内差异足够大但气质激进，适合作为"如果想要完全不同"的对照。B 在不动正文、不加依赖、不破无障碍的前提下提供了**一眼可辨的气质变化**（低饱和青绿、冷白底、利落卡片），且 4 档主题对比度全部达标，是当前阶段"看到变化"与"可控风险"之间最平衡的一套。建议的展示顺序：**B → A → C**。
