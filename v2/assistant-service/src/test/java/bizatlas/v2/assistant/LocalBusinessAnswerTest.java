package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalBusinessAnswerTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SHA256 = "a".repeat(64);
    private static final String RULE = "rule.example.dispatch";
    private static final String ACTION = "func.example.dispatch";
    private static final String EDGE = "relation.example.dispatch@1";

    @Test
    void joinsVerifiedRuleAndOperationAndExplainsMissingScopeAndExecutionFields() {
        String question = "跨系统交接部分拒绝后怎么办？已开工如何处置？逐工序执行反馈有哪些订单、工序、版本、实际开始和结束时间及数量？";
        var rule = source(RULE, "计划被拒绝时应保留原有效计划。已开工的工序应进入例外处置。");
        var operation = source(ACTION, "操作员须按原请求标识回查处理回执。执行回执应包含工序实际开始时间。");
        var graph = new ConversationGraph.Result(ConversationGraph.Status.VERIFIED, JSON.valueToTree(Map.of("edges", List.of(Map.of(
                "ref", EDGE, "type", "GOVERNS", "source", RULE + "@1", "target", ACTION + "@1", "conditions", Map.of("scenario", "重新提交"))))));
        var receipt = receipt(List.of(rule, operation), graph, null);

        var answer = LocalBusinessAnswer.compose(question, receipt, List.of(rule, operation));

        assertEquals(LocalBusinessAnswer.Status.PARTIAL_EVIDENCE, answer.status());
        var synthesis = answer.sections().getFirst();
        assertEquals(LocalBusinessAnswer.Kind.DERIVATION, synthesis.kind());
        assertEquals(List.of(0, 2), synthesis.pointIndexes());
        assertEquals(List.of(EDGE), synthesis.relationshipRefs());
        assertTrue(answer.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN
                && section.dimension() == LocalBusinessAnswer.Dimension.EXCEPTION && section.text().contains("哪些项")));
        assertTrue(answer.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN
                && section.dimension() == LocalBusinessAnswer.Dimension.HANDOFF && section.text().contains("实际时间、数量或状态")));
        assertEquals("操作员须按原请求标识回查处理回执。", receipt.points().get(2).quote());
        assertEquals(SHA256, receipt.points().get(2).sourceLocation().inputSha256());
    }

    @Test
    void rebuildsStoredSynthesisAndOmitsPointsWhenAuthorityChangesExclusionsOrDigest() throws Exception {
        var row = source(RULE, "✨适用条件是货主已确认。确认以上条件后应按原记录提交申请。");
        var current = new AtomicReference<JsonNode>(row);
        var receipt = receipt(List.of(row), null, null);
        String question = "适用条件和办理步骤是什么？";
        var response = JSON.<ObjectNode>valueToTree(receipt);
        response.set("businessAnswer", JSON.valueToTree(LocalBusinessAnswer.compose(question, receipt, List.of(row))));
        var saved = (ObjectNode) LocalBusinessAnswer.forHistory(response);
        assertTrue(saved.path("businessAnswer").isMissingNode());
        assertTrue(LocalBusinessAnswer.hasHistoryMarker(saved));
        assertTrue(saved.path("evidence").path(0).path("answerPointExclusions").isMissingNode());
        assertTrue(response.path("evidence").path(0).path("answerPointExclusions").isArray());
        assertTrue(ReferenceBusinessAnswer.replay(saved, question).path("points").isMissingNode());
        saved.putObject("businessAnswer").put("text", "不得披露保存的未验证文本");
        var address = new InetSocketAddress("127.0.0.1", 0);
        var server = HttpServer.create(address, 0);
        server.createContext("/api/v2/knowledge/reference/releases/83/answer-evidence", request -> {
            try (request) {
                if (!"Bearer fixture".equals(request.getRequestHeaders().getFirst("Authorization"))) {
                    request.sendResponseHeaders(403, -1);
                    return;
                }
                byte[] body = JSON.writeValueAsBytes(Map.of("sequence", 83, "evidence", List.of(current.get())));
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        server.start();
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        try (var client = ReferenceAssistant.transport()) {
            var original = replay(saved, question, "fixture", client, origin);
            assertEquals(2, original.path("points").size());
            assertFalse(original.toString().contains("不得披露保存的未验证文本"));
            assertTrue(original.path(LocalBusinessAnswer.HISTORY_MARKER).isMissingNode());
            assertTrue(original.path("businessAnswer").path("sections").valueStream()
                    .anyMatch(section -> "DERIVATION".equals(section.path("kind").asText())));

            var copy = row.deepCopy();
            var first = receipt.points().getFirst().sourceLocation();
            copy.putArray("answerPointExclusions").addObject()
                    .put("startCodePoint", first.startCodePoint()).put("endCodePoint", first.endCodePoint());
            current.set(copy);
            var excluded = replay(saved, question, "fixture", client, origin);
            assertEquals(1, excluded.path("points").size());
            assertTrue(excluded.path("businessAnswer").path("sections").valueStream()
                    .noneMatch(section -> "DERIVATION".equals(section.path("kind").asText())));
            assertEquals(0, excluded.path("businessAnswer").path("sections").valueStream()
                    .filter(section -> section.has("pointIndexes")).findFirst().orElseThrow().path("pointIndexes").path(0).asInt());

            current.set(row.deepCopy().put("inputSha256", "b".repeat(64)));
            assertTrue(replay(saved, question, "fixture", client, origin).path("points").isMissingNode());
            assertTrue(replay(saved, question, "revoked", client, origin).path("points").isMissingNode());
            assertEquals(2, saved.path("points").size());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void calculationCoverageRequiresVerifiedReceiptAndRetainsUnknownExternalAmounts() {
        String question = "试算券分摊，同时查证实际退款金额和到账金额。";
        var refund = new CouponRefundTrial.Trial(CouponRefundTrial.Status.CALCULATED, source(RULE, "").path("reference"),
                List.of(), List.of());
        var tools = new ConversationBusinessTools.Result(null, null, refund);
        var summary = LocalBusinessAnswer.compose(question, receipt(List.of(), null, tools), List.of());
        assertEquals(LocalBusinessAnswer.Status.PARTIAL_EVIDENCE, summary.status());
        assertEquals("refundTrial", summary.sections().getFirst().tool());
        assertEquals(LocalBusinessAnswer.Kind.DERIVATION, summary.sections().getFirst().kind());
        assertTrue(summary.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN
                && section.text().contains("结算凭据")));
    }

    @Test
    void excludesAFormattingOnlyCopyButKeepsIndependentProcedure() {
        String blocked = "可以按未确认范围直接替换在途任务。";
        var rule = source(RULE, blocked);
        rule.putArray("answerPointExclusions").addObject()
                .put("startCodePoint", 0).put("endCodePoint", blocked.codePointCount(0, blocked.length()));
        var copy = source(ACTION, "可以按未确认范围， 直接替换在途任务！审批后应保留处理凭据。");
        var points = ReferenceBusinessAnswer.localPoints(copy);

        var eligible = ReferenceBusinessAnswer.omitExcludedCopies(points, List.of(rule, copy));

        assertEquals(List.of("审批后应保留处理凭据。"), eligible.stream().map(ReferenceAnswer.AnswerPoint::quote).toList());
        assertEquals(2, points.size());
    }

    @Test
    void excludesCompleteSentencesOfAMultiSentenceBlockedSpanEvenWhenTheTailWasTruncated() {
        String first = "可以按未确认范围直接替换在途任务。";
        String second = "审批前可以将实收凭据标记为已结算。";
        String tail = "后台操作员可以暂停后续人工审核";
        String blocked = first + second + tail;
        var rule = source(RULE, blocked).put("truncated", true);
        rule.putArray("answerPointExclusions").addObject()
                .put("startCodePoint", 0).put("endCodePoint", blocked.codePointCount(0, blocked.length()));
        var otherSource = source(ACTION, first + "审批前，可以将实收凭据标记为已结算！" + tail + "。");

        var eligible = ReferenceBusinessAnswer.omitExcludedCopies(ReferenceBusinessAnswer.localPoints(otherSource), List.of(rule, otherSource));

        assertEquals(List.of(tail + "。"), eligible.stream().map(ReferenceAnswer.AnswerPoint::quote).toList());
        var complete = rule.deepCopy().put("truncated", false);
        assertTrue(ReferenceBusinessAnswer.excludedLocalQuotes(List.of(complete))
                .contains(ReferenceBusinessAnswer.canonicalQuote(blocked)));
        assertTrue(ReferenceBusinessAnswer.omitExcludedCopies(ReferenceBusinessAnswer.localPoints(otherSource),
                List.of(complete, otherSource)).isEmpty());
    }

    @Test
    void labelsDesignRecommendationAndBindsItToTheRuleAndException() {
        var row = source(RULE, "只有签收人核验权限后才可确认入库。回传超时时必须先查原请求。");
        var receipt = receipt(List.of(row), null, null);

        var answer = LocalBusinessAnswer.compose("如何设计验收标准？", receipt, List.of(row));

        var proposal = answer.sections().stream().filter(section -> section.kind() == LocalBusinessAnswer.Kind.RECOMMENDATION)
                .findFirst().orElseThrow();
        assertEquals(LocalBusinessAnswer.Dimension.DESIGN, proposal.dimension());
        assertEquals(List.of(0, 1), proposal.pointIndexes());
    }

    @Test
    void genericRetryWordingDoesNotCoverTheScopeOrTheCurrentBusinessResult() {
        var row = source(RULE, "处理回执超时之后需要重试。提交失败时也可以再次重试。");
        var answer = LocalBusinessAnswer.compose("该单是否已经结算？MES 回执超时后如何重试？",
                receipt(List.of(row), null, null), List.of(row));

        assertEquals(LocalBusinessAnswer.Status.PARTIAL_EVIDENCE, answer.status());
        assertTrue(answer.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN
                && section.dimension() == LocalBusinessAnswer.Dimension.CONCLUSION && section.text().contains("实际状态")));
        assertTrue(answer.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN
                && section.dimension() == LocalBusinessAnswer.Dimension.RECOVERY && section.text().contains("触发条件")));
    }

    @Test
    void ignoresAnOpeningSentenceDelimiterWhenMatchingAnExcludedCopy() {
        String quote = "审批结果不明时直接替换在途任务。";
        var rule = source(RULE, quote);
        rule.putArray("answerPointExclusions").addObject().put("startCodePoint", 0)
                .put("endCodePoint", quote.codePointCount(0, quote.length()));
        var neighboring = source(ACTION, "；" + quote);
        var points = ReferenceBusinessAnswer.localPoints(neighboring);
        assertFalse(points.isEmpty());
        assertTrue(ReferenceBusinessAnswer.omitExcludedCopies(points, List.of(rule, neighboring)).isEmpty());
    }

    @Test
    void verifiedScopeIsLimitedToAnExplicitlyRequestedExactPath() {
        var graph = new ConversationGraph.Result(ConversationGraph.Status.VERIFIED, JSON.valueToTree(Map.of("edges", List.of(Map.of(
                "ref", EDGE, "type", "GOVERNS", "source", RULE + "@1", "target", ACTION + "@1")))));
        var receipt = receipt(List.of(), graph, null);

        var exact = LocalBusinessAnswer.compose("这条有向关系 " + RULE + "@1 和 " + ACTION + "@1", receipt, List.of());
        assertEquals(LocalBusinessAnswer.Status.VERIFIED_EVIDENCE, exact.status());

        var inferred = LocalBusinessAnswer.compose("这两个模块有什么有向关系？", receipt, List.of());
        assertEquals(LocalBusinessAnswer.Status.PARTIAL_EVIDENCE, inferred.status());
        assertTrue(inferred.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN));
    }

    @Test
    void examplesAndNeighborSystemRecordsDoNotBecomeHandoffFacts() {
        var rule = source("rule.manufacturing.aps-release", "发布失败后需按原排程版本查证 MES 回执。");
        var sameTopic = source("case.manufacturing.aps-replan", "已开工的工序在本案例里进入人工处理。");
        var otherSystem = source("scn.manufacturing.eam-maintenance", "维修工单失败后需由维修人员回传确认记录。");
        var otherRule = source("rule.manufacturing.eam-maintenance", "维修审批员应核验原维修计划状态。");
        var sources = List.<JsonNode>of(rule, sameTopic, otherSystem, otherRule);
        var receipt = receipt(sources, null, null);
        String question = "APS 和 MES 交接失败后，已开工怎么处置？";

        var business = LocalBusinessAnswer.compose(question, receipt, sources);
        var shown = business.sections().stream().flatMap(section -> section.pointIndexes().stream()).toList();
        assertEquals(List.of(0), shown);
        assertEquals(4, receipt.evidence().size());
        assertTrue(business.sections().stream().anyMatch(section -> section.kind() == LocalBusinessAnswer.Kind.UNKNOWN
                && section.text().contains("已开工")));

        var example = LocalBusinessAnswer.compose(question + " 可以举例吗？", receipt, sources);
        var references = example.sections().stream().filter(section -> section.kind() == LocalBusinessAnswer.Kind.REFERENCE)
                .findFirst().orElseThrow();
        assertEquals(List.of(1), references.pointIndexes());
    }

    @Test
    void explicitlySelectedScenarioRemainsAReferenceOnReplay() {
        var selected = source("scn.manufacturing.eam-maintenance", "维修工单失败后需由维修人员回传确认记录。");
        var receipt = new ReferenceAnswer.Receipt(83, ReferenceBusinessAnswer.PROMPT, ReferenceAnswer.Status.RETRIEVAL_ONLY,
                List.of(ReferenceAnswer.Context.read(selected)), null, ReferenceBusinessAnswer.localPoints(selected),
                null, null, ReferenceAnswer.FallbackReason.LOCAL_KNOWLEDGE_CONTEXT, null, null);
        String question = "说明这份知识中的处理方式。";
        var business = LocalBusinessAnswer.compose(question, receipt, List.of(selected));
        assertEquals(List.of(LocalBusinessAnswer.Kind.REFERENCE), business.sections().stream().map(LocalBusinessAnswer.Section::kind).toList());
        var response = JSON.<ObjectNode>valueToTree(receipt);
        response.set("businessAnswer", JSON.valueToTree(business));
        var stored = LocalBusinessAnswer.forHistory(response);

        assertEquals(response.path("businessAnswer"), LocalBusinessAnswer.replay(stored, question).path("businessAnswer"));
    }

    private static JsonNode replay(JsonNode stored, String question, String token, java.net.http.HttpClient client, URI authority)
            throws IOException, InterruptedException {
        return LocalBusinessAnswer.replay(
                ReferenceBusinessAnswer.replay(stored, question, token, client, authority, Duration.ofSeconds(2)), question);
    }

    private static ObjectNode source(String id, String excerpt) {
        var source = JSON.createObjectNode();
        source.putObject("reference").put("sequence", 83).put("knowledgeId", id).put("version", 1);
        return source.put("title", id).put("excerpt", excerpt).put("truncated", false).put("inputSha256", SHA256)
                .set("answerPointExclusions", JSON.createArrayNode());
    }

    private static ReferenceAnswer.Receipt receipt(List<JsonNode> rows, ConversationGraph.Result graph,
                                                     ConversationBusinessTools.Result tools) {
        var points = new ArrayList<ReferenceAnswer.AnswerPoint>();
        rows.forEach(row -> points.addAll(ReferenceBusinessAnswer.localPoints(row)));
        return new ReferenceAnswer.Receipt(83, ReferenceBusinessAnswer.PROMPT, ReferenceAnswer.Status.RETRIEVAL_ONLY,
                rows.stream().map(ReferenceAnswer.Context::read).toList(), null, List.copyOf(points),
                graph, tools, ReferenceAnswer.FallbackReason.MODEL_NOT_AVAILABLE, null, null);
    }
}
