package bizatlas.v2.assistant.history;

import java.time.LocalDateTime;
import java.util.List;

import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 只存精确来源指针，列表只展开仍有效的共享修订。 */
@Mapper
interface AssistantTeamMemorySql {
    List<Row> visible(@Param("team") long team, @Param("after") String after, @Param("limit") int limit);
    Share lock(@Param("team") long team, @Param("id") String id);
    int create(@Param("team") long team, @Param("id") String id, @Param("owner") Owner owner,
               @Param("reference") AssistantPersonalMemory.Reference reference);
    int revoke(@Param("team") long team, @Param("id") String id);

    record Row(String id, String sourceId, long sourceRevision, String category, String text,
               long accountId, LocalDateTime sharedAt) {}
    record Share(long sourceSpaceId, long sourceAccountId, String sourceId, long sourceRevision, boolean revoked) {}
}
