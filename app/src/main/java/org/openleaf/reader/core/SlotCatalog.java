package org.openleaf.reader.core;

/**
 * 封闭的 UI 扩展插槽目录（纯 JVM，不含 Android View）。
 * 对应《新定位技术架构演进方案》§5.1：所有未来扩展入口必须落入这 7 类槽位，不得新增第五主导航。
 */
public enum SlotCatalog {
    EXTENSION_ENTRIES("extension_entries", 12, RenderPolicy.SECTION_LIST),
    IMPORT_SOURCE("import_source", 8, RenderPolicy.ACTION_SHEET),
    BOOK_MORE("book_more", 8, RenderPolicy.ACTION_SHEET),
    READER_MORE("reader_more", 10, RenderPolicy.ACTION_SHEET),
    TEXT_SELECTION("text_selection", 6, RenderPolicy.INLINE_CHIP),
    MEDIA_SOURCE("media_source", 8, RenderPolicy.SECTION_LIST),
    SETTINGS("settings", 12, RenderPolicy.GROUP_ROWS);

    public enum RenderPolicy { SECTION_LIST, ACTION_SHEET, INLINE_CHIP, GROUP_ROWS }

    public final String stableId;
    public final int maxItems;
    public final RenderPolicy renderPolicy;

    SlotCatalog(String stableId, int maxItems, RenderPolicy renderPolicy) {
        this.stableId = stableId;
        this.maxItems = maxItems;
        this.renderPolicy = renderPolicy;
    }
}
