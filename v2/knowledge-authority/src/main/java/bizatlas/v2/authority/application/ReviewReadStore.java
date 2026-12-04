package bizatlas.v2.authority.application;

import java.time.LocalDateTime;
import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.ReviewIntakeSource.Image;
import bizatlas.v2.authority.domain.ExactKnowledge;

/** 审核过程只读访问授权空间内的冻结快照和素材。 */
public interface ReviewReadStore {
    /** 查看当前空间待处理的送审及已批准记录。 */
    List<Entry> queue(Administrator actor);

    /** 只列出当前作者这份草稿的冻结历史，包含已终止的审核记录。 */
    List<Entry> history(Administrator actor, String draftId);

    /** 读取一份精确历史审核的原始副本。 */
    Snapshot snapshot(Administrator actor, long reviewId);

    /** 按送审时的素材集合读取许可记录。 */
    List<Image> images(Administrator actor, long reviewId);

    /** 精确图片必须属于该次冻结快照。 */
    Preview image(Administrator actor, long reviewId, String asset);

    /** 任务已关联草稿时，核对选中版本正是该冻结工作稿修订的发行产物。 */
    boolean issuedDraft(String workspace, ExactKnowledge exact, String draftId, long revision);

    record Entry(long reviewId, String draftId, long revision, String status, String title, LocalDateTime submittedAt) {}
    record Snapshot(long reviewId, String draftId, long revision, String status, String reason, String payload,
                    Long sequence, String knowledgeId, Long version, Long baseSequence, String baseId,
                    Long baseVersion, LocalDateTime submittedAt) {}
    record Preview(byte[] bytes) {}
}
