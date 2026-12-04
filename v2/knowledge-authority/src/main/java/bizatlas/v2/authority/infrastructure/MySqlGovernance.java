package bizatlas.v2.authority.infrastructure;

import bizatlas.contract.error.SystemException;

import static java.nio.charset.StandardCharsets.UTF_8;

import bizatlas.v2.authority.application.DecideReview;
import bizatlas.v2.authority.application.GovernanceRepository;
import bizatlas.v2.authority.application.WithdrawReview;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.application.WithdrawReview.Rejected;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.domain.ReviewWithdrawal.ReviewState;
import org.springframework.stereotype.Repository;

/** 使用 V1 兼容的审核与治理记录，在隔离 V2 数据库追加可靠消息。 */
@Repository
class MySqlGovernance implements GovernanceRepository {
    private static final String EVENT_TYPE = "KnowledgeVersionWithdrawn.v1";
    private static final String AUDIT_ACTION = "EDITOR_REVIEW_WITHDRAW";
    private final GovernanceMapper mapper;

    MySqlGovernance(GovernanceMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public long lockPolicy() {
        return mapper.lockPolicy();
    }

    @Override
    public Administrator administrator(IdentitySubject subject) {
        return mapper.administrator(subject.issuer().getBytes(UTF_8), subject.value().getBytes(UTF_8), ExactKnowledge.WORKSPACE);
    }

    @Override
    public Administrator reviewActor(IdentitySubject subject, String workspace, Long reviewId, ReviewDuty duty, boolean wholeWorkspace) {
        return mapper.reviewActor(subject.issuer().getBytes(UTF_8), subject.value().getBytes(UTF_8),
                workspace, reviewId, duty.codes(), wholeWorkspace, null);
    }

    @Override
    public Administrator contentOwner(IdentitySubject subject, String workspace, String domain) {
        return mapper.reviewActor(subject.issuer().getBytes(UTF_8), subject.value().getBytes(UTF_8),
                workspace, null, ReviewDuty.SUBMIT.codes(), false, domain);
    }

    @Override
    public Recorded previous(Administrator actor, String commandKey, boolean reference) {
        return reference ? mapper.previous(actor, commandKey) : mapper.previousPrivate(actor, commandKey);
    }

    @Override
    public Review review(Administrator actor, long reviewId) {
        return mapper.review(actor, reviewId, ExactKnowledge.CHANNEL);
    }

    @Override
    public void revoke(Administrator actor, Review review, String reason) {
        if (mapper.transitionReview(actor, review.reviewId(), ReviewState.RELEASED.code, ReviewState.WITHDRAWN.code, reason) != 1
                || mapper.withdrawVersion(review, ReviewState.WITHDRAWN.code) != 1) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
    }

    @Override
    public void record(Administrator actor, Review review, String key, byte[] digest, String reason,
                       WithdrawReview.Receipt receipt, boolean reference) {
        var event = new GovernanceMapper.EventReceipt(receipt.eventId(), receipt.reviewId(), receipt.knowledgeId(),
                receipt.version(), receipt.sequence(), receipt.policyEpoch());
        if (mapper.advancePolicy() != 1 || mapper.addDecision(actor, review.versionId(), ReviewState.WITHDRAWN.code, reason) != 1
                || mapper.audit(actor, key, digest, AUDIT_ACTION, event) != 1
                || reference && mapper.outbox(actor, key, digest, EVENT_TYPE, event) != 1) {
            throw new SystemException(PublicationErrorCode.WITHDRAWAL_RECEIPT_INCOMPLETE);
        }
    }

    @Override
    public RecordedDecision previousDecision(Administrator actor, String commandKey) {
        return mapper.previousDecision(actor, commandKey);
    }

    @Override
    public ReviewForDecision reviewForDecision(Administrator actor, long reviewId) {
        return mapper.reviewForDecision(actor, reviewId);
    }

    @Override
    public void recordDecision(Administrator actor, ReviewDecision command, String from, byte[] digest,
                               DecideReview.Receipt receipt) {
        if (mapper.transitionReview(actor, command.reviewId(), from, receipt.status(), receipt.reason()) != 1) {
            throw new DecideReview.Rejected(PublicationErrorCode.CONFLICT);
        }
        if (mapper.auditDecision(actor, command.key().toString(), digest, command.action().auditCode, receipt) != 1) {
            throw new SystemException(PublicationErrorCode.DECISION_RECEIPT_INCOMPLETE);
        }
    }
}
