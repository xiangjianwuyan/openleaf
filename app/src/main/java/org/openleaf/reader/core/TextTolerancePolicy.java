package org.openleaf.reader.core;

/**
 * 文本解码稀疏坏字节容错策略（纯 JVM，无 Android 依赖）。
 *
 * <p>用于区分「大段可读文本中夹杂极少数损坏字节」与「任意二进制垃圾」，
 * 供流式 TXT 导入校验与编码检测复用同一套容忍阈值。</p>
 */
public interface TextTolerancePolicy {
    /**
     * 判断当前已解码字符与损坏统计是否仍在可容忍范围内。
     *
     * @param totalChars         已解码总字符数
     * @param replacements       替换字符（U+FFFD）数量
     * @param unexpectedControls 非法控制字符数量（不含换行、回车、制表、换页）
     * @return true 表示允许容错通过；false 表示超出阈值应拒绝
     */
    boolean tolerate(long totalChars, long replacements, long unexpectedControls);

    /** 单次流式校验允许的替换字符硬上限，用于在流式读取中快速失败。 */
    long maxReplacements();
}
