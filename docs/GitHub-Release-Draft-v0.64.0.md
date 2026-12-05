# OpenLeaf 0.64.0 — UI 完整版（B 批阅读闭环 + EPUB 修复 + UI 完整化）

> GitHub Release 草稿已创建：Release ID `461316865`，Tag `v0.64.0`，Target `9952e616a53cdf9ea7b0bed64fbaac673743f8d4`，draft=true、prerelease=true、published_at=None。编辑地址：`https://github.com/xiangjianwuyan/openleaf/releases/tag/untagged-cf7fe6a0809a3e8c643c`。已上传资产 `openleaf-0.64.0-ui-complete.apk`（asset id `803320824`，6,069,988 B，state=uploaded，digest `sha256:9e1c2bf23ddc6960fdf051447d3214cbe20403775d9e148d2fecacaff630df0d`）。
> 推荐分发资产：`openleaf-0.64.0-ui-complete.apk`（SHA-256 `9e1c2bf23ddc6960fdf051447d3214cbe20403775d9e148d2fecacaff630df0d`，6,069,988 B，org.openleaf.reader / vc76 / 0.64.0，Beta 自签名）。
> 备用资产：`openleaf-0.64.0-beta.apk`（SHA-256 `bb11c086eb2b1a52f4142e574adc6c1a9fc3c05aa350e9f49d6c208ae7a903f0`，功能相同但缺少 V1 视频页与焦点回退）。

这是把 B 批阅读闭环、EPUB 0.63.1 修复、段落体检试用 UI，以及 v2 UI 优化最后两块（V1 视频页、无障碍焦点回退）合并成一个的可分发版本。

## 本版内容

- **阅读闭环（B 批）**：搜索/阅读/听书三入口共用文本索引身份（bookId + 内容 SHA + 编码 + 分章规则），搜索结果携带作品级 UTF-16 偏移；索引变化后旧结果不猜跳，TTS 播放中锁定开书时索引；书库加「浏览与筛选」分组、封面每页≤4 解码 + LRU≤8 + 缺图占位；「更多」面板上提字号/主题/可视/控制一级入口。
- **EPUB 0.63.1 修复**：图文阅读器左右分页与跨章回翻、底部操作栏不遮正文（宽视口 + 按可用高度取整）、正文 XHTML 有界容错修复（OPF/container/NCX 仍严格）、资源 URI 原始空格转 `%20`、XML 报错带 ZIP 内文件名。
- **段落体检试用 UI**：debug 构建中的试用入口，release 构建中正确隐藏；仅点按后分析。
- **v2 UI 完整化**：
  - **V1 视频页**：音轨/字幕两个平级按钮合并为单一「音轨与字幕」分组面板；单音轨给原因文案、字幕显示当前名、字幕授权失效单独提示。
  - **无障碍焦点回退**：面板关闭后 TalkBack 焦点回到打开它的按钮（含嵌套子面板）；不改任何现有方法签名，dismiss 回调只读创建面板时的快照。

## 验证结果

| 层 | 结果 |
|---|---|
| core 全量 | **89/89 PASS** |
| 跨入口插桩 | **5/5 PASS** |
| 全量 javac | 180 源文件、EXIT=0 |
| 签名 | apksigner verify：v2=true、1 签名者、指纹与 keystore 一致 |
| 真机 Beta 冒烟 | **6/6 PASS**（安装、搜索/听书/索引过期、EPUB 回归、段落体检隐藏、书库分组封面、稳定性+重启位置保留） |
| 真机 UI 完整版三组 | **A/B/C PASS**（TalkBack 9 步焦点回退、V1 视频起播与字幕静帧、Beta 冒烟回归） |

## 升级注意与已知限制

1. **自签名 Beta**：密钥 `app/release-beta.jks`（别名 openleaf-beta）仅用于分发测试，不作为正式上架签名。若已装 0.63 debug 包，因签名不同需先卸载（会清空书库）；覆盖本版 0.64 Beta/完整版不会清数据。
2. **1000 本大书库冷启动**：P95 比 0.63.0 基线慢约 10.6%（统一脚本轮 1.1059，阈值 1.10），热启动 PASS。作为 Beta 残留风险接受。
3. **V1 视频**：音轨语义未验（合成夹具无音轨）；字幕加载走 `setMediaItem` 重绑会让播放进度归零，按 v2 §3.5 只记录基线不修。像素级 MAE 因播放器控件叠加不可行，改用固定时间戳视觉标记 + 字幕文本对齐。
4. **此前既有**：恢复备份后书 id 可能变化；ol037 历史备份本体仍缺（BLOCKED）；旧备份未打包书文件本体的书恢复后不可读。
5. minSdk 26 / targetSdk 35；debug 包在 Android 15+ 的 16 KB 对齐警告来自 0.63 已有的预编译 MOBI 原生库，与本次改动无关。

## 详细文档

- `CHANGELOG.md`（0.64.0 / vc76 条目）
- `deliverables/OpenLeaf-B批-交付与门禁报告.md`
- `deliverables/evidence-b064-device/BETA-SMOKE.md`
- `deliverables/evidence-b064-device/UI-COMPLETE-SMOKE.md`
- `deliverables/evidence-b064-device/perf-1000.md`
