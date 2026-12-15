package bizatlas.v2.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.search.PublishedKnowledgeSearch.Reference;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 以本地供应商和索引回执验证外发拒绝、退款绕过防护和版本边界。 */
class SemanticKnowledgeSearchTest {
    private static final String QUESTION = "构拟记录怎么签收";
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final long SEQUENCE = 81;
    private static final long EPOCH = 9;
    private static final String FIXTURE_KEY = "fixture-key";
    private static final String SMALL = "text-embedding-3-small";
    private static final String LOCATOR = "rule.fixture@1#0";
    private final ObjectMapper json = new ObjectMapper();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final List<JsonNode> supplierCalls = new CopyOnWriteArrayList<>();
    private final List<JsonNode> elasticCalls = new CopyOnWriteArrayList<>();
    @TempDir Path temp;
    private HttpServer server;
    private URI origin;
    private SemanticEmbeddingProfile profile;
    private EmbeddingGrant grant;
    private OpenAiSearchEmbedding embedding;
    private volatile boolean validIndex = true;
    private volatile boolean providerFailure;
    private volatile boolean redirect;
    private volatile boolean badVectorReceipt;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        profile = new SemanticEmbeddingProfile(origin, SMALL, "revision-1", 3, SemanticEmbeddingProfile.CHUNKING);
        grant = approval();
        embedding = new OpenAiSearchEmbedding(json, profile, grant, metrics, FIXTURE_KEY);
    }

    @AfterEach
    void stop() {
        server.stop(0);
        metrics.close();
    }

    @Test
    void invalidOrUnauthorizedPayloadDoesNotLeaveTheApplication() throws Exception {
        writeApproval(4);
        assertThrows(IOException.class, () -> embedding.vector(EmbeddingGrant.Purpose.QUERY, SEQUENCE, "", "未知文本"));
        assertThrows(IOException.class, () -> embedding.vector(EmbeddingGrant.Purpose.QUERY, SEQUENCE - 1, "", QUESTION));
        assertThrows(IOException.class, () -> embedding.vector(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, "rule.other@1#0", QUESTION));
        Files.writeString(temp.resolve("approval.json"), "{}");
        assertThrows(IOException.class, () -> embedding.vector(EmbeddingGrant.Purpose.QUERY, SEQUENCE, "", QUESTION));
        assertEquals(0, supplierCalls.size());
    }

    @Test
    void replacementCredentialRequiresFreshApproval() throws Exception {
        writeApproval(2);
        var rotated = new OpenAiSearchEmbedding(json, profile, approval(), metrics, "fixture-rotated-key");
        assertThrows(IOException.class, () -> rotated.vector(EmbeddingGrant.Purpose.QUERY, SEQUENCE, "", QUESTION));
        assertThrows(IOException.class, () -> rotated.vector(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, LOCATOR, QUESTION));
        assertFalse(Files.exists(temp.resolve("fixture-grant.ledger")));
        assertEquals(0, supplierCalls.size());
    }

    @Test
    void failedRequestConsumesBudgetAcrossAdapterRestartAndBuildPurpose() throws Exception {
        writeApproval(1);
        providerFailure = true;
        assertThrows(IOException.class, () -> embedding.vector(EmbeddingGrant.Purpose.QUERY, SEQUENCE, "", QUESTION));
        var restarted = new OpenAiSearchEmbedding(json, profile, approval(), metrics, FIXTURE_KEY);
        assertThrows(IOException.class, () -> restarted.vector(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, LOCATOR, QUESTION));
        assertEquals(1, supplierCalls.size());
        assertEquals(2 * Long.BYTES, Files.size(temp.resolve("fixture-grant.ledger")));
    }

    @Test
    void modelAndChunkSpaceDigestSeparationIsIndependentOfDimension() {
        var sameShape = new SemanticEmbeddingProfile(origin, "text-embedding-3-large", "revision-1", 3, SemanticEmbeddingProfile.CHUNKING);
        var later = new SemanticEmbeddingProfile(origin, SMALL, "revision-2", 3, SemanticEmbeddingProfile.CHUNKING);
        var sections = new SemanticEmbeddingProfile(origin, SMALL, "revision-1", 3, SemanticEmbeddingProfile.SECTION_CHUNKING);
        assertFalse(profile.digest().equals(sameShape.digest()));
        assertFalse(profile.digest().equals(later.digest()));
        assertFalse(profile.digest().equals(sections.digest()));
        assertThrows(ValidationException.class, () -> new SemanticEmbeddingProfile(URI.create("https://wrong.invalid"), SMALL,
                "revision-1", 3, SemanticEmbeddingProfile.CHUNKING));
        assertThrows(ValidationException.class, () -> new OpenAiSearchEmbedding(json, profile, grant, metrics, "real-looking-key"));
    }

    @Test
    void vectorPromotionUsesSameReleasePolicyProfileAndPayloadMinimum() throws Exception {
        writeApproval(3);
        var rank = new SemanticKnowledgeSearch(json, origin, "fixture", "fixture", embedding);
        var first = new Reference("rule.lexical", 1);
        var shared = new Reference("rule.shared", 2);
        var semantic = new Reference("rule.semantic", 5);
        assertEquals(List.of(shared, first, semantic), rank.merge(SEQUENCE, EPOCH, QUESTION, List.of(first, shared), 4));
        assertEquals(1, supplierCalls.size());
        var sent = supplierCalls.getFirst();
        assertEquals(4, sent.size());
        assertEquals(QUESTION, sent.path("input").path(0).asString());
        assertEquals(SMALL, sent.path("model").asString());
        assertEquals(3, sent.path("dimensions").asInt());
        var query = elasticCalls.getLast();
        assertEquals(profile.digest(), query.at("/knn/filter/3/term/profileSha256").asString());
        assertEquals(SEQUENCE, query.at("/knn/filter/1/term/sequence").asLong());
        assertEquals(EPOCH, query.at("/knn/filter/2/term/policyEpoch").asLong());
        assertEquals(4, embedding.result(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, LOCATOR, QUESTION)
                .getMetadata().getUsage().getPromptTokens());
    }

    @Test
    void lexicalOnlySuppressesQueryEgressEvenWithApprovalAndEmbeddingScope() throws Exception {
        writeApproval(2);
        var rank = new SemanticKnowledgeSearch(json, origin, "fixture", "fixture", embedding);
        var search = new PublishedKnowledgeSearch(json, origin, "bizatlas-v2-knowledge-sandbox-test", "fixture",
                origin, "bizatlas-v2-reference-sandbox-test-r81", "", false, false, false, false, false, false, false, metrics, false,
                java.util.Optional.of(rank));
        var api = new PublishedKnowledgeSearchApi(search);
        var jwt = Jwt.withTokenValue("fixture-caller").header("alg", "RS256").subject("reader").build();
        var caller = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("SCOPE_search.embedding.openai")));
        var lexical = api.search(caller, SEQUENCE, QUESTION, 2, true).getBody();
        assertEquals(List.of(new Reference("rule.lexical", 1)), lexical.references());
        var memory = api.memorySearch(caller, SEQUENCE, QUESTION, 2).getBody();
        assertEquals(lexical.references(), memory.references());
        var exact = api.search(caller, SEQUENCE, "rule.lexical@1", 2, false).getBody();
        assertEquals(lexical.references(), exact.references());
        var malformedExact = api.search(caller, SEQUENCE, "rule.lexical@01", 2, false).getBody();
        assertTrue(malformedExact.references().isEmpty());
        assertTrue(supplierCalls.isEmpty());
        assertTrue(elasticCalls.isEmpty());

        api.search(caller, SEQUENCE, QUESTION, 2, false);
        assertEquals(1, supplierCalls.size());
    }

    @Test
    void noUsableIndexAvoidsDispatchAndInvalidVectorFallsBack() throws Exception {
        writeApproval(2);
        var rank = new SemanticKnowledgeSearch(json, origin, "fixture", "fixture", embedding);
        var lexical = List.of(new Reference("rule.lexical", 1));
        validIndex = false;
        assertEquals(lexical, rank.merge(SEQUENCE, EPOCH, QUESTION, lexical, 5));
        assertEquals(0, supplierCalls.size());
        validIndex = true;
        badVectorReceipt = true;
        assertEquals(lexical, rank.merge(SEQUENCE, EPOCH, QUESTION, lexical, 5));
        assertEquals(1, supplierCalls.size());
    }

    @Test
    void providerRedirectIsNotFollowed() throws Exception {
        writeApproval(2);
        redirect = true;
        assertThrows(IOException.class, () -> embedding.vector(EmbeddingGrant.Purpose.QUERY, SEQUENCE, "", QUESTION));
        assertEquals(1, supplierCalls.size());
    }

    @Test
    void moneyCapHardStopsEvenWhenRequestCountIsAvailable() throws Exception {
        writeApproval(4, 100);
        assertTrue(grant.reserve(profile, SemanticEmbeddingProfile.sha256(FIXTURE_KEY), EmbeddingGrant.Purpose.QUERY, SEQUENCE, "",
                SemanticEmbeddingProfile.sha256(QUESTION), 3));
        assertFalse(grant.reserve(profile, SemanticEmbeddingProfile.sha256(FIXTURE_KEY), EmbeddingGrant.Purpose.QUERY, SEQUENCE, "",
                SemanticEmbeddingProfile.sha256(QUESTION), 3));
    }

    @Test
    void replacedApprovalForSamePayloadCannotChangeBudgetAfterParentCheck() throws Exception {
        writeApproval(4);
        var approvalPath = temp.resolve("approval.json");
        var fence = new EmbeddingGrant.BuildFence(SemanticEmbeddingProfile.sha256(Files.readAllBytes(approvalPath)), 0);
        String replacement = Files.readString(approvalPath).replace("fixture-grant", "replacement-grant");
        Files.writeString(approvalPath, replacement);
        assertThrows(IOException.class, () -> embedding.result(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, LOCATOR,
                QUESTION, fence));
        assertTrue(supplierCalls.isEmpty());
        assertFalse(Files.exists(temp.resolve("replacement-grant.ledger")));
    }

    @Test
    void offlineQueryRejectsAnApprovalSharedWithDocumentLoading() throws Exception {
        writeApproval(4);
        var approvalDigest = SemanticEmbeddingProfile.sha256(Files.readAllBytes(temp.resolve("approval.json")));
        var fence = new EmbeddingGrant.BuildFence(approvalDigest, 0);
        assertThrows(IOException.class, () -> embedding.result(EmbeddingGrant.Purpose.QUERY, SEQUENCE, "",
                QUESTION, fence));
        assertTrue(supplierCalls.isEmpty());
        assertFalse(Files.exists(temp.resolve("fixture-grant.ledger")));
    }

    @Test
    void fewerReservationsUnderLedgerLockDoesNotRefundUnknownProviderUsage() throws Exception {
        writeApproval(4);
        var approvalDigest = SemanticEmbeddingProfile.sha256(Files.readAllBytes(temp.resolve("approval.json")));
        providerFailure = true;
        var first = new EmbeddingGrant.BuildFence(approvalDigest, 0);
        assertThrows(IOException.class, () -> embedding.result(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, LOCATOR,
                QUESTION, first));
        var ledgerPath = temp.resolve("fixture-grant.ledger");
        assertEquals(2 * Long.BYTES, Files.size(ledgerPath));
        Files.write(ledgerPath, new byte[0]);
        providerFailure = false;
        var resumed = new EmbeddingGrant.BuildFence(approvalDigest, 1);
        assertThrows(IOException.class, () -> embedding.result(EmbeddingGrant.Purpose.DOCUMENT, SEQUENCE, LOCATOR,
                QUESTION, resumed));
        assertEquals(1, supplierCalls.size());
        assertEquals(0, Files.size(ledgerPath));
    }

    private EmbeddingGrant approval() {
        return new EmbeddingGrant(temp.resolve("approval.json"), temp, Clock.fixed(NOW, ZoneOffset.UTC), json);
    }

    private void writeApproval(int limit) throws IOException {
        writeApproval(limit, 10000);
    }

    private void writeApproval(int limit, int cost) throws IOException {
        String digest = SemanticEmbeddingProfile.sha256(QUESTION);
        var value = Map.of("grantId", "fixture-grant", "provider", "openai", "region", "fixture", "profileSha256", profile.digest(),
                "notBefore", "2026-12-10T00:00:00Z", "expiresAt", "2026-12-11T00:00:00Z",
                "credentialSha256", SemanticEmbeddingProfile.sha256(FIXTURE_KEY), "query", Map.of("81", List.of(digest)), "document", Map.of("81", Map.of(LOCATOR, digest)),
                "limits", Map.of("nanoUsdPerInputToken", 20, "totalRequests", limit, "dailyRequests", limit,
                        "requestsPerMinute", limit, "totalNanoUsd", cost, "dailyNanoUsd", cost, "maxRequestNanoUsd", cost,
                        "maxInputTokens", 256));
        Files.write(temp.resolve("approval.json"), json.writeValueAsBytes(value));
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            var request = json.readTree(exchange.getRequestBody());
            if (path.equals("/v1/embeddings")) {
                supplierCalls.add(request);
                if (redirect) {
                    exchange.getResponseHeaders().set("Location", origin + "/v1/embeddings");
                    exchange.sendResponseHeaders(307, -1);
                    return;
                }
                if (providerFailure) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                reply(exchange, Map.of("model", SMALL, "data", List.of(Map.of("index", 0, "embedding", List.of(1, 0, 0))),
                        "usage", Map.of("total_tokens", 4)));
            } else if (path.endsWith("/memberships/verify")) {
                reply(exchange, Map.of("sequence", SEQUENCE, "policyEpoch", EPOCH, "members", request.path("references")
                        .valueStream().map(ref -> ref.asString().split("@", 2)).map(parts -> Map.of(
                                "sequence", SEQUENCE, "knowledgeId", parts[0], "version", Long.parseLong(parts[1]))).toList()));
            } else if (path.startsWith("/bizatlas-v2-reference-sandbox-test-r81/") && path.endsWith("/_search")) {
                reply(exchange, Map.of("timed_out", false, "hits", Map.of("hits", List.of(hit("rule.lexical", 1)),
                        "total", Map.of("value", 1, "relation", "eq"))));
            } else if (path.endsWith("/_search")) {
                elasticCalls.add(request);
                if (!request.has("knn")) {
                    reply(exchange, Map.of("timed_out", false, "hits", Map.of("total", Map.of("value", validIndex ? 2 : 0))));
                    return;
                }
                reply(exchange, Map.of("timed_out", false, "hits", Map.of("hits",
                        List.of(hit("rule.semantic", 5), hit("rule.shared", 2)))));
            }
        }
    }

    private Map<String, ?> hit(String id, int version) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("knowledgeId", List.of(id));
        fields.put("version", List.of(version));
        fields.put("sequence", List.of(SEQUENCE));
        fields.put("policyEpoch", List.of(badVectorReceipt ? EPOCH - 1 : EPOCH));
        fields.put("profileSha256", List.of(profile.digest()));
        return Map.of("fields", fields);
    }

    private void reply(HttpExchange exchange, Map<String, ?> value) throws IOException {
        byte[] body = json.writeValueAsBytes(value);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }
}
