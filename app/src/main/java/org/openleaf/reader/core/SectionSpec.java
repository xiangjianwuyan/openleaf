package org.openleaf.reader.core;

import java.util.Collections;
import java.util.List;

/**
 * 二级分区声明模型（纯数据）：供扩展页等按段渲染，不新增一级页面。
 */
public final class SectionSpec {
    public final String title;
    public final List<UiContribution> rows;
    public final String emptyText;
    public final String boundaryText;

    public SectionSpec(String title, List<UiContribution> rows, String emptyText, String boundaryText) {
        this.title = title == null ? "" : title.trim();
        this.rows = rows == null ? Collections.emptyList() : Collections.unmodifiableList(rows);
        this.emptyText = emptyText == null ? "" : emptyText.trim();
        this.boundaryText = boundaryText == null ? "" : boundaryText.trim();
    }
}
