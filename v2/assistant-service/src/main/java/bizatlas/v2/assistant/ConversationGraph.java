package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 综合问答中的图谱结论保留精确路径和适用条件，并在历史披露前按当前用户重新取证。 */
public final class ConversationGraph {
    private static final Pattern EXACT = Pattern.compile("(?<![a-z0-9.-])[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+@[1-9][0-9]{0,9}(?![a-z0-9.-])");
    private static final Pattern RELATION_REQUEST = Pattern.compile("关系|依赖|影响|冲突|上下游|上游|下游|衔接|前置|协同");
    private static final Pattern HANDOFF = Pattern.compile("交接|回传|回执|反馈|同步|换版|派工|确认|生效|对账");
    private static final Pattern SYSTEM = Pattern.compile("(?<![A-Z0-9])(?:APS|MES|ERP|WMS|TMS|PLM|EAM|MRP|OMS|SCM|OA)(?![A-Z0-9])");
    private static final int MAX_ENDPOINTS = 4;
    private static final int MAX_ROUTE_BYTES = 8 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConversationGraph() {}

    static List<String> exactReferences(String text) {
        return EXACT.matcher(text).results().map(MatchResult::group)
                .filter(ref -> ref.length() <= 202 && ReferenceAssistant.validExactNumber(ref.substring(ref.lastIndexOf('@') + 1)))
                .distinct().limit(MAX_ENDPOINTS).toList();
    }

    static boolean requested(String question) {
        return RELATION_REQUEST.matcher(question).find() || exactReferences(question).size() == 2 || handoffRequested(question);
    }

    /** 有主体与动作的跨系统问句可自动寻找有向回执，单系统故障不额外查图。 */
    static boolean handoffRequested(String question) {
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC);
        return HANDOFF.matcher(normalized).find() && (normalized.contains("跨系统") || systems(normalized).size() >= 2);
    }

    /** 系统简称取自当前用户的问句，补查保留原来的参与系统和出现顺序。 */
    static List<String> systems(String question) {
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
        return SYSTEM.matcher(normalized).results().map(MatchResult::group).distinct().limit(3).toList();
    }

    /** 固定有向起点，在同一三秒预算内按证据顺序尝试至多三个目标。 */
    static Result read(long release, List<String> references, String token, HttpClient client) throws InterruptedException {
        return read(release, references, token, client, false);
    }

    /** 从未固定起点的检索候选尝试真实方向，按精确端点提问和历史回放保留原方向。 */
    static Result read(long release, List<String> references, String token, HttpClient client, boolean inferDirection)
            throws InterruptedException {
        return read(release, references, token, client, inferDirection, List.of());
    }

    static Result read(long release, List<String> references, String token, HttpClient client, boolean inferDirection,
                       List<String> preferred) throws InterruptedException {
        URI origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        return read(release, references, token, client, origin, inferDirection, preferred);
    }

    static Result read(long release, List<String> references, String token, HttpClient client, URI origin)
            throws InterruptedException {
        return read(release, references, token, client, origin, false, List.of());
    }

    private static Result read(long release, List<String> references, String token, HttpClient client, URI origin,
                               boolean inferDirection, List<String> preferred) throws InterruptedException {
        var candidates = references.stream().distinct().limit(MAX_ENDPOINTS).toList();
        if (candidates.size() < 2 && (!inferDirection || preferred.size() < 2)) return new Result(Status.NEEDS_ENDPOINTS, null);
        try {
            var route = GraphReference.rankedPath(client, origin, release, candidates, token, inferDirection, preferred).path("paths").get(0);
            if (JSON.writeValueAsBytes(route).length > MAX_ROUTE_BYTES) return new Result(Status.UNAVAILABLE, null);
            return new Result(Status.VERIFIED, route);
        } catch (GraphReference.EvidenceUnavailable failure) {
            return new Result(failure.status == 404 ? Status.NO_PATH : Status.UNAVAILABLE, null);
        } catch (IOException failure) {
            return new Result(Status.UNAVAILABLE, null);
        }
    }

    /** 保留原路径或隐去已变化的路径，历史中已核准的独立卡片仍能阅读。 */
    public static JsonNode replay(JsonNode answer, String token, HttpClient client) throws InterruptedException {
        if (!(answer instanceof ObjectNode stored)) return answer;
        var graph = answer.path("graph");
        if (!Status.VERIFIED.name().equals(graph.path("status").asText())) return answer;
        var route = graph.path("route");
        var nodes = route.path("nodes");
        String root = nodes.path(0).path("ref").asText();
        String target = nodes.path(nodes.size() - 1).path("ref").asText();
        long sequence = answer.path("sequence").asLong();
        if (nodes.size() > 1 && ReferenceAssistant.validExactNumber(Long.toString(sequence))
                && exactReferences(root).contains(root) && exactReferences(target).contains(target)
                && route.equals(read(sequence, List.of(root, target), token, client).route())) return answer;
        ObjectNode restricted = stored.deepCopy();
        restricted.set("graph", JSON.valueToTree(new Result(Status.UNAVAILABLE, null)));
        return restricted;
    }

    enum Status { VERIFIED, NEEDS_ENDPOINTS, NO_PATH, UNAVAILABLE }
    record Result(Status status, JsonNode route) {}
}
