package org.openleaf.reader.core;

/**
 * 默认稀疏坏字节容错策略：与 {@link TextEncoding} 既有容错阈值保持一致。
 *
 * <p>仅当总字符数 {@code >= 100}、替换字符数 {@code <= 4096}、替换占比 {@code <= 1%}、
 * 非法控制字符占比 {@code <= 0.5%} 时允许放行；纯二进制或高损坏率文件一律拒绝。</p>
 */
public final class SparseByteTolerance implements TextTolerancePolicy {
    public static final SparseByteTolerance DEFAULT = new SparseByteTolerance(100L, 4096L, 100L, 200L);

    private final long minChars;
    private final long maxReplacements;
    private final long maxReplacementRatioDenominator;
    private final long maxControlRatioDenominator;

    public SparseByteTolerance(long minChars, long maxReplacements,
                               long maxReplacementRatioDenominator, long maxControlRatioDenominator) {
        this.minChars = Math.max(0L, minChars);
        this.maxReplacements = Math.max(0L, maxReplacements);
        this.maxReplacementRatioDenominator = Math.max(1L, maxReplacementRatioDenominator);
        this.maxControlRatioDenominator = Math.max(1L, maxControlRatioDenominator);
    }

    @Override
    public boolean tolerate(long totalChars, long replacements, long unexpectedControls) {
        if (replacements <= 0L) return true;
        if (maxReplacements <= 0L) return false;
        return totalChars >= minChars
                && replacements <= maxReplacements
                && replacements * maxReplacementRatioDenominator <= totalChars
                && unexpectedControls * maxControlRatioDenominator <= totalChars;
    }

    @Override
    public long maxReplacements() {
        return maxReplacements;
    }
}
