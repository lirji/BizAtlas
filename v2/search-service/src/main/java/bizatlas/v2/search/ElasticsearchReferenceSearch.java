package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 使用只读 API Key 查询经装载校验的版本别名，并在返回前检查结果属于当前冻结目录。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.search", name = "provider", havingValue = "elasticsearch")
class ElasticsearchReferenceSearch implements SearchProvider {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);
    private static final String UNAVAILABLE = "Elasticsearch 未返回有效的参考目录结果";
    private static final int FUSION_WINDOW = 12;
    private static final int RANK_CONSTANT = 60;
    private static final int PROTECTED_LEXICAL_RANKS = 2;
    private static final double MINIMUM_COSINE = 0.65;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final ObjectMapper json;
    private final SearchSnapshot snapshot;
    private final Map<String, String> topics;
    private final URI endpoint;
    private final String authorization;
    private final ReferenceEmbedding embedding;

    ElasticsearchReferenceSearch(ObjectMapper json, SearchSnapshot snapshot,
                                 @Value("${bizatlas.search.elasticsearch.origin}") URI origin,
                                 @Value("${bizatlas.search.elasticsearch.alias}") String alias,
                                 @Value("${bizatlas.search.elasticsearch.api-key}") String apiKey,
                                 @Value("${bizatlas.search.elasticsearch.embedding.enabled:false}") boolean vectorEnabled,
                                 @Value("${bizatlas.search.elasticsearch.embedding.origin}") URI embeddingOrigin,
                                 @Value("${bizatlas.search.elasticsearch.embedding.api-key:}") String embeddingApiKey) {
        if (!SearchEndpoint.isAllowed(origin) || !alias.matches("bizatlas-v2-[a-z0-9-]{1,40}-reference-r" + snapshot.sequence())
                || !apiKey.matches("[A-Za-z0-9+/=]{1,512}")) {
            throw new ValidationException(SearchErrorCode.ELASTIC_CONFIGURATION_INVALID);
        }
        this.json = json;
        this.snapshot = snapshot;
        topics = snapshot.modules().stream().collect(Collectors.toUnmodifiableMap(SearchSnapshot.Module::key, SearchSnapshot.Module::topic));
        endpoint = origin.resolve("/" + alias + "/_search?allow_partial_search_results=false");
        authorization = "ApiKey " + apiKey;
        embedding = vectorEnabled ? new ReferenceEmbedding(client, json, embeddingOrigin, embeddingApiKey) : null;
    }

    /** 使用数字发行、字节摘要和可选专题共同过滤，避免别名误切后披露混合版本。 */
    @Override
    public List<String> findModuleKeys(String text, String topic, int limit, String callerToken,
                                       boolean externalEmbeddingAllowed) throws IOException {
        var filters = new ArrayList<>(List.of(term("sequence", snapshot.sequence()), term("sourceSha256", snapshot.sourceSha256())));
        if (topic != null) {
            filters.add(term("topic", topic));
        }
        boolean useEmbedding = embedding != null && externalEmbeddingAllowed;
        int window = useEmbedding ? Math.max(limit, FUSION_WINDOW) : limit;
        var query = Map.of("size", window, "timeout", "2s", "track_total_hits", false, "_source", false, "fields", List.of("moduleKey"),
                "sort", List.of(Map.of("_score", "desc"), Map.of("moduleKey", "asc")),
                "query", Map.of("bool", Map.of("filter", filters, "must",
                        Map.of("multi_match", Map.of("query", text, "fields", List.of("title^3", "summary"), "type", "most_fields")))));
        var lexical = search(query, topic, window, READ_TIMEOUT);
        if (!useEmbedding) {
            return lexical;
        }
        try {
            filters.add(term("embeddingProfileSha256", embedding.profileSha256()));
            var neighbors = Map.of("field", "embeddingVector", "query_vector", embedding.forQuery(text),
                    "k", window, "num_candidates", window * 4, "similarity", MINIMUM_COSINE, "filter", filters);
            var vector = Map.of("size", window, "timeout", "1s", "_source", false, "fields", List.of("moduleKey"),
                    "knn", neighbors);
            return fuse(lexical, search(vector, topic, window, Duration.ofMillis(1500)), limit);
        } catch (IOException unavailable) {
            // 语义分支失败时，保留本次已按相同发行和专题校验的关键词结果。
            if (Thread.currentThread().isInterrupted()) {
                throw unavailable;
            }
            return lexical.stream().limit(limit).toList();
        }
    }

    private List<String> search(Map<String, ?> query, String topic, int limit, Duration timeout) throws IOException {
        var request = HttpRequest.newBuilder(endpoint)
                .header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .timeout(timeout)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(query)))
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200 || response.body().length > 64 * 1024) {
                throw new IOException(UNAVAILABLE);
            }
            var body = json.readTree(response.body());
            var hits = body.path("hits").path("hits");
            if (body.path("timed_out").asBoolean(true) || !hits.isArray() || hits.size() > limit) {
                throw new IOException(UNAVAILABLE);
            }
            var result = new ArrayList<String>();
            var seen = new HashSet<String>();
            for (var hit : hits) {
                var key = hit.path("fields").path("moduleKey").path(0).asString("");
                var authoritativeTopic = topics.get(key);
                if (authoritativeTopic == null || topic != null && !topic.equals(authoritativeTopic) || !seen.add(key)) {
                    throw new IOException(UNAVAILABLE);
                }
                result.add(key);
            }
            return List.copyOf(result);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(UNAVAILABLE, interrupted);
        } catch (JacksonException invalid) {
            throw new IOException(UNAVAILABLE, invalid);
        }
    }

    /**
     * 保留前两条词法候选，再根据各路名次融合其余结果。词法权重是向量的两倍。
     * 名次融合避免直接比较词法分数与向量相似度，并用模块键稳定处理同分。
     */
    private static List<String> fuse(List<String> lexical, List<String> vector, int limit) {
        Map<String, Double> scores = new HashMap<>();
        for (int rank = 0; rank < lexical.size(); rank++) {
            scores.put(lexical.get(rank), 2.0 / (RANK_CONSTANT + rank + 1));
        }
        for (int rank = 0; rank < vector.size(); rank++) {
            scores.merge(vector.get(rank), 1.0 / (RANK_CONSTANT + rank + 1), Double::sum);
        }
        int preserved = Math.min(Math.min(PROTECTED_LEXICAL_RANKS, limit), lexical.size());
        var result = new ArrayList<>(lexical.subList(0, preserved));
        result.forEach(scores::remove);
        scores.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey())).limit(limit - preserved).map(Map.Entry::getKey).forEach(result::add);
        return List.copyOf(result);
    }

    private static Map<String, Map<String, Object>> term(String field, Object value) {
        return Map.of("term", Map.of(field, value));
    }
}
