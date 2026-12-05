# OpenLeaf 0.65.0 — v4 UI 版（三方向外观 · 四导航 · 扩展中心壳层）

> GitHub Release 草稿：Tag `v0.65.0`，Target `eb8ec053038f38313bd9c27377733a360510c4f5`，draft=true、prerelease=true。
> 资产：`openleaf-0.65.0-release.apk`，SHA-256 `5a6b29d3805341b9e0d6f56be42fb25f9f0f2a98bfef8c940700b85554b93d52`，6,093,762 B，`org.openleaf.reader` / versionCode 77 / versionName 0.65.0，Beta 自签名（apksigner verify：v2=true、1 签名者；v1=false 为 AGP 8.x 行为，minSdk 26 下不影响安装）。

这是 v4 设计落地版。相对 0.64.0（旧 UI），本版改变的是**整体外观和信息架构**，不是入口微调。

## 本版内容

- **三方向外观**：安静书房（A，暖绿）/ 效率工具（B，蓝）/ 内容画廊（C，深橄榄），在「我的 → 数据与设置 → 外观与阅读偏好」切换并持久化。方向只管 chrome（工具栏/面板/按钮/页脚/选中态）；阅读纸色、字号、行距、页边距继续由 `ThemePalette` 独立管理——切 C 深 chrome 不会把正文染深。
- **四导航**：书库 / 媒体 / 扩展 / 我的，替换原 5 项底栏。旧入口逐条兼容：发现→媒体（Legado/Catalog/MediaSource/LocalFiles 仍可达）、想法/记录/关于→我的、关于→应用插件→扩展；旧 tab=2 深链有可解释跳转，内容页无一级底栏。
- **书库与导入**：续读主卡（真实数据源 + 三条可靠性闸门）、六态文案、格式筛选；导入 N/M/K/H 计数对账、筛选不取消选择、取消不计失败、重试仅失败项。
- **阅读与媒体**：主栏固定「目录/排版/听书/更多」；排版草稿文案统一（取消零写入、应用一次、回原文语义位置）；TTS 与本地音频停止对象明确区分（`MediaSessionIdentity`）。
- **扩展中心壳层**：发现区只呈现真实边界（内置目录 / 本地 JSON、无在线市场），已安装区复用真实 `PluginStore` 与 `openleaf.text-audit` 路径。无假榜单、假安装、假权限入口、五个虚构插件。
- **对比度门禁**：角色按方向取值；B 方向 `muted/tint` 4.47 近失以门禁拦截；C 方向 warn/danger 底令牌化（v4 原型硬编码浅底 1.20:1 不可读的问题已修）。

## 验证结果

| 层 | 结果 |
|---|---|
| core 全量 | **93/93 PASS** |
| 全量 javac | **EXIT=0**（187 源文件） |
| apksigner | v2=true、1 签名者、指纹与 keystore 一致 |
| 真机 A-E | **全 PASS**：D0 基线、三方向真切换、四导航旧入口、扩展真实边界、不回归 |
| 三方向证据 | A/B/C 书库+阅读 chrome 截图 SHA 全不同，肉眼可辨；状态保留、正交阅读主题 |
| **正文严格像素 diff** | 同 TXT/章节 1/4/页锚 1%/22 号字，A/B/C 正文区逐像素 **differingPixels=0**，SHA 完全相同 |
| tab 单行断言 | 3 字号倍率 × 4 主题 12 组 PASS（每项 96×56dp、单行） |
| A11Y | 48dp 命中、TalkBack desc 完整、0.64 焦点回退继承 PASS |

## 已知限制（如实列出）

1. **空库态真机 BLOCKED**：Assets 内置样例书不随 `pm clear` 消失，设备侧造不出 0 本书环境；搜索无结果 / 筛选无结果 / 双零态均 PASS。空库 CTA 未在真机验证，不是 UI 缺陷。
2. **B 层插件执行机制未实现**：插件市场、七类贡献入口、细粒度权限执行、版本事务、安全模式、20→30 扩容均需另立工程；当前引擎仍为 schema 1 / txt-report、最多 20 插件、TXT/MD UTF-8 ≤1MiB。UI 没有假安装。
3. 此前既有：1000 本冷启动 P95 比 0.63.0 基线慢约 10.6%；ol037 历史备份本体仍缺（BLOCKED）；恢复后书 id 可能变化；旧备份未打包书文件本体的书恢复后不可读。
4. Beta 自签名密钥仅用于分发测试，不用于正式上架。

## 详细文档

- `CHANGELOG.md`（0.65.0 / vc77 条目）
- `deliverables/evidence-v4-ui/V4-ACCEPTANCE.md`（A-E 总表 + 16 张截图）
- `deliverables/evidence-v4-ui/V4-PIXEL-DIFF.md`（正文严格像素 diff）
- `deliverables/evidence-v4-ui/V4-EMPTY-STATES.md`（三态 + 空库 BLOCKED）
- `deliverables/OpenLeaf-v4-架构设计.md`、`deliverables/OpenLeaf-v4-工程实施规格.md`
