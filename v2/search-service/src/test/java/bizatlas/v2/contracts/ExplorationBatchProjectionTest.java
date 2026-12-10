package bizatlas.v2.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import com.sun.net.httpserver.HttpServer;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 验证 Broker 元数据、实际输入字节与确认阶段的联锁。 */
class ExplorationBatchProjectionTest {
    private static final String MANIFEST = "a".repeat(64);
    private static final String ID = "12345678-1234-1234-1234-123456789abc";
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void validatesAllThreeEventTagsAgainstBodyAndPhysicalKey() {
        for (var phase : new EventSchema[]{EventSchema.BATCH_PREPARED, EventSchema.BATCH_PUBLISHED, EventSchema.BATCH_WITHDRAWN}) {
            var event = event(phase);
            var raw = new MessageExt();
            raw.setTags(phase.type());
            raw.setKeys(ID);
            raw.setBody(json.writeValueAsBytes(event));
            assertEquals(event, ExplorationBatchEvent.decode(json, raw));
            raw.setKeys("unexpected");
            assertThrows(ValidationException.class, () -> ExplorationBatchEvent.decode(json, raw));
            raw.setKeys(ID);
            raw.setTags(phase == EventSchema.BATCH_WITHDRAWN ? EventSchema.BATCH_PREPARED.type() : EventSchema.BATCH_WITHDRAWN.type());
            assertThrows(ValidationException.class, () -> ExplorationBatchEvent.decode(json, raw));
        }
    }

    @Test
    void confirmsOnlyAfterTheLocalEffectAndSkipsObsoleteInputs() throws Exception {
        var event = event(EventSchema.BATCH_PUBLISHED);
        byte[] payload = "[{\"ref\":\"relation.fixture@1\"}]".getBytes(StandardCharsets.UTF_8);
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var applications = new AtomicInteger();
        var posts = new AtomicInteger();
        var loads = new AtomicInteger();
        String path = ExplorationBatchProjection.ROOT + ID + "/inputs/graph";
        server.createContext(path, exchange -> {
            try (exchange) {
                if (!"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                if ("POST".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getPath().equals(path + "/receipt")) {
                    var body = json.readTree(exchange.getRequestBody());
                    boolean valid = applications.get() == 1 && event.equals(json.treeToValue(body.path("event"), ExplorationBatchEvent.class))
                            && digest.equals(body.path("sha256").asString()) && body.path("count").asInt() == 1;
                    posts.incrementAndGet();
                    exchange.sendResponseHeaders(valid ? 204 : 409, -1);
                    return;
                }
                int current = loads.incrementAndGet();
                if (current == 3) {
                    exchange.sendResponseHeaders(410, -1);
                    return;
                }
                exchange.getResponseHeaders().add(ExplorationBatchProjection.EVENT_SHA_HEADER,
                        current == 4 ? event(EventSchema.BATCH_WITHDRAWN).identitySha256() : event.identitySha256());
                exchange.getResponseHeaders().add("Batch-Input-Count", "1");
                exchange.getResponseHeaders().add("Batch-Input-Sha256", current == 2 ? MANIFEST : digest);
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        try (var http = HttpClient.newHttpClient()) {
            server.start();
            var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var consumer = new ExplorationBatchProjection(json, origin, () -> "fixture", ExplorationBatchProjection.Kind.GRAPH);
            ExplorationBatchProjection.Apply apply = (message, input) -> {
                assertEquals(event, message);
                assertEquals(digest, input.sha256());
                applications.incrementAndGet();
            };
            consumer.consume(http, event, apply);
            assertThrows(InfrastructureException.class, () -> consumer.consume(http, event, apply));
            consumer.consume(http, event, apply);
            assertThrows(ValidationException.class, () -> consumer.consume(http, event, apply));
            assertEquals(1, applications.get());
            assertEquals(1, posts.get());
        } finally {
            server.stop(0);
        }
    }

    private static ExplorationBatchEvent event(EventSchema phase) {
        return new ExplorationBatchEvent(ID, phase.type(), "reference", 5, 81, 82, MANIFEST, 10);
    }
}
