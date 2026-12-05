package bizatlas.v2.contracts;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum MessageErrorCode implements ErrorCode {
    POLL_ARGUMENT_COUNT("MESSAGE_POLL_ARGUMENT_COUNT", "治理消费者可附加一个拉取次数参数", FailureCategory.VALIDATION),
    POLL_LIMIT_OUT_OF_RANGE("MESSAGE_POLL_LIMIT_OUT_OF_RANGE", "治理消费者拉取次数应在 1 至 120 之间", FailureCategory.VALIDATION),
    CONSUMER_ASSIGNMENT_CHANGED("MESSAGE_CONSUMER_ASSIGNMENT_CHANGED", "治理消费队列分配已变化", FailureCategory.CONFLICT),
    PROJECTION_IDENTITY_INVALID("MESSAGE_PROJECTION_IDENTITY_INVALID", "常驻投影须配置独立的内部身份发行者及凭据", FailureCategory.VALIDATION),
    PROJECTION_TOKEN_UNAVAILABLE("MESSAGE_PROJECTION_TOKEN_UNAVAILABLE", "无法取得所需用途的投影访问令牌", FailureCategory.DEPENDENCY),
    EVENT_VERSION_UNKNOWN("MESSAGE_EVENT_VERSION_UNKNOWN", "未知治理事件版本", FailureCategory.VALIDATION),
    EVENT_SCHEMA_MISMATCH("MESSAGE_EVENT_SCHEMA_MISMATCH", "消息不符合事件契约 %s", FailureCategory.VALIDATION),
    EVENT_JSON_INVALID("MESSAGE_EVENT_JSON_INVALID", "事件 JSON 无法解析", FailureCategory.VALIDATION),
    EVENT_SCHEMA_MISSING("MESSAGE_EVENT_SCHEMA_MISSING", "制品缺少事件契约 %s", FailureCategory.INTERNAL);

    private final String code;
    private final String message;
    private final FailureCategory category;

    MessageErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
