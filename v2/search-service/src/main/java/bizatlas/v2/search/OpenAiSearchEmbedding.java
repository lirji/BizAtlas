package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.embedding.EmbeddingResponseMetadata;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** OpenAI 向量适配器使用 Spring AI 的向量请求和结果，保留出站载荷、重试及响应字节的控制权。 */
final class OpenAiSearchEmbedding {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final int RESPONSE_LIMIT = 192 * 1024;
    private static final int MAX_UTF8_BYTES = 8192;
    private static final String FAILURE = SearchErrorCode.SEMANTIC_UNAVAILABLE.message();
    private static final Pattern CREDENTIAL = Pattern.compile("[A-Za-z0-9._-]{8,512}");
    private final HttpClient client;
    private final Duration timeout;
    private final Semaphore inFlight = new Semaphore(2);
    private final ObjectMapper json;
    private final SemanticEmbeddingProfile profile;
    private final EmbeddingGrant approval;
    private final MeterRegistry metrics;
    private final String apiKey;
    private final String credentialSha256;

    OpenAiSearchEmbedding(ObjectMapper json, SemanticEmbeddingProfile profile, EmbeddingGrant approval,
                          MeterRegistry metrics, String apiKey) {
        this(json, profile, approval, metrics, apiKey, TIMEOUT);
    }

    /** 后台维护可使用独立等待预算，前台查询继续遵循原有超时。 */
    OpenAiSearchEmbedding(ObjectMapper json, SemanticEmbeddingProfile profile, EmbeddingGrant approval,
                          MeterRegistry metrics, String apiKey, Duration timeout) {
        boolean fixture = "fixture".equals(profile.region());
        if (!CREDENTIAL.matcher(apiKey).matches() || fixture != apiKey.startsWith("fixture-")) {
            throw new ValidationException(SearchErrorCode.SEMANTIC_CONFIGURATION_INVALID);
        }
        this.json = json;
        this.profile = profile;
        this.approval = approval;
        this.metrics = metrics;
        this.apiKey = apiKey;
        this.credentialSha256 = SemanticEmbeddingProfile.sha256(apiKey);
        this.timeout = timeout;
        this.client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER)
                .proxy(new DirectConnection()).build();
    }

    SemanticEmbeddingProfile profile() {
        return profile;
    }

    /** 只接收一个已精确批准的文本。调用者身份和发行号仅参与本地批准检查。 */
    float[] vector(EmbeddingGrant.Purpose purpose, long sequence, String locator, String text)
            throws IOException, InterruptedException {
        return result(purpose, sequence, locator, text).getResult().getOutput();
    }

    /** 批量维护回执同时消费供应商返回的 Token 用量。 */
    EmbeddingResponse result(EmbeddingGrant.Purpose purpose, long sequence, String locator, String text)
            throws IOException, InterruptedException {
        return result(purpose, sequence, locator, text, null);
    }

    EmbeddingResponse result(EmbeddingGrant.Purpose purpose, long sequence, String locator, String text,
                             EmbeddingGrant.BuildFence fence) throws IOException, InterruptedException {
        if (text.isBlank() || !inFlight.tryAcquire()) throw new IOException(FAILURE);
        try {
            int bytes = text.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_UTF8_BYTES
                    || !approval.reserve(profile, credentialSha256, purpose, sequence, locator,
                    SemanticEmbeddingProfile.sha256(text), bytes, fence)) {
                record("denied");
                throw new IOException(FAILURE);
            }
            var request = new EmbeddingRequest(List.of(text), null);
            try {
                var result = exchange(request, bytes);
                record("success");
                metrics.summary("bizatlas.search.embedding.input.tokens", "provider", "openai")
                        .record(result.getMetadata().getUsage().getPromptTokens());
                return result;
            } catch (IOException | InterruptedException unavailable) {
                record("unavailable");
                throw unavailable;
            }
        } finally {
            inFlight.release();
        }
    }

    private void record(String outcome) {
        metrics.counter("bizatlas.search.embedding", "provider", "openai", "outcome", outcome).increment();
    }

    private EmbeddingResponse exchange(EmbeddingRequest embedding, int inputBound) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(profile.origin().resolve("/v1/embeddings")).timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of(
                        "model", profile.model(), "input", embedding.getInstructions(), "dimensions",
                        profile.dimensions(), "encoding_format", "float"))))
                .build();
        var call = client.sendAsync(request, ignored -> new ReferenceEmbedding.BoundedBody(RESPONSE_LIMIT, FAILURE));
        try {
            var receipt = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (receipt.statusCode() != 200) throw new IOException(FAILURE);
            return decode(json.readTree(receipt.body()), profile, inputBound);
        } catch (TimeoutException failure) {
            call.cancel(true);
            throw new IOException(FAILURE);
        } catch (InterruptedException interrupted) {
            call.cancel(true);
            throw interrupted;
        } catch (ExecutionException | JacksonException failure) {
            // 供应商正文和异常消息可能包含外发文本，不传递到上层日志。
            throw new IOException(FAILURE);
        }
    }

    /** 返回向量须与请求空间完全相符，缺失计费回执时停用本次语义分支。 */
    static EmbeddingResponse decode(JsonNode reply, SemanticEmbeddingProfile profile, int inputBound) throws IOException {
        if (reply == null || !profile.model().equals(reply.path("model").asString(""))) throw new IOException(FAILURE);
        var items = reply.path("data");
        var first = items.path(0);
        var index = first.path("index");
        var vector = first.path("embedding");
        var tokens = reply.path("usage").path("total_tokens");
        if (!items.isArray() || items.size() != 1 || !index.isIntegralNumber() || !index.canConvertToInt() || index.asInt() != 0
                || !vector.isArray() || vector.size() != profile.dimensions() || !tokens.isIntegralNumber()
                || !tokens.canConvertToInt() || tokens.asInt() < 1 || tokens.asInt() > inputBound) throw new IOException(FAILURE);
        var values = new float[profile.dimensions()];
        double norm = 0;
        for (int i = 0; i < values.length; i++) {
            var component = vector.path(i);
            if (!component.isNumber() || !Float.isFinite(component.asFloat())) throw new IOException(FAILURE);
            values[i] = component.asFloat();
            norm += (double) values[i] * values[i];
        }
        if (!Double.isFinite(norm) || norm == 0) throw new IOException(FAILURE);
        var usage = new DefaultUsage(tokens.asInt(), 0, tokens.asInt());
        return new EmbeddingResponse(List.of(new Embedding(values, 0)),
                new EmbeddingResponseMetadata(profile.model(), usage));
    }

    private static final class DirectConnection extends ProxySelector {
        @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
        @Override public void connectFailed(URI uri, SocketAddress address, IOException failure) { }
    }
}
