package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** MCP 业务概览使用精确发行中的分类、知识及关系。 */
public interface McpCatalogStore {
    List<Domain> domains(long sequence);
    List<TopicCount> topicCounts(long sequence);
    List<Edge> edges(ExactKnowledge exact);
    List<Facet> facets(ExactKnowledge exact);
    String guides(long sequence, String module);

    record Domain(String code, String title, String definition, String taxonomyVersion, long count) {}
    record TopicCount(String code, long count) {}
    record Edge(String id, long version, String sourceId, long sourceVersion, String sourceTitle,
                String targetId, long targetVersion, String targetTitle, String type, String reason,
                String strength, String conditions, String declaredLevel) {}
    record Facet(String dimension, String code, String primaryDomain) {}
}
