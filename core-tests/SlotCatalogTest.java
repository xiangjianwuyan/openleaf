import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.openleaf.reader.core.ContributionRegistry;
import org.openleaf.reader.core.NavRouter;
import org.openleaf.reader.core.SectionSpec;
import org.openleaf.reader.core.SlotCatalog;
import org.openleaf.reader.core.UiContribution;

public class SlotCatalogTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // 1. 封闭 7 类槽位：唯一稳定 ID + 正数上限；主导航保留五个内置入口
        Set<String> ids = new HashSet<>();
        for (SlotCatalog slot : SlotCatalog.values()) {
            require(slot.stableId != null && !slot.stableId.isEmpty(), "empty stableId");
            require(ids.add(slot.stableId), "duplicate stableId: " + slot.stableId);
            require(slot.maxItems > 0, "maxItems must be positive");
        }
        require(SlotCatalog.values().length == 7, "expected 7 slots");
        require(NavRouter.destinations().length == 5, "primary destinations must remain 5");

        // 2. 排序与隔离：内置项恒定在前，扩展项按 providerId + label 稳定排序；安全模式屏蔽扩展项
        ContributionRegistry reg = new ContributionRegistry();
        reg.register(new UiContribution(SlotCatalog.READER_MORE, "z.ext", "词典", "", "book", "ext.dict", false), null);
        reg.register(new UiContribution(SlotCatalog.READER_MORE, "builtin", "目录", "", "list", "builtin.toc", true), null);
        reg.register(new UiContribution(SlotCatalog.READER_MORE, "a.ext", "笔记导出", "", "export", "ext.export", false),
                f -> "epub".equals(f.format));
        reg.register(new UiContribution(SlotCatalog.READER_MORE, "builtin", "排版", "", "type", "builtin.style", true), null);

        List<UiContribution> epubList = reg.contributionsFor(
                SlotCatalog.READER_MORE, new ContributionRegistry.ContextFacts("epub", false, false));
        require(epubList.size() == 4, "epub should see 4 contributions");
        require("builtin.toc".equals(epubList.get(0).actionKey), "first built-in");
        require("builtin.style".equals(epubList.get(1).actionKey), "second built-in");
        require("ext.export".equals(epubList.get(2).actionKey), "a.ext before z.ext");
        require("ext.dict".equals(epubList.get(3).actionKey), "z.ext last");

        List<UiContribution> txtList = reg.contributionsFor(
                SlotCatalog.READER_MORE, new ContributionRegistry.ContextFacts("txt", false, false));
        require(txtList.size() == 3, "precondition should filter epub-only ext");

        List<UiContribution> safeList = reg.contributionsFor(
                SlotCatalog.READER_MORE, new ContributionRegistry.ContextFacts("epub", false, true));
        require(safeList.size() == 2, "safeMode must keep only built-in entries");

        // 3. 未注册槽位返回空列表（预留结构，不预留像素）
        require(reg.contributionsFor(SlotCatalog.MEDIA_SOURCE, ContributionRegistry.ContextFacts.empty()).isEmpty(),
                "unregistered slot must return empty");

        SectionSpec spec = new SectionSpec("来源扩展", null, "暂无已启用来源", "默认关闭，不自动联网");
        require("来源扩展".equals(spec.title) && spec.rows.isEmpty() && !spec.boundaryText.isEmpty(), "SectionSpec");

        System.out.println("PASS SlotCatalog, ContributionRegistry, SectionSpec & 5-destination invariant");
    }
}
