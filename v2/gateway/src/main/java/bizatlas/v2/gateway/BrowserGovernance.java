package bizatlas.v2.gateway;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import bizatlas.contract.error.ValidationException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.reactor.bulkhead.operator.BulkheadOperator;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyExtractors;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.util.UriBuilder;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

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
    private static final String IMPORTS = "/imports";
    private static final String IMPORT_REVISION = IMPORTS + "/{batchId}/revisions/{revision}";
    private static final String IMPORT_COMMIT = IMPORT_REVISION + "/commit";
    private static final String IMPORT_RESUME = IMPORT_REVISION + "/resume";
    private static final String IMPORT_EXPORT = IMPORT_REVISION + "/export";
    private static final String TASKS = "/content-tasks";
    private static final String TASK = TASKS + "/{taskId:[0-9]+}";
    private static final String BATCHES = TASKS + "/batches";
    private static final String BATCH = BATCHES + "/{batch}";
    private static final String TASK_ACTION = TASK + "/{action:start|draft|complete}";
    private static final String TASK_GENERATE = TASK + "/generate";
    private static final String TASK_SOURCE = TASKS + "/assistant-source";
    private static final String TASK_CATALOG = TASKS + "/catalog";
    private static final String PRODUCTION = "/api/v2/production";
    private static final String EXPLORATION_BATCHES = "/exploration-batches";
    private static final String EXPLORATION_BATCH = EXPLORATION_BATCHES + "/{batchId:[0-9]+}";
    private static final String BATCH_SHA = "Batch-Sha256";
    private static final Duration BATCH_COMMAND_TIMEOUT = Duration.ofSeconds(30);
    private static final String AUTHORITY = "/api/v2/knowledge/reference/governance";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final int BODY_LIMIT = 4 * 1024 * 1024;
    private static final int BATCH_BODY_LIMIT = 8 * 1024 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration TASK_GENERATION_TIMEOUT = Duration.ofSeconds(62);
    private static final int MAX_CONFIGURED_GENERATION_CONCURRENCY = 32;
    private static final String GENERATION_BULKHEAD = "governance-draft-generation";
    private static final Set<Integer> OUTCOMES = Set.of(400, 401, 403, 404, 409, 413, 415, 422, 429, 503);
    private final BrowserPreview browser;
    private final WebClient production;
    private final WebClient authority;
    private final Bulkhead generation;

    BrowserGovernance(BrowserPreview browser, ObservationRegistry observations,
                      @Value("${bizatlas.gateway.production-origin}") URI production,
                      @Value("${bizatlas.gateway.authority-origin}") URI authority,
                      @Value("${bizatlas.gateway.governance-generation-concurrency}") int generationConcurrency) {
        if (generationConcurrency < 1 || generationConcurrency > MAX_CONFIGURED_GENERATION_CONCURRENCY) {
            throw new ValidationException(GatewayErrorCode.GOVERNANCE_GENERATION_CONCURRENCY_INVALID);
        }
        this.browser = browser;
        var client = WebClient.builder().observationRegistry(observations);
        this.production = client.clone().baseUrl(ReferenceReadRoutes.loopback(production).toString()).build();
        this.authority = client.baseUrl(ReferenceReadRoutes.loopback(authority).toString()).build();
        generation = Bulkhead.of(GENERATION_BULKHEAD, BulkheadConfig.custom()
                .maxConcurrentCalls(generationConcurrency).maxWaitDuration(Duration.ZERO).build());
    }

    @GetMapping("/draft-catalog")
    Mono<Void> catalog(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return readScoped(exchange, user, production, PRODUCTION + "/draft-catalog");
    }

    @GetMapping(DRAFTS)
    Mono<Void> drafts(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return readScoped(exchange, user, production, PRODUCTION + DRAFTS);
    }

    @GetMapping(DRAFT)
    Mono<Void> draft(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId) {
        return readScoped(exchange, user, production, PRODUCTION + DRAFT, draftId);
    }

    @GetMapping(DRAFT + IMAGE)
    Mono<Void> draftImage(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId,
                          @PathVariable String asset) {
        return readScoped(exchange, user, production, PRODUCTION + DRAFT + IMAGE, draftId, asset);
    }

    /** 转发内置上传表单，仅保留解析 multipart 所需的媒体类型。 */
    @PutMapping(path = DRAFT + IMAGE, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Mono<Void> upload(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId,
                      @PathVariable String asset) {
        return writeScoped(exchange, user, production, HttpMethod.PUT, PRODUCTION + DRAFT + IMAGE, null, draftId, asset);
    }

    @PutMapping(path = DRAFT, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> save(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId) {
        return writeScoped(exchange, user, production, HttpMethod.PUT, PRODUCTION + DRAFT, null, draftId);
    }

    @PostMapping(path = DRAFT + REVIEWS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> submit(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId,
                      @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeScoped(exchange, user, authority, HttpMethod.POST, AUTHORITY + DRAFT + REVIEWS, key, draftId);
    }

    @GetMapping(DRAFT + REVIEWS)
    Mono<Void> history(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String draftId) {
        return readScoped(exchange, user, authority, AUTHORITY + DRAFT + REVIEWS, draftId);
    }

    @GetMapping(REVIEWS)
    Mono<Void> reviews(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return readScoped(exchange, user, authority, AUTHORITY + REVIEWS);
    }

    /** 只转发原始 multipart 文件，不在网关解析交换内容。 */
    @PostMapping(path = IMPORTS, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Mono<Void> importPreview(ServerWebExchange exchange, OAuth2AuthenticationToken user, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeProduction(exchange, user, HttpMethod.POST, IMPORTS, key, null);
    }

    @GetMapping(IMPORT_REVISION)
    Mono<Void> importReceipt(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                             @PathVariable String batchId, @PathVariable long revision) {
        return readProduction(exchange, user, IMPORT_REVISION, batchId, revision);
    }

    @PostMapping(path = IMPORT_COMMIT, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> importCommit(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String batchId,
                            @PathVariable long revision, @RequestHeader(IDEMPOTENCY_KEY) String key,
                            @RequestHeader(HttpHeaders.IF_MATCH) String etag) {
        return writeProduction(exchange, user, HttpMethod.POST, IMPORT_COMMIT, key, etag, batchId, revision);
    }

    @PostMapping(IMPORT_RESUME)
    Mono<Void> importResume(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                            @PathVariable String batchId, @PathVariable long revision) {
        return writeProduction(exchange, user, HttpMethod.POST, IMPORT_RESUME, null, null, batchId, revision);
    }

    @GetMapping(IMPORT_EXPORT)
    Mono<Void> importExport(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                            @PathVariable String batchId, @PathVariable long revision) {
        return readProduction(exchange, user, IMPORT_EXPORT, batchId, revision);
    }

    /** 同源工作台转发原用户凭证和所选空间，Production 对各路径重新授权。 */
    @GetMapping(TASKS)
    Mono<Void> taskList(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return readProduction(exchange, user, TASKS);
    }

    @GetMapping(TASK_CATALOG)
    Mono<Void> taskCatalog(ServerWebExchange exchange, OAuth2AuthenticationToken user) {
        return readProduction(exchange, user, TASK_CATALOG);
    }

    @PostMapping(path = TASKS, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> taskCreate(ServerWebExchange exchange, OAuth2AuthenticationToken user, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeProduction(exchange, user, HttpMethod.POST, TASKS, key, null);
    }

    @GetMapping(TASK)
    Mono<Void> taskDetail(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long taskId) {
        return readProduction(exchange, user, TASKS + "/{taskId}", taskId);
    }

    /** 工作台预览仍由 Production 和原会话分别执行当前授权。 */
    @GetMapping(TASK_SOURCE)
    Mono<Void> taskSource(ServerWebExchange exchange, OAuth2AuthenticationToken user, @RequestParam String session,
                          @RequestParam String turn, @RequestParam int finding) {
        var request = production.get().uri(PRODUCTION + TASK_SOURCE
                        + "?workspace={workspace}&session={session}&turn={turn}&finding={finding}",
                workspace(exchange), session, turn, finding);
        return forward(exchange, user, request, null, null, true);
    }

    @PutMapping(path = TASK, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> taskEdit(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long taskId,
                        @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeProduction(exchange, user, HttpMethod.PUT, TASKS + "/{taskId}", key, null, taskId);
    }

    @PostMapping(path = TASK_ACTION, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> taskAction(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long taskId,
                          @PathVariable String action, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeProduction(exchange, user, HttpMethod.POST, TASKS + "/{taskId}/{action}", key, null, taskId, action);
    }

    /** 长耗时起草使用专用在途预算，普通工作台操作保留独立处理能力。 */
    @PostMapping(path = TASK_GENERATE, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> taskGenerate(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long taskId,
                            @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeProduction(exchange, user, HttpMethod.POST, TASKS + "/{taskId}/generate", key, null,
                TASK_GENERATION_TIMEOUT, generation, taskId);
    }

    @GetMapping(BATCH)
    Mono<Void> taskBatch(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable String batch) {
        return readProduction(exchange, user, BATCH, batch);
    }

    @PostMapping(path = BATCHES, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> taskBatchCreate(ServerWebExchange exchange, OAuth2AuthenticationToken user, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return writeProduction(exchange, user, HttpMethod.POST, BATCHES, key, null);
    }

    @GetMapping(REVIEW)
    Mono<Void> review(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId) {
        return readScoped(exchange, user, authority, AUTHORITY + REVIEW, reviewId);
    }

    @GetMapping(REVIEW + "/formal-review")
    Mono<Void> formalStatus(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId,
            @RequestParam(name = "relation", required = false) List<String> relations,
            @RequestParam(name = "bundle", required = false) List<String> bundles) {
        if (!"reference".equals(workspace(exchange))) return empty(exchange.getResponse(), HttpStatus.FORBIDDEN);
        var request = authority.get().uri(builder -> {
            builder.path(AUTHORITY + REVIEW + "/formal-review");
            if (relations != null) builder.queryParam("relation", relations);
            if (bundles != null) builder.queryParam("bundle", bundles);
            return builder.build(reviewId);
        });
        return forward(exchange, user, request, null, null);
    }

    @GetMapping(REVIEW + IMAGE)
    Mono<Void> reviewImage(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId,
                           @PathVariable String asset) {
        return readScoped(exchange, user, authority, AUTHORITY + REVIEW + IMAGE, reviewId, asset);
    }

    /** 只转发已登记的治理动作，保持原用户凭证和命令键。 */
    @PostMapping(path = REVIEW + "/{action:decision|release|withdraw|formal-review|formal-release|formal-composition}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> act(ServerWebExchange exchange, OAuth2AuthenticationToken user, @PathVariable long reviewId,
                   @PathVariable String action, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        if (action.startsWith("formal-")) {
            if (!"reference".equals(workspace(exchange))) return empty(exchange.getResponse(), HttpStatus.FORBIDDEN);
            return write(exchange, user, authority, HttpMethod.POST, AUTHORITY + REVIEW + "/{action}", key, reviewId, action);
        }
        return writeScoped(exchange, user, authority, HttpMethod.POST, AUTHORITY + REVIEW + "/{action}", key, reviewId, action);
    }

    /** 同源审核人可以下载原始输入，读取过程保留字节及登录者权限。 */
    @GetMapping({EXPLORATION_BATCH, EXPLORATION_BATCH + "/{read:manifest|delivery}"})
    Mono<Void> explorationBatchRead(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                                    @PathVariable long batchId, @PathVariable(required = false) String read) {
        if (!"reference".equals(workspace(exchange))) return empty(exchange.getResponse(), HttpStatus.FORBIDDEN);
        var uri = AUTHORITY + EXPLORATION_BATCHES + "/{batchId}";
        var request = read == null ? authority.get().uri(uri, batchId) : authority.get().uri(uri + "/{read}", batchId, read);
        return forward(exchange, user, request, null, null);
    }

    /** 代理保留候选原字节、摘要和幂等键，由 Authority 执行独立审核与事务授权。 */
    @PostMapping(path = {EXPLORATION_BATCHES, EXPLORATION_BATCHES + "/preview",
            EXPLORATION_BATCH + "/{action:decision|prepare|publish|withdraw}",
            EXPLORATION_BATCH + "/delivery/{eventId:[0-9a-f-]+}/retry"}, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> explorationBatchWrite(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                                     @PathVariable(required = false) Long batchId,
                                     @PathVariable(required = false) String action,
                                     @PathVariable(required = false) String eventId,
                                     @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
                                     @RequestHeader(name = BATCH_SHA, required = false) String sha256) {
        if (!"reference".equals(workspace(exchange))) return empty(exchange.getResponse(), HttpStatus.FORBIDDEN);
        var path = AUTHORITY + EXPLORATION_BATCHES;
        var request = authority.post().uri(builder -> {
            if (eventId != null) return builder.path(path + "/{batchId}/delivery/{eventId}/retry").build(batchId, eventId);
            if (batchId != null) return builder.path(path + "/{batchId}/{action}").build(batchId, action);
            boolean preview = exchange.getRequest().getPath().value().endsWith("/preview");
            return builder.path(preview ? path + "/preview" : path).build();
        });
        request.contentType(MediaType.APPLICATION_JSON);
        if (sha256 != null) request.header(BATCH_SHA, sha256);
        return forward(exchange, user, request, key, exchange.getRequest().getBody(), false, BATCH_COMMAND_TIMEOUT, null, BATCH_BODY_LIMIT)
                .onErrorResume(DataBufferLimitException.class, failure -> empty(exchange.getResponse(), HttpStatus.PAYLOAD_TOO_LARGE));
    }

    private Mono<Void> readScoped(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient upstream,
                                  String path, Object... variables) {
        return forward(exchange, user, upstream.get().uri(scopedPath(path, workspace(exchange), variables)), null, null);
    }

    private Mono<Void> readProduction(ServerWebExchange exchange, OAuth2AuthenticationToken user,
                                      String path, Object... variables) {
        return forward(exchange, user, production.get().uri(productionPath(exchange, path, variables)), null, null, true);
    }

    private Mono<Void> writeProduction(ServerWebExchange exchange, OAuth2AuthenticationToken user, HttpMethod method,
                                       String path, String key, String etag, Object... variables) {
        return writeProduction(exchange, user, method, path, key, etag, REQUEST_TIMEOUT, null, variables);
    }

    private Mono<Void> writeProduction(ServerWebExchange exchange, OAuth2AuthenticationToken user, HttpMethod method,
                                       String path, String key, String etag, Duration timeout, @Nullable Bulkhead bulkhead, Object... variables) {
        var request = production.method(method).uri(productionPath(exchange, path, variables));
        var type = exchange.getRequest().getHeaders().getContentType();
        if (type != null) request.contentType(type);
        if (etag != null) request.header(HttpHeaders.IF_MATCH, etag);
        return forward(exchange, user, request, key, exchange.getRequest().getBody(), true, timeout, bulkhead)
                .onErrorResume(DataBufferLimitException.class, failure -> empty(exchange.getResponse(), HttpStatus.PAYLOAD_TOO_LARGE));
    }

    private static Function<UriBuilder, URI> productionPath(ServerWebExchange exchange, String path, Object... variables) {
        String workspace = path.equals(TASKS) || path.startsWith(TASKS + "/") ? workspace(exchange) : "reference";
        return scopedPath(PRODUCTION + path, workspace, variables);
    }

    private static Function<UriBuilder, URI> scopedPath(String path, String workspace, Object... variables) {
        var arguments = Arrays.copyOf(variables, variables.length + 1);
        arguments[variables.length] = workspace;
        return builder -> builder.path(path).queryParam("workspace", "{workspace}").build(arguments);
    }

    private static String workspace(ServerWebExchange exchange) {
        var workspace = exchange.getRequest().getQueryParams().getFirst("workspace");
        return workspace == null ? "reference" : workspace;
    }

    /** 缓冲量按编辑器协议限制，服务端不自动重放写请求。 */
    private Mono<Void> write(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient upstream,
                             HttpMethod method, String path, String key, Object... variables) {
        var request = upstream.method(method).uri(path, variables)
                .contentType(exchange.getRequest().getHeaders().getContentType());
        return forward(exchange, user, request, key, exchange.getRequest().getBody())
                .onErrorResume(DataBufferLimitException.class, failure -> empty(exchange.getResponse(), HttpStatus.PAYLOAD_TOO_LARGE));
    }

    private Mono<Void> writeScoped(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient upstream,
                                   HttpMethod method, String path, String key, Object... variables) {
        var request = upstream.method(method).uri(scopedPath(path, workspace(exchange), variables))
                .contentType(exchange.getRequest().getHeaders().getContentType());
        return forward(exchange, user, request, key, exchange.getRequest().getBody())
                .onErrorResume(DataBufferLimitException.class, failure -> empty(exchange.getResponse(), HttpStatus.PAYLOAD_TOO_LARGE));
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request,
                               String key, Flux<DataBuffer> input) {
        return forward(exchange, user, request, key, input, false);
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request,
                               String key, Flux<DataBuffer> input, boolean exchangeImport) {
        return forward(exchange, user, request, key, input, exchangeImport, REQUEST_TIMEOUT, null);
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request,
                               String key, Flux<DataBuffer> input, boolean exchangeImport, Duration timeout, @Nullable Bulkhead bulkhead) {
        return forward(exchange, user, request, key, input, exchangeImport, timeout, bulkhead, BODY_LIMIT);
    }

    private Mono<Void> forward(ServerWebExchange exchange, OAuth2AuthenticationToken user, WebClient.RequestHeadersSpec<?> request,
                               String key, Flux<DataBuffer> input, boolean exchangeImport, Duration timeout,
                               @Nullable Bulkhead bulkhead, int bodyLimit) {
        var response = exchange.getResponse();
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return browser.access(user, exchange).switchIfEmpty(Mono.defer(() -> {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
        })).flatMap(token -> {
            // 已核对当前浏览器凭据。取得起草槽位后才读取正文或连接下游。
            Mono<Void> send = Mono.defer(() -> relayAuthorized(token, request, response, key, input, exchangeImport, timeout, bodyLimit));
            // 读取起草正文也计入总时限，客户端中断或慢上传不会无限占用专用槽位。
            return bulkhead == null ? send : send.timeout(timeout).transformDeferred(BulkheadOperator.of(bulkhead));
        }).onErrorResume(failure -> !response.isCommitted()
                        && (failure instanceof TimeoutException || failure instanceof WebClientRequestException
                            || failure instanceof BulkheadFullException),
                failure -> empty(response, HttpStatus.SERVICE_UNAVAILABLE));
    }

    private Mono<Void> relayAuthorized(String token, WebClient.RequestHeadersSpec<?> request, ServerHttpResponse response,
                                       String key, Flux<DataBuffer> input, boolean exchangeImport, Duration timeout, int bodyLimit) {
        request.headers(headers -> {
            headers.setBearerAuth(token);
            if (key != null) headers.set(IDEMPOTENCY_KEY, key);
        });
        if (input == null) {
            return relay(request, response, exchangeImport, timeout);
        }
        return DataBufferUtils.join(input, bodyLimit).map(buffer -> {
            try {
                byte[] bytes = new byte[buffer.readableByteCount()];
                buffer.read(bytes);
                return bytes;
            } finally {
                DataBufferUtils.release(buffer);
            }
        }).defaultIfEmpty(new byte[0]).flatMap(body ->
                relay(((WebClient.RequestBodySpec) request).bodyValue(body), response, exchangeImport, timeout));
    }

    /** 导入界面需要定位稳定错误，其他业务继续保留既有响应策略。 */
    private Mono<Void> relay(WebClient.RequestHeadersSpec<?> request, ServerHttpResponse response, boolean exchangeImport, Duration timeout) {
        return request.exchangeToMono(reply -> {
            if (!reply.statusCode().is2xxSuccessful()) {
                var status = OUTCOMES.contains(reply.statusCode().value())
                        ? HttpStatus.valueOf(reply.statusCode().value()) : HttpStatus.SERVICE_UNAVAILABLE;
                if (exchangeImport && reply.headers().contentType().filter(MediaType.APPLICATION_PROBLEM_JSON::isCompatibleWith).isPresent()) {
                    return importProblem(reply, response, status);
                }
                return reply.releaseBody().then(Mono.defer(() -> empty(response, status)));
            }
            return success(reply, response, exchangeImport);
        }).timeout(timeout);
    }

    private Mono<Void> importProblem(ClientResponse reply, ServerHttpResponse response, HttpStatus status) {
        return reply.bodyToMono(JsonNode.class).map(node -> node.path("code").asText("")).onErrorReturn("")
                .defaultIfEmpty("").flatMap(code -> {
                    if (!code.matches("(?:AUTHORING_IMPORT_|IMPORT_|PRODUCTION_TASK_)[A-Z_]{1,48}|UNSUPPORTED_SCHEMA")) return empty(response, status);
                    response.setStatusCode(status);
                    response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    var payload = ("{\"code\":\"" + code + "\"}").getBytes(StandardCharsets.US_ASCII);
                    return response.writeWith(Mono.just(response.bufferFactory().wrap(payload)));
                });
    }

    private Mono<Void> success(ClientResponse reply, ServerHttpResponse response, boolean exchangeImport) {
        var type = reply.headers().contentType().orElse(MediaType.APPLICATION_OCTET_STREAM);
        if (!MediaType.APPLICATION_JSON.isCompatibleWith(type) && !MediaType.IMAGE_PNG.isCompatibleWith(type)) {
            return reply.releaseBody().then(Mono.defer(() -> empty(response, HttpStatus.SERVICE_UNAVAILABLE)));
        }
        response.setStatusCode(reply.statusCode());
        response.getHeaders().setContentType(type);
        if (exchangeImport) {
            var disposition = reply.headers().asHttpHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
            if (disposition != null) response.getHeaders().set(HttpHeaders.CONTENT_DISPOSITION, disposition);
        }
        return response.writeWith(reply.body(BodyExtractors.toDataBuffers()));
    }

    private static Mono<Void> empty(ServerHttpResponse response, HttpStatus status) {
        response.setStatusCode(status);
        return response.setComplete();
    }
}
