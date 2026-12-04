package bizatlas.v2.authority.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.domain.PublicationErrorCode;

import java.security.MessageDigest;
import java.util.UUID;

import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReviewWithdrawal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 已发行的编辑审核撤回后保留历史清单，以策略修订阻止继续披露。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
public class WithdrawReview {
    private final GovernanceRepository store;

    public WithdrawReview(GovernanceRepository store) {
        this.store = store;
    }

    /** 同一事务提交状态、授权修订和待发事件。重复命令仍核验当前操作者权限。 */
    @Transactional(timeout = 8)
    public Receipt execute(IdentitySubject subject, String workspace, ReviewWithdrawal command) {
        long epoch = store.lockPolicy();
        boolean reference = ExactKnowledge.WORKSPACE.equals(workspace);
        var actor = store.reviewActor(subject, workspace, command.reviewId(), ReviewDuty.PUBLISH, false);
        if (actor == null) {
            throw new Rejected(PublicationErrorCode.FORBIDDEN);
        }
        String key = command.key().toString();
        byte[] digest = command.requestDigest();
        var previous = store.previous(actor, key, reference);
        if (previous != null) {
            if (!MessageDigest.isEqual(previous.requestSha(), digest)) {
                throw new Rejected(PublicationErrorCode.CONFLICT);
            }
            return new Receipt(previous.eventId(), previous.reviewId(), previous.knowledgeId(), previous.version(),
                    previous.sequence(), previous.epoch());
        }
        var review = store.review(actor, command.reviewId());
        if (review == null) {
            throw new Rejected(PublicationErrorCode.MISSING);
        }
        if (!ReviewWithdrawal.ReviewState.RELEASED.code.equals(review.status()) || review.versionId() == null
                || review.sequence() == null || review.knowledgeId() == null || review.version() == null) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        store.revoke(actor, review, command.reason());
        var receipt = new Receipt(UUID.randomUUID().toString(), review.reviewId(), review.knowledgeId(),
                review.version(), review.sequence(), Math.incrementExact(epoch));
        store.record(actor, review, key, digest, command.reason(), receipt, reference);
        return receipt;
    }

    public record Receipt(String eventId, long reviewId, String knowledgeId, long version, long sequence, long policyEpoch) {}

    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode error) {
            super(error);
        }
    }
}
