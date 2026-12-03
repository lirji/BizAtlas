package bizatlas.v2.authority;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
public enum GovernanceRelayErrorCode implements ErrorCode {
    DATABASE_NOT_ISOLATED("GOVERNANCE_RELAY_DATABASE_NOT_ISOLATED", "治理写入仅使用专用迁移演练库", FailureCategory.VALIDATION),
    MQ_CONFIGURATION_INVALID("GOVERNANCE_RELAY_MQ_CONFIGURATION_INVALID", "治理事件演练只使用隔离回环消息服务", FailureCategory.VALIDATION),
    BATCH_SIZE_OUT_OF_RANGE("GOVERNANCE_RELAY_BATCH_SIZE_OUT_OF_RANGE", "治理事件投递条数超出范围", FailureCategory.VALIDATION),
    CLAIM_FAILED("GOVERNANCE_RELAY_CLAIM_FAILED", "治理事件领取异常", FailureCategory.INTERNAL),
    BROKER_CONFIRMATION_MISSING("GOVERNANCE_RELAY_BROKER_CONFIRMATION_MISSING", "消息服务未确认治理事件", FailureCategory.DEPENDENCY),
    LEASE_LOST_AFTER_CONFIRMATION("GOVERNANCE_RELAY_LEASE_LOST_AFTER_CONFIRMATION", "消息服务确认后治理租约已变化", FailureCategory.CONFLICT),
    REPLAY_INPUT_INVALID("GOVERNANCE_REPLAY_INPUT_INVALID", "治理回放需要隔离主题、精确事件、命令标识和理由", FailureCategory.VALIDATION),
    REPLAY_EVENT_NOT_FOUND("GOVERNANCE_REPLAY_EVENT_NOT_FOUND", "找不到已确认发布的权威事件", FailureCategory.NOT_FOUND),
    REPLAY_COMMAND_CONFLICT("GOVERNANCE_REPLAY_COMMAND_CONFLICT", "回放命令标识已绑定其他输入", FailureCategory.CONFLICT),
    REPLAY_ALREADY_RUNNING("GOVERNANCE_REPLAY_ALREADY_RUNNING", "该回放命令正在执行", FailureCategory.CONFLICT),
    RECOVERY_NOT_ELIGIBLE("GOVERNANCE_RECOVERY_NOT_ELIGIBLE", "治理事件尚未达到可补投条件", FailureCategory.CONFLICT),
    RECOVERY_COMMAND_CONFLICT("GOVERNANCE_RECOVERY_COMMAND_CONFLICT", "补投命令标识已绑定其他输入", FailureCategory.CONFLICT),
    RECOVERY_WRITE_FAILED("GOVERNANCE_RECOVERY_WRITE_FAILED", "治理补投未能保存完整回执", FailureCategory.INTERNAL);

    private final String code;
    private final String message;
    private final FailureCategory category;

    GovernanceRelayErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
