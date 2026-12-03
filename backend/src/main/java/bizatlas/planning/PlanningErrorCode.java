package bizatlas.planning;

import bizatlas.contract.error.ErrorCode;

/** 系统规划的稳定校验错误及安全提示。 */
enum PlanningErrorCode implements ErrorCode {
    INVALID_RELEASE("PLANNING_INVALID_RELEASE", "请选择固定的探索发行"),
    INVALID_REVISION("PLANNING_INVALID_REVISION", "项目修订无效"),
    UNREADABLE_SYSTEM("PLANNING_UNREADABLE_SYSTEM", "请选择该发行仍可读的业务系统"),
    INVALID_PROJECT_OR_REQUEST_ID("PLANNING_INVALID_PROJECT_OR_REQUEST_ID", "项目或请求标识无效"),
    INVALID_CONTEXT("PLANNING_INVALID_CONTEXT", "填写项目目标并选择最多 12 个业务系统"),
    INVALID_SYSTEM_CHOICE("PLANNING_INVALID_SYSTEM_CHOICE", "业务系统或选型决定无效"),
    INVALID_CONTEXT_TEXT("PLANNING_INVALID_CONTEXT_TEXT", "填写必填项目字段并检查文字长度");

    private final String code;
    private final String message;

    PlanningErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
}
