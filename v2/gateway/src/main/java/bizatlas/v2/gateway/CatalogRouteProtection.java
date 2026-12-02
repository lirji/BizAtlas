package bizatlas.v2.gateway;

import java.time.Duration;
import java.util.Map;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.caffeine.Bucket4jCaffeine;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

/** 以网关实例隔离读压力，故障时返回统一的无内容降级响应。 */
@Configuration(proxyBeanMethods = false)
class CatalogRouteProtection {
    private static final String UNAVAILABLE = "CATALOG_UNAVAILABLE";

    /** Gateway 使用已经验签的主体名限流，桶容量有界且在闲置后移除。 */
    @Bean
    AsyncProxyManager<String> catalogRateLimitBuckets() {
        return Bucket4jCaffeine.<String>builderFor(Caffeine.newBuilder().maximumSize(20_000))
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(2)))
                .build().asAsync();
    }

    /** 内部转发只交付错误码，不泄漏目录数据或下游异常。 */
    @Bean
    RouterFunction<ServerResponse> catalogFallback() {
        return RouterFunctions.route()
                .GET("/internal/catalog-unavailable",
                        request -> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE).bodyValue(Map.of("code", UNAVAILABLE)))
                .build();
    }
}
