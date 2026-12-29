# 验证记录

本文件是验证入口，不再逐次追加流水；按需要进入对应记录。

| 内容 | 入口 |
| --- | --- |
| 设备冒烟闸门、隔离 QA 包与体验迁移门禁 | [TESTING.md](TESTING.md) |
| 开发流程、变更分类与验收要求 | [DEVELOPMENT_WORKFLOW.md](DEVELOPMENT_WORKFLOW.md) |
| 按日期整理的评估、验收与未通过项 | [报告/README.md](报告/README.md) |
| 回归脚本、构建/APK 校验与机器证据 | [`validation/`](validation/) |
| 离线验证状态页（`npm run visualize`） | [docs/visual-workflow.md](docs/visual-workflow.md) |
| 2026-11 早期验证原文（0.6–0.10 时期） | [docs/archive/VALIDATION-2026-11-20.md](docs/archive/VALIDATION-2026-11-20.md) |
| 更早版本发布说明 | [docs/archive/releases/](docs/archive/releases/) |

## 如何判断「通过」

- 结论必须对应具体的提交/快照、安装包 SHA-256、命令输出或设备与夹具；「源码存在」「core 测试通过」「Lint 通过」都不等于设备验证通过。
- 缺少设备、授权或样本时标记 `BLOCKED` 并说明补证条件，不用推断、旧截图或其他设备的结果替代当前候选。
- 历史报告只证明其标注版本与环境的结果，不代表当前工作树或未来构建。
- 发现失败时保留原始失败证据；修复后另记复验结果，不覆盖失败记录。

## 当前状态

- 版本以 [app/build.gradle](app/build.gradle) 为准：`0.72.0`（versionCode 84），内部测试版，未发布到应用商店。
- 最近评估与验收报告集中在 [报告/](报告/)；具体版本、设备、通过/未通过项以对应报告和机器证据为准。
- 了解项目阶段与已知风险，可从 [2026-12-29 源码与完成度评估报告](报告/OpenLeaf项目源码与完成度评估报告-2026-12-29.md) 与 [技术栈评估与优化方案](报告/OpenLeaf技术栈评估与优化方案-2026-12-29.md) 开始。
