package bizatlas.knowledge;

import java.util.*;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

import bizatlas.catalog.BusinessVocabulary;
import bizatlas.catalog.SearchText;

import static bizatlas.catalog.SearchText.normalize;
import static bizatlas.common.JsonFields.fields;
import static bizatlas.common.JsonFields.strings;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.string;

/** 将业务问法映射到当前发行的可读模块，再从模块成员与文字命中中选择证据。 */
public final class KnowledgeDiscovery {
    private static final int MODULE_LIMIT = 6;
    private static final int TERM_LIMIT = 64;
    private static final int MIN_FALLBACK_TERMS = 3;
    private static final Set<String> DECISION_EVIDENCE = Set.of("CHECK", "RULE", "FLOW", "DOMAIN_MODEL", "ACCESS_PATTERN");
    private static final Pattern WORDS = Pattern.compile("[a-z0-9]+|\\p{IsHan}+");
    private static final Pattern CLAUSES = Pattern.compile("[、，,;；。！？?！\\r\\n]+");
    private static final Pattern EXCLUDED = Pattern.compile("^(?:不需要|不包含|无需|不考虑|排除|不接入)");

    private record Match(String key, int score, List<Map<String, Object>> cards) {}
    private record EvidenceMatch(Map<String, Object> card, int score) {}
    public record Ranking(List<Map<String, Object>> cards, List<String> modules) {}

    private KnowledgeDiscovery() {}

    /** 预留一个引用位补实际判断所需的证据，允许正文强匹配的可读卡跨越先前的模块候选。 */
    public static List<Map<String, Object>> rankSupplement(AtlasRead.View view, String query, List<String> preferred,
                                                    Collection<Map<String, Object>> neighbors,
                                                    Collection<Map<String, Object>> eligible) {
        String text = String.join(" ", expressions(query));
        var terms = tokens(text);
        var phrases = tokens(text, 3);
        var candidates = new LinkedHashMap<Long, EvidenceMatch>();
        for (var card : neighbors) {
            long id = number(card, "vid");
            candidates.put(id, new EvidenceMatch(card, evidenceWeight(view, card, terms, phrases, preferred)));
        }
        for (var card : eligible) {
            long id = number(card, "vid");
            if (candidates.containsKey(id) || !DECISION_EVIDENCE.contains(string(card, "type"))) continue;
            String search = normalize(Objects.toString(card.get("searchText"), ""));
            // 非关联卡需命中多个连续词段，减少单一同义词引起的跨业务误配。
            if (overlap(phrases, search) < 2 || !view.matchesFilters(card)) continue;
            int score = evidenceWeight(view, card, terms, phrases, preferred);
            if (score > 0) candidates.put(id, new EvidenceMatch(card, score));
        }
        return candidates.values().stream()
                .sorted(Comparator.comparingInt(EvidenceMatch::score).reversed())
                .map(EvidenceMatch::card).toList();
    }

    public static List<String> expressions(String query) {
        return Arrays.stream(CLAUSES.split(normalize(query), 20)).map(String::strip)
                .filter(part -> !part.isEmpty() && !EXCLUDED.matcher(part).find()).limit(10).toList();
    }

    /** 用目录中的系统标题、职责和权威对象补充纯别名匹配，供业务任务选包。 */
    static ToIntFunction<String> taskSystemMatch(String question) {
        String query = String.join(" ", expressions(question));
        var words = tokens(query);
        var phrases = tokens(query, 3);
        return description -> {
            String text = normalize(description);
            int hits = overlap(words, text);
            return hits < MIN_FALLBACK_TERMS ? 0 : 3 * overlap(phrases, text) + hits;
        };
    }

    /** 在已授权系统候选内按当前业务目标排序，供答案编排从不同知识类型选择依据。 */
    public static List<Map<String, Object>> rankTaskEvidence(AtlasRead.View view, String question,
                                                            Collection<Map<String, Object>> candidates) {
        String query = String.join(" ", expressions(question));
        var terms = tokens(query);
        var phrases = tokens(query, 3);
        return candidates.stream().map(card -> new EvidenceMatch(card, evidenceWeight(view, card, terms, phrases, List.of())))
                .sorted(Comparator.comparingInt(EvidenceMatch::score).reversed()
                        .thenComparing(match -> string(match.card(), "id")))
                .map(EvidenceMatch::card).toList();
    }

    public static Ranking rank(AtlasRead.View view, String topic, String query,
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
        if (selected.isEmpty() && terms.size() >= MIN_FALLBACK_TERMS) {
            // 自然描述可能只提业务动作。仅在精确入口和模块召回为空时，用当前可读正文补召回。
            var phrases = tokens(String.join(" ", clauses), 3);
            view.cards().stream().filter(view::matchesFilters).filter(card -> inTopic(view, card, topic))
                    .map(card -> new EvidenceMatch(card, evidenceWeight(view, card, terms, phrases, preferred)))
                    .filter(match -> match.score() > 0)
                    .sorted(Comparator.comparingInt(EvidenceMatch::score).reversed()
                            .thenComparing(match -> string(match.card(), "id")))
                    .limit(limit).forEach(match -> include(selected, match.card()));
        }
        return new Ranking(selected.values().stream().limit(limit).toList(), matches.stream().map(Match::key).toList());
    }

    private static List<Match> modules(AtlasRead.View view, String scope, List<String> clauses) {
        var matches = new ArrayList<Match>();
        for (var topic : fields(view.catalog().path("topics"))) {
            if (scope != null && !scope.equals(topic.getKey())) continue;
            for (var group : topic.getValue().path("moduleGroups")) for (var module : group.path("modules")) {
                String key = textField(module, "key");
                var names = new LinkedHashSet<>(BusinessVocabulary.aliases(key));
                names.add(textField(module, "title"));
                int score = names.stream().map(SearchText::normalize).mapToInt(name -> score(clauses, name)).max().orElse(0);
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
        return tokens(query, 2);
    }

    private static Set<String> tokens(String query, int length) {
        var output = new LinkedHashSet<String>();
        var matcher = WORDS.matcher(query);
        while (matcher.find() && output.size() < TERM_LIMIT) {
            String run = matcher.group();
            if (run.matches("[a-z0-9]+")) {
                if (run.length() >= length) output.add(run);
                continue;
            }
            for (int i = 0; i + length <= run.length() && output.size() < TERM_LIMIT; ++i) {
                output.add(run.substring(i, i + length));
            }
        }
        return output;
    }

    private static int evidenceWeight(AtlasRead.View view, Map<String, Object> card, Set<String> terms,
                                      Set<String> phrases, List<String> preferred) {
        String title = normalize(string(card, "title"));
        String summary = normalize(string(card, "summary"));
        String body = normalize(Objects.toString(card.get("searchText"), ""));
        String brief = normalize(view.reading(card).path("brief").asText());
        int titleTerms = overlap(terms, title);
        int bodyTerms = overlap(terms, body);
        int phraseHits = overlap(phrases, body) + overlap(phrases, brief);
        // 连续用词用来确认正文命中，通用双字词仅在标题中形成多个命中时可独立支撑召回。
        if (titleTerms < MIN_FALLBACK_TERMS && (bodyTerms < MIN_FALLBACK_TERMS || phraseHits == 0)) return 0;
        int slot = preferred.indexOf(string(card, "type"));
        int type = slot < 0 ? 0 : preferred.size() - slot;
        return type + 4 * titleTerms + 2 * overlap(terms, summary) + bodyTerms + overlap(terms, brief)
                + 4 * overlap(phrases, title) + 2 * phraseHits;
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
