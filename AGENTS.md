# OpenLeaf agent instructions

今后凡文件名含“报告”字样的文件，无论格式，统一存放到项目根目录下的 [`报告/`](报告/)（`C:\Users\欧阳\Documents\ChatGPT\openleaf\OpenLeaf\报告`）。同时含“交接”和“报告”的文件也放在这里，可从交接目录链接到原件。

今后所有 OpenLeaf 项目交接方案统一保存到项目根目录下的 [`交接/`](交接/)。查找最新交接方案时优先查看该目录。

Before starting any project task, inspect the relevant source code, tests, and existing workflow or design documents. Trace existing entry points and search for reusable implementations; state whether suitable code can be reused, and only begin new implementation after confirming that no existing code fits. Delegate this initial project/codebase query to one ordinary-capability subagent, which should return a concise one-page report identifying the relevant areas and reuse findings.

If the same fault remains after two repair-and-verification rounds, stop ordinary implementation attempts and hand the issue to a specialist subagent for difficult changes. The specialist must first establish the current behavior and evidence. If a minimal fix is supported, apply it and replace obsolete code along the affected path, then verify the original failure and related callers. If the cause cannot be safely fixed with a minimal change, archive the diagnosis and evidence with a scoped refactoring proposal instead of continuing speculative patches.

## 每日 23:00 暂停与复盘

本机计划任务每天 23:00（Asia/Shanghai）运行 [`validation/daily-review.ps1`](validation/daily-review.ps1)，在 `报告/` 生成当日报告，在 `validation/evidence/` 生成机器证据，并在 `build/daily-review/` 写入当天的 `PAUSE-YYYY-MM-DD.md`。项目工作每天 23:00 暂停；分散文件整理与目录治理默认于 23:10 开始，若用户明确指定其他整理时间则按指定时间执行。开始项目工作前检查当天暂停标记；标记存在时，不启动新的实现、构建或设备验证，先阅读报告并等到日期切换。正在运行的命令在安全边界收尾，不强制终止进程。

日报脚本无法读取 Codex 对话或未保存工作，只能按文件修改时间列线索、索引当天已有 JSON 验证证据。无 Git 元数据时必须保留这一限制，不得将时间清单表述为确定的代码 diff。自动清理严格限于 `build/` 中超过 30 天、路径校验通过的普通 `.tmp` 文件；不得自动删除源码、报告、验证历史、资产、缓存或其他类型文件。其他疑似过时项只列为人工复核候选。

Before making a substantive change, read [`DEVELOPMENT_WORKFLOW.md`](DEVELOPMENT_WORKFLOW.md) and the relevant ADRs. Use the project Skills under [`skills/`](skills/) for repeated workflows:

- New feature, defect, migration, or unclear scope: `openleaf-change-intake`.
- Core, parsing, persistence, security, or capacity change: `openleaf-core-regression`.
- RN, TypeScript, bundle, Android, or APK change: `openleaf-build-pipeline`.
- UI, lifecycle, media, or real file-provider behavior: `openleaf-device-gate`.
- Completed implementation, fix, or QA round: `openleaf-evidence-ledger`.

所有新增或实质修改的项目源码都遵循[`docs/DEVELOPMENT_CONVENTIONS.md`](docs/DEVELOPMENT_CONVENTIONS.md)：使用完整且有信息量的中文注释；每个新增源码文件的文件头注明文件名、模块和职责；按清晰的功能与分层边界组织代码；并在变更说明中逐项列出改动文件名及作用。React Native、Java、Kotlin 和测试代码均适用。无需机械翻译或搬动未触及的历史代码、生成代码和第三方代码。

Preserve existing work and evidence. The current source workspace may not contain Git metadata, so never assume `git diff` or Git rollback is available. Keep generated output under `build/`. Use isolated QA fixtures and an explicitly selected ADB serial; never clear user data or operate on a personal library as a test fixture.
