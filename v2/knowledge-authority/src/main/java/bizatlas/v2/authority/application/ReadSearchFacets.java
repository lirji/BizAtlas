package bizatlas.v2.authority.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.McpSearchCandidateStore.Card;
import bizatlas.v2.authority.application.McpSearchCandidateStore.FacetCard;
import bizatlas.v2.authority.application.McpSearchCandidateStore.FacetValue;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.SearchFacetErrorCode;
import bizatlas.v2.authority.application.ReadMcpCatalog.Ref;
import bizatlas.v2.contracts.SearchFacets;
import bizatlas.v2.contracts.SearchFacets.Bucket;
import bizatlas.v2.contracts.SearchFacets.Facet;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import org.springframework.stereotype.Service;

/** 仅从当前可披露的精确知识计算分面、总数和选集，所有读取共享同一权威修订。 */
@Service
public class ReadSearchFacets {
    private static final int MAX_FACET_ROWS = 16_384;
    private static final int MEMBERSHIP_BATCH_SIZE = 256;
    /** 候选达到四个精确批次时，优先在同一授权事务中求有界清单交集。 */
    private static final int WIDE_QUERY_SIZE = MEMBERSHIP_BATCH_SIZE * 4;
    /** 权重含输入和输出引用，防止少量大查询占满服务内存。 */
    private static final int MAX_CACHED_ROWS = 48_000;
    /** 最近一次宽词加载最多占总预算的八分之一。更大的结果仅走主缓存，避免挤占多个热点。 */
    private static final int RECENT_ROWS = MAX_CACHED_ROWS / 8;
    private static final Duration CACHE_TTL = Duration.ofSeconds(30);
    private final VerifyMembership policy;
    private final McpSearchCandidates search;
    private final McpSearchCandidateStore store;
    private final StructuredSearchCandidates structured;
    private final Cache<FacetQuery, Matches> selections;
    private final Cache<Boolean, Recent> recent = Caffeine.newBuilder().expireAfterWrite(CACHE_TTL).maximumSize(1).build();
    private final Counter recentHits;
    private final Timer candidatesTimer;
    private final Timer facetsTimer;
    private final Timer summariesTimer;

    ReadSearchFacets(VerifyMembership policy, McpSearchCandidates search, McpSearchCandidateStore store,
                     StructuredSearchCandidates structured, MeterRegistry metrics) {
        this.policy = policy;
        this.search = search;
        this.store = store;
        this.structured = structured;
        selections = Caffeine.newBuilder().expireAfterWrite(CACHE_TTL).maximumWeight(MAX_CACHED_ROWS - RECENT_ROWS)
                .weigher(ReadSearchFacets::weight).recordStats().build();
        recentHits = metrics.counter("bizatlas.authority.search.facets.recent.hits");
        CaffeineCacheMetrics.monitor(metrics, selections, "authority.search.facets");
        this.candidatesTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "membership");
        this.facetsTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "facets");
        this.summariesTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "summaries");
    }

    /** 非空关键词由 Search 提供有序候选。空关键词从精确清单枚举，避免纳入其他发行。 */
    public VerifyMembership.Read<Selection> select(IdentitySubject subject, long sequence, String topic, boolean browse,
            List<ExactKnowledge> ranked, Map<String, List<String>> filters, Integer offset, String phrase) {
        return policy.protect(subject, epoch -> {
            // 参考空间的披露是整空间许可。每次先核身份再命中，来源撤销、版本撤回与许可变动必须推进策略修订。
            var key = new FacetQuery(epoch, sequence, topic, browse, List.copyOf(ranked), Map.copyOf(filters), phrase);
            var matches = selection(key);
            if (matches == null) return null;
            var ordered = matches.order();
            if (offset == null) return new Selection(summaries(matches.versionIds(), 0, ordered.size()), matches.facets(), null, List.of());
            // 完整引用供 Search 绑定续页签名，仅装载已通过筛选的当前页摘要。
            int start = Math.min(offset, ordered.size());
            int end = Math.min(start + SearchFacets.PAGE_SIZE, ordered.size());
            return new Selection(summaries(matches.versionIds(), start, end), matches.facets(), ordered, matches.promoted());
        });
    }

    private static int weight(FacetQuery key, Matches match) {
        return 1 + key.ranked().size() + match.order().size()
                + match.facets().stream().mapToInt(facet -> facet.buckets().size()).sum();
    }

    /** 热点缓存保留原有并发合并和命中统计。备用位置只在冷载时写，命中不续期也不回填。 */
    private Matches selection(FacetQuery key) {
        if (key.ranked().size() >= WIDE_QUERY_SIZE) {
            var last = recent.getIfPresent(Boolean.TRUE);
            if (last != null && last.key().equals(key)) {
                var hot = selections.getIfPresent(key);
                if (hot != null) return hot;
                recentHits.increment();
                return last.matches();
            }
        }
        return selections.get(key, query -> {
            var loaded = load(query);
            if (loaded != null && query.ranked().size() >= WIDE_QUERY_SIZE && weight(query, loaded) <= RECENT_ROWS) {
                recent.put(Boolean.TRUE, new Recent(query, loaded));
            }
            return loaded;
        });
    }

    private Matches load(FacetQuery query) {
        if (!search.hasSelection(query.sequence(), query.topic())) return null;
        var supplemental = query.phrase() == null || query.ranked().size() > McpSearchCandidates.MAX_REFERENCES - SearchFacets.STRUCTURED_LIMIT
                ? List.<ExactKnowledge>of()
                : structured.find(query.sequence(), query.epoch(), query.topic(), query.phrase());
        var merged = new LinkedHashSet<>(supplemental);
        merged.addAll(query.ranked());
        var ranked = List.copyOf(merged);
        var cards = candidatesTimer.record(() -> candidates(query, ranked));
        if (cards.size() > McpSearchCandidates.MAX_REFERENCES) throw limit();
        return facetsTimer.record(() -> {
            // 按候选精确版本求交并恢复原排序，再查分面，避免清单中未召回的卡片进入桶和总数。
            var selected = ranked.isEmpty() ? cards : order(cards, ranked);
            var matches = matches(selected, values(query.sequence(), selected), query.filters());
            var ordered = matches.items();
            // 只在冷载时构造完整签名顺序。保留同序的原始主键数组，避免常驻整组卡片或装箱主键。
            var references = ordered.stream().map(ReadSearchFacets::ref).toList();
            var versionIds = ordered.stream().mapToLong(FacetCard::versionId).toArray();
            var exactSupplement = supplemental.stream().map(ref -> new Ref(ref.knowledgeId(), ref.version())).collect(Collectors.toSet());
            var promoted = references.stream().limit(supplemental.size()).filter(exactSupplement::contains).toList();
            return new Matches(references, versionIds, matches.facets(), promoted);
        });
    }

    private List<FacetCard> candidates(FacetQuery query, List<ExactKnowledge> ranked) {
        int limit = McpSearchCandidates.MAX_REFERENCES + 1;
        if (query.browse()) return store.facetCandidates(query.sequence(), query.topic(), null, limit);
        if (ranked.size() >= WIDE_QUERY_SIZE) {
            // 沿用浏览的发行、专题和撤回谓词。多取一条探测截断，超界时不能据此排除其余候选。
            var visible = store.facetCandidates(query.sequence(), query.topic(), null, limit);
            if (visible.size() < limit) return visible;
        }
        var cards = new ArrayList<FacetCard>(ranked.size());
        for (int start = 0; start < ranked.size(); start += MEMBERSHIP_BATCH_SIZE) {
            var batch = ranked.subList(start, Math.min(start + MEMBERSHIP_BATCH_SIZE, ranked.size()));
            cards.addAll(store.facetCandidates(query.sequence(), query.topic(), batch, limit));
        }
        return cards;
    }

    private List<McpSearchCandidates.Item> summaries(long[] versionIds, int start, int end) {
        if (start == end) return List.of();
        return summariesTimer.record(() -> {
            var page = Arrays.stream(versionIds, start, end).boxed().toList();
            var rows = store.summaries(page);
            var byVersion = rows.stream().collect(Collectors.toMap(Card::versionId, Function.identity()));
            return page.stream().map(byVersion::get).map(McpSearchCandidates::item).toList();
        });
    }

    private Map<Long, List<FacetValue>> values(long sequence, List<FacetCard> cards) {
        var byVersion = new HashMap<Long, List<FacetValue>>();
        if (cards.isEmpty()) return byVersion;
        // 已授权的版本数及返回行数均有上限。同一条语句计算分面，减少连接往返与重复来源扫描。
        var rows = store.facetValues(sequence, cards.stream().map(FacetCard::versionId).toList(), MAX_FACET_ROWS + 1);
        if (rows.size() > MAX_FACET_ROWS) throw limit();
        for (var row : rows) byVersion.computeIfAbsent(row.versionId(), ignored -> new ArrayList<>()).add(row);
        return byVersion;
    }

    private Filtered matches(List<FacetCard> cards, Map<Long, List<FacetValue>> byVersion, Map<String, List<String>> filters) {
        var items = new ArrayList<FacetCard>();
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
        return new Filtered(items, facets);
    }

    private static List<FacetCard> order(List<FacetCard> items, List<ExactKnowledge> ranked) {
        var byReference = new HashMap<Ref, FacetCard>();
        items.forEach(card -> byReference.put(ref(card), card));
        return ranked.stream().map(ref -> byReference.get(new Ref(ref.knowledgeId(), ref.version())))
                .filter(Objects::nonNull).toList();
    }

    private static Ref ref(FacetCard card) { return new Ref(card.id(), card.version()); }

    private static Map<String, Map<String, String>> facets(FacetCard card, List<FacetValue> rows) {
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

    public record Selection(List<McpSearchCandidates.Item> items, List<Facet> facets, List<Ref> order, List<Ref> promoted) {}
    private record Filtered(List<FacetCard> items, List<Facet> facets) {}
    /** 主键数组仅供本服务按页读取，不传给存储层或披露给调用方。 */
    private record Matches(List<Ref> order, long[] versionIds, List<Facet> facets, List<Ref> promoted) {}
    private record Recent(FacetQuery key, Matches matches) {}
    private record FacetQuery(long epoch, long sequence, String topic, boolean browse, List<ExactKnowledge> ranked,
                              Map<String, List<String>> filters, String phrase) {}
}
