package bizatlas.v2.assistant;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;

/** 从已授权工具回执组合本地答案。保留原句及适用条件，由使用者核对当前现场事实。 */
final class LocalToolAnswer {
    private LocalToolAnswer() {}

    static Summary from(String question, AssistantReadTools.ToolBatch batch, ReferenceAnswerScope.MissingEvidence missing) {
        if (missing != null) {
            return new Summary(Status.INSUFFICIENT_EVIDENCE, List.of(), List.of(), missing);
        }
        var excerpts = batch.results().stream().map(AssistantReadTools.ToolEvidence::evidence)
                .filter(AssistantReadTools.ExactEvidence.class::isInstance).map(AssistantReadTools.ExactEvidence.class::cast)
                .map(AssistantReadTools.ExactEvidence::row).flatMap(row -> ReferenceBusinessAnswer.localPoints(row).stream())
                .toList();
        var points = excerpts.stream().filter(point -> !AnswerExampleScope.mismatched(question, point.quote())).toList();
        var relationships = batch.results().stream().filter(AssistantReadTools.ReadTool.GRAPH::returnedIn)
                .map(AssistantReadTools.ToolEvidence::evidence).map(JsonNode.class::cast)
                .flatMap(receipt -> receipt.path("paths").path(0).path("edges").valueStream())
                .map(Relationship::read).toList();
        boolean calculation = batch.results().stream().map(AssistantReadTools.ToolEvidence::evidence)
                .anyMatch(LocalToolAnswer::calculated);
        if (points.isEmpty() && relationships.isEmpty() && !calculation) {
            return new Summary(Status.INSUFFICIENT_EVIDENCE, points, relationships,
                    ReferenceAnswerScope.MissingEvidence.noUsableEvidence());
        }
        // 图谱本身只证明方向和声明的条件，不能代替支持业务动作的正文。
        boolean partial = batch.status() != AssistantReadTools.Status.EVIDENCE || points.size() != excerpts.size()
                || points.isEmpty() && !calculation;
        return new Summary(partial ? Status.PARTIAL_EVIDENCE : Status.VERIFIED_EVIDENCE, points, relationships, null);
    }

    /** 未满足输入或待确认的业务金额不能被标记为已计算。原始结构化回执继续通过工具结果交付。 */
    private static boolean calculated(Object evidence) {
        return evidence instanceof ReferenceFormula.Receipt formula
                && formula.calculation().status() == ReferenceFormula.Status.CALCULATED
                || evidence instanceof CouponRefundTrial.Trial refund
                && refund.status() == CouponRefundTrial.Status.CALCULATED;
    }

    enum Status {
        VERIFIED_EVIDENCE("VERIFIED_EVIDENCE"), PARTIAL_EVIDENCE("PARTIAL_EVIDENCE"),
        INSUFFICIENT_EVIDENCE("INSUFFICIENT_EVIDENCE");

        private final String code;

        Status(String code) {
            this.code = code;
        }

        @JsonValue
        String code() {
            return code;
        }
    }

    /** 关系的引用、方向和类型来自已校验的同一条路径，声明条件留给调用者复核。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Relationship(String ref, String source, String target, String type, JsonNode conditions) {
        private static Relationship read(JsonNode edge) {
            return new Relationship(edge.path("ref").asString(), edge.path("source").asString(),
                    edge.path("target").asString(), edge.path("type").asString(), edge.path("conditions").isObject() ? edge.get("conditions") : null);
        }
    }

    /** 已验证只说明回执支持所列证据，题目完整度仍需按业务规则评测。 */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Summary(Status status, List<ReferenceAnswer.AnswerPoint> points, List<Relationship> relationships,
                   ReferenceAnswerScope.MissingEvidence missingEvidence) {}
}
