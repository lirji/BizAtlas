package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 综合问答中的图谱结论保留精确路径和适用条件，并在历史披露前按当前用户重新取证。 */
public final class ConversationGraph {
    private static final Pattern EXACT = Pattern.compile("(?<![a-z0-9.-])[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+@[1-9][0-9]{0,9}(?![a-z0-9.-])");
    private static final Pattern RELATION_REQUEST = Pattern.compile("关系|依赖|影响|冲突|上下游|上游|下游|衔接|前置|协同");
    private static final int MAX_ENDPOINTS = 4;
    private static final int MAX_ROUTE_BYTES = 8 * 1024;
    private static final Duration PATH_TIMEOUT = Duration.ofSeconds(3);
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConversationGraph() {}

    static List<String> exactReferences(String text) {
        return EXACT.matcher(text).results().map(MatchResult::group)
                .filter(ref -> ref.length() <= 202 && ReferenceAssistant.validExactNumber(ref.substring(ref.lastIndexOf('@') + 1)))
                .distinct().limit(MAX_ENDPOINTS).toList();
    }

    static boolean requested(String question) {
        return RELATION_REQUEST.matcher(question).find() || exactReferences(question).size() == 2;
    }

    /** 固定有向起点，在同一三秒预算内按证据顺序尝试至多三个目标。 */
    static Result read(long release, List<String> references, String token, HttpClient client) throws InterruptedException {
        URI origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        return read(release, references, token, client, origin);
    }

    static Result read(long release, List<String> references, String token, HttpClient client, URI origin)
            throws InterruptedException {
        var candidates = references.stream().distinct().limit(MAX_ENDPOINTS).toList();
        if (candidates.size() < 2) return new Result(Status.NEEDS_ENDPOINTS, null);
        String root = candidates.getFirst();
        long deadline = System.nanoTime() + PATH_TIMEOUT.toNanos();
        for (int position = 1; position < candidates.size(); position++) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return new Result(Status.UNAVAILABLE, null);
            // 当前候选不能独占后续目标的时间。显式两端点查询仍可使用完整预算。
            var timeout = Duration.ofNanos(remaining / (candidates.size() - position));
            var result = read(release, root, candidates.get(position), token, client, origin, timeout);
            if (result.status() != Status.NO_PATH) return result;
        }
        return new Result(Status.NO_PATH, null);
    }

    private static Result read(long release, String root, String target, String token, HttpClient client,
                               URI origin, Duration timeout) throws InterruptedException {
        try {
            String sequence = Long.toString(release);
            GraphReference.validate(sequence, root, target);
            var route = GraphReference.read(client, origin, sequence, root, target, token, timeout).path("paths").get(0);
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
