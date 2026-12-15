package bizatlas.v2.authority.application;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.ReadMcpCatalog.Ref;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.contracts.SearchFacets;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 宽词续页复用同一不可变签名顺序，但每页仍要重读摘要并通过当前策略复核。 */
class ReadSearchFacetsTest {
    private static final IdentitySubject READER = new IdentitySubject("fixture", "reader");
    private static final List<ExactKnowledge> RANKED = LongStream.rangeClosed(1, McpSearchCandidates.MAX_REFERENCES)
            .mapToObj(id -> new ExactKnowledge(83, "fixture.card" + id, 2)).toList();
    private long epoch = 1;
    private boolean allowed = true;
    private boolean withdrawBeforeDisclosure;
    private int batches;
    private boolean oversized;
    private List<Long> facetVersions;
    private List<McpSearchCandidateStore.FacetValue> facetRows = List.of();
    private Map<Long, String> types = Map.of();
    private int reads;
    private int expectedSize = SearchFacets.PAGE_SIZE;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @AfterEach
    void closeMeters() {
        meters.close();
    }

    @Test
    void sharesOnlyOrderAcrossPagesAndRechecksPolicyAfterWarmRead() {
        var facets = service();
        var first = page(facets, 0).value();
        var next = page(facets, SearchFacets.PAGE_SIZE).value();
        assertEquals(RANKED.stream().map(item -> new Ref(item.knowledgeId(), item.version())).toList(), first.order());
        assertTrue(first.order() == next.order(), "命中页需复用完整引用顺序");
        assertThrows(UnsupportedOperationException.class, () -> next.order().clear());
        assertEquals(first.order().subList(20, 40), next.items().stream().map(McpSearchCandidates.Item::ref).toList());
        assertEquals(1, batches);
        assertEquals(2, reads);

        allowed = false;
        assertEquals(VerifyMembership.Decision.FORBIDDEN, page(facets, 0).decision());
        assertEquals(2, reads);

        // 命中后若撤回首条，当前读发现修订改变，应按新策略重算且不交付旧摘要。
        allowed = true;
        withdrawBeforeDisclosure = true;
        var retry = page(facets, 0);
        assertEquals(2, retry.policyEpoch());
        assertEquals(first.order().subList(1, RANKED.size()), retry.value().order());
        assertEquals(new Ref("fixture.card2", 2), retry.value().items().getFirst().ref());
        assertEquals(2, batches);
        assertEquals(4, reads);

        var empty = page(facets, RANKED.size() - 1).value();
        assertTrue(empty.items().isEmpty());
        assertEquals(retry.value().order(), empty.order());
        assertEquals(4, reads);

        // 旧版不传偏移量，返回完整有序摘要，不增加签名顺序和提升列表。
        expectedSize = RANKED.size() - 1;
        var full = page(facets, null).value();
        assertNull(full.order());
        assertTrue(full.promoted().isEmpty());
        assertEquals(retry.value().order(), full.items().stream().map(McpSearchCandidates.Item::ref).toList());
        assertEquals(5, reads);
        assertEquals(2, batches);
    }

    @Test
    void intersectsExactVersionsBeforeFacetsAndSeparatesOrderAndFilters() {
        var service = service();
        var subset = new ArrayList<>(RANKED.subList(0, 1024));
        subset.set(0, new ExactKnowledge(83, "fixture.card1", 3));
        var forward = service.select(READER, 83, null, false, subset, Map.of(), 0, null).value();
        assertEquals(1023, forward.order().size());
        assertEquals(LongStream.rangeClosed(2, 1024).boxed().toList(), facetVersions);
        var reverse = service.select(READER, 83, null, false, subset.reversed(), Map.of(), 0, null).value();
        assertEquals(forward.order().reversed(), reverse.order());
        assertEquals(forward.facets(), reverse.facets());
        assertTrue(service.select(READER, 83, null, false, subset.reversed(),
                Map.of(SearchFacets.TYPE, List.of("FUNCTION")), 0, null).value().order().isEmpty());
        assertEquals(3, batches);
    }

    @Test
    void fallsBackToExactBatchesOnOverflowAndSkipsProbeForNarrowQueries() {
        oversized = true;
        var service = service();
        var result = page(service, 0).value();
        assertEquals(RANKED.size(), result.order().size());
        assertEquals(new Ref("fixture.card4096", 2), result.order().getLast());
        assertEquals(17, batches);
        service.select(READER, 83, null, false, RANKED.subList(0, 256), Map.of(), 0, null);
        assertEquals(18, batches);
    }

    @Test
    void facetCountsDeduplicateTermsAndKeepStableLabelsAndFilterSemantics() {
        facetRows = List.of(
                new McpSearchCandidateStore.FacetValue(1, SearchFacets.SOURCE, "z", "Z2"),
                new McpSearchCandidateStore.FacetValue(1, SearchFacets.SOURCE, "a", "Beta"),
                new McpSearchCandidateStore.FacetValue(1, SearchFacets.SOURCE, "a", "Alpha"),
                new McpSearchCandidateStore.FacetValue(1, "role", "reviewer", "复核"),
                new McpSearchCandidateStore.FacetValue(2, SearchFacets.SOURCE, "a", "A"),
                new McpSearchCandidateStore.FacetValue(2, "role", "reviewer", "复核"),
                new McpSearchCandidateStore.FacetValue(3, SearchFacets.SOURCE, "z", "Z3"),
                new McpSearchCandidateStore.FacetValue(3, "role", "editor", "编辑"));
        var service = service();
        var refs = RANKED.subList(0, 3);
        expectedSize = 3;
        var all = service.select(READER, 83, null, false, refs, Map.of(), 0, null).value();
        var source = all.facets().stream().filter(facet -> facet.dimension().equals(SearchFacets.SOURCE)).findFirst().orElseThrow();
        assertEquals(List.of(new SearchFacets.Bucket("a", "A", 2), new SearchFacets.Bucket("z", "Z2", 2)), source.buckets());
        expectedSize = 1;
        var filtered = service.select(READER, 83, null, false, refs,
                Map.of(SearchFacets.SOURCE, List.of("missing", "z"), "role", List.of("reviewer")), 0, null).value();
        assertEquals(List.of(new Ref("fixture.card1", 2)), filtered.order());
        assertEquals(List.of(new SearchFacets.Bucket("a", "Alpha", 1), new SearchFacets.Bucket("z", "Z2", 1)), filtered.facets().stream()
                .filter(facet -> facet.dimension().equals(SearchFacets.SOURCE)).findFirst().orElseThrow().buckets());
    }

    @Test
    void typeFilterOnlyReadsFacetRowsForEligibleVersionsInRankedOrder() {
        types = Map.of(1L, "FUNCTION", 3L, "FUNCTION");
        facetRows = List.of(
                new McpSearchCandidateStore.FacetValue(1, "role", "editor", "编辑"),
                new McpSearchCandidateStore.FacetValue(3, "role", "operator", "操作"));
        expectedSize = 1;
        var service = service();
        var refs = RANKED.subList(0, 3).reversed();
        var selection = service.select(READER, 83, null, false, refs,
                Map.of(SearchFacets.TYPE, List.of("FUNCTION", "CASE"), "role", List.of("operator")), 0, null).value();
        assertEquals(List.of(3L, 1L), facetVersions);
        assertEquals(List.of(new Ref("fixture.card3", 2)), selection.order());
        assertEquals(List.of(new SearchFacets.Bucket("FUNCTION", "FUNCTION", 1)), selection.facets().stream()
                .filter(facet -> facet.dimension().equals(SearchFacets.TYPE)).findFirst().orElseThrow().buckets());

        facetVersions = null;
        assertTrue(service.select(READER, 83, null, false, refs,
                Map.of(SearchFacets.TYPE, List.of("CASE")), 0, null).value().order().isEmpty());
        assertNull(facetVersions);
    }

    @Test
    void eligibleVersionsStillEnforceFacetRowLimit() {
        types = Map.of(1L, "FUNCTION");
        facetRows = LongStream.rangeClosed(1, 16_385)
                .mapToObj(row -> new McpSearchCandidateStore.FacetValue(1, "role", "fixture.role" + row, "角色"))
                .toList();
        var service = service();
        assertThrows(BusinessException.class, () -> service.select(READER, 83, null, false, RANKED.subList(0, 3),
                Map.of(SearchFacets.TYPE, List.of("FUNCTION")), 0, null));
        assertEquals(List.of(1L), facetVersions);
        assertEquals(0, reads);
    }

    @Test
    void evictedWideResultStillRequiresSameKeyAuthorizationAndEpoch() throws Exception {
        var service = service();
        var subset = RANKED.subList(0, 2400);
        var first = service.select(READER, 83, null, false, subset, Map.of(), 0, null).value();
        evictMain(service);
        allowed = false;
        assertEquals(VerifyMembership.Decision.FORBIDDEN, service.select(READER, 83, null, false, subset, Map.of(), 20, null).decision());
        allowed = true;
        assertEquals(first.order(), service.select(READER, 83, null, false, subset, Map.of(), 20, null).value().order());
        assertEquals(1, batches);
        assertEquals(1, meters.get("bizatlas.authority.search.facets.recent.hits").counter().count());
        epoch++;
        assertEquals(subset.size() - 1, service.select(READER, 83, null, false, subset, Map.of(), 0, null).value().order().size());
        assertEquals(2, batches);
    }

    @Test
    void concurrentReadersShareLoadButAuthorizeAndReadEachPageIndependently() throws Exception {
        var service = service();
        var subset = RANKED.subList(0, 2400);
        var start = new CyclicBarrier(5);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<VerifyMembership.Read<ReadSearchFacets.Selection>>>();
            for (int i = 0; i < 5; i++) {
                int offset = i * SearchFacets.PAGE_SIZE;
                var caller = new IdentitySubject("fixture", i == 4 ? "denied" : "reader" + i);
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return service.select(caller, 83, null, false, subset, Map.of(), offset, null);
                }));
            }
            for (int i = 0; i < 4; i++) {
                var result = futures.get(i).get(5, TimeUnit.SECONDS);
                assertEquals("fixture.card" + (i * SearchFacets.PAGE_SIZE + 1), result.value().items().getFirst().ref().id());
            }
            assertEquals(VerifyMembership.Decision.FORBIDDEN, futures.getLast().get(5, TimeUnit.SECONDS).decision());
            assertEquals(1, meters.get("bizatlas.authority.search.facets").tag("phase", "membership").timer().count());
            assertEquals(4, reads);
        }
    }

    @Test
    void oversizedEntryDoesNotDisplaceBoundedRecentResult() throws Exception {
        var service = service();
        var subset = RANKED.subList(0, 2400);
        var first = service.select(READER, 83, null, false, subset, Map.of(), 0, null).value();
        page(service, 0);
        evictMain(service);
        assertEquals(first.order(), service.select(READER, 83, null, false, subset, Map.of(), 20, null).value().order());
        assertEquals(2, batches);
        var stored = meters.get("bizatlas.authority.search.facets.recent.weight").tag("admission", "stored").summary();
        var oversizedWeight = meters.get("bizatlas.authority.search.facets.recent.weight").tag("admission", "oversized").summary();
        assertEquals(1, stored.count());
        assertEquals(4803, stored.max());
        assertEquals(1, oversizedWeight.count());
        assertEquals(8195, oversizedWeight.max());
        page(service, 0);
        assertEquals(3, batches);
    }

    private static void evictMain(ReadSearchFacets service) throws Exception {
        // 确定性模拟主缓存未准入，不依赖 Caffeine 维护线程的调度。
        var field = ReadSearchFacets.class.getDeclaredField("selections");
        field.setAccessible(true);
        ((com.github.benmanes.caffeine.cache.Cache<?, ?>) field.get(service)).invalidateAll();
    }

    private ReadSearchFacets service() {
        var membership = membership();
        var policy = new VerifyMembership(membership, transactions());
        var store = new Store();
        var search = new McpSearchCandidates(policy, membership, null, store);
        return new ReadSearchFacets(policy, search, store, null, meters);
    }

    private VerifyMembership.Read<ReadSearchFacets.Selection> page(ReadSearchFacets facets, Integer offset) {
        return facets.select(READER, 83, null, false, RANKED, Map.of(), offset, null);
    }

    private MembershipRepository membership() {
        return (MembershipRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{MembershipRepository.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "snapshotEpoch" -> epoch;
                    case "currentEpoch" -> {
                        if (withdrawBeforeDisclosure) {
                            epoch++;
                            withdrawBeforeDisclosure = false;
                        }
                        yield epoch;
                    }
                    case "mayReadReference" -> allowed && !new IdentitySubject("fixture", "denied").equals(args[0]);
                    case "hasRelease" -> true;
                    default -> throw new AssertionError(method.getName());
                });
    }

    private PlatformTransactionManager transactions() {
        return (PlatformTransactionManager) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PlatformTransactionManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getTransaction" -> new SimpleTransactionStatus();
                    case "commit", "rollback" -> null;
                    default -> throw new AssertionError(method.getName());
                });
    }

    /** 模拟数据库乱序返回，版本主键与知识版本不同。 */
    private class Store implements McpSearchCandidateStore {
        public List<FacetCard> facetCandidates(long sequence, String topic, List<ExactKnowledge> selected, int limit) {
            batches++;
            if (selected == null) {
                assertEquals(McpSearchCandidates.MAX_REFERENCES + 1, limit);
                selected = new ArrayList<>(RANKED);
                if (oversized) selected.add(new ExactKnowledge(sequence, "fixture.card4097", 2));
            }
            return selected.reversed().stream().filter(ref -> epoch == 1 || !ref.equals(RANKED.getFirst()))
                    .map(ref -> {
                        long id = Long.parseLong(ref.knowledgeId().substring("fixture.card".length()));
                        return new FacetCard(id, ref.knowledgeId(), ref.version(), types.getOrDefault(id, "RULE"));
                    }).toList();
        }

        public synchronized List<Card> summaries(List<Long> versions) {
            reads++;
            assertEquals(expectedSize, versions.size());
            return versions.reversed().stream().map(id -> new Card(id, "fixture.card" + id, 2, "RULE", "标题", "摘要")).toList();
        }

        public List<FacetValue> facetValues(long sequence, List<Long> versions, int limit) {
            facetVersions = List.copyOf(versions);
            return facetRows.stream().filter(row -> versions.contains(row.versionId())).toList();
        }

        public List<Card> verify(long sequence, String topic, List<ExactKnowledge> selected) { throw new AssertionError(); }
    }
}
