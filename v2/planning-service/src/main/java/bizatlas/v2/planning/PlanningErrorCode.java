package bizatlas.v2.planning;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum PlanningErrorCode implements ErrorCode {
    REPLAY_DATABASE_INVALID("V2_PLANNING_REPLAY_DATABASE_INVALID", "规划回放需要独立 V2 演练库", FailureCategory.VALIDATION),
    WRITE_DATABASE_INVALID("V2_PLANNING_WRITE_DATABASE_INVALID", "规划写入需要单独的写入演练库", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    PlanningErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
