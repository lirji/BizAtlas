package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 账号目录和参考空间读者管理的稳定结果。 */
public enum WorkspaceAccountErrorCode implements ErrorCode {
    INVALID_REQUEST("AUTHORITY_ACCOUNT_INVALID_REQUEST", "请核对账号或请求参数。", FailureCategory.VALIDATION),
    UNBOUND("AUTHORITY_ACCOUNT_UNBOUND", "当前登录身份未绑定可用的 BizAtlas 账号。", FailureCategory.AUTHORIZATION),
    WORKSPACE_FORBIDDEN("AUTHORITY_ACCOUNT_WORKSPACE_FORBIDDEN", "当前账号无法访问此工作空间。", FailureCategory.AUTHORIZATION),
    EXPLORE_RELEASE_NOT_FOUND("AUTHORITY_ACCOUNT_EXPLORE_RELEASE_NOT_FOUND", "此工作空间没有对应的探索发行。", FailureCategory.NOT_FOUND),
    PLANNING_SYSTEM_UNAVAILABLE("AUTHORITY_ACCOUNT_PLANNING_SYSTEM_UNAVAILABLE", "当前发行无法选用该业务系统。", FailureCategory.VALIDATION),
    FORBIDDEN("AUTHORITY_ACCOUNT_FORBIDDEN", "当前账号没有参考空间成员管理权限。", FailureCategory.AUTHORIZATION),
    READER_NOT_FOUND("AUTHORITY_ACCOUNT_READER_NOT_FOUND", "未找到可执行此操作的账号。", FailureCategory.NOT_FOUND),
    CONFLICT("AUTHORITY_ACCOUNT_CONFLICT", "请求已用于另一项成员变更，请重新提交。", FailureCategory.CONFLICT),
    UNAVAILABLE("AUTHORITY_ACCOUNT_UNAVAILABLE", "账号及空间授权暂时无法读取或修改。", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    WorkspaceAccountErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
