package bizatlas.v2.production.application;

import bizatlas.v2.production.application.DraftReadStore.Base;
import bizatlas.v2.production.application.DraftReadStore.Scope;

/** 工作草稿及其审计的写端口，只由可写演练使用。 */
public interface DraftSaveStore {
    /** 先阻塞在授权变更上，再确认最新身份与基准。 */
    long lockEpoch();

    /** 取当前空间探索发行的工作分类。 */

    /** 按原始工作空间、发行、类型和精确修订核对起草基准。 */
    Long visibleBase(Scope scope, Base base, String type);

    /** 发现基准撤回后不可见的旧稿，避免复用它的工作标识。 */
    boolean exists(Scope scope, String id);

    /** 在作者边界内保存首个工作修订。 */
    int create(Scope scope, String id, Long base, Long release, Base authority, String payload);

    /** 编辑时只更新仍符合理解的工作修订。 */
    int advance(Scope scope, String id, long revision, String payload);

    /** 审计和业务写入在同一事务完成。 */
    int audit(Scope scope, String id, String result);

    /** 按工作区、作者和草稿核对同一素材的幂等内容。 */
    ImageState imageState(Scope scope, String id, String asset);

    /** 图片和许可登记由草稿服务同事务持久化。 */
    int addImage(Scope scope, String id, DraftReadStore.Image image, byte[] digest, byte[] bytes);

    /** 保留旧标识的占用，只把它从当前草稿的素材集合中移出。 */
    int supersedeImage(Scope scope, String id, String replaced, String asset);

    /** 记录新素材标识；替换还记录草稿内被替换的旧标识。 */
    int auditImage(Scope scope, String id, String asset, String replaced);

    record ImageState(byte[] digest, String supersededBy) {}
}
