package bizatlas.v2.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;

/** 已发布知识的长中文问句在本机提取重点词，仍在原全文索引内召回及排序。 */
final class FocusedLexicalRanking {
    /** 短查询通常已经是标题、简称或编号，保留原 BM25 路径。 */
    private static final int MIN_HAN_LENGTH = 18;
    /** 至少有三个有效词才触发覆盖排序，避免个别常见词主导结果。 */
    private static final int MIN_FOCUSED_TERMS = 3;
    /** 多字词达到最低数量才补充覆盖分，避免长问句被零散的单字主导。 */
    private static final int MIN_DISTINCT_WORDS = 4;
    /** 问句开头的补分最多考察五个多字词，至少有三个交集才参与评分。 */
    private static final int OPENING_TERM_LIMIT = 5;
    private static final int MIN_OPENING_MATCHES = 3;
    private static final Pattern QUESTION_FILLER = Pattern.compile(
            "应该如何|应当如何|应该怎样|通常如何|通常怎么|是什么|是怎么|如何|怎么|怎样|哪些|有没有|有什么|怎么办|的区别|请问|如果|是否|应当|能否|可以|需要|什么|然后|应该");
    private static final Pattern MEASUREMENTS = Pattern.compile(
            "(?<![A-Za-z0-9-])[0-9]+(?:[.,][0-9]+)?(?![A-Za-z0-9-])[%×]?\\s*(?:件|人|单|元|分钟|秒|小时|日|天|月|年|条|笔|张)?");
    private static final Pattern ENUMERATED_ITEMS = Pattern.compile("[一两三四五六七八九十][条件笔张位个次天组]");
    private static final Set<String> QUESTION_WORDS = Set.of(
            "的", "了", "有", "并", "又", "中", "下", "到", "由", "给", "从", "来", "去", "上", "内", "其", "吗", "能", "可",
            "后", "前", "和", "与", "及", "开始", "是", "否", "以及", "还是", "以后", "分别", "时", "出现", "其中",
            "先", "做", "要", "核对", "进行", "判断", "检查", "继续", "就", "一", "同一", "同时", "两个", "哪项",
            "这时", "之后", "发生", "已经", "已", "有关", "之前", "相关", "引用");
    private static final List<String> FOCUS_FIELDS = List.of("title^2", "indexedText");
    private static final List<String> COVERAGE_FIELDS = List.of("title^1.5", "indexedText");
    private static final SmartChineseAnalyzer ANALYZER = new SmartChineseAnalyzer();

    private FocusedLexicalRanking() {}

    /** 仅为长中文问句生成评分词。例题数字与口语虚词仍由原问句补充召回。 */
    static String terms(String normalized) throws IOException {
        long hanLength = normalized.codePoints().filter(codePoint -> Character.UnicodeScript.of(codePoint)
                == Character.UnicodeScript.HAN).count();
        if (hanLength < MIN_HAN_LENGTH) return "";

        var withoutFiller = QUESTION_FILLER.matcher(normalized).replaceAll(" ");
        var withoutAmounts = MEASUREMENTS.matcher(withoutFiller).replaceAll(" ");
        var focused = ENUMERATED_ITEMS.matcher(withoutAmounts).replaceAll(" ");
        var terms = new ArrayList<String>();
        try (var stream = ANALYZER.tokenStream("indexedText", focused)) {
            var term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                String value = term.toString();
                if (!QUESTION_WORDS.contains(value)) terms.add(value);
            }
            stream.end();
        }
        return terms.stream().distinct().count() >= MIN_FOCUSED_TERMS ? String.join(" ", terms) : "";
    }

    /** 保留原查询召回并提高词项覆盖，同义扩展、过滤及候选预算仍由调用方管理。 */
    static Map<String, ?> match(String terms, Map<String, ?> original, boolean deduplicate) {
        var baseline = Map.of("bool", Map.of("must", original, "boost", 0.25));
        // 同一词项在长问句里反复出现时只给重点词分支记一次分。原问和覆盖条件保留原样。
        String scoringTerms = deduplicate ? String.join(" ", Arrays.stream(terms.split(" ")).distinct().toList()) : terms;
        var focused = Map.of("multi_match", Map.of("query", scoringTerms, "fields", FOCUS_FIELDS, "tie_breaker", 0.3));
        return Map.of("dis_max", Map.of("queries", List.of(baseline, focused), "tie_breaker", 0.05));
    }

    /** 词项覆盖由与索引同源的 SmartCN 分析器评估，跨字段命中仍然计入。 */
    static List<Map<String, ?>> coverage(String terms, boolean distinctWordCoverage) {
        var broad = coverage(terms, "2<25%", 2);
        var narrow = coverage(terms, "2<60%", 0.5);
        if (!distinctWordCoverage) return List.of(broad, narrow);

        var distinct = Arrays.stream(terms.split(" ")).distinct().toList();
        var words = distinct.stream().filter(word -> word.codePointCount(0, word.length()) > 1).toList();
        if (words.size() >= MIN_DISTINCT_WORDS && words.size() < distinct.size()) {
            // 单字仍参与基础召回。补分降低零散单字和重复用语对覆盖率的影响。
            return List.of(broad, narrow, coverage(String.join(" ", words), "2<60%", 0.5));
        }
        return List.of(broad, narrow);
    }

    /** 小幅补充覆盖开头业务词的卡片顺序，全文候选与其他覆盖评分仍沿用原规则。 */
    static List<Map<String, ?>> withOpeningCoverage(String terms, List<Map<String, ?>> existing) {
        var opening = Arrays.stream(terms.split(" "))
                .filter(term -> term.codePointCount(0, term.length()) > 1 && !term.codePoints().allMatch(Character::isDigit))
                .distinct().limit(OPENING_TERM_LIMIT).toList();
        if (opening.size() < MIN_OPENING_MATCHES) return existing;

        var augmented = new ArrayList<>(existing);
        augmented.add(Map.of("multi_match", Map.of("query", String.join(" ", opening), "fields", FOCUS_FIELDS,
                "type", "cross_fields", "minimum_should_match", Integer.toString(MIN_OPENING_MATCHES), "boost", 0.5)));
        return augmented;
    }

    private static Map<String, ?> coverage(String terms, String minimum, double boost) {
        return Map.of("multi_match", Map.of("query", terms, "fields", COVERAGE_FIELDS, "type", "cross_fields",
                "minimum_should_match", minimum, "boost", boost));
    }
}
