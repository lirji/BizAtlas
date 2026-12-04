package bizatlas.v2.gateway;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum GatewayErrorCode implements ErrorCode {
    RATE_LIMIT_NAMESPACE_REQUIRED("GATEWAY_RATE_LIMIT_NAMESPACE_REQUIRED", "共享配额需要独立限流命名空间", FailureCategory.VALIDATION),
    RATE_LIMIT_REDIS_INVALID("GATEWAY_RATE_LIMIT_REDIS_INVALID", "共享配额 Redis 地址无效", FailureCategory.VALIDATION),
    REFERENCE_QUOTA_INVALID("GATEWAY_REFERENCE_QUOTA_INVALID", "参考服务入口配额配置无效", FailureCategory.VALIDATION),
    GOVERNANCE_GENERATION_CONCURRENCY_INVALID("GATEWAY_GOVERNANCE_GENERATION_CONCURRENCY_INVALID",
            "建设任务起草的并发配置无效", FailureCategory.VALIDATION),
    ROUTE_ENDPOINT_INVALID("GATEWAY_ROUTE_ENDPOINT_INVALID", "本机参考网关只允许回环服务地址", FailureCategory.VALIDATION),
    RATE_LIMIT_NAMESPACE_INVALID("GATEWAY_RATE_LIMIT_NAMESPACE_INVALID", "目录限流命名空间格式无效", FailureCategory.VALIDATION),
    PREVIEW_CALLBACK_INVALID("GATEWAY_PREVIEW_CALLBACK_INVALID", "V2 浏览器预览需要已登记的安全回调和独立客户端", FailureCategory.VALIDATION),
    REFERENCE_UNAVAILABLE("REFERENCE_UNAVAILABLE", "参考服务暂不可用", FailureCategory.DEPENDENCY),
    CATALOG_UNAVAILABLE("CATALOG_UNAVAILABLE", "目录服务暂不可用", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    GatewayErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
