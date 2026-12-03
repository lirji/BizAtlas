package bizatlas.projectcontext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import bizatlas.projectcontext.ProjectContext.Choice;
import bizatlas.projectcontext.ProjectContext.Decision;

import static bizatlas.projectcontext.ProjectContext.Decision.OPTIONAL;
import static bizatlas.projectcontext.ProjectContext.Decision.RECOMMENDED;
import static bizatlas.projectcontext.ProjectContext.Decision.REQUIRED;
import static bizatlas.projectcontext.ProjectContext.Decision.UNCONFIRMED;

/** 两版规划共用的研究推荐。调用方先按当前授权提供固定发行的模块成员和依赖。 */
public final class ProjectRecommendations {
    private static final int MAX_RESULTS = 12;
    private static final Pattern CLAUSES = Pattern.compile("[，,。；;！？\\r\\n]+");
    private static final Pattern EXCLUSION = Pattern.compile("不需要|不包含|不支持|不考虑|无需|不做|排除|不含|不接入");
    private static final String RETRIEVAL_MODULE = "module.discovery.retrieval";
    private static final String RETRIEVAL_SHORT_TERM = "召回";
    private static final String CAPABILITY = "CAPABILITY";
    private static final String HARD_DEPENDENCY = "HARD";
    private static final String CONFLICTING_SCOPE = "需求同时提及纳入与排除的对象，请核对具体适用范围";

    private ProjectRecommendations() {}

    /** 项目简报只用于打分和解释，推荐不会更改当前项目，也不会确认正式选型。 */
    public static Advice recommend(long release, ProjectContext brief, List<Module> modules, List<Requirement> requirements,
                                   Function<String, List<String>> aliases) {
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
            var vocabulary = module.vocabulary(aliases.apply(module.key()));
            var terms = vocabulary.stream().filter(term -> module.matches(positive, term)).toList();
            boolean mentionsExclusion = vocabulary.stream().anyMatch(term -> module.matches(negative, term));
            if (terms.isEmpty()) {
                if (mentionsExclusion) excluded.add(module.key());
                continue;
            }
            var gaps = new ArrayList<>(module.gaps());
            if (mentionsExclusion) gaps.add(CONFLICTING_SCOPE);
            var evidence = module.members().stream().sorted(Comparator.comparing(member -> !CAPABILITY.equals(member.type())))
                    .limit(3).map(Member::evidence).toList();
            var decision = mentionsExclusion ? UNCONFIRMED : classify(module, positive, terms);
            matched.add(new Candidate(module.choice(decision), module.title(), module.scope(), terms, evidence, gaps));
        }
        matched.sort(Comparator.<Candidate>comparingInt(item -> item.matched().size()).reversed().thenComparing(Candidate::title));
        var top = matched.stream().limit(MAX_RESULTS).toList();
        var active = new HashSet<String>();
        brief.systems().forEach(choice -> active.add(choice.module()));
        top.forEach(candidate -> active.add(candidate.choice().module()));
        return new Advice(release, top, dependencies(requirements, modules, active, excluded),
                modules.stream().filter(module -> excluded.contains(module.key())).map(Module::title).toList());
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

    private static List<Dependency> dependencies(List<Requirement> requirements, List<Module> modules, Set<String> active, Set<String> excluded) {
        var membership = new HashMap<Reference, List<Module>>();
        modules.forEach(module -> module.members().forEach(member ->
                membership.computeIfAbsent(member.evidence().ref(), ignored -> new ArrayList<>()).add(module)));
        var deps = new ArrayList<Dependency>();
        for (var edge : requirements) {
            boolean inScope = membership.getOrDefault(edge.source().ref(), List.of()).stream().anyMatch(module -> active.contains(module.key()));
            if (!inScope) continue;
            var targets = membership.getOrDefault(edge.target().ref(), List.of());
            // 同一或已选系统内的关系留在系统详情中，推荐只提示尚未覆盖的跨系统依赖。
            if (targets.isEmpty() || targets.stream().anyMatch(module -> active.contains(module.key()) && !excluded.contains(module.key()))) continue;
            boolean excludedTarget = targets.stream().allMatch(module -> excluded.contains(module.key()));
            var choices = targets.stream().filter(module -> !excluded.contains(module.key())).map(module -> module.choice(UNCONFIRMED)).toList();
            deps.add(new Dependency(edge.source(), edge.target(), choices, edge.reason(), edge.strength(), edge.conditions(), excludedTarget));
        }
        // 排除范围冲突优先，其次提示强依赖。保持同级关系来自发行的次序。
        deps.sort(Comparator.comparing((Dependency edge) -> !edge.conflictsWithScope()).thenComparing(edge -> !HARD_DEPENDENCY.equals(edge.strength())));
        return deps.stream().limit(MAX_RESULTS).toList();
    }

    public record Reference(String workspace, String id, long version) {}
    public record Evidence(Reference ref, String title) {}
    public record Member(Evidence evidence, String type) {}

    /** 成员按冻结目录的顺序提供，调用方只可填充同一发行当前可读的精确知识。 */
    public record Module(String topic, String key, String title, String scope, List<Member> members, List<String> gaps) {
        private Choice choice(Decision decision) { return new Choice(topic, key, decision); }

        private List<String> vocabulary(List<String> aliases) {
            var words = new LinkedHashSet<>(aliases);
            words.add(title);
            return List.copyOf(words);
        }

        /** 单独提到召回才匹配搜索短词，避免把老客或商品召回误当成搜索选型。 */
        private boolean matches(List<String> clauses, String term) {
            return RETRIEVAL_MODULE.equals(key) && RETRIEVAL_SHORT_TERM.equals(term)
                    ? clauses.stream().map(String::strip).anyMatch(term::equals) : mentions(clauses, term);
        }
    }

    /** 输入只包含由调用方筛过的 REQUIRES 关系，保留原条件结构供输出解释。 */
    public record Requirement(Evidence source, Evidence target, String reason, String strength, Object conditions) {}
    public record Candidate(Choice choice, String title, String scope, List<String> matched, List<Evidence> evidence, List<String> gaps) {}
    public record Dependency(Evidence source, Evidence target, List<Choice> candidates, String reason,
                             String strength, Object conditions, boolean conflictsWithScope) {}
    public record Advice(long release, List<Candidate> candidates, List<Dependency> dependencies, List<String> excluded) {}
}
