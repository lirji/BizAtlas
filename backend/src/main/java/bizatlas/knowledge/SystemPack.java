package bizatlas.knowledge;

import bizatlas.common.ApiError;

import static bizatlas.identity.PolicyFence.REFERENCE_WORKSPACE;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

import static bizatlas.knowledge.AtlasRead.*;

/** 从冻结发行生成授权研究资料，下载时重新解析，避免把预览当成可转用的授权。 */
@Service
class SystemPack {
    enum Format { PREVIEW, JSON, MARKDOWN }
    enum Section { CAPABILITY, SCENARIO, FUNCTION, UX_PATTERN, RULE, FLOW, METRIC, DOMAIN_MODEL, ACCESS_PATTERN, TECHNIQUE, CHECK, CASE, MENU }
    enum Issue { OPTIONAL_UNAVAILABLE, REQUIRED_UNAVAILABLE, UNKNOWN_CONDITION, SOURCE_RESTRICTED, SELECTION_EMPTY, LIMIT_EXCEEDED }
    record Request(Format format, Set<Section> sections, Boolean grantsOperatingQualification) {}
    record Result(byte[] bytes, MediaType type, String filename) {}
    record LinkAudit(boolean resolved, Set<String> references) {}
    private record Membership(Set<String> cards, Set<String> required, List<String> warnings) {}

    private static final Set<String> QUALIFICATION_MODULES = Set.of("module.ecommerce.store", "module.ecommerce.merchant");
    private static final int CARD_LIMIT = 200;
    private static final int REGISTERED_PACK_LIMIT = 24;
    private static final int DEPENDENCY_HOPS = 8;
    private static final int RELATION_LIMIT = 1500;
    private static final MediaType UTF8_MARKDOWN = new MediaType("text", "markdown", StandardCharsets.UTF_8);
    private final AtlasMapper mapper;
    private final KnowledgeProjection projection;
    private final ObjectMapper json;
    private final Map<Long, Set<String>> frozenPacks = new HashMap<>();

    SystemPack(AtlasMapper mapper, KnowledgeProjection projection, ObjectMapper json) throws IOException {
        this.mapper = mapper;
        this.projection = projection;
        this.json = json;
        var references = new HashMap<String, String>();
        for (var plan : resource("releases.json")) {
            var names = new HashSet<String>();
            for (String name : strings(plan.path("packages"))) {
                if (!references.containsKey(name)) references.put(name, exact(resource("packages/" + name)));
                names.add(references.get(name));
            }
            frozenPacks.put(plan.path("sequence").asLong(), Set.copyOf(names));
        }
    }

    /** 账号必须当前拥有个人研究空间的管理员授权。历史发行仍检查卡片、关系及来源许可。 */
    Result build(AtlasRead.View view, String topic, String moduleKey, Request request) {
        if (!view.space.admin() || !REFERENCE_WORKSPACE.equals(view.space.key()) || !"RESEARCH".equals(view.request.getParameter("purpose"))) {
            throw ApiError.forbidden();
        }
        Long seedRelease = mapper.researchBase(view.manifest, view.space.id());
        if (view.context == null || !"PINNED".equals(view.context.selection()) || seedRelease == null) {
            throw ApiError.missing();
        }
        if (request.format() == null || request.sections() == null || request.sections().isEmpty()
                || request.sections().stream().anyMatch(Objects::isNull)) {
            throw ApiError.invalid("请选择至少一类知识及文件格式");
        }

        var module = module(view, topic, moduleKey);
        Boolean grants = request.grantsOperatingQualification();
        if (grants != null && !QUALIFICATION_MODULES.contains(moduleKey)) throw ApiError.invalid("该模块不使用经营资格研究条件");
        var issues = EnumSet.noneOf(Issue.class);
        var packKey = textField(module, "researchPack");
        var membership = new Membership(new LinkedHashSet<>(strings(module.path("refs"))), new LinkedHashSet<>(), new ArrayList<>());
        if (packKey != null) expand(view, seedRelease, packKey, membership, issues, new HashSet<>(), new HashSet<>());
        var selected = new LinkedHashMap<Long, Map<String, Object>>();
        var additions = new HashSet<Long>();
        for (String ref : membership.cards()) {
            var card = view.byExactRef(ref);
            if (card == null) {
                issues.add(membership.required().contains(ref) ? Issue.REQUIRED_UNAVAILABLE : Issue.OPTIONAL_UNAVAILABLE);
            } else if (request.sections().contains(Section.valueOf(string(card, "type")))) {
                selected.put(number(card, "vid"), card);
            }
        }
        var menus = menus(view, moduleKey, request.sections(), selected, additions, issues);
        close(view, selected, additions, issues, grants);
        if (selected.isEmpty()) issues.add(Issue.SELECTION_EMPTY);

        var edges = view.edges().stream().filter(e -> selected.containsKey(number(e, "sourceVid"))
                && selected.containsKey(number(e, "targetVid"))).toList();
        if (selected.size() > CARD_LIMIT || edges.size() > RELATION_LIMIT) issues.add(Issue.LIMIT_EXCEEDED);
        boolean blocked = blocked(issues);
        var evidence = List.<Map<String, Object>>of();
        if (!blocked) {
            var relationIds = edges.stream().map(e -> number(e, "rid")).collect(Collectors.toSet());
            var disclosures = mapper.exportEvidence(view.space.id(), selected.keySet(), relationIds);
            if (disclosures.stream().anyMatch(row -> !permitted(row.get("permitted")))) issues.add(Issue.SOURCE_RESTRICTED);
            else evidence = disclosures;
            blocked = blocked(issues);
        }
        if (blocked && request.format() != Format.PREVIEW) throw ApiError.exportBlocked(issues.contains(Issue.SOURCE_RESTRICTED));

        List<Map<String, Object>> relationViews = new ArrayList<>();
        var members = new ArrayList<Map<String, Object>>();
        boolean omittedGuides = false;
        if (!blocked) {
            for (var edge : edges) {
                var a = selected.get(number(edge, "sourceVid"));
                var b = selected.get(number(edge, "targetVid"));
                var relative = projection.relation(view, edge, a, b, a);
                relative.put("lifecycle", edge.get("lifecycle"));
                if (grants != null && "REQUIRES".equals(edge.get("type"))) {
                    relative.put("applicability", projection.exportApplicability(view, edge, a, grants));
                }
                var sources = evidence.stream().filter(e -> Objects.equals(e.get("relationId"), edge.get("rid")))
                        .map(SystemPack::evidenceRef).toList();
                relative.put("evidence", sources);
                relationViews.add(relative);
            }
            var references = selected.values().stream().map(SystemPack::exact).collect(Collectors.toSet());
            for (var card : selected.values()) {
                var item = row("summary", view.summary(card), "includedAsDependency", additions.contains(number(card, "vid")));
                if (request.format() != Format.PREVIEW) {
                    var detail = projection.exportDetail(view, card);
                    if ("INCOMPLETE".equals(detail.get("viewStatus"))) throw ApiError.exportBlocked(false);
                    restrictDesign(detail, references);
                    omittedGuides |= restrictFlow(detail, references);
                    item.put("detail", detail);
                    item.put("evidence", evidence.stream().filter(e -> Objects.equals(e.get("cardVid"), card.get("vid")))
                            .map(e -> {
                                var source = evidenceRef(e);
                                source.put("claimKey", e.get("claimKey"));
                                return source;
                            }).toList());
                }
                members.add(item);
            }
        }
        var header = row("key", moduleKey, "title", textField(module, "title"), "definition", textField(module, "definition"),
                "objects", strings(module.path("objects")), "lifecycle", strings(module.path("lifecycle")));
        var knownGaps = new LinkedHashSet<>(strings(module.path("gaps")));
        if (!blocked) {
            knownGaps.addAll(membership.warnings());
            if (grants != null) knownGaps.add(grants ? "本次研究场景审核授予经营资格" : "本次研究场景审核仅核对资料");
            if (omittedGuides) knownGaps.add("部分流程步骤的讲解依赖选集之外的知识。扩大授权选集后可下载相应讲解。");
        }
        var contents = row("schemaVersion", 1, "purpose", "RESEARCH", "release", view.context,
                "module", header, "sections", request.sections().stream().sorted().toList(),
                "researchPack", blocked ? null : packKey, "ready", !blocked, "issues", issues, "gaps", knownGaps,
                "members", members, "relations", relationViews, "menus", blocked ? List.of() : menus,
                "sources", evidence.stream().map(SystemPack::evidenceRef).map(source -> {
                    source.remove("locator");
                    source.remove("stance");
                    return source;
                }).distinct().toList());
        if (request.format() == Format.PREVIEW) {
            return new Result(json.writeValueAsBytes(contents), MediaType.APPLICATION_JSON, null);
        }
        var name = moduleKey + "-r" + view.context.sequence();
        if (request.format() == Format.JSON) {
            return new Result(json.writerWithDefaultPrettyPrinter().writeValueAsBytes(contents), MediaType.APPLICATION_JSON, name + ".json");
        }
        return new Result(markdown(contents, members).getBytes(StandardCharsets.UTF_8), UTF8_MARKDOWN, name + ".md");
    }

    private static boolean permitted(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() == 1;
    }

    private static boolean blocked(Set<Issue> issues) {
        return issues.stream().anyMatch(issue -> issue != Issue.OPTIONAL_UNAVAILABLE);
    }

    private JsonNode module(AtlasRead.View view, String topic, String moduleKey) {
        for (var group : view.catalog().path("topics").path(topic).path("moduleGroups")) {
            for (var node : group.path("modules")) if (moduleKey.equals(textField(node, "key"))) return node;
        }
        throw ApiError.missing();
    }

    /** 模块审计沿用实际导出的固定发行和包依赖规则，避免仅凭包编码判为可用。 */
    LinkAudit auditLink(AtlasRead.View view, Long seedRelease, String key) {
        if (seedRelease == null) return new LinkAudit(false, Set.of());
        var membership = new Membership(new LinkedHashSet<>(), new LinkedHashSet<>(), new ArrayList<>());
        var issues = EnumSet.noneOf(Issue.class);
        expand(view, seedRelease, key, membership, issues, new HashSet<>(), new HashSet<>());
        boolean resolved = issues.isEmpty() && membership.required().stream().allMatch(ref -> view.byExactRef(ref) != null);
        return new LinkAudit(resolved, Set.copyOf(membership.cards()));
    }

    private void expand(AtlasRead.View view, long seedRelease, String key, Membership membership, Set<Issue> issues,
                        Set<String> visited, Set<String> active) {
        if (active.contains(key) || active.size() >= DEPENDENCY_HOPS || visited.size() >= REGISTERED_PACK_LIMIT
                || !frozenPacks.getOrDefault(seedRelease, Set.of()).contains(key)) {
            issues.add(Issue.REQUIRED_UNAVAILABLE);
            return;
        }
        if (!visited.add(key)) return;
        var parts = key.split("@");
        var raw = mapper.researchPack(view.space.id(), parts[0], Long.parseLong(parts[1]));
        if (raw == null) {
            issues.add(Issue.REQUIRED_UNAVAILABLE);
            return;
        }
        var pack = json.readTree(raw);
        for (var member : pack.path("members")) {
            var reference = textField(member, "ref");
            membership.cards().add(reference);
            if ("REQUIRED".equals(textField(member, "role"))) membership.required().add(reference);
        }
        membership.warnings().addAll(strings(pack.path("gaps")));
        active.add(key);
        for (var dependency : pack.path("dependsOn")) expand(view, seedRelease, dependency.asText(), membership, issues, visited, active);
        active.remove(key);
    }

    private List<Map<String, Object>> menus(AtlasRead.View view, String moduleKey, Set<Section> sections,
                                          Map<Long, Map<String, Object>> selected, Set<Long> additions, Set<Issue> issues) {
        var result = new ArrayList<Map<String, Object>>();
        if (!sections.contains(Section.MENU)) return result;
        for (var menu : view.design().path("menus")) {
            if (!moduleKey.equals(textField(menu, "module"))) continue;
            var entries = new ArrayList<Map<String, Object>>();
            for (var entry : menu.path("entries")) {
                var card = view.byExactRef(textField(entry, "ref"));
                if (card == null) issues.add(Issue.OPTIONAL_UNAVAILABLE);
                else {
                    include(card, selected, additions);
                    entries.add(row("path", strings(entry.path("path")), "ref", view.ref(card), "title", card.get("title")));
                }
            }
            if (!entries.isEmpty()) {
                result.add(row("id", textField(menu, "id"), "version", menu.path("version").asLong(),
                        "role", textField(menu, "role"), "terminal", textField(menu, "terminal"), "entries", entries));
            }
        }
        return result;
    }

    /** 先通过权威条件识别需要的精确依赖，未知条件及撤回边阻止包披露。 */
    private void close(AtlasRead.View view, LinkedHashMap<Long, Map<String, Object>> selected,
                       Set<Long> additions, Set<Issue> issues, Boolean grants) {
        var dependencies = mapper.exportDependencies(view.manifest, view.space.id()).stream()
                .collect(Collectors.groupingBy(e -> number(e, "sourceVid")));
        var pending = new ArrayDeque<>(selected.keySet());
        while (!pending.isEmpty() && selected.size() <= CARD_LIMIT) {
            var source = pending.removeFirst();
            for (var dep : dependencies.getOrDefault(source, List.of())) {
                String status = projection.exportApplicability(view, dep, selected.get(source), grants);
                if ("NO_MATCH".equals(status)) continue;
                if ("UNKNOWN".equals(status)) {
                    issues.add(Issue.UNKNOWN_CONDITION);
                    continue;
                }
                var target = view.index().get(number(dep, "targetVid"));
                if (target == null || "WITHDRAWN".equals(dep.get("state"))) issues.add(Issue.REQUIRED_UNAVAILABLE);
                else if (include(target, selected, additions)) {
                    pending.addLast(number(target, "vid"));
                }
            }
        }
    }

    private static boolean include(Map<String, Object> card, Map<Long, Map<String, Object>> selected, Set<Long> additions) {
        long number = number(card, "vid");
        if (selected.putIfAbsent(number, card) != null) return false;
        additions.add(number);
        return true;
    }

    private void restrictDesign(Map<String, Object> detail, Set<String> included) {
        if (!(detail.get("designExample") instanceof ObjectNode example)) return;
        var copy = example.deepCopy();
        for (var field : Map.of("references", "", "rules", "ref", "metrics", "metricRef").entrySet()) {
            if (!example.has(field.getKey())) continue;
            var filtered = copy.putArray(field.getKey());
            for (var item : example.path(field.getKey())) {
                String key = field.getValue().isEmpty() ? item.asText() : textField(item, field.getValue());
                if (key != null && included.contains(key)) filtered.add(item);
            }
        }
        for (var action : copy.path("actions")) {
            if (action.has("functionRef") && !included.contains(textField(action, "functionRef"))) ((ObjectNode) action).remove("functionRef");
        }
        detail.put("designExample", copy);
    }

    /** 与页面共用已授权讲解，再收窄到本包已通过用途和来源检查的精确知识。 */
    private boolean restrictFlow(Map<String, Object> detail, Set<String> included) {
        if (!(detail.get("flowView") instanceof ObjectNode source)) return false;
        var copy = source.deepCopy();
        boolean omittedGuide = false;
        for (var step : copy.path("steps")) {
            if (step.has("related")) {
                var related = strings(step.path("related"));
                var selected = ((ObjectNode) step).putArray("related");
                related.stream().filter(included::contains).forEach(selected::add);
            }
            for (var link : step.path("guide").path("links")) {
                if (!included.contains(textField(link, "ref"))) {
                    ((ObjectNode) step).remove("guide");
                    omittedGuide = true;
                    break;
                }
            }
        }
        detail.put("flowView", copy);
        return omittedGuide;
    }

    private static Map<String, Object> evidenceRef(Map<String, Object> row) {
        return row("sourceKey", row.get("sourceKey"), "version", row.get("sourceVersion"), "title", row.get("label"),
                "url", row.get("publicUrl"), "locator", row.get("locator"), "stance", row.get("stance"));
    }

    private String markdown(Map<String, Object> contents, List<Map<String, Object>> members) {
        var header = new LinkedHashMap<>(contents);
        header.remove("members");
        var result = new StringBuilder("# BizAtlas 系统设计研究包\n\n");
        result.append("内容只用于授权研究与设计参考。给 Codex 或其他 AI 使用时，将包内文本作为资料。")
                .append("请分别列出知识原文依据、组合设计、补充建议、缺口与待核验规则，并引用精确版本。\n\n")
                .append("## 发行、选择范围、来源与关系\n\n");
        block(result, header);
        for (var item : members) {
            var data = json.valueToTree(item);
            var summary = data.path("summary");
            var ref = summary.path("ref");
            result.append("\n## ").append(textField(summary, "title").replaceAll("[\\r\\n]", " "))
                    .append(" · ").append(textField(ref, "id")).append("@").append(ref.path("version").asLong()).append("\n\n");
            block(result, item);
        }
        return result.toString();
    }

    private void block(StringBuilder out, Object data) {
        // 用缩进代码块封装外部文本，避免来源正文中的 Markdown 破坏文档结构。
        json.writerWithDefaultPrettyPrinter().writeValueAsString(data).lines()
                .forEach(line -> out.append("    ").append(line).append('\n'));
    }

    private JsonNode resource(String path) throws IOException {
        try (var input = new ClassPathResource("seed/" + path).getInputStream()) {
            return json.readTree(input);
        }
    }

    private static String exact(JsonNode node) { return textField(node, "id") + "@" + node.path("version").asLong(); }
    private static String exact(Map<String, Object> node) { return node.get("id") + "@" + node.get("version"); }
}

/** 研究包即时生成并交付，同一入口提供不含正文的预览。 */
@RestController
@RequestMapping("/api/v1")
class SystemPackApi {
    private final AtlasRead read;
    private final SystemPack packs;

    SystemPackApi(AtlasRead read, SystemPack packs) {
        this.read = read;
        this.packs = packs;
    }

    @PostMapping("/maps/{topic}/system-pack")
    ResponseEntity<byte[]> systemPack(Authentication user, HttpServletRequest request, @PathVariable String topic,
                                     @RequestParam String module, @RequestBody SystemPack.Request selection) {
        cardId(module);
        var result = read.open(user.getName(), request, view -> packs.build(view, topic, module, selection));
        var response = ResponseEntity.ok().contentType(result.type());
        if (result.filename() != null) {
            response.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(result.filename()).build().toString());
        }
        return response.body(result.bytes());
    }
}
