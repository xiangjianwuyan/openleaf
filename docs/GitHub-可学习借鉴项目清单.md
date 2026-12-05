# GitHub 可学习借鉴项目清单（小说 / 漫画 / 音视频 / 文件管理）

> 编制日期：2026-12-02。面向 OpenLeaf（**MIT / Android 原生 Java / 本地优先 / 零新依赖**）的借鉴清单。
>
> **合规总口径**：一律只取「功能设计、数据模型、算法原理、事实性参数」，**零复制**任何项目的源码、字符串、图标、资源。GPL / AGPL / 商业项目只借形态。所有地址均经 GitHub API 或 WebFetch 实际访问核实（2026-12-02），星数为当日约数。
>
> **标记口径**：「已核实」= 本轮 GitHub API / WebFetch 核对过；「来源报告」= 功能细节引自本地既有对标报告。

---

## 一、小说 / 电子书阅读器（12 项，全部 API 核实）

| 项目 / 地址 | 许可 | 技术栈 | 功能特点 | 可借鉴之处（对应 OpenLeaf） | 风险 |
|---|---|---|---|---|---|
| **gedoor/legado（阅读 3.0）**<br>github.com/gedoor/legado | GPL-3.0（API license=null，官方 fork 明确 GPL） | Kotlin Android，4.7万★ | 书源声明式 JSON adapter；高可配置阅读界面；书架分组与目录抓取；替换规则与 TTS；本地+网络双轨 | 借「声明式配置档位 + 全局/按书作用域」模型 → 字体三态/按书覆盖、排版五档预设。**书源体系不碰** | GPL + 版权风险 |
| **KOReader**<br>github.com/koreader/koreader | AGPL-3.0 | Lua+C，3.1万★，活跃 | 排版档位细调；统一 annotation 模型；statistics 热力图；墨水屏刷新；多格式 | 排版档位、标注/统计模型（已落地）；墨水屏纯黑白档待深化；**reflow k2pdfopt 不碰** | AGPL，只借原理 |
| **readest**<br>github.com/readest/readest | AGPL-3.0 | TS/Next.js/Tauri，2.7万★ | 章节按需流式读取；结构锚点+字节加权进度；搜索模式扩展；封面/XML 容错回退 | 逐章缓存/字节加权进度、多模式容错搜索（已落地）；封面容错可深化 | AGPL；云同步不碰 |
| **koodo-reader**<br>github.com/koodo-reader/koodo-reader | AGPL-3.0 | JS/Electron，2.9万★ | 排版细调共识档位；多色标注；阅读统计；书库管理 | 档位共识与多色标注信息结构 | AGPL；同步不碰 |
| **Anxcye/anx-reader**<br>github.com/Anxcye/anx-reader | MIT | Dart/Flutter，9333★ | BookStyle 数据模型（行距/段距/字距/边距/对齐/缩进）；5 色标注；热力图；简繁转换 | 排版/标注/统计模型；其 foliate-js 简繁映射表（1275 字）是 OpenLeaf **唯一复用外部数据**，已署名 | MIT 相容，仍不复制代码 |
| **CyrilPeng/Venera-Next**<br>github.com/CyrilPeng/Venera-Next | GPL-3.0 | Dart/Flutter，2672★ | 跨章连读（缓存±1）；导入事务；夜间调光；分组目录 | 跨章连读+CBR/RAR、导入事务、子目录分章、夜间调光（已落地） | GPL；WebDAV/源不碰 |
| **ch6vip/novel-sound（什锦铺）**<br>github.com/ch6vip/novel-sound | GPL-3.0 | Flutter+Rust，1881★ | 大图缩放（minScale/maxScale/zoom/关闭）；墨水屏；同步字幕；定时；内容聚合 | 漫画大图缩放 P0 交互形态（已落地）；AI 旁路形态 | GPL + 内容聚合版权风险 |
| **chmouel/liseur**<br>github.com/chmouel/liseur | MIT | Kotlin/Compose/Readium，237★ | 7 套主题含 OLED Black；**页脚本章剩余量+预计剩余时间**；按书/全库分层设置；6 色标注+脚注卡片；词汇本+间隔复习 | 本类信息密度最高：页脚剩余时间、OLED 主题（已落地）；脚注卡片、词汇本待深化 | MIT；划词翻译联网不碰 |
| **yzfly/LightRead（轻阅）**<br>github.com/yzfly/LightRead | AGPL-3.0 | Vue3/TS/Tauri，164★ | 全格式；点睛/打字机模式；TTS；PDF 对照翻译；多端同步 | 导入逐项结果、备份先于同步、联网边界透明 | AGPL；多端同步不碰 |
| **ilhamdanials/baca.**<br>github.com/ilhamdanials/baca. | MIT | JS/Capacitor，127★（**仓库名末尾带点**） | 100% 离线 ~5MB；10 套 M3 调色板；**AMOLED 仅用于书正文**；PDF 双模式；沉浸滚动隐藏导航 | AMOLED 正文主题（已落地）；沉浸滚动、Expressive/Minimal 二态、隐藏书名待深化 | MIT；在线发现/动画不碰 |
| **tn3w/Shelf**<br>github.com/tn3w/Shelf | MIT | Kotlin/Compose，23★（新仓） | 容错搜索（trigram+编辑距离）；阅读目标/streak；TTS 前置页裁剪+Passage 锚点；笔记模型 | 三套模型已深度融入 OpenLeaf；继续借音色/笔记面板 | MIT 最安全；星数低仅作设计参考 |
| **tejesh-zephaniah/Folio**<br>github.com/tejesh-zephaniah/Folio | MIT | Kotlin/Compose/Readium，0★（新） | 离线书库；curl 翻页；进度滑块；字号分级；App/阅读器双主题 | curl 翻页、双主题分离（S–M 级待深化） | MIT；Readium/第三方书站不碰 |

**地址纠错**：旧报告 `rimvoid/legado` 实为 `gedoor/legado` 的分支「阅读 Sigma」，主表以官方 `gedoor/legado` 为准。

**本类小结**：最值得借鉴 ① **liseur**（MIT，信息密度最高，页脚剩余时间/主题/分层设置直接对应 P0–P1）② **Shelf**（MIT，容错搜索/目标/TTS 三套模型已融入）③ **KOReader**（AGPL，档位体系/annotation/热力图的原理级参考）。不碰：在线书源聚合、reflow 重排、换栈新依赖、云同步。

---

## 二、漫画阅读器（11 项，全部 API 核实）

| 项目 / 地址 | 许可 | 技术栈 | 功能特点 | 可借鉴之处（对应 OpenLeaf） | 风险 |
|---|---|---|---|---|---|
| **Mihon**<br>github.com/mihonapp/mihon | **Apache-2.0**（旧报告未标，勿写 MIT） | Kotlin Android，2.58万★，活跃 | 多 viewer；阅读方向与布局可配；明暗主题；本地备份离线；分类整理 | viewer（单/双页）与方向（LTR/RTL）**正交拆分** → 二级「阅读方式」面板；本地优先书架形态 | 在线目录/tracker 不碰 |
| **Komga**<br>github.com/gotson/komga | MIT | Kotlin+Vue，6893★，活跃 | 多阅读模式；元数据自动导入+可编辑；重复文件/页检测；ComicRack cbl | 参数密度最高：ScaleType 五档、DOUBLE_NO_COVER 封面三态、条漫、页间距档（来源报告源码枚举）；重复页仅提示不自动删；ComicRack XML 用 XmlPullParser 零依赖解析 | 服务端/OPDS/多用户不碰 |
| **PicaComic**<br>github.com/wgh136/PicaComic | API 标 MIT，**archived** | Flutter，8662★ | 多源+自定义源；在线+下载；本地/网络收藏；WebDAV | 仅借下载/本地收藏分层，价值低 | 已归档；成人源聚合红线 |
| **Jasmine**<br>github.com/ComicSparks/jasmine | API MIT 但 README 禁商用/禁传播 assets，**冲突高风险** | Flutter+Rust，5644★ | 检索/收藏/历史；缓存；评论社区；高刷屏适配 | 仅借 Android 高刷屏事实参数与检索层级 | 风险最高；assets 零接触 |
| **MangaReader**<br>github.com/youniaogu/MangaReader | MIT | React Native，2865★ | 翻页/条漫/平铺双页/无限翻页四模式；本地离线+备份 | 条漫连续流应作**独立 viewer**而非双页补丁，须与跨章±1 缓存同批改 | 插件源/爬虫不碰 |
| **Stump**<br>github.com/stumpapp/stump | 主仓 MIT（expo=GPL、wifi=MPL、图标 FSL） | Rust/React，2808★ | OPDS；多格式内置阅读器；EPUB 批注；多用户 OIDC | 按格式统一内置阅读器入口 + 格式覆盖清单（CBZ/ZIP/CBR/RAR），不扩 7z/RAR5 | 只碰主仓形态 |
| **Mango**<br>github.com/getmango/Mango | MIT，**已归档停维** | Crystal，1770★ | CBZ/ZIP/CBR/RAR；嵌套目录；自动进度；缩略图 | 嵌套目录分章+自动进度+缩略图首开缓存 | 停维；OPDS/多用户不碰 |
| **Houdoku**<br>github.com/xgi/houdoku | MIT | Electron/React，1116★ | 在线源+本地导入；离线下载；多布局；标签筛选 | 档位最完整且 MIT：OffsetPages 封面三态、LongStrip 条漫、maxPageWidth 10–100%、无下一章提示（来源报告源码取证） | Tiyo 源不碰 |
| **OpenComic**<br>github.com/ollm/OpenComic | **GPL-3.0**（旧报告未标） | Node/Electron，2061★ | 双页/Webtoon/Guided View；**浮动放大镜**；格式极广；多插值档 | 点击放大/关闭还原闭环 → 大图缩放 P0；Webtoon 与阅读方式拆分 | GPL；WebDAV/S3/CC 资源不碰 |
| **Kotatsu**<br>github.com/KotatsuApp/Kotatsu | GPL-3.0，**已归档关停** | Kotlin Android，9002★ | 1200+ 在线源；本地 CBZ；standard/webtoon 两套阅读器；Material You | 两套阅读器分离+手势共存 → 条漫独立 viewer | README 明示因法律威胁关停——在线源聚合不可碰的实证 |
| **什锦铺 novel-sound**<br>github.com/ch6vip/novel-sound | GPL-3.0 | Flutter+Rust，1881★ | CBZ/ZIP；大图缩放；章节目录；双页/RTL/自动翻页 | minScale/maxScale 参数与缩放闭环 → 大图缩放 P0 | GPL；在线聚合不碰 |

**本类小结**：① **Komga**（MIT 活跃，五项深化方向全覆盖）② **Houdoku**（MIT，档位最完整）③ **Mihon**（Apache-2.0 活跃，Android 原生同构）。专项：**OpenComic 浮动放大镜 + 什锦铺 comic_image_viewer** 是大图缩放 P0 直接形态来源（均 GPL，只借交互）。不碰：在线源聚合/爬虫（Kotatsu 关停是实证）、成人内容、WebDAV/OPDS 服务端、AI 图像增强、跨端同步。

---

## 三、文件管理（12 项，全部 WebFetch/API 核实）※本次新增类别

| 项目 / 地址 | 许可 | 技术栈 | 功能特点 | 可借鉴之处（对应 OpenLeaf） | 风险 |
|---|---|---|---|---|---|
| **Material Files**<br>github.com/zhanghai/MaterialFiles | GPL-3.0-or-later | **Android 原生 Java**、NIO2，ViewModel/LiveData | Breadcrumbs；压缩包查看/创建；FTP/SFTP/SMB/WebDAV；root；Linux-aware；"不解析 ls、不用 java.io.File"，靠 DocumentsUI 授权 | **最同构**：后端/前端解耦 → 用 ContentResolver/DocumentsContract 作文件后端、零新依赖；查 `OpenableColumns` 元数据而非拼路径；文件冲突/前后台状态机 → 批量导入冲突与失败回退 | GPL；root/NAS 自实现不碰 |
| **Amaze File Manager**<br>github.com/TeamAmaze/AmazeFileManager | GPL-3.0-or-later | Kotlin，依赖 sshj/zip4j/junrar | 剪切/复制/删除/压缩；历史/书签/搜索；多标签页；按格式内置 Reader；Root Explorer | 多标签页+批量命令 → 书库批量导入/导出入口；格式识别→分发对应 Reader；书签/历史 → 最近文件（README **未证实多选**，勿混淆） | GPL+大量三方库；root 不碰 |
| **Simple File Manager**<br>github.com/SimpleMobileTools/Simple-File-Manager | GPLv3 | Kotlin，无广告无多余权限、离线 | 搜索/导航/复制/删除/重命名/解压；自定义主目录+收藏；Recent Files + Storage Analysis；属性含 size/时间/EXIF | Storage Analysis+Recent → 媒体下载目录大文件扫描/最近打开；收藏文件夹 → 书库快捷入口；属性面板 → 书籍详情 source_uri/大小/导入时间 | GPL；Pro/图标不碰 |
| **TagSpaces**<br>github.com/tagspaces/tagspaces | **AGPL-3.0** | JS/TS/Electron/Capacitor | 离线文档管理+标签；全文搜索；文件夹/类型/日历多视角 | 标签驱动+离线优先 → 书库标签命名空间（用户/来源/系统隔离），标签只存本地 DB 不写回原书；全文搜索走 SQLite FTS（零依赖） | **AGPL 网络著佐权风险最高**；Electron 栈不碰 |
| **TMSU**<br>github.com/oniony/TMSU | **NOASSERTION（不明确）** | Go/SQLite/FUSE/CLI | "does not alter your files in any way"；标签存独立 DB；key=value + AND/NOT/比较查询；默认报告重复文件 | **数据模型最强印证**：原件零改动、关系存独立 DB、视图访问 → `book_references.source_uri` 设计；key=value + 组合查询 → 标签命名空间/组合筛选；重复报告 → 导入去重 | 许可证不明确，零代码借用；FUSE/Go 不碰 |
| **czkawka**<br>github.com/qarmin/czkawka | 代码 MIT（GUI Krokiet 为 GPL） | Rust + core crate | Duplicates 按文件名/大小/hash；Big Files；Empty Folders；相似图/视频/音乐 | 分层判定（文件名→大小→hash）→ 导入去重先比 size 再算 SHA-256；Big Files → 大文件扫描；Empty Folders → 空目录回收；core 与 GUI 解耦 → 纯 JVM core + Android UI 分层 | GUI GPL；哈希算法细节 README 未核实，不引用 |
| **Syncthing**<br>github.com/syncthing/syncthing | MPLv2 | Go | 持续文件同步；数据保护优先；低交互；trashcan/versioner 有 maxSize 上限（先按时间清理再按大小删最旧） | 后台低交互+数据保护 → 导入后后台索引形态；**容量上限策略** → 回收站/备份版本数上限与失败回退 | **P2P 多机同步不碰** |
| **rclone**<br>github.com/rclone/rclone | MIT | Go/CLI/FUSE | Copy 只复制新增/变更；Sync 单向一致；Bisync 双向；全程 MD5/SHA-1 校验；Check mode | Copy/Sync 语义区分 → 备份「只新增」与「覆盖恢复」边界；全程 hash+Check → 导出后校验、恢复前校验双闸门 | 云存储/FUSE/Bisync 不碰 |
| **restic**<br>github.com/restic/restic | BSD-2 | Go/CLI/多后端 | 写入前去重；快照链只存实际增量；备份位置视为不可信；snapshot 可 restore/mount | 写入前去重 → 备份 zip 重复书文件只存一份、manifest 多引用；快照链 → 备份版本化；不可信位置 → 恢复强制校验 manifest | 多后端云不碰；SHA-256 不得归因于它（来自 OpenLeaf 自身） |
| **Kopia**<br>github.com/kopia/kopia | Apache-2.0 | Go/CLI+GUI | 加密快照+压缩+去重+E2E+纠错；本地/NAS/云 | 完整备份模型 → manifest 增「内容标识+引用计数+校验字段」，失败回退按快照粒度；本地优先印证 | 云/Repository Server 不碰 |
| **paperless-ngx**<br>github.com/paperless-ngx/paperless-ngx | GPLv3 | Python/Django/PostgreSQL/Docker | 扫描→索引→归档→可搜索档案；OCR 模板/classifier；tantivy 索引 | 流水线阶段划分 → 导入→解析→入库→可搜索书库；classifier → 按章节规则自动打标签；全文搜索用 SQLite FTS | 服务端 DB/在线归档不碰 |
| **Nextcloud Android**<br>github.com/nextcloud/android | GPLv2（贡献 AGPLv3+） | Android/Java | Nextcloud 客户端；应用内日志可搜索/分享；F-Droid 版无推送 | 客户端侧文件浏览/上传下载交互 → 对照 SAF 导入导出边界；应用内日志搜索/分享 → debug 钩子呈现形态 | 强依赖服务端；云同步不碰 |

**本类小结**：① **Material Files**（唯一 Android+原生 Java+本地优先+零新依赖同构项目，形态可直接落）② **TMSU**（标签/引用与原件分离，印证 `book_references.source_uri`）③ **restic**（写入前去重/快照链/不可信位置，支撑备份模型）；补充 **czkawka** 的分层去重性能策略。不碰：云同步/P2P/多端、服务端 DB、root/FUSE/新依赖、AGPL 代码复用、许可证不明确项目的代码。

---

## 四、音视频播放器（14 项，全部 API 核实）

### 4.1 音频（7）

| 项目 / 地址 | 许可 | 技术栈 | 功能特点 | 可借鉴之处（对应 OpenLeaf） | 风险 |
|---|---|---|---|---|---|
| **cvc953/LocalPlayer**<br>github.com/cvc953/localplayer | MIT | Kotlin/Compose，43★ | 本地扫描；LRC/TTML 歌词；可拖拽重排队列+三态 repeat；通知/锁屏+miniplayer；码率显示 | 音频闭环「近亲」：可重排队列模型、同名歌词匹配回退、前台服务+MediaSession、miniplayer 与全页同实例不重建 | MIT；小项目只作形态 |
| **martpie/museeks**<br>github.com/martpie/museeks | MIT | Tauri v2/Rust+React，2144★ | 格式广；库自动刷新；队列+shuffle/loop+封面；**播放速度控制**；**Sleep mode blocker**；**.m3u 导入导出** | m3u 纯文本（`#EXTM3U`+`#EXTINF`+URI）与队列互转 → M 级 m3u 导入导出；倍速用 Media3 `PlaybackParameters` 零依赖；只借「定时停止」语义 | Web 栈不引入；阻止系统休眠与省电冲突不碰 |
| **crmne/spotifast**<br>github.com/crmne/spotifast | MIT | Rust+egui，1.1万★，活跃 | **Play next 置顶队列**；缓存占用可见/清理；歌词主源失败→LRCLIB→旧缓存；**按平台能力分级 DSP**；迷你窗 EQ+频谱 | **本类复用面最宽**：Play next→`PlaybackQueue` 插队（已落地）；能力探测→降级文案；歌词回退状态机（只借状态机不引客户端）；缓存清理复用媒体下载栈 | 播放需 Premium；MilkDrop 皮肤/预设破零依赖不碰 |
| **aome510/spotify-player**<br>github.com/aome510/spotify-player | MIT | Rust/ratatui，7336★ | **64 段对数频谱**（bass 左→treble 右，low/mid/high 配色）；同步歌词；图形协议探测失败回退块字符；MPRIS/CLI | 64 段对数分带+三段配色的**原始事实来源** → 0.44 已落地实现；协议探测失败回退 → 能力降级通用形态 | 需 Premium；终端协议/CLI 不适用 |
| **algerkong/AlgerMusicPlayer**<br>github.com/algerkong/AlgerMusicPlayer | **MIT 元数据⚠️张力**：README 写「仅学习交流禁止商用」 | TypeScript，1.8万★ | 沉浸歌词+独立歌词窗+迷你态；EQ；**定时播放/倍速**；下载/歌单；音源解析 | 歌词三态信息层级 → 一次点按进歌词/队列的分面板；定时+倍速显示当前值；EQ 五段成组 | **禁商声明+在线音源版权灰区**，只借交互形态 |
| **qier222/YesPlayMusic**<br>github.com/qier222/YesPlayMusic | **GPL-3.0⚠️纠正**（旧报告未标） | Flutter 3.50+QuickJS+libmpv，3.38万★ | **Now Playing 单页**承载歌词/队列；10 段 EQ+无缝播放+ReplayGain+**带淡出的睡眠定时**；本地扫描；插件音源 | 「一页容纳歌词/队列但移动端分面板而非同屏全铺」→ C4/A1；带淡出定时 → 0.45 睡眠定时渐进收尾；本地标签/封面读取 | **GPL-3.0 与 MIT 不相容，绝不复制**；在线插件/封面取色/3D Coverflow 不碰 |
| **pear-devs/pear-desktop**<br>github.com/pear-devs/pear-desktop | MIT（商标保留） | Electron/TS，3.42万★ | YouTube Music 外壳；插件框架（backend/renderer/preload 三段钩子）；外部 CSS 主题 | 插件三段生命周期+配置变更回调 → 架构储备（不引入插件）；外部主题文件是「颜色散落」反例 → 印证令牌集中化收益 | 在线服务/商标不碰；Web 栈不引入 |

### 4.2 视频（7）

| 项目 / 地址 | 许可 | 技术栈 | 功能特点 | 可借鉴之处（对应 OpenLeaf） | 风险 |
|---|---|---|---|---|---|
| **mpv-player/mpv**<br>github.com/mpv-player/mpv | **非 MIT⚠️**：默认 GPLv2+，部分 LGPLv2.1+/BSD/MIT | C+FFmpeg，3.84万★ | 命令行播放器；**OSD/OSC 屏上控制层**可定制；脚本系统；多轨道/字幕；IPC | OSC「画面优先+控制层可组合/定位」→ V1 屏上控制层：独立遮罩、不依赖画面配色、不重写 Media3 播态 | GPL/LGPL 不相容，只借交互原则；FFmpeg 不引入 |
| **iina/iina**<br>github.com/iina/iina | **GPL-3.0⚠️** | Swift+mpv（macOS），4.74万★ | OSC 布局/多配色；字幕/播放列表/章节；画中画/Touch Bar；独立音乐模式；**本地字幕智能匹配** | OSC 布局定位+多配色 → 控制层令牌化；本地字幕同名匹配+集中入口；独立音乐模式 → 音视频分层 | GPL；macOS 不适用；在线字幕/PiP 不引入 |
| **videolan/vlc-android**<br>github.com/videolan/vlc-android | **非 MIT⚠️**：应用 GPLv2+，LibVLC LGPLv2 | Kotlin+LibVLC/JNI，4195★ | 全格式/8K 硬解；网络浏览；**音轨/字幕选择与过滤器**；HDR tonemapping；媒体库 | **音轨与字幕集中入口**（VLC 手册）→ V1 同一入口分组面板，复用原「选音轨/选本地字幕」，无可切音轨时说明原因 | GPL/LGPL 不相容；LibVLC 内核属新依赖不集成 |
| **muxinc/media-chrome**<br>github.com/muxinc/media-chrome | MIT（已并入 Video.js） | TS Web Components，2775★ | 集中式 `<media-controller>`；HTML-first 可组合控件；**CSS 令牌化主题**；事件上行/状态下行 | **控件令牌集中化** → 播控按钮颜色/图标单一真源，减少多入口改色漏改（与 0.46 C1/C2 同源）；集中控制器+状态下行 → 面板与播放器状态单向流动 | MIT；Web Components 不引入，仅作架构思想 |
| **cookpete/react-player**<br>github.com/cookpete/react-player | MIT（Mux 接管） | TS/React，1.03万★ | **`canPlay(src)` 能力门控**+不匹配回退；统一 props 适配多源；懒加载；自定义适配器 | `canPlay` 门控 → 能力探测「先问后显」；**统一门面+源适配器** → 与「书源规则」同构，架构储备（当前无在线源需求） | MIT；在线适配器/Web 栈不引入 |
| **4gray/iptvnator**<br>github.com/4gray/iptvnator | MIT（商标保留） | TS/Angular+Electron，7911★ | **M3U/M3U8**；收藏/搜索/频道组；EPG+catchup；多源统一 | m3u 纯文本解析 → 与 Museeks 合流，M 级 m3u 导入导出；「播放器不提供内容」免责 → 本地优先边界表述 | **IPTV/EPG 无数据源，明确不做**；只借 m3u 格式事实 |
| **mytv-android/mytv-android**<br>github.com/mytv-android/mytv-android | **⚠️冲突**：API=MIT，README 写 GNU/必须开源修改+不再开源源码 | Android 原生 Kotlin/Compose，3231★ | M3 Expressive 多形态自适应；**Media3/IJK/VLC 三内核按能力选择**；多屏同播 | 多内核能力分级/降级 → 与 `hasAudibleProcessing()` 旁路一致，做「探测→可用则开/不可用明示」统一 UX；多尺寸自适应 | 许可冲突+源码不开放，**绝不取代码/文案/截图** |

**本类小结**：① **spotifast**（四项直接命中：Play next 已落地、能力分级→降级文案、歌词回退状态机、缓存清理，MIT 风险最低）② **spotify-player**（64 段对数频谱+low/mid/high 配色的原始事实来源，对应 0.44 实现）③ **media-chrome**（控件令牌集中化+集中控制器/状态下行，对应 0.46 C1/C2 与 V1；MIT）。备选 museeks（m3u+倍速）、mpv/VLC（屏上控制层与音轨字幕集中入口）。

**一处诚实提示**：本地《学习项目总览》记载「5 段 EQ+限幅+频谱+4 格式歌词」来自「XY-Music（AGPL）」，但工作区无其地址；检索到的 `xianyvbang/XyMusic` 实为 Apache-2.0/NAS 服务/17★，与该记载不符，**未列入核实清单**。如需入册请先确认原始仓库。

---

## 五、横向结论

1. **MIT / 宽松许可贡献最大**：小说类的 Shelf / liseur / anx-reader / baca.、漫画类的 Komga / Houdoku / MangaReader、文件类的 rclone / restic / czkawka（代码 MIT）、音视频类的 spotifast / spotify-player / media-chrome / LocalPlayer / museeks——这些许可相容或只借形态，风险最低。
   - **本轮许可纠正（旧报告未标或标错）**：Mihon = Apache-2.0、OpenComic = GPL-3.0、YesPlayMusic = GPL-3.0、mpv = GPLv2+/LGPL 混合、VLC Android = GPL/LibVLC LGPL、iina = GPL-3.0。上述项目只借交互原则，绝不复制。
   - **地址纠正**：`rimvoid/legado` 实为 `gedoor/legado` 的分支；`getmango/Mango` 重定向自 `hkalexling/Mango`；`baca.` 仓库名末尾带点；MangaReader 正确拼写 `youniaogu`。
2. **三条一致的不碰红线**：在线内容聚合（版权/ToS）、服务端/云同步（破本地优先与零新依赖）、复制 GPL/AGPL 源码（合规红线）。Kotatsu 因法律威胁关停、Jasmine 禁商用声明是"在线聚合不可碰"的实证。
3. **数据模型层面的最强外部印证**：TMSU 的"原件零改动、关系存独立 DB"对应 OpenLeaf `book_references.source_uri`；restic 的"写入前去重 + 不可信备份位置"对应备份 manifest 校验；Material Files 的"元数据查询代替路径拼接"对应 SAF 导入边界。
4. **待深化首选**：漫画大图缩放（OpenComic/什锦铺形态）、AMOLED 纯黑与墨水屏（baca./KOReader）、页脚剩余时间（liseur）、标签命名空间与组合筛选（TMSU/TagSpaces）、备份去重与版本化（restic/Kopia）。
