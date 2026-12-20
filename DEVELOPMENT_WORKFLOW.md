# OpenLeaf 开发工作流

更新时间：2026-12-14（Asia/Shanghai）

本文把 OpenLeaf 现有的开发、验证和交付约定收敛成一条主流程。仓库内的项目级 Skills 位于 [`skills/`](skills/)；它们是流程入口，已有脚本和测试是执行底座。

## 当前工作方式的判断

OpenLeaf 已经形成了较完整的证据链：

- 纯 JVM 逻辑集中在 `app/src/main/java/org/openleaf/reader/core/`，`validation/run-core-tests.py` 自动发现 `core-tests/*Test.java`，并输出 `build/core-baseline/results.json` 与逐测试日志。
- React Native 层由 `npm test`、`npm run typecheck` 和 `npm run bundle:android` 检查；CI 运行相同命令。
- Android 层有 Gradle 构建、Lint、instrumentation 和 MuMu/真机验收。
- `CONTRIBUTING.md` 和 `docs/adr/ADR-003-release-gates-and-baseline-first.md` 已经明确了 core-first、基线先行、三条体验门禁和“源码存在不等于设备通过”。
- `报告/`、`VALIDATION.md` 和交接单保留了大量真实失败、阻塞和限制，适合继续作为证据资产。

本地工作区可能是源码快照，也可能是完整的 Git 工作树。开始时确认 `git rev-parse --show-toplevel` 和 `git rev-parse --is-shallow-repository`，并以当前 `app/build.gradle`、锁文件及 Gradle Wrapper 为准。不同目录的版本号可能相同，依赖和 SDK 却不同。缺少 Git 元数据时，保留输入哈希并运行全量验证。

## 核心规则

**R1｜先定义问题，再决定手段。**

开始前写清预期、实际、触发条件、硬约束和可证伪的验收条件。根因是假设，必须用复现、日志或测试验证。需求会改变范围、验收或架构取舍时，先给出三种有实质差异的方案，比较收益、成本、风险和适用条件；需求明确的小改动直接执行。

**R2｜证据分层。**

纯策略、解析、编码、持久化和安全边界先用 core 测试证明；编译、资源和依赖用 Gradle/Lint 证明；Activity 生命周期、RN 渲染、手势、媒体会话和真实文件提供器必须用设备证据证明。源码存在、测试通过、构建成功和设备验收是四种不同结论，不能互相替代。

**R3｜core-first，UI 后接。**

能表达为确定性规则的逻辑放进纯 JVM core，并在接入 Activity 或 RN 前补边界测试。排版项继续遵守 `TypographyIntent` → `ReaderStyle`/`ReaderActivity` 与 `TypographyCss`/`EpubActivity` 的双端接线和双端测试。

**R4｜单一真源和入口对称。**

新增常量、偏好、状态、路由或文案时先找现有真源；改动后用 `rg` 全仓检查所有调用点、入口、冷启动恢复和回退路径。不能只修当前屏幕或当前会话路径。

**R5｜迁移类改动先采基线。**

入口、面板、布局、动画、导航和播放器控制区改动前，使用同一设备、同一夹具、同一起始状态采集基线。三条硬闸门分别是：高频动作点按次数不增加；显隐操作不导致正文、页面或播放位置跳动；既有能力逐项仍可达。基线采不到就标 BLOCKED，不能用源码或截图替代。

**R6｜设备操作必须隔离。**

设备命令必须显式带 `adb -s <serial>`；先核对设备、包名、版本、前台页面和安装包 SHA；默认不清应用数据、不触碰用户真实书库、不删除用户文件。使用 `qa-fixtures/` 或交接单指定的专用夹具，能用 `localreaderqa` 隔离包就不使用生产包。

**R7｜失败要分类，不能用重试掩盖。**

每项结果只能标记 `PASS`、`FAIL`、`BLOCKED` 或 `NOT RUN`。失败至少分类为代码、环境、素材、接口或场景误判；修复后重跑原失败项以及受影响的共用入口。保留原始失败证据，另写“修复后通过”，不要覆盖历史。

**R8｜证据必须可复现。**

记录实际命令、JDK/SDK/Gradle/Node 版本、设备 serial、APK SHA-256、夹具 SHA-256、测试计数、日志路径和限制。性能结论必须来自相同夹具、相同设备、相同统计口径的前后测量，不能从构建耗时或合并耗时推断运行性能。

**R9｜变更范围和发布边界明确。**

版本号、数据库/清单 schema、权限、依赖和发布状态都要单列。没有明确授权就不升版本、不发布、不生成签名包；交付记录必须明确“未发布”。生成的 `.class`、临时实验副本、SDK、签名和密钥不进入源码交付。

**R10｜先保护可回退性。**

在当前工作副本没有 `.git` 时，不做大范围重写或删除验证资产。源码、流程文档、CI 调整和交付记录分开成小批改动；重要基线和证据先落在 `validation/` 或 `报告/`，临时输出放在 `build/`。

**R11｜文档移动要闭合引用。**

删除、改名或移动流程文档前，用 `rg` 搜索所有引用方，并检查 README、学习路径、贡献指南、ADR 和 Skills 中的相对链接。文档内容更新后运行链接存在性检查，避免验证资产被删而入口仍指向旧文件。

**R12｜按路径选检查，未知情况跑全量。**

每次都运行分类和汇总。混合变更取并集。分类器故障、必跑项未执行或执行失败时，`Required checks` 必须阻断。设备验收独立取证。

**R13｜中文注释、职责清楚、文件可识别。**

新增或实质修改的自有源码按 [`docs/DEVELOPMENT_CONVENTIONS.md`](docs/DEVELOPMENT_CONVENTIONS.md) 添加完整且有用的中文注释；每个新增源码文件在文件头标明文件名、模块和职责。按 RN、Android 原生、纯业务逻辑、桥接与测试等既有边界拆分；在变更说明中逐个列出改动文件名及其作用。历史文件只在触及的逻辑范围内补充，不做无关的大规模翻译或搬迁。

## 主流程

### 1. Intake：建立变更简报

调用 [`openleaf-change-intake`](skills/openleaf-change-intake/SKILL.md)。

输出至少包含：

- 目标、预期和实际；
- 根因假设与需要验证的未知项；
- 影响面：RN、Android、core、数据库/备份、媒体、性能、设备；
- 入口和调用点清单；
- 验收 ID、证据类型和阻塞条件；
- 是否需要基线、专用夹具、schema/依赖/权限评审。

### 2. Design：选择最小充分改动

按 R3/R4 先确定单一真源和 core-first 边界，再决定 UI 接线。推演改动对调用方、迁移数据、备份格式、冷启动恢复、导航和媒体身份的后续影响，并列出最可能推翻首选方案的反例。涉及 UI 迁移时先冻结基线；涉及数据库、备份、编码、定位或媒体会话时先列兼容和回退路径。若取舍会改变范围或验收，执行 R1 的三方案比较。

### 3. Implement：实现和对称检查

先实现纯策略和边界测试，再接 Android/RN。改动后运行：

- 全仓 `rg` 检查所有入口、调用点、旧常量、冷启动恢复和回退；
- 检查新增测试是否会被 runner/CI 自动发现；
- 检查新增源码是否有中文文件头和职责注释，以及变更文件清单是否逐项写明文件名和作用；
- 检查生成 bundle、APK、报告和临时文件是否落在约定目录；
- 不清设备数据，不覆盖未完成工作，不删除历史证据。

### 4. Verify：按变更面执行验证

调用 [`openleaf-core-regression`](skills/openleaf-core-regression/SKILL.md)、[`openleaf-build-pipeline`](skills/openleaf-build-pipeline/SKILL.md) 和需要时的 [`openleaf-device-gate`](skills/openleaf-device-gate/SKILL.md)。

| 变更面 | 必跑 | 条件追加 |
| --- | --- | --- |
| core、解析、编码、持久化、安全、策略 | 全量 core runner | 导入、音频等相关专项 |
| RN/TypeScript | `npm test`、`npm run typecheck`、`npm run bundle:android` | 设备上的 RN 交互 |
| Android Java/Kotlin、资源、Manifest | `assembleDebug`、`testDebugUnitTest`、`lintDebug` | QA 构建、instrumentation、设备验收 |
| 入口、面板、布局、动画、导航、生命周期、媒体 | 上述自动化检查 | 基线 + 三条体验门禁 + 设备证据 |
| 性能、缓存、批量导入 | 相关 core/构建检查 | 固定夹具、设备、样本和统计口径的前后测量 |

自动化失败时停止向下游扩散；先分类并修复，再重跑。设备能力、素材或接口不足时直接记录 BLOCKED，并说明下一步补证方式。

### CI 变更类型门禁

[工作流](.github/workflows/android.yml) 在每次 push 和 PR 上运行[分类器](validation/classify_change_types.py)及门禁自测。完整检出后，PR 用 `base...head` 比较共同祖先到 PR 头部，push 用 `before..head` 比较提交前后。删除和重命名会保留旧路径。混合改动取并集，任一未识别路径触发全量。

| 改动 | 自动检查 |
| --- | --- |
| 仅根目录或 `docs/` 下的 Markdown | 分类、自测和汇总 |
| `core-tests/` | core |
| `reader/core/` 及 core runner 直接编译的辅助类 | core + Android |
| `rn-shell/`、`app/src/main/cpp/rn/` 启动代码或 `app/src/main/assets/index.android.bundle` | RN + Android |
| 主资源、debug 资源、JNI、其他 C++ 源码、`app/src/test/` 和 `app/src/androidTest/` | Android |
| 其他原生源码、Manifest、`app/libs/`、工作流、验证脚本、Gradle 和 CMake 构建配置、锁文件 | 全量 |
| 未知路径、空差异、无效或缺失提交、Git 比较失败、手动和定时任务 | 全量 |

core 使用共享 runner。RN 依次运行锁文件安装、测试、类型检查和打包。Android 执行 `assembleDebug`、`testDebugUnitTest`、`lintDebug`，再用 [APK 检查脚本](validation/check-rn-apk.py)核对包内 bundle 与各 ABI 的 RN 启动库，最后上传调试 APK。RN 和 Android 在同一任务中顺序执行，保证 APK 使用当轮生成的 bundle。仅运行 Android 时使用已提交的 bundle。所有 Android 构建都会先检查 bundle 存在且非空。core 可与应用任务并行。原生代码和 Manifest 同时被 JVM 与 RN 契约测试读取，因此默认全量。涉及 instrumentation 或设备行为时按 ADR-003 单独取证。

[汇总脚本](validation/require_checks.py) 核对每个任务及关键步骤的实际状态。有效的全量兜底可以正常通过。分类任务失败、自测失败、模式非法或缺失、任务取消、意外跳过、缺少 APK 都会阻止通过。不要在工作流顶层用 `paths` 过滤事件。

默认按路径执行。仓库变量 `OPENLEAF_GATE_SHADOW=true` 会保留建议模式并强制跑全量，移除该变量即可恢复按路径选择。首次启用时，先在影子模式中对照分类产物与全量结果。确认目标分支包含工作流、实际 PR 已产生 `Required checks` 且没有漏检后，再将本工作流的必需检查设为 `Required checks`。保留其他工作流的保护规则。手动运行和每周一北京时间 10:17 的默认分支回归均跑全量。复现命令见[构建 Skill](skills/openleaf-build-pipeline/SKILL.md)。

### 5. Close：形成可复核交付记录

调用 [`openleaf-evidence-ledger`](skills/openleaf-evidence-ledger/SKILL.md)。

自动检查完成、机器可读证据归档后，运行 [`可视化工作流`](docs/visual-workflow.md)（`npm run visualize`）生成 `build/visualization/workflow-dashboard.html` 和 `workflow-summary.json`。仪表盘逐份列出历史证据，最新一轮状态单独汇总；它不替代原始日志或设备验收。

报告放在 `报告/`，原始日志和机器可读结果放在 `build/` 或 `validation/`。报告必须区分已验证事实、推测、未执行和阻塞，并写明版本、设备、APK/夹具 SHA、命令、限制和发布状态。

## Skills 路由

| Skill | 触发条件 | 主要产物 |
| --- | --- | --- |
| `openleaf-change-intake` | 新功能、Bug、UX 迁移、架构或范围不清 | change brief、影响面、验收矩阵 |
| `openleaf-core-regression` | core、解析、持久化、边界、安全或容量改动 | core PASS/FAIL/TOTAL、JSON evidence、日志 |
| `openleaf-build-pipeline` | RN、TypeScript、Android、bundle、APK 或依赖改动 | 测试/构建结果、APK 身份和 SHA |
| `openleaf-device-gate` | UI、生命周期、媒体、真实文件提供器或发布候选 | 固定设备证据、门禁表、PASS/FAIL/BLOCKED |
| `openleaf-evidence-ledger` | 一轮工作完成、修复闭环或交付 | 变更报告、证据清单、限制和发布决定 |

项目 Skills 以仓库内 `skills/` 为版本化源。需要自动发现时，把对应目录复制到 `$CODEX_HOME/skills/`；不要同时维护两份内容。

## 工作流维护

### 每日 23:00 暂停、复盘与临时文件清理

本机每日 23:00（Asia/Shanghai）计划任务调用 [`validation/daily-review.ps1`](validation/daily-review.ps1)。报告写入 `报告/每日工作报告-YYYY-MM-DD.md`，机器证据写入 `validation/evidence/daily-review-YYYY-MM-DD.json`，暂停标记写入 `build/daily-review/PAUSE-YYYY-MM-DD.md`。项目工作每天 23:00 暂停；分散文件整理与目录治理默认于 23:10 开始，用户明确指定其他整理时间时按指定时间执行。项目工作开始前检查当天标记；存在时先阅读报告，停止启动新的项目工作，等日期切换后再继续。脚本不会终止运行中的进程或构建。

无 Git 元数据时，报告只能用文件修改时间列出工作线索，并明确不能确认完整 diff、提交和未提交状态；测试只从当天已有证据索引，计划任务不运行产品测试、不推断测试通过，也不能读取 Codex 对话。自动清理只删除 `build/` 目录中超过 30 天、经绝对路径校验的普通 `.tmp` 文件。其他可能过时的文件只列待人工复核，不删除报告、验证证据、源码、资产、缓存或构建中的其他文件。

`AGENTS.md` 负责引导到对应 Skill。流程规则、自动化命令和验收结果分别保存在本文、执行脚本和当轮证据中。引入新的跨层依赖时，同步更新路径分类和门禁测试。若出现漏检，先启用影子模式恢复全量检查，再用漏检路径补回归用例。
