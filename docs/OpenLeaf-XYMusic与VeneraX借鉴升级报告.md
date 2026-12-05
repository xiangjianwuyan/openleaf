# OpenLeaf 0.68.0：XY-Music-Mobile 与 VeneraX 借鉴学习与升级报告

> 参考项目：
> - [kaishui-server/XY-Music-Mobile](https://github.com/kaishui-server/XY-Music-Mobile)（Flutter + Rust，AGPL-3.0-only — 仅借鉴架构思路与交互设计，Java 洁净室重写，零源码拷贝）
> - [Kyosee/VeneraX](https://github.com/Kyosee/VeneraX)（Flutter，GPL-3.0 — 仅借鉴漫画管理与阅读交互设计，Java 洁净室重写，零源码拷贝）

---

## 一、XY-Music-Mobile（音频解码 · DSP 处理 · 音乐库管理）

### 核心可借鉴设计
| 模块 | XY-Music-Mobile 思路 | OpenLeaf 0.68.0 落地升级 |
| --- | --- | --- |
| **音频解码** | Rust `symphonia` 多格式无损解码（MP3/FLAC/AAC/ALAC/OGG/WAV/AIFF） | OpenLeaf 基于 Media3 1.11.1 + `OpenLeafPlayer`，支持本地 MP3/FLAC/WAV/M4A/AAC/OGG/OPUS 等主流格式与 16-bit/float PCM 软管线 |
| **DSP 音效链** | 固定管线 `解码 → 响度归一化 → EQ → 空间音效 → 音量 → 限幅`；频谱 `30ms 上升 / 180ms 释放` | **本次升级**：`AudioEq.java` + `AudioProcessorChain.java` + `AudioPlayerActivity.java` 落地 **响度前级增益（-12~+12 dB）→ 5 段 EQ（含 6 档快捷预设：原声/重低音/人声/流行/摇滚/古典）→ Mid/Side 立体声声场宽度（0%~150%）→ softClip 限幅**，频谱平滑参数同步调优至 `30ms / 180ms` |
| **音乐库管理** | 全部 / 歌手 / 专辑 / 文件夹 4 Tab 视图 + 标签解析 + SQLite 索引 | **本次升级**：`LocalMusicTrack.java` 新增父目录解析 `folderName()`；`LocalMusicLibraryActivity.java` 升级为 **「全部 / 歌手 / 专辑 / 文件夹」4 维分组视图**，支持分组下钻、组内一键「全部播放」、搜索与 4 维排序 |
| **进阶预留** | Android AAudio USB 独占模式（直连 USB DAC）、FFT 卷积混响、WebDAV 远程音乐库 | 已在 `FeatureCapabilities` 预留跨端同步与扩展槽位，后续版本可按需引入 AAudio JNI 与 WebDAV 远程库 |

---

## 二、Kyosee/VeneraX（漫画管理 · 阅读体验 · 交互功能）

### 核心可借鉴设计
| 模块 | VeneraX 亮点 | OpenLeaf 0.68.0 落地升级 |
| --- | --- | --- |
| **现代图片格式** | v3.0.3 全面支持 AVIF 漫画图片（本地目录与 CBZ 压缩包） | **本次升级**：`ComicFlow.java` 扩展图片识别正则，新增 **AVIF / HEIC** 支持（兼容 Android 原生 ImageDecoder/BitmapFactory 解码） |
| **阅读器图片操作菜单** | v3.0.4 Beta 1 新增漫画阅读器长按图片操作菜单 | **本次升级**：`ComicActivity.java` 为单页与双页左右视图统一绑定长按事件 `showPageActionsMenu()`，提供 **查看大图缩放 / 查看当前页信息（页码·文件名·分辨率·体积·背景·墨水屏状态） / 重新加载本页 / `☀` 阅读亮度设置 / 页码跳转** |
| **阅读体验细节** | 自定义阅读背景色、阅读时保持屏幕常亮、夜览与墨水屏适配 | **本次升级**：`ComicActivity.java`「阅读方式」面板新增 **阅读背景色（深黑 / 暗灰 / 暖纸）** 与 **阅读时保持屏幕常亮（`FLAG_KEEP_SCREEN_ON`）** 并持久化保存 |
| **进阶预留** | 自适应条漫/页漫切换、自定义漫画合集、WebDAV 漫画库、本地 OCR + AI 漫画翻译 | 已预留 `FeatureCapabilities` 端侧模型与 WebDAV 槽位，后续可在不改本地核心的前提下渐进扩展 |
