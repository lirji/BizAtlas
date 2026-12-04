package bizatlas.v2.authority.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.domain.PublicationErrorCode;

import java.security.MessageDigest;

import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.domain.ReviewDecision.Action;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 管理权、独立素材审核及审计回执共用当前知识写事务。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
public class DecideReview {
    private final GovernanceRepository store;

    public DecideReview(GovernanceRepository store) {
        this.store = store;
    }

    /** 对已提交的操作仅重放原回执，回读时仍需要当前领域审核职责。 */
    @Transactional(timeout = 8)
    public Receipt execute(IdentitySubject owner, String workspace, ReviewDecision command) {
        store.lockPolicy();
        var actor = store.reviewActor(owner, workspace, command.reviewId(), ReviewDuty.DECIDE, false);
        if (actor == null) {
            throw new Rejected(PublicationErrorCode.FORBIDDEN);
        }
        String key = command.key().toString();
        byte[] digest = command.requestDigest();
        var previous = store.previousDecision(actor, key);
        if (previous != null) {
            if (!MessageDigest.isEqual(previous.digest(), digest)) {
                throw new Rejected(PublicationErrorCode.CONFLICT);
            }
            return new Receipt(command.reviewId(), previous.status(), previous.reason());
        }
        var review = store.reviewForDecision(actor, command.reviewId());
        if (review == null) {
            throw new Rejected(PublicationErrorCode.MISSING);
        }
        if (!command.canApplyTo(review.status())) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        if (command.action() == Action.APPROVE && review.sameTeamAuthor()) {
            throw new Rejected(PublicationErrorCode.FORBIDDEN);
        }
        if (command.action() == Action.APPROVE && review.approvalBlocked()) {
            throw new Rejected(PublicationErrorCode.REVIEW_ASSETS);
        }
        var receipt = new Receipt(command.reviewId(), command.action().status, command.reason());
        store.recordDecision(actor, command, review.status(), digest, receipt);
        return receipt;
    }

    public record Receipt(long reviewId, String status, String reason) {}

    /** HTTP 层按稳定业务原因返回受控拒绝。 */
    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode error) {
            super(error);
        }
    }
}
