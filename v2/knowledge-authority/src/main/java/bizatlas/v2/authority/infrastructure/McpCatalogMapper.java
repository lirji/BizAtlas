package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.McpCatalogStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** MCP 概览查询保持发行、分类及关系精确绑定。 */
@Mapper
interface McpCatalogMapper extends McpCatalogStore {
    @Override List<Domain> domains(@Param("sequence") long sequence);
    @Override List<TopicCount> topicCounts(@Param("sequence") long sequence);
    @Override List<Edge> edges(@Param("exact") ExactKnowledge exact);
    @Override List<Facet> facets(@Param("exact") ExactKnowledge exact);
    @Override String guides(@Param("sequence") long sequence, @Param("module") String module);
}
