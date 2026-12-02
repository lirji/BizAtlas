package bizatlas.assistant;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

import bizatlas.knowledge.AtlasRead.View;
import bizatlas.knowledge.ExploreRead;

import static bizatlas.assistant.BusinessAssistant.*;
import static bizatlas.catalog.SearchText.normalize;
import static bizatlas.knowledge.KnowledgeType.FLOW;
import static bizatlas.knowledge.KnowledgeType.RULE;

/** 从本轮已授权知识中保留规则原义与流程办理条件。模型负责结合题设判断适用性。 */
final class AnalysisRules {
    record RuleEvidence(String reference, String condition, String decision, String operation, String exception) {
        String explain() {
            return sentence(condition) + "，" + sentence(decision)
                    + (operation.isBlank() ? "" : "。办理时，" + sentence(operation))
                    + (exception.isBlank() ? "" : "。异常时，" + sentence(exception));
        }

        private static String sentence(String text) {
            return text.strip().replaceFirst("[。；，]+$", "");
        }
    }

    private static final int MAX_EVIDENCE_PER_CARD = 4;
    private static final int MAX_NOTE = 590;

    private AnalysisRules() {}

    /** 规则读条件、决定及反例。流程使用编辑登记的原步骤，而非通过摘要推断卡片间的关系。 */
    static List<RuleEvidence> read(View view, ExploreRead explore, Map<String, Object> card, Reference ref) {
        if (RULE.code().equals(ref.type())) {
            var body = view.decode(card.get("body"));
            String condition = body.path("condition").asText();
            String decision = body.path("decision").asText();
            if (condition.isBlank() || decision.isBlank()) return List.of();
            return List.of(new RuleEvidence(ref.reference(), condition, decision, "", body.path("counterexample").asText()));
        }
        if (!FLOW.code().equals(ref.type())) return List.of();
        var steps = explore.flowGuides(view, ref.ref());
        var evidence = new ArrayList<RuleEvidence>();
        for (JsonNode step : steps) {
            String rule = step.path("rule").asText();
            String label = step.path("step").asText();
            if (!rule.isBlank() && !label.isBlank()) {
                evidence.add(new RuleEvidence(ref.reference(), "在“" + label + "”步骤", rule,
                        step.path("operation").asText(), step.path("recovery").asText()));
            }
            if (evidence.size() == MAX_EVIDENCE_PER_CARD) break;
        }
        return List.copyOf(evidence);
    }

    /** 让关键规则随回答返回，即使生成段落漏引。条件继续随每条规则显示，避免把候选当成实际裁决。 */
    static List<Finding> findings(List<List<RuleEvidence>> groups, String question) {
        var phrases = new HashSet<String>();
        String text = normalize(question);
        for (int i = 0; i + 1 < text.length(); i++) {
            if (Character.isLetter(text.charAt(i)) && Character.isLetter(text.charAt(i + 1))) {
                phrases.add(text.substring(i, i + 2));
            }
        }
        // 先展示与题设有交集的办理步骤，避免排在开头的准备工作耗尽规则展示空间。
        Comparator<RuleEvidence> relevant = Comparator.comparingLong((RuleEvidence rule) -> {
            String ruleText = normalize(rule.explain());
            return phrases.stream().filter(ruleText::contains).count();
        }).reversed();
        return groups.stream().filter(group -> !group.isEmpty()).limit(2).map(group -> {
            String id = group.getFirst().reference();
            String heading = "候选办理条件。引用内的构拟数值用于说明口径。";
            var prefix = new StringBuilder(heading);
            for (var item : group.stream().sorted(relevant).toList()) {
                String explanation = item.explain().strip();
                if (prefix.length() + explanation.length() + 1 <= MAX_NOTE) prefix.append(explanation).append("。");
            }
            if (prefix.length() == heading.length()) return null;
            return new Finding(Kind.COMBINATION, prefix.toString(), List.of(id));
        }).filter(java.util.Objects::nonNull).toList();
    }
}
