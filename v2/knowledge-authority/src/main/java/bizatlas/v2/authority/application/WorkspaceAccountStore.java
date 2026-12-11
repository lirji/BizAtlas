package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.IdentitySubject;

/** 权威库中的账号、有效成员和变更审计，按当前策略事务访问。 */
public interface WorkspaceAccountStore {
    /** 复用知识读路径的策略共享锁。 */
    long currentEpoch();
    Account boundAccount(IdentitySubject subject);
    List<WorkspaceAccounts.Space> spaces(long accountId, String after, int limit);
    /** 以同一个绑定主体和工作空间定位自身发行，回执不包含任何知识内容。 */
    PlanningLane planningLane(IdentitySubject subject, String workspace, Long release);
    /** 当前有效的全空间团队成员资格，领域治理职责不能代替成员授权。 */
    TeamMemoryMember teamMemoryMember(IdentitySubject subject, String workspace);
    Long planningHead(String workspace);
    List<String> readers(long workspaceId, String after, int limit);
    Target readerTarget(Administrator actor, String issuer, String login);
    Recorded previous(Administrator actor, String key);

    /** 只修改当前参考空间的全空间 READER 记录。 */
    int grantReader(long workspaceId, long accountId);
    int revokeReader(long workspaceId, long accountId);

    /** 策略修订和审计与授权同事务提交。 */
    int advancePolicy();
    int audit(Administrator actor, String key, byte[] digest, WorkspaceAccounts.ReaderChange change);

    record Account(long id, String login) {}
    record PlanningLane(String workspace, String account, Long release) {}
    record TeamMemoryMember(long workspaceId, long accountId, boolean mayShare) {}
    record Target(long accountId, boolean administrator, boolean reader, boolean grantable) {}
    record Recorded(byte[] requestSha, boolean granted, boolean changed, long policyEpoch) {}
}
