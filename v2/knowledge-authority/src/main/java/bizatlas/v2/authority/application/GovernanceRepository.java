package bizatlas.v2.authority.application;

import bizatlas.v2.authority.domain.IdentitySubject;

/** 审核撤回使用同一知识权威事务。只有该仓储写入状态、审计及出箱。 */
public interface GovernanceRepository {
    /** 与披露读的共享锁配对，让已提交撤回立即参与后续读取。 */
    long lockPolicy();

    /** 当前已绑定且具有参考空间管理权的人员。 */
    Administrator administrator(IdentitySubject subject);

    /** 按工作空间、操作者和幂等键查找已提交结果。 */
    Recorded previous(Administrator actor, String commandKey);

    /** 只查询操作者空间内的审核单及绑定的探索发行成员。 */
    Review review(Administrator actor, long reviewId);

    /** 带前置状态条件撤回审核单和知识精确版本。 */
    void revoke(Administrator actor, Review review, String reason);

    /** 增加策略修订并追加业务决定、审计和待发事件。 */
    void record(Administrator actor, Review review, String commandKey, byte[] digest,
                String reason, WithdrawReview.Receipt receipt);

    record Administrator(long workspaceId, long accountId, String personKey) {}
    record Recorded(byte[] requestSha, String eventId, long reviewId, String knowledgeId, long version,
                    long sequence, long epoch) {}
    record Review(long reviewId, String status, Long versionId, String knowledgeId, Long version, Long sequence) {}
}
