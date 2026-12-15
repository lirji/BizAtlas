package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.v2.contracts.ExplorationBatchProjection;
import bizatlas.v2.contracts.SearchFacets;
import bizatlas.v2.contracts.SearchFacets.Bucket;
import bizatlas.v2.contracts.SearchFacets.Facet;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 召回精确引用后由权威过滤，最终只返回当前发行允许披露的引用。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.search.publication", name = "enabled", havingValue = "true")
class PublishedKnowledgeSearch {
    private static final int MEMBERSHIP_BATCH_SIZE = 25;
    private static final int MAX_CANDIDATES = 3 * MEMBERSHIP_BATCH_SIZE;
    private static final int MAX_ONLINE_CANDIDATES = 2 * MAX_CANDIDATES;
    private static final Duration MEMBERSHIP_BUDGET = Duration.ofSeconds(5);
    private static final int MAX_HISTORICAL_ALIASES = 32;
    private static final int JSON_LIMIT_BYTES = 64 * 1024;
    private static final int MAX_PAGE_CANDIDATES = 4096;
    private static final int PAGE_INDEX_RECEIPT_BYTES = 2 * 1024 * 1024;
    private static final int PAGE_AUTHORITY_RECEIPT_BYTES = 8 * 1024 * 1024;
    private static final long FIRST_ONLINE_SEQUENCE = 1_000_000_000L;
    private static final long MAX_EXACT_VERSION = 0xffff_ffffL;
    private static final Pattern QUESTION_EDGE = Pattern.compile("^[\\p{javaWhitespace}?!,。;]+|[\\p{javaWhitespace}?!,。;]+$");
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+");
    private static final Pattern EXACT_LOOKUP = Pattern.compile("(" + ID.pattern() + ")@([+-]?\\p{Nd}+)");
    private static final Pattern CANONICAL_VERSION = Pattern.compile("[1-9][0-9]{0,9}");
    private static final Pattern WIDE_TERM = Pattern.compile("[０-９Ａ-Ｚａ-ｚ]");
    private static final Pattern QUOTATION = Pattern.compile("[\"'\\p{Pi}\\p{Pf}「」『』〝〞]");
    private static final List<String> LEXICAL_FIELDS = List.of("title^3", "indexedText");
    private static final Pattern BASELINE_ALIAS =
            Pattern.compile("bizatlas-v2-reference-sandbox-[a-z0-9][a-z0-9-]{0,23}-r([1-9][0-9]{0,8})");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json;
    private final URI elastic;
    private final URI documentEndpoint;
    private final boolean batchProjectionEnabled;
    private final URI onlineWithBaseline;
    private final Map<Long, URI> historical;
    private final URI authority;
    private final String apiKey;
    private final boolean coverageRanking;
    private final boolean normalizedCoverageRanking;
    private final boolean focusedLexicalRanking;
    /** 仅供验证重点词评分去重。关闭时沿用现行中文长问句排序。 */
    private final boolean focusTermDeduplication;
    /** 需同时启用焦点词法与去重，仅为有足够开头业务词的非引号问句补分。 */
    private final boolean focusOpeningCoverage;
    private final boolean distinctWordCoverage;
    private final boolean structuredCandidatesEnabled;
    private final Optional<SemanticKnowledgeSearch> semantic;
    private final Timer recallTimer;
    private final Timer authorityTimer;
    private final Timer pageTimer;
    private final PublishedSearchCursor cursor = new PublishedSearchCursor();

    PublishedKnowledgeSearch(ObjectMapper json,
                             @Value("${bizatlas.search.elasticsearch.origin}") URI elastic,
                             @Value("${bizatlas.search.publication.index}") String index,
                             @Value("${bizatlas.search.publication.api-key}") String apiKey,
                             @Value("${bizatlas.search.publication.authority}") URI authority,
                             @Value("${bizatlas.search.publication.baseline-alias}") String baselineAlias,
                             @Value("${bizatlas.search.publication.historical-aliases}") String historicalAliases,
                             @Value("${bizatlas.search.publication.coverage-ranking}") boolean coverageRanking,
                             @Value("${bizatlas.search.publication.normalized-coverage-ranking}") boolean normalizedCoverageRanking,
                             @Value("${bizatlas.search.publication.focused-lexical-ranking:false}") boolean focusedLexicalRanking,
                             @Value("${bizatlas.search.publication.focus-term-deduplication:false}") boolean focusTermDeduplication,
                             @Value("${bizatlas.search.publication.focus-opening-coverage:false}") boolean focusOpeningCoverage,
                             @Value("${bizatlas.search.publication.distinct-word-coverage:false}") boolean distinctWordCoverage,
                             @Value("${bizatlas.search.publication.structured-candidates-enabled}") boolean structuredCandidatesEnabled,
                             MeterRegistry metrics,
                             @Value("${" + ExplorationBatchProjection.ENABLED + ":false}") boolean batchProjectionEnabled,
                             Optional<SemanticKnowledgeSearch> semantic) {
        if (!SearchEndpoint.isAllowed(elastic) || !SearchEndpoint.isAllowed(authority)
                || !"127.0.0.1".equals(elastic.getHost()) || !"127.0.0.1".equals(authority.getHost())
                || !PublicationProjection.allowedIndex(index) || !apiKey.matches("[A-Za-z0-9+/=]{1,512}")) {
            throw new ValidationException(SearchErrorCode.FULLTEXT_CONFIGURATION_INVALID);
        }
        this.json = json;
        this.elastic = endpoint(elastic, index);
        this.documentEndpoint = elastic.resolve("/" + index + "/_doc/");
        this.batchProjectionEnabled = batchProjectionEnabled;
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
        this.coverageRanking = coverageRanking;
        this.normalizedCoverageRanking = normalizedCoverageRanking;
        this.focusedLexicalRanking = focusedLexicalRanking;
        this.focusTermDeduplication = focusTermDeduplication;
        this.focusOpeningCoverage = focusTermDeduplication && focusOpeningCoverage;
        this.distinctWordCoverage = distinctWordCoverage;
        this.structuredCandidatesEnabled = structuredCandidatesEnabled;
        this.semantic = semantic;
        this.recallTimer = metrics.timer("bizatlas.search.facets", "phase", "recall");
        this.authorityTimer = metrics.timer("bizatlas.search.facets", "phase", "authority");
        this.pageTimer = metrics.timer("bizatlas.search.facets", "phase", "pagination");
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
        return search(sequence, text, limit, token, false);
    }

    /** 已获当前发行读权的内部调用者才可把另行批准的查询发到模型端点。 */
    Result search(long sequence, String text, int limit, String token, boolean externalEmbeddingAllowed)
            throws IOException, InterruptedException {
        var query = LexicalQuery.from(text);
        var candidates = candidates(sequence, query);
        int recallLimit = sequence >= FIRST_ONLINE_SEQUENCE ? MAX_ONLINE_CANDIDATES : MAX_CANDIDATES;
        var structure = query.ordinary() ? structuralRecall(sequence, text, token) : StructuralRecall.EMPTY;
        long expectedEpoch = structure.epoch();
        // 复制的精确引用已有确定匹配条件，无需将引用交给外部向量服务。
        if (query.ordinary() && externalEmbeddingAllowed && semantic.isPresent()) {
            if (expectedEpoch == 0) expectedEpoch = verify(sequence, List.of(), token, MEMBERSHIP_BUDGET).policyEpoch();
            candidates = semantic.get().merge(sequence, expectedEpoch, text, candidates, recallLimit);
        }
        if (!structure.references().isEmpty()) {
            candidates = Stream.concat(structure.references().stream(), candidates.stream()).distinct().limit(recallLimit).toList();
        }
        var accepted = new ArrayList<Reference>(limit);
        long deadline = System.nanoTime() + MEMBERSHIP_BUDGET.toNanos();
        long policyEpoch = expectedEpoch;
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

    /** 续页需要完整、确定的可读顺序。超过预算时整次查询失败，不返回无法继续的截断页。 */
    KnowledgePage page(PageQuery query, String after, String token) throws IOException, InterruptedException {
        var ranked = completeCandidates(query.sequence(), query.text());
        var receipt = verifyPage(query, ranked, token);
        var items = ranked.stream().filter(receipt.items()::containsKey).map(receipt.items()::get).toList();
        var order = items.stream().map(item -> item.ref().id() + "@" + item.ref().version()).toList();
        byte[] binding = json.writeValueAsBytes(List.of(query, receipt.policyEpoch(), order));
        var slice = slice(items, after, binding);
        return new KnowledgePage(query.sequence(), receipt.policyEpoch(), slice.items(), slice.nextCursor(), items.size());
    }

    /** 展示分面使用现有全文排序。无关键词时读取权威清单的稳定顺序，与全文及 MCP 游标隔离。 */
    FacetPage faceted(PageQuery query, String after, String token, Map<String, List<String>> filters)
            throws IOException, InterruptedException {
        int offset = cursor.offsetHint(after);
        if (offset < 0 || offset >= MAX_PAGE_CANDIDATES || after != null && offset == 0) {
            throw new ValidationException(SearchErrorCode.PAGE_CURSOR_INVALID);
        }
        boolean browse = query.text().isEmpty();
        var ranked = browse ? List.<Reference>of() : facetCandidates(query);
        var receipt = facetReceipt(query, token, filters, offset, browse, ranked);
        long start = System.nanoTime();
        try {
            return verifiedFacetPage(query, after, filters, browse, ranked, receipt);
        } finally {
            pageTimer.record(Duration.ofNanos(System.nanoTime() - start));
        }
    }

    private List<Reference> facetCandidates(PageQuery query) throws IOException, InterruptedException {
        long start = System.nanoTime();
        try {
            return completeCandidates(query.sequence(), query.text());
        } finally {
            recallTimer.record(Duration.ofNanos(System.nanoTime() - start));
        }
    }

    private JsonNode facetReceipt(PageQuery query, String token, Map<String, List<String>> filters, int offset,
                                  boolean browse, List<Reference> ranked) throws IOException, InterruptedException {
        var body = new HashMap<String, Object>();
        body.put("references", ranked.stream().map(Reference::combined).toList());
        body.put("browse", browse);
        body.put("filters", filters);
        body.put("offset", offset);
        if (structured(query, ranked)) body.put("phrase", query.text());
        if (!query.topic().isEmpty()) body.put("topic", query.topic());
        var endpoint = authority.resolve("/api/v2/knowledge/reference/releases/" + query.sequence() + "/search-facets");
        long start = System.nanoTime();
        try {
            return read(request(endpoint, "Bearer " + token, body, MEMBERSHIP_BUDGET), true, PAGE_AUTHORITY_RECEIPT_BYTES);
        } finally {
            authorityTimer.record(Duration.ofNanos(System.nanoTime() - start));
        }
    }

    private FacetPage verifiedFacetPage(PageQuery query, String after, Map<String, List<String>> filters, boolean browse,
                                       List<Reference> ranked, JsonNode receipt) throws IOException {
        if (receipt.has("order")) {
            return compactFacetPage(query, after, filters, browse ? null : ranked, receipt);
        }
        // 老版 Authority 沿用整组选集回执，支持新旧制品分步启动。
        var verified = readPage(query, browse ? null : ranked, receipt);
        var order = browse ? List.copyOf(verified.items().keySet())
                : ranked.stream().filter(verified.items()::containsKey).toList();
        var items = order.stream().map(verified.items()::get).toList();
        var facets = facets(receipt.path("facets"), items.size());
        byte[] binding = json.writeValueAsBytes(List.of(SearchFacets.VIEW, query, filters, verified.policyEpoch(),
                order.stream().map(Reference::combined).toList()));
        var slice = slice(items, after, binding);
        return new FacetPage(query.sequence(), verified.policyEpoch(), slice.items(), slice.nextCursor(), items.size(), facets);
    }

    private FacetPage compactFacetPage(PageQuery query, String after, Map<String, List<String>> filters, List<Reference> ranked,
                                      JsonNode receipt) throws IOException {
        var orderNode = receipt.path("order");
        if (!orderNode.isArray() || orderNode.size() > MAX_PAGE_CANDIDATES) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_QUERY_MISMATCH);
        }
        var order = new ArrayList<Reference>(orderNode.size());
        var unique = HashSet.<Reference>newHashSet(orderNode.size());
        for (var row : orderNode) {
            var exact = reference(row.path("id"), row.path("version"));
            if (!"reference".equals(row.path("workspace").asString(null)) || !unique.add(exact)) {
                throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
            }
            order.add(exact);
        }
        verifyPromotedOrder(receipt.path("promoted"), ranked, order, unique, structured(query, ranked));
        long epoch = receipt.path("policyEpoch").asLong(0);
        byte[] binding = json.writeValueAsBytes(List.of(SearchFacets.VIEW, query, filters, epoch,
                order.stream().map(Reference::combined).toList()));
        int start = cursor.decode(after, binding);
        if (start != 0 && start >= order.size()) throw new ValidationException(SearchErrorCode.PAGE_CURSOR_INVALID);
        int stop = Math.min(start + SearchFacets.PAGE_SIZE, order.size());
        var page = order.subList(start, stop);
        var verified = readPage(query, page, receipt);
        if (!List.copyOf(verified.items().keySet()).equals(page)) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
        }
        String next = stop < order.size() ? cursor.encode(stop, binding) : null;
        return new FacetPage(query.sequence(), epoch, List.copyOf(verified.items().values()), next, order.size(),
                facets(receipt.path("facets"), order.size()));
    }

    /** 只有权威新增的有界前缀可以越过词法顺序，续页仍绑定最终完整选集。 */
    private boolean structured(PageQuery query, List<Reference> ranked) {
        return structuredCandidatesEnabled && ranked != null && ranked.size() <= MAX_PAGE_CANDIDATES - SearchFacets.STRUCTURED_LIMIT
                && SearchFacets.structuredQuery(query.text()) && LexicalQuery.from(query.text()).ordinary();
    }

    private static void verifyPromotedOrder(JsonNode promoted, List<Reference> ranked, List<Reference> order, Set<Reference> unique,
                                            boolean allowPromotion)
            throws IOException {
        if (promoted.isMissingNode() && ranked == null) return;
        if (!promoted.isMissingNode() && (!allowPromotion || !promoted.isArray() || promoted.size() > SearchFacets.STRUCTURED_LIMIT
                || promoted.size() > order.size())) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
        }
        for (int index = 0; index < promoted.size(); index++) {
            var node = promoted.path(index);
            if (!"reference".equals(node.path("workspace").asString(null))
                    || !reference(node.path("id"), node.path("version")).equals(order.get(index))) {
                throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
            }
        }
        var prefix = promoted.isEmpty() ? Set.<Reference>of() : Set.copyOf(order.subList(0, promoted.size()));
        int next = promoted.size();
        // 授权结果的词法尾部必须是原排序的有序子序列，逐项比对以避免为宽词结果复制整段引用。
        for (var candidate : ranked) {
            if (!unique.contains(candidate) || prefix.contains(candidate)) continue;
            if (next >= order.size() || !candidate.equals(order.get(next))) {
                throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
            }
            next++;
        }
        if (next != order.size()) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
        }
    }

    private Slice slice(List<Item> items, String after, byte[] binding) throws IOException {
        int start = cursor.decode(after, binding);
        if (start != 0 && start >= items.size()) {
            throw new ValidationException(SearchErrorCode.PAGE_CURSOR_INVALID);
        }
        int stop = Math.min(start + SearchFacets.PAGE_SIZE, items.size());
        String next = stop < items.size() ? cursor.encode(stop, binding) : null;
        return new Slice(List.copyOf(items.subList(start, stop)), next);
    }

    private List<Reference> completeCandidates(long sequence, String text) throws IOException, InterruptedException {
        var lexical = LexicalQuery.from(text);
        if (lexical.invalidExact()) return List.of();
        var target = target(sequence, true);
        if (target == null) throw new InfrastructureException(SearchErrorCode.PAGE_INDEX_MISSING);
        var reply = read(request(target.endpoint(), "ApiKey " + apiKey, query(target, lexical, MAX_PAGE_CANDIDATES, true),
                Duration.ofSeconds(3)), false, PAGE_INDEX_RECEIPT_BYTES);
        var hits = reply.path("hits").path("hits");
        var total = reply.path("hits").path("total");
        if (total.path("value").asLong(0) > MAX_PAGE_CANDIDATES) {
            throw new InfrastructureException(SearchErrorCode.PAGE_CANDIDATES_LIMIT);
        }
        if (!"eq".equals(total.path("relation").asString(null)) || !total.path("value").isIntegralNumber()
                || total.path("value").asLong() != hits.size()) {
            throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
        }
        return orderedReferences(reply, MAX_PAGE_CANDIDATES, lexical.exact());
    }

    private PageReceipt verifyPage(PageQuery query, List<Reference> ranked, String token) throws IOException, InterruptedException {
        var body = new HashMap<String, Object>();
        body.put("references", ranked.stream().map(Reference::combined).toList());
        if (!query.topic().isEmpty()) body.put("topic", query.topic());
        var endpoint = authority.resolve("/api/v2/knowledge/reference/releases/" + query.sequence() + "/mcp/search-candidates");
        var receipt = read(request(endpoint, "Bearer " + token, body, MEMBERSHIP_BUDGET), true, PAGE_AUTHORITY_RECEIPT_BYTES);
        return readPage(query, ranked, receipt);
    }

    private PageReceipt readPage(PageQuery query, List<Reference> ranked, JsonNode receipt) throws IOException {
        var result = receipt.path("items");
        long epoch = receipt.path("policyEpoch").asLong(0);
        int maximum = ranked == null ? MAX_PAGE_CANDIDATES : ranked.size();
        if (receipt.path("sequence").asLong() != query.sequence() || epoch < 1 || !result.isArray()
                || result.size() > maximum) {
            throw new InfrastructureException(SearchErrorCode.VERIFICATION_QUERY_MISMATCH);
        }
        var expected = ranked == null ? null : Set.copyOf(ranked);
        var byReference = new LinkedHashMap<Reference, Item>();
        for (var row : result) {
            var ref = row.path("ref");
            var exact = reference(ref.path("id"), ref.path("version"));
            if (!"reference".equals(ref.path("workspace").asString(null)) || expected != null && !expected.contains(exact)
                    || !row.path("title").isTextual() || !row.path("type").isTextual() || !row.has("summary")) {
                throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
            }
            var item = new Item(new ExactRef("reference", exact.knowledgeId(), exact.version()),
                    row.path("type").asString(), row.path("title").asString(), row.path("summary").asString(null));
            if (byReference.putIfAbsent(exact, item) != null) {
                throw new InfrastructureException(SearchErrorCode.VERIFICATION_REFERENCE_MISMATCH);
            }
        }
        return new PageReceipt(epoch, byReference);
    }

    /** 只接受同一条权威回执中的已登记维度、正计数和唯一桶，避免与当前选集拼接。 */
    private List<Facet> facets(JsonNode response, int total) throws IOException {
        if (!response.isArray() || response.size() > SearchFacets.DIMENSIONS.size()) throw invalidFacets();
        var dimensions = new HashSet<String>();
        var facets = new ArrayList<Facet>();
        for (var row : response) {
            String dimension = row.path("dimension").asString("");
            var buckets = row.path("buckets");
            if (!dimensions.add(dimension) || !SearchFacets.DIMENSIONS.contains(dimension)
                    || !buckets.isArray() || buckets.isEmpty()) throw invalidFacets();
            var codes = new HashSet<String>();
            var values = new ArrayList<Bucket>();
            for (var bucket : buckets) {
                String code = bucket.path("code").asString("");
                var label = bucket.path("label");
                int count = bucket.path("count").asInt(0);
                if (code.isEmpty() || !codes.add(code) || !label.isTextual() || !bucket.path("count").isIntegralNumber()
                        || count < 1 || count > total) throw invalidFacets();
                values.add(new Bucket(code, label.asString(), count));
            }
            facets.add(new Facet(dimension, List.copyOf(values)));
        }
        return List.copyOf(facets);
    }

    private static InfrastructureException invalidFacets() {
        return new InfrastructureException(SearchErrorCode.VERIFICATION_QUERY_MISMATCH);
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

    /** 助手复用浏览器结构候选契约，发送空词法清单以控制回执大小。 */
    private StructuralRecall structuralRecall(long sequence, String text, String token) throws InterruptedException {
        if (!structuredCandidatesEnabled || !SearchFacets.structuredQuery(text)) return StructuralRecall.EMPTY;
        try {
            var endpoint = authority.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/search-facets");
            var query = Map.of("references", List.of(), "offset", 0, "browse", false, "phrase", text);
            var receipt = read(request(endpoint, "Bearer " + token, query, Duration.ofMillis(800)), true);
            var promoted = receipt.path("promoted");
            var order = receipt.path("order");
            long epoch = receipt.path("policyEpoch").asLong(0);
            if (receipt.path("sequence").asLong(0) != sequence || epoch < 1 || !promoted.isArray()
                    || promoted.size() > SearchFacets.STRUCTURED_LIMIT || !promoted.equals(order)) return StructuralRecall.EMPTY;
            var references = new ArrayList<Reference>();
            for (var candidate : promoted) {
                if (!"reference".equals(candidate.path("workspace").asString(""))) return StructuralRecall.EMPTY;
                references.add(reference(candidate.path("id"), candidate.path("version")));
            }
            return new StructuralRecall(epoch, List.copyOf(references));
        } catch (IOException | JacksonException unavailable) {
            // 旧权威或结构分支暂不可用时交给既有词法和最终授权核验。
            return StructuralRecall.EMPTY;
        }
    }

    private record StructuralRecall(long epoch, List<Reference> references) {
        private static final StructuralRecall EMPTY = new StructuralRecall(0, List.of());
    }

    private List<Reference> candidates(long sequence, LexicalQuery lexical) throws IOException, InterruptedException {
        if (lexical.invalidExact()) return List.of();
        var target = target(sequence, false);
        if (target == null) return List.of();
        int recallLimit = target.inherits() ? MAX_ONLINE_CANDIDATES : MAX_CANDIDATES;
        var reply = read(request(target.endpoint(), "ApiKey " + apiKey, query(target, lexical, recallLimit, false),
                Duration.ofSeconds(3)), false);
        return orderedReferences(reply, recallLimit, lexical.exact());
    }

    /** 原生批次使用完整快照。后续单卡发行继承最近的已发行快照，再叠加自己的精确变更。 */
    private Target target(long sequence, boolean page) throws IOException, InterruptedException {
        var installed = historical.get(sequence);
        if (installed != null) return new Target(installed, sequence, false, null);
        boolean online = sequence >= FIRST_ONLINE_SEQUENCE;
        if (batchProjectionEnabled) {
            var exact = batchMarker(sequence);
            if (exact != null) return new Target(elastic, sequence, false, exact);
            if (online) {
                var ancestor = batchAncestor(sequence);
                if (ancestor != null) return new Target(elastic, sequence, true, ancestor);
            }
        }
        if (page && (!online || onlineWithBaseline.equals(elastic))) return null;
        return new Target(online ? onlineWithBaseline : elastic, sequence, online, null);
    }

    private BatchBase batchMarker(long sequence) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(documentEndpoint.resolve(ExplorationBatchIndex.markerId(sequence)))
                .timeout(Duration.ofSeconds(3)).header("Authorization", "ApiKey " + apiKey).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() == 404) return null;
            byte[] bytes = body.readNBytes(JSON_LIMIT_BYTES + 1);
            if (response.statusCode() != 200 || bytes.length > JSON_LIMIT_BYTES) {
                throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
            }
            var source = json.readTree(bytes).path("_source");
            String state = source.path("state").asString("");
            String digest = source.path("inputSha256").asString("");
            if (sequence != source.path("sequence").asLong() || !digest.matches("[a-f0-9]{64}")
                    || !Set.of(ExplorationBatchIndex.STAGED, ExplorationBatchIndex.PUBLISHED, ExplorationBatchIndex.RETIRED).contains(state)) {
                throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
            }
            return new BatchBase(sequence, ExplorationBatchIndex.RETIRED.equals(state) ? "" : digest);
        }
    }

    private BatchBase batchAncestor(long sequence) throws IOException, InterruptedException {
        var filter = List.of(Map.of("range", Map.of("sequence", Map.of("lt", sequence))),
                Map.of("term", Map.of("state", ExplorationBatchIndex.PUBLISHED)));
        var query = Map.of("size", 1, "timeout", "2s", "sort", List.of(Map.of("sequence", "desc")),
                "query", Map.of("bool", Map.of("filter", filter)));
        var reply = read(request(elastic, "ApiKey " + apiKey, query, Duration.ofSeconds(3)), false);
        var hits = reply.path("hits").path("hits");
        if (reply.path("timed_out").asBoolean(true) || !hits.isArray() || hits.size() > 1) {
            throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
        }
        if (hits.isEmpty()) return null;
        long baseline = hits.path(0).path("_source").path("sequence").asLong();
        if (baseline < 1 || baseline >= sequence) throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
        // 查询索引可能短暂返回已撤回但尚未刷新的标记。精确实时回读防止其被当作继承基线。
        var current = batchMarker(baseline);
        return current == null || current.digest().isEmpty() ? null : current;
    }

    private Map<String, ?> query(Target target, LexicalQuery lexical, int maxCandidates, boolean exactTotal) throws IOException {
        var criteria = new HashMap<String, Object>();
        criteria.put("filter", filters(target));
        var prohibited = new ArrayList<>(List.of("WITHDRAWN", ExplorationBatchIndex.RETIRED,
                ExplorationBatchIndex.PUBLISHED, ExplorationBatchIndex.STAGED));
        if (target.baseline() == null) prohibited.add(ExplorationBatchIndex.DOCUMENT);
        criteria.put("must_not", Map.of("terms", Map.of("state", prohibited)));
        var original = lexical.match();
        String focus = focusedLexicalRanking && lexical.ordinary() ? FocusedLexicalRanking.terms(lexical.normalized()) : "";
        criteria.put("must", focus.isEmpty() ? original : FocusedLexicalRanking.match(focus, original, focusTermDeduplication));
        if (!focus.isEmpty()) {
            var coverage = FocusedLexicalRanking.coverage(focus, distinctWordCoverage);
            if (focusOpeningCoverage && !QUOTATION.matcher(lexical.normalized()).find()) {
                coverage = FocusedLexicalRanking.withOpeningCoverage(focus, coverage);
            }
            criteria.put("should", coverage);
        } else if (lexical.ordinary() && (coverageRanking || normalizedCoverageRanking)) {
            String rankingText = normalizedCoverageRanking ? normalizeForCoverage(lexical.normalized()) : lexical.original();
            criteria.put("should", List.of(coverage(rankingText, LEXICAL_FIELDS, "2<35%", 2),
                    coverage(rankingText, LEXICAL_FIELDS, "2<60%", 1)));
        }
        // 发行及增量索引的两个排序键均有列值。只取精确引用，避免为每个候选加载正文和文档元数据。
        return Map.of("size", maxCandidates, "timeout", "2s", "track_total_hits", exactTotal, "_source", false,
                "stored_fields", "_none_", "docvalue_fields", List.of("knowledgeId", "version"),
                "sort", List.of(Map.of("_score", "desc"), Map.of("knowledgeId", "asc"), Map.of("version", "desc")),
                "query", Map.of("bool", criteria));
    }

    private static List<Map<String, ?>> filters(Target target) {
        Map<String, ?> exact;
        if (target.baseline() == null) {
            exact = target.inherits()
                    ? Map.of("range", Map.of("sequence", Map.of("lte", target.sequence())))
                    : Map.of("term", Map.of("sequence", target.sequence()));
        } else {
            var baseline = target.baseline();
            var batch = Map.of("bool", Map.of("filter", List.of(Map.of("term", Map.of("state", ExplorationBatchIndex.DOCUMENT)),
                    Map.of("term", Map.of("eventId", baseline.digest())), Map.of("term", Map.of("sequence", baseline.sequence())))));
            var subsequent = Map.of("bool", Map.of("filter",
                    Map.of("range", Map.of("sequence", Map.of("gt", baseline.sequence(), "lte", target.sequence()))),
                    "must_not", Map.of("term", Map.of("state", ExplorationBatchIndex.DOCUMENT))));
            exact = target.inherits() ? Map.of("bool", Map.of("should", List.of(batch, subsequent), "minimum_should_match", 1)) : batch;
        }
        return List.of(Map.of("term", Map.of("workspace", "reference")), exact);
    }

    private static String normalizeForCoverage(String text) {
        var normalized = QUESTION_EDGE.matcher(text).replaceAll("");
        return normalized.isEmpty() ? text : normalized;
    }

    private static Map<String, ?> coverage(String text, List<String> fields, String minimum, int boost) {
        return Map.of("multi_match", Map.of("query", text, "fields", fields, "type", "cross_fields",
                "minimum_should_match", minimum, "boost", boost));
    }

    private static List<Reference> orderedReferences(JsonNode reply, int maxCandidates, Reference exact) throws IOException {
        var hits = reply.path("hits").path("hits");
        if (reply.path("timed_out").asBoolean(true) || !hits.isArray() || hits.size() > maxCandidates) {
            throw new InfrastructureException(SearchErrorCode.CANDIDATES_INCOMPLETE);
        }
        // 同一精确引用可能来自重叠索引，解码时保留首次位置并去重，后续验证仍按完整命中数进行。
        var result = LinkedHashSet.<Reference>newLinkedHashSet(hits.size());
        for (var item : hits) {
            var fields = item.path("fields");
            var ids = fields.path("knowledgeId");
            var versions = fields.path("version");
            // 多值列按列独立排序，不能将两个首值拼成一条未经确认的引用。
            if (!ids.isArray() || ids.size() != 1 || !ids.get(0).isString() || !versions.isArray() || versions.size() != 1) {
                throw new InfrastructureException(SearchErrorCode.INDEX_REFERENCE_INVALID);
            }
            var reference = reference(ids.get(0), versions.get(0));
            if (exact != null && !exact.equals(reference)) {
                throw new InfrastructureException(SearchErrorCode.INDEX_REFERENCE_INVALID);
            }
            result.add(reference);
        }
        return List.copyOf(result);
    }

    private HttpRequest request(URI uri, String authorization, Map<String, ?> body, Duration timeout) {
        return HttpRequest.newBuilder(uri).timeout(timeout).header("Authorization", authorization).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
    }

    private JsonNode read(HttpRequest request, boolean authority) throws IOException, InterruptedException {
        return read(request, authority, JSON_LIMIT_BYTES);
    }

    private JsonNode read(HttpRequest request, boolean authority, int limit) throws IOException, InterruptedException {
        var reply = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = reply.body()) {
            if (reply.statusCode() != 200) {
                throw new Unavailable(reply.statusCode(), authority);
            }
            byte[] input = body.readNBytes(limit + 1);
            if (input.length > limit) {
                throw new InfrastructureException(SearchErrorCode.RECEIPT_LIMIT_EXCEEDED);
            }
            var parsed = json.readTree(input);
            if (parsed == null || !parsed.isObject()) {
                throw new InfrastructureException(SearchErrorCode.RECEIPT_TYPE_INVALID);
            }
            return parsed;
        }
    }

    static Reference reference(JsonNode id, JsonNode version) throws IOException {
        String key = id.asString("");
        long number = version.isIntegralNumber() && version.canConvertToLong() ? version.asLong() : 0;
        if (key.length() > 191 || !ID.matcher(key).matches() || number < 1 || number > MAX_EXACT_VERSION) {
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

    private record BatchBase(long sequence, String digest) {}
    private record Target(URI endpoint, long sequence, boolean inherits, BatchBase baseline) {}

    record Result(long sequence, List<Reference> references) {}
    record PageQuery(long sequence, String text, String topic, String issuer, String subject) {}
    record KnowledgePage(long sequence, long policyEpoch, List<Item> items, String nextCursor, int total) {}
    record FacetPage(long sequence, long policyEpoch, List<Item> items, String nextCursor, int total, List<Facet> facets) {}
    record Item(ExactRef ref, String type, String title, String summary) {}
    record ExactRef(String workspace, String id, long version) {}
    private record PageReceipt(long policyEpoch, Map<Reference, Item> items) {}
    private record Slice(List<Item> items, String nextCursor) {}
    private record MembershipReceipt(long policyEpoch, Set<Reference> allowed) {}

    /** 普通查询保留原词法入口，窄宽混输同时查等价写法。显式 ID@版本只查精确引用。 */
    private record LexicalQuery(String original, String normalized, boolean explicit, Reference exact) {
        private static LexicalQuery from(String text) {
            var normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
            var candidate = EXACT_LOOKUP.matcher(normalized);
            if (!candidate.matches()) return new LexicalQuery(text, normalized, false, null);
            var key = candidate.group(1);
            var version = candidate.group(2);
            long value = CANONICAL_VERSION.matcher(version).matches() ? Long.parseLong(version) : 0;
            var exact = key.length() <= 191 && value > 0 && value <= MAX_EXACT_VERSION ? new Reference(key, value) : null;
            return new LexicalQuery(text, normalized, true, exact);
        }

        private boolean ordinary() { return !explicit; }

        // 形式上明确请求某一版但版本无效时，仅凭空选集核验读权，避免退回模糊或外部召回。
        private boolean invalidExact() { return explicit && exact == null; }

        private Map<String, ?> match() {
            if (exact != null) {
                return Map.of("bool", Map.of("filter", List.of(Map.of("term", Map.of("knowledgeId", exact.knowledgeId())),
                        Map.of("term", Map.of("version", exact.version())))));
            }
            var originalMatch = Map.of("multi_match", Map.of("query", original, "fields", LEXICAL_FIELDS));
            // 中文句末标点由分析器处理，仅有全角拉丁字母或数字时才增加等价召回分支。
            if (!WIDE_TERM.matcher(original).find()) return originalMatch;
            var equivalent = Map.of("multi_match", Map.of("query", normalized, "fields", LEXICAL_FIELDS));
            return Map.of("dis_max", Map.of("queries", List.of(originalMatch, equivalent)));
        }
    }

    record Reference(String knowledgeId, long version) {
        String combined() { return knowledgeId + "@" + version; }
    }
}
