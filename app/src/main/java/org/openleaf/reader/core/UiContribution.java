package org.openleaf.reader.core;

/**
 * 纯数据 UI 贡献项（不含 Runnable / View）。Android 层按 actionKey 分派真实行为。
 */
public final class UiContribution {
    public final SlotCatalog slot;
    public final String providerId;
    public final String label;
    public final String subtitle;
    public final String iconRole;
    public final String actionKey;
    public final boolean builtIn;
    public final String stableKey;

    public UiContribution(SlotCatalog slot, String providerId, String label, String subtitle,
                          String iconRole, String actionKey, boolean builtIn) {
        if (slot == null) throw new IllegalArgumentException("slot");
        if (providerId == null || providerId.trim().isEmpty()) throw new IllegalArgumentException("providerId");
        if (label == null || label.trim().isEmpty()) throw new IllegalArgumentException("label");
        if (actionKey == null || actionKey.trim().isEmpty()) throw new IllegalArgumentException("actionKey");
        this.slot = slot;
        this.providerId = providerId.trim();
        this.label = label.trim();
        this.subtitle = subtitle == null ? "" : subtitle.trim();
        this.iconRole = iconRole == null ? "" : iconRole.trim();
        this.actionKey = actionKey.trim();
        this.builtIn = builtIn;
        this.stableKey = slot.stableId + ":" + this.providerId + ":" + this.actionKey;
    }
}
