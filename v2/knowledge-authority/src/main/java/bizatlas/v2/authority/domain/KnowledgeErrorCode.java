package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 权威知识精确引用及身份输入的稳定错误定义。 */
public enum KnowledgeErrorCode implements ErrorCode {
    INVALID_EXACT_REFERENCE("AUTHORITY_INVALID_EXACT_REFERENCE", "需要有效的参考知识 ID、精确发行和版本"),
    INVALID_ASSET_ID("AUTHORITY_INVALID_ASSET_ID", "插图标识不符合精确版本格式"),
    INVALID_USE_PURPOSE("AUTHORITY_INVALID_USE_PURPOSE", "知识阅读用途不受支持"),
    INVALID_REPRESENTATION("AUTHORITY_INVALID_REPRESENTATION", "知识正文模式不受支持"),
    INVALID_IDENTITY_SUBJECT("AUTHORITY_INVALID_IDENTITY_SUBJECT", "外部主体须具有有效发行者和主体编号"),
    CANDIDATES_TOO_MANY("AUTHORITY_CANDIDATES_TOO_MANY", "精确候选最多接受 %d 项");

    private final String code;
    private final String message;

    KnowledgeErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
}
