package bizatlas.v2.planning;

import bizatlas.contract.error.ErrorCode;

/** 设计依据失效和越过知识权威空间时的受控响应。 */
public enum ProjectEvidenceErrorCode implements ErrorCode {
    EVIDENCE_CHANGED("PROJECT_EVIDENCE_CHANGED", "项目状态或知识权限已变化，请重新读取设计依据", FailureCategory.CONFLICT),
    EVIDENCE_SCOPE_UNAVAILABLE("PROJECT_EVIDENCE_SCOPE_UNAVAILABLE", "项目工作空间当前无对应的知识权威设计依据", FailureCategory.CONFLICT);

    private final String code;
    private final String message;
    private final FailureCategory category;

    ProjectEvidenceErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
