package bizatlas.knowledge;

import bizatlas.contract.error.ErrorCode;

/** 知识使用的稳定校验错误及安全提示。 */
public enum KnowledgeErrorCode implements ErrorCode {
    INVALID_RELATION_QUERY("KNOWLEDGE_INVALID_RELATION_QUERY", "关系方向或深度无效"),
    INVALID_VIEW_MODE("KNOWLEDGE_INVALID_VIEW_MODE", "知识展示方式无效"),
    INVALID_WORKSPACE_KEY("KNOWLEDGE_INVALID_WORKSPACE_KEY", "空间编码无效"),
    QUERY_TOO_LONG("KNOWLEDGE_QUERY_TOO_LONG", "搜索词最多 200 字符"),
    INVALID_BUSINESS_CONTEXT("KNOWLEDGE_INVALID_BUSINESS_CONTEXT", "首期业务语境使用卡片分类，请传 card"),
    INVALID_KNOWLEDGE_ID("KNOWLEDGE_INVALID_KNOWLEDGE_ID", "知识稳定 ID 格式无效"),
    VERSION_NOT_POSITIVE("KNOWLEDGE_VERSION_NOT_POSITIVE", "版本必须为正整数"),
    VERSION_OUT_OF_RANGE("KNOWLEDGE_VERSION_OUT_OF_RANGE", "版本超出范围"),
    FILTER_VALUE_OUT_OF_RANGE("KNOWLEDGE_FILTER_VALUE_OUT_OF_RANGE", "筛选值超出范围"),
    PAGE_SIZE_OUT_OF_RANGE("KNOWLEDGE_PAGE_SIZE_OUT_OF_RANGE", "分页大小必须为 1–50"),
    INVALID_CURSOR("KNOWLEDGE_INVALID_CURSOR", "游标格式无效"),
    MISSING_PACKAGE_FILTER("KNOWLEDGE_MISSING_PACKAGE_FILTER", "请选择至少一类知识及文件格式"),
    PACKAGE_QUALIFICATION_NOT_APPLICABLE("KNOWLEDGE_PACKAGE_QUALIFICATION_NOT_APPLICABLE", "该模块不使用经营资格研究条件"),
    TOPIC_NOT_IN_RELEASE("KNOWLEDGE_TOPIC_NOT_IN_RELEASE", "请选择此发行收录的专题"),
    INVALID_USE_PURPOSE("KNOWLEDGE_INVALID_USE_PURPOSE", "使用目的无效"),
    UNKNOWN_PACKAGE_SECTION("KNOWLEDGE_UNKNOWN_PACKAGE_SECTION", "未知的知识包栏目 %s");

    private final String code;
    private final String message;

    KnowledgeErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
}
