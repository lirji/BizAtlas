package bizatlas.v2.search;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 在许可的外部检索中获取百炼查询向量，与目录装载时的百炼向量配置匹配。 */
final class ReferenceEmbedding {
    private static final String MODEL = "text-embedding-v4";
    private static final int DIMENSIONS = 1024;
    private static final int RESPONSE_LIMIT_BYTES = 64 * 1024;
    private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(2);
    private static final String UNAVAILABLE = "百炼没有返回当前向量配置的有效查询向量";
    private static final String EMBEDDING_PATH = "/api/v1/services/embeddings/text-embedding/text-embedding";
    private static final String PROFILE_VERSION = "query-document-v1";
    private static final Set<String> SHARED_HOSTS = Set.of(
            "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "cn-hongkong.dashscope.aliyuncs.com");
    private static final Pattern WORKSPACE_HOST = Pattern.compile(
            "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.(?:cn-beijing|ap-southeast-1|cn-hongkong)\\.maas\\.aliyuncs\\.com");
    private static final Pattern CREDENTIAL = Pattern.compile("[A-Za-z0-9._-]{8,512}");
    private final HttpClient client;
    private final ObjectMapper json;
    private final URI endpoint;
    private final String apiKey;
    private final String profileSha256;

    ReferenceEmbedding(HttpClient client, ObjectMapper json, URI origin, String apiKey) {
        String host = origin.getHost() == null ? "" : origin.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equals(origin.getScheme()) || !SHARED_HOSTS.contains(host) && !WORKSPACE_HOST.matcher(host).matches()
                || origin.getPort() != -1 && origin.getPort() != 443 || origin.getUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null
                || !origin.getPath().isEmpty() && !"/".equals(origin.getPath())
                || !CREDENTIAL.matcher(apiKey).matches() || client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw invalidConfiguration();
        }
        this.client = client;
        this.json = json;
        this.apiKey = apiKey;
        String canonicalOrigin = "https://" + host;
        endpoint = URI.create(canonicalOrigin + EMBEDDING_PATH);
        profileSha256 = profile(canonicalOrigin);
    }

    /** 摘要约束供应方、端点、模型和查询／文档协议，避免复用此前的本地模型向量。 */
    String profileSha256() {
        return profileSha256;
    }

    /** 只向向量服务发送检索词，调用者令牌及业务回执留在本服务。 */
    double[] forQuery(String text) throws IOException {
        var request = HttpRequest.newBuilder(endpoint).timeout(QUERY_TIMEOUT)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of(
                        "model", MODEL, "input", Map.of("texts", List.of(text)),
                        "parameters", Map.of("text_type", "query", "dimension", DIMENSIONS, "output_type", "dense")))))
                .build();
        var exchange = client.sendAsync(request, ignored -> new BoundedBody());
        try {
            // 供应商已返回响应头后仍可能停顿，等待完整正文时沿用同一检索预算。
            var response = exchange.get(QUERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                throw new IOException(UNAVAILABLE);
            }
            return queryVector(json.readTree(response.body()));
        } catch (TimeoutException timeout) {
            exchange.cancel(true);
            throw new IOException(UNAVAILABLE, timeout);
        } catch (InterruptedException interrupted) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException(UNAVAILABLE, interrupted);
        } catch (ExecutionException | JacksonException invalid) {
            throw new IOException(UNAVAILABLE, invalid);
        }
    }

    /** 缓冲量达到上限时取消网络订阅，避免大回执挤占搜索内存。 */
    static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining;
        private final String invalidReceipt;

        BoundedBody() {
            this(RESPONSE_LIMIT_BYTES, UNAVAILABLE);
        }

        BoundedBody(int maximum, String invalidReceipt) {
            this.remaining = maximum;
            this.invalidReceipt = invalidReceipt;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription next) {
            subscription = next;
            delegate.onSubscribe(next);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            long bytes = buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > remaining) {
                subscription.cancel();
                delegate.onError(new IOException(invalidReceipt));
                return;
            }
            remaining -= (int) bytes;
            delegate.onNext(buffers);
        }

        @Override
        public void onError(Throwable failure) {
            delegate.onError(failure);
        }

        @Override
        public void onComplete() {
            delegate.onComplete();
        }
    }

    /** 请求恰有一条文本，只接受位置零的有效稠密向量。 */
    static double[] queryVector(JsonNode receipt) throws IOException {
        if (receipt == null) {
            throw new IOException(UNAVAILABLE);
        }
        var rows = receipt.path("output").path("embeddings");
        var row = rows.path(0);
        var index = row.path("index");
        var textIndex = row.path("text_index");
        var values = row.path("embedding");
        if (!rows.isArray() || rows.size() != 1 || index.isMissingNode() && textIndex.isMissingNode()
                || !index.isMissingNode() && !firstIndex(index) || !textIndex.isMissingNode() && !firstIndex(textIndex)
                || !values.isArray() || values.size() != DIMENSIONS) {
            throw new IOException(UNAVAILABLE);
        }
        double[] vector = new double[DIMENSIONS];
        double norm = 0;
        for (int position = 0; position < vector.length; position++) {
            var value = values.path(position);
            if (!value.isNumber() || !Double.isFinite(value.asDouble())) {
                throw new IOException(UNAVAILABLE);
            }
            vector[position] = value.asDouble();
            norm += vector[position] * vector[position];
        }
        if (!Double.isFinite(norm) || norm == 0) {
            throw new IOException(UNAVAILABLE);
        }
        return vector;
    }

    private static boolean firstIndex(JsonNode index) {
        return index.isIntegralNumber() && index.canConvertToInt() && index.asInt() == 0;
    }

    private static String profile(String origin) {
        String binding = String.join("|", "dashscope", origin, MODEL, Integer.toString(DIMENSIONS), PROFILE_VERSION);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(binding.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            var error = SearchErrorCode.VECTOR_PROFILE_UNAVAILABLE;
            throw new SystemException(error, error.message(), unavailable);
        }
    }

    private static ValidationException invalidConfiguration() {
        return new ValidationException(SearchErrorCode.VECTOR_CONFIGURATION_INVALID);
    }
}
