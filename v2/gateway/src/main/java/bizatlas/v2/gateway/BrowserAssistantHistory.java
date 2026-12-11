package bizatlas.v2.gateway;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 同源会话只复用固定的助手路由。转发原持有人凭证，续问保留现有网关配额。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserAssistantHistory.ENABLED, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserAssistantHistory.PREFIX)
class BrowserAssistantHistory {
    static final String ENABLED = "BIZATLAS_V2_WEB_ASSISTANT_HISTORY_ENABLED";
    static final String WRITE_ENABLED = "BIZATLAS_V2_WEB_ASSISTANT_HISTORY_WRITE_ENABLED";
    static final String PREFIX = "/assistant/reference";
    static final String SESSIONS = "/sessions";
    static final String SESSION = SESSIONS + "/{sessionId}";
    static final String LABEL = SESSION + "/label";
    static final String MEMORY = SESSION + "/memory";
    static final String PERSONAL_MEMORY = "/memory/personal";
    static final String PERSONAL_MEMORY_DETAIL = PERSONAL_MEMORY + "/{id}";
    static final String PERSONAL_MEMORY_SETTINGS = PERSONAL_MEMORY + "/settings";
    static final String PERSONAL_MEMORY_CANDIDATES = PERSONAL_MEMORY + "/candidates";
    static final String PERSONAL_MEMORY_CANDIDATE = PERSONAL_MEMORY_CANDIDATES + "/{id}";
    static final String ARCHIVE = SESSION + "/archive";
    static final String TURN = SESSION + "/turns/{turnId}";
    static final String STREAM = TURN + "/stream";
    static final String CANCEL = TURN + "/cancel";
    static final String CAPABILITIES = SESSIONS + "/capabilities";
    static final String MODEL_ADMIN = "/model-administration";
    static final String MODEL_ADMIN_SCOPE = "assistant.model.admin";
    static final String MODELS = "/models";
    static final String HEAD = "/releases/head";
    static final Set<String> READ_SCOPES = Set.of("assistant.history.read", "knowledge.membership.read", "knowledge.assistant.history");
    private static final String WRITE_SCOPE = "assistant.history.write";
    private static final Set<String> MODEL_SCOPES = Set.of("assistant.explain", "knowledge.search.read", "knowledge.assistant.context");
    static final Set<String> WRITE_SCOPES = Set.of(WRITE_SCOPE, "assistant.explain", "knowledge.search.read", "knowledge.assistant.context");
    private static final String COMMAND = "Idempotency-Key";
    private static final int BODY_LIMIT = 4096;
    private static final Set<Integer> OUTCOMES = Set.of(200, 204, 400, 401, 403, 404, 409, 413, 415, 422, 429, 503);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(12);
    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(16);
    private static final Duration TURN_TIMEOUT = Duration.ofSeconds(88);
    private final BrowserPreview browser;
    private final WebClient gateway;
    private final boolean writes;

    BrowserAssistantHistory(BrowserPreview browser, ObservationRegistry observations, @Value("${server.port}") int port,
                            @Value("${" + WRITE_ENABLED + ":false}") boolean writes) {
        this.browser = browser;
        this.gateway = WebClient.builder().baseUrl("http://127.0.0.1:" + port).observationRegistry(observations).build();
        this.writes = writes;
    }

    /** 控件能力取部署开关和登录会话的授权，业务服务仍重新判定。 */
    @GetMapping(CAPABILITIES)
    Mono<ResponseEntity<Capabilities>> capabilities(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return browser.access(user, exchange).map(token -> {
            boolean write = writes && hasScope(user, WRITE_SCOPE);
            boolean continuation = write && MODEL_SCOPES.stream().allMatch(scope -> hasScope(user, scope));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Capabilities(write, continuation, hasScope(user, MODEL_ADMIN_SCOPE)));
        }).defaultIfEmpty(ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build());
    }

    @GetMapping(SESSIONS)
    Mono<Void> sessions(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.HISTORY), READ_TIMEOUT);
    }

    @GetMapping(SESSION)
    Mono<Void> session(@PathVariable String sessionId, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.HISTORY_DETAIL, sessionId), READ_TIMEOUT);
    }

    /** 登录后从 Assistant 读取最新模型选择，响应不进入浏览器缓存。 */
    @GetMapping(MODELS)
    Mono<Void> models(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.MODELS), READ_TIMEOUT);
    }

    @GetMapping(MODEL_ADMIN)
    Mono<Void> modelAdministration(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        if (!hasScope(user, MODEL_ADMIN_SCOPE)) return empty(exchange, HttpStatus.FORBIDDEN);
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.MODEL_ADMIN), READ_TIMEOUT);
    }

    @GetMapping(HEAD)
    Mono<Void> head(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.RELEASE_HEAD), READ_TIMEOUT);
    }

    /** 复用现有会话的原持有人凭证读取私有记忆设置。 */
    @GetMapping(MEMORY)
    Mono<Void> memory(@PathVariable String sessionId, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.HISTORY_MEMORY, sessionId), READ_TIMEOUT);
    }

    /** 启停和清除遵循原会话的 CSRF 与写入授权，世代由 Assistant 校验。 */
    @PutMapping(path = MEMORY, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> updateMemory(@PathVariable String sessionId, @RequestBody byte[] body,
                            ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return write(exchange, user, gateway.put().uri(ReferenceReadRoutes.HISTORY_MEMORY, sessionId), body, WRITE_TIMEOUT);
    }

    /** 个人记忆的搜索条件和身份沿当前浏览器会话转发，正文不进入缓存。 */
    @GetMapping(PERSONAL_MEMORY)
    Mono<Void> personalMemory(@RequestParam(defaultValue = "") String q,
                              ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        var request = gateway.get().uri(builder -> builder.path(ReferenceReadRoutes.PERSONAL_MEMORY)
                .queryParam("q", "{q}").build(q));
        return forward(exchange, user, request, READ_TIMEOUT);
    }

    /** 自动开关与待审候选使用同一私有 BFF，不向浏览器返回内部凭据。 */
    @GetMapping(PERSONAL_MEMORY_SETTINGS)
    Mono<Void> personalMemorySettings(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.PERSONAL_MEMORY_SETTINGS), READ_TIMEOUT);
    }

    @GetMapping(PERSONAL_MEMORY_CANDIDATES)
    Mono<Void> personalMemoryCandidates(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, gateway.get().uri(ReferenceReadRoutes.PERSONAL_MEMORY_CANDIDATES), READ_TIMEOUT);
    }

    @PutMapping(path = PERSONAL_MEMORY_SETTINGS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> changePersonalMemorySettings(@RequestBody byte[] body, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return write(exchange, user, gateway.put().uri(ReferenceReadRoutes.PERSONAL_MEMORY_SETTINGS), body, WRITE_TIMEOUT);
    }

    @PutMapping(path = PERSONAL_MEMORY_CANDIDATE, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> reviewPersonalMemory(@PathVariable String id, @RequestBody byte[] body,
                                    ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return write(exchange, user, gateway.put().uri(ReferenceReadRoutes.PERSONAL_MEMORY_CANDIDATE, id), body, WRITE_TIMEOUT);
    }

    /** 个人确认后的正文由 Assistant 按空间账号和预期版本保存。 */
    @PutMapping(path = PERSONAL_MEMORY_DETAIL, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> savePersonalMemory(@PathVariable String id, @RequestBody byte[] body,
                                 ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return write(exchange, user, gateway.put().uri(ReferenceReadRoutes.PERSONAL_MEMORY_DETAIL, id), body, WRITE_TIMEOUT);
    }

    /** 删除同一预期修订可重试。按原调用人的会话权限经网关处理。 */
    @DeleteMapping(PERSONAL_MEMORY_DETAIL)
    Mono<Void> forgetPersonalMemory(@PathVariable String id, @RequestParam long expectedRevision,
                                   ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        if (!writes) return empty(exchange, HttpStatus.NOT_FOUND);
        var request = gateway.delete().uri(builder -> builder.path(ReferenceReadRoutes.PERSONAL_MEMORY_DETAIL)
                .queryParam("expectedRevision", expectedRevision).build(id));
        return forward(exchange, user, request, WRITE_TIMEOUT);
    }

    @PutMapping(path = SESSION, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> create(@PathVariable String sessionId, @RequestBody byte[] body,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return write(exchange, user, gateway.put().uri(ReferenceReadRoutes.HISTORY_DETAIL, sessionId), body, WRITE_TIMEOUT);
    }

    @PutMapping(path = LABEL, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> rename(@PathVariable String sessionId, @RequestHeader(COMMAND) String command, @RequestBody byte[] body,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        var request = gateway.put().uri(ReferenceReadRoutes.HISTORY_LABEL, sessionId).header(COMMAND, command);
        return write(exchange, user, request, body, WRITE_TIMEOUT);
    }

    @PostMapping(ARCHIVE)
    Mono<Void> archive(@PathVariable String sessionId, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        if (!writes) return empty(exchange, HttpStatus.NOT_FOUND);
        return forward(exchange, user, gateway.post().uri(ReferenceReadRoutes.HISTORY_ARCHIVE, sessionId), WRITE_TIMEOUT);
    }

    @PutMapping(path = TURN, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> turn(@PathVariable String sessionId, @PathVariable String turnId, @RequestBody byte[] body,
                    ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return write(exchange, user, gateway.put().uri(ReferenceReadRoutes.HISTORY_TURN, sessionId, turnId), body, TURN_TIMEOUT);
    }

    @PutMapping(path = STREAM, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> stream(@PathVariable String sessionId, @PathVariable String turnId, @RequestBody byte[] body,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        if (!writes) return empty(exchange, HttpStatus.NOT_FOUND);
        if (body.length > BODY_LIMIT) return empty(exchange, HttpStatus.PAYLOAD_TOO_LARGE);
        var request = gateway.put().uri(ReferenceReadRoutes.HISTORY_TURN_STREAM, sessionId, turnId)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM).bodyValue(body);
        return forward(exchange, user, request, TURN_TIMEOUT, true);
    }

    @PostMapping(CANCEL)
    Mono<Void> cancel(@PathVariable String sessionId, @PathVariable String turnId,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        if (!writes) return empty(exchange, HttpStatus.NOT_FOUND);
        return forward(exchange, user, gateway.post().uri(ReferenceReadRoutes.HISTORY_TURN_CANCEL, sessionId, turnId), WRITE_TIMEOUT);
    }

    private Mono<Void> write(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                             WebClient.RequestBodySpec request, byte[] body, Duration budget) {
        if (!writes) return empty(exchange, HttpStatus.NOT_FOUND);
        if (body.length > BODY_LIMIT) return empty(exchange, HttpStatus.PAYLOAD_TOO_LARGE);
        return forward(exchange, user, request.contentType(MediaType.APPLICATION_JSON).bodyValue(body), budget);
    }

    /** 原样返回授权后的会话数据，不重新解释、缓存或自行重试下游写入。 */
    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                               WebClient.RequestHeadersSpec<?> request, Duration budget) {
        return forward(exchange, user, request, budget, false);
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                               WebClient.RequestHeadersSpec<?> request, Duration budget, boolean streaming) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(user, exchange).switchIfEmpty(Mono.defer(() -> empty(exchange, HttpStatus.UNAUTHORIZED).then(Mono.empty())))
                .flatMap(token -> request.headers(headers -> headers.setBearerAuth(token)).exchangeToMono(reply -> {
                    var code = reply.statusCode();
                    var type = reply.headers().contentType();
                    if (!OUTCOMES.contains(code.value())) {
                        return reply.releaseBody().then(Mono.defer(() -> empty(exchange, HttpStatus.SERVICE_UNAVAILABLE)));
                    }
                    response.setStatusCode(code);
                    if (streaming && code.value() == 200 && type.filter(MediaType.TEXT_EVENT_STREAM::isCompatibleWith).isPresent()) {
                        response.getHeaders().setContentType(type.orElseThrow());
                        response.getHeaders().set("X-Accel-Buffering", "no");
                        return response.writeAndFlushWith(reply.body(BodyExtractors.toDataBuffers()).map(Mono::just));
                    }
                    if (type.filter(BrowserAssistantHistory::json).isEmpty()) {
                        if (code.value() == 200) response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                        return reply.releaseBody();
                    }
                    response.getHeaders().setContentType(type.orElseThrow());
                    return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
                }).timeout(budget)).onErrorResume(failure -> !response.isCommitted()
                        && (failure instanceof TimeoutException || failure instanceof WebClientRequestException),
                        failure -> empty(exchange, HttpStatus.SERVICE_UNAVAILABLE));
    }

    private static boolean json(MediaType type) {
        return MediaType.APPLICATION_JSON.isCompatibleWith(type) || MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(type);
    }

    private static boolean hasScope(OAuth2AuthenticationToken user, String scope) {
        return user.getAuthorities().stream().anyMatch(authority -> ("SCOPE_" + scope).equals(authority.getAuthority()));
    }

    private static Mono<Void> empty(ServerWebExchange exchange, HttpStatus status) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        response.setStatusCode(status);
        return response.setComplete();
    }

    record Capabilities(boolean writable, boolean continuation, boolean modelAdministration) {}
}
