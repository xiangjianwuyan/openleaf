# OpenLeaf 0.64.0 UI 完整版三组验收

- 取证人：data01-e2e-qa
- 设备：真机 <真机序列号>（MuMu emitter-5554 全程未碰）
- APK：`deliverables/openleaf-0.64.0-ui-complete.apk` SHA `9e1c2bf23ddc6960fdf051447d3214cbe20403775d9e148d2fecacaff630df0d`，org.openleaf.reader / vc76 / 0.64.0，覆盖 Beta 未清数据；HEAD c561406
- 环境：初值超时 30000 / IME cyime；采样期超时 600000、IME 临时 xiaomi.type；收尾全部还原（超时 30000、IME cyime、TalkBack 原值 `com.miui.carlink/...FocusAccessibilityService`）
- 红线：不改源码、不提交 git、不动标准包/其他隔离包、不碰用户真实文件；push 的 mp4/srt 已清理。

## 总表

| 组 | 项 | 结论 |
|---|---|---|
| A | TalkBack 焦点回退（9 步表 + 三嵌套子面板 + 段落体检 release 隐藏） | **PASS** |
| B | V1 视频页 + 像素/字幕（req8303 起播 + 单一音轨字幕入口 + 字幕三段 + 静帧对齐） | **PASS**（音轨语义子项 BLOCKED：夹具无音轨） |
| C | Beta 冒烟 6 项回归 | **PASS** |

**「UI 完整版是否可替换 Beta 分发」结论：可以替换**（三组主路径全 PASS；B 组音轨语义因夹具无音轨不可触发，属夹具限制非 UI 缺陷，V1 用带音轨素材再验即可）。

---

## A. TalkBack 焦点回退（PASS）

- 前置：开启 `com.google.android.marvin.talkback/...TalkBackService`，`dumpsys accessibility` 显示 TalkBack + MiuiEnhanceTalkback 已绑定；原值 `com.miui.carlink/...FocusAccessibilityService`（已还原）。
- 口径：以 `uiautomator dump` 的 `focused="true"` 节点 desc 取证；**logcat 无 TTS 字幕，不编语音结论**。
- 导航：TalkBack 下 DPAD（`input keyevent 22/20/19`）聚焦、`input keyevent 66` 激活、`input keyevent 4` 关闭。

| # | 路径 | 实测 focused 节点 | 结论 |
|---|---|---|---|
| 1 | DPAD 到工具栏「更多」 | `text=更多 desc=更多阅读操作` | PASS |
| 2 | 更多→「阅读设置」 | 设置面板打开 | PASS |
| 3 | 关闭阅读设置 | `text=更多 desc=更多阅读操作` | PASS |
| 4 | 更多→阅读设置→「可视选项」 | 子面板打开 | PASS |
| 5 | 关闭可视选项 | `text=可视选项 · 字体、字号、主题 desc=可视选项`（父面板按钮） | PASS |
| 6 | 再关闭阅读设置 | `text=更多 desc=更多阅读操作` | PASS |
| 7 | 更多→一级「可视选项」→关闭 | `text=更多 desc=更多阅读操作` | PASS |
| 8 | 更多→一级「控制选项」→返回 | `text=更多 desc=更多阅读操作` | PASS |
| 9 | 更多菜单查「段落体检」 | 12 项无段落体检入口（release 隐藏） | PASS |
| 补 | 更多→阅读设置→「文本与网络」→关闭 | `text=文本与网络 · 编码、重排、预取 desc=文本与网络` | PASS |

- 关闭后「更多」均可二次激活打开，无回归。截图：`A-09-paragraph-hidden.png`、`A-01-focus-return-final.png`。

## B. V1 视频页 + 像素/字幕（PASS，音轨语义 BLOCKED）

- **入口（用户真实路径）**：发现页→「OPDS 目录/漫画源/音乐源」(CatalogActivity)→「音乐源/漫画源接口」→ `MediaSourceActivity`→「本地视频」按钮(req8303 SAF)→选中 `/sdcard/Download/synthetic-video.mp4`→进入视频页。**未 shell 直启、未从书库导入**。
- **新 UI**：视频页「来源与播放设置」区只有一个「音轨与字幕」入口（原两个平级按钮已合并）——`B-01-video-page.png`。
- **面板**：点开显示分组——音轨区「未检测到音轨」、字幕区「未加载字幕」+「选择字幕」按钮——`B-02-track-panel.png`。
- **字幕加载**：经 req8304 SAF 选 `synthetic-video.srt`，面板显示「已加载字幕：primary:/storage/emulated/0/Download…」——`B-03-subtitle-loaded.png`。
- **播放与静帧对齐**：点播放后以 adb shell 内循环 screencap 抓 40 帧，逐帧目视：
  - 00:01 帧：紫色背景 + 7 段数字 **2** + 黄色进度条 1/3 + 字幕「字幕A 安全区测试」→ 与 `frame-1000ms.png` 视觉标记一致（数字2/紫色/进度条1/3）；`B-06-play-1s-subtitleA.png`
  - 00:02 帧：暗红背景 + 数字 **3** + 字幕「ASCII SUB B 12345」→ 对应 2s 区间（字幕B 1.3–2.2s）；`B-07-play-2s-subtitleB.png`
  - 00:00 帧：数字 1/紫色/进度条短、无字幕（0–0.5s 无字幕，符合 SRT）；`B-05-play-0s.png`
  - 字幕均显示在画面底部安全区、无裁切；播放器控件未遮正文内容区。
  - 说明：播放器控件叠加在视频画面上，像素级 MAE 比对受控件遮挡不可行；以固定时间戳视觉标记（数字/背景色/进度条）+ 字幕文本做同时间戳对齐，结论为视觉一致。
- **音轨语义 BLOCKED**：本夹具无音轨（设备侧合成时仅视频轨），面板显示「未检测到音轨」而非「仅 1 条音轨，无需切换」原因文案；单/多音轨语义在纯视频夹具上无法触发，标记 BLOCKED（非 FAIL，非 UI 缺陷）。
- **已知限制**：字幕加载走 `setMediaItem` 重绑使进度归零（v2 §3.5 授权），按 team-lead 口径不计 FAIL。

## C. Beta 冒烟 6 项回归（PASS）

| # | 项 | 结论 |
|---|---|---|
| 1 | 安装与启动 | PASS（vc76/0.64.0，冷启动进书库，无签名冲突） |
| 2 | B 批三路径 | PASS（搜索 MARK 跳正文落点正确；索引过期改编码后旧命中清空；听书 TtsActivity 起播正常）`C-02-*.png` |
| 3 | EPUB 合并回归 | PASS（打开 2/2 章、上一页→1/2、下一页恢复，底部栏不遮正文）`C-03-epub.png` |
| 4 | 段落体检 release 隐藏 | PASS（见 A 组第 9 步） |
| 5 | 书库分组与封面 | PASS（「浏览与筛选」小标题、3 本、缺图占位正常）`C-05-shelf.png` |
| 6 | 基础稳定性 | PASS（连续操作无崩溃、force-stop 重开显示「上次阅读 EPUB·阅读位置 2」+继续阅读）`C-06-restart.png` |

## 收尾

- 清理：`/sdcard/Download/synthetic-video.mp4|srt` 及抓帧临时目录已删除（设备夹具保留在 `ol-data01-probe/` 原始合成产物）。
- 还原：超时 30000、IME cyime、TalkBack 原值；未装/卸包；仓库未提交（夹具相关未跟踪/修改文件状态与前轮一致）。
