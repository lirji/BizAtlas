package bizatlas.knowledge;

import java.io.IOException;
import java.util.*;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import bizatlas.knowledge.SystemPack.Issue;

import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;

/** 只解析发行计划登记的冻结包版本。质量审计和授权导出使用相同成员与上限。 */
@Service
class ResearchPackRegistry {
    private static final int REGISTERED_PACK_LIMIT = 24;
    private static final int DEPENDENCY_HOPS = 8;

    record LinkAudit(boolean resolved, Set<String> references) {}
    record Membership(Set<String> cards, Set<String> required, List<String> warnings) {}

    private final AtlasMapper mapper;
    private final ObjectMapper json;
    private final Map<Long, Set<String>> frozenPacks = new HashMap<>();

    ResearchPackRegistry(AtlasMapper mapper, ObjectMapper json) throws IOException {
        this.mapper = mapper;
        this.json = json;
        var references = new HashMap<String, String>();
        for (var plan : resource("releases.json")) {
            var names = new HashSet<String>();
            for (String name : strings(plan.path("packages"))) {
                if (!references.containsKey(name)) references.put(name, exact(resource("packages/" + name)));
                names.add(references.get(name));
            }
            frozenPacks.put(plan.path("sequence").asLong(), Set.copyOf(names));
        }
    }

    /** 同一选集中避免重复展开，保留登记顺序和必需成员。 */
    Membership membership(AtlasRead.View view, long seedRelease, String key, List<String> directRefs, Set<Issue> issues) {
        var result = new Membership(new LinkedHashSet<>(directRefs), new LinkedHashSet<>(), new ArrayList<>());
        if (key != null) expand(view, seedRelease, key, result, issues, new HashSet<>(), new HashSet<>());
        return result;
    }

    /** 模块审计沿用实际导出的固定发行和包依赖规则，避免仅凭包编码判为可用。 */
    LinkAudit auditLink(AtlasRead.View view, Long seedRelease, String key) {
        if (seedRelease == null) return new LinkAudit(false, Set.of());
        var issues = EnumSet.noneOf(Issue.class);
        var membership = membership(view, seedRelease, key, List.of(), issues);
        boolean resolved = issues.isEmpty() && membership.required().stream().allMatch(ref -> view.byExactRef(ref) != null);
        return new LinkAudit(resolved, Set.copyOf(membership.cards()));
    }

    /** 助手只扩展当前发行登记且完整可读的研究包，复用导出的版本与依赖门禁。 */
    Set<String> evidenceMembers(AtlasRead.View view, List<String> keys) {
        if (keys.isEmpty()) return Set.of();
        Long seedRelease = mapper.researchBase(view.manifest, view.space.id());
        var refs = new LinkedHashSet<String>();
        for (String key : keys) {
            var link = auditLink(view, seedRelease, key);
            if (link.resolved()) refs.addAll(link.references());
        }
        return refs;
    }

    private void expand(AtlasRead.View view, long seedRelease, String key, Membership membership, Set<Issue> issues,
                        Set<String> visited, Set<String> active) {
        if (active.contains(key) || active.size() >= DEPENDENCY_HOPS || visited.size() >= REGISTERED_PACK_LIMIT
                || !frozenPacks.getOrDefault(seedRelease, Set.of()).contains(key)) {
            issues.add(Issue.REQUIRED_UNAVAILABLE);
            return;
        }
        if (!visited.add(key)) return;
        var parts = key.split("@");
        var raw = mapper.researchPack(view.space.id(), parts[0], Long.parseLong(parts[1]));
        if (raw == null) {
            issues.add(Issue.REQUIRED_UNAVAILABLE);
            return;
        }
        var pack = json.readTree(raw);
        for (var member : pack.path("members")) {
            var reference = textField(member, "ref");
            membership.cards().add(reference);
            if ("REQUIRED".equals(textField(member, "role"))) membership.required().add(reference);
        }
        membership.warnings().addAll(strings(pack.path("gaps")));
        active.add(key);
        for (var dependency : pack.path("dependsOn")) expand(view, seedRelease, dependency.asText(), membership, issues, visited, active);
        active.remove(key);
    }

    private JsonNode resource(String path) throws IOException {
        try (var input = new ClassPathResource("seed/" + path).getInputStream()) {
            return json.readTree(input);
        }
    }

    private static String exact(JsonNode node) { return textField(node, "id") + "@" + node.path("version").asLong(); }
}
