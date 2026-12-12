package bizatlas.v2.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;

/** 从已授权工具回执组合本地答案。保留原句及适用条件，由使用者核对当前现场事实。 */
final class LocalToolAnswer {
    private LocalToolAnswer() {}

    static Summary from(String question, AssistantReadTools.ToolBatch batch, ReferenceAnswerScope.MissingEvidence missing) {
        if (missing != null) {
            return new Summary(Status.INSUFFICIENT_EVIDENCE, List.of(), List.of(), missing, null,
                    localized(question, List.of(), List.of(), List.of(), null, missing, true));
        }
        var exactReads = batch.results().stream().map(AssistantReadTools.ToolEvidence::evidence)
                .filter(AssistantReadTools.ExactEvidence.class::isInstance).map(AssistantReadTools.ExactEvidence.class::cast).toList();
        var contexts = exactReads.stream().flatMap(exact -> Stream.concat(Stream.of(exact.row()), exact.supplements().stream())).toList();
        var excerpts = contexts.stream().map(ReferenceBusinessAnswer::localPoints).toList();
        var applicable = excerpts.stream().map(source -> source.stream()
                .filter(point -> !AnswerExampleScope.mismatched(question, point.quote())).toList()).toList();
        boolean automaticHandoff = ConversationGraph.handoffRequested(question) && ConversationGraph.exactReferences(question).isEmpty();
        var points = automaticHandoff ? ReferenceBusinessAnswer.localQuestionPoints(contexts, question, false,
                exactReads.stream().anyMatch(AssistantReadTools.ExactEvidence::focused))
                : boundedAcrossSources(applicable.stream().filter(source -> !source.isEmpty())
                        .limit(ReferenceBusinessAnswer.MAX_POINTS).toList());
        if (LocalBusinessAnswer.enabled()) points = ReferenceBusinessAnswer.omitExcludedCopies(points, contexts);
        var relationships = batch.results().stream().filter(AssistantReadTools.ReadTool.GRAPH::returnedIn)
                .map(AssistantReadTools.ToolEvidence::evidence).map(JsonNode.class::cast)
                .flatMap(receipt -> receipt.path("paths").path(0).path("edges").valueStream())
                .map(Relationship::read).toList();
        var calculation = batch.results().stream().map(AssistantReadTools.ToolEvidence::evidence)
                .map(LocalToolAnswer::calculated).filter(Objects::nonNull).findFirst().orElse(null);
        if (points.isEmpty() && relationships.isEmpty() && calculation == null) {
            var gap = ReferenceAnswerScope.MissingEvidence.noUsableEvidence();
            return new Summary(Status.INSUFFICIENT_EVIDENCE, points, relationships, gap, null,
                    localized(question, points, contexts, relationships, null, gap, true));
        }
        // 图谱本身只证明方向和声明的条件，不能代替支持业务动作的正文。
        boolean partial = batch.status() != AssistantReadTools.Status.EVIDENCE || !excerpts.equals(applicable)
                || points.isEmpty() && calculation == null;
        return new Summary(partial ? Status.PARTIAL_EVIDENCE : Status.VERIFIED_EVIDENCE, points, relationships, null,
                Mode.LOCAL_TOOL_ANSWER, localized(question, points, contexts, relationships, calculation, null, partial));
    }

    /** 工具选择可以由模型完成，业务答点及计算仍由本机核验生成。 */
    enum Mode {
        LOCAL_TOOL_ANSWER("LOCAL_TOOL_ANSWER");

        private final String code;

        Mode(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }

    /** 原卡优先，每个可读图谱证据至少留一个答点，避免整条路径仍只解释首卡。 */
    private static List<ReferenceAnswer.AnswerPoint> boundedAcrossSources(List<List<ReferenceAnswer.AnswerPoint>> sources) {
        var points = new ArrayList<ReferenceAnswer.AnswerPoint>();
        for (int index = 0; index < sources.size(); index++) {
            int reserved = sources.size() - index - 1;
            var exact = sources.get(index);
            int available = ReferenceBusinessAnswer.MAX_POINTS - points.size() - reserved;
            points.addAll(exact.subList(0, Math.min(exact.size(), available)));
        }
        return List.copyOf(points);
    }

    /** 未满足输入或待确认的业务金额不能被标记为已计算。原始结构化回执继续通过工具结果交付。 */
    private static LocalBusinessAnswer.Tool calculated(Object evidence) {
        if (evidence instanceof ReferenceFormula.Receipt formula
                && formula.calculation().status() == ReferenceFormula.Status.CALCULATED) return LocalBusinessAnswer.Tool.FORMULA;
        if (evidence instanceof CouponRefundTrial.Trial refund
                && refund.status() == CouponRefundTrial.Status.CALCULATED) return LocalBusinessAnswer.Tool.REFUND_TRIAL;
        return null;
    }

    private static LocalBusinessAnswer.Summary localized(String question, List<ReferenceAnswer.AnswerPoint> points,
                                                        List<JsonNode> contexts, List<Relationship> relationships,
                                                        LocalBusinessAnswer.Tool tool, ReferenceAnswerScope.MissingEvidence missing,
                                                        boolean partial) {
        return LocalBusinessAnswer.enabled() ? LocalBusinessAnswer.composeTool(question, points, contexts, relationships,
                tool, missing == null ? null : missing.guidance(), partial) : null;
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
        static Relationship read(JsonNode edge) {
            return new Relationship(edge.path("ref").asString(), edge.path("source").asString(),
                    edge.path("target").asString(), edge.path("type").asString(), edge.path("conditions").isObject() ? edge.get("conditions") : null);
        }
    }

    /** 已验证只说明回执支持所列证据，题目完整度仍需按业务规则评测。 */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Summary(Status status, List<ReferenceAnswer.AnswerPoint> points, List<Relationship> relationships,
                   ReferenceAnswerScope.MissingEvidence missingEvidence, Mode mode, LocalBusinessAnswer.Summary businessAnswer) {}
}
