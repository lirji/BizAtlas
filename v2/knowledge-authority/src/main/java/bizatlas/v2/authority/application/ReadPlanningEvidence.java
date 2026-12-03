package bizatlas.v2.authority.application;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 项目工作台只读取探索发行的授权索引，知识正文与附件仍由原读口及知识包授权。 */
@Service
public class ReadPlanningEvidence {
    private final VerifyMembership policy;
    private final MembershipRepository membership;
    private final PublicationReadStore publications;
    private final WorkspaceAccounts accounts;
    private final ObjectMapper json;

    ReadPlanningEvidence(VerifyMembership policy, MembershipRepository membership,
                         PublicationReadStore publications, WorkspaceAccounts accounts, ObjectMapper json) {
        this.policy = policy;
        this.membership = membership;
        this.publications = publications;
        this.accounts = accounts;
        this.json = json;
    }

    /** 跨模块证据在同一个策略修订批量确认。空选择仍检查调用者、工作空间及所需发行。 */
    public VerifyMembership.Read<List<ModuleEvidence>> read(IdentitySubject caller, long sequence, List<SystemSelection> selections) {
        return policy.protect(caller, () -> {
            if (!membership.hasRelease(sequence)) return null;
            return modules(ExactKnowledge.WORKSPACE, sequence, selections);
        });
    }

    /** 个人和团队只在实际装载该空间冻结目录后提供项目证据。 */
    public VerifyMembership.Read<List<ModuleEvidence>> readWorkspace(IdentitySubject caller, String workspace, long sequence,
                                                                    List<SystemSelection> selections) {
        return accounts.protectPlanning(caller, workspace, sequence, () -> publications.catalog(workspace, sequence) == null
                ? null : modules(workspace, sequence, selections));
    }

    private List<ModuleEvidence> modules(String workspace, long sequence, List<SystemSelection> selections) {
        var catalogs = new LinkedHashMap<String, Map<String, JsonNode>>();
        var systems = new LinkedHashMap<SystemSelection, Selected>();
        var union = new LinkedHashSet<ExactKnowledge>();
        for (var selection : selections) {
            var catalog = catalogs.computeIfAbsent(selection.topic(), topic -> catalog(workspace, sequence, topic));
            var module = catalog.get(selection.module());
            if (module == null) continue;
            var references = module.path("refs").valueStream()
                    .map(ref -> ExactKnowledge.parseReference(sequence, ref.asText())).distinct().toList();
            systems.put(selection, new Selected(module, references));
            union.addAll(references);
        }
        var cards = publications.cards(workspace, sequence, List.copyOf(union), ExactKnowledge.CHANNEL).stream()
                .collect(Collectors.toMap(PublicationReadStore.Card::key, Function.identity()));
        var dependencies = publications.moduleDependencies(workspace, sequence, List.copyOf(union)).stream()
                .map(row -> dependency(sequence, row)).toList();
        return systems.entrySet().stream().map(item -> evidence(sequence, item.getKey(), item.getValue(), cards, dependencies))
                .filter(java.util.Objects::nonNull).toList();
    }

    private Map<String, JsonNode> catalog(String workspace, long sequence, String topic) {
        String raw = publications.topic(workspace, sequence, topic);
        if (raw == null) return Map.of();
        return json.readTree(raw).path("moduleGroups").valueStream().flatMap(group -> group.path("modules").valueStream())
                .collect(Collectors.toMap(module -> module.path("key").asText(), Function.identity()));
    }

    private static ModuleEvidence evidence(long sequence, SystemSelection system, Selected selected,
                                            Map<String, PublicationReadStore.Card> cards, List<Dependency> dependencies) {
        var visible = selected.references().stream().map(ref -> cards.get(ref.knowledgeId() + "@" + ref.version()))
                .filter(java.util.Objects::nonNull).toList();
        if (visible.isEmpty()) return null;
        var counts = visible.stream().collect(Collectors.groupingBy(PublicationReadStore.Card::type, Collectors.counting()));
        var references = visible.stream().map(card -> new Reference(new ExactKnowledge(sequence, card.id(), card.version()),
                card.title(), card.type())).toList();
        var members = references.stream().map(Reference::ref).collect(Collectors.toSet());
        return new ModuleEvidence(system, selected.module().path("title").asText(), selected.module().path("definition").asText(null),
                counts, references, selected.module().path("gaps").valueStream().map(JsonNode::asText).toList(),
                dependencies.stream().filter(dep -> touches(members, dep)).toList());
    }

    private static boolean touches(Set<ExactKnowledge> members, Dependency dependency) {
        return members.contains(dependency.source()) || members.contains(dependency.target());
    }

    private Dependency dependency(long sequence, PublicationReadStore.ModuleDependency row) {
        return new Dependency(new ExactKnowledge(sequence, row.sourceId(), row.sourceVersion()), row.sourceTitle(),
                new ExactKnowledge(sequence, row.targetId(), row.targetVersion()), row.targetTitle(), row.reason(), row.strength(),
                row.conditions() == null ? null : json.readTree(row.conditions()));
    }

    public record SystemSelection(String topic, String module) {}
    public record Reference(ExactKnowledge ref, String title, String type) {}
    public record Dependency(ExactKnowledge source, String sourceTitle, ExactKnowledge target, String targetTitle,
                             String reason, String strength, JsonNode conditions) {}
    public record ModuleEvidence(SystemSelection system, String title, String description, Map<String, Long> counts,
                                 List<Reference> references, List<String> gaps, List<Dependency> dependencies) {}
    private record Selected(JsonNode module, List<ExactKnowledge> references) {}
}
