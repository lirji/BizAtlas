package bizatlas.v2.assistant;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 图谱分析用同一次路径取证的精确节点及关系，模型完成后重新确认披露。 */
final class GraphReference {
    private static final int MAX_HOPS = 3;
    private static final int MAX_RANKED_ENDPOINTS = 4;
    private static final Duration RANKED_PATH_BUDGET = Duration.ofSeconds(3);
    private static final String NO_PATH = "没有当前可披露的精确图谱证据";
    private static final String PROMPT_VERSION = "graph-intent-v1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private GraphReference() {}

    /** 引用和条件由权威路径回执原样提供。模型只负责判断提问任务。 */
    static void answer(String release, String root, String target) throws Exception {
        validate(release, root, target);
        var question = ReferenceAssistant.question();
        var client = ReferenceAssistant.transport();
        var graph = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        var bearer = System.getenv("BIZATLAS_V2_AI_GRAPH_BEARER");
        var evidence = read(client, graph, release, root, target, bearer, Duration.ofSeconds(13));
        var model = AssistantModel.available(client, JSON, AssistantModel.cliExternalEnabled(), false, false, usage -> {});
        var verdict = model == null ? null : model.classify(ReferenceAssistant.prompt(PROMPT_VERSION),
                JSON.writeValueAsString(Map.of("question", question, "root", root, "target", target)));
        if (!evidence.equals(read(client, graph, release, root, target, bearer, Duration.ofSeconds(13)))) {
            throw new SystemException(AssistantErrorCode.GRAPH_EVIDENCE_CHANGED);
        }
        System.out.println(JSON.writeValueAsString(new Receipt(PROMPT_VERSION, evidence, verdict)));
    }

    /** 交互式入口将已经验签的调用者凭据沿精确契约传递。 */
    static JsonNode path(String release, String root, String target, String bearer) throws Exception {
        try (var client = ReferenceAssistant.transport()) {
            return path(client, release, root, target, bearer);
        }
    }

    /** 借用本机连接，每次仍以当前令牌请求完整路径。 */
    static JsonNode path(HttpClient client, String release, String root, String target, String bearer) throws Exception {
        validate(release, root, target);
        var graph = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        return read(client, graph, release, root, target, bearer, Duration.ofSeconds(13));
    }

    /**
     * 在同一预算内复核候选的有向边。明确指定起点时保持该方向；自动召回只给出排名，不代表因果方向。
     * 每条候选路径的权限和适用条件仍由 Graph 授权，授权拒绝和无效回执立即终止。
     */
    static JsonNode rankedPath(HttpClient client, URI graph, long release, List<String> candidates, String bearer,
                               boolean inferDirection) throws IOException, InterruptedException {
        return rankedPath(client, graph, release, candidates, bearer, inferDirection, List.of());
    }

    /** 自动交接可先核验同业务键的规则和操作，再在同一请求数及用时预算内回退原问句端点。 */
    static JsonNode rankedPath(HttpClient client, URI graph, long release, List<String> candidates, String bearer,
                               boolean inferDirection, List<String> preferred) throws IOException, InterruptedException {
        return rankedPath(client, graph, release, candidates, bearer, inferDirection, preferred, () -> {});
    }

    /** 仅对实际尝试的有向端点对计数，保留首条成功路径与原有时间预算。 */
    static JsonNode rankedPath(HttpClient client, URI graph, long release, List<String> candidates, String bearer,
                               boolean inferDirection, List<String> preferred, Runnable attempted) throws IOException, InterruptedException {
        var endpoints = candidates.stream().distinct().limit(MAX_RANKED_ENDPOINTS).toList();
        var distinct = new LinkedHashSet<Endpoints>();
        if (inferDirection && preferred.size() >= 2) distinct.add(new Endpoints(preferred.get(0), preferred.get(1)));
        int sourceCount = inferDirection ? endpoints.size() : Math.min(1, endpoints.size());
        for (int source = 0; source < sourceCount; source++) {
            for (int target = 0; target < endpoints.size(); target++) {
                if (source != target) distinct.add(new Endpoints(endpoints.get(source), endpoints.get(target)));
            }
        }
        var pairs = distinct.stream().limit((long) MAX_RANKED_ENDPOINTS * (MAX_RANKED_ENDPOINTS - 1)).toList();
        String sequence = Long.toString(release);
        long deadline = System.nanoTime() + RANKED_PATH_BUDGET.toNanos();
        HttpTimeoutException timedOut = null;
        for (int index = 0; index < pairs.size(); index++) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new HttpTimeoutException(AssistantErrorCode.GRAPH_EVIDENCE_INCOMPLETE.message());
            var pair = pairs.get(index);
            validate(sequence, pair.root(), pair.target());
            try {
                attempted.run();
                return read(client, graph, sequence, pair.root(), pair.target(), bearer,
                        Duration.ofNanos(remaining / (pairs.size() - index)));
            } catch (EvidenceUnavailable unavailable) {
                if (unavailable.status != HttpStatus.NOT_FOUND.value()) throw unavailable;
            } catch (HttpTimeoutException failure) {
                timedOut = failure;
            }
        }
        if (timedOut != null) throw timedOut;
        throw new EvidenceUnavailable(404, NO_PATH);
    }

    private record Endpoints(String root, String target) {}

    static JsonNode read(HttpClient client, URI graph, String release, String root, String target, String bearer, Duration timeout)
            throws IOException, InterruptedException {
        if (bearer == null || bearer.isBlank()) {
            throw new ValidationException(AssistantErrorCode.GRAPH_TOKEN_REQUIRED);
        }
        var endpoint = graph.resolve("/api/v2/graph/reference/releases/" + release + "/path?root="
                + URLEncoder.encode(root, StandardCharsets.UTF_8) + "&target=" + URLEncoder.encode(target, StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Authorization", "Bearer " + bearer).GET().build();
        var reply = AssistantHttpBody.read(client, request, 128 * 1024);
        if (reply.statusCode() != 200) {
            throw new EvidenceUnavailable(reply.statusCode(), "图谱证据不可用，HTTP " + reply.statusCode());
        }
        var body = JSON.readTree(new String(reply.body(), StandardCharsets.UTF_8));
        if (body == null || !body.isObject()) {
            throw new EvidenceUnavailable(503, AssistantErrorCode.GRAPH_EVIDENCE_INCOMPLETE.message());
        }
        var paths = body.path("paths");
        if (body.path("sequence").asLong() != Long.parseLong(release)
                || !body.path("graphSha256").asString("").matches("[a-f0-9]{64}")
                || !paths.isArray() || paths.size() > 1) {
            throw new EvidenceUnavailable(503, AssistantErrorCode.GRAPH_EVIDENCE_INCOMPLETE.message());
        }
        if (paths.isEmpty()) throw new EvidenceUnavailable(404, NO_PATH);
        var nodes = paths.path(0).path("nodes");
        var edges = paths.path(0).path("edges");
        if (!nodes.isArray() || !edges.isArray() || edges.isEmpty() || edges.size() > MAX_HOPS
                || nodes.size() != edges.size() + 1 || !root.equals(nodes.path(0).path("ref").asString(""))
                || !target.equals(nodes.path(nodes.size() - 1).path("ref").asString(""))) {
            throw new EvidenceUnavailable(503, AssistantErrorCode.GRAPH_EVIDENCE_INCOMPLETE.message());
        }
        verifyRoute(nodes, edges);
        return body;
    }

    /** 精确引用、边方向和无环约束必须同时成立，才能在助手或 MCP 披露路径。 */
    static void verifyRoute(JsonNode nodes, JsonNode edges) {
        var visited = new HashSet<String>();
        for (int index = 0; index < nodes.size(); index++) {
            var node = nodes.get(index);
            String ref = node.path("ref").asString("");
            if (!exact(ref) || !node.path("title").isTextual() || !visited.add(ref)) {
                throw new EvidenceUnavailable(503, AssistantErrorCode.GRAPH_EVIDENCE_INCOMPLETE.message());
            }
            if (index == 0) continue;
            var edge = edges.get(index - 1);
            if (!exact(edge.path("ref").asString("")) || !nodes.path(index - 1).path("ref").asString().equals(edge.path("source").asString(""))
                    || !ref.equals(edge.path("target").asString("")) || edge.path("type").asString("").isBlank()) {
                throw new EvidenceUnavailable(503, AssistantErrorCode.GRAPH_DIRECTION_MISMATCH.message());
            }
        }
    }

    static final class EvidenceUnavailable extends IllegalStateException {
        final int status;

        EvidenceUnavailable(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static boolean exact(String ref) {
        return ref != null && ref.matches("[a-z0-9.-]{1,191}@[1-9][0-9]{0,9}")
                && ReferenceAssistant.validExactNumber(ref.substring(ref.indexOf('@') + 1));
    }

    static void validate(String release, String root, String target) {
        if (!ReferenceAssistant.validExactNumber(release) || !exact(root) || !exact(target)) {
            throw new ValidationException(AssistantErrorCode.GRAPH_INPUT_INVALID);
        }
    }

    record Receipt(String promptVersion, JsonNode evidence, AssistantModel.Verdict model) {}
}
