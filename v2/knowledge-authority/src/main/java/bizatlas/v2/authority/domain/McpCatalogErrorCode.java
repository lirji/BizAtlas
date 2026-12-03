package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** MCP 目录完整读取的容量限制。 */
public enum McpCatalogErrorCode implements ErrorCode {
    LIMIT_EXCEEDED("AUTHORITY_MCP_CATALOG_LIMIT", "当前发行的 MCP 目录超出读取预算");

    private final String code;
    private final String message;

    McpCatalogErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return FailureCategory.DEPENDENCY; }
}
