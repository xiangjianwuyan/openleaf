# OpenLeaf 0.64.0 Beta 正式包真机冒烟

- 取证人：data01-e2e-qa
- 设备：<真机序列号>（真机），MuMu emulator-5554 全程未碰
- Beta APK：`deliverables/openleaf-0.64.0-beta.apk`，SHA `bb11c086eb2b1a52f4142e574adc6c1a9fc3c05aa350e9f49d6c208ae7a903f0`，package `org.openleaf.reader`，versionCode 76 / versionName 0.64.0，正式自签名
- 源码 HEAD 9be81d4；超时采样期 600000（结束还原 30000）；IME cyime（未切换）
- 红线：不改源码、不提交、不动标准包/其他隔离包、不碰用户真实文件

## 总表（增量更新中）

| # | 路径 | 结论 | 截图 |
|---|---|---|---|
| 1 | 安装与启动 | PASS（已验证，见下） | `beta-smoke/01-launch.png` |
| 2 | B批搜索/听书/索引过期 | PASS（三项全过，见下） | `beta-smoke/02-*.png` |
| 3 | EPUB 合并回归 | PASS | `beta-smoke/03-*.png` |
| 4 | 段落体检 UI release 应不显示 | PASS（更多/阅读设置均无入口） | `beta-smoke/04-*.png` |
| 5 | 书库分组与封面 | PASS | `beta-smoke/05-*.png` |
| 6 | 基础稳定性 | PASS | `beta-smoke/06-*.png` |

## 1. 安装与启动（PASS）
- `adb install -r` Success，无签名冲突（真机原无标准包）。
- `dumpsys package org.openleaf.reader`：versionCode=76、versionName=0.64.0。
- `am start` 冷启动进书库，焦点 MainActivity，UI 正常渲染（「浏览与筛选」小标题、书库 tab、未分类文件夹 1 本），无崩溃、无签名/解析异常。

## 3. EPUB 合并回归（PASS）
- 本地生成最小合成 EPUB（2 章、mimetype stored、toc.ncx/spine 合规）push 到 ol-data01-probe → Beta 导入成功（书库 3 本）。
- 打开进 EpubActivity：`1 / 2 · 1/1 页 · 第一章 起始`；点下一页→`2 / 2 · 第二章 继续`，正文「分页显示测试段落，用于验证左右翻页与底部操作栏不遮挡正文」完整显示，底部操作栏 [2404,2548] 未遮挡正文 [1229,1625]。`03-epub-open.png` / `03-epub-nextpage.png`
- 切「纯文字/滚动」模式：章节标题与正文完整显示（[419,1698]），不被截断。`03-epub-scrollmode.png`

## 5. 书库分组与封面（PASS）
- 「浏览与筛选」小标题可见；搜索词 `test` 点「★ 珍藏」后仍保留（「在珍藏中搜索 · 找到 0 本」），0.49 回归通过。`05-filter-keyword.png`
- 封面墙 3 本书默认色块封面正常、无残留、无加载异常。`05-nocover.png`

## 6. 基础稳定性（PASS）
- EPUB 阅读页连续切字号 2 次 + 切主题 1 次 + 翻页 2 次，始终在 EpubActivity、无崩溃。`06-after-ops.png`
- `am force-stop org.openleaf.reader` 后重开：书库「上次阅读 Beta 合成 EPUB / EPUB · 阅读位置 2」+「继续阅读」按钮，位置保留。`06-restart.png`

## 总判定
6 项全 PASS，无崩溃/异常日志，Beta 0.64.0 正式包**可分发**。MuMu emulator-5554 全程未碰；标准包仅 Beta 自身（真机原无标准包，安装无签名冲突）；paragraphui062/perf064 未动；用户真实文件未碰。

## 收尾
超时 600000 → 还原 30000；IME 临时切 com.xiaomi.type 做输入 → 还原 cyime。
