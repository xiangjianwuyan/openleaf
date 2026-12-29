package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 纯函数 UI 贡献汇集器：内置项恒定在前，扩展项按 providerId + label 稳定排序；
 * 无注册者或前提不满足时返回空列表（预留结构，不预留像素）。
 */
public final class ContributionRegistry {
    public interface Predicate {
        boolean test(ContextFacts facts);
    }

    public static final class ContextFacts {
        public final String format;
        public final boolean hasSelection;
        public final boolean safeMode;

        public ContextFacts(String format, boolean hasSelection, boolean safeMode) {
            this.format = format == null ? "" : format;
            this.hasSelection = hasSelection;
            this.safeMode = safeMode;
        }

        public static ContextFacts empty() { return new ContextFacts("", false, false); }
    }

    private static final class Entry {
        final UiContribution contribution;
        final Predicate precondition;
        final int order;

        Entry(UiContribution contribution, Predicate precondition, int order) {
            this.contribution = contribution;
            this.precondition = precondition;
            this.order = order;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    public void register(UiContribution contribution, Predicate precondition) {
        if (contribution == null) throw new IllegalArgumentException("contribution");
        entries.add(new Entry(contribution, precondition, entries.size()));
    }

    public List<UiContribution> contributionsFor(SlotCatalog slot, ContextFacts facts) {
        if (slot == null) return Collections.emptyList();
        ContextFacts ctx = facts == null ? ContextFacts.empty() : facts;
        List<Entry> matched = new ArrayList<>();
        for (Entry e : entries) {
            if (e.contribution.slot != slot) continue;
            if (ctx.safeMode && !e.contribution.builtIn) continue;
            if (e.precondition != null && !e.precondition.test(ctx)) continue;
            matched.add(e);
        }
        if (matched.isEmpty()) return Collections.emptyList();
        Collections.sort(matched, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                if (a.contribution.builtIn != b.contribution.builtIn) {
                    return a.contribution.builtIn ? -1 : 1;
                }
                if (a.contribution.builtIn) return Integer.compare(a.order, b.order);
                int byProvider = a.contribution.providerId.compareTo(b.contribution.providerId);
                if (byProvider != 0) return byProvider;
                return a.contribution.label.compareTo(b.contribution.label);
            }
        });
        int cap = Math.min(slot.maxItems, matched.size());
        List<UiContribution> result = new ArrayList<>(cap);
        for (int i = 0; i < cap; i++) result.add(matched.get(i).contribution);
        return Collections.unmodifiableList(result);
    }
}
