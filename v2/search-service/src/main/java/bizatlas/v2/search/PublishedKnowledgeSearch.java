package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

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
    private static final int MEMBERSHIP_BATCH_SIZE = 25;
    private static final int MAX_CANDIDATES = 3 * MEMBERSHIP_BATCH_SIZE;
    private static final Duration MEMBERSHIP_BUDGET = Duration.ofSeconds(5);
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
            throw new ValidationException(SearchErrorCode.FULLTEXT_CONFIGURATION_INVALID);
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
                throw new ValidationException(SearchErrorCode.HISTORY_LIMIT_EXCEEDED);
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
            throw new ValidationException(SearchErrorCode.HISTORY_ALIAS_MISSING);
        }
        long sequence = Long.parseLong(installed.group(1));
        if (aliases.putIfAbsent(sequence, endpoint(origin, alias)) != null) {
            throw new ValidationException(SearchErrorCode.HISTORY_ALIAS_DUPLICATE);
        }
    }

    private static URI endpoint(URI origin, String target) {
        return origin.resolve("/" + target + "/_search?allow_partial_search_results=false&allow_no_indices=false");
    }

    /** 候选不足时继续核验同一排序中的后备引用，整次查询只接受一个权威策略修订。 */
    Result search(long sequence, String text, int limit, String token) throws IOException, InterruptedException {
        var candidates = candidates(sequence, text);
        var accepted = new ArrayList<Reference>(limit);
        long deadline = System.nanoTime() + MEMBERSHIP_BUDGET.toNanos();
        long policyEpoch = 0;
        // 即使索引无命中，权威仍须区分空结果、未知发行和失权。
        for (int start = 0; start == 0 || start < candidates.size() && accepted.size() < limit;
                start += MEMBERSHIP_BATCH_SIZE) {
            var batch = candidates.subList(start, Math.min(start + MEMBERSHIP_BATCH_SIZE, candidates.size()));
            var receipt = verify(sequence, batch, token, Duration.ofNanos(deadline - System.nanoTime()));
            // 不能拼接不同授权修订下的引用。后续批次发现变化时放弃整次结果，由客户端重新查询。
            if (policyEpoch != 0 && receipt.policyEpoch() != policyEpoch) {
                throw new InfrastructureException(SearchErrorCode.POLICY_CHANGED);
            }
            policyEpoch = receipt.policyEpoch();
            batch.stream().filter(receipt.allowed()::contains).limit(limit - accepted.size()).forEach(accepted::add);
        }
        return new Result(sequence, List.copyOf(accepted));
    }

    private MembershipReceipt verify(long sequence, List<Reference> batch, String token, Duration remaining)
            throws IOException, InterruptedException {
        if (remaining.isNegative() || remaining.isZero()) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_LIMIT_EXCEEDED);
        }
        var keys = batch.stream().map(Reference::combined).toList();
        var decision = read(request(authority.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/memberships/verify"),
                "Bearer " + token, Map.of("references", keys), remaining), true);
        var verified = decision.path("members");
        var epoch = decision.path("policyEpoch");
        if (decision.path("sequence").asLong() != sequence || !epoch.isIntegralNumber() || !epoch.canConvertToLong()
                || epoch.asLong() < 1 || !verified.isArray() || verified.size() > batch.size()) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_QUERY_MISMATCH);
        }
        Set<Reference> allowed = new HashSet<>();
        for (var item : verified) {
            var ref = reference(item.path("knowledgeId"), item.path("version"));
            if (item.path("sequence").asLong() != sequence || !batch.contains(ref) || !allowed.add(ref)) {
                throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
            }
        }
        return new MembershipReceipt(epoch.asLong(), allowed);
    }

    private List<Reference> candidates(long sequence, String text) throws IOException, InterruptedException {
        // 在线清单可继承较早的条目，搜索先取有界历次候选，再由权威验证目标发行的精确成员。
        boolean online = sequence >= FIRST_ONLINE_SEQUENCE;
        var sequenceFilter = online ? Map.of("range", Map.of("sequence", Map.of("lte", sequence)))
                : Map.of("term", Map.of("sequence", sequence));
        var filters = List.of(Map.of("term", Map.of("workspace", "reference")), sequenceFilter);
        var query = Map.of("size", MAX_CANDIDATES, "timeout", "2s", "track_total_hits", false, "_source", false,
                "fields", List.of("knowledgeId", "version"),
                "sort", List.of(Map.of("_score", "desc"), Map.of("knowledgeId", "asc"), Map.of("version", "desc")),
                "query", Map.of("bool", Map.of("filter", filters, "must_not", Map.of("term", Map.of("state", "WITHDRAWN")), "must", Map.of("multi_match",
                        Map.of("query", text, "fields", List.of("title^3", "indexedText"))))));
        URI index = online ? onlineWithBaseline : historical.getOrDefault(sequence, elastic);
        var reply = read(request(index, "ApiKey " + apiKey, query, Duration.ofSeconds(3)), false);
        var hits = reply.path("hits").path("hits");
        if (reply.path("timed_out").asBoolean(true) || !hits.isArray() || hits.size() > MAX_CANDIDATES) {
            throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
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
                throw new InfrastructureException(SearchErrorCode.RECEIPT_LIMIT_EXCEEDED);
            }
            var parsed = json.readTree(input);
            if (parsed == null || !parsed.isObject()) {
                throw new InfrastructureException(SearchErrorCode.RECEIPT_TYPE_INVALID);
            }
            return parsed;
        }
    }

    private static Reference reference(JsonNode id, JsonNode version) throws IOException {
        String key = id.asString("");
        long number = version.isIntegralNumber() && version.canConvertToLong() ? version.asLong() : 0;
        if (key.length() > 191 || !ID.matcher(key).matches() || number < 1 || number > 0xffff_ffffL) {
            throw new InfrastructureException(SearchErrorCode.INDEX_REFERENCE_INVALID);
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
    private record MembershipReceipt(long policyEpoch, Set<Reference> allowed) {}
    record Reference(String knowledgeId, long version) {
        String combined() { return knowledgeId + "@" + version; }
    }
}
