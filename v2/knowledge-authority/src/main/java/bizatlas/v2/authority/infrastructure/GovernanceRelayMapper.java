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
}
