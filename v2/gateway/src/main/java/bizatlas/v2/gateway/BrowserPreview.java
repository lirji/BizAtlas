package bizatlas.v2.gateway;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.web.server.WebSessionServerOAuth2AuthorizedClientRepository;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;

import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/** 只读预览复用网关原路由，让持证调用与业务权限检查保持一致。 */
@RestController
@Profile("browser-preview")
@RequestMapping(BrowserPreviewSecurity.ROOT)
class BrowserPreview {
    private static final Pattern MODULE = Pattern.compile("module(?:\\.[a-z0-9][a-z0-9-]*)+");
    /** 与 Authority 和 Assistant 的无符号发行号范围保持一致。 */
    private static final long MAX_RELEASE_SEQUENCE = 0xFFFF_FFFFL;
    private static final Set<Integer> OUTCOMES = Set.of(400, 401, 403, 404, 409, 429, 503);
    private final WebSessionServerOAuth2AuthorizedClientRepository clients;
    private final WebClient gateway;
    private final boolean assistant;

    BrowserPreview(WebSessionServerOAuth2AuthorizedClientRepository clients, ObservationRegistry observations,
                   @Value("${server.port}") int port, @Value("${BIZATLAS_V2_WEB_ASSISTANT_ENABLED:false}") boolean assistant) {
        this.clients = clients;
        this.assistant = assistant;
        // 复用网关路由及观测配置，原用户凭据只在服务端经受保护的 API 转发。
        gateway = WebClient.builder().observationRegistry(observations).baseUrl("http://127.0.0.1:" + port).build();
    }

    /** 只交给浏览器本地注销所需的会话防伪材料。 */
    @GetMapping("/session")
    Mono<ResponseEntity<BrowserSession>> session(ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        Mono<CsrfToken> csrf = exchange.getRequiredAttribute(CsrfToken.class.getName());
        return access(principal, exchange).flatMap(token -> csrf.map(value -> ResponseEntity.ok()
                .cacheControl(CacheControl.noStore()).body(new BrowserSession(value.getHeaderName(), value.getToken(),
                        assistant ? Boolean.TRUE : null))))
                .switchIfEmpty(Mono.fromSupplier(() -> empty(HttpStatus.UNAUTHORIZED)));
    }

    /** 浏览器提交问题及可选的精确引用，助手用当前调用者凭据向权威服务复核。 */
    @PostMapping(BrowserPreviewSecurity.ANSWER)
    Mono<ResponseEntity<Answer>> answer(@PathVariable long sequence, @RequestBody Question input,
                                       ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        if (!assistant) {
            return Mono.just(empty(HttpStatus.NOT_FOUND));
        }
        if (sequence < 1 || sequence > MAX_RELEASE_SEQUENCE || input.question() == null || input.question().isBlank() || input.question().length() > 128) {
            return Mono.just(empty(HttpStatus.BAD_REQUEST));
        }
        return access(principal, exchange).flatMap(token -> gateway.post()
                        .uri(ReferenceReadRoutes.ANSWER, sequence)
                        .headers(headers -> headers.setBearerAuth(token)).bodyValue(input)
                        .<ResponseEntity<Answer>>exchangeToMono(reply -> reply.statusCode().equals(HttpStatus.OK)
                                ? reply.bodyToMono(Answer.class).filter(body -> body.sequence() == sequence && body.evidence() != null)
                                        .map(body -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body))
                                        .switchIfEmpty(Mono.just(empty(HttpStatus.SERVICE_UNAVAILABLE)))
                                : Mono.just(empty(OUTCOMES.contains(reply.statusCode().value())
                                        ? reply.statusCode() : HttpStatus.SERVICE_UNAVAILABLE)))
                        .timeout(Duration.ofSeconds(60))
                        .onErrorResume(error -> error instanceof TimeoutException || error instanceof WebClientRequestException
                                        || error instanceof DecodingException,
                                error -> Mono.just(empty(HttpStatus.SERVICE_UNAVAILABLE))))
                .switchIfEmpty(Mono.fromSupplier(() -> empty(HttpStatus.UNAUTHORIZED)));
    }

    /** CSRF 通过后结束本地会话，同时移除其服务端 OIDC 凭证。 */
    @PostMapping("/logout")
    Mono<ResponseEntity<Void>> logout(ServerWebExchange exchange) {
        return exchange.getSession().flatMap(WebSession::invalidate)
                .thenReturn(empty(HttpStatus.NO_CONTENT));
    }

    /** 浏览器只能按受限标识读取目录，固定转发目标和路径由网关控制。 */
    @GetMapping("/catalog/releases/{sequence}/modules/{module}")
    Mono<ResponseEntity<Entry>> catalog(@PathVariable int sequence, @PathVariable String module,
                                       ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        if (sequence < 1 || module.length() > 191 || !MODULE.matcher(module).matches()) {
            return Mono.just(empty(HttpStatus.BAD_REQUEST));
        }
        return access(principal, exchange).flatMap(token -> gateway.get()
                        .uri("/api/v2/catalog/releases/{sequence}/modules/{module}", sequence, module)
                        .headers(headers -> headers.setBearerAuth(token))
                        .<ResponseEntity<Entry>>exchangeToMono(reply -> reply.statusCode().value() == 200
                                ? reply.bodyToMono(Entry.class).filter(body -> body.sequence() == sequence && module.equals(body.moduleKey()))
                                        .map(body -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body))
                                        .switchIfEmpty(Mono.just(empty(HttpStatus.SERVICE_UNAVAILABLE)))
                                : Mono.just(empty(OUTCOMES.contains(reply.statusCode().value())
                                        ? reply.statusCode() : HttpStatus.SERVICE_UNAVAILABLE)))
                        .timeout(Duration.ofSeconds(8))
                        .onErrorResume(error -> error instanceof TimeoutException || error instanceof WebClientRequestException
                                        || error instanceof DecodingException,
                                error -> Mono.just(empty(HttpStatus.SERVICE_UNAVAILABLE))))
                .switchIfEmpty(Mono.fromSupplier(() -> empty(HttpStatus.UNAUTHORIZED)));
    }

    /** 沿用会话持有者的原始凭据，过期后要求重新认证。 */
    Mono<String> access(OAuth2AuthenticationToken principal, ServerWebExchange exchange) {
        return clients.loadAuthorizedClient(BrowserPreviewSecurity.CLIENT, principal, exchange)
                .map(client -> client.getAccessToken())
                .filter(token -> token.getExpiresAt() != null && token.getExpiresAt().isAfter(Instant.now()))
                .map(token -> token.getTokenValue());
    }

    private static <T> ResponseEntity<T> empty(HttpStatusCode status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }

    record BrowserSession(String headerName, String csrfToken,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Boolean assistantAvailable) {}
    record Entry(int sequence, String sourceSha256, String topic, String moduleKey, String title, String summary) {}
    /** 精确引用原样交由助手校验，避免网关反序列化时把小数版本转换为整数。 */
    record Question(String question, @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode knowledgeReference) {}
    /** 临时问答也交付助手已核验的答点、降级与缺证说明，保持与会话答复相同的精确引用。 */
    record Answer(long sequence, String status, List<Evidence> evidence,
                  @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AnswerPoint> points,
                  @JsonInclude(JsonInclude.Include.NON_NULL) String fallbackReason,
                  @JsonInclude(JsonInclude.Include.NON_NULL) MissingEvidence missingEvidence,
                  @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode businessTools,
                  @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode graph) {}
    record Evidence(Reference reference, String title, String excerpt, boolean truncated) {}
    record Reference(long sequence, String knowledgeId, long version) {}
    record AnswerPoint(String text, String quote, Reference reference, String kind, SourceLocation sourceLocation) {}
    record SourceLocation(int startCodePoint, int endCodePoint, String inputSha256) {}
    record MissingEvidence(String code, String guidance) {}
}
