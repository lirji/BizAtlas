package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 向量模型摘要与装载时一致才查语义索引，防止可变模型标签造成混合向量。 */
final class ReferenceEmbedding {
    private static final String MODEL = "nomic-embed-text:latest";
    private static final int DIMENSIONS = 768;
    private static final String UNAVAILABLE = "参考目录嵌入服务未返回匹配模型的向量";
    private final HttpClient client;
    private final ObjectMapper json;
    private final URI origin;
    private final String digest;

    ReferenceEmbedding(HttpClient client, ObjectMapper json, URI origin, String digest) {
        if (!SearchEndpoint.isAllowed(origin) || !"http".equals(origin.getScheme())
                || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1
                || !digest.matches("[a-f0-9]{64}")) {
            throw new ValidationException(SearchErrorCode.VECTOR_CONFIGURATION_INVALID);
        }
        this.client = client;
        this.json = json;
        this.origin = origin;
        this.digest = digest;
    }

    String digest() {
        return digest;
    }

    /** 查询使用模型指定的搜索前缀，并验证长度与数值，失败时由调用端使用关键词。 */
    double[] forQuery(String text) throws IOException {
        try {
            var tags = HttpRequest.newBuilder(origin.resolve("/api/tags")).timeout(Duration.ofMillis(700)).GET().build();
            boolean matched = false;
            for (var entry : read(tags).path("models")) {
                if (MODEL.equals(entry.path("name").asString("")) && digest.equals(entry.path("digest").asString(""))) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                throw new IOException(UNAVAILABLE);
            }
            var request = HttpRequest.newBuilder(origin.resolve("/api/embed")).timeout(Duration.ofSeconds(2))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of(
                            "model", MODEL, "input", "search_query: " + text, "truncate", false, "keep_alive", "25s"))))
                    .build();
            var vectors = read(request).path("embeddings");
            var first = vectors.path(0);
            if (!vectors.isArray() || vectors.size() != 1 || !first.isArray() || first.size() != DIMENSIONS) {
                throw new IOException(UNAVAILABLE);
            }
            double[] vector = new double[DIMENSIONS];
            double norm = 0;
            for (int position = 0; position < vector.length; position++) {
                JsonNode value = first.path(position);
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
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(UNAVAILABLE, interrupted);
        } catch (JacksonException invalid) {
            throw new IOException(UNAVAILABLE, invalid);
        }
    }

    private JsonNode read(HttpRequest request) throws IOException, InterruptedException {
        var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200 || response.body().length > 32 * 1024) {
            throw new IOException(UNAVAILABLE);
        }
        return json.readTree(response.body());
    }
}
