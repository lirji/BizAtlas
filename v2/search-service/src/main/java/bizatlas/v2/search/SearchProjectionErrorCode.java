package bizatlas.v2.search;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum SearchProjectionErrorCode implements ErrorCode {
    CONFIGURATION_INVALID("SEARCH_PROJECTION_CONFIGURATION_INVALID", "知识发布投影需配置隔离索引、专用密钥和回环消息服务", FailureCategory.VALIDATION),
    MESSAGE_IDENTITY_MISMATCH("SEARCH_PROJECTION_MESSAGE_IDENTITY_MISMATCH", "搜索治理消息标签或事件键不符", FailureCategory.VALIDATION),
    PUBLICATION_REFERENCE_MISMATCH("SEARCH_PROJECTION_PUBLICATION_REFERENCE_MISMATCH", "权威文本与发布事件的精确引用不一致", FailureCategory.DEPENDENCY),
    AUTHORITY_RECEIPT_MISMATCH("SEARCH_PROJECTION_AUTHORITY_RECEIPT_MISMATCH", "权威回执与事件的精确引用不一致", FailureCategory.DEPENDENCY),
    INDEX_INSTALL_FAILED("SEARCH_PROJECTION_INDEX_INSTALL_FAILED", "Elasticsearch 未能安装已发布的搜索投影", FailureCategory.DEPENDENCY),
    PUBLISHED_VERSION_CONFLICT("SEARCH_PROJECTION_PUBLISHED_VERSION_CONFLICT", "同一精确发布版本已有不同搜索投影", FailureCategory.CONFLICT),
    WITHDRAWAL_VERSION_CONFLICT("SEARCH_PROJECTION_WITHDRAWAL_VERSION_CONFLICT", "撤回与已安装的索引版本冲突", FailureCategory.CONFLICT),
    WITHDRAWAL_UNCONFIRMED("SEARCH_PROJECTION_WITHDRAWAL_UNCONFIRMED", "Elasticsearch 未确认撤回投影", FailureCategory.DEPENDENCY),
    WITHDRAWAL_CAS_EXHAUSTED("SEARCH_PROJECTION_WITHDRAWAL_CAS_EXHAUSTED", "撤回索引并发更新超出重试次数", FailureCategory.CONFLICT),
    RECEIPT_LIMIT_EXCEEDED("SEARCH_PROJECTION_RECEIPT_LIMIT_EXCEEDED", "发布投影回执超出读取预算", FailureCategory.DEPENDENCY),
    UNSAFE_ENDPOINT("SEARCH_PROJECTION_UNSAFE_ENDPOINT", "发布投影依赖仅接受明确的回环地址", FailureCategory.VALIDATION),
    MISSING_CONFIGURATION("SEARCH_PROJECTION_MISSING_CONFIGURATION", "缺少发布投影配置 %s", FailureCategory.VALIDATION),
    DEPENDENCY_HTTP_ERROR("SEARCH_PROJECTION_DEPENDENCY_HTTP_ERROR", "发布投影依赖未返回已授权的精确回执 HTTP %s", FailureCategory.DEPENDENCY),
    JOURNAL_UNAVAILABLE("SEARCH_PROJECTION_JOURNAL_UNAVAILABLE", "搜索投影回执未持久化或无法核查", FailureCategory.DEPENDENCY),
    JOURNAL_CONFLICT("SEARCH_PROJECTION_JOURNAL_CONFLICT", "同一搜索投影回执编号的内容不一致", FailureCategory.CONFLICT);

    private final String code;
    private final String message;
    private final FailureCategory category;

    SearchProjectionErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
