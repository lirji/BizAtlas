package bizatlas.v2.authority.application;

import java.io.IOException;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.TerminologyErrorCode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 权威词条只使用所选探索发行，知识链接与词条在同一授权快照读取。 */
@Service
public class ReadTerminology {
    private static final int MAX_QUERY_LENGTH = 200;
    private static final int MAX_SEARCH_MENTIONS = 8;
    private final VerifyMembership policy;
    private final MembershipRepository membership;
    private final TerminologyStore store;
    private final Map<String, Set<String>> approvedLinks;

    ReadTerminology(VerifyMembership policy, MembershipRepository membership, TerminologyStore store, ObjectMapper json) throws IOException {
        this.policy = policy;
        this.membership = membership;
        this.store = store;
        // 沿用已批准的稳定标识关联。词条文字、别名及链接所指版本均来自当前选择的数据库快照。
        try (var input = new ClassPathResource("seed/terms.json").getInputStream()) {
            approvedLinks = json.readTree(input).valueStream().collect(Collectors.toUnmodifiableMap(
                    node -> node.path("code").stringValue(),
                    node -> node.path("related").valueStream().map(JsonNode::stringValue).collect(Collectors.toUnmodifiableSet())));
        }
    }

    /** 搜索按 V1 标签、别名、词条编码做 NFKC 与大小写折叠。 */
    public VerifyMembership.Read<Page> search(IdentitySubject user, long sequence, String rawQuery, boolean mentions) {
        String query = normalize(rawQuery);
        if (query.length() > MAX_QUERY_LENGTH) throw new ValidationException(TerminologyErrorCode.QUERY_TOO_LONG);
        return policy.protect(user, () -> membership.hasRelease(sequence) ? new Page(sequence, load(sequence, null, query, mentions)) : null);
    }

    /** 术语编码查不到时按同一权威策略返回不可见。 */
    public VerifyMembership.Read<Detail> detail(IdentitySubject user, long sequence, String code) {
        return policy.protect(user, () -> {
            var result = load(sequence, code, "", false);
            return result.isEmpty() ? null : new Detail(sequence, result.getFirst());
        });
    }

    private List<Term> load(long sequence, String code, String query, boolean mentions) {
        var grouped = store.terms(sequence, code).stream().collect(Collectors.groupingBy(
                TerminologyStore.TermRow::code, LinkedHashMap::new, Collectors.toList()));
        var matched = grouped.values().stream().map(rows -> {
            var term = rows.getFirst();
            var aliases = rows.stream().map(TerminologyStore.TermRow::displayAlias).filter(java.util.Objects::nonNull).toList();
            return new Term(term.code(), term.domain(), term.domainTitle(), term.label(), term.definition(), aliases, List.of());
        }).toList();
        if (!query.isEmpty()) {
            matched = mentions ? mentioned(matched, query)
                    : matched.stream().filter(term -> directMatch(term, query)).toList();
        }
        var stableIds = matched.stream().flatMap(term -> approvedLinks.getOrDefault(term.code(), Set.of()).stream()).distinct().toList();
        if (stableIds.isEmpty()) return matched;

        var readable = store.related(sequence, stableIds);
        return matched.stream().map(term -> {
            var ids = approvedLinks.getOrDefault(term.code(), Set.of());
            var links = readable.stream().filter(related -> ids.contains(related.id()))
                    .map(related -> new Related(related.id(), related.version(), related.title())).toList();
            return new Term(term.code(), term.domain(), term.domainTitle(), term.label(), term.definition(), term.aliases(), links);
        }).toList();
    }

    /** 自然问题按冻结词条及别名提取短语。ASCII 边界防止 SKU 命中更长编码。 */
    private static List<Term> mentioned(List<Term> terms, String query) {
        return terms.stream().map(term -> new Match(term, phraseLength(term, query)))
                .filter(match -> match.length() > 0)
                .sorted(Comparator.comparingInt(Match::length).reversed().thenComparing(match -> match.term().code()))
                .limit(MAX_SEARCH_MENTIONS).map(Match::term).toList();
    }

    private static int phraseLength(Term term, String query) {
        if (directMatch(term, query)) return MAX_QUERY_LENGTH + 1;
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(term.label()), term.aliases().stream())
                .map(ReadTerminology::normalize)
                .filter(phrase -> phrase.length() >= 2 && hasPhrase(query, phrase))
                .mapToInt(String::length).max().orElse(0);
    }

    private static boolean hasPhrase(String query, String phrase) {
        for (int offset = query.indexOf(phrase); offset >= 0; offset = query.indexOf(phrase, offset + 1)) {
            int end = offset + phrase.length();
            boolean startBoundary = !asciiWord(phrase.charAt(0)) || offset == 0 || !asciiWord(query.charAt(offset - 1));
            boolean endBoundary = !asciiWord(phrase.charAt(phrase.length() - 1)) || end == query.length() || !asciiWord(query.charAt(end));
            if (startBoundary && endBoundary) return true;
        }
        return false;
    }

    private static boolean asciiWord(char value) { return value >= 'a' && value <= 'z' || value >= '0' && value <= '9'; }

    private static boolean directMatch(Term term, String query) {
        return normalize(term.label() + " " + term.aliases() + " " + term.code()).contains(query);
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }

    public record Page(long sequence, List<Term> items) {}
    public record Detail(long sequence, Term term) {}
    public record Term(String code, String domain, String domainTitle, String label, String definition, List<String> aliases,
                       List<Related> related) {}
    public record Related(String id, long version, String title) {}
    private record Match(Term term, int length) {}
}
