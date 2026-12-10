package bizatlas.v2.graph;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum GraphErrorCode implements ErrorCode {
    PUBLICATION_NOT_CONFIRMED("GRAPH_PUBLICATION_NOT_CONFIRMED", "权威尚未确认该发布事件指向的精确成员", FailureCategory.DEPENDENCY),
    WITHDRAWAL_NOT_CONFIRMED("GRAPH_WITHDRAWAL_NOT_CONFIRMED", "权威尚未确认该精确版本的撤回", FailureCategory.DEPENDENCY),
    PUBLICATION_POLICY_BEHIND("GRAPH_PUBLICATION_POLICY_BEHIND", "允许重建的策略修订早于发布事件", FailureCategory.CONFLICT),
    NEO4J_ENDPOINT_INVALID("GRAPH_NEO4J_ENDPOINT_INVALID", "本地投影验证只接受 Neo4j 回环地址", FailureCategory.VALIDATION),
    NEO4J_CREDENTIALS_MISSING("GRAPH_NEO4J_CREDENTIALS_MISSING", "需要 Neo4j 专用凭据", FailureCategory.VALIDATION),
    PROJECTION_COUNT_MISMATCH("GRAPH_PROJECTION_COUNT_MISMATCH", "Neo4j 回执与精确关系投影不一致", FailureCategory.INTERNAL),
    PATH_RECEIPT_MISMATCH("GRAPH_PATH_RECEIPT_MISMATCH", "图谱路径详情与权威候选不一致", FailureCategory.DEPENDENCY),
    UNVERIFIED_PATH_ELEMENT("GRAPH_UNVERIFIED_PATH_ELEMENT", "图谱路径详情包含未核对的节点或关系", FailureCategory.DEPENDENCY),
    NODE_SOURCE_MISMATCH("GRAPH_NODE_SOURCE_MISMATCH", "图谱端点与登记来源不一致", FailureCategory.DEPENDENCY),
    EDGE_SOURCE_MISMATCH("GRAPH_EDGE_SOURCE_MISMATCH", "图谱关系与登记来源不一致", FailureCategory.DEPENDENCY),
    INVALID_RELEASE("GRAPH_INVALID_RELEASE", "需要正数精确发行编号", FailureCategory.VALIDATION),
    TOPOLOGY_POLICY_UNCONFIRMED("GRAPH_TOPOLOGY_POLICY_UNCONFIRMED", "图谱拓扑发行或策略修订未确认", FailureCategory.DEPENDENCY),
    TOPOLOGY_BUDGET_EXCEEDED("GRAPH_TOPOLOGY_BUDGET_EXCEEDED", "图谱拓扑分页超出预算", FailureCategory.DEPENDENCY),
    TOPOLOGY_REFERENCE_INVALID("GRAPH_TOPOLOGY_REFERENCE_INVALID", "拓扑包含无效或重复的关系引用", FailureCategory.DEPENDENCY),
    TOPOLOGY_POLICY_CONFLICT("GRAPH_TOPOLOGY_POLICY_CONFLICT", "图谱同一策略修订得到不同拓扑", FailureCategory.CONFLICT),
    TOPOLOGY_COUNT_MISMATCH("GRAPH_TOPOLOGY_COUNT_MISMATCH", "图谱拓扑入库计数不一致", FailureCategory.INTERNAL),
    AUTHORITY_ENDPOINT_INVALID("GRAPH_AUTHORITY_ENDPOINT_INVALID", "需要回环知识权威入口", FailureCategory.VALIDATION),
    ROOT_RECEIPT_MISMATCH("GRAPH_ROOT_RECEIPT_MISMATCH", "图谱根节点与权威回执不一致", FailureCategory.DEPENDENCY),
    PATH_SCOPE_MISMATCH("GRAPH_PATH_SCOPE_MISMATCH", "图谱路径回执的发行或关系数量不一致", FailureCategory.DEPENDENCY),
    ACCESS_TOKEN_REQUIRED("GRAPH_ACCESS_TOKEN_REQUIRED", "需要调用者令牌", FailureCategory.VALIDATION),
    AUTHORITY_HTTP_ERROR("GRAPH_AUTHORITY_HTTP_ERROR", "知识权威未确认图谱范围 HTTP %s", FailureCategory.DEPENDENCY),
    AUTHORITY_RESPONSE_TOO_LARGE("GRAPH_AUTHORITY_RESPONSE_TOO_LARGE", "图谱回执超出读取预算", FailureCategory.DEPENDENCY),
    MQ_CONFIGURATION_INVALID("GRAPH_MQ_CONFIGURATION_INVALID", "图谱变更演练只使用隔离回环消息服务", FailureCategory.VALIDATION),
    MQ_IDENTITY_MISMATCH("GRAPH_MQ_IDENTITY_MISMATCH", "图谱治理消息标签或事件键不符", FailureCategory.VALIDATION),
    STAGE_INPUT_INVALID("GRAPH_STAGE_INPUT_INVALID", "图谱暂存需要受控批次文件与已审摘要", FailureCategory.VALIDATION),
    STAGE_TARGET_INVALID("GRAPH_STAGE_TARGET_INVALID", "图谱暂存只允许明确登记的独立回环数据库", FailureCategory.VALIDATION),
    STAGE_RECEIPT_MISMATCH("GRAPH_STAGE_RECEIPT_MISMATCH", "Neo4j 暂存回执与请求的策略修订或拓扑不一致", FailureCategory.CONFLICT),
    TOPOLOGY_DIGEST_UNAVAILABLE("GRAPH_TOPOLOGY_DIGEST_UNAVAILABLE", "无法计算图谱拓扑摘要", FailureCategory.INTERNAL),
    SNAPSHOT_DIGEST_MISMATCH("GRAPH_SNAPSHOT_DIGEST_MISMATCH", "登记的图谱来源摘要与实际快照不符", FailureCategory.VALIDATION),
    MQ_EVENT_CONFLICT("GRAPH_MQ_EVENT_CONFLICT", "图谱收到同事件编号的不同治理内容", FailureCategory.CONFLICT),
    NAMESPACE_INVALID("GRAPH_NAMESPACE_INVALID", "图谱治理投影命名空间无效", FailureCategory.VALIDATION),
    MQ_DEAD_LETTER_CONFLICT("GRAPH_MQ_DEAD_LETTER_CONFLICT", "同一图谱死信编号的记录不一致", FailureCategory.CONFLICT);

    private final String code;
    private final String message;
    private final FailureCategory category;

    GraphErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
