package bizatlas.v2.authority.application;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReferenceIllustration;

/** 读取成员权威所需的最小数据，不提供知识正文或可独立使用的授权令牌。 */
public interface MembershipRepository {
    /** 事务开始时读取快照中的策略修订。 */
    long snapshotEpoch();

    /** 响应前做持锁当前读，确保已提交撤回不会被旧快照掩盖。 */
    long currentEpoch();

    /** 核对受信身份绑定及活跃账号的空间级读取权限。 */
    boolean mayReadReference(IdentitySubject subject);

    /** 固定到同一工作空间、频道、发行和知识修订。 */
    boolean isMember(ExactKnowledge reference);

    /** 确认同一发行内的关系编号、修订、有效时间和两个有向端点。 */
    boolean isEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target);

    /** 在同一发行的阅读集合中核对图片精确归属及允许用途。 */
    boolean isReferenceIllustration(ReferenceIllustration illustration);

    /** 装载发行固定到该知识版本的公式定义，缺失返回空。 */
    String calculationDefinition(ExactKnowledge reference);
}
