package bizatlas.v2.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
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
import reactor.core.publisher.Mono;

/** 固定代理精确发行的结构化媒体，以当前浏览会话的原始凭据向权威请求。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserPreviewSecurity.READING_ENABLED, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserPublication.PREFIX + "/releases/{sequence}/knowledge/{id}/{version}")
class BrowserPublishedMedia {
    private static final String MEDIA = "/media";
    private static final String ASSET = "/{asset}";
    private static final String AUTHORITY_MEDIA = "/api/v2/knowledge/reference/releases/{sequence}/read/{id}/{version}" + MEDIA;
    private static final Set<Integer> PUBLIC_STATUSES = Set.of(400, 401, 403, 404, 429, 503);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(8);
    private final BrowserPreview browser;
    private final WebClient authority;
    private final WebClient reference;

    BrowserPublishedMedia(BrowserPreview browser, ObservationRegistry observations,
                          @Value("${bizatlas.gateway.authority-origin}") URI origin,
                          @Value("${server.port}") int port) {
        this.browser = browser;
        var client = WebClient.builder().observationRegistry(observations);
        authority = client.clone().baseUrl(ReferenceReadRoutes.loopback(origin).toString()).build();
        reference = client.baseUrl("http://127.0.0.1:" + port).build();
    }

    /** 获得对应发行与版本的正文块及可请求的素材许可。 */
    @GetMapping(MEDIA)
    Mono<Void> media(@PathVariable String sequence, @PathVariable String id, @PathVariable String version,
                     @RequestParam(required = false) String purpose,
                     ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authorityRequest(AUTHORITY_MEDIA, purpose, sequence, id, version), MediaType.APPLICATION_JSON);
    }

    /** 插图下载和预览均由权威再次判断精确成员和撤回状态。 */
    @GetMapping(MEDIA + ASSET)
    Mono<Void> image(@PathVariable String sequence, @PathVariable String id, @PathVariable String version,
                     @PathVariable String asset, @RequestParam(required = false) String purpose,
                     ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, authorityRequest(AUTHORITY_MEDIA + ASSET, purpose, sequence, id, version, asset), MediaType.IMAGE_PNG);
    }

    /** 既有研究插图仍由参考资源服务验证用途、对象摘要、精确版本及访问授权。 */
    @GetMapping("/illustrations" + ASSET)
    Mono<Void> illustration(@PathVariable String sequence, @PathVariable String id, @PathVariable String version,
                            @PathVariable String asset, ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return forward(exchange, user, reference.get().uri(ReferenceReadRoutes.IMAGE, sequence, id, version, asset), MediaType.IMAGE_PNG);
    }

    private WebClient.RequestHeadersSpec<?> authorityRequest(String path, String purpose, Object... reference) {
        if (purpose == null) return authority.get().uri(path, reference);
        var values = Arrays.copyOf(reference, reference.length + 1);
        values[reference.length] = purpose;
        return authority.get().uri(uri -> uri.path(path).queryParam("purpose", "{purpose}").build(values));
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                               WebClient.RequestHeadersSpec<?> request, MediaType expected) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(user, exchange)
                .switchIfEmpty(Mono.defer(() -> empty(response, HttpStatus.UNAUTHORIZED)))
                .flatMap(token -> request.headers(headers -> headers.setBearerAuth(token)).exchangeToMono(reply -> {
                    int status = reply.statusCode().value();
                    if (status == 200 && reply.headers().contentType().filter(expected::isCompatibleWith).isPresent()) {
                        response.setStatusCode(HttpStatus.OK);
                        response.getHeaders().setContentType(expected);
                        return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
                    }
                    var outcome = PUBLIC_STATUSES.contains(status) ? HttpStatus.valueOf(status) : HttpStatus.SERVICE_UNAVAILABLE;
                    return reply.releaseBody().then(Mono.defer(() -> empty(response, outcome)));
                })).timeout(READ_TIMEOUT).onErrorResume(
                        failure -> !response.isCommitted() && (failure instanceof TimeoutException || failure instanceof WebClientRequestException),
                        failure -> empty(response, HttpStatus.SERVICE_UNAVAILABLE));
    }

    private static <T> Mono<T> empty(ServerHttpResponse response, HttpStatus status) {
        response.setStatusCode(status);
        return response.setComplete().then(Mono.empty());
    }
}
