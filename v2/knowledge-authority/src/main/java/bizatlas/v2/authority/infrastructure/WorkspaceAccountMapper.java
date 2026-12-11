package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.WorkspaceAccounts;
import bizatlas.v2.authority.application.WorkspaceAccountStore;
import bizatlas.v2.authority.application.WorkspaceAccountStore.Account;
import bizatlas.v2.authority.application.WorkspaceAccountStore.Recorded;
import bizatlas.v2.authority.application.WorkspaceAccountStore.Target;
import bizatlas.v2.authority.application.WorkspaceAccountStore.PlanningLane;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 所有账号查询都从已有主体绑定和授权关系获取。 */
@Mapper
interface WorkspaceAccountMapper {
    Long planningHead(@Param("workspace") String workspace);
    Account boundAccount(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject);
    List<WorkspaceAccounts.Space> spaces(@Param("accountId") long accountId, @Param("after") String after, @Param("limit") int limit);
    PlanningLane planningLane(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject,
                              @Param("workspace") String workspace, @Param("release") Long release);
    WorkspaceAccountStore.TeamMemoryMember teamMemoryMember(@Param("issuer") byte[] issuer,
            @Param("subject") byte[] subject, @Param("workspace") String workspace);
    List<String> readers(@Param("workspaceId") long workspaceId, @Param("after") String after, @Param("limit") int limit);
    Target readerTarget(@Param("actor") Administrator actor, @Param("issuer") byte[] issuer, @Param("login") String login);
    Recorded previous(@Param("actor") Administrator actor, @Param("key") String key);
    int grantReader(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);
    int revokeReader(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);
    int audit(@Param("actor") Administrator actor, @Param("key") String key, @Param("digest") byte[] digest,
              @Param("change") WorkspaceAccounts.ReaderChange change);
}
