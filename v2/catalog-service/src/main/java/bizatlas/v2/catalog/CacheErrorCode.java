package bizatlas.v2.catalog;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum CacheErrorCode implements ErrorCode {
    NAMESPACE_NOT_ISOLATED("CATALOG_CACHE_NAMESPACE_NOT_ISOLATED", "共享目录缓存需要独立部署空间", FailureCategory.VALIDATION),
    BATCH_AUTHORITY_MISMATCH("CATALOG_BATCH_AUTHORITY_MISMATCH", "批次目录读取与投影必须使用同一权威地址", FailureCategory.VALIDATION),
    BATCH_INSTALL_INCOMPLETE("CATALOG_BATCH_INSTALL_INCOMPLETE", "批次目录实际行或缓存回读未与冻结输入对齐", FailureCategory.DEPENDENCY),
    CAPACITY_OR_TTL_INVALID("CATALOG_CACHE_CAPACITY_OR_TTL_INVALID", "目录缓存的容量与存活时间设置无效", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    CacheErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
