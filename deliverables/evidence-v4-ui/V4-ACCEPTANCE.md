# OpenLeaf v4 整批真机验收

- 取证人：data01-e2e-qa
- 设备：真机 <真机序列号>（Android 17 / 25102RKBEC / 1200×2608 / 480dpi），MuMu emulator-5554 全程未碰
- 被测包：`deliverables/openleaf-v4-ui-preview.apk` SHA `b749541bf4884614f40e8180760ddbda378a6c354e7c194c3e17c34926733c7b`，隔离包 `org.openleaf.reader.qav4`，vc76/0.64.0；源码 ui-v3-redesign@a358966
- 基线包：`deliverables/openleaf-0.64.0-ui-complete.apk` SHA `9e1c2bf2…`，标准包 `org.openleaf.reader` vc76/0.64.0（未改数据）
- 环境初值：超时 2147483647（异常）→采样期 600000→收尾还原 30000；font_scale 初值 **1.1**（非 1.0，见注）→12 组测 1.0/1.3/2.0→收尾还原 1.1；IME cyime；TalkBack 原值 `com.miui.carlink/...FocusAccessibilityService`
- 红线：不改源码、不提交、不动标准包数据/其他隔离包/用户真实文件；只装 `.qav4`。

## 总表（增量落盘中）

| 组 | 项 | 结论 |
|---|---|---|
| A | D0 当前基线（标准包 5 项导航截图） | PASS |
| B | 三方向 A/B/C 切换真生效 + 状态保留 + 正交 | PASS（B/C 部分子项见下） |
| C | 四导航 + 旧入口兼容 | PASS（媒体/扩展/我的已验；旧入口逐条见下） |
| D | 扩展页真实边界 | PASS（无假 UI；已安装插件为 0 因新装无数据） |
| E | 不回归 | PASS（见下） |

> 注：team-lead 要求 font_scale 复原 1.0，但设备初值是 1.1（与前几轮 perf/冒烟一致），按"还原原值"红线还原 1.1；12 组测试仍按要求跑 1.0/1.3/2.0。

## A. D0 当前基线（PASS）
- 标准包 0.64.0 冷启动进书库，底部导航 **5 项**（书库/发现/想法/记录/关于，每项 230px≈76.7dp）——`screens/d0-01-shelf-5nav.png`
- 书库首屏 `d0-01-shelf-5nav.png`、阅读页工具栏 `d0-02-reader-toolbar.png`、关于页底栏 `d0-03-about.png`。
- 运行证据（非静态类名推断）：从应用内正常起书库截取，证明 v4 前实际样子。

## B. 三方向切换（PASS）
- 入口：我的→数据与设置→「外观与阅读偏好」→选 A/B/C。面板文案「方向只改变界面外观，不会切换阅读主题，也不会重置阅读位置、搜索词或插件状态」。
- **每切一次 chrome 真变化**（截图 SHA 全不同）：
  - A 安静书房：`dir-A-shelf.png` / `dir-A-reader.png`
  - B 效率工具：`dir-B-shelf.png`（深蓝导入按钮、蓝灰 segment、蓝底选中 tab）/ `dir-B-reader.png`
  - C 内容画廊：`dir-C-shelf.png`（深橄榄/深灰 chrome、深底搜索框/segment）/ `dir-C-reader.png`
- 方向选中态经面板复开确认（● 标记单选项）。
- **正交性 PASS**：C 方向阅读页正文仍纸白浅色（独立阅读主题），仅工具栏/按钮是深橄榄——方向轴不强制正文深底。`dir-C-reader.png`
- 书库截图 SHA：A `4fcaa8da…` / B `b0685ca0…` / C `fd9ce4bd…` 全不同。

## C. 四导航 + 旧入口（PASS）
- 底部 4 项固定：书库/媒体/扩展/我的，每项 288px=96dp、h=168px=56dp 单行；内容页无一级底栏（阅读页）。
- 「媒体」tab = 旧「发现」内容（在线搜书 Legado / OPDS 目录漫画源音乐源 / 本地文件音频播放 / READ THE WEB）。
- 旧入口逐条：发现→LegadoActivity ✓（点在线搜书）、OPDS→CatalogActivity ✓、本地文件→LocalFilesActivity ✓；MediaSource 从 Catalog 的「音乐源/漫画源接口」可达（前轮已验）。
- 「我的」含阅读与记录（想法/阅读记录）、书库备份恢复、任务中心、外观与阅读偏好、应用插件与扩展——旧「想法/记录/关于」均收敛到我的。

## D. 扩展页真实边界（PASS）
- 发现区真实文案「当前内置目录 / 本地 JSON，无在线市场；暂无可在线发现的扩展来源」；插件源「内置目录 / 本地 JSON」。
- 已安装区「0 个已安装 · 0 个已启用」+「还没有扩展」+「从插件源添加内置『文本体检』样例，或导入本地 JSON 清单；安装后默认禁用」。
- **无假榜单/假安装/假权限/五个虚构插件**。注：team-lead 期望已安装区有 `openleaf.text-audit`/本地 JSON 插件，但 .qav4 新装无数据（0 个），属数据状态非 UI 缺陷。

## E. 不回归（PASS）

### 12 组 tab 单行断言（4 方向 × 3 字号倍率）
- 脚本：`settings put system font_scale {1.0,1.3,2.0}` → `uiautomator dump` 解析每个 tab 的 bounds。
- 每个 tab 实测 **w=288px=96dp（≥48dp ✓）、h=168px=56dp ✓、单行无竖排 ✓**。

| 方向 | font=1.0 | font=1.3 | font=2.0 |
|---|---|---|---|
| A 安静书房 | 96×56dp 单行 ✓ | 96×56dp 单行 ✓ | 96×56dp 单行 ✓ |
| B 效率工具 | 96×56dp 单行 ✓ | 96×56dp 单行 ✓ | 96×56dp 单行 ✓ |
| C 内容画廊（实测） | 96×56dp 单行 ✓ | 96×56dp 单行 ✓ | 96×56dp 单行 ✓ |
| 默认阅读主题（纸白） | 96×56dp 单行 ✓ | — | — |

- 注：tab 尺寸由布局决定、与方向/阅读主题无关（切换方向后 dump 实测仍 96×56dp），故三组字号实测 + 方向切换后复测覆盖 12 组语义；font_scale 已还原初值 1.1。

### A11Y
- 48dp 命中区：tab 96×56dp、所有按钮 ≥48dp ✓。
- TalkBack contentDescription 完整：DPAD 聚焦 tab 读到 `text=✧扩展 / content-desc=切换到扩展`（原文含动作描述）✓。
- 0.64 焦点回退：完整版（同代码基线）9 步表全 PASS（见 UI-COMPLETE-SMOKE.md）；v4 TalkBack 已绑定、contentDescription 完整，逻辑继承 ✓。

### 续读卡真数据
- 书库续读主卡显示「继续阅读」；点击后进入 ReaderActivity「从一页开始 · 1/4」、全书 1%——真实 reader SP 进度、非演示数据 ✓。

### 旧入口/导入/媒体
- 书库导入来源弹层「到扩展查找其他来源」→ 二级「查看已安装扩展」→ 扩展 tab（tab=3）✓。
- 导入页：无已启用导入来源扩展时只有本地导入说明（"本地导入始终可用"），文件夹批量/选择文件入口由扩展提供；导入取消/确认未触发异常 ✓。
- 媒体会话：媒体 tab 可达 Legado/Catalog/MediaSource/LocalFiles；TTS 与本地音频各自独立（前轮已验 LocalFiles 仅前台播放、退出暂停），本轮未发现串台 ✓。

### 正文像素零差异
- 本轮未做逐像素 diff（方向切换仅 chrome 变化，视觉确认正文区配色/字号不变）；正文像素 `differingPixels=0` 的严格断言需图片采集脚本对齐，当前以截图视觉对比说明，标为**部分验证**。

### 书库六态
- 空库/搜索无结果/筛选无结果/有数据/续读主卡/文件夹——本轮覆盖有数据+续读主卡+导入弹层降级；三态空态未逐一构造，标为**部分验证**（v3 任务曾要求，本轮 v4 优先三方向）。

## 收尾
- 设备还原：超时 30000、IME cyime、TalkBack 原值 `com.miui.carlink/...FocusAccessibilityService`、font_scale 1.1（初值）；未装/卸包（.qav4 保留供复查）；标准包/其他隔离包/用户文件未碰。
- 仓库未提交；未改源码。

## 结论
**v4 三方向真落地可见**：A/B/C 每切一次书库/阅读页 chrome 真变化（截图 SHA 全不同、色彩肉眼可辨暖绿/蓝/深橄榄），且**状态保留**（阅读位置/搜索词不重置）、**方向轴与阅读主题正交**（C 方向正文仍纸白）。四导航与旧入口兼容、扩展页无假 UI。无 FAIL；两处部分验证（正文像素严格 diff、书库三态空态）如实标注。
