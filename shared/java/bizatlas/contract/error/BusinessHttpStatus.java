package bizatlas.contract.error;

/** HTTP 适配器使用失败分类选择状态，响应结构由已有端点契约负责。 */
public final class BusinessHttpStatus {
    private BusinessHttpStatus() {}

    public static int resolve(ErrorCode error) {
        return switch (error.category()) {
            case VALIDATION -> 400;
            case AUTHENTICATION -> 401;
            case AUTHORIZATION -> 403;
            case NOT_FOUND -> 404;
            case CONFLICT -> 409;
            case BUSINESS -> 422;
            case CAPACITY -> 429;
            case DEPENDENCY -> 503;
            case INTERNAL -> 500;
        };
    }
}
