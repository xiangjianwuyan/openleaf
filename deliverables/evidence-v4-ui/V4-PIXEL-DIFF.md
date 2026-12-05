# v4 正文区严格逐像素 diff（验证 1）

- 取证人：data01-e2e-qa；设备真机 <真机序列号>；被测包 `org.openleaf.reader.qav4`（SHA b749541b…，源码 a358966）
- 目标：严格证明"切方向只改 chrome、正文区一个像素不动"。

## 固定对照条件（三张截图完全相同）

| 维度 | 取值 |
|---|---|
| 设备 | <真机序列号>（唯一真机） |
| 文件 | 同一 TXT「从一页开始」 |
| 章节 / 页锚 | 1 / 4 章、全书 1% |
| 字号 | 22 号字（dump `全书 1% · 22 号字 · 本章已读完`） |
| 阅读主题 | 纸白（未切换，目录/排版/听书工具栏状态未变） |
| 工具层 | 阅读页标准显示态，正文区 y=419..992 不含工具栏(y<419)/页脚(y>2308)/系统栏 |
| font_scale | 1.1（设备初值，全程未改） |
| 取正文 bounds | `uiautomator dump` 正文节点 `text="从一页开始…"` bounds `[0,419][1200,992]` → 裁剪 x=0..1200, y=419..992（1200×573），排除 chrome |

## 方法

1. 每切一次方向（我的→外观与阅读偏好→A/B/C），返回书库点「继续阅读」回到同一页锚，dump 确认 `1/4` + `22 号字` + 正文 bounds 一致；
2. `adb shell screencap -p` 抓全屏 → pull → 纯 Python PNG 解码（zlib+struct，过滤 0-4）→ 裁剪正文区 1200×573；
3. 对三张裁剪图逐字节比对（RGB 3 字节/像素），统计 differingPixels。

## 结果（PASS）

| 对比 | differingPixels | 结论 |
|---|---|---|
| A（安静书房）vs B（效率工具） | **0** | PASS |
| A（安静书房）vs C（内容画廊） | **0** | PASS |
| B（效率工具）vs C（内容画廊） | **0** | PASS |

- 三张正文区 SHA-256 **完全相同**：`769edd897e4fb8da1b6d65b4ada6b1abc1d0aa24c47b1502a8d5a417fe3cdac4`
- 三张尺寸均 1200×573、bpp=3；逐字节差异数 0 → differingPixels=0。
- 差异坐标：无（diff 列表为空）。
- 边界说明：正文裁剪区严格取 uiautomator 正文节点 bounds，不含工具栏/页脚/系统栏；chrome 变化（方向色）落在裁剪区外，不计入。

## 截图/证据

- `pixel-diff/A-full.png` / `A-body.png`、`B-full.png` / `B-body.png`、`C-full.png` / `C-body.png`（各方向全屏 + 正文裁剪区）。
- 结论：**切方向只改 chrome、正文一个像素不动**，严格成立。
