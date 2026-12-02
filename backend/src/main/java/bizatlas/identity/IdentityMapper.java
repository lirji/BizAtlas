package bizatlas.identity;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 实时身份和访问策略由同一持久化边界读取及变更。 */
@Mapper
interface IdentityMapper {
    Map<String, Object> account(String login);
    List<Map<String, Object>> workspaces(String login);
    Long epoch();
    Long currentEpoch();
    Long lockEpoch();
    int advanceEpoch();
    int revokeReader(@Param("space") String space, @Param("reader") String reader);
    int auditRevocation(@Param("space") String space, @Param("actor") String actor, @Param("reader") String reader);
    boolean isAdministrator(@Param("space") String space, @Param("actor") String actor);
}
