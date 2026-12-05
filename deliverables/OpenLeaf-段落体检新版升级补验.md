# 段落体检新版｜覆盖升级补验准备

已核对 `66b4804` 新候选和 `4c39760` 旧源码重建包的覆盖安装前置。两者均为隔离包 `org.openleaf.reader.paragraphui062` / vc73，签名证书 SHA-256 均为 `a8fabc3217fb80105381d671c3c9e970769704d223f5b1dd3b35e2089bd00aac`。旧对照仅用于测试，不是旧试用交付包。

| 对象 | SHA-256 |
|---|---|
| [旧逻辑同包名对照](<../.work/a11y-freeze/paragraph-ui-old.apk>) | `bb6d3206dd9cef61bb92551b371dbeb9523fce63af56ccafd1e1a44cdd6016ab` |
| [新候选 APK](<openleaf-paragraphui062-debug.apk>) | `f36ca6e7a3bab90de86d727e23796f9628e4af50e63da374da35eff21e1fe7ce` |

源码检查：新版 `paragraphPreview` 的缺省值为 `true`，仍使用同一个偏好键读取已保存的 `false`，且有本地 TXT/MD 和调试构建检测；这是静态检查，不是设备升级结果。

设备在执行检查前已掉线。用户重新连接后 ADB 仍报 `(no serial number) offline`，脚本在第一条命令即停止，未做此次覆盖安装或设备交互。干净/缺省可见、旧缺省升级、旧关闭升级、实际新版报告和焦点、大字/TalkBack 仍未取证。

脚本新增 `preflight`，已在主机实跑通过：两份 APK 哈希与本记录相符。`default` 和 `upgrade` 现在也会在第一条设备操作前核对哈希，并要求目标序列号已授权在线。执行过 `adb reconnect offline`，随后仍显示 `(no serial number) offline`；未覆盖安装、未清理数据。

第二轮检查：Windows 设备管理仍识别 `Android Composite ADB Interface`，状态为 `OK`，但 ADB 仍报告 `(no serial number) offline`。这只说明系统识别到 USB 接口，并不证明调试授权或通信正常。JDK 17 对新候选源码以 `--release 17 -Xlint:all -Werror` 重新编译，35 项段落检查通过（包括精确上限、超限、取消）。这些结果不替代新版的真机覆盖升级、界面焦点或读屏验收。

第三轮：ADB 37.0.1 仍显示无序列号的 `offline` 状态。升级脚本现已增加设备端 `base.apk` 哈希校验，避免两包版本码相同时混淆；Python 语法检查及主机双包哈希检查已通过，设备离线保护也已实跑确认。设备端哈希读取与升级交互本身尚未执行。

## 续验结果：MuMu Android 12

原 Android 17 真机仍离线。本轮启用本机 MuMu `127.0.0.1:16384`（API 32），此前未安装该隔离包。用两份已固定哈希的 APK 执行覆盖安装；每次核对设备上实际 `base.apk` 的 SHA-256。未操作标准包或清除书库。

| 项目 | 设备实测 |
|---|---|
| 首次安装 | 通过：未写入开关键，工具默认可见；示例书能生成新版报告，关闭后普通输入焦点回到「更多阅读操作」。 |
| 旧版从未设置 → 新版 | 通过：旧版入口隐藏，新版入口可见，升级前后均未写入开关键。 |
| 旧版明确关闭 → 新版 | 通过：旧版实写 `false`，新版保留该值，入口仍隐藏。 |
| 2.0 倍系统字体 | 通过：示例书报告可以打开、读到摘要、关闭并恢复普通输入焦点；已恢复模拟器原字体配置。未验证新版长报告实际滚动。 |
| TalkBack | 模拟器未安装 TalkBack，原真机仍 `offline`。新版读屏及真机大字待验，旧 UI 的人工反馈不外推。 |

[新版报告实拍（MuMu）](<OpenLeaf-段落体检新版报告-MuMu.png>) · [设备证据目录](<../.work/a11y-freeze/paragraph-mumu-evidence/>)。候选 APK 未重打包，仍不作正式放行。

恢复建议：在手机保持解锁时，先关闭再开启「开发者选项 → USB 调试」，确认 RSA 授权弹窗；若仍离线，可换一条支持数据传输的线、直连电脑另一 USB 口。不需要卸载 App 或清除书库。继续时，先等 `adb devices -l` 出现此前已确认的真机 `<真机序列号> device`。使用 [设备脚本](<../.work/a11y-freeze/paragraph_ui_upgrade.py>) 先跑 `default`，再跑 `upgrade`；逐个检查真实菜单和偏好，限定隔离包。若切前台、锁屏或持续兼容提示就停止，不自动触碰其他应用。完成后再用大字和 TalkBack 补验，新包不视为正式放行。
