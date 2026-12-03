package bizatlas.v2.gateway;

import bizatlas.contract.error.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.caffeine.Bucket4jCaffeine;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import io.micrometer.observation.Observation;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.ratelimit.Bucket4jRateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.support.ConfigurationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/** 以网关实例隔离读压力，故障时返回统一的无内容降级响应。 */
@Configuration(proxyBeanMethods = false)
class CatalogRouteProtection {
    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogRouteProtection.class);

    /** Gateway 使用已经验签的主体名限流，桶容量有界且在闲置后移除。 */
    @Bean
    @ConditionalOnProperty(name = "bizatlas.gateway.redis-rate-limit.enabled", havingValue = "false", matchIfMissing = true)
    AsyncProxyManager<String> catalogRateLimitBuckets() {
        return Bucket4jCaffeine.<String>builderFor(Caffeine.newBuilder().maximumSize(20_000))
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(2)))
                .build().asAsync();
    }

    /** 同发行者和主体共享预算，Redis 键仅保存摘要及所属环境。 */
    @Bean
    KeyResolver catalogSubjectKeyResolver(@Value("${bizatlas.gateway.redis-rate-limit.namespace:}") String namespace) {
        if (!namespace.isEmpty() && !namespace.matches("[a-z][a-z0-9-]{0,63}")) {
            throw new ValidationException(GatewayErrorCode.RATE_LIMIT_NAMESPACE_INVALID);
        }
        var prefix = "bizatlas:v2:catalog:budget:" + (namespace.isEmpty() ? "local" : namespace) + ":";
        return exchange -> exchange.getPrincipal().ofType(JwtAuthenticationToken.class)
                .filter(auth -> auth.getToken().getSubject() != null && !auth.getToken().getSubject().isBlank())
                .map(auth -> prefix + digest(auth.getToken().getClaimAsString("iss") + "\0" + auth.getToken().getSubject()));
    }

    /** 配额已用完和后端故障需走不同的状态，仍复用网关的限流配置及响应头。 */
    @Bean
    @Primary
    Bucket4jRateLimiter catalogRateLimiter(AsyncProxyManager<String> buckets, ConfigurationService configuration) {
        return new Bucket4jRateLimiter(buckets, configuration) {
            @Override
            public Mono<Response> isAllowed(String routeId, String id) {
                return Mono.defer(() -> {
                    var config = loadRouteConfiguration(routeId);
                    var bucket = buckets.builder().build(id, config.getConfigurationSupplier());
                    return Mono.fromFuture(bucket.tryConsumeAndReturnRemaining(config.getRequestedTokens()))
                            .map(probe -> new Response(probe.isConsumed(), getHeaders(config, probe.getRemainingTokens())));
                });
            }
        };
    }

    /** 内部转发只交付错误码，不泄漏目录数据或下游异常。 */
    @Bean
    RouterFunction<ServerResponse> catalogFallback() {
        return RouterFunctions.route()
                .GET("/internal/catalog-unavailable",
                        request -> Mono.deferContextual(context -> {
                            // 回退可能换线程。从 Reactor 恢复观测范围，使固定错误日志能关联到原网关请求。
                            Observation observation = context.getOrDefault(ObservationThreadLocalAccessor.KEY, Observation.NOOP);
                            try (var scope = observation.openScope()) {
                                LOGGER.atWarn().addKeyValue("event.code", GatewayErrorCode.CATALOG_UNAVAILABLE.code()).log("目录服务降级");
                            }
                            return ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE).bodyValue(Map.of("code", GatewayErrorCode.CATALOG_UNAVAILABLE.code()));
                        }))
                .build();
    }

    private static String digest(String subject) {
        try {
            var bytes = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException("当前 JDK 缺少主体摘要算法", unsupported);
        }
    }
}
