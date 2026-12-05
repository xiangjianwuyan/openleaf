# 导入模式 WIP · rebase 方案

- 日期：2026-12-03
- 目标仓库：`openleaf-workspace/openleaf-qa-c0b6e3`
- 目标基线：`main @ e7e6c1e`（OpenLeaf 0.68.0 / vc80）
- WIP 来源：`stash@{0}` = `9094e65`「wip: ImportMode 导入模式（0.68.0 移植前暂存）」
- 本文所有行号以 `e7e6c1e` 为准，不随未来提交漂移

---

## 0. 结论先看

| 判断 | 内容 |
|---|---|
| 8 个文件能直接落地吗 | **6 个可以**（4 个新 core 文件 + BookStore / FolderImportActivity / PickerImport / MainActivity 的拖拽 hunk），1 个文件里 **2 个 hunk 不行** |
| 冲突性质 | **不是行号偏移，是宿主 UI 被删了**。0.68.0 移除了「导入来源」对话框，`showImportSources()` 已不存在 |
| 除冲突外还有几处坑 | **5 处**：`importDialog` 字段被占用、4 处文案把「不复制」写成既成事实、授权前置门槛与 COPY 模式矛盾、`referenceFiles` 是禁用占位、2 个死代码（`needingAuth` / `modeSummary`） |
| 建议路径 | 分段重放（§5），**不要 `git stash pop`** |
| 工作量粗估 | 机械部分 ~30 分钟；重写落点 + 文案/门槛 ~1–2 小时；验证另计 |

---

## 1. 现状清点

### 1.1 四个改动文件（+132 / −21 行）

| 文件 | 改动行 | 做了什么 |
|---|---|---|
| `BookStore.java` | +31 | 新增 `importUri(..., ImportMode mode)` 重载；COPY 分支转 `importContent`；两参数重载保持默认 `REFERENCE`；复制路径补 `output.getFD().sync()`（flush 只到内核，sync 才落盘，否则断电后 rename 会得到一个全是空洞的"成功文件"） |
| `FolderImportActivity.java` | +4 | 扫描导入调用点追加 `PickerImport.readMode(app)`；失败单元格从 `ItemState.FAILED` 改为 `ImportFailure.state(itemError)` |
| `MainActivity.java` | +76 | ①导入面板加「保存方式」分组；②拖拽导入读同一份策略；③**同名文件修复**：把 `Map<String,Uri> uriByName` 换成按位置配对的 `List<Uri> bookUris`（同名会互相覆盖，前一个 Uri 直接丢失）；④同名不再当失败丢弃 |
| `PickerImport.java` | +42 | 批次构造时定格 `mode`；新增 `readMode` / `writeMode` / `modeSummary`；失败计数旁增 `needingAuth` 子计数 |

### 1.2 四个新增 core 文件

| 文件 | 字节 | 依赖风险 |
|---|---|---|
| `core/ImportMode.java` | 2435 | 无。纯 JVM 枚举（REFERENCE / COPY）+ `key/fromKey/summary`，`fromKey` 未知值回落 REFERENCE（与升级前行为一致） |
| `core/ImportModePreference.java` | 1158 | 无。`KEY = "import_mode"`、`resolve`、`defaultMode` |
| `core/ImportFailure.java` | 2824 | 依赖 `ContentContracts.ItemState.NEEDS_AUTH` —— **已核对存在**（`core/ContentContracts.java:91`） |
| `core-tests/ImportModeTest.java` | 5038 | 纯 JVM 断言，无依赖 |

---

## 2. 冲突面精确测绘

对 `git diff stash@{0}^1 stash@{0}` 逐文件、逐 hunk 实测（`git apply --check`）：

| 文件 | hunk | 结果 | 说明 |
|---|---|---|---|
| `BookStore.java` | 1–6 | **OK** | hunk2 偏移 +27、hunk3 +27、hunk4 +27、hunk5 +47、hunk6 +47 |
| `FolderImportActivity.java` | 1 | **OK** | 偏移 +602 行 |
| `PickerImport.java` | 1–3 | **OK** | 无偏移 |
| `MainActivity.java` | **hunk1**（原 :675） | **FAIL** | 追加 `importDialog = dialog;` |
| `MainActivity.java` | **hunk2**（原 :688） | **FAIL** | 插入 `CardStorage(panel)` + 两个新方法 |
| `MainActivity.java` | hunk3（原 :1689） | **OK** | 拖拽同名修复 + 读策略 |

失败原文：

```
error: while searching for:
                .setView(panel)
                .setNeutralButton("到扩展查找其他来源", (d, w) -> showExtensionSourceBoundary())
                .create();
        // 用真实两行来源替代 setItems：平台列表在部分设备不渲染，且行样式可复用 v4 分组卡。
        LinearLayout card = Ui.groupCard(this);
        card.addView(Ui.groupRow(this, "⇩", "选择文件", "从系统文件选择器导入单本或多本", () -> {
error: patch failed: app/src/main/java/org/openleaf/reader/MainActivity.java:675
```

**只有 2 个 hunk 需要人工，且都在同一个方法里。**

---

## 3. 根因：宿主方法被删，不是偏移

0.68.0 的导入入口被重构过：

| WIP 假设的锚点 | 0.68.0 实际 | 核实方式 |
|---|---|---|
| `showImportSources()` 方法是导入来源对话框 | **不存在**（`grep -c showImportSources` = 0） | `MainActivity.java` |
| 面板里有「选择文件 / 扫描文件夹」两行 `groupRow` | **不存在**（`grep "选择文件"` 只命中无关文案） | 同上 |
| `.setNeutralButton("到扩展查找其他来源", ...)` | **不存在**（`grep -c` = 0） | 同上 |
| 导入入口 | `openLocalBookImport()`（:1056）只剩一句 `startActivityForResult(new Intent(this, FolderImportActivity.class), REQUEST_LOCAL_IMPORT)` | 同上 |

也就是说：hunk1/hunk2 想挂靠的那个对话框在 0.68.0 里**没有了**。`importDialog` 字段虽然还在（:327），但用途已变成「导入进度」对话框（:2662 关闭、:2684 判空、:2695 创建、:2716 控制取消按钮）。

---

## 4. 依赖与语义核对表

| 依赖项 | 核对结果 | 处置 |
|---|---|---|
| `ContentContracts.ItemState.NEEDS_AUTH` | **存在**（`core/ContentContracts.java:91`） | 直接用 |
| `BookStore.importContent(Uri,String,String,TaggedBookPackage.Payload,CancellationSignal,String,ImportProgress)` | **存在**（`BookStore.java:853`），签名与 WIP 调用一致 | 直接用 |
| `BookStore.importReference(...)` | 存在（:772） | 直接用 |
| `DropBatch` | **已从 `reader/` 移到 `core/`**；`MAX_DROPPED_URIS`(5)、`classify`、`Kind`、`books/comics/duplicates/rejected/overflow` **全部存在** | hunk3 可直接用 |
| `PickerImport.sourceNote` | 存在，但 0.68.0 里**0 处调用** | 不要依赖它做面板说明 |
| `importDialog` 字段 | **已被「导入进度」对话框占用** | ⚠️ 新面板必须用**独立字段名**（如 `sourcesDialog`），否则 `closeImportDialog()` / `renderPickerImport()` 会误关正在进行的导入进度框 |
| 偏好存储名 | `PickerImport.readMode` 读写 `"reader"`；`FolderImportActivity.PREFS = "folder_import"` | ⚠️ 两套存储。策略统一走 `"reader"`（三条入口才会读到同一份），设置控件必须调 `PickerImport.readMode/writeMode`，**不要**用 `getSharedPreferences(PREFS,0)` |
| `FolderImportActivity.referenceFiles` | **禁用占位**（:617 `setEnabled(false)`），声明后**从未被读取** | 可改造成真正的策略控件，见 §5.4 |
| 断言「不复制到书库」的文案 | **4 处**：`:142` 副标题、`:353` 引导语、`:705` 授权弹窗、`:1158` 来源说明 | ⚠️ 一旦支持 COPY，这 4 句会与功能自相矛盾，必须条件化 |
| 授权前置门槛 | `:705` `if(!hasPermission(uri))` 直接拒绝扫描并弹「需要长期读取授权」 | ⚠️ **COPY 模式本不需要持久授权**，此门槛会让「扫描文件夹」入口永远用不上 COPY |
| `PickerImport.needingAuth` | 只赋值、**无读取方**（`grep` 仅 2 处：声明 + 赋值） | 要么补消费方，要么删 |
| `PickerImport.modeSummary` | 新增但 **0 调用**（MainActivity 用的是 `current.summary()`） | 删或接进面板 |

---

## 5. 方案：分段重放（推荐）

原则：**能机械应用的一律机械应用，只有 2 个 hunk 人工重写**；不 `stash pop`，stash 保持原样留作最终比对基线。

### 5.0 安全网

```bash
cd <repo>
git status --short                      # 必须为空
git branch backup/pre-importmode e7e6c1e
git stash list                          # 确认 stash@{0} 仍在，别动它
git checkout -b feat/import-mode-from-wip
```

导出两份补丁（后续都从文件应用，避免重复解析 stash）：

```bash
W=.tools/tmp-build/imwip && mkdir -p $W
git diff stash@{0}^1 stash@{0} > $W/tracked.patch
```

### 5.1 先落 4 个新文件（无冲突）

```bash
git checkout stash@{0}^3 -- \
  app/src/main/java/org/openleaf/reader/core/ImportMode.java \
  app/src/main/java/org/openleaf/reader/core/ImportModePreference.java \
  app/src/main/java/org/openleaf/reader/core/ImportFailure.java \
  core-tests/ImportModeTest.java
```

落完立刻单独验一次 core 门禁（新文件里 `ImportModeTest` 应被自动发现）：

```bash
powershell -NoProfile -ExecutionPolicy Bypass -Command \
 "$env:ANDROID_HOME='openleaf-workspace/.tools\android-sdk'; $env:ANDROID_SDK_ROOT=$env:ANDROID_HOME; & '.\validation\run-coretests.ps1'"
```

**判定**：`COMPILE_EXIT=0`，`RESULT: PASS` 比移植前 **+1**（当前是 `TOTAL=117`，落完后应为 `TOTAL=118`）。若 TOTAL 没变，说明测试文件没被门禁的自动发现规则收进去，先查命名/目录，**不要往下走**。

### 5.2 机械应用三个文件

```bash
git apply --include='*BookStore.java' \
          --include='*FolderImportActivity.java' \
          --include='*PickerImport.java' $W/tracked.patch
```

预期：`BookStore` 6 个 hunk 带偏移成功、`FolderImportActivity` 偏移 +602 成功、`PickerImport` 无偏移成功，**零 reject**。若出现 `--include` 不支持，改用逐文件拆包（`git apply` 的路径过滤在部分 Git 版本上是 `--include`，老版本用 `filterdiff` 或手工拆）。

此时**先编译一次**，把「机械部分与人工部分」的失败分开定位：

```bash
# 只做语法/符号检查，不跑全量
javac -encoding UTF-8 -proc:none -d /tmp/probe -cp <android.jar>:<libs> \
  app/src/main/java/org/openleaf/reader/BookStore.java
```

（或不跑，直接进入 5.3 后一次整体编译；但那样一旦报错，无法区分是机械部分还是人工部分引入的。）

### 5.3 机械应用 MainActivity 的 hunk3（拖拽同名修复）

只取 hunk3，单独成一个补丁再应用。生成方式（三行 Python，把 MainActivity 的 hunk 切成独立补丁）：

```bash
python - <<'PY'
import os,subprocess
W=os.path.expanduser('~')+r'\openleaf-workspace\.tools\tmp-build\imwip'
lines=open(W+r'\tracked.patch',encoding='utf-8',errors='replace').read().split('\n')
s=None;e=len(lines)
for i,l in enumerate(lines):
    if l.startswith('diff --git') and 'MainActivity.java' in l: s=i
    elif s is not None and l.startswith('diff --git'): e=i; break
sec=lines[s:e]; h=[i for i,l in enumerate(sec) if l.startswith('@@')]
open(W+r'\m3.patch','w',encoding='utf-8',newline='').write('\n'.join(sec[:h[0]]+sec[h[2]:])+'\n')
PY
git apply --check $W/m3.patch && git apply $W/m3.patch
```

**为什么 hunk3 可以机械应用**：它只依赖 `DropBatch`（已在 core）、`zipSignatureOk`、`ImportUseCase`，与导入面板无关。它修的是「同名文件互相覆盖导致 Uri 丢失」这个独立缺陷，**建议单独一个提交**，不要和策略功能混在一起（便于回退与 bucketing）。

### 5.4 人工重放 hunk1/hunk2 —— 核心工作量

hunk1/hunk2 要做两件事：`importDialog = dialog;` 与 `CardStorage(panel)` + `CardStorage()/setImportMode()` 两个方法。由于宿主对话框已删，**不要再造一个新的「导入来源」对话框**，改落到已有的导入设置面板：

**落点**：`FolderImportActivity.addImportSettings(LinearLayout body)`，锚点是 `:617` 那个禁用复选框。

现状（`:617`）：

```java
referenceFiles=check("直接引用原文件（不复制到书库）",true);
referenceFiles.setEnabled(false);
body.addView(referenceFiles);
body.addView(Ui.text(this,"导入只登记原文件与书籍信息；……不会自动改为复制导入。",12,Ui.MUTED));
```

改造成真正可用的二选一（同款 `Ui.groupRow` 风格，或保留 CheckBox 语义反转）：

1. 删掉 `referenceFiles` 的 `setEnabled(false)`，或整体替换为两行 `Ui.groupRow`：
   - 「引用原文件」→ `PickerImport.writeMode(this, ImportMode.REFERENCE)`
   - 「复制到应用内」→ `PickerImport.writeMode(this, ImportMode.COPY)`
   - 每行副标题用 `mode == current ? "当前 · …" : "…"` 表达选中态（与 WIP 里 `CardStorage` 的写法一致，可直接搬）
2. 当前值来自 `PickerImport.readMode(this)`（读 `"reader"` 存储）。**不要**读 `getSharedPreferences(PREFS,0)`。
3. 切换后立刻重开/重绘设置面板，让「当前」标记生效（`FolderImportActivity` 已有 `showSettings()`，可先 `dismiss()` 再调）。
4. 把一段 `Ui.notice(this, current.summary())` 放在两行下面，说明代价——WIP 里这段文案已经写好，直接复用。

**不要做的事**：不要在 `MainActivity` 里再加一个「保存方式」分组。0.68.0 的 `MainActivity` 已经没有导入面板，硬塞回去等于复活一个刚被删掉的界面，会和新的导入入口（`openLocalBookImport()` → `FolderImportActivity`）形成两个入口，用户看到两套设置。

**如果坚持要 `MainActivity` 侧也可见**：只在 `openLocalBookImport()` 之前插一个一次性确认（不在每本书的导入流程里），且必须用独立字段名 `sourcesDialog`，**绝对不能复用 `importDialog`**（那个字段正在被导入进度条使用，复用会导致进度框关不掉或误关）。

### 5.5 文案与授权门槛对齐（不做这步，功能自相矛盾）

| 位置 | 现状 | 改法 |
|---|---|---|
| `FolderImportActivity:142` `sourceSub` | 「直接引用原文件，不复制到书库」 | 改为按当前模式取文：引用 → 原文案；复制 → 「复制到应用内，原文件可移走」 |
| `:353` 引导语 | 「……直接引用原文件，不复制到书库，也不会上传内容。」 | 同上条件化，保留「不上传内容」这句真话 |
| `:705` 授权弹窗 | 「直接引用原文件需要文件夹的长期读取权限……」并且**直接 return，不让扫描** | ⚠️ 按模式分支：`REFERENCE` 保持拒绝；`COPY` 放行（临时授权足够），并在扫描结果里提示「本次为复制导入，不保留原件关联」 |
| `:1158` 来源说明 | 「直接引用原文件，不复制到书库」 | 条件化 |

`:705` 这条是关键：不改它，**COPY 模式在「扫描文件夹」入口根本走不到**，只能从「选择文件」用，等于功能半残。WIP 本身没处理这一点（它的 `FolderImportActivity` 改动只在导入调用点传了 mode），属于 WIP 的既有缺口，rebase 时一并补上。

### 5.6 清死代码（二选一，别留着）

- `PickerImport.needingAuth`：要么在导入结果里显示「其中 N 项可通过重新授权修复」（这才是它存在的意义，也呼应 `ImportFailure.advice()`），要么删掉。
- `PickerImport.modeSummary`：要么接进面板说明，要么删（`CardStorage` 用的是 `current.summary()`）。

### 5.7 提交拆分建议

| 提交 | 内容 | 可独立回退 |
|---|---|---|
| ① `feat(import): 导入持久化策略 REFERENCE/COPY` | 4 个新 core 文件 + BookStore + PickerImport + FolderImportActivity 调用点 | 是 |
| ② `fix(import): 同名拖拽文件按位置配对，避免 Uri 丢失` | MainActivity hunk3（拖拽）+ `sync()` 落盘（若想更细可再拆） | 是 |
| ③ `feat(import): 设置面板暴露保存方式 + 文案/授权门槛按模式对齐` | FolderImportActivity 设置面板 + 4 处文案 + `:705` 分支 | 是 |

拆开的好处：②是缺陷修复，即使③有争议也能先合。

---

## 6. 验收判定（每条都可测，不接受"看起来对"）

| # | 项 | 判定 |
|---|---|---|
| 1 | core 门禁 | `COMPILE_EXIT=0`，`PASS=TOTAL=118`（含 `ImportModeTest`），比移植前 +1 |
| 2 | 全量编译 | `assembleDebug` BUILD SUCCESSFUL；`assembleRelease` 也过（证明没碰签名/资源） |
| 3 | 引用模式回归 | 默认 `REFERENCE`，导入一本新书后书架记录指向原 URI，`filesDir/books` 下**没有**多出副本 |
| 4 | 复制模式 | 切 COPY 后导入同一本，`filesDir/books` 下出现副本，**移走/删除原文件后仍可打开**；书架记录指向副本 |
| 5 | 模式作用于三条入口 | 选择文件 / 扫描文件夹 / 拖拽 三个入口都按同一份 `"reader"` 偏好执行（用 logcat 或文件系统取证，不能只看一处） |
| 6 | 扫描文件夹 + COPY | `:705` 门槛已放行，**不弹**「需要长期读取授权」就能完成复制导入 |
| 7 | 文案不自相矛盾 | COPY 模式下，`:142/:353/:705/:1158` 四处**不出现**「不复制到书库」 |
| 8 | 同名拖拽修复 | 拖入两个同名不同内容的文件 → 两本都入库（内容相同则合并），**不丢 Uri**；旧实现在 `uriByName` Map 上会覆盖 |
| 9 | 落盘耐久 | 复制模式导入过程中 kill 进程 → 重启后书架**不出现**半文件（`.part` 未 rename） |
| 10 | 失败分类 | 撤销目录授权后导入 → 任务项状态为 `NEEDS_AUTH` 而非 `FAILED`；若保留 `needingAuth`，结果页计数与明细一致 |

---

## 7. 风险与非目标

**风险**

1. `:705` 授权门槛放开后，COPY 模式可能在无持久授权的目录上产生「副本成功、但用户以为还能引用原件」的误解 → 必须给一次性提示，且书架不保留原件关联。
2. 复制模式让书架多占一份空间；`BookStore.importContent` 已有 `.part` + 校验 + rename，但**没有可用空间预检**（与音频写回同一个遗留问题）。大文件导入需注意。
3. `DropBatch` 已迁到 `core`，若后续再移动包路径，hunk3 会重新冲突；建议在提交信息里写清依赖。
4. 拆分 3 个提交后，①与③之间存在中间态（有策略、无 UI）——这个中间态默认 `REFERENCE`，行为与现状一致，可安全存在。

**非目标（本轮不做）**

- 不重做导入入口的信息架构（0.68.0 刚把来源对话框删掉，不要在 rebase 里复活它）
- 不改 `ImportUseCase` / `JobRepository` 的任务模型
- 不动 `.olbook` 书包路径（它本来就强制解包复制，与策略无关，WIP 也明确跳过了）
- 不引入新依赖

---

## 8. 回滚

| 场景 | 操作 |
|---|---|
| 中途放弃 | `git checkout main && git branch -D feat/import-mode-from-wip`；stash 从未被 pop，**原 WIP 完好** |
| 只回退某个提交 | 三个提交彼此独立，按 §5.7 单独 `revert` |
| 需要回到 rebase 前的原始 WIP | `git stash apply stash@{0}`（在 `main` 上仍会冲突于 MainActivity，但内容可在） |
| 想对比 rebase 结果与原 WIP | `git diff stash@{0}^1 stash@{0} -- <file>` 逐文件比 |

---

## 9. 附：一条命令自查清单

执行前跑一遍，任何一项不符就停下：

```bash
git rev-parse --short HEAD                      # e7e6c1e
git status --short | wc -l                      # 0
git stash list | head -1                        # stash@{0} 是 ImportMode
git cat-file -e stash@{0}^3:app/src/main/java/org/openleaf/reader/core/ImportMode.java && echo OK
grep -c NEEDS_AUTH app/src/main/java/org/openleaf/reader/core/ContentContracts.java   # ≥1
ls app/src/main/java/org/openleaf/reader/core/DropBatch.java                          # 存在（在 core 下）
grep -c "showImportSources" app/src/main/java/org/openleaf/reader/MainActivity.java    # 0，证明宿主已删
```
