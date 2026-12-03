package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 精确候选摘要与专题标签来自 Authority 的发行清单。 */
public interface McpSearchCandidateStore {
    List<Card> verify(long sequence, String topic, List<ExactKnowledge> selected);
    /** 空关键词从精确清单枚举可见成员，限额多查一项用于判断结果是否完整。 */
    List<Card> browse(long sequence, String topic, int limit);
    /** 只接收同一权威披露事务已按发行、专题及撤回状态核验的版本主键，复核来源当前是否可公开披露。 */
    List<FacetValue> facetValues(long sequence, List<Long> versions, int limit);

    record Card(long versionId, String id, long version, String type, String title, String summary) {}
    record FacetValue(long versionId, String dimension, String code, String label) {}
}
