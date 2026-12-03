package bizatlas.contract.error;

import java.io.IOException;

/** 在依赖边界附加稳定错误码，维持已有 IOException 恢复、确认与回滚路径。 */
public class InfrastructureException extends IOException {
    private final ErrorCode error;

    public InfrastructureException(ErrorCode error) {
        this(error, error.message(), null);
    }

    public InfrastructureException(ErrorCode error, String message, Throwable cause) {
        super(message, cause);
        this.error = error;
    }

    /** 返回依赖失败的错误定义，日志可按码分组。 */
    public ErrorCode error() {
        return error;
    }
}
