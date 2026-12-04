package bizatlas.v2.authority.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.McpSearchCandidateStore.Card;
import bizatlas.v2.authority.application.McpSearchCandidateStore.FacetValue;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.SearchFacetErrorCode;
import bizatlas.v2.authority.application.ReadMcpCatalog.Ref;
import bizatlas.v2.contracts.SearchFacets;
import bizatlas.v2.contracts.SearchFacets.Bucket;
import bizatlas.v2.contracts.SearchFacets.Facet;
import org.springframework.stereotype.Service;

/** 仅从当前可披露的精确知识计算分面、总数和选集，所有读取共享同一权威修订。 */
@Service
public class ReadSearchFacets {
    private static final int MAX_FACET_ROWS = 16_384;
    private final VerifyMembership policy;
    private final McpSearchCandidates search;
    private final McpSearchCandidateStore store;

    ReadSearchFacets(VerifyMembership policy, McpSearchCandidates search, McpSearchCandidateStore store) {
        this.policy = policy;
        this.search = search;
        this.store = store;
    }

    /** 非空关键词由 Search 提供有序候选。空关键词从精确清单枚举，避免纳入其他发行。 */
    public VerifyMembership.Read<Selection> select(IdentitySubject subject, long sequence, String topic, boolean browse,
            List<ExactKnowledge> ranked, Map<String, List<String>> filters, Integer offset) {
        return policy.protect(subject, () -> {
            if (!search.hasSelection(sequence, topic)) return null;
            var cards = browse ? store.browse(sequence, topic, McpSearchCandidates.MAX_REFERENCES + 1)
                    : search.exact(sequence, topic, ranked);
            if (cards.size() > McpSearchCandidates.MAX_REFERENCES) throw limit();
            return matches(cards, values(sequence, cards), filters, ranked, offset);
        });
    }

    private Map<Long, List<FacetValue>> values(long sequence, List<Card> cards) {
        var byVersion = new HashMap<Long, List<FacetValue>>();
        if (cards.isEmpty()) return byVersion;
        // 已授权的版本数及返回行数均有上限。同一条语句计算分面，减少连接往返与重复来源扫描。
        var rows = store.facetValues(sequence, cards.stream().map(Card::versionId).toList(), MAX_FACET_ROWS + 1);
        if (rows.size() > MAX_FACET_ROWS) throw limit();
        for (var row : rows) byVersion.computeIfAbsent(row.versionId(), ignored -> new ArrayList<>()).add(row);
        return byVersion;
    }

    private Selection matches(List<Card> cards, Map<Long, List<FacetValue>> byVersion, Map<String, List<String>> filters,
                              List<ExactKnowledge> ranked, Integer offset) {
        var items = new ArrayList<Card>();
        var counts = new HashMap<String, Map<String, Bucket>>();
        for (var card : cards) {
            var values = facets(card, byVersion.getOrDefault(card.versionId(), List.of()));
            // 同维取并集，跨维取交集。只给最终选集计数，每条知识在同一桶中只计一次。
            if (filters.entrySet().stream().anyMatch(filter -> filter.getValue().stream()
                    .noneMatch(values.getOrDefault(filter.getKey(), Map.of())::containsKey))) continue;
            items.add(card);
            values.forEach((dimension, terms) -> {
                var dimensionCounts = counts.computeIfAbsent(dimension, ignored -> new TreeMap<>());
                terms.forEach((code, label) -> dimensionCounts.merge(code, new Bucket(code, label, 1), ReadSearchFacets::sum));
            });
        }
        var facets = SearchFacets.DIMENSIONS.stream().filter(counts::containsKey)
                .map(dimension -> new Facet(dimension, List.copyOf(counts.get(dimension).values()))).toList();
        if (offset == null) {
            return new Selection(items.stream().map(McpSearchCandidates::item).toList(), facets, null);
        }
        // 分批 SQL 返回顺序不决定排名。空关键词则沿用清单的稳定顺序。
        var ordered = ranked.isEmpty() ? items : order(items, ranked);
        // 完整引用供 Search 绑定续页签名。每页仅交付本页摘要，避免把已核的整份结果集反复序列化。
        int start = Math.min(offset, ordered.size());
        int end = Math.min(start + SearchFacets.PAGE_SIZE, ordered.size());
        return new Selection(ordered.subList(start, end).stream().map(McpSearchCandidates::item).toList(), facets,
                ordered.stream().map(ReadSearchFacets::ref).toList());
    }

    private static List<Card> order(List<Card> items, List<ExactKnowledge> ranked) {
        var byReference = new HashMap<Ref, Card>();
        items.forEach(card -> byReference.put(ref(card), card));
        return ranked.stream().map(ref -> byReference.get(new Ref(ref.knowledgeId(), ref.version())))
                .filter(Objects::nonNull).toList();
    }

    private static Ref ref(Card card) { return new Ref(card.id(), card.version()); }

    private static Map<String, Map<String, String>> facets(Card card, List<FacetValue> rows) {
        var values = rows.stream().collect(Collectors.groupingBy(FacetValue::dimension,
                Collectors.toMap(FacetValue::code, FacetValue::label, ReadSearchFacets::firstLabel)));
        values.put(SearchFacets.TYPE, Map.of(card.type(), card.type()));
        values.put(SearchFacets.EVIDENCE, Map.of(SearchFacets.UNASSESSED, SearchFacets.UNASSESSED));
        return values;
    }

    private static Bucket sum(Bucket first, Bucket second) {
        return new Bucket(first.code(), firstLabel(first.label(), second.label()), first.count() + second.count());
    }

    private static String firstLabel(String a, String b) { return a.compareTo(b) < 0 ? a : b; }
    private static BusinessException limit() { return new BusinessException(SearchFacetErrorCode.LIMIT); }

    public record Selection(List<McpSearchCandidates.Item> items, List<Facet> facets, List<Ref> order) {}
}
