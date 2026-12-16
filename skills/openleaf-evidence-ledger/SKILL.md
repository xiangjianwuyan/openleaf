---
name: openleaf-evidence-ledger
description: 将 OpenLeaf 一轮开发、修复或验收整理成可复核的变更台账，区分事实、推测、阻塞、未执行和发布状态。
---

# OpenLeaf 证据台账

## 何时使用

每轮实质开发、Bug 修复、设备验收、性能对比、版本候选或修复闭环完成后使用。小型文字修正可以只在任务记录中保留简短结果，但仍需说明是否验证。

## 输入

收集本轮实际执行的命令和输出、变更文件、测试计数、设备信息、APK/夹具 SHA、原始失败证据、修复后证据、已知限制和发布授权。不要从旧报告复制当前结果。

## 记录格式

报告建议放在 `报告/<主题>-YYYY-MM-DD.md`，机器可读证据放在 `validation/evidence/<主题>-YYYY-MM-DD.json`，临时日志和编译结果放在 `build/`。以 [`validation/evidence-template.json`](../../validation/evidence-template.json) 为共同字段模板，为本轮填写 JSON 证据，再从该文件撰写 Markdown 摘要。Git 不可用时写明 `gitAvailable: false`，用工作区路径/源码快照标识及文件 SHA 说明基线；不要伪造 commit。

## 执行

1. 先引用机器可读结果和原始日志，再写人类可读结论；模板中的空值只能在实际采集后填写，未知值保持空并在限制中说明。
2. 对每项验收保留命令、环境、结果和证据路径；失败证据不删除。
3. 把设备/素材/接口不足写成 `BLOCKED`，把尚未执行写成 `NOT RUN`，不要合并为“通过”。
4. 对修复闭环同时记录原始失败和修复后通过，注明重跑了哪些共用入口。
5. 明确是否改版本、schema、权限、依赖、签名和发布状态；没有授权就写“未发布”。

## 判定

台账缺少命令、环境、版本、结果或限制时不算完成。报告中的“已验证”只能由同轮证据支持；源码存在、构建成功或旧版记录不能填充设备验收项。

## 相关资料

- [`DEVELOPMENT_WORKFLOW.md`](../../DEVELOPMENT_WORKFLOW.md)
- [`报告/README.md`](../../报告/README.md)
- [`validation/run-core-tests.py`](../../validation/run-core-tests.py)
- [`docs/adr/ADR-003-release-gates-and-baseline-first.md`](../../docs/adr/ADR-003-release-gates-and-baseline-first.md)
