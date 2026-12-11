package bizatlas.v2.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 使用环回代理复验真实 HTTP 路径及当前调用者凭证，不连接正式 Planning。 */
class ConversationProjectMemoryTest {
    private static final long RELEASE = 81;
    private static final int REVISION = 3;
    private static final String PROJECT = "814d136c-a12e-4c76-aaed-01816b8f70e9";
    private static final String TOKEN = "project-memory-owner";
    private static final String BACKGROUND = "仓配与退换货服务需要复用现有库存";
    private static final String PLANNING_SCOPE = "planning.read";
    private static final List<String> PLANNING_READ = List.of("SCOPE_" + PLANNING_SCOPE);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RECEIPT = """
            {"key":"%s","title":"履约规划","revision":%d,"release":%d,
             "context":{"goal":"恢复同一修订的履约设计","background":"%s","systems":[
               {"topic":"commerce","module":"module.commerce.fulfillment","decision":"REQUIRED"},
               {"topic":"warehouse","module":"module.warehouse.storage","decision":"OPTIONAL"},
               {"topic":"finance","module":"module.finance.accounting","decision":"UNCONFIRMED"}]}}
            """.formatted(PROJECT, REVISION, RELEASE, BACKGROUND);

    @Test
    void onlyTheOwnersExactRevisionContributesRecordedChoices() throws Exception {
        try (var planning = new PlanningFixture(); var client = planning.client()) {
            var receipt = read(client, PLANNING_READ);
            assertEquals(ConversationBusinessTools.Status.VERIFIED, receipt.status());
            assertEquals(BACKGROUND, receipt.background());
            assertEquals(List.of(
                    new ConversationBusinessTools.ProjectChoice("commerce", "module.commerce.fulfillment", "REQUIRED"),
                    new ConversationBusinessTools.ProjectChoice("warehouse", "module.warehouse.storage", "OPTIONAL")), receipt.choices());
            assertEquals(3, receipt.systemCount());
            assertEquals("/api/v2/planning/projects/" + PROJECT + "/revisions/" + REVISION, planning.target.getRawPath());
            assertNull(planning.target.getRawQuery());
            assertEquals("Bearer " + TOKEN, planning.authorization);

            planning.body = RECEIPT.replace("\"revision\":" + REVISION, "\"revision\":4");
            assertEquals(ConversationBusinessTools.Status.UNAVAILABLE, read(client, PLANNING_READ).status());
            planning.body = RECEIPT.replace("\"release\":" + RELEASE, "\"release\":80");
            assertEquals(ConversationBusinessTools.Status.UNAVAILABLE, read(client, PLANNING_READ).status());
            planning.body = "{";
            assertEquals(ConversationBusinessTools.Status.UNAVAILABLE, read(client, PLANNING_READ).status());
        }
    }

    @Test
    void replayKeepsPreviouslySavedShapeAndChecksNewBackgroundAndDecisions() throws Exception {
        try (var planning = new PlanningFixture(); var client = planning.client()) {
            var receipt = read(client, PLANNING_READ);
            var current = saved(JSON.valueToTree(receipt));
            var oldProject = (ObjectNode) JSON.valueToTree(receipt);
            oldProject.remove(List.of("background", "choices"));
            var old = saved(oldProject);
            assertEquals(current, replay(current, PLANNING_SCOPE, client));
            assertEquals(old, replay(old, PLANNING_SCOPE, client));

            planning.body = RECEIPT.replace(BACKGROUND, "新的项目背景");
            assertHidden(replay(current, PLANNING_SCOPE, client));
            assertEquals(old, replay(old, PLANNING_SCOPE, client));
            planning.body = RECEIPT.replace("REQUIRED", "RECOMMENDED");
            assertHidden(replay(current, PLANNING_SCOPE, client));
        }
    }

    @Test
    void missingScopeAndRemoteDenialNeverDiscloseProjectMemory() throws Exception {
        try (var planning = new PlanningFixture(); var client = planning.client()) {
            var receipt = read(client, PLANNING_READ);
            var saved = saved(JSON.valueToTree(receipt));
            assertHidden(replay(saved, "assistant.history.read", client));
            assertEquals(ConversationBusinessTools.Status.NOT_AUTHORIZED, read(client, List.of()).status());

            planning.status = HttpStatus.FORBIDDEN;
            var denied = assertThrows(ReferenceAnswer.EvidenceUnavailable.class, () -> read(client, PLANNING_READ));
            assertEquals(planning.status.value(), denied.status);
            assertHidden(replay(saved, PLANNING_SCOPE, client));
            planning.status = HttpStatus.SERVICE_UNAVAILABLE;
            assertEquals(ConversationBusinessTools.Status.UNAVAILABLE, read(client, PLANNING_READ).status());
            assertHidden(replay(saved, PLANNING_SCOPE, client));
        }
    }

    @Test
    void continuationRequiresAnExactTitleAndACompleteUnambiguousList() {
        var commerce = new ConversationProjectMemory.Option(PROJECT, "交易中心", RELEASE, REVISION);
        var second = new ConversationProjectMemory.Option("27aeb833-b6d6-4e1b-bc3d-af43f59da66b", "交易中心", RELEASE, 1);
        assertEquals(new ConversationBusinessTools.ProjectInput(PROJECT, REVISION),
                ConversationProjectMemory.select("继续设计之前的交易中心", List.of(commerce), true).input());
        assertEquals(new ConversationBusinessTools.ProjectInput(PROJECT, REVISION),
                ConversationProjectMemory.select("继续设计《交易中心》的退款流程", List.of(commerce), true).input());
        assertNull(ConversationProjectMemory.select("继续设计交易中心二期", List.of(commerce), true).input());
        assertNull(ConversationProjectMemory.select("继续设计新系统，暂不考虑《交易中心》", List.of(commerce), true).input());
        assertNull(ConversationProjectMemory.select("继续设计《交易中心》的替代项目", List.of(commerce), true).input());
        assertNull(ConversationProjectMemory.select("继续设计交易中心", List.of(commerce), false).input());
        var ambiguous = ConversationProjectMemory.select("继续设计交易中心", List.of(commerce, second), true);
        assertNull(ambiguous.input());
        assertEquals(List.of(commerce, second), ambiguous.options());
    }

    private static ConversationBusinessTools.Project read(HttpClient client, List<String> scopes) throws Exception {
        return ConversationBusinessTools.project(RELEASE, new ConversationBusinessTools.ProjectInput(PROJECT, REVISION),
                scopes, TOKEN, client);
    }

    private static ObjectNode saved(JsonNode project) {
        var answer = JSON.createObjectNode().put("sequence", RELEASE);
        answer.putObject("businessTools").set("project", project);
        return answer;
    }

    private static JsonNode replay(JsonNode answer, String scope, HttpClient client) throws InterruptedException {
        var caller = Jwt.withTokenValue(TOKEN).header("alg", "RS256").subject("owner").claim("scope", scope).build();
        return ConversationBusinessTools.replay(answer, caller, client);
    }

    private static void assertHidden(JsonNode replayed) {
        var project = replayed.path("businessTools").path("project");
        assertEquals(ConversationBusinessTools.Status.UNAVAILABLE.name(), project.path("status").asText());
        assertFalse(project.has("background"));
        assertFalse(project.has("choices"));
        assertFalse(project.has("goal"));
    }

    private static final class PlanningFixture implements AutoCloseable {
        private final HttpServer server;
        private volatile String body = RECEIPT;
        private volatile HttpStatus status = HttpStatus.OK;
        private volatile URI target;
        private volatile String authorization;

        private PlanningFixture() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    target = exchange.getRequestURI();
                    authorization = exchange.getRequestHeaders().getFirst("Authorization");
                    byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(status.value(), payload.length);
                    exchange.getResponseBody().write(payload);
                }
            });
            server.start();
        }

        private HttpClient client() {
            return HttpClient.newBuilder().proxy(ProxySelector.of(server.getAddress())).connectTimeout(Duration.ofSeconds(2)).build();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
