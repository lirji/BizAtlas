package bizatlas.v2.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import bizatlas.contract.error.ValidationException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 模拟权威核验回执，验证失效候选之后可补齐，授权变化时整批退出。 */
class PublishedKnowledgeSearchTest {
    private static final long HISTORICAL = 73;
    private static final long NATIVE = 82;
    private static final long ONLINE = 1_000_000_004L;
    private static final String DELTA = "bizatlas-v2-knowledge-sandbox-test";
    private static final String BASELINE = "bizatlas-v2-reference-sandbox-test-r73";
    private final ObjectMapper json = new ObjectMapper();
    private final List<JsonNode> checked = new CopyOnWriteArrayList<>();
    private final List<JsonNode> queries = new CopyOnWriteArrayList<>();
    private final AtomicInteger markerReads = new AtomicInteger();
    private HttpServer server;
    private PublishedKnowledgeSearch search;
    private volatile int hits;
    private volatile IntFunction<Map<String, ?>> indexedHit = index -> hit("card.test-" + index, 1);
    private volatile Function<JsonNode, Map<String, ?>> membership;
    private volatile String nativeMarker;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        search = search(false);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsOnlyExactDocValuesForHistoricalOnlineAndFacetedSearch() throws Exception {
        membership = references -> receipt(HISTORICAL, 8);
        search.search(HISTORICAL, "部分收货", 2, "test");
        membership = references -> receipt(ONLINE, 8);
        search.search(ONLINE, "部分收货", 2, "test");
        membership = input -> facetReceipt(List.of(), 8, 0);
        var page = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "部分收货", "", "fixture", "reader");
        search.faceted(page, null, "test", Map.of());

        assertEquals(3, queries.size());
        for (var query : queries) {
            assertEquals(json.valueToTree(List.of("knowledgeId", "version")), query.path("docvalue_fields"));
            assertTrue(query.path("fields").isMissingNode());
            assertEquals("_none_", query.path("stored_fields").asString());
            assertTrue(query.path("_source").isBoolean() && !query.path("_source").asBoolean());
            assertEquals(json.valueToTree(List.of(Map.of("_score", "desc"), Map.of("knowledgeId", "asc"),
                    Map.of("version", "desc"))), query.path("sort"));
        }
    }

    @Test
    void refusesMissingMistypedOrAmbiguousDocValuesBeforeAuthorityLookup() {
        hits = 1;
        for (var fields : List.of(Map.of("version", List.of(1)),
                Map.of("knowledgeId", List.of("card.test-0")),
                Map.of("knowledgeId", List.of(7), "version", List.of(1)),
                Map.of("knowledgeId", List.of("card.test-0"), "version", List.of("1")),
                Map.of("knowledgeId", List.of("card.test-0", "card.test-1"), "version", List.of(1)),
                Map.of("knowledgeId", List.of("card.test-0"), "version", List.of(1, 2)))) {
            indexedHit = index -> Map.of("fields", fields);
            assertThrows(IOException.class, () -> search.search(HISTORICAL, "部分收货", 1, "test"));
        }
        assertTrue(checked.isEmpty());
    }

    @Test
    void checksLaterBatchesAndStopsAtRequestedLimit() throws Exception {
        hits = 75;
        membership = references -> checked.size() == 1 ? receipt(HISTORICAL, 8)
                : receipt(HISTORICAL, 8, 27, 26, 25);
        var result = search.search(HISTORICAL, "部分收货", 2, "test");
        assertEquals(List.of("card.test-25@1", "card.test-26@1"), result.references().stream()
                .map(PublishedKnowledgeSearch.Reference::combined).toList());
        assertEquals(List.of(25, 25), checked.stream().map(JsonNode::size).toList());
        assertEquals(75, queries.getFirst().path("size").asInt());
        assertEquals(HISTORICAL, queries.getFirst().at("/query/bool/filter/1/term/sequence").asLong());
    }

    @Test
    void verifiesOnlineBackfillWhenRevisionHistoryMasksTheCurrentVersion() throws Exception {
        hits = 150;
        indexedHit = index -> hit("card.revised", index + 1);
        membership = references -> checked.size() < 4 ? receipt(ONLINE, 8)
                : Map.of("sequence", ONLINE, "policyEpoch", 8, "members",
                        List.of(Map.of("sequence", ONLINE, "knowledgeId", "card.revised", "version", 76)));

        var result = search.search(ONLINE, "分批结算", 1, "test");
        assertEquals(List.of("card.revised@76"), result.references().stream()
                .map(PublishedKnowledgeSearch.Reference::combined).toList());
        assertEquals(List.of(25, 25, 25, 25), checked.stream().map(JsonNode::size).toList());
        assertEquals("card.revised@76", checked.getLast().get(0).asString());
        assertEquals(1, queries.size());
        assertEquals(150, queries.getFirst().path("size").asInt());
    }

    @Test
    void stopsOnlineBackfillAtTheCandidateBudget() throws Exception {
        hits = 151;
        membership = references -> receipt(ONLINE, 8);
        assertEquals(List.of(), search.search(ONLINE, "分批结算", 1, "test").references());
        assertEquals(List.of(25, 25, 25, 25, 25, 25), checked.stream().map(JsonNode::size).toList());
        assertEquals("card.test-149@1", checked.getLast().get(24).asString());
        assertEquals(1, queries.size());
    }

    @Test
    void refusesPartialResultsWhenPolicyChangesBetweenBatches() {
        hits = 26;
        membership = references -> checked.size() == 1 ? receipt(ONLINE, 8, 0) : receipt(ONLINE, 9, 25);
        assertThrows(IOException.class, () -> search.search(ONLINE, "部分收货", 2, "test"));
        assertEquals(List.of(25, 1), checked.stream().map(JsonNode::size).toList());
        assertEquals(ONLINE, queries.getFirst().at("/query/bool/filter/1/range/sequence/lte").asLong());
    }

    @Test
    void looksUpAuthorityEvenWhenThereAreNoCandidates() throws Exception {
        membership = references -> receipt(HISTORICAL, 8);
        assertEquals(List.of(), search.search(HISTORICAL, "部分收货", 2, "test").references());
        assertEquals(List.of(0), checked.stream().map(JsonNode::size).toList());
    }

    @Test
    void recallsBothWidthVariantsAndStillVerifiesExactMembership() throws Exception {
        search = search(false, true, true);
        hits = 2;
        membership = references -> receipt(HISTORICAL, 8, 1);
        String question = "ＡＰＳ负荷需要考虑什么？";

        var result = search.search(HISTORICAL, question, 2, "test");

        var query = queries.getFirst();
        assertEquals(question, query.at("/query/bool/must/dis_max/queries/0/multi_match/query").asString());
        assertEquals("APS负荷需要考虑什么?", query.at("/query/bool/must/dis_max/queries/1/multi_match/query").asString());
        assertEquals("APS负荷需要考虑什么", query.at("/query/bool/should/0/multi_match/query").asString());
        assertEquals("2<35%", query.at("/query/bool/should/0/multi_match/minimum_should_match").asString());
        assertEquals("2<60%", query.at("/query/bool/should/1/multi_match/minimum_should_match").asString());
        assertEquals(HISTORICAL, query.at("/query/bool/filter/1/term/sequence").asLong());
        assertEquals(List.of("card.test-1@1"), result.references().stream()
                .map(PublishedKnowledgeSearch.Reference::combined).toList());
    }

    @Test
    void keepsTheExistingCoverageAndBaselineProfiles() throws Exception {
        var question = "ＡＰＳ负荷？";
        membership = references -> receipt(HISTORICAL, 8);

        search.search(HISTORICAL, question, 2, "test");
        assertTrue(queries.getLast().at("/query/bool/should").isMissingNode());

        search = search(false, true, false);
        search.search(HISTORICAL, question, 2, "test");
        assertEquals(question, queries.getLast().at("/query/bool/should/0/multi_match/query").asString());

        search.search(HISTORICAL, "项目延期怎么办？", 2, "test");
        assertEquals("项目延期怎么办？", queries.getLast().at("/query/bool/must/multi_match/query").asString());
    }

    @Test
    void focusesNaturalLanguageInTheSameIndexAndKeepsOriginalAndShortLookups() throws Exception {
        search = search(false, false, false, true);
        membership = references -> receipt(HISTORICAL, 8);
        String question = "仓库今日收货有 37 件，检验发现标签异常，接下来应该如何记录批次并处理入库？";

        search.search(HISTORICAL, question, 2, "test");
        var criteria = queries.getLast().path("query").path("bool");
        assertEquals(question, criteria.at("/must/dis_max/queries/0/bool/must/multi_match/query").asString());
        String focused = criteria.at("/must/dis_max/queries/1/multi_match/query").asString();
        assertTrue(focused.contains("批次") && focused.contains("仓库"));
        assertTrue(!focused.contains("37") && !focused.contains("如何"));
        assertEquals("2<25%", criteria.at("/should/0/multi_match/minimum_should_match").asString());
        assertEquals(HISTORICAL, criteria.at("/filter/1/term/sequence").asLong());

        membership = input -> facetReceipt(List.of(), 8, 0);
        var pageQuery = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, question, "", "fixture", "reader");
        var filters = Map.of("type", List.of("RULE"));
        assertEquals(0, search.faceted(pageQuery, null, "test", filters).total());
        assertEquals(criteria, queries.getLast().path("query").path("bool"));
        assertEquals("RULE", checked.getLast().at("/filters/type/0").asString());

        membership = references -> receipt(HISTORICAL, 8);
        search.search(HISTORICAL, "ＡＰＳ 排程", 2, "test");
        assertEquals("APS 排程", queries.getLast().at("/query/bool/must/dis_max/queries/1/multi_match/query").asString());
        assertTrue(queries.getLast().at("/query/bool/should").isMissingNode());
    }

    @Test
    void ratesDistinctWordsWithoutNarrowingTheOriginalRecall() throws Exception {
        search = search(false, false, false, true);
        membership = references -> receipt(HISTORICAL, 8, 0);
        hits = 1;
        String question = "仓库核对货物标签与批次，批次不符时，需要在入库之前确认收货记录和凭证。";
        search.search(HISTORICAL, question, 2, "test");
        var baseline = queries.getLast().path("query").path("bool");
        assertEquals(2, baseline.path("should").size());

        search = search(false, false, false, true, true);
        var result = search.search(HISTORICAL, question, 2, "test");

        var criteria = queries.getLast().path("query").path("bool");
        assertEquals(baseline.path("must"), criteria.path("must"));
        assertEquals(baseline.path("filter"), criteria.path("filter"));
        assertEquals(baseline.path("must_not"), criteria.path("must_not"));
        assertEquals(question, criteria.at("/must/dis_max/queries/0/bool/must/multi_match/query").asString());
        assertEquals("2<25%", criteria.at("/should/0/multi_match/minimum_should_match").asString());
        var supplemental = criteria.at("/should/2/multi_match");
        var words = List.of(supplemental.path("query").asString().split(" "));
        assertTrue(words.containsAll(List.of("仓库", "批次", "凭证")));
        assertEquals(1, words.stream().filter("批次"::equals).count());
        assertTrue(words.stream().allMatch(word -> word.codePointCount(0, word.length()) > 1));
        assertEquals("2<60%", supplemental.path("minimum_should_match").asString());
        assertEquals(0.5, supplemental.path("boost").asDouble());
        assertEquals(List.of(new PublishedKnowledgeSearch.Reference("card.test-0", 1)), result.references());
        assertEquals("card.test-0@1", checked.getLast().get(0).asString());
    }

    @Test
    void deduplicatesOnlyFocusScoringWhenExplicitlyEnabled() throws Exception {
        hits = 1;
        membership = references -> receipt(HISTORICAL, 8, 0);
        var question = "仓库核对货物标签与批次，批次不符时，需要在入库之前确认收货记录和凭证。";
        var shortQuery = "ＡＰＳ 排程";
        var exactQuery = "card.test-0＠１";
        search = search(false, false, false, true);
        search.search(HISTORICAL, question, 2, "test");
        var oldCriteria = queries.getLast().path("query").path("bool");
        var oldFocus = List.of(oldCriteria.at("/must/dis_max/queries/1/multi_match/query").asString().split(" "));
        assertEquals(2, oldFocus.stream().filter("批次"::equals).count());
        search.search(HISTORICAL, shortQuery, 2, "test");
        var oldShortQuery = queries.getLast();
        search.search(HISTORICAL, exactQuery, 2, "test");
        var oldExactQuery = queries.getLast();

        search = search(false, false, false, true, false, true);
        search.search(HISTORICAL, question, 2, "test");
        var criteria = queries.getLast().path("query").path("bool");
        var scoringTerms = List.of(criteria.at("/must/dis_max/queries/1/multi_match/query").asString().split(" "));
        assertEquals(oldFocus.stream().distinct().toList(), scoringTerms);
        assertEquals(oldCriteria.path("should"), criteria.path("should"));
        assertEquals(oldCriteria.path("filter"), criteria.path("filter"));
        assertEquals(oldCriteria.path("must_not"), criteria.path("must_not"));
        assertEquals(oldCriteria.at("/must/dis_max/queries/0"), criteria.at("/must/dis_max/queries/0"));
        search.search(HISTORICAL, shortQuery, 2, "test");
        assertEquals(oldShortQuery, queries.getLast());
        search.search(HISTORICAL, exactQuery, 2, "test");
        assertEquals(oldExactQuery, queries.getLast());
    }

    @Test
    void openingCoverageOnlyAddsAnOptionalClauseForDeduplicatedLongQuestions() throws Exception {
        hits = 1;
        membership = references -> receipt(HISTORICAL, 8, 0);
        var question = "仓库核对货物标签与批次，批次不符时，需要在入库之前确认收货记录和凭证。";
        var controls = List.of("“" + question + "”", "'" + question + "'", "‘" + question + "’",
                "ＡＰＳ 排程", "card.test-0＠１");
        search = search(false, false, false, true, false, true);
        search.search(HISTORICAL, question, 2, "test");
        var baseline = queries.getLast().path("query").path("bool");
        var originalQueries = new ArrayList<JsonNode>();
        for (var control : controls) {
            search.search(HISTORICAL, control, 2, "test");
            originalQueries.add(queries.getLast());
        }

        search = search(false, false, false, true, false, true, true);
        assertEquals(List.of(new PublishedKnowledgeSearch.Reference("card.test-0", 1)),
                search.search(HISTORICAL, question, 2, "test").references());
        var candidate = queries.getLast().path("query").path("bool");
        assertEquals(baseline.path("must"), candidate.path("must"));
        assertEquals(baseline.path("filter"), candidate.path("filter"));
        assertEquals(baseline.path("must_not"), candidate.path("must_not"));
        assertEquals(3, candidate.path("should").size());
        assertEquals(baseline.path("should").path(0), candidate.path("should").path(0));
        assertEquals(baseline.path("should").path(1), candidate.path("should").path(1));
        var opening = candidate.at("/should/2/multi_match");
        var words = List.of(opening.path("query").asString().split(" "));
        assertEquals("仓库", words.getFirst());
        assertEquals(5, words.size());
        assertEquals(5, words.stream().distinct().count());
        assertEquals("3", opening.path("minimum_should_match").asString());
        assertEquals(0.5, opening.path("boost").asDouble());
        for (int i = 0; i < controls.size(); i++) {
            search.search(HISTORICAL, controls.get(i), 2, "test");
            assertEquals(originalQueries.get(i), queries.getLast());
        }

        search = search(false, false, false, true, false, false, true);
        search.search(HISTORICAL, question, 2, "test");
        assertEquals(2, queries.getLast().at("/query/bool/should").size());

        search = search(false, false, false, false, false, true, false);
        search.search(HISTORICAL, question, 2, "test");
        var focusedOff = queries.getLast();
        search = search(false, false, false, false, false, true, true);
        search.search(HISTORICAL, question, 2, "test");
        assertEquals(focusedOff, queries.getLast());
        assertTrue(focusedOff.at("/query/bool/should").isMissingNode());
    }

    @Test
    void exactLookupRejectsOtherVersionsAndUsesTheCurrentAuthorityReceipt() throws Exception {
        search = search(true, true, true, true);
        hits = 1;
        nativeMarker = ExplorationBatchIndex.PUBLISHED;
        membership = references -> receipt(NATIVE, 8, 0);

        assertEquals(List.of(new PublishedKnowledgeSearch.Reference("card.test-0", 1)),
                search.search(NATIVE, "card.test-0＠１", 3, "test").references());
        var query = queries.getFirst();
        assertEquals("card.test-0", query.at("/query/bool/must/bool/filter/0/term/knowledgeId").asString());
        assertEquals(1, query.at("/query/bool/must/bool/filter/1/term/version").asLong());
        assertEquals("a".repeat(64), query.at("/query/bool/filter/1/bool/filter/1/term/eventId").asString());
        assertTrue(query.at("/query/bool/should").isMissingNode());

        membership = references -> receipt(NATIVE, 8);
        assertEquals(List.of(), search.search(NATIVE, "card.test-0@1", 3, "test").references());
        indexedHit = index -> hit("card.test-0", 2);
        assertThrows(IOException.class, () -> search.search(NATIVE, "card.test-0@1", 3, "test"));
    }

    @Test
    void malformedExplicitVersionsVerifyEmptyMembershipWithoutReadingAnIndex() throws Exception {
        search = search(true, true, true);
        membership = references -> receipt(NATIVE, 8);
        var malformed = List.of("card.test-0@0", "card.test-0@01", "card.test-0＠０１", "card.test-0@-1",
                "card.test-0@+1", "card.test-0@4294967296", "card.test-0@9223372036854775808");

        for (String query : malformed) {
            assertEquals(List.of(), search.search(NATIVE, query, 3, "test", true).references(), query);
        }
        assertEquals(malformed.size(), checked.size());
        assertTrue(checked.stream().allMatch(node -> node.isArray() && node.isEmpty()));
        assertTrue(queries.isEmpty());
        assertEquals(0, markerReads.get());

        nativeMarker = ExplorationBatchIndex.PUBLISHED;
        search.search(NATIVE, "说明 card.test-0@0 的字段？", 3, "test");
        assertEquals("说明 card.test-0@0 的字段？", queries.getFirst().at("/query/bool/must/multi_match/query").asString());
        search.search(NATIVE, "card.test-0@4294967295", 3, "test");
        assertEquals(0xffff_ffffL, queries.getLast().at("/query/bool/must/bool/filter/1/term/version").asLong());
    }

    @Test
    void malformedModuleVersionDoesNotBrowseOrRequestStructuredPromotion() throws Exception {
        search = search(true, true, true);
        membership = input -> Map.of("sequence", NATIVE, "policyEpoch", 8, "order", List.of(),
                "facets", List.of(), "items", List.of());
        var query = new PublishedKnowledgeSearch.PageQuery(NATIVE, "module.fixture@01", "", "fixture", "reader");

        var page = search.faceted(query, null, "test", Map.of());
        assertEquals(0, page.total());
        assertTrue(checked.getFirst().path("phrase").isMissingNode());
        assertEquals(false, checked.getFirst().path("browse").asBoolean());
        assertTrue(queries.isEmpty());
        assertEquals(0, markerReads.get());
    }

    @Test
    void explicitModuleVersionDoesNotRequestStructuredPromotionInFacets() throws Exception {
        hits = 1;
        indexedHit = index -> hit("module.fixture", 1);
        var exact = new PublishedKnowledgeSearch.ExactRef("reference", "module.fixture", 1);
        membership = input -> facetReceipt(List.of(exact), 8, input.path("offset").asInt());
        var query = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "module.fixture@1", "", "fixture", "reader");

        assertEquals(exact, search.faceted(query, null, "test", Map.of()).items().getFirst().ref());
        assertTrue(checked.getFirst().path("phrase").isMissingNode());
    }

    @Test
    void nativeReadPinsTheInstalledDigestAndRechecksAuthority() throws Exception {
        search = search(true);
        hits = 1;
        membership = references -> receipt(NATIVE, 8);
        nativeMarker = ExplorationBatchIndex.STAGED;

        assertEquals(List.of(), search.search(NATIVE, "分时票务", 1, "test").references());
        assertEquals("a".repeat(64), queries.getFirst().at("/query/bool/filter/1/bool/filter/1/term/eventId").asString());
        assertEquals(List.of(1), checked.stream().map(JsonNode::size).toList());

        nativeMarker = null;
        search.search(NATIVE, "分时票务", 1, "test");
        assertEquals(ExplorationBatchIndex.DOCUMENT, queries.getLast().at("/query/bool/must_not/terms/state/4").asString());
    }

    @Test
    void compactFacetReceiptBindsTheCursorToTheWholeAuthorizedOrder() throws Exception {
        var query = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "", "", "fixture", "reader");
        var order = IntStream.rangeClosed(1, 21)
                .mapToObj(id -> new PublishedKnowledgeSearch.ExactRef("reference", "card.fixture-" + id, 1)).toList();
        membership = input -> facetReceipt(order, 8, input.path("offset").asInt());
        var first = search.faceted(query, null, "test", Map.of());
        var second = search.faceted(query, first.nextCursor(), "test", Map.of());
        assertEquals(21, first.total());
        assertEquals(20, first.items().size());
        assertEquals(order.getLast(), second.items().getFirst().ref());
        assertEquals(List.of(0, 20), checked.stream().map(node -> node.path("offset").asInt()).toList());

        membership = input -> facetReceipt(order.reversed(), 8, input.path("offset").asInt());
        assertThrows(ValidationException.class, () -> search.faceted(query, first.nextCursor(), "test", Map.of()));

        membership = input -> facetReceipt(order, 9, input.path("offset").asInt());
        assertThrows(ValidationException.class, () -> search.faceted(query, first.nextCursor(), "test", Map.of()));
    }

    @Test
    void overlappingSearchHitsKeepTheirFirstPositionAndValidateEveryRow() throws Exception {
        hits = 4;
        var order = IntStream.of(2, 0, 1)
                .mapToObj(id -> new PublishedKnowledgeSearch.ExactRef("reference", "card.test-" + id, 1)).toList();
        indexedHit = index -> hit("card.test-" + (index == 3 ? 1 : index % 2 == 0 ? 2 : 0), 1);
        membership = input -> facetReceipt(order, 8, 0);
        var query = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "订单", "", "fixture", "reader");

        assertEquals(order, search.faceted(query, null, "test", Map.of()).items().stream()
                .map(PublishedKnowledgeSearch.Item::ref).toList());
        assertEquals(List.of("card.test-2@1", "card.test-0@1", "card.test-1@1"),
                checked.getLast().path("references").valueStream().map(JsonNode::asString).toList());

        indexedHit = index -> index == 2
                ? Map.of("fields", Map.of("knowledgeId", List.of("card.test-2", "card.test-1"), "version", List.of(1)))
                : hit("card.test-2", 1);
        assertThrows(IOException.class, () -> search.faceted(query, null, "test", Map.of()));
        assertEquals(1, checked.size());
    }

    @Test
    void compactFacetTailAllowsOnlyAnOrderedSubsetOfExactHits() throws Exception {
        hits = 3;
        var query = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "订单", "", "fixture", "reader");
        var first = new PublishedKnowledgeSearch.ExactRef("reference", "card.test-1", 1);
        var second = new PublishedKnowledgeSearch.ExactRef("reference", "card.test-2", 1);
        var wrongVersion = new PublishedKnowledgeSearch.ExactRef("reference", "card.test-2", 2);

        membership = input -> facetReceipt(List.of(first, second), 8, 0);
        assertEquals(List.of(first, second), search.faceted(query, null, "test", Map.of()).items().stream()
                .map(PublishedKnowledgeSearch.Item::ref).toList());
        for (var invalid : List.of(List.of(second, first), List.of(first, wrongVersion), List.of(first, first))) {
            membership = input -> facetReceipt(invalid, 8, 0);
            assertThrows(IOException.class, () -> search.faceted(query, null, "test", Map.of()));
        }
    }

    @Test
    void compactFacetRejectsAnUnexpectedPageAndCanReadTheLegacyShape() throws Exception {
        var query = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "", "", "fixture", "reader");
        var first = new PublishedKnowledgeSearch.ExactRef("reference", "card.fixture-a", 1);
        var second = new PublishedKnowledgeSearch.ExactRef("reference", "card.fixture-b", 1);
        membership = input -> Map.of("sequence", HISTORICAL, "policyEpoch", 8, "order", List.of(first),
                "facets", List.of(), "items", List.of(facetItem(second)));
        assertThrows(IOException.class, () -> search.faceted(query, null, "test", Map.of()));

        membership = input -> Map.of("sequence", HISTORICAL, "policyEpoch", 8, "facets", List.of(), "items", List.of(facetItem(first)));
        assertEquals(first, search.faceted(query, null, "test", Map.of()).items().getFirst().ref());
    }

    @Test
    void acceptsOnlyTheAuthorizedStructuredPrefixBeforeLexicalCandidates() throws Exception {
        hits = 2;
        var query = new PublishedKnowledgeSearch.PageQuery(HISTORICAL, "ＡＰＳ的模块组成", "", "fixture", "reader");
        var packMember = new PublishedKnowledgeSearch.ExactRef("reference", "card.pack-member", 1);
        var lexical = new PublishedKnowledgeSearch.ExactRef("reference", "card.test-1", 1);
        var order = List.of(packMember, lexical);
        membership = input -> Map.of("sequence", HISTORICAL, "policyEpoch", 8, "order", order,
                "promoted", List.of(packMember), "facets", List.of(), "items", order.stream().map(PublishedKnowledgeSearchTest::facetItem).toList());
        assertEquals(order, search.faceted(query, null, "test", Map.of()).items().stream()
                .map(PublishedKnowledgeSearch.Item::ref).toList());
        assertEquals(query.text(), checked.getFirst().path("phrase").asString());

        membership = input -> facetReceipt(order, 8, 0);
        assertThrows(IOException.class, () -> search.faceted(query, null, "test", Map.of()));
    }

    @Test
    void assistantShortListCanRecallExactSystemEvidenceEvenWithNoLexicalHits() throws Exception {
        var reference = new PublishedKnowledgeSearch.ExactRef("reference", "card.test-0", 1);
        membership = request -> request.isObject()
                ? Map.of("sequence", HISTORICAL, "policyEpoch", 8, "order", List.of(reference), "promoted", List.of(reference))
                : receipt(HISTORICAL, 8, 0);
        var result = search.search(HISTORICAL, "ＡＰＳ的模块组成", 2, "test");
        assertEquals(List.of("card.test-0@1"), result.references().stream().map(PublishedKnowledgeSearch.Reference::combined).toList());
        assertEquals("ＡＰＳ的模块组成", checked.getFirst().path("phrase").asString());
        assertEquals(0, checked.getFirst().path("references").size());
        assertEquals("card.test-0@1", checked.getLast().path(0).asString());

        membership = request -> request.isObject()
                ? Map.of("sequence", HISTORICAL, "policyEpoch", 8, "order", List.of(reference), "promoted", List.of(reference))
                : receipt(HISTORICAL, 9, 0);
        assertThrows(IOException.class, () -> search.search(HISTORICAL, "ＡＰＳ的模块组成", 2, "test"));
    }

    private static Map<String, ?> facetReceipt(List<PublishedKnowledgeSearch.ExactRef> order, long epoch, int offset) {
        return Map.of("sequence", HISTORICAL, "policyEpoch", epoch, "order", order, "facets", List.of(),
                "items", order.stream().skip(offset).limit(20).map(PublishedKnowledgeSearchTest::facetItem).toList());
    }

    private static PublishedKnowledgeSearch.Item facetItem(PublishedKnowledgeSearch.ExactRef reference) {
        return new PublishedKnowledgeSearch.Item(reference, "RULE", "构拟规则", "本页摘要");
    }

    private static Map<String, ?> receipt(long sequence, long epoch, int... indexes) {
        return Map.of("sequence", sequence, "policyEpoch", epoch, "members", IntStream.of(indexes)
                .mapToObj(index -> Map.of("sequence", sequence, "knowledgeId", "card.test-" + index, "version", 1)).toList());
    }

    private static Map<String, ?> hit(String knowledgeId, long version) {
        return Map.of("fields", Map.of("knowledgeId", List.of(knowledgeId), "version", List.of(version)));
    }

    private PublishedKnowledgeSearch search(boolean nativeEnabled) {
        return search(nativeEnabled, false, false);
    }

    private PublishedKnowledgeSearch search(boolean nativeEnabled, boolean coverage, boolean normalizedCoverage) {
        return search(nativeEnabled, coverage, normalizedCoverage, false);
    }

    private PublishedKnowledgeSearch search(boolean nativeEnabled, boolean coverage, boolean normalizedCoverage,
                                            boolean focusedLexical) {
        return search(nativeEnabled, coverage, normalizedCoverage, focusedLexical, false);
    }

    private PublishedKnowledgeSearch search(boolean nativeEnabled, boolean coverage, boolean normalizedCoverage,
                                            boolean focusedLexical, boolean distinctWordCoverage) {
        return search(nativeEnabled, coverage, normalizedCoverage, focusedLexical, distinctWordCoverage, false);
    }

    private PublishedKnowledgeSearch search(boolean nativeEnabled, boolean coverage, boolean normalizedCoverage,
                                            boolean focusedLexical, boolean distinctWordCoverage, boolean focusTermDeduplication) {
        return search(nativeEnabled, coverage, normalizedCoverage, focusedLexical, distinctWordCoverage, focusTermDeduplication, false);
    }

    private PublishedKnowledgeSearch search(boolean nativeEnabled, boolean coverage, boolean normalizedCoverage,
                                            boolean focusedLexical, boolean distinctWordCoverage, boolean focusTermDeduplication,
                                            boolean focusOpeningCoverage) {
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new PublishedKnowledgeSearch(json, origin, DELTA, "test", origin, BASELINE, "", coverage, normalizedCoverage,
                focusedLexical, focusTermDeduplication, focusOpeningCoverage, distinctWordCoverage, true,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), nativeEnabled, java.util.Optional.empty());
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = json.readTree(exchange.getRequestBody());
            Map<String, ?> response;
            if (exchange.getRequestURI().getPath().contains("/_doc/")) {
                markerReads.incrementAndGet();
                if (nativeMarker == null) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                response = Map.of("_source", Map.of("sequence", NATIVE, "state", nativeMarker, "inputSha256", "a".repeat(64)));
            } else if (exchange.getRequestURI().getPath().endsWith("/_search")) {
                queries.add(request);
                int size = request.path("size").asInt();
                var result = IntStream.range(0, Math.min(hits, size)).mapToObj(indexedHit).toList();
                response = Map.of("timed_out", false, "hits", Map.of("hits", result, "total", Map.of("value", hits, "relation", "eq")));
            } else {
                var input = exchange.getRequestURI().getPath().endsWith("/search-facets") ? request : request.path("references");
                checked.add(input);
                response = membership.apply(input);
            }
            byte[] body = json.writeValueAsBytes(response);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
