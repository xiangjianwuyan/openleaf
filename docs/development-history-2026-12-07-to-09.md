## OpenLeaf 0.71.0：日用路径优化（2026-12-07）

- 漫画解压仅发布完成且页清单有效的缓存；中断后重新生成，RAR 连读按当前章节读取。
- 来源漫画从书架与源共用进度标识；页面就绪后登记最近阅读。
- 本地与来源的前台媒体离开页面时撤销播放意图，包括缓冲中；视频音轨显示实际选中与支持状态。

## OpenLeaf 0.71.0：漫画源章节缓存索引（2026-12-07）

- 按「源配置 ID、作品 ID、章节 ID」关联书架条目。已加载详情时，点击已缓存章节仅读取和校验本地归档，不请求章节页表、图片或封面。
- 原归档缺失或校验失败时显示重新缓存入口。显式刷新仅在新归档写完并校验后替换原文件；失败或取消不会替换旧书目。保留书目 ID、已有编辑资料、封面与阅读进度；新版页数变少时将恢复页码限制在有效范围。
- 书库升级新增章节索引。旧版缓存未保存完整来源标识，保留在书架，不通过标题猜测关联；删除书目时删除对应索引。

## OpenLeaf 0.71.0：漫画导入资料识别（2026-12-07）

- 新导入的 CBZ / 漫画 ZIP 识别归档根目录的 UTF-8 `ComicInfo.xml`（文件名忽略大小写）。读取标题、作者与简介，并将系列、卷号、期号保留在简介中。作者优先使用编剧，其次使用画师。
- 缺少资料、资料格式错误、大小超限或存在多个同名资料文件时，仍按原规则导入可读漫画。漫画源缓存提供的章节标题优先；已有书目的手工资料不会因重复导入而覆盖。不改数据库结构，也不改变正文顺序与封面规则。
- 导入兼容测试加入漫画资料、自然页序和独立封面用例；隔离调试包包含资料落库、封面回退和重复导入保护用例。

## OpenLeaf 0.71.0：漫画源离线缓存（2026-12-07）

- 漫画接口源详情提供单章「缓存到书架」。缓存用应用自有 CBZ 保存，入库后可断网打开；相同归档重试不重复建书。
- OPDS 下载的 CBZ / ZIP 可自动入库；此前下载完成但未入库的任务可在任务中心点「完成入库」。无有效正文或归档校验失败不入库。
- 参考 [VeneraX v3.0.4](https://github.com/Kyosee/VeneraX/releases/tag/v3.0.4) 的 CBZ 导出约定：`metadata.json` 与根目录 `cover.*` 共存时优先使用独立封面，不占阅读页；无有效独立封面时使用首个可解码正文页。普通 CBZ 中的 `cover.jpg` 仍作为正文页处理。
- 漫画接口沿用现有 HTTPS 源协议：`pages` 提供正文图片 URL，`detail` 可选 `cover`（绝对 HTTPS 或相对地址）。不运行 Venera 源脚本，不读取其他应用的私有缓存。CBR / RAR 保持原有打开方式。

# OpenLeaf 0.66.0 本地阅读功能复现

基线：`85023cc` 源码快照。参考《Android阅读器本地功能实现分析》、阅读设置参考图及 OpenLeaf v4 工程实施规格。在原导入、索引和渲染链路上增量实现，不替换阅读引擎，不修改数据库结构。

## 本机书籍

- 书库导入区分智能扫描、浏览文件和浏览文件夹。扫描仅使用通过 Android 系统文件选择器授权的目录；无可用授权时进入系统目录选择器。浏览文件支持多选；扫描为空与导入结束有不同反馈。
- 单文件扩展名、MIME 均无法识别时，检查最多 58 字节，识别标准 EPUB、PDF。普通 ZIP 与未知文本不猜测；推断出的文件先校验再入库，不改写原文件。
- TXT / MD 新编码索引被当前阅读器接纳后才提交设置；失败、过期请求不覆盖原设置，旧搜索结果按索引规格失效。

## 阅读器

- 原生正文与 EPUB：短按翻页、中央短按进入或退出全屏、长按选字；滚动触及章节边界后再滑进入相邻章节，支持双向。
- 原生正文：八项排版参数支持滑条、步进和分组重置。调整即时更新示例预览，应用才写入并重排正文，取消保留当前设置。
- 阅读选项：常亮、左边缘亮度、右边缘字号、翻页保留一行、启动续读、预计剩余时间、迷你状态、首行缩进、减少连续空行、隐藏章首空行。边缘字号在手势结束后应用。
- 原生文字替换：按本书或全部书籍设置，支持普通文本、正则、菜单入口、导入、导出和清空。仅改变正文投影；原文、原文搜索坐标和标注存储不改写。此功能不修改 EPUB WebView 或 PDF 页面。

## EPUB 目录迭代

- 目录支持按章节标题即时筛选，显示命中数量及空结果状态。打开目录标记当前章；「定位当前章」清除筛选并滚动到当前章。
- 点当前章或关闭目录保留正文页码和位置；点其他章从该章开头阅读。筛选只影响目录显示，不搜索正文、不改数据结构。

## EPUB 排版面板（方案 A）

- EPUB 底栏新增「排版」直达面板，字号步进、主题切换实时应用到正文，连续调整无需反复打开。字号与主题沿用现有阅读偏好。
- 「高级排版」在同一面板展开，保留原书样式、跟随系统主题、左右分页／上下滚动、外部 CSS 和纯文字模式。
- 调整排版时使用当前正文文本锚点重排，而非强制保留旧页码；确定新页后保存阅读位置。书籍内容、数据库结构和 PDF 路径不变。

## 导航与构建

- 书库、媒体、扩展、我的使用现有真实功能；窄屏底栏与宽屏侧栏互斥。保留发现、来源、扩展、想法、记录等旧路由，不引入虚构扩展市场或更新控制。
- v4 界面：手机底栏选中态采用图标胶囊，宽屏保留侧栏；统一 20dp 手机页边。续读卡使用真实保存位置与格式，不显示估算进度条；续读按钮保留单一操作入口。媒体页将本地文件、系统朗读和网络来源分组，不新增虚构播放器或来源。
- JDK 17、Gradle 8.13、Android SDK 36。项目根运行 `gradlew.bat -PlocalReaderQa :app:assembleDebug` 构建独立包名 `org.openleaf.reader.localreaderqa`，不覆盖正式应用。源码包不包含签名密钥。
- 验证结果和覆盖边界见同目录的《验证说明》。

## 墨水屏模式与 Android 16 KB 对齐

- TXT / Markdown 和 EPUB 提供黑字白底，原生正文关闭翻页与滚动动画；PDF 和漫画页面切换灰度显示。各阅读器共用一个设置，关闭后恢复原显示设置，不变更数据库。
- 小米 Android 17 的兼容性警告明确指出 MOBI 原生库的 ELF `LOAD` 段未对齐。保留 NDK r27 与原 libmobi 源码，在 `Application.mk` 启用 `APP_SUPPORT_FLEXIBLE_PAGE_SIZES`，重建 `arm64-v8a`、`armeabi-v7a` 两份随包原生库；未关闭系统警告，也未修改触摸注入规则。

## 路线图 P0 / P1：漫画缩放与墨水屏

- 漫画大图预览按双指手势的实时中心增量缩放，避免第二根手指按下时触发单击关闭；保留双击缩放、放大后拖动及关闭后原页位置。墨水屏灰度应用于普通页、双页与大图预览。
- EPUB 墨水屏模式覆盖原书显式前景色、背景色和阴影；图片灰度化，链接保留下划线。关闭模式后恢复原配色和原书样式设置。
- 漫画归档打开失败时显示明确的失败状态，不再停在载入界面。

## v4 安静书房：书库首屏

- 续读卡左侧保留书名、可靠位置与唯一主按钮，右侧放书名封面；窄屏与大字号下隐藏装饰封面。
- 常见手机宽度采用三列，窄屏采用两列，封面高度按实际列宽计算；封面墙与列表切换仍保留，未改打开、导入或续读逻辑。
- 书库空状态内边距按 dp 换算，布局不再随屏幕密度缩小。

## TXT 手势诊断（仅调试代码）

- 短屏菜单先滚入目标项；以完成长按后的选择菜单与选区为验收点。真机失败时用独立可选择文本控件作为对照。
- MuMu 两种阅读模式通过；小米 Android 17 的独立中文控件触发选择菜单，但正文仍未通过。未修改产品逻辑，未替换交付包。

## 漫画大图预览：页面与操作

- 页码、适屏和关闭放在独立顶部工具栏，不遮挡漫画。页码显示当前图片在归档中的实际位置，包括双页阅读选择右图时。
- 保留双指缩放、放大后拖动和点图退出；适屏恢复初始缩放与位置，关闭不改变漫画阅读页。墨水屏模式继续使用白底与灰度图像。

## TXT 正文长按菜单兼容

- 正文收到长按结束事件后，只有选区确实发生变化且系统没有开启选择菜单，才补启浮动菜单。短按、滑动、多指操作及已开启的原生菜单保持原行为。
- 兼容菜单复用原有高亮、笔记和朗读操作，也提供复制。不修改书籍、偏好或系统设置。

## 阅读记录导出

- 「我的 → 阅读记录」在近 12 周热力图下提供导出入口，由系统文件选择器保存 Markdown 或 CSV。
- 两种格式均包含含当天在内的 84 个自然日，按日期升序、以整数秒记时；零时长日期保留。采用热力图的总时长口径，不导出书名、正文或标注，不改动统计数据库。

## 本地章节工具

- 本地 TXT／Markdown 阅读器的「更多 → 章节工具」默认打开本地提纲。按原文顺序提取至多八条摘录；它不是生成式摘要，且不会改动原文、阅读进度或 AI 设置。
- 提纲只读取已加载章节的原文前缀，不访问网络，不需要模型或密钥。现有联网单章摘要仍从单独按钮显式进入。

## 独立视频接口来源

- 「媒体来源 → 管理接口来源 → 添加源」可选择视频接口；现有 `openleaf-media-sources` v1 JSON 源包新增 `kind: "video"`，沿用 `search` 和 `stream`，无需漫画章节字段。旧音乐、漫画源继续可用。
- 视频源的播放类型不再依赖文件后缀。有受支持视频扩展名的直链进入现有下载和离线重开流程，无扩展名及播放列表不显示新增下载操作。

## 我的页搜索与来源直达

- 「我的」页按分组实时搜索已有设置和工具，也可用「统计」「CSV」「笔记」等关键词；从结果页返回保留筛选，清空恢复原分组。
- 「媒体」页把 OPDS 目录和媒体源拆为独立入口，保留 Legado 书源入口。仅调整界面和导航，不更改配置、存档或来源协议。

## Android 原生界面统一

- 四个主页面沿用各自原有功能，共享标题、分组行和导航反馈；装饰图标不单独进入无障碍焦点，支持的系统版本提供标题语义。
- 阅读记录把今日、累计和连续天数提到首屏，提供固定返回入口，推荐移到统计之后；统计口径、导出和清空确认保持不变。
- TXT/Markdown 阅读设置面板统一边距、关闭按钮和表面颜色；阅读手势、排版配置、书库和来源数据未修改。

## 一期分层契约回归

- 在既有 `PluginBoundaryTest` 中增加四类来源、下载、本地模型与三类 AI 操作不能进入旧插件白名单的断言；保留原有两项能力、访问说明和八类失败约束。不改 Android 运行逻辑。
- `bash openleaf-repro-066/run-core-v4.sh` 全量回归通过（退出码 0）。本轮不发新安装包。

## 小说阅读更多面板

- 将平铺列表改为快捷排版、查找与标注、显示与控制、文本工具四组；条件不满足的动作不显示，段落体检单列为调试工具。
- 字号和主题可在面板内调整；打开其他工具时先关闭当前面板，不新增菜单层级。原有阅读样式、进度和功能入口的存储格式不变。
- Android 构建和小米 Android 17 TXT 回归通过，JVM 103 项通过。

## 2026-12-02 本机文件导入页

- 将四个批量选择操作收至同一菜单，增量差异和设置移入扫描选项。格式筛选、文件名与相对路径搜索只改变可见结果，不隐式改变选中集合。
- 扫描显示已检查条目数，不把扫描上限当作总数；空文件不可手动勾选，底部停止按钮仅任务运行时出现。导入仍引用原文件，不更改授权、书库格式或任务记录结构。

## 2026-12-02 书库首屏精简

- 移除页首副标题和续读卡重复封面，书名与续读动作在常规宽度下并排；窄屏或大字体回退为上下排布。保留原续读有效性判定和点击路径。
- 网格占位封面采用横排衬线书名，保留格式标记、实际封面及列表切换。无存储或导航变更。

## 2026-12-02 备份导出完整性校验

- 导出写入清单之前复用结构自检；书文件字节数按实际写入的数据计算。关闭输出流后重新打开目标文档，用流式 SHA-256 比对整个 ZIP，不新增临时副本。
- 仅校验通过才显示成功；区分写入失败、无法回读、内容不一致。缺失书文件仍单独提示，不删除用户选择的目标文件，不改变备份格式或恢复逻辑。

## 2026-12-02 小说目录、本书记录与存储分析

- TXT/Markdown 阅读器在同一目录面板切换全书目录与本章离线摘录。跳到本章开头会停止当前滚动，不重新加载正文；保留原搜索、章节规则和进度结构。
- 「更多 → 本书阅读记录」统一访问标注、笔记、书签、本地书评与导入书评。导入冲突仍保留原书评，不迁移数据；编辑书评沿用书籍详情。
- 本机导入的扫描选项提供只读存储分析，复用当前授权扫描的数据，显示已知大小、空文件和未知大小计数，以及至多十个最大的非空文件。

## 2026-12-02 书架与阅读记录原型落地

- 新增可直接点选的格式筛选；书名、作者、格式和标签搜索在分组内收窄到当前分组及其下级。分组展示至多四个本地书名首字预览，复用现有重命名、批量编辑和解散流程。
- 扩展页新增「从书架发现」，使用本地书架及真实阅读进度；保留已有扩展入口与四个一级导航。
- 阅读记录的近 84 日热力图可点选日期，也可逐日切换；显示真实时长，保留统计导出和排行。

## 2026-12-02 EPUB 和 PDF 排版

- EPUB 高级排版独立选择行距、段距和左右页边距；默认不覆盖原有行距和段距。横向分页的列宽和间隙同步调整，重排复用现有阅读锚点。
- PDF 新增整页适配，按裁边后位图比例同时约束宽、高，切回时恢复原缩放档。缩放键和双指缩放返回宽度／缩放模式。两种格式均不改原文件或数据库。

## 2026-12-02 EPUB 本章离线提纲

- EPUB 目录新增「本章提纲」，在当前已渲染章节中限量提取原文，复用 TXT/Markdown 的离线摘录规则。没有可摘取内容时单独提示。
- 关闭提纲不移动阅读位置；「跳到本章开头」复用本地翻页控制，不重新加载章节，并更新阅读进度。原目录搜索和当前章定位保留，不修改原书或数据库。

## 2026-12-02 书架文件夹封面网格

- 文件夹和单本书共用网格列宽及封面比例；文件夹显示四格缩略图、分组名称和本层数量，缺图显示书名，缺书的格子留空。文件夹缩略图独立限额，不占单本封面额度。
- 保留列表、面包屑、排序与现有分组操作；未新增拖拽、同步或数据库变动。

## 2026-12-02 小说阅读仿真翻页

- TXT / Markdown 左右分页新增「仿真翻页」。点按或滑动完成翻页后，从对应边缘卷动旧页，显示纸背和阴影并露出新页。保留旧动画选项及默认设置。
- 只截取当前可见页面，限制快照大小，快速反向翻页会替换旧动画；墨水屏、系统关闭动画或无法截取页面时直接显示新页。阅读进度和原书文件不变。

## 2026-12-02 书库工具与筛选

- 书库搜索显示本地范围；新增现有用户标签筛选，与关键词和格式条件叠加。默认按最近阅读排序，保留用户已保存的排序方式。
- 工具菜单直达阅读统计、想法和扫描大文件。扫描只读取已授权目录；网格封面读取失败时保留书名和格式。未变更数据库。

## 2026-12-02 本地音频播放列表导入

- 「媒体 → 音频 → 队列」可导入 UTF-8 M3U/M3U8。选择清单所在的本地文件夹，预览可加入、缺失、跳过数量后确认。只解析授权目录下的相对音频路径；拒绝 HLS，不自动联网。
- 按清单顺序追加并保留重复曲目，不主动播放或切歌。沿用现有队列存储，不修改原文件。

## 2026-12-02 本地播放队列点播

- 借鉴 Museeks 的简洁队列层级：当前曲目高亮，其余曲目按位置直接点播；打开时滚到当前行附近。M3U 导入入口固定在曲目列表上方。
- 点播与前后切歌共用切换逻辑，不改队列顺序、导入行为和存储格式。MuMu 实测点选后索引持久化；两轮核心测试各 106 项通过。

## 2026-12-02 统一阅读记录面板

- TXT/Markdown 阅读器将「书签、标注与笔记」和「书评」放进同一面板。标注保留筛选、锚点、导入导出；书评同页区分本地与导入，显示分享者，沿用现有编辑入口。
- 复用书评导入和存储规则，不迁移数据。MuMu 通过原生阅读与 52 项批量导入回归，包括同书书评冲突和旧数据库升级。

## 2026-12-02 本地漫画、媒体与文件

- 漫画跳页可拖动滑杆或输入页码，确认后才跳转，取消保持原页。
- 本地文件支持不区分大小写的当前目录文件名筛选；受支持的视频在应用内播放，返回后保留筛选。
- 本地音频就绪后提供前进、后退各 10 秒，停止后释放播放器。不新增文件权限，不改动原始文件或数据库。

## 2026-12-02 视频观看页

- 参考 mpv 的画面优先设计：画面置顶，媒体名称和状态排列在画面下方，音轨、字幕及来源操作保留在独立设置区。
- 默认等比显示完整画面；可等比填满并裁切超出边缘。切换仅调整现有播放器的显示比例，不重建播放会话或修改文件，无新增依赖。

## 2026-12-02 外接字幕续播位置

- 更换外接字幕需要重新准备媒体。视频从当前时间点重新准备并保持暂停，不再跳回片头或自动播放；取消选择不修改字幕或时间点。

## 2026-12-02 EPUB 音量键翻页

- EPUB「排版设置 → 高级排版」新增默认关闭的「音量键翻页」。音量减向前、音量加向后；横向分页翻一页，连续模式在当前章内滚动。阅读窗口未聚焦或正在选择文字时不接管按键。

## 2026-12-02 原版 EPUB 全书搜索

- 在原版 EPUB 内查找正文，结果显示章名和上下文；点击结果通过现有结构锚点定位，不切到纯文字模式。后台逐章扫描，最多 100 条或 8 Mi 字符，关闭停止继续扫描。

## 2026-12-02 原版 EPUB 本书书签

- 阅读菜单新增「添加书签」「本书书签」。每本最多 100 条，可返回保存位置或删除；优先使用正文锚点，同模式下可回退到保存时的页码或滚动位置。
- 书签使用独立的本地书籍键并纳入现有整库备份；恢复时保留目标已有书签列表，不合并两个列表。不修改书籍文件或数据库结构。

## 2026-12-02 EPUB 重排后书签定位

- EPUB 横向恢复区分正文锚点解析出的目标页与首次实际滚到的页。需要重试时使用重排后的目标，不用保存时的旧页码覆盖已定位的正文。保留无可用锚点时的原有回退。

## PDF 页码书签

- 页码弹窗新增「书签」入口；可保存实际渲染的当前页，按页码排列、跳转或删除。同页不重复，每本最多 100 条。
- 页码书签独立于 EPUB/TXT 阅读记录并纳入整库备份；迁移不改数据库结构和原 PDF 文件。

## PDF 文字查找预览

- PDF 阅读器在版式按钮旁新增「查找文字」。Android 15 及以上使用系统接口离线查找文字层，按页显示命中结果，点击跳页；关闭扫描不改变当前页。
- 单次最多扫描前 2000 页、显示前 100 个命中页，达到限制标记为部分结果。旧系统保留页码和书签跳转，不引入新依赖，不支持扫描图片识别。

## MOBI 系列文件夹批量导入

- 扫描和单文件入口共用 MOBI 扩展名与专用 MIME 判定；授权目录支持 `.mobi`、`.prc`、`.azw`、`.azw3` 候选，排除 `.azw4`。扫描页可筛选 MOBI，默认勾选设置沿用现有规则。
- 保持原地引用、大小上限和内容去重策略；不更改数据库、阅读记录、正文解析或目录层级。小米 Android 17 验证新增 1 本、已存在 8 本、失败 0，新书正文可读；批量回归 52 项通过。

## 按借鉴方案全面优化多页 UI（漫画显示适配、扩展条件说明、缓存占用与清理）

- `ComicActivity.showReadingMethodDialog` 将「阅读方式」升级为正交三维度（阅读方向 / 页面布局 / 显示适配 `ScaleType` 五档：适屏居中、铺满裁切、拉伸填满、顶对齐、底对齐），偏好持久化至 `comic_scale_type` 并同步应用到单页与双页视图。
- `ExtensionScreen.render` 新增 `showSourceAndAiPlaceholders`，在「扩展」页尾部以只读条件说明呈现「来源」与「AI 能力」分区，零可点假入口、不触发联网或上传正文。
- `MainActivity.about` 在「我的 → 文件与任务」新增「缓存占用与清理」真入口，异步统计 `getCacheDir()` 真实占用（漫画解压缓存 / 封面与缩略缓存 / 其他临时缓存），确认后安全清理并回报实际释放字节数，不触碰本地书籍原件与数据库。

## 书库书架 UI 升级 v2（悬浮底栏、阅读状态筛选、书脊封面与分组预览浮窗）

- `MainActivity.shell` 将窄屏底部导航升级为带细描边与轻投影的悬浮胶囊底栏（`28dp` 圆角），保留四个主目的地、选中态与无障碍语义。
- `MainActivity.renderShelf` 在顶部筛选条新增可切换的阅读状态胶囊（`正在读` / `未开始` / `已读完`），按本地阅读进度实时过滤，支持 `onSaveInstanceState` 恢复与一键清除筛选。
- `MainActivity.addBookTile` 为无图布面封面增加左侧细书脊高光条与顶部居中格式标（`EPUB`/`PDF`/`MOBI`/`TXT`）；`showFolderActions` 将文件夹长按管理弹窗升级为圆角分组预览浮窗，展示分组内书籍封面缩略与阅读进度，支持直达阅读、重命名、解散与批量编辑。

- `mobi_bridge.c` 接入 `nativeToc` JNI 导出并重编双 ABI（`arm64-v8a`、`armeabi-v7a`）16 KB 页对齐 `libopenleafmobi.so`；`MobiChapters.splitWithToc` 在不改动既有分章正文与 `chapter:N` 坐标的前提下，把原生第 0 段 NCX 目录坐标投影到切分后的 `(chapterIndex, charOffset)`。
- `MobiNative.Bridge`、`BookParser`、`MobiChapterIndexer` 与 `LazyChapterBook` 透传只读目录列表；`ReaderActivity.contents()` 在原书目录非空时展示层级缩进、关键词检索、「定位当前章」与按字符偏移精准跳转；无 NCX 的 MOBI 及 TXT/MD 沿用既有目录行为，不改动数据库与旧书阅读进度。

## 书库书架界面 UI 升级

- `Ui.java` 新增低饱和经典书封织布色板 `bookclothColor`（搭配象牙白字 `BOOKCLOTH_INK`）与细描边圆角卡片 `borderedCard`。
- `MainActivity.java` 将书库顶部重构为单行胶囊指令栏（动态「在 N 本书中搜索…」+ 内嵌 `＋` 导入与 `☐` 批量选择 + 右侧 `⋯` 书库操作菜单与 `☰/▦` 视图切换），收紧续读卡高度并加入织布缩略封，为首屏释放 3 整行书架空间。
- 文件夹视图升级为大字级极简面包屑（`全部 › 文件夹 › …`）、白底细描边 2×2 四封面拼贴卡，以及网格末尾「`＋` 新建文件夹」快捷卡；格式筛选升级为轻量圆角胶囊；不改动数据库、阅读进度或既有筛选逻辑。

## 2026-12-04 OpenLeaf 0.70.0：阅读稳定性、原书图文样式与导入兼容

级别：L3。版本：0.70.0 / versionCode 82。
规格：保持既有阅读与用户样式能力，完成全屏稳定、完整行、菜单、目录快拖、图文 EPUB、导入兼容及有界资源缓存。
范围：ReaderActivity、ReaderPagingScroll、EpubActivity、EpubPageLayout、Ui、SystemBars、TocFastScroller、FolderImportActivity、BookParser、TextEncoding、TextChapterIndexer、EpubStyles，以及相关资源、测试和 validation 文档。
数据与回滚：未迁移用户数据库；测试使用独立 localreaderqa 包名与自建夹具。保留旧 APK/源码归档及 BookParser 修改前备份，不删除原书或旧交付。
方案：固定阅读几何与覆盖式工具栏；按章节引用清洗原书 CSS、图片与普通字体；保持 CFI 锚点；在现有引擎中增加每书有界资源缓存。Cmbok、多看与固定版本 GitHub 研究说明随源码保存。

验收：
- [x] 相关 18 个 JVM 套件通过，长行边界在 32 MiB 堆内通过；缓存 41 项契约通过。回放：`bash validation/run-import-compat-tests.sh`。
- [x] 小米 74e7d510 最终 8 项 instrumentation 通过：原书样式、目录组件、实际目录入口、EPUB、TXT 视口、原生输入、导入导航、批量导入。
- [x] 全屏固定几何；14/20/32/40sp × 滚动/分页完整行像素检查通过；更多菜单实测 11/13/30ms，字号连续调节与单入口通过。
- [x] EPUB 原创夹具的暖纸、背景、边框、图片叠放、真实字体、选择、预览、原书样式开关、用户 CSS、墨水屏与重开通过。分页索引 11/总数 28 经样式往返保持 11；实际翻到 12 后保持 12；末页索引 27 的失败翻页及样式往返保持 27。
- [x] 实际曾失败的 20 本私有书：19 接受；1 本因缺少 chapter33、chapter193、chapter207、chapter593、chapter595、chapter654 六个真实正文文件明确拒绝。私有内容与文件清单不随包分发。
- [x] 普通 APK 离线构建、v2 签名验证通过；普通包使用 Android Debug 证书，未声称可覆盖其他签名的既有安装。
- [x] 补验按用户重新连接真机的要求完成：原书样式、万章目录组件与 TXT/EPUB 实际目录入口再次通过，取回 13 张截图并目视核对。MuMu 已安装并启动，instrumentation 因官方 shell 的 ART 链接环境缺少 libnativeloader.so 未执行；模拟器验收已由真机补验取代，不记作模拟器通过。
- [x] 源码归档的独立副本验收通过：692 个成员及本地依赖逐项哈希一致，解压至干净目录离线普通构建成功（34.375s）。最终交付归档以该成员清单为基准再核对，仅允许本台账与交付记录两份文档更新；完整性与产物 SHA-256 记录随交付保存。

独立审查：已完成阅读/导入/目录/样式/缓存分项审查。样式审查发现的图片预览包装破坏结构选择器、link/style 媒体条件丢失两项 P2 已修复并复核；保留直接 img、相同 data-cfi 和条件样式。缓存复核覆盖资源验证、大小预算、防御副本、LRU 顺序及关闭释放。
结果：手机与相关 JVM 验收已通过。缓存桌面重复资源读取热态 ZIP 展开 600→0，中位 545.455→19.389ms；该数字不代表 Android 帧率、冷启动或整书打开速度。
已知边界：参考原 EPUB 不在样本中，使用原创可比图文夹具，不作逐像素复原结论；多看私有扩展、复杂固定版式、SVG/MathML、媒体覆盖、字体解混淆及 MOBI 目录快拖端到端未实测。MuMu instrumentation 的环境故障已记录，按用户要求由真机完成最终补验。
结论：通过（本轮约定的功能、核心测试、真机补验与独立源码构建完成；未实测能力按上述边界保留）。

## 2026-12-04 · 0.71.0 音频生命周期与频谱优化

目标：基于已学习项目和 GitHub 固定版本机制，完成可验证的下一轮优化，交付安装包与可构建源码。参考 XY-Music-Mobile 固定提交 52d9662aae8ad03a49eb15b2cf074ebdbe66e46e 的可见性订阅与陈旧样本清零机制，独立实现 Java 逻辑；研究、三种方案和后续优先级见 [优化方案](../validation/optimization-plan-071.md)。

实现：
- 页面可见且实际播放时才安排 UI 回调；可见频谱 100ms、普通播放 1000ms。离开页面停止 UI 与采样，后台播放保留。
- 频谱使用预分配 2048 样本暂存区、按块发布和代次失效；FFT 留在消费者线程，样本达到 250ms 清零，暂停、seek、切歌及 flush/reset 清除旧数据。
- 听音统计独立于 UI，隐藏播放继续累计，暂停与缓冲排除；路径绑定原曲，超过 300 秒按块结算并保留余数，不写文字阅读时长。
- 分钟睡眠截止独立于可见性与暂停；准备/缓冲期间的媒体暂停、永久失焦和耳机拔出取消播放意图，首次 READY 不重启已取消的播放；有效临时失焦可恢复。
- 同一 Activity 内的统计段水位跨播放器重建保持单调，修复同 URI 快速重播时同毫秒事件键碰撞。

验收：
- [x] 音频 JVM 回放两轮，每轮频谱 10、DSP 9、EQ 6 项，共 50 项检查通过。
- [x] 临时 JVM Android/Media3 桩环境中，128 个 PCM16/float 配置、1920 个输入块逐字节对照一致；该结果不代替设备解码。
- [x] 小米 74e7d510 最终音频回归通过：90 秒自建 WAV 实际处理 70560 帧；隐藏 1801ms 播放和听音继续，UI/采样停止；暂停 1800ms 排除，seek 与三次真实 stop/start 保持单回调链。
- [x] 实际统计库归属及分块通过：注入 361234ms 标记后旧曲 361 秒、新曲实际 3 秒；三次同 URI 重建增加 9 秒和 3 条事件。分钟截止、五组真实 BUFFERING/首次 READY 场景通过；媒体暂停走 framework MediaController，焦点与拔耳机通过回调模拟。
- [x] 独立审查发现两项 P2 已修复并复核关闭；修复后重新构建并完成上述真机回归。
- [x] 最终普通构建、包名 org.openleaf.reader、版本 0.71.0 / 83 与 v2 签名核对通过，证书与本地 0.70 已核对版本一致。
- [x] 源码归档 698 个成员（608 个基线成员与 90 个新增成员）通过 CRC、精确文件名、安全检查与源码/归档/解压三方 SHA-256 核对；干净解压目录离线普通构建 exit 0，BUILD SUCCESSFUL in 45s，37 个任务全部执行。96 个遗漏候选逐内容确认为 CFI 测试生成物。

回滚：保留原 0.70 APK 与源码归档，音频三个原文件的修改前副本保存在工作区备份中。
已知边界：未测整机电量、长期 CPU 占用或 Android 帧率；长计时、睡眠截止和水位边界使用注入标记/加速时间；段标记单调性限同一 Activity，不宣称跨进程/重启全局唯一。本轮未修改 EPUB，后续先验证迟到字体是否造成可复现的 CFI/页数问题，再决定是否改变布局收尾。
结论：功能、核心、真机与源码独立构建验收通过。最终封存仅更新本轮交付记录与本节验收记录，其余 696 个成员逐项保持已验证版本。独立构建与交付 APK 的哈希不同，已记录 D8 校验元数据差异；不宣称逐字节可重现。


## 2026-12-07 项目说明与致谢整理
范围：在漫画缓存版基础上更新根目录文本、集中 README 致谢，并移除应用和普通文档中的重复表述。
验收：归档清单、文件校验和、原有第三方版权文本及隔离调试构建均单独核对。

## 2026-12-07 OpenLeaf 0.71.0 原生 UI：首批书库与导航
级别：L3。
规格：采用九份设计参考中对操作分层、可读性最有用的模式；保留真实原生回调和内部路由。
排除：首批不迁移二级职责、不触碰阅读器、数据库或权限，也不移植网页演示组件。
范围：MainActivity 书库命令区、可见导航与扩展二级回退；NavRouter 可见集合及两层回归测试。
拷问：搜索、批量、导入和视图沿用既有状态；不迁移数据；用户焦点与选择条件应随既有流程保留；回滚归档为 openleaf-0.71.0-allpatch-optimized-20261207.zip。
方案：2026-12-07 已发 A 纸感双行（推荐）/ B 宽时紧凑，窄和大字允许折行；首批先测路由，再实现工具栏，最后比对每个动作。布局选择未收到，书库工具布局保持不变。与 A/B 无关且交接规范明确指定的四项主导航、扩展选中和返回已先在工作副本接入。
验收：
- [ ] `bash validation/run-import-compat-tests.sh`：四项可见顺序独立于内部五项，历史数字/命名及扩展选择保持兼容。
- [ ] `adb shell am instrument -w org.openleaf.reader.localreaderqa.test/org.openleaf.reader.QingjianNavInstrumentation`：实测主导航和书库搜索/清空/多选/导入/切换、窄屏和 200% 字号；设备实际包名以隔离构建清单为准。
- [ ] 交付 ZIP 候选动作重扫、独立审查、解包 Gradle 构建及原生截图；异常与未覆盖逐项记录。
审查：已做两份改前独立调查；改后审查尚未执行。
结果：九份设计稿取舍、改前按钮对账已完成；导入与阅读基线 28/28；独立导航回归从基线 7 项增至 8 项，全部通过。改后的首批完整构建、原生验证和截图尚未完成。
结论：以上为首批改前记录，三批实施和验收见下。

## 2026-12-07 OpenLeaf 0.71.0 原生 UI：三批集成

- 按交接顺序完成书库与四项主导航、探索／媒体／我的、按格式的阅读设置；书库采用纸感双行。旧路由、查询、导入、批量状态和视图偏好继续复用。
- 探索处理所选来源搜索、来源管理、OPDS 和 HTTPS；媒体单独管理设备视频入口、下载视频和其他原有本机媒体；我的可进入扩展与 AI 和集中阅读设置。
- TXT / MD、图文 EPUB 提供真实主题卡和详情；PDF／漫画保留各自适用工具。朗读语速使用原服务状态，空闲更改不启动朗读。
- 完整安卓测试包编译不再排除旧排版测试：测试已改为观察实际扩展包 Activity。在隔离真机上检查四项导航、搜索、清除、批量、换视图、导入、来源参数、本机视频取消、主题及空闲语速；并人工核对亮度 → 暖纸 → 详情 → 原面板。无障碍读屏、320dp、宽屏、墨水屏及全部格式和活跃会话的专项不能由本轮覆盖替代。

## 2026-12-07 OpenLeaf 0.71.0 UI 续做：布局边界与阅读设置
级别：L3；规格：保留已确认的 A 版纸感双排和真实回调，不限定 UI 技术栈；不改数据库与权限，不以示意控件冒充已实现能力。
范围：以 `openleaf-0.71.0-allpatch-native-ui-20261207.zip` 为回滚点，补齐布局边界、阅读设置和可重复验收。
验收：
- [ ] 构建归档主包与隔离测试包；保留旧 ZIP，校验 CRC 和 SHA-256 清单。
- [ ] 隔离测试覆盖正常竖屏、320dp 等效宽度与 200% 字号、真实横屏侧栏，检查触控和无障碍节点。
- [ ] 核对全局与单书字体、点击区判定、分格式分页工具的实际回调。
结果：320dp 等效窗口为 320×695dp，200% 字号初次设备验证 9 项通过；869×400dp 横屏初次发现「我的」触控区裁切，精简侧栏品牌区后以 200% 字号复验 9 项通过（含无障碍节点语义）。最终归档版本及其他阅读路径另行复验。


### 2026-12-07 UI 续做终验补充

- [x] 干净工作副本构建隔离主包与完整测试包；JVM 导入/阅读回归 28/28。
- [x] 真机 74e7d510 隔离包完成三种视口：默认竖屏 11/11、320×695dp 11/11、869×400dp + 200% 字号 11/11；导航语义、触控尺寸、书库搜索/清除/批量/导入/换视图、主题卡和朗读状态均有实际断言。审查修复后的最终干净构建再次通过三种视口，各 11/11。
- [x] 字体全集的真实文件选择、TXT/MD 点击区域、PDF 阅读器已有工具按钮与全局阅读设置使用真实现有回调，不以占位控件冒充能力。
- 外部前台启动脚本因 Android 前台租约不能从 instrumentation 内 `am start`；终验使用 `OPENLEAF_QA_READY_FOR_LAUNCH` 握手后由外部 ADB 串行启动，原始日志保留在 `tmp-build/openleaf-ui-nav-device-*-direct.log`。
- 独立审查后修正：书内「阅读设置 → 排版」此前走快捷排版，隐藏了新增的全局字体入口；ReaderActivity 快捷排版与 EpubActivity 高级排版现各有「全局正文字体」真实入口，ReaderSettingsUi.showTypography 改为包内可见并补当前字体不可用提示，点击区域图例移除会偏离真实阈值的外边距。
- 未覆盖：TalkBack 完整朗读流程、电子墨水屏硬件、所有非 TXT/MD 格式的完整设置分支和深层二级页面；这些能力没有因本轮改动被声称已验证。

## 2026-12-08 OpenLeaf 0.71.0 RN 外壳 + Kotlin 桥接落地｜L3
级别：L3（多文件、外部交付包）。
规格：`react-native` 0.81.5 + Kotlin 2.2.10，RN 负责书架/探索/媒体/我的四页与设置；全屏阅读仍走原生 Activity；薄桥接只暴露书架读取、导入、阅读入口、设置，单一真源沿用原生 BookStore/SharedPreferences，不复制数据库。
排除：不迁移原生阅读器、数据库、权限与历史包名；不移植设计包网页组件为原生视图；不发布正式签名包。
范围：`app/build.gradle`、`AndroidManifest.xml`、`res/values/styles.xml`、`app/src/main/java/org/openleaf/reader/{OpenLeafApplication,OpenLeafNativeModule,OpenLeafNativePackage,RnShellActivity}.kt` 四个宿主类（因 BookStore/CoverFiles/MediaSourceClient 为包内可见，Kotlin 类必须与原生核心同包，不能放 `.rn` 子包）、`rn-shell/src` 四页与主题、`assets/index.android.bundle`。
拷问：RN AAR 直接依赖不走 RN Gradle 插件源码构建（插件源码 pin AGP 8.11/KGP 2.1.20，升级风险高）；旧 Java 宿主用 `PackageList`、错误主题键与假同步签名，已删除重写；回滚点 `../openleaf-071-venera-work-pre-rn-backup-20261208`。
验收：
- [x] Metro bundle 生成且 `app/src/main/assets/index.android.bundle` 非空（实测 1,004,486 字节，Metro 0.83.8）；`npx tsc --noEmit -p tsconfig.json` 退出 0；`npm test` 2/2 通过。
- [x] Gradle `:app:assembleDebug` 成功，产物 `app/build/outputs/apk/debug/app-debug.apk` 存在且体积远大于基线 9017572 字节（包含 RN AAR）。
- [x] 真机 74e7d510 安装并启动 `.RnShellActivity` 无 FATAL：四页渲染正常；主题「夜读」切换后 `shared_prefs/reader.xml` 写入 `themeFollowSystem=false`、`theme=2`、`openleaf_rn_theme=night`（设计主题与原生明度轴解耦，四档往返验证）；书架 `getShelf('')` 读出原生书「从一页开始」（TXT）；点书卡跳入原生 `.ReaderActivity`；Mine/Media/Explore 的 Panel 已接 `openNative` 白名单，真机验证 Ideas/Stats/Organize/Backup 跳入对应 Activity。来源缓存漫画：原生入库/封面 4 项 JVM 测试通过 + 全部 28 项导入回归通过；设备端受 HTTPS 源不可达所限，未做端到端网络拉取，但桥接表单校验与错误提示已在真机验证。
- [x] 交付 `deliverables/openleaf-0.71.0-allpatch-rn-kotlin-20261208.zip`（808 条目，5 改 20 增，CRC 与 SHA-256 清单自校验通过）；独立审查 2 阻断 + 5 严重均已修复并复核通过；JVM 导入回归 28/28；`tsc` 0、`npm test` 2/2、高版本 APK `BUILD SUCCESSFUL` 并真机复装无 FATAL。
方案：棕地 RN 外壳做 MAIN/LAUNCHER，保留 MainActivity 的 VIEW/SEND 入口；桥接方法同步返回值、导入异步 Promise；后续按真机结果修边角。
审查：独立审查发现 2 阻断 + 5 严重，已全部修复；`rn-reviewer` 二次复核结论为通过，无遗留阻断；建议级项（openReader 单次同步 SQLite、原生主题回写 RN、grip/motion 持久化、行距 tier 对齐、异步 Promise 边缘竞态）不影响交付。
结果：已完成真机构建、启动与核心路径验证；交付新 ZIP 与 SHA-256 清单，审查通过。

## 2026-12-08 OpenLeaf 0.71.0 RN 外壳：九份设计包功能并集改版｜L3
级别：L3（多文件、外部交付包）。
规格：九个 UI 设计包逐包分析（视觉语言／页面结构／真实 vs mock 交互）与原生 25 Activity 全盘点交叉核对；RN 四页呈现「源码已有」的全部功能入口，视觉取九包并集（深墨绿＋琥珀／朱砂、纸底、宋体标题、书脊阴影、格式角标、进度条、迷你续播条、我的功能搜索与二级分组、格式能力矩阵）；阅读核心仍走原生 Activity，不以假控件冒充能力。
排除：不把设计包的 mock 数据/假 Toast 当真实能力；不改数据库、权限、历史包名；不移植网页组件为原生视图；不发布正式签名包。
范围：`rn-shell/src/{App.tsx,theme.tsx,native.ts,components/Chrome.tsx,screens/*.tsx,specs/OpenLeafNativeModule.ts,__tests__/smoke.test.cjs}`、`app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt`、`assets/index.android.bundle`。
拷问：桥接只加白名单和参数透传，不暴露任意类名；需要 bookId/url/action 的入口必须先扩参；设置读写仍以原生 TypographyIntent/SharedPreferences 为真源；回滚点 `../openleaf-071-venera-work-pre-ui9-20261208`（588M，已建）。
验收：
- [x] `npx tsc --noEmit -p tsconfig.json` 退出 0；`npm test` 6/6 通过；smoke 覆盖 23 个 native screen 白名单一一对应、视频 factory 分流、organize bookIds、grip/motion 持久化、file:// 假提示移除。
- [x] Gradle `:app:assembleDebug` 成功（APK 105,644,737 B）；真机 74e7d510 安装启动无 FATAL；四页渲染通过；逐项验证跳转：本地音乐库→LocalMusicLibraryActivity、播放本机视频→系统视频选择器、已下载视频→MediaSourceActivity、阅读统计→StatsActivity、整理书库→OrganizeBooksActivity、备份与恢复→BackupActivity、任务中心→JobsActivity、本地文件→LocalFilesActivity、书源→LegadoActivity、OPDS→CatalogActivity、扩展包→ExtensionPackActivity。
- [x] JVM 导入/漫画回归 28/28；Android 单测 25/25；独立审查 2 严重 + 4 警告修复完成并二次抽验通过；交付 ZIP `deliverables/openleaf-0.71.0-allpatch-ui9-20261208.zip`（809 条目，11 改 1 增，约 10.0 MB）testzip + SHA256SUMS 自校验通过；ZIP 文件 SHA-256 见交付说明（不写入归档内的台账，避免哈希自指）。
方案：先扩桥参数与白名单，再重做四页 UI，最后打包、编译、真机联调与归档。
审查：改后独立审查完成（2 严重死路入口/视频分流 + 4 警告 grip/motion、漫画假字段、标题校验时序、setSetting 副作用均已修复）；二次真机抽验通过。
结果：完成，已交付。真机 caveats：设备无法访问 HTTPS 书源，未做端到端网络漫画拉取（JVM 4 套漫画 import/cover 套件覆盖）；复用上一版 caveats（原生主题变更不回写 RN 主题、grip/motion 为新持久化键、行距步进与原生 tier 存在显示偏移）。

## 2026-12-08 OpenLeaf 0.71.0 素笺深化：视觉对齐＋RN 内直接交互＋原生 chrome 统一｜L3
级别：L3（多文件、新增原生桥接口、外部交付包）。
规格：用户选 1+2+3，并指定以 `UI/digital-library-app-ui.zip`（素笺）为基准。(1) RN 四页按素笺令牌（纸底 #F7F5F0、墨绿 #24594E、暖棕 #B86A3B、衬线标题、书影三层阴影、书脊明暗条、格式角标）重做；(2) RN 内直接完成收藏、标签增删、新建分组、归入/移出分组、多选批量、排序与状态/分组/收藏/格式/标签筛选、书籍详情抽屉、跨页迷你播放条、朗读控制（播放/暂停/上下句/上下章/语速/定时）、「我的」功能搜索；(3) 原生 UiTokens A 方向与 Ui 常量、styles.xml 换素笺配色与衬线标题，阅读正文纸色（ThemePalette 0..3）不变。
排除：不改数据库 schema、权限、包名；不把音频播放器状态伪装为可控（仅续播点）；不移植网页组件。
范围：`rn-shell/src/{App.tsx,theme.tsx,native.ts,library.ts,components/{Chrome,BookCover,MiniPlayer}.tsx,screens/*.tsx,specs/OpenLeafNativeModule.ts}`、`OpenLeafNativeModule.kt`（getLibrary/setFavorite/addTag/removeTag/createFolder/organizeBooks/unfileBooks/getPlayback/ttsCommand/setTtsSpeed/setTtsSleep/playBookTts）、`BookStore.java`（allBookFolders）、`BookMetadataStore.java`（setFavorite 单字段更新）、`core/UiTokens.java`、`Ui.java`、若干 Activity chrome 色、`styles.xml`、`core-tests/{UiTokensTest,ThemePaletteTest}.java`、bundle。
拷问：写操作全部委托 BookStore/BookMetadataStore 既有事务与校验；收藏不得经 save 整本重写（会与标签并发冲突）；回滚点 `../openleaf-071-venera-work-pre-sujian-20261208`（588M）。
验收：
- [x] tsc（含 --noUnusedLocals）退出 0；npm test 6/6；UiTokensTest 11/11、ThemePaletteTest 10/10；JVM 导入/漫画回归 28/28。
- [x] Gradle `:app:assembleDebug` 成功；真机 74e7d510 安装启动无 FATAL；书库详情抽屉、收藏、标签增删、新建分组、多选批量归入、返回键关抽屉；媒体页朗读开始、语速、定时 30 分选中高亮、关闭后不显示「睡眠：关」、迷你条暂停/停止；功能搜索 opds→CatalogActivity；书卡→ReaderActivity。DB 实查：加标签后切换收藏，`book_tags` 中 `s1tag` 保留，`favorite` 正确。
- [x] 独立审查（sujian-reviewer2）0 阻断 / 2 严重 / 9 警告：S1 收藏整本重写→新增 `BookMetadataStore.setFavorite`；S2 书库音视频区块恒空→删除；警告 idList 移入线程池且只收字符串、reload 请求序号、播放状态单一 Provider 与延时刷新清理、写操作串行 busy、详情抽屉 key=书 ID、在读口径统一 `readStatus`、sleepOn 标志与定时选中态、音频续播标题先解码——均已修复并复验。
方案：令牌与组件库→桥接→四页→原生 chrome（子代理）→构建真机→审查修复→打包。
审查：改后独立审查完成，修复后真机复验通过。
结果：完成，已交付。caveats：无法看图，方向 1 以令牌数值与 UI 结构核对而非像素截图比对；音频播放器状态只读续播点；openReader 仍同步查库（范围外，建议后续异步）。

## 2026-12-08 OpenLeaf 0.71.0 素笺设计稿对齐＋ABI 分包正式签名包｜L3
级别：L3（多文件、外部交付包、签名 APK）。
规格：用户反馈「这也差太多了吧」并要求按 `UI/digital-library-app-ui.zip`（素笺）设计稿重做 RN 四页；随后要求「abi分包，裹正式有签名的release包」。以设计稿源码 `tmp-build/ui9/digital-library-app-ui/src/{components,App.tsx,index.css}` 为基准：书库 PageHeader＋白卡工具区＋最近阅读大卡＋我的藏书分段/格式下拉＋两列书卡/文件夹卡；探索频道胶囊＋来源卡/空态＋可折叠导入表单；媒体续播大卡＋本地音频资料库＋更多媒体；我的功能搜索＋三统计卡＋分组列表带真实数值。全部图标换为 lucide-static 1.89.0 字体（ISC），与设计稿同源。
排除：不改数据库 schema、权限、包名；不把 mock 数据当真实能力；音频播放器状态仍只展示真实续播点；正式签名沿用已有 beta 自签名密钥（非 Play 上架密钥）。
范围：`rn-shell/src/{App.tsx,theme.tsx,native.ts,library.ts,components/{Chrome,Icon,BookCover,MiniPlayer}.tsx,screens/*.tsx,specs/OpenLeafNativeModule.ts}`、`OpenLeafNativeModule.kt`（getOverview/playLocalMusic）、`BookStore.java`（open-with 暂存路径 canonical 化）、`styles.xml`（windowOptOutEdgeToEdgeEnforcement 修状态栏重叠）、`app/build.gradle`（splits.abi；debug 仅 -PlocalReaderQa 单包）、`app/release-beta.jks`、`app/src/main/assets/fonts/lucide.ttf`、`THIRD_PARTY_LICENSES/lucide-ISC.txt`、`THIRD_PARTY_NOTICES.md`、bundle。
拷问：统计与来源数全部来自真实 getOverview；音频无总时长接口，不画假进度条；ABI 分包后 QA 单包仍可用 `-PlocalReaderQa`；签名密钥口令硬编码为历史 beta 做法，独立审查已列为发布警告，本机侧载可接受、上架前必须外置。
验收：
- [x] tsc（含 --noUnusedLocals）退出 0；npm test 6/6。
- [x] Gradle `:app:assembleDebug`（-PlocalReaderQa）成功并在 MuMu 127.0.0.1:16384 与真机 74e7d510 安装启动；四页 UI 树逐页核对；顺带修复「打开方式导入」路径别名导致的 `暂存文件不在应用下载目录内或不可用`，MuMu 成功导入 4 本书。
- [x] Gradle `:app:assembleRelease` 成功，产出 4 个 ABI 分包（arm64-v8a 20,787,648 B；armeabi-v7a 17,510,473 B；x86 21,534,584 B；x86_64 20,950,110 B），apksigner 四包 v2 校验通过；arm64 包装到真机 74e7d510，`org.openleaf.reader` 签名版本 2，启动四页无 FATAL。
- [x] 独立审查（final-reviewer）结论「通过，无阻断/严重」，2 警告：beta 密钥口令入库、ABI 版本码未分 ABI（侧载 beta 可接受）；2 建议：睡眠定时器回填选择态、ReadingStatsStore 生命周期。
方案：先加图标字体/PageHeader/getOverview 桥，再由子代理重做四页，主代理收尾 MiniPlayer 与原生编译，MuMu/真机双端验证，最后 ABI 分包签名与审查归档。
审查：final-reviewer 通过；签名与分包警告记录在案，不影响本机侧载交付。
结果：完成，已交付。源码包 `deliverables/openleaf-0.71.0-allpatch-sujian-design-20261208.zip`（816 条目）；签名包合集 `deliverables/openleaf-0.71.0-sujian-design-release-abi-20261208.zip`（4 个 ABI APK + 源码包 + 说明）。两包 SHA-256 见交付说明（不写入归档台账，避免哈希自指）。caveats：本会话读图工具只返回元数据，无法做像素级截图比对，视觉核对以设计稿源码和 UI 树为准；Play 上架前需外置签名口令并按 ABI 分配 versionCode。

## 2026-12-08 阅读器完整设置误跳旧书库修复｜L3
规格：我的页「阅读器完整设置」与「更多阅读设置」直接在当前 RN Activity 打开设置；关闭返回原来的我的页；段距、页边距、字距、简繁、翻页和亮度可设置并持久化。不跳旧版书库、不改数据库结构。
范围：OpenLeafNativeModule.kt、ReaderSettingsUi.java、rn-shell/src/theme.tsx、rn-shell/__tests__/smoke.test.cjs、JS bundle。
回滚：deliverables/openleaf-settings-route-backup-20261208.zip（改前五个源文件）。
根因：openNative 的 "shelf", "settings" -> MainActivity::class.java 将设置当书库入口；旧 smoke 仅验证白名单字符串存在，未验证实际目标。
验收：
- [x] tsc --noUnusedLocals 退出 0；npm test 7/7；Metro bundle 成功。
- [x] 签名 release 构建成功（BUILD SUCCESSFUL in 1m 7s），四个 ABI 逐包 apksigner verify 均退出 0；arm64 已覆盖安装真机 74e7d510，数据保留。
- [x] 真机实际点击两个入口均显示「阅读设置」，topResumedActivity 始终为 RnShellActivity；段距 8→12 后字号 20→22，重开仍为 12/22；已恢复原值 8/20，关闭面板 RN 同步为 20；亮度可进入，返回原「我的」页。空书库不依赖经独立静态审查确认，未单独清空真机数据测试。
- [x] 独立审查 settings-route-review 通过（无阻断/严重），npm test 7/7；后续修复统一归档 CRC 与 SHA256 校验通过。
审查：直达设置不启动 Activity；UI 线程和销毁状态检查存在；关闭事件发送前检查 React 实例，JS 清理监听；TypographyIntent 按最新状态逐字段写入，不覆盖其他选项；不依赖书库非空。
结果：设置路由代码、签名构建和真机主路径完成；最终归档见 deliverables/openleaf-0.71.0-reader-import-fix-source-20261208.zip 与 deliverables/openleaf-0.71.0-reader-import-fix-release-abi-20261208.zip。旧包保留；SHA-256 由 deliverables/openleaf-reader-import-fix-20261208-checksums.json 外部记录。
结论：全过。

## 2026-12-08 阅读翻页四项缺陷最小修复（task-2）
级别：L3（三个阅读相关文件联动；由父代理统一审查、构建与设备验收）。
规格：修复 TXT/MD 自动与音量跨章、现存阅读器全局设置同步、EPUB 滚动章末判定、搜索关闭恢复自动翻页。
排除：不变更存档结构或源码锚点口径；本子任务不操作设备、不运行 Gradle/Metro。
范围：ReaderActivity.java、EpubActivity.java、ReaderSettingsUi.java 必要关闭回调；tmp/pagination-functional-check 隔离验证。
拷问：牵连=恢复布局与自动计时；数据=沿用现有源码锚点；同步=实际值变化才重排，恢复期间延后；回滚=tmp/pagination-functional-check/before-pagination-fix.zip（生产改前3文件和原反例脚本）。
方案：按已复现四项修补入口→方法抽取验证修复及旧反例→14套JVM回归；父代理已授权方案与隔离范围。
验收：
- [x] `PYTHONIOENCODING=utf-8 python tmp/pagination-functional-check/reproduce.py`：四项原始反例仍成立；当前方法抽取修复断言与末章/恢复/选择/重复回调等边界全部PASS。
- [x] `PYTHONIOENCODING=utf-8 python tmp/pagination-functional-check/run_existing.py`：14套既有纯JVM验证全过；最终实现连续两次退出0，TypographyIntent 51/0、TypographyCss 15/0。
- [x] 父代理独立审查：reader-fix-final-review 最终复核两轮 EPUB 时序缺陷均修复，未发现新的确定缺陷；14 套 JVM 回归、四项原反例与加载期三反例由 verify_and_report.py 汇总 exit 0。
- [x] 统一构建与设备主路径：四个 ABI 签名 release 构建与 apksigner 通过；模拟器 1093 spine EPUB 封面→正文、上一页/下一页、1093 章目录、亮度、排版、听书、沉浸式收起/恢复、回书架续读实测通过；真机设置入口与持久化通过。
结果：三源修复完成并冻结；差异、SHA、日志、回放依赖见tmp/pagination-functional-check/REPORT.md与fix.diff。最终归档见 deliverables/openleaf-0.71.0-reader-import-fix-source-20261208.zip 与 deliverables/openleaf-0.71.0-reader-import-fix-release-abi-20261208.zip。
结论：全过（JVM 隔离验证、签名构建、模拟器与真机主路径均通过；未做多设备跨品牌覆盖）。

## 2026-12-08 删除页禁用状态与失败可见性修复（delete-functional-check）
级别：L2（单一删除页交互纠错；不改持久化或删除权限规则）。
规格：0来源/未勾选时明确解释原文件删除不可用，按钮外观与实际enabled一致；仅移出书架继续可用；失败详情始终可见。
排除：不改BookStore、OpenLeafNativeModule、RnShellActivity；不操作真机；不删除现存书籍；不运行Gradle/Metro。
范围：app/src/main/java/org/openleaf/reader/DeleteBookActivity.java；隔离验证tmp/delete-functional-check；library.ts只由import-functional-check编辑。
拷问：牵连=来源勾选与忙碌状态共同刷新按钮；数据=沿用原有worker/数据库逻辑；同步=RN现有AppState返回刷新及协调中的library事件；回滚=tmp/delete-functional-check/before-delete-fix.zip（2个源文件，CRC通过，9731字节）。
验收：
- [x] 隔离JVM执行真实按钮状态方法8态，连续2次通过；旧方法在0来源+错误反例中按预期失败。
- [x] 使用既有Android编译产物和android.jar对DeleteBookActivity单文件javac通过；整体签名release构建成功。
- [x] 新包模拟器自建OLDelete_20261208_1922：取消保留；仅移架RN6→5，外部127B原文件仍在；重新导入授权后未选禁用/勾选启用，确认删除原文件后ls为No such file且RN6→5。0来源浅灰禁用截图已核对；其他导入夹具保留。
结果：完成，未发现RN缓存刷新缺陷，未添加推测性事件修复。来源为空的错误提示优先展示、危险按钮状态与可点击能力一致。证据见tmp/delete-functional-check/{device-result,validation-result}.txt及new-delete-page.png。
结论：全过（指定模拟器主路径和编译/隔离验证）；多来源部分失败、中途取消及配置重建未专门实测。

## 2026-12-08 素笺探索与媒体：Venera 漫画来源｜L3
规格：按素笺设计重做两个页面。在探索内安装可信来源、搜索、查看章节、预览、缓存入库；媒体保留实际播放入口。
排除：不静默安装目录内脚本、不执行外部模块、不让脚本接触设备 API、不把旧 JSON 源转换为脚本源、不默认捆绑在线内容。
范围：探索与媒体 RN 页、薄桥、Venera 来源存储与网络、隔离 JS 引擎、复用原漫画缓存。
拷问：牵连=旧来源与媒体、漫画缓存；数据=源设置单独保存，旧 JSON 包仍可使用；同步=旧目录作为迁移入口、缓存仍由 BookStore 管理；回滚=deliverables/openleaf-pre-venera-js-backup-20261208.zip。
方案：用户选定内置 QuickJS 方案；先接入来源协议与沙箱，再按设计完成页内交互，最后真实设备和签名回归。
验收：
- [x] `npx tsc --noEmit -p tsconfig.json --noUnusedLocals` 与 `npm test`（7/7）；旧导入兼容回归（28/28）；来源网络 JUnit（3/3，两次）。
- [x] QuickJS 四 ABI 编译；x86_64 Android 实跑动态模块拒绝、死循环、异步任务上限及取消，以及来源协议与 Fetch。
- [x] 真机从旧配置读目录并安装授权项，在线搜索、章节目录、首图和媒体交互通过。完整章节入库由 Android 模拟器固定图片夹具验证；真机 MangaDex 整章下载因上游网络超时未完成。
- [x] 四 ABI 签名构建通过；交付脚本强制校验签名、ABI、RN bundle、压缩包 CRC 和 SHA-256 后才发布。
独立审查：已修复 Android 26 集合兼容问题和旧自建 JSON 来源回归；包子漫画空字符串默认值由 JS shim 用空值合并保留。18 秒仅约束解释器，宿主单个 HTTP 请求及其跳转另有 12 秒预算；阻塞 DNS/Java 宿主不属于解释器硬中断范围。
结果：真机从旧配置读取 37 项并安装 MangaDex，页内查询返回 20 条，章节正确分组并可预览首图；媒体视频下载列表与漫画直达已验证。实际站点整章下载有单页超时或连接中断，图片 GET 仅对临时网络错误重试一次。模拟器 `VeneraCacheInstrumentation` 断言两页真实 PNG 顺序、独立封面、重复入库幂等、下载失败不留书库行或暂存。四 ABI `assembleRelease` 成功；未宣称全部来源兼容。
结论：改版、搜索和首图在真机通过；缓存发布在 Android 模拟器通过，真机外站整章下载未完成。

## 2026-12-08 素笺探索与媒体页、Venera 来源兼容｜L3
规格：探索内读取 Venera 目录、逐项授权安装、搜索与翻页、查看目录、预览与按章入库；媒体按设计分音频、视频、听书并连接现有播放能力。
排除：不内置第三方脚本，不将脚本目录当 JSON 搜索接口，不复制整套播放器，不假造在线内容。
范围：ExploreScreen、MediaScreen、原生桥、来源目录/网络/沙箱及既有漫画缓存。
拷问：保留已配置的 JSON、OPDS 与书源；脚本与独立来源状态不读取书库；已入库漫画不随来源删除。回滚：`../deliverables/openleaf-pre-venera-js-backup-20261208.zip`。
方案：已选内置限时 QuickJS。先接入安全宿主、原始漫画缓存，再按素笺实现页内操作，最后完成设备回归和签名。
验收：
- [x] TypeScript 与 7 项 RN 冒烟测试；导入兼容回归 28/28。
- [ ] Android 真机迁移、检索、预览、入库及音频/视频/听书导航，外部站点和可重复测试分别说明。
- [ ] 独立审查、最终构建 `:app:assembleRelease`、四种架构签名和两份归档校验。
结果：原问题真机复现为请求 `index.json/search` 失败。旧配置已可引导打开正确目录；首遍构建成功，真机读出 37 个候选项。独立审查和后续回归进行中。
结论：待验。

## 2026-12-09 书库读取结算、导入懒哈希与书架信息层级｜L3
规格：解决 RN 书库读取无限 spinner；避免导入前全库补哈希；压缩书架顶部控件视觉占用、降低空提示和错误提示冲突、移除 slogan、加强计数对比。
范围：`BookStore.java` 懒哈希去重与可取消候选缓存；`OpenLeafNativeModule.kt` 书库读取专用有界池；`NativeTaskRunner.java` 背景任务失败 settle；RN 书库 deadline/error/empty state/UI；对应 instrumentation 和 Node 冒烟测试。
实现：旧书 sha256 为空时只按入站文件长度筛选本地候选，再读取候选哈希并持久化；取消发生在哈希过程中时保留候选，允许同一 store 重试。SAF 引用导入也执行此懒去重。`getLibrary` 使用双线程、两项排队的隔离池； overview 与导入任务不再共享该池。非致命 Throwable 通过 Promise reject 返回。JS 15 秒 deadline 释放 loading 并显示可重试失败态；空书架引导只在无 error 时出现。读取池仍无法强制取消底层卡住的 provider 任务；双线程降低单任务阻塞影响，但若两线程都永久阻塞，重试最终会收到 busy。
书架 UI：去掉占位 slogan，压缩工具卡 padding/搜索高度；操作触控按钮维持 40dp，重试按钮 40dp 并加 hitSlop；藏书计数加强对比；读取超时与空书架提示互斥。
验收：
- [x] `npm test`：10/10；包含 timeout、reject、错误态不显示空书架引导。
- [x] `npx tsc --noEmit -p tsconfig.json` exit 0。
- [x] `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PlocalReaderQa --stacktrace --console=plain` exit 0，`BUILD SUCCESSFUL`；调试 QA 包与 instrumentation APK 均生成。
- [x] 真机 V2185A / Android API 32 使用独立包 `org.openleaf.reader.localreaderqa` 重跑 `BulkImportInstrumentation`：52 项通过。合成夹具 1050 本首次导入约 1.71 秒、重复 30 项约 18 毫秒；不等于用户真实文件耗时或旧方案对照。
- [x] 真机冷启动书库首屏截图已检查，计数/顶部工具区/最近阅读/导航正常；启动后 `AndroidRuntime`、`ReactNativeJS`、`OpenLeafNativeModule` 错误筛选无输出。
- [x] 两个只读独立审查发现的确认项已修正：失败态不再显示空书架；hash中取消不会丢失候选缓存。另将书库读取池由单线程增为两线程，并恢复操作按钮高度、给重试控件扩大可触区域。
限制：用户原始闪退日志仍缺失；错误结算和空日志不能证明原闪退根因已定位或消失。JS timeout 不会取消原生 provider 调用。仪器性能数据只有合成数据，没有旧实现对照，也没有用户大书架基准；普通文件选择每项仍需读取文件名，按长度懒哈希优化对所有导入入口生效，扫描目录路径另省掉重复名称/格式查询。书架 N+1 媒体查询尚未优化/量化。EpubOptimizationInstrumentation 旧 EPUB 页脚顺序及下一页锚点检查曾失败，与本任务不相关，未纳入本轮通过结论。
源码归档：后续生成的独立源码 ZIP；原始来源包和旧归档保留。
结论：书库加载无限等待的 UI 结算路径、导入前全量补哈希及书架信息层级已处理并通过本轮指定回归；闪退根因和真实用户导入耗时仍待真实故障日志/数据确认。

## 2026-12-09 书库顶部管理入口与读取引导卡｜L2
规格：搜索保持常驻；批量选择、筛选/书库工具和视图切换统一收进「管理」入口；加载期间说明读取过程，只有成功读完且确实为空才显示导入引导。保留已移除 slogan 和高对比藏书计数。
排除：不更改书库数据、导入流程、筛选能力或空库判定；不在加载中误显示“空书架”。
范围：`rn-shell/src/screens/ShelfScreen.tsx` 管理按钮、既有 Sheet 操作、读取中卡片；`rn-shell/__tests__/smoke.test.cjs` 布局状态回归。
验收：
- [x] `npm test` 连跑两次：每次 11/11 通过；新增结构断言覆盖管理入口、批量选择、视图切换、读取说明及空态条件。改前新增断言曾因缺少管理入口失败，改后通过。
- [x] `npx tsc --noEmit -p tsconfig.json`：exit 0。
- [x] `npm run bundle:android`：Metro 0.83.8 写出 `app/src/main/assets/index.android.bundle`（1,135,450 bytes）。
- [x] `./gradlew :app:assembleDebug -PlocalReaderQa --stacktrace --console=plain`：exit 0，`BUILD SUCCESSFUL in 2s`；`app/build/outputs/apk/debug/app-debug.apk` 存在（109,815,230 bytes）。
- [ ] 真机安装隔离 QA APK 并点验管理菜单/加载卡视觉：ADB 无法启动，原始错误 `cannot open C:\Users\欧阳\AppData\Local\Temp\adb.log: Permission denied`；当前没有设备端本次 UI 验收证据。
结果：原生 React Native 页头工具区从两行变为单行搜索+「管理」按钮；管理 Sheet 顶部新增批量选择和列表/网格切换，原有排序、阅读状态、标签筛选及工具保留；单条读取横幅改为带进度指示、首次读取说明的卡片。空态条件仍严格要求 `!loading && !error && books.length === 0`。真机视觉验收待补。
源码归档：`deliverables/openleaf-library-read-import-fix-shelf-ui-A-20261209.zip`；生成并校验后留有 SHA-256 sidecar，较早归档保留。
结论：部分过（源码测试、类型检查、bundle 与 QA 构建通过；设备端视觉/触控未验）。

## 2026-12-09 书库并发与异常回归续验｜L2
规格：在隔离 QA 包中验证原生非致命异常与书库任务队列满载时的错误返回，复查书库冷启动和原始闪退证据。
范围：`EpubOptimizationInstrumentation.java` 新增生产书库线程池饱和用例，本轮业务代码沿用布局 A 的归档版本。
验收：
- [x] `npm test` 两次均为 11/11，`npx tsc --noEmit -p tsconfig.json` 通过。挂起读请求和原生读取错误有独立 JS 回归。
- [x] `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PlocalReaderQa --stacktrace --console=plain` exit 0，`BUILD SUCCESSFUL in 3s`，两个 APK 均存在。
- [x] 在 ADB 调试端（报告 vivo PD2185 / Android API 32）运行 `EpubOptimizationInstrumentation`；`PASS native background errors settle their React Native promise` 和 `PASS a saturated shelf executor rejects immediately`。同一套件中既有 EPUB 页脚顺序与下一页锚点断言仍失败，总计 4 过 2 败。
- [x] 新版 QA 包冷启动，界面层级确认 1 本测试藏书、搜索与管理入口已渲染，加载提示消失。此设备的崩溃缓冲区及正式包退出记录未提供用户原始闪退堆栈。
- [ ] 管理弹层的实际触控与加载卡的设备端视觉仍未通过验证。本轮 ADB 注入的点击未触发管理弹层。
审查：独立复核确认满载用例使用生产 `LIBRARY_READS` 和 `NativeTaskRunner`，清理仅移除测试任务并释放闩锁。JS 请求序号避免迟到结果覆盖，但超时不会释放原生工作线程。此用例覆盖生产队列拒绝及 Promise 结算，未覆盖 SQLite 阻塞恢复。
源码归档：`openleaf-library-read-import-fix-shelf-ui-A-qa-20261209.zip`，校验值见同名 `.sha256` 文件，保留此前归档。
结论：部分过。无限等待的超时与错误退出已有回归证据。原始闪退根因仍待能复现故障的设备日志。

## 2026-12-09 媒体页交付文档合入｜L3
规格：媒体页集中处理本地播放及队列，在线内容通过探索页进入；音乐区支持分组、搜索、排序、封面和按曲目 URI 双向定位。
方案与回滚：合入交付文档列出的八个文件。七个文件与原基线一致，桥接只追加媒体字段。回滚基线为 `openleaf-library-read-import-fix-shelf-ui-A-qa-20261209.zip`。
范围：RN 导航、探索入口文案、媒体页及桥接类型；本地音乐模型、音乐库扫描、SQLite 迁移和原生桥接。保留书库读取隔离与异步错误结算。
验收：
- [x] `npm test` 两次 11/11，`npx tsc --noEmit -p tsconfig.json` 通过。
- [x] `npm run bundle:android` 和 `./gradlew :app:assembleDebug -PlocalReaderQa --console=plain` 通过；核对 APK 内 bundle 与当前生成文件一致。
- [x] 在内存 SQLite 执行原 v1 建表及源码 v2 迁移语句，确认旧曲目和已编辑标签完整保留，封面列默认为空。
- [ ] V2185A 调试端隔离包安装与冷启动成功。设备端实际封面、定位滚动、元数据编辑和四套主题待验证。
说明：同一 URI 在曲目列表和队列各有独立行引用；定位仅高亮目标区。无匹配曲目的续播 URI 会禁用列表定位；原生只下发仍存在的封面缓存路径。
结论：源码合入及构建完成。版本号对齐属于正式发布事项，本轮交付为源码与隔离 QA 构建。

## 2026-12-09 阅读菜单卡片与书库后台闪退修复

- `ReaderActivity` 的「更多阅读操作」和「阅读扩展」使用描边圆角卡片、图标徽章和副标题。功能行最小高度 48dp，文字可撑高卡片。分组标题保留无障碍语义。触屏与列表点击共用动作分派，连续调字号时原地更新。
- 两套设备用例改走「更多阅读操作」中的「阅读扩展」，按菜单标签验证分组，定位滚动行，并按当前段间距值验证调整幅度。
- USB 真机原应用的事件与异常日志关联到 `RnShellActivity` 停止。三个关联样本中，Android 传输状态包为 1,436,656–2,106,256 字节，抛出 `TransactionTooLargeException`。RN 根视图禁用父级层级状态保存，书库等数据仍由原存储恢复。Activity 重建会重新渲染 RN，临时输入或滚动位置可能丢失。
- USB 真机隔离包前后对照，注入长文本的 Activity 状态从 1,052,452 字节降到 2,228 字节。实际三次前后台切换均有停止和恢复日志，进程保持存活。TXT 排版和原生阅读输入两套设备回归通过。
- RN 测试 11/11，TypeScript 检查通过，Gradle 应用及测试 APK 构建成功。独立审查核对了 RN 根视图挂载时机、Android 层级状态分派及数据恢复，无阻断项。
- 源码归档 `openleaf-reader-menu-integration-source-20261209.zip`，校验值见同名 SHA-256 文件。


## 2026-12-09 书库、媒体、EPUB 与播放器统一验收

- 补齐书库管理弹层、列表切换、延迟读取引导和媒体四套主题的设备回归。保留后台状态传输过大修复。
- EPUB 进度捕获基于可见字符，设备 EPUB／书库 6 项及批量导入 52 项通过。播放器重排后音频生命周期回归通过。
- vivo V2185A 旧库首次导入对照 12 次／版本，旧版中位数 213.901 ms，新版 6.383 ms。数据限定于 64 本未存哈希的合成 TXT 及不同文件长度路径。
- 主树和文档指定源码副本的应用及仪器测试 Java 编译通过。RN 测试 11/11，TypeScript 检查通过。
- 交付 `openleaf-consolidated-source-20261209.zip`、`openleaf-consolidated-qa-20261209.apk` 与 `openleaf-consolidated-20261209.sha256`。细节见 [validation/20261209-consolidated.md](../validation/20261209-consolidated.md)。
