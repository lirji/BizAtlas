package bizatlas.v2.authority.application;

import java.util.function.Function;

import bizatlas.draft.DraftContent;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReviewRelease;

/** 正式安装探索清单所需的读写集合均属于知识权威库。 */
public interface PublishedReviewStore {
    /** 固定发布时使用的审核正文、素材及精确起草基准。 */
    Candidate candidate(Administrator actor, long reviewId);

    /** 查当前探索清单及它所属的分类内容。 */
    Head head(Administrator actor);

    /** 复核旧稿基准仍属于同一精确发行，类型及状态有效。 */
    boolean validBase(Administrator actor, Candidate candidate, String type);

    /** 在同一事务保存新知识修订、完整清单、审核与投递回执。 */
    PublishReview.Receipt install(Administrator actor, Candidate candidate, Head head, DraftContent content,
                                  ReviewRelease command, long epoch, Function<ExactKnowledge, String> teamCatalog);

    record Head(long manifestId, long sequence, long taxonomyId, String catalog) {}
    record Candidate(long reviewId, long authorId, String draftId, String status, String payload, String assets,
                     Long baseVersionId, Long baseRelease, String baseKnowledgeId, boolean assetsComplete) {}
}
