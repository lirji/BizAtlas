package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 术语查询使用稳定的输入校验错误。 */
public enum TerminologyErrorCode implements ErrorCode {
    QUERY_TOO_LONG("AUTHORITY_TERMINOLOGY_QUERY_TOO_LONG", "术语查询最多 200 字");

    private final String code;
    private final String message;

    TerminologyErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
}
