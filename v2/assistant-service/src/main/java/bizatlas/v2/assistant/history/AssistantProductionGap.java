package bizatlas.v2.assistant.history;

import bizatlas.v2.assistant.history.AssistantHistorySql.TurnRow;
import tools.jackson.databind.JsonNode;

/** 只读取真实持久化格式。原生证据不足提供原问题，陈述型缺口只来自 V1 的结构化条目。 */
final class AssistantProductionGap {
    private static final int QUESTION_FALLBACK_INDEX = 0;
    private static final int MAX_HANDOFF_TEXT = 1200;

    private AssistantProductionGap() {}

    static Selected select(TurnRow row, JsonNode answer, int index) {
        boolean legacy = "V1".equals(row.answerFormat());
        var sequence = (legacy ? answer.path("release") : answer).path("sequence").asLong();
        var evidence = answer.path(legacy ? "knowledge" : "evidence");
        boolean emptyEvidence = evidence.isArray() && evidence.isEmpty();
        var status = answer.path("status").asText();
        if (legacy && index == QUESTION_FALLBACK_INDEX && Kind.NO_MATCH.code.equals(status) && emptyEvidence) {
            return eligible(Kind.NO_MATCH, sequence, true, row.question());
        }
        if (!legacy && "V2".equals(row.answerFormat())) {
            return index == QUESTION_FALLBACK_INDEX && Kind.INSUFFICIENT.code.equals(status) && emptyEvidence
                    ? eligible(Kind.INSUFFICIENT, sequence, true, row.question()) : null;
        }
        var finding = answer.path("findings").path(index);
        if (legacy && Kind.GAP.code.equals(finding.path("kind").asText()) && finding.path("text").isTextual()) {
            return eligible(Kind.GAP, sequence, emptyEvidence, finding.path("text").asText());
        }
        return null;
    }

    private static Selected eligible(Kind kind, long sequence, boolean emptyEvidence, String text) {
        return text == null || text.isBlank() || text.length() > MAX_HANDOFF_TEXT
                ? null : new Selected(kind.code, sequence, emptyEvidence, text);
    }

    record Selected(String kind, long sequence, boolean emptyEvidence, String text) {}

    private enum Kind {
        GAP("GAP"), NO_MATCH("NO_MATCH"), INSUFFICIENT("INSUFFICIENT_EVIDENCE");
        private final String code;
        Kind(String code) { this.code = code; }
    }
}
