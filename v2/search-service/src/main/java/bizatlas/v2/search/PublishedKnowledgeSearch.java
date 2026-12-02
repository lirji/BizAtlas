package bizatlas.v2.search;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 召回精确引用后由权威过滤，最终只返回当前发行允许披露的引用。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.search.publication", name = "enabled", havingValue = "true")
class PublishedKnowledgeSearch {
    private static final int MAX_CANDIDATES = 25;
    private static final int MAX_HISTORICAL_ALIASES = 32;
    private static final int JSON_LIMIT_BYTES = 64 * 1024;
    private static final long FIRST_ONLINE_SEQUENCE = 1_000_000_000L;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private static final Pattern BASELINE_ALIAS =
            Pattern.compile("bizatlas-v2-reference-sandbox-[a-z0-9][a-z0-9-]{0,23}-r([1-9][0-9]{0,8})");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json;
    private final URI elastic;
    private final URI onlineWithBaseline;
    private final Map<Long, URI> historical;
    private final URI authority;
    private final String apiKey;

    PublishedKnowledgeSearch(ObjectMapper json,
                             @Value("${bizatlas.search.elasticsearch.origin}") URI elastic,
                             @Value("${bizatlas.search.publication.index}") String index,
                             @Value("${bizatlas.search.publication.api-key}") String apiKey,
                             @Value("${bizatlas.search.publication.authority}") URI authority,
                             @Value("${bizatlas.search.publication.baseline-alias}") String baselineAlias,
                             @Value("${bizatlas.search.publication.historical-aliases}") String historicalAliases) {
        if (!SearchEndpoint.isAllowed(elastic) || !SearchEndpoint.isAllowed(authority)
                || !"127.0.0.1".equals(elastic.getHost()) || !"127.0.0.1".equals(authority.getHost())
                || !index.matches("bizatlas-v2-knowledge-sandbox-[a-z0-9-]{1,24}") || !apiKey.matches("[A-Za-z0-9+/=]{1,512}")) {
            throw new IllegalArgumentException("已发布知识检索需要隔离索引、只读密钥和本机权威");
        }
        this.json = json;
        this.elastic = endpoint(elastic, index);
        var configured = new HashMap<Long, URI>();
        if (!baselineAlias.isEmpty()) {
            addHistorical(configured, elastic, baselineAlias);
        }
        if (!historicalAliases.isEmpty()) {
            var aliases = historicalAliases.split(",", -1);
            if (aliases.length > MAX_HISTORICAL_ALIASES) {
                throw new IllegalArgumentException("历史发行全文别名数量超出范围");
            }
            for (String alias : aliases) {
                addHistorical(configured, elastic, alias.strip());
            }
        }
        historical = Map.copyOf(configured);
        // 在线只继承明确登记的基线，跨分片查询使用全局词频以保持新旧排名可比。
        onlineWithBaseline = baselineAlias.isEmpty() ? this.elastic
                : URI.create(endpoint(elastic, baselineAlias + "," + index) + "&search_type=dfs_query_then_fetch");
        this.authority = authority;
        this.apiKey = apiKey;
    }

    private static void addHistorical(Map<Long, URI> aliases, URI origin, String alias) {
        var installed = BASELINE_ALIAS.matcher(alias);
        if (!installed.matches()) {
            throw new IllegalArgumentException("参考全文基线必须指定已安装的隔离发行别名");
        }
        long sequence = Long.parseLong(installed.group(1));
        if (aliases.putIfAbsent(sequence, endpoint(origin, alias)) != null) {
            throw new IllegalArgumentException("同一历史发行只能配置一个全文别名");
        }
    }

    private static URI endpoint(URI origin, String target) {
        return origin.resolve("/" + target + "/_search?allow_partial_search_results=false&allow_no_indices=false");
    }

    /** 先查索引候选，再用同一调用者在一次权威快照中取允许范围。 */
    Result search(long sequence, String text, int limit, String token) throws IOException, InterruptedException {
        var candidates = candidates(sequence, text);
        var keys = candidates.stream().map(Reference::combined).toList();
        var request = request(authority.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/memberships/verify"),
                "Bearer " + token, Map.of("references", keys), Duration.ofSeconds(5));
        var decision = read(request, true);
        var verified = decision.path("members");
        if (decision.path("sequence").asLong() != sequence || !verified.isArray() || verified.size() > candidates.size()) {
            throw new IOException("权威候选回执与本次查询不一致");
        }
        Set<Reference> allowed = new HashSet<>();
        for (var item : verified) {
            var ref = reference(item.path("knowledgeId"), item.path("version"));
            if (item.path("sequence").asLong() != sequence || !candidates.contains(ref) || !allowed.add(ref)) {
                throw new IOException("权威候选回执包含未知引用");
            }
        }
        return new Result(sequence, candidates.stream().filter(allowed::contains).limit(limit).toList());
    }

    private List<Reference> candidates(long sequence, String text) throws IOException, InterruptedException {
        var filters = List.of(Map.of("term", Map.of("workspace", "reference")),
                Map.of("range", Map.of("sequence", Map.of("lte", sequence))));
        var query = Map.of("size", MAX_CANDIDATES, "timeout", "2s", "track_total_hits", false, "_source", false,
                "fields", List.of("knowledgeId", "version"),
                "sort", List.of(Map.of("_score", "desc"), Map.of("knowledgeId", "asc"), Map.of("version", "desc")),
                "query", Map.of("bool", Map.of("filter", filters, "must_not", Map.of("term", Map.of("state", "WITHDRAWN")), "must", Map.of("multi_match",
                        Map.of("query", text, "fields", List.of("title^3", "indexedText"))))));
        URI index = sequence >= FIRST_ONLINE_SEQUENCE ? onlineWithBaseline : historical.getOrDefault(sequence, elastic);
        var reply = read(request(index, "ApiKey " + apiKey, query, Duration.ofSeconds(3)), false);
        var hits = reply.path("hits").path("hits");
        if (reply.path("timed_out").asBoolean(true) || !hits.isArray() || hits.size() > MAX_CANDIDATES) {
            throw new IOException("索引候选回执不完整");
        }
        var result = new ArrayList<Reference>(hits.size());
        for (var item : hits) {
            var fields = item.path("fields");
            result.add(reference(fields.path("knowledgeId").path(0), fields.path("version").path(0)));
        }
        return result.stream().distinct().toList();
    }

    private HttpRequest request(URI uri, String authorization, Map<String, ?> body, Duration timeout) {
        return HttpRequest.newBuilder(uri).timeout(timeout).header("Authorization", authorization).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
    }

    private JsonNode read(HttpRequest request, boolean authority) throws IOException, InterruptedException {
        var reply = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = reply.body()) {
            if (reply.statusCode() != 200) {
                throw new Unavailable(reply.statusCode(), authority);
            }
            byte[] input = body.readNBytes(JSON_LIMIT_BYTES + 1);
            if (input.length > JSON_LIMIT_BYTES) {
                throw new IOException("精确知识搜索回执超出读取预算");
            }
            var parsed = json.readTree(input);
            if (parsed == null || !parsed.isObject()) {
                throw new IOException("精确知识搜索依赖的回执不是对象");
            }
            return parsed;
        }
    }

    private static Reference reference(JsonNode id, JsonNode version) throws IOException {
        String key = id.asString("");
        long number = version.isIntegralNumber() && version.canConvertToLong() ? version.asLong() : 0;
        if (key.length() > 191 || !ID.matcher(key).matches() || number < 1 || number > 0xffff_ffffL) {
            throw new IOException("精确知识索引引用无效");
        }
        return new Reference(key, number);
    }

    static final class Unavailable extends IOException {
        final int status;
        final boolean authority;

        Unavailable(int status, boolean authority) {
            super("已发布知识搜索依赖不可用");
            this.status = status;
            this.authority = authority;
        }
    }

    record Result(long sequence, List<Reference> references) {}
    record Reference(String knowledgeId, long version) {
        String combined() { return knowledgeId + "@" + version; }
    }
}
