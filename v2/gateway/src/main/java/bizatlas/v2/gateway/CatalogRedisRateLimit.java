package bizatlas.v2.gateway;

import bizatlas.contract.error.ValidationException;

import java.time.Duration;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 可选 Redis 配额对所有网关实例共享，Redis 故障进入目录不可用处理。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "bizatlas.gateway.redis-rate-limit.enabled", havingValue = "true")
class CatalogRedisRateLimit {
    private static final Duration CONNECT_BUDGET = Duration.ofSeconds(3);
    private static final Duration COMMAND_BUDGET = Duration.ofMillis(400);
    private static final int MAX_PENDING = 64;

    /** 使用独立连接和有界命令队列，断连期间直接拒绝等待。 */
    @Bean(destroyMethod = "shutdown")
    RedisClient rateLimitRedisClient(@Value("${bizatlas.gateway.redis-rate-limit.url:}") String source,
                                    @Value("${bizatlas.gateway.redis-rate-limit.namespace:}") String namespace) {
        if (namespace.isBlank()) {
            throw new ValidationException(GatewayErrorCode.RATE_LIMIT_NAMESPACE_REQUIRED);
        }
        RedisURI uri;
        try {
            uri = RedisURI.create(source);
            // 初建连接包含 DNS、连接和 Redis 握手。启动压力下需要独立于日常配额命令的时间预算。
            uri.setTimeout(CONNECT_BUDGET);
        } catch (IllegalArgumentException invalid) {
            // 配置错误不输出连接字符串或其中的凭据。
            throw new ValidationException(GatewayErrorCode.RATE_LIMIT_REDIS_INVALID);
        }
        var client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder().requestQueueSize(MAX_PENDING)
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .timeoutOptions(TimeoutOptions.enabled(COMMAND_BUDGET))
                .socketOptions(SocketOptions.builder().connectTimeout(CONNECT_BUDGET).build())
                .build());
        return client;
    }

    /** Redis 连接先于配额路由准备，使用明确的字符串键和二进制桶状态。 */
    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, byte[]> rateLimitConnection(RedisClient rateLimitRedisClient) {
        return rateLimitRedisClient.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
    }

    /** 桶在闲置后按可完全回填的时间自动过期。 */
    @Bean
    AsyncProxyManager<String> sharedCatalogBuckets(StatefulRedisConnection<String, byte[]> rateLimitConnection) {
        return Bucket4jLettuce.casBasedBuilder(rateLimitConnection)
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(2)))
                .build().asAsync();
    }
}
