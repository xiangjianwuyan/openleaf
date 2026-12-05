# OpenLeaf 0.66.0 — B 层先决条件 ①②（权限边界）

> GitHub Release 草稿：Tag `v0.66.0`，Target `85023cc`，draft=true、prerelease=true。
> 资产：`openleaf-0.66.0-release.apk`，SHA-256 `baf20ef7c896e937c310c8ef11664443bcb0be3bbfb0083feec7745668a26cbe`，`org.openleaf.reader` / versionCode 78 / versionName 0.66.0，Beta 自签名（apksigner v2=true；v1=false 为 AGP 8.x 行为，minSdk 26 下不影响安装）。
>
> 本版继承 0.65.0 的全部 v4 UI（三方向外观、四导航、扩展中心壳层），新增 B 层先决条件 ①② 的内部工程能力。**没有新增用户可见 UI**——B 层生命周期 UI 仍受 ③④⑤ 约束未解封。

## 本版内容

### ① 宿主执行契约定稿

- 首个受控能力 = `paragraph-inspect` 段落体检：复用现有纯 JVM `ParagraphInspection`，零新增 core 类、零新权限面；
- 首批白名单恰好 2 个：`txt-report` + `paragraph-inspect`，不设占位；
- 5 秒软超时（可调 3–10s）、8 类失败分类、schema2 并存兼容读 v1、**不引脚本运行时**；
- 参数只开放 `longParagraphPoints`（100–2000，默认 500），不开放正则/任意文本；默认 500 与现有实现逐字一致，不影响 I2 试用 UI。

### ② 权限真实可执行边界

`PluginBoundary.java` 把"真实访问边界"从散落文案变成可单测的机器事实：

- 纯 JVM 单一真源：8 类 `FailureKind`、L1 数值常量、封闭白名单、阈值解析、失败工厂、`classify()`、L4 文案；
- 文案别名化到单真源，安装确认/详情/结果页调用方零改动；强制点接真实失败分类，不靠中文 message 反推；
- **不做假控制**：无权限勾选/授予/沙箱已启用 UI；清单禁 `permissions` 字段；
- 17 项边界真值表逐项标注「代码强制 vs 仅文案」。最诚实的一项：文件类型 TXT/MD 是**用户意图文案、无 MIME 门禁**（代码 `setType("*/*")`，真实判据 UTF-8 可解码 + 无二进制控制符）；
- QA 8 步真机取证脚本随包交付，默认 MuMu 模拟器、真机仅兜底。

## 验证结果

| 层 | 结果 |
|---|---|
| core 门禁 | 93 → **94 PASS**（新增 `PluginBoundaryTest`）；另有 1 项 `DigestExportTest` FAIL 为 0.65.0 既存测试夹具缺口（缺 `ChapterSurvey` 桩），合并前后均已复现，非本版引入 |
| 全量 javac | **EXIT=0** |
| apksigner | v2=true、1 签名者 |
| 真机（B2） | 6 步 PASS / 2 步 BLOCKED：SAF 授权撤回与 `file://` scheme 在模拟器无法构造，如实标注 |
| 真 FAIL → 修复 | 1MiB+1 文档曾落 `RUNTIME_ERROR` 而非 `INPUT_TOO_LARGE`；根因是流式计数强制点未接失败分类，修复后三种超限文档（1MiB+1、多行等长、2MiB）全部弹 `INPUT_TOO_LARGE`，坏 UTF-8 仍落 `RUNTIME_ERROR` 未修过头 |
| 无假权限 UI | uiautomator 实测可点击项仅取消/安装，checked 全 false |

## 已知限制（如实列出）

1. B 层 P1-B（市场/发现）、P2-B（生命周期 UI）、P3-B（30 插件）仍受 ③④⑤ AND 约束未解封；**「权限授予 UI」永不进 APK**——宿主无法真实执行 finer 数据域限制，不是等 ③④⑤ 就能解锁的功能。
2. 坏 UTF-8 / 二进制控制符当前落 `RUNTIME_ERROR`（设计目标 `DECODE_ERROR`/`BINARY_CONTENT`）；强制点在 `PluginTextReport.java`，本批按范围未改。
3. `paragraph-inspect` 文案已就位，但本分支无实例 capability 触发（schema2 解析属后续实现）。
4. `DigestExportTest` 夹具缺口（缺 `ChapterSurvey` 桩）为 0.65.0 既存问题，建议单独立项修。
5. 此前既有：1000 本冷启动 P95 +10.6%、ol037 历史备份本体仍缺（BLOCKED）、恢复后书 id 可能变化、旧备份未打包书文件本体的书恢复后不可读。

## 仓库操作说明（诚实披露）

本版发布前主工作区因误操作被删除，已从 GitHub + 源码包恢复：

- main 侧原 5 个本地提交合并为恢复提交 `345372d`；B2 侧 5 个提交合并为恢复提交 `6c839e5`；`5c20309` 为合并提交，远端 main 已同步；
- 源码逐文件核对一致（main 609/609、B2 8/8 字节相同），但**逐提交历史粒度无法还原**；
- 两批并发 worker 的在途 WIP 已 stash 保留，未纳入本版。

## 详细文档

- `CHANGELOG.md`（0.66.0 / vc78 条目）
- `deliverables/OpenLeaf-B层-宿主执行契约草案.md`（① 定稿）
- `deliverables/OpenLeaf-B层-权限边界工程设计.md`（② 定稿，431 行）
- `deliverables/evidence-b2-ui/B2-ACCEPTANCE.md`（8 步真机总表 + 截图）
- `deliverables/openleaf-0.66.0-merged-85023cc-source-docs-20261130.zip`（合并后源码包）
