package bizatlas.v2.authority.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonValue;
import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.SystemPackStore.Card;
import bizatlas.v2.authority.application.SystemPackStore.Edge;
import bizatlas.v2.authority.application.SystemPackStore.Evidence;
import bizatlas.v2.authority.application.SystemPackStore.Release;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReadingPurpose;
import bizatlas.v2.authority.domain.SystemPackErrorCode;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 从同一探索发行及策略修订即时导出。预览以后，每次下载重新检查管理权、成员与来源许可。 */
@Service
public class SystemPacks {
    private static final String PURPOSE = ReadingPurpose.RESEARCH.code();
    private static final String VARIANT = "VARIANT_OF";
    private static final String WITHDRAWN = "WITHDRAWN";
    private static final String REQUIRES = "REQUIRES";
    private static final String HARD = "HARD";
    private static final String QUALIFICATION = "grantsOperatingQualification";
    private static final Set<String> QUALIFICATION_MODULES = Set.of("module.ecommerce.store", "module.ecommerce.merchant");
    private static final Pattern TOPIC = Pattern.compile("[a-z0-9][a-z0-9-]{0,79}");
    private static final Pattern WORKSPACE = Pattern.compile("[a-z][a-z0-9.-]{0,190}");
    private static final Pattern ASSET_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final int CARD_LIMIT = 200;
    private static final int RELATION_LIMIT = 1500;
    private final VerifyMembership policy;
    private final GovernanceRepository grants;
    private final PublicationReadStore publications;
    private final SystemPackStore store;
    private final RegisteredResearchPacks registry;
    private final SystemPackProjection projection;
    private final ReadPublishedMedia media;
    private final ObjectMapper json;

    SystemPacks(VerifyMembership policy, GovernanceRepository grants, PublicationReadStore publications,
                SystemPackStore store, RegisteredResearchPacks registry, SystemPackProjection projection, ReadPublishedMedia media,
                ObjectMapper json) {
        this.policy = policy;
        this.grants = grants;
        this.publications = publications;
        this.store = store;
        this.registry = registry;
        this.projection = projection;
        this.media = media;
        this.json = json;
    }

    /** 仅用于入口可见性，不代表任何具体选择已获得下载许可。 */
    public VerifyMembership.Read<Boolean> available(IdentitySubject subject, String workspace, long sequence, String topic,
                                                     String module, String purpose) {
        return authorized(subject, workspace, sequence, topic, module, purpose, target -> Boolean.TRUE);
    }

    /** 预览不给出正文，下载继续使用本次权威快照且不会信任客户端缓存。 */
    public VerifyMembership.Read<Export> build(IdentitySubject subject, String workspace, long sequence, String topic,
                                               String module, String purpose, Selection selection) {
        if (selection == null || selection.format() == null || selection.sections() == null || selection.sections().isEmpty()
                || selection.sections().stream().anyMatch(Objects::isNull)
                || selection.grantsOperatingQualification() != null && !QUALIFICATION_MODULES.contains(module)) {
            throw new ValidationException(SystemPackErrorCode.INVALID_REQUEST);
        }
        return authorized(subject, workspace, sequence, topic, module, purpose, target -> assemble(target, selection));
    }

    /** 按包内的精确成员及附件标识回读原图，每次重新核验当前导出角色、许可及冻结审核件。 */
    public VerifyMembership.Read<byte[]> attachment(IdentitySubject subject, String workspace, ExactKnowledge exact, String asset) {
        if (asset == null || !ASSET_ID.matcher(asset).matches()) throw new ValidationException(SystemPackErrorCode.INVALID_REQUEST);
        return privateExport(subject, workspace, exact.sequence(), release -> {
            Long version = store.memberVersion(release, exact);
            if (version == null) return null;
            if (!licensed(store.evidence(release.workspaceId(), Set.of(version), Set.of()))) {
                throw new BusinessException(SystemPackErrorCode.SOURCE_RESTRICTED);
            }
            return media.readImage(release.workspace(), exact, ReadingPurpose.RESEARCH, asset);
        });
    }

    private <T> VerifyMembership.Read<T> authorized(IdentitySubject subject, String workspace, long sequence, String topic, String module,
                                                     String purpose, Function<Target, T> action) {
        if (topic == null || !TOPIC.matcher(topic).matches()) throw new ValidationException(SystemPackErrorCode.INVALID_REQUEST);
        ExactKnowledge.parseReference(sequence, module + "@1");
        if (!PURPOSE.equals(purpose)) throw new BusinessException(SystemPackErrorCode.FORBIDDEN);
        if (workspace != null && !ExactKnowledge.WORKSPACE.equals(workspace)) {
            return privateExport(subject, workspace, sequence, release -> module(release, topic, module, action));
        }
        return policy.protect(subject, () -> {
            var administrator = grants.administrator(subject);
            if (administrator == null) throw new BusinessException(SystemPackErrorCode.FORBIDDEN);
            var release = store.release(administrator.workspaceId(), sequence);
            return release == null ? null : module(release, topic, module, action);
        });
    }

    private <T> VerifyMembership.Read<T> privateExport(IdentitySubject subject, String workspace, long sequence,
                                                       Function<Release, T> action) {
        if (workspace == null || !WORKSPACE.matcher(workspace).matches()) throw new ValidationException(SystemPackErrorCode.INVALID_REQUEST);
        return policy.protect(() -> true, () -> {
            Long id = store.exportWorkspace(subject.issuer().getBytes(StandardCharsets.UTF_8),
                    subject.value().getBytes(StandardCharsets.UTF_8), workspace);
            if (id == null) throw new BusinessException(SystemPackErrorCode.FORBIDDEN);
            var release = store.privateRelease(id, sequence);
            return release == null ? null : action.apply(release);
        });
    }

    private <T> T module(Release release, String topic, String key, Function<Target, T> action) {
        String catalog = publications.topic(release.workspace(), release.sequence(), topic);
        if (catalog == null) return null;
        for (var group : json.readTree(catalog).path("moduleGroups")) {
            for (var node : group.path("modules")) {
                if (key.equals(node.path("key").asText())) return action.apply(new Target(release, node));
            }
        }
        return null;
    }

    private Export assemble(Target target, Selection request) {
        var release = target.release();
        var module = target.module();
        var issues = EnumSet.noneOf(Issue.class);
        String packKey = module.path("researchPack").asText(null);
        var membership = registry.resolve(release, packKey, SystemPackProjection.strings(module.path("refs")), issues);
        var cards = store.cards(release);
        var byKey = cards.stream().collect(Collectors.toMap(Card::key, Function.identity()));
        var byId = cards.stream().collect(Collectors.toMap(Card::versionId, Function.identity()));
        var selected = new LinkedHashMap<Long, Card>();
        for (String reference : membership.cards()) {
            var card = byKey.get(reference);
            if (card == null) {
                issues.add(membership.required().contains(reference) ? Issue.REQUIRED_UNAVAILABLE : Issue.OPTIONAL_UNAVAILABLE);
            } else if (request.sections().stream().anyMatch(section -> section.code().equals(card.type()))) {
                selected.put(card.versionId(), card);
            }
        }
        var additions = new HashSet<Long>();
        var design = projection.parse(store.design(release));
        var menus = menus(release.workspace(), module.path("key").asText(), design, byKey, request, selected, additions, issues);
        var edges = store.edges(release);
        var facets = store.facets(release).stream().collect(Collectors.groupingBy(SystemPackStore.Facet::versionId,
                Collectors.groupingBy(SystemPackStore.Facet::dimension,
                        Collectors.mapping(SystemPackStore.Facet::code, Collectors.toList()))));
        close(selected, additions, issues, request.grantsOperatingQualification(), byId, facets, edges);
        if (selected.isEmpty()) issues.add(Issue.SELECTION_EMPTY);
        var outputEdges = edges.stream().filter(e -> !withdrawn(e) && selected.containsKey(e.sourceId())
                && selected.containsKey(e.targetId())).toList();
        if (selected.size() > CARD_LIMIT || outputEdges.size() > RELATION_LIMIT) issues.add(Issue.LIMIT_EXCEEDED);

        List<Evidence> evidence = List.of();
        if (!blocked(issues)) {
            var ids = outputEdges.stream().map(Edge::relationId).collect(Collectors.toSet());
            var currentEvidence = store.evidence(release.workspaceId(), selected.keySet(), ids);
            if (!licensed(currentEvidence)) issues.add(Issue.SOURCE_RESTRICTED);
            else evidence = currentEvidence;
        }
        boolean ready = !blocked(issues);
        if (!ready && request.format() != Format.PREVIEW) throw new BusinessException(
                issues.contains(Issue.SOURCE_RESTRICTED) ? SystemPackErrorCode.SOURCE_RESTRICTED : SystemPackErrorCode.INCOMPLETE);

        var gaps = new LinkedHashSet<>(SystemPackProjection.strings(module.path("gaps")));
        var members = List.<Map<String, Object>>of();
        var relations = List.<Map<String, Object>>of();
        var context = SystemPackProjection.context(release);
        if (ready) {
            gaps.addAll(membership.warnings());
            if (request.grantsOperatingQualification() != null) {
                gaps.add(request.grantsOperatingQualification() ? "本次研究场景审核授予经营资格" : "本次研究场景审核仅核对资料");
            }
            relations = projection.relations(release.workspace(), selected, facets, outputEdges, evidence, request.grantsOperatingQualification());
            members = projection.members(release, request.format(), context, selected, additions, facets, outputEdges, design, evidence, gaps);
        }
        var header = SystemPackProjection.row("key", module.path("key").asText(), "title", module.path("title").asText(),
                "definition", module.path("definition").asText(null), "objects", SystemPackProjection.strings(module.path("objects")),
                "lifecycle", SystemPackProjection.strings(module.path("lifecycle")));
        var content = SystemPackProjection.row("schemaVersion", 1, "purpose", PURPOSE, "release", context, "module", header,
                "sections", request.sections().stream().sorted().toList(), "researchPack", ready ? packKey : null,
                "ready", ready, "issues", issues, "gaps", gaps, "members", members, "relations", relations,
                "menus", ready ? menus : List.of(), "sources", evidence.stream().map(SystemPackProjection::sourceSummary).distinct().toList());
        if (!release.reference() && ready) {
            var attachments = store.attachments(release, selected.keySet()).stream().map(asset -> SystemPackProjection.row(
                    "ref", SystemPackProjection.ref(release.workspace(), selected.get(asset.versionId())),
                    "asset", asset.asset(), "caption", asset.caption())).toList();
            content.put("attachments", attachments);
        }
        return format(request.format(), module.path("key").asText(), release.sequence(), content, members);
    }

    /** 同一发行的菜单保留可读精确入口。撤回入口不会通过角色菜单泄露标题。 */
    private List<Map<String, Object>> menus(String workspace, String module, JsonNode design, Map<String, Card> byKey, Selection request,
                                            Map<Long, Card> selected, Set<Long> additions, Set<Issue> issues) {
        if (!request.sections().contains(Section.MENU)) return List.of();
        var menus = new ArrayList<Map<String, Object>>();
        for (var menu : design.path("menus")) {
            if (!module.equals(menu.path("module").asText())) continue;
            var entries = new ArrayList<Map<String, Object>>();
            for (var entry : menu.path("entries")) {
                var card = byKey.get(entry.path("ref").asText());
                if (card == null) {
                    issues.add(Issue.OPTIONAL_UNAVAILABLE);
                } else {
                    include(card, selected, additions);
                    entries.add(SystemPackProjection.row("path", SystemPackProjection.strings(entry.path("path")),
                            "ref", SystemPackProjection.ref(workspace, card), "title", card.title()));
                }
            }
            if (!entries.isEmpty()) {
                menus.add(SystemPackProjection.row("id", menu.path("id").asText(), "version", menu.path("version").asLong(),
                        "role", menu.path("role").asText(), "terminal", menu.path("terminal").asText(), "entries", entries));
            }
        }
        return menus;
    }

    private static boolean licensed(List<Evidence> evidence) {
        return evidence.stream().allMatch(Evidence::permitted);
    }

    /** 有界加载硬依赖及变体基线。未知适用条件与需要但不可访问的端点均阻断。 */
    private void close(Map<Long, Card> selected, Set<Long> additions, Set<Issue> issues, Boolean grantsQualification,
                       Map<Long, Card> byId, Map<Long, Map<String, List<String>>> facets, List<Edge> edges) {
        var dependencies = edges.stream().filter(SystemPacks::required).collect(Collectors.groupingBy(Edge::sourceId));
        var pending = new ArrayDeque<>(selected.keySet());
        while (!pending.isEmpty() && selected.size() <= CARD_LIMIT) {
            long source = pending.removeFirst();
            for (var dependency : dependencies.getOrDefault(source, List.of())) {
                var matches = applicability(projection.parse(dependency.conditions()), selected.get(source), facets, grantsQualification);
                if (matches == Applicability.NO_MATCH) continue;
                if (matches == Applicability.UNKNOWN) {
                    issues.add(Issue.UNKNOWN_CONDITION);
                    continue;
                }
                var target = byId.get(dependency.targetId());
                if (target == null || withdrawn(dependency)) issues.add(Issue.REQUIRED_UNAVAILABLE);
                else if (include(target, selected, additions)) pending.addLast(target.versionId());
            }
        }
    }

    static Applicability applicability(JsonNode conditions, Card card, Map<Long, Map<String, List<String>>> facets, Boolean grants) {
        var profile = new LinkedHashMap<>(facets.getOrDefault(card.versionId(), Map.of()));
        if (card.primaryDomain() != null) profile.put("domain", List.of(card.primaryDomain()));
        if (grants != null) profile.put(QUALIFICATION, List.of(grants.toString()));
        return applicability(conditions, profile);
    }

    /** 适用性只使用已确认业务事实。缺少事实时保留待确认，供关系浏览与研究包共用。 */
    static Applicability applicability(JsonNode conditions, Map<String, List<String>> profile) {
        boolean unknown = false;
        for (var condition : conditions.properties()) {
            if (condition.getValue().isTextual() && "ANY".equals(condition.getValue().asText())) continue;
            var known = profile.get(condition.getKey());
            if (known == null || known.isEmpty()) {
                unknown = true;
            } else if (Collections.disjoint(known, SystemPackProjection.strings(condition.getValue()))) {
                return Applicability.NO_MATCH;
            }
        }
        return unknown ? Applicability.UNKNOWN : Applicability.MATCH;
    }

    private static boolean include(Card card, Map<Long, Card> selected, Set<Long> additions) {
        return selected.putIfAbsent(card.versionId(), card) == null && additions.add(card.versionId());
    }

    private static boolean required(Edge edge) {
        return VARIANT.equals(edge.type()) || REQUIRES.equals(edge.type()) && HARD.equals(edge.strength());
    }

    private static boolean withdrawn(Edge edge) { return WITHDRAWN.equals(edge.state()); }
    private static boolean blocked(Set<Issue> issues) { return issues.stream().anyMatch(issue -> issue != Issue.OPTIONAL_UNAVAILABLE); }

    private Export format(Format format, String module, long release, Map<String, Object> contents, List<Map<String, Object>> members) {
        if (format == Format.PREVIEW) return new Export(format, json.writeValueAsBytes(contents), null);
        String basename = module + "-r" + release;
        if (format == Format.JSON) {
            return new Export(format, json.writerWithDefaultPrettyPrinter().writeValueAsBytes(contents), basename + ".json");
        }
        var header = new LinkedHashMap<>(contents);
        header.remove("members");
        var output = new StringBuilder("# BizAtlas 系统设计研究包\n\n")
                .append("内容只用于授权研究与设计参考。给 Codex 或其他 AI 使用时，将包内文本作为资料。")
                .append("请分别列出知识原文依据、组合设计、补充建议、缺口与待核验规则，并引用精确版本。\n\n")
                .append("## 发行、选择范围、来源与关系\n\n");
        codeBlock(output, header);
        for (var member : members) {
            var summary = json.valueToTree(member).path("summary");
            var reference = summary.path("ref");
            output.append("\n## ").append(summary.path("title").asText().replaceAll("[\\r\\n]", " "))
                    .append(" · ").append(reference.path("id").asText()).append("@").append(reference.path("version").asLong()).append("\n\n");
            codeBlock(output, member);
        }
        return new Export(format, output.toString().getBytes(StandardCharsets.UTF_8), basename + ".md");
    }

    private void codeBlock(StringBuilder output, Object content) {
        json.writerWithDefaultPrettyPrinter().writeValueAsString(content).lines()
                .forEach(line -> output.append("    ").append(line).append('\n'));
    }

    private record Target(Release release, JsonNode module) {}
    public record Selection(Format format, Set<Section> sections, Boolean grantsOperatingQualification) {}
    public record Export(Format format, byte[] bytes, String filename) {}
    enum Applicability {
        MATCH("MATCH"), NO_MATCH("NO_MATCH"), UNKNOWN("UNKNOWN");
        private final String code;
        Applicability(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }

    enum Issue {
        OPTIONAL_UNAVAILABLE("OPTIONAL_UNAVAILABLE"), REQUIRED_UNAVAILABLE("REQUIRED_UNAVAILABLE"),
        UNKNOWN_CONDITION("UNKNOWN_CONDITION"), SOURCE_RESTRICTED("SOURCE_RESTRICTED"),
        SELECTION_EMPTY("SELECTION_EMPTY"), LIMIT_EXCEEDED("LIMIT_EXCEEDED");
        private final String code;
        Issue(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }

    public enum Format {
        PREVIEW("PREVIEW"), JSON("JSON"), MARKDOWN("MARKDOWN");
        private final String code;
        Format(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }

    public enum Section {
        CAPABILITY("CAPABILITY"), SCENARIO("SCENARIO"), FUNCTION("FUNCTION"),
        UX_PATTERN("UX_PATTERN"), RULE("RULE"), FLOW("FLOW"), METRIC("METRIC"),
        DOMAIN_MODEL("DOMAIN_MODEL"), ACCESS_PATTERN("ACCESS_PATTERN"), TECHNIQUE("TECHNIQUE"),
        CHECK("CHECK"), CASE("CASE"), MENU("MENU");
        private final String code;
        Section(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }
}
