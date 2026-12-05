# OpenLeaf 段落体检 UI 候选

已从试用基线 `4c39760` 创建独立分支 `paragraph-ui-candidate`，提交 `66b4804`。改动只涉及阅读入口偏好和报告 UI；未修改分析算法、正式应用、旧试用包或冻结包。

- 调试候选的本地 TXT／MD 阅读页默认显示「段落体检（试用）」。仅在点按后分析；显式关闭仍被尊重，不迁移或覆盖开关键。非调试版不开放。
- 报告重排为范围提示、可朗读的摘要、按问题类型展开的示例卡和无问题空态。保持可滚动、分析可取消，关闭后请求焦点回「更多」。
- [候选隔离 APK](<openleaf-paragraphui062-debug.apk>)：`org.openleaf.reader.paragraphui062`，SHA-256 `f36ca6e7a3bab90de86d727e23796f9628e4af50e63da374da35eff21e1fe7ce`。`assembleDebug lintDebug` 通过；[补丁](<OpenLeaf-段落体检界面候选.patch>) 对 `4c39760` 执行 `git apply --check` 通过。
- Android 17 真机安装成功。自动化先遇到锁屏/前台切换，解锁后进入候选书库并触发阅读启动；运行中既有的 `PageSizeMismatchDialog` 再次覆盖窗口，未取得报告截图或新版交互通过结论。
- 放行前：同 APK 验证干净安装默认可见、旧偏好缺省和明确关闭两种升级状态（同包名测试构建）、点击后生成报告、大字滚动和 TalkBack 返回焦点。此前试用版本通过的结果不能替代新版 UI 验收。当前候选仅可独立试用；不视作 0.62 正式放行。
