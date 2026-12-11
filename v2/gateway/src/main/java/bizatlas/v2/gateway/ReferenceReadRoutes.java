package bizatlas.v2.gateway;

import bizatlas.contract.error.AssistantHttpErrorCode;

import bizatlas.contract.error.ValidationException;

import java.net.URI;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.filter.ratelimit.Bucket4jRateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.GatewayFilterSpec;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

/** 参考入口只开放明确的路由及方法，内部权威校验仍在下游。 */
@Configuration(proxyBeanMethods = false)
@Profile({"local-static", "nacos"})
@ConditionalOnProperty(name = "bizatlas.gateway.reference-routes-enabled", havingValue = "true")
@EnableConfigurationProperties(ReferenceQuotaSettings.class)
class ReferenceReadRoutes {
    static final String SEARCH = "/api/v2/search/reference/releases/{sequence}/modules";
    static final String KNOWLEDGE_SEARCH = "/api/v2/search/reference/releases/{sequence}/knowledge";
    static final String KNOWLEDGE_SEARCH_PAGE = "/api/v2/search/reference/releases/{sequence}/knowledge-page";
    static final String GRAPH = "/api/v2/graph/reference/releases/{sequence}/path";
    static final String RELEASE_HEAD = "/api/v2/knowledge/reference/releases/head";
    static final String IMAGE = "/api/v2/resources/reference/releases/{sequence}/knowledge/{id}/{version}/images/{asset}";
    static final String EXPLANATION = "/api/v2/assistant/reference/graph-explanations";
    static final String CALCULATE = "/api/v2/assistant/reference/releases/{sequence}/calculations/{id}/{version}";
    static final String MODEL_ADMIN = "/api/v2/assistant/reference/model-administration";
    static final String TEAM_MEMORY = "/api/v2/assistant/reference/memory/teams/{workspace}/shares";
    static final String TEAM_MEMORY_DETAIL = TEAM_MEMORY + "/{id}";
    static final String MODELS = "/api/v2/assistant/reference/models";
    static final String ANSWER = "/api/v2/assistant/reference/releases/{sequence}/answers";
    static final String ANSWER_STREAM = ANSWER + "/stream";
    static final String ANSWER_TOOLS = ANSWER + "/tools";
    static final String HISTORY = "/api/v2/assistant/reference/sessions";
    static final String HISTORY_DETAIL = HISTORY + "/{sessionId}";
    static final String HISTORY_LABEL = HISTORY_DETAIL + "/label";
    static final String HISTORY_MEMORY = HISTORY_DETAIL + "/memory";
    static final String PERSONAL_MEMORY = "/api/v2/assistant/reference/memory/personal";
    static final String PERSONAL_MEMORY_DETAIL = PERSONAL_MEMORY + "/{id}";
    static final String PERSONAL_MEMORY_SETTINGS = PERSONAL_MEMORY + "/settings";
    static final String PERSONAL_MEMORY_CANDIDATES = PERSONAL_MEMORY + "/candidates";
    static final String PERSONAL_MEMORY_CANDIDATE = PERSONAL_MEMORY_CANDIDATES + "/{id}";
    static final String HISTORY_ARCHIVE = HISTORY_DETAIL + "/archive";
    static final String HISTORY_TURN = HISTORY_DETAIL + "/turns/{turnId}";
    static final String HISTORY_TURN_STREAM = HISTORY_TURN + "/stream";
    static final String HISTORY_TURN_CANCEL = HISTORY_TURN + "/cancel";
    private static final String ASSISTANT_TASK_ROOT = "/api/v2/assistant/reference/tasks";
    static final String ASSISTANT_TASK_CAPABILITIES = ASSISTANT_TASK_ROOT + "/capabilities";
    static final String ASSISTANT_TASK = ASSISTANT_TASK_ROOT + "/{taskId}";
    static final String ASSISTANT_TASK_CANCEL = ASSISTANT_TASK + "/commands/cancel";
    static final String ASSISTANT_TASK_COMMAND = ASSISTANT_TASK + "/commands/{action}";
    private static final int TASK_TIMEOUT_MS = 32_000;
    private static final int EXPLANATION_TIMEOUT_MS = 70_000;
    private static final int CALCULATION_TIMEOUT_MS = 10_000;
    private static final int KNOWLEDGE_SEARCH_TIMEOUT_MS = 10_000;
    private static final int SESSION_WRITE_TIMEOUT_MS = 15_000;
    private static final String FAILURE = "/internal/reference-unavailable";
    private static final String ASSISTANT_FAILURE = "/internal/assistant-unavailable";
    private static final String FALLBACK = "forward:" + FAILURE;
    private static final Set<String> DEPENDENCY_FAILURES = Set.of("500", "502", "503", "504");
    private final ReferenceQuotaSettings quotas;
    private final KeyResolver searchSubject;
    private final KeyResolver modelSubject;

    ReferenceReadRoutes(ReferenceQuotaSettings quotas, KeyResolver catalogSubjectKeyResolver) {
        this.quotas = quotas;
        searchSubject = exchange -> catalogSubjectKeyResolver.resolve(exchange).map(key -> key + ":reference-search");
        modelSubject = exchange -> catalogSubjectKeyResolver.resolve(exchange).map(key -> key + ":reference-model");
    }

    /** 三个上游各自熔断，任何一个失败时旁路仍能正常读取。 */
    @Bean
    RouteLocator referenceReads(RouteLocatorBuilder routes,
                                Environment environment,
                                @Value("${bizatlas.gateway.search-origin}") URI search,
                                @Value("${bizatlas.gateway.graph-origin}") URI graph,
                                @Value("${bizatlas.gateway.resource-origin}") URI resource,
                                @Value("${bizatlas.gateway.authority-origin}") URI authority) {
        return routes.routes()
                .route("reference-search", route -> route.path(SEARCH).and().method(HttpMethod.GET)
                        .filters(filters -> protect(filters, "reference-search", FALLBACK))
                        .uri(upstream(environment, "bizatlas-v2-search", search)))
                .route("reference-knowledge-search", route -> route.path(KNOWLEDGE_SEARCH, KNOWLEDGE_SEARCH_PAGE).and().method(HttpMethod.GET)
                        .filters(filters -> limit(protect(filters, "reference-knowledge-search", FALLBACK), quotas.search(), searchSubject))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, KNOWLEDGE_SEARCH_TIMEOUT_MS)
                        .uri(upstream(environment, "bizatlas-v2-search", search)))
                .route("reference-graph", route -> route.path(GRAPH).and().method(HttpMethod.GET)
                        .filters(filters -> protect(filters, "reference-graph", FALLBACK))
                        .uri(upstream(environment, "bizatlas-v2-graph", graph)))
                .route("reference-resource", route -> route.path(IMAGE).and().method(HttpMethod.GET)
                        .filters(filters -> protect(filters, "reference-resource", FALLBACK))
                        .uri(upstream(environment, "bizatlas-v2-resource", resource)))
                .route("reference-release-head", route -> route.path(RELEASE_HEAD).and().method(HttpMethod.GET)
                        .filters(filters -> protect(filters, "reference-release-head", FALLBACK))
                        .uri(loopback(authority)))
                .build();
    }

    /** 模型等待有单独预算，常规读路由仍沿用较短的超时。 */
    @Bean
    @ConditionalOnProperty(name = "bizatlas.gateway.assistant-route-enabled", havingValue = "true")
    RouteLocator assistantExplanation(RouteLocatorBuilder routes,
                                      Environment environment,
                                      @Value("${bizatlas.gateway.assistant-origin}") URI assistant) {
        URI origin = upstream(environment, "bizatlas-v2-assistant", assistant);
        return routes.routes()
                .route("assistant-graph-explanation", route -> route.path(EXPLANATION).and().method(HttpMethod.POST)
                        .filters(filters -> protectModel(filters, "assistant-graph-explanation"))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, EXPLANATION_TIMEOUT_MS).uri(origin))
                .route("assistant-calculation", route -> route.path(CALCULATE).and().method(HttpMethod.POST)
                        .filters(filters -> protect(filters, "assistant-calculation", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, CALCULATION_TIMEOUT_MS).uri(origin))
                .route("assistant-team-memory-read", route -> route.path(TEAM_MEMORY).and().method(HttpMethod.GET)
                        .filters(filters -> protect(filters, "assistant-team-memory-read", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, SESSION_WRITE_TIMEOUT_MS).uri(origin))
                .route("assistant-team-memory-write", route -> route.path(TEAM_MEMORY_DETAIL).and().method(HttpMethod.PUT, HttpMethod.DELETE)
                        .filters(filters -> protect(filters, "assistant-team-memory-write", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, SESSION_WRITE_TIMEOUT_MS).uri(origin))
                .route("assistant-reference-answer", route -> route.path(ANSWER, ANSWER_STREAM, ANSWER_TOOLS).and().method(HttpMethod.POST)
                        .filters(filters -> protectModel(filters, "assistant-reference-answer"))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, EXPLANATION_TIMEOUT_MS).uri(origin))
                .route("assistant-reference-history", route -> route.path(HISTORY, HISTORY_DETAIL, HISTORY_MEMORY, PERSONAL_MEMORY,
                                PERSONAL_MEMORY_SETTINGS, PERSONAL_MEMORY_CANDIDATES, MODELS, MODEL_ADMIN).and().method(HttpMethod.GET)
                        .filters(filters -> protect(filters, "assistant-reference-history", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, 10_000).uri(origin))
                .route("assistant-reference-session-create", route -> route.path(HISTORY_DETAIL, HISTORY_LABEL, HISTORY_MEMORY, PERSONAL_MEMORY_DETAIL,
                                PERSONAL_MEMORY_SETTINGS, PERSONAL_MEMORY_CANDIDATE).and().method(HttpMethod.PUT)
                        .filters(filters -> protect(filters, "assistant-reference-session-create", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, SESSION_WRITE_TIMEOUT_MS).uri(origin))
                .route("assistant-reference-session-archive", route -> route.path(HISTORY_ARCHIVE).and().method(HttpMethod.POST)
                        .filters(filters -> protect(filters, "assistant-reference-session-archive", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, SESSION_WRITE_TIMEOUT_MS).uri(origin))
                .route("assistant-reference-turn", route -> route.path(HISTORY_TURN, HISTORY_TURN_STREAM).and().method(HttpMethod.PUT)
                        .filters(filters -> protectModel(filters, "assistant-reference-turn"))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, EXPLANATION_TIMEOUT_MS).uri(origin))
                .route("assistant-reference-personal-memory-delete", route -> route.path(PERSONAL_MEMORY_DETAIL).and().method(HttpMethod.DELETE)
                        .filters(filters -> protect(filters, "assistant-reference-personal-memory-delete", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, SESSION_WRITE_TIMEOUT_MS).uri(origin))
                .route("assistant-reference-turn-cancel", route -> route.path(HISTORY_TURN_CANCEL).and().method(HttpMethod.POST)
                        .filters(filters -> protect(filters, "assistant-reference-turn-cancel", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, SESSION_WRITE_TIMEOUT_MS).uri(origin))
                .build();
    }

    /** 任务仅透传当前调用者，开关默认关闭并独立于既有问答和历史。 */
    @Bean
    @ConditionalOnProperty(prefix = "bizatlas.gateway", name = {"assistant-route-enabled", "assistant-task-route-enabled"}, havingValue = "true")
    RouteLocator assistantTasks(RouteLocatorBuilder routes, Environment environment,
                                @Value("${bizatlas.gateway.assistant-origin}") URI assistant) {
        return routes.routes()
                .route("assistant-reference-task", route -> route.path(ASSISTANT_TASK).and().method(HttpMethod.GET, HttpMethod.PUT)
                        .filters(filters -> protect(filters, "assistant-reference-task", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, TASK_TIMEOUT_MS)
                        .uri(upstream(environment, "bizatlas-v2-assistant", assistant)))
                .route("assistant-reference-task-command", route -> route.path(ASSISTANT_TASK_COMMAND).and().method(HttpMethod.POST)
                        .filters(filters -> protect(filters, "assistant-reference-task-command", "forward:" + ASSISTANT_FAILURE))
                        .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, TASK_TIMEOUT_MS)
                        .uri(upstream(environment, "bizatlas-v2-assistant", assistant)))
                .build();
    }

    /** 失联后提供稳定的无内容错误回执，方便前端决定是否重试。 */
    @Bean
    RouterFunction<ServerResponse> referenceFallback() {
        return RouterFunctions.route().GET(FAILURE, request -> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                .bodyValue(Map.of("code", GatewayErrorCode.REFERENCE_UNAVAILABLE.code())))
                .GET(ASSISTANT_FAILURE, request -> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .bodyValue(Map.of("code", AssistantHttpErrorCode.UNAVAILABLE.code())))
                .PUT(ASSISTANT_FAILURE, request -> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .bodyValue(Map.of("code", AssistantHttpErrorCode.UNAVAILABLE.code())))
                .DELETE(ASSISTANT_FAILURE, request -> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .bodyValue(Map.of("code", AssistantHttpErrorCode.UNAVAILABLE.code())))
                .POST(ASSISTANT_FAILURE, request -> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .bodyValue(Map.of("code", AssistantHttpErrorCode.UNAVAILABLE.code())))
                .build();
    }

    private static GatewayFilterSpec protect(GatewayFilterSpec filters, String name, String fallback) {
        // Java 路由自行清除非权威身份请求头，保留 JWT 让下游再次验证。
        return filters.removeRequestHeader("X-User").removeRequestHeader("X-Workspace").removeRequestHeader("X-Tenant")
                .circuitBreaker(config -> config.setName(name).setFallbackUri(fallback).setStatusCodes(DEPENDENCY_FAILURES));
    }

    private GatewayFilterSpec protectModel(GatewayFilterSpec filters, String route) {
        // 同一主体经问答、流式、图谱解释和追问入口产生的模型负载共用一个桶。
        return limit(protect(filters, route, "forward:" + ASSISTANT_FAILURE), quotas.model(), modelSubject);
    }

    private static GatewayFilterSpec limit(GatewayFilterSpec filters, ReferenceQuotaSettings.Budget budget, KeyResolver subject) {
        return filters.requestRateLimiter()
                .rateLimiter(Bucket4jRateLimiter.class, config -> config.setCapacity(budget.burst())
                        .setRefillTokens(budget.refill()).setRefillPeriod(budget.period()))
                .configure(config -> config.setKeyResolver(subject));
    }

    private static URI upstream(Environment environment, String service, URI origin) {
        if (environment.matchesProfiles("nacos")) {
            return URI.create("lb://" + service);
        }
        return loopback(origin);
    }

    static URI loopback(URI origin) {
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1024
                || origin.getPort() > 65535 || origin.getUserInfo() != null || !origin.getPath().isEmpty()
                || origin.getQuery() != null || origin.getFragment() != null) {
            throw new ValidationException(GatewayErrorCode.ROUTE_ENDPOINT_INVALID);
        }
        return origin;
    }
}
