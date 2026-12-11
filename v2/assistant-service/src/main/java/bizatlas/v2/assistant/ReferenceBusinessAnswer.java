package bizatlas.v2.assistant;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 普通业务问答的模型输出协议。原句、精确引用和摘录区间由应用从权威回执重建。 */
public final class ReferenceBusinessAnswer {
    static final String PROMPT = "reference-business-answer-v2";
    static final int MAX_SELECTED = 4;
    private static final int MAX_POINTS = 6;
    private static final int MAX_POINT_LENGTH = 100;
    private static final int MIN_QUOTE_LENGTH = 8;
    private static final String NEGATED_BOUND = "不(?:得|能|应|可)?";
    private static final String UNNEGATED_BOUND = "(?<![不未])(?<!不[得能应可])";
    private static final Pattern QUOTE_BOUNDARY = Pattern.compile("(?<=[。！？])|\\R");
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
            "required", List.of("position", "quoteNumber", "kind", "text"),
            "properties", Map.of("position", POSITION, "quoteNumber", Map.of("type", "integer", "minimum", 1),
                    "kind", Map.of("type", "string", "enum", Arrays.stream(Kind.values()).map(Kind::code).toList()),
                    "text", Map.of("type", "string", "minLength", 1, "maxLength", MAX_POINT_LENGTH)));
    static final Map<String, Object> SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("positions", "points"), "properties", Map.of(
                    "positions", Map.of("type", "array", "maxItems", MAX_SELECTED, "items", POSITION),
                    "points", Map.of("type", "array", "maxItems", MAX_POINTS, "items", POINT)));

    private ReferenceBusinessAnswer() {}

    /** 保留同一句中的条件和动作。权威摘录若在句中截断，末尾片段不能单独作为证据。 */
    static List<String> sourceQuotes(JsonNode evidence) {
        return passages(evidence).stream().map(Passage::text).toList();
    }

    /** 合格空结果代表缺证，null 代表模型协议失败。保留供应商既有协议，公开答点只由所选权威原句重建。 */
    static List<ReferenceAnswer.AnswerPoint> verifiedPoints(JsonNode points, List<Integer> positions, List<JsonNode> evidence) {
        if (!points.isArray() || points.size() > MAX_POINTS || points.isEmpty() != positions.isEmpty()) return null;
        var quotable = evidence.stream().map(ReferenceBusinessAnswer::passages).toList();
        var usedQuotes = new HashSet<List<Integer>>();
        var supportedPositions = new HashSet<Integer>();
        var result = new ArrayList<ReferenceAnswer.AnswerPoint>();
        for (var point : points) {
            int position = index(point.path("position"));
            int quoteNumber = index(point.path("quoteNumber"));
            Kind kind = Kind.read(point.path("kind"));
            String text = point.path("text").stringValue("").strip();
            if (point.size() != 4 || kind == null || text.isEmpty()
                    || text.codePointCount(0, text.length()) > MAX_POINT_LENGTH || !positions.contains(position)
                    || quoteNumber < 1 || quoteNumber > quotable.get(position - 1).size()
                    || !usedQuotes.add(List.of(position, quoteNumber))) return null;
            var source = evidence.get(position - 1);
            var passage = quotable.get(position - 1).get(quoteNumber - 1);
            if (!supportsNumericClaims(passage.text(), text) || !preservesAmountMeaning(passage.text(), text)) return null;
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
        if (points.valueStream().allMatch(point -> safeHistoricalPoint(point, sources))) {
            if (points.valueStream().anyMatch(point -> AnswerExampleScope.mismatched(question, point.path("quote").stringValue("")))) {
                return restrictHistory(answer, sources, ReferenceAnswer.FallbackReason.EXAMPLE_SCOPE_MISMATCH);
            }
            if (points.valueStream().allMatch(point -> point.path("text").equals(point.path("quote")))) return answer;
            var grounded = (ObjectNode) answer.deepCopy();
            for (var point : grounded.path("points")) ((ObjectNode) point).set("text", point.path("quote"));
            return grounded;
        }
        return restrictHistory(answer, sources, ReferenceAnswer.FallbackReason.MODEL_INVALID_OUTPUT);
    }

    private static JsonNode restrictHistory(JsonNode answer, JsonNode sources, ReferenceAnswer.FallbackReason reason) {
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

    /** 数值及比较方向需要来自同一句，用于拦截已识别的上限、下限和比较方向在复述时变化。 */
    private static boolean supportsNumericClaims(String passage, String claim) {
        String source = Normalizer.normalize(passage, Normalizer.Form.NFKC);
        String statement = Normalizer.normalize(claim, Normalizer.Form.NFKC);
        var numbers = numbers(statement);
        var bounds = bounds(statement);
        var supportedBounds = bounds(source);
        return numbers(source).containsAll(numbers) && supportedBounds.containsAll(bounds)
                && supportedBounds.stream().filter(bound -> numbers.contains(bound.amount())).allMatch(bounds::contains);
    }

    private static Set<String> numbers(String text) {
        var values = new HashSet<String>();
        var tokens = NUMBER.matcher(text);
        while (tokens.find()) values.add(amount(tokens.group(1), tokens.group(2)));
        return values;
    }

    private static Set<NumericBound> bounds(String text) {
        var result = new HashSet<NumericBound>();
        for (var kind : BoundKind.values()) {
            var before = kind.before.matcher(text);
            while (before.find()) result.add(new NumericBound(kind, amount(before.group(1), before.group(2))));
            if (kind.after != null) {
                var after = kind.after.matcher(text);
                while (after.find()) result.add(new NumericBound(kind, amount(after.group(1), after.group(2))));
            }
        }
        return result;
    }

    private static String amount(String number, String unit) {
        return number.replace('−', '-') + (unit == null ? "" : unit);
    }

    private enum BoundKind {
        MINIMUM("至少|下限(?:为)?|>=|≥|" + NEGATED_BOUND + "(?:低于|少于|小于)", "及以上|以上"),
        MAXIMUM("至多|最多|上限(?:为)?|<=|≤|" + NEGATED_BOUND + "(?:超过|高于|大于)", "及以下|以下"),
        ABOVE(UNNEGATED_BOUND + "(?:超过|高于|大于)|>", null),
        BELOW(UNNEGATED_BOUND + "(?:低于|少于|小于)|不足|<", null);

        private final Pattern before;
        private final Pattern after;

        BoundKind(String prefixes, String suffixes) {
            before = Pattern.compile("(?:" + prefixes + ")\\s*" + NUMBER.pattern());
            after = suffixes == null ? null : Pattern.compile(NUMBER.pattern() + "\\s*(?:" + suffixes + ")");
        }
    }

    private record NumericBound(BoundKind kind, String amount) {}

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

    private record Passage(String text, int startCodePoint, int endCodePoint) {}

    /** 半开区间以当前权威回执 excerpt 的 Unicode 码点计数，摘要标识索引输入快照。 */
    record SourceLocation(int startCodePoint, int endCodePoint, String inputSha256) {}
}
