---
name: openleaf-device-gate
description: 对 OpenLeaf 的 UI、生命周期、媒体、真实文件提供器和发布候选执行固定设备验收、基线门禁与隔离操作。
---

# OpenLeaf 设备门禁

## 何时使用

当改动涉及 Activity/RN 渲染、入口、面板、布局、动画、导航、滚动/手势、后台恢复、媒体会话、SAF/真实文件提供器，或需要发布候选验收时使用。纯 core 或构建检查不单独触发本 Skill。

## 安全前置

1. 用 `adb devices -l` 确认授权设备，选定一个 serial，后续每条命令都写 `adb -s <serial>`。
2. 核对 QA 包名、版本、前台 Activity 和 APK SHA-256；不清应用数据、不操作用户真实书库、不删除用户文件。
3. 优先使用 `org.openleaf.reader.localreaderqa` 和 `qa-fixtures/` 中的专用夹具；必须使用真实设备时，先在变更记录中写明原因和数据保护边界。
4. 设备、素材、接口或权限无法满足验收时，标记 `BLOCKED`，不使用源码断言、旧截图或模拟器结果冒充通过。

## 执行

### 基础冒烟

对可安装的阅读器变更执行：

```text
装包 → 开 TXT → 开 MOBI → 开 EPUB → 返回再开 → 检查 crash log
```

崩溃日志必须来自同一 serial。按变更面追加媒体、导入、备份、旋转、后台恢复、无障碍或文件提供器场景。

### 迁移类门禁

入口、面板、布局、动画、导航或播放器控制区改动必须先用同一设备、同一夹具、同一起始状态采集基线，再逐项记录：

1. 高频动作点按次数是否增加；
2. 显隐操作是否导致正文、漫画页或播放位置跳动；
3. 既有能力是否逐项仍可达。

修复后重跑失败项和所有共用入口。每项记录验收 ID、操作、观察、证据路径和状态。

## 产物

记录设备型号/Android API/serial、QA 包身份和 SHA、夹具 SHA、前后台/旋转状态、UI Automator 或截图/录屏路径、logcat、以及 `PASS/FAIL/BLOCKED/NOT RUN`。

## 判定与停止条件

- 包版本或 SHA 不匹配、设备未授权、前台页面不对或夹具缺失时停止并标 `BLOCKED`。
- 观察到代码行为错误时标 `FAIL`，保留原始日志/截图；修复后另写结果。
- 设备工具自身退出非零但产物有效时，按产物内容判断并记录工具限制，不能简单把退出码当崩溃。
- 不清数据来“制造空态”，除非任务明确授权且记录了数据备份与回滚；默认改用隔离包或可重复夹具。

## 相关资料

- [`TESTING.md`](../../TESTING.md)
- [`docs/adr/ADR-003-release-gates-and-baseline-first.md`](../../docs/adr/ADR-003-release-gates-and-baseline-first.md)
- [`docs/HANDOFF_OPENLEAF_UNFINISHED_2026-12-14.md`](../../docs/HANDOFF_OPENLEAF_UNFINISHED_2026-12-14.md)
- [`validation/fixtures/`](../../validation/fixtures/)
- [`DEVELOPMENT_WORKFLOW.md`](../../DEVELOPMENT_WORKFLOW.md)
