package bizatlas.v2.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

import bizatlas.contract.error.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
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
        var api = new ReferenceSearchApi(snapshot, provider);
        api.search(81, "构拟检索词", reader, null, 4);
        api.search(81, "构拟检索词", approved, null, 4);
        assertEquals(List.of(false, true), observed);
    }

    private JsonNode receipt(Map<String, ?> row) {
        return json.valueToTree(Map.of("output", Map.of("embeddings", List.of(row))));
    }
}
