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
    private static final Pattern RELATION_REQUEST = Pattern.compile("关系|依赖|影响|上下游|上游|下游|衔接|前置|协同");
    private static final int MAX_ROUTE_BYTES = 8 * 1024;
    private static final Duration PATH_TIMEOUT = Duration.ofSeconds(3);
    private static final ObjectMapper JSON = new ObjectMapper();

    private ConversationGraph() {}

    static List<String> exactReferences(String text) {
        return EXACT.matcher(text).results().map(MatchResult::group)
                .filter(ref -> ref.length() <= 202 && ReferenceAssistant.validExactNumber(ref.substring(ref.lastIndexOf('@') + 1)))
                .distinct().limit(4).toList();
    }

    static boolean requested(String question) {
        return RELATION_REQUEST.matcher(question).find() || exactReferences(question).size() == 2;
    }

    /** 只尝试一个由已核准候选给出的路径，失败后仍可交付独立的知识证据。 */
    static Result read(long release, List<String> references, String token, HttpClient client) throws InterruptedException {
        if (references.size() < 2) return new Result(Status.NEEDS_ENDPOINTS, null);
        return read(release, references.get(0), references.get(1), token, client);
    }

    private static Result read(long release, String root, String target, String token, HttpClient client) throws InterruptedException {
        URI origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        try {
            String sequence = Long.toString(release);
            GraphReference.validate(sequence, root, target);
            var route = GraphReference.read(client, origin, sequence, root, target, token, PATH_TIMEOUT).path("paths").get(0);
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
                && route.equals(read(sequence, root, target, token, client).route())) return answer;
        ObjectNode restricted = stored.deepCopy();
        restricted.set("graph", JSON.valueToTree(new Result(Status.UNAVAILABLE, null)));
        return restricted;
    }

    enum Status { VERIFIED, NEEDS_ENDPOINTS, NO_PATH, UNAVAILABLE }
    record Result(Status status, JsonNode route) {}
}
