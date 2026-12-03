package bizatlas.planning;

import java.util.*;
import java.util.regex.Pattern;

import bizatlas.catalog.BusinessVocabulary;
import bizatlas.knowledge.AtlasRead;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContext.Choice;
import bizatlas.projectcontext.ProjectContext.Decision;

import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.string;
import static bizatlas.projectcontext.ProjectContext.Decision.*;

/** 从固定发行的可读模块和关系推导研究选型，用户输入始终保留在当前服务内。 */
final class ProjectAdvisor {
    private static final int MAX_RESULTS = 12;
    private static final Pattern CLAUSES = Pattern.compile("[，,。；;！？\r\n]+");
    private static final Pattern EXCLUSION = Pattern.compile("不需要|不包含|不支持|不考虑|无需|不做|排除|不含|不接入");
    private static final String RETRIEVAL_MODULE = "module.discovery.retrieval";
    private static final String RETRIEVAL_SHORT_TERM = "召回";


    record Evidence(AtlasRead.Ref ref, String title) {}
    record Candidate(Choice choice, String title, String scope, List<String> matched, List<Evidence> evidence, List<String> gaps) {}
    record Dependency(Evidence source, Evidence target, List<Choice> candidates, String reason,
                      String strength, Object conditions, boolean conflictsWithScope) {}
    record Advice(long release, List<Candidate> candidates, List<Dependency> dependencies, List<String> excluded) {}
    private record Module(String topic, String key, String title, String scope, List<Map<String, Object>> members, List<String> gaps) {
        Choice choice(Decision decision) { return new Choice(topic, key, decision); }
        List<String> vocabulary() {
            var words = new LinkedHashSet<>(BusinessVocabulary.aliases(key));
            words.add(title);
            return List.copyOf(words);
        }

        /** 保留独立搜索短词，避免把商品召回或召回老客当成搜索选型。 */
        boolean matches(List<String> clauses, String term) {
            return RETRIEVAL_MODULE.equals(key) && RETRIEVAL_SHORT_TERM.equals(term)
                    ? clauses.stream().map(String::strip).anyMatch(term::equals) : mentions(clauses, term);
        }
    }

    private ProjectAdvisor() {}

    /** 以项目简报对照发行内可读的系统及依赖。用户排除项保留为决策记录，下游依赖据此计算。 */
    static Advice recommend(AtlasRead.View view, long release, ProjectContext brief) {
        var modules = modules(view);
        var positive = new ArrayList<String>();
        var negative = new ArrayList<String>();
        String premise = String.join("，", brief.goal(), brief.background(), brief.industry(), brief.mode(), brief.terminal(), brief.role());
        for (String clause : CLAUSES.split(premise.toLowerCase(Locale.ROOT))) {
            var exclusion = EXCLUSION.matcher(clause);
            if (exclusion.find()) {
                positive.add(clause.substring(0, exclusion.start()));
                negative.add(clause.substring(exclusion.end()));
            } else {
                positive.add(clause);
            }
        }
        var excluded = new LinkedHashSet<String>();
        var matched = new ArrayList<Candidate>();
        for (Module module : modules) {
            var terms = module.vocabulary().stream().filter(term -> module.matches(positive, term)).toList();
            boolean mentionsExclusion = module.vocabulary().stream().anyMatch(term -> module.matches(negative, term));
            if (terms.isEmpty()) {
                if (mentionsExclusion) excluded.add(module.key());
                continue;
            }
            var gaps = new ArrayList<>(module.gaps());
            if (mentionsExclusion) gaps.add("需求同时提及纳入与排除的对象，请核对具体适用范围");
            var evidence = module.members().stream()
                    .sorted(Comparator.comparing(card -> !"CAPABILITY".equals(card.get("type"))))
                    .limit(3).map(card -> evidence(view, card)).toList();
            var decision = mentionsExclusion ? UNCONFIRMED : classify(module, positive, terms);
            matched.add(new Candidate(module.choice(decision), module.title(), module.scope(), terms, evidence, gaps));
        }
        matched.sort(Comparator.<Candidate>comparingInt(item -> item.matched().size()).reversed().thenComparing(Candidate::title));
        var top = matched.stream().limit(MAX_RESULTS).toList();
        var active = new HashSet<String>();
        brief.systems().forEach(choice -> active.add(choice.module()));
        top.forEach(candidate -> active.add(candidate.choice().module()));
        var dependencies = dependencies(view, modules, active, excluded);
        return new Advice(release, top, dependencies, modules.stream().filter(m -> excluded.contains(m.key())).map(Module::title).toList());
    }

    private static Decision classify(Module module, List<String> clauses, List<String> matches) {
        var related = clauses.stream().filter(clause -> matches.stream().anyMatch(term -> module.matches(List.of(clause), term))).toList();
        if (related.stream().anyMatch(clause -> clause.contains("必须") || clause.contains("必选"))) return REQUIRED;
        if (related.stream().anyMatch(clause -> clause.contains("可选") || clause.contains("以后再做"))) return OPTIONAL;
        return RECOMMENDED;
    }

    private static boolean mentions(List<String> clauses, String label) {
        String term = label.toLowerCase(Locale.ROOT);
        if (term.matches("[a-z0-9]+")) {
            var token = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(term) + "(?![a-z0-9])");
            return clauses.stream().anyMatch(clause -> token.matcher(clause).find());
        }
        return clauses.stream().anyMatch(clause -> clause.contains(term));
    }

    private static List<Module> modules(AtlasRead.View view) {
        var modules = new ArrayList<Module>();
        for (var topic : fields(view.catalog().path("topics"))) {
            for (var group : topic.getValue().path("moduleGroups")) {
                for (var module : group.path("modules")) {
                    var members = new ArrayList<Map<String, Object>>();
                    for (var ref : module.path("refs")) {
                        var member = view.byExactRef(ref.asText());
                        if (member != null) members.add(member);
                    }
                    if (!members.isEmpty()) {
                        var gaps = new ArrayList<String>();
                        module.path("gaps").forEach(gap -> gaps.add(gap.asText()));
                        modules.add(new Module(topic.getKey(), textField(module, "key"), textField(module, "title"), module.path("definition").asText(""), members, gaps));
                    }
                }
            }
        }
        return modules;
    }

    private static List<Dependency> dependencies(AtlasRead.View view, List<Module> modules, Set<String> active, Set<String> excluded) {
        var membership = new HashMap<Long, List<Module>>();
        modules.forEach(module -> module.members().forEach(card ->
                membership.computeIfAbsent(number(card, "vid"), ignored -> new ArrayList<>()).add(module)));
        var deps = new ArrayList<Dependency>();
        for (var edge : view.edges()) {
            if (!"REQUIRES".equals(edge.get("type"))) continue;
            long from = number(edge, "sourceVid");
            long to = number(edge, "targetVid");
            boolean inScope = membership.getOrDefault(from, List.of()).stream().anyMatch(m -> active.contains(m.key()));
            if (!inScope) continue;
            var targets = membership.getOrDefault(to, List.of());
            // 已选系统内部的关系仍在系统详情可见。此处提示尚无覆盖的跨系统依赖。
            if (targets.isEmpty() || targets.stream().anyMatch(m -> active.contains(m.key()) && !excluded.contains(m.key()))) continue;
            var source = view.versionRecord(from);
            var target = view.versionRecord(to);
            if (source == null || target == null) continue;
            boolean excludedTarget = targets.stream().allMatch(m -> excluded.contains(m.key()));
            var choices = targets.stream().filter(m -> !excluded.contains(m.key())).map(m -> m.choice(UNCONFIRMED)).toList();
            Object conditions = edge.get("conditions") == null ? null : view.decode(edge.get("conditions"));
            deps.add(new Dependency(evidence(view, source), evidence(view, target), choices, string(edge, "reason"),
                    string(edge, "strength"), conditions, excludedTarget));
        }
        // 显式排除造成的冲突优先，其次显示强依赖。弱依赖及适用条件始终保留。
        deps.sort(Comparator.comparing((Dependency edge) -> !edge.conflictsWithScope()).thenComparing(edge -> !"HARD".equals(edge.strength())));
        return deps.stream().limit(MAX_RESULTS).toList();
    }

    private static Evidence evidence(AtlasRead.View view, Map<String, Object> card) {
        return new Evidence(view.ref(card), string(card, "title"));
    }
}
