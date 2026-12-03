package bizatlas.v2.planning.application;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/** Planning 只向知识权威请求项目选型所需的发行索引，发起人凭据仅在服务间传递。 */
public interface ProjectKnowledgeEvidence {
    /** 读取当前允许的精确系统引用和关系。 */
    Snapshot snapshot(String bearer, long release, List<Selection> systems);

    /** 确认该发行与当前权限仍属于同一权威策略修订。 */
    boolean current(String bearer, long release, long policyEpoch);

    record Selection(String topic, String module) {}
    record Exact(long sequence, String knowledgeId, long version) {}
    record Reference(Exact ref, String title, String type) {}
    record Dependency(Exact source, String sourceTitle, Exact target, String targetTitle,
                      String reason, String strength, JsonNode conditions) {}
    record Overview(Selection system, String title, String description, Map<String, Long> counts,
                    List<Reference> references, List<String> gaps, List<Dependency> dependencies) {}
    record Snapshot(long release, long policyEpoch, List<Overview> modules) {}
}
