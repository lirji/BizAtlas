package bizatlas.v2.assistant;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum ModelErrorCode implements ErrorCode {
    MODEL_NOT_ALLOWED("V2_MODEL_MODEL_NOT_ALLOWED", "当前参考分析仅允许登记的本机模型", FailureCategory.VALIDATION),
    MODEL_REGISTRY_UNAVAILABLE("V2_MODEL_MODEL_REGISTRY_UNAVAILABLE", "本机模型目录不可用", FailureCategory.DEPENDENCY),
    MODEL_NOT_INSTALLED("V2_MODEL_MODEL_NOT_INSTALLED", "所选模型没有本机安装回执", FailureCategory.DEPENDENCY),
    TASK_CLASSIFICATION_MISSING("V2_MODEL_TASK_CLASSIFICATION_MISSING", "模型未返回约定的参考任务分类", FailureCategory.DEPENDENCY),
    TASK_CLASSIFICATION_UNKNOWN("V2_MODEL_TASK_CLASSIFICATION_UNKNOWN", "模型返回未知的参考任务分类", FailureCategory.DEPENDENCY),
    STRUCTURED_OUTPUT_INVALID("V2_MODEL_STRUCTURED_OUTPUT_INVALID", "模型未返回约定的参考 JSON 对象", FailureCategory.DEPENDENCY),
    GRAPH_EXPLANATION_FOCUS_INVALID("V2_MODEL_GRAPH_EXPLANATION_FOCUS_INVALID", "模型返回了无效的业务解释侧重", FailureCategory.DEPENDENCY),
    EVIDENCE_SELECTION_INVALID("V2_MODEL_EVIDENCE_SELECTION_INVALID", "模型未返回允许的证据选择", FailureCategory.DEPENDENCY),
    EVIDENCE_ID_UNKNOWN("V2_MODEL_EVIDENCE_ID_UNKNOWN", "模型选择包含未登记的证据编号", FailureCategory.DEPENDENCY),
    PROVIDER_CONFIGURATION_INVALID("V2_MODEL_PROVIDER_CONFIGURATION_INVALID", "模型提供方配置无效", FailureCategory.VALIDATION),
    MODEL_DISPATCH_DENIED("V2_MODEL_DISPATCH_DENIED", "本次请求不在模型处理授权范围内", FailureCategory.AUTHORIZATION),
    MODEL_BUDGET_EXHAUSTED("V2_MODEL_BUDGET_EXHAUSTED", "当前模型的调用额度已用完", FailureCategory.DEPENDENCY),
    MODEL_CAPACITY_EXHAUSTED("V2_MODEL_MODEL_CAPACITY_EXHAUSTED", "当前模型调用繁忙", FailureCategory.DEPENDENCY),
    MODEL_BUDGET_UNAVAILABLE("V2_MODEL_BUDGET_UNAVAILABLE", "当前模型的调用额度无法核对", FailureCategory.DEPENDENCY),
    REMOTE_MODEL_UNAVAILABLE("V2_MODEL_REMOTE_UNAVAILABLE", "外部模型暂不可用", FailureCategory.DEPENDENCY),
    RESPONSE_LIMIT_EXCEEDED("V2_MODEL_RESPONSE_LIMIT_EXCEEDED", "模型输出超出预算", FailureCategory.DEPENDENCY),
    TOOL_PLAN_MISSING("V2_MODEL_TOOL_PLAN_MISSING", "模型未返回约定的取证工具计划", FailureCategory.DEPENDENCY),
    TOOL_ARGUMENTS_INVALID("V2_MODEL_TOOL_ARGUMENTS_INVALID", "模型工具请求不符合参数契约", FailureCategory.VALIDATION),
    TOOL_EXECUTION_NOT_ALLOWED("V2_MODEL_TOOL_EXECUTION_NOT_ALLOWED", "工具不属于当前调用的允许范围", FailureCategory.AUTHORIZATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    ModelErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
