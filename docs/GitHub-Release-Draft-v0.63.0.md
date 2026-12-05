# OpenLeaf 0.63.0 — 备份恢复回归与 ID 映射修复

> GitHub Release 草稿（未发布）：Release ID `460800984`，Tag `v0.63.0`，Target `39d25a86f792f07ce7ec590a76d43c6fc279030b`，draft=true、prerelease=true。已上传资产 `openleaf-0.63.0-debug.apk`（7,623,660 B，state=uploaded，digest `sha256:9af92f439db41b03751aeef4ee6f7fd5394b96475a8786a3f7245ed831b89ca4`）。编辑地址：`https://github.com/xiangjianwuyan/openleaf/releases/tag/untagged-0f99ecb1726f9ccd8a0d`。

这是仓库首个 GitHub Release，包含 0.62.0 稳定性 A 批与 0.63.0 备份恢复修复两版交付。

## 本版修复

- **备份恢复 ID 映射**：`LibraryRestore.preflight()` 的 `planIdMap()` 第三参曾传表名而非列名，导致 `bookIdMap` / `folderIdMap` 恒空，恢复退化为原 id 保留。现已改为 `"id"`；恢复时书 id 按 SHA-256 命中目标库则复用，否则生成新 UUID，进度、锚点、书签、阅读时长、会话与文件夹引用按映射迁移。
- **SAF 引用书备份**（0.62.0 起）：对 `file` 为空、文件本体在 `book_references.source_uri` 的「添加文件」书，导出时通过 ContentResolver 读取完整字节并写入 `files/<id>.<ext>`；授权 URI 仍属设备字段，不进入备份。
- **debug 插桩清单**：8 个 instrumentation 改为全限定名，修复 `applicationIdSuffix` 构建中相对名解析成不存在类的问题；仅影响 debug 测试包。

## 新增回归测试

- `BackupRoundtripInstrumentation` 新增第 7 个 check：SAF 引用书导出→恢复往返，断言 FILE 段、SHA/大小、无缺失提示、无授权导出、目标文件字节一致且 `BookStore.open()` 可读。
- `BackupLegacyShapeTest`：32 项纯 JVM 检查，覆盖 v1..v6 结构接受、坏清单逐项拒绝、旧包缺 `reader_prefs` 不致命、设备字段与表不进备份。明确声明仅结构层，不代表 ol037 本体兼容。
- core **84/84 PASS**；插桩 **7/7 PASS**；真机 A→B 回环 **8/8 PASS**（3 本新 UUID + welcome 按 SHA 复用，进度/锚点/书签/时长按新 id 迁移）。

## 升级注意与已知限制

1. **恢复 ID 语义变更**：0.63.0 起恢复备份后书 id 可能变化，不再原样保留。进度、锚点、书签、阅读时长、会话按映射迁移；跨版本恢复后不要按旧 id 直接查库或对接外部系统。
2. **ol037 历史备份本体仍缺**：本机找不到 `backup-v6.zip`，该项维持 **BLOCKED**。v4/v5 合成样本只证明结构层接受，不证明旧备份可恢复。
3. **旧备份缺本体的书恢复后不可读**：真实 0.11/0.17 v1 包验证显示，备份中有 FILE 段的书（含 19MB 大文件、epub、txt）能正确落盘可读；未打包 FILE 段的书打不开。这是老备份的历史局限，本版无法从备份中变出原文件。
4. 其他 0.62.0 残留：SAF 授权失效后无重关联闭环；无障碍焦点回退未实现；编辑只读 provider 与写后读回失败两条分支无运行时证据。

## 构建产物

- Debug APK：`openleaf-0.63.0-debug.apk`
- SHA-256：`9af92f439db41b03751aeef4ee6f7fd5394b96475a8786a3f7245ed831b89ca4`
- 包名 `org.openleaf.reader`，versionCode 75 / versionName 0.63.0，minSdk 26 / targetSdk 35。
- 源码 tag 目标 `39d25a86f792f07ce7ec590a76d43c6fc279030b`；APK 由对应 0.63.0 源码构建，验证环境额外打开了 `buildConfig`。

## 详细文档

- `RELEASE-0.63.0.md`
- `RELEASE-0.62.0.md`
- `CHANGELOG.md`
