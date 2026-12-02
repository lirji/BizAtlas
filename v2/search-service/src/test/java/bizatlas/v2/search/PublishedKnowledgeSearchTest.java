package bizatlas.v2.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 模拟权威核验回执，验证失效候选之后可补齐，授权变化时整批退出。 */
class PublishedKnowledgeSearchTest {
    private static final long HISTORICAL = 73;
    private static final long ONLINE = 1_000_000_004L;
    private static final String DELTA = "bizatlas-v2-knowledge-sandbox-test";
    private static final String BASELINE = "bizatlas-v2-reference-sandbox-test-r73";
    private final ObjectMapper json = new ObjectMapper();
    private final List<JsonNode> checked = new CopyOnWriteArrayList<>();
    private final List<JsonNode> queries = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private PublishedKnowledgeSearch search;
    private volatile int hits;
    private volatile Function<JsonNode, Map<String, ?>> membership;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        search = new PublishedKnowledgeSearch(json, origin, DELTA, "test", origin, BASELINE, "");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void checksLaterBatchesAndStopsAtRequestedLimit() throws Exception {
        hits = 75;
        membership = references -> checked.size() == 1 ? receipt(HISTORICAL, 8)
                : receipt(HISTORICAL, 8, 27, 26, 25);
        var result = search.search(HISTORICAL, "部分收货", 2, "test");
        assertEquals(List.of("card.test-25@1", "card.test-26@1"), result.references().stream()
                .map(PublishedKnowledgeSearch.Reference::combined).toList());
        assertEquals(List.of(25, 25), checked.stream().map(JsonNode::size).toList());
        assertEquals(75, queries.getFirst().path("size").asInt());
        assertEquals(HISTORICAL, queries.getFirst().at("/query/bool/filter/1/term/sequence").asLong());
    }

    @Test
    void refusesPartialResultsWhenPolicyChangesBetweenBatches() {
        hits = 26;
        membership = references -> checked.size() == 1 ? receipt(ONLINE, 8, 0) : receipt(ONLINE, 9, 25);
        assertThrows(IOException.class, () -> search.search(ONLINE, "部分收货", 2, "test"));
        assertEquals(List.of(25, 1), checked.stream().map(JsonNode::size).toList());
        assertEquals(ONLINE, queries.getFirst().at("/query/bool/filter/1/range/sequence/lte").asLong());
    }

    @Test
    void looksUpAuthorityEvenWhenThereAreNoCandidates() throws Exception {
        membership = references -> receipt(HISTORICAL, 8);
        assertEquals(List.of(), search.search(HISTORICAL, "部分收货", 2, "test").references());
        assertEquals(List.of(0), checked.stream().map(JsonNode::size).toList());
    }

    private static Map<String, ?> receipt(long sequence, long epoch, int... indexes) {
        return Map.of("sequence", sequence, "policyEpoch", epoch, "members", IntStream.of(indexes)
                .mapToObj(index -> Map.of("sequence", sequence, "knowledgeId", "card.test-" + index, "version", 1)).toList());
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = json.readTree(exchange.getRequestBody());
            Map<String, ?> response;
            if (exchange.getRequestURI().getPath().endsWith("/_search")) {
                queries.add(request);
                var result = IntStream.range(0, hits).mapToObj(index -> Map.of("fields",
                        Map.of("knowledgeId", List.of("card.test-" + index), "version", List.of(1)))).toList();
                response = Map.of("timed_out", false, "hits", Map.of("hits", result));
            } else {
                var references = request.path("references");
                checked.add(references);
                response = membership.apply(references);
            }
            byte[] body = json.writeValueAsBytes(response);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
