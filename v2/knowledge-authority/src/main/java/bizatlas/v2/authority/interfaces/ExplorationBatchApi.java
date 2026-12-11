package bizatlas.v2.authority.interfaces;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.GovernanceSandbox;
import bizatlas.v2.authority.application.BatchDeliveryStore.DeliveryProgress;
import bizatlas.v2.authority.application.RehearseExplorationBatch;
import bizatlas.v2.authority.application.ReleaseExplorationBatch;
import bizatlas.v2.authority.application.ReleaseExplorationBatch.Action;
import bizatlas.v2.authority.application.ReleaseExplorationBatch.RetryReceipt;
import bizatlas.v2.authority.application.ReviewExplorationBatch;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.contracts.ExplorationBatchEvent;

/** 批次送审使用原始清单字节，审核人可读回同一份 SHA-256 绑定的输入。 */
@RestController
@ConditionalOnProperty(prefix = "bizatlas.authority.batch-release", name = "enabled", havingValue = "true")
class ExplorationBatchApi {
    static final String ROOT = "/api/v2/knowledge/reference/governance/exploration-batches";
    static final String PREVIEW = ROOT + "/preview";
    static final String STATUS = ROOT + "/{batchId}";
    static final String MANIFEST = STATUS + "/manifest";
    static final String DECISION = STATUS + "/decision";
    static final String REHEARSAL = STATUS + "/rehearsal";
    static final String PREPARE = STATUS + "/prepare";
    static final String PUBLISH = STATUS + "/publish";
    static final String WITHDRAW = STATUS + "/withdraw";
    static final String DELIVERY = STATUS + "/delivery";
    static final String RETRY = DELIVERY + "/{eventId}/retry";
    private static final String DIGEST_HEADER = "Batch-Sha256";
    private static final String REQUEST_KEY = "Idempotency-Key";
    private final ReviewExplorationBatch batches;
    private final RehearseExplorationBatch rehearsal;
    private final ObjectProvider<ReleaseExplorationBatch> releases;
    private final boolean rehearsalEnabled;

    ExplorationBatchApi(ReviewExplorationBatch batches, RehearseExplorationBatch rehearsal,
                        ObjectProvider<ReleaseExplorationBatch> releases,
                        @Value("${bizatlas.authority.batch-release.rehearsal-enabled:false}") boolean rehearsalEnabled,
                        @Value("${spring.datasource.url}") String database) {
        GovernanceSandbox.requireDatabase(database);
        this.batches = batches;
        this.rehearsal = rehearsal;
        this.releases = releases;
        this.rehearsalEnabled = rehearsalEnabled;
    }

    /** 以真实的当前探索发行作为预览基准。 */
    @PostMapping(path = PREVIEW, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReviewExplorationBatch.Preview> preview(@AuthenticationPrincipal Jwt user, HttpServletRequest request)
            throws IOException {
        return noStore(batches.preview(AuthorityApi.identity(user), bytes(request)));
    }

    /** 提交显式确认过摘要的原始字节，超过预算时在反序列化前拒绝。 */
    @PostMapping(path = ROOT, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReviewExplorationBatch.Receipt> submit(@AuthenticationPrincipal Jwt user, HttpServletRequest request,
            @RequestHeader(REQUEST_KEY) String key, @RequestHeader(DIGEST_HEADER) String sha) throws IOException {
        return noStore(batches.submit(AuthorityApi.identity(user), commandKey(key), sha, bytes(request)));
    }

    @GetMapping(STATUS)
    ResponseEntity<ReviewExplorationBatch.Receipt> status(@AuthenticationPrincipal Jwt user, Authentication authentication,
                                                          @PathVariable long batchId) {
        var authorities = authentication.getAuthorities();
        return noStore(batches.status(AuthorityApi.identity(user), batchId,
                authorities.stream().anyMatch(grant -> GovernanceApi.DECISION_SCOPE.equals(grant.getAuthority())),
                authorities.stream().anyMatch(grant -> GovernanceApi.RELEASE_SCOPE.equals(grant.getAuthority()))));
    }

    @GetMapping(MANIFEST)
    ResponseEntity<byte[]> manifest(@AuthenticationPrincipal Jwt user, @PathVariable long batchId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .body(batches.payload(AuthorityApi.identity(user), batchId));
    }

    /** 将决定绑定到审核人实际查阅的清单版本和具名理由。 */
    @PostMapping(DECISION)
    ResponseEntity<ReviewExplorationBatch.Receipt> decide(@AuthenticationPrincipal Jwt user, @PathVariable long batchId,
            @RequestHeader(REQUEST_KEY) String key, @RequestBody Decision decision) {
        return noStore(batches.decide(AuthorityApi.identity(user), batchId, commandKey(key),
                decision.sha256(), decision.action(), decision.reason(), decision.reviewMode(),
                decision.confirmPersonalReview(), decision.qualityCheck()));
    }

    /** 隔离验收只对本次审核摘要运行完整装配，返回回滚前观察到的数量。 */
    @PostMapping(REHEARSAL)
    ResponseEntity<RehearseExplorationBatch.Result> rehearse(@AuthenticationPrincipal Jwt user, @PathVariable long batchId,
            @RequestHeader(DIGEST_HEADER) String sha, @RequestParam(defaultValue = "false") boolean includeInputs) {
        if (!rehearsalEnabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return noStore(rehearsal.execute(AuthorityApi.identity(user), batchId, sha, includeInputs));
    }

    /** 以真实权威规则装配预备投影并提交准备事件。 */
    @PostMapping(PREPARE)
    ResponseEntity<ExplorationBatchEvent> prepare(@AuthenticationPrincipal Jwt user, @PathVariable long batchId,
            @RequestHeader(REQUEST_KEY) String key, @RequestBody ReleaseCommand input) {
        return release(user, batchId, key, input, Action.PREPARE);
    }

    /** 审核、基准和投影回执一致时，原子提交完整清单及发布事件。 */
    @PostMapping(PUBLISH)
    ResponseEntity<ExplorationBatchEvent> publish(@AuthenticationPrincipal Jwt user, @PathVariable long batchId,
            @RequestHeader(REQUEST_KEY) String key, @RequestBody ReleaseCommand input) {
        return release(user, batchId, key, input, Action.PUBLISH);
    }

    /** 撤回当前原生批次，回退指针并为投影分发撤回事件。 */
    @PostMapping(WITHDRAW)
    ResponseEntity<ExplorationBatchEvent> withdraw(@AuthenticationPrincipal Jwt user, @PathVariable long batchId,
            @RequestHeader(REQUEST_KEY) String key, @RequestBody ReleaseCommand input) {
        return release(user, batchId, key, input, Action.WITHDRAW);
    }

    /** 展示同一批次各阶段 Broker 和组件实际完成情况。 */
    @GetMapping(DELIVERY)
    ResponseEntity<List<DeliveryProgress>> delivery(@AuthenticationPrincipal Jwt user, @PathVariable long batchId) {
        return noStore(lifecycle().progress(AuthorityApi.identity(user), batchId));
    }

    /** 有审计地重排耗尽重试次数的原事件。 */
    @PostMapping(RETRY)
    ResponseEntity<RetryReceipt> retry(@AuthenticationPrincipal Jwt user, @PathVariable long batchId,
            @PathVariable String eventId, @RequestHeader(REQUEST_KEY) String key, @RequestBody ReleaseCommand input) {
        return noStore(lifecycle().retry(AuthorityApi.identity(user), batchId, commandKey(key), input.sha256(), input.reason(), eventId));
    }

    private ResponseEntity<ExplorationBatchEvent> release(Jwt user, long batchId, String key, ReleaseCommand input,
                                                          Action action) {
        return noStore(lifecycle().execute(AuthorityApi.identity(user), batchId, commandKey(key), input.sha256(),
                input.reason(), action, input.confirmPersonalPublication()));
    }

    private ReleaseExplorationBatch lifecycle() {
        var operation = releases.getIfAvailable();
        if (operation == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return operation;
    }

    private static UUID commandKey(String key) {
        try {
            return GovernanceApi.commandKey(key);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(PublicationErrorCode.INVALID_BATCH);
        }
    }

    private static byte[] bytes(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > ReviewExplorationBatch.INPUT_LIMIT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        byte[] body = request.getInputStream().readNBytes(ReviewExplorationBatch.INPUT_LIMIT_BYTES + 1);
        if (body.length > ReviewExplorationBatch.INPUT_LIMIT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        return body;
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    record Decision(String sha256, String action, String reason, String reviewMode, Boolean confirmPersonalReview,
                    ReviewExplorationBatch.QualityCheck qualityCheck) {}
    record ReleaseCommand(String sha256, String reason, Boolean confirmPersonalPublication) {}

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Void> rejected(BusinessException failure) {
        return PublicationHttpErrors.rejected(failure);
    }

    /** 另一份已冻结批次保留了发行编号，按可处理的状态冲突返回。 */
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Void> occupied() {
        return PublicationHttpErrors.rejected(new BusinessException(PublicationErrorCode.CONFLICT));
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
