package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 精确候选摘要与专题标签来自 Authority 的发行清单。 */
public interface McpSearchCandidateStore {
    List<Card> verify(long sequence, String topic, List<ExactKnowledge> selected);

    record Card(String id, long version, String type, String title, String summary) {}
}
