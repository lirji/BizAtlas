package bizatlas.v2.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.contracts.directory.ReferenceDirectoryAccess;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 使用构拟向量及本地凭证验证配置隔离与调用者权限。 */
class ReferenceEmbeddingTest {
    private static final String FIXTURE_KEY = "fixture-only-key";
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void profileSeparatesRegionsAndRejectsRedirectingOrForeignOrigins() {
        var client = HttpClient.newHttpClient();
        var beijing = new ReferenceEmbedding(client, json, URI.create("https://dashscope.aliyuncs.com"), FIXTURE_KEY);
        var alternateSpelling = new ReferenceEmbedding(client, json, URI.create("https://DASHSCOPE.aliyuncs.com:443/"), FIXTURE_KEY);
        var singapore = new ReferenceEmbedding(client, json, URI.create("https://llm-workspace.ap-southeast-1.maas.aliyuncs.com"), FIXTURE_KEY);
        assertEquals(beijing.profileSha256(), alternateSpelling.profileSha256());
        assertEquals("9b57a7ea94eb250b72b4accc4941b76fad574fe2cff575919311843529e3b18f", beijing.profileSha256());
        assertNotEquals(beijing.profileSha256(), singapore.profileSha256());
        assertThrows(ValidationException.class,
                () -> new ReferenceEmbedding(client, json, URI.create("https://dashscope.aliyuncs.com.invalid"), FIXTURE_KEY));
        assertThrows(ValidationException.class,
                () -> new ReferenceEmbedding(client, json, URI.create("http://127.0.0.1:8088"), FIXTURE_KEY));
        var redirecting = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS).build();
        assertThrows(ValidationException.class,
                () -> new ReferenceEmbedding(redirecting, json, URI.create("https://dashscope.aliyuncs.com"), FIXTURE_KEY));
    }

    @Test
    void validatesNativeResponseIndexDimensionAndNorm() throws Exception {
        var valid = Collections.nCopies(1024, 0.01);
        assertEquals(1024, ReferenceEmbedding.queryVector(receipt(Map.of("text_index", 0, "embedding", valid))).length);
        assertEquals(1024, ReferenceEmbedding.queryVector(receipt(Map.of("index", 0, "embedding", valid))).length);
        assertThrows(IOException.class,
                () -> ReferenceEmbedding.queryVector(receipt(Map.of("index", 0, "text_index", 1, "embedding", valid))));
        assertThrows(IOException.class,
                () -> ReferenceEmbedding.queryVector(receipt(Map.of("index", 0, "embedding", List.of(1)))));
        assertThrows(IOException.class,
                () -> ReferenceEmbedding.queryVector(receipt(Map.of("index", 0, "embedding", Collections.nCopies(1024, 0)))));
    }

    @Test
    void cancelsResponsesOverTheBoundBeforeAccumulatingFurtherBuffers() throws Exception {
        var body = new ReferenceEmbedding.BoundedBody();
        var cancelled = new AtomicBoolean();
        body.onSubscribe(new Flow.Subscription() {
            @Override public void request(long demand) {}
            @Override public void cancel() { cancelled.set(true); }
        });
        body.onNext(List.of(ByteBuffer.allocate(64 * 1024)));
        body.onNext(List.of(ByteBuffer.allocate(1)));
        assertTrue(cancelled.get());
        var failure = assertThrows(ExecutionException.class, () -> body.getBody().toCompletableFuture().get());
        assertTrue(failure.getCause() instanceof IOException);
    }

    @Test
    void catalogReadAloneDoesNotAuthorizeRemoteEmbedding() {
        var jwt = Jwt.withTokenValue("fixture-token").header("alg", "none").subject("fixture-reader").build();
        var reader = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("SCOPE_catalog.read")));
        var approved = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("SCOPE_catalog.read"),
                new SimpleGrantedAuthority("SCOPE_search.embedding.external")));
        var observed = new ArrayList<Boolean>();
        SearchProvider provider = (text, topic, limit, token, external) -> {
            assertEquals(jwt.getTokenValue(), token);
            observed.add(external);
            return List.of("module.fixture.reference");
        };
        var snapshot = new SearchSnapshot(81, "a".repeat(64), List.of(
                new SearchSnapshot.Module("fixture", "module.fixture.reference", "构拟模块", "构拟范围")));
        var api = new ReferenceSearchApi(snapshot, provider, new ReferenceDirectoryAccess("", json));
        api.search(81, "构拟检索词", reader, null, 4);
        api.search(81, "构拟检索词", approved, null, 4);
        assertEquals(List.of(false, true), observed);
    }

    @Test
    void directorySearchRejectsCurrentRevocationAndWrongReleaseWithoutQueryingProjection() throws Exception {
        var status = new AtomicInteger(200);
        var sequence = new AtomicInteger(81);
        var searches = new AtomicInteger();
        var authority = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            authority.createContext("/api/v2/knowledge/reference/releases/81/memberships/verify", exchange -> {
                try (exchange) {
                    assertEquals("Bearer original-reader-token", exchange.getRequestHeaders().getFirst("Authorization"));
                    byte[] response = ("{\"sequence\":" + sequence.get() + ",\"policyEpoch\":2,\"members\":[]}")
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(status.get(), response.length);
                    exchange.getResponseBody().write(response);
                }
            });
            authority.start();
            var access = new ReferenceDirectoryAccess("http://127.0.0.1:" + authority.getAddress().getPort(), json);
            var snapshot = new SearchSnapshot(81, "a".repeat(64), List.of(
                    new SearchSnapshot.Module("fixture", "module.fixture.reference", "构拟目录", "构拟范围")));
            var api = new ReferenceSearchApi(snapshot, (text, topic, limit, token, external) -> {
                searches.incrementAndGet();
                return List.of("module.fixture.reference");
            }, access);
            var jwt = Jwt.withTokenValue("original-reader-token").header("alg", "fixture").subject("reader").build();
            var caller = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("SCOPE_catalog.read")));
            assertEquals(List.of("module.fixture.reference"), api.search(81, "目录", caller, null, 4).moduleKeys());

            status.set(403);
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                    () -> api.search(81, "目录", caller, null, 4)).getStatusCode());

            status.set(200);
            sequence.set(80);
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                    () -> api.search(81, "目录", caller, null, 4)).getStatusCode());
            assertEquals(1, searches.get());
        } finally {
            authority.stop(0);
        }
    }

    private JsonNode receipt(Map<String, ?> row) {
        return json.valueToTree(Map.of("output", Map.of("embeddings", List.of(row))));
    }
}
