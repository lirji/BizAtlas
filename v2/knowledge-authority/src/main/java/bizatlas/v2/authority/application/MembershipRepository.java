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

    /** 为独立会话服务解析绑定后的内部所有人，保留旧会话账号映射。 */
    HistoryOwner historyOwner(IdentitySubject subject);

    /** 固定到同一工作空间、频道、发行和知识修订。 */
    boolean isMember(ExactKnowledge reference);

    /** 确认同一发行内的关系编号、修订、有效时间和两个有向端点。 */
    boolean isEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target);

    /** 回读精确路径的权威端点名称、关系条件及证据等级。 */
    GraphDetail describeEdge(ExactKnowledge relation, ExactKnowledge source, ExactKnowledge target);

    /** 用精确关系及同发行端点构建可重放的图谱拓扑。 */
    List<GraphEdge> graphRows(long sequence, ExactKnowledge after, int limit);

    /** 在同一发行的阅读集合中核对图片精确归属及允许用途。 */
    IllustrationBinding referenceIllustration(ReferenceIllustration illustration);

    /** 装载发行固定到该知识版本的公式定义，缺失返回空。 */
    String calculationDefinition(ExactKnowledge reference);

    /** 读取权威已生成的搜索输入及摘要，撤回或缺少精确文档时返回空。 */
    SearchDocument searchDocument(ExactKnowledge reference);

    /** 批量读取精确发行及版本的索引正文，规则反例仅用于识别摘录的禁用区间。 */
    List<AnswerDocument> answerDocuments(List<ExactKnowledge> references);

    /** 旧回答包含来源内容，按旧契约重新核对精确成员及当前来源许可。 */
    boolean historySourcesAllowed(ExactKnowledge reference);

    /** 从精确发行按稳定标识顺序读取当前可投影的文本，保留缺项供完整性检查。 */
    List<SearchRow> searchRows(long sequence, String after, int limit);

    /** 只确认曾纳入该发行且当前已撤回的精确版本。 */
    boolean isWithdrawn(ExactKnowledge reference);

    /** 空候选时也确认当前请求的精确发行。 */
    boolean hasRelease(long sequence);

    /** 当前探索发行由权威指针决定，任何固定发行索引仍独立查询。 */
    Long headSequence();

    /** 一次 SQL 拿到精确所属关系过滤后的候选。 */
    List<ExactKnowledge> members(long sequence, List<ExactKnowledge> references);

    record SearchDocument(String inputSha256, String title, String indexedText, boolean truncated) {}
    record AnswerDocument(long sequence, String knowledgeId, long version, String inputSha256, String title,
                          String indexedText, boolean truncated, String kind, String counterexample) {
        ExactKnowledge reference() {
            return new ExactKnowledge(sequence, knowledgeId, version);
        }
    }
    record IllustrationBinding(String assetId, String sha256) {}
    record SearchRow(String knowledgeId, long version, String inputSha256, String title, String indexedText, Boolean truncated) {}
    record GraphEdge(String ref, String source, String target) {}
    record GraphDetail(String ref, String source, String target, String type, String reason, String conditionsJson,
                       String strength, String declaredLevel, String sourceTitle, String targetTitle) {}
    record HistoryOwner(long spaceId, long accountId) {}
}
