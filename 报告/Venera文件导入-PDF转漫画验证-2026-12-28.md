# Venera 本地漫画导入 · PDF 转漫画（2026-12-28）

[本轮机器证据](../validation/evidence/venera-import-pdf-2026-12-28.json) · [基线记录](../build/vi28-pdf/baseline/more.xml) · [验收简报](../build/vi28-pdf/brief.md)

改前已有普通 PDF、X 离线包、Next 合集、图片目录、ZIP 分册、EhViewer 和图片 EPUB 转漫画。对照本地 `build/venera-next-source/lib/features/local_comics/import_export/` 下的 `pdf_import.dart` 和 `pdf_import_batch.dart`，本轮补上从「浏览本机书籍」多选 PDF 并逐本转入漫画书库。普通文件选择和扫描不做转换。

渲染使用白底、3 倍点尺寸、长边最多 3000 像素、JPEG 质量 92。第一张兼封面，按文件名派生标题，副本不记录可删除来源。沿用 OpenLeaf 的内容去重，避免仅按书名误跳过不同作品。读写限额与原漫画入库相同。

## 文件与作用

- [BookStore.java](../app/src/main/java/org/openleaf/reader/BookStore.java)：共用 EPUB 和 PDF 的临时读授权、暂存、指纹校验与事务入库。
- [FolderImportActivity.java](../app/src/main/java/org/openleaf/reader/FolderImportActivity.java)：新增独立 PDF 请求码、按钮和页数进度文案。
- [PickerImport.java](../app/src/main/java/org/openleaf/reader/PickerImport.java)：按本次选择的模式串行分发，复用已有取消和回执逻辑。
- [PdfComicImport.java](../app/src/main/java/org/openleaf/reader/PdfComicImport.java)：按页渲染白底 JPEG，及时释放位图和描述符。
- [PdfComic.java](../app/src/main/java/org/openleaf/reader/core/PdfComic.java)：定义页面尺寸、页序、条目与写入上限。
- [PdfComicTest.java](../core-tests/PdfComicTest.java)：覆盖宽高比、溢出、页数和编码失败边界。
- [run-import-compat-tests.sh](../validation/run-import-compat-tests.sh)：将 PDF 转换边界加入现有导入专项。
- [VeneraImportChecks.java](../app/src/debug/java/org/openleaf/reader/VeneraImportChecks.java)：验证首图、取消、坏文件隔离、改名重导、透明背景。
- [README.md](../README.md)：记录入口、适用场景和副本限制。

## 验证结果

- P1 · PASS · 核心回归：167 项。
- P2a · PASS · 文件导入专项：32 项。
- P2b · PASS · 分类与门禁自测：23 项。
- P2c · PASS · RN、类型与资源一致性：61 项。
- P2d · PASS · 隔离构建、Android 单测与 Lint：84 项。
- P3 · PASS · 隔离 Provider：PDF 首图兼封面、停止清理、白底、损坏文件后继续、重命名去重；EPUB/离线包等原场景：4 项。
- P4 · PASS · 系统选择器 → 首次导入 → 逐页尺寸颜色及书架索引 → 重选后核对同一书籍和时间。
- P4b · PASS · 书架打开第 1 页，翻到第 2 页，返回书架后重新打开仍为第 2 页。
- P5 · PASS · TXT、MOBI、EPUB、返回后重开和崩溃日志。

核心 runner 默认排除 CatalogProtocolTest.java（依赖 Android runtime 与 org.json）。Lint：0 个错误，294 条警告。初次编译的测试夹具使用了不适用的自动关闭语法，已改为 finally 释放并重跑。

仅 Android API 37 x86_64 隔离模拟器，未覆盖真机和全部文档提供器。

保留 OpenLeaf 的 20 个文件、512 MiB、按内容去重和前台串行导入约定。未实现 Next 单独的后台任务管理或跨进程续传。

仅在隔离暂存目录用项目自带 NDK 源码额外编译 x86_64 MOBI 库，未改变主工程 ABI。

版本 0.72.0 (84)，未更改数据库、权限和依赖，未发布。
