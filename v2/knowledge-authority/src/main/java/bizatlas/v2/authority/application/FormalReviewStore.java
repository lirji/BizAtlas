package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;

/** 正式复核使用权威库内的精确陈述、许可来源和追加审计。 */
public interface FormalReviewStore {
    /** 从原探索审核单解析精确知识版本，保持版本和人员归属。 */
    Candidate candidate(Administrator actor, long reviewId);

    /** 按原陈述和证据顺序返回候选材料，未获许可的引用保留为资格失败信号。 */
    List<Evidence> evidence(Administrator actor, long versionId);

    /** 收集精确关系、集合、依赖和当前许可，缺失时停止联合复核。 */
    FormalComposition composition(Administrator actor, Candidate candidate, FormalComposition.Selection selection);

    /** 在当前空间、操作类型和操作者的命令范围内恢复审计回执。 */
    Recorded command(Administrator actor, String action, String commandKey);

    /** 最新独立复核只有在评审者仍符合授权与人员约束时有效。 */
    Approval currentApproval(Administrator actor, long reviewId, String action);

    /** 最新组合提交的精确快照及提交者，可据此阻止本人复核自己的组合。 */
    Submission currentSubmission(Administrator actor, long reviewId, String action);

    /** 供审核详情链接该精确版本首次加入的正式清单。 */
    Long publishedSequence(Administrator actor, long versionId);

    /** 检查前一正式清单仍能由当前卡片用例整体承接。 */
    boolean mayCarryForward(Administrator actor, Candidate candidate);

    /** 在当前策略事务内保存正式清单与知识状态并返回序号。 */
    long publish(Administrator actor, Candidate candidate, FormalComposition composition, String reason);

    /** 追加具名操作理由和可重放回执，与业务提交保持原子。 */
    void audit(Administrator actor, FormalReview.Command command, FormalReview.Action action, byte[] digest,
               FormalReview.Receipt receipt, String evidenceDigest);

    record Candidate(long itemId, long versionId, long taxonomy, String author, String state, boolean current) {}
    record Evidence(long claimId, String key, String text, String level, Long sourceId,
                    String title, String url, String locator, String stance, boolean readable) {}
    record Recorded(byte[] digest, Long sequence) {}
    record Approval(String evidenceDigest) {}
    record Submission(long id, String person, String evidenceDigest, String relation, String bundle,
                      String additionalRelations, String additionalBundles) {}
}
