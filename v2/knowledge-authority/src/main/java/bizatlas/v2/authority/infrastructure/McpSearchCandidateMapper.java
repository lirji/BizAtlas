package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.McpSearchCandidateStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 按显式发行及专题条件核对精确候选。 */
@Mapper
interface McpSearchCandidateMapper extends McpSearchCandidateStore {
    @Override
    List<Card> verify(@Param("sequence") long sequence, @Param("topic") String topic,
                      @Param("selected") List<ExactKnowledge> selected);
    @Override List<Card> browse(@Param("sequence") long sequence, @Param("topic") String topic, @Param("limit") int limit);
    @Override List<FacetValue> facetValues(@Param("sequence") long sequence, @Param("versions") List<Long> versions,
                                           @Param("limit") int limit);
}
