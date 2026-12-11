package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.search.PublishedKnowledgeSearch.Reference;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 查询独立语义投影，精确版本仍需与 BM25 候选一起由 Authority 复核。 */
final class SemanticKnowledgeSearch {
    private static final int VECTOR_WINDOW = 48;
    private static final int SECTION_WINDOW = VECTOR_WINDOW * 4;
    private static final int RRF_CONSTANT = 60;
    private static final Duration ES_TIMEOUT = Duration.ofMillis(900);
    private static final int RESPONSE_LIMIT = 192 * 1024;
    private static final String FAILURE = SearchErrorCode.SEMANTIC_UNAVAILABLE.message();
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9][a-z0-9-]{0,23}");
    private static final Pattern API_KEY = Pattern.compile("[A-Za-z0-9+/=]{1,512}");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(ES_TIMEOUT).build();
    private final ObjectMapper json;
    private final URI elastic;
    private final String namespace;
    private final String readApiKey;
    private final OpenAiSearchEmbedding embedding;

    SemanticKnowledgeSearch(ObjectMapper json, URI elastic, String namespace, String readApiKey, OpenAiSearchEmbedding embedding) {
        if (!SearchEndpoint.isAllowed(elastic) || !"127.0.0.1".equals(elastic.getHost()) || !NAMESPACE.matcher(namespace).matches()
                || !API_KEY.matcher(readApiKey).matches()) {
            throw new ValidationException(SearchErrorCode.SEMANTIC_CONFIGURATION_INVALID);
        }
        this.json = json;
        this.elastic = elastic;
        this.namespace = namespace;
        this.readApiKey = readApiKey;
        this.embedding = embedding;
    }

    /** 同一发行与当前策略修订才可用。缺失、超时以及错误维度均退回词法候选。 */
    List<Reference> merge(long sequence, long epoch, String text, List<Reference> lexical, int limit)
            throws InterruptedException {
        try {
            return fuse(lexical, recall(sequence, epoch, text), limit);
        } catch (IOException | JacksonException unavailable) {
            return lexical;
        }
    }

    private List<Reference> recall(long sequence, long epoch, String text) throws IOException, InterruptedException {
        var digest = embedding.profile().digest();
        // 读别名与 profile 同时绑定，切换模型时不能将旧向量交给新模型查询。
        var index = "bizatlas-v2-semantic-" + namespace + "-r" + sequence + "-" + digest.substring(0, 16);
        var endpoint = elastic.resolve("/" + index + "/_search?allow_partial_search_results=false");
        var filters = List.of(term("workspace", "reference"), term("sequence", sequence),
                term("policyEpoch", epoch), term("profileSha256", digest), Map.of("exists", Map.of("field", "vector")));
        // 先探测与当前发行相符的可用索引，再占用外部预算。未建索引时不会发送查询。
        var ready = Map.of("size", 0, "track_total_hits", 1, "query", Map.of("bool", Map.of("filter", filters)));
        if (request(endpoint, ready).path("hits").path("total").path("value").asInt(0) < 1) return List.of();

        var vector = embedding.vector(EmbeddingGrant.Purpose.QUERY, sequence, "", text);
        // 一张卡可命中多个规则或页面字段。多取有界的分片窗口，再按精确卡去重。
        int window = SemanticEmbeddingProfile.SECTION_CHUNKING.equals(embedding.profile().chunking())
                ? SECTION_WINDOW : VECTOR_WINDOW;
        var knn = Map.of("field", "vector", "query_vector", vector, "k", window,
                "num_candidates", window * 4, "filter", filters);
        var query = Map.of("size", window, "timeout", "700ms", "_source", false, "track_total_hits", false,
                "fields", List.of("knowledgeId", "version", "sequence", "policyEpoch", "profileSha256"), "knn", knn);
        var hits = request(endpoint, query).path("hits").path("hits");
        if (!hits.isArray() || hits.size() > window) throw new IOException(FAILURE);
        var ranked = new LinkedHashSet<Reference>();
        for (var hit : hits) {
            var fields = hit.path("fields");
            if (fields.path("sequence").path(0).asLong(0) != sequence || fields.path("policyEpoch").path(0).asLong(0) != epoch
                    || !digest.equals(fields.path("profileSha256").path(0).asString(""))) throw new IOException(FAILURE);
            ranked.add(PublishedKnowledgeSearch.reference(fields.path("knowledgeId").path(0), fields.path("version").path(0)));
        }
        return ranked.stream().limit(VECTOR_WINDOW).toList();
    }

    /** 词法与语义按排名融合，同分按精确引用保证稳定。空语义回执保留既有词法顺序。 */
    static List<Reference> fuse(List<Reference> lexical, List<Reference> vector, int limit) {
        if (vector.isEmpty()) return lexical;
        Map<Reference, Double> score = new HashMap<>();
        for (int i = 0; i < lexical.size(); i++) score.put(lexical.get(i), 1.0 / (RRF_CONSTANT + i + 1));
        for (int i = 0; i < vector.size(); i++) score.merge(vector.get(i), 1.0 / (RRF_CONSTANT + i + 1), Double::sum);
        return score.entrySet().stream().sorted(Map.Entry.<Reference, Double>comparingByValue(Comparator.reverseOrder())
                .thenComparing(entry -> entry.getKey().combined())).limit(limit).map(Map.Entry::getKey).toList();
    }

    private tools.jackson.databind.JsonNode request(URI endpoint, Map<String, ?> query) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(endpoint).timeout(ES_TIMEOUT)
                .header("Authorization", "ApiKey " + readApiKey).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(query))).build();
        var call = client.sendAsync(request, ignored -> new ReferenceEmbedding.BoundedBody(RESPONSE_LIMIT, FAILURE));
        try {
            var receipt = call.get(ES_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (receipt.statusCode() != 200) throw new IOException(FAILURE);
            var reply = json.readTree(receipt.body());
            if (reply == null || reply.path("timed_out").asBoolean(true)) throw new IOException(FAILURE);
            return reply;
        } catch (InterruptedException interrupted) {
            call.cancel(true);
            throw interrupted;
        } catch (TimeoutException | ExecutionException invalid) {
            call.cancel(true);
            throw new IOException(FAILURE);
        }
    }

    private static Map<String, Map<String, Object>> term(String field, Object value) {
        return Map.of("term", Map.of(field, value));
    }
}
