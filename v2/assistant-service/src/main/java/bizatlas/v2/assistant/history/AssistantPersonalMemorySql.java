package bizatlas.v2.assistant.history;

import java.time.LocalDateTime;
import java.util.List;

import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 存储个人记忆的唯一修订，所有语句均由权威空间和账号限制。 */
@Mapper
interface AssistantPersonalMemorySql {
    List<Row> find(@Param("owner") Owner owner, @Param("query") String query, @Param("limit") int limit);
    List<Row> matching(@Param("owner") Owner owner, @Param("terms") List<String> terms, @Param("limit") int limit);
    Row lock(@Param("owner") Owner owner, @Param("id") String id);
    int create(@Param("owner") Owner owner, @Param("id") String id,
               @Param("category") String category, @Param("text") String text);
    int revise(@Param("owner") Owner owner, @Param("id") String id, @Param("expected") long expected,
               @Param("category") String category, @Param("text") String text);
    int forget(@Param("owner") Owner owner, @Param("id") String id, @Param("expected") long expected, @Param("digest") byte[] digest);
    List<Row> exact(@Param("owner") Owner owner, @Param("references") List<AssistantPersonalMemory.Reference> references);
    String lockCurrent(@Param("owner") Owner owner, @Param("reference") AssistantPersonalMemory.Reference reference);

    int countCurrent(@Param("owner") Owner owner, @Param("references") List<AssistantPersonalMemory.Reference> references);

    record Row(String id, String category, String text, long revision, boolean deleted, boolean unexpired,
               String sourceSessionId, String sourceTurnId, LocalDateTime validUntil) {}
}
