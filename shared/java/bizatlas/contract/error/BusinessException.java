package bizatlas.contract.error;

import java.util.Objects;

/** 已识别的用例拒绝保留领域错误和原始原因，由入口按自己的契约映射。 */
public class BusinessException extends RuntimeException {
    private final ErrorCode error;

    public BusinessException(ErrorCode error) {
        this(error, error.message(), null);
    }

    public BusinessException(ErrorCode error, String message, Throwable cause) {
        super(message, cause);
        this.error = Objects.requireNonNull(error);
    }

    /** 对应领域的稳定编码与类别。 */
    public final ErrorCode error() {
        return error;
    }
}
