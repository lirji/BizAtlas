package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 系统知识包的公开错误按选择、权限、完整性及依赖分别归类。 */
public enum SystemPackErrorCode implements ErrorCode {
    INVALID_REQUEST("AUTHORITY_PACK_INVALID_REQUEST", "请选择有效的系统知识包格式及栏目。", FailureCategory.VALIDATION),
    FORBIDDEN("AUTHORITY_PACK_FORBIDDEN", "当前权限不允许导出系统知识包。", FailureCategory.AUTHORIZATION),
    INCOMPLETE("AUTHORITY_PACK_INCOMPLETE", "选集当前不能下载，请重新预览并核对依赖。", FailureCategory.CONFLICT),
    SOURCE_RESTRICTED("AUTHORITY_PACK_SOURCE_RESTRICTED", "选集包含下载使用受限的来源。", FailureCategory.AUTHORIZATION),
    UNAVAILABLE("AUTHORITY_PACK_UNAVAILABLE", "知识包暂时无法生成，请稍后重试。", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    SystemPackErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
