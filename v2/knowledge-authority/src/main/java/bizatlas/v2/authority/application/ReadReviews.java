package bizatlas.v2.authority.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.domain.PublicationErrorCode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import bizatlas.draft.DraftContent;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.application.ReviewIntakeSource.Image;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.domain.ReviewWithdrawal.ReviewState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 治理参与人只在当前权限的策略修订内取得本领域的冻结审核内容。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
public class ReadReviews {
    private final GovernanceRepository governance;
    private final MembershipRepository policy;
    private final ReviewReadStore reviews;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public ReadReviews(GovernanceRepository governance, MembershipRepository policy, ReviewReadStore reviews, ObjectMapper json,
                       PlatformTransactionManager manager) {
        this.governance = governance;
        this.policy = policy;
        this.reviews = reviews;
        this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(6);
    }

    /** 审核队列只包含当前仍可操作的审核单。 */
    public List<ReviewReadStore.Entry> queue(IdentitySubject subject) {
        return protect(subject, null, reviews::queue);
    }

    /** 从当前作者的草稿定位历史审核，按空间授权栅栏保护回执。 */
    public List<ReviewReadStore.Entry> history(IdentitySubject subject, String draftId) {
        return protect(subject, null, actor -> reviews.history(actor, draftId));
    }

    /** 详情保留冻结内容及首次纳入的精确出版引用。 */
    public Detail detail(IdentitySubject subject, long reviewId, boolean hasDecisionScope, boolean hasReleaseScope,
                         boolean hasWithdrawScope) {
        return protect(subject, reviewId, actor -> {
            var snapshot = reviews.snapshot(actor, reviewId);
            if (snapshot == null) {
                return null;
            }
            var ref = snapshot.sequence() == null ? null : new ExactKnowledge(snapshot.sequence(), snapshot.knowledgeId(), snapshot.version());
            var base = snapshot.baseSequence() == null ? null : new ExactKnowledge(snapshot.baseSequence(), snapshot.baseId(), snapshot.baseVersion());
            var content = json.readValue(snapshot.payload(), DraftContent.class);
            if (content == null) {
                throw new Rejected(PublicationErrorCode.UNAVAILABLE);
            }
            boolean awaiting = ReviewDecision.awaitingDecision(snapshot.status());
            boolean approved = ReviewDecision.Action.APPROVE.status.equals(snapshot.status());
            boolean mayDecide = hasDecisionScope && (awaiting || approved)
                    && governance.reviewActor(subject, reviewId, ReviewDuty.DECIDE, false) != null;
            boolean mayPublish = (hasReleaseScope || hasWithdrawScope)
                    && governance.reviewActor(subject, reviewId, ReviewDuty.PUBLISH, false) != null;
            var eligibility = mayDecide && awaiting
                    ? governance.reviewForDecision(actor, reviewId) : null;
            return new Detail(snapshot.reviewId(), snapshot.draftId(), snapshot.revision(), snapshot.status(), snapshot.reason(),
                    snapshot.submittedAt(), content, reviews.images(actor, reviewId), base, ref,
                    eligibility != null && !eligibility.approvalBlocked(), mayDecide,
                    mayPublish && hasReleaseScope && approved,
                    mayPublish && hasWithdrawScope && ref != null && ReviewState.RELEASED.code.equals(snapshot.status()));
        });
    }

    /** 图片可见性不继承源工作稿变化，按原审核素材授权。 */
    public ReviewReadStore.Preview preview(IdentitySubject subject, long reviewId, String asset) {
        return protect(subject, reviewId, actor -> reviews.image(actor, reviewId, asset));
    }

    private <T> T protect(IdentitySubject subject, Long reviewId, Function<Administrator, T> load) {
        for (int attempt = 0; attempt < 2; attempt++) {
            var result = Objects.requireNonNull(transaction.execute(status -> {
                long epoch = policy.snapshotEpoch();
                var actor = governance.reviewActor(subject, reviewId, ReviewDuty.READ, false);
                T value = actor == null ? null : load.apply(actor);
                return new Checked<>(actor != null, value, epoch == policy.currentEpoch());
            }));
            if (result.current()) {
                if (!result.authorized()) {
                    throw new Rejected(PublicationErrorCode.FORBIDDEN);
                }
                if (result.value() == null) {
                    throw new Rejected(PublicationErrorCode.MISSING);
                }
                return result.value();
            }
        }
        throw new Rejected(PublicationErrorCode.UNAVAILABLE);
    }

    public record Detail(long reviewId, String draftId, long revision, String status, String reason, LocalDateTime submittedAt,
                         DraftContent content, List<Image> images, ExactKnowledge base, ExactKnowledge published,
                         boolean mayApprove, boolean mayReject, boolean mayRelease, boolean mayWithdraw) {}
    private record Checked<T>(boolean authorized, T value, boolean current) {}

    /** 区分审核权限、无匹配快照和授权服务不稳定。 */
    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode error) {
            super(error);
        }
    }
}
