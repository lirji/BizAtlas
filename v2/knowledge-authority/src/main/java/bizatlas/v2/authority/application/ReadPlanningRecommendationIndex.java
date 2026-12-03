package bizatlas.v2.authority.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PlanningRecommendationIndexErrorCode;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 规划仅从当前授权的探索发行取得候选与依赖索引，权威端不接收项目目标或背景。 */
@Service
public class ReadPlanningRecommendationIndex {
    // R81 实测 175 个模块、2,960 项成员引用、46 条 REQUIRES，预算内保留完整输入。
    private static final int MAX_MODULES = 256;
    private static final int MAX_MEMBER_REFERENCES = 6144;
    private static final int MAX_REQUIREMENTS = 256;
    private final VerifyMembership policy;
    private final PublicationReadStore publications;
    private final WorkspaceAccounts accounts;
    private final ObjectMapper json;

    ReadPlanningRecommendationIndex(VerifyMembership policy, PublicationReadStore publications, WorkspaceAccounts accounts, ObjectMapper json) {
        this.policy = policy;
        this.publications = publications;
        this.accounts = accounts;
        this.json = json;
    }

    /** 同一策略修订内确认目录、精确成员与依赖，调用方可用回执做最终复核。 */
    public VerifyMembership.Read<Index> read(IdentitySubject user, long sequence) {
        return policy.protect(user, () -> loadWorkspace(ExactKnowledge.WORKSPACE, sequence));
    }

    /** 使用实际工作空间的冻结目录、成员与关系，禁止从同号参考发行补齐候选。 */
    public VerifyMembership.Read<Index> readWorkspace(IdentitySubject user, String workspace, long sequence) {
        return accounts.protectPlanning(user, workspace, sequence, () -> loadWorkspace(workspace, sequence));
    }

    /** 默认取实际空间的探索发行头。失权或没有可读目录时不会退到其他空间。 */
    public VerifyMembership.Read<ReleasedIndex> currentWorkspace(IdentitySubject user, String workspace) {
        return accounts.protectPlanningHead(user, workspace, release -> {
            var index = loadWorkspace(workspace, release);
            return index == null ? null : new ReleasedIndex(release, index);
        });
    }

    private Index loadWorkspace(String workspace, long sequence) {
        String catalog = publications.catalog(workspace, sequence);
        if (catalog == null) return null;
        JsonNode topics = json.readTree(catalog).path("topics");
        var references = new LinkedHashSet<ExactKnowledge>();
        var frozen = modules(sequence, topics);
        frozen.forEach(module -> references.addAll(module.references()));
        var cards = publications.cards(workspace, sequence, List.copyOf(references), ExactKnowledge.CHANNEL).stream()
                .collect(Collectors.toMap(PublicationReadStore.Card::key, Function.identity()));
        var visible = new ArrayList<Module>();
        for (var module : frozen) {
            var members = module.references().stream().map(ref -> cards.get(exactKey(ref.knowledgeId(), ref.version())))
                    .filter(Objects::nonNull).map(card -> new Member(evidence(workspace, card.id(), card.version(), card.title()), card.type())).toList();
            if (!members.isEmpty()) {
                var node = module.entry();
                visible.add(new Module(module.topic(), node.path("key").stringValue(), node.path("title").stringValue(),
                        node.path("definition").asString(""), members, node.path("gaps").valueStream().map(JsonNode::asString).toList()));
            }
        }
        var edges = publications.moduleDependencies(workspace, sequence, List.copyOf(references));
        if (edges.size() > MAX_REQUIREMENTS) throw limitExceeded();
        var requirements = edges.stream().filter(edge -> cards.containsKey(exactKey(edge.sourceId(), edge.sourceVersion()))
                && cards.containsKey(exactKey(edge.targetId(), edge.targetVersion()))).map(edge -> requirement(workspace, edge)).toList();
        var titles = new LinkedHashMap<String, String>();
        topics.properties().forEach(topic -> titles.put(topic.getKey(), topic.getValue().path("title").asString(topic.getKey())));
        return new Index(List.copyOf(visible), requirements, Map.copyOf(titles));
    }

    private List<FrozenModule> modules(long sequence, JsonNode topics) {
        var modules = new ArrayList<FrozenModule>();
        int referenceCount = 0;
        for (var topic : topics.properties()) {
            for (var group : topic.getValue().path("moduleGroups")) {
                for (var module : group.path("modules")) {
                    referenceCount += module.path("refs").size();
                    if (modules.size() == MAX_MODULES || referenceCount > MAX_MEMBER_REFERENCES) throw limitExceeded();
                    var references = module.path("refs").valueStream()
                            .map(ref -> ExactKnowledge.parseReference(sequence, ref.stringValue())).toList();
                    modules.add(new FrozenModule(topic.getKey(), module, references));
                }
            }
        }
        return modules;
    }

    private Requirement requirement(String workspace, PublicationReadStore.ModuleDependency edge) {
        return new Requirement(evidence(workspace, edge.sourceId(), edge.sourceVersion(), edge.sourceTitle()),
                evidence(workspace, edge.targetId(), edge.targetVersion(), edge.targetTitle()), edge.reason(), edge.strength(),
                edge.conditions() == null ? null : json.readTree(edge.conditions()));
    }

    private static Evidence evidence(String workspace, String id, long version, String title) {
        return new Evidence(new Reference(workspace, id, version), title);
    }

    private static String exactKey(String id, long version) { return id + "@" + version; }

    private static BusinessException limitExceeded() {
        return new BusinessException(PlanningRecommendationIndexErrorCode.LIMIT_EXCEEDED);
    }

    public record Index(List<Module> modules, List<Requirement> requirements, Map<String, String> topics) {}
    public record ReleasedIndex(long release, Index index) {}
    public record Module(String topic, String key, String title, String scope, List<Member> members, List<String> gaps) {}
    public record Member(Evidence evidence, String type) {}
    public record Reference(String workspace, String id, long version) {}
    public record Evidence(Reference ref, String title) {}
    public record Requirement(Evidence source, Evidence target, String reason, String strength, JsonNode conditions) {}
    private record FrozenModule(String topic, JsonNode entry, List<ExactKnowledge> references) {}
}
