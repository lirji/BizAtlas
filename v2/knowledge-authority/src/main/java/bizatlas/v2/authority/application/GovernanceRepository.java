package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.application.OrganizationAccounts.Role;

/** 审核决定与撤回共用知识权威事务。仓储统一写入约定的状态和审计。 */
public interface GovernanceRepository {
    /** 与披露读的共享锁配对，让已提交撤回立即参与后续读取。 */
    long lockPolicy();

    /** 当前已绑定且具有参考空间管理权的人员。 */
    Administrator administrator(IdentitySubject subject);

    /** 按冻结审核单的领域复核当前职责。联合编排需要能覆盖全部成员的全域授权。 */
    default Administrator reviewActor(IdentitySubject subject, Long reviewId, ReviewDuty duty, boolean wholeWorkspace) {
        return reviewActor(subject, ExactKnowledge.WORKSPACE, reviewId, duty, wholeWorkspace);
    }

    Administrator reviewActor(IdentitySubject subject, String workspace, Long reviewId, ReviewDuty duty, boolean wholeWorkspace);

    /** 团队的送审与任务验收都要求操作者当前仍有该领域的内容责任。 */
    Administrator contentOwner(IdentitySubject subject, String workspace, String domain);

    /** 用途与角色的映射由权威服务维护，令牌 scope 仍在 HTTP 入口独立检查。 */
    enum ReviewDuty {
        READ(List.of(Role.CONTENT_OWNER, Role.REVIEWER, Role.PUBLISHER)),
        SUBMIT(List.of(Role.CONTENT_OWNER)),
        DECIDE(List.of(Role.REVIEWER)),
        PUBLISH(List.of(Role.PUBLISHER));

        private final List<Role> roles;

        ReviewDuty(List<Role> roles) { this.roles = roles; }

        public List<String> codes() { return roles.stream().map(Role::code).toList(); }
    }

    /** 按工作空间、操作者和幂等键查找已提交结果。 */
    Recorded previous(Administrator actor, String commandKey, boolean reference);

    /** 只查询操作者空间内的审核单及绑定的探索发行成员。 */
    Review review(Administrator actor, long reviewId);

    /** 带前置状态条件撤回审核单和知识精确版本。 */
    void revoke(Administrator actor, Review review, String reason);

    /** 增加策略修订并追加业务决定、审计和待发事件。 */
    void record(Administrator actor, Review review, String commandKey, byte[] digest,
                String reason, WithdrawReview.Receipt receipt, boolean reference);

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
    record ReviewForDecision(String status, boolean approvalBlocked, boolean sameTeamAuthor) {}
}
