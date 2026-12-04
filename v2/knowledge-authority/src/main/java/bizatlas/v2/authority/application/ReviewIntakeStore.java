package bizatlas.v2.authority.application;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ReviewSubmission;

/** 审核库保存送审副本，自身无需访问生产表。 */
public interface ReviewIntakeStore {
    /** 从审计恢复已提交的幂等命令。 */
    Saved previous(Administrator actor, String command);

    /** 审核和冻结素材作为同一事务的受控记录。 */
    SubmitReview.Receipt save(Administrator actor, ReviewSubmission command, ReviewIntakeSource.Snapshot snapshot);

    record Saved(byte[] requestDigest, long reviewId, String draftId, long revision, String snapshotSha256, String domain) {}
}
