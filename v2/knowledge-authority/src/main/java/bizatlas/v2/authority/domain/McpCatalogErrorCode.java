package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** MCP 目录完整读取的容量限制。 */
public enum McpCatalogErrorCode implements ErrorCode {
    LIMIT_EXCEEDED("AUTHORITY_MCP_CATALOG_LIMIT", "当前发行的 MCP 目录超出读取预算", FailureCategory.DEPENDENCY),
    UNKNOWN_SEARCH_TOPIC("AUTHORITY_MCP_SEARCH_TOPIC_UNKNOWN", "专题不存在于所选发行", FailureCategory.VALIDATION),
    INVALID_SEARCH_CANDIDATES("AUTHORITY_MCP_SEARCH_CANDIDATES_INVALID", "搜索候选或专题不符合契约", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    McpCatalogErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
