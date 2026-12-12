package bizatlas.v2.authority.application;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import bizatlas.v2.authority.application.ReadMcpCatalog.Ref;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.contracts.SearchFacets;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
    private int reads;
    private int expectedSize = SearchFacets.PAGE_SIZE;

    @Test
    void sharesOnlyOrderAcrossPagesAndRechecksPolicyAfterWarmRead() {
        var meters = new SimpleMeterRegistry();
        try {
            var membership = membership();
            var policy = new VerifyMembership(membership, transactions());
            var store = new Store();
            var search = new McpSearchCandidates(policy, membership, null, store);
            var facets = new ReadSearchFacets(policy, search, store, null, meters);
            var first = page(facets, 0).value();
            var next = page(facets, SearchFacets.PAGE_SIZE).value();
            assertEquals(RANKED.stream().map(item -> new Ref(item.knowledgeId(), item.version())).toList(), first.order());
            assertTrue(first.order() == next.order(), "命中页需复用完整引用顺序");
            assertThrows(UnsupportedOperationException.class, () -> next.order().clear());
            assertEquals(first.order().subList(20, 40), next.items().stream().map(McpSearchCandidates.Item::ref).toList());
            assertEquals(16, batches);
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
            assertEquals(32, batches);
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
            assertEquals(32, batches);
        } finally {
            meters.close();
        }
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
                    case "mayReadReference" -> allowed;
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
            return selected.reversed().stream().filter(ref -> epoch == 1 || !ref.equals(RANKED.getFirst()))
                    .map(ref -> new FacetCard(Long.parseLong(ref.knowledgeId().substring("fixture.card".length())),
                            ref.knowledgeId(), ref.version(), "RULE")).toList();
        }

        public List<Card> summaries(List<Long> versions) {
            reads++;
            assertEquals(expectedSize, versions.size());
            return versions.reversed().stream().map(id -> new Card(id, "fixture.card" + id, 2, "RULE", "标题", "摘要")).toList();
        }

        public List<FacetValue> facetValues(long sequence, List<Long> versions, int limit) { return List.of(); }

        public List<Card> verify(long sequence, String topic, List<ExactKnowledge> selected) { throw new AssertionError(); }
    }
}
