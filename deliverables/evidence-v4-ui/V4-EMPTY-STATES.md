# v4 书库三态空态逐一构造（验证 2）

- 取证人：data01-e2e-qa；设备真机 <真机序列号>；被测包 `org.openleaf.reader.qav4`（SHA b749541b…，源码 a358966）
- 环境：IME 临时切系统输入法做英文搜索（收尾还原 cyime）

## 总表

| 态 | 结论 | 证据 |
|---|---|---|
| 1. 空库态（无书 + CTA 导入） | **BLOCKED**：设备内置书不可清，造不出真正空库 | 见下说明 |
| 2. 搜索无结果 | **PASS** | `empty-states/02-search-empty.png` |
| 3. 筛选无结果 | **PASS** | `empty-states/03-filter-empty.png` |
| 4. 双零（搜索+筛选都无结果） | **PASS** | `empty-states/04-double-zero.png` |

## 1. 空库态 — BLOCKED

- 尝试：`pm clear org.openleaf.reader.qav4`（Success，仅清隔离包自身数据，**未动标准包/用户数据**）→ force-stop → 重开。
- 结果：书库仍显示 1 本书「从一页开始 / OPENLEAF · 青简」。该书是 **Assets 内置样例书**，不随 app 数据清除消失，设备侧无"真正 0 本书"环境。
- 因此无法构造「从本地文件开始阅读 + 导入 CTA」的空库态截图；不伪造。替代视觉空态见筛选无结果（03）与搜索无结果（02），但文案口径不同，不冒充空库态。
- 后果建议：若必须验证空库 CTA，需要一个不含内置书源的构建变体，或在可移除 asset 的环境测。

## 2. 搜索无结果（PASS）

操作：书库搜索框输入 `zzzznotfound` → 关键词保留 + 0 本。
实际文案（uiautomator dump）：
- 搜索框 `zzzznotfound` +「清除」按钮
- 「全局搜索 · 找到 0 本」
- 「没有匹配的书籍」
- 「已保留关键词「zzzznotfound」；试试更短的书名、作者或标签。」
- 「修改关键词」CTA
证据：`empty-states/02-search-empty.png`

## 3. 筛选无结果（PASS）

操作：清除搜索 → 筛选区点「★ 珍藏」（本环境无珍藏书）。
实际文案：
- 「★ 珍藏 · 0 本 · 已应用：珍藏」
- 「没有符合筛选条件的书籍」
- 「已应用：珍藏；关键词与合集范围会保留。」
- 「清除筛选」CTA
证据：`empty-states/03-filter-empty.png`

## 4. 双零态（PASS）

操作：保留珍藏筛选 → 搜索框输入 `zzzznotfound`。
实际文案：
- 「在珍藏中搜索 · 找到 0 本 · 已应用：珍藏」
- 「没有匹配的书籍」
- 「已保留关键词「zzzznotfound」与筛选条件（珍藏）。可清除筛选或修改关键词。」
- 两组条件同时可见：「关键词：zzzznotfound · 筛选：珍藏」+「清除筛选」CTA
证据：`empty-states/04-double-zero.png`

## 收尾
- `pm clear` 仅作用于隔离包 `.qav4`（非标准包、非用户数据）；设备还原超时 30000、IME cyime、font_scale 1.1、TalkBack 原值。
