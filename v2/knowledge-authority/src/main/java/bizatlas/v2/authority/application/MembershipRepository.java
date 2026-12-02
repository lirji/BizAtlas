package bizatlas.v2.authority.application;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 读取成员权威所需的最小数据，不提供知识正文或可独立使用的授权令牌。 */
public interface MembershipRepository {
    /** 事务开始时读取快照中的策略修订。 */
    long snapshotEpoch();

    /** 响应前做持锁当前读，确保已提交撤回不会被旧快照掩盖。 */
    long currentEpoch();

    /** 核对活跃账号的空间级读取权限。 */
    boolean mayReadReference(String login);

    /** 固定到同一工作空间、频道、发行和知识修订。 */
    boolean isMember(ExactKnowledge reference);
}
