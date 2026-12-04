package bizatlas.v2.gateway;

import java.time.Duration;
import java.util.regex.Pattern;

import com.alibaba.cloud.nacos.NacosConfigManager;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.AbstractListener;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

/** 只订阅目录读路由的响应预算，认证、服务地址及发行仍由各自的启动配置负责。 */
@Component
@Profile("nacos")
@ConditionalOnProperty(name = "spring.cloud.nacos.config.enabled", matchIfMissing = true)
final class NacosCatalogResponseBudget implements ApplicationRunner, GlobalFilter, Ordered {
    private static final Logger LOGGER = LoggerFactory.getLogger(NacosCatalogResponseBudget.class);
    private static final String DATA_ID = "bizatlas-v2-gateway-catalog-budget.properties";
    private static final String GROUP = "BIZATLAS_V2";
    private static final String CATALOG_ROUTE = "release-catalog";
    private static final long INITIAL_READ_TIMEOUT_MS = 1500;
    private static final Duration SUBSCRIPTION_FIRST_RETRY = Duration.ofSeconds(1);
    private static final Duration SUBSCRIPTION_MAX_RETRY = Duration.ofSeconds(30);
    private static final int MIN_RESPONSE_TIMEOUT_MS = 200;
    private static final int MAX_RESPONSE_TIMEOUT_MS = 5000;
    private static final int NO_OVERRIDE = 0;
    private static final int MAX_SETTING_LENGTH = 128;
    private static final Pattern SETTING = Pattern.compile(
            "bizatlas\\.gateway\\.catalog-read-response-timeout-ms[ \\t]*=[ \\t]*([0-9]{3,4})");

    private final ConfigService config;
    private volatile int responseTimeoutMillis = NO_OVERRIDE;
    private boolean closed;
    private Scheduler recoveryScheduler;
    private Disposable recovery;
    private final Listener watcher = new AbstractListener() {
        @Override
        public void receiveConfigInfo(String content) {
            accept(content);
        }
    };

    NacosCatalogResponseBudget(NacosConfigManager manager) {
        config = manager.getConfigService();
    }

    /** 首次读取失败时仍登记 SDK 监听，交由现有连接的自动重连继续同步。 */
    @Override
    public synchronized void run(ApplicationArguments args) {
        try {
            accept(config.getConfigAndSignListener(DATA_ID, GROUP, INITIAL_READ_TIMEOUT_MS, watcher));
        } catch (NacosException unavailable) {
            LOGGER.warn("目录响应预算首次读取失败，保留启动预算并等待配置中心恢复。Nacos 状态码 {}", unavailable.getErrCode());
            try {
                attach();
            } catch (NacosException attachFailed) {
                // 只有 SDK 本地登记也失败才启动单一恢复任务，常规更新和重连仍由 SDK 负责。
                LOGGER.warn("目录响应预算监听登记失败，使用有界间隔重试。Nacos 状态码 {}", attachFailed.getErrCode());
                recoveryScheduler = Schedulers.newSingle("catalog-budget-subscription", true);
                recovery = Mono.fromCallable(this::attach).subscribeOn(recoveryScheduler)
                        .retryWhen(Retry.backoff(Long.MAX_VALUE, SUBSCRIPTION_FIRST_RETRY)
                                .maxBackoff(SUBSCRIPTION_MAX_RETRY).filter(NacosException.class::isInstance))
                        .subscribe(attached -> {
                            if (attached) LOGGER.info("目录响应预算监听已恢复");
                        }, failed -> LOGGER.warn("目录响应预算监听恢复停止，保留最近有效预算。失败类型 {}",
                                failed.getClass().getSimpleName()));
            }
        }
    }

    private synchronized boolean attach() throws NacosException {
        if (closed) {
            return false;
        }
        config.addListener(DATA_ID, GROUP, watcher);
        return true;
    }

    @PreDestroy
    synchronized void stopListening() {
        closed = true;
        if (recovery != null) {
            recovery.dispose();
            recoveryScheduler.dispose();
        }
        config.removeListener(DATA_ID, GROUP, watcher);
    }

    private synchronized void accept(String content) {
        if (content == null || content.isBlank()) {
            if (responseTimeoutMillis != NO_OVERRIDE) {
                LOGGER.info("目录响应预算配置为空，保留最近有效预算");
            }
            return;
        }
        int budget = parseBudget(content);
        if (budget == NO_OVERRIDE) {
            LOGGER.warn("目录响应预算配置未通过校验，保留最近有效预算");
            return;
        }
        if (budget != responseTimeoutMillis) {
            responseTimeoutMillis = budget;
            LOGGER.info("目录响应预算生效，{} 毫秒", budget);
        }
    }

    /** 动态配置只有一个公开的数值键，不将配置内容合并进 Spring Environment。 */
    static int parseBudget(String content) {
        if (content.length() > MAX_SETTING_LENGTH) {
            return NO_OVERRIDE;
        }
        var matcher = SETTING.matcher(content.strip());
        if (!matcher.matches()) {
            return NO_OVERRIDE;
        }
        int value = Integer.parseInt(matcher.group(1));
        return value >= MIN_RESPONSE_TIMEOUT_MS && value <= MAX_RESPONSE_TIMEOUT_MS ? value : NO_OVERRIDE;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        int budget = responseTimeoutMillis;
        if (route != null && CATALOG_ROUTE.equals(route.getId()) && budget != NO_OVERRIDE) {
            // 复制本请求的路由元数据。已转发的请求和共享的路由缓存继续使用原预算。
            Route configured = Route.async().id(route.getId()).uri(route.getUri()).order(route.getOrder())
                    .asyncPredicate(route.getPredicate()).filters(route.getFilters()).metadata(route.getMetadata())
                    .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, budget).build();
            exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, configured);
        }
        return chain.filter(exchange);
    }
}
