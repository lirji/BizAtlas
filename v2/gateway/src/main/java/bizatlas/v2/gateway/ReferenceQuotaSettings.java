package bizatlas.v2.gateway;

import bizatlas.contract.error.ValidationException;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 全文检索和模型入口各自消耗独立的主体预算。 */
@ConfigurationProperties("bizatlas.gateway.reference-quotas")
record ReferenceQuotaSettings(Budget search, Budget model) {
    record Budget(long burst, long refill, Duration period) {
        Budget {
            if (burst < 1 || refill < 1 || refill > burst || period == null || period.isZero() || period.isNegative()) {
                throw new ValidationException(GatewayErrorCode.REFERENCE_QUOTA_INVALID);
            }
        }
    }
}
