package bizatlas.assistant;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import bizatlas.assistant.BusinessAssistant.Task;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AssistantEvidenceTest {
    @Test
    void planningKeepsAQueryMatchAndUsesRemainingSlotsForDifferentDecisions() {
        List<Map<String, Object>> candidates = List.of(
                card(1, "CHECK"), card(2, "CHECK"), card(3, "CHECK"), card(4, "DOMAIN_MODEL"),
                card(5, "FLOW"), card(6, "UX_PATTERN"), card(7, "RULE"));
        assertEquals(List.of(1L, 4L, 5L, 6L, 7L, 2L), AssistantEvidence.choose(Task.PLAN, candidates, Set.of(1L, 2L), Set.of(), 6)
                .stream().map(card -> card.get("vid")).toList());
        assertEquals(List.of(List.of("ACCESS_PATTERN", "RULE")), AssistantEvidence.missing(Task.PLAN,
                Set.of("CAPABILITY", "FLOW", "UX_PATTERN", "CHECK")));
    }

    @Test
    void operationUsesRulesAndFlowLinkedToTheMatchedBusinessObject() {
        List<Map<String, Object>> candidates = List.of(card(1, "CHECK"), card(2, "RULE"), card(3, "FLOW"),
                card(4, "RULE"), card(5, "FLOW"), card(6, "METRIC"));
        assertEquals(List.of(1L, 4L, 5L, 6L), AssistantEvidence.choose(Task.OPERATE, candidates, Set.of(1L), Set.of(4L, 5L), 4)
                .stream().map(card -> card.get("vid")).toList());
    }

    private static Map<String, Object> card(long id, String type) {
        return Map.of("vid", id, "type", type);
    }
}
