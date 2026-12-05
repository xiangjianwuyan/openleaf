# OpenLeaf v4「安静书房」UI 落地 · 交付说明

落地对象：`deliverables/OpenLeaf-页面设计优化方案-v4-0.64.0.md` 的 A 方向「安静书房」+ `deliverables/OpenLeaf-页面设计优化-v4-交互原型.html` 中对应手机屏。
落地仓库：`openleaf-qa-c0b6e3`（真实 0.65.0 源码，HEAD `eb8ec05`，versionName 0.65.0 / versionCode 77）。
本目录 APK：`openleaf-v4-ui-release.apk`（6093762 B，sha256 `0851dfd48a76da488a4385646d26634dc2fab7a20742f7e62797b677fc4518ef`，beta release 签名，与设备原装 0.64.0 同签名，可直接覆盖安装）；另有 `openleaf-v4-ui-debug.apk`（8432002 B，debug 签名，仅用于模拟器）。

## 一、改了什么

只改 6 个文件，纯 View 层 + 令牌追加，不动存储、解析、播放、插件运行时：

| 文件 | 变更 |
| --- | --- |
| `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/core/UiTokens.java` | 追加 `Typography.HERO`(28sp, serif) / `MICRO`(11sp)、`Radius.COVER`(10dp)；旧值旧签名未动（`core-tests/UiTokensTest.java` 全部通过） |
| `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/Ui.java` | 追加 hero/subtitle/micro/sectionTitle/linkButton/pill/iconButton/tab/chip/iconAction/groupCard/groupRow/rule/notice/coverTint/verticalTitle；修 tab 零宽、iconButton 涟漪遮罩、竖排标题混排 |
| `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/MainActivity.java` | 重写 navigation/library/renderContinueCard/addFolderRow/addBookCard/addBookTile/network(→媒体页)/about(→我的)；新增 countLabel；紧凑元信息行；网格 3 列公式；导入对话框改为两行来源卡 |
| `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/ExtensionScreen.java` | 页首 hero+副标题+⚙，安装态前置、发现区后置；真实边界文案与"管理插件"保留，无假市场 |
| `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/ReaderActivity.java` | 顶栏 `‹ / 书名+格式 / ⋯`，底栏信息行 + 四等分 `目录·排版·听书·更多`；chrome 改用固定方向令牌，正文纸色仍由阅读主题决定 |
| `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/EpubActivity.java` | 顶栏 `‹ / 书名+「EPUB · 图文版」/ ⋯`（溢出：查找·阅读设置），底栏信息行 + `目录·上一页·下一页·纯文字`；WebView / CFI 逻辑未动 |

统计：`git diff --stat` = 6 files changed, 838 insertions(+), 406 deletions(-)。

## 二、设计落地对照

| 原型要点 | 实机结果 |
| --- | --- |
| 书库 serif 大标题 + 副标题 + 无底色「＋ 导入」 | ✅（28sp serif / 12sp muted / 无底 accent 文字） |
| 胶囊搜索（放大镜在框内，整宽浅底） | ✅（SOFT 底 22dp 圆角，✕ 仅在有词时出现） |
| 续读主卡：浅绿整卡 + 竖排封面 + serif 书名 + 实心「继续阅读 →」 | ✅（ACCENT_SOFT / 96×136 封面 / 22sp serif / 44dp 实心按钮；无可靠续读记录时整卡不出现） |
| 下划线三 tabs（全部 / 文件夹 / 珍藏）+ 右侧视图切换 | ✅ |
| 紧凑元信息行：计数 · 全部格式 · 排序 · 选择 | ✅（点开为单选对话框，不再常驻三个 Spinner） |
| 3 列浅色封面网格（书名 14sp + 已读 N%） | ✅（手机 3 列；宽屏 5 列；真实封面仍优先，占位不假装有图） |
| 底部四目的地：图标 + 文字，选中浅色胶囊 | ✅ |
| 阅读器：顶栏返回/书名+格式/⋯，底栏进度信息 + 四动作 | ✅ TXT 与 EPUB 双形态 |
| 扩展：hero + 副标题 + 已安装/发现 | ✅ 保持真实边界（0 个已安装时如实显示，不虚构插件/市场） |
| 我的：三组分组卡 + serif 品牌 | ✅ 原有 7 个入口全部可达 |

## 三、截图（`deliverables/v4-ui-impl/`）

| 文件 | 分辨率 | 内容 |
| --- | --- | --- |
| `v4-final-01-shelf.png` | 1080×2400 | 书库（手机）：大标题/搜索/续读卡/tabs/5 本网格/底部导航 |
| `v4-final-02-media.png` | 1080×2400 | 媒体：本地内容 4 入口 + 内容来源 2 项 + 网页 + 网页收藏 |
| `v4-final-03-extensions.png` | 1080×2400 | 扩展：已安装（真实 0 个）+ 管理插件 + 发现区真实边界 |
| `v4-final-04-mine.png` | 1080×2400 | 我的：阅读与记录 / 文件与任务 / 数据与设置 + 青简 OpenLeaf |
| `v4-final-05-reader-txt.png` | 1080×2400 | TXT 阅读：顶栏 + 正文 + 进度信息行 + 四动作 |
| `v4-final-06-reader-epub.png` | 1080×2400 | EPUB 阅读：「EPUB · 图文版」+ 底栏目录/翻页/纯文字 |
| `v4-final-07-import.png` | 1080×2400 | 导入来源对话框（选择文件 / 扫描文件夹 两行 + 扩展边界） |
| `v4-final-09-wide-shelf.png` | 1920×1080 | 宽屏侧栏 + 5 列网格（同一构建） |
| `v4-final-10-wide-media.png` | 1920×1080 | 宽屏媒体页 |

## 四、复现

```bash
# 构建（本机 .tools 工具链，JDK17 + gradle 8.13 + SDK）
python .tools/qa_v4_build.py            # 输出 openleaf-qa-c0b6e3/app/build/outputs/apk/debug/app-debug.apk

# 纯 JVM core 测试（两遍，结果一致）
python .tools/qa_v4_coretests.py        # CORE_TESTS pass=87 fail=0 skipped_uncompilable=6

# 装到 MuMu（实例 0）
adb install -r openleaf-v4-ui-debug.apk
adb shell am start -n org.openleaf.reader/.MainActivity
```

`skipped_uncompilable=6`（EditContractTest / EpubChapterIndexerTest / LocalTextEditorTest / PluginTextReportTest / ReaderPagingAnchorTest / ReaderPagingTest）引用 core 之外的 Android 类，无法在纯 JVM runner 编译，属既有状态，不是本次改动引起。

## 五、已验证 / 待验

已验证（本机 MuMu 实例 0，Android 12 / API 32）：
- `assembleDebug` BUILD SUCCESSFUL；装包 `Success`；cold start 正常。
- 书库/媒体/扩展/我的四页、TXT 阅读、EPUB 阅读、导入对话框均实机截图，`logcat -b crash -d` 为空。
- 导入真实 EPUB（`a.epub` → 「CSS测试书」）成功：`已添加 1 本，跳过重复 0 本，失败 0 本`，并能在 EPUB 阅读器打开。
- 宽屏 1920×1080 侧栏布局 + 5 列网格复验通过（同一构建）。

待验（未跑，不冒充已过）：
- **MOBI 运行冒烟**：MuMu 与真机的文档选择器都不列出 `.mobi`（未知 MIME；同目录的 `.txt/.epub/.png/.srt` 均可见），SAF 目录授权在本机只能授到 `ol-cand-encoding`，故未能导入样张打开。MOBI 解析由 core-tests 的 `MobiChaptersTest` / `MobiParserBridgeTest` / `MobiChapterIndexerTest` 覆盖（本次 87 项全过），且本轮 UI 改动未触碰 MOBI 打开链路。
- **TalkBack / 无障碍朗读**：只做了 48dp 命中与 contentDescription 补齐，未做真机读屏走查。
- **B/C 方向与深色模式**：本轮只落 A 方向；B/C 令牌与阅读主题仍未实机验收。

## 六、回滚

改前源码快照：`.tools/backups/openleaf-vc77-ui-before-20261128.zip`（172 files，708416 B，根目录相对路径）。
回滚：在 `openleaf-qa-c0b6e3/` 下 `unzip -o <zip>` 覆盖，即回到 `eb8ec05` 原状。

## 七、边界

- 未实现 B 层宿主契约任何未解锁能力：没有扩展市场、没有细粒度权限、没有 schema2/段落巡检 UI、没有假插件或假来源。
- 媒体页只是把真实入口按「本地内容优先、来源次之」重组；没有新增后台播放、迷你播放器、云同步、投屏。
- 阅读器只改 chrome，未改分页、锚点、CFI、主题渲染与字体偏好；正文衬线/字号仍由用户的阅读设置决定。


## 八、真机实测（2026-11-28 23:10 追加）

真机：`<真机序列号>`（Redmi myron，Android 17，1200×2608 @480 → 400×869dp），原装 `org.openleaf.reader` vc76 / beta 签名，用同签名 release 包覆盖安装（`versionCode=77`、`versionName=0.65.0`、`lastUpdateTime=2026-11-28 23:02:34`；pull 回 base.apk 的 sha256 与本地构建一致）。

### 真机暴露并修掉的两个问题

1. **空/短书库时 tabs 行吃掉整屏**（真机首屏现象：只剩标题/搜索/tabs/底部导航，元信息行与列表整块不可见）。
   根因：tabs 行的弹性空白写成 `tabsRow.addView(new View(this), Ui.weight())`，而 `Ui.weight()` = `LayoutParams(0, WRAP_CONTENT, 1)`；裸 `View` 在水平行里以 AT_MOST 高度测量时 `getDefaultSize()` 直接返回 specSize，于是空白 View 撑到整行剩余高度（实测 1452px），把后面的元信息行/列表/空态挤出视口。
   修复：`new LinearLayout.LayoutParams(0, Ui.dp(this, 1), 1)`。与设备、build type 无关——拆空数据后 debug/release 在 MuMu 上同样复现（`emu-debug-empty-shelf.png`、`emu-release-shelf.png`），修复后 `emu-empty-fixed.png` 正常（tabs y≈331、元信息行 y≈445、列表紧随其后）。
2. **竖排书名越界**：5 字标题被 ellipsize 吃掉最后一字，长标题压到 `OPENLEAF ORIGINAL` 角标；含拉丁/数字的混排标题被拆成 `B/e/t/a/合/成`。
   修复：封面内用 `FrameLayout.LayoutParams(-1,-1, TOP|CENTER_HORIZONTAL)` + 边距 6/12/6/28dp 约束；字号按长度收缩（≥5 字 −2sp、≥8 字 −4sp）、行距归零、行数上限 9；混排标题回退横排 serif 两行。

### 真机证据（`real-*.png`，1200×2608）

| 文件 | 内容 |
| --- | --- |
| `real-04-shelf.png` | 书库：hero + 无底「＋ 导入」+ 胶囊搜索 + tabs + `全部书籍 · 3 本 / 全部格式 / 最近导入 / 选择` + 3 列浅色网格 + 四图标导航 |
| `real-05-media.png` | 媒体：本地内容 4 入口 + 内容来源 2 项 + 网页输入 |
| `real-06-extensions.png` | 扩展：已安装 0 个 · 0 个已启用 + 管理插件 + 发现区真实边界 |
| `real-07-mine.png` | 我的：三组分组卡 + 青简 OpenLeaf + `0.65.0 / 开发版` |
| `real-08-import.png` | 导入来源：选择文件 / 扫描文件夹 两行卡 + 说明 notice |
| `real-09-reader-epub.png` | EPUB 阅读：`‹ Beta 合成 EPUB / EPUB · 图文版 / ⋯`，底栏 `2 / 2 · 1/1 页` + 目录/上一页/下一页/纯文字 |
| `real-10-reader-txt.png` | TXT 阅读：`‹ edit-131072 / TXT · 阅读中 / ⋯`，底栏进度 + 目录/排版/听书/更多 |
| `real-11-continue-card.png` | 书库含续读卡（`Beta 合成 EPUB`／`阅读位置 2`／实心 `继续阅读 →`） |
| `real-12-final-shelf.png` | 重装归档 APK（当时 sha256 `2785e7dc…f754b1ec`）后冷启动复验：布局与 `real-11` 一致 |
| `real-13-import-plain.png` | 修「导入按钮形态跟续读记录跳变」后：2 本书、无续读卡时「＋ 导入」仍是无底文字 |

真机复验同时确认：`assembleRelease` BUILD SUCCESSFUL（12s，产物 sha256 与归档一致）；`python .tools/qa_v4_coretests.py` 连跑两遍均 `pass=87 fail=0`；`adb logcat -b crash -d` 无本应用记录。真机最后安装的是当前归档包本体（`adb install -r openleaf-v4-ui-release.apk` → Success，`lastUpdateTime=2026-11-28 23:19` 前后，版本仍是 0.65.0/vc77）。

### 一处需要你知道的观感差异

真机截图整屏偏灰（约 0.945 均匀压暗并带噪声），而同一 APK 在 MuMu 上取色为 `#F6F5EF` 标准值；真机系统设置页同样偏灰蓝。**[推断]** 属设备显示/色彩设置或截屏色彩空间差异，非应用取色问题——未关闭设备显示色彩选项复测，因此只作推断。若你在真机上看颜色不对，先看「设置 → 显示 → 色彩风格/护眼」。

## 九、阅读器翻页首行被裁切（2026-11-28 23:36 追加）

**现象**：TXT 阅读页翻到第 2 页后，首行字形上半被切掉（真机实测首行只有 33px，完整行高 66px）。

**根因**：`ReaderActivity.showPageFrame` 用 `scroll.scrollTo(0, layout.getLineTop(first))` 定位页首。`scrollTo` 传的是子视图坐标，而 TextView 有 `paddingTop`（真机 84px = 28dp@480dpi），只滚到 `getLineTop(first)` 会让视口顶边落在首行字形上方 84px，首行上半落在视口外；`pageBottom` 也没算这段偏移，与 `scrollY` 不同坐标系。

**修复**（`openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/ReaderActivity.java`，`showPageFrame`）：

```java
int padTop = text.getPaddingTop();
int top = padTop + layout.getLineTop(first);
scroll.scrollTo(0, top);
int bottom = end == first ? text.getPaddingTop()
        : padTop + layout.getLineBottom(end - 1) - layout.getLineTop(first);
```

**验证**：真机 `<真机序列号>` 装本目录 APK 后打开 TXT，连翻两页；对截图做像素行扫描（灰阶阈值 <120）得到视口内首行 `450..513 h=64`、后续 `586..651`、`722..787`、`858..923`（完整行 66px、行距 136px），首行不再被裁。`python .tools/qa_v4_coretests.py` → `pass=87 fail=0 skipped_uncompilable=6`。EPUB 阅读器（`EpubActivity`）走独立 WebView 链路，本次未改动，实机打开正常。

**隐私**：验证过程中产生的截图含用户书库/正文，已删除，未纳入本目录。

## 十、阅读器点击翻页 / 全屏 / 跨章连续 + 听书页重做（2026-11-29 21:20 追加）

对应你提的五点（原话见对话 m02214）。逐条落地情况：

| 你的问题 | 现在的行为 | 证据 |
| --- | --- | --- |
| 进去没法全屏，会遮挡文字 | 短按屏幕中部切换全屏：工具条/底栏**让出布局**（`GONE` 而非仅透明）+ 隐藏系统栏，正文重新分页；再点中部恢复，页码不跳 | `real-14-reader-fullscreen.png` |
| 滑动之外，点屏幕也能翻页 | 上半屏（<35%）上一页 / 上一章，下半屏（>65%）下一页 / 下一章，中部切全屏；分页与滚动两种模式都生效 | 见下方验证记录 |
| 翻到章末不能继续，只能点右下箭头 | 分页：末页继续翻直接进下一章；滚动：到底/到顶继续点按或继续上滑，直接接下一章/上一章（到全书末尾提示「已经是最后一章」） | 见下方验证记录 |
| 改成分页也只能滑动翻页 | 分页模式点按翻页已生效（`本章第 1 / 14 页` → 点下部 → `2 / 14` → 点上部 → `1 / 14`） | 见下方验证记录 |
| 标注太灵敏，短按也会触发 | 短按不再落到正文：`ReaderPagingScroll` 在 ACTION_UP 先给子视图发 `ACTION_CANCEL` 再回调翻页，只有长按才弹选择浮层（复制/高亮/笔记/朗读选中/分享/全选） | `real-15-reader-selection.png` |
| 听书 UI 与功能 | 听书页重做：hero + 书名/章节/当前句分组卡 + `⏮ 上一句 / ▶ 播放 / 下一句 ⏭` + 上一章/下一章/停止 chips + 着色语速滑杆 + 定时停止 chips + 边界提示，整页可滚动 | `real-16-tts.png` |

**改动文件**（已提交 `0c3d93f`）：

- `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/ReaderPagingScroll.java`：`Taps` 接口加 `tap(float yFraction)` 与 `edge(int direction)`；`dispatchTouchEvent` 里短按（时长 < 长按时限、位移 < slop）回调 `tap`，滚动模式下拖到边还继续滑则回调 `edge`，分页模式短按先 `ACTION_CANCEL` 子视图再翻页。
- `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/ReaderActivity.java`：`onReaderTap` / `scrollPage` / `animateScrollTo` / `toggleFullscreen` / `applyImmersiveSystemBars` / `setChromeVisible` / `repaginateAfterChrome`；「控制选项」里的「沉浸阅读」不再对分页模式禁用。
- `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/TtsActivity.java`：`buildUi()` 重写；`chip(String, Runnable)` 小工具；`rateView` 在 `setProgress` 之前创建（否则回调 NPE）。

**一个实现细节（值得记）**：宿主上 `ScrollView.smoothScrollTo/smoothScrollBy` 在这层派生视图里不推进（实测 `after260=1403`、`after900=1403`，而 `scrollTo` 瞬时落到 1991 并保持），所以短按翻屏改成自有 `ValueAnimator` 逐帧 `scrollTo`，系统关动画时直接落位。

**验证记录**（MuMu 实例 0，1080×1920，debug 包，测试书 `ol-ui-test`：3 章 / 第二章 60 段）：

- 分页模式：点下部 `1/14 → 2/14`；点上部 `2/14 → 1/14`；章末 `第三章 1/1` 继续点上/下翻跨章正确。
- 滚动模式：连点下部 `28% → 52% → … → 100%`，章末自动从第二章接到第三章；到底继续上滑停在末章并提示「已经是最后一章」（未崩）。
- 长按正文弹出选择浮层；短按只翻页不选中。
- `python .tools/qa_v4_coretests.py` → `pass=87 fail=0 skipped_uncompilable=6`。
- `assembleRelease` BUILD SUCCESSFUL；本目录 APK 为 release：**6093766 B，sha256 `d19c296a360474d21f3b73832e7702378e80db9c40527ebd0a5fea6fc5708469`**。

**未验证 / 待你确认**：

1. **听书朗读的跨章自动接续**：代码路径确实存在（`TtsPlaybackService.onDone` → `TtsPlaybackPlan.after` → `loadChapter`，纯函数有 core-tests 覆盖），但 MuMu 上没有装任何 TTS 引擎（`pm list packages | grep -i tts` 为空、`tts_default_synth=null`），点播放只看到 `requestAudioFocus`，朗读与「章末自动进下一章」无法在这里跑通；真机 `<真机序列号>` 这次不在 adb 列表里，所以这轮**没有**真机音频证据。
2. 全屏时正文贴到屏幕最上沿（系统栏已隐藏），没有额外留白；如果你觉得贴太近，我再加 8dp 顶部内边距。
3. 听书页「选择 TXT 文件」「返回」在 1080×1920 的折叠线以下，要滚动才能看到（内容按你原来的信息层级保留了，只是重排）。

## 十一、收尾打磨：全屏留白 / EPUB 点击翻页与全屏 / 听书控件回显（2026-11-29 21:40 追加）

针对第十节留下的两个问题做了收尾，并把同一套点击交互补到 EPUB 图文版。

**改动（提交 `92e690a`，父 `0c3d93f`，3 文件 +71 −6）**

- `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/ReaderActivity.java`：`syncPageScrollRange()` 在全屏（`chromeVisible == false`）时给正文容器加 8dp 顶部内边距，恢复工具条时复位为 0；`setChromeVisible()` 末尾调用 `syncPageScrollRange()`。
- `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/EpubActivity.java`：新增字段 `topBar` / `chromeVisible`；`web` 的触摸监听在短按（时长 < 长按时限、位移 < slop、单指）时按纵向分区处理——上 35% 上一页/章、下 65% 下一页/章、中部 `toggleChrome()`；`toggleChrome()` 淡出后 `GONE` 顶栏与底栏，并用 `WindowInsetsController` 隐藏/恢复系统栏（低版本走 `SYSTEM_UI_FLAG_IMMERSIVE_STICKY`）。长按仍交回 WebView 选词。
- `openleaf-qa-c0b6e3/app/src/main/java/org/openleaf/reader/TtsActivity.java`：三个定时胶囊点击后本地先回显（`睡眠：15 分钟后停止` / `30 分钟后` / `本章结束后停止`），服务快照到达再覆盖；避免没有朗读引擎时点按毫无反馈。

**验证（MuMu 实例 0，1080×1920，debug 包）**

- 全屏留白：分页模式点中部进全屏后章节行不再贴 y=0（`real-17-reader-fullscreen-pad.png`）。
- 听书控件：语速滑杆拖到 `当前 1.50×` 生效；点「15 分钟」后 `睡眠：` 显示倒计时 `14:18`（服务真在计时，`real-18-tts-controls.png`）。
- EPUB 回归：`CSS测试书`（单章）顶栏/底栏/页码照旧；`山间来信`（两章）点下部从第八章翻到`第九章 灯下的回信`（`real-19-epub-tap-next.png`），点中部进全屏只剩正文（`real-20-epub-fullscreen.png`），再点中部恢复顶栏与底栏。
- `python .tools/qa_v4_coretests.py` → `pass=87 fail=0 skipped_uncompilable=6`；`assembleRelease` BUILD SUCCESSFUL。
- 系统字体 1.3× / 1.5× 走查（`adb shell settings put system font_scale`）发现并修掉一个分页缺陷：`showPageFrame` 里 `pageBottom` 与 `scrollY` 不在同一坐标系（页高多叠了一次 `paddingTop`），大字号时每页末尾会多画出下一行的上半行。改为 `pageBottom = layout.getLineBottom(end-1) - layout.getLineTop(first)`、`scrollY = scrollContent.paddingTop + text.paddingTop + getLineTop(first)`（提交 `9aa3fdd`）；1.5× 下每页只剩完整行（`real-21-reader-font15.png`），1.0× 仍是 `本章第 2 / 14 页` 且无裁切。
- 本目录 APK 更新为 release：**6093763 B，sha256 `0b37eab9f3729f867db336115afe4d0577016cb26ccb501f117de2a146870b7e`**（提交 `9aa3fdd`，父 `92e690a`）。

**仍未验证**：听书朗读与章末自动接续（无 TTS 引擎，见第十节）。

## 十二、真机复验：听书「点播放没反应」根因修复（2026-11-29 22:55 追加）

### 现象与根因

真机（Redmi myron / Android 17）点「▶ 播放」没有声音，按钮也不变成「⏸ 暂停」。加临时日志后拿到决定性一行：

```
I OLTTS: init status=-1
```

`TextToSpeech` 初始化直接返回 `ERROR(-1)`。原因是 `AndroidManifest.xml` 缺少 Android 11+ 的包可见性声明：`targetSdk 35`（>= 30）时应用默认看不到其它包的服务，TTS 引擎服务在可见性过滤之外，初始化必然失败。这也解释了为什么此前在 MuMu 上「点播放没反应」被误判成「模拟器没装引擎」——真机同样复现，说明是代码缺陷而非环境。

### 修复

`app/src/main/AndroidManifest.xml` 在 `WAKE_LOCK` 权限之后新增：

```xml
<queries>
    <intent>
        <action android:name="android.intent.action.TTS_SERVICE" />
    </intent>
</queries>
```

只声明查询 `TTS_SERVICE` 意图，不申请权限。补完后同一构建的真机日志变成：

```
init status=0
setLanguage=0 ready=true engine=[EngineInfo{name=com.xiaomi.mibrain.speech}]
speak idx=0 len=47 ret=0
```

### 无引擎时的降级指引

`TtsActivity` 新增块：当「有书、未就绪、也没有正在准备」时显示

- 句子区文案「语音引擎不可用，暂时无法朗读。」
- 说明「这台设备没有可用的中文语音引擎，朗读无法发声。请在系统的「文字转语音」设置里选择或安装一个引擎，再回到这里点播放。」
- 次要按钮「打开语音设置」（`com.android.settings.TTS_SETTINGS`，失败时提示到系统设置搜索「文字转语音」）

实测：`pm disable-user --user 0 com.xiaomi.mibrain.speech` 后重进听书页即出现上述指引；`pm enable` 后恢复正常朗读。

### 真机验证记录（同一次 release 构建）

| 项目 | 结果 |
| --- | --- |
| 听书朗读 | 有声音，按钮变「⏸ 暂停」 |
| 章末自动续章 | 第一章 2 句念完自动进入「第二章 长章」，无需手动点下一章 |
| 阅读器分页页底 | 像素扫描 66px 完整行 5 行，页底无半行残字 |
| 点击分区翻页 | 点下部 `1/17 → 2/17`，点上部回 `1/17` |
| 全屏 | 中部进入全屏，章节行 `y=144`（不贴系统栏），再点中部恢复且页码不跳 |
| EPUB 点击翻页 | 全屏下点下部 `第八章 山风经过旧窗 → 第九章 灯下的回信` |

### 产物

- `openleaf-v4-ui-release.apk`，6 093 840 B，sha256 `50cb9977e5f47b76a1e50620aea5cefd60a00151c5503598e506d44b369af6ef`
- 提交：`e3d1d94 tts: declare TTS_SERVICE package visibility (Android 11+); guide user when no engine`
- core-tests：`pass=87 fail=0 skipped_uncompilable=6`
- 证据图：`real-22-tts-playing.png`、`real-23-reader-page.png`、`real-24-reader-fullscreen.png`

### 设备现场

测试用书已从书架移除（`ol-ui-test`、样例 `山间来信`，均只移出书架不删原文件）；为测试改过的 `svc power stayon`（已关）与 `screen_off_timeout`（已改回 60 秒）已恢复；系统语音引擎已重新启用。
