package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 精确候选摘要与专题标签来自 Authority 的发行清单。 */
public interface McpSearchCandidateStore {
    List<Card> verify(long sequence, String topic, List<ExactKnowledge> selected);
    /** 分面只取清单身份和类型，避免为完整候选集读取长摘要。 */
    List<FacetCard> facetCandidates(long sequence, String topic, List<ExactKnowledge> selected, int limit);
    /** 只装载同一事务已经核验且落在当前页内的展示字段。 */
    List<Card> summaries(List<Long> versions);
    /** 只接收同一权威披露事务已按发行、专题及撤回状态核验的版本主键，复核来源当前是否可公开披露。 */
    List<FacetValue> facetValues(long sequence, List<Long> versions, int limit);

    record Card(long versionId, String id, long version, String type, String title, String summary) {}
    record FacetCard(long versionId, String id, long version, String type) {}
    record FacetValue(long versionId, String dimension, String code, String label) {}
}
