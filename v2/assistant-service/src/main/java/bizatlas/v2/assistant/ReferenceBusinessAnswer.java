package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import bizatlas.contract.error.SystemException;
import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 普通业务问答的模型输出协议。原句、精确引用和摘录区间由应用从权威回执重建。 */
public final class ReferenceBusinessAnswer {
    static final String PROMPT = "reference-business-answer-v4";
    static final int MAX_SELECTED = 4;
    // 复杂任务可以逐项覆盖各方职责、前置条件和异常，仍限制单次回执大小。
    static final int MAX_POINTS = 10;
    private static final int MIN_QUOTE_LENGTH = 8;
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

    /** 展示的检索摘录仍至少需要一个完整片段，是否可以直接作答另核对权威边界。 */
    static boolean hasCompleteExcerpt(JsonNode evidence) {
        String excerpt = evidence.path("excerpt").asText();
        if (!evidence.path("truncated").asBoolean()) return !excerpt.isBlank();
        var passages = new ArrayList<Passage>();
        collectPassages(excerpt, 0, excerpt.length(), false, passages, new HashSet<>());
        return !passages.isEmpty();
    }

    /** 先按当前问题排除不适用算例。发送时使用过滤后的序号，返回时用同一份原文区间重建。 */
    static List<Passage> applicablePassages(JsonNode evidence, String question) {
        return passages(evidence).stream()
                .filter(passage -> !AnswerExampleScope.mismatched(question, passage.text())).toList();
    }

    /** 只使用已经复核的精确摘录生成本机答点，保留原句位置而不推断适用条件。 */
    static List<ReferenceAnswer.AnswerPoint> localPoints(JsonNode evidence) {
        return passages(evidence).stream().map(passage -> localPoint(evidence, passage, null)).toList();
    }

    /**
     * v5 按完整禁选区间和其中的完整原句排除反例副本。仅在同轮已核验资料里认定同文，
     * 忽略排版差异，保留数字符号、词义和条件。摘录截断时只纳入截断点之前已有句界的原句。
     */
    static Set<String> excludedLocalQuotes(List<JsonNode> evidence) {
        var excluded = new HashSet<String>();
        for (var source : evidence) {
            var ranges = source.path("answerPointExclusions");
            if (!ranges.isArray()) continue;
            String excerpt = source.path("excerpt").asText();
            int length = excerpt.codePointCount(0, excerpt.length());
            for (var range : ranges) {
                var from = range.path("startCodePoint");
                var to = range.path("endCodePoint");
                if (!from.isIntegralNumber() || !from.canConvertToInt() || !to.isIntegralNumber() || !to.canConvertToInt()) continue;
                int start = from.asInt();
                int end = to.asInt();
                if (start < 0 || end <= start || end > length) continue;
                int startChar = excerpt.offsetByCodePoints(0, start);
                int endChar = excerpt.offsetByCodePoints(0, end);
                boolean complete = !source.path("truncated").asBoolean() || end < length;
                if (complete) addExcludedQuote(excluded, excerpt.substring(startChar, endChar));
                var sentences = new ArrayList<Passage>();
                collectPassages(excerpt, startChar, endChar, complete, sentences, new HashSet<>());
                sentences.forEach(sentence -> addExcludedQuote(excluded, sentence.text()));
            }
        }
        return Set.copyOf(excluded);
    }

    private static void addExcludedQuote(Set<String> excluded, String text) {
        String normalized = canonicalQuote(text);
        if (normalized.codePointCount(0, normalized.length()) >= MIN_QUOTE_LENGTH) excluded.add(normalized);
    }

    static String canonicalQuote(String quote) {
        return Normalizer.normalize(quote, Normalizer.Form.NFKC).strip()
                .replaceAll("[\\p{Z}\\s]+", "")
                .replaceAll("(?<=\\p{IsHan})[,，、](?=\\p{IsHan})", "")
                .replaceFirst("^[。！？；.!?;]+", "")
                .replaceFirst("[。！？；.!?;]+$", "");
    }

    static List<ReferenceAnswer.AnswerPoint> omitExcludedCopies(List<ReferenceAnswer.AnswerPoint> points, List<JsonNode> evidence) {
        var excluded = excludedLocalQuotes(evidence);
        return excluded.isEmpty() ? points : points.stream().filter(point -> !excluded.contains(canonicalQuote(point.quote()))).toList();
    }

    /** 本机展示与问题匹配的完整原句和同卡适用条件。明确锚定的首张卡也可提供其上下文。 */
    static List<ReferenceAnswer.AnswerPoint> localQuestionPoints(List<JsonNode> sources, String question, boolean pinnedFirst) {
        return localQuestionPoints(sources, question, pinnedFirst, false);
    }

    static List<ReferenceAnswer.AnswerPoint> localQuestionPoints(List<JsonNode> sources, String question, boolean pinnedFirst,
                                                               boolean focused) {
        return localQuestionPoints(sources, question, pinnedFirst, focused, null);
    }

    /** 候补流程只影响实际进入本轮已核证据的同版本卡片。 */
    static List<ReferenceAnswer.AnswerPoint> localQuestionPoints(List<JsonNode> sources, String question,
                                                               boolean pinnedFirst, boolean focused, String reserve) {
        return LocalBusinessPoints.select(sources, question, pinnedFirst, focused, reserve).stream()
                .map(point -> localPoint(point.source(), point.passage(), point.kind())).toList();
    }

    private static ReferenceAnswer.AnswerPoint localPoint(JsonNode evidence, Passage passage, Kind kind) {
        var location = new SourceLocation(passage.startCodePoint(), passage.endCodePoint(), evidence.path("inputSha256").asString());
        return new ReferenceAnswer.AnswerPoint(passage.text(), passage.text(), evidence.path("reference"), kind, location);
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

    /**
     * 旧回合没有反例区间时，以当前调用者一次回读所引用的原文。边界无法确认时仍可披露已授权引用。
     * 原摘录和当前摘录相同才使用新区间，历史原始记录和请求指纹不写回。
     */
    public static JsonNode replay(JsonNode answer, String question, String token, HttpClient client, URI authority, Duration budget)
            throws InterruptedException {
        if (LocalBusinessAnswer.hasHistoryMarker(answer)) {
            return replay(refreshLocalPoints(answer, question, token, client, authority, budget), question);
        }
        if (budget.isZero() || answer.path("points").isEmpty() || ReferenceAnswerScope.missingBusinessRecord(question) != null) {
            return replay(answer, question);
        }
        return replay(withCurrentBounds(answer, token, client, authority, budget), question);
    }

    /**
     * v5 的原句按当前精确版本复验，包括当前反例边界、输入摘要及原文位置。
     * 权威单次答复预算沿用四张，历史总时限到期后仅保留已复核依据。
     */
    private static JsonNode refreshLocalPoints(JsonNode answer, String question, String token, HttpClient client,
                                               URI authority, Duration budget) throws InterruptedException {
        var points = answer.path("points");
        if (!points.isArray() || points.isEmpty()) return answer;
        var reviewed = (ObjectNode) answer.deepCopy();
        reviewed.remove("points");
        if (points.size() > MAX_POINTS || budget.isZero() || ReferenceAnswerScope.missingBusinessRecord(question) != null) {
            reviewed.withObjectProperty(LocalBusinessAnswer.HISTORY_MARKER).put("partial", true);
            return reviewed;
        }
        var visible = new LinkedHashMap<String, JsonNode>();
        for (var source : answer.path("evidence")) {
            var reference = source.path("reference");
            visible.put(reference.path("knowledgeId").asText() + "@" + reference.path("version").asText(), source);
        }
        var references = List.copyOf(visible.keySet());
        var verified = new LinkedHashMap<JsonNode, JsonNode>();
        long started = System.nanoTime();
        try {
            for (int offset = 0; offset < references.size(); offset += MAX_SELECTED) {
                long remaining = budget.toNanos() - (System.nanoTime() - started);
                if (remaining <= 0) break;
                var batch = references.subList(offset, Math.min(offset + MAX_SELECTED, references.size()));
                var rows = ReferenceAnswer.evidence(answer.path("sequence").asLong(), batch, token, client, authority, Duration.ofNanos(remaining));
                for (int index = 0; index < batch.size(); index++) {
                    var saved = visible.get(batch.get(index));
                    var current = rows.get(index);
                    if (!saved.path("reference").equals(current.path("reference"))
                            || !saved.path("excerpt").equals(current.path("excerpt"))
                            || saved.path("truncated").asBoolean() != current.path("truncated").asBoolean()
                            || !current.path("answerPointExclusions").isArray()) continue;
                    verified.put(current.path("reference"), current);
                    // 回放的适用性检查也必须使用当前反例区间。
                    for (var source : reviewed.path("evidence")) {
                        if (source.path("reference").equals(current.path("reference"))) {
                            ((ObjectNode) source).set("answerPointExclusions", current.path("answerPointExclusions"));
                        }
                    }
                }
            }
        } catch (IOException | SystemException unavailable) {
            // 已通过会话成员权限检查的引用仍可见。超时、拒绝或变更的原文不得进入综合答复。
        }
        var excluded = excludedLocalQuotes(List.copyOf(verified.values()));
        var pointsToDisclose = points.valueStream().filter(point ->
                !excluded.contains(canonicalQuote(point.path("quote").asText()))
                        && LocalBusinessAnswer.verifiedPoint(question, point, verified.get(point.path("reference")))).toList();
        if (!pointsToDisclose.isEmpty()) reviewed.putArray("points").addAll(pointsToDisclose);
        if (pointsToDisclose.size() != points.size()) reviewed.withObjectProperty(LocalBusinessAnswer.HISTORY_MARKER).put("partial", true);
        return reviewed;
    }

    private static JsonNode withCurrentBounds(JsonNode answer, String token, HttpClient client, URI authority, Duration budget)
            throws InterruptedException {
        var referenced = new HashSet<JsonNode>();
        answer.path("points").forEach(point -> referenced.add(point.path("reference")));
        var stale = new LinkedHashMap<String, Integer>();
        var sources = answer.path("evidence");
        for (int index = 0; index < sources.size(); index++) {
            var source = sources.get(index);
            var reference = source.path("reference");
            if (referenced.contains(reference) && !source.hasNonNull("answerPointExclusions")) {
                stale.put(reference.path("knowledgeId").asText() + "@" + reference.path("version").asText(), index);
            }
        }
        if (stale.isEmpty() || stale.size() > MAX_SELECTED) return answer;
        try {
            var references = List.copyOf(stale.keySet());
            var verified = ReferenceAnswer.evidence(answer.path("sequence").asLong(), references, token, client, authority, budget);
            JsonNode reviewed = answer.deepCopy();
            for (int index = 0; index < references.size(); index++) {
                var saved = (ObjectNode) reviewed.path("evidence").get(stale.get(references.get(index)));
                var current = verified.get(index);
                if (saved.path("excerpt").equals(current.path("excerpt"))
                        && saved.path("truncated").asBoolean() == current.path("truncated").asBoolean()
                        && current.path("answerPointExclusions").isArray()) {
                    saved.set("answerPointExclusions", current.path("answerPointExclusions"));
                }
            }
            return reviewed;
        } catch (IOException | SystemException unavailable) {
            // 历史成员仍由调用方权威复核，不因旧版答点无法重验而隐藏原始回合。
            return answer;
        }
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
        var exclusions = evidence.path("answerPointExclusions");
        // 新旧制品混合时仍可显示精确摘录，没有权威边界的原文不能直接充当答点。
        if (!exclusions.isArray()) return List.of();
        int length = excerpt.codePointCount(0, excerpt.length());
        int previousEnd = 0;
        for (var span : exclusions) {
            var from = span.path("startCodePoint");
            var to = span.path("endCodePoint");
            if (!from.isIntegralNumber() || !from.canConvertToInt() || !to.isIntegralNumber() || !to.canConvertToInt()
                    || from.asInt() < previousEnd || to.asInt() <= from.asInt() || to.asInt() > length) return List.of();
            collectPassages(excerpt, excerpt.offsetByCodePoints(0, previousEnd), excerpt.offsetByCodePoints(0, from.asInt()),
                    true, candidates, seen);
            previousEnd = to.asInt();
        }
        collectPassages(excerpt, excerpt.offsetByCodePoints(0, previousEnd), excerpt.length(),
                !evidence.path("truncated").asBoolean(), candidates, seen);
        return candidates;
    }

    /** 权威边界可拆开无句号的规则与反例，仍按原摘录计算每段的真实起止。 */
    private static void collectPassages(String excerpt, int from, int to, boolean complete,
                                        List<Passage> candidates, Set<String> seen) {
        var boundary = QUOTE_BOUNDARY.matcher(excerpt).region(from, to);
        int start = from;
        while (boundary.find()) {
            addPassage(excerpt, start, boundary.start(), candidates, seen);
            start = boundary.end();
        }
        if (complete) addPassage(excerpt, start, to, candidates, seen);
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

    /** 半开区间以当前权威回执 excerpt 的 Unicode 码点计数，摘要标识索引输入快照。 */
    record SourceLocation(int startCodePoint, int endCodePoint, String inputSha256) {}
}
