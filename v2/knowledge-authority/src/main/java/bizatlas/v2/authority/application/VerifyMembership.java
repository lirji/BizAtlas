package bizatlas.v2.authority.application;

import java.util.Objects;

import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 复用 V1 的策略修订不变量，先读业务快照，最后用同库共享锁确认修订。 */
@Service
public class VerifyMembership {
    private final MembershipRepository repository;
    private final TransactionTemplate transaction;

    public VerifyMembership(MembershipRepository repository, PlatformTransactionManager manager) {
        this.repository = repository;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setReadOnly(true);
        transaction.setTimeout(6);
    }

    /** 单次并发变更时重试。持续变化时交付受控不可用，不泄漏未验证状态。 */
    public Decision verify(String login, ExactKnowledge reference) {
        for (int attempt = 0; attempt < 2; attempt++) {
            var checked = Objects.requireNonNull(transaction.execute(status -> {
                long epoch = repository.snapshotEpoch();
                Decision decision = Decision.FORBIDDEN;
                if (repository.mayReadReference(login)) {
                    decision = repository.isMember(reference) ? Decision.MEMBER : Decision.ABSENT;
                }
                return new Result(decision, epoch == repository.currentEpoch());
            }));
            if (checked.valid()) {
                return checked.decision();
            }
        }
        return Decision.UNAVAILABLE;
    }

    public enum Decision { MEMBER, ABSENT, FORBIDDEN, UNAVAILABLE }
    private record Result(Decision decision, boolean valid) {}
}
