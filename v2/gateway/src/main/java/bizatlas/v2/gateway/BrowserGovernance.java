package bizatlas.v2.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 仅为知识管理页面接出固定的生产与治理契约，领域服务仍以原调用者授权执行。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserPreviewSecurity.GOVERNANCE_ENABLED, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserGovernance.PREFIX)
class BrowserGovernance {
    static final String PREFIX = "/governance";
    static final Set<String> SCOPES = Set.of("production.draft.read", "production.draft.write",
            "knowledge.review.read", "knowledge.review.submit", "knowledge.review.decide",
            "knowledge.review.release", "knowledge.review.withdraw");
    private static final String DRAFTS = "/drafts";
    private static final String DRAFT = DRAFTS + "/{draftId}";
    private static final String REVIEWS = "/reviews";
    private static final String REVIEW = REVIEWS + "/{reviewId}";
    private static final String IMAGE = "/images/{asset}";
    private static final String PRODUCTION = "/api/v2/production";
    private static final String AUTHORITY = "/api/v2/knowledge/reference/governance";
    private static final String REFERENCE = "?workspace=reference";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final int BODY_LIMIT = 4 * 1024 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final Set<Integer> OUTCOMES = Set.of(400, 401, 403, 404, 409, 413, 415, 422, 429, 503);
    private final BrowserPreview browser;
    private final WebClient production;
    private final WebClient authority;

    BrowserGovernance(BrowserPreview browser, ObservationRegistry observations,
                      @Value("${bizatlas.gateway.production-origin}") URI production,
                      @Value("${bizatlas.gateway.authority-origin}") URI authority) {
        this.browser = browser;
        var client = WebClient.builder().observationRegistry(observations);
        this.production = client.clone().baseUrl(ReferenceReadRoutes.loopback(production).toString()).build();
        this.authority = client.baseUrl(ReferenceReadRoutes.loopback(authority).toString()).build();
    }

    @GetMapping("/draft-catalog")
    Mono<Void> catalog(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return read(exchange, user, production, PRODUCTION + "/draft-catalog" + REFERENCE);
    }

    @GetMapping(DRAFTS)
    Mono<Void> drafts(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return read(exchange, user, production, PRODUCTION + DRAFTS + REFERENCE);
    }

    @GetMapping(DRAFT)
    Mono<Void> draft(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId) {
        return read(exchange, user, production, PRODUCTION + DRAFT + REFERENCE, draftId);
    }

    @GetMapping(DRAFT + IMAGE)
    Mono<Void> draftImage(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId,
                          @PathVariable String asset) {
        return read(exchange, user, production, PRODUCTION + DRAFT + IMAGE + REFERENCE, draftId, asset);
    }

    /** 转发内置上传表单，仅保留解析 multipart 所需的媒体类型。 */
    @PutMapping(path = DRAFT + IMAGE, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Mono<Void> upload(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId,
                      @PathVariable String asset) {
        return write(exchange, user, production, HttpMethod.PUT, PRODUCTION + DRAFT + IMAGE + REFERENCE, null, draftId, asset);
    }

    @PutMapping(path = DRAFT, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> save(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId) {
        return write(exchange, user, production, HttpMethod.PUT, PRODUCTION + DRAFT + REFERENCE, null, draftId);
    }

    @PostMapping(path = DRAFT + REVIEWS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> submit(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId,
                      @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return write(exchange, user, authority, HttpMethod.POST, AUTHORITY + DRAFT + REVIEWS, key, draftId);
    }

    @GetMapping(DRAFT + REVIEWS)
    Mono<Void> history(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId) {
        return read(exchange, user, authority, AUTHORITY + DRAFT + REVIEWS, draftId);
    }

    @GetMapping(REVIEWS)
    Mono<Void> reviews(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return read(exchange, user, authority, AUTHORITY + REVIEWS);
    }

    @GetMapping(REVIEW)
    Mono<Void> review(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId) {
        return read(exchange, user, authority, AUTHORITY + REVIEW, reviewId);
    }

    @GetMapping(REVIEW + IMAGE)
    Mono<Void> reviewImage(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId,
                           @PathVariable String asset) {
        return read(exchange, user, authority, AUTHORITY + REVIEW + IMAGE, reviewId, asset);
    }

    /** 只有服务端声明的三种治理动作允许携带原命令键转发。 */
    @PostMapping(path = REVIEW + "/{action:decision|release|withdraw}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> act(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId,
                   @PathVariable String action, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return write(exchange, user, authority, HttpMethod.POST, AUTHORITY + REVIEW + "/{action}", key, reviewId, action);
    }

    private Mono<Void> read(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient upstream,
                            String path, Object... variables) {
        return forward(exchange, user, upstream.get().uri(path, variables), null, null);
    }

    /** 缓冲量按编辑器协议限制，服务端不自动重放写请求。 */
    private Mono<Void> write(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient upstream,
                             HttpMethod method, String path, String key, Object... variables) {
        var request = upstream.method(method).uri(path, variables)
                .contentType(exchange.getRequest().getHeaders().getContentType());
        return forward(exchange, user, request, key, exchange.getRequest().getBody())
                .onErrorResume(DataBufferLimitException.class, failure -> empty(exchange.getResponse(), HttpStatus.PAYLOAD_TOO_LARGE));
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request,
                               String key, Flux<DataBuffer> input) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(user, exchange).switchIfEmpty(Mono.defer(() -> {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
        })).flatMap(token -> {
            request.headers(headers -> {
                headers.setBearerAuth(token);
                if (key != null) headers.set(IDEMPOTENCY_KEY, key);
            });
            if (input == null) {
                return relay(request, response);
            }
            return DataBufferUtils.join(input, BODY_LIMIT).map(buffer -> {
                try {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    return bytes;
                } finally {
                    DataBufferUtils.release(buffer);
                }
            }).defaultIfEmpty(new byte[0]).flatMap(body ->
                    relay(((WebClient.RequestBodySpec) request).bodyValue(body), response));
        }).onErrorResume(failure -> !response.isCommitted()
                        && (failure instanceof TimeoutException || failure instanceof WebClientRequestException),
                failure -> empty(response, HttpStatus.SERVICE_UNAVAILABLE));
    }

    /** 接入层只透传成功的 JSON 或原图，业务服务的内部错误正文留在服务端。 */
    private Mono<Void> relay(WebClient.RequestHeadersSpec<?> request, ServerHttpResponse response) {
        return request.exchangeToMono(reply -> {
            if (!reply.statusCode().is2xxSuccessful()) {
                return reply.releaseBody().then(Mono.defer(() -> empty(response, OUTCOMES.contains(reply.statusCode().value())
                        ? HttpStatus.valueOf(reply.statusCode().value()) : HttpStatus.SERVICE_UNAVAILABLE)));
            }
            return success(reply, response);
        }).timeout(REQUEST_TIMEOUT);
    }

    private Mono<Void> success(ClientResponse reply, ServerHttpResponse response) {
        var type = reply.headers().contentType().orElse(MediaType.APPLICATION_OCTET_STREAM);
        if (!MediaType.APPLICATION_JSON.isCompatibleWith(type) && !MediaType.IMAGE_PNG.isCompatibleWith(type)) {
            return reply.releaseBody().then(Mono.defer(() -> empty(response, HttpStatus.SERVICE_UNAVAILABLE)));
        }
        response.setStatusCode(reply.statusCode());
        response.getHeaders().setContentType(type);
        return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
    }

    private static Mono<Void> empty(ServerHttpResponse response, HttpStatus status) {
        response.setStatusCode(status);
        return response.setComplete();
    }
}
