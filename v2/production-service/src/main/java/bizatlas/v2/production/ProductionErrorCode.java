package bizatlas.v2.production;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
public enum ProductionErrorCode implements ErrorCode {
    REPLAY_DATABASE_INVALID("V2_PRODUCTION_REPLAY_DATABASE_INVALID", "生产回放需要独立 V2 演练库", FailureCategory.VALIDATION),
    WRITE_DATABASE_INVALID("V2_PRODUCTION_WRITE_DATABASE_INVALID", "草稿写入需要单独的写入演练库", FailureCategory.VALIDATION),
    AUTHORITY_ENDPOINT_INVALID("V2_PRODUCTION_AUTHORITY_ENDPOINT_INVALID", "起草基准需要独立知识权威地址", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    ProductionErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
