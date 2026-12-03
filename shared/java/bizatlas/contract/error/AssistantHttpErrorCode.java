package bizatlas.contract.error;

/** 助手服务与网关均可发出这些已发布的协议错误，传输层使用相同编码。 */
public enum AssistantHttpErrorCode implements ErrorCode {
    QUESTION_INVALID("ASSISTANT_QUESTION_INVALID", "问题格式或长度无效", FailureCategory.VALIDATION),
    BUSY("ASSISTANT_BUSY", "助手并发额度已用完", FailureCategory.CAPACITY),
    SOURCE_CHANGED("ASSISTANT_SOURCE_CHANGED", "证据范围已变更", FailureCategory.CONFLICT),
    EVIDENCE_FORBIDDEN("ASSISTANT_EVIDENCE_FORBIDDEN", "当前身份无权读取证据", FailureCategory.AUTHORIZATION),
    EVIDENCE_MISSING("ASSISTANT_EVIDENCE_MISSING", "找不到指定的证据", FailureCategory.NOT_FOUND),
    TURN_CONFLICT("ASSISTANT_TURN_CONFLICT", "会话回合与已登记操作冲突", FailureCategory.CONFLICT),
    SESSION_MISSING("ASSISTANT_SESSION_MISSING", "找不到指定的会话", FailureCategory.NOT_FOUND),
    UNAVAILABLE("ASSISTANT_UNAVAILABLE", "助手依赖暂不可用", FailureCategory.DEPENDENCY),
    CALCULATION_BUSY("ASSISTANT_CALCULATION_BUSY", "计算并发额度已用完", FailureCategory.CAPACITY),
    CALCULATION_INVALID("ASSISTANT_CALCULATION_INVALID", "计算参数无效", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    AssistantHttpErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
