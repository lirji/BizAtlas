package bizatlas.knowledge;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import bizatlas.catalog.FacetLabels;
import bizatlas.common.ApiError;
import bizatlas.knowledge.AtlasRead.View;

import static bizatlas.catalog.SearchText.normalize;
import static bizatlas.common.ContentDigest.sha256;
import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;
import static bizatlas.knowledge.AtlasRead.*;

/** 构造目录和全文检索读模型。专题编排与业务能力层级分别读取。 */
@Component
public class ExploreRead {
    private static final String ATLAS = "atlas";
    private static final String SOLUTION_PACK_PREFIX = "pkg.solution.";
    private static final int TASK_PACK_LIMIT = 2;
    private static final int TASK_SYSTEM_MATCH_MINIMUM = 12;
    private static final List<String> CORE_TOPIC_ORDER = List.of("ecommerce", "marketing", "discovery", "b-end", "c-end",
            "membership", "commercialization", "open-platform");
    private static final List<String> FEATURED = List.of("ux.shop.list", "ux.product.list", "ux.order.list", "ux.shop.review",
            "cap.shop.qualification", "scn.draw.retry");
    private final JsonNode flowViews;
    private final JsonNode moduleReviews;
    private final ResearchPackRegistry research;
    private final Map<String, List<String>> termLinks = new HashMap<>();

    ExploreRead(ObjectMapper json, ResearchPackRegistry research) throws IOException {
        this.research = research;
        try (var input = new ClassPathResource("terms.json").getInputStream()) {
            for (JsonNode term : json.readTree(input)) termLinks.put(textField(term, "code"), strings(term.path("related")));
        }
        try (var input = new ClassPathResource("seed/product-design/map-presentations.json").getInputStream()) {
            var presentations = json.readTree(input);
            flowViews = presentations.path("flows");
            moduleReviews = presentations.path("modules");
        }
    }

    /** 只为已匹配的系统展开本发行研究包，保留有效精确引用和当前检索筛选。 */
    public List<Map<String, Object>> taskEvidence(View view, String question, Set<String> modules, Set<String> topics,
                                                  List<String> rankedRefs) {
        var match = KnowledgeDiscovery.taskSystemMatch(question);
        var packs = new TreeMap<String, Integer>();
        for (var topic : fields(view.catalog().path("topics"))) {
            if (!topics.isEmpty() && !topics.contains(topic.getKey())) continue;
            for (var group : topic.getValue().path("moduleGroups")) for (var entry : group.path("modules")) {
                String pack = textField(entry, "researchPack");
                if (pack == null) continue;
                var members = Set.copyOf(strings(entry.path("refs")));
                int support = 0;
                for (int i = 0; i < rankedRefs.size(); i++) {
                    if (members.contains(rankedRefs.get(i))) support += rankedRefs.size() - i;
                }
                int description = !view.query().isBlank() ? 0
                        : match.applyAsInt(entry.path("title").asText() + " " + entry.path("definition").asText()
                        + " " + String.join(" ", strings(entry.path("objects"))));
                // 有高位精确证据的系统和目录描述形成强匹配的系统都可提供候选。
                if (support > 0 || description >= TASK_SYSTEM_MATCH_MINIMUM) {
                    int priority = description + 2 * support
                            + (modules.contains(textField(entry, "key")) ? rankedRefs.size() : 0);
                    packs.merge(pack, priority, Math::max);
                }
            }
        }
        var keys = packs.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(TASK_PACK_LIMIT).map(Map.Entry::getKey).toList();
        return research.evidenceMembers(view, keys).stream().map(view::byExactRef)
                .filter(Objects::nonNull).filter(view::matchesFilters)
                .filter(card -> topics.isEmpty() || view.facets(card).getOrDefault("topic", List.of()).stream().anyMatch(topics::contains))
                .toList();
    }

    Map<String, Object> home(View view) {
        var cardsById = view.cards().stream().collect(Collectors.toMap(c -> string(c, "id"), c -> c));
        var topics = topics(view);
        // 以所选发行目录决定专题入口。扩展专题不会进入早期快照。
        List<Object> views = new ArrayList<>();
        views.add(ATLAS);
        topics.forEach(topic -> views.add(topic.get("key")));
        return row("domains", domains(view), "featured", FEATURED.stream().map(cardsById::get)
                        .filter(Objects::nonNull).map(view::summary).toList(),
                "views", views, "topics", topics, "release", view.context);
    }

    List<Map<String, Object>> domains(View view) {
        var topics = view.catalog().path("topics");
        return view.terms().stream().filter(value -> "domain".equals(value.get("dimension"))).map(d -> {
            String code = string(d, "code");
            var ids = topicKeys(topics).stream().filter(key -> topics.path(key).path("domains").has(code)).toList();
            var relevant = view.cards().stream().filter(c -> code.equals(view.classification(c).get("primaryDomain"))).toList();
            return row("code", code, "title", d.get("label"), "definition", d.get("definition"),
                    "taxonomyVersion", view.context.taxonomyVersion(), "topicKeys", ids,
                    "status", relevant.isEmpty() ? "PLANNED" : "CANDIDATE", "count", relevant.size());
        }).toList();
    }

    Map<String, Object> domain(View view, String code) {
        var domain = domains(view).stream().filter(d -> code.equals(d.get("code"))).findFirst().orElseThrow(ApiError::missing);
        var knowledge = view.cards().stream().filter(c -> view.facets(c).getOrDefault("domain", List.of()).contains(code))
                .map(view::summary).toList();
        var gaps = new ArrayList<Map<String, Object>>();
        for (var topic : fields(view.catalog().path("topics"))) {
            var node = topic.getValue().path("domains").path(code);
            if (!node.isMissingNode()) {
                for (var group : node.path("groups")) {
                    if ("PLANNED".equals(textField(group, "status"))) gaps.add(row("title", textField(group, "title"), "topic", topic.getKey()));
                }
            }
        }
        return row("domain", domain, "mapViews", domain.get("topicKeys"),
                "knowledge", row("items", knowledge, "nextCursor", null), "gaps", gaps);
    }

    List<Map<String, Object>> topics(View view) {
        var catalog = view.catalog().path("topics");
        return topicKeys(catalog).stream().map(code -> {
            var topic = catalog.path(code);
            long count = view.cards().stream().filter(c -> view.facets(c).getOrDefault("topic", List.of()).contains(code)).count();
            return row("key", code, "title", textField(topic, "title"), "definition", textField(topic, "scope"), "gap", textField(topic, "gap"),
                    "domainCodes", fields(topic.path("domains")).stream().map(Map.Entry::getKey).toList(),
                    "status", count == 0 ? "PLANNED" : "CANDIDATE", "count", count);
        }).toList();
    }

    /** MySQL 的 JSON 对象键会重排。保留基础专题顺序，并按稳定代码接纳当前发行的扩展。 */
    private List<String> topicKeys(JsonNode topics) {
        var extra = fields(topics).stream().map(Map.Entry::getKey)
                .filter(key -> !CORE_TOPIC_ORDER.contains(key)).sorted();
        return Stream.concat(CORE_TOPIC_ORDER.stream().filter(topics::has), extra).toList();
    }

    Map<String, Object> map(View view, String key) {
        var topics = view.catalog().path("topics");
        boolean atlas = ATLAS.equals(key);
        if (!atlas && !topics.has(key)) throw ApiError.missing();
        var nodes = new ArrayList<Map<String, Object>>();
        if (atlas) {
            for (var topic : topics(view)) {
                nodes.add(row("key", topic.get("key"), "parentKey", null, "label", topic.get("title"), "nodeKind", "GROUP",
                        "definition", topic.get("definition"), "status", topic.get("status"), "hasChildren", true,
                        "topic", topic.get("key"), "gap", topic.get("gap")));
            }
        } else {
            for (var item : fields(topics.path(key).path("domains"))) {
                var domain = item.getValue();
                String node = key + "." + item.getKey();
                boolean hasCards = view.cards().stream().filter(view::matchesFilters)
                        .anyMatch(c -> view.facets(c).getOrDefault("domain", List.of()).contains(item.getKey()));
                nodes.add(row("key", node, "parentKey", null, "label", textField(domain, "title"), "nodeKind", "GROUP",
                        "definition", textField(domain, "definition"), "status", hasCards ? "CANDIDATE" : "PLANNED",
                        "level", "L0", "hasChildren", !domain.path("groups").isEmpty(), "domain", item.getKey(), "topic", key));
                for (var group : domain.path("groups")) addNode(view, nodes, group, node, item.getKey(), key);
            }
        }
        String parent = view.request.getParameter("parentKey");
        if (parent != null && nodes.stream().noneMatch(n -> parent.equals(n.get("key")))) throw ApiError.missing();
        var selected = parent == null ? nodes.stream()
                .sorted(Comparator.comparing(node -> node.get("parentKey") != null)).toList()
                : nodes.stream().filter(n -> parent.equals(n.get("parentKey"))).toList();
        var page = view.page(selected);
        // 目录声明的子项可能已撤回。仅将本发行可读的分支标为可展开。
        if (!atlas) {
            Set<Object> parents = nodes.stream().map(n -> n.get("parentKey")).filter(Objects::nonNull).collect(Collectors.toSet());
            page.items().forEach(n -> n.put("hasChildren", parents.contains(n.get("key"))));
        }
        var topic = topics.path(key);
        String moduleKey = view.request.getParameter("module");
        var groups = new ArrayList<Map<String, Object>>();
        Map<String, Object> overview = null;
        if (atlas) {
            // 全景的系统视图按专题合并既有模块，其详情仍从原专题及同一发行读取。
            for (String code : topicKeys(topics)) {
                var systemTopic = topics.path(code);
                var systems = new ArrayList<Map<String, Object>>();
                for (var group : systemTopic.path("moduleGroups")) {
                    for (var module : group.path("modules")) systems.add(moduleSummary(view, module));
                }
                if (!systems.isEmpty()) groups.add(row("title", textField(systemTopic, "title"), "modules", systems));
            }
        }
        for (var group : topic.path("moduleGroups")) {
            var modules = new ArrayList<Map<String, Object>>();
            for (var module : group.path("modules")) {
                Map<String, Object> summary = moduleSummary(view, module);
                modules.add(summary);
                if (Objects.equals(summary.get("key"), moduleKey)) overview = moduleOverview(view, module, summary);
            }
            groups.add(row("title", textField(group, "title"), "modules", modules));
        }
        if (moduleKey != null && overview == null) throw ApiError.missing();
        var flows = view.cards().stream().filter(c -> "FLOW".equals(c.get("type")))
                .filter(c -> view.facets(c).getOrDefault("topic", List.of()).contains(key))
                .filter(view::matchesFilters)
                // 专题默认流程沿用已核对的全景入口；模块新增讲解可独立选择。
                .sorted(Comparator.comparing(card -> !flowViews.path(string(card, "id") + "@" + number(card, "version"))
                        .path("primary").asBoolean(false)))
                .map(view::summary).toList();
        var presentations = new LinkedHashMap<String, JsonNode>();
        for (var flow : flows) {
            var ref = (Ref) flow.get("ref");
            String exact = ref.id() + "@" + ref.version();
            var spec = flowPresentation(view, exact, false);
            if (spec != null) presentations.put(exact, spec);
        }
        return row("view", key, "version", view.context == null ? 1 : view.context.sequence(),
                "taxonomyVersion", view.context == null ? "" : view.context.taxonomyVersion(),
                "nodes", page.items(), "release", view.context, "truncated", page.nextCursor() != null, "nextCursor", page.nextCursor(),
                "moduleGroups", groups, "module", overview, "flows", flows, "flowViews", presentations);
    }

    /** 展示索引只能提供同一发行中可读的引用，具体关系继续由知识详情按权限解析。 */
    JsonNode flowPresentation(View view, String exact, boolean includeGuides) {
        var teaching = view.design().path("teaching");
        var source = teaching.path("presentations").path(exact);
        if (!source.isObject()) source = flowViews.path(exact);
        if (!source.isObject()) return null;
        var result = source.deepCopy();
        var notes = includeGuides ? teaching.path("flows").path(exact) : null;
        int index = 0;
        for (var step : result.path("steps")) {
            var stepObject = (ObjectNode) step;
            var note = notes == null ? null : notes.path(index);
            index++;
            if (note != null && note.isObject() && step.path("label").asText().equals(note.path("step").asText())) {
                var links = visibleReadingLinks(view, note.path("links"));
                if (links != null) {
                    var visible = (ObjectNode) note.deepCopy();
                    visible.set("links", links);
                    stepObject.set("guide", visible);
                }
            }
            var related = strings(step.path("related"));
            if (related.isEmpty()) continue;
            var allowed = stepObject.putArray("related");
            for (String target : related) if (view.byExactRef(target) != null) allowed.add(target);
        }
        return result;
    }

    /** 助手复用知识页的流程讲解权限；只返回所选精确流程内可披露的引导步骤。 */
    public List<JsonNode> flowGuides(View view, Ref ref) {
        var presentation = flowPresentation(view, ref.id() + "@" + ref.version(), true);
        if (presentation == null) return List.of();
        var guides = new ArrayList<JsonNode>();
        for (var step : presentation.path("steps")) {
            var guide = step.path("guide");
            if (guide.isObject()) guides.add(guide);
        }
        return List.copyOf(guides);
    }

    /** 讲解依赖全部依据可读。撤回任一依据时，不经附属叙述披露内容。 */
    private ArrayNode visibleReadingLinks(View view, JsonNode links) {
        if (!links.isArray() || links.isEmpty()) return null;
        var result = ((ArrayNode) links).deepCopy();
        for (var item : result) {
            var card = view.byExactRef(textField(item, "ref"));
            if (card == null) return null;
            ((ObjectNode) item).put("title", string(card, "title"));
        }
        return result;
    }

    /** 手册与流程共用精确引用检查。剔除不可读的章节和空手册。 */
    private List<Map<String, Object>> moduleGuides(View view, JsonNode module) {
        var guides = new ArrayList<Map<String, Object>>();
        for (var guide : view.design().path("teaching").path("modules").path(textField(module, "key"))) {
            var chapters = new ArrayList<JsonNode>();
            for (var chapter : guide.path("chapters")) {
                var links = visibleReadingLinks(view, chapter.path("links"));
                if (links == null) continue;
                var visible = (ObjectNode) chapter.deepCopy();
                visible.set("links", links);
                chapters.add(visible);
            }
            if (!chapters.isEmpty()) guides.add(row("key", textField(guide, "key"), "title", textField(guide, "title"), "chapters", chapters));
        }
        return guides;
    }

    List<Map<String, Object>> moduleMembers(View view, JsonNode module) {
        return strings(module.path("refs")).stream().map(view::byExactRef).filter(Objects::nonNull).toList();
    }

    Map<String, Object> moduleSummary(View view, JsonNode module) {
        var members = moduleMembers(view, module);
        int count = members.size();
        var counts = new TreeMap<String, Long>();
        members.forEach(card -> counts.merge(string(card, "type"), 1L, Long::sum));
        String key = textField(module, "key");
        String definition = textField(module, "definition");
        if (definition == null && count > 0) {
            definition = members.stream().filter(card -> "CAPABILITY".equals(card.get("type"))).findFirst()
                    .map(card -> string(card, "summary")).orElseGet(() -> string(members.getFirst(), "summary"));
        }
        String depth = view.context == null || count == 0 ? null : reviewedDepth(view, moduleReviews.path(key));
        // 方案来自所选发行的研究包关联。验收锚点失去访问时停止在方案入口展示。
        String pack = textField(module, "researchPack");
        boolean solution = depth != null && pack != null && pack.startsWith(SOLUTION_PACK_PREFIX);
        return row("key", key, "title", textField(module, "title"), "domain", textField(module, "domain"),
                "status", count == 0 ? "PLANNED" : "CANDIDATE", "count", count, "description", definition, "counts", counts,
                "depth", depth, "solution", solution,
                "availability", count > 0 ? "READABLE" : module.path("refs").isEmpty() ? "PLANNED" : "NO_READABLE_REFERENCE");
    }

    /** 深度升版后，历史发行继续使用当期可读的验收，而当前发行按新证据判断。 */
    private String reviewedDepth(View view, JsonNode review) {
        for (var candidate = review; candidate.isObject(); candidate = candidate.path("previous")) {
            if (view.context.sequence() >= candidate.path("since").asLong()
                    && strings(candidate.path("anchors")).stream().allMatch(anchor -> view.byExactRef(anchor) != null)) {
                return textField(candidate, "depth");
            }
        }
        return null;
    }

    /** 项目复用总览的精确成员及当前披露规则，无须复制资料到项目表。 */
    public Map<String, Object> projectModule(View view, String topic, String key) {
        for (var group : view.catalog().path("topics").path(topic).path("moduleGroups")) {
            for (var module : group.path("modules")) {
                if (!key.equals(textField(module, "key"))) continue;
                var summary = moduleSummary(view, module);
                return number(summary, "count") == 0 ? null : moduleOverview(view, module, summary);
            }
        }
        return null;
    }

    /** 模块编排不复制卡片正文。计数、菜单和精确引用都随当前权限变化。 */
    Map<String, Object> moduleOverview(View view, JsonNode module, Map<String, Object> overview) {
        var members = moduleMembers(view, module);
        Set<Long> versions = members.stream().map(card -> number(card, "vid")).collect(Collectors.toSet());
        var roles = new ArrayList<Map<String, Object>>();
        for (var menu : view.design().path("menus")) {
            if (!Objects.equals(textField(module, "key"), textField(menu, "module"))) continue;
            var entries = new ArrayList<Map<String, Object>>();
            for (var entry : menu.path("entries")) {
                var card = view.byExactRef(textField(entry, "ref"));
                if (card != null && versions.contains(number(card, "vid"))) {
                    entries.add(row("path", strings(entry.path("path")), "title", card.get("title"), "ref", view.ref(card)));
                }
            }
            if (!entries.isEmpty()) roles.add(row("terminal", textField(menu, "terminal"), "role", textField(menu, "role"), "entries", entries));
        }
        var boundaries = view.edges().stream()
                .filter(edge -> RelationType.REQUIRES.matches(edge.get("type")))
                .filter(edge -> versions.contains(number(edge, "sourceVid")) || versions.contains(number(edge, "targetVid")))
                .map(edge -> {
                    var source = view.index().get(number(edge, "sourceVid"));
                    var target = view.index().get(number(edge, "targetVid"));
                    return source == null || target == null ? null : row("source", view.ref(source), "sourceTitle", source.get("title"),
                            "target", view.ref(target), "targetTitle", target.get("title"), "reason", edge.get("reason"),
                            "strength", edge.get("strength"), "conditions", edge.get("conditions") == null ? null : view.decode(edge.get("conditions")));
                }).filter(Objects::nonNull).toList();
        var result = new LinkedHashMap<>(overview);
        result.putAll(row("definition", textField(module, "definition"), "objects", strings(module.path("objects")),
                "lifecycle", strings(module.path("lifecycle")), "gaps", strings(module.path("gaps")),
                "knowledge", members.stream().map(view::summary).toList(), "menus", roles, "dependencies", boundaries));
        var inapplicable = ModuleCompleteness.inapplicable(textField(module, "key"));
        if (!inapplicable.isEmpty()) result.put("inapplicable", inapplicable);
        var guides = moduleGuides(view, module);
        if (!guides.isEmpty()) result.put("guides", guides);
        return result;
    }

    private void addNode(View view, List<Map<String, Object>> nodes, JsonNode node, String parent, String domain, String topic) {
        String ref = textField(node, "ref");
        var card = view.cards().stream().filter(c -> (c.get("id") + "@" + c.get("version")).equals(ref)).findFirst();
        if (ref != null && card.isEmpty()) return; // 撤回节点的标题和子树也不披露。
        if (card.isPresent() && !view.matchesFilters(card.get())) {
            for (var child : node.path("children")) addNode(view, nodes, child, parent, domain, topic);
            return;
        }
        String segment = textField(node, "key");
        if (segment == null) {
            segment = ref == null ? "planned-" + HexFormat.of().formatHex(sha256(textField(node, "title")), 0, 6)
                    : card.map(c -> string(c, "id")).orElseThrow();
        }
        String key = topic + "." + domain + "." + segment;
        nodes.add(row("key", key, "parentKey", parent, "label", card.map(c -> c.get("title")).orElse(textField(node, "title")),
                "nodeKind", card.isPresent() ? "KNOWLEDGE" : "PLANNED", "ref", card.map(view::ref).orElse(null),
                "status", card.isPresent() ? "CANDIDATE" : "PLANNED", "level", textField(node, "level"),
                "domain", domain, "topic", topic, "definition", textField(node, "definition"), "hasChildren", !node.path("children").isEmpty()));
        for (var child : node.path("children")) addNode(view, nodes, child, key, domain, topic);
    }

    List<Map<String, Object>> terms(View view) {
        return terms(view, view.query);
    }

    private List<Map<String, Object>> terms(View view, String query) {
        var terms = view.terms().stream().filter(t -> "term".equals(t.get("dimension")))
                .filter(t -> {
                    String domain = view.request.getParameter("domain");
                    return domain == null || domain.equals(t.get("domain"));
                }).map(t -> term(view, t)).toList();
        return query.isEmpty() ? terms : terms.stream().filter(t -> termMatches(t, query)).toList();
    }

    Map<String, Object> term(View view, String code) {
        return view.terms().stream().filter(t -> "term".equals(t.get("dimension")) && code.equals(t.get("code")))
                .findFirst().map(t -> term(view, t)).orElseThrow(ApiError::missing);
    }

    private Map<String, Object> term(View view, Map<String, Object> term) {
        String code = string(term, "code");
        var alias = view.aliases().stream().filter(a -> code.equals(a.get("code"))).map(a -> a.get("label")).toList();
        var related = view.cards().stream().filter(c -> termLinks.getOrDefault(code, List.of()).contains(c.get("id"))).map(view::ref).toList();
        return row("code", code, "domain", Objects.requireNonNullElse(term.get("domain"), ""), "label", term.get("label"),
                "definition", term.get("definition"), "aliases", alias, "related", related);
    }

    private boolean termMatches(Map<String, Object> item, String query) {
        return normalize(item.get("label") + " " + item.get("aliases") + " " + item.get("code")).contains(query);
    }

    Map<String, Object> search(View view) {
        String q = view.query;
        var terms = q.isEmpty() ? List.<Map<String, Object>>of() : terms(view);
        String topic = view.request.getParameter("topic");
        if (topic != null && !view.catalog().path("topics").has(topic)) throw ApiError.invalid(KnowledgeErrorCode.TOPIC_NOT_IN_RELEASE);
        var candidates = ranked(view, topic, q, terms, false);
        if (candidates.isEmpty() && q.length() >= 4) {
            candidates = KnowledgeDiscovery.rank(view, topic, q, List.of(), List.of(), 32).cards();
        }
        var page = view.page(candidates.stream().map(view::summary).toList());
        var facets = new ArrayList<>();
        for (var dim : DIMENSIONS) {
            var counts = new TreeMap<String, Integer>();
            for (var card : candidates) {
                var codes = switch (dim) {
                    case "type" -> List.of(string(card, "type"));
                    case "evidence" -> List.of("UNASSESSED");
                    default -> view.facets(card).getOrDefault(dim, List.of());
                };
                for (var code : codes) counts.merge(code, 1, Integer::sum);
            }
            if (!counts.isEmpty()) facets.add(row("dimension", dim, "buckets", counts.entrySet().stream()
                    .map(e -> row("code", e.getKey(), "label", label(view, e.getKey()), "count", e.getValue())).toList()));
        }
        return row("items", page.items(), "terms", terms, "facets", facets, "nextCursor", page.nextCursor(),
                "total", candidates.size(), "gap", candidates.isEmpty() && terms.isEmpty() && !q.isEmpty() ?
                        ("cps".equals(q) ? "CPS 与佣金结算尚待建设，可浏览商业化运营专题。" : "当前可读发行尚无符合该查询的知识。") : null);
    }

    /** 复用词表和精确引用，对助手的并列业务关键词分别打分。 */
    public List<Map<String, Object>> ranked(View view, String topic, String query) {
        var terms = terms(view, query);
        return ranked(view, topic, query, terms, true);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> ranked(View view, String topic, String q, List<Map<String, Object>> terms, boolean matchStableTerm) {
        var boosted = new HashSet<String>();
        for (var term : terms) ((List<Ref>) term.get("related")).forEach(ref -> boosted.add(ref.id()));
        // 库内登记的简写也可能作为稳定 ID 的最后一段，补齐没有直链到对象卡的历史词条。
        boolean stableAlias = matchStableTerm && !terms.isEmpty() && q.matches("[a-z][a-z0-9-]{1,20}");
        var scores = new HashMap<String, Double>();
        return view.cards().stream().filter(view::matchesFilters)
                .filter(card -> topic == null || view.facets(card).getOrDefault("topic", List.of()).contains(topic))
                .filter(card -> {
            String id = string(card, "id");
            double score = rank(view, q, card, boosted);
            if (stableAlias && id.endsWith("." + q)) score += 40;
            scores.put(id, score);
            return q.isEmpty() || score >= 1;
        }).sorted(Comparator.<Map<String, Object>>comparingDouble(c -> scores.get(string(c, "id"))).reversed()
                .thenComparing(c -> string(c, "id"))).toList();
    }

    private String label(View view, String code) {
        return view.terms().stream().filter(t -> code.equals(t.get("code"))).map(t -> string(t, "label"))
                .findFirst().orElse(FacetLabels.label(code));
    }

    /** 补查冻结于发行的正文和设计。保留核心正文的排序及其历史全文索引。 */
    private boolean matchesReleaseContent(View view, Map<String, Object> card, String query) {
        if (matchesText(view.reading(card), query)) return true;
        String exact = card.get("id") + "@" + card.get("version");
        var design = view.designSample(card);
        // 用现有呈现字段做检索，排除示意值及未经权限收窄的跨卡片链接。
        for (var group : List.of("regions", "fields", "actions", "form", "states")) {
            for (var item : design.path(group)) {
                for (var key : List.of("label", "purpose", "description", "constraints", "precondition", "onSuccess", "message", "recovery")) {
                    if (matchesText(item.path(key), query)) return true;
                }
            }
        }
        for (var step : design.path("prototype").path("steps")) {
            if (matchesText(step.path("label"), query) || matchesText(step.path("description"), query)) return true;
        }
        if ("FLOW".equals(card.get("type"))) {
            var flow = flowPresentation(view, exact, true);
            if (flow != null) {
                for (var step : flow.path("steps")) {
                    if (matchesText(step.path("label"), query)) return true;
                    var guide = step.path("guide");
                    for (var key : List.of("why", "responsibility", "inputs", "operation", "rule", "output", "recovery", "example")) {
                        if (matchesText(guide.path(key), query)) return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean matchesText(JsonNode value, String query) {
        if (value.isTextual()) return normalize(value.asText()).contains(query);
        if ((value.isArray() || value.isObject())) {
            for (var child : value) if (matchesText(child, query)) return true;
        }
        return false;
    }

    private double rank(View view, String q, Map<String, Object> card, Set<String> boosted) {
        if (q.isEmpty()) return 0;
        String id = string(card, "id");
        String title = normalize(string(card, "title"));
        String text = normalize(Objects.toString(card.get("searchText"), ""));
        double score = boosted.contains(id) ? 34 : 0;
        if (title.equals(q)) score += 45;
        if (title.contains(q)) score += 20;
        if (text.contains(q)) score += 9;
        else if (matchesReleaseContent(view, card, q)) score += 6;
        if ((q.contains("抽奖") && (q.contains("超时") || q.contains("发放") || q.contains("补偿") || q.contains("权益")))
                || q.contains("权益发放")) {
            if (id.equals("scn.draw.retry") && q.contains("超时")) score += 42;
            if (id.equals("scn.draw.issue") || id.equals("cap.draw.fulfil")) score += 22;
            if (id.equals("scn.draw.result")) score += 18;
        }
        if (q.contains("订单") && (q.contains("b端") || q.contains("页面") || q.contains("列表"))) {
            if (id.equals("ux.order.list")) score += 50;
            if (id.equals("ux.generic.list")) score += 25;
        }
        // 全文索引的 ngram 可能命中未知编码里的数字。它可排序已有命中，不能独立构成问答依据。
        if (score > 0 && q.equals(view.query)) score += Math.min(3, ((Number) card.get("score")).doubleValue()) * 0.35;
        return score;
    }
}
