package bizatlas.v2.assistant;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 离线复用冻结 Assistant 制品的普通本机选句。输入为同轮 R83 助手、召回和权威证据回执。 */
final class ReplayPassages {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> ROUTES = List.of("A", "B", "C", "D", "F", "G");
    private static final long RELEASE_SEQUENCE = 83;
    private static final Pattern EXACT_REFERENCE =
            Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+@[1-9][0-9]{0,9}");
    private static final Pattern DIGEST = Pattern.compile("[a-f0-9]{64}");

    private ReplayPassages() {}

    /** 按原问题顺序生成可用于后续模型对照的适用原句，以及各组在相同限额内的本机答点。 */
    public static void main(String[] args) {
        if (args.length != 4) {
            throw new IllegalArgumentException("输入问题、权威证据、逐题召回及输出四个路径");
        }
        var cases = array(JSON.readTree(Path.of(args[0])), "问题");
        var sources = JSON.readTree(Path.of(args[1]));
        if (!sources.isObject()) throw new IllegalArgumentException("权威回执须按精确引用索引");
        var queries = byCase(array(JSON.readTree(Path.of(args[2])).path("queries"), "逐题召回"));
        var unique = new HashSet<String>();
        var result = JSON.createArrayNode();
        for (var item : cases) {
            var id = requiredText(item, "id");
            if (!unique.add(id)) throw new IllegalArgumentException("问题标识重复");
            var retrieval = queries.get(id);
            if (retrieval == null) throw new IllegalArgumentException("逐题召回缺少 " + id);
            result.add(replay(id, requiredText(item, "question"), item, retrieval, sources));
        }
        if (!unique.equals(queries.keySet())) {
            throw new IllegalArgumentException("逐题召回和问题集合不一致");
        }
        JSON.writerWithDefaultPrettyPrinter().writeValue(Path.of(args[3]).toFile(), result);
    }

    private static ObjectNode replay(String id, String question, JsonNode item, JsonNode retrieval, JsonNode sources) {
        var row = JSON.createObjectNode().put("id", id);
        var passages = row.putObject("passages");
        var answers = row.putObject("points");
        var union = new LinkedHashSet<String>();
        if (item.path("es").isArray()) union.addAll(references(item.path("es")));
        for (String route : ROUTES) {
            JsonNode ranked = retrieval.path(route);
            if (route.equals("F") && (ranked.isMissingNode() || ranked.isNull())) continue;
            var refs = references(array(ranked, id + " / " + route));
            union.addAll(refs);
            // 按原候选窗口截取。来源缺失时留下缺口，避免后排补位改变试验条件。
            var selected = refs.stream().limit(ReferenceBusinessAnswer.MAX_SELECTED).map(ref -> exactSource(sources, ref))
                    .filter(ReplayPassages::readable).toList();
            var points = ReferenceBusinessAnswer.localQuestionPoints(selected, question, false);
            answers.set(route, JSON.valueToTree(points));
        }
        for (var ref : union) {
            var source = exactSource(sources, ref);
            if (readable(source)) {
                var offered = ReferenceBusinessAnswer.applicablePassages(source, question);
                passages.set(ref, JSON.valueToTree(offered.stream()
                        .map(ReferenceBusinessAnswer.Passage::text).toList()));
            }
        }
        return row;
    }

    private static boolean readable(JsonNode source) {
        return !source.isMissingNode() && ReferenceBusinessAnswer.hasCompleteExcerpt(source);
    }

    private static JsonNode exactSource(JsonNode sources, String ref) {
        var source = sources.path(ref);
        if (source.isMissingNode()) return source;
        var exact = source.path("reference");
        var sequence = exact.path("sequence");
        var version = exact.path("version");
        if (!sequence.isIntegralNumber() || !sequence.canConvertToLong() || sequence.asLong() != RELEASE_SEQUENCE
                || !version.isIntegralNumber() || !version.canConvertToLong()
                || !ref.equals(exact.path("knowledgeId").stringValue("") + "@" + version.asLong())
                || source.path("excerpt").stringValue(null) == null
                || !DIGEST.matcher(source.path("inputSha256").stringValue("")).matches()) {
            throw new IllegalArgumentException("权威回执与精确引用不一致");
        }
        return source;
    }

    private static List<String> references(JsonNode items) {
        var refs = new ArrayList<String>();
        var seen = new HashSet<String>();
        for (var item : items) {
            var ref = item.stringValue("");
            if (!EXACT_REFERENCE.matcher(ref).matches() || !seen.add(ref)) {
                throw new IllegalArgumentException("候选精确引用无效或重复");
            }
            refs.add(ref);
        }
        return refs;
    }

    private static Map<String, JsonNode> byCase(JsonNode items) {
        var index = new HashMap<String, JsonNode>();
        for (var row : items) {
            if (index.putIfAbsent(requiredText(row, "id"), row) != null) {
                throw new IllegalArgumentException("逐题召回标识重复");
            }
        }
        return index;
    }

    private static JsonNode array(JsonNode node, String subject) {
        if (!node.isArray()) throw new IllegalArgumentException(subject + "须为数组");
        return node;
    }

    private static String requiredText(JsonNode node, String field) {
        var text = node.path(field).stringValue("");
        if (text.isBlank()) {
            throw new IllegalArgumentException("缺少文本字段 " + field);
        }
        return text;
    }
}
