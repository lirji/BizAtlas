package bizatlas.identity;

import bizatlas.contract.error.ErrorCode;

/** 身份入口的稳定校验错误及安全提示。 */
enum AuthErrorCode implements ErrorCode {
    INVALID_LOGIN_INPUT("AUTH_INVALID_LOGIN_INPUT", "请提供有效的登录名和口令");

    private final String code;
    private final String message;

    AuthErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
}
