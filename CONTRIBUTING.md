# 参与贡献

请先阅读 README 的功能概览，以及 [docs/USAGE.md](docs/USAGE.md) 中的使用规则与格式边界。提交问题时说明 Android 版本、设备型号、操作步骤、预期与实际结果。若提供有问题的文件，请使用可公开授权的最小样本，不要上传私人书库。

完整开发流程见 [`DEVELOPMENT_WORKFLOW.md`](DEVELOPMENT_WORKFLOW.md)。重复流程已拆成项目级 Skills，位于 [`skills/`](skills/)；需求澄清使用 `openleaf-change-intake`，core 回归使用 `openleaf-core-regression`，构建使用 `openleaf-build-pipeline`，设备验收使用 `openleaf-device-gate`，交付记录使用 `openleaf-evidence-ledger`。

Pull request 使用 [评审模板](.github/pull_request_template.md)。提交前写清 base/head/共同祖先、变更文件作用、工作区快照或提交 SHA、验收 ID、原始失败和修复后证据、回退步骤及发布边界。远端分支保护和 Required checks 只能以仓库设置与实际 PR 结果为准；本地分类通过不代表远端保护已启用。

新增或实质修改源码时，使用中文注释说明文件和关键逻辑的职责，并在变更说明中逐个列出文件名及作用；新增代码按现有功能模块和平台边界拆分。详细约定与 Java、Kotlin、TypeScript 示例见 [`docs/DEVELOPMENT_CONVENTIONS.md`](docs/DEVELOPMENT_CONVENTIONS.md)。

开发环境与 [CI](.github/workflows/android.yml) 对齐，使用 Node.js 22.x（至少 22.13.0）、npm、Python 3.12、JDK 17、Android SDK Platform 37.0 和 Build Tools 37.0.0。RN 启动入口依赖 NDK 27.0.12077973 和 CMake 3.22.1。项目使用 Gradle Wrapper 9.4.1 和 AGP 9.2.1 内置的 Kotlin 支持。`minSdk 26`、`targetSdk 35`、`compileSdk 37` 与版本号以 [app/build.gradle](app/build.gradle) 为准。使用 API 26 不提供的 Java 标准库方法前，需配置并验证 desugaring。

按变更面选择验证层。core、解析、路径校验和数据持久化变更应增加实际边界测试。新增核心测试遵循 `core-tests/*Test.java` 命名规则，本地与 CI 共用自动发现脚本。界面和生命周期变更按 [开发工作流](DEVELOPMENT_WORKFLOW.md) 执行基线和设备门禁。

请保持变更范围清晰，勿提交生成文件、SDK、Gradle缓存、签名、访问令牌或受版权限制的书籍。新增依赖请说明用途及版本。提交前请确认有权提供所提交的内容。

## 构建与测试

[变更类型门禁](DEVELOPMENT_WORKFLOW.md#ci-变更类型门禁)会合并各类改动的检查范围。未知路径和缺少比较基线时跑全量。修改 CI 时按[构建 Skill](skills/openleaf-build-pipeline/SKILL.md)复现分类并核对 `Required checks`。core 的 `DigestExportTest` 需要 `ANDROID_HOME` 下的 SDK Platform 或 `ANDROID_JAR` 指定的 `android.jar`。

首次阅读 `LEARNING_PATH.md`（一页学习路径）与 `docs/adr/`（关键决策的为什么）。

Windows 下核心测试无需模拟器，可直接运行自动发现的纯 JVM 回归：

```powershell
python validation/run-core-tests.py
```

以下步骤适用于含 RN 的工作树。原生 `main` 的工具链、影子模式和必需检查见[两条开发线的区别](DEVELOPMENT_WORKFLOW.md#ci-变更类型门禁)。首次构建或锁文件变化后运行 `npm ci`。RN 变更先运行以下检查。Android 宿主读取 APK 内的 bundle，Gradle 不会自动刷新它。

```powershell
npm test
npm run typecheck
python -B validation/check_rn_bundle.py
```

提交前执行 `python -B validation/check_rn_bundle.py`。该命令和 Windows ASCII QA、CI 的应用构建一致：在 `build/` 下的独立空目录重打包并比较 SHA-256，保留原始输入。若不一致，先核实 Node 版本和锁文件安装，再执行 `npm run bundle:android` 并审查差异。不要在检查前自动覆盖原文件。

所有生成 APK 的 CI 任务均安装锁定依赖并检查源码与 bundle；仅 Android 的任务仍跳过 RN 单测和类型检查。Gradle 使用通过比较的输入，构建后由 `validation/check-rn-apk.py` 核对包内字节和原生库。需要 MOBI 时按 [设备测试说明](TESTING.md) 启用专项验库。

Android 变更执行 Debug 构建、单元测试和 Lint。若同时修改了 RN，先完成上述打包。

```powershell
.\gradlew.bat --no-daemon :app:compileDebugAndroidTestJavaWithJavac :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
python validation/check-rn-apk.py
```

默认 Debug 按 ABI 拆包。设备验收使用 `-PlocalReaderQa` 构建的独立包 `org.openleaf.reader.localreaderqa`，详见 [构建说明](docs/BUILD.md)和[设备测试说明](TESTING.md)。单测与构建结果不能替代设备验收。

## 新增排版项的流程

`core/TypographyIntent.java` 是纯文字页与 EPUB 图文页排版意图的唯一真源。新增排版项时：先在 `TypographyIntent` 加档位、默认值与迁移规则；再分别接到 `ReaderStyle`/`ReaderActivity` 与 `TypographyCss`/`EpubActivity`；最后补 `core-tests/TypographyIntentTest` 与 `TypographyCssTest` 断言。禁止只在某一端新增偏好键——字号上限、行距档位与计数文案都曾因此漂移。

## 体验改动的三条门禁

改动入口、面板、布局、动画等"迁移类"内容时，除构建与 core 测试外，还要过三条硬闸门：

1. 高频动作达到点按目标（对比迁移前后同一起始状态的次数，不得增加）。
2. 显隐工具/开关面板不导致正文、漫画页或播放位置意外跳动。
3. 既有能力逐项对照无丢失（入口位置可变，行为与可达性不可丢）。

细则、基线与独立签字要求见 `DEVELOPMENT_WORKFLOW.md` 与 `docs/adr/ADR-003-release-gates-and-baseline-first.md`。改动前先采基线；采不到标阻塞，不用源码说明冒充实机证据。

## 一个反复验证过的经验

core 全绿不代表 UI 可用。改某一处时，全仓 grep 所有调用点与入口对称检查（0.33 路由漏改、0.46 AMOLED 冷启降级都源于此）。详见 `LEARNING_PATH.md` 第 3、4 步。
