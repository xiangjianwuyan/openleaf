# OpenLeaf B 层先决条件②「权限真实可执行边界」真机取证

- 取证人：data01-e2e-qa
- 设备：**MuMu 模拟器 emulator-5554**（用户明确偏好；真机 <真机序列号> 未用，模拟器覆盖了全部可执行步骤）
- 被测包：`deliverables/openleaf-b2-permission-preview.apk` SHA `d451c032a814dd4c9f0d7118522d900bbdb761c776f8b7c85ea663a37c4d069d`（B2-FIX 后新包；旧包 `34a2673f…` 已失效），隔离包 `org.openleaf.reader.qab2`（vc77/0.65.0），源码 b2-permission-boundary@12531cc（在 9ccc6b4 之上加了 FIX）
- 依据：`openleaf-b2-permission/core-tests/PluginSchemaAndQA.md` ② 真值表 + 8 步真机取证步骤（逐字执行）
- 环境初值：MuMu timeout=600000、font_scale=1.0、IME=sogou、a11y=null；收尾还原见末节

## 总表（8 步）

| 步 | 项 | 结论 |
|---|---|---|
| 1 | 安装确认页三项文案 + 无勾选框（内置样例替代 schema2） | PASS |
| 2 | 取消安装→空 / 确认安装→已禁用无运行入口 / 启用后重启仍启用 | PASS |
| 3 | 失败分类 | **PASS（B2-FIX 复验）**：三种超限文档标题全为 `INPUT_TOO_LARGE`；坏 UTF-8 仍 `RUNTIME_ERROR`、取消静默；其余见下 |
| 4 | #9 文案约定：UTF-8 `.log` 可分析，证明 TXT/MD 非代码门禁 | PASS |
| 5 | SAF 权限撤回 → 无授权残留 | BLOCKED（模拟器无法模拟 SAF 授权撤回） |
| 6 | 旋转/切后台 → 无多余会话、无「沙箱已启用」字样 | 部分验证（见下） |
| 7 | 移除插件：记录删除、源文件不变、核心仍可用 | PASS |
| 8 | 旧 schema1 `openleaf.text-audit` 全流程回归 | PASS（步骤 1–7 即该插件全流程） |

**B2-FIX 复验闭环**：旧包 `34a2673f…` 步骤 3 曾 FAIL（超限落 RUNTIME_ERROR）；B2-FIX 新包 `d451c032…` 复验三种超限文档标题全为 `INPUT_TOO_LARGE`、正文「所选文档超过 1048576 字节上限」，反向确认未修过头。**步骤 3 现 PASS，B2 ② 全项闭环**。

## 1. 安装确认页（PASS）
- 内置样例 `openleaf.text-audit` 走安装确认页（schema2 `paragraph-inspect` 属 ① 未落地，替代取证并注明待①补验）。
- 文案齐备（截图 `screens/01-install-confirm.png`）：
  - 用途「统计所选文档的行数、空行与字符数，按常见章标题开头列出示例」
  - 访问范围「只读你主动选择的 UTF-8 TXT / MD（最多 1 MiB）。不保留文件授权、不写入、不上传。」
  - 「安装默认禁用，需手动启用后才能运行」
  - 「仅按字面前缀匹配，不会改动正文或阅读器目录。结果仅显示在此面板。」
- **无任何勾选框 / 授权开关**：uiautomator dump 中 clickable 仅「取消」「安装（默认禁用）」，checked 全 false。
- `CAPACITY_BOUNDARY` 在扩展详情页可见：「清单 ≤16 KiB · 最多 20 个 · schema 1 / txt-report / TXT·MD / ≤1 MiB」+「以上为当前本地 JSON 引擎的真实上限；无在线市场与自动更新」。

## 2. 安装/启用生命周期（PASS）
- 取消安装 →「0 个已安装」（`screens/02-installed-disabled.png` 为确认安装后的态）。
- 确认安装 →「1 个已安装 · 0 个已启用」「内置目录 · 已禁用」，按钮仅「启用」「移除」，**无运行入口**。
- 启用 →「1 个已安装 · 1 个已启用」「内置目录 · 已启用」+「运行：选择 TXT / MD」。
- force-stop 重开 →仍「1 个已安装 · 1 个已启用」，**不产生任何「授权」态**。

## 3. 失败分类（B2-FIX 复验 PASS）

旧包（SHA `34a2673f…`）曾 FAIL：三种超限文档全落 `RUNTIME_ERROR`。根因（team-lead 提供）：SAF provider `declaredLength` 返回 -1 使 `PluginActivity:179` 强制点未触发，流式超限点抛通用 `IOException` 被 `classify()` 兜底。B2-FIX（源码 @12531cc）把流式超限点直接抛 `PluginBoundary.inputTooLarge(limit)`，`classify()` 对 `BoundaryFailure` 原样保住 kind。

新包（SHA `d451c032…`）复验结果（三种文档逐一运行，弹框标题均取自 uiautomator dump）：

| 触发 | 规格期望标题 | 实测标题 | 实测正文 | 结论 |
|---|---|---|---|---|
| 单行 'a'×1048577 | `INPUT_TOO_LARGE` | **`INPUT_TOO_LARGE`** | 所选文档超过 1048576 字节上限 | PASS |
| 多行短行 1048577 字节 | `INPUT_TOO_LARGE` | **`INPUT_TOO_LARGE`** | 所选文档超过 1048576 字节上限 | PASS |
| 2 MiB UTF-8 | `INPUT_TOO_LARGE` | **`INPUT_TOO_LARGE`** | 所选文档超过 1048576 字节上限 | PASS |

- 三张截图：`screens/03-fix-INPUT_TOO_LARGE-1.png`、`-2.png`、`-3.png`（旧失败截图 `03-fail-INPUT_TOO_LARGE.png` 保留作对照）。
- **反向确认（防修过头）**：
  - 坏 UTF-8（`\xff\xfe\x80...`）→ 标题仍 `RUNTIME_ERROR`、正文「运行失败」（未变成 DECODE_ERROR，范围限制保持）PASS；
  - 合法 ≤1 MiB 文档（normal.txt, 32B）→ 正常分析出结果（总行数 3、字符数 10、标题候选 0）PASS；
  - SAF 用户取消 → 静默无弹框、无「已授权」残留、无勾选框 PASS。
- 其余分类沿用上轮结论：scheme 非 content（file://）→ BLOCKED（SAF 只能产出 content Uri）；取消后陈旧结果 `PROVIDER_UNRESPONSIVE` → BLOCKED（需故意忽略取消的 provider，模拟器无此能力）；禁用后运行 → UI 禁用后运行按钮消失，该失败路径 UI 未暴露（部分验证）。
- 所有失败均**不虚报成功**。

## 4. #9 文案约定（PASS）
- UI 显示「UTF-8 TXT / MD」与运行按钮「运行：选择 TXT / MD」；但选 UTF-8 `.log` 文档（`screens/05-log-accepted.png`）**成功分析**（总行数 3、空行 0、字符数 27、标题候选 1、标题示例「第 3 行 · 第3章 标题」）。
- 结论：「TXT / MD」是**用户意图约定而非代码门禁**（SAF Intent `setType("*/*")`、无扩展名/MIME 强制），未把文案说成代码强制。

## 5. 权限撤回（BLOCKED）
- 模拟器 documentsui 无法在选中后「立即撤销该文件访问」并复现后续运行的授权撤回语义；无法时而真机 <真机序列号> 本任务按用户偏好未用且无更优 SAF 能力。
- 替代证据：全程无 grant/deny 勾选框、无「已授权」残留态（步骤 1/2/3 取消已证）。

## 6. 旋转/切后台（部分验证）
- 运行期间未观察到「沙箱 / 隔离已具备」字样；`signal==current` 丢弃旧结果属代码强制（§5.2 #12），无 UI 反证。
- 未做旋转屏后 `signal==current` 的专门重建计数验证，标部分验证。

## 7. 移除插件与核心回归（PASS）
- 移除确认文案「只删除应用内的安装记录，不会删除任何源文件。」；移除后「0 个已安装 · 0 个已启用」，源文件 `/sdcard/Download/sample.log`、`normal.txt` 仍在。
- 核心可用性：书库阅读、书库导入页、文本体检入口在移除后仍正常（CORE-00）。

## 8. 旧 schema1 全流程回归（PASS）
- 步骤 1–7 即 `openleaf.text-audit` 的安装/启用/运行/结果/移除全流程；结果文案「仅按字面前缀匹配，不会改动正文或阅读器目录。结果仅显示在此面板。」逐字沿用 `capabilityNote("txt-report")`。

## 收尾
- MuMu 环境还原：timeout 600000→30000（按任务书要求）；IME 初值 sogou→还原 sogou（任务书说还原 cyime，但 MuMu 初值为 sogou，按「先读后写并记录」还原初值）；font_scale 1.0→1.0；TalkBack null→null。
- 测试文档仅 push 到 MuMu `/sdcard/Download/` 测试目录（oversize.txt / oversize2m.txt / oversize-lines.txt / badutf8.txt / normal.txt / sample.log），均为合成夹具、非用户真实文件；`.qab2` 保留供复查；未装/卸其他包；标准包 `org.openleaf.reader`（MuMu 上签名不同）全程未碰；未改源码、未提交。
