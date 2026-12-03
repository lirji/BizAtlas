package bizatlas.v2.authority;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
public enum GovernanceRelayErrorCode implements ErrorCode {
    DATABASE_NOT_ISOLATED("GOVERNANCE_RELAY_DATABASE_NOT_ISOLATED", "治理写入仅使用专用迁移演练库", FailureCategory.VALIDATION),
    MQ_CONFIGURATION_INVALID("GOVERNANCE_RELAY_MQ_CONFIGURATION_INVALID", "治理事件演练只使用隔离回环消息服务", FailureCategory.VALIDATION),
    BATCH_SIZE_OUT_OF_RANGE("GOVERNANCE_RELAY_BATCH_SIZE_OUT_OF_RANGE", "治理事件投递条数超出范围", FailureCategory.VALIDATION),
    CLAIM_FAILED("GOVERNANCE_RELAY_CLAIM_FAILED", "治理事件领取异常", FailureCategory.INTERNAL),
    BROKER_CONFIRMATION_MISSING("GOVERNANCE_RELAY_BROKER_CONFIRMATION_MISSING", "消息服务未确认治理事件", FailureCategory.DEPENDENCY),
    LEASE_LOST_AFTER_CONFIRMATION("GOVERNANCE_RELAY_LEASE_LOST_AFTER_CONFIRMATION", "消息服务确认后治理租约已变化", FailureCategory.CONFLICT);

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
