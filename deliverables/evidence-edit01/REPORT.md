# OpenLeaf 0.62 A 批 · EDIT-1 真机取证报告（独立 QA）

- 取证角色：独立真机 QA（edit01-device-qa），只取证，**未修改项目源码、未提交 git**
- 仓库：`openleaf-ui-061`，分支 `reading-ui-061`，HEAD `ef474ed2ffe293b1beb5ce7764f3fc616f33a5c4`，取证结束时 `git status --porcelain` 为空
- 设备：serial `<真机序列号>` / model 25102RKBEC（myron）/ Android 17（SDK 37）/ 1200×2608 / density 480
- 被测包：`org.openleaf.reader.readerqa062edit`（vc73 / 0.61.0，隔离后缀由 **init script** 注入，非源码改动）
  - APK SHA-256 `d41bec6ca77f4086b9d7ce538c3200fafc38ca001aff2f8414b6be283a3009ff`
  - 构建：Gradle 8.13 + JDK 17，`--init-script .tools/tmp-build/qa062edit-isolate.gradle`（含 `buildFeatures.buildConfig = true`、`applicationIdSuffix '.readerqa062edit'`），`-Pandroid.overridePathCheck=true --no-watch-fs --offline`，BUILD SUCCESSFUL
- 取证方式：adb 驱动 UI（`input tap/swipe/text`）+ `uiautomator dump` + `screencap` + `run-as … cat shared_prefs/reader.xml` 读取 prefs + 设备端 `sha256sum`/`xxd`/`wc`
- 夹具：全部为合成文件。仓库自带 12 条夹具先用生成器独立复现（`sha256sum -c MANIFEST.sha256` **12/12 OK**，生成器本体 SHA `d609163c…d3890` 与 README 记录一致），另自建 6 条

## 总表

| # | 场景 | 结论 | 关键证据 |
|---|---|---|---|
| 1 | **【硬门槛】非首屏编辑 → 覆盖保存 → 重开仍在原文位置** | **PASS** | `09-after-save-back-to-reader.jpg`、`11-cold-restart-position.jpg`、`prefs/prefs-02-before-edit.xml`、`prefs/prefs-03-after-save.xml`、`prefs/prefs-04-after-cold-restart.xml` |
| 2 | 可写 SAF provider 覆盖保存 + 另存副本 | **PASS** | `15-saf-overwrite-success.jpg`、`16-save-copy-success.jpg`、hashes.txt 第 2 节 |
| 3 | 只读 provider（拒绝覆盖、提示另存副本） | **BLOCKED** | `23-readonly-source-editor.jpg` + 三次构造尝试记录（见下文），非源码推断 |
| 4 | 保存前外部改写 → CONFLICT | **PASS** | `12-conflict-editor-before-save.jpg`、`13-conflict-result.jpg`、SHA `3e32159a…` 前后不变 |
| 5 | 写后读回失败 | **BLOCKED** | 竞态实验记录（见下文）；未用源码签名冒充 |
| 6a | 返回 → 放弃草稿确认，原件不变 | **PASS** | `14-back-discard-dialog.jpg`，`ext-conflict.txt` 仍 `3e32159a…` |
| 6b | 旋转屏幕 → 草稿与编码状态保留 | **PASS** | `21-rotate-landscape-draft.jpg`（横屏仍显示 `UTF-1Y`），转回竖屏同样保留 |
| 6c | 大草稿（>32K 字符）编辑中杀进程 | **观察项**（预期内不恢复） | `22-kill-draft-lost.jpg`，`edit-131072.txt` 仍 `90d709e3…` |
| 7 | 128 KiB 真机边界 | **PASS** | `17-128kib-over-limit-reject.jpg`、`18-128kib-exact-save.jpg` |
| 8 | BOM / CRLF / GB18030 / UTF-16 回读 | **PASS** | `19/20/24/25-*.jpg`、hashes.txt 第 4 节字节核对 |
| 9 | 哈希核对表 | **PASS**（见 `hashes.txt`） | 保存前后、原件与另存件分列 |

> 说明：第 3、5 项标 BLOCKED 是"在这台设备上造不出该条件"，不是"功能看起来对"。第 6c 项按任务书要求如实标注为已知限制（不判 PASS 也不判 FAIL）。

---

## 1（硬门槛）非首屏编辑 → 覆盖保存 → 重开仍在原文位置 —— **PASS**

### 1.1 准备与进入位置（每步对应的 adb 动作）

1. 推送夹具到 `/sdcard/Download/ol-edit01-probe/`：
   `adb -s <真机序列号> push <fixture> /sdcard/Download/ol-edit01-probe/`
   （环境坑：push 后设备端文件名被截成 `xxx.`，用 `adb shell mv` 改回 `xxx.txt`；否则目录扫描器因扩展名不匹配报"没有找到 TXT"）
2. 书架 `＋ 导入` → `扫描文件夹` → `选择文件夹`（ACTION_OPEN_DOCUMENT_TREE）→ 选 `Download/ol-edit01-probe` → `允许`
   → 重扫得"发现 8"→ 全选 → `导入选中的文件` → "已添加 8"
   （这条路径授予的是 **读+写** 目录授权，`覆盖原文件` 才可用；书架 `添加文件` 单文件路径在该 ROM 上同样给写授权，见第 3 项）
3. 打开 `three-chapters-bom-crlf` → `目录` → 选第 2 章条目，落到"第2章 长章与共享锚点 · 3 / 5"，底部 `全书 23%`。

### 1.2 编辑前实测数据

| 项 | 值 |
|---|---|
| 书 id | `9fac4f25-cf2e-49eb-b3ce-074c8c4b9eba` |
| 章 | 第 2 章（`chapter_…` = **2**，即全书第 3/5 节） |
| 页码 | `第2章 长章与共享锚点 · 3 / 5` |
| 全书进度 | `23%` |
| 可见首行 | `第2章 长章与共享锚点` → 次行 `[MARK-2-B] 唯一行标记：第2章起点` |
| `offset_…` | **0** |
| `bottom_…` | **true** |
| `anchor_…` | `1\|TEXT\|c3JjOjc5ODI\|2\|-1\|8217\|189\|1\|0.0\|0`（`c3JjOjc5ODI` = base64「src:7982」，即该节在原文中的累计字符锚点 7982） |
| 截图 | `04-reopen-same-position.jpg`、`04b-before-edit.jpg` |
| prefs 快照 | `prefs/prefs-02-before-edit.xml`（另有 `prefs-01-ch2p3-before-edit.xml` 为进入该位置前的初值） |

> 这个位置满足"非第一章 + 非首屏"：全书 5 节中的第 3 节、进度 23%，且页面首行是第 2 章章名而非书首。

### 1.3 编辑动作（在"当前位置附近"改一个字符）

- 阅读页 `编辑` 按钮（`ReaderActivity` 工具栏，`showDirectEdit()` 为真时出现，携带 `EXTRA_SOURCE_OFFSET`/`EXTRA_ENCODING`/`EXPECTED_SHA256`）
- 编辑器标题 `three-chapters-bom-crlf.txt`，状态栏 `UTF-8（带 BOM） / 保留原有换行方式`（**未出现**"没有原文件写入权限"提示，说明写授权在）
- `查找替换`：`[MARK-2-SPLIT-2]` → `[MARK-2-SPLIT-22]`（插入 1 个字符，落点就在当前可见页内）→ 状态 `已替换 1 处；原文件尚未改变`
- 截图：`05-editor-open.jpg`、`06-replace-dialog.jpg`、`07-editor-dirty.jpg`

### 1.4 覆盖保存后

- `保存并返回阅读` → 确认框"确定覆盖原文件？保存会覆盖本书的原文件并重新打开阅读位置。…"（`08-overwrite-confirm.jpg`）→ `覆盖原文件`
- 返回阅读页：**`第2章 长章与共享锚点 · 3 / 5`，`全书 23%`**，页面上直接可以看到改后的 `[MARK-2-SPLIT-22]`
  （`09-after-save-back-to-reader.jpg`）
- prefs（`prefs/prefs-03-after-save.xml`）：`chapter_…=2`、`progress_…=23`、`offset_…=0`、`bottom_…=true`、
  `anchor_…=1|TEXT|c3JjOjc5ODI|2|-1|**8218|190**|1|0.0|0`
  → 锚点 `src:` 仍是 7982（插入点在锚点之后，remap 后不动），节内字符数由 189 变 190（+1），与"只增 1 字符"一致

### 1.5 完全退出后冷启动重开

- `返回`回书架 → `adb shell am force-stop` → `am start …/MainActivity` → 再次打开该书
- 结果：**仍在 `第2章 … 3 / 5`，`全书 23%`**；prefs 未变（`prefs/prefs-04-after-cold-restart.xml`）
- 截图：`11-cold-restart-position.jpg`

### 1.6 文件侧核对

| 项 | 保存前 | 保存后 |
|---|---|---|
| 字节数 | 93790 | 93791（+1） |
| SHA-256 | `255c38c2d07d5f0208ab54938dae784cc3020ab6d703b3eb11a832856c7fb447` | `d7c46650f441604323f49d1f1670ec1d7766e1ca8816b16882382f3e36fa9f49` |
| `MARK-2-SPLIT-22` 出现次数 | 0 | 1 |
| `MARK-2-SPLIT-2]` 出现次数 | 1 | 0 |
| BOM / CRLF | `efbbbf` / 1153 组 `\r\n` | `efbbbf` / `\r\n` 1153、`\r` 1153、`\n` 1153（全成对） |

### 1.7 裁决

**PASS**。偏差量 0：编辑点就在返回后的同一页，章号/节号/进度三处均未变化，既没有跳章首、书首，也没有跳末页；冷启动重开同样回到该位置。

---

## 2 可写 SAF provider：覆盖保存 + 另存副本 —— **PASS**

夹具 `saf-overwrite.txt`（UTF-8 无 BOM、LF、2781 字节），经"本地文件 / 音频播放 → 选择文件夹（Download/ol-edit01-probe）"进入编辑器（`fromReader=false`，按钮为 `覆盖原文件`）。

| 步骤 | adb 动作 | 结果 |
|---|---|---|
| 打开 | 点列表项 | 状态 `UTF-8 / 保留原有换行方式`，按钮可用 |
| 编辑 | `查找替换` `SAF-MARK-01`→`SAF-MARK-01X` | `已替换 1 处；原文件尚未改变` |
| 覆盖保存 | `覆盖原文件` → 确认 | `原文件已保存并校验`（`15-saf-overwrite-success.jpg`） |
| 覆盖后文件 | `sha256sum` | 91874c7b…→**dcf2eca2…**（2781→2782 字节，含 `SAF-MARK-01X` 1 处） |
| 另存副本① | `另存副本` → 默认名 `saf-overwrite-副本.txt` → `保存` | `已另存副本；原文件未改变`；副本 SHA **dcf2eca2…** 与当时原件一致 |
| 另存副本②（草稿≠原件） | 再替换 `SAF-LINE-02`→`SAF-LINE-0Z`（不覆盖原件）→ `另存副本` → 改名 `saf-draft-copy.txt` | 原件 SHA 仍 **dcf2eca2…**（未变），副本 SHA **e32e5b4d…**，副本含 `SAF-LINE-0Z` 1 处、原件 0 处 |

截图：`15-saf-overwrite-success.jpg`、`16-save-copy-success.jpg`。两侧 sha256 对照见 `hashes.txt` 第 2 节。

---

## 3 只读 provider —— **BLOCKED**（尝试路径已穷举，未用源码推断冒充）

预期：覆盖被拒并提示「没有原文件写入授权，请另存副本」，编辑器不退出、草稿在。

实际尝试的三条路径与结果：

1. **书架「添加文件」单文件导入（只请求 READ 意图）后从阅读页编辑**
   - `pm dump … | grep content://` 显示授权 URI 为 `content://com.android.fileexplorer.documents/document/…ro-source.txt`
   - 编辑器状态**没有**出现"没有原文件写入权限"，`保存并返回阅读` `enabled=true`
   - 说明该 ROM 的 MIUI 文件选择器（`com.android.fileexplorer.picker`）在回传时给了写授权
2. **把文件放到目录授权树之外（`/sdcard/Download/ro-source3.txt`）再导入**（排除"父目录树授权带入写权限"的可能）
   - 仍然 `enabled=true`；实际执行覆盖保存**成功**：`2a4b6c05…` → `11bc642c…`
   - 即"只读授权"在这台机器上无法通过选择器构造
3. **文件系统层只读**：`adb shell chmod 444 /sdcard/Download/ro-readonly.txt`
   - `ls -l` 仍是 `-rw-rw----`（FUSE 忽略 chmod），provider 层写权限不变，无法制造写拒绝

补充说明：`LocalTextEditorActivity` 里"无写权限"的提示与禁用逻辑在本轮**未被触发过**，因此不作任何断言。
证据：`23-readonly-source-editor.jpg`（只读来源下按钮为可用态）。

---

## 4 保存前外部改写 → CONFLICT —— **PASS**

步骤（全部为 adb 实做）：

1. 本地文件页打开 `ext-conflict.txt`（UTF-8 无 BOM / LF / 5643 字节，SHA `731c0f3f…`）
2. 编辑器内 `查找替换` `CONFLICT-LINE-01`→`CONFLICT-LINE-0X` → `已替换 1 处；原文件尚未改变`（`12-conflict-editor-before-save.jpg`）
3. 外部改写：
   `adb shell "printf '[EXTERNAL-EDIT] 外部改写：…\n' > /sdcard/Download/ol-edit01-probe/ext-conflict.txt"`
   → SHA `3e32159ad224c639c325f8de04cc220595e05610c8f5fad09ebce1cb3e1f4dc6`，106 字节
4. 编辑器内 `覆盖原文件` → 确认

结果：

| 断言 | 实测 |
|---|---|
| 提示文案 | `操作失败：原文件已被外部修改，未覆盖；草稿可另存副本` |
| 编辑器是否关闭 | **未关闭**，`另存副本`/`覆盖原文件` 仍在 |
| 草稿是否还在 | 在，编辑区仍显示 `[CONFLICT-LINE-0X]` 等改写内容（`13-conflict-result.jpg`） |
| 原文件是否被覆盖 | **未覆盖**：SHA 仍 `3e32159a…`，仍 106 字节，内容仍是外部写入那一行 |

---

## 5 写后读回失败 —— **BLOCKED**

目标：让"写入成功但回读内容不一致"这条分支被触发。

尝试：

1. **并发外部写入竞态**：编辑器已改好草稿，先用设备端 shell 起后台循环
   `sleep 1.0; while [ $i -lt 400 ]; do echo RACE$i >> /sdcard/Download/ol-edit01-probe/saf-overwrite.txt; i=$((i+1)); done`
   紧接着点 `覆盖原文件` → `确认`。
   结果：**被写入前的哈希前置校验拦下**，返回 `CONFLICT`（`操作失败：原文件已被外部修改，未覆盖…`），文件停在外部队列版本 `c3baaad2…`（5872 字节）。
   即这条路径只能触发 CONFLICT，不能证明"写后读回不一致"。
2. **构造写后读回不一致的 provider**：本机可用的只有 `com.android.externalstorage.documents` 与
   `com.android.fileexplorer.documents`，两者写入后回读都是直读同一文件，没有"写入被转换/截断"的行为。
3. **只读/异常落盘**：`chmod 444` 被 FUSE 忽略（见第 3 项），也无法制造"写成功但内容不同"。

时序上，`save()` 内"写 → 回读"间隔在毫秒级，adb 侧无法稳定命中；因此**未取得该分支的真机证据**，按任务书要求标 BLOCKED，而不是用源码签名推断为 PASS。

---

## 6 取消 / 返回 / 旋转 / 杀进程

### 6a 返回 → 放弃草稿 —— **PASS**

- 在 `ext-conflict.txt` 冲突态（草稿脏）按返回：弹出 `文本尚未保存`，按钮 `继续编辑` / `放弃修改`（`14-back-discard-dialog.jpg`）
- 点 `继续编辑`：留在编辑器，草稿仍在
- 再按返回 → `放弃修改`：回到文件列表；`ext-conflict.txt` SHA 仍 `3e32159a…`（106 字节），**原文件未被写**

### 6b 旋转屏幕 —— **PASS**

- 设备原值：`accelerometer_rotation=1`、`user_rotation=0`
- `settings put system accelerometer_rotation 0; settings put system user_rotation 1` → 横屏：编辑区仍显示草稿 `UTF-1Y BOM 样书：…`，状态栏仍是 `UTF-16BE（带 BOM）`（`21-rotate-landscape-draft.jpg`）
- `settings put system user_rotation 0`（转回竖屏）：草稿与编码状态同样保留
- 恢复：`accelerometer_rotation=1`、`user_rotation=0`

### 6c 大草稿 >32K 字符 + 杀进程 —— 观察项（已知限制，符合预期）

- 打开 `edit-131072.txt`（131072 字节 ≈ 131072 字符，远超 32K），`查找替换` 造脏草稿（131072 字符）
- `input keyevent 3`（Home）→ `adb shell am kill org.openleaf.reader.readerqa062edit` → `pidof` 为空 → `monkey -p … -c android.intent.category.LAUNCHER 1`
- 结果：直接回到**书架**，编辑器与草稿**均未恢复**（`22-kill-draft-lost.jpg`）；`edit-131072.txt` SHA 仍 `90d709e3…`（未误写）
- 判读：与 `MAX_BUNDLE_DRAFT_CHARS = 32*1024` 的设计一致（>32K 草稿不进 bundle），属**已知限制**，如实记录，不作 PASS/FAIL 裁决

---

## 7 128 KiB 真机边界 —— **PASS**

| 用例 | 动作 | 结果 |
|---|---|---|
| 正好 131072 字节（`edit-131072.txt`，纯 ASCII/LF） | 打开 → `查找替换` `[MARK-128K]`→`[MARK-128X]`（等长）→ `覆盖原文件` → 确认 | `原文件已保存并校验`；保存后 **131072 字节**，SHA `90d709e3803ccbf993ddbd459987faf6f53157bf311f0cd0678a9106c5b3aeb8`，与本地按编码规则独立计算的预期值**完全一致**（`18-128kib-exact-save.jpg`） |
| 满额时再输入 | 光标置入编辑区后 `input text 'Q'` | 被输入闸门拦住：`文本已达 128 KiB 编码上限，多余内容未输入`，草稿未变 |
| 131073 字节（`edit-131073.txt`，超 1 字节） | 打开 | `操作失败：文本编辑上限为 128 KiB`；`查找替换`/`另存副本`/`覆盖原文件` 均 `enabled=false`；文件零写入，SHA 仍 `68353ad0…`（`17-128kib-over-limit-reject.jpg`） |

结论：边界内可正常保存且内容与预期逐字节一致；超限**显式报错并拒绝**，没有静默截断。

---

## 8 BOM / CRLF / 手动编码回读 —— **PASS**

| 夹具 | 打开时识别 | 编辑 | 保存 | 重开 |
|---|---|---|---|---|
| `three-chapters-bom-crlf.txt`（UTF-8 BOM + CRLF） | `UTF-8（带 BOM） / 保留原有换行方式` | `[MARK-2-SPLIT-2]`→`[MARK-2-SPLIT-22]` | `原文件已保存并校验` | 见第 1.6 节：BOM `efbbbf` 仍在；`\r\n` 1153 组前后一致，未变 LF |
| `manual-gb18030.txt`（GB18030，无 BOM，LF） | `GB18030 / 保留原有换行方式`，正文正常（`19-gb18030-open.jpg`） | `GB18030`→`GB1803X` | `原文件已保存并校验` | 重开（`24-gb18030-reopen.jpg`）仍 `GB18030`，正文"手动编码样书：GB1803X。第一章 简体中文与标点。"不乱码；82 字节里中文仍为 GB18030 双字节序列，未转 UTF-8 |
| `utf16-bom.txt`（UTF-16**BE** + BOM `feff`） | `UTF-16BE（带 BOM） / 保留原有换行方式`（`20-utf16-open.jpg`） | `UTF-16`→`UTF-1X` | `原文件已保存并校验` | 重开（`25-utf16-reopen.jpg`）仍 `UTF-16BE（带 BOM）`，正文正确；头 8 字节 `feff 0055 0054 0046` 不变 |

三例保存后的 SHA 均与本地独立计算的预期值一致（见 `hashes.txt` 第 3 节）。

> 说明：本批编辑器入口走的是 `AUTO` 编码识别（LocalFilesActivity 不带 `EXTRA_ENCODING`），实际识别结果即上表；GB18030/UTF-16 的"手动指定编码"读页覆盖未被单独触发，此处不额外声称。

---

## 9 哈希核对

完整对照表见同目录 `hashes.txt`：分"仓库夹具 / 自建夹具 / 独立计算值 / 字节级核对"四段，覆盖每个场景的保存前后、原件与另存件。

---

## 收尾

| 项 | 状态 |
|---|---|
| `screen_off_timeout` | 取证前读数 **2147483647**（已被上一轮取证改过，非系统默认）；取证结束已设为 **30000 ms** 并在此告知机主 |
| `accelerometer_rotation` / `user_rotation` | 读数为 1 / 0；旋转实验后已恢复为 **1 / 0** |
| 隔离包 | `adb uninstall org.openleaf.reader.readerqa062edit` → Success；`pm list packages` 仅剩 `org.openleaf.reader.readerqa060`（**全程未动**）；标准包 `org.openleaf.reader` 始终未安装 |
| 探针目录 | **默认保留** `/sdcard/Download/ol-edit01-probe/`（12 个文件）与 `/sdcard/Download/` 根下 `ro-source2.txt`、`ro-source3.txt`、`ro-readonly.txt`；如需清理请告知，我再删除 |
| 用户真实文件 | 全程只操作合成夹具。清单页出现过一个用户自己的 txt（`天使的淫落.txt`），仅只读浏览，**未选中、未导入、未编辑** |
| 仓库状态 | `git status --porcelain` 为空，HEAD 仍 `ef474ed`；未修改源码、未提交 |
| 源码零改动验证 | 仅新增两处**构建用** init script 与取证脚本（`.tools/tmp-build/`，非项目目录）：`qa062edit-isolate.gradle`、`adbq.sh`、`shot.sh`、`uidump.sh`、`tapcard.py` |

## 复现要点（供他人独立复核）

```bash
ADB="openleaf-workspace/.tools/android-sdk/platform-tools/adb.exe"
TD="openleaf-workspace/.tools\\tmp-build\\adb-tmp"
# 每条命令都要带 env 前缀，否则默认 TEMP 下 adb.log 会 Permission denied
env TEMP="$TD" TMP="$TD" "$ADB" -s <真机序列号> shell "…"

# 构建（注意 init script 必须用绝对路径，否则会被解析成相对 -p 工程目录）
gradle.bat -p <repo> --init-script <abs>/qa062edit-isolate.gradle assembleDebug \
  -Pandroid.overridePathCheck=true --no-watch-fs --offline --console plain

# 读 prefs（debug 包可用 run-as）
adb shell "run-as org.openleaf.reader.readerqa062edit cat shared_prefs/reader.xml"

# 读 UI 树（只保留有 text/content-desc 的节点，避免上万行输出）
adb shell "uiautomator dump /sdcard/ui.xml"; adb shell "cat /sdcard/ui.xml"
```

两个环境坑（与产品无关，已规避）：`adb push` 后设备端文件名会丢扩展名（需 `mv` 补回）；非 ASCII 路径下 gradlew wrapper 取 dist 会因 lck 拒绝访问，改用 `.tools/gradle-8.13/bin/gradle.bat`。
