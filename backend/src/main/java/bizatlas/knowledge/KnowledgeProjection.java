package bizatlas.knowledge;

import java.util.*;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import bizatlas.common.ApiError;
import bizatlas.knowledge.AtlasRead.View;

import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;
import static bizatlas.knowledge.AtlasRead.*;
import static bizatlas.knowledge.KnowledgeIds.ONLINE_PREFIX;

/** 以精确端点和发行关系集合生成可追溯的知识投影。 */
@Component
class KnowledgeProjection {
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("outcome", "业务产出"), Map.entry("boundary", "能力边界"), Map.entry("level", "能力层级"),
            Map.entry("task", "页面目标"), Map.entry("navigation", "菜单与导航"), Map.entry("layout", "页面布局"),
            Map.entry("elements", "字段与查询条件"), Map.entry("actions", "操作与反馈"), Map.entry("states", "页面状态"),
            Map.entry("permissions", "操作权限"), Map.entry("trigger", "触发与前提"), Map.entry("steps", "执行步骤"),
            Map.entry("startEnd", "起止条件"), Map.entry("branches", "异常与补偿"),
            Map.entry("exception", "异常与补偿"), Map.entry("formula", "计算口径"), Map.entry("rule", "业务规则"),
            Map.entry("behavior", "业务行为"), Map.entry("goal", "业务目标"), Map.entry("condition", "适用条件"),
            Map.entry("result", "预期结果"), Map.entry("limitedBy", "约束"), Map.entry("definition", "定义"),
            Map.entry("normal", "正常流程"), Map.entry("exceptions", "异常与补偿"), Map.entry("constraints", "约束"),
            Map.entry("process", "业务流程"), Map.entry("purpose", "业务目标"), Map.entry("fallback", "回退策略"));
    private final AtlasRead reader;
    private final ExploreRead explore;
    KnowledgeProjection(AtlasRead reader, ExploreRead explore) {
        this.reader = reader;
        this.explore = explore;
    }

    enum Applicability {
        MATCH("MATCH"), NO_MATCH("NO_MATCH"), UNKNOWN("UNKNOWN");
        private final String code;
        Applicability(String code) { this.code = code; }
        String code() { return code; }
    }

    record Value(JsonNode data, Ref origin, Ref base, String kind) {}
    record Body(Map<String, Value> fields, boolean partial) {}

    /** 原始字段、覆盖字段和继承字段的来源独立披露，撤回基线时仅返回可读部分。 */
    Map<String, Object> detail(View view, Map<String, Object> card) {
        String mode = Objects.requireNonNullElse(view.request.getParameter("representation"), "RESOLVED");
        if (!Set.of("RAW", "RESOLVED").contains(mode)) throw ApiError.invalid(KnowledgeErrorCode.INVALID_VIEW_MODE);
        return detail(view, card, "RAW".equals(mode), true);
    }

    /** 知识包共用正文及来源投影，关系由选集闭合后统一生成。 */
    Map<String, Object> exportDetail(View view, Map<String, Object> card) {
        return detail(view, card, false, false);
    }

    private Map<String, Object> detail(View view, Map<String, Object> card, boolean raw, boolean related) {
        String mode = raw ? "RAW" : "RESOLVED";
        var body = raw ? new Body(own(view, card), false) : resolve(view, card, new HashSet<>());
        var sections = body.fields().entrySet().stream().map(field -> {
            var v = field.getValue();
            String key = field.getKey();
            return row("key", key, "label", LABELS.getOrDefault(key, key), "format", v.data().isTextual() ? "TEXT" : "STRUCTURED",
                    "text", v.data().isTextual() ? v.data().asText() : null, "value", v.data().isTextual() ? null : v.data(),
                    "provenance", row("kind", v.kind(), "ref", v.origin(), "path", "/body/" + pointer(key), "base", v.base()));
        }).toList();
        var edges = raw || !related ? List.<Map<String, Object>>of() : adjacent(view, card, "BOTH", Set.of(), 1);
        var refs = new LinkedHashSet<Ref>();
        Ref current = view.ref(card);
        String exact = current.id() + "@" + current.version();
        // 解读正文随发行冻结，只投影已经通过读取权限检查的精确知识版本。
        var editorial = raw ? null : view.reading(card);
        var flow = !raw && "FLOW".equals(card.get("type")) ? explore.flowPresentation(view, exact, true) : null;
        edges.forEach(e -> refs.add(current.equals(e.get("source")) ? (Ref) e.get("target") : (Ref) e.get("source")));
        return row("summary", view.summary(card), "projectionVersion", 1, "bodySchema", card.get("bodySchema"),
                "viewStatus", body.partial() ? "INCOMPLETE" : "COMPLETE", "scope", card.get("scope"),
                "applicability", applicability(reader.node(card.get("conditions")), profile(view, card)).code(),
                "release", view.context, "representation", mode, "sections", sections, "claims", view.claims(card), "references", refs,
                "relations", edges, "authoredContent", authored(view, card), "designExample", raw ? null : designFor(view, card), "reading", editorial == null || editorial.isMissingNode() ? null : editorial, "flowView", flow);
    }

    /** 使用端与知识包读取已发行的编辑快照。来源撤回后，精确基线链接随之隐藏。 */
    private Map<String, Object> authored(View view, Map<String, Object> card) {
        if (!string(card, "id").startsWith(ONLINE_PREFIX)) return null;
        long vid = number(card, "vid");
        var payload = view.publishedPayload(vid);
        if (payload == null) return null;
        return row("blocks", reader.node(payload).path("blocks"), "images", view.publishedIllustrations(vid),
                "base", view.publishedOrigin(vid));
    }

    private JsonNode designFor(View view, Map<String, Object> card) {
        var input = view.designSample(card);
        if (!input.isObject()) return null;
        var accessible = (tools.jackson.databind.node.ObjectNode) input.deepCopy();
        // 样例标题仍可阅读，只有当前权限允许的精确指标、规则和功能引用可以打开。
        for (var field : Map.of("references", "", "rules", "ref", "metrics", "metricRef").entrySet()) {
            String key = field.getKey();
            if (!accessible.path(key).isArray()) continue;
            var values = accessible.putArray(key);
            for (var node : input.path(key)) {
                String target = field.getValue().isEmpty() ? node.asText() : textField(node, field.getValue());
                if (target != null && view.byExactRef(target) != null) values.add(node);
            }
        }
        for (var action : accessible.path("actions")) {
            String target = textField(action, "functionRef");
            if (target != null && view.byExactRef(target) == null) ((tools.jackson.databind.node.ObjectNode) action).remove("functionRef");
        }
        return accessible;
    }

    private Map<String, Value> own(View view, Map<String, Object> card) {
        var values = new LinkedHashMap<String, Value>();
        var here = view.ref(card);
        fields(reader.node(card.get("body"))).forEach(field -> values.put(field.getKey(), new Value(field.getValue(), here, null, "OWN")));
        return values;
    }

    /**
     * 只沿当前发行可访问、适用条件已知的变体关系合成正文。局部读不到的基准如实标记为不完整，
     * 原条目自身字段仍可使用。按路径记录已访问版本并限制深度，保护历史异常关系的读取。
     */
    private Body resolve(View view, Map<String, Object> card, Set<Long> visited) {
        long id = number(card, "vid");
        var values = own(view, card);
        var here = view.ref(card);
        if (!visited.add(id) || visited.size() > 8) return new Body(values, true);
        boolean partial = false;
        for (var edge : view.edges()) {
            if (!RelationType.VARIANT_OF.matches(edge.get("type")) || number(edge, "sourceVid") != id) continue;
            Applicability condition = applicability(reader.node(edge.get("conditions")), profile(view, card));
            if (condition == Applicability.NO_MATCH) continue;
            var base = view.index().get(number(edge, "targetVid"));
            if (base == null || condition == Applicability.UNKNOWN) {
                partial = true;
                continue;
            }
            var baseBody = resolve(view, base, new HashSet<>(visited));
            partial |= baseBody.partial();
            for (String path : strings(reader.node(edge.get("inherit")))) {
                String key = fieldKey(path);
                var value = baseBody.fields().get(key);
                // 继承只补缺失字段。保留字段原始来源和直接基线，便于撤回后重新判定可见性。
                if (value != null) values.putIfAbsent(key, new Value(value.data(), value.origin(), view.ref(base), "INHERITED"));
                else partial = true;
            }
            for (String path : strings(reader.node(edge.get("overrides")))) {
                String key = fieldKey(path);
                var existing = values.get(key);
                if (existing != null) values.put(key, new Value(existing.data(), here, view.ref(base), "OVERRIDDEN"));
            }
        }
        return new Body(values, partial);
    }

    /** 关系遍历保持原方向，只展开同发行可读的双端版本。 */
    List<Map<String, Object>> adjacent(View view, Map<String, Object> card, String direction, Set<String> types, int depth) {
        var pending = new LinkedHashSet<Long>();
        var visited = new HashSet<Long>();
        var emitted = new HashSet<String>();
        var result = new ArrayList<Map<String, Object>>();
        pending.add(number(card, "vid"));
        for (int step = 0; step < depth && !pending.isEmpty(); ++step) {
            var next = new LinkedHashSet<Long>();
            for (var edge : view.edges()) {
                long from = number(edge, "sourceVid");
                long to = number(edge, "targetVid");
                boolean outgoing = pending.contains(from) && !"IN".equals(direction);
                boolean incoming = pending.contains(to) && !"OUT".equals(direction);
                var a = view.index().get(from);
                var b = view.index().get(to);
                if (a == null || b == null || (!outgoing && !incoming) || (!types.isEmpty() && !types.contains(edge.get("type")))) continue;
                String key = edge.get("id") + "@" + edge.get("version");
                if (!emitted.add(key)) continue;
                result.add(relation(view, edge, a, b, card));
                if (outgoing) next.add(to);
                if (incoming) next.add(from);
            }
            visited.addAll(pending);
            next.removeAll(visited);
            pending = next;
        }
        return result;
    }

    /** 出口与关系页使用同一套引用、条件和适用性规则。 */
    Map<String, Object> relation(View view, Map<String, Object> edge, Map<String, Object> a, Map<String, Object> b,
                                 Map<String, Object> profileCard) {
        var cond = reader.node(edge.get("conditions"));
        return row("ref", view.ref(edge), "source", view.ref(a), "target", view.ref(b), "type", edge.get("type"),
                "sourceTitle", a.get("title"), "targetTitle", b.get("title"), "reason", edge.get("reason"),
                "strength", edge.get("strength"), "applicability", applicability(cond, profile(view, profileCard)).code(),
                "conditions", cond.isMissingNode() ? null : cond, "declaredLevel", edge.get("declaredLevel"));
    }

    Applicability exportApplicability(View view, Map<String, Object> edge, Map<String, Object> card, Boolean grants) {
        var known = profile(view, card);
        // 研究场景的事实只补充明确声明的经营资格条件，不改变访问授权。
        if (grants != null) known.put("grantsOperatingQualification", List.of(grants.toString()));
        return applicability(reader.node(edge.get("conditions")), known);
    }

    private Map<String, List<String>> profile(View view, Map<String, Object> card) {
        var profiles = new HashMap<>(view.facets(card));
        // 同时保留主领域，避免仅凭关联领域判定业务变体成立。
        String primary = textField(reader.node(card.get("classification")), "domain");
        if (primary != null) profiles.put("domain", List.of(primary));
        return profiles;
    }

    private Applicability applicability(JsonNode conditions, Map<String, List<String>> profile) {
        boolean unknown = false;
        for (var condition : fields(conditions)) {
            if (condition.getValue().isTextual() && "ANY".equals(condition.getValue().asText())) continue;
            var known = profile.get(condition.getKey());
            if (known == null || known.isEmpty()) {
                unknown = true;
                continue;
            }
            if (Collections.disjoint(known, strings(condition.getValue()))) return Applicability.NO_MATCH;
        }
        return unknown ? Applicability.UNKNOWN : Applicability.MATCH;
    }

    private String fieldKey(String path) {
        if (!path.startsWith("/body/")) return "";
        String key = path.substring(6);
        return key.contains("/") ? "" : key.replace("~1", "/").replace("~0", "~");
    }

    private String pointer(String key) { return key.replace("~", "~0").replace("/", "~1"); }
}
