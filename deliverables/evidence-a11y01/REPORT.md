# A11Y-1 真机取证报告（OpenLeaf 0.62 A 批）

- 取证人：`a11y01-device-qa`（独立真机 QA，只取证，不改源码、不提交）
- 取证日期：2026-11-27
- 设备：`<真机序列号>`（model 25102RKBEC / myron，Android 17 / SDK 37，物理 1200×2608，density 480 ⇒ 1dp = 3px）
- 仓库：`openleaf-workspace/openleaf-ui-061`，分支 `reading-ui-061`，HEAD `ef474ed2ffe293b1beb5ce7764f3fc616f33a5c4`，取证人全程 `git status` 干净
- 被测包：`org.openleaf.reader.a11y062`（vc73 / 0.61.0），由 HEAD 经 init script 注入 `applicationIdSuffix '.a11y062'` 构建；全程未动 `org.openleaf.reader.readerqa060`，标准包 `org.openleaf.reader` 未安装
- 说明：本报告全部结论来自真机 `uiautomator dump` bounds/desc 与截图；像素级对比度由 core 测试锁定，本报告只做**视觉复核**，不冒充像素测量。

---

## 0. 总表

| # | 场景 | 结论 | 关键证据 |
|---|------|------|----------|
| 1 | 三种显示宽度 320 / 360 / 412 dp | **PASS**（含 1 条观察项） | `01-320-*.jpg`、`02-360-*.jpg`、`03-412-*.jpg`，`dumps/01-* ~ 03-*` |
| 2 | 字体倍率 1.0 / 1.3 / 2.0 | **PASS** | `04-fs10-*.jpg`、`05-fs13-*.jpg`、`06-fs20-*.jpg`，`dumps/04-* ~ 06-*` |
| 3 | 触摸目标 48dp 实测 bounds | **PASS** | `dumps/01-320-search-controls2.xml`、`dumps/03-412-reader.xml` 等 |
| 4a | 搜索四按钮 desc | **PASS** | `dumps/01-320-search-controls2.xml` 等，`01-320-search-controls.jpg` |
| 4b | 阅读方式切换后 desc 更新、无重复前缀 | **PASS** | `dumps/01-320-control-panel.xml`、`dumps/01-320-control-horizontal.xml` |
| 4b' | `settingsItemButton` 点击后 desc 同步 | **PASS** | `dumps/11-desc-before-autoturn.xml`、`dumps/11-desc-after-autoturn.xml` |
| 4c | 排版 8 项 desc 带「排版项-N」+ 当前值 | **PASS** | `dumps/01-320-typography-scroll2.xml`、`dumps/06-fs20-typography-tap.xml` |
| 4d-1 | `motion` 禁用原因 | **PASS** | `dumps/01-320-control-panel.xml` |
| 4d-2 | `immersive` 禁用原因 | **PASS** | `dumps/01-320-control-horizontal.xml` |
| 4d-3 | `mode` 禁用原因（非 TXT/MD） | **BLOCKED** | 见 §4d-3；`dumps/12-epub-settings.xml`、`12-epub-settings.jpg` |
| 4e | 设置面板关闭按钮 desc | **PASS** | `dumps/01-320-control-settings.xml`、`dumps/01-320-control-panel.xml` |
| 4f-1 | 插件按钮 desc（插件源/运行/启用/禁用/移除） | **PASS** | `dumps/01-320-plugin-enabled.xml`、`dumps/02-360-plugin.xml` |
| 4f-2 | 插件「取消」按钮 desc | **BLOCKED** | 见 §4f-2；`dumps/10-plugin-read-loop*.xml` |
| 5 | 焦点回退 | **观察项（未实现，实测无回退）** | `dumps/01-320-focus-after-close.xml`、`dumps/01-320-focus-after-back.xml` |
| 6 | 对比度视觉复核（320dp + 1.3） | **视觉复核通过**（非像素测量） | `09-320-fs13-contrast-{reader,search,plugin}.jpg` |
| TalkBack | 真机聚焦朗读 | **部分取证** | TalkBack 已启用并实际聚焦；朗读文本以 focused 节点 content-desc 记录，logcat 无 TTS 字幕输出 |

无 FAIL 项。两条 BLOCKED 均为条件/暂态限制，尝试路径见正文。

---

## 1. 三种显示宽度（320 / 360 / 412 dp）

改宽用 `wm size <W>x2608`，每次 `wm size` 回读确认；`wm density` 全程保持 480。

| 目标宽度 | `wm size` 回读 | 阅读页工具栏/页脚 | 搜索四按钮 | 设置面板按钮 | 插件页按钮 |
|---|---|---|---|---|---|
| 320dp | `Physical size: 1200x2608` + `Override size: 960x2608` | 工具栏 4 个各 170×144px，右缘 948<960；页脚 3 个各 312×144px，右缘 948<960 | 234×144px（"结果列表" 234×164px，2 行），右缘 948<960 | 控制选项 876×156px；排版细调 732×144px | 插件源 780×144px；启用/移除 378×144px |
| 360dp | `Override size: 1080x2608` | 工具栏各 170×144px，右缘 1068<1080；页脚各 352×144px，右缘 1068 | 264×144px，右缘 1068<1080 | 942×156px | 运行 900×144px；禁用/移除 438×144px |
| 412dp | `Override size: 1236x2608` | 工具栏各 170×144px，右缘 1224<1236；页脚各 404×144px，右缘 1224 | 303×144px，右缘 1224<1236 | 1090×156px | 运行 1056×144px；禁用/移除 516×144px |

- 三种宽度下所有实测按钮 `right ≤ 屏幕宽`、`bottom ≤ 2608`，无裁切/重叠/挤出屏幕；翻页、返回、滚动、面板开关均可操作。
- **观察项**：320dp 下阅读页书名被省略为 `three-c...`（标题 TextView，非按钮）；搜索「结果列表」按钮文字折成两行（`dumps/01-320-search-results.xml`、`01-320-search-controls.jpg`），仍可读、不重叠，未低于 48dp 下限。
- 截图：`01-320-reader.jpg`、`01-320-typography.jpg`、`01-320-typography-scroll.jpg`、`01-320-typography-scroll2.jpg`、`01-320-search-dialog.jpg`、`01-320-search-controls.jpg`、`01-320-control-settings.jpg`、`01-320-control-panel.jpg`、`01-320-plugin.jpg`、`01-320-plugin-installed.jpg`、`01-320-plugin-enabled.jpg`；`02-360-reader/search-controls/control-panel/plugin.jpg`；`03-412-reader/search-controls/control-panel/plugin.jpg`。

## 2. 字体倍率 1.0 / 1.3 / 2.0

`settings put system font_scale <v>`，改前记录原值 **1.1**（注意：不是 1.0），每个倍率 force-stop + 重启后取数。

| 倍率 | 工具栏按钮高度 | 页脚按钮高度 | 搜索四按钮高度 | 控制选项按钮高度 | 排版细调按钮高度 |
|---|---|---|---|---|---|
| 1.0 | 144px（48dp） | 144px | 144px | 156px（52dp） | — |
| 1.3 | 144px | 144px | 144px | 156px | 144px |
| 2.0 | 149px（49.7dp） | 149px | 248px（"结果列表"）/149px（"清除"） | 161px（53.7dp） | 149px |

- 文字变大后按钮被撑高，但**没有任何按钮低于 144px（48dp）下限**；desc 与可见文案一致。
- 2.0 倍：排版预览卡片 `[150,382][1050,2312]` 占满面板，需连续上滑 4 次才能看到 8 个细调项；滑动后 `排版项-0 ~ 排版项-7` 全部出现且可点（`dumps/06-fs20-typography-scroll4.xml`）。实测点击「排版项-0」：desc 由 `排版项-0 行距：1.25 倍，点击切换` 变为 `排版项-0 行距：1.50 倍，点击切换`，同步生效（`dumps/06-fs20-typography-tap.xml`）。
- 2.0 倍搜索四按钮中「清除」高度 149px，仍 ≥48dp；未见覆盖或不可点。
- 截图：`04-fs10-reader/search-controls/control-panel.jpg`、`05-fs13-reader/search-controls/control-panel/typography.jpg`、`06-fs20-reader/search-controls/control-panel/typography/typography-scroll/typography-scroll4/typography-tap.jpg`。

## 3. 触摸目标 48dp（实测 bounds）

density 480 ⇒ 48dp = **144px**。加权布局会更宽，只判"是否低于下限"。

| 控件 | 最小实测高度 | 判定 |
|---|---|---|
| 阅读页工具栏 4 按钮（返回/排版/编辑/更多） | 144px（2.0 倍 149px） | PASS |
| 页脚 `readerPrevPage`/`readerToc`/`readerNextPage` | 144px | PASS |
| 搜索四按钮（上一个/下一个/结果列表/清除） | 144px | PASS |
| 排版面板预设 5 按钮 | 186px | PASS |
| 排版细调 8 按钮（`排版项-0~7`） | 144px | PASS |
| 控制选项 3 按钮（阅读方式/翻页动画/沉浸阅读） | 156px | PASS |
| 插件页 插件源/运行/启用/禁用/移除 | 144px | PASS |

未发现任何有效按钮高度/宽度低于 144px。（注：滚动容器中处于裁切边缘的节点会出现"可见高度不足"的 bounds，如 `dumps/01-320-typography-scroll.xml` 中「首行缩进」为 72px，滚动到底后恢复 144px，属正常滚动裁切，不计为缺陷。）

## 4. 无障碍描述（TalkBack 优先 + desc dump 兜底）

### TalkBack 状态
- `pm list packages | grep talkback` → `com.google.android.marvin.talkback`（**已安装**）。
- 通过 `settings put secure enabled_accessibility_services com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService` 开启；`dumpsys accessibility` 显示 `Bound services: Service[label=TalkBack, feedbackType[FEEDBACK_SPOKEN,...]]`，确认已绑定。
- 首次启动需处理 TTS 麦克风/通知/通话状态权限向导；多次弹窗循环后以返回键退出，TalkBack 保持开启。
- 用 DPAD（`input keyevent 22/21`）实际移动焦点，`uiautomator dump` 读到 `focused="true"` 节点依次是：`更多`(desc=更多阅读操作)、`编辑`(编辑当前文本)、`排版`(排版设置)、`返回`(返回书架)。证据：`dumps/08-tb-*.xml`、`08-tb-reader.jpg`。
- `logcat -d` 未输出 TTS 字幕文本（`dumps`/`talkback-logcat-raw.txt`），故**朗读文本以实际聚焦节点的 `content-desc` 记录**；其余项用 `uiautomator dump` 的 `content-desc` 属性逐项核对（未整段跳过）。

### a. 搜索四按钮
`dumps/01-320-search-controls2.xml`（320dp）、`dumps/02-360-search-controls2.xml`、`dumps/03-412-search-controls.xml`：
- 上一个 → `content-desc="上一个搜索结果"`
- 下一个 → `content-desc="下一个搜索结果"`
- 结果列表 → `content-desc="查看搜索结果列表"`
- 清除 → `content-desc="清除搜索结果"`
**PASS**

### b. 阅读方式切换后的 desc 同步 / 重复前缀
- 滚动模式：`dumps/01-320-control-panel.xml` → 文本 `阅读方式：滚动`，desc `阅读方式：滚动，点击切换`。
- 切到左右分页后：`dumps/01-320-control-horizontal.xml` → 文本 `阅读方式：左右分页`，desc `阅读方式：左右分页，点击切换`。
- **未见重复前缀**，`28f7d50` 的修复未复发。**PASS**
- 补充：`settingsItemButton(Supplier,...)` 点击后 desc 同步——`dumps/11-desc-before-autoturn.xml` 为 `自动翻页`，点击后 `dumps/11-desc-after-autoturn.xml` 为 `自动翻页：4 秒`。**PASS**

### c. 排版 8 项 desc
`dumps/01-320-typography-scroll2.xml`：
```
排版项-0 行距：1.25 倍，点击切换
排版项-1 段距：4 sp，点击切换
排版项-2 字距：0.00 em，点击切换
排版项-3 页边距：28 dp，点击切换
排版项-4 对齐：左对齐，点击切换
排版项-5 首行缩进：0 字，点击切换
排版项-6 简繁：原文，点击切换
排版项-7 重置为默认              （第 7 项无后缀，与预期一致）
```
另有 `排版项-8`（正文字体，无后缀，为独立字体对话框钩子）。**PASS**

### d. 禁用原因
- `motion` 滚动模式：`dumps/01-320-control-panel.xml` → `翻页动画不可用：仅左右分页模式可选，当前为滚动模式`，`enabled="false"`。**PASS**
- `immersive` 左右分页：`dumps/01-320-control-horizontal.xml` → `沉浸阅读不可用：仅滚动模式支持，左右分页时不可用`，`enabled="false"`。**PASS**
- **`mode` 禁用原因 → BLOCKED**（见下）。

#### 4d-3 `mode` 禁用原因 BLOCKED
尝试路径：
1. 设备上 `find /sdcard -iname '*.epub'` → 无 EPUB 文件。
2. 自建最小合法 EPUB（`make_a11y_epub.py` 生成 1948 B：mimetype/container.xml/content.opf/toc.ncx/chapter1.xhtml），push 到 `/sdcard/Download/ol-edit01-probe/a11y-probe.epub`（已按坑 `mv`/直推保留扩展名）。
3. 书架重扫：`已添加 1 · 重复 12 · 失败 0`（`dumps/12-epub-import-result.xml`），EPUB 导入成功。
4. 打开该书进入 `EpubActivity`（`dumps/12-epub-reader.xml`），点「设置」：`dumps/12-epub-settings.xml` / `12-epub-settings.jpg` 显示阅读设置只有 8 项（减小字号/增大字号/切换主题/原书样式/纯文字与书内查找/样式与位置说明/外部样式/跟随系统），**没有「阅读方式」按钮**，因此无法观察 `mode` 的不可用 desc。
5. 另一条路径是「在线书（onlineBook=true）」使 `supportsPaging()` 为假，但需要书源+网络绑定，本轮未构造。

结论：`motion`/`immersive` 的禁用原因已实测 PASS；**`mode` 的禁用原因在本轮真机条件下 BLOCKED**，并非发现缺陷。

### e. 设置面板关闭按钮 desc
- `dumps/01-320-control-settings.xml`：关闭按钮 `content-desc="关闭阅读设置面板"`。
- `dumps/01-320-control-panel.xml`：关闭按钮 `content-desc="关闭控制选项面板"`。
**PASS**

### f. 插件页按钮 desc
`dumps/01-320-plugin-enabled.xml`、`02-360-plugin.xml`、`03-412-plugin.xml`：
- 插件源 → `选择插件来源，查看用途和访问范围`
- 运行按钮 → `运行插件 文本体检，选择 TXT 或 MD 文档`（含插件名）
- 启用/禁用 → `启用 文本体检` / `禁用 文本体检`
- 移除 → `移除 文本体检`
**PASS**（以上 5 个）

#### 4f-2 「取消」按钮 BLOCKED
`PluginActivity.java:201` 定义 `取消` 按钮 desc = `取消当前插件读取操作`，但该按钮只在 `startRead()` 的 worker 读取期间短暂存在。实测点「运行」→ SAF 选择合成 TXT（`saf-overwrite.txt`）→ `uiautomator dump` 连续 6 次循环抓取（`dumps/10-plugin-read-loop1.xml` ~ `6.xml`），读取在亚秒级完成，已直接落到结果页，**未能在暂态窗口抓到该按钮**。故此项标 BLOCKED（条件为暂态，非产品缺陷）。

## 5. 焦点回退（实测，不预设结论）

- 在 320dp 打开「控制选项」面板，点系统「关闭」按钮退出：`dumps/01-320-focus-after-close.xml` 显示回到父「阅读设置」面板，**无任何 `focused="true"` 节点**。
- 再按返回键关闭「阅读设置」：`dumps/01-320-focus-after-back.xml` 显示回到阅读页，**仍无 `focused="true"` 节点**；窗口焦点为 ReaderActivity，但未落到触发按钮或某个具体控件。
- 事后单次点击「排版」即可打开面板（`dumps/01-320-focus-retap.xml`），**触摸操作不需要多点一次**。
- 代码侧 `ReaderActivity.java:2946-2947` 明确未加 `OnDismissListener`（注释："上游触发者可能是对话框按钮，无稳定视图，不冒然抢焦点"）。实测现象与之一致：**焦点未回退到触发按钮，TalkBack 用户关闭面板后需重新探索/滑动定位**，属于体验影响；本项按"观察项"记录，不写成"已通过"。

## 6. 对比度视觉复核（320dp + 字体倍率 1.3）

条件回读：`Override size: 960x2608`、`font_scale: 1.3`。证据：
- `09-320-fs13-contrast-reader.jpg`：页脚 `本章第 1 / 72 页 · 全书 0%` 与正文主色对照，次要文字略浅但清楚可读。
- `09-320-fs13-contrast-search.jpg`：搜索状态 `全书 · "BOOK" · 1 / 1` 清楚可读；四按钮文字折行但不重叠。
- `09-320-fs13-contrast-plugin.jpg`：插件说明 `插件仅在你主动运行并选择文档后读取文件…`、`统计所选文档的行数、空行与字符数…`、`访问范围：…` 均为浅灰但清晰，未出现"偏淡不可读"。

**结论：视觉复核通过。** 再次强调：这是肉眼复核，**不是像素级对比度测量**；像素级由 `core-tests/ThemePaletteTest.java` 锁定（MUTED `0xFF706A65` 对 PANEL 4.72:1、对选项面板底 4.81:1）。

---

## 关键 adb / 构建命令

```bash
ADB="openleaf-workspace/.tools/android-sdk/platform-tools/adb.exe"
TD="openleaf-workspace/.tools\\tmp-build\\adb-tmp"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "wm size 960x2608"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "wm size"          # 回读确认
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "wm density"        # 全程 480
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "settings put system font_scale 1.3"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "settings get system font_scale"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "uiautomator dump /sdcard/ui.xml"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "dumpsys accessibility"
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> install -r <apk>
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> uninstall org.openleaf.reader.a11y062
```

构建（环境坑全部规避）：
```bash
export JAVA_HOME="$WS/.tools/jdk/jdk-17.0.21.1+2"
export ANDROID_HOME="$WS/.tools/android-sdk"; export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_SDK_HOME="$WS/.tools/android-user-home"   # debug.keystore 可写，不能设 ANDROID_USER_HOME
export GRADLE_USER_HOME="$WS/.tools/gradle-user-home"    # --offline 依赖缓存
"$WS/.tools/gradle-8.13/bin/gradle.bat" -p "$WS/openleaf-ui-061" \
  --init-script "$WS/.tools/tmp-build/qa-a11y062-isolate.gradle" assembleDebug \
  -Pandroid.overridePathCheck=true --no-watch-fs --offline --console plain
```

---

## 收尾状态（已逐项回读）

| 项目 | 初值 | 现值 |
|---|---|---|
| `wm size` | Physical 1200×2608（无 override） | Physical 1200×2608（已 `wm size reset`） |
| `wm density` | 480 | 480 |
| `font_scale` | **1.1** | **1.1** |
| `enabled_accessibility_services` | `com.miui.carlink/com.carwith.common.accessibility.FocusAccessibilityService` | 同左（已还原；TalkBack 已关闭） |
| `accessibility_enabled` | 1 | 1 |
| `screen_off_timeout` | 30000（取证中临时改 600000） | **30000** |
| 隔离包 | 未安装 | `adb uninstall` → Success，设备上仅剩 `org.openleaf.reader.readerqa060` |
| 夹具目录 | 12 个合成 TXT | 12 个（自建 EPUB 已删除） |
| 仓库状态 | HEAD `ef474ed2…`，干净 | HEAD `ef474ed2…`，`git status` 干净 |

新增的仅是可执行取证脚本/init script（均在 `.tools/tmp-build/`，非项目目录）：`qa-a11y062-isolate.gradle`、`a11y-dump.sh`、`a11y-tap.py`、`a11y-tap2.py`、`make_a11y_epub.py`；项目源码零改动。
