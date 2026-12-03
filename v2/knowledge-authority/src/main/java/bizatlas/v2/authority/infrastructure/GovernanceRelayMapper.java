package bizatlas.v2.authority.infrastructure;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 领取本领域出箱事件。数据库时间和租约令牌决定谁能保存投递回执。 */
@Mapper
interface GovernanceRelayMapper {
    GovernanceRelay.Event ready();
    int claim(@Param("eventId") String eventId, @Param("token") String token);
    int confirm(@Param("eventId") String eventId, @Param("token") String token);
    int retry(@Param("eventId") String eventId, @Param("token") String token);
    GovernanceRelay.Event published(@Param("eventId") String eventId);
    int registerReplay(@Param("commandId") String commandId, @Param("eventId") String eventId,
                       @Param("targetTopic") String targetTopic, @Param("reason") String reason);
    GovernanceRelay.Replay replay(@Param("commandId") String commandId);
    int claimReplay(@Param("commandId") String commandId, @Param("token") String token);
    int confirmReplay(@Param("commandId") String commandId, @Param("token") String token,
                      @Param("brokerMessageId") String brokerMessageId);
    int releaseReplay(@Param("commandId") String commandId, @Param("token") String token);
    int registerRecovery(@Param("commandId") String commandId, @Param("eventId") String eventId, @Param("reason") String reason);
    GovernanceRelay.RecoveryReceipt recovery(@Param("commandId") String commandId);
    Integer exhaustedAttempts(@Param("eventId") String eventId);
    int requeueExhausted(@Param("eventId") String eventId, @Param("attempts") int attempts);
    int finishRecovery(@Param("commandId") String commandId, @Param("attempts") int attempts);
}
