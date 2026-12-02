package bizatlas.v2.authority.application;

import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReviewDecision;

/** 审核决定与撤回共用知识权威事务。仓储统一写入约定的状态和审计。 */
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

    /** 从保留的审计回执恢复批准和退回结果。 */
    RecordedDecision previousDecision(Administrator actor, String commandKey);

    /** 同时检查送审素材的完整性以及外部授权素材的独立审核约束。 */
    ReviewForDecision reviewForDecision(Administrator actor, long reviewId);

    /** 有条件地修改审核状态并记录该命令的结果。 */
    void recordDecision(Administrator actor, ReviewDecision command, String from, byte[] digest, DecideReview.Receipt receipt);

    record Administrator(long workspaceId, long accountId, String personKey) {}
    record Recorded(byte[] requestSha, String eventId, long reviewId, String knowledgeId, long version,
                    long sequence, long epoch) {}
    record Review(long reviewId, String status, Long versionId, String knowledgeId, Long version, Long sequence) {}
    record RecordedDecision(byte[] digest, String status, String reason) {}
    record ReviewForDecision(String status, boolean approvalBlocked) {}
}
