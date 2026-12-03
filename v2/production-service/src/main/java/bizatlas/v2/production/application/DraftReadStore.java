package bizatlas.v2.production.application;

import java.util.List;

/** 生产域的草稿只读端口，存储操作必须同时约束空间与作者。 */
public interface DraftReadStore {
    /** 先按原空间顺序解析调用方，再由用例核对管理员权限。 */
    Scope resolve(byte[] issuer, byte[] subject, String workspace, boolean liveAccess);

    /** 同一事务的普通快照读和最终加锁当前读。 */
    long snapshotEpoch();
    long currentEpoch();

    /** 读取工作草稿保存所用的探索发行分类。 */
    String classificationCatalog(Scope scope);

    /** 列出自己拥有且基准版本仍有效的工作草稿。 */
    List<Draft> drafts(Scope scope);

    /** 读取作者的单个工作稿及其未撤回的精确基准。 */
    Draft draft(Scope scope, String id);

    /** 只返回当前草稿的许可与描述，图片字节通过单独接口读取。 */
    List<Image> images(Scope scope, String id);

    /** 图片以作者和草稿归属查找。 */
    Binary image(Scope scope, String id, String asset);

    record Scope(long workspaceId, String workspaceKey, long authorId, String accountLogin, boolean administrator) {}
    record Base(String id, long version, long release) {
        private static final long FIRST_AUTHORITY_RELEASE = 1_000_000_000L;
        private static final String AUTHORED_ID_PREFIX = "editor.";

        /** 新发行采用独立编号。线上编辑知识才可走权威基准交接。 */
        boolean authorityEdition() {
            return release >= FIRST_AUTHORITY_RELEASE && id.startsWith(AUTHORED_ID_PREFIX);
        }
    }
    record Draft(String id, long revision, String payload, String type, String baseId, Long baseVersion, Long baseRelease,
                 boolean authorityBase) {
        /** 历史工作稿允许无基准。 */
        public Base base() {
            return baseId == null ? null : new Base(baseId, baseVersion, baseRelease);
        }
    }
    record Image(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {}
    record Binary(byte[] bytes) {}
}
