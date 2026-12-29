# OpenLeaf 可视化工作流

此流程把 `validation/evidence/` 中的机器可读证据生成离线仪表盘，帮助查看每轮检查结果和当前交付链。生成器只读取 `.json` 证据，不运行测试或连接设备。默认自动发现不会扫描 `build/`；只有显式传入 `--input build/...json` 时，才会读取指定的构建目录 JSON 文件。

## 生成仪表盘

在 `OpenLeaf/` 项目目录执行：

```powershell
npm run visualize
```

也可直接调用脚本：

```powershell
python validation/visualize_workflow.py `
  --evidence-dir validation/evidence `
  --output-dir build/visualization
```

要临时加入尚未归档的一份 JSON 证据，重复传入 `--input`：

```powershell
python validation/visualize_workflow.py `
  --input build/status-1215/local-gate.json
```

自动发现只递归指定的证据目录，并排除路径中属于 `build/` 的目录。额外输入只接受 `.json` 文件；不存在的文件或非 JSON 输入会列为读取错误并令命令失败。APK、日志、图片等构建产物不会被当作证据读取。默认输出全部位于 `build/visualization/`：

- `workflow-dashboard.html`：离线状态页，含 Intake → Core → RN → Android → Device → Evidence 流程图、最新一轮状态统计、检查项和逐文件历史记录。
- `workflow-summary.json`：机器可读结果，保留每份证据自己的状态计数、最新证据、输入路径和读取错误。

## 如何登记一轮检查

从 [`validation/evidence-template.json`](../validation/evidence-template.json) 创建记录。`evidenceType` 使用 `verification` 表示产品验证，`daily-review` 表示工作区复盘。旧记录未声明类型时按 `daily-review-` 文件名前缀识别日报。日报只进历史列表，不替代最近的产品检查。

`date` 填项目日期（北京时间）。`workspace.snapshotAt` 是采集源码的时间，`workspace.checkedAt` 是检查完成时间，均用含时区的 ISO 8601 字符串，例如 `2026-12-28T14:30:00+08:00`。`workspace.commitOrSnapshotId` 填实际提交或[输入清单](../DEVELOPMENT_WORKFLOW.md)的 `snapshotId`。未采集的字段留空，不能用文件修改时间或当前时间补写历史。

## 如何解读

脚本把有效检查时刻换算为北京时间进行比较。只有日期的历史记录仍可单独代表最近的一天；如果最近一天存在多份候选且有缺失、无时区或非法的检查时间，或者最晚时刻并列，页面列出候选并标注“无法确定最新”。不按文件名决定先后，也不把快照采集时间当作检查完成时间。

读取 `workflow-summary.json` 时先检查 `latest`。能唯一确定时它是单份摘要；否则为 `null`，`latestChecks` 为空，`latestReason` 解释原因，`latestCandidates` 给出需要人工核对的文件。`documents` 仍逐份保留类型、快照标识和检查计数。没有产品记录时也不会把日报显示成通过。

状态仅使用 `PASS`、`FAIL`、`BLOCKED` 和 `NOT RUN`。未知状态按 `NOT RUN` 显示，并在检查备注中保留原值。JSON 无法解析时，生成的页面会列出读取错误且命令返回非零状态；没有任何 JSON 输入时，脚本提示后退出，不生成空白仪表盘。

最新证据的计数与历史证据分开显示，不把不同快照或不同验证批次累加成单一总数。`PASS` / `FAIL` 忠实展示证据文件中的单项记录；若台账保留了修复前失败和复测通过，它们会分别呈现。仪表盘不裁定最终门禁结论，需结合当轮汇总与原始证据判断，也不会把未执行的设备验收解释为通过。

在 `DEVELOPMENT_WORKFLOW.md` 的 Close 阶段，完成相关检查并保存机器可读证据后生成仪表盘；可在交付记录引用 `build/visualization/workflow-dashboard.html` 和 `workflow-summary.json`。细节仍以原始日志、证据 JSON 和设备记录为准。
