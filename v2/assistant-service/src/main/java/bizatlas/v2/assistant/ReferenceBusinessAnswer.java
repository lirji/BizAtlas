package bizatlas.v2.assistant;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 普通业务问答的模型输出协议。原句、精确引用和摘录区间由应用从权威回执重建。 */
public final class ReferenceBusinessAnswer {
    static final String PROMPT = "reference-business-answer-v4";
    static final int MAX_SELECTED = 4;
    // 复杂任务可以逐项覆盖各方职责、前置条件和异常，仍限制单次回执大小。
    static final int MAX_POINTS = 10;
    private static final int LOCAL_POINTS_PER_SOURCE = 2;
    private static final int MIN_QUOTE_LENGTH = 8;
    private static final Pattern QUOTE_BOUNDARY = Pattern.compile("(?<=[。！？])|\\R");
    private static final Pattern QUERY_TERM = Pattern.compile("[a-z][a-z0-9]{1,}");
    private static final Pattern QUERY_HAN = Pattern.compile("\\p{IsHan}{2,}");
    private static final Pattern NUMBER = Pattern.compile(
            "([+−-]?[0-9]+(?:[.,][0-9]+)*)(?:\\s*(%|工作日|自然日|分钟|小时|元|件|天|年|月|秒|日))?");
    private static final Pattern TRANSACTION_VALUE = Pattern.compile(
            "退款|退还|实退|应退|应返|返还|原路退|退回|到账|到帐|实付|分摊|支付成功|已支付");
    private static final Pattern TRANSACTION_FINALITY = Pattern.compile(
            "已(?:经)?(?:退款|到账|到帐|返还|退回|原路退回)|退款(?:已(?:经)?)?(?:完成|成功)|(?:完成|成功)退款");
    private static final Pattern SPELLED_MONEY = Pattern.compile(
            "[零〇一二三四五六七八九十两百千万亿壹贰叁肆伍陆柒捌玖拾佰仟]+(?:\\s*[元圆块角分]|[十百千万亿拾佰仟][零一二三四五六七八九壹贰叁肆伍陆柒捌玖]*)");
    private static final Map<String, Object> POSITION = Map.of("type", "integer", "minimum", 1, "maximum", MAX_SELECTED);
    private static final Map<String, Object> POINT = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("position", "quoteNumber", "kind"),
            "properties", Map.of("position", POSITION, "quoteNumber", Map.of("type", "integer", "minimum", 1),
                    "kind", Map.of("type", "string", "enum", Arrays.stream(Kind.values()).map(Kind::code).toList())));
    static final Map<String, Object> SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("positions", "points"), "properties", Map.of(
                    "positions", Map.of("type", "array", "maxItems", MAX_SELECTED, "items", POSITION),
                    "points", Map.of("type", "array", "maxItems", MAX_POINTS, "items", POINT)));

    private ReferenceBusinessAnswer() {}

    /** 保留同一句中的条件和动作。权威摘录若在句中截断，末尾片段不能单独作为证据。 */
    static List<String> sourceQuotes(JsonNode evidence) {
        return passages(evidence).stream().map(Passage::text).toList();
    }

    /** 先按当前问题排除不适用算例。发送时使用过滤后的序号，返回时用同一份原文区间重建。 */
    static List<Passage> applicablePassages(JsonNode evidence, String question) {
        return passages(evidence).stream()
                .filter(passage -> !AnswerExampleScope.mismatched(question, passage.text())).toList();
    }

    /** 只使用已经复核的精确摘录生成本机答点，保留原句位置而不推断适用条件。 */
    static List<ReferenceAnswer.AnswerPoint> localPoints(JsonNode evidence) {
        return passages(evidence).stream().map(passage -> localPoint(evidence, passage)).toList();
    }

    /** 本地回退只展示题面词汇能支撑的完整原句。首卡由用户明确选择时也可展现其原文供核对。 */
    static List<ReferenceAnswer.AnswerPoint> localQuestionPoints(List<JsonNode> sources, String question, boolean pinnedFirst) {
        var terms = localTerms(question);
        var result = new ArrayList<ReferenceAnswer.AnswerPoint>();
        for (int index = 0; index < sources.size(); index++) {
            var source = sources.get(index);
            boolean pinned = index == 0 && pinnedFirst;
            applicablePassages(source, question).stream()
                    .map(passage -> new MatchedPassage(passage, overlap(terms, passage.text())))
                    .filter(match -> pinned || match.matches() > 0)
                    .sorted(Comparator.comparingInt(MatchedPassage::matches).reversed())
                    .limit(LOCAL_POINTS_PER_SOURCE)
                    .sorted(Comparator.comparingInt(match -> match.passage().startCodePoint()))
                    .map(match -> localPoint(source, match.passage())).forEach(result::add);
        }
        return List.copyOf(result);
    }

    private static ReferenceAnswer.AnswerPoint localPoint(JsonNode evidence, Passage passage) {
        var location = new SourceLocation(passage.startCodePoint(), passage.endCodePoint(), evidence.path("inputSha256").asString());
        return new ReferenceAnswer.AnswerPoint(passage.text(), passage.text(), evidence.path("reference"), null, location);
    }

    private static Set<String> localTerms(String question) {
        String text = normalizeForMatching(question);
        var terms = new HashSet<String>();
        QUERY_TERM.matcher(text).results().forEach(term -> terms.add(term.group()));
        // 相邻中文词没有空格，重叠取字避免「审批回执」中的「批回」被固定分组丢掉。
        QUERY_HAN.matcher(text).results().forEach(term -> {
            int[] characters = term.group().codePoints().toArray();
            for (int index = 0; index < characters.length - 1; index++) {
                terms.add(new String(characters, index, 2));
            }
        });
        return terms;
    }

    private static int overlap(Set<String> terms, String passage) {
        var matched = localTerms(passage);
        matched.retainAll(terms);
        return matched.size();
    }

    private static String normalizeForMatching(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    /**
     * 合格空结果代表缺证，null 代表输出协议失败。模型只安排证据顺序和用途，服务端重建原句。
     * 业务数字、单位和条件由原文承载，避免同一答点同时要求模型改写并依赖原句校验。
     */
    static List<ReferenceAnswer.AnswerPoint> verifiedPoints(JsonNode points, List<Integer> positions, List<JsonNode> evidence,
                                                           List<List<Passage>> offered) {
        if (!points.isArray() || points.size() > MAX_POINTS || points.isEmpty() != positions.isEmpty()) return null;
        var usedQuotes = new HashSet<List<Integer>>();
        var supportedPositions = new HashSet<Integer>();
        var result = new ArrayList<ReferenceAnswer.AnswerPoint>();
        for (var point : points) {
            int position = index(point.path("position"));
            int quoteNumber = index(point.path("quoteNumber"));
            Kind kind = Kind.read(point.path("kind"));
            if (!point.isObject() || point.size() != 3 || kind == null || !positions.contains(position)
                    || quoteNumber < 1 || quoteNumber > offered.get(position - 1).size()
                    || !usedQuotes.add(List.of(position, quoteNumber))) return null;
            var source = evidence.get(position - 1);
            var passage = offered.get(position - 1).get(quoteNumber - 1);
            var location = new SourceLocation(passage.startCodePoint(), passage.endCodePoint(),
                    source.path("inputSha256").asText());
            supportedPositions.add(position);
            result.add(new ReferenceAnswer.AnswerPoint(passage.text(), passage.text(), source.path("reference"), kind, location));
        }
        return supportedPositions.size() == positions.size() ? List.copyOf(result) : null;
    }

    /**
     * 财务数字和已发生的交易结果不接受模型改写。数字同值不能证明金额对象、适用条件或处理进度一致。
     * 仅接受完整原句；试算需要业务工具的独立类型化回执。
     */
    static boolean preservesAmountMeaning(String quote, String claim) {
        String source = Normalizer.normalize(quote, Normalizer.Form.NFKC);
        String statement = Normalizer.normalize(claim, Normalizer.Form.NFKC);
        boolean monetaryClaim = TRANSACTION_FINALITY.matcher(statement).find()
                || (TRANSACTION_VALUE.matcher(source).find() || TRANSACTION_VALUE.matcher(statement).find())
                && (NUMBER.matcher(statement).find() || SPELLED_MONEY.matcher(statement).find());
        return !monetaryClaim || source.equals(statement);
    }

    /** 回放只披露精确证据中的完整原句，原会话与其余可读证据保留。 */
    public static JsonNode replay(JsonNode answer, String question) {
        var points = answer.path("points");
        if (!points.isArray() || points.isEmpty()) return answer;
        var sources = answer.path("evidence");
        var missing = ReferenceAnswerScope.missingBusinessRecord(question);
        if (missing != null) {
            // 旧回合里同样不能把知识案例的金额当成当前业务凭据。
            var restricted = restrictHistory(answer, sources, ReferenceAnswer.FallbackReason.MODEL_INVALID_OUTPUT);
            var result = restricted.put("status", ReferenceAnswer.Status.INSUFFICIENT_EVIDENCE.name());
            result.remove("fallbackReason");
            result.putObject("missingEvidence").put("code", missing.code().code()).put("guidance", missing.guidance());
            return result;
        }
        if (points.valueStream().anyMatch(point -> !safeHistoricalPoint(point, sources))) {
            return restrictHistory(answer, sources, ReferenceAnswer.FallbackReason.MODEL_INVALID_OUTPUT);
        }
        var applicable = points.valueStream()
                .filter(point -> !AnswerExampleScope.mismatched(question, point.path("quote").asText())).toList();
        if (applicable.size() == points.size()
                && applicable.stream().allMatch(point -> point.path("text").equals(point.path("quote")))) return answer;
        // 与当轮选择一致，移除其他场景的算例，保留独立的完整原句。回退状态继续说明本回合只有部分证据。
        var grounded = applicable.size() == points.size() ? (ObjectNode) answer.deepCopy()
                : restrictHistory(answer, sources, ReferenceAnswer.FallbackReason.EXAMPLE_SCOPE_MISMATCH);
        grounded.remove("points");
        if (!applicable.isEmpty()) {
            var retained = grounded.putArray("points");
            for (var point : applicable) {
                var copy = (ObjectNode) point.deepCopy();
                copy.set("text", copy.path("quote"));
                retained.add(copy);
            }
        }
        return grounded;
    }

    private static ObjectNode restrictHistory(JsonNode answer, JsonNode sources, ReferenceAnswer.FallbackReason reason) {
        var restricted = (ObjectNode) answer.deepCopy();
        restricted.remove("points");
        var usage = restricted.remove("model");
        if (usage != null && usage.isObject()) restricted.set("attemptedModelUsage", usage);
        if (sources.isEmpty()) {
            restricted.put("status", ReferenceAnswer.Status.INSUFFICIENT_EVIDENCE.name());
        } else {
            restricted.put("status", ReferenceAnswer.Status.RETRIEVAL_ONLY.name());
            restricted.put("fallbackReason", reason.code());
        }
        return restricted;
    }

    private static boolean safeHistoricalPoint(JsonNode point, JsonNode sources) {
        String text = point.path("text").asText("").strip();
        String quote = point.path("quote").stringValue("");
        var ref = point.path("reference");
        return !text.isBlank() && !quote.isBlank() && ref.isObject() && preservesAmountMeaning(quote, text)
                && sources.valueStream().anyMatch(source -> ref.equals(source.path("reference"))
                && sourceQuotes(source).contains(quote));
    }

    private static List<Passage> passages(JsonNode evidence) {
        String excerpt = evidence.path("excerpt").asText();
        var candidates = new ArrayList<Passage>();
        var seen = new HashSet<String>();
        var boundary = QUOTE_BOUNDARY.matcher(excerpt);
        int start = 0;
        while (boundary.find()) {
            addPassage(excerpt, start, boundary.start(), candidates, seen);
            start = boundary.end();
        }
        if (!evidence.path("truncated").asBoolean()) {
            addPassage(excerpt, start, excerpt.length(), candidates, seen);
        }
        return candidates;
    }

    private static void addPassage(String excerpt, int start, int end, List<Passage> candidates, Set<String> seen) {
        String leadingRemoved = excerpt.substring(start, end).stripLeading();
        String text = leadingRemoved.stripTrailing();
        int length = text.codePointCount(0, text.length());
        if (length >= MIN_QUOTE_LENGTH && seen.add(text)) {
            start = end - leadingRemoved.length();
            int offset = excerpt.codePointCount(0, start);
            candidates.add(new Passage(text, offset, offset + length));
        }
    }

    private static int index(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToInt() ? node.asInt() : 0;
    }

    enum Kind {
        ACTION("ACTION"), CONDITION("CONDITION"), EXCEPTION("EXCEPTION"), VERIFICATION("VERIFICATION");

        private final String code;

        Kind(String code) {
            this.code = code;
        }

        @JsonValue
        String code() {
            return code;
        }

        private static Kind read(JsonNode field) {
            String code = field.stringValue("");
            return Arrays.stream(values()).filter(kind -> kind.code().equals(code)).findFirst().orElse(null);
        }
    }

    /** 当前权威摘录中的可选原句，序号按本次发送列表计算。 */
    record Passage(String text, int startCodePoint, int endCodePoint) {}

    private record MatchedPassage(Passage passage, int matches) {}

    /** 半开区间以当前权威回执 excerpt 的 Unicode 码点计数，摘要标识索引输入快照。 */
    record SourceLocation(int startCodePoint, int endCodePoint, String inputSha256) {}
}
