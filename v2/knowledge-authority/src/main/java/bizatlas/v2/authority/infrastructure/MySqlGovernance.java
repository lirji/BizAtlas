package bizatlas.v2.authority.infrastructure;

import static java.nio.charset.StandardCharsets.UTF_8;

import bizatlas.v2.authority.application.GovernanceRepository;
import bizatlas.v2.authority.application.WithdrawReview;
import bizatlas.v2.authority.application.WithdrawReview.Problem;
import bizatlas.v2.authority.application.WithdrawReview.Rejected;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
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
    public Recorded previous(Administrator actor, String commandKey) {
        return mapper.previous(actor, commandKey);
    }

    @Override
    public Review review(Administrator actor, long reviewId) {
        return mapper.review(actor, reviewId, ExactKnowledge.CHANNEL);
    }

    @Override
    public void revoke(Administrator actor, Review review, String reason) {
        if (mapper.withdrawReview(actor, review, ReviewState.RELEASED.code, ReviewState.WITHDRAWN.code, reason) != 1
                || mapper.withdrawVersion(review, ReviewState.WITHDRAWN.code) != 1) {
            throw new Rejected(Problem.CONFLICT);
        }
    }

    @Override
    public void record(Administrator actor, Review review, String key, byte[] digest, String reason,
                       WithdrawReview.Receipt receipt) {
        if (mapper.advancePolicy() != 1 || mapper.addDecision(actor, review, ReviewState.WITHDRAWN.code, reason) != 1
                || mapper.audit(actor, key, digest, AUDIT_ACTION, receipt) != 1
                || mapper.outbox(actor, key, digest, EVENT_TYPE, receipt) != 1) {
            throw new IllegalStateException("未能保存完整的治理撤回回执");
        }
    }
}
