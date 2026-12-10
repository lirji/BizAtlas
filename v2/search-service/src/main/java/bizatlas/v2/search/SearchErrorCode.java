package bizatlas.v2.search;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum SearchErrorCode implements ErrorCode {
    ELASTIC_CONFIGURATION_INVALID("SEARCH_ELASTIC_CONFIGURATION_INVALID", "参考搜索需要明确的 Elasticsearch 读地址、发行别名与 API Key", FailureCategory.VALIDATION),
    VECTOR_CONFIGURATION_INVALID("SEARCH_VECTOR_CONFIGURATION_INVALID", "启用参考向量检索须配置百炼区域端点与 API Key", FailureCategory.VALIDATION),
    SEMANTIC_CONFIGURATION_INVALID("SEARCH_SEMANTIC_CONFIGURATION_INVALID", "语义搜索供应商、模型、向量维数或部署配置无效", FailureCategory.VALIDATION),
    SEMANTIC_UNAVAILABLE("SEARCH_SEMANTIC_UNAVAILABLE", "语义搜索未获得有效授权、额度或向量回执", FailureCategory.DEPENDENCY),
    VECTOR_PROFILE_UNAVAILABLE("SEARCH_VECTOR_PROFILE_UNAVAILABLE", "无法生成参考向量配置摘要", FailureCategory.INTERNAL),
    MYSQL_CONFIGURATION_INVALID("SEARCH_MYSQL_CONFIGURATION_INVALID", "MySQL 搜索比较需要受控目录服务的地址", FailureCategory.VALIDATION),
    INVALID_RELEASE("SEARCH_INVALID_RELEASE", "参考搜索的发行输入无效", FailureCategory.VALIDATION),
    INVALID_MODULE("SEARCH_INVALID_MODULE", "参考搜索的模块输入无效", FailureCategory.VALIDATION),
    FULLTEXT_CONFIGURATION_INVALID("SEARCH_FULLTEXT_CONFIGURATION_INVALID", "已发布知识检索需要隔离索引、只读密钥和本机权威", FailureCategory.VALIDATION),
    HISTORY_LIMIT_EXCEEDED("SEARCH_HISTORY_LIMIT_EXCEEDED", "历史发行全文别名数量超出范围", FailureCategory.VALIDATION),
    HISTORY_ALIAS_MISSING("SEARCH_HISTORY_ALIAS_MISSING", "参考全文基线必须指定已安装的隔离发行别名", FailureCategory.VALIDATION),
    HISTORY_ALIAS_DUPLICATE("SEARCH_HISTORY_ALIAS_DUPLICATE", "同一历史发行只能配置一个全文别名", FailureCategory.VALIDATION),
    POLICY_CHANGED("SEARCH_POLICY_CHANGED", "搜索候选核验期间披露策略发生变化", FailureCategory.CONFLICT),
    VERIFICATION_LIMIT_EXCEEDED("SEARCH_VERIFICATION_LIMIT_EXCEEDED", "搜索候选核验超出读取预算", FailureCategory.DEPENDENCY),
    VERIFICATION_QUERY_MISMATCH("SEARCH_VERIFICATION_QUERY_MISMATCH", "权威候选回执与本次查询不一致", FailureCategory.DEPENDENCY),
    VERIFICATION_REFERENCE_MISMATCH("SEARCH_VERIFICATION_REFERENCE_MISMATCH", "权威候选回执包含未知引用", FailureCategory.DEPENDENCY),
    CANDIDATES_INCOMPLETE("SEARCH_CANDIDATES_INCOMPLETE", "索引候选回执不完整", FailureCategory.DEPENDENCY),
    RECEIPT_LIMIT_EXCEEDED("SEARCH_RECEIPT_LIMIT_EXCEEDED", "精确知识搜索回执超出读取预算", FailureCategory.DEPENDENCY),
    RECEIPT_TYPE_INVALID("SEARCH_RECEIPT_TYPE_INVALID", "精确知识搜索依赖的回执不是对象", FailureCategory.DEPENDENCY),
    INDEX_REFERENCE_INVALID("SEARCH_INDEX_REFERENCE_INVALID", "精确知识索引引用无效", FailureCategory.DEPENDENCY),
    PAGE_CURSOR_INVALID("SEARCH_PAGE_CURSOR_INVALID", "搜索选集或授权已变化，请重新读取第一页", FailureCategory.CONFLICT),
    PAGE_INDEX_MISSING("SEARCH_PAGE_INDEX_MISSING", "所选发行尚未登记完整搜索基线", FailureCategory.DEPENDENCY),
    PAGE_CANDIDATES_LIMIT("SEARCH_PAGE_CANDIDATES_LIMIT", "完整搜索候选超出读取预算，请缩小关键词范围", FailureCategory.DEPENDENCY),
    PAGE_SIGNATURE_UNAVAILABLE("SEARCH_PAGE_SIGNATURE_UNAVAILABLE", "搜索续页签名不可用", FailureCategory.INTERNAL);

    private final String code;
    private final String message;
    private final FailureCategory category;

    SearchErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
