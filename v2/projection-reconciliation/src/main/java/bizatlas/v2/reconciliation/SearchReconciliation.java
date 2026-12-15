package bizatlas.v2.reconciliation;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 从同一个索引查询回执比较总量及精确来源命中，避免两次别名读取跨重建版本。 */
final class SearchReconciliation {
    private final ObjectMapper json;
    private final URI origin;
    private final String namespace;
    private final String apiKey;

    SearchReconciliation(ObjectMapper json) {
        this.json = json;
        origin = URI.create(required("BIZATLAS_V2_ELASTICSEARCH_ORIGIN"));
        namespace = required("BIZATLAS_V2_RECONCILIATION_NAMESPACE");
        apiKey = required("BIZATLAS_V2_ELASTICSEARCH_API_KEY");
        if (!"http".equals(origin.getScheme()) || origin.getHost() == null
                || !List.of("127.0.0.1", "host.docker.internal").contains(origin.getHost()) || origin.getUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))
                || !namespace.matches("[a-z0-9][a-z0-9-]{0,39}")) {
            throw new ValidationException(TaskErrorCode.SEARCH_CONFIGURATION_INVALID);
        }
    }

    /** 超时、分片不完整或回执格式错误都让任务等待重试。 */
    ReconciliationStore.ProjectionCounts check(ReconciliationRequest reference) throws IOException, InterruptedException {
        var terms = List.of(Map.of("term", Map.of("sequence", reference.releaseNo())),
                Map.of("term", Map.of("sourceSha256", reference.sourceSha256())));
        var query = Map.of("size", 0, "track_total_hits", true, "timeout", "2s",
                "aggs", Map.of("same_snapshot", Map.of("filter", Map.of("bool", Map.of("filter", terms)))));
        String alias = "/bizatlas-v2-" + namespace + "-reference-r" + reference.releaseNo();
        var body = query(alias, query);
        var total = body.path("hits").path("total");
        int indexed = total.path("value").asInt(-1);
        int matching = body.path("aggregations").path("same_snapshot").path("doc_count").asInt(-1);
        if (body.path("timed_out").asBoolean(true) || !"eq".equals(total.path("relation").asString())
                || indexed < 0 || matching < 0 || matching > indexed) {
            throw new InfrastructureException(TaskErrorCode.SEARCH_RECEIPT_INVALID);
        }
        return new ReconciliationStore.ProjectionCounts(indexed, matching);
    }

    /** 用一次搜索同时校验已发布选择标记、输入摘要和对应代次的可见卡片数。 */
    PublicationChecks.Counts publication(PublicationHead head) throws IOException, InterruptedException {
        head.requirePublished();
        var release = List.of(term("workspace", "reference"), term("sequence", head.releaseNo()));
        var cards = List.of(term("state", "BATCH_DOCUMENT"), term("eventId", head.searchSha()));
        var marker = List.of(term("_id", "batch-release-" + head.releaseNo()), term("state", "BATCH_PUBLISHED"),
                term("inputSha256", head.searchSha()), term("eventId", head.batchSha()), term("policyEpoch", head.policyEpoch()));
        var query = Map.of("size", 0, "timeout", "2s", "query", Map.of("bool", Map.of("filter", release)),
                "aggs", Map.of("cards", Map.of("filter", Map.of("bool", Map.of("filter", cards))),
                        "marker", Map.of("filter", Map.of("bool", Map.of("filter", marker)))));
        var body = query("/bizatlas-v2-knowledge-" + namespace, query);
        int count = body.path("aggregations").path("cards").path("doc_count").asInt(-1);
        int matches = body.path("aggregations").path("marker").path("doc_count").asInt(-1);
        if (body.path("timed_out").asBoolean(true) || body.path("_shards").path("failed").asInt(-1) != 0
                || count < 0 || matches < 0 || matches > 1) {
            throw new InfrastructureException(TaskErrorCode.SEARCH_RECEIPT_INVALID);
        }
        return new PublicationChecks.Counts(count, matches == 1);
    }

    private static Map<String, ?> term(String name, Object value) {
        return Map.of("term", Map.of(name, value));
    }

    private JsonNode query(String alias, Map<String, ?> query) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(origin.resolve(alias + "/_search?allow_partial_search_results=false"))
                .timeout(Duration.ofSeconds(4)).header("Authorization", "ApiKey " + apiKey)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(query))).build();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new InfrastructureException(TaskErrorCode.SEARCH_UNAVAILABLE);
            }
            return json.readTree(response.body());
        }
    }

    static String required(String key) {
        var value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new ValidationException(TaskErrorCode.CONFIGURATION_MISSING, TaskErrorCode.CONFIGURATION_MISSING.format(key));
        }
        return value;
    }
}
