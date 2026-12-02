package bizatlas.assistant;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import bizatlas.assistant.BusinessAssistant.Task;
import bizatlas.knowledge.KnowledgeType;

import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.string;
import static bizatlas.knowledge.KnowledgeType.*;

/** 在固定的引用预算内给不同业务判断留下依据。所有候选先经过发行和来源许可检查。 */
final class AssistantEvidence {
    private static final Map<Task, List<Set<KnowledgeType>>> DIMENSIONS = Map.of(
            Task.PLAN, List.of(Set.of(CAPABILITY, DOMAIN_MODEL), Set.of(FLOW, SCENARIO),
                    Set.of(UX_PATTERN, FUNCTION), Set.of(RULE, ACCESS_PATTERN), Set.of(CHECK, METRIC)),
            Task.DESIGN, List.of(Set.of(UX_PATTERN), Set.of(FUNCTION, CAPABILITY),
                    Set.of(FLOW, SCENARIO), Set.of(RULE, ACCESS_PATTERN), Set.of(CHECK, DOMAIN_MODEL)),
            Task.OPERATE, List.of(Set.of(RULE), Set.of(FLOW, SCENARIO),
                    Set.of(UX_PATTERN, FUNCTION), Set.of(METRIC), Set.of(CHECK)),
            Task.DIAGNOSE, List.of(Set.of(CHECK, CASE), Set.of(RULE), Set.of(FLOW, TECHNIQUE),
                    Set.of(DOMAIN_MODEL, ACCESS_PATTERN), Set.of(METRIC, UX_PATTERN)),
            Task.DEVELOP, List.of(Set.of(CHECK, CASE), Set.of(RULE), Set.of(DOMAIN_MODEL),
                    Set.of(FLOW, TECHNIQUE), Set.of(ACCESS_PATTERN, UX_PATTERN)));

    private AssistantEvidence() {}

    static List<Map<String, Object>> choose(Task task, List<Map<String, Object>> ranked,
                                            Set<Long> direct, Set<Long> linked, int limit) {
        if (ranked.isEmpty()) return List.of();
        var selected = new LinkedHashMap<Long, Map<String, Object>>();
        ranked.stream().filter(card -> direct.contains(number(card, "vid"))).findFirst()
                .ifPresent(card -> selected.put(number(card, "vid"), card));
        for (var dimension : DIMENSIONS.getOrDefault(task, List.of())) {
            if (selected.size() == limit) break;
            if (selected.values().stream().anyMatch(card -> inDimension(card, dimension))) continue;
            var candidates = ranked.stream().filter(card -> inDimension(card, dimension)).toList();
            if (candidates.isEmpty()) continue;
            // 回执和约束优先承接命中的业务对象，避免其他流程的同类规则替代当前条件。
            var related = dimension.contains(FLOW) || dimension.contains(RULE)
                    ? candidates.stream().filter(card -> linked.contains(number(card, "vid"))).toList() : List.<Map<String, Object>>of();
            var eligible = related.isEmpty() ? candidates : related;
            // 运营问答需要可核对的步骤和恢复条件。同一业务对象已有流程时，优先于只供演示的单一情境。
            var best = task == Task.OPERATE && dimension.contains(FLOW)
                    ? eligible.stream().filter(card -> FLOW.code().equals(string(card, "type"))).findFirst().orElse(eligible.getFirst())
                    : eligible.getFirst();
            selected.putIfAbsent(number(best, "vid"), best);
        }
        for (var card : ranked) {
            if (selected.size() == limit) break;
            selected.putIfAbsent(number(card, "vid"), card);
        }
        return List.copyOf(selected.values());
    }

    /** 让生成器知道哪些维度未取到直接依据，保留逐题的适用性判断。 */
    static List<List<String>> missing(Task task, Set<String> observedTypes) {
        return DIMENSIONS.getOrDefault(task, List.of()).stream()
                .map(dimension -> dimension.stream().map(KnowledgeType::code).sorted().toList())
                .filter(dimension -> dimension.stream().noneMatch(observedTypes::contains)).toList();
    }

    private static boolean inDimension(Map<String, Object> card, Set<KnowledgeType> dimension) {
        String type = string(card, "type");
        return dimension.stream().anyMatch(candidate -> candidate.code().equals(type));
    }
}
