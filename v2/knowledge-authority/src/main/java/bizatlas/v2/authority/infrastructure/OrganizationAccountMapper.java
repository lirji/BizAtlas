package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.OrganizationAccountStore;
import bizatlas.v2.authority.application.OrganizationAccounts;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 团队权限及账户所有权使用已有权威表，授撤与审计共用策略事务。 */
@Mapper
interface OrganizationAccountMapper extends OrganizationAccountStore {
    String productionEditor(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("workspace") String workspace,
                            @Param("contentTasks") boolean contentTasks);
    List<TaskDomain> productionTaskDomains(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject,
                                           @Param("workspace") String workspace, @Param("limit") int limit);
    Actor workspaceAdmin(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("workspace") String workspace,
                         @Param("reference") boolean reference);
    List<RoleRow> roles(@Param("workspace") long workspace, @Param("cursor") OrganizationAccounts.RoleCursor cursor,
                        @Param("limit") int limit, @Param("reference") boolean reference);
    Member member(@Param("login") String login);
    Binding binding(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject);
    int create(@Param("login") String login, @Param("person") String person);
    int bind(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("account") long account);
    boolean hasBinding(@Param("issuer") byte[] issuer, @Param("account") long account);
    boolean hasDomain(@Param("workspace") long workspace, @Param("domain") String domain);
    boolean hasRole(@Param("workspace") long workspace, @Param("account") long account, @Param("role") String role, @Param("domain") String domain);
    int grant(@Param("workspace") long workspace, @Param("account") long account, @Param("role") String role, @Param("domain") String domain);
    int revoke(@Param("workspace") long workspace, @Param("account") long account, @Param("role") String role, @Param("domain") String domain);
    Recorded command(@Param("actor") Actor actor, @Param("action") String action, @Param("key") String key);
    int audit(@Param("actor") Actor actor, @Param("action") String action, @Param("key") String key, @Param("hash") byte[] hash,
              @Param("receipt") OrganizationAccounts.Receipt receipt);
}
