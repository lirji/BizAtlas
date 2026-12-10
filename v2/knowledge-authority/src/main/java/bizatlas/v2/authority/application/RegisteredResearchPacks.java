package bizatlas.v2.authority.application;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 按发行的已冻结成员展开精确包及依赖。历史种子保留计划和权威库的双重校验。 */
@Component
final class RegisteredResearchPacks {
    private static final int PACK_LIMIT = 24;
    private static final int DEPENDENCY_HOPS = 8;
    private static final String REQUIRED_MEMBER = "REQUIRED";
    private final SystemPackStore store;
    private final ObjectMapper json;
    private final Map<Long, Set<String>> registered;

    RegisteredResearchPacks(SystemPackStore store, ObjectMapper json) throws IOException {
        this.store = store;
        this.json = json;
        var plans = new HashMap<Long, Set<String>>();
        var referencesByFile = new HashMap<String, String>();
        for (var plan : read("releases.json")) {
            var keys = new HashSet<String>();
            for (var file : plan.path("packages")) {
                String label = file.asText();
                if (!referencesByFile.containsKey(label)) {
                    var pack = read("packages/" + label);
                    referencesByFile.put(label, pack.path("id").asText() + "@" + pack.path("version").asLong());
                }
                keys.add(referencesByFile.get(label));
            }
            plans.put(plan.path("sequence").asLong(), Set.copyOf(keys));
        }
        this.registered = Map.copyOf(plans);
    }

    /** 无效或不在发行内的依赖阻断下载，必要成员的撤回仍由授权读取路径判定。 */
    Membership resolve(SystemPackStore.Release release, String rootKey, List<String> direct,
                       EnumSet<SystemPacks.Issue> issues) {
        var membership = new Membership(new LinkedHashSet<>(direct), new LinkedHashSet<>(), new ArrayList<>());
        if (rootKey != null) {
            expand(release, rootKey, membership, issues, new HashSet<>(), new HashSet<>());
        }
        return membership;
    }

    private void expand(SystemPackStore.Release release, String key, Membership membership,
                        EnumSet<SystemPacks.Issue> issues, Set<String> visited, Set<String> active) {
        if (active.contains(key) || active.size() >= DEPENDENCY_HOPS || visited.size() >= PACK_LIMIT
                || release.usesSeedRegistry() && !registered.getOrDefault(release.researchBase(), Set.of()).contains(key)) {
            issues.add(SystemPacks.Issue.REQUIRED_UNAVAILABLE);
            return;
        }
        if (!visited.add(key)) return;
        var ref = ExactKnowledge.parseReference(release.sequence(), key);
        String raw = release.usesSeedRegistry() ? store.registeredPack(release.workspaceId(), ref.knowledgeId(), ref.version())
                : store.frozenPack(release, ref.knowledgeId(), ref.version());
        if (raw == null) {
            issues.add(SystemPacks.Issue.REQUIRED_UNAVAILABLE);
            return;
        }
        var pack = json.readTree(raw);
        for (var member : pack.path("members")) {
            String reference = member.path("ref").asText();
            membership.cards().add(reference);
            if (REQUIRED_MEMBER.equals(member.path("role").asText())) membership.required().add(reference);
        }
        pack.path("gaps").forEach(gap -> membership.warnings().add(gap.asText()));
        active.add(key);
        for (var dependency : pack.path("dependsOn")) {
            expand(release, dependency.asText(), membership, issues, visited, active);
        }
        active.remove(key);
    }

    private JsonNode read(String path) throws IOException {
        try (var input = new ClassPathResource("seed/" + path).getInputStream()) {
            return json.readTree(input);
        }
    }

    record Membership(Set<String> cards, Set<String> required, List<String> warnings) {}
}
