# Android 实体机 QA 恢复与验证（2026-12-21）

## 结果

Android 数据库迁移 instrumentation 已在实体机 `24117RK2CC`（serial `39e2e16f`，Android API 37）通过：

```text
PASS v20 create + v19->v20 upgrade; legacy media_items preserved
```

测试覆盖内存 SQLite 的 v20 新建表结构、v19→v20 升级，以及旧 `media_items` 数据保留。

## QA 阻塞原因

最初失败为 `adb.e: device '39e2e16f' not found`。这并非 APK 安装拒绝或构建产物缺失：Windows PnP 已枚举到 REDMI K80 和 Android ADB 接口，但 ADB 客户端当时没有可用设备 transport。

重启 ADB 服务并开启 USB/transport 跟踪后，日志确认 ADB 找到了对应 USB 接口，并短暂将 `39e2e16f` 注册为 `offline`；随后 transport 完成连接并转为 `device`。因此本轮直接根因是设备重新连接后的 ADB USB transport 尚未完成握手/重新枚举，之前的错误发生在设备安装之前。

## 修复与验证

- 重启本机 ADB 服务，重新发现并等待 serial `39e2e16f` 从 `offline` 转为 `device`。
- 对待安装的 AndroidTest APK 先核对 SHA-256，再通过指定 serial 安装；ADB 返回 `Success`。
- 核对设备上应用与测试包的 `base.apk` SHA-256 均与本轮构建文件完全一致。
- 运行 `MediaLibraryDatabaseInstrumentation`，返回迁移及旧数据保留 PASS。
- 恢复普通 ADB 服务后再次执行 instrumentation，结果仍为 PASS。

| 产物 | 本轮 SHA-256 |
| --- | --- |
| `app-debug.apk` | `333F0351FCFC93D4BAB8D545BAD60F120A044121C951F4C24D5CB12D5A8C7488` |
| `app-debug-androidTest.apk` | `6F525B5335539DBB54643E32FCF8FF08D7B6228429F439C150308FCEB6A8FD04` |
| `OpenLeaf` bundle | `9BC3701544E62B48FED4D43A8868171B1A7C5DA51BB80B47540A3505EE95B6DD` |

源码清单在本轮构建门槛中已刷新并验证：2,797 项，无缺失、重复或哈希不匹配。设备 QA 使用的应用 APK 与 AndroidTest APK 均为上述已验证产物。

## 工作区与设备范围

本次未修改源码、构建脚本、旧 QA 门槛报告或机器证据；未清理此前删除/未跟踪文件；未清除应用数据，也未访问书库。
