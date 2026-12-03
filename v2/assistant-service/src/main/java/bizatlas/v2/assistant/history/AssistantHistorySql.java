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
    int create(@Param("owner") Owner owner, @Param("id") String id, @Param("label") String label);
    int archive(@Param("owner") Owner owner, @Param("id") String id);
    int rename(@Param("owner") Owner owner, @Param("id") String id, @Param("label") String label);
    RenameEvent priorRename(@Param("owner") Owner owner, @Param("id") String id, @Param("command") String command);
    int auditRename(@Param("owner") Owner owner, @Param("id") String id, @Param("command") String command, @Param("digest") byte[] digest);
    void audit(@Param("owner") Owner owner, @Param("id") String id, @Param("action") String action);
    SessionRow lockSession(@Param("owner") Owner owner, @Param("id") String id);
    TurnRow turn(@Param("owner") Owner owner, @Param("id") String id, @Param("turnId") String turnId);
    RequestRow request(@Param("id") String id, @Param("turnId") String turnId);
    void reserve(@Param("id") String id, @Param("turnId") String turnId, @Param("sha") byte[] sha,
                 @Param("lease") String lease);
    int finish(@Param("id") String id, @Param("turnId") String turnId, @Param("lease") String lease,
               @Param("state") String state);
    int cancel(@Param("id") String id, @Param("turnId") String turnId, @Param("state") String state);
    void saveTurn(@Param("id") String id, @Param("turn") TurnRow turn);
    void touch(@Param("owner") Owner owner, @Param("id") String id);
    List<String> earlierQuestions(@Param("owner") Owner owner, @Param("id") String id);

    record Owner(long spaceId, long accountId) {}
    record SessionRow(String id, String label, boolean archived) {}
    record RenameEvent(byte[] requestSha) {}
    record TurnRow(String id, String question, String answer, String answerFormat, long elapsedMillis) {}
    record RequestRow(byte[] inputSha, String state, String leaseToken, boolean leaseLive) {}
}
