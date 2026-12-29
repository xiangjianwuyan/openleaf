package org.openleaf.reader.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * OpenLeaf 0.67.0 能力架构与未来扩展槽位注册表（纯核心，无 Android 依赖）。
 * 明确区分「本地就绪」「用户可选启用」「未来预留槽位」，保证零网络零模型即可完整使用，
 * 同时为离线小模型、受控扩展包运行时与跨端同步预留统一契约。
 */
public final class FeatureCapabilities {

    public enum Status {
        READY("已就绪"),
        OPTIONAL("按需启用"),
        RESERVED("已预留");

        public final String label;
        Status(String label) { this.label = label; }
    }

    public static final class Slot {
        public final String id;
        public final String title;
        public final Status status;
        public final String detail;

        public Slot(String id, String title, Status status, String detail) {
            this.id = id;
            this.title = title;
            this.status = status;
            this.detail = detail;
        }
    }

    public static final String VERSION = "0.69.0";

    private static final List<Slot> SLOTS = Collections.unmodifiableList(Arrays.asList(
            new Slot("local_reader", "本地多格式阅读", Status.READY, "TXT / MD / EPUB / PDF / MOBI 离线阅读、划线批注、章节导图、亮度与墨水屏"),
            new Slot("comic_viewer", "本地漫画阅读", Status.READY, "CBZ / ZIP 单双页、日漫方向、页码滑块、大图缩放、亮度与灰度模式"),
            new Slot("media_player", "音视频播放器", Status.READY, "本地与自配源音视频、M3U 队列、外挂字幕、倍速与亮度控制"),
            new Slot("file_manager", "本地文件管理", Status.READY, "SAF 目录浏览、名称/大小/类型排序、重命名删除与存储分析"),
            new Slot("ai_cloud_api", "可选 AI API 助手", Status.OPTIONAL, "用户自填 OpenAI 兼容接口，按需触发选段翻译、章节总结、思维导图与文本清洁"),
            new Slot("local_llm_runtime", "离线本地模型（GGUF / ONNX）", Status.RESERVED, "端侧 GGUF / ONNX 运行时仍在预留；文本清洁已支持连接本机 OpenAI 兼容模型端点"),
            new Slot("extension_pack_sandbox", "受控扩展与来源扩展包", Status.OPTIONAL, "按需导入 OPDS / 书源 / 影音源与清单扩展包，严格隔离本地核心"),
            new Slot("sync_backend", "可选跨端同步（WebDAV / 局域网）", Status.RESERVED, "预留增量同步契约，当前提供 SHA-256 校验的离线备份与恢复")
    ));

    private FeatureCapabilities() {}

    public static List<Slot> all() { return SLOTS; }

    public static int countByStatus(Status status) {
        int n = 0;
        for (Slot s : SLOTS) if (s.status == status) n++;
        return n;
    }

    public static String summary() {
        StringBuilder sb = new StringBuilder();
        for (Slot s : SLOTS) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("[").append(s.status.label).append("] ").append(s.title).append("\n").append(s.detail);
        }
        return sb.toString();
    }
}
