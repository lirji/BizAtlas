package bizatlas.v2.authority.application;

import java.util.List;

/** 账号绑定、角色和审计都由知识权威持有，调用方只保存自己的业务作者映射。 */
public interface OrganizationAccountStore {
    /** 按验签主体和精确空间确认工作稿编辑资格。 */
    String productionEditor(byte[] issuer, byte[] subject, String workspace, boolean contentTasks);

    /** 只读取已绑定主体在指定空间承担的工作台领域。 */
    List<TaskDomain> productionTaskDomains(byte[] issuer, byte[] subject, String workspace, int limit);

    /** 按命令所属的空间类型核对全域管理权。 */
    Actor workspaceAdmin(byte[] issuer, byte[] subject, String workspace, boolean reference);

    /** 按授权主键读取当前团队这一页的角色。 */
    List<RoleRow> roles(long workspace, OrganizationAccounts.RoleCursor cursor, int limit, boolean reference);

    Member member(String login);
    Binding binding(byte[] issuer, byte[] subject);
    int create(String login, String person);
    int bind(byte[] issuer, byte[] subject, long account);
    boolean hasBinding(byte[] issuer, long account);
    boolean hasDomain(long workspace, String domain);
    boolean hasRole(long workspace, long account, String role, String domain);
    int grant(long workspace, long account, String role, String domain);
    int revoke(long workspace, long account, String role, String domain);
    Recorded command(Actor actor, String action, String key);
    int audit(Actor actor, String action, String key, byte[] hash, OrganizationAccounts.Receipt receipt);

    record Actor(long workspaceId, long accountId) {}
    record TaskDomain(String account, String domain) {}
    record RoleRow(long accountId, String login, String role, String domain) {}
    record Member(long id, String person, boolean active) {}
    record Binding(long accountId, boolean active) {}
    record Recorded(byte[] requestSha, boolean changed, long policyEpoch) {}
}
