package bizatlas.knowledge;

import java.util.*;

import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import bizatlas.common.ApiError;

import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.string;

/** 用同一发行的实际可读成员、菜单与证据审计模块，数量不代替深度走查。 */
@Service
final class ModuleCompleteness {
    private static final List<String> CORE = List.of("SCENARIO", "FUNCTION", "MENU", "UX_PATTERN");
    private static final List<String> SECTIONS = List.of("OVERVIEW", "CAPABILITY", "SCENARIO", "CASE", "FUNCTION",
            "MENU", "UX_PATTERN", "FLOW", "RULE", "METRIC", "DOMAIN_MODEL", "ACCESS_PATTERN", "TECHNIQUE",
            "CHECK", "DEPENDENCIES", "VISUAL", "SOURCE");
    private static final Set<String> REFERENCE_MODULES = Set.of("module.b-end.list", "module.b-end.form", "module.b-end.detail");
    private static final Set<RelationType> RELATION_TYPES = EnumSet.of(RelationType.RELATED_TO, RelationType.REFERENCES,
            RelationType.REQUIRES, RelationType.REALIZED_BY, RelationType.HAS_SCENARIO);
    private static final Map<String, String> REFERENCE_EXCEPTIONS = Map.of(
            "MENU", "此模块提供跨业务页面模式。菜单和终端入口由采用它的具体系统维护。",
            "METRIC", "此模块提供页面模式。运营指标由使用该页面的具体业务定义。");
    private static final List<String> DESIGN = List.of("OVERVIEW", "CAPABILITY", "SCENARIO", "CASE", "FUNCTION",
            "MENU", "UX_PATTERN", "FLOW", "RULE", "VISUAL", "SOURCE");
    private static final List<String> ENGINEERING = List.of("METRIC", "DOMAIN_MODEL", "ACCESS_PATTERN", "TECHNIQUE", "CHECK", "DEPENDENCIES");

    enum Status { UNBUILT, BASIC, PARTIAL, DESIGN_READY, ENGINEERING_READY, UNVERIFIED }
    enum State { PRESENT, MISSING, UNASSESSED, RELATED_UNLINKED, REUSABLE_OTHER_DOMAIN, PACK_ONLY, UNREADABLE, NOT_APPLICABLE }
    enum Pack { LINKED, UNRESOLVED, NOT_LINKED }
    enum Concern { SINGLE_REFERENCE, SCENARIO_COVERAGE, FUNCTION_DETAIL, DESIGN_DETAIL, RULE_AND_EXCEPTION,
        CASE_AND_VALUE, VISUAL_SUPPORT, SOURCE_DIVERSITY, ASSEMBLY, DISPLAY, DOMAIN_REVIEW }
    enum Basis { RELEASE_SIGNAL, EDITOR_REVIEW }
    record Candidate(AtlasRead.Ref ref, String title) {}
    record Section(String key, long count, boolean expected, State state, String note, List<Candidate> candidates) {}
    record Evidence(long publicSources, long supportedE1, long supportedE2) {}
    record Finding(Concern concern, Basis basis, String note, List<Candidate> references) {}
    record Module(String key, String title, String topic, String topicTitle, String domain, String depth,
                  long knowledge, int coreEmpty, long plannedRelated, long plannedInDomain, long unreadableRefs,
                  Pack pack, Status status, Evidence evidence, List<Section> sections, List<String> gaps, List<Finding> findings) {}
    record Report(AtlasRead.Context release, int topics, long plannedNodes, List<Module> modules) {}
    private record Citation(String source, String publisher, String claim, String level, boolean supports) {}

    private final ExploreRead explore;
    private final AtlasMapper mapper;
    private final ResearchPackRegistry packs;

    ModuleCompleteness(ExploreRead explore, AtlasMapper mapper, ResearchPackRegistry packs) {
        this.explore = explore;
        this.mapper = mapper;
        this.packs = packs;
    }

    /** 已审定的页面模式例外适用于这三个共享参考入口，并且仍向读者说明责任归属。 */
    static Map<String, String> inapplicable(String key) {
        return REFERENCE_MODULES.contains(key) ? REFERENCE_EXCEPTIONS : Map.of();
    }

    Report read(AtlasRead.View view) {
        if (!view.space.admin()) throw ApiError.forbidden();
        if (view.context == null || view.channel != ReleaseChannel.EXPLORE) throw ApiError.missing();
        var sources = sources(view);
        var neighbors = neighbors(view);
        Long seedRelease = mapper.researchBase(view.manifest, view.space.id());
        var topics = fields(view.catalog().path("topics"));
        var modules = new ArrayList<Module>();
        long planned = 0;
        for (var topic : topics) {
            for (var domain : fields(topic.getValue().path("domains"))) {
                planned += planned(domain.getValue().path("groups"), Set.of(), true);
            }
            for (var group : topic.getValue().path("moduleGroups")) {
                for (var module : group.path("modules")) {
                    modules.add(module(view, topic.getKey(), topic.getValue(), module, seedRelease, sources, neighbors));
                }
            }
        }
        modules.sort(Comparator.comparing(Module::topic).thenComparing(Module::key));
        return new Report(view.context, topics.size(), planned, List.copyOf(modules));
    }

    private Module module(AtlasRead.View view, String topic, JsonNode topicConfig, JsonNode module,
                          Long seedRelease, Map<Long, Set<Citation>> sources, Map<Long, Set<Long>> neighbors) {
        var summary = explore.moduleSummary(view, module);
        var overview = explore.moduleOverview(view, module, summary);
        String key = textField(module, "key");
        String domain = textField(module, "domain");
        var members = explore.moduleMembers(view, module);
        var versions = new HashSet<Long>();
        var visibleRefs = new HashSet<String>();
        var counts = new HashMap<String, Long>();
        var sourceRefs = new HashSet<String>();
        var publishers = new HashSet<String>();
        var e1 = new HashSet<String>();
        var e2 = new HashSet<String>();
        for (var card : members) {
            long id = number(card, "vid");
            versions.add(id);
            visibleRefs.add(string(card, "id") + "@" + number(card, "version"));
            String type = string(card, "type");
            counts.merge(type, 1L, Long::sum);
            for (var citation : sources.getOrDefault(id, Set.of())) {
                sourceRefs.add(citation.source());
                if (citation.supports()) {
                    if (citation.publisher() != null && !citation.publisher().isBlank()) publishers.add(citation.publisher());
                    if (EvidenceLevel.E1.matches(citation.level())) e1.add(id + ":" + citation.claim());
                    if (EvidenceLevel.E2.matches(citation.level())) e2.add(id + ":" + citation.claim());
                }
            }
            var example = view.reading(card).path("example");
            if (example.has("illustration") || example.has("comparison") || example.has("funnel")
                    || example.has("hybridBilling") || view.designSample(card).has("prototype")) counts.merge("VISUAL", 1L, Long::sum);
        }
        counts.put("SOURCE", (long) sourceRefs.size());
        counts.put("OVERVIEW", overview.get("description") == null ? 0L : 1L);
        counts.put("MENU", size(overview.get("menus")));
        counts.put("DEPENDENCIES", size(overview.get("dependencies")));

        var reusable = new TreeSet<Long>();
        versions.forEach(vid -> reusable.addAll(neighbors.getOrDefault(vid, Set.of())));
        reusable.removeAll(versions);
        String packKey = textField(module, "researchPack");
        var pack = packKey == null ? null : packs.auditLink(view, seedRelease, packKey);
        var packCards = pack == null ? List.<Map<String, Object>>of() : pack.references().stream()
                .filter(ref -> !visibleRefs.contains(ref)).sorted().map(view::byExactRef).filter(Objects::nonNull).toList();
        var exceptions = inapplicable(key);
        long unreadable = module.path("refs").size() - members.size();
        boolean unavailable = unreadable > 0 && members.isEmpty();
        String depth = (String) summary.get("depth");
        var expected = new HashSet<>(DESIGN);
        // D3 已承诺研发可复用。D1/D2 尚未确定的研发栏目需要保留实际适用性判断。
        if ("D3".equals(depth)) expected.addAll(ENGINEERING);
        var sections = SECTIONS.stream().map(section -> section(view, section, domain, counts, reusable, exceptions,
                expected.contains(section) && !exceptions.containsKey(section), unavailable, packCards)).toList();
        int coreEmpty = (int) sections.stream().filter(section -> CORE.contains(section.key())
                && section.count() == 0 && section.state() != State.NOT_APPLICABLE).count();
        Status status = status(members.size(), unreadable, counts, sections, depth);
        var nodes = topicConfig.path("domains").path(domain).path("groups");
        return new Module(key, textField(module, "title"), topic, textField(topicConfig, "title"), domain, depth, members.size(),
                coreEmpty, planned(nodes, visibleRefs, false), planned(nodes, Set.of(), true), unreadable,
                pack == null ? Pack.NOT_LINKED : pack.resolved() ? Pack.LINKED : Pack.UNRESOLVED,
                status, new Evidence(sourceRefs.size(), e1.size(), e2.size()), sections, strings(module.path("gaps")),
                findings(view, key, members.size(), publishers, sections, visibleRefs));
    }

    /** 数量和可见性只给出复查线索。已非空栏目的内容充分性由带精确引用的编辑走查维护。 */
    private List<Finding> findings(AtlasRead.View view, String key, int count, Set<String> publishers,
                                   List<Section> sections, Set<String> visibleRefs) {
        var result = new ArrayList<Finding>();
        var editorial = new HashSet<Concern>();
        for (var assessment : view.design().path("teaching").path("completeness").path(key)) {
            var refs = strings(assessment.path("refs"));
            if (refs.isEmpty() || !visibleRefs.containsAll(refs)) continue;
            var concern = Concern.valueOf(textField(assessment, "concern"));
            editorial.add(concern);
            result.add(new Finding(concern, Basis.EDITOR_REVIEW, textField(assessment, "note"), refs.stream()
                    .map(view::byExactRef).map(card -> new Candidate(view.ref(card), string(card, "title"))).toList()));
        }
        if (count == 0) return List.copyOf(result);
        if (count == 1) signal(result, editorial, Concern.SINGLE_REFERENCE, "本发行只有一项可读知识，请按模块职责核对关键任务。");
        if (publishers.size() <= 1) signal(result, editorial, Concern.SOURCE_DIVERSITY,
                publishers.isEmpty() ? "当前未找到直接支持陈述的可披露来源。" : "当前直接证据集中在同一发布方，核对是否需要互补来源。");
        for (var section : sections) {
            if (section.state() == State.RELATED_UNLINKED || section.state() == State.REUSABLE_OTHER_DOMAIN || section.state() == State.PACK_ONLY) {
                signal(result, editorial, Concern.ASSEMBLY, "栏目核对列出了可查候选。先确认其业务职责及引用的适用范围。");
            }
            if (section.state() != State.MISSING) continue;
            switch (section.key()) {
                case "SCENARIO" -> signal(result, editorial, Concern.SCENARIO_COVERAGE, "缺少可查业务场景，用实际角色和触发条件复查。");
                case "FUNCTION" -> signal(result, editorial, Concern.FUNCTION_DETAIL, "缺少可查系统功能，用操作、归属和结果复查。");
                case "MENU", "UX_PATTERN" -> signal(result, editorial, Concern.DESIGN_DETAIL, "缺少岗位菜单或页面，用入口、字段及反馈复查。");
                case "RULE" -> signal(result, editorial, Concern.RULE_AND_EXCEPTION, "缺少可查判断规则，用正常及异常路径复查。");
                case "CASE" -> signal(result, editorial, Concern.CASE_AND_VALUE, "缺少可查业务案例，用运营任务和结果复查。");
                case "VISUAL" -> signal(result, editorial, Concern.VISUAL_SUPPORT, "缺少可查图、数据对照或交互原型，复查哪些任务难以理解。");
                default -> { }
            }
        }
        return List.copyOf(result);
    }

    private void signal(List<Finding> result, Set<Concern> registered, Concern concern, String note) {
        if (registered.add(concern)) result.add(new Finding(concern, Basis.RELEASE_SIGNAL, note, List.of()));
    }

    private Section section(AtlasRead.View view, String key, String domain, Map<String, Long> counts,
                            Set<Long> reusable, Map<String, String> exceptions, boolean expected, boolean unavailable,
                            List<Map<String, Object>> packCards) {
        long count = counts.getOrDefault(key, 0L);
        if (count > 0) return new Section(key, count, expected, State.PRESENT, null, List.of());
        if (exceptions.containsKey(key)) return new Section(key, 0, false, State.NOT_APPLICABLE, exceptions.get(key), List.of());
        if (unavailable) return new Section(key, 0, expected, State.UNREADABLE, null, List.of());
        var selections = packCards.stream().filter(card -> key.equals(card.get("type"))).limit(3).toList();
        if (!selections.isEmpty()) return new Section(key, 0, expected, State.PACK_ONLY, null,
                selections.stream().map(card -> new Candidate(view.ref(card), string(card, "title"))).toList());
        var related = reusable.stream().map(view.index()::get).filter(Objects::nonNull)
                .filter(card -> key.equals(card.get("type"))).limit(3).toList();
        if (!related.isEmpty()) {
            State state = related.stream().anyMatch(card -> domain.equals(view.classification(card).get("primaryDomain")))
                    ? State.RELATED_UNLINKED : State.REUSABLE_OTHER_DOMAIN;
            return new Section(key, 0, expected, state, null,
                    related.stream().map(card -> new Candidate(view.ref(card), string(card, "title"))).toList());
        }
        return new Section(key, 0, expected, expected ? State.MISSING : State.UNASSESSED, null, List.of());
    }

    private Status status(int count, long unreadable, Map<String, Long> counts, List<Section> sections, String depth) {
        if (unreadable > 0) return Status.UNVERIFIED;
        if (count == 0) return Status.UNBUILT;
        // 栏目齐备和既有深度验收须同时成立。无深度证据的模块继续保留部分覆盖。
        boolean design = sections.stream().noneMatch(section -> DESIGN.contains(section.key())
                && section.expected() && section.count() == 0);
        if (design && "D3".equals(depth)
                && ENGINEERING.stream().allMatch(key -> counts.getOrDefault(key, 0L) > 0)) return Status.ENGINEERING_READY;
        if (design && Set.of("D2", "D3").contains(Objects.requireNonNullElse(depth, ""))) return Status.DESIGN_READY;
        return count == 1 || "D1".equals(depth) ? Status.BASIC : Status.PARTIAL;
    }

    private long planned(JsonNode nodes, Set<String> refs, boolean related) {
        long count = 0;
        for (var node : nodes) {
            boolean belongs = related || refs.contains(Objects.requireNonNullElse(textField(node, "ref"), ""));
            if (belongs && "PLANNED".equals(textField(node, "status"))) ++count;
            count += planned(node.path("children"), refs, belongs);
        }
        return count;
    }

    private Map<Long, Set<Citation>> sources(AtlasRead.View view) {
        var result = new HashMap<Long, Set<Citation>>();
        if (view.index().isEmpty()) return result;
        // 沿用研究包的证据披露规则，只汇总已授权且实际能引出的来源。
        for (var evidence : mapper.exportEvidence(view.space.id(), view.index().keySet(), Set.of())) {
            Object allowed = evidence.get("permitted");
            if (Boolean.TRUE.equals(allowed) || allowed instanceof Number n && n.intValue() == 1) {
                result.computeIfAbsent(number(evidence, "cardVid"), ignored -> new HashSet<>())
                        .add(new Citation(evidence.get("sourceKey") + "@" + evidence.get("sourceVersion"),
                                string(evidence, "publisher"), string(evidence, "claimKey"), string(evidence, "claimLevel"),
                                "SUPPORTS".equals(evidence.get("stance"))));
            }
        }
        return result;
    }

    private Map<Long, Set<Long>> neighbors(AtlasRead.View view) {
        var result = new HashMap<Long, Set<Long>>();
        for (var edge : view.edges()) {
            if (!RELATION_TYPES.contains(RelationType.fromCode(edge.get("type")))) continue;
            long source = number(edge, "sourceVid");
            long target = number(edge, "targetVid");
            result.computeIfAbsent(source, ignored -> new HashSet<>()).add(target);
            result.computeIfAbsent(target, ignored -> new HashSet<>()).add(source);
        }
        return result;
    }

    private long size(Object values) {
        return values instanceof Collection<?> rows ? rows.size() : 0;
    }
}
