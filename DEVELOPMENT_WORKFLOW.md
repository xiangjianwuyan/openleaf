# 主线检查与候选核对

## 评审输入

按[评审模板](.github/pull_request_template.md)记录查询时间、base、head、共同祖先及逐文件作用。没有共同祖先时先给出逐文件纳入与排除表，经确认后在目标基线上重放，重新检出验证。不要混用另一分支的版本、依赖、测试清单或构建产物。

## 自动检查

[工作流](.github/workflows/android.yml)先运行分类和汇总自测。PR 比较 `base...head`，push 比较 `before..head`。普通根目录和 `docs/` Markdown 可单独走 `docs`。仅当 Git 差异全为新增或修改，且只涉及 `报告/`、`交接/` 的 Markdown 和 `validation/evidence/` 的 JSON 时，才允许归档减量。归档[校验器](validation/validate_archive.py)检查非空内容、台账结构、状态和仓库内链接，允许离线的 `build/` 引用。归档混改、改名、删除、未知路径、比较失败、空差异和手动运行均走全量。校验通过不表示台账内的验收通过。

全量保留主线两组 JVM 测试、Debug 构建和 Lint，另执行 Android 单测任务、单独编译 `debug` 和 `androidTest`。当前调试探针在 `app/src/debug`；`androidTest` 缺少自有测试源时，不把生成代码的编译成功记作测试覆盖。主线没有 RN；引入 RN 时须同步评审工作流、依赖和分类策略。[Required checks](validation/require_checks.py)逐项核对分类、归档和必跑步骤，仅允许 `docs` 跳过构建。

每种模式都必须完成分类自测、归档校验和分类产物上传。归档脚本自行判断是否适用。全量模式还要求两组 JVM 测试、设备测试编译、Gradle 构建检查和 APK 上传均成功。汇总逐项检查步骤的实际结果，缺失、取消、失败或意外跳过都不能放行。

台账 JSON 不允许重复键、`NaN` 或正负 `Infinity`。`candidate.samePackageDeviceEvidence` 可省略或留空；填写时须使用仓库相对文件路径，`build/` 下的离线文件允许缺失。Markdown 校验忽略反引号或波浪线围栏内的示例链接。

```sh
python -B -m unittest discover -s validation -p 'test_classify_change_types.py'
python -B validation/classify_change_types.py --event pull_request --base <base-sha> --head <head-sha> --shadow
python -B validation/validate_archive.py build/change-gate/classification.json
gradle --no-daemon :app:compileDebugJavaWithJavac :app:compileDebugAndroidTestJavaWithJavac
```

## 启用与回退

首次接入默认影子全量：在真实 PR 对照 `change-classification` 的 `proposedMode`、`mode` 和各任务结果，核对失败、取消、缺少步骤及修复后成功的记录。确认目标分支已包含工作流、真实 PR 产生同名 `Required checks`、有可用评审人和管理权限，并保存原规则后，才在 `main` 追加该必需检查，保留其他规则并读回核对。只在确认无漏检后将仓库变量 `OPENLEAF_GATE_SHADOW` 设为 `false` 开启减量。漏检时先恢复 `true` 强制全量；撤回工作流前先恢复原保护规则和变量，避免等待不再产生的检查。

## 候选身份

按[台账模板](validation/evidence-template.json)记录候选 ref、完整提交 SHA、工作树快照（存在本地差异时必填）、工具链、包名、版本、ABI、bundle（如适用）及 APK 摘要。对照安装包与设备取证时的 APK SHA-256、输入身份和包名；替换输入、产物或证据不完整时不得沿用旧验收。仅治理变更不填虚构的设备或产物信息。设备验收按 [ADR-003](docs/adr/ADR-003-release-gates-and-baseline-first.md) 独立执行，发布须另行确认。
