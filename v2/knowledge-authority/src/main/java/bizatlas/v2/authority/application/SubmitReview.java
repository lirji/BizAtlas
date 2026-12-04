package bizatlas.v2.authority.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.domain.PublicationErrorCode;

import java.security.MessageDigest;
import java.util.Objects;

import bizatlas.draft.DraftContentRules;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReviewSubmission;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 从独立生产服务取证，再在治理库冻结一份可持续审批的副本。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority", name = {"governance.enabled", "review-intake.enabled"}, havingValue = "true")
public class SubmitReview {
    private final GovernanceRepository governance;
    private final ReviewIntakeSource source;
    private final ReviewIntakeStore store;
    private final TransactionTemplate transaction;

    public SubmitReview(GovernanceRepository governance, ReviewIntakeSource source, ReviewIntakeStore store,
                        PlatformTransactionManager manager) {
        this.governance = governance;
        this.source = source;
        this.store = store;
        this.transaction = new TransactionTemplate(manager);
        transaction.setTimeout(10);
    }

    /** 初查重放后在事务外读取生产服务，落库前再核查一次当前作者权限。 */
    public Receipt execute(IdentitySubject subject, String workspace, ReviewSubmission command, String token) {
        var previous = transaction.execute(status -> replay(subject, workspace, authorize(subject, workspace, null), command));
        if (previous != null) {
            return previous;
        }
        var snapshot = source.read(workspace, command, token);
        try {
            DraftContentRules.requireComplete(DraftContentRules.checked(snapshot.content()));
        } catch (DraftContentRules.Invalid invalid) {
            throw new Rejected(PublicationErrorCode.INCOMPLETE);
        }
        return Objects.requireNonNull(transaction.execute(status -> {
            var actor = authorize(subject, workspace, snapshot.content().domain());
            // 其他请求可能在生产跨服务读取期间已保存同键快照。持锁二查只提交一次。
            var replay = replay(subject, workspace, actor, command);
            return replay == null ? store.save(actor, command, snapshot) : replay;
        }));
    }

    private GovernanceRepository.Administrator authorize(IdentitySubject subject, String workspace, String domain) {
        governance.lockPolicy();
        var actor = ExactKnowledge.WORKSPACE.equals(workspace) ? governance.administrator(subject)
                : governance.contentOwner(subject, workspace, domain);
        if (actor == null) {
            throw new Rejected(PublicationErrorCode.FORBIDDEN);
        }
        return actor;
    }

    private Receipt replay(IdentitySubject subject, String workspace, GovernanceRepository.Administrator actor, ReviewSubmission command) {
        var previous = store.previous(actor, command.key().toString());
        if (previous == null) {
            return null;
        }
        if (!ExactKnowledge.WORKSPACE.equals(workspace)) authorize(subject, workspace, previous.domain());
        if (!MessageDigest.isEqual(previous.requestDigest(), command.requestDigest())) {
            throw new Rejected(PublicationErrorCode.CONFLICT);
        }
        return new Receipt(previous.reviewId(), previous.draftId(), previous.revision(), previous.snapshotSha256());
    }

    public record Receipt(long reviewId, String draftId, long revision, String snapshotSha256) {}

    /** 适配器只暴露稳定业务结果，撤销其他失败产生的中间写入。 */
    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode error) {
            super(error);
        }

        public Rejected(PublicationErrorCode error, Throwable cause) {
            super(error, error.message(), cause);
        }
    }
}
