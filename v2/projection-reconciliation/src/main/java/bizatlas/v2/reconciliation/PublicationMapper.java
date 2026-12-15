package bizatlas.v2.reconciliation;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 仅读 Authority 专用单行契约视图；执行和补偿回执归对账服务独占。 */
@Mapper
interface PublicationMapper {
    PublicationHead head();
    void register(@Param("id") String id, @Param("slot") long slot, @Param("head") PublicationHead head,
                  @Param("command") PublicationChecks.Recheck command);
    PublicationHead frozen(@Param("id") String id);
    PublicationChecks.Recheck command(@Param("id") String id, @Param("lock") boolean lock);
    void expire(@Param("limit") int limit);
    String pending(@Param("limit") int limit);
    int claim(@Param("id") String id);
    int attempts(@Param("id") String id);
    int complete(@Param("id") String id, @Param("attempt") int attempt, @Param("state") String state,
                 @Param("counts") PublicationChecks.Counts counts);
}
