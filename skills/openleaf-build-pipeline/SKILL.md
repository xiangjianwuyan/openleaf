---
name: openleaf-build-pipeline
description: 按 OpenLeaf 的 RN、TypeScript、Android 和 QA 包变更面运行一致的本地验证，并核对构建产物身份和 SHA-256。
---

# OpenLeaf 构建流水线

## 何时使用

当改动触及 `rn-shell/`、TypeScript、bundle、Android Java/Kotlin、资源、Manifest、Gradle、依赖、JNI 或 QA 构建时使用。构建通过不代表设备体验通过；后者使用 `openleaf-device-gate`。

## 前置检查

- 从 `app/build.gradle` 读取 `versionName`、`versionCode`、`compileSdk`、`targetSdk` 和 applicationId。
- 使用仓库 Wrapper（Windows 为 `gradlew.bat`，Unix 为 `./gradlew`）和 JDK 17；记录 Node、npm、TypeScript、Gradle 实际版本。
- 不用历史文档中的旧版本或旧设备参数覆盖当前构建文件。

## 执行

以下命令适用于有 `package.json` 的 RN 工程；原生 `main` 按目标分支工作流验收。首次构建或锁文件变更后运行 `npm ci`。RN/TypeScript 变更先执行下列命令，再构建 Android。

```powershell
npm test
npm run typecheck
python -B validation/check_rn_bundle.py
```

CI 构建 Android 前执行 `npm ci` 和独立重打比对，选中 RN 时另跑测试及类型检查。保留原始输入；只有确认需要更新时才运行 `npm run bundle:android`、审查差异并重新比对。core 回归调用 `python validation/run-core-tests.py`。

Android 构建前检查 `app/src/main/assets/index.android.bundle` 存在且非空。仅 Android 变更可使用已提交的 bundle。若启用了 `externalNativeBuild`，按 `app/build.gradle` 的版本安装 NDK 和 CMake。

只检查代码、单测和 Lint 时使用编译任务。CI 全量构建另执行 `:app:assembleDebug` 和 APK 校验。

```powershell
.\gradlew.bat --no-daemon :app:compileDebugAndroidTestJavaWithJavac :app:testDebugUnitTest :app:lintDebug --console=plain
```

默认 Debug 构建后运行 `python validation/check-rn-apk.py`，核对四种 ABI 的运行库及包内 bundle。Windows 中文路径出现 Prefab `CXX1429` 时，可用 `python validation/build-android-windows.py` 执行临时盘符下的 Gradle 检查。

需要设备验收时按[设备测试说明](../../TESTING.md)选择 ABI；Windows 模拟器完整阅读冒烟使用：

```powershell
.\validation\build-current-ascii-android.ps1 -TargetAbi x86_64 -RequireMobi
```

此脚本已构建设备测试 APK。基础冒烟只安装应用包；按变更面追加指定 instrumentation。安装前后核验清单、包名、ABI 和 APK 摘要。

## 变更类型门禁

先按[工作流](../../DEVELOPMENT_WORKFLOW.md#ci-变更类型门禁)核对影响面。改动路径规则、CI 或汇总逻辑时，在项目根目录运行门禁自测。完整 Git 仓库可再传入两个完整提交 SHA 复现 PR 分类。

```powershell
python -B -m unittest discover -s validation -p 'test_*.py' -v
python validation/classify_change_types.py --event pull_request --base <base-sha> --head <head-sha>
python -B validation/validate_archive.py build/change-gate/classification.json
```

push 使用 `--event push`。没有 Git 元数据时用 `--paths-file <文件>` 读取 UTF-8 JSON 路径数组，例如 `["rn-shell/index.js"]`，路径采用仓库相对路径和 `/`。追加 `--shadow` 可保留建议模式并选择全量。核查 `build/change-gate/classification.json` 的 `mode`、`reason`、`paths`，特别检查删除、改名两端和跨层契约。无可信差异就运行全量。分类任务本身失败时，即使其他任务通过也应判 `FAIL`。

## 产物核对

记录 bundle、APK 和报告的绝对路径。对最终 APK 记录包名、版本、文件大小和 SHA-256；确认安装测试使用的 APK 与本轮源码构建产物一致。若 bundle 是源码交付物，重打包后检查变更是否仅来自本轮源码和预期生成内容。

## 判定与停止条件

- npm、TypeScript、bundle、编译、单测或 Lint 任一失败，结果为 `FAIL`，先修复再进入设备验收。
- 缺少 Node、JDK、SDK、依赖或签名材料导致无法执行，结果为 `BLOCKED`；QA 构建不应要求正式发布签名。
- 构建成功只证明构建链通过，不能代替 UI、生命周期、媒体会话或真实文件提供器证据。

## 相关资料

- [`package.json`](../../package.json)
- [`app/build.gradle`](../../app/build.gradle)
- [`.github/workflows/android.yml`](../../.github/workflows/android.yml)
- [`CONTRIBUTING.md`](../../CONTRIBUTING.md)
- [`DEVELOPMENT_WORKFLOW.md`](../../DEVELOPMENT_WORKFLOW.md)
