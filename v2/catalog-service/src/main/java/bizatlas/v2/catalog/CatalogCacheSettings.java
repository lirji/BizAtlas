package bizatlas.v2.catalog;

import bizatlas.contract.error.ValidationException;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 固定发行目录的缓存配置。Redis 打开时必须指定独立命名空间，防止环境间共用快照。
 *
 * @param redisEnabled 是否使用跨实例 L2。关闭时保留 L1 和 MySQL
 * @param namespace Redis 部署隔离名，仅允许小写字母、数字和连字符
 * @param localEntries 单实例 L1 的最大条目数，包含缺失模块
 * @param localTtl L1 正常目录的存活时间
 * @param missingModuleTtl L1 缺失模块的存活时间，并受正常 TTL 约束
 * @param sharedTtl L2 正常目录的基础存活时间
 * @param redisReadBackoff 共享缓存读失败后的实例级退避，默认两秒，上限十秒，零关闭
 * @param sharedJitter 加在 L2 基础 TTL 上的最大随机偏移
 */
@ConfigurationProperties("bizatlas.catalog.cache")
record CatalogCacheSettings(
        boolean redisEnabled,
        String namespace,
        @DefaultValue("2048") long localEntries,
        @DefaultValue("45s") Duration localTtl,
        @DefaultValue("2s") Duration missingModuleTtl,
        @DefaultValue("10m") Duration sharedTtl,
        @DefaultValue("1m") Duration sharedJitter,
        @DefaultValue("2s") Duration redisReadBackoff) {

    CatalogCacheSettings {
        if (redisEnabled && (namespace == null || !namespace.matches("[a-z0-9][a-z0-9-]{0,47}"))) {
            throw new ValidationException(CacheErrorCode.NAMESPACE_NOT_ISOLATED);
        }
        if (localEntries <= 0 || localTtl.isNegative() || localTtl.isZero()
                || missingModuleTtl.isNegative() || missingModuleTtl.isZero()
                || redisReadBackoff.isNegative() || redisReadBackoff.compareTo(Duration.ofSeconds(10)) > 0
                || sharedTtl.isNegative() || sharedTtl.isZero() || sharedJitter.isNegative()) {
            throw new ValidationException(CacheErrorCode.CAPACITY_OR_TTL_INVALID);
        }
    }

    /** 空结果的存活时间最多与正常目录相同，较短的有效配置仍可覆盖默认值。 */
    Duration expiryForMissingModule() {
        return missingModuleTtl.compareTo(localTtl) < 0 ? missingModuleTtl : localTtl;
    }
}
