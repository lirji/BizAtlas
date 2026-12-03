package bizatlas.v2.authority.application;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.SystemPackStore.Body;
import bizatlas.v2.authority.application.SystemPackStore.Card;
import bizatlas.v2.authority.application.SystemPackStore.Claim;
import bizatlas.v2.authority.application.SystemPackStore.Edge;
import bizatlas.v2.authority.application.SystemPackStore.Evidence;
import bizatlas.v2.authority.application.SystemPackStore.Release;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReadingPurpose;
import bizatlas.v2.authority.domain.SystemPackErrorCode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 向研究包交换格式投影经本次授权的字段、说明和精确证据。 */
@Component
final class SystemPackProjection {
    private static final String VARIANT = "VARIANT_OF";
    private static final String REQUIREMENT = "REQUIRES";
    private static final String LEGACY_ORDER_LIST = "ux.order.list@1";
    private static final String GUIDE_GAP = "部分流程步骤的讲解依赖选集之外的知识。扩大授权选集后可下载相应讲解。";
    private static final Map<String, String> SECTION_LABELS = Map.ofEntries(
            Map.entry("outcome", "业务产出"), Map.entry("boundary", "能力边界"), Map.entry("level", "能力层级"),
            Map.entry("task", "页面目标"), Map.entry("navigation", "菜单与导航"), Map.entry("layout", "页面布局"),
            Map.entry("elements", "字段与查询条件"), Map.entry("actions", "操作与反馈"), Map.entry("states", "页面状态"),
            Map.entry("permissions", "操作权限"), Map.entry("trigger", "触发与前提"), Map.entry("steps", "执行步骤"),
            Map.entry("startEnd", "起止条件"), Map.entry("branches", "异常与补偿"), Map.entry("exception", "异常与补偿"),
            Map.entry("formula", "计算口径"), Map.entry("rule", "业务规则"), Map.entry("behavior", "业务行为"),
            Map.entry("goal", "业务目标"), Map.entry("condition", "适用条件"), Map.entry("result", "预期结果"),
            Map.entry("limitedBy", "约束"), Map.entry("definition", "定义"), Map.entry("normal", "正常流程"),
            Map.entry("exceptions", "异常与补偿"), Map.entry("constraints", "约束"), Map.entry("process", "业务流程"),
            Map.entry("purpose", "业务目标"), Map.entry("fallback", "回退策略"));
    private final SystemPackStore store;
    private final ReadPublishedMedia media;
    private final ObjectMapper json;
    private final JsonNode legacyOrderDesign;
    private final JsonNode legacyFlows;

    SystemPackProjection(SystemPackStore store, ReadPublishedMedia media, ObjectMapper json) throws IOException {
        this.store = store;
        this.media = media;
        this.json = json;
        try (var input = new ClassPathResource("contract/verification/订单列表结构化示例.json").getInputStream()) {
            legacyOrderDesign = json.readTree(input);
        }
        try (var input = new ClassPathResource("seed/product-design/map-presentations.json").getInputStream()) {
            legacyFlows = json.readTree(input).path("flows");
        }
    }

    List<Map<String, Object>> relations(String workspace, Map<Long, Card> selected, Map<Long, Map<String, List<String>>> facets,
                                        List<Edge> edges, List<Evidence> evidence, Boolean grants) {
        var sources = evidence.stream().filter(item -> item.relationId() != null)
                .collect(Collectors.groupingBy(Evidence::relationId));
        return edges.stream().map(edge -> {
            var source = selected.get(edge.sourceId());
            var target = selected.get(edge.targetId());
            var conditions = parse(edge.conditions());
            var applicability = SystemPacks.applicability(conditions, source, facets, REQUIREMENT.equals(edge.type()) ? grants : null);
            return row("ref", ref(workspace, edge.id(), edge.version()), "source", ref(workspace, source), "target", ref(workspace, target),
                    "sourceTitle", source.title(), "targetTitle", target.title(), "type", edge.type(), "reason", edge.reason(),
                    "strength", edge.strength(), "applicability", applicability, "conditions", edge.conditions() == null ? null : conditions,
                    "declaredLevel", edge.declaredLevel(), "lifecycle", edge.state(),
                    "evidence", sources.getOrDefault(edge.relationId(), List.of()).stream().map(SystemPackProjection::source).toList());
        }).toList();
    }

    List<Map<String, Object>> members(Release release, SystemPacks.Format format, Object context, Map<Long, Card> selected,
                                       Set<Long> additions, Map<Long, Map<String, List<String>>> facets, List<Edge> edges,
                                       JsonNode design, List<Evidence> evidence, Set<String> gaps) {
        var byKey = selected.values().stream().collect(Collectors.toMap(Card::key, Function.identity()));
        Map<Long, Body> bodies = Map.of();
        Map<Long, List<Claim>> claims = Map.of();
        Map<Long, List<Evidence>> sources = Map.of();
        if (format != SystemPacks.Format.PREVIEW) {
            bodies = store.bodies(release, selected.keySet()).stream().collect(Collectors.toMap(Body::versionId, Function.identity()));
            claims = store.claims(selected.keySet()).stream().collect(Collectors.groupingBy(Claim::versionId));
            sources = evidence.stream().filter(item -> item.versionId() != null).collect(Collectors.groupingBy(Evidence::versionId));
        }
        var variants = edges.stream().filter(edge -> VARIANT.equals(edge.type())).collect(Collectors.groupingBy(Edge::sourceId));
        var resolver = bodyResolver(release.sequence(), bodies, byKey, selected, variants, facets);
        var projected = new LinkedHashMap<Long, Map<String, Object>>();
        for (var card : selected.values()) {
            long vid = card.versionId();
            var reading = design.path("reading").path(card.key());
            var summary = row("ref", ref(release.workspace(), card), "type", card.type(), "title", card.title(), "summary", card.summary(),
                    "channel", ExactKnowledge.CHANNEL, "lifecycle", card.lifecycle(), "evidenceStatus", "UNASSESSED",
                    "classification", row("primaryDomain", card.primaryDomain(), "facets", facets.getOrDefault(vid, Map.of())),
                    "capabilityLevel", card.capabilityLevel(), "readingBrief", reading.path("brief").asText(null));
            var item = row("summary", summary, "includedAsDependency", additions.contains(vid));
            if (format != SystemPacks.Format.PREVIEW) {
                var body = bodies.get(vid);
                if (body == null) throw new BusinessException(SystemPackErrorCode.INCOMPLETE);
                var resolved = resolver.read(exact(release.sequence(), card));
                if (resolved.partial()) throw new BusinessException(SystemPackErrorCode.INCOMPLETE);
                var detail = row("summary", summary, "projectionVersion", 1, "bodySchema", body.bodySchema(),
                        "viewStatus", "COMPLETE", "scope", body.scope(), "representation", "RESOLVED", "release", context,
                        "applicability", SystemPacks.applicability(parse(body.conditions()), card, facets, null),
                        "sections", resolved.fields().entrySet().stream()
                                .map(field -> section(release.workspace(), field.getKey(), field.getValue())).toList(),
                        "claims", claimViews(claims.getOrDefault(vid, List.of()), sources.getOrDefault(vid, List.of())),
                        "references", List.of(), "relations", List.of(), "authoredContent", null,
                        "designExample", designExample(release, card, design, byKey.keySet()), "reading", reading.isObject() ? reading : null,
                        "flowView", flowView(release, card, design, byKey, gaps));
                if (body.authored()) {
                    var authored = media.readSnapshot(release.workspace(), exact(release.sequence(), card), ReadingPurpose.RESEARCH);
                    if (authored == null) throw new BusinessException(SystemPackErrorCode.INCOMPLETE);
                    detail.put("authoredContent", authored);
                }
                item.put("detail", detail);
                item.put("evidence", sources.getOrDefault(vid, List.of()).stream().map(e -> {
                    var result = source(e);
                    result.put("claimKey", e.claimKey());
                    return result;
                }).toList());
            }
            projected.put(vid, item);
        }
        return List.copyOf(projected.values());
    }

    /** 已批量读取正文和边，只向共用解析器提供导出选集中的当前精确成员。 */
    private PublicationBody.Resolver bodyResolver(long sequence, Map<Long, Body> bodies, Map<String, Card> byKey,
                                                   Map<Long, Card> selected, Map<Long, List<Edge>> variants,
                                                   Map<Long, Map<String, List<String>>> facets) {
        return new PublicationBody.Resolver(reference -> {
            var card = byKey.get(reference.knowledgeId() + "@" + reference.version());
            var body = card == null ? null : bodies.get(card.versionId());
            if (body == null) return null;
            var baselines = variants.getOrDefault(card.versionId(), List.of()).stream().map(edge -> {
                var base = selected.get(edge.targetId());
                var condition = SystemPacks.applicability(parse(edge.conditions()), card, facets, null);
                var match = switch (condition) {
                    case MATCH -> PublicationBody.Match.MATCH;
                    case NO_MATCH -> PublicationBody.Match.NO_MATCH;
                    case UNKNOWN -> PublicationBody.Match.UNKNOWN;
                };
                return new PublicationBody.Variant(base == null ? null : exact(sequence, base), match,
                        strings(parse(edge.inheritPaths())), strings(parse(edge.overridePaths())));
            }).toList();
            return new PublicationBody.Snapshot(parse(body.fields()), baselines);
        });
    }

    private static Map<String, Object> section(String workspace, String key, PublicationBody.Field field) {
        var data = field.value();
        return row("key", key, "label", SECTION_LABELS.getOrDefault(key, key), "format", data.isTextual() ? "TEXT" : "STRUCTURED",
                "text", data.isTextual() ? data.asText() : null, "value", data.isTextual() ? null : data,
                "provenance", row("kind", field.kind().code(), "ref", ref(workspace, field.origin()),
                        "path", PublicationBody.BODY_POINTER + key.replace("~", "~0").replace("/", "~1"),
                        "base", field.base() == null ? null : ref(workspace, field.base())));
    }

    private static List<Map<String, Object>> claimViews(List<Claim> claims, List<Evidence> sources) {
        var evidence = sources.stream().filter(item -> item.claimKey() != null)
                .collect(Collectors.groupingBy(Evidence::claimKey));
        return claims.stream().map(claim -> row("key", claim.key(), "kind", claim.kind(), "text", claim.text(),
                "declaredLevel", claim.level(), "effectiveLevel", "UNASSESSED",
                "evidence", evidence.getOrDefault(claim.key(), List.of()).stream()
                        .map(e -> row("sourceKey", e.sourceKey(), "label", e.title(), "locator", e.locator(),
                                "stance", e.stance(), "publicUrl", e.url())).toList())).toList();
    }

    private JsonNode designExample(Release release, Card card, JsonNode design, Set<String> keys) {
        var original = release.reference() && LEGACY_ORDER_LIST.equals(card.key())
                ? legacyOrderDesign : design.path("structured").path(card.key());
        if (!(original instanceof ObjectNode object)) return null;
        var copy = object.deepCopy();
        var refFields = Map.of("references", "", "rules", "ref", "metrics", "metricRef");
        refFields.forEach((key, refField) -> {
            if (!original.path(key).isArray()) return;
            var filtered = copy.putArray(key);
            for (var entry : original.path(key)) {
                String reference = refField.isEmpty() ? entry.asText() : entry.path(refField).asText();
                if (keys.contains(reference)) filtered.add(entry);
            }
        });
        for (var action : copy.path("actions")) {
            if (action instanceof ObjectNode node && !keys.contains(node.path("functionRef").asText())) node.remove("functionRef");
        }
        return copy;
    }

    private JsonNode flowView(Release release, Card card, JsonNode design, Map<String, Card> byKey, Set<String> gaps) {
        var teaching = design.path("teaching");
        var presentation = teaching.path("presentations").path(card.key());
        if (!presentation.isObject() && release.reference()) presentation = legacyFlows.path(card.key());
        if (!(presentation instanceof ObjectNode source)) return null;
        var copy = source.deepCopy();
        var notes = teaching.path("flows").path(card.key());
        int position = 0;
        for (var step : copy.path("steps")) {
            var note = notes.path(position++);
            if (!(step instanceof ObjectNode node)) continue;
            node.remove("guide");
            if (node.has("related")) {
                var related = strings(node.path("related"));
                var filtered = node.putArray("related");
                related.stream().filter(byKey::containsKey).forEach(filtered::add);
            }
            if (note instanceof ObjectNode guide && node.path("label").asText().equals(guide.path("step").asText())) {
                if (!guide.path("links").isEmpty() && guide.path("links").valueStream().allMatch(link -> byKey.containsKey(link.path("ref").asText()))) {
                    var verified = guide.deepCopy();
                    for (var link : verified.path("links")) {
                        if (link instanceof ObjectNode entry) entry.put("title", byKey.get(entry.path("ref").asText()).title());
                    }
                    node.set("guide", verified);
                } else gaps.add(GUIDE_GAP);
            }
        }
        return copy;
    }

    static Map<String, Object> context(Release release) {
        return row("workspace", release.workspace(), "channel", ExactKnowledge.CHANNEL, "sequence", release.sequence(),
                "taxonomyVersion", release.taxonomyVersion(), "selection", "PINNED");
    }

    static Map<String, Object> sourceSummary(Evidence item) {
        return row("sourceKey", item.sourceKey(), "version", item.sourceVersion(), "title", item.title(), "url", item.url());
    }

    private static Map<String, Object> source(Evidence item) {
        var project = sourceSummary(item);
        project.put("locator", item.locator());
        project.put("stance", item.stance());
        return project;
    }

    static Map<String, Object> ref(String workspace, Card card) { return ref(workspace, card.id(), card.version()); }

    private static ExactKnowledge exact(long sequence, Card card) { return new ExactKnowledge(sequence, card.id(), card.version()); }

    private static Map<String, Object> ref(String workspace, ExactKnowledge exact) { return ref(workspace, exact.knowledgeId(), exact.version()); }

    private static Map<String, Object> ref(String workspace, String id, long version) {
        return row("workspace", workspace, "id", id, "version", version);
    }

    JsonNode parse(String raw) { return raw == null ? json.createObjectNode() : json.readTree(raw); }

    static List<String> strings(JsonNode values) {
        if (values.isTextual()) return List.of(values.asText());
        return values.valueStream().map(JsonNode::asText).toList();
    }

    static Map<String, Object> row(Object... pairs) {
        var result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

}
