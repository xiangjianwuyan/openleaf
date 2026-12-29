# W00：1050 本书的书库读取基线

构建 `./gradlew -PlocalReaderQa assembleDebug`，在专用 QA 设备上安装。运行两次：

```sh
adb -s <serial> shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.BulkImportInstrumentation
```

验收每轮 `PASS: 52 bulk integration checks` 和 `INSTRUMENTATION_CODE: -1`，并有且只有一条 `W00_SHELF`。两组各 7 个纳秒样本；保留原始数据，不设置跨设备统一时限。夹具在每轮独立数据库导入 1050 本合成 TXT，验证全部书和未分类均返回相同的 1050 个 ID 及顺序。计时只含热态 `BookStore.all()` / `BookStore.shelf(UNCLASSIFIED)`，不含导入、Activity、封面、UI 排序、SQL 计数或冷启动。用于 W07 同条件复测，不用于声称大库分页已必要。

设备记录：Android API 37；第一轮中位数分别 84.51 / 84.34 ms，第二轮 84.95 / 84.24 ms。在生产路径中，两个读取入口均逐行调用 `LibraryDatabase.toBook`，每次会发起一次媒体标题查询；此为代码路径核对，不是本次测量拆出的单项耗时。W07 优化要单独验证标题优先级、中文排序和回退语义。
