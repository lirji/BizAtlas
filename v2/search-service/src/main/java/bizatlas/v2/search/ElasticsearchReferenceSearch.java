package bizatlas.v2.search;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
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
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final ObjectMapper json;
    private final SearchSnapshot snapshot;
    private final Map<String, String> topics;
    private final URI endpoint;
    private final String authorization;

    ElasticsearchReferenceSearch(ObjectMapper json, SearchSnapshot snapshot,
                                 @Value("${bizatlas.search.elasticsearch.origin}") URI origin,
                                 @Value("${bizatlas.search.elasticsearch.alias}") String alias,
                                 @Value("${bizatlas.search.elasticsearch.api-key}") String apiKey) {
        if (!SearchEndpoint.isAllowed(origin) || !alias.matches("bizatlas-v2-[a-z0-9-]{1,40}-reference-r" + snapshot.sequence())
                || !apiKey.matches("[A-Za-z0-9+/=]{1,512}")) {
            throw new IllegalArgumentException("参考搜索需要明确的 Elasticsearch 读地址、发行别名与 API Key");
        }
        this.json = json;
        this.snapshot = snapshot;
        topics = snapshot.modules().stream().collect(Collectors.toUnmodifiableMap(SearchSnapshot.Module::key, SearchSnapshot.Module::topic));
        endpoint = origin.resolve("/" + alias + "/_search?allow_partial_search_results=false");
        authorization = "ApiKey " + apiKey;
    }

    /** 使用数字发行、字节摘要和可选专题共同过滤，避免别名误切后披露混合版本。 */
    @Override
    public List<String> findModuleKeys(String text, String topic, int limit, String callerToken) throws IOException {
        var filters = new ArrayList<>(List.of(term("sequence", snapshot.sequence()), term("sourceSha256", snapshot.sourceSha256())));
        if (topic != null) {
            filters.add(term("topic", topic));
        }
        var query = Map.of("size", limit, "timeout", "2s", "track_total_hits", false, "_source", false, "fields", List.of("moduleKey"),
                "sort", List.of(Map.of("_score", "desc"), Map.of("moduleKey", "asc")),
                "query", Map.of("bool", Map.of("filter", filters, "must",
                        Map.of("multi_match", Map.of("query", text, "fields", List.of("title^3", "summary"), "type", "most_fields")))));
        var request = HttpRequest.newBuilder(endpoint)
                .header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .timeout(READ_TIMEOUT)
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

    private static Map<String, Map<String, Object>> term(String field, Object value) {
        return Map.of("term", Map.of(field, value));
    }
}
