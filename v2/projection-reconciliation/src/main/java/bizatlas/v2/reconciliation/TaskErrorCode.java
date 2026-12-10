package bizatlas.v2.reconciliation;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum TaskErrorCode implements ErrorCode {
    DATABASE_NOT_ISOLATED("RECONCILIATION_DATABASE_NOT_ISOLATED", "对账数据源须为本机独立 V2 库", FailureCategory.VALIDATION),
    MQ_ENDPOINT_INVALID("RECONCILIATION_MQ_ENDPOINT_INVALID", "对账事件演练仅使用回环消息服务", FailureCategory.VALIDATION),
    MQ_TOPIC_INVALID("RECONCILIATION_MQ_TOPIC_INVALID", "对账仅接受参考主题或隔离演练后缀", FailureCategory.VALIDATION),
    BROKER_CONFIRMATION_MISSING("RECONCILIATION_BROKER_CONFIRMATION_MISSING", "消息服务未确认参考目录请求", FailureCategory.DEPENDENCY),
    MQ_BODY_INVALID("RECONCILIATION_MQ_BODY_INVALID", "参考目录对账事件编码不符", FailureCategory.VALIDATION),
    MQ_KEY_INVALID("RECONCILIATION_MQ_KEY_INVALID", "参考目录对账事件键不符", FailureCategory.VALIDATION),
    REQUEST_SOURCE_MISSING("RECONCILIATION_REQUEST_SOURCE_MISSING", "参考目录对账请求缺少精确来源", FailureCategory.VALIDATION),
    SOURCE_MODULES_MISSING("RECONCILIATION_SOURCE_MODULES_MISSING", "需要来源目录的模块清单", FailureCategory.VALIDATION),
    SCHEDULER_ENDPOINT_INVALID("RECONCILIATION_SCHEDULER_ENDPOINT_INVALID", "需要隔离运行空间内的调度中心回环地址", FailureCategory.VALIDATION),
    SCHEDULED_FAILED("RECONCILIATION_SCHEDULED_FAILED", "任务执行依赖失败，可按持久回执续办", FailureCategory.DEPENDENCY),
    SCHEDULED_INTERRUPTED("RECONCILIATION_SCHEDULED_INTERRUPTED", "调度执行中止，未确认请求保留", FailureCategory.DEPENDENCY),
    SCHEDULED_DIVERGENCE("RECONCILIATION_SCHEDULED_DIVERGENCE", "对账发现投影差异或死信，请复核持久化回执", FailureCategory.CONFLICT),
    SCHEDULED_INPUT_INVALID("RECONCILIATION_SCHEDULED_INPUT_INVALID", "日常对账只接受已登记的 R81 作业参数", FailureCategory.VALIDATION),
    EXECUTOR_PORT_INVALID("RECONCILIATION_EXECUTOR_PORT_INVALID", "执行器端口超出有效范围", FailureCategory.VALIDATION),
    DISPATCH_SHARD_INVALID("RECONCILIATION_DISPATCH_SHARD_INVALID", "对账投递分片位置超出调度范围", FailureCategory.VALIDATION),
    SEARCH_CONFIGURATION_INVALID("RECONCILIATION_SEARCH_CONFIGURATION_INVALID", "对账需要明确的回环搜索入口和独立索引命名空间", FailureCategory.VALIDATION),
    SEARCH_UNAVAILABLE("RECONCILIATION_SEARCH_UNAVAILABLE", "搜索投影暂不可对账", FailureCategory.DEPENDENCY),
    SEARCH_RECEIPT_INVALID("RECONCILIATION_SEARCH_RECEIPT_INVALID", "搜索投影的完整对账回执无效", FailureCategory.DEPENDENCY),
    CONFIGURATION_MISSING("RECONCILIATION_CONFIGURATION_MISSING", "缺少对账配置 %s", FailureCategory.VALIDATION),
    CLAIM_FAILED("RECONCILIATION_CLAIM_FAILED", "参考目录事件领取失败", FailureCategory.INTERNAL),
    LEASE_LOST("RECONCILIATION_LEASE_LOST", "参考目录事件已失去投递租约", FailureCategory.CONFLICT),
    REQUEST_NOT_FOUND("RECONCILIATION_REQUEST_NOT_FOUND", "未找到参考目录对账请求", FailureCategory.NOT_FOUND),
    REPLAY_COMMAND_MISMATCH("RECONCILIATION_REPLAY_COMMAND_MISMATCH", "补投递操作标识已用于不同原因", FailureCategory.CONFLICT),
    REPLAY_STATE_INVALID("RECONCILIATION_REPLAY_STATE_INVALID", "只有耗尽且未入账的请求可补投递", FailureCategory.CONFLICT),
    CONTROL_COMMAND_MISMATCH("RECONCILIATION_CONTROL_COMMAND_MISMATCH", "对账控制操作标识已用于不同输入", FailureCategory.CONFLICT),
    CONTROL_STATE_INVALID("RECONCILIATION_CONTROL_STATE_INVALID", "对账请求已进入首次投递或当前状态不接受该控制", FailureCategory.CONFLICT),
    DELIVERY_RECORD_MISSING("RECONCILIATION_DELIVERY_RECORD_MISSING", "对账请求缺少原投递记录", FailureCategory.INTERNAL),
    CONTROL_REASON_INVALID("RECONCILIATION_CONTROL_REASON_INVALID", "%s原因需要 1 至 200 个可打印字符", FailureCategory.VALIDATION),
    UUID_INVALID("RECONCILIATION_UUID_INVALID", "需要标准 UUID 标识", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    TaskErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
