package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 产品设计目录使用稳定的筛选校验编码。 */
public enum DesignReferenceErrorCode implements ErrorCode {
    INVALID_FILTER("DESIGN_REFERENCE_INVALID_FILTER", "产品设计目录的类型、筛选或游标无效");

    private final String code;
    private final String message;

    DesignReferenceErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
}
