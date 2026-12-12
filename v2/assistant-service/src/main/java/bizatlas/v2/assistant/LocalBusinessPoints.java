package bizatlas.v2.assistant;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/** 本机回退从可用原句选择与提问相关且信息互补的证据，不产生新的业务陈述。 */
final class LocalBusinessPoints {
    private static final int MAX_PER_SOURCE = 4;
    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9]{1,}");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}{2,}");
    private static final Set<String> GENERIC = Set.of("如何", "怎么", "怎样", "什么", "哪些", "是否", "能否",
            "可以", "需要", "应当", "应该", "进行", "请问", "说明", "以及", "还是", "一个", "这个", "此时");
    private static final Pattern PROCESS = Pattern.compile("回执|凭证|授权|待确认|前置|补偿|重试|对账|撤回|例外|超时|生效");

    private LocalBusinessPoints() {}

    /** 先选新信息，再在同一来源内按原顺序交付。不同来源轮流占用全局有界答点，保留读回关系。 */
    static List<Point> select(List<JsonNode> sources, String question, boolean pinnedFirst) {
        Set<String> questionTerms = terms(question);
        var selected = new ArrayList<List<Match>>();
        for (int index = 0; index < sources.size(); index++) {
            selected.add(rank(sources.get(index), question, questionTerms, index == 0 && pinnedFirst));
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

    private static List<Match> rank(JsonNode source, String question, Set<String> questionTerms, boolean pinned) {
        var remaining = new ArrayList<Match>();
        for (var passage : ReferenceBusinessAnswer.applicablePassages(source, question)) {
            var matched = terms(passage.text());
            matched.retainAll(questionTerms);
            if (pinned || !matched.isEmpty()) remaining.add(new Match(new Point(source, passage), matched));
        }
        // 仅一个普通中文二元词碰巧相同不足以从未指定的卡片提出业务答点。
        if (!pinned && questionTerms.size() > 1 && remaining.stream().noneMatch(Match::substantive)) return List.of();
        var selected = new ArrayList<Match>();
        var covered = new HashSet<String>();
        while (!remaining.isEmpty() && selected.size() < MAX_PER_SOURCE) {
            var best = remaining.stream().max(Comparator.comparingInt((Match match) -> match.score(covered))
                    .thenComparingInt(match -> -match.point().passage().startCodePoint())).orElseThrow();
            remaining.remove(best);
            selected.add(best);
            covered.addAll(best.terms());
        }
        return selected;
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

    record Point(JsonNode source, ReferenceBusinessAnswer.Passage passage) {}

    private record Match(Point point, Set<String> terms) {
        private boolean substantive() {
            return terms.size() >= 2 || terms.stream().anyMatch(term -> WORD.matcher(term).matches());
        }

        private int score(Set<String> covered) {
            int novel = (int) terms.stream().filter(term -> !covered.contains(term)).count();
            return 3 * novel + terms.size() + (PROCESS.matcher(point.passage().text()).find() ? 1 : 0);
        }
    }
}
