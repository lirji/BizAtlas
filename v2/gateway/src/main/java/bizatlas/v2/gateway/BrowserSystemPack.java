package bizatlas.v2.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriBuilder;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/** 浏览器同源知识包端点只转发当前 OIDC 会话和经过 CSRF 验证的 JSON 选择。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserPreviewSecurity.READING_ENABLED, havingValue = "true")
class BrowserSystemPack {
    private static final String AUTHORITY_ROOT = "/api/v2/knowledge/reference";
    private static final String SUFFIX = "/releases/{sequence}/maps/{topic}/system-pack";
    private static final String ATTACHMENT_SUFFIX = "/releases/{sequence}/system-pack/knowledge/{id}/{version}/images/{asset}";
    static final String PATH = BrowserPreviewSecurity.ROOT + BrowserPublication.PREFIX + SUFFIX;
    private static final String ATTACHMENT = BrowserPreviewSecurity.ROOT + BrowserPublication.PREFIX + ATTACHMENT_SUFFIX;
    private static final Set<Integer> OUTCOMES = Set.of(400, 401, 403, 404, 409, 429, 503);
    private static final MediaType MARKDOWN = new MediaType("text", "markdown");
    private final BrowserPreview browser;
    private final WebClient authority;

    BrowserSystemPack(BrowserPreview browser, ObservationRegistry observations,
                      @Value("${bizatlas.gateway.authority-origin}") URI origin) {
        this.browser = browser;
        this.authority = WebClient.builder().observationRegistry(observations)
                .baseUrl(ReferenceReadRoutes.loopback(origin).toString()).build();
    }

    @GetMapping(PATH)
    Mono<Void> available(@PathVariable String sequence, @PathVariable String topic, @RequestParam String module,
                         @RequestParam String purpose, @RequestParam(required = false) String workspace,
                         ServerWebExchange exchange, OAuth2AuthenticationToken caller) {
        return forward(exchange, caller, authority.get().uri(builder -> pack(builder, sequence, topic, module, purpose, workspace)), false);
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> export(@PathVariable String sequence, @PathVariable String topic, @RequestParam String module,
                      @RequestParam String purpose, @RequestParam(required = false) String workspace, @RequestBody JsonNode selection,
                      ServerWebExchange exchange, OAuth2AuthenticationToken caller) {
        var request = authority.post().uri(builder -> pack(builder, sequence, topic, module, purpose, workspace))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(selection);
        return forward(exchange, caller, request, false);
    }

    /** 使用当前会话取该空间及固定发行的冻结附件，代理只接受 PNG 成功响应。 */
    @GetMapping(ATTACHMENT)
    Mono<Void> attachment(@PathVariable String sequence, @PathVariable String id, @PathVariable String version,
                          @PathVariable String asset, @RequestParam String workspace, ServerWebExchange exchange,
                          OAuth2AuthenticationToken caller) {
        var request = authority.get().uri(builder -> builder.path(AUTHORITY_ROOT + ATTACHMENT_SUFFIX)
                .queryParam("workspace", "{workspace}").build(sequence, id, version, asset, workspace));
        return forward(exchange, caller, request, true);
    }

    private static URI pack(UriBuilder builder, String sequence, String topic, String module, String purpose, String workspace) {
        var route = builder.path(AUTHORITY_ROOT + SUFFIX).queryParam("module", "{module}").queryParam("purpose", "{purpose}");
        if (workspace == null) return route.build(sequence, topic, module, purpose);
        return route.queryParam("workspace", "{workspace}").build(Map.of("sequence", sequence, "topic", topic,
                "module", module, "purpose", purpose, "workspace", workspace));
    }

    /** 只保留允许的成功内容和领域错误，防止浏览器缓存下载的研究资料。 */
    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken caller, WebClient.RequestHeadersSpec<?> request,
                               boolean attachment) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(caller, exchange).switchIfEmpty(Mono.defer(() -> {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
        })).flatMap(token -> request.headers(headers -> headers.setBearerAuth(token)).exchangeToMono(reply -> {
            if (reply.statusCode().equals(HttpStatus.NO_CONTENT)) {
                response.setStatusCode(HttpStatus.NO_CONTENT);
                return reply.releaseBody();
            }
            var type = reply.headers().contentType();
            if (reply.statusCode().equals(HttpStatus.OK)
                    && type.filter(value -> attachment ? MediaType.IMAGE_PNG.isCompatibleWith(value)
                        : MediaType.APPLICATION_JSON.isCompatibleWith(value) || MARKDOWN.isCompatibleWith(value)).isPresent()) {
                response.setStatusCode(HttpStatus.OK);
                response.getHeaders().setContentType(type.orElseThrow());
                var disposition = reply.headers().header(HttpHeaders.CONTENT_DISPOSITION);
                if (!disposition.isEmpty()) response.getHeaders().set(HttpHeaders.CONTENT_DISPOSITION, disposition.getFirst());
                return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
            }
            response.setStatusCode(OUTCOMES.contains(reply.statusCode().value()) ? reply.statusCode() : HttpStatus.SERVICE_UNAVAILABLE);
            if (type.filter(MediaType.APPLICATION_PROBLEM_JSON::isCompatibleWith).isPresent()) {
                response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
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
}
