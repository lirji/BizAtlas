package bizatlas.v2.assistant;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadOnlyBusinessToolsTest {
    private static final String PROJECT = "12345678-1234-1234-1234-123456789abc";
    private static final String ROOT = "fixture.graph.root@1";
    private static final String MISSING = "fixture.graph.missing@1";
    private static final String TARGET = "fixture.graph.target@2";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void buildsToolsOnlyFromExplicitAuthorizedInputsAndKeepsDecimalFacts() {
        var allowed = List.of(AssistantReadTools.ReadTool.values());
        String question = "项目 " + PROJECT + " 修订 2，公式 fixture.metric.capacity@3 “库容” size=5.25";
        var plan = AssistantReadTools.localPlan(question, allowed);
        assertEquals(List.of(AssistantReadTools.ReadTool.FORMULA, AssistantReadTools.ReadTool.PROJECT, AssistantReadTools.ReadTool.EXACT),
                plan.stream().map(AssistantReadTools.Choice::tool).toList());
        assertEquals("fixture.metric.capacity", plan.getFirst().arguments().path("knowledgeId").asString());
        assertEquals(3, plan.getFirst().arguments().path("version").asInt());
        assertEquals("5.25", plan.getFirst().arguments().path("facts").path("size").decimalValue().toPlainString());
        assertEquals(PROJECT, plan.get(1).arguments().path("key").asString());
        assertEquals(2, plan.get(1).arguments().path("revision").asInt());
        assertTrue(AssistantReadTools.localPlan(question, List.of(AssistantReadTools.ReadTool.SEARCH)).isEmpty());
        assertFalse(AssistantReadTools.localPlan(question + " size=6 修订 3", allowed).stream()
                .anyMatch(choice -> choice.tool() == AssistantReadTools.ReadTool.FORMULA
                        || choice.tool() == AssistantReadTools.ReadTool.PROJECT));
    }

    @Test
    void bindsTheAuthorityMetricOnlyWhenTheQuestionSuppliesTwoUnambiguousMinuteValues() {
        var allowed = List.of(AssistantReadTools.ReadTool.FORMULA);
        String question = "同一资源、班次和排程版本，有效班次０分钟，已排时长15分钟。排程负荷率怎么展示？";
        var input = ConversationBusinessTools.formulaInput(question);
        assertEquals("metric.manufacturing.aps-scheduling@1", input.exact());
        assertEquals("排程负荷率", input.label());
        assertEquals(15, input.facts().path("planned").decimalValue().intValueExact());
        assertEquals(0, input.facts().path("available").decimalValue().intValueExact());
        assertEquals(AssistantReadTools.ReadTool.FORMULA, AssistantReadTools.localPlan(question, allowed).getFirst().tool());
        assertTrue(ConversationBusinessTools.usesLocalInputs(question));
        String chinese = question.replace("０分钟", "零分钟").replace("15分钟", "十五分钟");
        assertTrue(ConversationBusinessTools.usesLocalInputs(chinese));
        assertNull(ConversationBusinessTools.formulaInput(chinese));
        assertNull(ConversationBusinessTools.formulaInput(question.replace("15分钟", "1⁵分钟")));
        assertNull(ConversationBusinessTools.formulaInput(question.replace("15分钟", "15小时")));
        assertNull(ConversationBusinessTools.formulaInput(question.replace("15分钟", "15分钟或17分钟")));
        assertNull(ConversationBusinessTools.formulaInput(question + "metric.test.other@2"));
        assertNull(ConversationBusinessTools.formulaInput("A班有效班次180分钟，B班已排144分钟，排程负荷率是多少？"));
        assertNull(ConversationBusinessTools.formulaInput(question.replace("已排时长", "B班已排时长")));
        assertNull(ConversationBusinessTools.formulaInput(question + "已排时长来自不同版本。"));
        assertNull(ConversationBusinessTools.formulaInput(question.replace("同一资源、班次和排程版本，", "")));
        var same = ConversationBusinessTools.formulaInput(
                "同一资源、同一班次、同一排程版本：已排144分钟，可用班次180分钟。排程负荷率是多少？");
        assertEquals(180, same.facts().path("available").asInt());
    }

    @Test
    void neverTruncatesAmbiguousCapacityToZeroInExplicitFormulas() {
        String prefix = "公式 metric.manufacturing.aps-scheduling@1 “排程负荷率” planned=15 available=";
        for (var invalid : List.of("0²", "0０", "0 5", "0 .5", "0．5", "0或5", "0万", "0 或60", "0 ．5", "0,60", "0,available=5")) {
            assertNull(ConversationBusinessTools.formulaInput(prefix + invalid));
        }
        var reverse = ConversationBusinessTools.formulaInput(
                "公式 metric.manufacturing.aps-scheduling@1 “排程负荷率”：available=12.5，planned=2。");
        assertEquals("12.5", reverse.facts().path("available").asText());
        assertEquals(0, ConversationBusinessTools.formulaInput(prefix + "0").facts().path("available").asInt(-1));
    }

    @Test
    void addsReviewOnlyToTheAuthorizedApsZeroCapacityReceipt() {
        var reference = new ObjectMapper().createObjectNode().put("sequence", 83)
                .put("knowledgeId", "metric.manufacturing.aps-scheduling").put("version", 1);
        var zero = new ReferenceFormula.Result(ReferenceFormula.Status.ZERO_DENOMINATOR, null, null, "%",
                List.of("同一排程版本"), List.of());
        var receipt = new ReferenceFormula.Receipt(reference, "排程负荷率", zero);
        var reviewed = ConversationBusinessTools.withCapacityReview(receipt);
        assertEquals(reference, reviewed.reference());
        assertEquals(ReferenceFormula.Status.ZERO_DENOMINATOR, reviewed.calculation().status());
        assertNull(reviewed.calculation().value());
        assertNull(reviewed.calculation().expression());
        var conditions = reviewed.calculation().conditionsToConfirm();
        assertEquals("同一排程版本", conditions.getFirst());
        assertTrue(conditions.getLast().contains("已排工序占用"));
        assertEquals(1, zero.conditionsToConfirm().size());

        var calculated = new ReferenceFormula.Result(ReferenceFormula.Status.CALCULATED,
                java.math.BigDecimal.valueOf(80), "144/180", "%", List.of(), List.of());
        for (var other : List.of(new ReferenceFormula.Receipt(reference, "排程负荷率", calculated),
                new ReferenceFormula.Receipt(reference, "另一指标", zero),
                new ReferenceFormula.Receipt(reference.deepCopy().put("version", 2), "排程负荷率", zero),
                new ReferenceFormula.Receipt(reference.deepCopy().put("knowledgeId", "metric.other"), "排程负荷率", zero))) {
            assertEquals(other, ConversationBusinessTools.withCapacityReview(other));
        }
    }

    @Test
    void triesAnotherAuthorizedTargetIfTheFirstDirectedPathIsMissing() throws Exception {
        var requests = new ArrayList<String>();
        try (var client = ReferenceAssistant.transport()) {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v2/graph/reference/releases/81/path", exchange -> {
                var query = exchange.getRequestURI().getQuery();
                requests.add(query);
                assertEquals("Bearer fixture", exchange.getRequestHeaders().getFirst("Authorization"));
                try (exchange) {
                    if (query.endsWith("target=" + MISSING)) {
                        exchange.sendResponseHeaders(404, -1);
                        return;
                    }
                    var bytes = receipt().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            });
            server.start();
            try {
                var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
                var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
                var result = ConversationGraph.measuredRead(81, List.of(ROOT, MISSING, TARGET, "fixture.graph.not-called@1"),
                        "fixture", client, origin, false, List.of(), meters);
                assertEquals(2, meters.get("bizatlas.assistant.graph.attempts").tag("status", "VERIFIED").summary().totalAmount());
                assertEquals(1, meters.get("bizatlas.assistant.graph.duration").tag("status", "VERIFIED").timer().count());
                assertEquals(ConversationGraph.Status.VERIFIED, result.status());
                assertEquals(TARGET, result.route().path("nodes").path(1).path("ref").asString());
                assertEquals(List.of("root=" + ROOT + "&target=" + MISSING, "root=" + ROOT + "&target=" + TARGET), requests);
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    void rejectsCyclesAndEdgesThatDoNotMatchTheirDirection() {
        var route = JSON.readTree(receipt()).path("paths").get(0);
        assertEquals(503, assertThrows(GraphReference.EvidenceUnavailable.class, () ->
                GraphReference.verifyRoute(route.path("nodes"), JSON.readTree("""
                        [{"ref":"rel.fixture.link@1","source":"fixture.graph.target@2","target":"fixture.graph.root@1","type":"DEPENDS_ON"}]
                        """))).status);
        assertEquals(503, assertThrows(GraphReference.EvidenceUnavailable.class, () ->
                GraphReference.verifyRoute(JSON.readTree("""
                        [{"ref":"fixture.graph.root@1","title":"起点"},{"ref":"fixture.graph.root@1","title":"旧起点"}]
                        """), JSON.readTree("""
                        [{"ref":"rel.fixture.link@1","source":"fixture.graph.root@1","target":"fixture.graph.root@1","type":"DEPENDS_ON"}]
                        """))).status);
    }

    private static String receipt() {
        return """
                {"sequence":81,"graphSha256":"%s","paths":[{"nodes":[{"ref":"%s","title":"起点"},{"ref":"%s","title":"目标"}],
                "edges":[{"ref":"rel.fixture.link@1","source":"%s","target":"%s","type":"DEPENDS_ON"}]}]}
                """.formatted("a".repeat(64), ROOT, TARGET, ROOT, TARGET);
    }
}
