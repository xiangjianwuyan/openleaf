---
name: openleaf-core-regression
description: 运行 OpenLeaf 纯 JVM core 回归和按变更面追加的导入、音频或安全专项测试，并生成可复核的通过计数与日志。
---

# OpenLeaf core 回归

## 何时使用

当改动触及 `core/`、解析、编码、定位、持久化策略、备份边界、路径安全、容量限制、音频/视频策略，或新增/修改 `core-tests/*Test.java` 时使用。它不能替代 Android 生命周期、RN 渲染或真实设备验收。

## 前置检查

- 使用 JDK 17；如工具链不同，记录真实版本。
- 在 `OpenLeaf` 根目录执行。`DigestExportTest` 编译时需要 `org.json`。干净检出时将 `ANDROID_HOME` 指向装有 SDK Platform 的目录，或通过 `ANDROID_JAR` 指定 `android.jar`。
- 先检查工作区是否有未完成改动，不删除既有 `build/`、`validation/` 或报告证据。
- 如果已有环境绑定的排除项，必须把排除原因写进记录；排除通过不等于全量通过。

## 执行

1. 运行自动发现的 core runner：

   ```powershell
   python validation/run-core-tests.py
   ```

   Runner 默认将 `CatalogProtocolTest.java` 列为排除项（依赖 Android runtime 和 `org.json`）；确认本轮 `results.json` 中的 `excluded` 字段，并在交付记录里原样说明。显式增加排除项时，每项都要有具体原因。不要把被排除的测试算入 PASS。若需保留已有结果，使用 `--output-dir build/<本轮名称>` 将新证据另存。

2. 解析、导入兼容性改动追加 `validation/run-import-compat-tests.sh`；音频 DSP、队列或播放策略改动追加 `validation/run-audio-tests.sh`。
3. 检查 `build/core-baseline/results.json`、`build/core-baseline/logs/` 和专项日志，不只看终端最后一行。
4. 本地和 CI 共用 `validation/run-core-tests.py` 的自动发现与执行逻辑；测试文件应符合 `core-tests/*Test.java` 命名规则。CI 直接运行该入口，不维护第二份测试清单。
5. 若新增测试没有被自动发现，修正测试目录或 runner，再重新执行；不要另建手写单测清单。`run-coretests.ps1` 依赖旧工作区工具路径，不作为便携的标准入口。

## 产物

记录实际命令、JDK 版本、`PASS/FAIL/TOTAL`、排除项、失败测试名和日志路径。默认机器可读结果为 `build/core-baseline/results.json`，临时编译产物留在 `build/`。

## 判定与停止条件

- 编译失败、任一未排除测试失败或超时，结果为 `FAIL`，停止向构建和设备门扩散。
- 依赖、JDK、临时目录或样本缺失导致无法执行，结果为 `BLOCKED`，记录原因和补证条件。
- 只有全量或明确记录的专项范围全部通过，才能写 `PASS`。
- 修复后重跑原失败测试、同一 core 契约的边界测试和受影响的共用入口。

## 相关资料

- [`validation/run-core-tests.py`](../../validation/run-core-tests.py)
- [`validation/run-coretests.ps1`](../../validation/run-coretests.ps1)
- [`validation/run-import-compat-tests.sh`](../../validation/run-import-compat-tests.sh)
- [`validation/run-audio-tests.sh`](../../validation/run-audio-tests.sh)
- [`DEVELOPMENT_WORKFLOW.md`](../../DEVELOPMENT_WORKFLOW.md)
