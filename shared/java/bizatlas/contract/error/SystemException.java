package bizatlas.contract.error;

/** 不变量、资源配置和系统运行失败保持原 IllegalStateException 传播路径。 */
public final class SystemException extends IllegalStateException {
    private final ErrorCode error;

    public SystemException(ErrorCode error) {
        this(error, error.message(), null);
    }

    public SystemException(ErrorCode error, String message, Throwable cause) {
        super(message, cause);
        this.error = error;
    }

    public ErrorCode error() {
        return error;
    }
}
