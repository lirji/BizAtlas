package bizatlas.v2.gateway;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 验证浏览器临时问答转发当前会话身份、精确引用和已核验答点。 */
class BrowserPreviewAnswerTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(longs = {83, 4294967295L})
    void forwardsExactReferenceAndKeepsVerifiedPoints(long sequence) throws Exception {
        var payload = new AtomicReference<String>();
        var identity = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v2/assistant/reference/releases/" + sequence + "/answers", request -> {
            try (request) {
                payload.set(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                identity.set(request.getRequestHeaders().getFirst("Authorization"));
                byte[] body = """
                        {"sequence":%d,"status":"RETRIEVAL_ONLY","evidence":[],
                         "points":[{"text":"核对索引水位","quote":"核对索引水位","kind":"VERIFICATION",
                           "reference":{"sequence":%d,"knowledgeId":"rule.search.triage","version":2},
                           "sourceLocation":{"startCodePoint":0,"endCodePoint":6,"inputSha256":"fixture"}}],
                         "businessTools":{"refundTrial":{"status":"CALCULATED"}},"graph":{"status":"VERIFIED_EVIDENCE"}}
                        """.formatted(sequence, sequence).getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var browser = new BrowserPreview(null, ObservationRegistry.NOOP, server.getAddress().getPort(), true) {
                @Override
                Mono<String> access(OAuth2AuthenticationToken principal, ServerWebExchange exchange) {
                    return Mono.just("current-reader");
                }
            };
            var ref = JSON.readTree("{\"knowledgeId\":\"rule.search.triage\",\"version\":2}");
            var response = browser.answer(sequence, new BrowserPreview.Question("如何分诊？", ref), null, null)
                    .block(Duration.ofSeconds(5));
            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertEquals("Bearer current-reader", identity.get());
            assertEquals(ref, JSON.readTree(payload.get()).path("knowledgeReference"));
            var point = response.getBody().points().getFirst();
            assertEquals(sequence, point.reference().sequence());
            assertEquals("rule.search.triage", point.reference().knowledgeId());
            assertEquals(2, point.reference().version());
            assertEquals(6, point.sourceLocation().endCodePoint());
            assertEquals("CALCULATED", response.getBody().businessTools().path("refundTrial").path("status").asText());
            assertEquals("VERIFIED_EVIDENCE", response.getBody().graph().path("status").asText());
        } finally {
            server.stop(0);
        }
    }
}
