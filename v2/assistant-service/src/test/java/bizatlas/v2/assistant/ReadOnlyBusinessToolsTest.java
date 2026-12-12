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
                var result = ConversationGraph.read(81, List.of(ROOT, MISSING, TARGET, "fixture.graph.not-called@1"),
                        "fixture", client, origin);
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
