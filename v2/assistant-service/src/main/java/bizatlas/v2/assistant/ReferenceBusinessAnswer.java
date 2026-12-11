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

/** 普通业务问答的模型输出协议。原句、精确引用和摘录区间由应用从权威回执重建。 */
final class ReferenceBusinessAnswer {
    static final String PROMPT = "reference-business-answer-v2";
    static final int MAX_SELECTED = 4;
    private static final int MAX_POINTS = 6;
    private static final int MAX_POINT_LENGTH = 100;
    private static final int MIN_QUOTE_LENGTH = 8;
    private static final Pattern QUOTE_BOUNDARY = Pattern.compile("(?<=[。！？])|\\R");
    private static final Pattern NUMBER = Pattern.compile(
            "([+−-]?[0-9]+(?:[.,][0-9]+)*)(?:\\s*(%|工作日|自然日|分钟|小时|元|件|天|年|月|秒|日))?");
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

    /** 合格空结果代表缺证，null 代表模型协议失败。拒绝未知引文和原文中没有的数字及已识别单位。 */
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
            if (!numbers(passage.text()).containsAll(numbers(text))) return null;
            var location = new SourceLocation(passage.startCodePoint(), passage.endCodePoint(),
                    source.path("inputSha256").asText());
            supportedPositions.add(position);
            result.add(new ReferenceAnswer.AnswerPoint(text, passage.text(), source.path("reference"), kind, location));
        }
        return supportedPositions.size() == positions.size() ? List.copyOf(result) : null;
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

    private static Set<String> numbers(String text) {
        var tokens = NUMBER.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC));
        var values = new HashSet<String>();
        while (tokens.find()) {
            String unit = tokens.group(2);
            values.add(tokens.group(1).replace('−', '-') + (unit == null ? "" : unit));
        }
        return values;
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

    private record Passage(String text, int startCodePoint, int endCodePoint) {}

    /** 半开区间以当前权威回执 excerpt 的 Unicode 码点计数，摘要标识索引输入快照。 */
    record SourceLocation(int startCodePoint, int endCodePoint, String inputSha256) {}
}
