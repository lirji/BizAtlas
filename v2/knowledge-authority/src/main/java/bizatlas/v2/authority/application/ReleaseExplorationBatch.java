package bizatlas.v2.authority.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.BatchDeliveryStore.DeliveryProgress;
import bizatlas.v2.authority.application.BatchReviewStore.Entry;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import bizatlas.v2.contracts.GovernanceDeadLetter;

/** 原生批次准备、发行和撤回共用权威策略锁及冻结审核输入。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.batch-release", name = {"enabled", "publish-enabled"}, havingValue = "true")
public class ReleaseExplorationBatch {
    private static final int MAX_REASON_LENGTH = 500;
    private static final String RETRY_AUDIT = "EXPLORATION_BATCH_RETRY";
    private final GovernanceRepository policy;
    private final ReviewExplorationBatch review;
    private final BatchPublicationStore publications;
    private final BatchDeliveryStore delivery;

    ReleaseExplorationBatch(GovernanceRepository policy, ReviewExplorationBatch review,
                            BatchPublicationStore publications, BatchDeliveryStore delivery) {
        this.policy = policy;
        this.review = review;
        this.publications = publications;
        this.delivery = delivery;
    }

    /** 以同一策略锁隔离发行与撤回，幂等结果也须先通过当前权限与摘要核对。 */
    @Transactional(timeout = 25)
    public ExplorationBatchEvent execute(IdentitySubject caller, long batchId, UUID commandKey, String sha,
                                         String reason, Action action, Boolean confirmPersonalPublication) {
        requireReason(reason, action == Action.WITHDRAW
                ? PublicationErrorCode.INVALID_WITHDRAWAL : PublicationErrorCode.INVALID_RELEASE);
        long baseEpoch = policy.lockPolicy();
        var actor = review.actor(caller, ReviewDuty.PUBLISH);
        var frozen = review.confirmed(actor, batchId, sha);
        boolean personal = ReviewExplorationBatch.isPersonal(frozen);
        if (personal && action != Action.WITHDRAW) review.requirePersonalRelease(caller, actor, frozen);
        boolean personalPublication = personal && action == Action.PUBLISH;
        if (personalPublication ? !Boolean.TRUE.equals(confirmPersonalPublication) : confirmPersonalPublication != null) {
            throw new BusinessException(PublicationErrorCode.INVALID_RELEASE);
        }
        var key = commandKey.toString();
        // 企业命令延续历史幂等摘要。个人发行将本人确认绑定到命令，即使发行后重放也须重新验证权限及模式。
        byte[] requestSha = personalPublication
                ? digest(Long.toString(batchId), sha, reason, ReviewExplorationBatch.ReviewMode.PERSONAL.code(),
                        Boolean.TRUE.toString())
                : digest(Long.toString(batchId), sha, reason);
        var previous = publications.previous(actor, action.auditCode, key);
        if (previous != null) {
            requireSameRequest(previous, requestSha);
            return event(previous.eventId(), action, frozen, sha, previous.policyEpoch());
        }

        boolean published = publications.hasAudit(actor, batchId, Action.PUBLISH.auditCode);
        if ((action == Action.WITHDRAW) != published) throw conflict();
        var result = switch (action) {
            case PREPARE -> prepare(actor, frozen, sha, reason, baseEpoch);
            case PUBLISH -> publish(actor, frozen, sha, reason, baseEpoch);
            case WITHDRAW -> withdraw(actor, frozen, sha, baseEpoch);
        };
        publications.record(actor, action.auditCode, key, requestSha, result, reason,
                frozen.reviewMode(), personalPublication);
        return result;
    }

    /** 先核对审核空间读权，在同一只读事务内查询各次投影水位。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public List<DeliveryProgress> progress(IdentitySubject caller, long batchId) {
        review.status(caller, batchId, false, false);
        return delivery.progress(batchId);
    }

    /** 对已耗尽租约的原事件恢复发送权限，重排与原因审计共用事务。 */
    @Transactional(timeout = 10)
    public RetryReceipt retry(IdentitySubject caller, long batchId, UUID commandKey, String sha, String reason, String eventId) {
        requireReason(reason, PublicationErrorCode.INVALID_RELEASE);
        if (!GovernanceDeadLetter.uuid(eventId)) throw new BusinessException(PublicationErrorCode.INVALID_BATCH);
        policy.lockPolicy();
        var actor = review.actor(caller, ReviewDuty.PUBLISH);
        var frozen = review.confirmed(actor, batchId, sha);
        var key = commandKey.toString();
        byte[] requestSha = digest(Long.toString(batchId), sha, reason, eventId);
        var previous = publications.previous(actor, RETRY_AUDIT, key);
        if (previous != null) {
            requireSameRequest(previous, requestSha);
            return new RetryReceipt(batchId, previous.eventId());
        }
        var exhausted = delivery.exhausted(batchId, eventId);
        if (exhausted == null) throw conflict();
        delivery.requeue(exhausted);
        publications.record(actor, RETRY_AUDIT, key, requestSha, exhausted, reason, frozen.reviewMode(), false);
        return new RetryReceipt(batchId, exhausted.eventId());
    }

    private ExplorationBatchEvent prepare(Administrator actor, Entry frozen, String sha, String reason, long epoch) {
        var approved = review.approvalForRelease(actor, frozen);
        var existing = delivery.prepared(frozen.id());
        if (existing != null && existing.policyEpoch() == epoch) {
            return event(existing.eventId(), Action.PREPARE, frozen, sha, epoch);
        }

        // 真实约束校验可写入候选行，但事务只提交投影输入及出箱，历史接口不会看到候选。
        var transaction = TransactionAspectSupport.currentTransactionStatus();
        var savepoint = transaction.createSavepoint();
        var staged = publications.install(actor, approved.baseRelease(), approved.candidateRelease(), approved.payload(), reason);
        transaction.rollbackToSavepoint(savepoint);
        transaction.releaseSavepoint(savepoint);
        var result = event(UUID.randomUUID().toString(), Action.PREPARE, frozen, sha, epoch);
        delivery.prepare(result, staged.inputs());
        return result;
    }

    private ExplorationBatchEvent publish(Administrator actor, Entry frozen, String sha, String reason, long baseEpoch) {
        var approved = review.approvalForRelease(actor, frozen);
        var prepared = delivery.prepared(frozen.id());
        if (prepared == null || !prepared.ready() || prepared.policyEpoch() != baseEpoch) throw conflict();
        var installed = publications.install(actor, approved.baseRelease(), approved.candidateRelease(), approved.payload(), reason);
        if (!delivery.matches(frozen.id(), installed.inputs())) throw conflict();

        var result = event(UUID.randomUUID().toString(), Action.PUBLISH, frozen, sha, Math.incrementExact(baseEpoch));
        publications.publish(actor, installed);
        delivery.enqueue(result);
        return result;
    }

    private ExplorationBatchEvent withdraw(Administrator actor, Entry frozen, String sha, long baseEpoch) {
        var result = event(UUID.randomUUID().toString(), Action.WITHDRAW, frozen, sha, Math.incrementExact(baseEpoch));
        publications.withdraw(actor, frozen.baseSequence(), frozen.candidateSequence());
        delivery.enqueue(result);
        return result;
    }

    private static ExplorationBatchEvent event(String id, Action action, Entry frozen, String sha, long epoch) {
        return new ExplorationBatchEvent(id, action.schema.type(), ExactKnowledge.WORKSPACE, frozen.id(),
                frozen.baseSequence(), frozen.candidateSequence(), sha, epoch);
    }

    private static byte[] digest(String... parts) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(String.join("\n", parts).getBytes(UTF_8));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(PublicationErrorCode.UNAVAILABLE, PublicationErrorCode.UNAVAILABLE.message(), unavailable);
        }
    }

    private static BusinessException conflict() {
        return new BusinessException(PublicationErrorCode.CONFLICT);
    }

    private static void requireReason(String reason, PublicationErrorCode code) {
        if (reason == null || reason.isBlank() || reason.length() > MAX_REASON_LENGTH
                || reason.chars().anyMatch(Character::isISOControl)) throw new BusinessException(code);
    }

    private static void requireSameRequest(BatchPublicationStore.Recorded previous, byte[] requested) {
        if (!MessageDigest.isEqual(previous.requestSha(), requested)) throw conflict();
    }

    /** 重排沿用原事件编号，实际发送及消费状态从投影进度读取。 */
    public record RetryReceipt(long batchId, String eventId) {}

    /** 三个命令各有稳定审计标识，事件版本由共享 Schema 管理。 */
    public enum Action {
        PREPARE("EXPLORATION_BATCH_PREPARE", EventSchema.BATCH_PREPARED),
        PUBLISH("EXPLORATION_BATCH_PUBLISH", EventSchema.BATCH_PUBLISHED),
        WITHDRAW("EXPLORATION_BATCH_WITHDRAW", EventSchema.BATCH_WITHDRAWN);

        private final String auditCode;
        private final EventSchema schema;

        Action(String auditCode, EventSchema schema) {
            this.auditCode = auditCode;
            this.schema = schema;
        }
    }
}
