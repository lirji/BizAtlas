package bizatlas.v2.authority.infrastructure;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.WorkspaceAccounts;
import bizatlas.v2.authority.application.WorkspaceAccountStore;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.springframework.stereotype.Repository;

/** 授权写入同知识治理一样使用权威库的单一策略修订。 */
@Repository
class MySqlWorkspaceAccounts implements WorkspaceAccountStore {
    private final WorkspaceAccountMapper accounts;
    private final AuthorityMapper reads;
    private final GovernanceMapper policies;

    MySqlWorkspaceAccounts(WorkspaceAccountMapper accounts, AuthorityMapper reads, GovernanceMapper policies) {
        this.accounts = accounts;
        this.reads = reads;
        this.policies = policies;
    }

    @Override public long currentEpoch() { return reads.currentEpoch(); }
    @Override public Long planningHead(String workspace) { return accounts.planningHead(workspace); }
    @Override public Account boundAccount(IdentitySubject subject) {
        return accounts.boundAccount(subject.issuer().getBytes(UTF_8), subject.value().getBytes(UTF_8));
    }
    @Override public List<WorkspaceAccounts.Space> spaces(long accountId, String after, int limit) {
        return accounts.spaces(accountId, after, limit);
    }
    @Override public PlanningLane planningLane(IdentitySubject subject, String workspace, Long release) {
        return accounts.planningLane(subject.issuer().getBytes(UTF_8), subject.value().getBytes(UTF_8), workspace, release);
    }
    @Override public TeamMemoryMember teamMemoryMember(IdentitySubject subject, String workspace) {
        return accounts.teamMemoryMember(subject.issuer().getBytes(UTF_8), subject.value().getBytes(UTF_8), workspace);
    }
    @Override public List<String> readers(long workspaceId, String after, int limit) {
        return accounts.readers(workspaceId, after, limit);
    }
    @Override public Target readerTarget(Administrator actor, String issuer, String login) {
        return accounts.readerTarget(actor, issuer.getBytes(UTF_8), login);
    }
    @Override public Recorded previous(Administrator actor, String key) { return accounts.previous(actor, key); }
    @Override public int grantReader(long workspaceId, long accountId) { return accounts.grantReader(workspaceId, accountId); }
    @Override public int revokeReader(long workspaceId, long accountId) { return accounts.revokeReader(workspaceId, accountId); }
    @Override public int advancePolicy() { return policies.advancePolicy(); }
    @Override public int audit(Administrator actor, String key, byte[] digest, WorkspaceAccounts.ReaderChange change) {
        return accounts.audit(actor, key, digest, change);
    }
}
