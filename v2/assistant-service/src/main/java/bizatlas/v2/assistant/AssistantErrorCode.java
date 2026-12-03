package bizatlas.v2.assistant;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
public enum AssistantErrorCode implements ErrorCode {
    QUESTION_INVALID("V2_ASSISTANT_QUESTION_INVALID", "问题须为 1 到 500 字", FailureCategory.VALIDATION),
    PROMPT_TEMPLATE_MISSING("V2_ASSISTANT_PROMPT_TEMPLATE_MISSING", "缺少固定版本提示模板", FailureCategory.INTERNAL),
    CATALOG_TOKEN_REQUIRED("V2_ASSISTANT_CATALOG_TOKEN_REQUIRED", "需要参考目录读取令牌", FailureCategory.VALIDATION),
    CATALOG_HTTP_ERROR("V2_ASSISTANT_CATALOG_HTTP_ERROR", "精确目录读取失败，HTTP %s", FailureCategory.DEPENDENCY),
    CATALOG_REFERENCE_MISMATCH("V2_ASSISTANT_CATALOG_REFERENCE_MISMATCH", "目录回执与请求的精确来源不一致", FailureCategory.DEPENDENCY),
    INPUT_TOO_LARGE("V2_ASSISTANT_INPUT_TOO_LARGE", "输入超出本地参考分析的容量", FailureCategory.VALIDATION),
    MODEL_ENDPOINT_INVALID("V2_ASSISTANT_MODEL_ENDPOINT_INVALID", "参考模型演练仅接受有端口的回环服务", FailureCategory.VALIDATION),
    SESSION_WRITE_RECEIPT_INVALID("V2_ASSISTANT_SESSION_WRITE_RECEIPT_INVALID", "会话创建没有收到单行或同键重放回执", FailureCategory.INTERNAL),
    HISTORY_DATABASE_INVALID("V2_ASSISTANT_HISTORY_DATABASE_INVALID", "助手历史只接受独立回环历史库及专用凭据", FailureCategory.VALIDATION),
    HISTORY_WRITE_DATABASE_INVALID("V2_ASSISTANT_HISTORY_WRITE_DATABASE_INVALID", "助手会话写入只接受独立写入演练库", FailureCategory.VALIDATION),
    HISTORY_IDENTITY_UNCONFIRMED("V2_ASSISTANT_HISTORY_IDENTITY_UNCONFIRMED", "历史会话未收到完整权威身份回执", FailureCategory.DEPENDENCY),
    HISTORY_REFERENCE_MISMATCH("V2_ASSISTANT_HISTORY_REFERENCE_MISMATCH", "历史精确引用的权威回执不一致", FailureCategory.DEPENDENCY),
    HISTORY_RECEIPT_INCOMPLETE("V2_ASSISTANT_HISTORY_RECEIPT_INCOMPLETE", "历史权威依赖没有返回完整回执", FailureCategory.DEPENDENCY),
    FORMULA_INPUT_INVALID("V2_ASSISTANT_FORMULA_INPUT_INVALID", "计算请求需要公式名称和数值字段对象", FailureCategory.VALIDATION),
    FORMULA_REFERENCE_REQUIRED("V2_ASSISTANT_FORMULA_REFERENCE_REQUIRED", "需要精确知识版本和该版本的公式名称", FailureCategory.VALIDATION),
    FORMULA_TOKEN_REQUIRED("V2_ASSISTANT_FORMULA_TOKEN_REQUIRED", "需要公式的精确知识读取令牌", FailureCategory.VALIDATION),
    FORMULA_INPUT_LIMIT("V2_ASSISTANT_FORMULA_INPUT_LIMIT", "计算输入须为有限个数值字段", FailureCategory.VALIDATION),
    FORMULA_RECEIPT_MISMATCH("V2_ASSISTANT_FORMULA_RECEIPT_MISMATCH", "公式定义与精确发行回执不符", FailureCategory.DEPENDENCY),
    FORMULA_NOT_FOUND("V2_ASSISTANT_FORMULA_NOT_FOUND", "精确知识中没有指定公式", FailureCategory.NOT_FOUND),
    FORMULA_FIELD_INVALID("V2_ASSISTANT_FORMULA_FIELD_INVALID", "未知的计算字段或非数值", FailureCategory.VALIDATION),
    FORMULA_INPUT_RANGE("V2_ASSISTANT_FORMULA_INPUT_RANGE", "输入数值超出固定范围或精度", FailureCategory.VALIDATION),
    FORMULA_OUTPUT_RANGE("V2_ASSISTANT_FORMULA_OUTPUT_RANGE", "公式结果精度不在已发布范围", FailureCategory.VALIDATION),
    GRAPH_DIRECTION_MISMATCH("V2_ASSISTANT_GRAPH_DIRECTION_MISMATCH", "业务关系的方向与路径证据不一致", FailureCategory.DEPENDENCY),
    GRAPH_EVIDENCE_INCOMPLETE("V2_ASSISTANT_GRAPH_EVIDENCE_INCOMPLETE", "图谱缺少解释所需的精确字段", FailureCategory.DEPENDENCY),
    GRAPH_EVIDENCE_CHANGED("V2_ASSISTANT_GRAPH_EVIDENCE_CHANGED", "生成期间图谱证据已变化", FailureCategory.CONFLICT),
    GRAPH_TOKEN_REQUIRED("V2_ASSISTANT_GRAPH_TOKEN_REQUIRED", "图谱任务需要带精确知识读取范围的令牌", FailureCategory.VALIDATION),
    GRAPH_INPUT_INVALID("V2_ASSISTANT_GRAPH_INPUT_INVALID", "图谱任务需要精确发行、起点和终点", FailureCategory.VALIDATION),
    OIDC_ISSUER_REQUIRED("V2_ASSISTANT_OIDC_ISSUER_REQUIRED", "本机助手需要配置 OIDC 发行者", FailureCategory.VALIDATION),
    STREAM_CLOSED("V2_ASSISTANT_STREAM_CLOSED", "助手连接已关闭", FailureCategory.DEPENDENCY),
    QUESTION_REQUIRED("V2_ASSISTANT_QUESTION_REQUIRED", "需要单个业务问题", FailureCategory.VALIDATION),
    SEARCH_QUESTION_TOO_LONG("V2_ASSISTANT_SEARCH_QUESTION_TOO_LONG", "检索问题超出长度", FailureCategory.VALIDATION),
    SEARCH_RECEIPT_OUT_OF_SCOPE("V2_ASSISTANT_SEARCH_RECEIPT_OUT_OF_SCOPE", "搜索回执超出当前问题的精确范围", FailureCategory.DEPENDENCY),
    SEARCH_VERSION_MISSING("V2_ASSISTANT_SEARCH_VERSION_MISSING", "搜索缺少精确知识版次", FailureCategory.DEPENDENCY),
    SEARCH_REFERENCE_DUPLICATE("V2_ASSISTANT_SEARCH_REFERENCE_DUPLICATE", "搜索出现重复精确版本", FailureCategory.DEPENDENCY),
    AUTHORITY_CANDIDATES_INCOMPLETE("V2_ASSISTANT_AUTHORITY_CANDIDATES_INCOMPLETE", "权威证据未覆盖全部精确候选", FailureCategory.DEPENDENCY),
    AUTHORITY_EVIDENCE_MISMATCH("V2_ASSISTANT_AUTHORITY_EVIDENCE_MISMATCH", "证据引用或正文与精确请求不一致", FailureCategory.DEPENDENCY),
    AUTHORITY_REFERENCE_INVALID("V2_ASSISTANT_AUTHORITY_REFERENCE_INVALID", "需要权威知识的稳定编号和精确版本", FailureCategory.DEPENDENCY),
    UPSTREAM_RECEIPT_INCOMPLETE("V2_ASSISTANT_UPSTREAM_RECEIPT_INCOMPLETE", "助手依赖没有返回完整业务回执", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    AssistantErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
