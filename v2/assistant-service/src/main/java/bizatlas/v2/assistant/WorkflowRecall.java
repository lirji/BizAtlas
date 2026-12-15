package bizatlas.v2.assistant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 普通本机问答在规划交接或判断发布生效时，从同一次词法搜索提取至多一张流程或规则卡。
 * 语义键只用于排序，正文与权限由当前精确发行的权威回执复核。
 */
final class WorkflowRecall {
    /** 普通本机问答单次检索的候选上限，最终取证和披露预算独立。 */
    static final int COMPANION_WINDOW = 10;
    private static final Pattern PROCEDURE = Pattern.compile("流程|步骤|泳道|交接|分工");
    private static final Pattern PROCEDURE_REQUEST = Pattern.compile("范围|方案|设计|梳理|操作页|列出|顺序|各环节|哪些步骤");
    private static final String FLOW_PREFIX = "flow.";
    private static final String CASE_PREFIX = "case.";
    private static final Pattern SEMANTIC_KEY = Pattern.compile("[a-z][a-z0-9-]*\\.([a-z][a-z0-9-]*)\\.([a-z0-9.-]+)@[0-9]+");

    private WorkflowRecall() {}

    /** 缺少规则或流程时，只用同一业务主题的候补替换低位场景或案例，保留已选规则、指标及首卡。 */
    static List<String> companion(List<String> ranked, int limit) {
        var original = ranked.stream().limit(limit).toList();
        if (original.isEmpty() || ranked.size() <= limit) return original;
        int replace = original.size() - 1;
        while (replace > 0 && !original.get(replace).startsWith("scn.") && !original.get(replace).startsWith(CASE_PREFIX)) {
            replace--;
        }
        if (replace == 0) return original;
        for (String kind : List.of("rule.", FLOW_PREFIX)) {
            if (original.stream().anyMatch(ref -> ref.startsWith(kind))) continue;
            for (int i = limit; i < Math.min(COMPANION_WINDOW, ranked.size()); i++) {
                var candidate = ranked.get(i);
                if (!candidate.startsWith(kind)) continue;
                var key = SemanticKey.parse(candidate);
                if (key == null || key.terms().size() < 2) continue;
                // 同域同主题须由保留的卡片提供锚点，不能用被淘汰的案例自证相关。
                var selected = new ArrayList<>(original);
                selected.remove(replace);
                if (selected.stream().map(SemanticKey::parse).anyMatch(key::equals)) {
                    selected.add(candidate);
                    return List.copyOf(selected);
                }
            }
        }
        return original;
    }

    /** 同时要求过程及其规划或操作范围，单独提到流程、页面或交接时沿用原检索顺序。 */
    static boolean requested(String question) {
        return PROCEDURE.matcher(question).find() && PROCEDURE_REQUEST.matcher(question).find()
                && !HandoffRecall.schedulingHandoff(question, ConversationGraph.systems(question));
    }

    /** 发布结果与目标版本有冲突时，允许从同一次检索找准入规则。排程交接仍走专用路径。 */
    static boolean releaseRequested(String question) {
        return (question.contains("发布") || question.contains("扩量"))
                && (question.contains("灰度") || question.contains("回滚") || question.contains("上线"))
                && (question.contains("旧版") || question.contains("不一致") || question.contains("未生效"))
                && !HandoffRecall.schedulingHandoff(question, ConversationGraph.systems(question));
    }

    /** 首批已有发布流程但无规则时，仅用同主题的生效门禁替换低位检查清单，保留首位与流程原文。 */
    static List<String> selectRelease(List<String> ranked, int limit) {
        var original = ranked.stream().limit(limit).toList();
        if (original.isEmpty() || ranked.size() <= limit || original.stream().anyMatch(ref -> ref.startsWith("rule."))) {
            return original;
        }
        String fallback = ranked.get(limit);
        var rule = SemanticKey.parse(fallback);
        var first = SemanticKey.parse(original.getFirst());
        if (!fallback.startsWith("rule.") || rule == null || first == null || !first.domain().equals(rule.domain())
                || !rule.liveGate() || original.stream().filter(ref -> ref.startsWith(FLOW_PREFIX))
                        .map(SemanticKey::parse).noneMatch(rule::matchesReleaseFlow)) return original;
        for (int index = original.size() - 1; index > 0; index--) {
            if (original.get(index).startsWith("check." + rule.domain() + ".")) {
                var selected = new ArrayList<>(original);
                selected.set(index, fallback);
                return List.copyOf(selected);
            }
        }
        return original;
    }

    /** 首批已有流程或后备缺少业务锚点时保持原序。仅替换最低排名案例，保留首位知识。 */
    static List<String> select(List<String> ranked, int limit) {
        var original = ranked.stream().limit(limit).toList();
        if (ranked.size() <= limit || original.stream().anyMatch(reference -> reference.startsWith(FLOW_PREFIX))) {
            return original;
        }
        String fallback = ranked.get(limit);
        if (!fallback.startsWith(FLOW_PREFIX) || !corroborated(fallback, original)) return original;

        for (int index = original.size() - 1; index > 0; index--) {
            if (original.get(index).startsWith(CASE_PREFIX)) {
                var selected = new ArrayList<>(original);
                selected.set(index, fallback);
                return List.copyOf(selected);
            }
        }
        return original;
    }

    /** 同一语义域可能包括多个无关流程，另要求首批非案例候选中的业务键复核。 */
    private static boolean corroborated(String flow, List<String> original) {
        var candidate = SemanticKey.parse(flow);
        var primary = SemanticKey.parse(original.getFirst());
        if (candidate == null || primary == null || !candidate.domain().equals(primary.domain())) return false;
        return original.stream().filter(reference -> !reference.startsWith(CASE_PREFIX))
                .map(SemanticKey::parse).anyMatch(candidate::sharesBusinessTerms);
    }

    private record SemanticKey(String domain, List<String> terms) {
        private static SemanticKey parse(String reference) {
            var match = SEMANTIC_KEY.matcher(reference);
            return match.matches() ? new SemanticKey(match.group(1), List.of(match.group(2).split("[.-]+"))) : null;
        }

        private boolean liveGate() {
            return terms.size() > 2 && terms.getLast().equals("gate") && terms.get(terms.size() - 2).equals("live");
        }

        /** 同一域且去掉角色后缀后的业务主题逐词相等，避免混用不同对象的准入条件。 */
        private boolean matchesReleaseFlow(SemanticKey flow) {
            if (flow == null || !domain.equals(flow.domain)) return false;
            var topic = terms.subList(0, terms.size() - 2);
            return flow.terms.size() > topic.size() && flow.terms.subList(0, topic.size()).equals(topic)
                    && Set.of("change", "release", "rollout").contains(flow.terms.get(topic.size()));
        }

        /** 只比较相邻的完整业务词，避免仅凭采购、发布等单个通用词交叉选卡。 */
        private boolean sharesBusinessTerms(SemanticKey other) {
            if (other == null) return false;
            for (int index = 1; index < terms.size(); index++) {
                if (Collections.indexOfSubList(other.terms(), terms.subList(index - 1, index + 1)) >= 0) return true;
            }
            return false;
        }
    }
}
