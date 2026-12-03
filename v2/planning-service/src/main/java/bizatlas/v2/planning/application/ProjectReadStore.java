package bizatlas.v2.planning.application;

import java.util.List;

/** 规划用例读端口，所有业务读按工作区和账号共同限定。 */
public interface ProjectReadStore {
    /** 当前账号绑定及其默认或显式空间。 */
    Scope resolve(byte[] issuer, byte[] subject, String workspace);

    /** 两次读取用于确认同一权限修订。 */
    long snapshotEpoch();
    long currentEpoch();

    /** 只列出该空间中由调用者拥有的项目，返回旧 API 的稳定字段。 */
    List<Project> projects(Scope scope);

    /** 读取项目的指定不可变修订。 */
    Revision revision(Scope scope, String key, int revision);

    record Scope(long workspaceId, long ownerId, String workspaceKey, String accountLogin) {}
    record Project(String key, String title, long release, int latestRevision) {}
    record Revision(String key, String title, long release, int latestRevision, int revision, String contextJson) {}
}
