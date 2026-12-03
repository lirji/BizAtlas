package bizatlas.contract.error;

/** 参数和消息校验可携带稳定编码，同时继续匹配已有 IllegalArgumentException 捕获分支。 */
public final class ValidationException extends IllegalArgumentException {
    private final ErrorCode error;

    public ValidationException(ErrorCode error) {
        this(error, error.message());
    }

    public ValidationException(ErrorCode error, String message) {
        super(message);
        this.error = error;
    }

    public ErrorCode error() {
        return error;
    }
}
