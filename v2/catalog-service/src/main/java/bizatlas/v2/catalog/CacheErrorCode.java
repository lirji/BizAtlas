package bizatlas.v2.catalog;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum CacheErrorCode implements ErrorCode {
    NAMESPACE_NOT_ISOLATED("CATALOG_CACHE_NAMESPACE_NOT_ISOLATED", "共享目录缓存需要独立部署空间", FailureCategory.VALIDATION),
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
