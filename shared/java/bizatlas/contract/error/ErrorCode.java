package bizatlas.contract.error;

import java.util.Locale;

/** 错误编码由各领域显式维护，程序可独立于文案判断失败性质。 */
public interface ErrorCode {
    String code();
    String message();
    FailureCategory category();

    /** 参与格式化的参数由调用方限定为当前受众可见的内容。 */
    default String format(Object... arguments) {
        return String.format(Locale.ROOT, message(), arguments);
    }

    enum FailureCategory {
        VALIDATION, AUTHENTICATION, AUTHORIZATION, NOT_FOUND, CONFLICT, BUSINESS, CAPACITY, DEPENDENCY, INTERNAL
    }
}
