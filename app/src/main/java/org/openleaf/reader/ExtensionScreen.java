package org.openleaf.reader;

import android.app.Activity;
import android.content.Intent;
import android.widget.LinearLayout;

import org.openleaf.reader.core.UiTokens;

import java.io.IOException;
import java.util.List;

/**
 * v4 P1-A 扩展一级页薄壳（真实能力，无虚构数据）。
 *
 * <p>只做两件事：
 * <ol>
 *   <li>发现：B 层执行机制未就绪，给出真实边界文案（内置目录 / 本地 JSON，无在线市场），
 *       不渲染假榜单、假七类入口或假安装按钮；「扩展包源」只跳转到真实安装路径。</li>
 *   <li>已安装：复用 {@link ExtensionPackScreen} 构建 {@link ExtensionPackStore#list()} 的真实卡片，
 *       只呈现当前引擎真实存在的 {@code openleaf.text-audit} 与本地 JSON 扩展包。</li>
 * </ol>
 * 安装 / 默认禁用 / 启用 / 运行 / 移除的真实路径仍由 {@link ExtensionPackActivity} 承载，本类不复制其逻辑。
 */
final class ExtensionScreen {
    private ExtensionScreen() { }

    /** 把两个真实分区渲染进「扩展」一级页的内容容器。 */
    static void render(Activity a, LinearLayout body) {
        // v4-A 页首：与书库/媒体/我的使用同一套衬线标题 + 副标题 + 右上真实入口。
        LinearLayout titleRow = Ui.row(a);
        titleRow.setGravity(android.view.Gravity.BOTTOM);
        titleRow.addView(Ui.hero(a, "扩展包"), Ui.weight());
        titleRow.addView(Ui.iconButton(a, "⚙", () -> a.startActivity(new Intent(a, ExtensionPackActivity.class)),
                "打开扩展包管理与安装入口"));
        body.addView(titleRow);
        body.addView(Ui.subtitle(a, "按需添加，让本地能力更合你的习惯。"));
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.LG));
        showInstalled(a, body);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));
        showExtensionPackSlots(a, body);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));
        showDiscoverBoundary(a, body);
        Ui.gap(body, UiTokens.spacingDp(UiTokens.Spacing.XL));
        showSourceAndAiPlaceholders(a, body);
    }

    /** 0.69.0 未来扩展包功能挂载槽位 UI：明确展示各模块可挂载的扩展点、接入状态与权限边界。 */
    static void showExtensionPackSlots(Activity a, LinearLayout body) {
        body.addView(Ui.sectionTitle(a, "扩展包功能扩展槽"));
        Ui.gap(body, 4);
        body.addView(Ui.micro(a, "以下功能位已预留扩展包挂载入口，未来导入对应扩展包后将自动出现在对应页面。"));
        Ui.gap(body, 10);

        LinearLayout card = Ui.groupCard(a);
        card.addView(Ui.groupRow(a, "源", "内容源解析扩展包 · 已开放",
                "挂载点：探索 / 书源 / 影音源（支持小说、漫画、影视、音乐解析）",
                () -> showSlotDetail(a, "内容源解析扩展包", "探索页聚合搜索、Legado 书源、媒体接口源",
                        "已支持导入 JSON 书源与媒体接口源包；未来扩展包可直接注册新的频道与解析器。"),
                "查看内容源解析扩展包槽位"));
        card.addView(Ui.rule(a));
        card.addView(Ui.groupRow(a, "读", "阅读器工具栏扩展包 · 已预留",
                "挂载点：阅读器选段菜单与底部工具栏（词典、翻译引擎、语音合成、排版增强）",
                () -> showSlotDetail(a, "阅读器工具栏扩展包", "TXT / EPUB / PDF / 漫画阅读器选段栏与更多菜单",
                        "预留选段文本输入与结果弹窗契约，不授予后台静默读写书库权限。"),
                "查看阅读器工具栏扩展包槽位"));
        card.addView(Ui.rule(a));
        card.addView(Ui.groupRow(a, "音", "音频与歌词扩展扩展包 · 已预留",
                "挂载点：本地音频「⋯」面板（跨源歌词/封面匹配、自定义 DSP 音效预设）",
                () -> showSlotDetail(a, "音频与歌词扩展扩展包", "音频播放器底部菜单与本地音乐库详情",
                        "预留按曲名/歌手检索歌词与封面、以及导入自定义 EQ/DSP 参数预设的接口。"),
                "查看音频与歌词扩展扩展包槽位"));
        card.addView(Ui.rule(a));
        card.addView(Ui.groupRow(a, "智", "离线模型与 AI 推理扩展包 · 已预留",
                "挂载点：扩展中心与章节工具（GGUF / ONNX 端侧摘要、导图与离线翻译）",
                () -> showSlotDetail(a, "离线模型与 AI 推理扩展包", "章节思维导图、选段翻译与本地摘要",
                        "与现有 AiClient 接口对齐，支持未来挂载本地推理引擎，完全离线运行。"),
                "查看离线模型与 AI 推理扩展包槽位"));
        card.addView(Ui.rule(a));
        card.addView(Ui.groupRow(a, "云", "同步与存储后端扩展包 · 已预留",
                "挂载点：我的 → 书库备份与恢复（WebDAV / 局域网 / 对象存储增量同步）",
                () -> showSlotDetail(a, "同步与存储后端扩展包", "书库备份恢复与阅读进度同步",
                        "基于现有 SHA-256 备份包格式预留同步适配器槽位，仅在用户触发时联网。"),
                "查看同步与存储后端扩展包槽位"));
        body.addView(card);
        Ui.gap(body, 10);

        LinearLayout actions = Ui.row(a);
        actions.addView(Ui.primaryToken(a, "＋ 导入扩展包包",
                () -> a.startActivity(new Intent(a, ExtensionPackActivity.class)),
                "打开扩展包管理并导入本地 JSON 扩展包"), Ui.weight());
        Ui.hgap(actions, 8);
        actions.addView(Ui.secondaryToken(a, "接口与权限规范",
                () -> new android.app.AlertDialog.Builder(a)
                        .setTitle("扩展包接入规范与安全边界")
                        .setMessage("1. 所有扩展包安装后默认禁用，需用户手动启用；\n"
                                + "2. 扩展包仅可挂载到声明的功能槽位（内容源 / 阅读器 / 音频 / AI / 同步）；\n"
                                + "3. 本地阅读、书库与播放核心与扩展包严格隔离，卸载扩展包不影响已有书籍与记录。")
                        .setPositiveButton("知道了", null)
                        .show(),
                "查看扩展包接入规范与安全边界"), Ui.weight());
        body.addView(actions);
    }

    private static void showSlotDetail(Activity a, String title, String mountPoint, String detail) {
        new android.app.AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage("挂载位置：" + mountPoint + "\n\n说明：" + detail)
                .setPositiveButton("前往扩展包管理", (d, w) -> a.startActivity(new Intent(a, ExtensionPackActivity.class)))
                .setNegativeButton("关闭", null)
                .show();
    }

    /** AI 与离线模型中心：本地提纲（零下载内置）+ 可选 AI API 配置 + 离线模型预留槽位。 */
    static void showSourceAndAiPlaceholders(Activity a, LinearLayout body) {
        body.addView(Ui.sectionTitle(a, "AI 与离线模型"));
        Ui.gap(body, 4);
        body.addView(Ui.micro(a, "不下载模型、不配密钥也可使用本地提纲；API 与本地兼容模型均按需启用，文本清洁只在用户主动预览时处理正文。"));
        Ui.gap(body, 10);
        AiClient.Settings settings = AiClient.snapshot(a);
        boolean apiReady = settings.ready();
        String apiSub = apiReady
                ? "已启用 · " + settings.endpoint()
                : "未配置 · 点击填入 OpenAI 兼容接口（翻译 / 总结 / 思维导图）";
        LinearLayout card = Ui.groupCard(a);
        card.addView(Ui.groupRow(a, "纲", "本地提纲（离线内置）",
                "已就绪 · 零下载零联网，支持 TXT / MD / EPUB 章节提纲",
                () -> new android.app.AlertDialog.Builder(a)
                        .setTitle("本地提纲（离线内置）")
                        .setMessage("无需下载任何模型或联网，在阅读器目录 / 章节工具中即可直接提取本章关键句与提纲。\n\n• 支持格式：TXT、Markdown、EPUB\n• 隐私边界：全部在本机完成，不产生网络请求")
                        .setPositiveButton("知道了", null)
                        .show(),
                "查看离线本地提纲说明"));
        Ui.gap(card, 2);
        card.addView(Ui.groupRow(a, "A", "AI API（翻译 / 总结 / 导图 / 文本清洁）", apiSub,
                () -> showAiApiDialog(a),
                "配置 OpenAI 兼容 AI 接口与密钥"));
        Ui.gap(card, 2);
        card.addView(Ui.groupRow(a, "模", "离线模型与未来扩展槽位",
                "已就绪 " + org.openleaf.reader.core.FeatureCapabilities.countByStatus(org.openleaf.reader.core.FeatureCapabilities.Status.READY)
                        + " 项 · 预留 " + org.openleaf.reader.core.FeatureCapabilities.countByStatus(org.openleaf.reader.core.FeatureCapabilities.Status.RESERVED)
                        + " 项（GGUF / WebDAV 等）",
                () -> new android.app.AlertDialog.Builder(a)
                        .setTitle("能力架构与未来扩展槽位")
                        .setMessage(org.openleaf.reader.core.FeatureCapabilities.summary())
                        .setPositiveButton("知道了", null)
                        .show(),
                "查看能力架构与未来扩展槽位"));
        body.addView(card);
    }

    static void showAiApiDialog(Activity a) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 18);
        box.setPadding(pad, Ui.dp(a, 12), pad, Ui.dp(a, 8));

        android.widget.CheckBox enableBox = new android.widget.CheckBox(a);
        enableBox.setText("启用 AI API（仅在手动触发翻译/总结/导图/文本清洁时调用）");
        AiClient.Settings dialogSettings = AiClient.snapshot(a);
        enableBox.setChecked(dialogSettings.enabled());
        box.addView(enableBox);
        box.addView(Ui.text(a, org.openleaf.reader.core.AiAssist.PRIVACY_NOTICE, 13, Ui.MUTED));
        Ui.gap(box, 10);

        box.addView(Ui.micro(a, "接口地址（OpenAI 兼容 Chat Completions）"));
        Ui.gap(box, 4);
        android.widget.EditText endpointInput = new android.widget.EditText(a);
        endpointInput.setSingleLine(true);
        endpointInput.setHint(AiClient.DEFAULT_ENDPOINT);
        endpointInput.setText(dialogSettings.endpoint());
        box.addView(endpointInput);
        Ui.gap(box, 10);

        box.addView(Ui.micro(a, "API Key（仅保存在本机独立配置，不进入备份）"));
        Ui.gap(box, 4);
        android.widget.EditText keyInput = new android.widget.EditText(a);
        keyInput.setSingleLine(true);
        keyInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setHint("换地址须重填；留空保留同地址密钥");
        box.addView(keyInput);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(a)
                .setTitle("配置 AI API")
                .setView(box)
                .setPositiveButton("保存", null)
                .setNeutralButton("清除密钥", (d, w) -> {
                    AiClient.clearKey(a);
                    android.widget.Toast.makeText(a, "已清除 API Key", android.widget.Toast.LENGTH_SHORT).show();
                    a.recreate();
                })
                .setNegativeButton("取消", null)
                .show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!AiClient.save(a, enableBox.isChecked(), keyInput.getText().toString(), endpointInput.getText().toString())) {
                endpointInput.setError("请输入有效的 HTTPS 接口地址");
                return;
            }
            dialog.dismiss();
            android.widget.Toast.makeText(a, "AI API 配置已保存", android.widget.Toast.LENGTH_SHORT).show();
            a.recreate();
        });
    }

    /** 发现：只有真实边界文案与真实来源入口；无在线市场、无虚构扩展包、无假权限勾选。 */
    static void showDiscoverBoundary(Activity a, LinearLayout body) {
        body.addView(Ui.sectionTitle(a, "发现与来源"));
        Ui.gap(body, 4);
        body.addView(Ui.micro(a, "内置目录与本地 JSON 离线可用；书源与媒体源由你自行配置，未启用不联网。"));
        Ui.gap(body, 10);
        LinearLayout card = Ui.groupCard(a);
        card.addView(Ui.groupRow(a, "⌘", "扩展包源", "内置目录 / 本地 JSON，安装后默认禁用",
                () -> a.startActivity(new Intent(a, ExtensionPackActivity.class)),
                "打开真实扩展包源面板：内置目录或本地 JSON；查看用途和访问范围后确认安装"));
        Ui.gap(card, 2);
        card.addView(Ui.groupRow(a, "书", "Legado 书源", "导入 JSON 书源，联网搜索与离线下载小说",
                () -> a.startActivity(new Intent(a, LegadoActivity.class)),
                "打开 Legado 书源管理"));
        Ui.gap(card, 2);
        card.addView(Ui.groupRow(a, "目", "书源与漫画目录（OPDS）", "HTTPS OPDS 1/2 目录浏览与批量下载",
                () -> a.startActivity(new Intent(a, CatalogActivity.class)),
                "打开 OPDS 书源与漫画目录"));
        Ui.gap(card, 2);
        card.addView(Ui.groupRow(a, "媒", "媒体接口来源", "音乐 / 漫画 / 视频接口源包与本地视频",
                () -> a.startActivity(new Intent(a, MediaSourceActivity.class)),
                "打开媒体接口来源"));
        body.addView(card);
    }

    /** 已安装：逐条复用 ExtensionPackScreen 视图构建真实清单，详情含用途/开发者/访问范围/容量边界。 */
    static void showInstalled(Activity a, LinearLayout body) {
        body.addView(Ui.sectionTitle(a, "已安装"));
        Ui.gap(body, 6);
        try {
            List<ExtensionPackStore.Installed> entries = new ExtensionPackStore(a).list();
            int enabled = 0;
            for (ExtensionPackStore.Installed entry : entries) if (entry.enabled) enabled++;
            body.addView(Ui.micro(a, entries.size() + " 个已安装 · " + enabled + " 个已启用"));
            if (entries.isEmpty()) {
                Ui.gap(body, 12);
                LinearLayout empty = ExtensionPackScreen.card(a, ExtensionPackScreen.SOFT);
                empty.addView(ExtensionPackScreen.heading(a, "还没有扩展包", 17));
                Ui.gap(empty, 4);
                empty.addView(ExtensionPackScreen.text(a,
                        "从扩展包源添加内置「文本体检」样例，或导入本地 JSON 清单；安装后默认禁用。",
                        14, ExtensionPackScreen.MUTED));
                body.addView(empty);
            }
            for (ExtensionPackStore.Installed entry : entries) installedCard(a, body, entry);
        } catch (IOException e) {
            Ui.gap(body, 12);
            LinearLayout failure = ExtensionPackScreen.card(a, ExtensionPackScreen.SURFACE);
            failure.addView(ExtensionPackScreen.text(a, "扩展清单无法读取。没有运行任何扩展包。", 14, ExtensionPackScreen.INK));
            body.addView(failure);
        }
        Ui.gap(body, 12);
        body.addView(Ui.secondaryToken(a, "管理扩展包（启用 / 运行 / 移除）",
                () -> a.startActivity(new Intent(a, ExtensionPackActivity.class)),
                "打开扩展包管理：启用、运行或移除已安装的扩展"));
    }

    /** 单条已安装卡片：状态与来源真实，详情文案全部来自 ExtensionPackScreen 单一真源。 */
    private static void installedCard(Activity a, LinearLayout body, ExtensionPackStore.Installed entry) {
        Ui.gap(body, 10);
        LinearLayout card = ExtensionPackScreen.card(a, ExtensionPackScreen.SURFACE);
        card.addView(ExtensionPackScreen.heading(a, entry.manifest.name, 17));
        Ui.gap(card, 4);
        card.addView(ExtensionPackScreen.state(a,
                entry.source.label + " · " + (entry.enabled ? "已启用" : "已禁用"), entry.enabled));
        Ui.gap(card, 8);
        card.addView(ExtensionPackScreen.text(a, "用途：" + entry.manifest.description, 14, ExtensionPackScreen.INK));
        Ui.gap(card, 4);
        card.addView(ExtensionPackScreen.text(a, "开发者：" + ExtensionPackScreen.developer(entry.source), 13, ExtensionPackScreen.MUTED));
        card.addView(ExtensionPackScreen.text(a, "ID：" + entry.manifest.id, 13, ExtensionPackScreen.MUTED));
        body.addView(card);
        Ui.gap(body, 6);
        body.addView(ExtensionPackScreen.accessCard(a));
        Ui.gap(body, 6);
        body.addView(ExtensionPackScreen.boundaryCard(a));
    }
}
