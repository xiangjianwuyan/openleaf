# W15 系统 PDF 能力复跑

构建 `./gradlew -PlocalReaderQa assembleDebug lintDebug`，在已授权的专用 QA Android API 35+ 设备安装调试包，不安装或替换正式包。执行：

```sh
adb -s <serial> shell am instrument -w -r org.openleaf.reader.localreaderqa/org.openleaf.reader.PdfInstrumentation
```

判据：`INSTRUMENTATION_CODE: -1`、`passed=6`、`PASS: 6 pdf rendering checks` 和 `W15 API=... text=zh+en ... selection=zh raster=rendered rasterText=absent rasterHits=0` 同时出现。低于 API 35 时仅运行旧用例且明确未执行 W15 探针。

探针在 QA 缓存生成同一句中文的可选文本页和纯位图页，不使用用户 PDF，不联网。核对中文与拉丁文字提取、中文命中及缺词反例、命中矩形对应已知绘制区域、按文本索引选择、位图页可渲染但没有文字层。坐标为页面坐标，不验证旋转/裁边/缩放后的触屏映射。此测试不证明跨设备兼容、普通扫描件文字识别、复杂 PDF 阅读顺序或替换引擎收益。
