package bizatlas.v2.assistant.history;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 所有读语句都同时限定权威账号、空间与会话标识。 */
@Mapper
interface AssistantHistorySql {
    List<SessionRow> sessions(@Param("owner") Owner owner);
    SessionRow session(@Param("owner") Owner owner, @Param("id") String id);
    List<TurnRow> turns(@Param("owner") Owner owner, @Param("id") String id);

    record Owner(long spaceId, long accountId) {}
    record SessionRow(String id, String label, boolean archived) {}
    record TurnRow(String id, String question, String answer, String answerFormat, long elapsedMillis) {}
}
