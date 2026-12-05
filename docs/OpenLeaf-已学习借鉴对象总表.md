# OpenLeaf 已学习借鉴对象总表

> 汇总依据：`OpenLeaf-学习项目一页摘要.md`、`OpenLeaf-学习项目总览与深化借鉴分析.md`、
> `OpenLeaf-什锦铺对标差距分析.md`、`OpenLeaf-baca对标分析.md`、`OpenLeaf-第二批五项目对标分析.md`、
> `OpenLeaf-第三批十四项目对标分析.md`、`OpenLeaf-第四批十项目对标分析.md`、
> `OpenLeaf-UI优化设计方案-v2-GitHub对标.md`（截至 2026-11-26）。
>
> **合规底线**：OpenLeaf 为 MIT。全程只借鉴**功能形态、数据模型、算法原理、事实性参数**，
> **零复制** GPL/AGPL/商业项目的源码、字符串、CSS、图标、资源。唯一复用数据：foliate-js（MIT）简繁单字映射表 1275 字，已署名。
>
> **口径说明**：报告原文未使用"第一批"字样，总览对应表述是"早期工作区（截至 0.40.0）"，本文"第一批"为归纳。去重后约 **47 个不重复项目/对象**（含 2 个仅数据复用/代码依赖口径差异项）。两处地址按各自报告逐字保留未合并：legado 在总览为 `rimvoid/legado`、UI v2 为 `gedoor/legado`；什锦铺专项为 `ch6vip/novel-sound/releases`、总览为 `ch6vip/novel-sound`。

---

## 一、第一批 14 个（截至 0.40.0 的实际学习对象）

### 1.1 MIT（4）——贡献最大、许可最相容

| 项目 | 地址 | 功能与特点 | 可借鉴之处（已落地） |
|---|---|---|---|
| tn3w/Shelf | https://github.com/tn3w/Shelf | Kotlin+Compose 阅读器：容错搜索、阅读目标/streak、TTS 听书、笔记模型 | trigram 召回+编辑距离容错搜索（0.11）；阅读目标/streak 与听书计量；TTS 前置页正则裁剪+Passage 锚点+防串音；笔记面板 |
| cvc953/LocalPlayer | https://github.com/cvc953/LocalPlayer | Kotlin+Compose 本地音乐播放器：扫描/队列/歌词/音频焦点闭环 | 播放队列、shuffle/repeat、歌词、音频焦点三态；进度语义（OpenLeaf 补其缺口） |
| Anxcye/anx-reader | https://github.com/Anxcye/anx-reader | Flutter/Dart+foliate-js：排版设置体系、5 色标注、阅读统计、简繁转换 | 行距/段距/字距/边距/对齐/缩进档位（0.28 五档预设）；5 色多样式标注；热力图统计；BookStyle 数据模型 |
| foliate-js | https://github.com/readest/foliate-js | JavaScript ebook 引擎组件 | 唯一复用数据：简繁单字映射表 1275 字（事实性数据，MIT，已署名） |

### 1.2 MPL-2.0（1）——文件级 copyleft，只取思想

| 项目 | 地址 | 功能与特点 | 可借鉴之处（已落地） |
|---|---|---|---|
| breeze-project-org/Breeze | https://github.com/breeze-project-org/Breeze | Flutter+Rust 多平台漫画阅读器 | 双页槽位模型 `ComicSlots`；有界预取与追更 `PrefetchFollow`；自动阅读积分器与路径防护 `AutoRead`；章节分组契约 |

### 1.3 GPL-3.0（3）——只借鉴事实性设计

| 项目 | 地址 | 功能与特点 | 可借鉴之处（已落地） |
|---|---|---|---|
| CyrilPeng/Venera-Next | https://github.com/CyrilPeng/Venera-Next | Flutter/Dart 漫画阅读器 | 跨章连读、导入事务语义、夜间调光、同步边界、分组目录 UI |
| rimvoid/legado（阅读 Archive） | https://github.com/rimvoid/legado | Kotlin Android 网文阅读器 | 书源声明式 JSON adapter；书籍配置档位；媒体类型过滤思路（只借形态，不移植书源体系） |
| ch6vip/novel-sound（什锦铺） | https://github.com/ch6vip/novel-sound | Flutter+Rust 内容聚合客户端（小说/短剧/漫剧/听书/漫画），578 个 Dart 文件 | 仅对标功能清单：大图缩放、墨水屏、同步字幕、定时等。定位差异大于功能差异——**只借形态，不碰在线聚合** |

### 1.4 AGPL-3.0（4）——只借鉴设计，绝不复制

| 项目 | 地址 | 功能与特点 | 可借鉴之处（已落地） |
|---|---|---|---|
| koodo-reader/koodo-reader | https://github.com/koodo-reader/koodo-reader | Electron/React/TS 阅读器 | 排版细调共识档位、多色标注、阅读统计 |
| KOReader | https://github.com/koreader/koreader | Lua+C 阅读器 | 排版档位体系、统一 annotation 模型、statistics 插件（热力图）、墨水屏设计、用户指南区分全书/本章进度 |
| yzfly/LightRead（轻阅） | https://github.com/yzfly/LightRead | Vue3/TS+foliate-js | 导入逐项结果、备份先于同步、联网能力边界透明、readingStats |
| readest/readest | https://github.com/readest/readest | 阅读器 | 章节按需读取、结构锚点+字节加权进度、搜索模式扩展、封面/XML 容错回退 |

### 1.5 闭源商业（2）——只借鉴事实性设计

| 项目 | 版本 | 功能与特点 | 可借鉴之处（已落地） |
|---|---|---|---|
| 静读天下专业版（Moon+ Reader Pro） | 10.8 | TXT 章节规则三档+自定义正则、字体三态、排版档位、目录筛选 | 章节规则三档与自定义正则（0.26/0.27）；字体三态；排版档位；目录关键词筛选 |
| 多看阅读（Duokan） | 6.3.4.1 | 排版预设两层模型、编码随文档、目录组织 | 排版预设两层模型（0.28）；编码随文档+5 种编码兜底；目录组织 |

> 早期对标还提及 Moon+、Librera、微信读书，但均标注"未确证来源"、未实际学习源码，**不计入清单**。

### 1.6 实际代码依赖（2）——非借鉴，按许可引入

| 项目 | 地址 | 许可 | 用途 |
|---|---|---|---|
| bfabiszewski/libmobi | https://github.com/bfabiszewski/libmobi | LGPL-3.0-or-later | 动态链接 `.so` 解析 MOBI/AZW3/PRC，SOURCES/OFFER 齐全 |
| junrar/junrar | https://github.com/junrar/junrar | Apache-2.0 | CBR/RAR4 解压，传递 slf4j(MIT)，声明齐全 |

---

## 二、第二批 5 个（全部 MIT，许可风险最低）

| 项目 | 地址 | 功能与特点 | 可借鉴之处 |
|---|---|---|---|
| Difegue/LANraragi | https://github.com/Difegue/LANraragi | Perl/Web，3156★；归档格式极广（zip/rar/targz/lzma/7z/xz/cbz/cbr/cbw/pdf）、直接读压缩包、内置 OPDS（含 PSE）、11 语言、5 套 library styles+自定义 CSS、命名空间标签+逐页 overlay、Categories/Tankoubon、重复文件扫描 | 标签命名空间+逐页 overlay（M–L，动 DB 需评审）；Categories/Tankoubon 双组织可深化；重复文件扫描判定"已有"（SHA-256） |
| chmouel/liseur | https://github.com/chmouel/liseur | Kotlin/Readium，220★；Kindle 风格：7 套主题（含 OLED Black/Amber/Night red）、按书或全库可调、翻页 vs 连续滚动、页脚本章剩余量+预计剩余时间、六种标记颜色、脚注卡片覆盖、划词翻译、词汇本+间隔复习（四档评分/Anki 导出） | **P0 页脚"本章剩余+预计剩余时间"**（S）；**P1 OLED 纯黑主题档**（S）；P3 脚注卡片覆盖（M）；P5 词汇本+间隔复习（L，待立项） |
| murerkinn/bookshelf | https://github.com/murerkinn/bookshelf | TypeScript/Cloudflare R2，380★；无数据库自托管书库、library format 文件存储、OPDS catalog、"两个读者同一书架"、flagged 状态透传、加密书库选项 | 加密书库"需评估，与本地优先相容"；OPDS 方向相反（我们不做服务） |
| ilhamdanials/baca. | https://github.com/ilhamdanials/baca. | JavaScript/Capacitor+Tailwind，MIT，126★，~5MB；100% 离线+M3 Expressive：流体形变动画、沉浸式滚动隐藏导航、10 套调色板、Expressive/Minimal 二态、AMOLED Dark 仅用于书正文、隐藏书名、双 PDF 模式、智能混合书签、书内搜索、Gemini AI 解释（自带 key）、7 日统计 | **P0 AMOLED 纯黑主题档**（与 liseur 两批共同指向，优先级上调）；P1 沉浸式滚动隐藏导航；P2 Expressive/Minimal 二态；P3 隐藏书名；P4 PDF 双模式；P5 AI 划词解释（**仓库名末尾带点**，此前误测无点地址判 404，已更正） |
| tejesh-zephaniah/Folio | https://github.com/tejesh-zephaniah/Folio | Kotlin/Compose/Readium，0★（2026-11-16 新项目）；离线书库、curl 翻页效果、进度/书签/滑块、字号分级+高亮、App 与阅读器双主题、Explore 第三方书站 | P2 EPUB 交互式翻页 curl 效果（M，纯 UI）；App/阅读器双主题分离可深化 |

> 本批互补点集中在**阅读信息呈现**（剩余时间、主题档位、翻页效果、脚注卡片）与**深度词汇学习**。研究员的交叉核对显示：liseur 与 baca. 两批**共同指向 OLED/AMOLED 纯黑主题档**，该优先级已上调至 P0。

---

## 三、第三批 14 个（漫画 7 + 音乐 7）

### 3.1 漫画组（7）

| 项目 | 地址 | 功能与特点 | 可借鉴之处 |
|---|---|---|---|
| PicaComic | https://github.com/wgh136/PicaComic | 多漫画源、自定义源、在线阅读+下载、本地/网络收藏、WebDAV（已弃用→Venera） | 仅作形态参考（README 标注 Deprecated） |
| Komga | https://github.com/gotson/komga | 媒体服务器、collections/read lists、元数据导入、多阅读模式、**重复文件/重复页检测**、OPDS v1/v2 | 条漫/长条连续流（须与跨章 ±1 缓存同批改→M 级）；**封面单页偏移三态 `DOUBLE_NO_COVER`**（0.43 已落地）；缩放适配五档 `ScaleType`；页间距/留白档位；重复文件/页检测仅提示（M）；元数据自动导入+可编辑（M，XmlPullParser 解析 ComicRack XML） |
| Jasmine | https://github.com/ComicSparks/jasmine | 分类检索、搜索收藏、下载、评论社区、高刷屏支持 | ⚠️ 元数据标 MIT 但根目录无 LICENSE、README 明确"仅供学习交流不可商用"，只借通用形态，零代码/零资源 |
| MangaReader | https://github.com/youniaogu/MangaReader | 插件式源、收藏/搜索/批量更新/下载/导出、**翻页/条漫/平铺双页/无限翻页**、全本地离线+备份 | 翻页/条漫/平铺双页/无限翻页多模式形态（用户清单 `youniagou` 为 404，实际 `youniaogu`） |
| Stump | https://github.com/stumpapp/stump | OPDS v1.2/v2(PSE)、EPUB/PDF/CBZ/CBR、内置阅读器、EPUB 批注、多用户/权限 | 只碰主仓设计（⚠️ 非全仓 MIT：expo app=GPL-3.0、wifi-ssid=MPL-2.0、部分图标=FSL-1.1） |
| Mango | https://github.com/hkalexling/Mango | 多用户+OPDS、明暗主题、CBZ/ZIP/CBR/RAR、**嵌套目录**、自动进度、缩略图 | 嵌套目录；仓库重定向自 `getmango/Mango`，2025-03 起停维，仅作形态参考 |
| Houdoku | https://github.com/xgi/houdoku | 在线源+本地导入、章节离线下载、可定制阅读界面、标签筛选、跨平台 | 条漫/长条连续流 `LongStrip`；**封面单页偏移三态 `OffsetPages`**；缩放适配档位（最大页宽 10–100%）；页间距/留白档位；阅读方向显式化+无下一章提示 `showingNoNextChapterState` |

### 3.2 音乐组（7）

| 项目 | 地址 | 功能与特点 | 可借鉴之处 |
|---|---|---|---|
| Pear Desktop | https://github.com/pear-devs/pear-desktop | YouTube Music 桌面外壳、插件框架（backend/renderer/preload 钩子）、外部 CSS 主题 | 插件钩子分层思想（Web 桌面壳不引入） |
| AlgerMusicPlayer | https://github.com/algerkong/AlgerMusicPlayer | 沉浸式歌词、独立桌面歌词窗、迷你模式、EQ、定时、倍速、音乐下载、远程控制 | 沉浸式歌词与迷你模式（⚠️ README"仅学习交流禁止商用"与 MIT 文本有张力，只取事实性设计） |
| koel | https://github.com/koel/koel | 个人曲库 Web 流媒体、播放列表/智能列表、scrobbling、播客、集成 | 智能列表概念（Koel Plus 付费增值全部排除） |
| Listen1 Desktop | https://github.com/listen1/listen1_desktop | 聚合网易云/QQ/酷狗/酷我/bilibili/咪咕/千千 | 聚合门面形态（在线聚合不做） |
| Spotifast | https://github.com/crmne/spotifast | 无浏览器引擎、本地文件播放、歌词(LRCLIB 回退)、**Play next 置顶队列**、Winamp 皮肤+频谱、缓存占用可见、**按平台能力分级 DSP** | 队列 Play next 插队（`List<String>` index 插入，可进 core 单测，0.43 已落地）；缓存占用可见与清理（复用 MediaDownloads/目录扫描）；按平台能力分级 DSP（复用 `hasAudibleProcessing()`+OL-AudioChain 日志口径）；歌词缓存/回退状态机（只借状态机，不联网、不引入 LRCLIB 客户端） |
| spotify-player | https://github.com/aome510/spotify-player | 终端播放器、Spotify Connect、**64 段对数频谱**、同步歌词、MPRIS/fzf/CLI | 64 段对数频谱与 low/mid/high 配色（0.43 已落地） |
| Museeks | https://github.com/martpie/museeks | 简洁跨平台、格式广、库自动刷新、队列/shuffle/loop、封面、倍速、**m3u 导入导出**、Sleep mode | `.m3u` 导入导出（与 queue 持久化互转、丢弃不可达项）；本地音频库扫描+元数据封面（只用 MediaStore、限定 SAF 授权目录、默认关）；播放速度控制（需验证变倍后 EQ/频谱时序）；Sleep mode 只借"定时停止" |

---

## 四、第四批 10 个（视频 / IPTV / Web 播放器组件）

> 本批主体是**视频与 IPTV 聚合**，大量项目带在线聚合/版权灰区属性，因此「明确不做」清单比「可借鉴」清单更长。

| 项目 | 地址 | 功能与特点 | 可借鉴之处 / 不做原因 |
|---|---|---|---|
| ZY-Player | https://github.com/Hunlongyu/ZY-Player | 跨平台桌面视频播放器、简洁无广告、多资源站聚合、完整快捷键表 | 只借快捷键档位交互形态（⚠️ README 自我限制"24 小时内删除"、停维近 3 年，零代码零资源） |
| iptvnator | https://github.com/4gray/iptvnator | m3u/m3u8 播放列表、收藏、TV guide(EPG)、catchup 回看、多主题 | m3u 解析与收藏状态机只借事实性设计；EPG/回看状态机纯 IPTV 领域不做（⚠️ 名称与 logo 不在 MIT 授权内） |
| mytv-android | https://github.com/mytv-android/mytv-android | Material 3 Expressive、Android TV、内建 Media3/IJK/VLC 三内核、自定义源 | 能力分级与内核降级（按能力与格式选内核、不可用明示降级）→与 0.42 `hasAudibleProcessing()` 一致，做成统一 UX 文案规范（⚠️ API=MIT 但 README 写 GNU、LICENSE 404、明示不再开源源码，只借思想） |
| GoFilm | https://github.com/ProudMuBai/GoFilm | Go+Vue 多播放源自动采集在线影视网站 | **不做**：在线聚合版权/ToS 风险 |
| tvbox-desktop | https://github.com/hgtuj5688/tvbox-desktop | Electron+React+TS+Vite，纯白极简 Windows 影视聚合客户端 | **不做**：技术栈与在线聚合双重不符 |
| MoonTV | https://github.com/Stardm0/MoonTV | Next.js 开箱即用影视聚合播放器，Cloudflare Pages 封禁提示 | **不做**：在线聚合+部署风险（⚠️ MIT 与"禁商用声明"张力） |
| react-player | https://github.com/cookpete/react-player | 统一组件播多种 URL（YouTube/Facebook/Twitch/SoundCloud/Vimeo 等），`canPlay` 门控 | **多源统一适配器**：统一门面+按 URL 分派适配器（架构储备，Web 栈不引入） |
| xgplayer | https://github.com/bytedance/xgplayer | HTML5 播放器+省流量解析器，plugin 化、mp4-loader Range 分段 | 加载策略思想记录（⚠️ 附加 Logo 展示条款；Web 栈不适用） |
| media-chrome | https://github.com/muxinc/media-chrome | Web Components 自定义元素播控 UI、主题令牌、可组合控件、集中式 `<media-controller>` | **播控控件令牌集中化**：颜色/图标走可替换令牌，减少多入口改色漏改（与 0.42 多入口对称检查同源）。Web Components 不引入（团队并入 Video.js） |
| nplayer | https://github.com/oyuyue/nplayer | 移动端/SSR/直播、任意流媒体接入、高性能弹幕、图标主题色可替换、无第三方运行时依赖 | 弹幕轨迹按时间轴预排+离屏回收思路；**弹幕功能本身不做**（炫技>真实需求，需新渲染层）。停维约 2.5 年 |

---

## 五、UI v2 设计对标（GitHub 高星项目，2026-11-26）

| 类别 | 仓库（约 ★） | 可核对的设计依据 | OpenLeaf 决策 |
|---|---|---|---|
| 小说 | [Legado](https://github.com/gedoor/legado)（4.7 万）、[KOReader](https://github.com/koreader/koreader)（3.1 万） | Legado 高可配置；KOReader 用户指南明确区分全书/本章进度 | 排版能力前置、页脚标明进度口径；不移植书源体系、不强改默认字体行距 |
| 漫画 | [Mihon](https://github.com/mihonapp/mihon)（2.6 万）、[OpenComic](https://github.com/ollm/OpenComic)（约 2 千） | Mihon 多阅读模式；OpenComic 发布说明记录双页对齐与跨页显示 | 「阅读方向」与「页面布局」分开，明示当前页与布局；不做条漫/自动重配跨页 |
| 音乐 | [YesPlayMusic](https://github.com/qier222/YesPlayMusic)（3.3 万） | 3.0 说明把歌词与播放队列纳入 Now Playing | 歌词与队列留在播放上下文，移动端分面板；不做在线曲库/插件/封面取色 |
| 视频 | [mpv](https://github.com/mpv-player/mpv)（3.8 万）、[IINA](https://github.com/iina/iina)（4.7 万）、[VLC Android](https://github.com/videolan/vlc-android)（4 千） | mpv OSC、IINA README 屏上控制层；VLC Android 手册音轨与字幕集中入口 | 画面优先，保留 Media3 播放控制，合并音轨与字幕；不复制桌面布局、不新增解码/手势/画中画 |

---

## 六、按能力域看"学到了什么、落在哪"

| 能力域 | 主要来源 | OpenLeaf 落地 |
|---|---|---|
| 容错搜索 | Shelf (MIT) | 0.11 trigram 召回+编辑距离 |
| 阅读目标/统计 | Shelf + KOReader + Anx + LightRead | streak + 时长截断 + 7 日柱状/12 周热力图 |
| TTS 听书 | Shelf + LocalPlayer | 前置页裁剪 + 睡眠定时 + 后台前台服务 |
| 本地音频播放 | LocalPlayer (MIT) | 队列/shuffle/repeat/歌词/音频焦点 |
| DSP/频谱/歌词 | spotify-player + Spotifast + AlgerMusicPlayer | 64 段对数频谱、5 段 EQ+限幅、4 格式歌词、Play next 插队 |
| 正文字体替换 | 静读天下 + 多看 | 0.27 三态 → 多字体收藏/预览 |
| 排版细调 | Anx + KOReader + legado | 0.28 五档预设 + 逐项微调 |
| 目录筛选/编码兜底 | 静读天下 + 多看 | 关键词筛选 + 5 种编码 |
| 标注体系 | Anx + KOReader | 三样式 5 色 + 排序筛选 + 想法区 |
| EPUB CSS/CFI | Readest + EPUB 规范 | 样式开关 + 双锚点 |
| 章节按需读取 | Readest + Venera | 逐章缓存、字节加权进度 |
| 漫画双页/预取/自动阅读 | Breeze (MPL) | `ComicSlots`/`PrefetchFollow`/`AutoRead` |
| 漫画跨章/导入事务 | Venera (GPL) | 缓存±1 窗口、导入事务语义 |
| MOBI 解析 / RAR 解压 | libmobi / junrar | 动态 so / CBR·RAR4 |
| 统一媒体库 | 多项目共识 | 0.37–0.38 media_items + 读切换 |
| AI 旁路 | 什锦铺对标 + 路线图 | 0.36 用户自带 key 云端旁路 |

---

## 七、还能继续深化（按价值/风险排序）

| 优先级 | 能力 | 来源 | 级别 |
|---|---|---|---|
| P0 | 漫画大图缩放（点图放大/双指缩放/拖动/关闭还原） | 什锦铺 `comic_image_viewer` | S–M，纯 UI |
| P1 | 墨水屏模式（纯黑白高对比、禁动画） + OLED 主题 | 什锦铺 + KOReader + liseur | S |
| P2 | 字距/页边距细档补齐 | Anx + KOReader | S |
| P3 | TTS 音色选择增强 | Shelf + 什锦铺 | M |
| P4 | 阅读统计 MD/CSV 导出 | KOReader + Anx | S–M |
| P5 | 页脚剩余时间 | liseur/liseur 等阅读信息呈现 | S，纯显示 |
| M 级 | m3u 导入导出（纯文本零依赖） | Museeks + iptvnator | M |

**明确不做**：真人讲书/在线有声、短剧/漫剧聚合、WebDAV 同步、在线影视聚合（版权+ToS 风险）；reflow 重排（多年积累）；任何需要复制 AGPL/GPL 源码的实现；本地视频弹幕（需新渲染层，非刚需）。

---

## 八、结论

1. 实际学习 **14（第一批）+ 5（第二批）+ 14（第三批）+ 10（第四批）** 个项目，另有 UI v2 的 9 个高星对标与 2 个按许可引入的代码依赖——每一项都可追溯到具体报告。
2. **MIT 项目贡献最大**：Shelf、LocalPlayer、Anx、baca. 的设计已深度融入 OpenLeaf。
3. 借鉴遵循"只取事实性设计、零复制源码"，GPL/AGPL/商业项目只取形态；多个项目存在许可冲突/停维/商标保留，报告已逐条标注并相应降级处理。
4. 深化首选漫画大图缩放与墨水屏模式，均纯 UI、不动 DB、合规口径清晰；在线聚合方向不深化。

---

## 九、溯源诚实说明（交叉核对补充）

1. **XY-Music（AGPL）**：能力域表把 DSP/频谱/歌词来源写为 `XY-Music (AGPL)`，但**本文逐项目总表未收录该项目，也无其地址与专项报告**——它在总览中仅以能力域归因形式出现，无法给出可核对的地址。若需完整溯源，需回到早期工作区确认其原始报告。
2. **不借鉴清单（报告明确排除）**：
   - 在线内容聚合：真人讲书/在线有声、短剧/漫剧聚合、WebDAV 同步、多播放源自动采集影视（什锦铺、GoFilm、MoonTV、tvbox-desktop、Listen1 等）——定位冲突 + 版权/ToS 风险；
   - reflow 重排（KOReader `k2pdfopt`）——版面分析多年积累，非一轮可交付；
   - Koel Plus 付费增值、Jasmine（无 LICENSE+禁商用声明）、mytv-android（MIT/GNU 冲突+源码不开放）——全部排除，只借通用形态；
   - 本地视频弹幕（nplayer）——需新轨迹渲染层，属"炫技 > 真实需求"，不做；
   - 任何需要复制 AGPL/GPL 源码的实现。
3. **去重口径**：同一项目跨报告重复出现时分别列出并标注来源（如 KOReader 出现在总览与 UI v2、legado 写作 `rimvoid/legado` 与 `gedoor/legado`、什锦铺写作 `novel-sound` 与 `novel-sound/releases`）。去重后约 47 个不重复项目/对象。地址逐字照抄报告原文（第三/四批原文无 `https://` 前缀，保留原样）。
