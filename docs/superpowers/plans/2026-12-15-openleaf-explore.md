# OpenLeaf 探索页与扩展包动工方案 · 精简版 C

2026 年 12 月 15 日 · 施工建议 · 适用版本 `0.72.0`（`versionCode 84`）· 尚未实施

**目标**　从探索页点中哪个来源的哪部作品，就能打开那一项。搜索可继续翻页，来源暂时失败时保留已有结果。扩展包界面只列出当前能安装运行的能力。

**架构**　沿用 `ExploreScreen`、`OpenLeafNativeModule`、`ExploreComics` 和现有适配器，统一跨界面传递的作品身份、搜索页和失败状态。媒体 JSON、Legado、Venera 各自解析协议。OPDS 仍走目录浏览，本地扩展包仍由用户单独授权。

**技术栈**　React Native 0.88.2、TypeScript、Kotlin、Java 17、Android。依据[上轮适用性评审](../../../build/arch-review-20261215/OpenLeaf-架构适用性评审.md)和[项目工作流](../../../DEVELOPMENT_WORKFLOW.md)。本文已列明实施所需条件和验收数据，即使清理 `build/` 仍可单独使用。

**执行方式**　按下列任务逐项勾选。建议由一位开发者负责贯穿 RN 和 Android 的改动，另一位复核测试和设备证据。每批可单独交付。

## 开工范围与估算

**先投入 2–3 人日完成第一批。** 演示时把 A 排在第一位，在聚合搜索和来源分区分别点 B 的同名作品。屏幕应显示 B，点播放后请求记录应指向 B 的作品 ID。移除 B 再点击旧结果，界面给出提示，请求记录中没有 A。

| 批次 | 用户能看到的变化 | 估算 | 依赖与交付判断 |
| --- | --- | ---: | --- |
| M1　选中作品 | 音频和视频都能打开所选作品，保留手动播放 | 2–3 人日 | 含首轮基线和合成来源准备。通过 M-01 至 M-04 后可独立交付 |
| M2　可安装能力 | 扩展包页面、导入校验、运行结果一致 | 1 人日 | 可与 M1 并行。通过 E-01、E-02 即可交付 |
| M3　按来源翻页 | 只翻指定来源，其他来源和当前页失败前的内容仍可见 | 2–3 人日 | 与 M1 共用探索页及桥接文件，接在 M1 后。通过 P-01 至 P-03 |
| M4　搜索调度 | 多源排队可见，换词后旧请求不污染新结果 | 1–2 人日 | 复用 M3 分页请求，先测七源。通过 Q-01 至 Q-03 |

单人串行合计 **6–9 人日**，含每批自动检查和一次隔离设备复验。假设工具链可用、能取得测试设备和可控 HTTPS 来源。等待环境、真实站点适配及额外返工不计入。M4 先处理能复现的提交过多问题，只有观测到旧请求持续占用时才扩展原生取消接口，单列追加估算。

**当前证据**　2026 年 12 月 15 日，本文 M1 测试直接调用工作区现有 `openItem`，首条音频断言按预期失败。实际参数为 `{"kind":"music","query":"归途"}`，缺少 `sourceId` 和 `itemId`。M4 队列示例在模拟请求中通过换词用例。项目变更分类及汇总自测 22 项通过。上述结果不含应用改动、APK 构建、真实来源或设备验收。

## 全局约束

- 以[构建配置](../../../app/build.gradle#L32)为准，`minSdk 26`、`targetSdk 35`、`compileSdk 37`。本轮不升版本、不发版、不增加权限和依赖，不改变数据库、备份、源包 schema、书架和媒体缓存键。
- 遵守[本地优先路线](../../roadmap-local-first-optimization-2026-12-11.md#L157)。保留现有 JSON、书源规则、脚本安装确认以及各自的执行限制。暂缓第三方 SDK、插件市场、YAML 转换和通用插件管理器。
- [既有音频交接单](../../HANDOFF_OPENLEAF_UNFINISHED_2026-12-14.md)涉及同一桥接文件。只改命中的分支，保留本地音频定位、CUE、队列和进度逻辑。遵循 [ADR-001](../../adr/ADR-001-unified-media-library.md)、[ADR-002](../../adr/ADR-002-semantic-colors-per-theme.md) 和 [ADR-003](../../adr/ADR-003-release-gates-and-baseline-first.md)。
- 当前源码目录没有 `.git`。动工前按批留存将改文件的原件、相对路径及 SHA-256，含打包会写入的 bundle 和资源。新增文件单列。每批留存完成后的哈希，回退时先比对，遇到他人新改动只撤销本批差异。

## 第一天先固定复现条件

- [ ] 在项目根目录按文末命令构建隔离基线，记录 APK、夹具 SHA-256、设备序列号、版本、前台页面。执行[设备冒烟](../../../TESTING.md)，保留录屏与请求日志。上轮只复现了 RN 参数丢失和七次提交，尚无这两项的设备结论。
- [ ] 复用[媒体样例](../../../examples/media_source_server.py#L60)的响应结构，准备 QA 专用的 `music-A`、`music-B`、`video-A`、`video-B`。为每源提供 `/search`、`/feed`、`/stream`，分别设置独立路径前缀，`explore` 指向该源的 `/feed?page={page}`。A 排在 B 前。样例自身没有覆盖双音视频来源，需要补齐视频素材与两页结果。设备使用可访问且证书有效的测试服务。离线模拟只用于验证请求和解析。
- [ ] 搜索词固定为“归途”。A 首项 `a/1`，B 首项 `b/7`，标题均为“归途”。B 第二页提供 `b/8`。追加一组两源均用 `7` 的样例，区分来源路径。请求日志仅记录测试源、页码、作品 ID、开始结束时间和状态。
- [ ] 每个入口各录一遍旧行为。记录从结果卡到播放的点按次数、返回后的页面及原有入口。旧版无法到达正确作品时记录“不可达”和实际落点，改后单列目标两次点按，避免编造节省次数。基线缺失的设备项标 `BLOCKED`，可继续独立的纯逻辑验证。

## M1　第一批只解决作品定位

现有[分区列表](../../../rn-shell/src/screens/ExploreScreen.tsx#L223)和[聚合搜索](../../../rn-shell/src/screens/ExploreScreen.tsx#L1097)都有 `sourceId` 和 `id`。两条路径汇合到 [openItem](../../../rn-shell/src/screens/ExploreScreen.tsx#L261) 时被压成类型和标题，桥接又只传类型。补传标题仍无法区分同名作品。音视频源[可以没有详情接口](../../../app/src/main/java/org/openleaf/reader/MediaSourceClient.java#L25)，直接复用原生播放入口。

| 文件 | 本批职责 |
| --- | --- |
| [ExploreScreen.tsx](../../../rn-shell/src/screens/ExploreScreen.tsx#L261)、[OpenLeafNativeModule.ts](../../../rn-shell/src/specs/OpenLeafNativeModule.ts#L70) | 使用已有 `NativeParams.action` 区分打开作品与管理来源，补三个可选字符串 `sourceId`、`itemId`、`title` |
| [OpenLeafNativeModule.kt](../../../app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt#L655)、[SourceSearchIntent.java](../../../app/src/main/java/org/openleaf/reader/SourceSearchIntent.java#L6) | 仅对指定作品使用在线 Intent 工厂，集中定义额外参数名 |
| [MediaSourceActivity.java](../../../app/src/main/java/org/openleaf/reader/MediaSourceActivity.java#L188) | 在默认选源前匹配作品，复用来源页的结果行及 `resolveTrack`，处理失效、重建和返回 |
| [exploreLogic.test.cjs](../../../rn-shell/__tests__/exploreLogic.test.cjs#L91)、[MediaSourceInstrumentation.java](../../../app/src/debug/java/org/openleaf/reader/MediaSourceInstrumentation.java#L315) | 执行生产点击函数，模拟请求并核对实际 URL、来源与生命周期 |

- [ ] **先固定失败用例。** 在 `exploreLogic.test.cjs` 复用已有 `fs`、`ts` 和 `exploreScreenPath`，把下段加入测试。运行文末 RN 定向命令。旧版应因实参只有 `kind`、`query` 而失败。若失败点是提取代码或环境问题，先修测试夹具。

```js
test('same title retains selected media source and item', () => {
  const src = fs.readFileSync(exploreScreenPath, 'utf8');
  const begin = src.indexOf('const openItem =');
  const end = src.indexOf('const recordSearch =', begin);
  assert.ok(begin >= 0 && end > begin);
  const body = ts.transpileModule(src.slice(begin, end), {
    compilerOptions: {target: ts.ScriptTarget.ES2020}
  }).outputText;
  for (const [channel, kind] of [['AUDIO','music'], ['VIDEO','video']]) {
    const calls = [];
    const open = new Function('channel', 'openNativeScreen', 'setDetail',
      body + '\nreturn openItem;')(channel, (...args) => calls.push(args), assert.fail);
    for (const [sourceId, id] of [['A','a/1'], ['B','b/7'], ['A','7'], ['B','7']]) {
      open({engine:'json', sourceId, id, title:'归途'});
      assert.deepEqual(calls.shift(), ['mediaSources',
        {action:'openItem', kind, sourceId, itemId:id, title:'归途'}]);
    }
    assert.equal(calls.length, 0);
  }
});
```

- [ ] **合并音视频分支。** 书籍和漫画原有 `setDetail` 分支保持在前。沿用 [native.ts](../../../rn-shell/src/native.ts#L5) 的 JSON 序列化。点击结果时不传视频地址，不用标题触发二次搜索。

```ts
if (channel === 'AUDIO' || channel === 'VIDEO') {
  openNativeScreen('mediaSources', {
    action: 'openItem', kind: channel === 'AUDIO' ? 'music' : 'video',
    sourceId: item.sourceId, itemId: item.id, title: item.title,
  });
  return;
}
```

- [ ] **接通桥接。** 把 `opt` 和 `str` 的解析移到选取 Intent 前。在 `SourceSearchIntent` 定义 `OPEN_ITEM = "open_item"`、`SOURCE_ID = "source_id"`、`ITEM_ID = "item_id"`。`title` 复用 `Intent.EXTRA_TITLE`。在现有 `when (screen)` 创建 Intent 的分支插入下段。原有仅 `kind` 的管理入口和本地视频工厂继续走原逻辑。

```kotlin
"mediaSources" -> if (str("action") == "openItem") {
    MediaSourceActivity.onlineSourcesIntent(activity, opt.opt("kind") as? String, "")
        .putExtra(SourceSearchIntent.OPEN_ITEM, true)
        .putExtra(SourceSearchIntent.SOURCE_ID, opt.opt("sourceId") as? String)
        .putExtra(SourceSearchIntent.ITEM_ID, opt.opt("itemId") as? String)
        .putExtra(Intent.EXTRA_TITLE, opt.opt("title") as? String)
} else Intent(activity, target)
```

- [ ] **先选对来源再显示。** 在 `parsePack` 后、`restoredId` 前处理显式作品。命中与失败都提前返回，连同配置读取异常一起绕开 [onCreate 的首源选择](../../../app/src/main/java/org/openleaf/reader/MediaSourceActivity.java#L198)和 [refreshSources 的首源选择](../../../app/src/main/java/org/openleaf/reader/MediaSourceActivity.java#L402)。只匹配 `music` 或 `video`，且 `source.id.equals(sourceId) && source.kind.equals(sourceKind)`。ID 保留大小写。缺项、错类型、找不到来源时显示“所选作品或来源已失效，请返回探索重新选择”，不发请求。
- [ ] **复用原生播放。** 将匹配结果赋给 `selectedSource`。新增 `private MediaSourceClient.Item selectedItem` 字段，复用 `MediaSourceClient.Item` 的 ID 和标题校验。`showSourceResults()` 在普通搜索分支前展示选中项，播放动作接 [resolveTrack](../../../app/src/main/java/org/openleaf/reader/MediaSourceActivity.java#L632)。保留 `opensVideo` 分流、失败重试、返回来源和视频缓存身份。若 `/stream` 确认作品不存在，保留当前来源并提示，不换源。

```java
String itemId = intent.getStringExtra(SourceSearchIntent.ITEM_ID);
String title = intent.getStringExtra(Intent.EXTRA_TITLE);
selectedItem = new MediaSourceClient.Item(new JSONObject()
        .put("id", itemId).put("title", title));
showSourceResults();
return;
```

在 `showSourceResults()` 的 `source == null` 返回之后、读取 `searchResults` 之前加入以下分支。用本地变量绑定按钮对应的对象，避免切换来源后旧回调读取到新的可变字段。

```java
if (selectedItem != null) {
    MediaSourceClient.Item item = selectedItem;
    status.setText(sourceLabel(source));
    body.addView(Ui.title(this, item.title, 20));
    body.addView(Ui.primary(this, "播放", () -> resolveTrack(source, item)));
    return;
}
```

- [ ] **验证重建。** 单独保存“正在展示指定作品”的布尔值。首次打开读 Intent，重建优先读状态。主动搜索、切换或移除来源后清除该状态和 `selectedItem`，旋转后不重新消费旧 Intent。重建最多恢复待播放项，不主动请求播放。用户显式移除目标时也先提示，不把旧作品带到新来源。
- [ ] **交付 M1。** 重跑 RN 定向测试和全量检查，完成 M-01 至 M-04。记录本批文件清单、请求记录和前后对照。若打开错误来源、重复播放或本地入口退化，按批撤回 RN、桥接、Activity 和对应 bundle。

## M2　让可安装能力与真实导入器一致

当前[能力表](../../../app/src/main/java/org/openleaf/reader/ExtensionPackBoundary.java#L25)与[页面展示](../../../app/src/main/java/org/openleaf/reader/ExtensionPackScreen.java#L58)覆盖两种能力。[解析器](../../../app/src/main/java/org/openleaf/reader/ExtensionPackManifest.java#L49)仅认一种。旧测试还要求说明文字同时包含两种，单独修改文案会让校验继续漂移。

- [ ] 修改 [ExtensionPackBoundaryTest.java](../../../core-tests/ExtensionPackBoundaryTest.java#L28) 的白名单、容量文案和样例三组断言，保留阈值、错误分类和授权边界。运行 core，确认旧实现会因第二条断言失败。

```java
check(ExtensionPackBoundary.supported("txt-report"), "v1 can install");
check(!ExtensionPackBoundary.supported("paragraph-inspect"), "v2 cannot install");
check(!ExtensionPackBoundary.CAPACITY_BOUNDARY.contains("schema 2"), "only shipped schema");
```

- [ ] 在 `ExtensionPackBoundary.java` 集中定义 `public static final int INSTALL_SCHEMA = 1` 和 `public static final String INSTALL_CAPABILITY = "txt-report"`。`supported(String capability)` 返回 `INSTALL_CAPABILITY.equals(capability)`。`CAPACITY_BOUNDARY` 用这两个常量拼出可用组合，保留 16 KiB、20 个包、1–8 个前缀、20 个候选、1 MiB 文本限制。
- [ ] `ExtensionPackManifest.CAPABILITY` 引用 `INSTALL_CAPABILITY`，内置清单和 `encode()` 同步引用版本和能力。解析仍逐字段检查类型、重复和未知字段。`schema` 保持 `reader.peek() == JsonToken.NUMBER` 且 `String.valueOf(ExtensionPackBoundary.INSTALL_SCHEMA).equals(reader.nextString())`，拒绝字符串 `"1"`。`capability` 调用 `supported(string(reader))`。保留 [Store.list()](../../../app/src/main/java/org/openleaf/reader/ExtensionPackStore.java#L41) 对旧清单的读取。
- [ ] 更新 [QA 说明](../../../core-tests/ExtensionPackSchemaAndQA.md#L62)，将 v2 标为设计储备。保留内部段落检测代码。探索空页的“扩展包”可改为“本地文本工具”，并用小字说明“仅检查本地文档”。保留[我的入口](../../../rn-shell/src/screens/MineScreen.tsx#L48)及[导入来源动作](../../../rn-shell/src/screens/ExploreScreen.tsx#L616)，不改变可达性。
- [ ] 在隔离包经系统文件选择器导入下列有效清单。再依次把 `schema` 改为 `2`、把 `capability` 改为 `paragraph-inspect`、同时修改二者、额外添加未知字段。每次仅变更指定字段。确认拒绝发生在安装确认前，并检查原包 ID、启用状态和报告输出。执行 E-01、E-02 后独立交付。若旧包读回失败，回退本批代码，保留原 `installed_v1` 数据。

```json
{"schema":1,"id":"qa.text-audit","name":"QA 文本体检","description":"按行统计","capability":"txt-report","prefixes":["第"]}
```

## M3　为每个来源保留自己的页码

采用每源独立的上一页和下一页。只替换目标来源的当前页，保留其他来源。当前 UI 使用 `ScrollView` 全量渲染，逐页无限追加会持续增加视图数量。总数文案改为“当前显示 N 条”，支持按来源筛选和本地排序。

- [ ] 在 [MediaSourceInstrumentation.java](../../../app/src/debug/java/org/openleaf/reader/MediaSourceInstrumentation.java#L315) 新增独立两页夹具。第一页返回 `{"items":[{"id":"b/7","title":"归途"}],"hasMore":true}`，第二页返回 `{"items":[{"id":"b/8","title":"归途·续"}],"hasMore":false}`。保留现有第二页为空的用例。旧聚合入口无法读到 `hasMore`，旧 RN 没有对第 2 页的调用。
- [ ] 新增 `app/src/main/java/org/openleaf/reader/core/ExplorePaging.java` 和 `core-tests/ExplorePagingTest.java`。把下面静态方法放入 `public final class ExplorePaging`，分别覆盖显式真、显式假、未知、模板不支持页码和请求上限。将 `yes/no/unknown` 作为内部接口值。

```java
public static String next(int page, boolean pageable, Boolean more) {
    if (page < 1 || page > 1000) throw new IllegalArgumentException("页码无效");
    if (!pageable || page == 1000) return "no";
    return more == null ? "unknown" : more ? "yes" : "no";
}
```

```java
if (!"unknown".equals(ExplorePaging.next(1, true, null))) throw new AssertionError("unknown");
if (!"no".equals(ExplorePaging.next(1, false, true))) throw new AssertionError("static URL");
if (!"yes".equals(ExplorePaging.next(1, true, true))) throw new AssertionError("page 2");
if (!"no".equals(ExplorePaging.next(2, true, false))) throw new AssertionError("last");
if (!"no".equals(ExplorePaging.next(1000, true, true))) throw new AssertionError("limit");
```

- [ ] 在 [MediaSourceClient.java](../../../app/src/main/java/org/openleaf/reader/MediaSourceClient.java#L85) 增加内部 `SearchPage`，存 `List<Item> items` 和 `String next`。`SearchPage searchPage(Source source, String query, int page, CancellationSignal signal)` 一次请求同时解析列表和 `hasMore`。保留 `search(...)` 委托 `searchPage(...).items`，供现有测试与调用方使用。把[原生搜索](../../../app/src/main/java/org/openleaf/reader/MediaSourceActivity.java#L503)和 [ExploreComics.search](../../../app/src/main/java/org/openleaf/reader/ExploreComics.java#L55) 接到同一解析。检查页码先于网络请求。

| 协议 | 如何判断下一页 | 验证重点 |
| --- | --- | --- |
| 媒体 JSON | 模板支持 `{page}` 或 `{{page}}` 时，沿用已有 `optBoolean` 可识别的布尔值和字符串，缺失或无法识别记未知。固定 URL 禁止继续请求同一页 | 原生和 RN 的下一页状态一致 |
| Venera | 仅改 [search 分支](../../../app/src/main/java/org/openleaf/reader/VeneraSandbox.java#L448)。目前缺省值被改成 1。有效正整数才输出 `maxPage`，缺省时省略。已知时以 `page < maxPage` 判断 | 运行合成脚本，分别返回数组、`maxPage:1`、`maxPage:2`。分区 `explore` 保持原逻辑 |
| Legado | [searchUrl](../../../app/src/main/java/org/openleaf/reader/LegadoClient.java#L172) 含 `{{page}}` 时记未知，否则无下一页 | 未知只供手动尝试，不根据首屏数量推断总页数 |

- [ ] **一次更新桥接两端。** 在 [类型定义](../../../rn-shell/src/specs/OpenLeafNativeModule.ts#L139) 新增下列返回类型，`searchExploreSource` 三个入参保持不变。`ExploreComics.search` 返回 `JSONObject`，结构为 `new JSONObject().put("items", out).put("page", page).put("next", next)`。在 [Kotlin 桥](../../../app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt#L500) 使用 `jsonObject` 替换 `jsonArray`。已有 `loadExplorePart` 和 `ExplorePage.maxPage` 不变。RN 与原生随同一 APK 交付和回退。

```ts
export type ExploreSearchPage = {
  items: ExploreResult[];
  page: number;
  next: 'yes' | 'no' | 'unknown';
};
// Spec 中替换原有方法声明
searchExploreSource(sourceId: string, query: string, page: number): Promise<ExploreSearchPage>;
```

- [ ] **把翻页接到单源重试。** 在 [ExploreScreen.tsx](../../../rn-shell/src/screens/ExploreScreen.tsx#L1065) 的 `Section` 补 `page`、`next`、`requestedPage`。调用 `run(text: string, ids: string[], retry = false, page = 1)`，翻页传 `run(lastQuery, [s.id], true, s.page + 1)`。只在成功时更新已显示页码。失败重试传 `s.requestedPage`，保留旧页和其他来源。原生 `SearchResult` 同样保留最近一次成功页。加载中禁用本源重复操作，返回值须匹配查询轮次、来源和请求页码。
- [ ] 对 `unknown` 显示“试下一页”。尝试后若为空或整页 ID 与当前页相同，保留原页、提示没有新结果并停止继续尝试。已知有后续页时允许中间空页继续翻。页内去重沿用 [dedupeByKey](../../../rn-shell/src/exploreLogic.ts#L104) 的现行语义，跨来源的相同 ID 各自保留。路由和新页比较用原始 ID。
- [ ] 同步改造 `exploreLogic.test.cjs` 中的 `requests()` 模拟桥，使其记录第三个参数并返回上述页对象。现有成功、失败、重试、换词、过滤测试继续覆盖真实 `run`。增加下面的回归断言，执行 P-01 至 P-03 并回归 M-01。若旧 bundle 收到对象后无法渲染，撤回 M3 原生与 RN 整批并重新打包。

```js
test('page failure preserves both sources and retries B page 2 only', async () => {
  const {run, calls, read} = requests();
  const tick = () => new Promise(resolve => setImmediate(resolve));
  run('归途', ['A','B']);
  for (const c of calls) c.resolve({items:[{id:'7',title:'归途'}],page:1,next:'yes'});
  await tick();
  run('归途', ['B'], true, 2);
  calls[2].reject(new Error('offline'));
  await tick();
  assert.deepEqual(read().map(s => [s.page,s.items[0].id]), [[1,'7'],[1,'7']]);
  run('归途', ['B'], true, read()[1].requestedPage);
  calls[3].resolve({items:[{id:'8',title:'续'}],page:2,next:'no'});
  await tick();
  assert.deepEqual(calls.map(c => [c.id,c.page]), [['A',1],['B',1],['B',2],['B',2]]);
  assert.deepEqual(read().map(s => [s.page,s.items[0].id]), [[1,'7'],[2,'8']]);
});
```

## M4　控制搜索并发，区分本机忙和来源失败

[原生执行器](../../../app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt#L63)供多项探索操作共用，两个工作线程、四个排队位。当前 [RN 请求循环](../../../rn-shell/src/screens/ExploreScreen.tsx#L1091) 同时提交所有来源。七源只用于测试队列边界。原生拒绝能否在设备上发生，需要保留改前日志。

- [ ] 在 `exploreLogic.test.cjs` 的 `requests()` 加入下列可控测试。旧版首次提交 7 个请求，目标是 2 个。测试同时记录首个响应、全部完成和换词后首个新响应的时间。

```js
test('one shared limit, stale queued searches never start', async () => {
  const {run, calls} = requests();
  run('旧', ['A','B','C','D','E','F','G']);
  assert.equal(calls.length, 2);
  run('新', ['H']);
  assert.equal(calls.length, 2);
  calls[1].resolve({items:[],page:1,next:'no'});
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(calls.map(c => c.id), ['A','B','H']);
  for (const c of [calls[0], calls[2]]) c.resolve({items:[],page:1,next:'no'});
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(calls.length, 3);
});
```

- [ ] 在 [exploreLogic.ts](../../../rn-shell/src/exploreLogic.ts#L104) 增加下列纯 TS 函数。`ExploreScreen.tsx` 的搜索弹窗用 `useRef` 持有同一个队列。`run`、重试、翻页共享该实例。`changeQuery`、换范围和卸载时沿用 `generation.current++`。提交新词前旧请求仍占位，过期任务出队即丢弃。

```ts
export function createSearchQueue() {
  let running = 0;
  const waiting: {live: () => boolean; work: () => Promise<void>}[] = [];
  function drain() {
    while (running < 2 && waiting.length) {
      const job = waiting.shift()!;
      if (!job.live()) continue;
      running++;
      void job.work().finally(() => { running--; drain(); });
    }
  }
  return (live: () => boolean, work: () => Promise<void>) => {
    waiting.push({live, work});
    drain();
  };
}
```

- [ ] 把 `targets.forEach` 的单源逻辑封装为 `async function loadOne(id: string): Promise<void>`，在 `run` 内捕获本轮 `ticket`、`text`、`page`。用 `targets.forEach(id => enqueue(() => ticket === generation.current, () => loadOne(id)))` 提交。`enqueue` 取自队列引用。同步把 `logic.createSearchQueue()` 注入测试的 `new Function`，每次 `requests()` 只创建一个队列。保留现有乱序测试。`loadOne` 内部捕获失败，先检查轮次，再更新对应来源。
- [ ] `Section` 新增 `queued` 布尔值。刚排队显示“等待中”，取得执行位置后显示“搜索中”。`EXPLORE_BUSY` 显示“本机任务较多，请稍后重试”，保留按源重试。[原生超时分支](../../../app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt#L538) 当前也会返回 `EXPLORE_FAILED`，保留其超时消息。通信异常显示对应错误，成功且无结果才显示空态。不要自动反复重试。
- [ ] **决定是否追加原生取消。** 同一设备、同一夹具各做 3 轮。A、B 通过测试服务暂停响应，换词后让新词可立即返回。若新词直到旧请求放行才开始，记录等待时间和占用，另估 1–2 人日用于主动取消。若未观察到该影响，保留现有超时和逻辑取消。逻辑取消不能中断已发出的网络请求。
- [ ] 如进入追加批次，给 `searchExploreSource` 增加唯一的字符串 `requestId`，同步 TS 与 Kotlin。增加 `cancelExploreSearch(requestId: string): void`，桥接仅登记本轮搜索的 `CancellationSignal`，在排队前注册、开跑前检查、结束和拒绝时清理。换词、关闭、卸载按 ID 调用取消。保留过期响应检查，限制只作用于搜索。验证旧请求在测试服务放行前退出，新词成功，预览、保存与安装任务不被取消。若无法证明中断，原生取消项单列 `BLOCKED` 或 `FAIL`。
- [ ] 完成 Q-01 至 Q-03 与 M3 翻页回归。若排队造成新词长时间不可达，保留原始证据，暂停 M4 交付。可单独撤回调度改动并保留 M1 至 M3。

## 可逐项签收的验收表

以下均为待实施的目标。每项记录基线、实测、证据文件和 `PASS`、`FAIL`、`BLOCKED` 或 `NOT RUN`。真机证据与自动化分列。

| ID | 操作和通过条件 | 证据 |
| --- | --- | --- |
| M-01 | 分区、搜索分别打开 B 的音频和视频。四组均显示 B，点播放前无新增搜索或取流，点后仅请求 B 的 `b/7` | RN、录屏、按路径区分的请求日志 |
| M-02 | A/B 共用 ID `7` 仍正确。缺 ID、类型不符、B 被移除均提示且不请求。作品下架时仅允许 B 返回错误 | 原生测试与设备请求日志 |
| M-03 | 旋转、后台返回、播放页返回都不自动重播。改选 A 或主动搜索后重建，不回到旧 B。音乐源返回 MP4 仍走视频 | 设备录屏和取流计数 |
| M-04 | 管理来源、旧关键词入口、漫画、图书、本地视频、已下载、文件夹、音频定位仍可用。高频操作点按次数不增加，面板显隐不使播放位置跳动 | 同起点前后对照和崩溃日志 |
| E-01 | v1 样例安装默认禁用，启用后读取选定的合成文本并生成报告。重启可回读 | core、设备导入与运行 |
| E-02 | v2、未知字段、错配能力和重复 ID 均被拒绝。原包和启用状态不变，用户界面仅展示当前可安装组合 | core、真实解析器和存储回读 |
| P-01 | 同一 JSON 数据在原生、RN 都可到 B 第 2 页，再回第 1 页。第二页没有下一页，A 不重搜 | 模拟请求、设备两入口 |
| P-02 | Venera 区分缺省和显式末页，Legado 固定模板不重发。未知页手动尝试，重复或空页停止，第 1000 页不再前进 | core、脚本和书源夹具 |
| P-03 | B 翻页失败时保留 A 和 B 前页，重试只请求 B 的失败页。过滤、切换封面和排序不增加请求，点击 B 第 2 页正确定位 | RN、设备 |
| Q-01 | 七个可控慢源稳定运行，搜索弹窗最多两项在途，逐个放行后七源各完成一次，独占执行器时无本机拒绝 | RN 调用记录、设备日志 |
| Q-02 | 途中换词、换范围、关闭弹窗，尚未开始的旧请求不再提交，旧响应不覆盖新结果。新词等待时间单列 | 受控延时、请求时间线 |
| Q-03 | 分别制造本机忙、超时、来源错误和成功空结果，四种提示可区分。保留已成功来源，只重试失败项 | 注入错误、设备录屏 |

## 验证命令与收尾

实施时从 `OpenLeaf` 根目录运行。首次安装或锁文件变动先执行 `npm ci`。每批用独立的输出目录保存原始记录，下面以 M1 为例。无 Git 比较基线时按项目流程执行全量。RN 打包在 Gradle 之前。

```powershell
python -B -m unittest validation.test_classify_change_types
python validation/classify_change_types.py --event workflow_dispatch --evidence build/explore-M1/classification.json
node --test --test-reporter=spec rn-shell/__tests__/exploreLogic.test.cjs rn-shell/__tests__/nativeModuleContract.test.cjs rn-shell/__tests__/smoke.test.cjs
python validation/run-core-tests.py --output-dir build/explore-M1/core
npm test
npm run typecheck
npm run bundle:android
.\gradlew.bat --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
.\gradlew.bat --no-daemon -PlocalReaderQa :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

使用 [TESTING.md](../../../TESTING.md) 核对隔离包 `org.openleaf.reader.localreaderqa`。ADB 命令显式指定本轮序列号。只使用专用夹具，不清空数据，不用个人书库。`MediaSourceInstrumentation` 在 [debug 清单](../../../app/src/debug/AndroidManifest.xml#L16) 中注册，安装核对后执行以下命令。它验证适配器，RN 点击到播放仍需真机走查。

```powershell
if (-not $qaSerial) { throw '须先设置经核对的 QA 设备序列号' }
adb -s $qaSerial shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.MediaSourceInstrumentation
adb -s $qaSerial logcat -b crash -d
```

每批在 `报告/` 记录变更、检查结果、设备限制及回退点，将原始日志保存在 `build/`。CI 用真实任务结果执行[汇总检查](../../../validation/require_checks.py)。同一故障连续两轮未修复时按 [AGENTS.md](../../../AGENTS.md) 转交专项排查。回退后重跑原失败项和受影响的共用入口。

**何时继续抽象**　每次新增来源记录能否仅改配置、客户端改了哪些文件、修复是否等待发版、谁持续维护。多个适配器重复实现同一规则时再提取公共代码。若已有模板持续满足需求，继续使用现有配置。只有独立维护者反复受应用发版约束时，再评估外部 SDK 和分发机制。
