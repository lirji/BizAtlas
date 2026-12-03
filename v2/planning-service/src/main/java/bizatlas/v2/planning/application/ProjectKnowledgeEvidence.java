package bizatlas.v2.planning.application;

import java.util.List;
import java.util.Map;

import bizatlas.projectcontext.ProjectRecommendations.Module;
import bizatlas.projectcontext.ProjectRecommendations.Requirement;
import tools.jackson.databind.JsonNode;

/** Planning 只向知识权威请求项目选型所需的发行索引，发起人凭据仅在服务间传递。 */
public interface ProjectKnowledgeEvidence {
    /** 规划接口及写入门禁共用的固定发行通道。 */
    String EXPLORE_CHANNEL = "EXPLORE";
    /** 仅复核真实账号、指定工作空间及其可选的固定探索发行。 */
    Lane lane(String bearer, String workspace, Long release);

    /** 复核执行写命令或回读幂等回执所需的实时成员资格。 */
    Lane writeLane(String bearer, String workspace, Long release, List<Selection> systems);

    /** 读取当前允许的精确系统引用和关系。 */
    Snapshot snapshot(String bearer, String workspace, long release, List<Selection> systems);

    /** 只读候选索引，不向权威服务发送用户简报。 */
    RecommendationSnapshot recommendationIndex(String bearer, String workspace, Long release);

    /** 确认该发行与当前权限仍属于同一权威策略修订。 */
    boolean current(String bearer, ProjectReadStore.Scope scope, long release, long policyEpoch);

    record Selection(String topic, String module) {}
    record Lane(String workspace, String account, String channel, Long release, long policyEpoch) {}
    record Exact(long sequence, String knowledgeId, long version) {}
    record Reference(Exact ref, String title, String type) {}
    record Dependency(Exact source, String sourceTitle, Exact target, String targetTitle,
                      String reason, String strength, JsonNode conditions) {}
    record Overview(Selection system, String title, String description, Map<String, Long> counts,
                    List<Reference> references, List<String> gaps, List<Dependency> dependencies) {}
    record Snapshot(long release, long policyEpoch, List<Overview> modules) {}
    record RecommendationIndex(List<Module> modules, List<Requirement> requirements, Map<String, String> topics) {}
    record RecommendationSnapshot(long release, long policyEpoch, RecommendationIndex index) {}
}
