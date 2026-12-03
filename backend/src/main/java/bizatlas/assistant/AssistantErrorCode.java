package bizatlas.assistant;

import bizatlas.contract.error.ErrorCode;

/** 业务助手的稳定校验错误及安全提示。 */
enum AssistantErrorCode implements ErrorCode {
    INVALID_SESSION_TITLE("ASSISTANT_INVALID_SESSION_TITLE", "请输入 1 至 120 字的会话名称"),
    SESSION_ARCHIVED("ASSISTANT_SESSION_ARCHIVED", "此会话已经归档"),
    INVALID_QUESTION("ASSISTANT_INVALID_QUESTION", "请输入问题并选择一种业务任务，问题最多 1,600 字"),
    MISSING_EXPORT_EVIDENCE("ASSISTANT_MISSING_EXPORT_EVIDENCE", "导出需要本次回答的发行与引用"),
    TOO_MANY_TOPICS("ASSISTANT_TOO_MANY_TOPICS", "最多选择四个业务专题"),
    STREAM_FAILED("STREAM_FAILED", "生成中断，请重试");

    private final String code;
    private final String message;

    AssistantErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return this == STREAM_FAILED ? FailureCategory.INTERNAL : FailureCategory.VALIDATION; }
}
