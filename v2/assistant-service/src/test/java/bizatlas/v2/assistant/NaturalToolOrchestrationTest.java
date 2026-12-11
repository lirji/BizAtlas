package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import bizatlas.contract.error.ValidationException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 用真实 Spring AI 适配和回环工具验证出站计划、授权和部分证据交付。 */
class NaturalToolOrchestrationTest {
    private static final long RELEASE = 81;
    private static final String ROOT = "rule.example.capacity@1";
    private static final String MISSING = "cap.example.missing@1";
    private static final String TARGET = "cap.example.schedule@1";
    private static final String QUESTION = "构拟排程：核对产能规则以及上下游关系。";
    private static final String SAFE_SCOPES = "assistant.explain assistant.tools.read assistant.model.external assistant.model.openai "
            + "knowledge.search.read knowledge.membership.read knowledge.assistant.context";
    private static final String LOCAL_TOKEN = "fixture-current-caller";
    private static final String PROVIDER_FIXTURE_KEY = "fixture-provider-key";
    private static final String MODEL = "fixture-model";
    private static final Instant NOW = Instant.parse("2026-12-11T00:01:00Z");
    private static final List<AssistantReadTools.ReadTool> ALLOWED = List.of(AssistantReadTools.ReadTool.values());
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir Path work;

    @Test
    void selectsThreeActualAdaptersAndSharesOneLocalSearchWithoutSendingEvidence() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            var usage = new ArrayList<AssistantModel.Usage>();
            var result = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, usage::add, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.EVIDENCE, result.status());
            assertEquals(List.of("search_reference_knowledge", "read_reference_version", "read_reference_path"),
                    result.results().stream().map(AssistantReadTools.ToolEvidence::tool).toList());
            assertEquals(1, fixture.searches.get());
            assertEquals(2, fixture.graphReads.get());
            assertEquals(3, fixture.policies.get());
            assertEquals(1, usage.size());
            assertEquals(usage.getFirst(), result.selectionModel());
            assertEquals(51, result.selectionModel().inputTokens());
            var graph = (JsonNode) result.results().getLast().evidence();
            var edge = graph.path("paths").path(0).path("edges").path(0);
            assertEquals(ROOT, edge.path("source").asString());
            assertEquals(TARGET, edge.path("target").asString());
            assertEquals("RELATED_TO", edge.path("type").asString());
            assertEquals("只在计划已发布时参考。", edge.path("condition").asString());

            var delivered = fixture.providerBody.get();
            assertEquals(QUESTION, delivered.path("messages").path(1).path("content").asString());
            assertEquals("required", delivered.path("tool_choice").asString());
            assertEquals(4, delivered.path("tools").size());
            assertTrue(delivered.path("tools").valueStream().allMatch(tool ->
                    tool.path("function").path("parameters").path("properties").isEmpty()));
            for (String local : List.of(ROOT, TARGET, LOCAL_TOKEN, "已确认资源", "只在计划已发布时参考。")) {
                assertFalse(delivered.toString().contains(local));
            }
            assertEquals(1, Files.readAllLines(work.resolve("ledger")).size());

            var exhausted = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {}, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.NEEDS_INPUT, exhausted.status());
            assertNull(exhausted.selectionModel());
            assertEquals(1, fixture.providerCalls.get());
            assertEquals(1, fixture.searches.get());
        }
    }

    @Test
    void matchesReverseRankedAndNonFirstCandidatesWithoutChangingEdgeOrientation() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            var ranked = List.of(MISSING, TARGET, ROOT);
            var verified = GraphReference.rankedPath(client, fixture.origin, RELEASE, ranked, LOCAL_TOKEN, true);
            assertEquals(6, fixture.graphReads.get());
            assertEquals(ROOT, verified.at("/paths/0/edges/0/source").asString());
            assertEquals(TARGET, verified.at("/paths/0/edges/0/target").asString());
            assertEquals(404, assertThrows(GraphReference.EvidenceUnavailable.class, () -> GraphReference.rankedPath(
                    client, fixture.origin, RELEASE, List.of(TARGET, ROOT), LOCAL_TOKEN, false)).status);
        }
    }

    @Test
    void rechecksPolicyBeforeReadsAndDoesNotDiscloseChangedResults() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.changedPolicyAt.set(2);
            assertThrows(GraphExplanation.SourceChanged.class, () -> AssistantReadTools.readMultiple(RELEASE, QUESTION,
                    caller(), true, ignored -> {}, client, fixture.origins(), fixture.router()));
            assertEquals(1, fixture.providerCalls.get());
            assertEquals(0, fixture.searches.get());
        }
    }

    @Test
    void keepsGraphAuthorizationFailureVisibleEvenWithSearchAndExactEvidence() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.graphDenied.set(true);
            assertEquals(403, assertThrows(GraphReference.EvidenceUnavailable.class, () ->
                    AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {}, client,
                            fixture.origins(), fixture.router())).status);
            assertEquals(1, fixture.graphReads.get());
        }
    }

    @Test
    void rejectsAnInjectedArgumentARepeatedActionAndPrivateOrUndeclaredTools() {
        var search = call("search_reference_knowledge", "{}");
        var graph = call("read_reference_path", "{}");
        var forbidden = call("read_project_revision", "{}");
        var injection = call("read_reference_version", "{\"reference\":\"" + ROOT + "\"}");
        var decline = call("decline_reference_tools", "{}");
        for (var plan : List.of(List.of(search, search), List.of(search, injection), List.of(search, forbidden),
                List.of(search, graph, graph, graph), List.of(search, decline))) {
            assertThrows(ValidationException.class,
                    () -> AssistantReadTools.selectNaturalTools(QUESTION, ALLOWED, mockPlanner(plan)));
        }
        assertThrows(ValidationException.class, () -> AssistantReadTools.selectNaturalTools(QUESTION,
                List.of(AssistantReadTools.ReadTool.SEARCH), mockPlanner(List.of(search, graph))));
        assertTrue(assertDoesNotThrow(() -> AssistantReadTools.selectNaturalTools(QUESTION, ALLOWED,
                mockPlanner(List.of(decline)))).isEmpty());
    }

    private static Jwt caller() {
        return Jwt.withTokenValue(LOCAL_TOKEN).header("alg", "RS256").subject("fixture")
                .issuedAt(NOW).expiresAt(NOW.plusSeconds(120)).claim("scope", SAFE_SCOPES).build();
    }

    private static AssistantMessage.ToolCall call(String name, String args) {
        return new AssistantMessage.ToolCall(name, "function", name, args);
    }

    private static AssistantModel mockPlanner(List<AssistantMessage.ToolCall> plan) {
        var reply = AssistantMessage.builder().content("").toolCalls(plan).build();
        return new SpringAssistantModel(prompt -> new ChatResponse(List.of(new Generation(reply))), JSON,
                AssistantModelRouter.Provider.DEEPSEEK, null, MODEL, false, ignored -> {}, DeepSeekAssistantModel::tools);
    }

    /** 回环模拟供应商及各业务接口；每个分支检查实际调用使用的身份和不可越权的定向边。 */
    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final URI origin;
        private final Path folder;
        private final AtomicInteger providerCalls = new AtomicInteger();
        private final AtomicInteger searches = new AtomicInteger();
        private final AtomicInteger graphReads = new AtomicInteger();
        private final AtomicInteger policies = new AtomicInteger();
        private final AtomicInteger changedPolicyAt = new AtomicInteger(Integer.MAX_VALUE);
        private final java.util.concurrent.atomic.AtomicBoolean graphDenied = new java.util.concurrent.atomic.AtomicBoolean();
        private final AtomicReference<JsonNode> providerBody = new AtomicReference<>();

        private Fixture(Path folder) throws Exception {
            this.folder = folder;
            var tools = AssistantReadTools.naturalDefinitions(ALLOWED);
            var payload = ModelDispatchApproval.payload(Long.toString(RELEASE),
                    ReferenceAssistant.prompt(AssistantReadTools.MULTIPLE_PROMPT), QUESTION, tools);
            var grant = new ModelDispatchApproval.Grant("controlled-agent", AssistantModelRouter.Provider.OPENAI,
                    AssistantModelRouter.Task.TOOL_SELECTION, MODEL, "global", "fixture-approval",
                    ModelDispatchApproval.credentialSha256(PROVIDER_FIXTURE_KEY), NOW.plusSeconds(120), Set.of(payload.sha256()),
                    1, 1, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);
            Files.write(folder.resolve("approval"), JSON.writeValueAsBytes(new ModelDispatchApproval.Policy(List.of(grant))));
            Files.createFile(folder.resolve("ledger"));
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            server.createContext("/v1/chat/completions", this::model);
            server.createContext("/api/v2/knowledge/reference/releases/81/memberships/verify", this::policy);
            server.createContext("/api/v2/search/reference/releases/81/knowledge", this::search);
            server.createContext("/api/v2/knowledge/reference/releases/81/answer-evidence", this::exact);
            server.createContext("/api/v2/graph/reference/releases/81/path", this::graph);
            server.start();
        }

        private AssistantModelRouter router() {
            return new AssistantModelRouter(Map.of("OPENAI_API_KEY", PROVIDER_FIXTURE_KEY,
                    "BIZATLAS_V2_AI_EXTERNAL_ENABLED", "true", "BIZATLAS_V2_AI_OPENAI_MODEL", MODEL,
                    "BIZATLAS_V2_AI_APPROVAL_FILE", folder.resolve("approval").toString(),
                    "BIZATLAS_V2_AI_LEDGER_FILE", folder.resolve("ledger").toString()),
                    Clock.fixed(NOW, ZoneOffset.UTC), origin, origin.resolve("/v1"));
        }

        private AssistantReadTools.ReadOrigins origins() {
            return new AssistantReadTools.ReadOrigins(origin, origin, origin);
        }

        private void model(HttpExchange exchange) throws IOException {
            try (exchange) {
                providerCalls.incrementAndGet();
                assertEquals("Bearer " + PROVIDER_FIXTURE_KEY, exchange.getRequestHeaders().getFirst("Authorization"));
                assertEquals(1, Files.readAllLines(folder.resolve("ledger")).size());
                providerBody.set(JSON.readTree(exchange.getRequestBody()));
                send(exchange, 200, JSON.readTree("""
                        {"id":"fixture-job","object":"chat.completion","created":1,"model":"fixture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","content":null,"tool_calls":[
                           {"id":"1","type":"function","function":{"name":"search_reference_knowledge","arguments":"{}"}},
                           {"id":"2","type":"function","function":{"name":"read_reference_version","arguments":"{}"}},
                           {"id":"3","type":"function","function":{"name":"read_reference_path","arguments":"{}"}}
                         ]},"finish_reason":"tool_calls"}],
                         "usage":{"prompt_tokens":51,"completion_tokens":14,"total_tokens":65}}
                        """));
            }
        }

        private void policy(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                assertEquals(JSON.readTree("{\"references\":[]}"), JSON.readTree(exchange.getRequestBody()));
                long epoch = policies.incrementAndGet() >= changedPolicyAt.get() ? 2 : 1;
                send(exchange, 200, Map.of("sequence", RELEASE, "policyEpoch", epoch, "members", List.of()));
            }
        }

        private void search(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                searches.incrementAndGet();
                assertTrue(exchange.getRequestURI().getQuery().contains(QUESTION));
                assertTrue(exchange.getRequestURI().getQuery().endsWith("&lexicalOnly=true"));
                send(exchange, 200, Map.of("sequence", RELEASE, "references", List.of(ref(ROOT), ref(MISSING), ref(TARGET))));
            }
        }

        private void exact(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                var request = JSON.readTree(exchange.getRequestBody());
                assertEquals(ROOT, request.path("references").path(0).asString());
                send(exchange, 200, Map.of("sequence", RELEASE, "evidence", List.of(Map.of(
                        "reference", ref(ROOT), "title", "产能规则", "excerpt", "仅使用已确认资源。",
                        "truncated", false, "inputSha256", "a".repeat(64)))));
            }
        }

        private void graph(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                graphReads.incrementAndGet();
                if (graphDenied.get()) {
                    send(exchange, 403, Map.of());
                    return;
                }
                String query = exchange.getRequestURI().getQuery();
                if (!query.equals("root=" + ROOT + "&target=" + TARGET)) {
                    send(exchange, 404, Map.of());
                    return;
                }
                send(exchange, 200, Map.of("sequence", RELEASE, "graphSha256", "b".repeat(64), "paths", List.of(Map.of(
                        "nodes", List.of(Map.of("ref", ROOT, "title", "产能规则"), Map.of("ref", TARGET, "title", "排程")),
                        "edges", List.of(Map.of("ref", "rel.example.link@1", "source", ROOT, "target", TARGET,
                                "type", "RELATED_TO", "condition", "只在计划已发布时参考。"))))));
            }
        }

        private static Map<String, Object> ref(String exact) {
            return Map.of("sequence", RELEASE, "knowledgeId", exact.substring(0, exact.lastIndexOf('@')), "version", 1);
        }

        private static void assertReader(HttpExchange exchange) {
            assertEquals("Bearer " + LOCAL_TOKEN, exchange.getRequestHeaders().getFirst("Authorization"));
        }

        private static void send(HttpExchange exchange, int status, Object data) throws IOException {
            var body = JSON.writeValueAsBytes(data);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
