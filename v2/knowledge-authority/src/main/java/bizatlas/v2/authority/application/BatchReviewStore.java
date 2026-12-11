package bizatlas.v2.authority.application;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;

/** 参考空间批次审核的持久化边界，所存候选字节在送审后不可变。 */
public interface BatchReviewStore {
    Long current(Administrator actor);

    /** 已发行编号永久占用，包括已经撤回的发行。 */
    long highestIssued(Administrator actor);

    Entry bySubmission(Administrator actor, String key);

    Entry byDecision(Administrator actor, String key);

    Entry byId(Administrator actor, long id);

    byte[] payload(Administrator actor, long id);

    long add(Administrator actor, String key, long base, long candidate, byte[] sha, byte[] payload);

    boolean decide(Administrator actor, long id, String key, String status, String reason);

    /** 冻结个人确认及本人提交的 AI 辅助材料，保留独立复核账号为空。 */
    boolean decidePersonally(Administrator actor, long id, String key, String status, String reason,
                             byte[] qualitySha, String qualityReport);

    /** 放行前，以冻结审核人当前仍有效的绑定和职责复核审核资格。 */
    boolean hasActiveReviewer(Administrator actor, long id);

    /** 放行前按已记录的个人账号、实际人员和当前全域管理职责重验质量材料。 */
    boolean hasActivePersonalConfirmer(Administrator actor, long id);

    /** 审核元数据供用例比较，正文使用独立精确读取路径。 */
    record Entry(long id, long baseSequence, long candidateSequence, byte[] payloadSha, String authorPersonKey,
                 String status, String reviewReason, String reviewMode, String personalQualityReport) {}
}
