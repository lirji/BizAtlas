package bizatlas.v2.authority.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
import io.micrometer.core.instrument.DistributionSummary;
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
    private final DistributionSummary recentStoredWeight;
    private final DistributionSummary recentOversizedWeight;
    private final Timer candidatesTimer;
    private final Timer facetsTimer;
    private final Timer facetValuesTimer;
    private final Timer facetAggregationTimer;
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
        recentStoredWeight = metrics.summary("bizatlas.authority.search.facets.recent.weight", "admission", "stored");
        recentOversizedWeight = metrics.summary("bizatlas.authority.search.facets.recent.weight", "admission", "oversized");
        CaffeineCacheMetrics.monitor(metrics, selections, "authority.search.facets");
        this.candidatesTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "membership");
        this.facetsTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "facets");
        this.facetValuesTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "facet_values");
        this.facetAggregationTimer = metrics.timer("bizatlas.authority.search.facets", "phase", "facet_aggregation");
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
            if (loaded != null && query.ranked().size() >= WIDE_QUERY_SIZE) {
                int size = weight(query, loaded);
                if (size <= RECENT_ROWS) {
                    recent.put(Boolean.TRUE, new Recent(query, loaded));
                    recentStoredWeight.record(size);
                } else {
                    recentOversizedWeight.record(size);
                }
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
            // 知识类型随已授权成员读取。先筛类型，避免为必定不入选的版本查询标签和来源。
            var types = query.filters().get(SearchFacets.TYPE);
            var eligible = types == null ? selected : selected.stream().filter(card -> types.contains(card.type())).toList();
            var facetValues = values(query.sequence(), eligible);
            var matches = facetAggregationTimer.record(() -> matches(eligible, facetValues, query.filters()));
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

    private List<FacetValue> values(long sequence, List<FacetCard> cards) {
        if (cards.isEmpty()) return List.of();
        // 已授权的版本数及返回行数均有上限。同一条语句计算分面，减少连接往返与重复来源扫描。
        var versions = cards.stream().map(FacetCard::versionId).toList();
        var rows = facetValuesTimer.record(() -> store.facetValues(sequence, versions, MAX_FACET_ROWS + 1));
        if (rows.size() > MAX_FACET_ROWS) throw limit();
        return rows;
    }

    private Filtered matches(List<FacetCard> cards, List<FacetValue> rows, Map<String, List<String>> filters) {
        // 一次把数据库行按版本归并，去重后直接用于筛选和计数，避免每张卡再构造行列表和分组收集器。
        var byVersion = new HashMap<Long, Map<String, Map<String, String>>>();
        for (var row : rows) {
            byVersion.computeIfAbsent(row.versionId(), ignored -> new HashMap<>())
                    .computeIfAbsent(row.dimension(), ignored -> new HashMap<>())
                    .merge(row.code(), row.label(), ReadSearchFacets::firstLabel);
        }
        var items = new ArrayList<FacetCard>();
        var counts = new HashMap<String, Map<String, BucketCount>>();
        var evidence = Map.of(SearchFacets.UNASSESSED, SearchFacets.UNASSESSED);
        for (var card : cards) {
            var stored = byVersion.remove(card.versionId());
            var values = stored == null ? new HashMap<String, Map<String, String>>() : stored;
            values.put(SearchFacets.TYPE, Map.of(card.type(), card.type()));
            values.put(SearchFacets.EVIDENCE, evidence);
            // 同维取并集，跨维取交集。只给最终选集计数，每条知识在同一桶中只计一次。
            if (filters.entrySet().stream().anyMatch(filter -> filter.getValue().stream()
                    .noneMatch(values.getOrDefault(filter.getKey(), Map.of())::containsKey))) continue;
            items.add(card);
            values.forEach((dimension, terms) -> {
                var dimensionCounts = counts.computeIfAbsent(dimension, ignored -> new HashMap<>());
                terms.forEach((code, label) -> dimensionCounts.computeIfAbsent(code, ignored -> new BucketCount(label)).add(label));
            });
        }
        // 只在交付时按 code 排序，并为每个桶构造一次响应对象。
        var facets = SearchFacets.DIMENSIONS.stream().filter(counts::containsKey)
                .map(dimension -> new Facet(dimension, new TreeMap<>(counts.get(dimension)).entrySet().stream()
                        .map(entry -> entry.getValue().bucket(entry.getKey())).toList())).toList();
        return new Filtered(items, facets);
    }

    private static List<FacetCard> order(List<FacetCard> items, List<ExactKnowledge> ranked) {
        // 当前发行对每个稳定标识只有一个成员，按标识探测后仍须校验精确版本。
        var byId = HashMap.<String, FacetCard>newHashMap(items.size());
        items.forEach(card -> byId.put(card.id(), card));
        var ordered = new ArrayList<FacetCard>(Math.min(ranked.size(), items.size()));
        for (var reference : ranked) {
            var card = byId.get(reference.knowledgeId());
            if (card != null && card.version() == reference.version()) ordered.add(card);
        }
        return ordered;
    }

    private static Ref ref(FacetCard card) { return new Ref(card.id(), card.version()); }

    private static String firstLabel(String a, String b) { return a.compareTo(b) < 0 ? a : b; }
    private static BusinessException limit() { return new BusinessException(SearchFacetErrorCode.LIMIT); }

    public record Selection(List<McpSearchCandidates.Item> items, List<Facet> facets, List<Ref> order, List<Ref> promoted) {}
    private record Filtered(List<FacetCard> items, List<Facet> facets) {}
    /** 重算期间合并桶计数，标签沿用同一 code 的字典序最小值。 */
    private static final class BucketCount {
        private String label;
        private int count;

        private BucketCount(String label) { this.label = label; }

        private void add(String nextLabel) {
            label = firstLabel(label, nextLabel);
            count++;
        }

        private Bucket bucket(String code) { return new Bucket(code, label, count); }
    }
    /** 主键数组仅供本服务按页读取，不传给存储层或披露给调用方。 */
    private record Matches(List<Ref> order, long[] versionIds, List<Facet> facets, List<Ref> promoted) {}
    private record Recent(FacetQuery key, Matches matches) {}
    private record FacetQuery(long epoch, long sequence, String topic, boolean browse, List<ExactKnowledge> ranked,
                              Map<String, List<String>> filters, String phrase) {}
}
