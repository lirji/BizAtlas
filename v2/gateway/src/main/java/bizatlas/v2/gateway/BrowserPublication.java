package bizatlas.v2.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriBuilder;
import reactor.core.publisher.Mono;

/** 固定代理地图、详情和参考检索，转交当前浏览器主体的 OIDC 凭据。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserPreviewSecurity.READING_ENABLED, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserPublication.PREFIX)
class BrowserPublication {
    static final String PREFIX = "/reading";
    private static final String ROOT = "/api/v2/knowledge/reference/releases";
    private static final String BROWSER_DETAIL = "/releases/{sequence}/knowledge/{id}/{version}";
    private static final String AUTHORITY_DETAIL = ROOT + "/{sequence}/read/{id}/{version}";
    private static final Set<Integer> PUBLIC_STATUSES = Set.of(400, 401, 403, 404, 409, 429, 503);
    private static final List<String> SEARCH_DIMENSIONS = List.of("domain", "industry", "terminal", "role", "mode", "type", "evidence", "source");
    private final BrowserPreview browser;
    private final WebClient authority;
    private final WebClient reference;

    BrowserPublication(BrowserPreview browser, ObservationRegistry observations,
                       @Value("${bizatlas.gateway.authority-origin}") URI origin,
                       @Value("${server.port}") int port) {
        this.browser = browser;
        authority = WebClient.builder().observationRegistry(observations)
                .baseUrl(ReferenceReadRoutes.loopback(origin).toString()).build();
        reference = WebClient.builder().observationRegistry(observations).baseUrl("http://127.0.0.1:" + port).build();
    }

    @GetMapping("/releases/{sequence}/domains/{code}")
    Mono<Void> domain(@PathVariable String sequence, @PathVariable String code,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authority.get().uri(ROOT + "/{sequence}/domains/{code}", sequence, code));
    }

    @GetMapping("/maps/{topic}")
    Mono<Void> map(@PathVariable String topic, @RequestParam(required = false) String release,
                   @RequestParam(defaultValue = "false") boolean flowOptions,
                   ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authority.get().uri(builder -> {
            var path = builder.path(ROOT + "/maps/{topic}");
            if (release != null) path.queryParam("release", "{release}");
            if (flowOptions) path.queryParam("flowOptions", true);
            return release == null ? path.build(topic) : path.build(topic, release);
        }));
    }

    /** 方案目录只转发选定的探索发行，使用知识阅读的会话和权威校验。 */
    @GetMapping("/maps/industry-solutions")
    Mono<Void> industrySolutions(@RequestParam(required = false) String release,
                                 ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authorityGet(builder -> {
            var path = builder.path(ROOT + "/maps/industry-solutions");
            return release == null ? path.build() : path.queryParam("release", "{release}").build(release);
        }));
    }

    @GetMapping("/releases/{sequence}/maps/{topic}/modules/{module}/dependencies")
    Mono<Void> moduleDependencies(@PathVariable String sequence, @PathVariable String topic, @PathVariable String module,
                                  ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authority.get()
                .uri(ROOT + "/{sequence}/maps/{topic}/modules/{module}/dependencies", sequence, topic, module));
    }

    /** 与持证客户端共用检索的权限、配额及权威复核，浏览器仅接收精确引用。 */
    @GetMapping("/releases/{sequence}/search")
    Mono<Void> search(@PathVariable String sequence, @RequestParam String q,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, reference.get().uri(builder -> builder.path(ReferenceReadRoutes.KNOWLEDGE_SEARCH)
                .queryParam("q", "{q}").queryParam("limit", 25).build(sequence, q)));
    }

    /** 专题、精确发行和续页由同一个受限检索读取，继续复用搜索权限及配额。 */
    @GetMapping("/releases/{sequence}/search-page")
    Mono<Void> searchPage(@PathVariable String sequence, @RequestParam(defaultValue = "") String q,
                          @RequestParam(required = false) String topic, @RequestParam(required = false) String cursor,
                          @RequestParam(required = false) String view,
                          ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, reference.get().uri(builder -> {
            var path = builder.path(ReferenceReadRoutes.KNOWLEDGE_SEARCH_PAGE).queryParam("q", "{q}")
                    .queryParamIfPresent("topic", java.util.Optional.ofNullable(topic))
                    .queryParamIfPresent("cursor", java.util.Optional.ofNullable(cursor))
                    .queryParamIfPresent("view", java.util.Optional.ofNullable(view));
            var query = exchange.getRequest().getQueryParams();
            for (var dimension : SEARCH_DIMENSIONS) {
                if (query.containsKey(dimension)) path.queryParam(dimension, query.get(dimension));
            }
            return path.build(sequence, q);
        }));
    }

    /** 从同一精确发行读取已授权的术语和当前可读的知识引用。 */
    @GetMapping("/releases/{sequence}/terms")
    Mono<Void> terms(@PathVariable String sequence, @RequestParam(required = false) String q,
                     @RequestParam(defaultValue = "false") boolean mentions,
                     ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authorityGet(builder -> {
            var path = builder.path(ROOT + "/{sequence}/terms");
            if (mentions) path.queryParam("mentions", true);
            return q == null ? path.build(sequence) : path.queryParam("q", "{q}").build(sequence, q);
        }));
    }

    @GetMapping("/releases/{sequence}/terms/{code}")
    Mono<Void> term(@PathVariable String sequence, @PathVariable String code,
                    ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authority.get().uri(ROOT + "/{sequence}/terms/{code}", sequence, code));
    }

    @GetMapping(BROWSER_DETAIL)
    Mono<Void> detail(@PathVariable String sequence, @PathVariable String id, @PathVariable String version,
                      @RequestParam(required = false) String purpose, @RequestParam(required = false) String representation,
                      ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authorityGet(builder -> builder.path(AUTHORITY_DETAIL)
                .queryParamIfPresent("purpose", java.util.Optional.ofNullable(purpose))
                .queryParamIfPresent("representation", java.util.Optional.ofNullable(representation))
                .build(sequence, id, version)));
    }

    /** 保留缺省链接的用途，交由权威解析发行和版本。 */
    @GetMapping("/current/{id}")
    Mono<Void> current(@PathVariable String id, @RequestParam(required = false) String release,
                       @RequestParam(required = false) String purpose, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authorityGet(builder -> builder.path(ROOT + "/current/{id}")
                .queryParamIfPresent("release", java.util.Optional.ofNullable(release))
                .queryParamIfPresent("purpose", java.util.Optional.ofNullable(purpose)).build(id)));
    }

    @GetMapping(BROWSER_DETAIL + "/diff")
    Mono<Void> compare(@PathVariable String sequence, @PathVariable String id, @PathVariable String version,
                       @RequestParam String baseRelease, @RequestParam String baseVersion,
                       @RequestParam(required = false) String purpose,
                       ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authority.get().uri(builder -> builder.path(AUTHORITY_DETAIL + "/diff")
                .queryParam("baseRelease", "{baseRelease}").queryParam("baseVersion", "{baseVersion}")
                .queryParamIfPresent("purpose", java.util.Optional.ofNullable(purpose))
                .build(sequence, id, version, baseRelease, baseVersion)));
    }

    /** 同源目录复用同一个已配置的权威客户端。 */
    WebClient.RequestHeadersSpec<?> authorityGet(Function<UriBuilder, URI> uri) {
        return authority.get().uri(uri);
    }

    /** 只转交成功的 JSON，保持读取失败的公开状态及禁止存储策略。 */
    Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(user, exchange).switchIfEmpty(Mono.defer(() -> {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
        })).flatMap(token -> request.headers(headers -> headers.setBearerAuth(token)).exchangeToMono(reply -> {
            int status = reply.statusCode().value();
            var media = reply.headers().contentType();
            if (status == 200 && media.filter(MediaType.APPLICATION_JSON::isCompatibleWith).isPresent()) {
                response.setStatusCode(HttpStatus.OK);
                response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
            }
            response.setStatusCode(PUBLIC_STATUSES.contains(status) ? reply.statusCode() : HttpStatus.SERVICE_UNAVAILABLE);
            return reply.releaseBody();
        }).timeout(Duration.ofSeconds(8))).onErrorResume(
                failure -> !response.isCommitted() && (failure instanceof TimeoutException || failure instanceof WebClientRequestException),
                failure -> {
                    response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                    return response.setComplete();
                });
    }
}
