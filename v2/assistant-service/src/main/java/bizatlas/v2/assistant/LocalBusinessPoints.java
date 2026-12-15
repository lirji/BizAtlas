package bizatlas.v2.assistant;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/** 本机回退从可用原句选择与提问相关且信息互补的证据，不产生新的业务陈述。 */
final class LocalBusinessPoints {
    private static final int MAX_PER_SOURCE = 4;
    private static final int SOURCE_TOPIC_TERMS = 3;
    private static final int QUOTABLE_TOPIC_TERMS = 2;
    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9]{1,}");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}{2,}");
    private static final Set<String> GENERIC = Set.of("如何", "怎么", "怎样", "什么", "哪些", "是否", "能否",
            "可以", "需要", "应当", "应该", "进行", "请问", "说明", "以及", "还是", "一个", "这个", "此时");
    private static final Pattern PROCESS = Pattern.compile("回执|凭证|授权|待确认|前置|补偿|重试|对账|撤回|例外|超时|生效");
    private static final Pattern EXCEPTION = Pattern.compile("拒绝|否决|待核|未知|异常|超时|失败|撤回|冻结|不得|不能");
    private static final Pattern CONDITION = Pattern.compile("同一|前置|仅当|只有|满足.{0,12}时|已开工|已下达");
    private static final Pattern VERIFICATION = Pattern.compile("回执|回传|反馈|回查|复验|复核|对账|确认范围");
    private static final Pattern ACTION = Pattern.compile("回写|重新|按原|先.{0,15}再|批准后|须.{0,12}(?:处理|核对|提交|登记)");
    private static final Pattern REFUSAL_ACTION = Pattern.compile("(?:拒绝|否决)[^。；;]{0,18}"
            + "(?:保留|继续沿用|按原|暂停|阻断|停止|不得|禁止|退回)");
    private static final Pattern STARTED_ACTION = Pattern.compile("已开工[^。；;，,]{0,18}"
            + "(?:处置|保留|沿用|继续|锁定|禁止|不得|不改|不动|先确认)");

    /** 原句常把触发事件和处置拆开写。只在同卡已经选出具体题面锚句后补一条对应处置。 */
    private enum FollowUp {
        TIMEOUT("超时|未确认|无响应|结果未知", "原(?:请求|意图|尝试|发布键|业务键).{0,8}(?:回查|查询|查证)(?=[，,。；;]|$)"),
        RELEASE("灰度|回滚|回退|发布", "(?:回滚|回退|恢复).{0,8}(?:复验|读回|复查)"),
        CLOSED_PERIOD("月结后|关账后|封账后|已关账|已封账", "(?:授权|审批).{0,12}(?:更正|重开|冲正)");

        private final Pattern trigger;
        private final Pattern action;

        FollowUp(String trigger, String action) {
            this.trigger = Pattern.compile(trigger);
            this.action = Pattern.compile(action);
        }

        /** 问题和卡片标题或首句必须指向同类事件，避免把邻近业务的处置带入。 */
        static Match find(String question, JsonNode source, boolean anchored, Match first,
                          List<Match> remaining, Comparator<Match> order) {
            String title = source.path("title").asText();
            String anchor = first.point().passage().text();
            var intents = EnumSet.noneOf(FollowUp.class);
            for (var intent : values()) {
                // 月结、封账和关账字面不同。只在标题和已选原句都确认结账状态时补足这个同义锚点。
                boolean closed = intent == CLOSED_PERIOD && intent.trigger.matcher(title).find()
                        && intent.trigger.matcher(anchor).find();
                if ((anchored || closed) && intent.trigger.matcher(question).find()
                        && (intent.trigger.matcher(title).find() || intent.trigger.matcher(anchor).find())
                        && !intent.action.matcher(anchor).find()) intents.add(intent);
            }
            if (intents.isEmpty()) return null;
            return remaining.stream().filter(match -> intents.stream().anyMatch(intent ->
                            intent.action.matcher(match.point().passage().text()).find()
                                    && intent.linked(first, match, source, remaining)))
                    .max(order).orElse(null);
        }

        /** 题词无交集时只补顺承指令。中间最多允许一句已通过适用性核验的编号记录，不跨越反例或其他事件。 */
        private boolean linked(Match first, Match candidate, JsonNode source, List<Match> remaining) {
            var from = first.point().passage();
            var to = candidate.point().passage();
            String excerpt = source.path("excerpt").asText();
            if (to.endCodePoint() <= from.startCodePoint()) {
                // 前文只有紧邻、明确指向同一事件且共享题词，才可用来解释后续条件。
                return trigger.matcher(to.text()).find() && candidate.terms().stream().anyMatch(first.terms()::contains)
                        && excerpt.substring(excerpt.offsetByCodePoints(0, to.endCodePoint()),
                                excerpt.offsetByCodePoints(0, from.startCodePoint())).isBlank();
            }
            if (!CONTINUATION.matcher(to.text()).find()) return false;
            String between = excerpt.substring(excerpt.offsetByCodePoints(0, from.endCodePoint()),
                    excerpt.offsetByCodePoints(0, to.startCodePoint())).strip();
            return between.isEmpty() || IDENTIFIER.matcher(between).matches() && remaining.stream()
                    .map(other -> other.point().passage())
                    .anyMatch(passage -> passage.startCodePoint() >= from.endCodePoint()
                            && passage.endCodePoint() <= to.startCodePoint() && passage.text().equals(between));
        }

        private static final Pattern CONTINUATION = Pattern.compile("^(?:先按原|按原|核对|经授权|经审批|恢复原版)");
        private static final Pattern IDENTIFIER = Pattern.compile("(?:保留|记录)[^。！？；]{1,32}(?:编号|标识|业务键)。");
    }

    private LocalBusinessPoints() {}

    /** 先选新信息，再在同一来源内按原顺序交付。不同来源轮流占用全局有界答点，保留读回关系。 */
    static List<Point> select(List<JsonNode> sources, String question, boolean pinnedFirst, boolean focused,
                              String reserve, boolean companion) {
        var originalTerms = terms(question);
        var references = focused || reserve != null ? sources.stream().map(source -> source.path("reference"))
                .map(ref -> ref.path("knowledgeId").asText() + "@" + ref.path("version").asText()).toList() : List.<String>of();
        String work = focused ? HandoffRecall.answerWork(question, references) : "";
        var selected = new ArrayList<List<Match>>();
        for (int index = 0; index < sources.size(); index++) {
            var source = sources.get(index);
            boolean anchored = !work.isEmpty() && !matchedTerms(source.path("title").asText() + " " + source.path("excerpt").asText(),
                    originalTerms).isEmpty();
            var questionTerms = anchored ? terms(HandoffRecall.answerTerms(question, work, references.get(index))) : originalTerms;
            boolean handoffBoundary = anchored && HandoffRecall.sameWork(work, references.get(index));
            selected.add(rank(source, question, questionTerms, index == 0 && pinnedFirst, handoffBoundary,
                    reserve != null && reserve.equals(references.get(index)), companion));
        }
        var retained = new HashSet<Match>();
        var seen = new HashSet<String>();
        for (int rank = 0; rank < MAX_PER_SOURCE && retained.size() < ReferenceBusinessAnswer.MAX_POINTS; rank++) {
            for (var source : selected) {
                if (rank >= source.size()) continue;
                var match = source.get(rank);
                if (seen.add(normalize(match.point().passage().text()))) retained.add(match);
                if (retained.size() == ReferenceBusinessAnswer.MAX_POINTS) break;
            }
        }
        return selected.stream().flatMap(source -> source.stream().filter(retained::contains)
                .map(Match::point).sorted(Comparator.comparingInt(point -> point.passage().startCodePoint()))).toList();
    }

    private static List<Match> rank(JsonNode source, String question, Set<String> questionTerms, boolean pinned,
                                    boolean handoffBoundary, boolean workflowReserve, boolean companion) {
        var passages = ReferenceBusinessAnswer.applicablePassages(source, question);
        var remaining = new ArrayList<Match>();
        var sourceMatches = matchedTerms(source.path("title").asText() + " " + source.path("excerpt").asText(), questionTerms);
        for (var passage : passages) {
            remaining.add(new Match(new Point(source, passage, kind(passage.text())), matchedTerms(passage.text(), questionTerms)));
        }
        // 同一卡的适用范围和处置句可能省略题面用词。须有卡片级主题匹配及至少一个可引用的锚点。
        boolean anchored = sourceMatches.size() >= SOURCE_TOPIC_TERMS
                && remaining.stream().flatMap(match -> match.terms().stream()).distinct()
                        .limit(QUOTABLE_TOPIC_TERMS).count() == QUOTABLE_TOPIC_TERMS;
        if (!pinned && !anchored && questionTerms.size() > 1 && remaining.stream().noneMatch(Match::substantive)) return List.of();
        var selected = new ArrayList<Match>();
        var covered = new HashSet<String>();
        var kinds = EnumSet.noneOf(ReferenceBusinessAnswer.Kind.class);
        var order = Comparator.comparingInt((Match match) -> match.score(covered))
                .thenComparingInt(match -> -match.point().passage().startCodePoint());
        // 本轮已聚焦的同键交接先保留条件和处置成对出现的原句。看板列出拒绝状态本身不能说明如何处理。
        if (handoffBoundary) order = Comparator.comparing(Match::concreteBoundary).thenComparing(order);
        var linkedRule = companion ? linkedRule(source, remaining, anchored) : Set.<Match>of();
        if (!linkedRule.isEmpty()) {
            order = Comparator.comparing((Match match) -> linkedRule.contains(match)).thenComparing(order);
        }
        // 同卡余额与净价门槛须一起进入轮转，不能让只说明价差率的句子挤掉数量适用条件。
        if (!pinned && !handoffBoundary) {
            var priority = ScenarioTrial.invoicePriority(question, source, passages);
            if (!priority.isEmpty()) {
                order = Comparator.comparing((Match match) -> priority.contains(match.point().passage().text())).thenComparing(order);
            }
        }
        boolean supplemented = false;
        while (!remaining.isEmpty() && selected.size() < MAX_PER_SOURCE) {
            boolean hasAnchor = !covered.isEmpty();
            // 仅紧跟前两条中的强锚句补充一次，不改变已聚焦的交接或显式锚定阅读。
            Match best = null;
            if (!pinned && !handoffBoundary && !supplemented && !selected.isEmpty() && selected.size() <= 2
                    && selected.getLast().terms().size() >= QUOTABLE_TOPIC_TERMS) {
                best = FollowUp.find(question, source, anchored, selected.getLast(), remaining, order);
                supplemented = best != null;
            }
            if (best == null) {
                boolean extendRule = selected.stream().anyMatch(linkedRule::contains);
                best = remaining.stream().filter(match -> pinned || !match.terms().isEmpty()
                                || extendRule && linkedRule.contains(match)
                                || anchored && hasAnchor && match.point().kind() != null && !kinds.contains(match.point().kind()))
                        .max(order).orElse(null);
            }
            if (best == null) break;
            remaining.remove(best);
            selected.add(best);
            covered.addAll(best.terms());
            if (best.point().kind() != null) kinds.add(best.point().kind());
        }
        // 多来源轮转前，流程问答优先保留已选中的分步操作及独立确认依据，不新增原句或扩大引用预算。
        if (anchored && !pinned && !handoffBoundary && workflowReserve
                && source.path("reference").path("knowledgeId").asText("").startsWith("flow.")) {
            selected.sort(Comparator.comparing(Match::workflowInstruction).reversed());
        }
        return selected;
    }

    /** 摘要和正文重复同一组规则时，命中其中一句后保留连贯条件，避免把中间的场景描述当作后续操作。 */
    private static Set<Match> linkedRule(JsonNode source, List<Match> candidates, boolean anchored) {
        if (candidates.size() < 2 || !source.path("reference").path("knowledgeId").asText().startsWith("rule.")) {
            return Set.of();
        }
        String excerpt = source.path("excerpt").asText();
        var group = new HashSet<Match>();
        int cursor = 0;
        int boundary = 0;
        for (var match : candidates) {
            var passage = match.point().passage();
            if (passage.startCodePoint() != cursor) return Set.of();
            group.add(match);
            cursor = passage.endCodePoint();
            boundary = excerpt.offsetByCodePoints(0, cursor);
            if (boundary < excerpt.length() && Character.isWhitespace(excerpt.charAt(boundary))) break;
        }
        if (group.size() < 2 || group.size() > MAX_PER_SOURCE
                || group.stream().noneMatch(match -> match.substantive() || anchored && !match.terms().isEmpty())) {
            return Set.of();
        }
        String lead = excerpt.substring(0, boundary);
        int repeat = excerpt.indexOf(lead, boundary);
        if (repeat < 0 || !Character.isWhitespace(excerpt.charAt(repeat - 1))) return Set.of();
        // 反例中的重复不能作为连接依据。权威区间和原句偏移均以码点为单位。
        int start = excerpt.codePointCount(0, repeat);
        for (var excluded : source.path("answerPointExclusions")) {
            if (excluded.path("startCodePoint").asInt() < start + cursor
                    && excluded.path("endCodePoint").asInt() > start) return Set.of();
        }
        return group;
    }

    private static Set<String> matchedTerms(String text, Set<String> questionTerms) {
        var matched = terms(text);
        matched.retainAll(questionTerms);
        return matched;
    }

    /** 只标记原句的用途，状态、规则和办理建议继续由原文提供。 */
    private static ReferenceBusinessAnswer.Kind kind(String quote) {
        if (EXCEPTION.matcher(quote).find()) return ReferenceBusinessAnswer.Kind.EXCEPTION;
        if (CONDITION.matcher(quote).find()) return ReferenceBusinessAnswer.Kind.CONDITION;
        if (VERIFICATION.matcher(quote).find()) return ReferenceBusinessAnswer.Kind.VERIFICATION;
        if (ACTION.matcher(quote).find()) return ReferenceBusinessAnswer.Kind.ACTION;
        return null;
    }

    private static Set<String> terms(String text) {
        var normalized = normalize(text);
        var result = new HashSet<String>();
        WORD.matcher(normalized).results().forEach(term -> result.add(term.group()));
        // 中文词没有分隔符，重叠取字并剔除表述意图的通用问词。
        HAN.matcher(normalized).results().forEach(run -> {
            int[] characters = run.group().codePoints().toArray();
            for (int index = 0; index < characters.length - 1; index++) {
                String pair = new String(characters, index, 2);
                if (!GENERIC.contains(pair)) result.add(pair);
            }
        });
        return result;
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    record Point(JsonNode source, ReferenceBusinessAnswer.Passage passage, ReferenceBusinessAnswer.Kind kind) {}

    private record Match(Point point, Set<String> terms) {
        private boolean substantive() {
            return terms.size() >= 2 || terms.stream().anyMatch(term -> WORD.matcher(term).matches());
        }

        private boolean workflowInstruction() {
            String quote = point.passage().text();
            return !terms.isEmpty() && (quote.contains("回执为准")
                    || substantive() && quote.indexOf('；') != quote.lastIndexOf('；'));
        }

        private boolean concreteBoundary() {
            String quote = point.passage().text();
            return REFUSAL_ACTION.matcher(quote).find() || STARTED_ACTION.matcher(quote).find();
        }

        private int score(Set<String> covered) {
            int novel = (int) terms.stream().filter(term -> !covered.contains(term)).count();
            return 3 * novel + terms.size() + (PROCESS.matcher(point.passage().text()).find() ? 1 : 0);
        }
    }
}
