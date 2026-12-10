package bizatlas.v2.authority.application;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;

/** 参考空间批次审核的持久化边界，所存候选字节在送审后不可变。 */
public interface BatchReviewStore {
    Long current(Administrator actor);

    Entry bySubmission(Administrator actor, String key);

    Entry byDecision(Administrator actor, String key);

    Entry byId(Administrator actor, long id);

    byte[] payload(Administrator actor, long id);

    long add(Administrator actor, String key, long base, long candidate, byte[] sha, byte[] payload);

    boolean decide(Administrator actor, long id, String key, String status, String reason);

    /** 审核元数据供用例比较，正文使用独立精确读取路径。 */
    record Entry(long id, long baseSequence, long candidateSequence, byte[] payloadSha, String authorPersonKey,
                 String status, String reviewReason) {}
}
