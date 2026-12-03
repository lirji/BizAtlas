package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 浏览器分面读取的参数及预算错误。 */
public enum SearchFacetErrorCode implements ErrorCode {
    INVALID("AUTHORITY_SEARCH_FACET_INVALID", "检索候选或分面取值不符合契约", FailureCategory.VALIDATION),
    LIMIT("AUTHORITY_SEARCH_FACET_LIMIT", "当前发行的检索分面超出读取预算", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    SearchFacetErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
