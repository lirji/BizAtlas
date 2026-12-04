package bizatlas.v2.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 同源账号入口只转交当前用户凭证、已知查询或受 CSRF 保护的角色命令。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserAccount.ENABLED, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserAccount.PREFIX)
class BrowserAccount {
    static final String ENABLED = "bizatlas.gateway.web-account-enabled";
    static final String MANAGEMENT_ENABLED = "bizatlas.gateway.web-workspace-readers-enabled";
    static final String MANAGEMENT_SCOPE = "identity.workspace.manage";
    static final String REGISTRATION_SCOPE_ENABLED = "bizatlas.gateway.web-organization-registration-scope-enabled";
    static final String REGISTRATION_SCOPE = "identity.organization.manage";
    static final String PREFIX = "/account";
    static final String WORKSPACES = "/workspaces";
    static final String READERS = "/reference/readers";
    static final String TEAM_ROLES = "/teams/{workspace}/roles";
    static final String REFERENCE_ROLES = "/reference/roles";
    static final String TEAM_MEMBERS = "/teams/{workspace}/members";
    private static final String AUTHORITY = "/api/v2/account";
    private static final String COMMAND = "Idempotency-Key";
    private static final int COMMAND_BODY_LIMIT = 4_096;
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Set<Integer> OUTCOMES = Set.of(200, 400, 401, 403, 404, 409, 429, 503);
    private final BrowserPreview browser;
    private final WebClient authority;

    BrowserAccount(BrowserPreview browser, ObservationRegistry observations,
                   @Value("${bizatlas.gateway.authority-origin}") URI origin) {
        this.browser = browser;
        authority = WebClient.builder().observationRegistry(observations)
                .baseUrl(ReferenceReadRoutes.loopback(origin).toString()).build();
    }

    @GetMapping(WORKSPACES)
    Mono<ResponseEntity<byte[]>> profile(@RequestParam(required = false) String after,
            ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, page(WORKSPACES, after));
    }

    @GetMapping(READERS)
    Mono<ResponseEntity<byte[]>> readers(@RequestParam(required = false) String after,
            ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, page(READERS, after));
    }

    @PutMapping(path = READERS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<byte[]>> setReader(@RequestHeader(COMMAND) String key, @RequestBody byte[] body,
            ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return command(READERS, key, body, exchange, user);
    }

    @GetMapping({TEAM_ROLES, REFERENCE_ROLES})
    Mono<ResponseEntity<byte[]>> teamRoles(@PathVariable(required = false) String workspace, @RequestParam(required = false) String after,
            ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, workspace == null ? page(REFERENCE_ROLES, after) : page(TEAM_ROLES, after, workspace));
    }

    @PutMapping(path = {TEAM_ROLES, REFERENCE_ROLES}, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<byte[]>> setRole(@PathVariable(required = false) String workspace, @RequestHeader(COMMAND) String key,
            @RequestBody byte[] body, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return workspace == null ? command(REFERENCE_ROLES, key, body, exchange, user)
                : command(TEAM_ROLES, key, body, exchange, user, workspace);
    }

    @PutMapping(path = TEAM_MEMBERS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<byte[]>> register(@PathVariable String workspace, @RequestHeader(COMMAND) String key,
            @RequestBody byte[] body, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return command(TEAM_MEMBERS, key, body, exchange, user, workspace);
    }

    private Mono<ResponseEntity<byte[]>> command(String path, String key, byte[] body, ServerWebExchange exchange,
            OAuth2AuthenticationToken user, Object... variables) {
        if (body.length > COMMAND_BODY_LIMIT) return Mono.just(empty(HttpStatus.PAYLOAD_TOO_LARGE));
        return forward(exchange, user, authority.put().uri(AUTHORITY + path, variables).header(COMMAND, key)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body));
    }

    private WebClient.RequestHeadersSpec<?> page(String path, String after, Object... variables) {
        return authority.get().uri(builder -> {
            var target = builder.path(AUTHORITY + path);
            if (after == null) return target.build(variables);
            Object[] parameters = java.util.Arrays.copyOf(variables, variables.length + 1);
            parameters[variables.length] = after;
            return target.queryParam("after", "{after}").build(parameters);
        });
    }

    /** 响应只携带业务 JSON，读取超时后不重放命令。 */
    private Mono<ResponseEntity<byte[]>> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user,
            WebClient.RequestHeadersSpec<?> request) {
        return browser.access(user, exchange)
                .flatMap(token -> request.headers(headers -> headers.setBearerAuth(token)).exchangeToMono(reply -> {
                    var status = reply.statusCode();
                    if (!OUTCOMES.contains(status.value())) return Mono.just(empty(HttpStatus.SERVICE_UNAVAILABLE));
                    var type = reply.headers().contentType();
                    if (type.filter(value -> MediaType.APPLICATION_JSON.isCompatibleWith(value)
                            || MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(value)).isEmpty()) {
                        return Mono.just(empty(status.is2xxSuccessful() ? HttpStatus.SERVICE_UNAVAILABLE : status));
                    }
                    return reply.bodyToMono(byte[].class).map(payload -> ResponseEntity.status(status)
                            .cacheControl(CacheControl.noStore()).contentType(type.orElseThrow()).body(payload))
                            .defaultIfEmpty(empty(status.is2xxSuccessful() ? HttpStatus.SERVICE_UNAVAILABLE : status));
                }).timeout(TIMEOUT))
                .switchIfEmpty(Mono.fromSupplier(() -> empty(HttpStatus.UNAUTHORIZED)))
                .onErrorResume(error -> error instanceof TimeoutException || error instanceof WebClientRequestException
                        || error instanceof DataBufferLimitException, error -> Mono.just(empty(HttpStatus.SERVICE_UNAVAILABLE)));
    }

    private static ResponseEntity<byte[]> empty(HttpStatusCode status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }
}
