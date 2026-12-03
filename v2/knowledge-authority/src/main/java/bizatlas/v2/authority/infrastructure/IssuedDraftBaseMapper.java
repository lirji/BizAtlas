package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.IssuedDraftBaseStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 按精确发行、空间和治理快照查询可用基准。 */
@Mapper
interface IssuedDraftBaseMapper extends IssuedDraftBaseStore {
    @Override
    List<Member> available(@Param("workspaceId") long workspaceId, @Param("candidates") List<ExactKnowledge> candidates);
}
