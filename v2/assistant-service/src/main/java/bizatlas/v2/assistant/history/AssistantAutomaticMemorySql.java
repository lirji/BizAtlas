package bizatlas.v2.assistant.history;

import java.time.LocalDateTime;
import java.util.List;

import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 自动记忆设置、待审正文和异常重放凭据共享个人记忆所属的本地事务。 */
@Mapper
interface AssistantAutomaticMemorySql {
    Policy settings(@Param("owner") Owner owner);
    int ensureSettings(@Param("owner") Owner owner);
    Policy lockSettings(@Param("owner") Owner owner);
    int changeSettings(@Param("owner") Owner owner, @Param("expected") long expected, @Param("enabled") boolean enabled);

    List<CandidateRow> pending(@Param("owner") Owner owner, @Param("limit") int limit);
    int pendingCount(@Param("owner") Owner owner);
    CandidateRow candidate(@Param("owner") Owner owner, @Param("id") String id);
    int addCandidate(@Param("owner") Owner owner, @Param("id") String id, @Param("session") String session,
                     @Param("turn") String turn, @Param("category") String category, @Param("body") String body,
                     @Param("topic") byte[] topic, @Param("digest") byte[] digest, @Param("days") int days);
    int settle(@Param("owner") Owner owner, @Param("id") String id, @Param("state") String state,
               @Param("confirmed") AssistantPersonalMemory.Reference confirmed, @Param("decision") byte[] decision);
    int expireCandidates(@Param("owner") Owner owner);
    int suppressCandidates(@Param("owner") Owner owner, @Param("session") String session);
    int scrubOnForget(@Param("owner") Owner owner, @Param("id") String id, @Param("digest") byte[] digest);
    int forgotten(@Param("owner") Owner owner, @Param("digest") byte[] digest);

    int markConfirmed(@Param("owner") Owner owner, @Param("id") String id, @Param("expected") long expected,
                      @Param("sourceSession") String sourceSession, @Param("sourceTurn") String sourceTurn,
                      @Param("topic") byte[] topic, @Param("days") Integer days);

    record Policy(boolean enabled, long revision) {}
    record CandidateRow(String id, String category, String body, byte[] topicKey, String sourceSessionId,
                        String sourceTurnId, LocalDateTime expiresAt, boolean active, String state, String conflictId,
                        Long conflictRevision, String confirmedId, Long confirmedRevision, byte[] decisionDigest) {}
}
