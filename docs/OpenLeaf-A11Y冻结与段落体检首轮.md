# OpenLeaf｜A11Y-1 冻结复验与段落体检内核

## A11Y-1：固定验收对象

- 历史真机证据对应提交 `ef474ed2ffe293b1beb5ce7764f3fc616f33a5c4`，见 [A11Y-1 原始报告](<evidence-a11y01/REPORT.md#L5-L31>)。本轮从同一提交复建 [隔离调试包](<openleaf-a11y062-ef474ed-rebuilt.apk>)，包名 `org.openleaf.reader.a11y062`，versionName `0.61.0` / vc73；SHA-256 `35149906557681aa6b0b0ee1048caa0ea62d6b5e2adc4e93ff7cdc300e15596a`。复建配置启用 `BuildConfig` 供历史 debug 夹具编译；未修改源码。没有原构建哈希可对照，不能宣称字节一致。
- Android 17 / API 37、25102RKBEC 真机安装成功。字体倍率 **2.0** 下验证隔离书库 → 内置示例书 → 更多 → 阅读设置 → 控制选项，确认关闭按钮可达；[设备层级证据](<../.work/a11y-freeze/font20-controls.xml>)。测试后恢复原倍率 **1.1**，没有覆盖标准应用。
- 既有证据中的 320/360/412dp、1.0/1.3/2.0 倍率及典型控件语义仍按原范围有效。TalkBack **部分取证**：历史报告记录服务已绑定与实际焦点移动，朗读音频未独立核对，本轮不新增 TalkBack 通过结论。关闭后的焦点不回触发项仍是已知缺口；非 TXT/MD 阅读方式的禁用原因、插件处理中「取消」的瞬时提示仍未关闭。
- **另发现兼容性警告**：真机明确报 `libopenleafmobi.so` 的 ELF LOAD 区段不符合 16 KB 对齐要求。仅确认关闭单次提示，没有选永久隐藏，也未修复原生库。建议另开 16 KB 兼容任务，验证重新编译后的 ELF 对齐与真机 MOBI 打开；不混进 A11Y 或段落体检改动。

## 段落体检：内核可独立合入，未接入 UI

- 独立分支 `paragraph-inspection`，基于 `2ef87ba`，提交 `5f4cee7`。仅新增 [纯 Java 内核](<../openleaf-paragraph-core/app/src/main/java/org/openleaf/reader/ParagraphInspection.java>) 和 [JVM 测试](<../openleaf-paragraph-core/core-tests/ParagraphInspectionTest.java>)；[补丁](<OpenLeaf-段落体检内核.patch>) 对基线 `git apply --check` 通过，未合入原分支，未推送。
- 检查过长段落、连续空行、疑似硬换行；跳过 Markdown 围栏代码；结果含行号与原文 UTF-16 偏移，不保留正文。输入最多 256 Ki 个 UTF-16 代码单元，每类示例最多 12 项；超限明确失败，取消不交付部分结果。疑似硬换行是提示，不是自动删除或合并规则。
- JDK 17 使用 `--release 17 -Xlint:all -Werror` 编译，独立复跑 **35 项检查通过**，含取消和输出上限。未接插件注册、阅读入口或结果面板；此 APK 不含新内核。接入后须在新候选上补测入口、运行状态、结果弹层、关闭后焦点及原文位置。
