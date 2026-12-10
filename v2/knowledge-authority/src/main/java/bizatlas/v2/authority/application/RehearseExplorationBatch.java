package bizatlas.v2.authority.application;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import bizatlas.v2.authority.GovernanceSandbox;
import bizatlas.v2.authority.application.MembershipRepository.GraphEdge;
import bizatlas.v2.authority.application.MembershipRepository.SearchRow;
import bizatlas.v2.authority.domain.IdentitySubject;

/** 仅在隔离环境对一份已审清单运行真实数据库装配，始终结束于回滚。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.batch-release", name = "enabled", havingValue = "true")
public class RehearseExplorationBatch {
    private final ReviewExplorationBatch review;
    private final GovernanceRepository governance;
    private final BatchReleaseRehearsal releases;
    private final String jdbc;

    public RehearseExplorationBatch(ReviewExplorationBatch review, GovernanceRepository governance,
                                   BatchReleaseRehearsal releases, @Value("${spring.datasource.url}") String jdbc) {
        this.review = review;
        this.governance = governance;
        this.releases = releases;
        this.jdbc = jdbc;
    }

    /** 先校验独立演练库并锁定回滚标记，成功或失败均回滚清单和行数据。 */
    @Transactional(timeout = 25)
    public Result execute(IdentitySubject caller, long batchId, String sha, boolean includeInputs) {
        GovernanceSandbox.requireBatchRehearsalDatabase(jdbc);
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        long baseEpoch = governance.lockPolicy();
        var approved = review.approvalForRehearsal(caller, batchId, sha);
        var assembled = releases.assemble(approved.actor(), approved.baseRelease(), approved.candidateRelease(),
                approved.payload(), includeInputs);
        return new Result(batchId, approved.baseRelease(), approved.candidateRelease(), sha, baseEpoch,
                assembled.counts(), assembled.inputs(), assembled.searchRows(), assembled.graphEdges());
    }

    public record Result(long id, long baseRelease, long candidateRelease, String sha256, long basePolicyEpoch,
                         BatchReleaseRehearsal.Counts assembled, BatchReleaseRehearsal.ProjectionInputs projectionInputs,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SearchRow> searchRows,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) List<GraphEdge> graphEdges) {}
}
