package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 权威推荐索引必须完整，超出读预算时禁止返回有偏差的部分索引。 */
public enum PlanningRecommendationIndexErrorCode implements ErrorCode {
    LIMIT_EXCEEDED("AUTHORITY_PLANNING_RECOMMENDATION_INDEX_LIMIT", "当前发行的推荐索引超出读取预算");

    private final String code;
    private final String message;

    PlanningRecommendationIndexErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.DEPENDENCY; }
}
