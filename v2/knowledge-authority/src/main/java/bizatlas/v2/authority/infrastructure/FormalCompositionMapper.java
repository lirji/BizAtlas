package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.FormalComposition;
import bizatlas.v2.authority.application.FormalReviewStore.Candidate;
import bizatlas.v2.authority.application.FormalReviewStore.Evidence;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 读取当前探索候选及正式依赖，并在同一个权威事务中冻结精确集合。 */
@Mapper
interface FormalCompositionMapper {
    FormalComposition.Relation relation(@Param("actor") Administrator actor, @Param("c") Candidate candidate,
                                       @Param("ref") ExactKnowledge reference, @Param("channel") String channel);
    FormalComposition.Bundle bundle(@Param("actor") Administrator actor, @Param("c") Candidate candidate,
                                   @Param("ref") ExactKnowledge reference, @Param("channel") String channel);
    List<Evidence> evidence(@Param("actor") Administrator actor, @Param("relations") List<Long> relations,
                            @Param("bundles") List<Long> bundles);
    List<FormalComposition.Entry> entries(@Param("actor") Administrator actor, @Param("c") Candidate candidate,
            @Param("bundle") long bundle, @Param("relations") List<Long> relations, @Param("channel") String channel);

    int publishRelation(@Param("actor") Administrator actor, @Param("id") long id);
    int publishBundle(@Param("actor") Administrator actor, @Param("id") long id);
    int includeRelation(@Param("manifest") long manifest, @Param("id") long id);
    int includeBundle(@Param("manifest") long manifest, @Param("id") long id);
    int copyRelations(@Param("from") long from, @Param("to") long to);
    int copyBundles(@Param("from") long from, @Param("to") long to);
    int record(@Param("actor") Administrator actor, @Param("type") String type, @Param("id") long id,
               @Param("decision") String decision, @Param("reason") String reason);
}
