package bizatlas.v2.gateway;

import java.net.URI;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
import tools.jackson.databind.JsonNode;

/** 浏览器只通过同源会话打开所持项目。写入保留客户端命令键和期望修订，由规划服务执行授权。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserPreviewSecurity.PLANNING_ENABLED, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserPlanning.PREFIX)
class BrowserPlanning {
    static final String PREFIX = "/planning";
    static final String READ_SCOPE = "planning.read";
    static final String WRITE_SCOPE = "planning.write";
    static final String PROJECTS = "/projects";
    static final String CATALOG = PROJECTS + "/catalog";
    static final String RECOMMENDATIONS = PROJECTS + "/recommendations";
    static final String CHOICES = PROJECTS + "/{key}/choices";
    static final String REVISION = PROJECTS + "/{key}/revisions/{revision}";
    static final String EVIDENCE = REVISION + "/evidence";
    static final String CAPABILITIES = "/capabilities";
    private static final String API = "/api/v2/planning";
    private static final String COMMAND_ID = "Idempotency-Key";
    private static final Set<Integer> STATUSES = Set.of(200, 201, 400, 401, 403, 404, 409, 413, 415, 422, 429, 503);
    private final BrowserPreview browser;
    private final WebClient planning;
    private final boolean writeEnabled;

    BrowserPlanning(BrowserPreview browser, ObservationRegistry observations,
                    @Value("${bizatlas.gateway.planning-origin}") URI origin,
                    @Value("${" + BrowserPreviewSecurity.PLANNING_WRITE_ENABLED + ":false}") boolean writeEnabled) {
        this.browser = browser;
        this.planning = WebClient.builder().observationRegistry(observations)
                .baseUrl(ReferenceReadRoutes.loopback(origin).toString()).build();
        this.writeEnabled = writeEnabled;
    }

    @GetMapping(CAPABILITIES)
    ResponseEntity<Capabilities> capabilities(OAuth2AuthenticationToken user) {
        boolean authorized = user != null && user.getAuthorities().stream()
                .anyMatch(authority -> ("SCOPE_" + WRITE_SCOPE).equals(authority.getAuthority()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Capabilities(writeEnabled && authorized));
    }

    @GetMapping(PROJECTS)
    Mono<Void> projects(@RequestParam(required = false) String workspace, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, uri(planning.get(), PROJECTS, workspace));
    }

    /** 选型目录固定到服务器解析出的空间和发行，不接受浏览器提供的知识明细。 */
    @GetMapping(CATALOG)
    Mono<Void> catalog(@RequestParam(required = false) String workspace, @RequestParam(required = false) Long release,
                       ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        var request = planning.get().uri(builder -> {
            var path = builder.path(API + CATALOG);
            if (workspace != null) path.queryParam("workspace", workspace);
            if (release != null) path.queryParam("release", release);
            return path.build();
        });
        return forward(exchange, user, request);
    }

    /** 简报只转给 Planning，浏览器继续使用同源会话及 CSRF 校验。 */
    @PostMapping(path = RECOMMENDATIONS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> recommend(@RequestParam(required = false) String workspace, @RequestBody JsonNode input,
                         ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, uri(planning.post(), RECOMMENDATIONS, workspace)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(input));
    }

    @GetMapping(REVISION)
    Mono<Void> revision(@PathVariable String key, @PathVariable String revision, @RequestParam(required = false) String workspace,
                        ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, uri(planning.get(), REVISION, workspace, key, revision));
    }

    @GetMapping(EVIDENCE)
    Mono<Void> evidence(@PathVariable String key, @PathVariable String revision, @RequestParam(required = false) String workspace,
                        ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, uri(planning.get(), EVIDENCE, workspace, key, revision));
    }

    @PostMapping(path = PROJECTS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> create(@RequestParam(required = false) String workspace, @RequestHeader(COMMAND_ID) String key,
                      @RequestBody JsonNode input, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        var request = uri(planning.post(), PROJECTS, workspace).contentType(MediaType.APPLICATION_JSON)
                .header(COMMAND_ID, key).bodyValue(input);
        return forward(exchange, user, request);
    }

    @PostMapping(path = CHOICES, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> revise(@PathVariable String key, @RequestParam(required = false) String workspace,
                      @RequestHeader(COMMAND_ID) String requestId, @RequestHeader("If-Match") String revision,
                      @RequestBody JsonNode input, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        var request = uri(planning.post(), CHOICES, workspace, key).contentType(MediaType.APPLICATION_JSON)
                .header(COMMAND_ID, requestId).header("If-Match", revision).bodyValue(input);
        return forward(exchange, user, request);
    }

    private <T extends WebClient.RequestHeadersSpec<T>> T uri(WebClient.UriSpec<T> request, String route,
                                                             String workspace, String... variables) {
        return request.uri(builder -> {
            var path = builder.path(API + route);
            if (workspace == null) return path.build((Object[]) variables);
            var parameters = new Object[variables.length + 1];
            System.arraycopy(variables, 0, parameters, 0, variables.length);
            parameters[variables.length] = workspace;
            return path.queryParam("workspace", "{workspace}").build(parameters);
        });
    }

    /** 保留规划服务的 201、409 和权限错误，禁止缓存项目数据或在代理层重放写入。 */
    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(user, exchange).switchIfEmpty(Mono.defer(() -> {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
        })).flatMap(token -> request.headers(headers -> headers.setBearerAuth(token)).exchangeToMono(reply -> {
            response.setStatusCode(STATUSES.contains(reply.statusCode().value()) ? reply.statusCode() : HttpStatus.SERVICE_UNAVAILABLE);
            var type = reply.headers().contentType();
            if (type.filter(value -> MediaType.APPLICATION_JSON.isCompatibleWith(value)
                    || MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(value)).isPresent()) {
                response.getHeaders().setContentType(type.orElseThrow());
                return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
            }
            return reply.releaseBody();
        }).timeout(Duration.ofSeconds(10))).onErrorResume(
                failure -> !response.isCommitted() && (failure instanceof TimeoutException || failure instanceof WebClientRequestException),
                failure -> {
                    response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                    return response.setComplete();
                });
    }

    record Capabilities(boolean writable) {}
}
