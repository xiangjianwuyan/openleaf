# OpenLeaf × MYTide：播放器与插件生态借鉴

范围：固定查阅 MYTide 提交 `6374665ebde6db8c1d2f0f86f4187860795682d3`；为 OpenLeaf 制定实现顺序和验收，不引入上游代码或运行插件。MYTide 基于 MyGo（UI 框架）和 mygo-music（播放器与插件协议），三者不是同一层。作为补充，[MyGo 音频文档](https://github.com/egoist/mygo/blob/e577a4d76f94326295a74b8d543c10faebe784f0/docs/audio.md) 给出了以实际播放位置同步歌词和媒体键、后台单独提取波形的设计方向；波形不是首版前置，不放不可用的按钮。

## 播放器：借布局和状态模型，不换播放引擎

- [MYTide 播放条](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/internal/app/ui_player_bar.go#L29-L59) 随宽度缩减次要按钮，小宽度保留进度和队列等高频操作。OpenLeaf 优先做 Android 原生的音频页底部播放条：曲名、播放/暂停、队列；点曲名进入完整播放页。完整页保留上一首/下一首，把队列、歌词、音效做独立入口；不必在阅读页全局加栏，也不复制桌面悬浮布局。
- [MYTide 进度拖动](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/internal/app/ui_player.go#L13-L59) 将拖动中的预览位置与播放进度分开，松手才提交拖动跳转。OpenLeaf 用曲目 ID + 播放代次约束提交；拖动中切歌或离开页面，旧操作作废。可缓冲的来源再显示缓冲进度；未知时长或不可跳转时标明原因。
- OpenLeaf 已有 `AudioPlayerActivity`、`OpenLeafPlayer`、`MediaSession`、队列、歌词和音效，不另起播放器实例。先梳理会话生命周期：当前 Activity 销毁会释放其媒体会话，跨页面播放条不能靠启动第二个 Activity 或只复制进度实现。先拆出可观察的会话状态，再演进跨页持有方式；焦点拒绝、用户暂停、媒体键等仍由同一条命令链处理。

## 插件：借能力契约和可发现性，不开放脚本执行

| 上游证据 | OpenLeaf 推荐做法 |
|---|---|
| [清单与独立脚本运行时](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/internal/plugin/plugin.go#L1-L21)：声明网络域名、进程权限，按插件加载脚本 | 保留 OpenLeaf 声明式插件边界。仅添加宿主实现、白名单化的音频能力；默认无网络权限。不开放任意 JS/TS、进程、系统 Cookie、阅读文件、账户密钥或共享存储。 |
| [宿主赋予来源身份](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/internal/plugin/source.go#L12-L29)；搜索、首页、歌单等通过统一协议接入 | 首批只做内置本地音频与一个无网络示例，规范 `providerId + trackId`，由宿主绑定 ID；来源只声明已实现的能力。未实现的操作不显示假按钮；失效时不替换当前在播来源。当前 OpenLeaf 插件仅支持文本报告和段落检查，不宣称已支持音乐源。 |
| [暂存并检查后再安装](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/internal/plugin/install.go#L296-L321)；[通过 GitHub Topic 发现](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/internal/plugin/community.go#L11-L19) | 列表区分「内置／已安装／发现」。发现不等于可信；不从搜索结果自动安装或执行。真正开放目录时，先实现预览来源、固定版本、能力变化确认、可禁用、失败回滚；社区标签只作发现元数据。 |

MYTide [README](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/README.md#L128-L152) 明确插件协议基线与应用版本独立，未承诺社区插件全面兼容。OpenLeaf 独立设计文案、布局和代码；上游 [AGPL-3.0 许可](https://github.com/WEP-56/MYTide/blob/6374665ebde6db8c1d2f0f86f4187860795682d3/LICENSE) 不当作可无条件复制素材与代码的许可。

## 实施顺序与放行

1. **W11 首个切片：当前播放页与队列。** 保留现有播放器，提取状态投影与拖动提交规则。验收：同曲目和同队列在歌词/队列/完整页之间不重建；拖动不抖动、仅提交一次、切歌旧回调无效；焦点拒绝不播、手动暂停不被回调恢复。真机另测媒体键和耳机断连；检查横竖屏、窄屏与 200% 字体。跨页面小播放条后续以播放会话持续性为前置。
2. **来源契约试点。** 内置本地音乐 + 无网演示实现相同契约；验收同 ID 不串来源、空结果/不可用清晰、未知能力拒绝、旧文本插件兼容。试点不添加第三方运行时。
3. **社区目录单独放行。** 有真实来源需求和稳定契约后再引入；验收取消安装零落盘、升级失败保留旧版、权限新增不会静默启用、禁用立即不可用于新请求。未通过前不把社区插件当作正式能力。

路线约束：上述为设计证据，不改变总方案 W11 对 W04/W05 的前置关系，也不意味着 W03 或 M1 已放行。
