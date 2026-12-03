package bizatlas.v2.catalog;

import bizatlas.contract.error.ValidationException;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 限定固定发行查询的缓存容量、存活时间和部署空间。 */
@ConfigurationProperties("bizatlas.catalog.cache")
record CatalogCacheSettings(
        boolean redisEnabled,
        String namespace,
        @DefaultValue("2048") long localEntries,
        @DefaultValue("45s") Duration localTtl,
        @DefaultValue("10m") Duration sharedTtl,
        @DefaultValue("1m") Duration sharedJitter) {

    CatalogCacheSettings {
        if (redisEnabled && (namespace == null || !namespace.matches("[a-z0-9][a-z0-9-]{0,47}"))) {
            throw new ValidationException(CacheErrorCode.NAMESPACE_NOT_ISOLATED);
        }
        if (localEntries <= 0 || localTtl.isNegative() || localTtl.isZero()
                || sharedTtl.isNegative() || sharedTtl.isZero() || sharedJitter.isNegative()) {
            throw new ValidationException(CacheErrorCode.CAPACITY_OR_TTL_INVALID);
        }
    }
}
