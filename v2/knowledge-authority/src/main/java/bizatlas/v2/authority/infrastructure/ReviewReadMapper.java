package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.ReviewIntakeSource.Image;
import bizatlas.v2.authority.application.ReviewReadStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 审核的只读 SQL 均由知识权威库持有。 */
@Mapper
interface ReviewReadMapper extends ReviewReadStore {
    @Override
    List<Entry> queue(@Param("actor") Administrator actor);

    @Override
    List<Entry> history(@Param("actor") Administrator actor, @Param("draftId") String draftId);

    @Override
    Snapshot snapshot(@Param("actor") Administrator actor, @Param("reviewId") long reviewId);

    @Override
    List<Image> images(@Param("actor") Administrator actor, @Param("reviewId") long reviewId);

    @Override
    Preview image(@Param("actor") Administrator actor, @Param("reviewId") long reviewId, @Param("asset") String asset);

    @Override
    boolean issuedDraft(@Param("workspace") String workspace, @Param("exact") ExactKnowledge exact,
                        @Param("draftId") String draftId, @Param("revision") long revision);
}
