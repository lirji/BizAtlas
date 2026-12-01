package bizatlas;

import java.util.*;
import java.util.regex.Pattern;

import static bizatlas.AtlasRead.number;
import static bizatlas.AtlasRead.string;
import static bizatlas.SeedData.*;

/** 将业务问法映射到当前发行的可读模块，再从模块成员与文字命中中选择证据。 */
final class KnowledgeDiscovery {
    private static final int MODULE_LIMIT = 6;
    private static final int TERM_LIMIT = 64;
    private static final Pattern WORDS = Pattern.compile("[a-z0-9]+|\\p{IsHan}+");
    private static final Pattern CLAUSES = Pattern.compile("[、，,;；。！？?！\\r\\n]+");
    private static final Pattern EXCLUDED = Pattern.compile("^(?:不需要|不包含|无需|不考虑|排除|不接入)");

    private record Match(String key, int score, List<Map<String, Object>> cards) {}
    record Ranking(List<Map<String, Object>> cards, List<String> modules) {}

    private KnowledgeDiscovery() {}

    static List<String> expressions(String query) {
        return Arrays.stream(CLAUSES.split(normalize(query), 20)).map(String::strip)
                .filter(part -> !part.isEmpty() && !EXCLUDED.matcher(part).find()).limit(10).toList();
    }

    static Ranking rank(AtlasRead.View view, String topic, String query,
                        List<Map<String, Object>> literal, List<String> preferred, int limit) {
        var clauses = expressions(query);
        if (clauses.isEmpty()) return new Ranking(List.of(), List.of());
        var terms = tokens(String.join(" ", clauses));
        var matches = modules(view, topic, clauses);
        var selected = new LinkedHashMap<Long, Map<String, Object>>();
        // 精确标题和词条语义继续优先，避免自然语言召回改变精确导航的入口。
        literal.stream().filter(card -> normalize(string(card, "title")).equals(query))
                .forEach(card -> include(selected, card));
        if (!literal.isEmpty() && matches.isEmpty()) return new Ranking(literal.stream().limit(limit).toList(), List.of());
        var candidates = new ArrayList<List<Map<String, Object>>>();
        for (var match : matches) {
            var ranked = match.cards().stream().map(card -> Map.entry(card, weight(view, card, terms, preferred)))
                    .sorted(Map.Entry.<Map<String, Object>, Integer>comparingByValue().reversed()
                            .thenComparing(row -> string(row.getKey(), "id"))).map(Map.Entry::getKey).toList();
            candidates.add(ranked);
        }
        for (int position = 0; position < limit && selected.size() < limit; position++) {
            for (var list : candidates) {
                if (position < list.size()) include(selected, list.get(position));
                if (selected.size() >= limit) break;
            }
        }
        for (var card : literal) {
            if (selected.size() >= limit) break;
            include(selected, card);
        }
        if (selected.isEmpty() && terms.size() >= 3) {
            // 无可识别模块时，要求标题提供多个独立词段，避免仅因通用正文词产生依据。
            view.cards().stream().filter(view::matchesFilters).filter(card -> inTopic(view, card, topic))
                    .filter(card -> overlap(terms, normalize(string(card, "title"))) >= 3)
                    .map(card -> Map.entry(card, weight(view, card, terms, preferred)))
                    .sorted(Map.Entry.<Map<String, Object>, Integer>comparingByValue().reversed()
                            .thenComparing(row -> string(row.getKey(), "id")))
                    .limit(limit).forEach(row -> include(selected, row.getKey()));
        }
        return new Ranking(selected.values().stream().limit(limit).toList(), matches.stream().map(Match::key).toList());
    }

    private static List<Match> modules(AtlasRead.View view, String scope, List<String> clauses) {
        var matches = new ArrayList<Match>();
        for (var topic : fields(view.catalog().path("topics"))) {
            if (scope != null && !scope.equals(topic.getKey())) continue;
            for (var group : topic.getValue().path("moduleGroups")) for (var module : group.path("modules")) {
                String key = t(module, "key");
                var names = new LinkedHashSet<>(BusinessVocabulary.aliases(key));
                names.add(t(module, "title"));
                int score = names.stream().map(SeedData::normalize).mapToInt(name -> score(clauses, name)).max().orElse(0);
                if (score == 0) continue;
                var cards = strings(module.path("refs")).stream().map(view::byExactRef)
                        .filter(Objects::nonNull).filter(view::matchesFilters)
                        .filter(card -> inTopic(view, card, scope)).toList();
                if (!cards.isEmpty()) matches.add(new Match(key, score, cards));
            }
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(Match::key));
        if (matches.isEmpty()) return List.of();
        int threshold = matches.getFirst().score() * 2 / 3;
        return matches.stream().filter(match -> match.score() >= threshold).limit(MODULE_LIMIT).toList();
    }

    private static int score(List<String> clauses, String name) {
        int score = 0;
        for (String clause : clauses) {
            if (clause.equals(name)) score = Math.max(score, 30 + Math.min(8, name.length()));
            else if (!name.equals("召回") && contains(clause, name)) {
                score = Math.max(score, 16 + Math.min(14, name.length() * 2));
            }
        }
        return score;
    }

    private static boolean contains(String query, String term) {
        if (!term.matches("[a-z0-9]+")) return query.contains(term);
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(term) + "(?![a-z0-9])").matcher(query).find();
    }

    private static Set<String> tokens(String query) {
        var output = new LinkedHashSet<String>();
        var matcher = WORDS.matcher(query);
        while (matcher.find() && output.size() < TERM_LIMIT) {
            String run = matcher.group();
            if (run.matches("[a-z0-9]+")) {
                if (run.length() >= 2) output.add(run);
                continue;
            }
            for (int i = 0; i + 2 <= run.length() && output.size() < TERM_LIMIT; ++i) {
                output.add(run.substring(i, i + 2));
            }
        }
        return output;
    }

    private static int weight(AtlasRead.View view, Map<String, Object> card, Set<String> terms, List<String> preferred) {
        int slot = preferred.indexOf(string(card, "type"));
        int type = slot < 0 ? 0 : (preferred.size() - slot) * 3;
        String title = normalize(string(card, "title"));
        String summary = normalize(string(card, "summary"));
        String text = normalize(Objects.toString(card.get("searchText"), ""));
        String brief = normalize(view.reading(card).path("brief").asText());
        return type + 4 * overlap(terms, title) + 2 * overlap(terms, summary)
                + Math.min(9, overlap(terms, text)) + Math.min(4, overlap(terms, brief));
    }

    private static int overlap(Set<String> terms, String text) {
        return (int) terms.stream().filter(text::contains).count();
    }

    private static boolean inTopic(AtlasRead.View view, Map<String, Object> card, String topic) {
        return topic == null || view.facets(card).getOrDefault("topic", List.of()).contains(topic);
    }

    private static void include(Map<Long, Map<String, Object>> cards, Map<String, Object> card) {
        cards.putIfAbsent(number(card, "vid"), card);
    }
}
