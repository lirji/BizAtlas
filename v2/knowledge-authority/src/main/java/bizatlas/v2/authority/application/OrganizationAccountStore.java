package bizatlas.v2.authority.application;

/** 账号绑定、角色和审计都由知识权威持有，调用方只保存自己的业务作者映射。 */
public interface OrganizationAccountStore {
    /** 按验签主体和精确空间确认工作稿编辑资格。 */
    String productionEditor(byte[] issuer, byte[] subject, String workspace);

    /** 组织写命令限定到有全空间 ADMIN 角色的现存团队。 */
    Actor teamAdmin(byte[] issuer, byte[] subject, String workspace);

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
    record Member(long id, String person, boolean active) {}
    record Binding(long accountId, boolean active) {}
    record Recorded(byte[] requestSha, boolean changed, long policyEpoch) {}
}
