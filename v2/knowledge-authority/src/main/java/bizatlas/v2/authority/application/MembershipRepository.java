package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReferenceIllustration;

/** 在同一权威快照读取成员、路径及受控派生投影。 */
public interface MembershipRepository {
    /** 事务开始时读取快照中的策略修订。 */
    long snapshotEpoch();

    /** 响应前做持锁当前读，确保已提交撤回不会被旧快照掩盖。 */
    long currentEpoch();

    /** 核对受信身份绑定及活跃账号的空间级读取权限。 */
    boolean mayReadReference(IdentitySubject subject);

    /** 固定到同一工作空间、频道、发行和知识修订。 */
    boolean isMember(ExactKnowledge reference);

    /** 确认同一发行内的关系编号、修订、有效时间和两个有向端点。 */
    boolean isEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target);

    /** 在同一发行的阅读集合中核对图片精确归属及允许用途。 */
    boolean isReferenceIllustration(ReferenceIllustration illustration);

    /** 装载发行固定到该知识版本的公式定义，缺失返回空。 */
    String calculationDefinition(ExactKnowledge reference);

    /** 读取权威已生成的搜索输入及摘要，撤回或缺少精确文档时返回空。 */
    SearchDocument searchDocument(ExactKnowledge reference);

    /** 从精确发行按稳定标识顺序读取当前可投影的文本，保留缺项供完整性检查。 */
    List<SearchRow> searchRows(long sequence, String after, int limit);

    /** 只确认曾纳入该发行且当前已撤回的精确版本。 */
    boolean isWithdrawn(ExactKnowledge reference);

    /** 空候选时也确认当前请求的精确发行。 */
    boolean hasRelease(long sequence);

    /** 一次 SQL 拿到精确所属关系过滤后的候选。 */
    List<ExactKnowledge> members(long sequence, List<ExactKnowledge> references);

    record SearchDocument(String inputSha256, String title, String indexedText, boolean truncated) {}
    record SearchRow(String knowledgeId, long version, String inputSha256, String title, String indexedText, Boolean truncated) {}
}
