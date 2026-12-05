# OpenLeaf「面板关闭后焦点回到打开按钮」最小移植规格（只读研究）

- 研究日期：2026-11-28
- 目标仓库：`openleaf-workspace/openleaf-qa-c0b6e3`，分支 `reading-batch-064`，HEAD `9be81d4`（`9be81d4356a67db5ff0ccea79eef734cd20dbe0b`），工作树干净。
- 来源仓库：`openleaf-workspace/openleaf-paragraph-preview`，HEAD `4c39760`，提交 `0e86dc9`（`0e86dc9710ec13dbc23d4f3bc681000637aa4b2f`，"Restore reader settings focus when parent window returns"，2026-11-27 20:05 +0800）。
- 红线遵守：本次仅 `git show` / `git log` / `grep` / `Read` 与写本报告一份 markdown；**未改源码、未提交、未构建、未装包、未碰设备**。

## 0. 结论速览

**能。** 焦点回退可以在**完全不改现有无参签名**的前提下实现。核心做法：新增 `ReaderReturnFocus.java`（照搬 0e86dc9，纯新增文件），在 `ReaderActivity` 加一个 `private View lastOptionsTrigger` 字段，在「更多」按钮的 `OnClickListener` 里把 `v` 记入该字段，在 `showReaderOptions(String, LinearLayout)` 创建 dialog 时**快照**该字段为 final 局部变量，并在 dialog 的 `setOnDismissListener` 中调用 `ReaderReturnFocus.restore(returnTo)`。共 1 个新文件 + 3 处必做 hunk（其中 2 处各 1 行）+ 1 处可选嵌套 hunk。`openMoreMenu()` / `settings()` / `visualSettings()` / `controlSettings()` / `textSettings()` / `showReaderOptions()` 六个方法的签名一个都不动；B 批 T05 的一级入口（第 604–615 行）与段落体检无参入口（`this::openParagraphPreview`）均不触碰。

---

## 1. `0e86dc9` 完整读取

### 1.1 提交概况

```
commit 0e86dc9710ec13dbc23d4f3bc681000637aa4b2f
Author: OpenLeaf Contributors <openleaf@example.com>
Date:   Fri Nov 27 20:05:16 2026 +0800
    Restore reader settings focus when parent window returns

 .../java/org/openleaf/reader/ReaderActivity.java   | 41 ++++++++------
 .../org/openleaf/reader/ReaderReturnFocus.java     | 64 ++++++++++++++++++++++
 2 files changed, 88 insertions(+), 17 deletions(-)
```

改动文件仅两个：`ReaderActivity.java`（M）、`ReaderReturnFocus.java`（A）。

### 1.2 `ReaderReturnFocus.java` 全文（64 行，原文摘录）

```java
 1  package org.openleaf.reader;
 2
 3  import android.content.Context;
 4  import android.view.View;
 5  import android.view.ViewTreeObserver;
 6  import android.view.accessibility.AccessibilityManager;
 7  import android.view.accessibility.AccessibilityNodeInfo;
 8
 9  /** Restores the initiating control only after its own window regains focus. */
10  final class ReaderReturnFocus {
11      private ReaderReturnFocus() { }
12
13      static void restore(View target) {
14          if (target == null || !target.isAttachedToWindow()) return;
15          if (target.hasWindowFocus()) {
16              target.post(() -> apply(target));
17              return;
18          }
19          ViewTreeObserver observer = target.getViewTreeObserver();
20          if (observer.isAlive()) new Pending(target, observer).start();
21      }
22
23      private static void apply(View target) {
24          if (!target.isAttachedToWindow() || !target.hasWindowFocus() || !target.isShown()
25                  || !target.isEnabled()) return;
26          target.setFocusableInTouchMode(true);
27          target.requestFocus();
28          AccessibilityManager manager = (AccessibilityManager) target.getContext()
29                  .getSystemService(Context.ACCESSIBILITY_SERVICE);
30          if (manager != null && manager.isEnabled() && manager.isTouchExplorationEnabled()) {
31              target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
32          }
33      }
34
35      private static final class Pending implements ViewTreeObserver.OnWindowFocusChangeListener,
36              View.OnAttachStateChangeListener {
37          private final View target;
38          private final ViewTreeObserver observer;
39
40          Pending(View target, ViewTreeObserver observer) {
41              this.target = target;
42              this.observer = observer;
43          }
44
45          void start() {
46              target.addOnAttachStateChangeListener(this);
47              observer.addOnWindowFocusChangeListener(this);
48          }
49
50          private void stop() {
51              if (observer.isAlive()) observer.removeOnWindowFocusChangeListener(this);
52              target.removeOnAttachStateChangeListener(this);
53          }
54
55          @Override public void onWindowFocusChanged(boolean focused) {
56              if (!focused) return;
57              stop();
58              target.post(() -> apply(target));
59          }
60
61          @Override public void onViewAttachedToWindow(View view) { }
62          @Override public void onViewDetachedFromWindow(View view) { stop(); }
63      }
64  }
```

### 1.3 机制说明（"用什么 View 引用、何时 restore、如何防空引用"）

1. **用什么 View 引用**：`restore(View target)` 的 `target` 是**打开面板的那个控件**——顶层是工具栏「更多」按钮，嵌套层是父面板里的「可视选项 / 控制选项 / 文本与网络」按钮。0e86dc9 通过**逐层传参**把引用传下去：`openMoreMenu(View trigger)` → `settings(View returnTo)` / `visualSettings(View returnTo)` / `controlSettings(View returnTo)` / `textSettings(View returnTo)` → `showReaderOptions(String, LinearLayout, View)`；`showReaderOptions` 内 `dialog.setOnDismissListener(d -> ReaderReturnFocus.restore(returnTo));`（原文第 2954 行附近）。
2. **嵌套层如何拿到 View**：新增 `addSettingsGroup(LinearLayout, String, String, Consumer<View>)`，把原来 `settingsItemButton(label, this::visualSettings, desc)` 的 `Runnable` 换成 `Consumer<View>`，用 `button.setOnClickListener(open::accept)` 把**被点击的按钮自身**（OnClickListener 的 `v` 参数）作为下一层的 `returnTo`。这是嵌套回退的关键——每层 dialog 的 dismiss 回调捕获各自的 `returnTo` 局部参数，互不覆盖。
3. **何时 restore**：在 dialog 的 `OnDismissListener` 里调用 `restore()`。但 `restore()` 并不立刻 `requestFocus()`：
   - 第 14 行先做 `null` + `isAttachedToWindow()` 双重守卫——**这就是"面板未打开/触发者已销毁时空引用"的防线**；
   - 第 15–18 行：若 target 所在窗口已有焦点，`target.post(...)` 投递到下一消息循环再 `apply`；
   - 第 19–20、45–59 行：若窗口尚未拿回焦点（典型场景：子面板 dismiss 瞬间焦点还在交接、父窗口尚未恢复），用 `ViewTreeObserver.OnWindowFocusChangeListener` + `View.OnAttachStateChangeListener` 组成 `Pending`，**等到 `onWindowFocusChanged(true)` 才 `stop()` 监听并 `target.post(() -> apply(target))`**；`onViewDetachedFromWindow` 时 `stop()` 防止泄漏。这样避免与 dialog dismiss 的窗口焦点交接"抢焦点"。
4. **apply 的四重守卫 + TalkBack 双通道**：第 24–25 行再查 `isAttachedToWindow / hasWindowFocus / isShown / isEnabled`；第 26–27 行 `setFocusableInTouchMode(true)` + `requestFocus()` 处理普通输入焦点；第 28–32 行在 `AccessibilityManager.isEnabled() && isTouchExplorationEnabled()`（即 TalkBack 开启）时**额外**发 `ACTION_ACCESSIBILITY_FOCUS`，覆盖无障碍焦点。两条通道缺一不可。

### 1.4 `ReaderActivity.java` 的全部 hunk（原文摘录）

```diff
@@ -402,7 +402,8 @@ public final class ReaderActivity extends Activity {
-        Button more = Ui.button(this, "更多", this::openMoreMenu, "更多阅读操作"); toolbar.addView(more);
+        Button more = Ui.button(this, "更多", () -> { }, "更多阅读操作");
+        more.setOnClickListener(this::openMoreMenu); toolbar.addView(more);

@@ -582,7 +583,7 @@
-    private void openMoreMenu() {
+    private void openMoreMenu(View trigger) {
@@ -595,7 +596,7 @@
-        labels.add("阅读设置"); actions.add(this::settings);
+        labels.add("阅读设置"); actions.add(() -> settings(trigger));

@@ -2803,18 +2804,25 @@
-    private void settings() {
+    private void settings(View returnTo) {
@@
-        panel.addView(settingsItemButton("可视选项  ·  字体、字号、主题", this::visualSettings, "可视选项"));
-        panel.addView(settingsItemButton("控制选项  ·  翻页、动画、手势", this::controlSettings, "控制选项"));
-        panel.addView(settingsItemButton("文本与网络  ·  编码、重排、预取", this::textSettings, "文本与网络"));
-        showReaderOptions("阅读设置", panel);
+        addSettingsGroup(panel, "可视选项  ·  字体、字号、主题", "可视选项", this::visualSettings);
+        addSettingsGroup(panel, "控制选项  ·  翻页、动画、手势", "控制选项", this::controlSettings);
+        addSettingsGroup(panel, "文本与网络  ·  编码、重排、预取", "文本与网络", this::textSettings);
+        showReaderOptions("阅读设置", panel, returnTo);
     }

+    private void addSettingsGroup(LinearLayout panel, String label, String description,
+                                  java.util.function.Consumer<View> open) {
+        Button button = settingsItemButton(label, () -> { }, description);
+        button.setOnClickListener(open::accept);
+        panel.addView(button);
+    }
+
-    private void visualSettings() {
+    private void visualSettings(View returnTo) {
@@ -2844,10 +2852,10 @@
-        showReaderOptions("可视选项", panel);
+        showReaderOptions("可视选项", panel, returnTo);

-    private void controlSettings() {
+    private void controlSettings(View returnTo) {
@@
-        showReaderOptions("控制选项", panel);
+        showReaderOptions("控制选项", panel, returnTo);

-    private void textSettings() {
+    private void textSettings(View returnTo) {
@@
-        showReaderOptions("文本与网络", panel);
+        showReaderOptions("文本与网络", panel, returnTo);

-    private void showReaderOptions(String title, LinearLayout panel) {
+    private void showReaderOptions(String title, LinearLayout panel, View returnTo) {
@@
-        // 焦点回退需设备确认：showReaderOptions 的上游触发者可能是另一个对话框按钮，
-        // 没有稳定可复用的触发视图，故不冒然加 setOnDismissListener 抢焦点。
+        dialog.setOnDismissListener(d -> ReaderReturnFocus.restore(returnTo));
```

**这正是被排除的原因**：6 个方法签名全改 + 「更多」按钮绑定重写 + 新增 `addSettingsGroup` 改写 `settings()` 内部三行；与 B 批 T05（一级入口上提）和段落体检合并的无参入口直接冲突。

### 1.5 历史验证状态（与本报告第 4 节呼应）

交付物 `OpenLeaf-A11Y-设置返回焦点复验.md` 记载：该提交在 **Android 17 / API 37、设备 `25102RKBEC`、普通输入模式（TalkBack 未启用）** 下三条路径 `focused=true` 通过（可视选项「关闭」→ 阅读设置「可视选项」；控制选项返回 → 阅读设置「控制选项」；阅读设置「关闭」→ 工具栏「更多」）。报告明确写道：**"普通输入焦点通过不能替代 TalkBack 的无障碍焦点和实际语音"**，TalkBack 重放被列为"下一道门禁"，**当时未完成**。

---

## 2. 当前分支的面板系统（HEAD `9be81d4`）

### 2.1 签名与行号复核（team-lead 给出的行号全部准确）

| 行号 | 现状 | 备注 |
|---|---|---|
| 409 | `Button more = Ui.button(this, "更多", this::openMoreMenu, "更多阅读操作"); toolbar.addView(more);` | `Ui.button` 内部第 32 行 `b.setOnClickListener(v->onClick.run())`，`v` 未外传 |
| 591 | `private void openMoreMenu()` | 无参 |
| 611–612 | `labels.add("可视选项"); actions.add(this::visualSettings);` / `labels.add("控制选项"); actions.add(this::controlSettings);` | **B 批 T05 上提的一级入口**（`5c21e03`），无参方法引用 |
| 613–615 | `if (supportsPaging() && debugParagraphTools() && prefs.getBoolean("paragraphPreview", true)) { labels.add("段落体检（试用）"); actions.add(this::openParagraphPreview); }` | **段落体检无参入口**（`89553ab` 合并），不得改签名 |
| 616 | `labels.add("阅读设置"); actions.add(this::settings);` | 无参方法引用 |
| 617–620 | `new AlertDialog.Builder(this).setTitle("更多阅读操作").setItems(...).setNegativeButton("关闭", null).show();` | 「更多」本身是**系统列表 AlertDialog**，非自定义 View |
| 2875 | `private void settings()` | 无参；2880–2882 三个 `settingsItemButton(..., this::visualSettings/controlSettings/textSettings, ...)` |
| 2886 | `private void visualSettings()` | 无参；2916 `showReaderOptions("可视选项", panel)` |
| 2919 | `private void controlSettings()` | 无参；2979 `showReaderOptions("控制选项", panel)`；2945–2957 内部还有「阅读方式 / 翻页动画」两级 AlertDialog |
| 2982 | `private void textSettings()` | 无参；3001 `showReaderOptions("文本与网络", panel)` |
| 3004 | `private void showReaderOptions(String title, LinearLayout panel)` | 两参 |
| 3010–3017 | `new AlertDialog.Builder(this).setTitle(title).setView(settingsScroll).setNegativeButton("关闭", null).create()` → `setOnShowListener` 设背景 → `dialog.show()` | 面板本体 |
| 3018–3020 | `Button closeButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE); if (closeButton != null) closeButton.setContentDescription("关闭" + title + "面板");` | A11Y-1 补的语义 |
| 3021–3022 | 注释："焦点回退需设备确认：showReaderOptions 的上游触发者可能是另一个对话框按钮，没有稳定可复用的触发视图，故不冒然加 setOnDismissListener 抢焦点。" | **本次要替换的位置** |

### 2.2 「面板」到底是什么

- **「更多」面板**：`AlertDialog.Builder.setItems()` 的**系统列表对话框**，列表项由系统 `CheckedTextView` 承载。
- **阅读设置 / 可视选项 / 控制选项 / 文本与网络面板**：`Ui.column(this)` 构造的 `LinearLayout`（内部是 `settingsItemButton` 生成的 `Button`），外层包一层 `ScrollView`，再通过 `AlertDialog.Builder.setView(settingsScroll).setNegativeButton("关闭", null).create()` 挂进 **AlertDialog 的自定义 View**。所以"面板"= **带自定义 View 的 AlertDialog**，不是独立 Activity，也不是常驻 View。
- **层级关系（调用图）**：
  ```
  工具栏「更多」(Button, line 409)
    └─ openMoreMenu() → AlertDialog(系统列表)
         ├─ 可视选项/控制选项 (T05 一级入口, line 611/612) → visualSettings()/controlSettings() → showReaderOptions()
         ├─ 段落体检（试用）(line 614, 无参) → openParagraphPreview()
         └─ 阅读设置 (line 616) → settings() → showReaderOptions("阅读设置")
                                      └─ 面板内「可视选项/控制选项/文本与网络」按钮 (line 2880-2882)
                                           → visualSettings()/controlSettings()/textSettings() → showReaderOptions()
  ```
  即最多两级 dialog 叠加（更多 → 阅读设置 → 可视选项）。

### 2.3 关闭/返回时焦点如何处置

现状**没有任何显式 restore**：`showReaderOptions()` 第 3021–3022 行注释明确说明未加 `setOnDismissListener`。真机证据（`deliverables/evidence-a11y01/REPORT.md` §5）：

- 320dp 打开「控制选项」→ 点系统「关闭」→ `dumps/01-320-focus-after-close.xml` 回到父「阅读设置」面板，**无任何 `focused="true"` 节点**；
- 再按返回键关闭「阅读设置」→ `dumps/01-320-focus-after-back.xml` 回到阅读页，**仍无 `focused="true"` 节点**；窗口焦点为 ReaderActivity，但未落到「更多」或任何具体控件；
- 事后单次点击「排版」即可打开面板（`focus-retap.xml`），触摸不受影响；
- 结论登记为 **观察项（未实现，实测无回退）**，不是 FAIL，也不是 PASS。TalkBack 用户关闭面板后需重新探索/滑动定位。

---

## 3. 最小移植规格（核心交付）

### 3.1 路径评估

| 路径 | 做法 | 稳定性 | 侵入性 | 结论 |
|---|---|---|---|---|
| **A（推荐）** | 加 `private View lastOptionsTrigger`；在「更多」按钮的 `OnClickListener` 里把 `v` 记入字段；`showReaderOptions()` 创建 dialog 时快照为 final 局部；dismiss 回调 `ReaderReturnFocus.restore(returnTo)` | **最高**——`OnClickListener.onClick(View v)` 的 `v` 必定是被点的 Button，与输入焦点/无障碍焦点状态无关；TalkBack 双击和触摸点击都成立 | 1 新文件 + 1 字段 + 1 行按钮监听 + 1 行快照 + 1 行 dismiss | **采纳** |
| B | 在 `openMoreMenu()` 入口 `lastOptionsTrigger = getCurrentFocus()` | 中偏低——TalkBack 的 accessibility focus 与 input focus 不必然同步；`getCurrentFocus()` 在触摸模式可能为 null 或根View。且 `getCurrentFocus()` 在 dialog 列表 item 被点时拿到的是即将销毁的 `CheckedTextView`，不是「更多」 | 最小（openMoreMenu 内 1 行） | 不采纳作主路径；可作兜底但会引入不确定性 |
| C（0e86dc9 原方案） | 6 个方法加 `View trigger/returnTo` 参数 + 重写「更多」绑定 + 新增 `addSettingsGroup` | 高（嵌套层每层捕获自己的 final `returnTo`） | 签名全改，与 T05 / 段落体检入口冲突 | **明确不采纳** |
| D | 在 `showReaderOptions()` 内直接 `getCurrentFocus()` 当 trigger | **不可用**——顶层入口的上游是「更多」列表 item（`CheckedTextView`），dialog 一 dismiss 该 View 即销毁，`restore` 第 14 行 `isAttachedToWindow()` 守卫直接 return；这正是 0e86dc9 原注释"没有稳定可复用的触发视图"的所指 | — | 禁止 |

**关键设计点**：必须在 `showReaderOptions()` 里把字段**快照**成 final 局部变量，dismiss 回调只用快照。原因见 §5 风险 3——若直接在 dismiss 回调里读字段，嵌套面板关闭时字段可能已被后续点击覆盖。

### 3.2 必做 hunk（4 处，按文件与行号）

#### Hunk 1（新增文件）：`app/src/main/java/org/openleaf/reader/ReaderReturnFocus.java`

**照搬 §1.2 的 64 行原文**，逐字复制，一行不改。纯新增文件，与任何现有签名零冲突。

#### Hunk 2（字段）：`ReaderActivity.java` 第 108 行之后

当前第 106–108 行：
```java
    // 0.57.0 P1-2：排版草稿与面板视图引用，生命周期与排版 dialog 完全绑定。
    private StyleDraft styleDraft;
    private StylePanelViews stylePanelViews;
```
插入：
```java
    // A11Y 焦点回退：记录最近一次打开设置面板的触发控件；面板 dismiss 时按此 View 还焦点。
    private View lastOptionsTrigger;
```

#### Hunk 3（记录 trigger）：`ReaderActivity.java` 第 409 行之后新增 1 行

当前：
```java
        Button more = Ui.button(this, "更多", this::openMoreMenu, "更多阅读操作"); toolbar.addView(more);
```
改为（保留原行，仅追加一行）：
```java
        Button more = Ui.button(this, "更多", this::openMoreMenu, "更多阅读操作"); toolbar.addView(more);
        more.setOnClickListener(v -> { lastOptionsTrigger = v; openMoreMenu(); });
```
- 第二行**覆盖** `Ui.button` 内部第 32 行设置的 listener，行为等价（仍是调用 `openMoreMenu()`），额外把 `v`（「更多」Button 本身）记入字段。
- `Ui.button` 本身**不改**（全 App 共用，改动会波及书库/MainActivity）。
- 备选写法（等价，0e86dc9 风格）：`Button more = Ui.button(this, "更多", () -> { }, "更多阅读操作"); more.setOnClickListener(v -> { lastOptionsTrigger = v; openMoreMenu(); }); toolbar.addView(more);`——diff 稍大，不推荐。

#### Hunk 4（dismiss 时还焦点）：`ReaderActivity.java` 第 3004 行 + 第 3021–3022 行

第 3004 行方法体内第一行插入快照：
```java
    private void showReaderOptions(String title, LinearLayout panel) {
        final View returnTo = lastOptionsTrigger; // 面板创建时快照，避免嵌套层覆盖字段
```
第 3021–3022 行两行注释替换为一：
```java
        dialog.setOnDismissListener(d -> ReaderReturnFocus.restore(returnTo));
```
其余行（`dialog.show()`、closeButton desc）保持原样。`showReaderOptions(String, LinearLayout)` 签名不变。

### 3.3 可选 hunk（嵌套精确回退）：`ReaderActivity.java` 第 2880–2882 行

**不做也能用**：嵌套面板关闭时，快照仍是「更多」Button；因父 dialog 尚未关闭、Activity 窗口无焦点，`ReaderReturnFocus.restore` 会挂 `Pending` 等父窗口恢复焦点，最终焦点落到「更多」（与 0e86dc9 的顶层语义一致，只是嵌套按钮本身拿不到焦点）。若 QA 要求"每级都回到自己的打开按钮"，将第 2880–2882 行三行各展开为两行：

```java
        Button visualEntry = settingsItemButton("可视选项  ·  字体、字号、主题", this::visualSettings, "可视选项");
        visualEntry.setOnClickListener(v -> { lastOptionsTrigger = v; visualSettings(); });
        panel.addView(visualEntry);
        Button controlEntry = settingsItemButton("控制选项  ·  翻页、动画、手势", this::controlSettings, "控制选项");
        controlEntry.setOnClickListener(v -> { lastOptionsTrigger = v; controlSettings(); });
        panel.addView(controlEntry);
        Button textEntry = settingsItemButton("文本与网络  ·  编码、重排、预取", this::textSettings, "文本与网络");
        textEntry.setOnClickListener(v -> { lastOptionsTrigger = v; textSettings(); });
        panel.addView(textEntry);
```
配合 Hunk 4 的快照，每层 dialog 都持有自己创建时的 trigger，互不覆盖。**仍不改任何方法签名。**

### 3.4 与 T05 / 段落体检的冲突规避（逐条核对）

| 冲突源 | 规避方式 |
|---|---|
| B 批 T05（`5c21e03`）上提的一级入口 | Hunk 3 只动第 409 行按钮绑定；`openMoreMenu()` 方法体（含第 604–615 行 T05 新增的 A−/A＋/主题/可视选项/控制选项）**一行未改**。`this::visualSettings` / `this::controlSettings` / `this::settings` 无参方法引用原样保留 |
| 段落体检试用 UI（`89553ab` 合并） | 第 613–615 行 `this::openParagraphPreview` 无参入口**不在任何 hunk 内**；`textSettings()` 第 2995–3000 行的段落体检开关也不动 |
| 六个方法签名 | `openMoreMenu()` / `settings()` / `visualSettings()` / `controlSettings()` / `textSettings()` / `showReaderOptions()` **全部保持现状**；不引入 `addSettingsGroup`、`Consumer<View>` 等 0e86dc9 的签名级改动 |
| `Ui.button` | 不改公共工具（仅覆盖「更多」单个实例的 listener） |
| 其他 dialog 的 dismiss 逻辑 | 第 1766 行 `cancelRulePreview()`、第 2362 行字体预览、第 2650 行 `clearStyleDraft()` 等 `setOnDismissListener` 一律不动；新增 listener 仅挂在 `showReaderOptions()` 创建的 dialog 上 |
| 编译面 | `View` / `ViewTreeObserver` 已在 `ReaderActivity.java` 第 39–40 行导入；`ReaderReturnFocus.java` 自带 import；无新依赖 |

---

## 4. TalkBack 验证口径

### 4.1 当前环境能否实测 TalkBack

- **设备**：`<真机序列号>`（Android 17 / API 37，density 480 ⇒ 1dp=3px）。`evidence-a11y01/REPORT.md` §TalkBack 状态记载：`com.google.android.marvin.talkback` **已安装**；QA 通过 `settings put secure enabled_accessibility_services com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService` 开启成功，`dumpsys accessibility` 显示 TalkBack 已绑定；并用 DPAD（`input keyevent 22/21`）实际移动焦点，dump 到 `focused="true"` 的「更多 / 编辑 / 排版 / 返回」节点。
- **能力边界**：同报告记载 `logcat -d` **未输出 TTS 字幕文本**，故**实际语音朗读无法从 logcat 取证**；QA 的替代口径是以 `uiautomator dump` 中 focused 节点的 `content-desc` 作为"读出了什么"的证据。首次启用 TalkBack 会弹 TTS/权限向导，需处理后保持开启。
- **判断**：**这台设备可以实测 TalkBack 的"焦点位置 + 节点语义"，但不能取证实际语音输出**。本次研究未碰设备，未验证当前 `<真机序列号>` 上 TalkBack 是否仍处于启用状态；QA 接手时需先确认/恢复无障碍服务设置，完成后还原原设置（历史报告还原值为 `com.miui.carlink/...FocusAccessibilityService`）。
- **历史门禁仍未闭环**：0e86dc9 的复验是在**另一台设备 `25102RKBEC`、普通输入模式**下做的，TalkBack 重放被明确列为"下一道门禁"且当时未完成；A11Y-1 取证也只做到 TalkBack 已启用 + DPAD 聚焦，焦点回退当时是观察项。因此本轮修复后的 TalkBack 重放是**首次真正闭环**。

### 4.2 QA 真机验证步骤（建议直接用隔离包，不覆盖正式包）

前置：安装本轮构建的隔离包（不同 applicationId / 不同版本号），开启 TalkBack，确认 `dumpsys accessibility` 已绑定；准备 `uiautomator dump` 抓取 focused 节点。

| # | 操作 | 期望焦点落点 | 取证方式 |
|---|---|---|---|
| 1 | 阅读页 TalkBack 导航到工具栏「更多」并双击 | 焦点在「更多」（desc=更多阅读操作） | `uiautomator dump` 该节点 `focused="true"` |
| 2 | 双击「更多」打开列表 → 导航到「阅读设置」→ 双击 | 「更多」dialog 关闭，阅读设置 dialog 打开 | — |
| 3 | 在阅读设置面板点「关闭」或按系统返回 | **焦点回到阅读页工具栏「更多」**，dump 中该节点 `focused="true"`；再次双击可重新打开「更多」 | `dump` + 二次双击验证 |
| 4 | 再次打开「更多」→「阅读设置」→ 面板内「可视选项」→ 双击 | 可视选项 dialog 打开，阅读设置 dialog 仍在下层 | — |
| 5 | 关闭「可视选项」（关闭按钮/返回键） | 焦点回到父「阅读设置」dialog 的**「可视选项」按钮**（若做了 §3.3 可选 hunk）；未做则允许焦点暂不落具体控件，但下层「阅读设置」退出后须回到「更多」 | `dump` |
| 6 | 再关闭「阅读设置」 | 焦点回到工具栏「更多」 | `dump` |
| 7 | 对照路径：TalkBack 导航「更多」→「可视选项」（T05 一级入口）→ 关闭 | 焦点回到「更多」（顶层入口必须覆盖） | `dump` |
| 8 | 对照路径：TalkBack 导航「更多」→「控制选项」（T05 一级入口）→ 返回键关闭 | 焦点回到「更多」 | `dump` |
| 9 | 对照回归：TalkBack 导航「更多」→「段落体检（试用）」→ 退出 | 该无参入口仍可正常打开/退出，焦点行为无异常（本轮不改它） | `dump` + 功能回归 |

**通过标准**：每条目标路径 dump 中都能读到预期 `focused="true"` 节点且 `content-desc` 正确；二次双击可重新打开对应入口；无"关闭后面板无法再次触摸打开"的回归。语音文本无法从 logcat 取证时，以 focused 节点 desc 为准并在报告注明口径限制。

---

## 5. 风险与不做清单

### 5.1 风险

1. **trigger 被回收/失效**：`ReaderReturnFocus.apply()` 第 24–25 行四重守卫 + `restore()` 第 14 行 `isAttachedToWindow()` 守卫，触发者被销毁时静默 no-op，不会崩溃。`Pending.onViewDetachedFromWindow` 会 `stop()`，不强持有已脱离窗口的 View 监听。
2. **面板 dismiss 与 Activity finish 竞争**：若用户按「返回」退出整个 ReaderActivity，dialog dismiss 时「更多」Button 可能已 detach → `restore` 第 14 行直接 return；`Pending` 监听也会在 detach 时清理。**注意**：`target.post(...)` 投递的 Runnable 持有 target 强引用，但生命周期仅一个消息循环，不构成泄漏。无需额外 Activity 生命周期判断。
3. **多面板嵌套 trigger 覆盖（本方案最关键风险）**：单字段会被后续点击覆盖。**必须在 `showReaderOptions()` 创建 dialog 时快照为 final 局部**（Hunk 4），dismiss 回调绝不读字段；嵌套精确回退需做 §3.3 可选 hunk。若跳过快照直接在回调读字段，会出现"关闭子面板后焦点跑到错误按钮"。
4. **accessibility focus 与 input focus 双通道**：`apply()` 里的 `ACTION_ACCESSIBILITY_FOCUS` 不能省。只做 `requestFocus()` 在 TalkBack 下可能只动输入焦点、无障碍焦点不动；反之亦然。
5. **「更多」列表 item 当 trigger 的陷阱**：绝不能用 `getCurrentFocus()` 在 `showReaderOptions()` / `openMoreMenu()` 里抓顶层 trigger——那是系统列表的 `CheckedTextView`，dialog dismiss 后即销毁，`restore` 第 14 行守卫直接 return，等于没做。这是历史注释"无稳定可复用触发视图"的根因，本方案用 `OnClickListener` 的 `v` 参数绕开。
6. **TalkBack 语音不可取证**：见 §4.1；报告必须写明"以 focused 节点 desc 代替 TTS 字幕"，不得声称已验证语音朗读。

### 5.2 不做清单

- 不改六个方法的签名；不引入 `addSettingsGroup` / `Consumer<View>` 参数化（0e86dc9 原方案）。
- 不改 `Ui.button`、`settingsItemButton` 等公共 helper 的签名或全局行为。
- 不动 `openMoreMenu()` 方法体内 T05 的一级入口与段落体检入口。
- 不给第 1766 / 2362 / 2650 行等其他 dialog 加 `setOnDismissListener`。
- 不改正文锚点、排版、进度、备份/恢复、插件、TTS 会话等任何无关模块。
- 本次研究不构建、不安装、不提交、不碰设备（红线）。

---

## 6. 最终判断

**焦点回退能在不改现有签名的前提下实现。** 只需 1 个照搬文件（`ReaderReturnFocus.java`，64 行）+ `ReaderActivity.java` 的 3 处必做 hunk（第 108 行后加 1 字段、第 409 行后加 1 行监听、第 3004/3021–3022 行加快照与 dismiss 回调）+ 可选的第 2880–2882 行嵌套 hunk。`openMoreMenu()` / `settings()` / `visualSettings()` / `controlSettings()` / `textSettings()` / `showReaderOptions(String, LinearLayout)` 六个签名**全部保持原样**，与 B 批 T05 一级入口、段落体检无参入口**零冲突**。若必须改签名，唯一需要改的是照搬 0e86dc9 的 6 个签名 + 「更多」绑定 + `addSettingsGroup`，冲突范围将覆盖 T05 的 611–612 行与段落体检的 614 行——该路线已被明确排除，无需采用。
