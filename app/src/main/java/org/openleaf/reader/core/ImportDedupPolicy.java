package org.openleaf.reader.core;

/**
 * 导入去重决策（纯 JVM，无 Android 依赖）。
 *
 * 命中同 sha256 的既有书时是否复用，取决于那本书是不是「引用书」（只登记 source_uri、
 * 内容仍在外部，授权失效即打不开）以及本次导入是否允许复用引用书。
 *
 * - 本地副本书：无论何种导入都复用（老行为，幂等）。
 * - 引用书：仅当 allowReuseReference=true 时复用；false 时必须新建本地副本，
 *   否则 Open With / 下载得到的书会指向一条随时失效的 SAF 引用而打不开。
 */
public final class ImportDedupPolicy {
    private ImportDedupPolicy() { }

    /**
     * @param hasDuplicate        是否命中同内容书
     * @param duplicateIsRef      命中的书是否为引用书（book_references 有记录）
     * @param allowReuseReference 本次导入是否允许复用引用书
     * @return true=复用既有书，false=新建本地副本
     */
    public static boolean reuseDuplicate(boolean hasDuplicate, boolean duplicateIsRef,
                                         boolean allowReuseReference) {
        if (!hasDuplicate) return false;
        if (!duplicateIsRef) return true;
        return allowReuseReference;
    }
}
