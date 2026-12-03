package bizatlas.v2.gateway;

import bizatlas.contract.error.ValidationException;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 全文检索和模型入口各自消耗独立的主体预算。 */
@ConfigurationProperties("bizatlas.gateway.reference-quotas")
record ReferenceQuotaSettings(Budget search, Budget model) {
    /**
     * 单个调用主体的令牌桶参数。全文检索与模型分别计算。
     *
     * @param burst 允许积累的最大令牌数
     * @param refill 每周期补充的令牌数
     * @param period 补充令牌的时间周期
     */
    record Budget(long burst, long refill, Duration period) {
        Budget {
            if (burst < 1 || refill < 1 || refill > burst || period == null || period.isZero() || period.isNegative()) {
                throw new ValidationException(GatewayErrorCode.REFERENCE_QUOTA_INVALID);
            }
        }
    }
}
