package bizatlas.knowledge;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import bizatlas.common.ApiError;
import bizatlas.knowledge.KnowledgeProjection.Applicability;

import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;
import static bizatlas.identity.PolicyFence.REFERENCE_WORKSPACE;
import static bizatlas.knowledge.AtlasRead.*;

/** 从冻结发行生成授权研究资料，下载时重新解析，避免把预览当成可转用的授权。 */
@Service
class SystemPack {
    enum Format {
        PREVIEW("PREVIEW"), JSON("JSON"), MARKDOWN("MARKDOWN");
        private final String code;
        Format(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }
    enum Section {
        CAPABILITY(KnowledgeType.CAPABILITY), SCENARIO(KnowledgeType.SCENARIO), FUNCTION(KnowledgeType.FUNCTION),
        UX_PATTERN(KnowledgeType.UX_PATTERN), RULE(KnowledgeType.RULE), FLOW(KnowledgeType.FLOW), METRIC(KnowledgeType.METRIC),
        DOMAIN_MODEL(KnowledgeType.DOMAIN_MODEL), ACCESS_PATTERN(KnowledgeType.ACCESS_PATTERN),
        TECHNIQUE(KnowledgeType.TECHNIQUE), CHECK(KnowledgeType.CHECK), CASE(KnowledgeType.CASE), MENU("MENU");

        private final String code;

        Section(KnowledgeType type) { this(type.code()); }
        Section(String code) { this.code = code; }
        @JsonValue String code() { return code; }

        static Section fromCode(String code) {
            return Arrays.stream(values()).filter(section -> section.code.equals(code)).findFirst()
                    .orElseThrow(() -> new bizatlas.contract.error.ValidationException(KnowledgeErrorCode.UNKNOWN_PACKAGE_SECTION,
                            KnowledgeErrorCode.UNKNOWN_PACKAGE_SECTION.format(code)));
        }
    }
    enum Issue { OPTIONAL_UNAVAILABLE, REQUIRED_UNAVAILABLE, UNKNOWN_CONDITION, SOURCE_RESTRICTED, SELECTION_EMPTY, LIMIT_EXCEEDED }
    record Request(Format format, Set<Section> sections, Boolean grantsOperatingQualification) {}
    record Result(byte[] bytes, MediaType type, String filename) {}

    private static final Set<String> QUALIFICATION_MODULES = Set.of("module.ecommerce.store", "module.ecommerce.merchant");
    private static final int CARD_LIMIT = 200;
    private static final int RELATION_LIMIT = 1500;
    private static final MediaType UTF8_MARKDOWN = new MediaType("text", "markdown", StandardCharsets.UTF_8);
    private final AtlasMapper mapper;
    private final KnowledgeProjection projection;
    private final ObjectMapper json;
    private final ResearchPackRegistry registry;

    SystemPack(AtlasMapper mapper, KnowledgeProjection projection, ObjectMapper json, ResearchPackRegistry registry) {
        this.mapper = mapper;
        this.projection = projection;
        this.json = json;
        this.registry = registry;
    }

    /** 账号必须当前拥有个人研究空间的管理员授权。历史发行仍检查卡片、关系及来源许可。 */
    Result build(AtlasRead.View view, String topic, String moduleKey, Request request) {
        if (!view.space.admin() || !REFERENCE_WORKSPACE.equals(view.space.key()) || !UsePurpose.RESEARCH.code().equals(view.request.getParameter("purpose"))) {
            throw ApiError.forbidden();
        }
        Long seedRelease = mapper.researchBase(view.manifest, view.space.id());
        if (view.context == null || !"PINNED".equals(view.context.selection()) || seedRelease == null) {
            throw ApiError.missing();
        }
        if (request.format() == null || request.sections() == null || request.sections().isEmpty()
                || request.sections().stream().anyMatch(Objects::isNull)) {
            throw ApiError.invalid(KnowledgeErrorCode.MISSING_PACKAGE_FILTER);
        }

        var module = module(view, topic, moduleKey);
        Boolean grants = request.grantsOperatingQualification();
        if (grants != null && !QUALIFICATION_MODULES.contains(moduleKey)) throw ApiError.invalid(KnowledgeErrorCode.PACKAGE_QUALIFICATION_NOT_APPLICABLE);
        var issues = EnumSet.noneOf(Issue.class);
        var packKey = textField(module, "researchPack");
        var membership = registry.membership(view, seedRelease, packKey, strings(module.path("refs")), issues);
        var selected = new LinkedHashMap<Long, Map<String, Object>>();
        var additions = new HashSet<Long>();
        for (String ref : membership.cards()) {
            var card = view.byExactRef(ref);
            if (card == null) {
                issues.add(membership.required().contains(ref) ? Issue.REQUIRED_UNAVAILABLE : Issue.OPTIONAL_UNAVAILABLE);
            } else if (request.sections().contains(Section.fromCode(string(card, "type")))) {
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
            if (disclosures.stream().anyMatch(row -> !sourcePermitted(row.get("permitted")))) issues.add(Issue.SOURCE_RESTRICTED);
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
                if (grants != null && RelationType.REQUIRES.matches(edge.get("type"))) {
                    relative.put("applicability", projection.exportApplicability(view, edge, a, grants).code());
                }
                var sources = evidence.stream().filter(e -> Objects.equals(e.get("relationId"), edge.get("rid")))
                        .map(SystemPack::evidenceRef).toList();
                relative.put("evidence", sources);
                relationViews.add(relative);
            }
            if (request.format() != Format.PREVIEW) view.prepareClaims(selected.keySet());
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
        var contents = row("schemaVersion", 1, "purpose", UsePurpose.RESEARCH.code(), "release", view.context,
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

    private static boolean blocked(Set<Issue> issues) {
        return issues.stream().anyMatch(issue -> issue != Issue.OPTIONAL_UNAVAILABLE);
    }

    private JsonNode module(AtlasRead.View view, String topic, String moduleKey) {
        for (var group : view.catalog().path("topics").path(topic).path("moduleGroups")) {
            for (var node : group.path("modules")) if (moduleKey.equals(textField(node, "key"))) return node;
        }
        throw ApiError.missing();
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
                var status = projection.exportApplicability(view, dep, selected.get(source), grants);
                if (status == Applicability.NO_MATCH) continue;
                if (status == Applicability.UNKNOWN) {
                    issues.add(Issue.UNKNOWN_CONDITION);
                    continue;
                }
                var target = view.index().get(number(dep, "targetVid"));
                if (target == null || KnowledgeLifecycle.WITHDRAWN.matches(dep.get("state"))) issues.add(Issue.REQUIRED_UNAVAILABLE);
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

    private static String exact(Map<String, Object> node) { return node.get("id") + "@" + node.get("version"); }
}
